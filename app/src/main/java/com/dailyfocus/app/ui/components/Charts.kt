package com.dailyfocus.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dailyfocus.app.domain.TimeAccounting
import com.dailyfocus.app.ui.theme.DF
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class LineSeries(val label: String, val color: Color, val values: List<Float>)

private fun niceCeil(v: Float): Float {
    if (v <= 1f) return 1f
    if (v <= 2f) return 2f
    if (v <= 4f) return 4f
    return (ceil(v / 4f) * 4f)
}

/**
 * Smooth line chart with a gradient fill under the first series, grid lines, axis labels
 * and tap-to-inspect. Values share one y axis.
 */
@Composable
fun LineChart(
    series: List<LineSeries>,
    xLabels: List<String>,
    modifier: Modifier = Modifier,
    height: Dp = 190.dp,
    yFormatter: (Float) -> String = { "${it.roundToInt()}" },
    initiallySelected: Int? = null,
) {
    val t = DF.tokens
    val n = xLabels.size
    var selected by remember(xLabels) { mutableStateOf(initiallySelected) }
    val maxV = niceCeil(series.flatMap { it.values }.maxOrNull() ?: 0f)
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = t.textSecondary)
    val dotFill = MaterialTheme.colorScheme.surface
    val guide = t.textSecondary.copy(alpha = 0.5f)
    val grid = t.border
    Column(modifier) {
        Canvas(
            Modifier.fillMaxWidth().height(height)
                .semantics {
                    contentDescription = "Line chart. " + xLabels.indices.joinToString("; ") { i ->
                        xLabels[i] + ": " + series.joinToString { s -> "${s.label} ${yFormatter(s.values.getOrElse(i) { 0f })}" }
                    }
                }
                .pointerInput(n) {
                    detectTapGestures { pos ->
                        val left = 40.dp.toPx()
                        val w = size.width - left - 12.dp.toPx()
                        if (n > 1 && w > 0) selected = (((pos.x - left) / w) * (n - 1)).roundToInt().coerceIn(0, n - 1)
                    }
                },
        ) {
            val left = 40.dp.toPx()
            val right = 12.dp.toPx()
            val top = 10.dp.toPx()
            val bottom = 24.dp.toPx()
            val w = size.width - left - right
            val h = size.height - top - bottom
            fun x(i: Int) = if (n <= 1) left + w / 2f else left + w * i / (n - 1)
            fun y(v: Float) = top + h * (1f - (v / maxV).coerceIn(0f, 1f))

            for (g in 0..4) {
                val gy = top + h * g / 4f
                drawLine(grid, Offset(left, gy), Offset(left + w, gy), strokeWidth = 1f)
                val label = measurer.measure(yFormatter(maxV * (4 - g) / 4f), labelStyle)
                drawText(label, topLeft = Offset(left - label.size.width - 6.dp.toPx(), gy - label.size.height / 2f))
            }
            xLabels.forEachIndexed { i, l ->
                val m = measurer.measure(l, labelStyle)
                drawText(m, topLeft = Offset(x(i) - m.size.width / 2f, top + h + 6.dp.toPx()))
            }
            selected?.let { i ->
                drawLine(guide, Offset(x(i), top), Offset(x(i), top + h), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
            }
            series.forEachIndexed { si, s ->
                if (s.values.isEmpty()) return@forEachIndexed
                val pts = s.values.mapIndexed { i, v -> Offset(x(i), y(v)) }
                val path = Path().apply {
                    moveTo(pts[0].x, pts[0].y)
                    for (i in 1 until pts.size) {
                        val p0 = pts[i - 1]
                        val p1 = pts[i]
                        val cx = (p0.x + p1.x) / 2f
                        cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                    }
                }
                if (si == 0 && pts.size > 1) {
                    val fill = Path().apply {
                        addPath(path)
                        lineTo(pts.last().x, top + h)
                        lineTo(pts.first().x, top + h)
                        close()
                    }
                    drawPath(fill, Brush.verticalGradient(listOf(s.color.copy(alpha = 0.30f), s.color.copy(alpha = 0.02f)), startY = top, endY = top + h))
                }
                drawPath(path, s.color, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
                pts.forEachIndexed { i, p ->
                    val r = if (selected == i) 6.dp.toPx() else 4.dp.toPx()
                    drawCircle(dotFill, radius = r, center = p)
                    drawCircle(s.color, radius = r, center = p, style = Stroke(2.5.dp.toPx()))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            series.forEach { s ->
                Box(Modifier.size(10.dp).clip(CircleShape).background(s.color))
                Spacer(Modifier.width(6.dp))
                Text(s.label, style = MaterialTheme.typography.labelMedium, color = t.textSecondary)
                Spacer(Modifier.width(14.dp))
            }
        }
        selected?.let { i ->
            if (i < n) Text(
                xLabels[i] + " · " + series.joinToString(" · ") { "${it.label} ${yFormatter(it.values.getOrElse(i) { 0f })}" },
                style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** Filled pie chart with percentage labels; tapping a slice selects it (it pops out slightly). */
@Composable
fun PieChart(slices: List<DonutSlice>, modifier: Modifier = Modifier, selected: String? = null, onSelect: (String?) -> Unit = {}) {
    val visible = slices.filter { it.value > 0 }
    val total = visible.sumOf { it.value }.coerceAtLeast(1)
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelMedium.copy(color = Color.White, fontWeight = FontWeight.Bold)
    val separator = MaterialTheme.colorScheme.surface
    Canvas(
        modifier.aspectRatio(1f)
            .semantics { contentDescription = "Pie chart. " + visible.joinToString { "${it.label} %.0f%%".format(TimeAccounting.percent(it.value, total)) } }
            .pointerInput(visible) {
                detectTapGestures { pos ->
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val dx = pos.x - cx
                    val dy = pos.y - cy
                    if (sqrt(dx * dx + dy * dy) > minOf(size.width, size.height) / 2f) { onSelect(null); return@detectTapGestures }
                    var angle = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat() + 90f
                    if (angle < 0) angle += 360f
                    var acc = 0f
                    for (s in visible) {
                        val sweep = 360f * s.value / total
                        if (angle >= acc && angle < acc + sweep) { onSelect(if (selected == s.key) null else s.key); return@detectTapGestures }
                        acc += sweep
                    }
                }
            },
    ) {
        val pop = 8.dp.toPx()
        val r = size.minDimension / 2f - pop
        var start = -90f
        for (s in visible) {
            val sweep = 360f * s.value / total
            val mid = Math.toRadians((start + sweep / 2f).toDouble())
            val off = if (selected == s.key) pop else 0f
            val ox = (cos(mid) * off).toFloat()
            val oy = (sin(mid) * off).toFloat()
            val topLeft = Offset(center.x - r + ox, center.y - r + oy)
            drawArc(s.color, start, sweep, useCenter = true, topLeft = topLeft, size = Size(r * 2, r * 2))
            if (visible.size > 1) drawArc(separator, start, sweep, useCenter = true, topLeft = topLeft, size = Size(r * 2, r * 2), style = Stroke(2.dp.toPx()))
            if (sweep >= 24f) {
                val m = measurer.measure("%.0f%%".format(100f * s.value / total), labelStyle)
                val lx = center.x + ox + (cos(mid) * r * 0.62f).toFloat() - m.size.width / 2f
                val ly = center.y + oy + (sin(mid) * r * 0.62f).toFloat() - m.size.height / 2f
                drawText(m, topLeft = Offset(lx, ly))
            }
            start += sweep
        }
    }
}

/** Circular progress ring with centered content. */
@Composable
fun ProgressRing(
    fraction: Float,
    color: Color,
    modifier: Modifier = Modifier,
    track: Color = MaterialTheme.colorScheme.surfaceVariant,
    stroke: Dp = 10.dp,
    content: @Composable BoxScope.() -> Unit = {},
) {
    Box(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val sw = stroke.toPx()
            val tl = Offset(sw / 2f, sw / 2f)
            val sz = Size(size.width - sw, size.height - sw)
            drawArc(track, 0f, 360f, false, tl, sz, style = Stroke(sw))
            drawArc(color, -90f, 360f * fraction.coerceIn(0f, 1f), false, tl, sz, style = Stroke(sw, cap = StrokeCap.Round))
        }
        content()
    }
}

/** Large tappable control: icon above a one-line label, so labels never wrap. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ControlButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, enabled: Boolean = true) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        color = if (primary) cs.primary else cs.primaryContainer,
        contentColor = if (primary) cs.onPrimary else cs.onPrimaryContainer,
        modifier = modifier.heightIn(min = 68.dp),
    ) {
        Column(Modifier.padding(horizontal = 4.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.height(4.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Colored metric tile used on the dashboard. */
@Composable
fun MetricTile(label: String, value: String, icon: ImageVector, accent: Color, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(DF.tokens.corner),
        color = accent.copy(alpha = if (DF.tokens.dark) 0.20f else 0.11f),
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = "$label: $value" },
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(accent.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(label, style = MaterialTheme.typography.labelSmall, color = DF.tokens.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}


/** Small stat used inside grouped dashboard cards: icon, value, label stacked and centred. */
@Composable
fun CompactStat(label: String, value: String, icon: ImageVector, accent: Color, modifier: Modifier = Modifier) {
    Column(
        modifier.semantics(mergeDescendants = true) { contentDescription = "$label: $value" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(34.dp).clip(CircleShape).background(accent.copy(alpha = if (DF.tokens.dark) 0.25f else 0.14f)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        Text(label, style = MaterialTheme.typography.labelSmall, color = DF.tokens.textSecondary, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}
