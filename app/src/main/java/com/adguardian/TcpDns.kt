package com.adguardian

import java.util.concurrent.Executor

/** Minimal TCP server for DNS on the virtual resolver addresses, over the local TUN link. */
internal class TcpDns(private val pool: Executor, private val resolve: (ByteArray) -> ByteArray?,
                      private val send: (ByteArray) -> Unit) {
    private class Conn(var rcv: Int, var snd: Int, val req: ByteArray) {
        var buf = ByteArray(0); var pending = 0; var closing = false; var seen = System.currentTimeMillis()
    }
    private val conns = HashMap<String, Conn>()
    private val dns4 = java.net.InetAddress.getByName("10.77.0.2").address
    private val dns6 = java.net.InetAddress.getByName("fd77:77::2").address

    /** Returns false when the packet is not TCP DNS for us. */
    @Synchronized fun handle(p: ByteArray): Boolean {
        if (p.size < 40) return false
        val v6 = u8(p, 0) ushr 4 == 6
        val t = if (v6) 40 else (u8(p, 0) and 15) * 4
        if (u8(p, if (v6) 6 else 9) != 6 || p.size < t + 20) return false
        val total = if (v6) 40 + u16(p, 4) else u16(p, 2)
        val dst = if (v6) p.copyOfRange(24, 40) else p.copyOfRange(16, 20)
        val data0 = t + (u8(p, t + 12) ushr 4) * 4
        if (u16(p, t + 2) != 53 || !dst.contentEquals(if (v6) dns6 else dns4) || data0 > total || total > p.size) return false

        val now = System.currentTimeMillis()
        conns.values.removeAll { now - it.seen > 60_000 }
        val key = p.copyOfRange(if (v6) 8 else 12, if (v6) 24 else 16).contentToString() + u16(p, t)
        val seq = u32(p, t + 4)
        val flags = u8(p, t + 13)
        val data = p.copyOfRange(data0, total)
        if (flags and 4 != 0) { conns.remove(key); return true } // RST
        if (flags and 2 != 0) { // SYN, possibly retransmitted
            var c = conns[key]
            if (c == null || c.rcv != seq + 1) {
                if (conns.size >= 128) return true
                c = Conn(seq + 1, kotlin.random.Random.nextInt() + 1, p)
                conns[key] = c
            }
            send(segment(p, c.snd - 1, c.rcv, 0x12))
            return true
        }
        val c = conns[key]
        if (c == null) {
            if (data.isNotEmpty() || flags and 1 != 0) send(segment(p, u32(p, t + 8), seq + data.size, 0x14))
            return true
        }
        c.seen = now
        if (seq != c.rcv) { // duplicate or out of order: repeat our ACK
            if (data.isNotEmpty() || flags and 1 != 0) send(segment(c.req, c.snd, c.rcv, 0x10))
            return true
        }
        if (data.isNotEmpty()) {
            c.rcv += data.size
            c.buf += data
            if (c.buf.size > 65537) { abort(key, c); return true }
            send(segment(c.req, c.snd, c.rcv, 0x10))
            while (c.buf.size >= 2 && c.buf.size >= 2 + u16(c.buf, 0)) {
                val end = 2 + u16(c.buf, 0)
                val query = c.buf.copyOfRange(2, end)
                c.buf = c.buf.copyOfRange(end, c.buf.size)
                c.pending++
                pool.execute {
                    val answer = runCatching { resolve(query) }.getOrNull()
                    synchronized(this) { reply(key, c, answer) }
                }
            }
        }
        if (flags and 1 != 0) { // FIN
            c.rcv++; c.closing = true
            send(segment(c.req, c.snd, c.rcv, 0x10))
            finish(key, c)
        }
        return true
    }

    private fun reply(key: String, c: Conn, answer: ByteArray?) {
        if (conns[key] !== c) return
        c.pending--
        if (answer == null) { abort(key, c); return }
        val framed = byteArrayOf((answer.size ushr 8).toByte(), answer.size.toByte()) + answer
        for (i in framed.indices step 1200) {
            val part = framed.copyOfRange(i, minOf(i + 1200, framed.size))
            send(segment(c.req, c.snd, c.rcv, 0x18, part))
            c.snd += part.size
        }
        finish(key, c)
    }

    private fun finish(key: String, c: Conn) {
        if (!c.closing || c.pending > 0) return
        send(segment(c.req, c.snd, c.rcv, 0x11))
        conns.remove(key)
    }

    private fun abort(key: String, c: Conn) {
        send(segment(c.req, c.snd, c.rcv, 0x14))
        conns.remove(key)
    }

    private fun segment(req: ByteArray, seq: Int, ack: Int, flags: Int, data: ByteArray = ByteArray(0)): ByteArray {
        val v6 = u8(req, 0) ushr 4 == 6
        val t = if (v6) 40 else (u8(req, 0) and 15) * 4
        val h = if (v6) 40 else 20
        val out = ByteArray(h + 20 + data.size)
        if (v6) {
            out[0] = 0x60; put16(out, 4, 20 + data.size); out[6] = 6; out[7] = 64
            req.copyInto(out, 8, 24, 40); req.copyInto(out, 24, 8, 24)
        } else {
            out[0] = 0x45; put16(out, 2, out.size); out[8] = 64; out[9] = 6
            req.copyInto(out, 12, 16, 20); req.copyInto(out, 16, 12, 16)
            put16(out, 10, checksum(out.copyOfRange(0, 20)))
        }
        req.copyInto(out, h, t + 2, t + 4); req.copyInto(out, h + 2, t, t + 2)
        put16(out, h + 4, seq ushr 16); put16(out, h + 6, seq)
        put16(out, h + 8, ack ushr 16); put16(out, h + 10, ack)
        out[h + 12] = 0x50; out[h + 13] = flags.toByte(); put16(out, h + 14, 65535)
        data.copyInto(out, h + 20)
        val len = 20 + data.size
        val pseudo = out.copyOfRange(if (v6) 8 else 12, h) +
            byteArrayOf(0, 6, (len ushr 8).toByte(), len.toByte()) + out.copyOfRange(h, out.size)
        put16(out, h + 16, checksum(pseudo))
        return out
    }

    private fun checksum(b: ByteArray): Int {
        var sum = 0L
        for (i in b.indices) sum += (u8(b, i) shl (if (i % 2 == 0) 8 else 0)).toLong()
        while (sum shr 16 != 0L) sum = (sum and 65535) + (sum shr 16)
        return sum.inv().toInt() and 65535
    }
    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 255
    private fun u16(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)
    private fun u32(b: ByteArray, i: Int) = (u16(b, i) shl 16) or u16(b, i + 2)
    private fun put16(b: ByteArray, i: Int, v: Int) { b[i] = (v ushr 8).toByte(); b[i + 1] = v.toByte() }
}
