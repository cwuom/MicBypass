package dev.micbypass.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * system_server 内 hook 的判定逻辑，与 Xposed 无关以便单测。
 *
 * 只对用户选中的应用生效，且只在 A2DP 输出在线时生效：
 * - 通信路由请求（startBluetoothSco / setSpeakerphoneOn / setCommunicationDevice）指向
 *   SCO、LE Audio、扬声器或听筒时改为“无请求”，系统按默认规则路由；
 * - AudioService 下发 MODE_IN_COMMUNICATION 时改为 NORMAL，音频策略不再剔除 A2DP。
 */
object HookPolicy {
    const val PER_USER_RANGE = 100_000
    const val MODE_NORMAL = 0
    const val MODE_IN_COMMUNICATION = 3

    /** 应用请求这些通信设备会离开 A2DP：听筒、扬声器、SCO、LE Audio 耳机/音箱。 */
    val INTERCEPTED_ROUTE_TYPES = setOf(
        DeviceTypes.BUILTIN_EARPIECE,
        DeviceTypes.BUILTIN_SPEAKER,
        DeviceTypes.BLUETOOTH_SCO,
        DeviceTypes.BLE_HEADSET,
        DeviceTypes.BLE_SPEAKER,
    )

    /** Process.FIRST_APPLICATION_UID；更小的是 system、phone、bluetooth 等共享系统 uid */
    const val FIRST_APPLICATION_UID = 10_000

    /** 多用户、应用分身的 uid 不同但 appId 相同。 */
    fun appId(uid: Int): Int = uid % PER_USER_RANGE

    /**
     * 系统 uid 永远不算目标：Settings 与 Telecom 共用 android.uid.system，
     * 选中前者不能连运营商电话的路由一起拦掉。
     */
    fun isTarget(config: HookConfig, uid: Int): Boolean =
        config.enabled && uid >= 0 && appId(uid) >= FIRST_APPLICATION_UID && appId(uid) in config.appIds

    /**
     * setCommunicationRouteForClient 的整数参数是 pid 还是 uid：
     * AOSP 12~14 早期是 (IBinder, int pid, AudioDeviceAttributes, int, String)；
     * 14 后期补丁与 15 增加了 boolean isPrivileged，同时改传 uid；16 起改传 AttributionSource。
     */
    fun routeIdIsPid(sdkInt: Int, hasBooleanArg: Boolean): Boolean = sdkInt <= 34 && !hasBooleanArg

    /** 通话中只有接管范围变化才需要延后到挂断；音量比例单独即时生效。 */
    fun sameTargets(a: HookConfig, b: HookConfig): Boolean =
        a.enabled == b.enabled && a.appIds == b.appIds && a.packages == b.packages

    fun shouldDropRoute(config: HookConfig, uid: Int, deviceType: Int?, a2dpConnected: Boolean): Boolean =
        deviceType != null && deviceType in INTERCEPTED_ROUTE_TYPES && a2dpConnected && isTarget(config, uid)

    const val STREAM_VOICE_CALL = 0
    const val STREAM_MUSIC = 3

    /**
     * 接管中的通话何时结束：AudioService 回到 NORMAL 时 uid 为 0；改成运营商电话等其他状态也算结束。
     * 本 hook 把目标应用的 IN_COMMUNICATION 改写成 NORMAL 时，下一层看到的是“NORMAL + 目标 uid”，那不是结束。
     */
    fun callEnded(config: HookConfig, state: Int, uid: Int): Boolean =
        !(state == MODE_IN_COMMUNICATION && isTarget(config, uid)) && !(state == MODE_NORMAL && isTarget(config, uid))

    /**
     * 耳机支持绝对音量时，听到的响度由耳机音量（即媒体音量）决定，通话音量往往已到顶。
     * 接管通话期间把音量键改为调媒体音量，按键才真正有效。
     */
    fun volumeKeyStream(callActive: Boolean, activeStream: Int, a2dpConnected: Boolean): Int =
        if (callActive && activeStream == STREAM_VOICE_CALL && a2dpConnected) STREAM_MUSIC else activeStream

    /** 通话音量超过 100% 的部分用数字增益补足：20·log10(level) dB，换算成毫贝。 */
    fun boostMillibels(level: Float?): Int {
        if (level == null || level <= 1f) return 0
        val capped = level.coerceAtMost(Config.MAX_CALL_VOLUME)
        return kotlin.math.round(2000.0 * kotlin.math.log10(capped.toDouble())).toInt()
    }

