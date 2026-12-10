package com.dailyfocus.app.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.dailyfocus.app.data.settings.Appearance
import com.dailyfocus.app.ui.theme.DailyFocusTheme
import dagger.hilt.android.AndroidEntryPoint
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.activity.viewModels

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_ROUTE = "route"
    }

    private val pendingRoute = mutableStateOf<String?>(null)
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pendingRoute.value = intent?.getStringExtra(EXTRA_ROUTE)
        setContent {
            val settings by vm.settings.collectAsState()
            val appearance = settings?.appearance ?: Appearance()
            val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
            val dark = when (appearance.themeMode) {
                com.dailyfocus.app.data.settings.ThemeMode.DARK -> true
                com.dailyfocus.app.data.settings.ThemeMode.LIGHT -> false
                else -> systemDark
            }
            // Status/navigation bar icons follow the app's theme, not only the system's.
            androidx.compose.runtime.LaunchedEffect(dark) {
                val style = if (dark) androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            DailyFocusTheme(appearance) {
                AppRoot(vm, pendingRoute)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_ROUTE)?.let { pendingRoute.value = it }
    }

    override fun onResume() {
        super.onResume()
        // Re-derive state after the app was in the background (timers are timestamp based).
        vm.run { vm.engine.reconcile() }
    }
}
