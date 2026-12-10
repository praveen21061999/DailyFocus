package com.dailyfocus.app.ui.screens

import android.Manifest
import androidx.compose.ui.text.style.TextOverflow
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dailyfocus.app.data.settings.ThemeMode
import com.dailyfocus.app.ui.MainViewModel
import com.dailyfocus.app.ui.components.*
import com.dailyfocus.app.ui.theme.DF

@Composable
fun OnboardingScreen(vm: MainViewModel) {
    var step by remember { mutableIntStateOf(0) }
    var username by remember { mutableStateOf("") }
    var appName by remember { mutableStateOf("Kairo") }
    var theme by remember { mutableStateOf(ThemeMode.SYSTEM) }
    var start by remember { mutableIntStateOf(7 * 60) }
    var end by remember { mutableIntStateOf(22 * 60) }
    var use24 by remember { mutableStateOf(false) }
    var focus by remember { mutableIntStateOf(25) }
    var working by remember { mutableIntStateOf(0b0011111) }
    var rest by remember { mutableIntStateOf(0b1000000) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { finish(vm, username, appName, theme, start, end, use24, focus, working, rest) }

    Scaffold { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Welcome", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text("Plan your day, focus on one task at a time and see where your time goes. Everything stays on this device. No account needed.", color = DF.tokens.textSecondary)
            when (step) {
                0 -> {
                    OutlinedTextField(username, { username = it.take(40) }, label = { Text("Your name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(appName, { appName = it.take(40) }, label = { Text("App display name", maxLines = 1, overflow = TextOverflow.Ellipsis) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("Theme", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeMode.entries.forEach { m -> FilterChip(theme == m, { theme = m }, label = { Text(m.name.lowercase().replaceFirstChar(Char::uppercase)) }) }
                    }
                }
                1 -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TimeField("Day starts", start, use24, { it?.let { m -> start = m } }, Modifier.weight(1f))
                        TimeField("Day ends", end, use24, { it?.let { m -> end = if (m <= start) m + 1440 else m } }, Modifier.weight(1f))
                    }
                    SwitchRow("24-hour time", use24, { use24 = it })
                    Stepper("Pomodoro focus", focus, { focus = it }, step = 5, min = 5, max = 120, suffix = " min")
                    Text("Working days", style = MaterialTheme.typography.labelLarge)
                    WeekdaySelector(working, { working = it })
                    Text("Rest days", style = MaterialTheme.typography.labelLarge)
                    WeekdaySelector(rest, { rest = it })
                }
                else -> {
                    Text("Notifications", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Kairo uses notifications to show your running timer, tell you when a focus session or break ends, remind you of upcoming tasks and point out untracked idle time. You can fine-tune or turn off every type later in Settings.",
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (step > 0) OutlinedButton(onClick = { step-- }) { Text("Back", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                TextButton(onClick = { finish(vm, username, appName, theme, start, end, use24, focus, working, rest) }) { Text("Skip", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                Spacer(Modifier.weight(1f))
                Button(onClick = {
                    if (step < 2) step++
                    else if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else finish(vm, username, appName, theme, start, end, use24, focus, working, rest)
                }) { Text(if (step < 2) "Next" else "Allow notifications & start") }
            }
        }
    }
}

private fun finish(vm: MainViewModel, username: String, appName: String, theme: ThemeMode, start: Int, end: Int, use24: Boolean, focus: Int, working: Int, rest: Int) {
    vm.updateSettings {
        it.copy(
            onboardingDone = true,
            profile = it.profile.copy(username = username.trim(), appName = appName.trim().ifBlank { "Kairo" }),
            appearance = it.appearance.copy(themeMode = theme),
            schedule = it.schedule.copy(dayStartMin = start, dayEndMin = end, use24h = use24, workingDaysMask = working, restDaysMask = rest),
            timer = it.timer.copy(focusMin = focus),
        )
    }
}
