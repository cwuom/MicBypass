package dev.micbypass.data

import dev.micbypass.core.ProfileKey
import kotlinx.coroutines.flow.MutableStateFlow

data class RuntimeStatus(
    val serviceRunning: Boolean = false,
    val privileged: Boolean = false,
    val foregroundPackage: String? = null,
    val recordingPackages: Set<String> = emptySet(),
    val audioMode: Int = 0,
    /** 当前通信设备的 AudioDeviceInfo.TYPE_*；API 31 以下只能识别 SCO */
    val communicationType: Int? = null,
    /** 网络通话中通话声音实际输出到的设备类型 */
    val callOutputTypes: List<Int>? = null,
    /** 是否正把音频策略层通话状态保持为 NORMAL */
    val holdingNormal: Boolean = false,
    /** LSPosed hook 回传的状态；null 表示未激活 */
    val hook: dev.micbypass.core.HookStatus? = null,
    val blocked: Set<ProfileKey> = emptySet(),
    val pending: Set<ProfileKey> = emptySet(),
)

object Runtime {
    val status = MutableStateFlow(RuntimeStatus())
}
