package com.adguardian

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.*
import java.net.*
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class AdVpnService : VpnService() {
    companion object {
        const val ACTION_START = "com.adguardian.START"
        const val ACTION_STOP = "com.adguardian.STOP"
        private const val CHANNEL = "adguardian_protection"
        private const val TUN_DNS4 = "10.77.0.2"
        private const val TUN_DNS6 = "fd77:77::2"
    }
    private var tun: ParcelFileDescriptor? = null
    private val running = AtomicBoolean(false)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) stopProtection() else startProtection()
        return START_STICKY
    }

    private fun startProtection() {
        if (running.get()) return
        createChannel()
        startForeground(41, notification())
        try {
            val b = Builder().setSession("AdGuardian DNS Filter").setMtu(1500).setBlocking(true)
                .addAddress("10.77.0.1", 32).addDnsServer(TUN_DNS4).addRoute(TUN_DNS4, 32)
                .addAddress("fd77:77::1", 128).addDnsServer(TUN_DNS6).addRoute(TUN_DNS6, 128)
            if (Prefs.mode(this) == "individual") {
                val chosen = Prefs.selected(this)
                if (chosen.isEmpty()) { stopProtection(); return }
                // Skip uninstalled apps; with none left, stop rather than filter every app.
                if (chosen.count { runCatching { b.addAllowedApplication(it) }.isSuccess } == 0) { stopProtection(); return }
            }
            tun = b.establish()
            if (tun == null) { stopProtection(); return }
            running.set(true)
            Prefs.setEnabled(this, true)
            thread(name = "AdGuardian-DNS") { packetLoop() }
            thread(name = "AdGuardian-ListUpdate") { BlocklistUpdater.updateIfDue(this) }
        } catch (_: Exception) { stopProtection() }
    }

    private fun packetLoop() {
        val fd = tun ?: return
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val packet = ByteArray(32767)
        val pool = ThreadPoolExecutor(8, 8, 30, TimeUnit.SECONDS, ArrayBlockingQueue<Runnable>(128),
            ThreadPoolExecutor.DiscardPolicy())
        val lock = Any()
        val send: (ByteArray) -> Unit = { bytes -> synchronized(lock) { runCatching { output.write(bytes) } } }
        val tcp = TcpDns(pool, { DnsPacket.answer(it, this) }, send)
        while (running.get()) {
            try {
                val n = input.read(packet)
                if (n <= 0) continue
                val p = packet.copyOf(n)
                if (!tcp.handle(p)) pool.execute { runCatching { DnsPacket.process(p, this)?.let(send) } }
            } catch (_: Exception) { break }
        }
        pool.shutdownNow()
    }

    private fun stopProtection() {
        running.set(false)
        try { tun?.close() } catch (_: Exception) {}
        tun = null
        Prefs.setEnabled(this, false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onRevoke() { stopProtection(); super.onRevoke() }
    override fun onDestroy() { stopProtection(); super.onDestroy() }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "AdGuardian protection", NotificationManager.IMPORTANCE_LOW))
    }
    private fun notification(): Notification {
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)
        return b.setContentTitle("AdGuardian is active").setContentText("Filtering known ad and tracker domains")
            .setSmallIcon(android.R.drawable.ic_lock_lock).setOngoing(true).build()
    }
}

private object DnsPacket {
    private const val UPSTREAM_DNS = "1.1.1.1"
    private val dns4 = byteArrayOf(10,77,0,2)
    private val dns6 = InetAddress.getByName("fd77:77::2").address

    fun process(p: ByteArray, service: VpnService): ByteArray? {
        if (p.isEmpty()) return null
        return when ((p[0].toInt() ushr 4) and 15) {
            4 -> process4(p, service)
            6 -> process6(p, service)
            else -> null
        }
    }

    fun answer(dns: ByteArray, service: VpnService): ByteArray? {
        val host = parseName(dns) ?: return null
        val blocked = Blocklist.isBlocked(service, host)
        val response = if (blocked) nxdomain(dns) else forward(dns, service) ?: return null
        if (blocked) Prefs.incBlocked(service) else Prefs.incAllowed(service)
        return response
    }

    private fun process4(p: ByteArray, service: VpnService): ByteArray? {
        if (p.size < 28) return null
        val ihl = (p[0].toInt() and 15) * 4
        if (ihl < 20 || p.size < ihl + 8 || (p[9].toInt() and 255) != 17) return null
        val len = u16(p, ihl + 4)
        if (len < 8 || p.size < ihl + len || !p.copyOfRange(16,20).contentEquals(dns4)) return null
        val dns = p.copyOfRange(ihl+8, ihl+len)
        val response = answer(dns, service) ?: return null
        return response4(p, ihl, response)
    }

    private fun process6(p: ByteArray, service: VpnService): ByteArray? {
        if (p.size < 48 || (p[6].toInt() and 255) != 17) return null // IPv6 UDP only; extension headers not handled yet
        val len = u16(p, 44)
        if (len < 8 || p.size < 40+len || !p.copyOfRange(24,40).contentEquals(dns6)) return null
        val dns = p.copyOfRange(48, 40+len)
        val response = answer(dns, service) ?: return null
        return response6(p, response)
    }

