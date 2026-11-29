package dev.micbypass.system

import android.content.Context
import android.os.Build
import dev.micbypass.BuildConfig
import dev.micbypass.R
import dev.micbypass.core.ModuleSpec
import dev.micbypass.data.Runtime

/** 一键生成可复制/导出的诊断报告，用于定位“模块已装但特权未生效”这类问题。 */
object Diagnostics {
    fun collect(context: Context): String = buildString {
        appendLine("MicBypass ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine(context.getString(R.string.diag_device) + ": ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.DISPLAY}")
        appendLine()
        appendLine("== " + context.getString(R.string.diag_privileged))
        ModuleSpec.PRIVILEGED_PERMISSIONS.forEach { p ->
            val granted = context.checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED
            appendLine("${if (granted) "✓" else "✗"} ${p.substringAfterLast('.')}")
        }
        appendLine()
        val config = (context.applicationContext as dev.micbypass.MicBypassApp).store.config.value
        appendLine("== " + context.getString(R.string.diag_config))
        appendLine("enabled=${config.enabled} mode=${config.mode} callVolume=${config.callVolume} mediaDuck=${config.mediaDuck} voipKeepA2dp=${config.voipKeepA2dp} restoreOnCall=${config.restoreOnTelephonyCall}")
        appendLine("targetApps=${config.targetApps.sorted()}")
        appendLine("routing=${config.routing}")
        appendLine()
        val status = Runtime.status.value
        appendLine("== " + context.getString(R.string.diag_runtime))
        appendLine(status.copy(hook = null).toString())
        appendLine()
        appendLine("== LSPosed hook")
        val hook = status.hook
        if (hook == null) {
            appendLine(context.getString(R.string.diag_hook_inactive))
        } else {
            appendLine("v${hook.version} hooks=${hook.hooks} enabled=${hook.enabled} intercepts=${hook.intercepts}")
            appendLine("apps=${hook.apps}")
            appendLine("-- " + context.getString(R.string.diag_hook_events)); hook.events.forEach { appendLine(Labels.eventLine(context, it)) }
            appendLine("-- " + context.getString(R.string.diag_hook_trace)); hook.trace.forEach(::appendLine)
        }
        appendLine()
        val root = RootShell.exec(rootScript(context.packageName), 60)
        appendLine("== Root (exit=${root.code})")
        appendLine(root.out)
        if (root.err.isNotBlank()) appendLine(root.err)
        appendLine()
        appendLine("== " + context.getString(R.string.diag_events))
        appendLine(EventLog.text())
    }

    // /proc/1/root 与 /proc/1/mountinfo 反映 init 的挂载命名空间，即 system_server 看到的视图，
    // 不受 KernelSU 对普通应用卸载模块挂载的影响
    private fun rootScript(pkg: String) = """
        echo "-- root"; id; /data/adb/ksud -V 2>/dev/null; magisk -v 2>/dev/null; /data/adb/apd -V 2>/dev/null
        echo "privapp enforce: ${'$'}(getprop ro.control_privapp_permissions)"
        echo "metamodule: ${'$'}(readlink /data/adb/metamodule 2>/dev/null || echo none)"
        echo "-- module"
        ls -lZ ${ModuleSpec.MODULE_DIR} 2>&1
        cat ${ModuleSpec.MODULE_DIR}/module.prop 2>&1
        echo "-- mount.log"; cat ${ModuleSpec.MOUNT_LOG} 2>&1
        echo "-- init view"
        ls -ldZ /proc/1/root/system/priv-app/MicBypass /proc/1/root/system/etc/permissions/privapp-permissions-$pkg.xml 2>&1
        grep -E 'priv-app|etc/permissions' /proc/1/mountinfo | head -n 20
        echo "-- package"
        dumpsys package $pkg | grep -E 'codePath|pkgFlags|privateFlags|versionCode|Hidden system|PRIVILEGED|MODIFY_|PACKAGE_USAGE' | head -n 60
        echo "-- logcat"
        logcat -d -b main,system 2>/dev/null | grep -iE 'privapp|micbypass' | tail -n 40
    """.trimIndent()
}
