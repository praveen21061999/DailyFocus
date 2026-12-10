package com.dailyfocus.app.domain

import com.dailyfocus.app.data.db.RecurrenceRule
import com.dailyfocus.app.data.db.RecurrenceType
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

object Recurrence {
    /** Bit 0 = Monday … bit 6 = Sunday. */
    fun bit(d: DayOfWeek): Int = 1 shl (d.value - 1)
    fun maskHas(mask: Int, d: DayOfWeek) = mask and bit(d) != 0

    fun occursOn(rule: RecurrenceRule, date: LocalDate): Boolean {
        if (!rule.active) return false
        val start = LocalDate.parse(rule.startDate)
        if (date.isBefore(start)) return false
        rule.endDate?.let { if (date.isAfter(LocalDate.parse(it))) return false }
        val dow = date.dayOfWeek
        return when (rule.type) {
            RecurrenceType.DAILY -> true
            RecurrenceType.WEEKDAYS -> dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY
            RecurrenceType.WEEKENDS -> dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY
            RecurrenceType.SELECTED_DAYS -> maskHas(rule.daysOfWeekMask, dow)
            RecurrenceType.WEEKLY -> {
                val weeks = ChronoUnit.WEEKS.between(start, date)
                val interval = rule.intervalDays.coerceAtLeast(1)
                dow == start.dayOfWeek && weeks % interval == 0L
            }
            RecurrenceType.MONTHLY -> {
                val dom = (rule.dayOfMonth ?: start.dayOfMonth).coerceIn(1, 31)
                date.dayOfMonth == minOf(dom, date.lengthOfMonth())
            }
            RecurrenceType.EVERY_N_DAYS -> {
                val n = rule.intervalDays.coerceAtLeast(1)
                ChronoUnit.DAYS.between(start, date) % n == 0L
            }
        }
    }

    fun sourceKey(rule: RecurrenceRule) = "rule:${rule.id}"

    fun describe(rule: RecurrenceRule): String = when (rule.type) {
        RecurrenceType.DAILY -> "Every day"
        RecurrenceType.WEEKDAYS -> "Weekdays"
        RecurrenceType.WEEKENDS -> "Weekends"
        RecurrenceType.SELECTED_DAYS -> DayOfWeek.entries.filter { maskHas(rule.daysOfWeekMask, it) }
            .joinToString { it.name.take(3).lowercase().replaceFirstChar(Char::uppercase) }
        RecurrenceType.WEEKLY -> if (rule.intervalDays > 1) "Every ${rule.intervalDays} weeks" else "Weekly"
        RecurrenceType.MONTHLY -> "Monthly on day ${rule.dayOfMonth ?: LocalDate.parse(rule.startDate).dayOfMonth}"
        RecurrenceType.EVERY_N_DAYS -> "Every ${rule.intervalDays} days"
    } + (rule.endDate?.let { " until $it" } ?: "")
}
