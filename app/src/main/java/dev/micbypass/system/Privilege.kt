package dev.micbypass.system

import android.content.Context
import android.content.pm.PackageManager
import dev.micbypass.core.ModuleSpec

object Privilege {
    /** 特权权限只会在以 priv-app 身份安装且命中白名单时授予，以此判断模块是否已生效。 */
    fun missing(context: Context): List<String> = ModuleSpec.PRIVILEGED_PERMISSIONS.filter {
        context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
    }

    // 使用情况访问可以由用户手动授予，不作为特权是否生效的判据
    fun isPrivileged(context: Context): Boolean =
        missing(context).none { it != android.Manifest.permission.PACKAGE_USAGE_STATS }
}
