# USTB-V6 1.61 device test

Date: 2026-09-16

Device: MEIZU 18X, Android 13, Magisk root

## Installation

- The APK was installed over `1.60` and reported `1.61`, versionCode `66`.
- The Magisk module was staged as `1.61`, versionCode `66`, then applied by
  rebooting the phone.
- After reboot, the installed module reported `1.61` and `modules_update` was
  no longer present.
- `v6brain.sh` hashes matched between the packaged artifact, the staged module,
  and the applied module.

## Runtime checks

- `v6brain.sh`, `watchdog.sh`, and `sing-box` were running after reboot.
- The App launched successfully and remained resumed without crashing.
- The UI showed `网络`, `V6`, `热点`, and `HKG` in the healthy state.
- The UI showed the tunnel open, a valid campus session, and one hotspot client.
- The module status reported `uplinkV6=1`, `tunnel=on`, `freeflow=on`,
  `hotspot=up`, `warp=on`, and `exit=HKG`.
- Six status samples over 60 seconds remained healthy. Latency ranged from
  139 ms to 167 ms.
- The IPv6 uplink source probe and managed EUI-64 address matched the active
  `2001:da8:208:38::/64` prefix.

## Notes

- Automatic portal re-authentication was not forced by invalidating the live
  campus session, to avoid disrupting the active connection.

## Hotspot client verification

- The Windows computer was connected to the phone hotspot through WLAN and
  received IPv4 `192.168.236.24/24` plus IPv6 ULA
  `fd42:7666:18a0:0:d5e0:5618:9fb7:802e/64`.
- Its IPv6 default route points to the phone link-local address
  `fe80::3:7fff:fe95:cee`; the hotspot prefix route and forwarding policy were
  active.
- The WLAN adapter has no IPv6 DNS server assigned. The only DNS address is the
  hotspot's IPv4 resolver `192.168.236.101`, which resolved A and AAAA queries
  normally.
- Explicit AAAA checks returned no record for `github.com` and `www.baidu.com`;
  this matches their current public DNS answers and is not a hotspot resolver
  failure. `www.qq.com` returned two AAAA addresses and accepted an IPv6 TCP
  connection (the bare HTTP request returned the server's `501`, not a
  transport error).
- Dual-stack HTTPS checks succeeded through the hotspot: Baidu `200`, GitHub
  `200`, and DeepSeek `200`.
- Cloudflare IPv6 trace returned `200`, with the tunnel still reporting HKG.
- A 10,000,000-byte IPv6 download completed at about 5.83 MB/s in 1.71 seconds.
- Twenty IPv6 pings to `2606:4700:4700::1111` completed with zero loss and about
  5 ms average round-trip time.
