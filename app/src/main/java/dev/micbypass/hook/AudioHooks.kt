package dev.micbypass.hook

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.VolumeShaper
import android.media.audiofx.AudioEffect
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.IBinder
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import dev.micbypass.core.Config
import dev.micbypass.core.HookConfig
import dev.micbypass.core.HookEvent
import dev.micbypass.core.HookPolicy
import dev.micbypass.core.HookProtocol
import dev.micbypass.core.HookStatus
import dev.micbypass.core.LogBuffer
import dev.micbypass.core.LogLine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 运行在 system_server。所有回调都吞掉异常并放行原调用：hook 失败只会失效，绝不能让系统崩溃。
 * 参数按类型查找而不是按位置，以兼容各版本及 ROM 对方法签名的改动。
 * 改写调用参数前先完成所有可能失败的查询，保证异常时原调用拿到的是原参数。
 */
@SuppressLint("PrivateApi")
@RequiresApi(Build.VERSION_CODES.S)
internal object AudioHooks {
    private const val TAG = "MicBypass"
    private const val MAX_EVENTS = 30
    private const val CALL_GAIN_FIRST_MS = 500L
    private const val CALL_GAIN_CHECK_MS = 2_000L
    private const val DUCK_SHAPER_ID = 0x4D42
    private const val DUCK_RAMP_MS = 400L
    private const val NAME_CACHE_MAX = 64

    @Volatile
    private var config = HookConfig()

    // 只持有系统服务，不持有 Context
    @Volatile
    private var audioManager: AudioManager? = null

    @Volatile
    private var packageManager: PackageManager? = null
    private val installed = mutableListOf<String>()

