# Klipino 2.1.0

## Your choice of notification buttons

Go to **Settings → Quick access → Notification actions**. Keep Pause, Quick copy and Stop, or swap in any of these.

- **New Klip** opens a blank note.
- **Search** opens your history with the keyboard ready.
- **Copy previous** brings back the second most recently saved text, even if you’ve rearranged the list. If that text is marked sensitive, your clipboard stays as it is.
- **Copy date** puts today’s date on the clipboard in your preferred format.

Thanks to @francwalter for the configurable buttons and Copy date in [#13](https://github.com/saroo98/klipino/pull/13).

## Two fixes

- After a long press, you can drag a Klip slowly without losing the selection.
- Some Xiaomi, Redmi and POCO phones hide the recorder notification after several hours. On Android 14 and later, Klipino quietly refreshes it while it’s still posted. The refresh waits if the screen is off.

Install **Klipino.apk** over Klipino 2.0.x to keep your history and settings. No new permissions are needed.

## Release checks

Package `app.klipino`, version code 23. Minimum API 30, target API 37. GPL-3.0-only with the additional terms in [NOTICE](../../NOTICE). Copyright (C) 2026 Saro Xizirnijad and Klipino contributors.

| File | SHA-256 |
| --- | --- |
| Klipino.apk | 3a9d4a24624851d34aabbe3bfe3b60bc97ea5f55801f11a9499d232de205634c |
| Unsigned APK | 28e140cd84e5a7aac6ea8800f721f9e7d461ced1bf7fcb85d129bf4fca8aca66 |
| Signing certificate | daa1229f6dc205668ccb0ffe53966110b8bef5ea69dcca1e8d8cdfc8cdbb366f |

On 28 December 2026, all 396 unit tests passed. Debug and release lint each reported 27 warnings and no errors. The signed APK passed alignment and v3 signature checks. Its seven permissions match 2.0.1. Klipino has no internet permission.

Windows and Linux produced identical unsigned APKs. Applying the release signature to the Linux build with apksigcopier reproduced the signed file byte for byte. Both local recipes passed F-Droid lint and the signed APK passed the local F-Droid scanner. [Rebuild instructions](../../VERIFICATION.md).

The signed update from the public 2.0.1 APK on an Android 16 emulator kept the original installation time, app UID and pinned note. The recorder saved a new copy from Android Settings after the update. A second in-place update on Android 14 also kept the pinned note.

Separate validation builds exercised all seven notification actions on the Redmi Note 8 (Android 11), Redmi 13C (Android 15) and Galaxy A15 (Android 17). Both editor shortcuts preserved an unfinished draft. Copy previous copied a 700-character text in full and left the clipboard unchanged when the previous item was marked sensitive.

On the Redmi 13C, HyperOS 2 hid the notification after about six hours while the recorder was still running. In ten accelerated pairs, the control folded and the test notification stayed visible. An integrated test with a shortened refresh interval also confirmed that a refresh due during sleep waited until wake. The release interval is five hours. The full interval was not retested with the signed APK. Physical HyperOS 3 behaviour remains unverified.
