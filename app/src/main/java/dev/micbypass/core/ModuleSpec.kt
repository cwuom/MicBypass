package dev.micbypass.core

/**
 * 系统化模块的文件内容。Magisk / KernelSU / APatch 共用同一 zip 格式。
 *
 * [PRIVILEGED_PERMISSIONS] 必须覆盖清单里所有带 privileged 保护级别的权限：
 * ro.control_privapp_permissions=enforce 的机型缺白名单会卡开机。
 */
object ModuleSpec {
    const val MODULE_ID = "micbypass"
    const val APK_DIR = "system/priv-app/MicBypass"
    const val APK_PATH = "$APK_DIR/MicBypass.apk"

    val PRIVILEGED_PERMISSIONS = listOf(
        "android.permission.BLUETOOTH_PRIVILEGED",
        "android.permission.MODIFY_AUDIO_ROUTING",
        // Android 17 的 HeadsetService.setConnectionPolicy 额外校验此权限
        "android.permission.MODIFY_PHONE_STATE",
        "android.permission.PACKAGE_USAGE_STATS",
    )

    const val MODULE_DIR = "/data/adb/modules/$MODULE_ID"

    /**
     * 模块内容（挂载脚本、特权权限白名单）最后一次变化时的 versionCode。
     * 只有它变化才需要用户重装模块；普通应用更新作为“系统应用的更新”安装即可保留特权。
     */
    const val REQUIRED_MODULE_VERSION = 15L
    const val MOUNT_LOG = "$MODULE_DIR/mount.log"

    fun permissionsXmlPath(packageName: String) =
        "system/etc/permissions/privapp-permissions-$packageName.xml"

    fun permissionsXml(packageName: String): String = buildString {
        appendLine("""<?xml version="1.0" encoding="utf-8"?>""")
        appendLine("<permissions>")
        appendLine("""    <privapp-permissions package="$packageName">""")
        PRIVILEGED_PERMISSIONS.forEach { appendLine("""        <permission name="$it" />""") }
        appendLine("    </privapp-permissions>")
        appendLine("</permissions>")
    }

    fun moduleProp(versionName: String, versionCode: Long): String = buildString {
        appendLine("id=$MODULE_ID")
        appendLine("name=MicBypass Privileged")
        appendLine("version=$versionName")
        appendLine("versionCode=$versionCode")
        appendLine("author=MicBypass")
        appendLine("description=Install MicBypass as a privileged system app to block Bluetooth headset microphones while keeping A2DP.")
    }

    // Magisk 官方模块模板的 update-binary；KernelSU/APatch 也兼容此入口
    val UPDATE_BINARY = """
        #!/sbin/sh
        umask 022
        ui_print() { echo "${'$'}1"; }
        require_new_magisk() {
          ui_print "*******************************"
          ui_print " Please install Magisk v20.4+! "
          ui_print "*******************************"
          exit 1
        }
        OUTFD=${'$'}2
        ZIPFILE=${'$'}3
        mount /data 2>/dev/null
        [ -f /data/adb/magisk/util_functions.sh ] || require_new_magisk
        . /data/adb/magisk/util_functions.sh
        [ ${'$'}MAGISK_VER_CODE -lt 20400 ] && require_new_magisk
        install_module
        exit 0
    """.trimIndent() + "\n"

    const val UPDATER_SCRIPT = "#MAGISK\n"

