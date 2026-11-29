package dev.micbypass.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import dev.micbypass.R
import dev.micbypass.app
import dev.micbypass.core.Action
import dev.micbypass.core.Config
import dev.micbypass.core.ConnectionPolicy
import dev.micbypass.core.RiskyFeature
import dev.micbypass.core.Safety
import dev.micbypass.core.WorkMode
import dev.micbypass.core.PolicyEngine
import dev.micbypass.core.ProfileKey
import dev.micbypass.core.Reconciler
import dev.micbypass.core.Snapshot
import dev.micbypass.data.Runtime
import dev.micbypass.core.DeviceTypes
import dev.micbypass.system.EventLog
import dev.micbypass.system.Privilege
import dev.micbypass.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class MicBypassService : LifecycleService() {
    private val trigger = Channel<Unit>(Channel.CONFLATED)
    private val am by lazy { getSystemService(AudioManager::class.java) }
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastNotificationText: String? = null

    @Volatile
    private var stopping = false

    @Volatile
    private var lastStartId = 0

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // 解除配对只认系统的明确事件；配对列表查询失败时也会返回空，不能据此删除恢复记录
            if (intent.action == BluetoothDevice.ACTION_BOND_STATE_CHANGED &&
                intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR) == BluetoothDevice.BOND_NONE
            ) {
                IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)?.address?.let(unpaired::add)
            }
            poke()
        }
    }

    /** 收到过 BOND_NONE 广播的设备地址 */
    private val unpaired = ConcurrentHashMap.newKeySet<String>()

    /** 连续查询到“未配对”的次数，仅在调度线程访问 */
    private val unbondedStreak = HashMap<String, Int>()

    /** 本次服务运行期间已核对过系统实际策略的屏蔽记录，仅在调度线程访问 */
    private val verified = HashSet<ProfileKey>()

    /** 销毁与网络通话的风险写入串行执行：销毁后不能再写，在途的写入也要等它结束再交还 */
    private val voipLock = Any()
    private var destroyed = false
    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) = poke()
    }
    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = poke()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = poke()
    }
    private var modeListener: Any? = null
    private var commListener: Any? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground(getString(R.string.notif_idle))
        Runtime.status.update { it.copy(serviceRunning = true) }
        EventLog.add(getString(R.string.log_service_started))

        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED)
        }
        // 蓝牙广播由蓝牙进程（非 system uid）发出，NOT_EXPORTED 会漏收；这些都是受保护广播，第三方应用发不了
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        am.registerAudioRecordingCallback(recordingCallback, mainHandler)
        am.registerAudioDeviceCallback(deviceCallback, mainHandler)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) registerApi31Listeners()

        app.bluetooth.onProxyChanged = ::poke
        app.bluetooth.ensureProxies()

        lifecycleScope.launch { app.store.config.collect { poke() } }
        lifecycleScope.launch(Dispatchers.Default) { loop() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        lastStartId = startId
        poke()
        return START_STICKY
    }

    override fun onDestroy() {
        synchronized(voipLock) {
            destroyed = true
            app.voip.release()
            // 正常停止说明系统在风险操作后没有崩溃；不清除的话下次冷启动会被误判成崩溃
            app.store.disarm()
        }
        unregisterReceiver(receiver)
        am.unregisterAudioRecordingCallback(recordingCallback)
        am.unregisterAudioDeviceCallback(deviceCallback)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) unregisterApi31Listeners()
        app.bluetooth.onProxyChanged = null
        Runtime.status.update { it.copy(serviceRunning = false) }
        EventLog.add(getString(R.string.log_service_stopped))
        super.onDestroy()
    }

    private fun poke() {
        trigger.trySend(Unit)
    }

    private suspend fun loop() {
        while (true) {
            // 纯事件驱动；只有策略要求时才定时轮询（按应用识别前台、或通话接管期间需要复查）
            val interval = pollInterval()
            if (interval == null) trigger.receive() else withTimeoutOrNull(interval) { trigger.receive() }
            // 合并短时间内的连发事件（蓝牙连接通常一次触发多条广播）
            withTimeoutOrNull(DEBOUNCE_MS) { while (true) trigger.receive() }
            // 停止决定只对它之前收到的 start 有效；之后再收到的 start 会让 stopSelfResult 拒绝停止
            val startId = lastStartId
            runCatching { reconcile() }.onFailure { EventLog.add(getString(R.string.log_reconcile_failed, "${it.javaClass.simpleName} ${it.message.orEmpty()}".trim())) }
            if (stopping) {
                stopping = false
                // 若停止前又收到新的 start（用户重新启用），stopSelfResult 会拒绝停止，循环继续
                if (withContext(Dispatchers.Main) { stopSelfResult(startId) }) return
            }
        }
    }

    private fun pollInterval(): Long? {
        val store = app.store
        val policy = PolicyEngine.pollIntervalMs(store.config.value, Build.VERSION.SDK_INT, store.applied().isNotEmpty())
        // 应用侧通话接管期间要检测是否被系统改回，并在稳定期后解除崩溃保护标记
        val watching = if (app.voip.holding || store.armed() != null) PolicyEngine.SLOW_POLL_MS else null
        return listOfNotNull(policy, watching).minOrNull()
    }

    private fun reconcile() {
        val store = app.store
        val config = store.config.value
        val bt = app.bluetooth
        bt.ensureProxies()

        // 前台应用只在常规模式下需要（UsageStats 查询有开销）
        val needsForeground = PolicyEngine.pollIntervalMs(config, Build.VERSION.SDK_INT, false) == PolicyEngine.FAST_POLL_MS
        val fg = if (needsForeground) app.foreground.poll() else null
        val snapshot = Snapshot(
            foregroundPackage = fg,
            recordingPackages = if (needsForeground) app.foreground.recordingPackages() else emptySet(),
            audioMode = am.mode,
            bondedAddresses = bt.bondedAddresses(),
        )
        val desired = PolicyEngine.desiredBlocks(config, snapshot)
        val applied = store.applied().toMutableMap()
        val pending = mutableSetOf<ProfileKey>()
        val privileged = Privilege.isPrivileged(this)

        if (!privileged) {
            // 没有特权时任何切换都会被系统拒绝，只记录待办，等模块生效后再执行
            pending += Reconciler.plan(desired, applied).map { it.key }
            if (pending.isNotEmpty()) EventLog.add(resources.getQuantityString(R.plurals.log_privilege_pending, pending.size, pending.size))
        } else {
            verifyClaims(desired, applied, pending)
            execute(Reconciler.plan(desired, applied), applied, pending)
        }
        // hook 在线时由它在系统内部改写通话状态，应用侧不再重复操作
        val callOutputTypes = updateVoip(config, snapshot.audioMode, applied.isNotEmpty(), privileged && config.mode == WorkMode.REGULAR)
        store.armed()?.let { if (Safety.canDisarm(it, SystemClock.elapsedRealtime())) store.disarm() }

        Runtime.status.update {
            it.copy(
                privileged = privileged,
                foregroundPackage = fg,
                recordingPackages = snapshot.recordingPackages,
                audioMode = snapshot.audioMode,
                communicationType = communicationType(),
                callOutputTypes = callOutputTypes,
                holdingNormal = app.voip.holding,
                blocked = applied.keys,
                pending = pending,
            )
        }
        updateNotification(applied.size, pending.size, config.enabled)

        // LSPosed 接管、没有需要切断的规则、或模块未生效（切不了也恢复不了）时不必常驻
        val keep = PolicyEngine.needsService(config, applied.isNotEmpty(), privileged) || (privileged && pending.isNotEmpty())
        if (!keep) stopping = true
    }

    /**
     * 进程在“落盘原策略”和“禁止”之间被杀时，记录还在但策略没改：每次服务启动后对仍需屏蔽的记录核对一次。
     */
    private fun verifyClaims(desired: Set<ProfileKey>, applied: Map<ProfileKey, Int>, pending: MutableSet<ProfileKey>) {
        val bt = app.bluetooth
        for (key in applied.keys.filter { it in desired && it !in verified }) {
            when (bt.currentPolicy(key)) {
                null -> Unit
                ConnectionPolicy.FORBIDDEN -> verified += key
                else -> if (bt.forbid(key)) verified += key else pending += key
            }
        }
    }

    /** 恢复失败时，确认设备确实已解除配对才放弃恢复记录 */
    private fun confirmedUnpaired(address: String): Boolean {
        if (address in unpaired) return true
        val streak = if (app.bluetooth.isBonded(address) == false) (unbondedStreak[address] ?: 0) + 1 else 0
        unbondedStreak[address] = streak
        return streak >= UNPAIRED_CONFIRMATIONS
    }

    /** @return 通话声音当前输出设备类型（API 31+），用于界面核对 */
    private fun updateVoip(config: Config, audioMode: Int, blockingActive: Boolean, privileged: Boolean): List<Int>? = synchronized(voipLock) {
        if (destroyed) return null
        val voip = app.voip
        val now = SystemClock.elapsedRealtime()
        val hold = PolicyEngine.shouldHoldNormalMode(config, audioMode, blockingActive, privileged && voip.supported)
        if (hold) {
            // 通话期间 AudioService 可能因设备或焦点变化重新下发通话状态，发现声音被拉离 A2DP 就再置回
            val drifted = voip.isOnA2dp(voip.callOutputTypes()) == false
            // 每次真正写入前都要确认崩溃保护标记已落盘，写不进去就不冒险
            val armed = (voip.holding && !drifted) || app.store.arm(RiskyFeature.VOIP_A2DP, now)
            if (armed) voip.hold(voip.voipUid(), now, force = drifted)
        } else {
            voip.release()
        }
        if (audioMode != PolicyEngine.MODE_IN_COMMUNICATION) return null
        voip.callOutputTypes()
    }

    private fun execute(actions: List<Action>, applied: MutableMap<ProfileKey, Int>, pending: MutableSet<ProfileKey>) {
        val bt = app.bluetooth
        for (action in actions) {
            when (action) {
                is Action.Restore -> if (bt.restore(action.key, action.policy)) {
                    applied.remove(action.key)
                    verified -= action.key
                    unbondedStreak.remove(action.key.address)
                    EventLog.add(getString(R.string.log_restored, action.key.profile.label, action.key.address))
                } else if (bt.isReady(action.key.profile) && confirmedUnpaired(action.key.address)) {
                    // 设备已取消配对，策略随配对记录一起消失，无需再恢复
                    applied.remove(action.key)
                    EventLog.add(getString(R.string.log_unpaired, action.key.address))
                } else {
                    pending += action.key
                }

                is Action.Block -> {
                    val original = bt.currentPolicy(action.key)
                    when {
                        original == null -> pending += action.key
                        // 已是禁止：用户自己关的，或查询失败时框架返回的默认值。都不认领，免得恢复时把它当原值
                        original == ConnectionPolicy.FORBIDDEN -> Unit
                        // 先落盘原策略再改：改完立刻被杀，下次启动也能恢复；落盘失败就不改
                        !app.store.setApplied(applied + (action.key to original)) -> pending += action.key
                        bt.forbid(action.key) -> {
                            applied[action.key] = original
                            verified += action.key
                            EventLog.add(getString(R.string.log_blocked, action.key.profile.label, action.key.address, original))
                        }
                        else -> pending += action.key
                    }
                }
            }
            app.store.setApplied(applied)
        }
    }

    private fun communicationType(): Int? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.communicationDevice?.type
        } else {
            @Suppress("DEPRECATION") // API 31 以下只能通过 SCO 状态判断
            if (am.isBluetoothScoOn) DeviceTypes.BLUETOOTH_SCO else null
        }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun registerApi31Listeners() {
        val executor = ContextCompat.getMainExecutor(this)
        val mode = AudioManager.OnModeChangedListener { poke() }
        val comm = AudioManager.OnCommunicationDeviceChangedListener { poke() }
        am.addOnModeChangedListener(executor, mode)
        am.addOnCommunicationDeviceChangedListener(executor, comm)
        modeListener = mode
        commListener = comm
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun unregisterApi31Listeners() {
        (modeListener as? AudioManager.OnModeChangedListener)?.let(am::removeOnModeChangedListener)
        (commListener as? AudioManager.OnCommunicationDeviceChangedListener)?.let(am::removeOnCommunicationDeviceChangedListener)
    }

    private fun updateNotification(blocked: Int, pending: Int, enabled: Boolean) {
        val text = when {
            !enabled -> getString(R.string.notif_restoring)
            blocked > 0 -> resources.getQuantityString(R.plurals.notif_blocking, blocked, blocked)
            pending > 0 -> resources.getQuantityString(R.plurals.notif_pending, pending, pending)
            else -> getString(R.string.notif_idle)
        }
        if (text == lastNotificationText) return
        lastNotificationText = text
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun startAsForeground(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW),
        )
        lastNotificationText = text
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(text),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic_off)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "status"
        private const val NOTIFICATION_ID = 1
        private const val DEBOUNCE_MS = 250L

        /** 连续几轮（蓝牙已开启时）都查不到配对，才认定设备已解除配对 */
        private const val UNPAIRED_CONFIRMATIONS = 3

        // BluetoothLeAudio.ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED（API 33 才公开常量）
        private const val ACTION_LE_AUDIO_CONNECTION_STATE_CHANGED =
            "android.bluetooth.action.LE_AUDIO_CONNECTION_STATE_CHANGED"

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, MicBypassService::class.java))
        }
    }
}
