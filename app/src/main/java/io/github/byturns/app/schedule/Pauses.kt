package io.github.byturns.app.schedule

import io.github.byturns.app.data.Checklist
import io.github.byturns.app.data.ChecklistKind
import io.github.byturns.app.data.Item
import io.github.byturns.app.data.Pause
import java.time.LocalDate

fun Pause.covers(day: LocalDate) = day >= from && (to == null || day <= to)

/** Every checklist's pauses, past ones too, as those say why a day doesn't count. */
class Pauses(all: List<Pause> = emptyList()) {
    private val byList = all.groupBy { it.checklistId }

    /** The pause the checklist is in on [day]. */
    fun at(listId: String, day: LocalDate): Pause? = byList[listId]?.find { it.covers(day) }

    /** The one it is in, or the next one to come. */
    fun current(listId: String, today: LocalDate): Pause? = byList[listId]?.filter { it.to == null || it.to >= today }?.minByOrNull { it.from }

    /** Whether one pause covers all of these days. */
    fun covers(listId: String, from: LocalDate, to: LocalDate) = byList[listId].orEmpty().any { it.covers(from) && it.covers(to) }

    /** Whether it won't come up on [due]. What can be done on any day still can, if there is a day left after the pause. */
    fun skip(engine: ScheduleEngine, item: Item, list: Checklist, due: LocalDate): Boolean {
        val pause = at(list.id, due) ?: return false
        return !item.schedule.anyDay || pause.covers(engine.periodEnd(item.schedule, due, list.kind == ChecklistKind.ROUTINE).toLocalDate().minusDays(1))
    }

    /** The first day after [after] on which it is due and not paused. Null if there is none, or if no one knows when the pause ends. */
    fun nextDue(engine: ScheduleEngine, item: Item, list: Checklist, after: LocalDate): LocalDate? {
        var due = engine.nextDue(item, list, after) ?: return null
        while (skip(engine, item, list, due)) due = engine.nextDue(item, list, at(list.id, due)!!.to ?: return null) ?: return null
        return due
    }
}
