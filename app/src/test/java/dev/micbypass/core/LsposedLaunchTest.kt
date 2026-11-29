package dev.micbypass.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class LsposedLaunchTest {
    /** 在临时目录里模拟 /data/adb/modules，真实执行查找脚本。 */
    private fun findIn(setup: (File) -> Unit): String {
        val root = Files.createTempDirectory("modules").toFile()
        try {
            setup(root)
            val script = LsposedLaunch.FIND_MODULE.replace("/data/adb/modules", root.absolutePath)
            val p = ProcessBuilder("sh", "-c", script).redirectErrorStream(true).start()
            assertTrue(p.waitFor(10, TimeUnit.SECONDS))
            return p.inputStream.bufferedReader().readText()
        } finally {
            root.deleteRecursively()
        }
    }

    private fun module(root: File, id: String, name: String, action: Boolean = true, disabled: Boolean = false) {
        File(root, id).apply {
            mkdirs()
            File(this, "module.prop").writeText("id=$id\nname=$name\nversion=v1\n")
            if (action) File(this, "action.sh").writeText("echo hi\n")
            if (disabled) File(this, "disable").writeText("")
        }
    }

    /** 复现真机：LSPosed v2.2.2，模块 id=zygisk_lsposed，action.sh 用拨号暗码。 */
    @Test
    fun findsInstalledLsposedModule() {
        val out = findIn { root ->
            module(root, "aaa_other", "Oh My Keymint")
            module(root, "micbypass", "MicBypass Privileged", action = false)
            module(root, "zygisk_lsposed", "LSPosed")
        }
        assertEquals("zygisk_lsposed", LsposedLaunch.parseModuleId(out))
    }

    @Test
    fun skipsDisabledAndActionlessModules() {
        val out = findIn { root ->
            module(root, "zygisk_vector", "Vector", disabled = true)
            module(root, "lsposed_noaction", "LSPosed", action = false)
        }
        assertNull(LsposedLaunch.parseModuleId(out))
    }

    @Test
    fun commandsMirrorKernelSuThenFallBack() {
        assertEquals(
            listOf(
                "/data/adb/ksud module action 'zygisk_lsposed'",
                "cd '/data/adb/modules/zygisk_lsposed' && MODPATH=\"\$PWD\" sh ./action.sh",
                LsposedLaunch.SECRET_CODE_COMMAND,
            ),
            LsposedLaunch.commands(ModuleSpec.RootManager.KERNELSU, "zygisk_lsposed"),
        )
        // 找不到模块时只发拨号暗码，绝不再直接打开 Shell 的错误报告页面
        assertEquals(listOf(LsposedLaunch.SECRET_CODE_COMMAND), LsposedLaunch.commands(null, null))
        assertFalse(LsposedLaunch.commands(null, null).any { it.contains("BugreportWarningActivity") })
    }

    @Test
    fun rejectsUnsafeModuleIds() {
        assertNull(LsposedLaunch.parseModuleId("zygisk'; reboot; '\n"))
        assertNull(LsposedLaunch.parseModuleId("../../etc"))
        assertEquals(listOf(LsposedLaunch.SECRET_CODE_COMMAND), LsposedLaunch.commands(null, "a b"))
    }

    @Test
    fun detectsAmFailureDespiteZeroExit() {
        assertTrue(LsposedLaunch.launched(0, "Broadcasting: Intent { act=android.telephony.action.SECRET_CODE }\nBroadcast completed: result=0"))
        assertFalse(LsposedLaunch.launched(0, "Error: Activity class {x} does not exist."))
        assertFalse(LsposedLaunch.launched(0, "java.lang.SecurityException: Permission Denial"))
        assertFalse(LsposedLaunch.launched(1, ""))
    }
}
