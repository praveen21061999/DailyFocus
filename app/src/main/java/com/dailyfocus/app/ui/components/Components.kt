package com.dailyfocus.app.ui.components

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.dailyfocus.app.core.TimeUtil
import com.dailyfocus.app.data.db.TaskStatus
import com.dailyfocus.app.domain.ColorUtils
import com.dailyfocus.app.domain.Recurrence
import com.dailyfocus.app.ui.theme.DF
import com.dailyfocus.app.ui.theme.hex
import java.time.DayOfWeek
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

@Composable
fun DFCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val t = DF.tokens
    val shape = MaterialTheme.shapes.medium
    val m = modifier.fillMaxWidth()
    if (onClick != null) {
        Card(onClick = onClick, modifier = m, shape = shape, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, t.border)) {
            Column(Modifier.padding(t.spacing), content = content)
        }
    } else {
        Card(modifier = m, shape = shape, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), border = BorderStroke(1.dp, t.border)) {
            Column(Modifier.padding(t.spacing), content = content)
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

@Composable
fun StatCard(label: String, value: String, modifier: Modifier = Modifier, accent: Color? = null) {
    val t = DF.tokens
    Card(
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = "$label: $value" },
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, t.border),
    ) {
        Row(Modifier.padding(horizontal = t.spacing, vertical = if (t.compact) 8.dp else 12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (accent != null) Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
            if (accent != null) Spacer(Modifier.width(8.dp))
            Column {
                Text(label, style = MaterialTheme.typography.labelMedium, color = t.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

@Composable
fun EmptyState(title: String, message: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, color = DF.tokens.textSecondary)
        if (action != null) { Spacer(Modifier.height(12.dp)); action() }
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String = "Confirm", destructive: Boolean = false, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = { onConfirm(); onDismiss() }) {
                Text(confirm, color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
    )
}

/** Status shown with text and an icon-like dot so color is never the only signal. */
@Composable
fun StatusChip(status: TaskStatus) {
    val t = DF.tokens
    val (label, color) = when (status) {
        TaskStatus.PENDING -> "Pending" to t.textSecondary
        TaskStatus.IN_PROGRESS -> "In progress" to MaterialTheme.colorScheme.primary
        TaskStatus.PAUSED -> "Paused" to t.warning
        TaskStatus.ON_BREAK -> "On break" to t.breakColor
        TaskStatus.COMPLETED -> "Done ✓" to t.success
        TaskStatus.SKIPPED -> "Skipped" to t.textSecondary
        TaskStatus.MISSED -> "Missed" to t.error
        TaskStatus.RESCHEDULED -> "Moved →" to t.textSecondary
    }
    Surface(shape = CircleShape, color = color.copy(alpha = 0.14f), contentColor = color) {
        Text(label, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium)
    }
}

data class DonutSlice(val key: String, val label: String, val value: Long, val color: Color)

/** Doughnut chart with tappable segments. Values are durations in ms. */
@Composable
fun DonutChart(slices: List<DonutSlice>, centerTop: String, centerBottom: String, modifier: Modifier = Modifier, selected: String? = null, onSelect: (String?) -> Unit = {}) {
    val total = slices.sumOf { it.value }.coerceAtLeast(1)
    val track = MaterialTheme.colorScheme.surfaceVariant
    val visible = slices.filter { it.value > 0 }
    Box(modifier.aspectRatio(1f), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier.fillMaxSize().semantics { contentDescription = "Time distribution chart. " + visible.joinToString { "${it.label} ${TimeUtil.formatDuration(it.value, false)}" } }
                .pointerInput(visible) {
                    detectTapGestures { pos ->
                        val c = Offset(size.width / 2f, size.height / 2f)
                        val dx = pos.x - c.x
                        val dy = pos.y - c.y
                        val dist = sqrt(dx * dx + dy * dy)
                        val outer = minOf(size.width, size.height) / 2f
                        if (dist < outer * 0.55f || dist > outer) { onSelect(null); return@detectTapGestures }
                        var angle = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat() + 90f
                        if (angle < 0) angle += 360f
                        var acc = 0f
                        for (s in visible) {
                            val sweep = 360f * s.value / total
                            if (angle in acc..(acc + sweep)) { onSelect(s.key); return@detectTapGestures }
                            acc += sweep
                        }
                    }
                },
        ) {
            val stroke = size.minDimension * 0.16f
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(track, 0f, 360f, false, topLeft = Offset(inset, inset), size = arcSize, style = Stroke(stroke))
            var start = -90f
            for (s in visible) {
                val sweep = 360f * s.value / total
                val w = if (selected == s.key) stroke * 1.18f else stroke
                drawArc(s.color, start, (sweep - 0.8f).coerceAtLeast(0.5f), false, topLeft = Offset(inset, inset), size = arcSize, style = Stroke(w, cap = StrokeCap.Butt))
                start += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(centerTop, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(centerBottom, style = MaterialTheme.typography.labelMedium, color = DF.tokens.textSecondary)
        }
    }
}

@Composable
fun Legend(slices: List<DonutSlice>, total: Long, onClick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        slices.forEach { s ->
            Row(
                Modifier.fillMaxWidth().clickable { onClick(s.key) }.padding(vertical = 6.dp).semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(s.color))
                Spacer(Modifier.width(8.dp))
                Text(s.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(TimeUtil.formatDuration(s.value, false), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Spacer(Modifier.width(8.dp))
                Text("%.0f%%".format(com.dailyfocus.app.domain.TimeAccounting.percent(s.value, total)), style = MaterialTheme.typography.labelMedium, color = DF.tokens.textSecondary, modifier = Modifier.width(40.dp))
            }
        }
    }
}

@Composable
fun WeekdaySelector(mask: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    val t = DF.tokens
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DayOfWeek.entries.forEach { d ->
            val on = Recurrence.maskHas(mask, d)
            Box(
                Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface)
                    .border(1.dp, if (on) MaterialTheme.colorScheme.primary else t.border, RoundedCornerShape(12.dp))
                    .clickable { onChange(mask xor Recurrence.bit(d)) }
                    .semantics { contentDescription = d.name.lowercase() + if (on) " selected" else "" },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    d.name.take(2).lowercase().replaceFirstChar(Char::uppercase),
                    style = MaterialTheme.typography.labelLarge, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    color = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    maxLines = 1, softWrap = false,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimePickerDialog(initialMinute: Int, use24h: Boolean, title: String = "Select time", onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val m = ((initialMinute % 1440) + 1440) % 1440
    val state = rememberTimePickerState(initialHour = m / 60, initialMinute = m % 60, is24Hour = use24h)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { TimePicker(state = state) },
        confirmButton = { TextButton(onClick = { onPick(state.hour * 60 + state.minute); onDismiss() }) { Text("OK", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
    )
}

@Composable
fun TimeField(label: String, minute: Int?, use24h: Boolean, onPick: (Int?) -> Unit, modifier: Modifier = Modifier, allowClear: Boolean = false) {
    var isOpen by remember { mutableStateOf(false) }
    OutlinedCard(onClick = { isOpen = true }, modifier = modifier) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = DF.tokens.textSecondary)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(minute?.let { TimeUtil.formatMinuteOfDay(it, use24h) } ?: "Not set", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                if (allowClear && minute != null) TextButton(onClick = { onPick(null) }) { Text("Clear", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
    if (isOpen) TimePickerDialog(minute ?: 9 * 60, use24h, label, onPick = { onPick(it) }, onDismiss = { isOpen = false })
}

@Composable
fun NumberField(label: String, value: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier, min: Int = 0, max: Int = 10_000, suffix: String = "") {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { s ->
            text = s.filter { it.isDigit() }.take(5)
            text.toIntOrNull()?.let { if (it in min..max) onChange(it) }
        },
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        suffix = if (suffix.isNotEmpty()) ({ Text(suffix) }) else null,
        isError = text.toIntOrNull()?.let { it !in min..max } ?: true,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}

@Composable
fun Stepper(label: String, value: Int, onChange: (Int) -> Unit, step: Int = 1, min: Int = 0, max: Int = 1000, suffix: String = "") {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        OutlinedIconButton(onClick = { onChange((value - step).coerceAtLeast(min)) }, modifier = Modifier.semantics { contentDescription = "Decrease $label" }) { Text("−", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        Text("$value$suffix", Modifier.widthIn(min = 64.dp).padding(horizontal = 8.dp), style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        OutlinedIconButton(onClick = { onChange((value + step).coerceAtMost(max)) }, modifier = Modifier.semantics { contentDescription = "Increase $label" }) { Text("+", maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, description: String? = null, enabled: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = if (enabled) MaterialTheme.colorScheme.onSurface else DF.tokens.textSecondary)
            if (description != null) Text(description, style = MaterialTheme.typography.bodySmall, color = DF.tokens.textSecondary)
        }
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

val Palette = listOf(
    "#568B75", "#86B6A0", "#639C80", "#478A68", "#D7B363", "#D6A34F", "#C4A25E", "#789CC9", "#5B7DB1",
    "#AE93C6", "#8E6FB0", "#91A6A0", "#D18A80", "#C96B6B", "#E0E7E3", "#F4F7F5", "#FFFFFF", "#25352E", "#718078", "#000000",
)

/** Swatch picker plus HEX input with validation. */
@Composable
fun ColorField(label: String, value: String, onChange: (String) -> Unit, contrastAgainst: String? = null) {
    var isOpen by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { isOpen = true }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(value.uppercase(), style = MaterialTheme.typography.labelMedium, color = DF.tokens.textSecondary)
        Spacer(Modifier.width(8.dp))
        Box(Modifier.size(28.dp).clip(CircleShape).background(hex(value, Color.Gray)).border(1.dp, DF.tokens.border, CircleShape))
    }
    if (contrastAgainst != null) {
        val a = ColorUtils.parse(value)
        val b = ColorUtils.parse(contrastAgainst)
        if (a != null && b != null && !ColorUtils.meetsAA(a, b)) {
            Text("Low contrast (%.1f:1). Text may be hard to read.".format(ColorUtils.contrast(a, b)), style = MaterialTheme.typography.bodySmall, color = DF.tokens.warning)
        }
    }
    if (isOpen) {
        var text by remember { mutableStateOf(value) }
        AlertDialog(
            onDismissRequest = { isOpen = false },
            title = { Text(label) },
            text = {
                Column {
                    Palette.chunked(5).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            row.forEach { c ->
                                Box(
                                    Modifier.padding(4.dp).size(40.dp).clip(CircleShape).background(hex(c, Color.Gray))
                                        .border(if (text.equals(c, true)) 3.dp else 1.dp, if (text.equals(c, true)) MaterialTheme.colorScheme.primary else DF.tokens.border, CircleShape)
                                        .clickable { text = c }.semantics { contentDescription = "Color $c" },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = text, onValueChange = { text = it.take(9) }, label = { Text("HEX", maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true,
                        isError = !ColorUtils.isValidHex(text), supportingText = { if (!ColorUtils.isValidHex(text)) Text("Use #RRGGBB") },
                        leadingIcon = { Box(Modifier.size(20.dp).clip(CircleShape).background(hex(text, Color.Transparent))) },
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = ColorUtils.isValidHex(text), onClick = {
                    val n = text.trim().let { if (it.startsWith("#")) it else "#$it" }.uppercase()
                    onChange(n); isOpen = false
                }) { Text("Apply") }
            },
            dismissButton = { TextButton(onClick = { isOpen = false }) { Text("Cancel", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        )
    }
}

/**
 * Column with long-press drag-to-reorder. [onMove] is called once on drop with the new order.
 * Items keep a fixed key so state is preserved while dragging.
 */
@Composable
fun <T> ReorderableColumn(
    items: List<T>,
    keyOf: (T) -> String,
    onMove: (List<T>) -> Unit,
    enabled: (T) -> Boolean = { true },
    modifier: Modifier = Modifier,
    itemContent: @Composable (item: T, dragging: Boolean, handle: Modifier) -> Unit,
) {
    val workingState = remember(items) { mutableStateOf(items) }
    var working by workingState
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<String, Int>() }
    val latestItems by rememberUpdatedState(items)
    val latestOnMove by rememberUpdatedState(onMove)
    Column(modifier) {
        working.forEach { item ->
            val k = keyOf(item)
            key(k) {
            val isDragging = draggingKey == k
            val handle = if (!enabled(item)) Modifier else Modifier.pointerInput(k, workingState) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { draggingKey = k; dragOffset = 0f },
                    onDragEnd = { draggingKey = null; dragOffset = 0f; if (working.map(keyOf) != latestItems.map(keyOf)) latestOnMove(working) },
                    onDragCancel = { draggingKey = null; dragOffset = 0f; working = latestItems },
                    onDrag = { change, amount ->
                        change.consume()
                        dragOffset += amount.y
                        val idx = working.indexOfFirst { keyOf(it) == k }
                        val h = heights[k] ?: 1
                        if (dragOffset > h * 0.6f && idx < working.lastIndex && enabled(working[idx + 1])) {
                            working = working.toMutableList().apply { add(idx + 1, removeAt(idx)) }
                            dragOffset -= (heights[keyOf(working[idx])] ?: h)
                        } else if (dragOffset < -h * 0.6f && idx > 0 && enabled(working[idx - 1])) {
                            working = working.toMutableList().apply { add(idx - 1, removeAt(idx)) }
                            dragOffset += (heights[keyOf(working[idx])] ?: h)
                        }
                    },
                )
            }
            Box(
                Modifier
                    .zIndex(if (isDragging) 1f else 0f)
                    .graphicsLayer { translationY = if (isDragging) dragOffset else 0f; shadowElevation = if (isDragging) 12f else 0f }
                    .onGloballyPositioned { heights[k] = it.size.height },
            ) {
                itemContent(item, isDragging, handle)
            }
            }
        }
    }
}

@Composable
fun DragHandle(modifier: Modifier) {
    Icon(Icons.Filled.DragIndicator, contentDescription = "Long-press and drag to reorder", modifier = modifier.padding(4.dp), tint = DF.tokens.textSecondary)
}

@Composable
fun LabeledProgress(label: String, fraction: Float, color: Color, trailing: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row { Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(trailing, style = MaterialTheme.typography.labelMedium, color = DF.tokens.textSecondary) }
        LinearProgressIndicator(progress = { fraction.coerceIn(0f, 1f) }, color = color, trackColor = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape))
    }
}

fun minutesLabel(min: Int): String = if (min >= 60) "${min / 60}h ${min % 60}m".replace(" 0m", "") else "${min}m"

fun Float.roundPct(): String = "${(this * 100).roundToInt()}%"
