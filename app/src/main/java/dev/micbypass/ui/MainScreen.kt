package dev.micbypass.ui

import android.Manifest
import android.app.LocaleManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.LocaleList
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.micbypass.R
import dev.micbypass.app
import dev.micbypass.core.Config
import dev.micbypass.core.DeviceTypes
import dev.micbypass.core.HookEvent
import dev.micbypass.core.HookProtocol
import dev.micbypass.core.HookStatus
import dev.micbypass.core.InputTarget
import dev.micbypass.core.ModuleSpec
import dev.micbypass.core.ModuleState
import dev.micbypass.core.ModuleStatus
import dev.micbypass.core.OutputTarget
import dev.micbypass.core.PolicyEngine
import dev.micbypass.core.RiskyFeature
import dev.micbypass.core.WorkMode
import dev.micbypass.data.Runtime
import dev.micbypass.data.RuntimeStatus
import dev.micbypass.system.BondedDevice
import dev.micbypass.system.HookClient
import dev.micbypass.system.Labels
import dev.micbypass.system.LsposedLauncher
import dev.micbypass.system.ModuleInstaller
import dev.micbypass.system.Privilege
import dev.micbypass.system.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** 页面里的一次性提示走 Scaffold 的 Snackbar。 */
val LocalSnackbar = staticCompositionLocalOf { SnackbarHostState() }

// 官方 KernelSU 管理器及常见分支的包名
private val KERNELSU_PACKAGES = listOf("me.weishu.kernelsu", "com.rifsxd.ksunext", "com.sukisu.ultra")

/** 首页要展示的整体状态，决定标题、副标题与指示灯颜色。 */
private enum class Readiness { OFF, ACTIVE, IN_CALL, NOT_ACTIVATED, NEED_MODULE, NO_APPS }

private val Readiness.working get() = this == Readiness.ACTIVE || this == Readiness.IN_CALL

