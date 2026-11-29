package dev.micbypass.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.micbypass.R

/** 面板分组：同一组内用分隔线区分条目，而不是每项一张卡片。 */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPalette.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = p.raised,
        border = BorderStroke(1.dp, p.line),
    ) { Column(Modifier.animateContentSize(tween(Motion.MEDIUM, easing = Motion.EaseOut)), content = content) }
}

@Composable
fun PanelDivider() = HorizontalDivider(Modifier.padding(start = 16.dp), color = LocalPalette.current.line, thickness = 1.dp)

/** 面板上方的分组标题：小号、宽字距，像调音台上的丝印。 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(start = 6.dp, end = 2.dp, top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text.uppercase(),
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelSmall,
            color = LocalPalette.current.muted,
        )
        trailing?.invoke()
    }
}

/**
 * 首次进入时依次淡入上移。状态存在 SaveableStateHolder 里，返回本页时不会重播。
 */
@Composable
fun Reveal(index: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var shown by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val progress by animateFloatAsState(
        if (shown) 1f else 0f,
        tween(Motion.LONG, delayMillis = index * Motion.STAGGER, easing = Motion.EaseOut),
        label = "reveal",
    )
    val density = LocalDensity.current
    Box(
        modifier.graphicsLayer {
            alpha = progress
            translationY = (1f - progress) * with(density) { 20.dp.toPx() }
        },
    ) { content() }
}

@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    val p = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    Row(
        modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch) { on ->
                haptics.performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                onChange(on)
            }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = if (enabled) p.ink else p.muted)
            Fade(subtitle) { if (it != null) Text(it, style = MaterialTheme.typography.bodySmall, color = p.muted) }
        }
        // 点击由整行 toggleable 处理，避免读屏重复播报
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedTrackColor = p.signal,
                checkedThumbColor = p.onSignal,
                checkedBorderColor = p.signal,
                uncheckedTrackColor = p.surface,
                uncheckedBorderColor = p.line,
                uncheckedThumbColor = p.muted,
            ),
        )
    }
}

/** 列表行：标题 + 摘要 + 右侧附加内容，整行可点。 */
@Composable
fun NavRow(
    title: String,
    summary: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summaryColor: Color = LocalPalette.current.muted,
    trailing: @Composable () -> Unit = { Chevron() },
) {
    val p = LocalPalette.current
    Row(
        modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = p.ink)
            Fade(summary) { if (it != null) Text(it, style = MaterialTheme.typography.bodySmall, color = summaryColor) }
        }
        trailing()
    }
}

@Composable
fun Chevron(modifier: Modifier = Modifier) {
    Icon(painterResource(R.drawable.ic_chevron_right), null, modifier.size(20.dp), tint = LocalPalette.current.muted)
}

@Composable
fun Glyph(@DrawableRes id: Int, modifier: Modifier = Modifier, tint: Color = LocalPalette.current.ink) {
    Icon(painterResource(id), null, modifier, tint = tint)
}

@Composable
fun KeyValue(key: String, value: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(key, Modifier.weight(0.4f), style = MaterialTheme.typography.bodySmall, color = p.muted)
        Text(value, Modifier.weight(0.6f), style = MaterialTheme.typography.bodySmall, color = p.ink)
    }
}

@Composable
fun Hint(text: String, modifier: Modifier = Modifier, color: Color = LocalPalette.current.muted) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = color)
}

/** 文字内容变化时上下滑动交替，用于状态与数值。 */
@Composable
fun <T> Fade(target: T, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    AnimatedContent(
        targetState = target,
        modifier = modifier,
        transitionSpec = {
            (fadeIn(tween(Motion.MEDIUM)) + slideInVertically(tween(Motion.MEDIUM, easing = Motion.EaseOut)) { it / 3 }) togetherWith
                (fadeOut(tween(Motion.SHORT)) + slideOutVertically(tween(Motion.SHORT)) { -it / 3 })
        },
        contentAlignment = Alignment.CenterStart,
        label = "fade",
    ) { content(it) }
}

enum class Tone { GOOD, WARN, OFF }

