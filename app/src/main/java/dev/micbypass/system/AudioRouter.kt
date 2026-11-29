package dev.micbypass.system

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import dev.micbypass.R
import dev.micbypass.core.DeviceTypes
import dev.micbypass.core.RoutingConfig
import androidx.core.content.edit

/**
 * 通过 MODIFY_AUDIO_ROUTING 系统 API 设置首选设备：
 * - 输出：AudioManager.setPreferredDeviceForStrategy（按 AudioProductStrategy）
 * - 输入：AudioManager.setPreferredDeviceForCapturePreset（API 31+）
 * 只清理自己设过的槽位，避免清掉 AudioDeviceBroker 为别的应用设置的通信设备。
 */
// 设计如此：作为 priv-app 通过反射调用 @SystemApi，SDK 里不可见；方法缺失时按“不支持”降级
@SuppressLint("PrivateApi")
class AudioRouter(private val context: Context, private val prefs: SharedPreferences) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val strategyClass = runCatching { Class.forName("android.media.audiopolicy.AudioProductStrategy") }.getOrNull()
    private val attrsClass = runCatching { Class.forName("android.media.AudioDeviceAttributes") }.getOrNull()
    private val lastApplied = HashMap<String, Int?>()

    val supportsOutput: Boolean = strategyClass != null && attrsClass != null &&
        Reflect.has(AudioManager::class.java, "setPreferredDeviceForStrategy", strategyClass, attrsClass)
    val supportsInput: Boolean = attrsClass != null &&
        Reflect.has(AudioManager::class.java, "setPreferredDeviceForCapturePreset", Int::class.javaPrimitiveType!!, attrsClass)

    init {
        // 旧版本可能设过通信策略的首选设备；系统重启后它已失效，只清理记录，绝不再调用系统接口
        val owned = prefs.getStringSet(KEY_OWNED, emptySet()).orEmpty()
        if (LEGACY_SLOT_COMM in owned) prefs.edit { putStringSet(KEY_OWNED, owned - LEGACY_SLOT_COMM) }
    }

    fun apply(routing: RoutingConfig) {
        if (supportsOutput) applyOutput(SLOT_MEDIA, AudioAttributes.USAGE_MEDIA, DeviceTypes.forOutput(routing.mediaOutput))
        if (supportsInput) applyInput(DeviceTypes.forInput(routing.input))
    }

    fun clearAll() = apply(RoutingConfig())

    private fun applyOutput(slot: String, usage: Int, types: List<Int>) {
        val strategy = strategyFor(usage) ?: return
        val device = pickDevice(AudioManager.GET_DEVICES_OUTPUTS, types)
        update(slot, device) { attrs ->
            if (attrs != null) {
                Reflect.call(am, "setPreferredDeviceForStrategy", strategyClass!! to strategy, attrsClass!! to attrs)
            } else {
                Reflect.call(am, "removePreferredDeviceForStrategy", strategyClass!! to strategy)
            }
        }
    }

    private fun applyInput(types: List<Int>) {
        val device = pickDevice(AudioManager.GET_DEVICES_INPUTS, types)
        update(SLOT_INPUT, device) { attrs ->
            CAPTURE_PRESETS.map { preset ->
                if (attrs != null) {
                    Reflect.call(am, "setPreferredDeviceForCapturePreset", Int::class.javaPrimitiveType!! to preset, attrsClass!! to attrs)
                } else {
                    Reflect.call(am, "clearPreferredDevicesForCapturePreset", Int::class.javaPrimitiveType!! to preset)
                }
            }.firstOrNull { it.isFailure || it.getOrNull() == false } ?: Result.success(true)
        }
    }

    private inline fun update(slot: String, device: AudioDeviceInfo?, block: (Any?) -> Result<Any?>) {
        val id = device?.id
        if (slot in lastApplied && lastApplied[slot] == id) return
        val owned = prefs.getStringSet(KEY_OWNED, emptySet()).orEmpty()
        // 没设过且目标是“跟随系统”时什么都不做
        if (device == null && slot !in owned) {
            lastApplied[slot] = null
            return
        }
        val attrs = device?.let { d -> runCatching { attrsClass!!.getConstructor(AudioDeviceInfo::class.java).newInstance(d) }.getOrNull() }
        if (device != null && attrs == null) return
        // 写入前先认领：录音有 6 个预设，部分成功部分失败时，切回“跟随系统”也要能把成功的那些清掉
        if (device != null && slot !in owned) prefs.edit { putStringSet(KEY_OWNED, owned + slot) }
        // 系统接口返回 false 表示拒绝，不能当成功缓存，否则同一设备不会再重试
        block(attrs)
            .mapCatching { check(it != false) { "rejected" } }
            .onSuccess {
                lastApplied[slot] = id
                prefs.edit { putStringSet(KEY_OWNED, if (device != null) owned + slot else owned - slot) }
                EventLog.add(
                    if (device != null) {
                        context.getString(R.string.log_route_set, slot, "${Labels.device(context, device.type)}(${device.productName})")
                    } else {
                        context.getString(R.string.log_route_reset, slot)
                    },
                )
            }
            .onFailure { EventLog.add(context.getString(R.string.log_route_failed, slot, "${it.javaClass.simpleName} ${it.message.orEmpty()}".trim())) }
    }

    private fun strategyFor(usage: Int): Any? {
        val attributes = AudioAttributes.Builder().setUsage(usage).build()
        val strategies = runCatching {
            Reflect.method(AudioManager::class.java, "getAudioProductStrategies")?.invoke(null) as? List<*>
        }.getOrNull().orEmpty()
        return strategies.firstOrNull { s ->
            s != null && Reflect.call(s, "supportsAudioAttributes", AudioAttributes::class.java to attributes)
                .getOrNull() == true
        }
    }

    private fun pickDevice(flag: Int, types: List<Int>): AudioDeviceInfo? {
        if (types.isEmpty()) return null
        val devices = am.getDevices(flag)
        val type = DeviceTypes.pick(types, devices.map { it.type }) ?: return null
        return devices.first { it.type == type }
    }

    companion object {
        const val SLOT_MEDIA = "media"
        const val SLOT_INPUT = "input"
        private const val LEGACY_SLOT_COMM = "comm"
        private const val KEY_OWNED = "router_owned_slots"

        // MediaRecorder.AudioSource：MIC, CAMCORDER, VOICE_RECOGNITION, VOICE_COMMUNICATION, UNPROCESSED, VOICE_PERFORMANCE
        private val CAPTURE_PRESETS = listOf(1, 5, 6, 7, 9, 10)
    }
}
