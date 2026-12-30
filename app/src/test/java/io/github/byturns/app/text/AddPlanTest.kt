package io.github.byturns.app.text

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.byturns.app.data.ByturnsDatabase
import io.github.byturns.app.data.ChecklistKind
import io.github.byturns.app.data.Item
import io.github.byturns.app.data.Outcome
import io.github.byturns.app.data.Store
import io.github.byturns.app.schedule.ScheduleEngine
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AddPlanTest {
    private fun newDb() = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), ByturnsDatabase::class.java).build()
    private val db = newDb()
    private val otherDb = newDb()
    private var now = ZonedDateTime.parse("2026-12-25T10:00Z[Europe/London]") // a Friday
    private val store = Store(db) { now }
    private val other = Store(otherDb) { now }
    private val today get() = now.toLocalDate()

    @After fun close() { db.close(); otherDb.close() }

    private suspend fun Store.existing() = Existing(lists.checklists(), lists.everySection().filter { it.state.deletedAt == null }, lists.items())
    private suspend fun Store.plan(text: String, target: String? = null, replaces: Map<Int, String> = emptyMap()) =
        AddPlan.of(TextFormat.lines(text), existing(), target, "New checklist", today, ScheduleEngine(), replaces) { "green" }
    private suspend fun Store.add(plan: AddPlan, chosen: Set<Int> = plan.items.map { it.line }.toSet()) = plan.toSave(chosen).let { saveAll(it.lists, it.sections, it.items) }
    private suspend fun Store.contents() = lists.checklists().map { list -> ListContents(list, lists.sections(list.id), lists.items().filter { it.checklistId == list.id }) }
    private suspend fun Store.asText() = TextFormat.write(contents(), "No history", today, ScheduleEngine())

    /** All that the text format holds, without IDs, colours and history. The days it falls due stand for its first day, as the text gives the next one. */
    private suspend fun Store.shape() = contents().map { c ->
        listOf(c.checklist.name, c.checklist.kind, c.checklist.schedule.takeIf { c.checklist.kind == ChecklistKind.ROUTINE }, c.sections.map { it.name }, c.items.map { i ->
            listOf(i.text, c.sections.find { it.id == i.sectionId }?.name, i.schedule.copy(start = null), ScheduleEngine().dueDates(i.schedule, today, today.plusDays(800)), i.isKey, i.keepUntilDone, i.reminder, i.tags, i.note)
        })
    }

    private val sixLists = buildString {
        appendLine("# Morning every day 07:00\nDrink water !key !remind\n## Get ready\nShower\nPack a bag every weekday\n> Laptop\n>\n> and charger")
        appendLine("# Chores\nBins out every tue !keep !remind-1d-19:00\n## Kitchen\nClean the fridge every 1st sat\n\"Check every tap\" every 3 days from 2026-12-27\n## Bathroom\nDescale every 3 months 22nd")
        appendLine("# Social\nPhone a friend every week #friends #fun\nParty once 2026-12-31 20:00 !remind-2h\nCard for Sam every 12 mar 09:00")
        appendLine("# Admin\nPay rent every last day\nFile papers every 2 weeks mon and thu\nSort post")
        appendLine("# Garden\n" + (1..20).joinToString("\n") { "Water bed $it every $it days".replace("every 1 days", "every day") })
        append("# Big\n" + (1..18).joinToString("\n") { "Job $it every ${if (it % 2 == 0) "mon" else "last fri"} #big" })
    }

    @Test fun sixListsAreAddedInOneGoAndUndoneInOne() = runTest {
        val plan = store.plan(sixLists)
        assertEquals(emptyList<BadLine>(), plan.bad)
        assertEquals(6, plan.lists.size)
        assertTrue(plan.items.size >= 50)
        store.add(plan)
        assertEquals(listOf("Morning", "Chores", "Social", "Admin", "Garden", "Big"), store.lists.checklists().map { it.name })
        assertEquals(plan.items.size, store.lists.items().size)
        assertEquals("Laptop\n\nand charger", store.lists.items().single { it.text == "Pack a bag" }.note)
        // Nothing is filled in for days before it was added.
        assertTrue(store.history.unsettled().all { it.dueDate >= today || it.dueDate >= LocalDate.of(2026, 12, 1) && it.outcome == Outcome.OPEN })
        assertEquals(0, store.lists.items().flatMap { store.history.forItem(it.id) }.count { it.outcome == Outcome.NOT_DONE })
        store.undo()
        assertEquals(0, store.lists.checklists().size)
        assertEquals(0, store.lists.items().size)
    }

    @Test fun textFromOneAppMakesTheSameListsInAnother() = runTest {
        store.add(store.plan(sixLists))
        other.add(other.plan(store.asText()).also { assertEquals(emptyList<BadLine>(), it.bad) })
        assertEquals(store.shape(), other.shape())
        assertEquals(store.asText(), other.asText())
    }

    @Test fun awkwardNamesComeBackAsTheyWere() = runTest {
        val names = listOf("Check every door", "Dentist monday", "Alarm 07:00", "# not a list", "> not a note", "// not a comment", "- dash", "1. first", "\"Quoted\"", "say #hi", "do it !now",
            "Swim daily", "Ends with:", "[ ] box", "Renew once 28 dec", "“Curly”", "Read \"Dune\" every day", "#tag", "\"")
        store.add(store.plan("# Weekly\n# \"Clean every mon\"\nX"))
        val list = store.lists.checklists().last()
        assertEquals("Clean every mon", list.name)
        val x = store.lists.items().single()
        for (name in names) for (rule in listOf("FREQ=DAILY", null)) store.saveItem(x.copy(id = "$name$rule", text = name, schedule = x.schedule.copy(rule = rule ?: x.schedule.rule)))
        val plan = other.plan(store.asText())
        assertEquals(emptyList<BadLine>(), plan.bad)
        other.add(plan)
        assertEquals(store.shape(), other.shape())
    }

    @Test fun aRhythmIsKeptWithoutInventingMissedDays() = runTest {
        store.add(store.plan("# A\nWater every 3 days from 2026-12-20"))
        assertEquals(LocalDate.of(2026, 12, 26), store.lists.items().single().schedule.start)
        now = now.plusDays(5)
        val text = store.asText()
        assertTrue(text, "every 3 days from 2027-01-01" in text)
    }

    @Test fun aLineWithNoRepeatIsAOneOffOrFollowsItsRoutine() = runTest {
        store.add(store.plan("# List\nMilk\n# Morning every day\nShower"))
        val (milk, shower) = store.lists.items()
        assertEquals("FREQ=DAILY;COUNT=1" to true, milk.schedule.rule to milk.keepUntilDone)
        assertEquals(null to false, shower.schedule.rule to shower.keepUntilDone)
        now = now.plusDays(3)
        store.bringUpToDate()
        assertEquals(listOf(Outcome.OPEN), store.history.forItem(milk.id).map { it.outcome })
    }

    @Test fun namesThatAreThereAreAddedToAndMarked() = runTest {
        store.add(store.plan("# Chores\nBins every tue\n## Kitchen\nFridge every sat"))
        val plan = store.plan("# chores\nbins every wed\nHoover every sat\n## kitchen\nOven every sun")
        assertEquals(listOf(true, false, false), plan.items.map { it.old != null })
        store.add(plan, plan.items.filter { it.old == null }.map { it.line }.toSet())
        assertEquals(1, store.lists.checklists().size)
        assertEquals(1, store.lists.everySection().size)
        assertEquals(listOf("Bins", "Fridge", "Hoover", "Oven"), store.lists.items().map { it.text })
    }

    @Test fun looseLinesGoWhereTheyAreSent() = runTest {
        store.add(store.plan("# Chores\nBins every tue"))
        val chores = store.lists.checklists().single()
        val into = store.plan("Milk\nBread\n## Later\nEggs", chores.id)
        assertTrue(into.hasLoose)
        assertEquals(chores.id, into.lists.single().checklist.id)
        assertEquals("New checklist", store.plan("Milk").lists.single().checklist.name)
        assertFalse(store.plan("# A\nMilk").hasLoose)
    }

    @Test fun whatIsLeftOutTakesItsEmptyListAndSectionWithIt() = runTest {
        val plan = store.plan("# A\nOne\n## S\nTwo\n# B\nThree\n# Empty")
        val saved = plan.toSave(setOf(1))
        assertEquals(listOf("A", "Empty"), saved.lists.map { it.name })
        assertEquals(0, saved.sections.size)
        assertEquals(listOf("One"), saved.items.map(Item::text))
    }

    @Test fun aReminderBeforeATimeNeedsOne() = runTest {
        val plan = store.plan("# Chores\nBins every tue !remind\nOven every tue 10:00 !remind\n# Morning every day 07:00\nShower !remind")
        assertEquals(listOf(1 to Problem.NEEDS_TIME), plan.bad.map { it.line to it.bad.problem })
        assertEquals(2, plan.items.size)
    }

    @Test fun badLinesAreReportedWithTheirPlace() = runTest {
        val plan = store.plan("> alone\n# Morning every day\nTablets every week\n> its note\nShower\n# Evening every firts\nTeeth")
        assertEquals(listOf(0 to Problem.NOTE_ALONE, 2 to Problem.ROUTINE_NEEDS_DAYS, 5 to Problem.NOT_UNDERSTOOD), plan.bad.map { it.line to it.bad.problem })
        assertTrue(plan.badHeading)
        assertEquals(listOf("Shower", "Teeth"), plan.items.map { it.item.text })
    }

    private suspend fun item(name: String) = store.lists.items().single { it.text == name }

    @Test fun onlyWhatIsWrittenChanges() = runTest {
        store.add(store.plan("# Chores\nBins every tue 19:00 !key !keep !remind-30m #kitchen\n> Green one\nHoover every sat\n> Upstairs"))
        val (bins, hoover) = store.lists.items()
        store.add(store.plan("# Chores\nBins\n> Black one\n> and green"))
        assertEquals(bins.copy(note = "Black one\nand green", state = item("Bins").state, reviewedOn = now.toLocalDate()), item("Bins"))
        store.add(store.plan("# Chores\nBins every wed"))
        assertEquals("FREQ=WEEKLY;BYDAY=WE" to bins.schedule.time, item("Bins").schedule.let { it.rule to it.time })
        store.add(store.plan("# Chores\nBins 20:00 !remind-1d-18:00 #out\n>"))
        val last = item("Bins")
        assertEquals("FREQ=WEEKLY;BYDAY=WE" to "20:00", last.schedule.let { it.rule to it.time.toString() })
        assertEquals(listOf("", "out", true, true, 1), listOf(last.note, last.tags, last.isKey, last.keepUntilDone, last.reminder.daysBefore))
        assertEquals(hoover, item("Hoover"))
    }

    @Test fun aSharedListPastedBackChangesNothing() = runTest {
        store.add(store.plan(sixLists))
        for (days in listOf(0L, 5L, 40L)) {
            now = now.plusDays(days)
            store.bringUpToDate()
            val plan = store.plan(store.asText())
            assertEquals(emptyList<String>(), plan.items.filter { !it.isSame }.map { "${it.item} was ${it.old}" })
            assertFalse(plan.lists.any { it.isNew || it.keepsRepeat })
        }
    }

    @Test fun aNewNameKeepsTheHistory() = runTest {
        store.add(store.plan("# Morning every day\nEat oats\nCook"))
        val oats = item("Eat oats")
        val done = store.history.forItem(oats.id).single()
        store.mark(done.id, Outcome.DONE)
        now = now.plusDays(1)
        store.bringUpToDate()
        val text = "# Morning\nEat a pot box\n> With coffee"
        val first = store.plan(text)
        assertEquals(listOf("Eat oats", "Cook"), first.unmatched(first.lists.single().checklist, store.existing()).map { it.text })
        val plan = store.plan(text, replaces = mapOf(1 to oats.id))
        assertEquals(oats.id, plan.items.single().item.id)
        store.add(plan)
        assertEquals(listOf("Eat a pot box" to "With coffee", "Cook" to ""), store.lists.items().map { it.text to it.note })
        assertEquals(listOf(Outcome.DONE, Outcome.OPEN), store.history.forItem(oats.id).sortedBy { it.dueDate }.map { it.outcome })
    }

    @Test fun oneUndoTakesBackAddsAndChanges() = runTest {
        store.add(store.plan("# Chores\nBins every tue\nHoover every fri"))
        val before = store.lists.items().map { it.copy(state = item("Bins").state) }
        store.add(store.plan("# Chores\nBins every wed\nHoover every sat\nOven every sun\n# New\nMilk"))
        assertEquals(4, store.lists.items().size)
        // It was due today, a Friday, and isn't any more.
        assertEquals(0, store.history.forItem(item("Hoover").id).count { it.outcome == Outcome.OPEN && it.dueDate == today })
        store.undo()
        assertEquals(before, store.lists.items().map { it.copy(state = before.first().state) })
        assertEquals(1, store.history.forItem(item("Hoover").id).count { it.outcome == Outcome.OPEN && it.dueDate == today })
        store.redo()
        assertEquals(4, store.lists.items().size)
    }

    @Test fun twoOfTheSameNameAreMatchedOnceEachByTheirSection() = runTest {
        store.add(store.plan("# Home\n## Up\nDust every mon\n## Down\nDust every tue"))
        val (up, down) = store.lists.items()
        val plan = store.plan("# Home\n## Down\nDust every wed\n## Up\nDust every thu\nDust every fri")
        assertEquals(listOf(down.id, up.id, null), plan.items.map { it.old?.id })
        assertEquals(listOf(null), store.plan("# Home\nDust every fri", replaces = mapOf(1 to AddPlan.NEW)).items.map { it.old?.id })
    }

    @Test fun aSectionMovesAnItemAndAListKeepsItsRepeat() = runTest {
        store.add(store.plan("# Morning every day 07:00\nShower\n## Out\nKeys"))
        val plan = store.plan("# Morning every weekday\n## Out\nShower")
        assertTrue(plan.lists.single().keepsRepeat)
        assertFalse(store.plan("# Morning every day\nShower").lists.single().keepsRepeat)
        store.add(plan)
        assertEquals("FREQ=DAILY", store.lists.checklists().single().schedule.rule)
        assertEquals(item("Keys").sectionId, item("Shower").sectionId)
        // Its reminder needs a time, which comes from the routine.
        assertEquals(emptyList<BadLine>(), store.plan("# Morning\nShower !remind").bad)
    }
}
