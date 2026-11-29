package dev.micbypass.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import dev.micbypass.core.Config
import dev.micbypass.core.HookProtocol
import dev.micbypass.core.HookStatus
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * 与 system_server 内的 LSPosed hook 通信：用有序广播下发配置，hook 在结果里回传状态。
 * 没有接收方（模块未启用或未重启）时结果码保持初始值，返回 null。
 */
object HookClient {
    private const val TIMEOUT_MS = 3_000L

    suspend fun sync(context: Context, config: Config): HookStatus? = withTimeoutOrNull(TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            val intent = Intent(HookProtocol.ACTION)
                .setPackage("android")
                .putExtra(HookProtocol.EXTRA_ENABLED, config.enabled && config.hookEnabled)
                .putExtra(HookProtocol.EXTRA_PACKAGES, config.targetApps.toTypedArray())
                .putExtra(HookProtocol.EXTRA_CALL_VOLUME, config.callVolume ?: -1f)
                .putExtra(HookProtocol.EXTRA_MEDIA_DUCK, config.mediaDuck ?: -1f)
            val result = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    val status = if (resultCode == HookProtocol.RESULT_OK) HookStatus.decode(resultData) else null
                    if (cont.isActive) cont.resume(status)
                }
            }
            context.sendOrderedBroadcast(intent, null, result, Handler(Looper.getMainLooper()), 0, null, null)
        }
    }

    /** 路由拦截加上任一层通话状态改写（Java 适配层或 native 兜底）即可工作 */
    fun isActive(status: HookStatus?): Boolean =
        status != null && "route" in status.hooks && ("phoneState" in status.hooks || "phoneStateNative" in status.hooks)
}
