package dev.micbypass.core

/** 蓝牙中承载“耳机麦克风”的 profile；id 与 BluetoothProfile 常量一致。 */
enum class BtProfile(val id: Int, val label: String) {
    HFP(1, "HFP/HSP"),
    LE_AUDIO(22, "LE Audio"),
}

/**
 * XPOSED：LSPosed 在 system_server 内拦截选中应用的路由请求，耳机通话通道保持连接（推荐）。
 * REGULAR：不依赖 LSPosed，选中的应用使用时切断已配对耳机的通话通道（HFP），离开后恢复；
 *   对会自己切到扬声器的应用（如 QQ）可能无效。
 */
enum class WorkMode { XPOSED, REGULAR }

enum class OutputTarget { SYSTEM, BLUETOOTH, SPEAKER, EARPIECE, WIRED, USB }

enum class InputTarget { SYSTEM, BUILTIN_MIC, WIRED_MIC, USB_MIC }

/**
 * 不提供“通话输出”：AOSP 在通话状态下会先从通话策略里剔除 A2DP 再看首选设备，
 * 强行把通信策略首选设成 A2DP 不会生效，在部分 ROM 上还会让系统崩溃重启。
 * 通话保持 A2DP 改由 [Config.voipKeepA2dp] 实现。
 */
data class RoutingConfig(
    val mediaOutput: OutputTarget = OutputTarget.SYSTEM,
    val input: InputTarget = InputTarget.SYSTEM,
)

data class Config(
    val enabled: Boolean = false,
    val mode: WorkMode = WorkMode.XPOSED,
    val targetApps: Set<String> = emptySet(),
    val routing: RoutingConfig = RoutingConfig(),
    /** 常规模式：来电时临时恢复耳机通话通道（运营商电话无法走 A2DP） */
    val restoreOnTelephonyCall: Boolean = true,
    /** 常规模式：网络通话时把音频策略层的通话状态置回 NORMAL，使通话声音继续走 A2DP */
    val voipKeepA2dp: Boolean = true,
    /**
     * Xposed 模式：接管通话的音量相对原声的倍数（[MIN_CALL_VOLUME]~[MAX_CALL_VOLUME]），
     * 由 hook 直接作用在通话播放轨道上。null 表示不调整（100%）。
     */
    val callVolume: Float? = null,
    /** Xposed 模式：接管通话期间媒体、游戏声音压低到的比例（0~1）；null 表示不压低 */
    val mediaDuck: Float? = null,
) {
    val hookEnabled: Boolean get() = mode == WorkMode.XPOSED

    companion object {
        const val MIN_CALL_VOLUME = 0.1f
        // 500% ≈ +14 dB，由带限幅的响度增强实现，不会削波但会明显压缩动态
        const val MAX_CALL_VOLUME = 5f
    }
}

data class ProfileKey(val address: String, val profile: BtProfile)

/** 一次决策所需的运行时观测值。 */
data class Snapshot(
    val foregroundPackage: String?,
    val recordingPackages: Set<String>,
    val audioMode: Int,
    val bondedAddresses: Set<String>,
)