@Composable
fun MainScreen(onOpenApps: () -> Unit, onOpenLog: () -> Unit, onOpenAbout: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.app
    val store = app.store
    val config by store.config.collectAsStateWithLifecycle()
    val status by Runtime.status.collectAsStateWithLifecycle()
    val notice by store.safetyNotice.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()

    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        refresh++
        // 回到前台时重新同步一次，拿到最新的拦截记录
        app.refresh()
    }

    var advanced by rememberSaveable { mutableStateOf(false) }
    var confirmRegular by remember { mutableStateOf(false) }
    var blockedSwitch by remember { mutableStateOf(false) }
    val hookActive = HookClient.isActive(status.hook)
    val privileged = remember(refresh) { Privilege.isPrivileged(context) }
    fun toast(text: String?) {
        if (text != null) scope.launch { snackbar.showSnackbar(text) }
    }

    val runtimePerms = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Manifest.permission.BLUETOOTH_CONNECT)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val missingRuntime = remember(refresh) {
        runtimePerms.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        app.bluetooth.ensureProxies()
        refresh++
        app.refresh()
    }

    // 只在界面可见时轮询耳机与通话状态，退到后台立即停止。
    // Xposed 模式没有后台服务，通话状态由这里直接读取，变化时向 hook 取一次最新状态
    var devices by remember { mutableStateOf<List<BondedDevice>>(emptyList()) }
    var audioMode by remember { mutableIntStateOf(AudioManager.MODE_NORMAL) }
    val am = remember { context.getSystemService(AudioManager::class.java) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                // 蓝牙与音频查询都是跨进程调用，整批放到 IO 线程
                val (list, mode) = withContext(Dispatchers.IO) {
                    app.bluetooth.ensureProxies()
                    app.bluetooth.bondedDevices() to am.mode
                }
                devices = list
                if (mode != audioMode) {
                    audioMode = mode
                    app.refresh()
                }
                delay(DEVICE_POLL_MS)
            }
        }
    }

    val readiness = when {
        !config.enabled -> Readiness.OFF
        config.mode == WorkMode.XPOSED && !hookActive -> Readiness.NOT_ACTIVATED
        config.mode == WorkMode.REGULAR && !privileged -> Readiness.NEED_MODULE
        config.mode == WorkMode.XPOSED && status.hook?.inCall == true -> Readiness.IN_CALL
        config.mode == WorkMode.REGULAR && status.audioMode == AudioManager.MODE_IN_COMMUNICATION &&
            (status.holdingNormal || status.callOutputTypes?.contains(DeviceTypes.BLUETOOTH_A2DP) == true) -> Readiness.IN_CALL
        config.targetApps.isEmpty() -> Readiness.NO_APPS
        else -> Readiness.ACTIVE
    }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Spacer(Modifier.height(2.dp))
        AnimatedVisibility(notice != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            notice?.let { SafetyNotice(it) { store.setSafetyNotice(null) } }
        }

        Reveal(0) {
            Hero(
                config = config,
                status = status,
                devices = devices,
                readiness = readiness,
                onToggle = { on -> store.update { it.copy(enabled = on) } },
            )
        }

        AnimatedVisibility(missingRuntime.isNotEmpty(), enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Banner(stringResource(R.string.perm_needed), stringResource(R.string.action_grant)) {
                launcher.launch(missingRuntime.toTypedArray())
            }
        }

        Reveal(1) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(stringResource(R.string.section_mode))
                ModePicker(
                    options = listOf(
                        WorkMode.XPOSED to stringResource(R.string.mode_xposed),
                        WorkMode.REGULAR to stringResource(R.string.mode_regular),
                    ),
                    selected = config.mode,
                    onSelect = { mode ->
                        // 通话中切换会让 hook 与耳机通话通道的状态错位，必须等通话结束
                        if (mode != config.mode && !PolicyEngine.canSwitchMode(am.mode)) {
                            blockedSwitch = true
                        } else if (mode == WorkMode.REGULAR && config.mode != WorkMode.REGULAR) {
                            confirmRegular = true
                        } else {
                            store.update { it.copy(mode = mode) }
                        }
                    },
                )
            }
        }

        Reveal(2) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel(stringResource(R.string.section_takeover))
                Panel {
                    TargetAppsRow(config.targetApps, onOpenApps)
                    PanelDivider()
                    if (config.mode == WorkMode.XPOSED) {
                        HookRow(
                            status = status.hook,
                            active = hookActive,
                            onOpenManager = {
                                scope.launch { toast(withContext(Dispatchers.IO) { LsposedLauncher.open(context) }) }
                            },
                        )
                    } else {
                        RegularRow(privileged = privileged, blocked = status.blocked.isNotEmpty(), onSetup = { advanced = true })
                    }
                }
            }
        }

        AnimatedVisibility(
            config.mode == WorkMode.XPOSED,
            enter = expandVertically(tween(Motion.MEDIUM, easing = Motion.EaseOut)) + fadeIn(),
            exit = shrinkVertically(tween(Motion.MEDIUM, easing = Motion.EaseOut)) + fadeOut(),
        ) {
            Reveal(3) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionLabel(stringResource(R.string.section_calls))
                    Panel {
                        CallVolumeRow(config, hookActive) { v -> store.update { it.copy(callVolume = v) } }
                        PanelDivider()
                        MediaDuckRow(config, hookActive) { v -> store.update { it.copy(mediaDuck = v) } }
                    }
                }
            }
        }

        Reveal(4) {
            ExpandHeader(stringResource(R.string.section_advanced), expanded = advanced, onToggle = { advanced = !advanced })
        }
        AnimatedVisibility(
            visible = advanced,
            enter = expandVertically(tween(Motion.MEDIUM, easing = Motion.EaseOut)) + fadeIn(tween(Motion.MEDIUM)),
            exit = shrinkVertically(tween(Motion.MEDIUM, easing = Motion.EaseOut)) + fadeOut(tween(Motion.SHORT)),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Advanced(
                    config = config,
                    status = status,
                    privileged = privileged,
                    refresh = refresh,
                    onRefresh = { refresh++ },
                    onMessage = ::toast,
                    onOpenLog = onOpenLog,
                    onOpenAbout = onOpenAbout,
                )
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(20.dp))
    }

    if (blockedSwitch) {
        AlertDialog(
            onDismissRequest = { blockedSwitch = false },
            title = { Text(stringResource(R.string.switch_blocked_title)) },
            text = { Text(stringResource(R.string.switch_blocked_text)) },
            confirmButton = { TextButton(onClick = { blockedSwitch = false }) { Text(stringResource(R.string.action_ok)) } },
        )
    }

    if (confirmRegular) {
        AlertDialog(
            onDismissRequest = { confirmRegular = false },
            title = { Text(stringResource(R.string.regular_confirm_title)) },
            text = { Text(stringResource(R.string.regular_confirm_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmRegular = false
                    // 对话框打开期间可能来电，提交前再查一次
                    if (PolicyEngine.canSwitchMode(am.mode)) store.update { it.copy(mode = WorkMode.REGULAR) } else blockedSwitch = true
                }) { Text(stringResource(R.string.action_switch)) }
            },
            dismissButton = { TextButton(onClick = { confirmRegular = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun Hero(
    config: Config,
    status: RuntimeStatus,
    devices: List<BondedDevice>,
    readiness: Readiness,
    onToggle: (Boolean) -> Unit,
) {
    val p = LocalPalette.current
    val focus = devices.firstOrNull { it.aclConnected }
    val working = readiness.working
    val modeName = stringResource(if (config.mode == WorkMode.XPOSED) R.string.mode_xposed else R.string.mode_regular)
    val headline = stringResource(
        when (readiness) {
            Readiness.OFF -> R.string.hero_off
            Readiness.ACTIVE -> R.string.hero_active
            Readiness.IN_CALL -> R.string.hero_in_call
            Readiness.NOT_ACTIVATED -> R.string.hero_not_activated
            Readiness.NEED_MODULE -> R.string.hero_need_module
            Readiness.NO_APPS -> R.string.hero_no_apps
        },
    )
    val detail = when (readiness) {
        Readiness.OFF -> stringResource(R.string.detail_off)
        Readiness.ACTIVE -> stringResource(R.string.detail_active, modeName)
        Readiness.IN_CALL -> stringResource(R.string.detail_in_call)
        Readiness.NOT_ACTIVATED -> stringResource(R.string.detail_not_activated)
        Readiness.NEED_MODULE -> stringResource(R.string.detail_need_module)
        Readiness.NO_APPS -> stringResource(R.string.detail_no_apps, modeName)
    }
    val accent by animateColorAsState(
        when {
            working -> p.displaySignal
            readiness == Readiness.OFF -> p.displayMuted
            else -> p.displayCut
        },
        tween(Motion.MEDIUM),
        label = "accent",
    )
    val headsetMicLive = !working && status.communicationType in HEADSET_MIC_TYPES
    val audio = if (focus?.a2dpState == BluetoothProfile.STATE_CONNECTED) Link.LIVE else Link.IDLE
    val headsetMic = when {
        working -> Link.CUT
        headsetMicLive -> Link.LIVE
        else -> Link.IDLE
    }

    // 从关到开时，仪表窗里扫过一道光
    val sweep = remember { Animatable(1f) }
    var lastWorking by rememberSaveable { mutableStateOf(working) }
    LaunchedEffect(working) {
        if (working && !lastWorking) {
            sweep.snapTo(0f)
            sweep.animateTo(1f, tween(900, easing = Motion.EaseOut))
        }
        lastWorking = working
    }

    Panel {
        Column(
            Modifier
                .padding(6.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(p.display)
                .drawWithContent {
                    drawContent()
                    val s = sweep.value
                    if (s < 1f) {
                        val band = size.width * 0.35f
                        val x = -band + (size.width + band * 2) * s
                        drawRect(
                            Brush.horizontalGradient(
                                listOf(Color.Transparent, p.displaySignal.copy(alpha = 0.16f), Color.Transparent),
                                startX = x - band,
                                endX = x + band,
                            ),
                        )
                    }
                }
                .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Lamp(accent, pulsing = working)
                Spacer(Modifier.width(12.dp))
                Fade(headline, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) { text ->
                    Text(text, style = MaterialTheme.typography.headlineMedium, color = accent, maxLines = 1)
                }
                ModeTag(modeName)
            }
            Fade(detail, Modifier.padding(start = 22.dp, top = 2.dp)) { text ->
                Text(text, style = MaterialTheme.typography.bodyMedium, color = p.displayMuted)
            }
            Spacer(Modifier.height(20.dp))
            val headsetName = focus?.name ?: stringResource(R.string.route_headset)
            val phoneName = stringResource(R.string.route_phone)
            RouteDiagram(
                headsetName = headsetName,
                phoneName = phoneName,
                audioLabel = stringResource(R.string.route_audio),
                micLabel = stringResource(R.string.route_mic),
                audio = audio,
                headsetMic = headsetMic,
                // 只在 MicBypass 生效、确实改用手机麦克风时点亮
                phoneMicLive = working,
                description = stringResource(
                    R.string.route_a11y,
                    linkLabel(audio),
                    linkLabel(headsetMic),
                    linkLabel(if (working) Link.LIVE else Link.IDLE),
                ),
            )
        }
        SwitchRow(
            title = stringResource(R.string.enable_title),
            subtitle = if (!config.enabled && status.hook?.deferred == true) stringResource(R.string.enable_deferred) else null,
            checked = config.enabled,
            onChange = onToggle,
        )
    }
}

@Composable
private fun linkLabel(link: Link) = stringResource(
    when (link) {
        Link.LIVE -> R.string.link_live
        Link.IDLE -> R.string.link_idle
        Link.CUT -> R.string.link_cut
    },
)

/** 状态灯：工作时外圈呼吸。 */
@Composable
private fun Lamp(color: Color, pulsing: Boolean) {
    val halo = if (pulsing) {
        rememberInfiniteTransition(label = "lamp").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart),
            label = "halo",
        )
    } else {
        remember { mutableFloatStateOf(1f) }
    }
    Canvas(Modifier.size(10.dp)) {
        val r = size.minDimension / 2
        val t = halo.value
        if (pulsing) drawCircle(color.copy(alpha = 0.45f * (1f - t)), r * (1f + 1.4f * t), Offset(size.width / 2, size.height / 2))
        drawCircle(color, r)
    }
}

@Composable
private fun ModeTag(text: String) {
    val p = LocalPalette.current
    Text(
        text.uppercase(),
        Modifier
            .border(1.dp, p.displayLine, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        style = MaterialTheme.typography.labelSmall,
        color = p.displayMuted,
        maxLines = 1,
    )
}

@Composable
private fun Banner(text: String, action: String, onClick: () -> Unit) {
    val p = LocalPalette.current
    Panel {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(p.cut, CircleShape))
            Spacer(Modifier.width(10.dp))
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = p.ink)
            PrimaryButton(action, true, onClick = onClick)
        }
    }
}

@Composable
private fun TargetAppsRow(packages: Set<String>, onOpen: () -> Unit) {
    val context = LocalContext.current
    val p = LocalPalette.current
    val sorted = remember(packages) { packages.sorted() }
    val labels by produceState(emptyList<String>(), sorted) {
        value = withContext(Dispatchers.IO) { sorted.map { PackageIcons.label(context, it) }.sorted() }
    }
    val separator = stringResource(R.string.list_separator)
    val summary = when {
        packages.isEmpty() -> stringResource(R.string.apps_none)
        labels.isEmpty() -> null
        labels.size <= 2 -> labels.joinToString(separator)
        else -> labels.take(2).joinToString(separator) + " +${labels.size - 2}"
    }
    NavRow(
        title = stringResource(R.string.apps_title),
        summary = summary,
        onClick = onOpen,
        summaryColor = if (packages.isEmpty()) p.cut else p.muted,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconStack(sorted)
                Spacer(Modifier.width(6.dp))
                Chevron()
            }
        },
    )
}

