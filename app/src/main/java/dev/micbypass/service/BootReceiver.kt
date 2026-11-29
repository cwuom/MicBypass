package dev.micbypass.service

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import dev.micbypass.app
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 开机、应用更新、蓝牙设备连上时把配置重新下发：hook 的配置只在内存里，首选设备也要在设备在线时设置。
 * 进程启动时 Application 会自动下发一次，这里用 goAsync 等它完成，避免进程在下发前被回收。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, BluetoothDevice.ACTION_ACL_CONNECTED -> Unit
            else -> return
        }
        val app = context.app
        val pending = goAsync()
        val finished = AtomicBoolean(false)
        val finish = { if (finished.compareAndSet(false, true)) pending.finish() }
        // 超时收尾独立于协程调度：冷启动也计入广播超时，留足余量避开 10 秒的广播 ANR
        Handler(Looper.getMainLooper()).postDelayed(finish, BUDGET_MS)
        val done = app.refresh()
        app.scope.launch {
            try {
                done.await()
            } finally {
                finish()
            }
        }
    }

    private companion object {
        const val BUDGET_MS = 6_000L
    }
}
