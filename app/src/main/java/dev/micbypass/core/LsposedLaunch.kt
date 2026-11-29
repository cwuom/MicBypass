package dev.micbypass.core

/**
 * 打开 LSPosed 管理器，做法与 KernelSU 模块页的“打开”一致：执行 LSPosed 模块自带的 action.sh。
 *
 * 不同版本/分支的入口不同：v2.2.x 的 action.sh 发送拨号暗码广播（*#*#5776733#*#*），
 * 由 system_server 内的 LSPosed 先准备好寄生管理器进程再打开；JingMatrix 分支则用
 * `<包名>.LAUNCH_MANAGER` category。直接 am start Shell 的 BugreportWarningActivity
 * 在管理器未就绪时会打开真正的“错误报告”页面，所以不再自行拼入口。
 */
object LsposedLaunch {
    private val MODULE_ID = Regex("[A-Za-z0-9._-]+")

    /** 输出第一个未禁用、带 action.sh 的 LSPosed（含 Vector 分支）模块 id。 */
    const val FIND_MODULE =
        "for d in /data/adb/modules/*; do " +
            "[ -f \"\$d/action.sh\" ] || continue; [ -f \"\$d/disable\" ] && continue; " +
            "grep -qiE '^(id=.*(lsposed|vector)|name=.*(lsposed|vector))' \"\$d/module.prop\" 2>/dev/null && " +
            "{ echo \"\${d##*/}\"; break; }; done"

    /** LSPosed 官方拨号暗码，模块里没有 action.sh 时使用。需要 root 才能发送受保护广播。 */
    const val SECRET_CODE_COMMAND =
        "am broadcast -a android.telephony.action.SECRET_CODE -d android_secret_code://5776733 android"

    fun isSafeModuleId(id: String) = MODULE_ID.matches(id)

    /** 解析 [FIND_MODULE] 的输出；不合法时返回 null，绝不拼进 root 命令。 */
    fun parseModuleId(output: String): String? =
        output.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }?.takeIf(::isSafeModuleId)

    /**
     * 让 Root 管理器执行模块的 action.sh：KernelSU/APatch 用各自的 CLI（与点“打开”完全一致），
     * 其他情况在模块目录下用 sh 执行。
     */
    fun actionCommand(manager: ModuleSpec.RootManager?, moduleId: String): String {
        require(isSafeModuleId(moduleId))
        return when (manager) {
            ModuleSpec.RootManager.KERNELSU -> "/data/adb/ksud module action '$moduleId'"
            ModuleSpec.RootManager.APATCH -> "/data/adb/apd module action '$moduleId'"
            else -> "cd '/data/adb/modules/$moduleId' && MODPATH=\"\$PWD\" sh ./action.sh"
        }
    }

    /**
     * 依次尝试的命令：Root 管理器的 CLI → 直接 sh 执行 action.sh → 拨号暗码。
     * 找不到 LSPosed 模块时只用拨号暗码。
     */
    fun commands(manager: ModuleSpec.RootManager?, moduleId: String?): List<String> {
        if (moduleId == null || !isSafeModuleId(moduleId)) return listOf(SECRET_CODE_COMMAND)
        return listOf(actionCommand(manager, moduleId), actionCommand(null, moduleId), SECRET_CODE_COMMAND).distinct()
    }

    /** am 失败时退出码仍可能为 0，需要看输出。 */
    fun launched(exitCode: Int, output: String): Boolean =
        exitCode == 0 &&
            !output.contains("Error", ignoreCase = true) &&
            !output.contains("Exception") &&
            !output.contains("does not exist")
}