/** 选中应用的图标叠放，最多 4 个。 */
@Composable
private fun IconStack(packages: List<String>) {
    val p = LocalPalette.current
    val shown = packages.take(4)
    val slot = IconSizeSmall + 4.dp
    Box(Modifier.width(if (shown.isEmpty()) 0.dp else slot + ICON_STEP * (shown.size - 1))) {
        shown.forEachIndexed { i, pkg ->
            // 按包名区分条目：移除前面的应用时，后面的图标不会沿用旧位置的状态
            key(pkg) {
                Reveal(i) {
                    // 图标本身已带形状，只在背后垫一圈面板色，叠放时彼此分开
                    Box(
                        Modifier.offset(x = ICON_STEP * i).size(slot).background(p.raised, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { PackageIcon(pkg, IconSizeSmall) }
                }
            }
        }
    }
}

@Composable
private fun HookRow(status: HookStatus?, active: Boolean, onOpenManager: () -> Unit) {
    val context = LocalContext.current
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("LSPosed", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = p.ink)
            if (active && status != null) {
                StatusPill(pluralStringResource(R.plurals.lsposed_active, status.intercepts, status.intercepts), Tone.GOOD)
            } else {
                StatusPill(stringResource(R.string.lsposed_inactive), Tone.WARN)
            }
        }
        when {
            active && status != null && status.version < HookProtocol.VERSION -> Hint(stringResource(R.string.lsposed_old), color = p.cut)
            active && status != null -> {
                val latest = status.events.firstOrNull()
                val text by produceState<String?>(null, latest) {
                    value = latest?.let { e: HookEvent ->
                        withContext(Dispatchers.IO) { Labels.event(context, e) { pkg -> PackageIcons.label(context, pkg) } }
                    }
                }
                Fade(text) { if (it != null) EventText(it) }
            }
            else -> {
                Hint(stringResource(R.string.lsposed_setup))
                SecondaryButton(stringResource(R.string.lsposed_open), onClick = onOpenManager)
            }
        }
    }
}