/** 状态标签：颜色随状态平滑过渡。 */
@Composable
fun StatusPill(text: String, tone: Tone, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val fg by animateColorAsState(
        when (tone) {
            Tone.GOOD -> p.ink
            Tone.WARN -> p.cut
            Tone.OFF -> p.muted
        },
        label = "pillFg",
    )
    val dot by animateColorAsState(
        when (tone) {
            Tone.GOOD -> p.signal
            Tone.WARN -> p.cut
            Tone.OFF -> p.line
        },
        label = "pillDot",
    )
    Row(
        modifier
            .clip(CircleShape)
            .background(p.surface)
            .border(1.dp, p.line, CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).background(dot, CircleShape))
        Spacer(Modifier.width(6.dp))
        Fade(text) { Text(it, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1) }
    }
}

/** 硬件拨档式的分段选择：琥珀色滑块带弹性地滑到选中项。 */
@Composable
fun <T> ModePicker(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    val index = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    val shape = RoundedCornerShape(14.dp)
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(shape)
            .background(p.raised)
            .border(1.dp, p.line, shape)
            .padding(4.dp),
    ) {
        val segment = maxWidth / options.size
        val density = LocalDensity.current
        val target = with(density) { IntOffset((segment * index).roundToPx(), 0) }
        val offset by animateIntOffsetAsState(target, Motion.offsetSpring, label = "thumb")
        Box(
            Modifier
                .offset { offset }
                .width(segment)
                .fillMaxHeight()
                .clip(RoundedCornerShape(10.dp))
                .background(p.signal),
        )
        Row(Modifier.fillMaxWidth().fillMaxHeight().selectableGroup()) {
            options.forEachIndexed { i, (value, label) ->
                val on = i == index
                val color by animateColorAsState(if (on) p.onSignal else p.muted, label = "modeText")
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(10.dp))
                        .selectable(selected = on, role = Role.RadioButton) {
                            if (!on) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            onSelect(value)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, style = MaterialTheme.typography.labelLarge, color = color, textAlign = TextAlign.Center, maxLines = 1)
                }
            }
        }
    }
}

/**
 * 带数值读数的滑块行。[snap] 把接近的值吸附到该点，并给一次触感反馈。
 */
@Composable
fun SliderRow(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    readout: String,
    hint: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    readoutColor: Color = LocalPalette.current.ink,
    snap: Float? = null,
) {
    val p = LocalPalette.current
    val haptics = LocalHapticFeedback.current
    val span = valueRange.endInclusive - valueRange.start
    Column(modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = if (enabled) p.ink else p.muted)
            val color by animateColorAsState(if (enabled) readoutColor else p.muted, label = "readout")
            Text(readout, style = MaterialTheme.typography.titleMedium, color = color)
        }
        Slider(
            value = value,
            onValueChange = { v ->
                val snapped = if (snap != null && kotlin.math.abs(v - snap) < span * 0.012f) snap else v
                if (snapped == snap && value != snap) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                onValueChange(snapped)
            },
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = p.signal,
                activeTrackColor = p.signal,
                inactiveTrackColor = p.line,
                disabledThumbColor = p.line,
                disabledActiveTrackColor = p.line,
                disabledInactiveTrackColor = p.surface,
            ),
            modifier = Modifier.semantics { stateDescription = readout },
        )
        Fade(hint) { Hint(it) }
    }
}

/** 展开/收起的标题行，箭头随状态旋转。 */
@Composable
fun ExpandHeader(title: String, expanded: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val angle by animateFloatAsState(if (expanded) 180f else 0f, Motion.bouncy(), label = "chevron")
    val state = stringResource(if (expanded) R.string.a11y_expanded else R.string.a11y_collapsed)
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onToggle)
            .semantics { stateDescription = state }
            .padding(start = 6.dp, end = 6.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title.uppercase(), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = p.muted)
        Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(20.dp).rotate(angle), tint = p.muted)
    }
}

@Composable
fun PrimaryButton(text: String, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = p.signal,
            contentColor = p.onSignal,
            disabledContainerColor = p.line,
            disabledContentColor = p.muted,
        ),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
fun SecondaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val p = LocalPalette.current
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, p.line),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) { Text(text, style = MaterialTheme.typography.labelLarge, color = if (enabled) p.ink else p.muted) }
}

/** 页面顶栏：返回 + 标题 + 右侧操作。 */
@Composable
fun PageHeader(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, trailing: @Composable () -> Unit = {}) {
    val p = LocalPalette.current
    Row(
        modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.IconButton(onClick = onBack) {
            Icon(painterResource(R.drawable.ic_back), stringResource(R.string.action_back), tint = p.ink)
        }
        Text(title, Modifier.weight(1f).padding(start = 4.dp), style = MaterialTheme.typography.titleLarge, color = p.ink, maxLines = 1)
        trailing()
    }
}
