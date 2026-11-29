package dev.micbypass.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.micbypass.R

enum class Link { LIVE, IDLE, CUT }

/**
 * 仪表窗里的通路图：左边耳机、右边手机，上面一条是媒体/通话声音（手机 → 耳机，A2DP），
 * 下面一条是耳机麦克风（耳机 → 手机）。接通时光点沿方向流动，被切断时中间弹出红叉。
 */
@Composable
fun RouteDiagram(
    headsetName: String,
    phoneName: String,
    audioLabel: String,
    micLabel: String,
    audio: Link,
    headsetMic: Link,
    phoneMicLive: Boolean,
    description: String,
    modifier: Modifier = Modifier,
) {
    // 没有任何通路在走时不跑无限动画，省掉每帧重绘
    val anyLive = audio == Link.LIVE || headsetMic == Link.LIVE
    val phase: State<Float> = if (anyLive) {
        rememberInfiniteTransition(label = "flow").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
            label = "phase",
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }
    Row(
        modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Node(R.drawable.ic_headphones, headsetName, lit = audio == Link.LIVE, badge = null)
        Column(Modifier.weight(1f).padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            LaneLabel(audioLabel, audio)
            Lane(audio, direction = -1f, phase = phase)
            Spacer(Modifier.height(10.dp))
            LaneLabel(micLabel, headsetMic)
            Lane(headsetMic, direction = 1f, phase = phase)
        }
        Node(R.drawable.ic_phone, phoneName, lit = phoneMicLive, badge = phoneMicLive)
    }
}

@Composable
private fun LaneLabel(text: String, link: Link) {
    val p = LocalPalette.current
    val color by animateColorAsState(
        when (link) {
            Link.LIVE -> p.displayInk
            Link.IDLE -> p.displayMuted
            Link.CUT -> p.displayCut
        },
        tween(Motion.MEDIUM),
        label = "laneLabel",
    )
    Text(
        text.uppercase(),
        Modifier.fillMaxWidth(),
        style = MaterialTheme.typography.labelSmall,
        color = color,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** 节点：圆形图标 + 名称；[badge] 不为 null 时在右下角显示麦克风角标。 */
@Composable
private fun Node(@DrawableRes icon: Int, label: String, lit: Boolean, badge: Boolean?) {
    val p = LocalPalette.current
    val ring by animateColorAsState(if (lit) p.displaySignal else p.displayLine, tween(Motion.MEDIUM), label = "ring")
    val tint by animateColorAsState(if (lit) p.displayInk else p.displayMuted, tween(Motion.MEDIUM), label = "tint")
    Column(Modifier.width(72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(52.dp)
                    .background(p.displayLine.copy(alpha = 0.45f), CircleShape)
                    .border(1.5.dp, ring, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Glyph(icon, Modifier.size(24.dp), tint = tint) }
            if (badge != null) {
                val bg by animateColorAsState(if (badge) p.displaySignal else p.displayLine, tween(Motion.MEDIUM), label = "badge")
                val scale by animateFloatAsState(if (badge) 1f else 0.85f, Motion.bouncy(), label = "badgeScale")
                Box(
                    Modifier
                        .offset(18.dp, 18.dp)
                        .size((22 * scale).dp)
                        .background(bg, CircleShape)
                        .border(2.dp, p.display, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Glyph(R.drawable.ic_mic, Modifier.size(12.dp), tint = if (badge) p.onSignal else p.displayMuted) }
            }
        }
        Text(
            label,
            Modifier.padding(top = 6.dp),
            style = MaterialTheme.typography.labelMedium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 一条通路。[direction] 为 1 时从左往右流动，-1 时从右往左。 */
@Composable
private fun Lane(link: Link, direction: Float, phase: State<Float>) {
    val p = LocalPalette.current
    val live by animateFloatAsState(if (link == Link.LIVE) 1f else 0f, tween(Motion.LONG, easing = Motion.EaseOut), label = "live")
    val cut by animateFloatAsState(if (link == Link.CUT) 1f else 0f, Motion.bouncy(), label = "cut")
    val signal = p.displaySignal
    val idle = p.displayLine
    val red = p.displayCut
    Canvas(Modifier.fillMaxWidth().height(18.dp)) {
        val y = size.height / 2
        val stroke = 2.5.dp.toPx()
        val dash = 5.dp.toPx()
        // 未接通：虚线，接通后淡出
        if (live < 1f) {
            drawLine(
                idle.copy(alpha = 1f - live), Offset(0f, y), Offset(size.width, y), stroke * 0.7f, StrokeCap.Round,
                PathEffect.dashPathEffect(floatArrayOf(dash, dash)),
            )
        }
        if (live > 0f) drawFlow(signal, live, direction, phase.value, y, stroke)
        if (cut > 0f) drawCut(red, cut, y, stroke)
    }
}

private fun DrawScope.drawFlow(color: Color, amount: Float, direction: Float, phase: Float, y: Float, stroke: Float) {
    val end = size.width
    drawLine(color.copy(alpha = 0.28f * amount), Offset(0f, y), Offset(end, y), stroke, StrokeCap.Round)
    // 光点：按相位平移，靠近两端时淡出，看起来像信号在线上流过
    val gap = 16.dp.toPx()
    val shift = (if (direction > 0) phase else 1f - phase) * gap
    var x = -gap + shift
    while (x < end + gap) {
        if (x in 0f..end) {
            val edge = minOf(x, end - x) / (gap * 1.5f)
            drawCircle(color.copy(alpha = amount * edge.coerceIn(0f, 1f)), stroke * 0.9f, Offset(x, y))
        }
        x += gap
    }
    // 箭头指向接收端
    val tip = if (direction > 0) end else 0f
    val back = 6.dp.toPx() * direction
    val wing = 5.dp.toPx()
    drawLine(color.copy(alpha = amount), Offset(tip - back, y - wing), Offset(tip, y), stroke, StrokeCap.Round)
    drawLine(color.copy(alpha = amount), Offset(tip - back, y + wing), Offset(tip, y), stroke, StrokeCap.Round)
}

private fun DrawScope.drawCut(color: Color, amount: Float, y: Float, stroke: Float) {
    val cx = size.width / 2
    val r = 6.dp.toPx() * amount
    drawCircle(color.copy(alpha = 0.18f * amount.coerceAtMost(1f)), r * 1.9f, Offset(cx, y))
    drawLine(color, Offset(cx - r, y - r), Offset(cx + r, y + r), stroke, StrokeCap.Round)
    drawLine(color, Offset(cx - r, y + r), Offset(cx + r, y - r), stroke, StrokeCap.Round)
}