    private fun forward(query: ByteArray, service: VpnService): ByteArray? {
        var s: DatagramSocket? = null
        return try {
            s = DatagramSocket()
            if (!service.protect(s)) return null
            s.soTimeout = 3500
            s.send(DatagramPacket(query, query.size, InetAddress.getByName(UPSTREAM_DNS), 53))
            val buf = ByteArray(4096); val packet = DatagramPacket(buf, buf.size); s.receive(packet)
            var answer = packet.data.copyOf(packet.length)
            // Retry over TCP when upstream marks the UDP response as truncated.
            if (answer.size >= 4 && (answer[2].toInt() and 0x02) != 0) answer = forwardTcp(query, service) ?: answer
            answer
        } catch (_: Exception) { null } finally { s?.close() }
    }

    private fun forwardTcp(query: ByteArray, service: VpnService): ByteArray? {
        var socket: Socket? = null
        return try {
            socket = Socket()
            if (!service.protect(socket)) return null
            socket.connect(InetSocketAddress(UPSTREAM_DNS, 53), 4000)
            socket.soTimeout = 5000
            val out = DataOutputStream(socket.getOutputStream())
            out.writeShort(query.size); out.write(query); out.flush()
            val input = DataInputStream(socket.getInputStream())
            val size = input.readUnsignedShort()
            if (size !in 12..65535) return null
            ByteArray(size).also { input.readFully(it) }
        } catch (_: Exception) { null } finally { try { socket?.close() } catch (_: Exception) {} }
    }

    private fun parseName(d: ByteArray): String? {
        if (d.size < 17) return null
        var i=12; val labels=ArrayList<String>()
        while (i<d.size) {
            val n=d[i++].toInt() and 255
            if (n==0) break
            if ((n and 0xC0)!=0 || n>63 || i+n>d.size) return null
            labels.add(String(d,i,n,Charsets.US_ASCII)); i+=n
        }
        return labels.takeIf { it.isNotEmpty() }?.joinToString(".")
    }
    private fun nxdomain(q: ByteArray): ByteArray {
        val end = questionEnd(q)
        if (end < 17) return q.copyOf()
        val r=q.copyOfRange(0,end)
        r[2]=0x81.toByte(); r[3]=0x83.toByte()
        r[6]=0; r[7]=0; r[8]=0; r[9]=0; r[10]=0; r[11]=0
        return r
    }
    private fun questionEnd(q: ByteArray): Int {
        var i=12
        while(i<q.size) { val n=q[i++].toInt() and 255; if(n==0) return i+4
            if((n and 0xC0)!=0 || i+n>q.size) return -1; i+=n }
        return -1
    }
    private fun response4(req: ByteArray, ihl: Int, dns: ByteArray): ByteArray {
        val out=ByteArray(ihl+8+dns.size); req.copyInto(out,0,0,ihl)
        req.copyInto(out,12,16,20); req.copyInto(out,16,12,16)
        out[2]=(out.size ushr 8).toByte(); out[3]=out.size.toByte(); out[6]=0;out[7]=0;out[8]=64;out[10]=0;out[11]=0
        val sum=checksum(out,0,ihl);out[10]=(sum ushr 8).toByte();out[11]=sum.toByte()
        val u=ihl;out[u]=req[u+2];out[u+1]=req[u+3];out[u+2]=req[u];out[u+3]=req[u+1]
        val ul=8+dns.size;out[u+4]=(ul ushr 8).toByte();out[u+5]=ul.toByte();out[u+6]=0;out[u+7]=0
        dns.copyInto(out,u+8);return out
    }
    private fun response6(req: ByteArray, dns: ByteArray): ByteArray {
        val out=ByteArray(48+dns.size); req.copyInto(out,0,0,40)
        req.copyInto(out,8,24,40);req.copyInto(out,24,8,24)
        val plen=8+dns.size;out[4]=(plen ushr 8).toByte();out[5]=plen.toByte();out[6]=17;out[7]=64
        out[40]=req[42];out[41]=req[43];out[42]=req[40];out[43]=req[41]
        out[44]=(plen ushr 8).toByte();out[45]=plen.toByte();out[46]=0;out[47]=0
        dns.copyInto(out,48)
        val pseudo=ByteArray(40+8+dns.size)
        out.copyInto(pseudo,0,8,40) // IPv6 source + destination addresses
        pseudo[34]=((8+dns.size) ushr 8).toByte()
        pseudo[35]=(8+dns.size).toByte()
        pseudo[39]=17 // next header: UDP
        out.copyInto(pseudo,40,40,out.size) // UDP header + DNS payload
        pseudo[46]=0; pseudo[47]=0
        val c=checksum(pseudo,0,pseudo.size);val v=if(c==0)65535 else c;out[46]=(v ushr 8).toByte();out[47]=v.toByte()
        return out
    }
    private fun checksum(b:ByteArray,off:Int,len:Int):Int {
        var sum=0L;var i=off
        while(i<off+len-1){sum+=(((b[i].toInt() and 255) shl 8) or (b[i+1].toInt() and 255)).toLong();i+=2}
        if(len%2==1)sum+=((b[off+len-1].toInt() and 255) shl 8).toLong()
        while(sum shr 16 != 0L)sum=(sum and 65535)+(sum shr 16)
        return sum.inv().toInt() and 65535
    }
    private fun u16(b:ByteArray,i:Int)=((b[i].toInt() and 255) shl 8) or (b[i+1].toInt() and 255)
}
