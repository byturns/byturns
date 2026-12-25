package io.github.byturns.app.remind

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.byturns.app.data.ByturnsDatabase
import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.ChecklistKind
import io.github.byturns.app.data.Item
import io.github.byturns.app.data.Occurrence
import io.github.byturns.app.data.Outcome
import io.github.byturns.app.data.Reminder
import io.github.byturns.app.data.Schedule
import io.github.byturns.app.data.Store
import io.github.byturns.app.ui.unsaved
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RemindersTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, ByturnsDatabase::class.java).build()
    private var now = at("2026-12-25T10:00") // a Friday
    private val store = Store(db) { now }
    private val reminders = Reminders(context, store)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
    private val chores = Checklist("chores", "Chores", ChecklistKind.RECURRING, colour = "green", position = 0, state = unsaved)
    private val morning = Checklist("morning", "Morning", ChecklistKind.ROUTINE, colour = "red", position = 1, schedule = Schedule("FREQ=DAILY", time = LocalTime.of(7, 0)), state = unsaved)

    private fun at(text: String) = ZonedDateTime.of(java.time.LocalDateTime.parse(text), java.time.ZoneId.of("Europe/London"))
    private suspend fun add(id: String, rule: String?, reminder: Reminder, time: String? = null, list: String = "chores", note: String = "") =
        store.saveItem(Item(id, list, text = id, note = note, position = 0, schedule = Schedule(rule, time = time?.let(LocalTime::parse)), reminder = reminder, state = unsaved))
    private val shown get() = notifications.activeNotifications.map { it.tag }.sorted()
    private val alarm get() = alarms.scheduledAlarms.singleOrNull()?.triggerAtMs?.let { java.time.Instant.ofEpochMilli(it).atZone(now.zone).toLocalDateTime().toString() }
    private suspend fun goTo(time: String) { now = at(time); reminders.refresh() }
    private val dayBefore = Reminder(daysBefore = 1, time = LocalTime.of(19, 0))

    @Before fun lists() = runTest { ShadowAlarmManager.setCanScheduleExactAlarms(true); store.saveChecklist(chores); store.saveChecklist(morning) }
    @After fun close() = db.close()

    @Test fun theDayBeforeWithItsNoteAndADoneButtonThatTicksEarly() = runTest {
        add("Bins", "FREQ=WEEKLY;BYDAY=TU", dayBefore, note = "Blue bags\nin the shed")
        reminders.refresh()
        assertEquals("2026-12-28T19:00", alarm)
        goTo("2026-12-28T19:00")
        assertEquals(listOf("Bins/2026-12-29"), shown)
        val notification = notifications.activeNotifications.single().notification
        assertEquals("Bins", notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Due tomorrow. Blue bags", notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals("Done", notification.actions.single().title.toString())
        reminders.done("Bins/2026-12-29")
        assertEquals(emptyList<String>(), shown)
        assertEquals(Outcome.DONE, store.history.byId(Occurrence.idFor("Bins", LocalDate.of(2026, 12, 29)))!!.outcome)
        assertEquals("2027-01-04T19:00", alarm.also { reminders.refresh() }.let { alarm })
    }

    @Test fun nothingComesForWhatIsDoneAlready() = runTest {
        add("Bins", "FREQ=WEEKLY;BYDAY=TU", dayBefore)
        reminders.refresh()
        store.markEarly("Bins", LocalDate.of(2026, 12, 29))
        goTo("2026-12-28T19:00")
        assertEquals(emptyList<String>(), shown)
    }

    @Test fun tickingOrDeletingInTheAppTakesTheReminderAway() = runTest {
        add("Tablets", "FREQ=DAILY", Reminder(minutesBefore = 0), "11:00")
        add("Call", "FREQ=DAILY", Reminder(minutesBefore = 0), "11:00")
        reminders.refresh()
        goTo("2026-12-25T11:00")
        assertEquals(listOf("Call/2026-12-25", "Tablets/2026-12-25"), shown)
        store.mark(store.history.forItem("Tablets").single().id, Outcome.DONE)
        store.deleteItem("Call")
        reminders.refresh()
        assertEquals(emptyList<String>(), shown)
    }

    @Test fun aReminderMissedWhileThePhoneWasOffComesOnceItIsOn() = runTest {
        add("Water", "FREQ=DAILY", Reminder(minutesBefore = 30), "18:00")
        reminders.refresh()
        assertEquals("2026-12-25T17:30", alarm)
        goTo("2026-12-28T17:45")
        assertEquals(listOf("Water/2026-12-28"), shown)
        assertEquals("2026-12-29T17:30", alarm)
    }

    @Test fun beforeTheFirstUnlockTheAlarmIsSetAgainWithoutTheLists() = runTest {
        val soon = java.time.Instant.now().plusSeconds(600).truncatedTo(java.time.temporal.ChronoUnit.MILLIS)
        ReminderAlarm(context).set(soon)
        val manager = context.getSystemService(AlarmManager::class.java)
        val alarm = android.app.PendingIntent.getBroadcast(context, 0, android.content.Intent(context, ReminderReceiver::class.java), android.app.PendingIntent.FLAG_IMMUTABLE)
        fun forget() = manager.cancel(alarm)
        val phone = shadowOf(context.getSystemService(android.os.UserManager::class.java))
        phone.setUserUnlocked(false)
        forget()
        ReminderReceiver().onReceive(context, android.content.Intent(android.content.Intent.ACTION_LOCKED_BOOT_COMPLETED))
        assertEquals(soon.toEpochMilli(), alarms.scheduledAlarms.single().triggerAtMs)
        ReminderAlarm(context).set(java.time.Instant.now().minusSeconds(5))
        forget()
        ReminderReceiver().onReceive(context, android.content.Intent())
        assertEquals(0, alarms.scheduledAlarms.size)
        phone.setUserUnlocked(true)
    }

    @Test fun aReminderSetForATimeThatHasPassedWaitsForTheNext() = runTest {
        reminders.refresh()
        now = now.plusMinutes(5)
        add("Late", "FREQ=DAILY", Reminder(daysBefore = 0, time = LocalTime.of(8, 0)))
        reminders.refresh()
        now = now.plusMinutes(1)
        reminders.refresh()
        assertEquals(emptyList<String>(), shown)
        assertEquals("2026-12-26T08:00", alarm)
    }

    @Test fun anItemInARoutineGoesByItsTimeAndCannotBeDoneBeforeItsDay() = runTest {
        add("Bag", null, Reminder(minutesBefore = 10), list = "morning")
        add("Clothes", null, dayBefore, list = "morning")
        reminders.refresh()
        assertEquals("2026-12-25T19:00", alarm)
        goTo("2026-12-25T19:00")
        assertEquals(listOf("Clothes/2026-12-26"), shown)
        assertNull(notifications.activeNotifications.single().notification.actions)
        assertEquals("2026-12-26T06:50", alarm)
    }

    @Test fun afterMidnightBelongsToTheDayBefore() = runTest {
        add("Lights", "FREQ=WEEKLY;BYDAY=SA", Reminder(minutesBefore = 0), "00:30")
        reminders.refresh()
        assertEquals("2026-12-27T00:30", alarm)
        goTo("2026-12-27T00:30")
        assertEquals(listOf("Lights/2026-12-26"), shown)
    }

    @Test fun theClocksGoingBackDoNotRemindTwice() = runTest {
        now = at("2026-10-24T10:00")
        add("Night", "FREQ=DAILY", Reminder(minutesBefore = 0), "01:30")
        reminders.refresh()
        goTo("2026-10-25T01:30")
        assertEquals(1, shown.size)
        notifications.cancelAll()
        now = now.plusHours(1) // 01:30 again
        assertEquals(1, now.hour)
        reminders.refresh()
        assertEquals(emptyList<String>(), shown)
    }

    @Test fun withoutReminderThereIsNoAlarmAndWithoutPermissionItIsRoughlyOnTime() = runTest {
        add("Plain", "FREQ=DAILY", Reminder(), "18:00")
        add("No time", "FREQ=DAILY", Reminder(minutesBefore = 0))
        reminders.refresh()
        assertNull(alarm)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        add("Timed", "FREQ=DAILY", Reminder(minutesBefore = 0), "18:00")
        reminders.refresh()
        assertEquals("2026-12-25T18:00", alarm)
        store.deleteChecklist("chores")
        reminders.refresh()
        assertNull(alarm)
    }
}
