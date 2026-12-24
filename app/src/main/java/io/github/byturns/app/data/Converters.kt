package io.github.byturns.app.data

import androidx.room.TypeConverter
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** Dates and times are stored as ISO text, always the same length, so they sort correctly and can be read by eye. */
class Converters {
    @TypeConverter fun dateToText(value: LocalDate?): String? = value?.toString()
    @TypeConverter fun textToDate(value: String?): LocalDate? = value?.let(LocalDate::parse)

    @TypeConverter fun timeToText(value: LocalTime?): String? = value?.format(TIME)
    @TypeConverter fun textToTime(value: String?): LocalTime? = value?.let(LocalTime::parse)

    @TypeConverter fun dateTimeToText(value: LocalDateTime?): String? = value?.format(DATE_TIME)
    @TypeConverter fun textToDateTime(value: String?): LocalDateTime? = value?.let(LocalDateTime::parse)

    @TypeConverter fun instantToMillis(value: Instant?): Long? = value?.toEpochMilli()
    @TypeConverter fun millisToInstant(value: Long?): Instant? = value?.let(Instant::ofEpochMilli)

    private companion object {
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        val DATE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm")
    }
}
