package io.github.byturns.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import io.github.byturns.app.R
import io.github.byturns.app.data.Schedule
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** The simple repeats. The full rule editor comes later; a rule it doesn't know is shown as [OTHER] and kept as it is. */
enum class Repeat { WITH_ROUTINE, DAILY, WEEKDAYS, ON_DAYS, ANY_DAY, MONTHLY, NONE, OTHER }

private val WEEKDAYS = DayOfWeek.entries.take(5).toSet()
private val ORDINAL_DAY = Regex("FREQ=MONTHLY;BYDAY=(-1|[1-4])(MO|TU|WE|TH|FR|SA|SU)")
private val DayOfWeek.code get() = name.take(2)

fun Schedule.daysOfWeek(): Set<DayOfWeek> = rule?.takeIf { it.startsWith("FREQ=WEEKLY;BYDAY=") }
    ?.substringAfter("BYDAY=")?.split(",")?.mapNotNull { code -> DayOfWeek.entries.find { it.code == code } }?.toSet().orEmpty()

/** "The first Monday" is Nth(1, MONDAY); the last is -1. */
data class Nth(val number: Int, val day: DayOfWeek) {
    companion object {
        /** The 24th, a Thursday, gives "the fourth Thursday". Not every month has a fifth, so that becomes the last. */
        fun of(date: LocalDate) = Nth(((date.dayOfMonth - 1) / 7 + 1).let { if (it == 5) -1 else it }, date.dayOfWeek)
    }
}

fun Schedule.nth(): Nth? = rule?.let { ORDINAL_DAY.matchEntire(it) }?.destructured?.let { (number, code) ->
    Nth(number.toInt(), DayOfWeek.entries.first { it.code == code })
}

fun Schedule.repeat(inRoutine: Boolean): Repeat = when {
    rule == null -> if (inRoutine) Repeat.WITH_ROUTINE else Repeat.NONE
    rule == "FREQ=DAILY" -> Repeat.DAILY
    rule == "FREQ=WEEKLY" && anyDay -> Repeat.ANY_DAY
    daysOfWeek() == WEEKDAYS -> Repeat.WEEKDAYS
    daysOfWeek().isNotEmpty() && ';' !in rule.substringAfter("BYDAY=") -> Repeat.ON_DAYS
    ORDINAL_DAY.matches(rule) -> Repeat.MONTHLY
    else -> Repeat.OTHER
}

/** @param days for [Repeat.ON_DAYS]. @param nth for [Repeat.MONTHLY]. */
fun Schedule.with(repeat: Repeat, days: Set<DayOfWeek>, nth: Nth): Schedule = when (repeat) {
    Repeat.WITH_ROUTINE, Repeat.NONE -> copy(rule = null, anyDay = false)
    Repeat.DAILY -> copy(rule = "FREQ=DAILY", anyDay = false)
    Repeat.WEEKDAYS -> copy(rule = weekly(WEEKDAYS), anyDay = false)
    Repeat.ON_DAYS -> copy(rule = weekly(days.ifEmpty { setOf(nth.day) }), anyDay = false)
    Repeat.ANY_DAY -> copy(rule = "FREQ=WEEKLY", anyDay = true)
    Repeat.MONTHLY -> copy(rule = "FREQ=MONTHLY;BYDAY=${nth.number}${nth.day.code}", anyDay = false)
    Repeat.OTHER -> this
}

private fun weekly(days: Set<DayOfWeek>) = "FREQ=WEEKLY;BYDAY=" + days.sorted().joinToString(",") { it.code }

@Composable
fun Schedule.inWords(inRoutine: Boolean): String {
    val words = when (repeat(inRoutine)) {
        Repeat.WITH_ROUTINE -> stringResource(R.string.repeat_routine)
        Repeat.NONE -> start?.let { shortDate(it) } ?: stringResource(R.string.repeat_none)
        Repeat.DAILY -> stringResource(R.string.repeat_daily)
        Repeat.WEEKDAYS -> stringResource(R.string.repeat_weekdays)
        Repeat.ON_DAYS -> stringResource(R.string.repeat_on, daysOfWeek().sorted().joinToString(", ") { it.label(TextStyle.FULL.takeIf { daysOfWeek().size == 1 } ?: TextStyle.SHORT) })
        Repeat.ANY_DAY -> stringResource(R.string.repeat_any_day)
        Repeat.MONTHLY -> monthlyInWords(nth()!!)
        Repeat.OTHER -> stringResource(R.string.repeat_other)
    }
    return time?.let { stringResource(R.string.with_time, words, clock(it)) } ?: words
}

@Composable
fun monthlyInWords(nth: Nth): String {
    val ordinals = stringArrayResource(R.array.ordinals)
    val ordinal = if (nth.number == -1) ordinals.last() else ordinals[nth.number - 1]
    return stringResource(R.string.repeat_monthly, ordinal, nth.day.label(TextStyle.FULL))
}

fun DayOfWeek.label(style: TextStyle): String = getDisplayName(style, Locale.getDefault())

fun shortDate(date: LocalDate): String = date.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))

/** 18:00 or 6:00 pm, whichever the phone's language uses. */
fun clock(time: LocalTime): String = time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