@Composable
private fun EventText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = LocalPalette.current.muted,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun RegularRow(privileged: Boolean, blocked: Boolean, onSetup: () -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.regular_title), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = p.ink)
            when {
                !privileged -> StatusPill(stringResource(R.string.regular_need_module), Tone.WARN)
                blocked -> StatusPill(stringResource(R.string.regular_blocked), Tone.GOOD)
                else -> StatusPill(stringResource(R.string.regular_normal), Tone.OFF)
            }
        }
        Hint(stringResource(R.string.regular_hint))
        if (!privileged) SecondaryButton(stringResource(R.string.regular_setup), onClick = onSetup)
    }
}

/** 通话音量相对原声的倍数，由 hook 直接作用在通话轨道上；100% 即不调整。 */
@Composable
private fun CallVolumeRow(config: Config, hookActive: Boolean, onChange: (Float?) -> Unit) {
    val p = LocalPalette.current
    var value by remember(config.callVolume) { mutableFloatStateOf(config.callVolume ?: 1f) }
    val percent = (value * 100).roundToInt()
    SliderRow(
        title = stringResource(R.string.call_volume_title),
        value = value,
        onValueChange = { value = it },
        onValueChangeFinished = { onChange(if (value == 1f) null else value) },
        valueRange = Config.MIN_CALL_VOLUME..Config.MAX_CALL_VOLUME,
        readout = if (percent == 100) stringResource(R.string.call_volume_original) else "$percent%",
        readoutColor = if (value > 1f) p.cut else p.ink,
        hint = stringResource(
            when {
                value > 2.5f -> R.string.call_volume_hint_loud
                value > 1f -> R.string.call_volume_hint_boost
                else -> R.string.call_volume_hint
            },
        ),
        enabled = hookActive,
        snap = 1f,
    )
}

