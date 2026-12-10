package com.dailyfocus.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import com.dailyfocus.app.ui.MainViewModel
import com.dailyfocus.app.ui.theme.DF
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

private data class TutorialPage(val icon: ImageVector, val title: String, val body: String, val tip: String)

private fun pages(appName: String) = listOf(
    TutorialPage(Icons.Filled.WavingHand, "Welcome to $appName", "Plan your day, focus on one thing at a time and see exactly where your time goes. Everything stays on your phone.", "Swipe to continue"),
    TutorialPage(Icons.Filled.WbSunny, "Start your day", "Tap Start Day on Home. From then on every minute is counted as focus, break or idle time until you tap End Day.", "Pause Day for time that shouldn't count"),
    TutorialPage(Icons.Filled.AddCircle, "Add tasks in seconds", "Tap the + button. Pick a type, a start time and how long it takes; the end time is worked out for you. No start time? It's placed in your next free slot.", "Manage task types in Settings → Task types"),
    TutorialPage(Icons.Filled.Timer, "Focus with the timer", "Press ▶ on a task. The Focus tab runs your Pomodoro: focus, short break, focus… until you mark the task done. Pause or take a break any time, even from the notification.", "A task is only completed when you say so"),
    TutorialPage(Icons.Filled.ViewTimeline, "Templates for your week", "In Tasks → Templates create a day plan, add tasks with a start time and an estimate, and choose the weekdays it follows. It loads automatically on Start Day.", "Long-press and drag to reorder"),
    TutorialPage(Icons.Filled.Insights, "Review and improve", "Stats shows a pie chart of your day and line charts of your week. Tap a slice to see records, and reclassify idle time you forgot to track.", "End your day to grow your streak 🔥"),
    TutorialPage(Icons.Filled.NotificationsActive, "Stay on time", "Allow notifications and exact alarms so timers and reminders arrive on time. Check Settings → Notifications → Reliability.", "You can replay this tutorial from Settings"),
)

@Composable
fun TutorialScreen(vm: MainViewModel, nav: NavHostController) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val list = remember(settings?.profile?.appName) { pages(settings?.profile?.appName ?: "Kairo") }
    val pager = rememberPagerState(pageCount = { list.size })
    val scope = rememberCoroutineScope()
    val t = DF.tokens
    fun finish() {
        vm.updateSettings { it.copy(tutorialDone = true) }
        if (!nav.popBackStack()) nav.navigate("dashboard")
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${pager.currentPage + 1} / ${list.size}", style = MaterialTheme.typography.labelLarge, color = t.textSecondary, modifier = Modifier.weight(1f))
            TextButton(onClick = { finish() }) { Text("Skip", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        HorizontalPager(state = pager, modifier = Modifier.weight(1f)) { index ->
            val p = list[index]
            val offset = ((pager.currentPage - index) + pager.currentPageOffsetFraction).absoluteValue
            Column(
                Modifier.fillMaxSize().graphicsLayer {
                    val f = 1f - offset.coerceIn(0f, 1f)
                    alpha = 0.35f + 0.65f * f
                    scaleX = 0.88f + 0.12f * f
                    scaleY = 0.88f + 0.12f * f
                },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    Modifier.size(190.dp).clip(CircleShape).background(Brush.linearGradient(listOf(t.heroStart, t.heroEnd))),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(130.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                        Icon(p.icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(72.dp))
                    }
                }
                Spacer(Modifier.height(36.dp))
                Text(p.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
                Text(p.body, style = MaterialTheme.typography.bodyLarge, color = t.textSecondary, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primaryContainer) {
                    Text("💡 " + p.tip, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.Center) {
            list.indices.forEach { i ->
                val selected = pager.currentPage == i
                val w by animateDpAsState(if (selected) 24.dp else 8.dp, label = "dot")
                val c by animateColorAsState(if (selected) MaterialTheme.colorScheme.primary else t.border, label = "dotColor")
                Box(Modifier.padding(horizontal = 3.dp).height(8.dp).width(w).clip(CircleShape).background(c))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (pager.currentPage > 0) OutlinedButton(onClick = { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }, modifier = Modifier.weight(1f).height(52.dp)) { Text("Back", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            val last = pager.currentPage == list.lastIndex
            Button(
                onClick = { if (last) finish() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
                modifier = Modifier.weight(1f).height(52.dp),
            ) { Text(if (last) "Get started" else "Next") }
        }
    }
}
