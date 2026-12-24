package io.github.byturns.app.ui

import android.content.res.Resources
import android.icu.text.ListFormatter
import android.icu.text.MessageFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import io.github.byturns.app.R
import io.github.byturns.app.data.Schedule
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** The kinds of repeat the editor offers. A rule it can't show is [OTHER], and is kept as it is. */
enum class Repeat { WITH_ROUTINE, DAILY, WEEKDAYS, ON_DAYS, EVERY_DAYS, ANY_DAY, ANY_DAY_MONTH, MONTHLY, MONTH_DATES, YEARLY, ONCE, OTHER }

/** The last week or the last day of a month. */
const val LAST = -1

/**
 * A repeat as the editor shows it.
 *
 * @property every 2 for every second day, week or month.
 * @property days for [Repeat.ON_DAYS] and [Repeat.MONTHLY].
 * @property weeks for [Repeat.MONTHLY]: 1 to 4, or [LAST]. Every chosen day falls in every chosen week.
 * @property dates for [Repeat.MONTH_DATES]: 1 to 28, or [LAST]. By the iCalendar standard, a rule for the 29th, 30th
 *   or 31st skips the shorter months, which would surprise people, so those aren't offered.
 * @property yearly for [Repeat.YEARLY].
 */
data class Pattern(
    val repeat: Repeat, val every: Int = 1, val days: Set<DayOfWeek> = emptySet(), val weeks: Set<Int> = emptySet(),
    val dates: Set<Int> = emptySet(), val yearly: MonthDay? = null,
)

private val WEEKDAYS = DayOfWeek.entries.take(5).toSet()
private val ORDINAL_DAY = Regex("(-1|[1-4])([A-Z]{2})")
private val DayOfWeek.code get() = name.take(2)
private fun dayOf(code: String) = DayOfWeek.entries.find { it.code == code }
private val lastComesLast = compareBy<Int> { if (it == LAST) Int.MAX_VALUE else it }

/** The 24th is in the fourth week. Not every month has a fifth, so that becomes the last. */
fun weekOfMonth(date: LocalDate) = ((date.dayOfMonth - 1) / 7 + 1).let { if (it == 5) LAST else it }

fun Schedule.pattern(inRoutine: Boolean): Pattern {
    val rule = rule ?: return Pattern(if (inRoutine) Repeat.WITH_ROUTINE else Repeat.ONCE)
    val other = Pattern(Repeat.OTHER)
    val parts = rule.split(';').associate { it.substringBefore('=') to it.substringAfter('=') }
    val every = parts["INTERVAL"]?.toIntOrNull() ?: 1
    fun values(name: String) = parts[name].orEmpty().split(',')
    return when (parts["FREQ"] to (parts.keys - "FREQ" - "INTERVAL")) {
        "DAILY" to emptySet<String>() -> if (every == 1) Pattern(Repeat.DAILY) else Pattern(Repeat.EVERY_DAYS, every)
        "DAILY" to setOf("COUNT") -> if (every == 1 && parts["COUNT"] == "1") Pattern(Repeat.ONCE) else other
        "WEEKLY" to emptySet<String>() -> if (anyDay && every == 1) Pattern(Repeat.ANY_DAY) else other
        "MONTHLY" to emptySet<String>() -> if (anyDay && every == 1) Pattern(Repeat.ANY_DAY_MONTH) else other
        "WEEKLY" to setOf("BYDAY") -> {
            val days = values("BYDAY").map { dayOf(it) ?: return other }.toSet()
            if (anyDay) other else if (days == WEEKDAYS && every == 1) Pattern(Repeat.WEEKDAYS) else Pattern(Repeat.ON_DAYS, every, days)
        }
        "MONTHLY" to setOf("BYDAY") -> {
            val pairs = values("BYDAY").map { value ->
                val (week, code) = ORDINAL_DAY.matchEntire(value)?.destructured ?: return other
                week.toInt() to (dayOf(code) ?: return other)
            }.toSet()
            val weeks = pairs.map { it.first }.toSet()
            val days = pairs.map { it.second }.toSet()
            // "The 1st Monday and the 2nd Friday" can't be shown as weeks and days.
            if (anyDay || pairs.size != weeks.size * days.size) other else Pattern(Repeat.MONTHLY, every, days, weeks)
        }
        "MONTHLY" to setOf("BYMONTHDAY") -> {
            val dates = values("BYMONTHDAY").map { value -> value.toIntOrNull()?.takeIf { it == LAST || it in 1..28 } ?: return other }.toSet()
            if (anyDay) other else Pattern(Repeat.MONTH_DATES, every, dates = dates)
        }
        "YEARLY" to setOf("BYMONTH", "BYMONTHDAY") -> {
            val month = parts["BYMONTH"]?.toIntOrNull()?.takeIf { it in 1..12 } ?: return other
            val day = parts["BYMONTHDAY"]?.toIntOrNull()?.let { if (it == LAST && month == 2) 29 else it } ?: return other
            if (anyDay || every != 1 || day !in 1..java.time.Month.of(month).maxLength()) other else Pattern(Repeat.YEARLY, yearly = MonthDay.of(month, day))
        }
        else -> other
    }
}

