package dev.micbypass.core

enum class ModuleState {
    NOT_INSTALLED,
    PENDING_REBOOT,
    REMOVE_PENDING,
    DISABLED,

    /** 模块在，但系统没有从 /system/priv-app 扫描到本应用（多半是没挂载上）。 */
    NOT_MOUNTED,

    /** 已生效，但模块里的 APK 比当前安装的旧，新增的特权权限不会授予。 */
    OUTDATED,
    ACTIVE,
}

data class ModuleStatus(
    val state: ModuleState,
    val moduleVersionCode: Long?,
    val kernelSu: Boolean,
    val metamodule: Boolean,
    val selfMountFailed: Boolean,
) {
    /** KernelSU 3.0+ 无元模块且自挂载也失败时，只能让用户装元模块。 */
    val needsMetamodule get() = state == ModuleState.NOT_MOUNTED && kernelSu && !metamodule && selfMountFailed

    companion object {
        /** 状态脚本被打断时输出不完整，缺字段会被误读成“未安装” */
        fun isComplete(output: String): Boolean {
            val keys = output.lineSequence().mapNotNull { it.trim().split('=', limit = 2).takeIf { p -> p.size == 2 }?.first() }.toSet()
            return REQUIRED_KEYS.all { it in keys }
        }

        private val REQUIRED_KEYS = listOf("dir", "remove", "disable", "update", "ver", "ksu", "meta", "scanned", "mountfail")

        /** @param requiredVersionCode 模块内容（脚本或特权权限）最后一次变化时的版本，见 [ModuleSpec.REQUIRED_MODULE_VERSION] */
        fun parse(output: String, requiredVersionCode: Long): ModuleStatus {
            val kv = output.lineSequence()
                .mapNotNull { line -> line.trim().split('=', limit = 2).takeIf { it.size == 2 } }
                .associate { (k, v) -> k to v.trim() }
            fun flag(key: String) = kv[key] == "1"
            val version = kv["ver"]?.toLongOrNull()
            val state = when {
                !flag("dir") && !flag("update") -> ModuleState.NOT_INSTALLED
                flag("remove") -> ModuleState.REMOVE_PENDING
                flag("update") -> ModuleState.PENDING_REBOOT
                flag("disable") -> ModuleState.DISABLED
                !flag("scanned") -> ModuleState.NOT_MOUNTED
                version != null && version < requiredVersionCode -> ModuleState.OUTDATED
                else -> ModuleState.ACTIVE
            }
            return ModuleStatus(state, version, flag("ksu"), flag("meta"), flag("mountfail"))
        }
    }
}
