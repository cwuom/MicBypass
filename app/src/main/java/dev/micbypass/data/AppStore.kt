package dev.micbypass.data

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.micbypass.core.Armed
import dev.micbypass.core.Config
import dev.micbypass.core.ConfigCodec
import dev.micbypass.core.ProfileKey
import dev.micbypass.core.RiskyFeature
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class AppStore(context: Context) {
    val prefs: SharedPreferences = context.getSharedPreferences("micbypass", Context.MODE_PRIVATE)
    private val _config = MutableStateFlow(ConfigCodec.decode(prefs.getString(KEY_CONFIG, null)))
    val config: StateFlow<Config> = _config

    @Synchronized
    fun update(transform: (Config) -> Config) {
        val next = transform(_config.value)
        if (next == _config.value) return
        prefs.edit { putString(KEY_CONFIG, ConfigCodec.encode(next)) }
        _config.value = next
    }

    /** 已被本应用改成 FORBIDDEN 的 profile，持久化以便崩溃或重启后仍能还原。 */
    @Synchronized
    fun applied(): Map<ProfileKey, Int> = ConfigCodec.decodeApplied(prefs.getString(KEY_APPLIED, null))

    /** 同步落盘：系统可能在屏蔽后立刻杀进程。@return 是否已写入磁盘 */
    @Synchronized
    @SuppressLint("UseKtx") // KTX 的 edit(commit = true) 丢弃 commit() 的结果，调用方需要据此决定是否继续
    fun setApplied(applied: Map<ProfileKey, Int>): Boolean =
        prefs.edit().putString(KEY_APPLIED, ConfigCodec.encodeApplied(applied)).commit()

    @Synchronized
    fun armed(): Armed? {
        val feature = RiskyFeature.entries.firstOrNull { it.name == prefs.getString(KEY_ARMED, null) } ?: return null
        return Armed(feature, prefs.getLong(KEY_ARMED_AT, 0))
    }

    /** 同步落盘：风险操作可能让整个系统立刻崩溃。@return 是否已写入磁盘 */
    @Synchronized
    @SuppressLint("UseKtx") // KTX 的 edit(commit = true) 丢弃 commit() 的结果，这里必须确认已落盘
    fun arm(feature: RiskyFeature, nowMs: Long): Boolean =
        prefs.edit().putString(KEY_ARMED, feature.name).putLong(KEY_ARMED_AT, nowMs).commit()

    @Synchronized
    fun disarm() {
        prefs.edit(commit = true) { remove(KEY_ARMED).remove(KEY_ARMED_AT) }
    }

    /** 崩溃保护触发后展示给用户的说明，用户确认后清除。 */
    val safetyNotice = MutableStateFlow(prefs.getString(KEY_NOTICE, null))

    fun setSafetyNotice(text: String?) {
        prefs.edit { if (text == null) remove(KEY_NOTICE) else putString(KEY_NOTICE, text) }
        safetyNotice.value = text
    }

    private companion object {
        const val KEY_CONFIG = "config"
        const val KEY_APPLIED = "applied"
        const val KEY_ARMED = "armed_feature"
        const val KEY_ARMED_AT = "armed_at"
        const val KEY_NOTICE = "safety_notice"
    }
}