    /**
     * KernelSU 自 3.0 起把挂载交给元模块（/data/adb/metamodule），没装元模块时 system/ 不会生效。
     * 仅在这种情况下自行用 overlayfs 挂载本模块用到的两个目录；Magisk/APatch/有元模块时不介入。
     * /data 是带 casefold/加密的 f2fs 时，新内核会拒绝把它当 overlay 下层，此时先拷到 tmpfs 再挂载
     * （meta-overlayfs 改用 ext4 镜像也是出于同一原因）。结果以 RESULT 行写入 mount.log 供诊断。
     */
    val POST_FS_DATA = """
        #!/system/bin/sh
        MODDIR=${'$'}{0%/*}
        LOG=${'$'}MODDIR/mount.log
        STAGE=/dev/micbypass
        [ -x /data/adb/ksud ] || exit 0
        if [ -e /data/adb/metamodule ]; then
          echo "RESULT skip metamodule present" > "${'$'}LOG"
          exit 0
        fi
        : > "${'$'}LOG"
        # 挂载并确认 lower 里的每一项在 /system 视图中可见，否则撤销本次挂载。
        # 返回 1 可以换方式重试；返回 2 表示撤销也失败了，本轮必须停止
        try_mount() {
          mount -t overlay -o "lowerdir=${'$'}1:${'$'}2" KSU "${'$'}2" 2>>"${'$'}LOG" || return 1
          for f in "${'$'}1"/*; do
            [ -e "${'$'}2/${'$'}{f##*/}" ] && continue
            umount "${'$'}2" 2>>"${'$'}LOG" || return 2
            return 1
          done
          return 0
        }
        mount_dir() {
          src=${'$'}MODDIR/system/${'$'}1
          dst=/system/${'$'}1
          # 缺目录或空目录都算失败：白名单缺失时绝不能继续挂 APK
          [ -n "${'$'}(ls -A "${'$'}src" 2>/dev/null)" ] || { echo "RESULT fail ${'$'}dst missing" >> "${'$'}LOG"; return 1; }
          if chcon -R u:object_r:system_file:s0 "${'$'}src" 2>>"${'$'}LOG"; then
            try_mount "${'$'}src" "${'$'}dst"
            case ${'$'}? in
              0) echo "RESULT ok ${'$'}dst direct" >> "${'$'}LOG"; return 0 ;;
              2) echo "RESULT fail ${'$'}dst rollback" >> "${'$'}LOG"; return 1 ;;
            esac
          fi
          if ! grep -q " ${'$'}STAGE " /proc/mounts; then
            mkdir -p "${'$'}STAGE"
            mount -t tmpfs -o mode=0755 KSU "${'$'}STAGE" 2>>"${'$'}LOG"
          fi
          tmp=${'$'}STAGE/${'$'}(echo "${'$'}1" | tr / _)
          mkdir -p "${'$'}tmp"
          if cp -a "${'$'}src/." "${'$'}tmp/" 2>>"${'$'}LOG" && chcon -R u:object_r:system_file:s0 "${'$'}tmp" 2>>"${'$'}LOG" &&
            try_mount "${'$'}tmp" "${'$'}dst"; then
            echo "RESULT ok ${'$'}dst tmpfs" >> "${'$'}LOG"
            return 0
          fi
          echo "RESULT fail ${'$'}dst" >> "${'$'}LOG"
          return 1
        }
        # 白名单必须先生效：enforce 设备上 priv-app 里出现未列入白名单的特权权限会导致开机失败
        if mount_dir etc/permissions; then
          mount_dir priv-app
        else
          echo "RESULT fail /system/priv-app skipped" >> "${'$'}LOG"
        fi
    """.trimIndent() + "\n"

    /** 一次 root 调用收集模块状态，输出 key=value 行，由 [ModuleStatus.parse] 解析。 */
    fun statusCommand(packageName: String): String = listOf(
        "M=$MODULE_DIR",
        "b() { if eval \"${'$'}1\"; then echo 1; else echo 0; fi; }",
        "echo dir=${'$'}(b '[ -d ${'$'}M ]')",
        "echo remove=${'$'}(b '[ -f ${'$'}M/remove ]')",
        "echo disable=${'$'}(b '[ -f ${'$'}M/disable ]')",
        "echo update=${'$'}(b '[ -d /data/adb/modules_update/$MODULE_ID ] || [ -f ${'$'}M/update ]')",
        "echo ver=${'$'}(grep -m1 '^versionCode=' ${'$'}M/module.prop 2>/dev/null | cut -d= -f2)",
        "echo ksu=${'$'}(b '[ -x /data/adb/ksud ]')",
        "echo meta=${'$'}(b '[ -e /data/adb/metamodule ]')",
        "echo scanned=${'$'}(b 'dumpsys package $packageName 2>/dev/null | grep -q /system/priv-app/MicBypass')",
        "echo mountfail=${'$'}(b 'grep -q \"RESULT fail\" ${'$'}M/mount.log 2>/dev/null')",
    ).joinToString("\n")

    enum class RootManager { MAGISK, KERNELSU, APATCH }

    /** 用各家 CLI 安装 zip，比手写 modules_update 目录更稳。 */
    fun installCommand(manager: RootManager, zipPath: String): String = when (manager) {
        RootManager.MAGISK -> "magisk --install-module '$zipPath'"
        RootManager.KERNELSU -> "/data/adb/ksud module install '$zipPath'"
        RootManager.APATCH -> "/data/adb/apd module install '$zipPath'"
    }

    /** 下次重启时由管理器删除模块。 */
    const val REMOVE_COMMAND = "touch /data/adb/modules/$MODULE_ID/remove"

    const val DETECT_MANAGER_COMMAND =
        "if [ -x /data/adb/ksud ]; then echo KERNELSU; " +
            "elif [ -x /data/adb/apd ]; then echo APATCH; " +
            "elif command -v magisk >/dev/null 2>&1; then echo MAGISK; " +
            "else echo UNKNOWN; fi"

    fun parseManager(output: String): RootManager? =
        RootManager.entries.firstOrNull { it.name == output.trim().lineSequence().lastOrNull()?.trim() }
}
