package dev.micbypass.core

/** 会改动系统音频状态、可能触发 ROM 崩溃的功能。 */
enum class RiskyFeature {
    VOIP_A2DP,
}

data class Armed(val feature: RiskyFeature, val armedAtMs: Long)

/**
 * 崩溃保护：执行风险操作前落盘一个标记，系统稳定运行 [STABLE_MS] 后再清除。
 * 标记在新进程启动时仍然存在，就说明上次在稳定期内连同本应用一起死掉了
 * （system_server 崩溃、软重启或整机重启），该功能会被自动关闭，避免开机循环。
 */
object Safety {
    const val STABLE_MS = 20_000L

    fun crashed(armedAtStartup: Armed?): RiskyFeature? = armedAtStartup?.feature

    fun canDisarm(armed: Armed?, nowMs: Long): Boolean = armed != null && nowMs - armed.armedAtMs >= STABLE_MS

    /** 关闭出事的功能，其余设置保持不变。 */
    fun disable(config: Config, feature: RiskyFeature): Config = when (feature) {
        RiskyFeature.VOIP_A2DP -> config.copy(voipKeepA2dp = false)
    }
}
