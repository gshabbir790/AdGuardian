# AdGuardian
DNS ad and tracker blocker using Android VpnService (Android 8+). Build: `gradle :app:assembleDebug`.

Works by design (not yet device-tested): UDP and TCP DNS over IPv4/IPv6 to the VPN resolver, global and per-app modes, custom rules, blocklist update, backup/restore.

TCP DNS is handled by a small Kotlin TCP server (TcpDns.kt) instead of lwIP: only the two virtual resolver addresses are routed into the VPN, so a full IP stack is unnecessary. It does not retransmit lost replies (the TUN link is local).

Not done: saved blocklist and WorkManager schedule, request log, DNS cache and resolver settings, separate Material 3 screens, app search/icons, unit tests, release signing.

Limits: DoH/DoT, hard-coded resolvers and first-party ads are not blocked. Android allows one active VPN.
