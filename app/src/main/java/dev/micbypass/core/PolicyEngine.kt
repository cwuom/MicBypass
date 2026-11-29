package dev.micbypass.core

object PolicyEngine {
    // AudioManager.MODE_*，在纯 JVM 单测里不能引用 android.jar 常量
    const val MODE_NORMAL = 0
    const val MODE_RINGTONE = 1
    const val MODE_IN_CALL = 2
    const val MODE_IN_COMMUNICATION = 3
    const val MODE_CALL_SCREENING = 4
    const val MODE_CALL_REDIRECT = 5
    const val MODE_COMMUNICATION_REDIRECT = 6

    /** 运营商电话（含响铃、筛选、转接）。VoIP 的 MODE_IN_COMMUNICATION 不算，正是要屏蔽的场景。 */
    fun isTelephonyMode(mode: Int): Boolean = mode == MODE_RINGTONE ||
        mode == MODE_IN_CALL ||
        mode == MODE_CALL_SCREENING ||
        mode == MODE_CALL_REDIRECT

    /** 响铃、电话、网络通话期间都不允许切换模式：切换会让 hook 与耳机通话通道的状态错位。 */
    fun canSwitchMode(audioMode: Int): Boolean = audioMode == MODE_NORMAL

    fun isTargetActive(config: Config, snapshot: Snapshot): Boolean {
        if (config.targetApps.isEmpty()) return false
        val fg = snapshot.foregroundPackage
        if (fg != null && fg in config.targetApps) return true
        return snapshot.recordingPackages.any { it in config.targetApps }
    }

    /** 常规模式下目标应用在用时，切断所有已配对耳机的通话通道；Xposed 模式由 hook 处理，不切断。 */
    fun desiredBlocks(config: Config, snapshot: Snapshot): Set<ProfileKey> {
        if (!config.enabled || config.mode != WorkMode.REGULAR) return emptySet()
        if (config.restoreOnTelephonyCall && isTelephonyMode(snapshot.audioMode)) return emptySet()
        if (!isTargetActive(config, snapshot)) return emptySet()
        return snapshot.bondedAddresses.map { ProfileKey(it, BtProfile.HFP) }.toSet()
    }

    /**
     * 是否把音频策略层的通话状态置回 NORMAL。只针对网络通话（MODE_IN_COMMUNICATION），
     * 且必须已经切断了耳机的通话通道——否则应用会走 SCO，置回 NORMAL 只会让声音错乱。
     * 运营商电话的语音走基带，物理上无法改道 A2DP，绝不介入。
     */
    fun shouldHoldNormalMode(config: Config, audioMode: Int, blockingActive: Boolean, featureAllowed: Boolean): Boolean =
        config.enabled && config.voipKeepA2dp && featureAllowed && blockingActive &&
            audioMode == MODE_IN_COMMUNICATION

    /**
     * 只有常规模式需要常驻服务（识别前台应用并切换耳机通道），或还有待还原的切断。
     * 模块未生效时切换会被系统拒绝，常驻只会白白轮询，等模块生效后由开机广播重新启动。
     */
    fun needsService(config: Config, hasApplied: Boolean, privileged: Boolean): Boolean =
        hasApplied || (privileged && config.enabled && config.mode == WorkMode.REGULAR && config.targetApps.isNotEmpty())

    /**
     * 服务内需要定时轮询的间隔；null 表示纯事件驱动。
     * 常规模式要识别前台应用；Android 12 以下收不到通话模式回调，有切断时慢速轮询以便来电恢复。
     */
    fun pollIntervalMs(config: Config, sdkInt: Int, hasApplied: Boolean): Long? = when {
        config.enabled && config.mode == WorkMode.REGULAR && config.targetApps.isNotEmpty() -> FAST_POLL_MS
        hasApplied && (!config.enabled || sdkInt < 31) -> SLOW_POLL_MS
        else -> null
    }

    const val FAST_POLL_MS = 2_000L
    const val SLOW_POLL_MS = 5_000L

    fun desiredRouting(config: Config): RoutingConfig =
        if (config.enabled) config.routing else RoutingConfig()
}
