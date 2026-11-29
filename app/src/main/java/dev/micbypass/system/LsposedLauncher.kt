package dev.micbypass.system

import android.content.Context
import android.content.Intent
import dev.micbypass.R
import dev.micbypass.core.LsposedLaunch
import dev.micbypass.core.ModuleSpec

object LsposedLauncher {
    /** 旧版 LSPosed 可能装有独立的管理器应用 */
    private val STANDALONE_MANAGERS = listOf("org.lsposed.manager", "org.matrix.vector.manager")

    /** 阻塞调用，需在 IO 线程。@return 失败原因，成功返回 null */
    fun open(context: Context): String? {
        STANDALONE_MANAGERS.firstNotNullOfOrNull { context.packageManager.getLaunchIntentForPackage(it) }?.let {
            context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return null
        }
        if (!RootShell.available()) return context.getString(R.string.lsposed_need_root)

        val moduleId = LsposedLaunch.parseModuleId(RootShell.exec(LsposedLaunch.FIND_MODULE, 15).out)
        val manager = ModuleSpec.parseManager(RootShell.exec(ModuleSpec.DETECT_MANAGER_COMMAND, 15).out)
        var reason = ""
        for (command in LsposedLaunch.commands(manager, moduleId)) {
            val r = RootShell.exec(command, 30)
            val output = (r.out + "\n" + r.err).trim()
            if (LsposedLaunch.launched(r.code, output)) {
                EventLog.add(context.getString(R.string.log_lsposed_opened, moduleId ?: context.getString(R.string.lsposed_secret_code)))
                return null
            }
            reason = output.lineSequence().lastOrNull { it.isNotBlank() }.orEmpty()
        }
        EventLog.add(context.getString(R.string.log_lsposed_failed, reason))
        return context.getString(R.string.lsposed_failed, reason)
    }
}
