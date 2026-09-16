# USTB-V6 1.63 device test

Date: 2026-09-16

Device: MEIZU 18X, Android 13, Magisk root

## Installation

- The APK was installed over the 1.62 build and reported `1.63`,
  versionCode `68`.
- The APK signature remained the existing V6Free debug certificate.
- The module ZIP was built and inspected but not re-applied. Runtime shell
  logic is unchanged from 1.62, so the installed module remains compatible.

## Runtime state

- SSID: `USTB-Student`.
- Uplink IPv6 was present and usable.
- Hotspot was up with two clients.
- Tunnel, free-flow, and WARP health were on.
- WARP exit remained `HKG`.
- Portal state remained valid.
- The CF latency row displayed values in formats such as `HKG 154ms`
  (`HKG %4dms`).

## WeChat advertising regression

The following explicit advertising domains were blocked and could not resolve:

- `ads.weixin.qq.com`
- `adservice.qq.com`

The following WeChat core domains still returned HTTPS `200`:

- `weixin.qq.com`
- `mp.weixin.qq.com`

The existing rule-set coverage for `ad.weixin.qq.com`, `adsview.qq.com`, and
`adsclick.qq.com` remains in place.

## Notes

- DNS-level filtering reduces requests to known advertising subdomains, but
  cannot guarantee removal of every in-feed advertisement when ad content is
  served from a shared content or API domain.
- Module tunnel health remains a 15-second safety measurement. The visible CF
  latency value refreshes once per 30 seconds, while speed remains on the
  2-second status path. This avoids a new HTTPS trace every 2 seconds without
  slowing down tunnel failure detection.
