package com.dailyfocus.app.core

import android.os.SystemClock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Time abstraction. Persistent records use wall-clock epoch millis so they survive process death
 * and reboots; live UI uses [elapsedRealtime] deltas from an anchor so displays do not drift.
 */
interface TimeSource {
    fun now(): Long
    fun elapsedRealtime(): Long
    fun zone(): ZoneId
    fun today(): LocalDate = Instant.ofEpochMilli(now()).atZone(zone()).toLocalDate()
}

class SystemTimeSource : TimeSource {
    override fun now(): Long = System.currentTimeMillis()
    override fun elapsedRealtime(): Long = SystemClock.elapsedRealtime()
    override fun zone(): ZoneId = ZoneId.systemDefault()
}

object TimeUtil {
    fun dateOf(epochMs: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()

    fun minuteOfDay(epochMs: Long, zone: ZoneId, relativeTo: LocalDate? = null): Int {
        val ldt = LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone)
        val base = ldt.hour * 60 + ldt.minute
        if (relativeTo == null) return base
        val days = java.time.temporal.ChronoUnit.DAYS.between(relativeTo, ldt.toLocalDate()).toInt()
        return base + days * 1440
    }

    /** Epoch millis for [minuteOfDay] minutes after the start of [date] (values ≥ 1440 roll into the next day). */
    fun epochAt(date: LocalDate, minuteOfDay: Int, zone: ZoneId): Long =
        date.atStartOfDay(zone).plusMinutes(minuteOfDay.toLong()).toInstant().toEpochMilli()

    fun formatDuration(ms: Long, withSeconds: Boolean = true): String {
        val neg = ms < 0
        val total = kotlin.math.abs(ms) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        val body = if (withSeconds) {
            if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
        } else {
            if (h > 0) "${h}h ${m}m" else "${m}m"
        }
        return if (neg) "-$body" else body
    }

    fun formatMinuteOfDay(min: Int, use24h: Boolean): String {
        val m = ((min % 1440) + 1440) % 1440
        val h = m / 60
        val mm = m % 60
        val suffix = if (min >= 1440) " (+1)" else ""
        return if (use24h) "%02d:%02d".format(h, mm) + suffix
        else {
            val h12 = if (h % 12 == 0) 12 else h % 12
            "%d:%02d %s".format(h12, mm, if (h < 12) "AM" else "PM") + suffix
        }
    }

    fun formatClock(epochMs: Long, zone: ZoneId, use24h: Boolean): String =
        formatMinuteOfDay(minuteOfDay(epochMs, zone), use24h)
}
