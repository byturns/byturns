package io.github.byturns.app.data

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** Invented lists for trying the app out. Only the trial build uses this. */
object TrialData {
    private val unsaved = RowState(Instant.EPOCH)

    suspend fun addTo(store: Store) {
        val start = LocalDate.now().minusDays(20)
        val morning = Checklist(name = "Morning", kind = ChecklistKind.ROUTINE, colour = "peach", position = 0,
            schedule = Schedule("FREQ=DAILY", start, LocalTime.of(7, 0)), state = unsaved)
        store.saveChecklist(morning)
        val getReady = Section(checklistId = morning.id, name = "Get ready", position = 0, state = unsaved)
        store.saveSection(getReady)
        for ((i, text) in listOf("Drink water", "Stretch", "Shower", "Pack a bag").withIndex()) {
            store.saveItem(Item(checklistId = morning.id, sectionId = getReady.id.takeIf { i > 1 }, text = text, position = i,
                note = if (i == 1) "Five minutes: calves, hips, shoulders." else "", isKey = i == 0, schedule = Schedule(start = start), state = unsaved))
        }
        val chores = Checklist(name = "Chores", kind = ChecklistKind.RECURRING, colour = "green", position = 1, state = unsaved)
        store.saveChecklist(chores)
        for ((text, rule) in listOf("Water the plants" to "FREQ=DAILY;INTERVAL=3", "Bins out" to "FREQ=WEEKLY;BYDAY=TU", "Clean the fridge" to "FREQ=MONTHLY;BYDAY=1SA",
            "Check the smoke alarm" to "FREQ=MONTHLY;BYMONTHDAY=28", "Change the water filter" to "FREQ=MONTHLY;INTERVAL=3;BYMONTHDAY=15", "Service the boiler" to "FREQ=YEARLY;BYMONTH=9;BYMONTHDAY=1")) {
            store.saveItem(Item(checklistId = chores.id, text = text, position = 0, schedule = Schedule(rule, start), state = unsaved))
        }
        store.saveItem(Item(checklistId = chores.id, text = "Change the toothbrush head", note = "Spares are in the bathroom drawer", position = 0, schedule = Schedule("FREQ=MONTHLY", start, anyDay = true), state = unsaved))
        val rooms = listOf("Kitchen" to listOf("Clear the worktops", "Wipe the hob", "Mop"), "Bathroom" to listOf("Scrub the bath", "Clean the mirror")).map { (name, steps) -> procedure(store, name, steps) }
        val stretching = procedure(store, "Stretching", listOf("Calves", "Hips", "Shoulders", "Wrists"), mapOf("Calves" to Hold(20, 2), "Hips" to Hold(20)))
        val rotation = Rotation(name = "Rooms", state = unsaved)
        store.saveRotation(rotation, rooms)
        store.saveItem(Item(checklistId = chores.id, text = "Clean a room", position = 0, schedule = Schedule("FREQ=DAILY", start), opensRotationId = rotation.id, state = unsaved))
        store.saveItem(Item(checklistId = chores.id, text = "Do the stretches", note = "Warm up first", position = 0, schedule = Schedule("FREQ=DAILY", start), opensProcedureId = stretching, state = unsaved))
        val big = Checklist(name = "Big list", kind = ChecklistKind.RECURRING, colour = "blue", position = 2, state = unsaved)
        store.saveChecklist(big)
        val sections = (1..20).map { Section(checklistId = big.id, name = "Part $it", position = it, state = unsaved) }
        store.lists.saveSections(sections)
        store.lists.saveItems((0 until 200).map {
            Item(checklistId = big.id, sectionId = sections[it / 10].id, text = "Test item ${it + 1}", position = it, isKey = it % 10 == 0,
                note = if (it % 5 == 0) "A note" else "", schedule = Schedule("FREQ=DAILY", start), state = unsaved)
        })
        store.bringUpToDate()
        pretend(store, start)
        store.bringUpToDate()
    }

    /** Made-up answers for the days before today, the same each time. "Shower" and "Drink water" have been slipping. */
    private suspend fun pretend(store: Store, start: LocalDate) {
        val names = store.lists.items().associate { it.id to it.text }
        val chance = java.util.Random(1)
        store.history.save(store.history.between(start, LocalDate.now().minusDays(1)).map { row ->
            val slips = names[row.itemId] in listOf("Shower", "Drink water") && row.dueDate >= LocalDate.now().minusDays(4)
            val outcome = if (slips) Outcome.NOT_DONE else when (chance.nextInt(20)) { in 0..14 -> Outcome.DONE; 15 -> Outcome.SKIPPED; else -> Outcome.NOT_DONE }
            row.copy(outcome = outcome, doneAt = if (outcome == Outcome.DONE) row.dueDate.atTime(7, 10 + chance.nextInt(40)) else null)
        })
    }

    private suspend fun procedure(store: Store, name: String, steps: List<String>, holds: Map<String, Hold> = emptyMap()): String {
        val list = Checklist(name = name, kind = ChecklistKind.PROCEDURE, colour = "mauve", position = 0, state = unsaved)
        store.saveChecklist(list)
        for (step in steps) store.saveItem(Item(checklistId = list.id, text = step, position = 0, hold = holds[step] ?: Hold(), state = unsaved))
        return list.id
    }
}