    /**
     * 通话期间要压低的播放：媒体、游戏与未标注用途的声音（含游戏自身的音效、其他应用的音乐）。
     * 通话、铃声、通知、闹钟、导航、无障碍不动。数值为 AudioAttributes.USAGE_*。
     */
    fun shouldDuck(usage: Int): Boolean = usage == USAGE_UNKNOWN || usage == USAGE_MEDIA || usage == USAGE_GAME

    private const val USAGE_UNKNOWN = 0
    private const val USAGE_MEDIA = 1
    private const val USAGE_GAME = 14

    /**
     * 压低是否跳过渐变：通话开始时的首次压低与调整比例都渐变；
     * 通话中途新出现的播放器（刷到下一个视频）必须立即到位，否则会先响一下再降下去。
     */
    fun duckInstantly(previousLevel: Float?, callDuckStarted: Boolean): Boolean =
        previousLevel == null && callDuckStarted

    /** 通话轨道的播放器音量：100% 以内直接缩放，超过部分交给数字增益。 */
    fun playerVolume(level: Float?): Float = (level ?: 1f).coerceIn(Config.MIN_CALL_VOLUME, 1f)

    /** @return 改写后的通话状态；不需要改写时原样返回 */
    fun rewritePhoneState(config: HookConfig, state: Int, uid: Int, a2dpConnected: Boolean): Int =
        if (state == MODE_IN_COMMUNICATION && a2dpConnected && isTarget(config, uid)) MODE_NORMAL else state
}

data class HookConfig(
    val enabled: Boolean = false,
    val appIds: Set<Int> = emptySet(),
    /** 仅用于回报；解析不到 uid 的包名也保留，方便发现“应用未安装/包名不对” */
    val packages: List<String> = emptyList(),
    /** 接管通话时的耳机音量（0~1）；null 表示跟随媒体音量、不做切换 */
    val callVolume: Float? = null,
)

/** hook 通过有序广播回传给应用的状态。 */
data class HookStatus(
    val version: Int,
    val hooks: List<String>,
    val intercepts: Int,
    val events: List<HookEvent>,
    /** hook 实际收到的配置：是否启用、目标应用包名，用于核对下发是否成功 */
    val enabled: Boolean = false,
    val apps: List<String> = emptyList(),
    /** 最近看到的相关调用及判定结果（含未拦截的），远程排查用 */
    val trace: List<String> = emptyList(),
    /** hook 当前使用的通话音量倍数 */
    val callVolume: Float? = null,
    /** hook 当前使用的媒体压低比例 */
    val mediaDuck: Float? = null,
    /** 通话中收到了配置改动，将在通话结束后生效 */
    val deferred: Boolean = false,
    /** 有正在被接管的通话 */
    val inCall: Boolean = false,
) {
    fun encode(): String = JSONObject().apply {
        put("v", version)
        put("hooks", JSONArray(hooks))
        put("intercepts", intercepts)
        put("events", JSONArray(events.map { it.toJson() }))
        put("enabled", enabled)
        put("apps", JSONArray(apps))
        put("trace", JSONArray(trace))
        callVolume?.let { put("callVolume", it.toDouble()) }
        mediaDuck?.let { put("mediaDuck", it.toDouble()) }
        put("deferred", deferred)
        put("inCall", inCall)
    }.toString()

    companion object {
        fun decode(json: String?): HookStatus? {
            if (json.isNullOrBlank()) return null
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
            fun list(key: String) = o.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
            return HookStatus(
                version = o.optInt("v"),
                hooks = list("hooks"),
                intercepts = o.optInt("intercepts"),
                events = o.optJSONArray("events")?.let { a -> (0 until a.length()).mapNotNull { HookEvent.fromJson(a.opt(it)) } }.orEmpty(),
                enabled = o.optBoolean("enabled"),
                apps = list("apps"),
                trace = list("trace"),
                callVolume = if (o.has("callVolume")) o.optDouble("callVolume").toFloat() else null,
                mediaDuck = if (o.has("mediaDuck")) o.optDouble("mediaDuck").toFloat() else null,
                deferred = o.optBoolean("deferred"),
                inCall = o.optBoolean("inCall"),
            )
        }
    }
}

object HookProtocol {
    const val VERSION = 7
    const val ACTION = "dev.micbypass.action.HOOK"
    const val PERMISSION = "dev.micbypass.permission.HOOK_CONTROL"
    const val EXTRA_ENABLED = "enabled"
    const val EXTRA_PACKAGES = "packages"

    /** 浮点 0~1；缺省或负数表示跟随媒体音量 */
    const val EXTRA_CALL_VOLUME = "callVolume"

    /** 浮点 0~1；缺省或负数表示不压低 */
    const val EXTRA_MEDIA_DUCK = "mediaDuck"

    /** 结果码：hook 已收到并应用配置 */
    const val RESULT_OK = 1
}
