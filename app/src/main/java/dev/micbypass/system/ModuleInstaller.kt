package dev.micbypass.system

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import dev.micbypass.R
import dev.micbypass.core.ModuleSpec
import dev.micbypass.core.ModuleStatus
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ModuleInstaller(private val context: Context) {

    /** @return null 表示查询失败（不能当成“未安装”，否则界面会再次提供安装） */
    fun status(): ModuleStatus? {
        val r = RootShell.exec(ModuleSpec.statusCommand(context.packageName), 30)
        if (!r.ok || !ModuleStatus.isComplete(r.out)) return null
        return ModuleStatus.parse(r.out, ModuleSpec.REQUIRED_MODULE_VERSION)
    }

    /** @return 给用户的结果；失败时抛出带原因的异常。安装与移除串行执行。 */
    fun install(): String = exclusive {
        val manager = ModuleSpec.parseManager(RootShell.exec(ModuleSpec.DETECT_MANAGER_COMMAND, 15).out)
            ?: error(context.getString(R.string.module_no_manager))
        // 每次用独立文件：离开页面再回来重复点安装时，不会截断另一次仍在使用的 zip
        val zip = File.createTempFile("micbypass-module", ".zip", context.cacheDir)
        try {
            buildZip(zip)
            // 让 root 进程能读到应用私有目录里的 zip
            val r = RootShell.exec(ModuleSpec.installCommand(manager, zip.absolutePath), INSTALL_TIMEOUT_S)
            val log = "[$manager] exit=${r.code}\n${r.out}\n${r.err}".trim()
            check(r.ok) { log }
            EventLog.add(log)
        } finally {
            zip.delete()
        }
        context.getString(R.string.module_installed)
    }

    fun uninstall(): String = exclusive {
        val r = RootShell.exec(ModuleSpec.REMOVE_COMMAND, 15)
        check(r.ok) { r.err.ifBlank { "exit=${r.code}" } }
        context.getString(R.string.module_removed)
    }

    /** 与安装互斥：安装进行到一半重启会留下残缺的 modules_update。@return 失败原因；成功时设备已在重启，返回 null */
    fun reboot(): String? = exclusive {
        val r = RootShell.exec("svc power reboot || reboot", 15)
        if (r.ok) null else context.getString(R.string.failed_reason, r.err.ifBlank { "exit=${r.code}" })
    }

    private inline fun <T> exclusive(block: () -> T): T = synchronized(LOCK) {
        running.value = true
        try {
            block()
        } finally {
            running.value = false
        }
    }

    private fun buildZip(out: File) {
        val info = context.applicationInfo
        check(info.splitSourceDirs.isNullOrEmpty()) { context.getString(R.string.module_split_apk) }
        val pkg = packageInfo()
        val versionName = pkg.versionName ?: "0"
        val versionCode = PackageInfoCompat.getLongVersionCode(pkg)
        ZipOutputStream(out.outputStream().buffered()).use { zip ->
            fun text(path: String, content: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
            text("META-INF/com/google/android/update-binary", ModuleSpec.UPDATE_BINARY)
            text("META-INF/com/google/android/updater-script", ModuleSpec.UPDATER_SCRIPT)
            text("module.prop", ModuleSpec.moduleProp(versionName, versionCode))
            text("post-fs-data.sh", ModuleSpec.POST_FS_DATA)
            text(ModuleSpec.permissionsXmlPath(context.packageName), ModuleSpec.permissionsXml(context.packageName))
            zip.putNextEntry(ZipEntry(ModuleSpec.APK_PATH))
            File(info.sourceDir).inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }

    private fun packageInfo(): PackageInfo {
        val pm = context.packageManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION") // API 33 以下没有 PackageInfoFlags 重载
            pm.getPackageInfo(context.packageName, 0)
        }
    }

    companion object {
        private val LOCK = Any()
        private const val INSTALL_TIMEOUT_S = 300L

        /** 有安装、移除或重启在进行；界面据此禁用按钮，离开页面再回来也一样 */
        val running = MutableStateFlow(false)
    }
}
