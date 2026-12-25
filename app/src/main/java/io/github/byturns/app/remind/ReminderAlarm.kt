package io.github.byturns.app.remind

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.edit
import java.time.Instant

/**
 * The one alarm, for the next reminder.
 *
 * Android forgets alarms when the phone restarts, and can take minutes to tell every app that it has started. It tells
 * a few much sooner, before the phone is unlocked, when the lists can't be read yet. So the time of the alarm, and
 * nothing else, is also kept where it can be read by then.
 */
class ReminderAlarm(private val context: Context) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val saved = context.createDeviceProtectedStorageContext().getSharedPreferences("reminder_alarm", Context.MODE_PRIVATE)

    val exact get() = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()

    fun set(at: Instant?) {
        saved.edit { if (at == null) remove(AT) else putLong(AT, at.toEpochMilli()) }
        val alarm = PendingIntent.getBroadcast(context, 0, Intent(context, ReminderReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (at == null) return alarms.cancel(alarm)
        try {
            if (exact) return alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), alarm)
        } catch (_: SecurityException) { // Taken back since the check.
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilli(), alarm)
    }

    /** Before the phone is unlocked. A time that has passed is left for when it is, or the alarm would go off over and over. */
    fun setAgain(now: Instant) {
        val at = Instant.ofEpochMilli(saved.getLong(AT, 0))
        if (at > now) set(at)
    }

    private companion object { const val AT = "at" }
}
