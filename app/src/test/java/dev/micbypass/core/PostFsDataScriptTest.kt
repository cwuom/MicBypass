package dev.micbypass.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 在宿主 sh 里实际执行 KernelSU 备用挂载脚本：mount 换成桩函数，/system 换成临时目录。
 * 核心不变量：权限白名单没有在 /system 中可见，就绝不挂载 priv-app。
 */
class PostFsDataScriptTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun run(withAllowlist: Boolean, mountWorks: Boolean): Pair<String, String> {
        val root = tmp.root
        val mod = File(root, "mod").apply { mkdirs() }
        File(mod, "system/priv-app/MicBypass").mkdirs()
        File(mod, "system/priv-app/MicBypass/MicBypass.apk").writeText("apk")
        if (withAllowlist) {
            File(mod, "system/etc/permissions").mkdirs()
            File(mod, "system/etc/permissions/privapp-permissions-dev.micbypass.xml").writeText("<permissions/>")
        }
        File(root, "system/priv-app").mkdirs()
        File(root, "system/etc/permissions").mkdirs()
        val calls = File(root, "calls").apply { writeText("") }
        val log = File(root, "mount.log")
        // 桩：只有 mountWorks 时才把 lowerdir 的内容“挂”到目标目录，模拟挂载成功
        val stubs = """
            CALLS='${calls.path}'
            COPY='${if (mountWorks) "1" else ""}'
            mount() {
              [ "${'$'}2" = overlay ] || return 0
              low=${'$'}{4#lowerdir=}; low=${'$'}{low%%:*}
              eval "dst=\${'$'}{${'$'}#}"
              echo "overlay ${'$'}dst" >> "${'$'}CALLS"
              [ -n "${'$'}COPY" ] && cp -a "${'$'}low/." "${'$'}dst/"
              return 0
            }
            umount() { echo "umount ${'$'}1" >> "${'$'}CALLS"; return 0; }
            chcon() { return 0; }
        """.trimIndent()
        val body = ModuleSpec.POST_FS_DATA
            .substringAfter(": > \"${'$'}LOG\"")
            .replace("dst=/system/", "dst=${root.path}/system/")
        val script = "MODDIR='${mod.path}'\nLOG='${log.path}'\nSTAGE='${root.path}/stage'\n: > \"${'$'}LOG\"\n$stubs\n$body"
        val p = ProcessBuilder("sh", "-c", script).redirectErrorStream(true).start()
        val output = p.inputStream.bufferedReader().readText()
        assertTrue("timeout", p.waitFor(10, TimeUnit.SECONDS))
        assertEquals(output, 0, p.exitValue())
        return calls.readText() to log.readText()
    }

    @Test
    fun missingAllowlistNeverMountsApk() {
        val (calls, log) = run(withAllowlist = false, mountWorks = true)
        assertFalse(calls, calls.contains("priv-app"))
        assertTrue(log, log.contains("RESULT fail /system/priv-app skipped"))
    }

    @Test
    fun invisibleAllowlistIsRolledBackAndApkSkipped() {
        val (calls, log) = run(withAllowlist = true, mountWorks = false)
        assertTrue(calls, calls.contains("umount"))
        assertFalse(calls, calls.contains("priv-app"))
        assertTrue(log, log.contains("RESULT fail /system/priv-app skipped"))
    }

    @Test
    fun visibleAllowlistThenMountsApk() {
        val (calls, log) = run(withAllowlist = true, mountWorks = true)
        assertTrue(calls, calls.lines().first().endsWith("system/etc/permissions"))
        assertTrue(calls, calls.contains("system/priv-app"))
        assertTrue(log, log.contains("RESULT ok") && !log.contains("RESULT fail"))
    }
}
