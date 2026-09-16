# USTB-V6 1.63 build

- Build date: 2026-09-16
- App: `USTB-V6 1.63`, `versionCode 68`
- Module: `USTBV6 1.63`, `versionCode 68`
- Package: `com.ustb.v6free`
- Deployment status: the 1.63 runtime behavior was verified on the MEIZU 18X;
  this final rebuilt APK passed package, signature, and build checks. The
  module ZIP was statically verified and not re-applied because runtime shell
  logic did not change in this release.

## Main changes

- Added explicit DNS and connection blocks for unambiguous WeChat/Tencent
  advertising subdomains.
- Kept WeChat content, image, article, and mini-program domains unfiltered.
- CF/WARP latency now uses `HKG %4dms` formatting, for example
  `HKG  100ms` and `HKG 1000ms`.
- Healthy CF display values refresh once per 30 seconds. Automatic speed
  rendering remains a 2-second cached snapshot, so the two do not block each
  other.
- All speed values keep one decimal place, including byte rates such as
  `0.0 B/s`.
- Speed numbers and the final `/s` character use separate aligned columns.

## Verification

- Android Java compilation succeeded through `v6free-apk/build.ps1`.
- APK Signature Scheme v2 and v3 verification succeeded.
- APK package and version: `com.ustb.v6free`, `1.63`, `versionCode 68`.
- The generated runtime config contains the explicit advertising domains in
  both the DNS `NXDOMAIN` rule and the connection `reject` rule.
- `ads.weixin.qq.com` and `adservice.qq.com` could not resolve.
- `weixin.qq.com` and `mp.weixin.qq.com` returned HTTPS `200`.
- Tunnel, hotspot, V6, HKG exit, and 2-second speed statistics remained
  healthy after the APK upgrade.
- The CF row displayed `HKG 154ms` on the test device.

## Artifact hashes

```text
1C55EEDC0D5EBE5077BAA08CE1961A1AB8BD35003FA6B2B1A53C627C45C2E7CE  USTB-V6-1.63.apk
DDD47771600B921B3DA647201F315633D38638004AB9E3201E60E24F8E190B1B  USTBV6-HotspotKeepalive-v1.63.zip
4274AC5D5A9BF40A334D320E1D535A525FAB11FC69617C062714128995E20B74  v6brain.sh
```
