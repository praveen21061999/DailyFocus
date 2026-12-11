@file:Suppress("MissingPermission") // every notify() is guarded by canPost() / a permission check and wrapped in runCatching
package com.dailyfocus.app.service

import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.dailyfocus.app.R
import com.dailyfocus.app.data.db.ActiveTimerState
import com.dailyfocus.app.data.db.Phase
import com.dailyfocus.app.data.db.TimerMode
import com.dailyfocus.app.data.settings.AppSettings
import com.dailyfocus.app.data.settings.FocusSound
import com.dailyfocus.app.data.settings.NotificationEvents
import com.dailyfocus.app.domain.TimerMath
import com.dailyfocus.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** True while a focus interval (not a break, not paused) is running. */
fun ActiveTimerState.isFocusing(): Boolean =
    !paused && (mode == TimerMode.TASK && (phase == Phase.FOCUS || phase == Phase.RUNNING) || mode == TimerMode.WORKOUT && phase == Phase.WORKOUT)

/**
 * Ambient focus sounds generated on the fly (no audio files, works offline): rain, white/brown
 * noise, café murmur and ocean waves. Plays only during focus intervals and fades in.
 */
class FocusSoundPlayer(private val scope: CoroutineScope) {
    private var job: Job? = null
    private var playing: FocusSound = FocusSound.NONE
    @Volatile private var volume = 0.5f
    @Volatile private var stopAt = Long.MAX_VALUE

    fun update(state: ActiveTimerState, cfg: AppSettings, now: Long) {
        val ex = cfg.extras
        val want = if (state.isFocusing() && ex.focusSound != FocusSound.NONE) ex.focusSound else FocusSound.NONE
        volume = ex.soundVolume.coerceIn(0f, 1f)
        stopAt = if (ex.soundAutoStopMin > 0 && want != FocusSound.NONE) {
            now - TimerMath.phaseElapsed(state, now) + ex.soundAutoStopMin * 60_000L
        } else Long.MAX_VALUE
        if (want == playing && job?.isActive == true) return
        stop()
        if (want != FocusSound.NONE && now < stopAt) start(want)
    }

    /** One-off preview from Settings. */
    fun preview(sound: FocusSound, vol: Float, seconds: Int = 5) {
        stop()
        if (sound == FocusSound.NONE) return
        volume = vol
        stopAt = System.currentTimeMillis() + seconds * 1000L
        start(sound)
    }

    fun stop() {
        job?.cancel()
        job = null
        playing = FocusSound.NONE
    }

    private fun start(sound: FocusSound) {
        playing = sound
        job = scope.launch(Dispatchers.Default) {
            val rate = 22_050
            val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(maxOf(minBuf * 2, 8192))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (e: Exception) { return@launch }
            val rng = Random(System.nanoTime())
            val chunk = ShortArray(2048)
            var brown = 0.0
            var lp = 0.0
            var lp2 = 0.0
            var drop = 0.0
            var dropFreq = 0.0
            var t = 0L
            var gain = 0.0
            var p0 = 0.0; var p1 = 0.0; var p2 = 0.0
            try {
                track.play()
                while (isActive) {
                    if (System.currentTimeMillis() >= stopAt) break
                    val target = volume.toDouble()
                    for (i in chunk.indices) {
                        val white = rng.nextDouble() * 2 - 1
                        brown = (brown + 0.02 * white) / 1.02
                        lp += 0.12 * (white - lp)
                        lp2 += 0.02 * (lp - lp2)
                        val s = when (sound) {
                            FocusSound.WHITE -> white * 0.22
                            FocusSound.BROWN -> brown * 3.2
                            FocusSound.RAIN -> {
                                if (drop < 0.001 && rng.nextDouble() < 0.0009) { drop = 0.35 + rng.nextDouble() * 0.4; dropFreq = 1800.0 + rng.nextDouble() * 2200.0 }
                                val d = drop * sin(2 * PI * dropFreq * t / rate)
                                drop *= 0.9965
                                lp * 0.55 + white * 0.05 + d * 0.25
                            }
                            FocusSound.CAFE -> {
                                val murmur = sin(2 * PI * 0.35 * t / rate) * 0.5 + 0.5
                                lp2 * 6.0 * (0.6 + 0.4 * murmur) + brown * 1.2
                            }
                            FocusSound.OCEAN -> {
                                val wave = (sin(2 * PI * t / (rate * 9.0)) * 0.5 + 0.5)
                                lp * (0.15 + 0.85 * wave * wave) * 0.9 + brown * 0.8
                            }
                            FocusSound.PINK -> {
                                // Paul Kellet's economy pink filter: softer than white, easier to work with.
                                p0 = 0.99765 * p0 + white * 0.0990460
                                p1 = 0.96300 * p1 + white * 0.2965164
                                p2 = 0.57000 * p2 + white * 1.0526913
                                (p0 + p1 + p2 + white * 0.1848) * 0.06
                            }
                            FocusSound.STREAM -> {
                                val babble = 0.65 + 0.35 * sin(2 * PI * 0.8 * t / rate + 3 * sin(2 * PI * 0.13 * t / rate))
                                (lp - lp2) * 1.6 * babble + lp2 * 0.6
                            }
                            FocusSound.FAN -> brown * 2.6 + lp * 0.25 + sin(2 * PI * 120.0 * t / rate) * 0.025
                            FocusSound.DEEP -> {
                                // Soft 200 Hz tone pulsing 40 times a second over a quiet brown-noise bed.
                                val pulse = 0.5 + 0.5 * sin(2 * PI * 40.0 * t / rate)
                                sin(2 * PI * 200.0 * t / rate) * 0.10 * pulse + brown * 1.2
                            }
                            FocusSound.NONE -> 0.0
                        }
                        gain += (target - gain) * 0.00005 // slow fade in/out
                        chunk[i] = (s * gain * 32767.0).coerceIn(-32767.0, 32767.0).toInt().toShort()
                        t++
                    }
                    track.write(chunk, 0, chunk.size)
                }
            } finally {
                runCatching { track.pause(); track.flush(); track.stop() }
                track.release()
                if (playing == sound) playing = FocusSound.NONE
            }
        }
    }
}

