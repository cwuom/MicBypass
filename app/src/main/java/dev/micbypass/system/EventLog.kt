package dev.micbypass.system

import dev.micbypass.core.LogBuffer
import dev.micbypass.core.LogLine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 界面“日志”页展示的内存日志，便于在真机上核对每次切换。 */
object EventLog {
    private const val MAX = 300
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.ROOT)
    private val _lines = MutableStateFlow<List<LogLine>>(emptyList())
    val lines: StateFlow<List<LogLine>> = _lines

    fun add(message: String) {
        val time = synchronized(fmt) { fmt.format(Date()) }
        _lines.update { LogBuffer.append(it, time, message, MAX) }
    }

    fun clear() {
        _lines.value = emptyList()
    }

    fun text(): String = _lines.value.joinToString("\n")
}
