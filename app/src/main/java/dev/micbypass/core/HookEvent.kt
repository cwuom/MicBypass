package dev.micbypass.core

import org.json.JSONObject

/**
 * hook 记录的用户可见事件。hook 运行在 system_server，拿不到应用的语言设置，
 * 所以只回传结构化字段，由应用按当前语言渲染；旧版 hook 回传的纯文本放在 [raw]。
 */
data class HookEvent(
    val time: String,
    val kind: Kind,
    val pkg: String? = null,
    /** AudioDeviceInfo.TYPE_*，仅 [Kind.ROUTE] */
    val device: Int? = null,
    /** 触发拦截的 API，如 setSpeakerphoneOn(true) */
    val source: String? = null,
    val count: Int = 1,
    val raw: String? = null,
) {
    enum class Kind(val code: String) {
        /** 拦截了一次通信设备切换 */
        ROUTE("route"),

        /** 目标应用进入通话，音频策略保持 NORMAL */
        CALL("call"),
        RAW("raw"),
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("t", time)
        put("k", kind.code)
        pkg?.let { put("p", it) }
        device?.let { put("d", it) }
        source?.let { put("s", it) }
        put("n", count)
        raw?.let { put("r", it) }
    }

    companion object {
        private const val SEP = '\u001F'

        /** hook 用 LogBuffer 按消息文本合并重复事件，这里把字段拼成一个可还原的键。 */
        fun key(kind: Kind, pkg: String, device: Int? = null, source: String? = null): String =
            listOf(kind.code, pkg, device?.toString().orEmpty(), source.orEmpty()).joinToString(SEP.toString())

        fun fromLine(line: LogLine): HookEvent {
            val parts = line.message.split(SEP)
            val kind = Kind.entries.firstOrNull { it.code == parts.firstOrNull() }
            if (kind == null || kind == Kind.RAW || parts.size != 4) {
                return HookEvent(line.time, Kind.RAW, count = line.count, raw = line.message)
            }
            return HookEvent(line.time, kind, parts[1], parts[2].toIntOrNull(), parts[3].ifEmpty { null }, line.count)
        }

        /** v6 及更早的 hook 回传的是格式化好的字符串。 */
        fun fromJson(value: Any?): HookEvent? = when (value) {
            is JSONObject -> {
                val kind = Kind.entries.firstOrNull { it.code == value.optString("k") } ?: Kind.RAW
                HookEvent(
                    time = value.optString("t"),
                    kind = kind,
                    pkg = value.optString("p").ifEmpty { null },
                    device = if (value.has("d")) value.optInt("d") else null,
                    source = value.optString("s").ifEmpty { null },
                    count = value.optInt("n", 1).coerceAtLeast(1),
                    raw = value.optString("r").ifEmpty { null },
                )
            }
            is String -> HookEvent(time = "", kind = Kind.RAW, raw = value)
            else -> null
        }
    }
}
