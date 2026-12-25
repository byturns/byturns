package io.github.byturns.app.text

import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.ChecklistKind
import io.github.byturns.app.data.Item
import io.github.byturns.app.data.Schedule
import io.github.byturns.app.data.Section
import io.github.byturns.app.data.timeIn
import io.github.byturns.app.schedule.ScheduleEngine
import io.github.byturns.app.ui.Pattern
import io.github.byturns.app.ui.Repeat
import io.github.byturns.app.ui.isRoutine
import io.github.byturns.app.ui.unsaved
import io.github.byturns.app.ui.with
import java.time.LocalDate

/** @property line where it is in the text. @property isThere the list already has an item with this name. */
data class PlannedItem(val line: Int, val item: Item, val isThere: Boolean)
class PlannedSection(val section: Section?, val isNew: Boolean) { val items = mutableListOf<PlannedItem>() }
class PlannedList(val checklist: Checklist, val isNew: Boolean) {
    val sections = mutableListOf(PlannedSection(null, isNew = false))
    val items get() = sections.flatMap { it.items }
}
data class BadLine(val line: Int, val text: String, val bad: Line.Bad)

/** What the app has already. */
class Existing(val lists: List<Checklist>, val sections: List<Section>, val items: List<Item>)

/** What adding a text would do, worked out before anything is saved. */
class AddPlan(val lists: List<PlannedList>, val bad: List<BadLine>, /** Some items come before any list's name. */ val hasLoose: Boolean) {
    val items get() = lists.flatMap { it.items }
    /** Without its name, there is nowhere right to put what is under it. */
    val badHeading get() = bad.any { it.bad.isHeading }

    /** @param chosen the lines to add. A new list is left out if none of its items are wanted. */
    fun toSave(chosen: Set<Int>): Existing {
        val wanted = lists.map { list -> list to list.items.filter { it.line in chosen } }.filter { (list, items) -> items.isNotEmpty() || (list.isNew && list.items.isEmpty()) }
        val sections = wanted.flatMap { (list, items) ->
            list.sections.filter { s -> s.isNew && (s.items.isEmpty() || s.items.any { it in items }) }.map { it.section!! }
        }
        return Existing(wanted.filter { it.first.isNew }.map { it.first.checklist }, sections, wanted.flatMap { (_, items) -> items.map { it.item } })
    }

    companion object {
        /**
         * @param target the list for items that come before any list's name, or null for a new one called [newName].
         * @param colour the colour for the next new list, given how many lists there are.
         */
        fun of(lines: List<String>, has: Existing, target: String?, newName: String, today: LocalDate, engine: ScheduleEngine, colour: (Int) -> String): AddPlan {
            val lists = mutableListOf<PlannedList>()
            val bad = mutableListOf<BadLine>()
            fun same(a: String, b: String) = a.trim().equals(b.trim(), ignoreCase = true)

            fun open(there: Checklist?, name: String, schedule: Schedule?): PlannedList {
                lists.find { if (there != null) it.checklist.id == there.id else same(it.checklist.name, name) }?.let { return it }
                val list = there ?: Checklist(
                    name = name, kind = if (schedule == null) ChecklistKind.RECURRING else ChecklistKind.ROUTINE, colour = colour(has.lists.size + lists.count { it.isNew }),
                    position = 0, schedule = schedule?.startingAgain(today, engine) ?: Schedule(), state = unsaved,
                )
                return PlannedList(list, isNew = there == null).also { lists += it }
            }
            var list: PlannedList? = null
            var section: PlannedSection? = null
            var item: PlannedItem? = null
            // The lines under one that needs fixing belong to it.
            var afterBad = false
            var hasLoose = false
            fun current() = list ?: open(has.lists.find { it.id == target }, newName, null).also { list = it; section = it.sections.first(); hasLoose = true }

            lines.forEachIndexed { i, text ->
                val read = TextFormat.read(text, today)
                if (read !is Line.Note && read != Line.Blank) { item = null; afterBad = false }
                when (read) {
                    Line.Blank -> {}
                    is Line.ListName -> list = open(has.lists.find { same(it.name, read.name) }, read.name, read.schedule).also { section = it.sections.first() }
                    is Line.SectionName -> {
                        val into = current()
                        val there = has.sections.find { it.checklistId == into.checklist.id && same(it.name, read.name) }
                        section = into.sections.find { it.section != null && same(it.section.name, read.name) }
                            ?: PlannedSection(there ?: Section(checklistId = into.checklist.id, name = read.name, position = 0, state = unsaved), isNew = there == null).also { into.sections += it }
                    }
                    is Line.Entry -> {
                        val into = current().checklist
                        if (into.isRoutine && read.schedule?.anyDay == true) { bad += BadLine(i, text, Line.Bad(Problem.ROUTINE_NEEDS_DAYS)); afterBad = true; return@forEachIndexed }
                        // With no repeat, it follows its routine. In a recurring list it is a one-off for today, kept until it is done.
                        val oneOff = !into.isRoutine && read.schedule?.rule == null
                        val schedule = (read.schedule ?: Schedule()).let { if (oneOff) it.with(Pattern(Repeat.ONCE)) else it }.startingAgain(today, engine)
                        val planned = PlannedItem(
                            i, Item(checklistId = into.id, sectionId = section?.section?.id, text = read.text, position = 0, schedule = schedule, isKey = read.isKey,
                                keepUntilDone = read.keep || oneOff, reminder = read.reminder, tags = read.tags.joinToString(" "), state = unsaved),
                            isThere = has.items.any { it.checklistId == into.id && same(it.text, read.text) },
                        )
                        if (read.reminder.minutesBefore != null && planned.item.timeIn(into) == null) { bad += BadLine(i, text, Line.Bad(Problem.NEEDS_TIME)); afterBad = true; return@forEachIndexed }
                        section!!.items += planned
                        item = planned
                    }
                    is Line.Note -> item?.let { old ->
                        val new = old.copy(item = old.item.copy(note = if (old.item.note.isEmpty()) read.text else old.item.note + "\n" + read.text))
                        section!!.items[section!!.items.lastIndex] = new
                        item = new
                    } ?: if (!afterBad) bad += BadLine(i, text, Line.Bad(Problem.NOTE_ALONE)) else Unit
                    is Line.Bad -> {
                        bad += BadLine(i, text, read)
                        afterBad = true
                        if (read.isHeading) list = open(null, text.trim(), null).also { section = it.sections.first() }
                    }
                }
            }
            return AddPlan(lists, bad, hasLoose)
        }

        /** A first day in the past would fill the history with days it wasn't there for. The next due day keeps the same rhythm. */
        private fun Schedule.startingAgain(today: LocalDate, engine: ScheduleEngine): Schedule =
            if (rule != null && start != null && start < today) copy(start = engine.firstDue(this, today) ?: today) else copy(start = start ?: today)
    }
}
