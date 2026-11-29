package dev.micbypass.core

import org.json.JSONArray
import org.json.JSONObject

/** 配置与“已施加的屏蔽”都存成 JSON 字符串；未知或损坏字段回落为默认值。 */
object ConfigCodec {
    fun encode(config: Config): String = JSONObject().apply {
        put("enabled", config.enabled)
        put("mode", config.mode.name)
        put("restoreOnTelephonyCall", config.restoreOnTelephonyCall)
        put("voipKeepA2dp", config.voipKeepA2dp)
        config.callVolume?.let { put("callVolume", it.toDouble()) }
        config.mediaDuck?.let { put("mediaDuck", it.toDouble()) }
        put("targetApps", JSONArray(config.targetApps.sorted()))
        put("routing", JSONObject().apply {
            put("mediaOutput", config.routing.mediaOutput.name)
            put("input", config.routing.input.name)
        })
    }.toString()

    fun decode(json: String?): Config {
        if (json.isNullOrBlank()) return Config()
        val root = runCatching { JSONObject(json) }.getOrElse { return Config() }
        val defaults = Config()
        val apps = buildSet {
            val array = root.optJSONArray("targetApps") ?: JSONArray()
            for (i in 0 until array.length()) array.optString(i).takeIf { it.isNotBlank() }?.let(::add)
        }
        val routing = root.optJSONObject("routing")
        // 0.7 及以前用 hookEnabled 表示模式；逐设备的 rules 已废弃，直接忽略
        val legacyMode = if (root.optBoolean("hookEnabled", true)) WorkMode.XPOSED else WorkMode.REGULAR
        return Config(
            enabled = root.optBoolean("enabled", defaults.enabled),
            mode = enumOr(root.optString("mode").takeIf { it.isNotEmpty() }, legacyMode),
            restoreOnTelephonyCall = root.optBoolean("restoreOnTelephonyCall", defaults.restoreOnTelephonyCall),
            voipKeepA2dp = root.optBoolean("voipKeepA2dp", defaults.voipKeepA2dp),
            callVolume = if (root.has("callVolume")) {
                root.optDouble("callVolume").toFloat().takeIf { it in Config.MIN_CALL_VOLUME..Config.MAX_CALL_VOLUME }
            } else {
                null
            },
            mediaDuck = if (root.has("mediaDuck")) root.optDouble("mediaDuck").toFloat().takeIf { it in 0f..1f } else null,
            targetApps = apps,
            routing = RoutingConfig(
                // 旧版本的 communicationOutput 字段直接忽略
                mediaOutput = enumOr(routing?.optString("mediaOutput"), OutputTarget.SYSTEM),
                input = enumOr(routing?.optString("input"), InputTarget.SYSTEM),
            ),
        )
    }

    fun encodeApplied(applied: Map<ProfileKey, Int>): String = JSONArray().apply {
        applied.entries.sortedWith(compareBy({ it.key.address }, { it.key.profile })).forEach { (key, original) ->
            put(JSONObject().apply {
                put("address", key.address)
                put("profile", key.profile.name)
                put("original", original)
            })
        }
    }.toString()

    fun decodeApplied(json: String?): Map<ProfileKey, Int> {
        if (json.isNullOrBlank()) return emptyMap()
        val array = runCatching { JSONArray(json) }.getOrElse { return emptyMap() }
        return buildMap {
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val address = o.optString("address").takeIf { it.isNotBlank() } ?: continue
                val profile = BtProfile.entries.firstOrNull { it.name == o.optString("profile") } ?: continue
                put(ProfileKey(address, profile), o.optInt("original", ConnectionPolicy.UNKNOWN))
            }
        }
    }

    private inline fun <reified T : Enum<T>> enumOr(name: String?, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: fallback
}
