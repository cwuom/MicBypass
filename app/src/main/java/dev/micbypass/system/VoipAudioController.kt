package dev.micbypass.system

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Process
import dev.micbypass.R
import dev.micbypass.core.DeviceTypes

/**
 * 网络通话时让音频策略层认为“没有在通话”。
 *
 * AOSP Engine 在 isInCall()（含 MODE_IN_COMMUNICATION）时会把 A2DP 从通话策略里剔除，
 * 并把媒体、提示音也并入通话策略，所以切断 HFP 后声音只能落到听筒或扬声器。
 * 这里在 AudioService 已切到 MODE_IN_COMMUNICATION 之后，直接把 audiopolicy 的通话状态置回 NORMAL：
 * 通话声音按默认规则回到 A2DP，麦克风因 HFP 已断而使用手机麦克风。AudioService 自身的 mode 不变，
 * 应用看到的仍是通话模式。
 *
 * 释放时调用 AudioManager.setMode(NORMAL)：持有 MODIFY_PHONE_STATE 的调用方会触发
 * AudioService 以 force 重新下发真实的通话状态与所属 uid，不会影响通话应用自己的 mode。
 */
@SuppressLint("PrivateApi") // AudioSystem.setPhoneState 是隐藏 API，经 HiddenApiBypass 放开
class VoipAudioController(private val context: Context) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val audioSystem = runCatching { Class.forName("android.media.AudioSystem") }.getOrNull()

    @Volatile
    var holding = false
        private set
    private var lastHoldAt = 0L

    val supported: Boolean
        get() = audioSystem != null && setPhoneStateMethod() != null

    /** @param force 已在保持中但检测到被系统改回时重新下发 */
    fun hold(ownerUid: Int, nowMs: Long, force: Boolean = false): Boolean {
        if (holding && !force) return true
        // 被改回后的重试做节流，避免反复触发 HAL setMode
        if (holding && nowMs - lastHoldAt < REASSERT_INTERVAL_MS) return true
        val status = callSetPhoneState(AudioManager.MODE_NORMAL, ownerUid)
        lastHoldAt = nowMs
        return if (status == 0) {
            if (!holding) EventLog.add(context.getString(R.string.log_voip_hold))
            holding = true
            true
        } else {
            EventLog.add(context.getString(R.string.log_set_phone_state_failed, status.toString()))
            false
        }
    }

    fun release() {
        if (!holding) return
        holding = false
        // 只在仍处于通话模式时需要让 AudioService 重新下发；已回到 NORMAL 说明它已同步
        if (am.mode != AudioManager.MODE_NORMAL) am.mode = AudioManager.MODE_NORMAL
        EventLog.add(context.getString(R.string.log_voip_release))
    }

    /** API 31+ 查询通话声音当前实际输出到哪些设备，用来验证与提示；更早版本返回 null。 */
    fun callOutputTypes(): List<Int>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).build()
        val list = Reflect.call(am, "getDevicesForAttributes", AudioAttributes::class.java to attrs).getOrNull() as? List<*>
            ?: return null
        return list.mapNotNull { d -> d?.let { Reflect.call(it, "getType").getOrNull() as? Int } }
    }

    fun isOnA2dp(types: List<Int>?): Boolean? = types?.let { it.any { t -> t == DeviceTypes.BLUETOOTH_A2DP } }

    /** 正在进行网络通话的应用 uid；拿不到时退回本应用 uid（NORMAL 状态下 uid 不参与采集策略）。 */
    fun voipUid(): Int {
        val recording = am.activeRecordingConfigurations.firstOrNull {
            it.clientAudioSource == MediaRecorder.AudioSource.VOICE_COMMUNICATION
        }?.let { Reflect.call(it, "getClientUid").getOrNull() as? Int }
        if (recording != null) return recording
        val playing = am.activePlaybackConfigurations.firstOrNull {
            it.audioAttributes.usage == AudioAttributes.USAGE_VOICE_COMMUNICATION
        }?.let { Reflect.call(it, "getClientUid").getOrNull() as? Int }
        return playing ?: Process.myUid()
    }

    private fun setPhoneStateMethod() = audioSystem?.let {
        Reflect.method(it, "setPhoneState", Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
            ?: Reflect.method(it, "setPhoneState", Int::class.javaPrimitiveType!!)
    }

    private fun callSetPhoneState(mode: Int, uid: Int): Int {
        val m = setPhoneStateMethod() ?: return -1
        return runCatching {
            (if (m.parameterTypes.size == 2) m.invoke(null, mode, uid) else m.invoke(null, mode)) as Int
        }.getOrElse {
            EventLog.add(context.getString(R.string.log_set_phone_state_failed, it.javaClass.simpleName))
            -1
        }
    }

    private companion object {
        const val REASSERT_INTERVAL_MS = 5_000L
    }
}
