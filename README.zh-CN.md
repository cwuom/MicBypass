# MicBypass

**语音通话时，让蓝牙耳机保持 A2DP 音质。** MicBypass 拦住选中的应用，不让它们把耳机切到通话 profile（HFP/SCO 或 LE Audio）。耳机继续以媒体音质播放，说话由手机内置麦克风收音。

[English](README.md)

<p>
  <img src="docs/screenshots/zh_dark.png" width="240" alt="主界面（深色）">
  <img src="docs/screenshots/en_main.png" width="240" alt="主界面（英文）">
  <img src="docs/screenshots/en_apps.png" width="240" alt="选择应用">
</p>

## 为什么需要

应用一开始语音通话，Android 就会把耳机切到通话 profile 来使用耳机麦克风。声音随即降成窄带、单声道的通话音质，游戏声音也跟着变糊。而大多数耳机的麦克风还不如手机自带的。MicBypass 让你选中的应用保持 A2DP，改用手机麦克风收音。

## 功能

- **按应用接管**：只影响你选中的应用，如网络通话、语音聊天、游戏。运营商电话绝不介入。
- **Xposed 模式（推荐）**：LSPosed 模块作用于“系统框架”，只在 A2DP 在线时做两件事：
  - 丢弃目标应用切到 SCO、LE Audio、扬声器或听筒的路由请求（`startBluetoothSco`、`setSpeakerphoneOn`、`setCommunicationDevice`）。
  - 让音频策略保持普通模式，通话声音因此留在 A2DP。

  不会注入目标应用。
- **常规模式**：不需要 LSPosed。选中的应用使用期间断开耳机的 HFP，离开后恢复。对 QQ 这类会自己切到扬声器的应用可能无效。
- **通话音量 10%–500%**：直接作用在目标应用的通话轨道上。超过 100% 的部分由带限幅的响度增强提供。
- **通话时压低媒体**：通话中压低音乐和游戏声音，刷到下一个视频时新出现的播放器也会压低，挂断后恢复。
- **首选设备**：可指定录音输入与媒体输出设备，需要系统化模块。
- **诊断**：一键生成报告，可复制、分享或保存到“下载”。
- **中英双语**：Android 13 及以上可单独设置应用语言。
- **不联网**：应用没有申请 `INTERNET` 权限。

## 环境要求

| | Xposed 模式 | 常规模式 |
| --- | --- | --- |
| Android | 12–17（API 31–37） | 10–17（API 29–37） |
| Root | Magisk、KernelSU 或 APatch | Magisk、KernelSU 或 APatch |
| 框架 | LSPosed 或兼容分支（API 93+） | — |
| 系统化模块 | 可选，仅首选设备需要 | 必需 |

系统化模块在应用内生成并安装，会把 MicBypass 放进 `/system/priv-app`，同时写入 `privapp-permissions` 白名单。

KernelSU 3.x 需要装了元模块才会挂载模块文件。没有元模块时，本模块会在开机时自行挂载；仍然失败的话，应用会提示安装元模块（如 meta-overlayfs）。

## 使用

**Xposed 模式**

1. 安装 APK。
2. 在 LSPosed 中启用 MicBypass，作用域选**系统框架**，然后重启。
3. 打开 MicBypass，选择要接管的应用，打开总开关。

**常规模式**

1. 在**高级 → 系统化模块**中点**安装**，然后重启。
2. 切换到**常规**模式，选择应用，打开总开关。

## 原理

| 环节 | 做法 |
| --- | --- |
| `AudioDeviceBroker.setCommunicationRouteForClient` | A2DP 在线时，把目标 UID 请求的设备置空。系统改按默认规则路由，不建立 SCO，也不暂停 A2DP。 |
| `AudioSystem.setPhoneState`（Java 适配层和 native 层） | 把目标 UID 的 `MODE_IN_COMMUNICATION` 改写为 `MODE_NORMAL`。AOSP 在通话状态下会把 A2DP 从通话策略中剔除，改写后通话声音才能留在 A2DP。 |
| `PlayerProxy.setVolume` 与 `LoudnessEnhancer` | 只对目标应用的语音通话轨道调整音量。 |
| `VolumeShaper` | 通话期间压低媒体与游戏播放器，结束后渐变回 100%。 |
| 蓝牙 HFP 连接策略 | 仅常规模式使用：目标应用活跃时设为 `FORBIDDEN`。修改前先把原策略写入磁盘，之后据此还原。 |

应用与 hook 之间用有序广播下发配置，广播受签名级权限保护。hook 会在广播结果里回传自身状态，供界面展示。

## 安全措施

- `system_server` 里的每个回调都会吞掉自身异常并放行原调用。最坏情况是功能失效，系统不受影响。
- 绝不修改通信策略的首选设备。部分 ROM 上改它会让 Telecom 反复崩溃。
- **崩溃保护**：执行风险操作前先在磁盘上写入标记。如果系统在操作后 20 秒内死掉，下次启动时会自动关闭该功能。
- **挂载顺序**：模块的备用挂载脚本只在权限白名单已在 `/system` 中可见后才挂载 APK，任何一步失败都会回滚。
- 移除系统化模块前请先关闭 MicBypass，让常规模式改过的耳机策略还原。

## 已知限制

- 只在有 A2DP 输出在线时生效。
- 接管中的通话进行到一半时拔掉或关闭耳机，不做特殊处理，之后声音去向由应用自身的路由决定。
- 超过 100% 的增益作用于整个音频会话。如果应用在同一会话里同时播放语音和其他声音，两者都会变大。
- 常规模式不处理只支持 LE Audio 的耳机。
- 工作资料与其他用户共用主用户的配置。

## 构建

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
```

工具链：AGP 9.5.3、Gradle 9.9.3、Kotlin 2.4.21，目标 JDK 17。compileSdk、targetSdk 均为 37，minSdk 为 29。

配置自己的签名之前，release 包使用 debug 签名。系统化模块里的 APK 必须与已安装的应用签名一致。

## 第三方资源

界面字体 [Barlow Semi Condensed](https://github.com/jpt/barlow) 以 SIL Open Font License 1.1 授权（[licenses/Barlow-OFL.txt](licenses/Barlow-OFL.txt)）。

## 开源协议

[MIT](LICENSE)

## 免责声明

MicBypass 通过 Root 修改系统的音频与蓝牙行为，使用风险自负。
