package dev.micbypass.core

import org.junit.Assert.assertEquals
import org.junit.Test

class LogBufferTest {
    @Test
    fun repeatedMessageIncrementsCountInsteadOfFlooding() {
        var lines = emptyList<LogLine>()
        repeat(5) { lines = LogBuffer.append(lines, "17:18:2$it", "✗ setConnectionPolicy 失败", 10) }
        assertEquals(1, lines.size)
        assertEquals(5, lines.first().count)
        assertEquals("17:18:24  ✗ setConnectionPolicy 失败  ×5", lines.first().toString())
    }

    @Test
    fun differentMessagesArePrependedAndCapped() {
        var lines = emptyList<LogLine>()
        listOf("a", "b", "c", "d").forEach { lines = LogBuffer.append(lines, "t", it, 3) }
        assertEquals(listOf("d", "c", "b"), lines.map { it.message })
    }
}
