package dev.micbypass.core

/** AudioDeviceInfo.TYPE_*，按优先级排列。 */
object DeviceTypes {
    const val BUILTIN_EARPIECE = 1
    const val BUILTIN_SPEAKER = 2
    const val WIRED_HEADSET = 3
    const val WIRED_HEADPHONES = 4
    const val BLUETOOTH_SCO = 7
    const val BLUETOOTH_A2DP = 8
    const val USB_DEVICE = 11
    const val BUILTIN_MIC = 15
    const val USB_HEADSET = 22
    const val BLE_HEADSET = 26
    const val BLE_SPEAKER = 27

    fun forOutput(target: OutputTarget): List<Int> = when (target) {
        OutputTarget.SYSTEM -> emptyList()
        OutputTarget.BLUETOOTH -> listOf(BLUETOOTH_A2DP, BLE_HEADSET, BLE_SPEAKER)
        OutputTarget.SPEAKER -> listOf(BUILTIN_SPEAKER)
        OutputTarget.EARPIECE -> listOf(BUILTIN_EARPIECE)
        OutputTarget.WIRED -> listOf(WIRED_HEADSET, WIRED_HEADPHONES)
        OutputTarget.USB -> listOf(USB_HEADSET, USB_DEVICE)
    }

    fun forInput(target: InputTarget): List<Int> = when (target) {
        InputTarget.SYSTEM -> emptyList()
        InputTarget.BUILTIN_MIC -> listOf(BUILTIN_MIC)
        InputTarget.WIRED_MIC -> listOf(WIRED_HEADSET)
        InputTarget.USB_MIC -> listOf(USB_HEADSET, USB_DEVICE)
    }

    /** 按 [preferred] 的顺序，从当前可用设备类型里挑第一个命中的。 */
    fun pick(preferred: List<Int>, available: List<Int>): Int? = preferred.firstOrNull { it in available }
}
