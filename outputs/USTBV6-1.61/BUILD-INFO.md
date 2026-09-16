# USTB-V6 1.61 build

- Build date: 2026-09-16
- App: `USTB-V6 1.61`, `versionCode 66`
- Module: `USTBV6 1.61`, `versionCode 66`
- Package: `com.ustb.v6free`
- Deployment status: installed and reboot-verified on the MEIZU 18X test phone

## Main changes

- WARP health checking now rotates through multiple Cloudflare trace endpoints
  instead of relying on `1.1.1.1` alone.
- The special slow recovery path for active hotspot clients was removed.
  Healthy and hotspot-connected states now use the same six-failure threshold.
- A 20-second startup grace period keeps forwarding available while the first
  asynchronous health result is pending.
- A five-second network fingerprint catches missed or coalesced Wi-Fi,
  hotspot, and route events, then rebuilds tunnel routes only when the saved
  fingerprint actually changes.
- Hotspot forwarding rules have a 10-second fallback repair interval instead
  of waiting up to 30 seconds after Android rebuilds tethering rules.
- Managed EUI-64 addresses outside the active on-link prefixes are pruned.
- The last verified IPv6 uplink source is preferred on subsequent probes.
- Route cleanup no longer removes every unrelated rule sharing a priority.
- The foreground monitor can automatically re-login to the campus portal with
  credentials already encrypted in Android Keystore. Retries are limited to
  USTB SSIDs and spaced at least 120 seconds apart.
- Hotspot IPv6 keeps the previously device-verified ULA plus policy-route
  design. Kernel NAT66 is not used because this phone kernel lacks support.

## Verification

- Android Java compilation succeeded through `v6free-apk/build.ps1`.
- APK Signature Scheme v2 and v3 verification succeeded.
- APK package and version: `com.ustb.v6free`, `1.61`, `versionCode 66`.
- Module ZIP contains `module.prop`, `v6brain.sh`, `watchdog.sh`, `sing-box`,
  `hotspot_helper.jar`, all five rule sets, and `SOURCES.md`.
- The `v6brain.sh` hash matches between source and the packaged module ZIP.
- `v6brain.sh`, `watchdog.sh`, and `event_notify.sh` pass `bash -n`.
- The APK and Magisk module were installed on 2026-09-16.
- The module was reboot-applied and reported `1.61 / versionCode 66`.
- The App opened successfully and showed network, V6, hotspot, HKG, tunnel,
  free-flow, portal, and hotspot-client status without an error state.
- A 60-second status sample stayed stable with one hotspot client, active V6
  traffic, `warp=on`, and `portal=valid`. Latency stayed between 139 and 167 ms.

## Artifact hashes

```text
B941E28B4598316A3805F765381EBC673FB9ED23655FEAA8C32870CE37E9B65B  USTB-V6-1.61.apk
4340EAA4C62B9691BC97053DB5901FAEA9738AC356D9544FC2ED7E094EDE1BD1  USTBV6-HotspotKeepalive-v1.61.zip
```
