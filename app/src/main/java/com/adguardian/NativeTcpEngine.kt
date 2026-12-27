package com.adguardian

/**
 * JNI boundary for the planned lwIP TUN adapter.
 * nativeStart intentionally returns false until a real Android sys_arch/netif
 * and bidirectional TUN packet pump are implemented and tested.
 */
class NativeTcpEngine {
    external fun nativeStatus(): String
    external fun nativeStart(tunFileDescriptor: Int): Boolean
    external fun nativeStop()

    companion object {
        init { System.loadLibrary("adguardian_native") }
    }
}