/**
 * Optional focus protections:
 *  - Do Not Disturb (priority only) while focusing, restored afterwards. Needs the user's
 *    "Do Not Disturb access" grant.
 *  - Distraction nudges: with "Usage access" granted, checks every few seconds *only while a
 *    focus interval runs* whether a chosen app is in front and, if so, posts a "back to focus"
 *    notification. Android does not allow ordinary apps to block other apps.
 */
class FocusGuard(private val context: Context, private val scope: CoroutineScope) {
    private val nm = context.getSystemService(NotificationManager::class.java)
    private val prefs = context.getSharedPreferences("focus_guard", Context.MODE_PRIVATE)
    private var watchJob: Job? = null
    private val lastNudge = HashMap<String, Long>()

    fun hasDndAccess(): Boolean = nm.isNotificationPolicyAccessGranted

    fun hasUsageAccess(): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun update(state: ActiveTimerState, cfg: AppSettings) {
        val focusing = state.isFocusing()
        applyDnd(focusing && cfg.extras.dndDuringFocus)
        val watch = focusing && cfg.extras.distractionGuard && cfg.extras.blockedApps.isNotEmpty() && hasUsageAccess()
        if (watch && watchJob?.isActive != true) startWatching(cfg)
        if (!watch) { watchJob?.cancel(); watchJob = null }
    }

    private fun applyDnd(on: Boolean) {
        if (!hasDndAccess()) return
        val active = prefs.getBoolean("dnd_on", false)
        if (on && !active) {
            prefs.edit().putInt("prev_filter", nm.currentInterruptionFilter).putBoolean("dnd_on", true).apply()
            runCatching { nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY) }
        } else if (!on && active) {
            val prev = prefs.getInt("prev_filter", NotificationManager.INTERRUPTION_FILTER_ALL)
            runCatching { nm.setInterruptionFilter(if (prev == NotificationManager.INTERRUPTION_FILTER_UNKNOWN) NotificationManager.INTERRUPTION_FILTER_ALL else prev) }
            prefs.edit().putBoolean("dnd_on", false).apply()
        }
    }

    private fun startWatching(cfg: AppSettings) {
        val blocked = cfg.extras.blockedApps.toSet()
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return
        watchJob = scope.launch(Dispatchers.Default) {
            while (isActive) {
                val now = System.currentTimeMillis()
                val events = runCatching { usm.queryEvents(now - 8_000, now) }.getOrNull()
                var foreground: String? = null
                val e = UsageEvents.Event()
                while (events != null && events.hasNextEvent()) {
                    events.getNextEvent(e)
                    if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) foreground = e.packageName
                }
                val pkg = foreground
                if (pkg != null && pkg in blocked && now - (lastNudge[pkg] ?: 0L) > 60_000L) {
                    lastNudge[pkg] = now
                    nudge(pkg, cfg)
                }
                delay(4_000)
            }
        }
    }

    private fun nudge(pkg: String, cfg: AppSettings) {
        if (!cfg.notifications.enabled(NotificationEvents.DISTRACTION)) return
        val label = runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault("that app")
        val open = PendingIntent.getActivity(
            context, 77, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(MainActivity.EXTRA_ROUTE, "focus"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, Channels.FOCUS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("You're in a focus session")
            .setContentText("$label can wait. Tap to get back to your task.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(0, "Back to focus", open)
            .build()
        if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED ||
            android.os.Build.VERSION.SDK_INT < 33
        ) runCatching { NotificationManagerCompat.from(context).notify(NotificationIds.forEvent(NotificationEvents.DISTRACTION), n) }
    }

    /** Launchable apps for the picker (label, package), excluding this app. */
    fun launchableApps(): List<Pair<String, String>> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(intent, 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .filter { it.second != context.packageName }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }
    }
}
