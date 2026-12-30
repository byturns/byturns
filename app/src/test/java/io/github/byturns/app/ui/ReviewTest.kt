package io.github.byturns.app.ui

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.byturns.app.backup.HistoryCsv
import io.github.byturns.app.data.Answer
import io.github.byturns.app.data.ByturnsDatabase
import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.ChecklistKind
import io.github.byturns.app.data.Item
import io.github.byturns.app.data.Outcome
import io.github.byturns.app.data.Outcome.DONE
import io.github.byturns.app.data.Outcome.NOT_DONE
import io.github.byturns.app.data.Outcome.SKIPPED
import io.github.byturns.app.data.RowState
import io.github.byturns.app.data.Schedule
import io.github.byturns.app.data.Store
import io.github.byturns.app.schedule.Pauses
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.StringWriter
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** Review and Needs review, from Monday 4 January 2027. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReviewTest {
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), ByturnsDatabase::class.java).build()
    private var now = ZonedDateTime.parse("2027-01-04T10:00Z[Europe/London]")
    private val store = Store(db) { now }
    private val unsaved = RowState(Instant.EPOCH)

    @After fun close() = db.close()

    private suspend fun list(id: String = "home", kind: ChecklistKind = ChecklistKind.RECURRING) = store.saveChecklist(Checklist(id, id, kind, colour = "green", position = 0, state = unsaved))
    private suspend fun item(id: String, rule: String? = "FREQ=DAILY", list: String = "home", key: Boolean = false, anyDay: Boolean = false, time: LocalTime? = null, opens: String? = null) =
        store.saveItem(Item(id, list, text = id, position = 0, schedule = Schedule(rule, time = time, anyDay = anyDay), isKey = key, opensProcedureId = opens, state = unsaved))

    /** One letter a day from today: d done, n not done, s skipped, a blank for left open. Then the next morning comes. */
    private suspend fun days(answers: Map<String, String>) {
        for (i in 0 until answers.values.maxOf { it.length }) {
            store.bringUpToDate()
            for ((item, letters) in answers) {
                val outcome = mapOf('d' to DONE, 'n' to NOT_DONE, 's' to SKIPPED)[letters.getOrElse(i) { ' ' }] ?: continue
                store.mark(store.history.forItem(item).last().id, outcome)
            }
            now = now.plusDays(1)
        }
        store.bringUpToDate()
    }
    private suspend fun slips() = needsReview(store.lists.checklists(), store.lists.items(), store.history.watchSlips().first()).map { Triple(it.item.id, it.times, it.why) }
    private suspend fun day(): Day {
        val engine = store.keeper.engine()
        val today = engine.dayOf(now.toLocalDateTime())
        return Day(engine, today, now.toLocalDateTime(), engine.dayStart(today).atZone(now.zone).toInstant(), Pauses(store.lists.pauses()))
    }
    private suspend fun review(span: Span = Span.WEEKS_4) = day().let { day ->
        reviewState(day, store.lists.checklists(), store.lists.items(), store.history.watchAnswers(Span.MONTHS_12.first(day.today), day.today).first(), span)
    }
    private suspend fun itemReview(id: String, span: Span = Span.WEEKS_4): ItemReview {
        val lists = store.lists.checklists(); val items = store.lists.items(); val item = items.first { it.id == id }
        return itemReview(day(), item, lists.first { it.id == item.checklistId }, store.history.forItem(id), lists.filter { it.id == item.opensProcedureId }, items, store.runs.watchStepAnswers(LocalDate.MIN.withYear(2020), day().today).first(), span)
    }

    @Test fun aRateLeavesOutSkippedPausedAndOpenTimes() = runTest {
        list(); item("floss")
        days(mapOf("floss" to "ddnsddd dd"))
        store.pause(listOf("home"), day().today, day().today.plusDays(2))
        days(mapOf("floss" to "   d"))
        // Blank on the eighth day, so not done. Paused for three days, then one more done.
        assertEquals(Rate(done = 8, missed = 2, skipped = 1), review().items.single().rate)
        assertEquals(80, review().items.single().rate.percent)
        assertEquals(LocalDate.of(2027, 1, 4), review().since)
    }

    /** The plan's check: the figures match a count by hand from the exported file. */
    @Test fun theFiguresMatchTheExportedHistory() = runTest {
        list(); item("floss"); item("bed", key = true)
        days(mapOf("floss" to "dndsddndddsndddddddndddddddddddndnd", "bed" to "nndddsnd ddndddddd nddddddddddnndds"))
        val csv = StringWriter().also { HistoryCsv.write(db, it) }.toString().lines()
        val from = Span.WEEKS_4.first(day().today)
        for (rate in review().items) {
            val its = csv.filter { it.contains(rate.item.text) && Regex("\\d{4}-\\d\\d-\\d\\d").find(it)!!.value >= "$from" }
            fun count(word: String) = its.count { Regex("(^|,)\"?$word\"?(,|$)").containsMatchIn(it) }
            assertEquals(Rate(count("done"), count("not_done"), count("skipped")), rate.rate)
            assertTrue(rate.rate.total > 20)
        }
    }

    @Test fun theLast4WeeksAre28DaysWithToday() = runTest {
        list(); item("floss")
        days(mapOf("floss" to "d".repeat(40)))
        store.mark(store.history.forItem("floss").last().id, DONE)
        assertEquals(28, review().items.single().rate.done)
        assertNull(review().since)
        assertEquals(41, review(Span.MONTHS_12).items.single().rate.done)
    }

    @Test fun aListAddsUpItsItemsAndProceduresAreLeftOut() = runTest {
        list(); item("floss"); item("bed", key = true)
        list("stretch", ChecklistKind.PROCEDURE); item("calves", null, "stretch")
        days(mapOf("floss" to "ddn", "bed" to "nsd"))
        assertEquals(listOf("home" to Rate(3, 2, 1)), review().lists.map { it.first.id to it.second })
        assertEquals(listOf("bed"), review().key.map { it.item.id })
        assertTrue(review().lists.single().second.isFew)
    }

    @Test fun fourMissesInARowNeedReview() = runTest {
        list(); item("floss"); item("shave"); item("mixed"); item("three"); item("back")
        days(mapOf("floss" to "dnnnn", "shave" to "dssss", "mixed" to "dnsns", "three" to "ddnnn", "back" to "nnnnd"))
        assertEquals(listOf(Triple("floss", 4, Slip.Why.NOT_DONE), Triple("shave", 4, Slip.Why.SKIPPED), Triple("mixed", 4, Slip.Why.NOT_DONE)), slips())
    }

    @Test fun aKeyItemNeedsItAfterTwoAndSkipsDoNotCount() = runTest {
        list(); item("floss"); item("run", key = true); item("lift", key = true); item("walk", key = true)
        days(mapOf("floss" to "nnnn", "run" to "ddnn", "lift" to "ddns", "walk" to "dnsn"))
        // Key items first.
        assertEquals(listOf(Triple("run", 2, Slip.Why.KEY_NOT_DONE), Triple("walk", 2, Slip.Why.KEY_NOT_DONE), Triple("floss", 4, Slip.Why.NOT_DONE)), slips())
    }

    @Test fun pausedDaysNeitherCountNorBreakTheRun() = runTest {
        list(); item("run", key = true)
        days(mapOf("run" to "dn"))
        store.pause(listOf("home"), day().today, day().today.plusDays(4))
        days(mapOf("run" to "     "))
        assertTrue(slips().isEmpty())
        days(mapOf("run" to "n"))
        assertEquals(listOf(Triple("run", 2, Slip.Why.KEY_NOT_DONE)), slips())
    }

    @Test fun correctingADayToDoneClearsIt() = runTest {
        list(); item("run", key = true)
        days(mapOf("run" to "nn"))
        assertEquals(1, slips().size)
        store.mark(store.history.forItem("run")[1].id, DONE)
        assertTrue(slips().isEmpty())
    }

    @Test fun keepClearsItUntilItSlipsAgain() = runTest {
        list(); item("floss")
        days(mapOf("floss" to "nnnn"))
        store.keep("floss")
        assertTrue(slips().isEmpty())
        store.undo()
        assertEquals(1, slips().size)
        store.redo()
        // The day of the decision doesn't count, and then it takes four more.
        days(mapOf("floss" to "nnnn"))
        assertTrue(slips().isEmpty())
        days(mapOf("floss" to "n"))
        assertEquals(listOf(Triple("floss", 4, Slip.Why.NOT_DONE)), slips())
    }

    @Test fun changingOrRemovingClearsItButOpeningItDoesNot() = runTest {
        list(); item("floss"); item("shave")
        days(mapOf("floss" to "nnnn", "shave" to "nnnn"))
        val floss = store.lists.item("floss")!!
        store.saveItem(floss)
        assertEquals(2, slips().size)
        store.saveItem(floss.copy(schedule = floss.schedule.copy(time = LocalTime.of(20, 0))))
        assertEquals(listOf("shave"), slips().map { it.first })
        store.deleteItem("shave")
        assertTrue(slips().isEmpty())
        store.undo(); store.undo()
        assertEquals(2, slips().size)
    }

    @Test fun weekdaysAreInTheUsersOrder() = runTest {
        list(); item("floss"); item("fridge", "FREQ=WEEKLY", anyDay = true); item("bins", "FREQ=WEEKLY;BYDAY=TU")
        days(mapOf("floss" to "ddddddnddddddn"))
        val days = itemReview("floss").weekdays
        assertEquals(DayOfWeek.entries.toList(), days.map { it.first })
        assertEquals(Rate(0, 2, 0), days.last().second)
        assertEquals(Rate(2, 0, 0), days.first().second)
        assertTrue(itemReview("fridge").weekdays.isEmpty() && itemReview("bins").weekdays.isEmpty())
    }

    @Test fun theUsualTimeIsTheMiddleOneAndAfterMidnightIsLate() = runTest {
        list(); item("bed", time = LocalTime.of(21, 0))
        for (hour in listOf(22, 23, 24, 22, 21)) {
            now = now.withHour(10); store.bringUpToDate()
            assertNull(itemReview("bed").usual)
            val morning = now
            now = morning.withHour(0).plusHours(hour.toLong())
            store.mark(store.history.forItem("bed").last().id, DONE)
            now = morning.plusDays(1)
        }
        store.bringUpToDate()
        assertEquals(LocalTime.of(22, 0) to LocalTime.of(21, 0), itemReview("bed").let { it.usual to it.setTime })
        // Corrected the next day, which says nothing about when it was done.
        store.mark(store.history.forItem("bed").first().id, Outcome.NOT_DONE)
        store.mark(store.history.forItem("bed").first().id, DONE)
        assertNull(itemReview("bed").usual)
    }

    @Test fun stepsCountOnlyTheTimesTheProcedureWasDone() = runTest {
        list("stretch", ChecklistKind.PROCEDURE); item("calves", null, "stretch"); item("hips", null, "stretch")
        list(); item("mobility", opens = "stretch")
        for (answers in listOf(mapOf("calves" to DONE, "hips" to NOT_DONE), mapOf("calves" to DONE, "hips" to DONE), mapOf("calves" to NOT_DONE, "hips" to NOT_DONE))) {
            store.bringUpToDate()
            val row = store.history.forItem("mobility").last()
            store.markSteps(io.github.byturns.app.data.RunKeeper.runOf(row, emptyList())!!, answers)
            now = now.plusDays(1)
        }
        store.bringUpToDate()
        val review = itemReview("mobility")
        assertEquals(Rate(2, 1, 0), review.rate)
        assertEquals(listOf("calves" to Rate(2, 0, 0), "hips" to Rate(1, 1, 0)), review.steps.single().second.map { it.item.id to it.rate })
    }
}
