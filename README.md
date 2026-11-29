# MicBypass

**Keep your Bluetooth headset on A2DP during voice calls.** MicBypass stops selected apps from switching the headset to its call profile (HFP/SCO or LE Audio). The headset keeps full media quality, and the phone's built-in mic picks up your voice.

[简体中文](README.zh-CN.md)

<p>
  <img src="docs/screenshots/en_main.png" width="240" alt="Main screen">
  <img src="docs/screenshots/en_apps.png" width="240" alt="App picker">
  <img src="docs/screenshots/zh_dark.png" width="240" alt="Main screen in Chinese, dark theme">
</p>

## Why

When an app starts a voice call, Android moves the headset to its call profile so it can use the headset mic. Audio then drops to narrowband, mono call quality, and in-game sound turns muddy at the same time. Most headset mics are also worse than the phone's own. MicBypass keeps the headset on A2DP for the apps you choose and records from the phone mic.

## Features

- **Per-app takeover.** Only the apps you pick are affected, such as VoIP, voice chat or games. Cellular calls are never touched.
- **Xposed mode (recommended).** An LSPosed module scoped to System Framework makes two changes, but only while an A2DP device is connected:
  - It drops the target app's route requests (`startBluetoothSco`, `setSpeakerphoneOn`, `setCommunicationDevice`) to SCO, LE Audio, speaker or earpiece.
  - It keeps the audio policy in normal mode, so call audio stays on A2DP.

  Nothing is injected into the target apps.
- **Regular mode.** Works without LSPosed. It disconnects the headset's HFP profile while a selected app is in use and restores it afterwards. Apps that force the speaker on their own, such as QQ, may still escape it.
- **Call volume, 10–500%.** Adjusts the target app's call track directly. Above 100%, a limiter-backed loudness enhancer adds digital gain.
- **Media ducking in calls.** Lowers music and game audio during a call, including new players such as the next short video, and restores it after hang-up.
- **Preferred devices.** Optionally pins the recording input and media output devices. Needs the system module.
- **Diagnostics.** Generates a one-tap report that you can copy, share or save to Downloads.
- **English and Simplified Chinese.** On Android 13+ you can set the app language separately from the system.
- **No network access.** The app does not request the `INTERNET` permission.

## Requirements

| | Xposed mode | Regular mode |
| --- | --- | --- |
| Android | 12–17 (API 31–37) | 10–17 (API 29–37) |
| Root | Magisk, KernelSU or APatch | Magisk, KernelSU or APatch |
| Framework | LSPosed or a compatible fork (API 93+) | — |
| System module | Optional, only for preferred devices | Required |

The system module is built and installed from inside the app. It places MicBypass in `/system/priv-app` together with a `privapp-permissions` allowlist.

KernelSU 3.x only mounts module files when a metamodule is installed. Without one, the module mounts its own files at boot. If that fails too, the app asks you to install a metamodule such as meta-overlayfs.

## Setup

**Xposed mode**

1. Install the APK.
2. In LSPosed, enable MicBypass with the **System Framework** scope, then reboot.
3. Open MicBypass, choose the apps to take over, and turn it on.

**Regular mode**

1. Open **Advanced → System module → Install**, then reboot.
2. Switch to **Regular**, choose the apps, and turn it on.

## How it works

| Piece | What it does |
| --- | --- |
| `AudioDeviceBroker.setCommunicationRouteForClient` | Drops the requested device for target UIDs while A2DP is connected. The system then routes by its default rules: no SCO link, and A2DP is not paused. |
| `AudioSystem.setPhoneState` (Java adapter and native layer) | Rewrites `MODE_IN_COMMUNICATION` to `MODE_NORMAL` for target UIDs. AOSP removes A2DP from the phone strategy while in a call, so this keeps call audio on A2DP. |
| `PlayerProxy.setVolume` and `LoudnessEnhancer` | Apply call volume to the target's voice-communication tracks only. |
| `VolumeShaper` | Ducks media and game players during a call and ramps them back to 100% afterwards. |
| `BluetoothHeadset` connection policy | Regular mode only: sets HFP to `FORBIDDEN` while a target app is active. The original policy is saved to disk first and restored later. |

App ↔ hook configuration uses an ordered broadcast protected by a signature permission. The hook replies with its status, which the app shows.

## Safety

- Every callback inside `system_server` swallows its own errors and lets the original call through. The worst case is that MicBypass stops working; the system stays up.
- The communication strategy's preferred device is never changed. On some ROMs, changing it crashes Telecom repeatedly.
- **Crash guard.** Before a risky operation, MicBypass writes a marker to disk. If the system dies within 20 seconds of that operation, the feature is switched off automatically at the next start.
- **Mount order.** The module's fallback mount script exposes the APK only after the permission allowlist is visible in `/system`. Any failed step is rolled back.
- Turn MicBypass off before removing the system module, so that headset policies changed by Regular mode are restored.

## Limitations

- Takeover only applies while an A2DP output is connected.
- Unplugging or powering off the headset in the middle of a taken-over call has no special handling. From that point the app's own routing decides where the sound goes.
- Gain above 100% applies to the whole audio session. If an app plays voice and other sounds in the same session, both get louder.
- In Regular mode, headsets that only support LE Audio are not handled.
- Work profiles and secondary users share the primary user's configuration.

## Build

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
```

Toolchain: AGP 9.5.3, Gradle 9.9.3, Kotlin 2.4.21, JDK 17 target. Requires compileSdk 37 and targetSdk 37; minSdk is 29.

Release builds are signed with the debug key until you set up your own signing config. The APK inside the system module must have the same signature as the installed app.

## Third-party

The UI uses [Barlow Semi Condensed](https://github.com/jpt/barlow), licensed under the SIL Open Font License 1.1 ([licenses/Barlow-OFL.txt](licenses/Barlow-OFL.txt)).

## License

[MIT](LICENSE)

## Disclaimer

MicBypass changes system audio and Bluetooth behaviour with root access. Use it at your own risk.