    // 应用拦截失败后会周期性重试（QQ 约每 4 秒一次 setSpeakerphoneOn），连续相同的记录合并计数
    private var events = emptyList<LogLine>()
    private var trace = emptyList<LogLine>()
    private var intercepts = 0
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.ROOT)
    private val lock = Any()

    /** 通话状态与延后配置作为一组更新：广播线程与音频线程都会读写 */
    private val callLock = Any()

    /** 有接管中的通话（已把目标应用的通话状态改写为 NORMAL） */
    @Volatile
    private var callActive = false

    /** 正在渐变回原音量、等待移除 shaper 的播放器（piid → 发起恢复的序号）。仅在 worker 线程访问 */
    private val restoring = HashMap<Int, Int>()
    private var restoreSeq = 0

    /** 通话音量相对原声的倍数；null 表示不调整 */
    @Volatile
    private var callVolume: Float? = null
    private var lastGainSummary: String? = null

    /** 本次通话改过音量的播放器 piid；挂断时按它恢复，不受届时配置的影响。仅在 worker 线程访问 */
    private val gainedPlayers = HashSet<Int>()

    /** 通话时媒体音量比例；null 表示不压低 */
    @Volatile
    private var mediaDuck: Float? = null

    /** 已压低的播放器（piid → 比例），仅在 worker 线程访问 */
    private val duckedPlayers = HashMap<Int, Float>()

    private val duckQueued = AtomicBoolean(false)

    /** 本次通话已做过首次压低；之后新出现的播放器直接跳到压低后的音量，不再渐变 */
    private var callDuckStarted = false
    private var lastDuckSummary: String? = null

    /** 通话中收到的配置改动（含关闭），通话结束后再生效：中途放开拦截会让应用的重试立刻切到扬声器 */
    @Volatile
    private var pendingConfig: HookConfig? = null

    /** 超过 100% 的通话音量：挂在目标应用通话音频会话上的响度增强（自带限幅） */
    private val enhancers = HashMap<Int, LoudnessEnhancer>()
    private var callGainTask: ScheduledFuture<*>? = null

    /** 只在通话中需要压低媒体时订阅播放变化，平时不让系统为本模块分发回调。仅在 worker 线程访问 */
    private var playbackCallback: AudioManager.AudioPlaybackCallback? = null

    private val names = LinkedHashMap<Int, String>()

    // 调音量会回调进 AudioService 并加锁，不能在 setPhoneState 的调用栈里同步执行
    private val worker = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "MicBypass-volume") }

    fun install(cl: ClassLoader) {
        hook(cl, "com.android.server.audio.AudioDeviceBroker", "setCommunicationRouteForClient", "route") { onRoute(it) }
        // 两层都挂：ROM 可能绕过 AudioSystemAdapter 直接调 AudioSystem.setPhoneState。
        // 改写是幂等的，第二层看到的已是 NORMAL，不会重复处理。
        hook(cl, "com.android.server.audio.AudioSystemAdapter", "setPhoneState", "phoneState") { onPhoneState(it, "adapter") }
        hook(cl, "android.media.AudioSystem", "setPhoneState", "phoneStateNative") { onPhoneState(it, "native") }
        // 刷视频时应用会不断新建播放器：在系统登记播放器时立即压低，赶在它出声之前
        hook(cl, "com.android.server.audio.PlaybackActivityMonitor", "trackPlayer", "duckNewPlayers", after = true) { requestDuck() }
        // 接管通话期间音量键改调耳机（媒体）音量
        hook(cl, "com.android.server.audio.AudioService", "getActiveStreamType", "volumeKeys", after = true) { param ->
            if (callActive) {
                val stream = param.result as? Int
                if (stream != null) {
                    val redirected = HookPolicy.volumeKeyStream(true, stream, a2dpConnected())
                    if (redirected != stream) param.result = redirected
                }
            }
        }
        // 系统就绪后才能注册广播接收器
        val ready = hook(cl, "com.android.server.audio.AudioService", "onSystemReady", "systemReady", after = true) { param ->
            if (audioManager == null) {
                val ctx = XposedHelpers.getObjectField(param.thisObject, "mContext") as Context
                audioManager = ctx.getSystemService(AudioManager::class.java)
                packageManager = ctx.packageManager
                registerReceiver(ctx)
            }
        }
        XposedBridge.log("$TAG: hooks=$installed systemReady=$ready")
    }

    private fun hook(
        cl: ClassLoader,
        className: String,
        method: String,
        label: String,
        after: Boolean = false,
        block: (XC_MethodHook.MethodHookParam) -> Unit,
    ): Boolean {
        val count = runCatching {
            XposedBridge.hookAllMethods(XposedHelpers.findClass(className, cl), method, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!after) guard { block(param) }
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    if (after) guard { block(param) }
                }
            }).size
        }.onFailure { log("hook $className#$method failed: $it") }.getOrDefault(0)
        if (count > 0) synchronized(installed) { installed += label }
        return count > 0
    }

    private inline fun guard(block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            log("callback error ignored: $t")
        }
    }

    /** 日志本身也不能抛出 */
    private fun log(message: String) {
        try {
            XposedBridge.log("$TAG: $message")
        } catch (_: Throwable) {
        }
    }

    private fun onRoute(param: XC_MethodHook.MethodHookParam) {
        val cfg = config
        if (!cfg.enabled) return
        val args = param.args
        val deviceIndex = args.indexOfFirst { it != null && it.javaClass.name == "android.media.AudioDeviceAttributes" }
        if (deviceIndex < 0) return
        val device = args[deviceIndex]
        val uid = uidOf(args)
        if (uid == null) {
            trace("route uid=? unparsed args ${args.map { it?.javaClass?.simpleName }}")
            return
        }
        // 先按 uid 过滤，非目标应用不做任何额外查询
        if (!HookPolicy.isTarget(cfg, uid)) return
        val type = XposedHelpers.callMethod(device, "getType") as? Int
        val a2dp = a2dpConnected()
        if (!HookPolicy.shouldDropRoute(cfg, uid, type, a2dp)) {
            trace("route ${nameOf(uid)} -> type=$type pass (a2dp=$a2dp)")
            return
        }
        val event = HookEvent.key(HookEvent.Kind.ROUTE, nameOf(uid), type, eventSource(args))
        // 置空即“该应用不再请求任何通信设备”，系统按默认规则路由，不会建立 SCO、不会暂停 A2DP
        args[deviceIndex] = null
        record(event)
    }

    private fun onPhoneState(param: XC_MethodHook.MethodHookParam, layer: String) {
        val args = param.args
        if (args.size < 2) return
        val state = args[0] as? Int ?: return
        val uid = args[1] as? Int ?: return
        val cfg = config
        if (callActive && HookPolicy.callEnded(cfg, state, uid)) endCall()
        // 关闭时不做任何查询；所有非 NORMAL 的通话状态都留痕，便于确认 ROM 走的是哪一层
        if (state == HookPolicy.MODE_NORMAL || !cfg.enabled) return
        val target = HookPolicy.isTarget(cfg, uid)
        val a2dp = if (target && state == HookPolicy.MODE_IN_COMMUNICATION) a2dpConnected() else null
        val rewritten = HookPolicy.rewritePhoneState(cfg, state, uid, a2dp == true)
        val name = nameOf(uid)
        trace("setPhoneState[$layer] state=$state $name target=$target a2dp=$a2dp -> $rewritten")
        if (rewritten == state) return
        val event = HookEvent.key(HookEvent.Kind.CALL, name)
        // 查询期间可能刚收到关闭：按最新配置复核，并与接管状态在同一临界区提交
        val started = synchronized(callLock) {
            if (!HookPolicy.isTarget(config, uid)) return
            val first = !callActive
            callActive = true
            first
        }
        args[0] = rewritten
        record(event)
        if (started) updateCallTask()
    }

    private fun endCall() {
        synchronized(callLock) {
            if (!callActive) return
            callActive = false
            pendingConfig?.let {
                config = it
                pendingConfig = null
                trace("call ended, applying deferred config (enabled=${it.enabled})")
            }
        }
        updateCallTask()
        worker.execute {
            guard { resetCallGain() }
            guard { undoMediaDuck() }
        }
    }

    /**
     * 通话音频轨道往往在进入通话模式之后才创建，且可能重建、被焦点逻辑恢复音量，所以通话中周期性重新应用。
     * 音量与压低都没设置时不跑定时任务，也不订阅播放变化。
     */
    private fun updateCallTask() {
        synchronized(callLock) {
            val needed = callActive && (callVolume != null || mediaDuck != null)
            if (needed && callGainTask == null) {
                callGainTask = worker.scheduleWithFixedDelay(
                    {
                        guard { applyCallGain() }
                        guard { applyMediaDuck() }
                    },
                    CALL_GAIN_FIRST_MS,
                    CALL_GAIN_CHECK_MS,
                    TimeUnit.MILLISECONDS,
                )
            } else if (!needed && callGainTask != null) {
                callGainTask?.cancel(false)
                callGainTask = null
                // 通话中把两项都改回默认时，立即恢复已改过的轨道
                if (callActive) {
                    worker.execute {
                        guard { resetCallGain() }
                        guard { undoMediaDuck() }
                    }
                }
            }
        }
        // 注册与注销都会进 AudioService 加锁，放到 worker 上，避开 setPhoneState 的调用栈
        worker.execute { guard { updatePlaybackCallback() } }
    }

    private fun updatePlaybackCallback() {
        val am = audioManager ?: return
        val wanted = callActive && mediaDuck != null
        val current = playbackCallback
        if (wanted && current == null) {
            // 播放器开始、暂停、切换时立即重新压低，不必等定时检查
            val callback = object : AudioManager.AudioPlaybackCallback() {
                override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) = guard { requestDuck() }
            }
            am.registerAudioPlaybackCallback(callback, null)
            playbackCallback = callback
        } else if (!wanted && current != null) {
            am.unregisterAudioPlaybackCallback(current)
            playbackCallback = null
        }
    }

    /**
     * 直接作用在目标应用的通话播放轨道上，不经过系统音量：
     * - ≤100%：PlayerProxy.setVolume（系统做音频焦点闪避用的同一机制，任何类型的轨道都有效）；
     * - >100%：轨道音量保持 1，再在其会话上挂响度增强（自带限幅）。
     * 不改媒体音量，避免游戏语音时把游戏声音也拉响，也不受耳机绝对音量与音量曲线的影响。
     */
    private fun applyCallGain() {
        val am = audioManager ?: return
        // 原声（未设置）时完全不碰轨道，否则会覆盖应用自己的音量（如静音）
        val level = callVolume ?: run {
            resetCallGain()
            return
        }
        val cfg = config
        val players = am.activePlaybackConfigurations
            .filter { it.audioAttributes.usage == AudioAttributes.USAGE_VOICE_COMMUNICATION }
            .filter { (XposedHelpers.callMethod(it, "getClientUid") as? Int)?.let { uid -> HookPolicy.isTarget(cfg, uid) } == true }
        val volume = HookPolicy.playerVolume(level)
        players.forEach { conf ->
            runCatching {
                XposedHelpers.callMethod(XposedHelpers.callMethod(conf, "getPlayerProxy"), "setVolume", volume)
                gainedPlayers += piidOf(conf)
            }.onFailure { trace("setVolume failed: ${it.javaClass.simpleName}") }
        }
        val gain = HookPolicy.boostMillibels(level)
        val sessions = if (gain > 0) {
            players.mapNotNull { XposedHelpers.callMethod(it, "getSessionId") as? Int }.filter { it > 0 }.toSet()
        } else {
            emptySet()
        }
        // 已结束的会话释放，新会话挂上；每个会话单独处理，一个失败不影响其他
        (enhancers.keys - sessions).forEach { session -> enhancers.remove(session)?.let { runCatching { it.release() } } }
        sessions.forEach { session ->
            runCatching { attachBoost(session, gain) }
                .onFailure { trace("LoudnessEnhancer failed (session $session): ${it.javaClass.simpleName}") }
        }
        val summary = "call volume ${(level * 100).toInt()}%: ${players.size} tracks, volume $volume, gain +${gain / 100.0}dB"
        if (summary != lastGainSummary) {
            lastGainSummary = summary
            trace(summary)
        }
    }

    private fun attachBoost(session: Int, gain: Int) {
        enhancers[session]?.let {
            it.setTargetGain(gain)
            return
        }
        val enhancer = LoudnessEnhancer(session)
        try {
            enhancer.setTargetGain(gain)
            check(enhancer.setEnabled(true) == AudioEffect.SUCCESS) { "setEnabled" }
            enhancers[session] = enhancer
        } catch (t: Throwable) {
            // 构造成功但后续失败时必须立即释放，否则原生音效会挂到 GC 才回收
            runCatching { enhancer.release() }
            throw t
        }
    }

    /**
     * 通话期间压低媒体与游戏声音：与系统“闪避”相同，用 VolumeShaper 叠加在播放器自身音量之上，
     * 不覆盖应用设置，结束时平滑回到原音量。ID 与系统的 1~4 错开。
     */
    private fun applyMediaDuck() {
        if (!callActive) return
        val am = audioManager ?: return
        val level = mediaDuck ?: run {
            undoMediaDuck()
            return
        }
        val all = am.activePlaybackConfigurations
        all.filter { HookPolicy.shouldDuck(it.audioAttributes.usage) }.forEach { conf ->
            val piid = piidOf(conf)
            val previous = duckedPlayers[piid]
            if (previous == level) return@forEach
            val instant = HookPolicy.duckInstantly(previous, callDuckStarted)
            runCatching {
                XposedHelpers.callMethod(XposedHelpers.callMethod(conf, "getPlayerProxy"), "applyVolumeShaper", duckShaper(level), duckOperation(instant))
            }
                .onSuccess { duckedPlayers[piid] = level }
                .onFailure { trace("duck failed (piid $piid): ${it.javaClass.simpleName}") }
        }
        // 只丢弃已释放的播放器；改了用途但仍存活的播放器保留记录，挂断时一并恢复
        val alive = all.mapTo(HashSet()) { piidOf(it) }
        duckedPlayers.keys.retainAll(alive)
        callDuckStarted = true
        val summary = "media duck ${(level * 100).toInt()}%: ${duckedPlayers.size} players"
        if (summary != lastDuckSummary) {
            lastDuckSummary = summary
            trace(summary)
        }
    }

    /** 只在接管通话且设置了压低时才排队处理，平时这些回调几乎零开销 */
    private fun requestDuck() {
        if (!callActive || mediaDuck == null) return
        // 一次切换视频会连发多个回调，排队中的那次处理会覆盖它们
        if (!duckQueued.compareAndSet(false, true)) return
        worker.execute {
            duckQueued.set(false)
            // 入队后通话可能已经结束，到 worker 上再确认一次
            guard { applyMediaDuck() }
        }
    }

    /**
     * 不用 REVERSE：通话中调整过比例时，新曲线以 join 方式接在旧音量上，反向播放只会回到那个旧音量。
     * 改为从当前音量渐变到 1，渐变结束后再移除该 shaper，释放播放器上的槽位。
     */
    private fun undoMediaDuck() {
        lastDuckSummary = null
        callDuckStarted = false
        if (duckedPlayers.isEmpty()) return
        val am = audioManager ?: return
        val restored = HashSet<Int>()
        am.activePlaybackConfigurations
            .filter { piidOf(it) in duckedPlayers }
            .forEach { conf ->
                runCatching {
                    XposedHelpers.callMethod(XposedHelpers.callMethod(conf, "getPlayerProxy"), "applyVolumeShaper", duckShaper(1f), duckOperation(false))
                }.onSuccess { restored += piidOf(conf) }
                    .onFailure { trace("restore failed: ${it.javaClass.simpleName}") }
        }
        duckedPlayers.clear()
        if (restored.isEmpty()) return
        val seq = ++restoreSeq
        restored.forEach { restoring[it] = seq }
        worker.schedule({
            // 只移除由这一次恢复负责、且之后没有被重新压低的播放器：通话中关掉压低也要释放槽位，
            // 但被更晚的恢复接手、或又被压下去的不能动
            val mine = restoring.filter { (piid, s) -> s == seq && piid !in duckedPlayers }.keys.toHashSet()
            restoring.keys.removeAll { restoring[it] == seq }
            guard { terminateShapers(mine) }
        }, DUCK_RAMP_MS + 200, TimeUnit.MILLISECONDS)
    }

    private fun terminateShapers(piids: Set<Int>) {
        if (piids.isEmpty()) return
        val am = audioManager ?: return
        val terminate = operation { builder -> XposedHelpers.callMethod(builder, "terminate") }
        am.activePlaybackConfigurations
            .filter { piidOf(it) in piids }
            .forEach { conf ->
                runCatching {
                    XposedHelpers.callMethod(
                        XposedHelpers.callMethod(conf, "getPlayerProxy"),
                        "applyVolumeShaper",
                        XposedHelpers.newInstance(VolumeShaper.Configuration::class.java, DUCK_SHAPER_ID),
                        terminate,
                    )
                }
            }
    }

    private fun duckShaper(level: Float): VolumeShaper.Configuration {
        val builder = VolumeShaper.Configuration.Builder()
        XposedHelpers.callMethod(builder, "setId", DUCK_SHAPER_ID)
        return builder.setCurve(floatArrayOf(0f, 1f), floatArrayOf(1f, level.coerceIn(0f, 1f))).setDuration(DUCK_RAMP_MS).build()
    }

    /**
     * PLAY + 不存在则创建 + 替换同 ID 并接续当前音量，通话中调整比例时不会先弹回原音量。
     * [instant] 时直接跳到曲线终点（与系统闪避新播放器的 PLAY_SKIP_RAMP 相同）。
     */
    private fun duckOperation(instant: Boolean): VolumeShaper.Operation = operation { builder ->
        XposedHelpers.callMethod(builder, "createIfNeeded")
        XposedHelpers.callMethod(builder, "replace", DUCK_SHAPER_ID, true)
        if (instant) XposedHelpers.callMethod(builder, "setXOffset", 1.0f)
    }

    private inline fun operation(configure: (Any) -> Unit): VolumeShaper.Operation {
        val builder = XposedHelpers.newInstance(
            XposedHelpers.findClass("android.media.VolumeShaper\$Operation\$Builder", null),
            VolumeShaper.Operation.PLAY,
        )
        configure(builder)
        return XposedHelpers.callMethod(builder, "build") as VolumeShaper.Operation
    }

    /** 按本次通话实际改过的轨道恢复；挂断时配置可能已换成关闭，不能再按目标应用筛选 */
    private fun resetCallGain() {
        enhancers.values.forEach { runCatching { it.release() } }
        enhancers.clear()
        lastGainSummary = null
        if (gainedPlayers.isEmpty()) return
        val am = audioManager ?: return
        am.activePlaybackConfigurations
            .filter { piidOf(it) in gainedPlayers }
            .forEach { conf -> runCatching { XposedHelpers.callMethod(XposedHelpers.callMethod(conf, "getPlayerProxy"), "setVolume", 1f) } }
        gainedPlayers.clear()
    }

    private fun piidOf(conf: AudioPlaybackConfiguration): Int = XposedHelpers.callMethod(conf, "getPlayerInterfaceId") as Int

    private fun trace(line: String) {
        synchronized(lock) { trace = LogBuffer.append(trace, fmt.format(Date()), line, MAX_EVENTS) }
    }

    /**
     * 请求方身份：Android 16+ 传 AttributionSource；带 isPrivileged 的签名传 uid；
     * 更早的五参签名传的是 pid，需要换算成 uid（见 [HookPolicy.routeIdIsPid]）。
     */
    private fun uidOf(args: Array<Any?>): Int? {
        args.firstOrNull { it is AttributionSource }?.let { return (it as AttributionSource).uid }
        val binderIndex = args.indexOfFirst { it is IBinder }
        val id = args.drop(binderIndex + 1).firstOrNull { it is Int } as? Int ?: return null
        return if (HookPolicy.routeIdIsPid(Build.VERSION.SDK_INT, args.any { it is Boolean })) {
            (XposedHelpers.callStaticMethod(android.os.Process::class.java, "getUidForPid", id) as? Int)?.takeIf { it >= 0 }
        } else {
            id
        }
    }

    /** 只保留 API 名（如 setSpeakerphoneOn(true)），去掉 “from u/pid:…” 便于合并重复记录 */
    private fun eventSource(args: Array<Any?>): String =
        (args.lastOrNull { it is String } as? String)?.substringBefore(" from ")?.removeSuffix(")")?.take(40) ?: "?"

    private fun a2dpConnected(): Boolean {
        val am = audioManager ?: return false
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
    }

    /** 包名查询结果缓存起来：这里处在音频服务的加锁路径上，尽量少做额外查询 */
    private fun nameOf(uid: Int): String {
        synchronized(names) { names[uid] }?.let { return it }
        val name = packageManager?.getPackagesForUid(uid)?.firstOrNull() ?: return "uid $uid"
        synchronized(names) {
            names[uid] = name
            if (names.size > NAME_CACHE_MAX) names.remove(names.keys.first())
        }
        return name
    }

    private fun record(event: String) {
        synchronized(lock) {
            intercepts++
            events = LogBuffer.append(events, fmt.format(Date()), event, MAX_EVENTS)
        }
    }

    private fun status(): HookStatus = synchronized(lock) {
        val cfg = config
        HookStatus(
            version = HookProtocol.VERSION,
            hooks = synchronized(installed) { installed.toList() },
            intercepts = intercepts,
            events = events.map(HookEvent::fromLine),
            enabled = cfg.enabled,
            apps = cfg.packages,
            trace = trace.map { it.toString() },
            callVolume = callVolume,
            mediaDuck = mediaDuck,
            deferred = pendingConfig != null,
            inCall = callActive,
        )
    }

    private fun onConfig(c: Context, intent: Intent) {
        val packages = intent.getStringArrayExtra(HookProtocol.EXTRA_PACKAGES).orEmpty()
        val resolved = packages.map { pkg ->
            pkg to runCatching { HookPolicy.appId(c.packageManager.getPackageUid(pkg, 0)) }.getOrNull()
        }
        // 音量与压低比例即时生效，通话中拖动滑块能马上听到
        callVolume = intent.getFloatExtra(HookProtocol.EXTRA_CALL_VOLUME, -1f).takeIf { it in Config.MIN_CALL_VOLUME..Config.MAX_CALL_VOLUME }
        mediaDuck = intent.getFloatExtra(HookProtocol.EXTRA_MEDIA_DUCK, -1f).takeIf { it in 0f..1f }
        val newConfig = HookConfig(
            enabled = intent.getBooleanExtra(HookProtocol.EXTRA_ENABLED, false),
            callVolume = callVolume,
            appIds = resolved.mapNotNull { it.second }.toSet(),
            packages = resolved.map { (pkg, id) -> if (id == null) "$pkg (not found)" else pkg },
        )
        synchronized(callLock) {
            if (callActive && !HookPolicy.sameTargets(newConfig, config)) {
                pendingConfig = newConfig
            } else {
                // 通话中先关后开回到原配置时，要把之前排队的关闭撤销掉
                config = if (callActive) config.copy(callVolume = newConfig.callVolume) else newConfig
                pendingConfig = null
            }
        }
        updateCallTask()
    }

    private fun registerReceiver(ctx: Context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) = guard {
                if (intent.hasExtra(HookProtocol.EXTRA_ENABLED)) onConfig(c, intent)
                if (isOrderedBroadcast) {
                    resultCode = HookProtocol.RESULT_OK
                    resultData = status().encode()
                }
            }
        }
        val filter = IntentFilter(HookProtocol.ACTION)
        // 需要从本应用跨进程发送所以必须导出；用同签名权限限定发送方，防止其他应用篡改配置
        ContextCompat.registerReceiver(ctx, receiver, filter, HookProtocol.PERMISSION, null, ContextCompat.RECEIVER_EXPORTED)
    }
}
