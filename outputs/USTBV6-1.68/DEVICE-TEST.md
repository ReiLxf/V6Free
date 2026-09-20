# USTB-V6 1.68 device test

Date: 2026-09-20

Device: MEIZU 18X, Android 13, Magisk root

## Installation

- The APK and Magisk module were installed as `1.68 / versionCode 73`.
- The app was cold-started successfully.
- Installed module scripts match the published source:
  - `v6brain.sh`:
    `6B388F52F3EB58E9B3EB2A187CD7B3079766E2220662FF56E264CD04A5DD71F4`
  - `watchdog.sh`:
    `3BA0701CE77897337D28CB5F4CD0870C94EEAF357B4F9191C4F80D88E86F6F95`
  - `event_notify.sh`:
    `A94813038D3D00FF636F8A08DD7F4403344635AFE47654B9549AF3207F226340`

## Runtime checks

- Immediate status refresh completed.
- Freeflow stop and restart completed.
- Direct-rule save completed and persisted.
- No app crash or ANR was found in logcat.

## Controlled watchdog restart

The watchdog restart path was exercised directly:

- The watchdog process survived the restart.
- The old brain and all old event listeners exited.
- Exactly one replacement brain started.
- The persisted tunnel state was restored after the replacement brain started.

## Notes

- This test exercises the stability fixes added after 1.66.
- No credentials, account files, full runtime configuration, or device logs are
  included in this repository.
