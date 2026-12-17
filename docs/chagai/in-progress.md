# In progress: network diagnostics when the server cannot be reached

Branch: `chagai/fix/network-diagnostics-when-the-server-cannot-be-reached`
Started: 2026-12-17

## What it does

Molly's phone (samsung SM-A566B, @molly) showed "Offline / Server unreachable": every request
failed with `dns error: No address associated with hostname` while the server was fine and her
laptop on the same home Wi-Fi worked.

- `features/rageshake/impl/.../chagai/NetDiag.kt`: on "Sync state=Offline" or any log line with a
  DNS/connect error (and once at process start), one `NETDIAG {json}` line, at most every 2 min:
  active network + transports (wifi/cellular/vpn), VPN on, Private DNS mode/server, DNS servers,
  IPv4/IPv6 default route, NAT64 prefix, system lookup of mx.chagai.website / chagai.website /
  www.google.com, and explicit A / AAAA queries (Android 10+).
- Live-log upload uses `NetDiag.FallbackDns`: system DNS first, the server's fixed IPv4 only when
  that fails for our own two names (TLS still verified against the hostname).
- status.jsonl gets `uploadViaFallbackIp` and, on non-periodic uploads, a `net` snapshot.

Read it: `zgrep NETDIAG matrix-os/data/applogs/<device>/<day>/logs.*.gz`.

## Changelog entry (paste into ./release.sh --notes)

Network diagnostics when the server cannot be reached (VPN, Private DNS, DNS answers), and app logs still reach the server when DNS fails
