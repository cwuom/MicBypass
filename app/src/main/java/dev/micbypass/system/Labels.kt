package dev.micbypass.system

import android.content.Context
import dev.micbypass.R
import dev.micbypass.core.DeviceTypes
import dev.micbypass.core.HookEvent
import dev.micbypass.core.RiskyFeature

/** 把系统常量、hook 结构化事件渲染成当前语言的文字；界面与诊断报告共用。 */
object Labels {
    fun device(context: Context, type: Int?): String = when (type) {
        DeviceTypes.BUILTIN_EARPIECE -> context.getString(R.string.device_earpiece)
        DeviceTypes.BUILTIN_SPEAKER -> context.getString(R.string.device_speaker)
        DeviceTypes.WIRED_HEADSET -> context.getString(R.string.device_wired_headset)
        DeviceTypes.WIRED_HEADPHONES -> context.getString(R.string.device_wired_headphones)
        DeviceTypes.BLUETOOTH_SCO -> context.getString(R.string.device_sco)
        DeviceTypes.BLUETOOTH_A2DP -> context.getString(R.string.device_a2dp)
        DeviceTypes.USB_DEVICE -> context.getString(R.string.device_usb)
        DeviceTypes.BUILTIN_MIC -> context.getString(R.string.device_builtin_mic)
        DeviceTypes.USB_HEADSET -> context.getString(R.string.device_usb_headset)
        DeviceTypes.BLE_HEADSET -> context.getString(R.string.device_ble_headset)
        DeviceTypes.BLE_SPEAKER -> context.getString(R.string.device_ble_speaker)
        else -> "type=$type"
    }

    fun audioMode(context: Context, mode: Int): String {
        val names = context.resources.getStringArray(R.array.audio_modes)
        return names.getOrNull(mode) ?: mode.toString()
    }

    fun feature(context: Context, feature: RiskyFeature): String = when (feature) {
        RiskyFeature.VOIP_A2DP -> context.getString(R.string.feature_voip_a2dp)
    }

    /** @param appLabel 包名 → 应用名，阻塞调用方自行决定线程 */
    fun event(context: Context, e: HookEvent, appLabel: (String) -> String = { it }): String {
        val text = when (e.kind) {
            HookEvent.Kind.ROUTE -> context.getString(
                R.string.event_route,
                appLabel(e.pkg.orEmpty()),
                device(context, e.device),
                e.source ?: "?",
            )
            HookEvent.Kind.CALL -> context.getString(R.string.event_call, appLabel(e.pkg.orEmpty()))
            HookEvent.Kind.RAW -> e.raw.orEmpty()
        }
        return if (e.count > 1) "$text ×${e.count}" else text
    }

    /** 诊断报告用：带时间戳 */
    fun eventLine(context: Context, e: HookEvent): String =
        listOf(e.time, event(context, e)).filter { it.isNotEmpty() }.joinToString("  ")
}
