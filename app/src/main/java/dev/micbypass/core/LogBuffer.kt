package dev.micbypass.core

data class LogLine(val time: String, val message: String, val count: Int = 1) {
    override fun toString() = "$time  $message" + if (count > 1) "  ×$count" else ""
}

object LogBuffer {
    /** 新行在前；与最新一行相同的消息只累加计数，避免每次轮询重复刷屏。 */
    fun append(lines: List<LogLine>, time: String, message: String, max: Int): List<LogLine> {
        val head = lines.firstOrNull()
        return if (head != null && head.message == message) {
            listOf(head.copy(time = time, count = head.count + 1)) + lines.drop(1)
        } else {
            (listOf(LogLine(time, message)) + lines).take(max)
        }
    }
}
