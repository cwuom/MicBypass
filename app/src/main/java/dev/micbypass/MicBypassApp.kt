package dev.micbypass

import android.app.Application
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import dev.micbypass.core.Config
import dev.micbypass.core.PolicyEngine
import dev.micbypass.core.RoutingConfig
import dev.micbypass.core.Safety
import dev.micbypass.data.AppStore
import dev.micbypass.data.Runtime
import dev.micbypass.service.MicBypassService
import dev.micbypass.system.AudioRouter
import dev.micbypass.system.BluetoothController
import dev.micbypass.system.EventLog
import dev.micbypass.system.ForegroundMonitor
import dev.micbypass.system.HookClient
import dev.micbypass.system.Labels
import dev.micbypass.system.Privilege
import dev.micbypass.system.VoipAudioController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.lsposed.hiddenapibypass.HiddenApiBypass

class MicBypassApp : Application() {
    lateinit var store: AppStore
        private set
    lateinit var bluetooth: BluetoothController
        private set
    lateinit var router: AudioRouter
        private set
    lateinit var foreground: ForegroundMonitor
        private set
    lateinit var voip: VoipAudioController
        private set

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val refreshes = Channel<Unit>(Channel.CONFLATED)

    /** 每次 refresh 的完成信号；一轮下发开始前登记的请求在这一轮结束时一起完成 */
    private val waiters = mutableListOf<CompletableDeferred<Unit>>()

    override fun onCreate() {
        super.onCreate()
        // 系统 API 与少量隐藏 API（setPriority/connect/disconnect）都走反射
        HiddenApiBypass.addHiddenApiExemptions("")
        store = AppStore(this)
        bluetooth = BluetoothController(this)
        router = AudioRouter(this, store.prefs)
        foreground = ForegroundMonitor(this)
        voip = VoipAudioController(this)
        checkLastRun()
        scope.launch { store.config.collect { refresh() } }
        scope.launch {
            for (unit in refreshes) {
                val batch = synchronized(waiters) { waiters.toList().also { waiters.clear() } }
                runCatching { apply(store.config.value) }
                    .onFailure { EventLog.add(getString(R.string.log_sync_failed, it.message ?: it.javaClass.simpleName)) }
                batch.forEach { it.complete(Unit) }
            }
        }
        // 指定了输出/输入设备时，设备晚于首次下发才接入（USB、有线、蓝牙）也要补设首选
        getSystemService(AudioManager::class.java).registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
                if (store.config.value.let { it.enabled && it.routing != RoutingConfig() }) refresh()
            }
        }, Handler(Looper.getMainLooper()))
    }

    /** 配置变化、开机、蓝牙设备连上时调用；合并连发请求。@return 本次请求被处理完的信号 */
    fun refresh(): Deferred<Unit> {
        val done = CompletableDeferred<Unit>()
        synchronized(waiters) { waiters += done }
        refreshes.trySend(Unit)
        return done
    }

    private suspend fun apply(config: Config) {
        val hook = HookClient.sync(this, config)
        Runtime.status.update { it.copy(hook = hook) }
        val privileged = Privilege.isPrivileged(this)
        // 首选设备由系统保存到重启前，无需常驻服务反复设置
        if (privileged) withContext(Dispatchers.IO) { router.apply(PolicyEngine.desiredRouting(config)) }
        if (PolicyEngine.needsService(config, store.applied().isNotEmpty(), privileged) && bluetooth.hasPermission()) {
            runCatching { MicBypassService.start(this) }
                .onFailure { EventLog.add(getString(R.string.log_service_start_failed, it.javaClass.simpleName)) }
        }
    }

    /** 上次在风险操作后的稳定期内连同本进程一起死掉（多为系统崩溃重启），先关掉该功能再做任何事。 */
    private fun checkLastRun() {
        val feature = Safety.crashed(store.armed()) ?: return
        store.update { Safety.disable(it, feature) }
        store.disarm()
        // 存功能名，界面按当前语言渲染
        store.setSafetyNotice(feature.name)
        EventLog.add("⚠ " + getString(R.string.notice_crash, Labels.feature(this, feature)))
    }
}

val android.content.Context.app: MicBypassApp get() = applicationContext as MicBypassApp
