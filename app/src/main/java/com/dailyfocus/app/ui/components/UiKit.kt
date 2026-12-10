package com.dailyfocus.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dailyfocus.app.data.db.ActivityClassification
import com.dailyfocus.app.data.db.ClassCategory
import com.dailyfocus.app.ui.theme.DF
import com.dailyfocus.app.ui.theme.classColor
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** Icon names stored on classifications/tasks → Material icons. */
val IconChoices: List<Pair<String, ImageVector>> = listOf(
    "work" to Icons.Filled.Code,
    "book" to Icons.Filled.MenuBook,
    "school" to Icons.Filled.School,
    "coffee" to Icons.Filled.Coffee,
    "gym" to Icons.Filled.FitnessCenter,
    "movie" to Icons.Filled.Movie,
    "music" to Icons.Filled.MusicNote,
    "person" to Icons.Filled.SelfImprovement,
    "routine" to Icons.Filled.WbSunny,
    "laptop" to Icons.Filled.Laptop,
    "walk" to Icons.Filled.DirectionsWalk,
    "home" to Icons.Filled.Home,
    "idle" to Icons.Filled.HourglassEmpty,
    "pause" to Icons.Filled.PauseCircle,
    "circle" to Icons.Filled.Circle,
)

fun iconFor(name: String?, category: ClassCategory? = null): ImageVector =
    IconChoices.firstOrNull { it.first == name }?.second ?: when (category) {
        ClassCategory.PRODUCTIVE -> Icons.Filled.Code
        ClassCategory.BREAK -> Icons.Filled.Coffee
        ClassCategory.GYM -> Icons.Filled.FitnessCenter
        ClassCategory.ENTERTAINMENT -> Icons.Filled.Movie
        ClassCategory.PERSONAL -> Icons.Filled.SelfImprovement
        ClassCategory.ROUTINE -> Icons.Filled.WbSunny
        ClassCategory.IDLE -> Icons.Filled.HourglassEmpty
        else -> Icons.Filled.Circle
    }

/** Colored rounded-square category badge (as in the reference design). */
@Composable
fun CategoryIcon(cls: ActivityClassification?, modifier: Modifier = Modifier, size: Dp = 40.dp, iconName: String? = null, colorOverride: Color? = null) {
    val c = colorOverride ?: classColor(cls)
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(c),
        contentAlignment = Alignment.Center,
    ) {
        Icon(iconFor(iconName ?: cls?.icon, cls?.category), contentDescription = cls?.name, tint = Color.White, modifier = Modifier.size(size * 0.52f))
    }
}

/** Round play / pause button used on task rows and the current-task card. */
@Composable
fun RoundAction(icon: ImageVector, description: String, color: Color, onClick: () -> Unit, size: Dp = 36.dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(color).clickable(onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.55f)) }
}

/** Section title with an optional "View all" link. */
@Composable
fun SectionHeader(title: String, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (action != null) Text(action, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onAction).padding(6.dp))
    }
}

/** Horizontally scrolling day picker: number over weekday, selected day filled with the accent color. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateStrip(selected: LocalDate, today: LocalDate, onSelect: (LocalDate) -> Unit, modifier: Modifier = Modifier) {
    val days = remember(selected) { (-10..20).map { selected.plusDays(it.toLong()) } }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = 8)
    LazyRow(modifier.fillMaxWidth(), state = state, horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 4.dp)) {
        items(days, key = { it.toEpochDay() }) { d ->
            val isSel = d == selected
            val cs = MaterialTheme.colorScheme
            Surface(
                onClick = { onSelect(d) },
                shape = RoundedCornerShape(12.dp),
                color = if (isSel) cs.primary else cs.surface,
                contentColor = if (isSel) cs.onPrimary else cs.onSurface,
                border = if (isSel) null else BorderStroke(1.dp, DF.tokens.border),
                modifier = Modifier.width(52.dp).semantics { contentDescription = d.toString() + if (isSel) ", selected" else "" },
            ) {
                Column(Modifier.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(d.dayOfMonth.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()), style = MaterialTheme.typography.labelSmall)
                    if (d == today) Box(Modifier.padding(top = 3.dp).size(4.dp).clip(CircleShape).background(if (isSel) cs.onPrimary else cs.primary))
                }
            }
        }
    }
}

/** Big illustrated empty state (icon stands in for an illustration). */
@Composable
fun BigEmptyState(icon: ImageVector, title: String, message: String, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(120.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(56.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, color = DF.tokens.textSecondary, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(16.dp)); action() }
    }
}

/** "Type" picker: colored tiles for each enabled task type, plus a shortcut to manage types in Settings. */
@Composable
fun TypePicker(types: List<ActivityClassification>, selectedId: String?, onSelect: (ActivityClassification) -> Unit, onManage: (() -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Type", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
        if (onManage != null) Text("Manage types", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onManage).padding(4.dp))
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
        items(types.filter { it.enabled && it.category != ClassCategory.IDLE }, key = { it.id }) { c ->
            val sel = selectedId == c.id
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.width(64.dp).clip(RoundedCornerShape(12.dp)).clickable { onSelect(c) }
                    .semantics { contentDescription = c.name + if (sel) ", selected" else "" }.padding(vertical = 4.dp),
            ) {
                Box(
                    Modifier.size(52.dp).clip(RoundedCornerShape(16.dp))
                        .background(if (sel) MaterialTheme.colorScheme.onBackground.copy(alpha = 0.85f) else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) { CategoryIcon(c, size = if (sel) 44.dp else 48.dp) }
                Spacer(Modifier.height(4.dp))
                Text(c.name, style = MaterialTheme.typography.labelSmall, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
            }
        }
    }
}

/** Editable duration: type minutes directly or tap a quick preset. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DurationInput(minutes: Int, onChange: (Int) -> Unit, label: String = "Duration", modifier: Modifier = Modifier) {
    var hText by remember(minutes) { mutableStateOf((minutes / 60).toString()) }
    var mText by remember(minutes) { mutableStateOf((minutes % 60).toString()) }
    fun push() {
        val total = (hText.toIntOrNull() ?: 0) * 60 + (mText.toIntOrNull() ?: 0)
        if (total in 1..(24 * 60)) onChange(total)
    }
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                hText, { v -> hText = v.filter(Char::isDigit).take(2); push() }, suffix = { Text("h") }, singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                modifier = Modifier.weight(1f), label = { Text("Hours", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
            OutlinedTextField(
                mText, { v -> mText = v.filter(Char::isDigit).take(3); push() }, suffix = { Text("min") }, singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                modifier = Modifier.weight(1f), label = { Text("Minutes", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            )
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(15, 25, 30, 45, 60, 90, 120).forEach { m ->
                FilterChip(minutes == m, { onChange(m) }, label = { Text(minutesLabel(m)) })
            }
        }
    }
}
