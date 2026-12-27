# AdGuardian v2.0 Native Integration Scaffold

This ZIP updates the Kotlin project and adds an Android NDK/CMake/JNI boundary plus a pinned lwIP 2.2.1 source fetch at build time.

## Important status — not a finished TCP interception engine
The native target is a **scaffold**, not a completed VPN TCP/IP dataplane. The JNI `nativeStart()` deliberately returns false. The current Kotlin VPN implementation is still DNS-oriented and does not deliver arbitrary TCP/53 packets into lwIP. Do not advertise or distribute this build as providing full TCP DNS interception.

To complete the requested feature, an engineer must implement and test:
1. Android `sys_arch`/locking/timers for lwIP.
2. A lwIP `netif` whose input/output callbacks bridge raw IP packets to/from the Android TUN file descriptor.
3. Bidirectional packet pump with correct threading, backpressure and descriptor lifecycle.
4. TCP listener/proxy on port 53, upstream TCP DNS socket, DNS framing and per-flow state.
5. IPv4/IPv6 packet handling, extension headers, checksums, MTU, retransmission and teardown.
6. Kotlin service lifecycle integration and per-app VPN routing validation.

lwIP upstream supports TCP, IPv4 and IPv6 and uses CMake; see upstream README and BUILDING docs:
https://github.com/lwip-tcpip/lwip
https://github.com/lwip-tcpip/lwip/blob/master/BUILDING

## Build
Requires Android Studio, JDK 17, Android SDK 36, NDK 27.2.12479018 and CMake 3.22.1. CMake fetches lwIP from GitHub during build, so internet access is required on the build machine.
Run `:app:assembleDebug`. The produced APK is not evidence that TCP interception works; the JNI stub intentionally refuses to start.

## Existing features carried forward
Kotlin UI, global/individual app selection, DNS rules, counters, blocklist updater and JSON backup/restore are carried forward from v1.1. These features still require physical-device regression testing.
