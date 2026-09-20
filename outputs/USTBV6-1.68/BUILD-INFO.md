# USTBV6 1.68

- App: `1.68` / versionCode `73`
- Magisk module: `1.68` / versionCode `73`
- Build time: 2026-09-20 22:03 +08:00
- APK: `USTB-V6-1.68.apk`
- Module: `USTBV6-HotspotKeepalive-v1.68.zip`

## Verification

- Built successfully with Android SDK 34 and JDK 21.
- Installed and cold-started on the Meizu 18X test device.
- Confirmed app and module report `1.68 / 73`.
- Verified immediate refresh, freeflow stop/restart, and direct-rule save.
- Verified controlled watchdog restart: old brain and listeners exit, the
  watchdog survives, one replacement brain starts, and the tunnel restores.
- No app crash or ANR found in logcat.

## SHA-256

```text
28736DA546B03F26A859260AD5521D4875684B53DA88A7C563D3D5DC086A59EE  USTB-V6-1.68.apk
AB2DE1CAF8D92616CDB6EC42661CB96F06C33046B4460D1C129689064C48EA3B  USTBV6-HotspotKeepalive-v1.68.zip
```
