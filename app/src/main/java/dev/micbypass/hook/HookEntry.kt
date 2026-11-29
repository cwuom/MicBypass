package dev.micbypass.hook

import android.os.Build
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage

/** LSPosed 入口，作用域为“系统框架”（system_server）。 */
class HookEntry : IXposedHookLoadPackage {
    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != "android" || lpparam.processName != "android") return
        // 通信路由客户端机制（AudioDeviceBroker）从 Android 12 起才有
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            XposedBridge.log("MicBypass: Android ${Build.VERSION.SDK_INT} unsupported, skipped")
            return
        }
        // 入口也兜底：任何意外都只能让模块失效，不能影响 system_server 启动
        try {
            AudioHooks.install(lpparam.classLoader)
        } catch (t: Throwable) {
            runCatching { XposedBridge.log("MicBypass: install failed: $t") }
        }
    }
}