fun Schedule.with(pattern: Pattern): Schedule {
    val every = if (pattern.every > 1) ";INTERVAL=${pattern.every}" else ""
    val days = pattern.days.sorted()
    return when (pattern.repeat) {
        Repeat.OTHER -> this
        Repeat.WITH_ROUTINE -> copy(rule = null, anyDay = false)
        Repeat.ANY_DAY -> copy(rule = "FREQ=WEEKLY", anyDay = true)
        Repeat.ANY_DAY_MONTH -> copy(rule = "FREQ=MONTHLY", anyDay = true)
        else -> copy(
            anyDay = false,
            rule = when (pattern.repeat) {
                Repeat.WEEKDAYS -> "FREQ=WEEKLY;BYDAY=" + WEEKDAYS.joinToString(",") { it.code }
                Repeat.ON_DAYS -> "FREQ=WEEKLY$every;BYDAY=" + days.joinToString(",") { it.code }
                Repeat.MONTHLY -> "FREQ=MONTHLY$every;BYDAY=" + pattern.weeks.sortedWith(lastComesLast).flatMap { week -> days.map { "$week${it.code}" } }.joinToString(",")
                Repeat.MONTH_DATES -> "FREQ=MONTHLY$every;BYMONTHDAY=" + pattern.dates.sortedWith(lastComesLast).joinToString(",")
                // 29 February is the last day of February, so that it comes round every year.
                Repeat.YEARLY -> pattern.yearly!!.let { "FREQ=YEARLY;BYMONTH=${it.monthValue};BYMONTHDAY=" + if (it == MonthDay.of(2, 29)) LAST else it.dayOfMonth }
                // A count of one, as an item with no rule would follow its routine.
                Repeat.ONCE -> "FREQ=DAILY;COUNT=1"
                else -> "FREQ=DAILY$every"
            },
        )
    }
}

@Composable
fun Schedule.inWords(inRoutine: Boolean): String {
    // Read so that the words change with the phone's language.
    LocalConfiguration.current
    return inWords(LocalContext.current.resources, inRoutine)
}

/** "Every month on the first Monday at 18:00". */
fun Schedule.inWords(res: Resources, inRoutine: Boolean): String {
    val pattern = pattern(inRoutine)
    fun unit(plural: Int) = res.getQuantityString(plural, pattern.every, pattern.every)
    val days = pattern.days.sorted().let { days -> list(days.map { it.label(if (days.size <= 2) TextStyle.FULL else TextStyle.SHORT) }) }
    val words = when (pattern.repeat) {
        Repeat.WITH_ROUTINE -> res.getString(R.string.repeat_routine)
        Repeat.DAILY -> res.getString(R.string.repeat_daily)
        Repeat.WEEKDAYS -> res.getString(R.string.repeat_weekdays)
        Repeat.ON_DAYS -> if (pattern.every == 1) res.getString(R.string.repeat_on, days) else res.getString(R.string.repeat_on_days, unit(R.plurals.every_weeks), days)
        Repeat.EVERY_DAYS -> unit(R.plurals.every_days)
        Repeat.ANY_DAY -> res.getString(R.string.repeat_any_day)
        Repeat.ANY_DAY_MONTH -> res.getString(R.string.repeat_any_day_month)
        Repeat.MONTHLY -> {
            val ordinals = res.getStringArray(R.array.ordinals)
            val weeks = pattern.weeks.sortedWith(lastComesLast).map { if (it == LAST) ordinals.last() else ordinals[it - 1] }
            res.getString(R.string.repeat_monthly, unit(R.plurals.every_months), list(weeks), days)
        }
        Repeat.MONTH_DATES -> {
            val numbers = MessageFormat("{0,ordinal}", Locale.getDefault())
            val dates = pattern.dates.sortedWith(lastComesLast).map { if (it == LAST) res.getString(R.string.last_day) else numbers.format(arrayOf<Any>(it)) }
            res.getString(R.string.repeat_on_the, unit(R.plurals.every_months), list(dates))
        }
        Repeat.YEARLY -> res.getString(R.string.repeat_yearly, pattern.yearly!!.format(DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault())))
        Repeat.ONCE -> start?.let { res.getString(R.string.repeat_once, shortDate(it)) } ?: res.getString(R.string.repeat_once_choice)
        Repeat.OTHER -> res.getString(R.string.repeat_other)
    }
    return time?.let { res.getString(R.string.with_time, words, clock(it)) } ?: words
}

private fun list(words: List<String>): String = ListFormatter.getInstance(Locale.getDefault()).format(words)

fun DayOfWeek.label(style: TextStyle): String = getDisplayName(style, Locale.getDefault())

fun shortDate(date: LocalDate): String = date.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))

/** 18:00 or 6:00 pm, whichever the phone's language uses. */
fun clock(time: LocalTime): String = time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
