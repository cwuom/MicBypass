package dev.micbypass.system

import java.io.InputStream
import java.util.concurrent.TimeUnit

object RootShell {
    /** 单路输出上限：诊断脚本最多几十 KB，失控的命令不能把内存吃满 */
    private const val MAX_OUTPUT = 256 * 1024

    data class Result(val code: Int, val out: String, val err: String) {
        val ok get() = code == 0
    }

    /** 阻塞调用，必须在 IO 线程执行。 */
    fun exec(command: String, timeoutSeconds: Long = 60): Result {
        val process = try {
            ProcessBuilder("su", "-c", command).start()
        } catch (e: Exception) {
            return Result(-1, "", e.message ?: e.javaClass.simpleName)
        }
        val out = Collector()
        val err = Collector()
        val readers = listOf(reader(process.inputStream, out), reader(process.errorStream, err))
        try {
            runCatching { process.outputStream.close() }
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                process.waitFor(2, TimeUnit.SECONDS)
            }
            readers.forEach { it.join(1000) }
            return if (finished) {
                Result(process.exitValue(), out.text().trim(), err.text().trim())
            } else {
                Result(-1, out.text().trim(), "timeout after ${timeoutSeconds}s")
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            process.destroyForcibly()
            return Result(-1, out.text().trim(), "interrupted")
        } finally {
            // 子进程若把管道继承给了后台进程，读线程会一直阻塞；关掉流让它们立即结束
            runCatching { process.inputStream.close() }
            runCatching { process.errorStream.close() }
            if (process.isAlive) process.destroyForcibly()
        }
    }

    fun available(): Boolean = exec("id -u", 15).let { it.ok && it.out.trim() == "0" }

    private fun reader(stream: InputStream, sink: Collector) = Thread {
        try {
            stream.bufferedReader().forEachLine { sink.append(it) }
        } catch (_: Exception) {
            // 流被关闭或进程被杀，已读到的内容保留
        }
    }.apply {
        isDaemon = true
        start()
    }

    private class Collector {
        private val buf = StringBuilder()

        @Synchronized
        fun append(line: String) {
            if (buf.length < MAX_OUTPUT) buf.append(line.take(MAX_OUTPUT - buf.length)).append('\n')
        }

        @Synchronized
        fun text(): String = buf.toString()
    }
}
