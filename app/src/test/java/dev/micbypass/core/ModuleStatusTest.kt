package dev.micbypass.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleStatusTest {
    private fun parse(vararg kv: String, required: Long = 2) = ModuleStatus.parse(kv.joinToString("\n"), required)

    @Test
    fun missingModuleIsNotInstalled() {
        assertEquals(ModuleState.NOT_INSTALLED, parse("dir=0", "update=0").state)
    }

    @Test
    fun freshInstallWaitsForReboot() {
        assertEquals(ModuleState.PENDING_REBOOT, parse("dir=0", "update=1").state)
    }

    /** 复现真机问题：KernelSU 无元模块，模块目录在但系统没扫描到 priv-app。 */
    @Test
    fun installedButNotScannedIsNotMounted() {
        val s = parse("dir=1", "ver=1", "ksu=1", "meta=0", "scanned=0", "mountfail=0")
        assertEquals(ModuleState.NOT_MOUNTED, s.state)
        assertFalse("自挂载还没试过时不应直接要求装元模块", s.needsMetamodule)
        assertTrue(parse("dir=1", "ksu=1", "meta=0", "scanned=0", "mountfail=1").needsMetamodule)
    }

    @Test
    fun olderModuleVersionIsOutdated() {
        assertEquals(ModuleState.OUTDATED, parse("dir=1", "ver=1", "scanned=1").state)
        assertEquals(ModuleState.ACTIVE, parse("dir=1", "ver=2", "scanned=1").state)
    }

    /** 普通应用更新不应要求重装模块，只有模块内容变化（REQUIRED_MODULE_VERSION）才需要。 */
    @Test
    fun appUpdateAloneDoesNotOutdateModule() {
        assertEquals(
            ModuleState.ACTIVE,
            parse("dir=1", "ver=${ModuleSpec.REQUIRED_MODULE_VERSION}", "scanned=1", required = ModuleSpec.REQUIRED_MODULE_VERSION).state,
        )
    }

    @Test
    fun removeAndDisableTakePrecedence() {
        assertEquals(ModuleState.REMOVE_PENDING, parse("dir=1", "remove=1", "scanned=1").state)
        assertEquals(ModuleState.DISABLED, parse("dir=1", "disable=1", "scanned=1").state)
    }

    @Test
    fun ignoresNoiseLines() {
        assertEquals(ModuleState.ACTIVE, parse("warning: foo", "dir=1", "ver=", "scanned=1").state)
    }

    @Test
    fun postFsDataOnlyMountsForKernelSuWithoutMetamodule() {
        val script = ModuleSpec.POST_FS_DATA
        assertTrue(script.contains("[ -x /data/adb/ksud ] || exit 0"))
        assertTrue(script.contains("[ -e /data/adb/metamodule ]"))
        assertTrue(script.contains("mount -t overlay"))
        // 必须以 KSU 为 source，KernelSU 才能对普通应用卸载这些挂载
        assertTrue(script.contains(" KSU "))
        // /data 被内核拒绝作 overlay 下层时，要回退到 tmpfs 中转
        assertTrue(script.contains("mount -t tmpfs"))
        assertTrue(script.contains("try_mount \"${'$'}tmp\" \"${'$'}dst\""))
    }

    /**
     * enforce 设备上，priv-app 里的特权权限没有白名单会让系统开机失败：
     * 白名单必须先挂且成功后才挂 APK，挂载后还要确认在 /system 里真的可见。
     */
    @Test
    fun postFsDataMountsAllowlistBeforeApk() {
        val script = ModuleSpec.POST_FS_DATA
        val permissions = script.indexOf("if mount_dir etc/permissions; then")
        val apk = script.indexOf("  mount_dir priv-app")
        assertTrue(permissions >= 0 && apk > permissions)
        assertTrue(script.contains("umount"))
        // 复制到 tmpfs 失败时不能继续挂载半成品
        assertTrue(Regex("""cp -a .*&&\s+chcon .*&&\s+try_mount""").containsMatchIn(script))
    }

    /** 状态脚本被打断时缺字段，不能被解析成“未安装”而再次提供安装。 */
    @Test
    fun incompleteStatusOutputIsRejected() {
        assertFalse(ModuleStatus.isComplete(""))
        assertFalse(ModuleStatus.isComplete("dir=1\nremove=0"))
        val full = listOf("dir", "remove", "disable", "update", "ver", "ksu", "meta", "scanned", "mountfail").joinToString("\n") { "$it=0" }
        assertTrue(ModuleStatus.isComplete(full))
    }

    /** 状态查询判断失败用的标记必须与脚本写入的一致，否则会一直提示“重启”。 */
    @Test
    fun failureMarkerMatchesScript() {
        assertTrue(ModuleSpec.POST_FS_DATA.contains("RESULT fail"))
        assertTrue(ModuleSpec.statusCommand("p").contains("RESULT fail"))
    }

    @Test
    fun shellScriptsHaveValidSyntax() {
        listOf(ModuleSpec.POST_FS_DATA, ModuleSpec.UPDATE_BINARY, ModuleSpec.statusCommand("dev.micbypass")).forEach { script ->
            val file = java.io.File.createTempFile("micbypass", ".sh").apply { writeText(script); deleteOnExit() }
            val process = ProcessBuilder("sh", "-n", file.absolutePath).redirectErrorStream(true).start()
            assertTrue("sh -n 超时", process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(process.inputStream.bufferedReader().readText(), 0, process.exitValue())
        }
    }

    @Test
    fun statusCommandEmitsEveryKeyParsed() {
        val cmd = ModuleSpec.statusCommand("dev.micbypass")
        listOf("dir", "remove", "disable", "update", "ver", "ksu", "meta", "scanned", "mountfail").forEach {
            assertTrue(it, cmd.contains("echo $it="))
        }
    }
}