/** 接管通话期间把媒体与游戏声音压低到的比例；100% 即不压低。 */
@Composable
private fun MediaDuckRow(config: Config, hookActive: Boolean, onChange: (Float?) -> Unit) {
    var value by remember(config.mediaDuck) { mutableFloatStateOf(config.mediaDuck ?: 1f) }
    val percent = (value * 100).roundToInt()
    SliderRow(
        title = stringResource(R.string.duck_title),
        value = value,
        onValueChange = { value = it },
        onValueChangeFinished = { onChange(if (value >= 0.995f) null else value) },
        valueRange = 0f..1f,
        readout = if (percent >= 100) stringResource(R.string.duck_off) else "$percent%",
        hint = stringResource(R.string.duck_hint),
        enabled = hookActive,
        snap = 1f,
    )
}

@Composable
private fun Advanced(
    config: Config,
    status: RuntimeStatus,
    privileged: Boolean,
    refresh: Int,
    onRefresh: () -> Unit,
    onMessage: (String?) -> Unit,
    onOpenLog: () -> Unit,
    onOpenAbout: () -> Unit,
) {
    val context = LocalContext.current
    val store = context.app.store
    val router = context.app.router

    val inputOptions = listOf(
        InputTarget.SYSTEM to stringResource(R.string.target_system),
        InputTarget.BUILTIN_MIC to stringResource(R.string.target_builtin_mic),
        InputTarget.WIRED_MIC to stringResource(R.string.target_wired),
        InputTarget.USB_MIC to stringResource(R.string.target_usb),
    )
    val outputOptions = listOf(
        OutputTarget.SYSTEM to stringResource(R.string.target_system),
        OutputTarget.BLUETOOTH to stringResource(R.string.target_bluetooth),
        OutputTarget.SPEAKER to stringResource(R.string.target_speaker),
        OutputTarget.EARPIECE to stringResource(R.string.target_earpiece),
        OutputTarget.WIRED to stringResource(R.string.target_wired),
        OutputTarget.USB to stringResource(R.string.target_usb),
    )

    Panel {
        ChoiceRow(stringResource(R.string.routing_input), inputOptions, config.routing.input, privileged && router.supportsInput) { v ->
            store.update { it.copy(routing = it.routing.copy(input = v)) }
        }
        PanelDivider()
        ChoiceRow(stringResource(R.string.routing_output), outputOptions, config.routing.mediaOutput, privileged && router.supportsOutput) { v ->
            store.update { it.copy(routing = it.routing.copy(mediaOutput = v)) }
        }
    }

    ModulePanel(privileged, refresh, onRefresh, onMessage)

    Panel {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
            KeyValue(stringResource(R.string.status_service), stringResource(if (status.serviceRunning) R.string.status_running else R.string.status_stopped))
            KeyValue(stringResource(R.string.status_audio_mode), stringArrayResource(R.array.audio_modes).getOrElse(status.audioMode) { status.audioMode.toString() })
            status.callOutputTypes?.let { types ->
                val separator = stringResource(R.string.list_separator)
                KeyValue(stringResource(R.string.status_call_output), types.joinToString(separator) { Labels.device(context, it) })
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            PanelDivider()
            LanguageRow()
        }
        PanelDivider()
        NavRow(stringResource(R.string.action_logs), null, onOpenLog)
        PanelDivider()
        NavRow(stringResource(R.string.about_title), null, onOpenAbout)
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun LanguageRow() {
    val context = LocalContext.current
    val options = listOf(
        "" to stringResource(R.string.lang_system),
        "zh-CN" to stringResource(R.string.lang_zh),
        "en" to stringResource(R.string.lang_en),
    )
    val current = remember { currentLanguage(context) }
    ChoiceRow(stringResource(R.string.language), options, options.firstOrNull { it.first == current }?.first ?: "", true) { tag ->
        setLanguage(context, tag)
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun currentLanguage(context: Context): String {
    val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
    if (locales.isEmpty) return ""
    return if (locales[0].language == "zh") "zh-CN" else "en"
}

/** Android 13+ 的应用语言：系统会保存设置并自动重建界面。 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun setLanguage(context: Context, tag: String) {
    context.getSystemService(LocaleManager::class.java).applicationLocales =
        if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
}

@Composable
private fun ModulePanel(privileged: Boolean, refresh: Int, onRefresh: () -> Unit, onMessage: (String?) -> Unit) {
    val context = LocalContext.current
    val p = LocalPalette.current
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val busy by ModuleInstaller.running.collectAsStateWithLifecycle()
    // 只在展开“高级”时才调用 su 查询，避免每次打开应用都起 root 进程
    val info by produceState<Pair<Boolean, ModuleStatus?>?>(null, refresh) {
        value = withContext(Dispatchers.IO) {
            val root = RootShell.available()
            root to (if (root) ModuleInstaller(context).status() else null)
        }
    }

    fun run(block: (ModuleInstaller) -> String?) {
        if (busy) return
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { block(ModuleInstaller(context)) }
                    .getOrElse { resources.getString(R.string.failed_reason, it.message ?: it.javaClass.simpleName) }
            }
            onMessage(result)
            onRefresh()
        }
    }

    Panel {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val root = info?.first
            val module = info?.second
            val moduleOld = module?.moduleVersionCode?.let { it < ModuleSpec.REQUIRED_MODULE_VERSION } == true
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.module_title), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = p.ink)
                val (label, tone) = when {
                    privileged -> stringResource(R.string.module_active) to Tone.GOOD
                    root == null -> stringResource(R.string.module_checking) to Tone.OFF
                    root == false -> stringResource(R.string.module_no_root) to Tone.WARN
                    module == null -> "—" to Tone.OFF
                    else -> moduleStateLabel(module.state) to (if (module.state == ModuleState.ACTIVE) Tone.GOOD else Tone.WARN)
                }
                StatusPill(label, tone)
            }
            Hint(
                stringResource(
                    when {
                        module?.needsMetamodule == true -> R.string.module_need_meta
                        module?.state == ModuleState.PENDING_REBOOT -> R.string.module_reboot_hint
                        else -> R.string.module_hint
                    },
                ),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // 状态查询失败（module == null）时不提供安装，免得把已装的模块当成没装
                val installable = root == true && !privileged && module != null && (module.state == ModuleState.NOT_INSTALLED || moduleOld)
                if (installable || (root == true && moduleOld)) {
                    PrimaryButton(stringResource(if (moduleOld) R.string.module_update else R.string.module_install), !busy) { run { it.install() } }
                }
                if (module?.state == ModuleState.PENDING_REBOOT || module?.state == ModuleState.REMOVE_PENDING ||
                    (module?.state == ModuleState.NOT_MOUNTED && !module.needsMetamodule)
                ) {
                    SecondaryButton(stringResource(R.string.module_reboot), enabled = !busy) { run { it.reboot() } }
                }
                if (module?.needsMetamodule == true) {
                    SecondaryButton(stringResource(R.string.module_open_kernelsu)) {
                        val intent = KERNELSU_PACKAGES.firstNotNullOfOrNull { context.packageManager.getLaunchIntentForPackage(it) }
                        if (intent != null) context.startActivity(intent) else onMessage(resources.getString(R.string.kernelsu_not_found))
                    }
                }
                if (module != null && module.state != ModuleState.NOT_INSTALLED && module.state != ModuleState.REMOVE_PENDING) {
                    SecondaryButton(stringResource(R.string.module_remove), enabled = !busy) { run { it.uninstall() } }
                }
            }
        }
    }
}

@Composable
private fun <T> ChoiceRow(title: String, options: List<Pair<T, String>>, selected: T, enabled: Boolean, onSelect: (T) -> Unit) {
    val p = LocalPalette.current
    var open by remember { mutableStateOf(false) }
    val label = options.firstOrNull { it.first == selected }?.second.orEmpty()
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled, role = Role.DropdownList) { open = true }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = if (enabled) p.ink else p.muted)
            Fade(label) { Text(it, style = MaterialTheme.typography.labelLarge, color = p.muted) }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = RoundedCornerShape(14.dp)) {
            options.forEach { (value, text) ->
                DropdownMenuItem(
                    text = { Text(text, color = if (value == selected) p.ink else p.muted) },
                    onClick = {
                        open = false
                        onSelect(value)
                    },
                )
            }
        }
    }
}

@Composable
private fun moduleStateLabel(state: ModuleState) = stringResource(
    when (state) {
        ModuleState.NOT_INSTALLED -> R.string.module_state_not_installed
        ModuleState.PENDING_REBOOT -> R.string.module_state_pending_reboot
        ModuleState.REMOVE_PENDING -> R.string.module_state_remove_pending
        ModuleState.DISABLED -> R.string.module_state_disabled
        ModuleState.NOT_MOUNTED -> R.string.module_state_not_mounted
        ModuleState.OUTDATED -> R.string.module_state_outdated
        ModuleState.ACTIVE -> R.string.module_active
    },
)

/** 崩溃保护的说明。存的是功能名，按当前语言渲染；旧版本存的整句文字原样显示。 */
@Composable
private fun SafetyNotice(stored: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val p = LocalPalette.current
    val feature = RiskyFeature.entries.firstOrNull { it.name == stored }
    val text = if (feature != null) stringResource(R.string.notice_crash, Labels.feature(context, feature)) else stored
    Panel {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(p.cut, CircleShape))
                Spacer(Modifier.width(10.dp))
                Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = p.ink)
            }
            SecondaryButton(stringResource(R.string.action_ok), onClick = onDismiss)
        }
    }
}

private const val DEVICE_POLL_MS = 3_000L
private val ICON_STEP = 20.dp

/** 通信设备是这些类型时，说明耳机麦克风正在被使用 */
private val HEADSET_MIC_TYPES = setOf(DeviceTypes.BLUETOOTH_SCO, DeviceTypes.BLE_HEADSET)
