package io.github.byturns.app.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.byturns.app.R
import io.github.byturns.app.data.Hold
import io.github.byturns.app.data.Outcome
import io.github.byturns.app.data.isSet
import io.github.byturns.app.data.times
import io.github.byturns.app.focus.HoldPhase
import io.github.byturns.app.focus.HoldTimer
import kotlinx.coroutines.launch

/** What Focus goes through: the steps of a procedure, or what is due in a routine. */
val ChecklistState.focusRows get() = rows.filter { it.occurrence != null && it.occurrence.outcome != Outcome.PAUSED }

/** "60 seconds", or "2 × 60 seconds". Null with no length. */
@Composable
fun Hold.inWords(): String? {
    val length = pluralStringResource(R.plurals.hold_seconds, seconds ?: return null, seconds)
    return if (times > 1) stringResource(R.string.hold_times, times, length) else length
}

/**
 * One step at a time, for doing it with one hand or without looking. Looking at other steps marks nothing.
 *
 * @param occurrenceId for a procedure, what it was opened from. Null if from Lists.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusScreen(listId: String, occurrenceId: String?, model: AppViewModel, nav: Navigator) {
    val isProcedure = model.checklists.collectAsStateWithLifecycle().value?.find { it.id == listId }?.isProcedure ?: return
    val state = remember(listId) { if (isProcedure) model.procedure(listId, occurrenceId) else model.checklist(listId) }.collectAsStateWithLifecycle(null).value ?: return
    val settings = model.focusSettings.collectAsStateWithLifecycle().value ?: return
    // Fixed when it opens, so nothing moves while it is used.
    val ids = rememberSaveable { ArrayList(state.focusRows.map { it.item.id }) }
    val rows = ids.mapNotNull { id -> state.rows.find { it.item.id == id } }
    var closed by remember { mutableStateOf(false) }
    fun leave() { if (!closed) { closed = true; nav.back() } }
    if (rows.isEmpty()) return LaunchedEffect(Unit) { leave() }

    val clock = model.clock
    val timer = clock.timer.collectAsStateWithLifecycle().value
    var asking by rememberSaveable { mutableStateOf(false) }
    val pager = rememberPagerState(rows.indexOfFirst { it.isBlank }.coerceAtLeast(0)) { rows.size }
    val scope = rememberCoroutineScope()
    fun show(page: Int) { scope.launch { pager.animateScrollToPage(page) } }

    val activity = LocalActivity.current
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        if (rows.any { it.item.hold.isSet }) clock.prepare()
        onDispose {
            view.keepScreenOn = false
            if (activity?.isChangingConfigurations != true) clock.close()
        }
    }
    // The phone may stop an app that is out of sight, so the count would be wrong.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) clock.pause() }

    fun mark(outcome: Outcome) {
        // A second tap while the next step slides in would mark that one.
        if (closed || pager.isScrollInProgress) return
        val at = pager.currentPage
        val row = rows.getOrNull(at) ?: return
        val occurrence = row.occurrence
        if (occurrence != null && occurrence.outcome != outcome) {
            if (state.run != null) model.markSteps(state, listOf(row), outcome) else model.launch { model.store.mark(occurrence.id, outcome) }
        }
        if (timer?.itemId == row.item.id) clock.stop()
        val next = rows.indices.firstOrNull { it > at && rows[it].isBlank }
        when {
            next != null -> {
                show(next)
                // A timer still going on another step is not cut short.
                if (settings.startsNext && clock.timer.value?.isRunning != true && rows[next].item.hold.isSet) clock.start(rows[next].item, settings)
            }
            state.run != null && rows.any { it.isBlank && it !== row } -> asking = true
            else -> leave()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.checklist.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton({ leave() }) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.back_to_list)) } },
                actions = { UndoButtons(model) },
            )
        },
    ) { padding ->
        val at = pager.currentPage
        val step: @Composable ColumnScope.() -> Unit = {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                val share by animateFloatAsState(rows.count { it.isAnswered }.toFloat() / rows.size, tween(300), label = "progress")
                LinearProgressIndicator({ share }, Modifier.weight(1f), drawStopIndicator = {})
                Text(stringResource(R.string.progress, at + 1, rows.size), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // Always takes up its space, or the step would jump.
            Box(Modifier.fillMaxWidth().height(48.dp), Alignment.Center) {
                val there = rows.indexOfFirst { it.item.id == timer?.itemId }
                if (timer != null && there >= 0 && there != at) AssistChip({ show(there) }, { Text(timer.elsewhere(), maxLines = 1, overflow = TextOverflow.Ellipsis) })
            }
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), key = { rows[it].item.id }) { page ->
                Step(rows[page], timer?.takeIf { it.itemId == rows[page].item.id }, settings.ready, { nav.openItem(rows[page]) }) {
                    when {
                        timer?.itemId != rows[page].item.id || timer.phase == HoldPhase.END -> clock.start(rows[page].item, settings)
                        timer.isRunning -> clock.pause()
                        else -> clock.carryOn()
                    }
                }
            }
        }
        val buttons: @Composable ColumnScope.() -> Unit = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ show(at - 1) }, enabled = at > 0) { Icon(painterResource(R.drawable.ic_previous), stringResource(R.string.step_before)) }
                Text(
                    rows.getOrNull(at + 1)?.let { stringResource(R.string.turn_now, it.item.text) } ?: stringResource(R.string.last_step),
                    Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                )
                IconButton({ show(at + 1) }, enabled = at < rows.lastIndex) { Icon(painterResource(R.drawable.ic_next), stringResource(R.string.step_after)) }
            }
            Button({ mark(Outcome.DONE) }, Modifier.fillMaxWidth().padding(top = 8.dp).height(80.dp)) { Text(stringResource(R.string.done), style = MaterialTheme.typography.headlineSmall) }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 14.dp), Arrangement.spacedBy(10.dp)) {
                OutlinedButton({ mark(Outcome.SKIPPED) }, Modifier.weight(1f).height(56.dp)) { Text(stringResource(R.string.skip)) }
                OutlinedButton({ mark(Outcome.NOT_DONE) }, Modifier.weight(1f).height(56.dp)) { Text(stringResource(Outcome.NOT_DONE.label())) }
            }
        }
        BoxWithConstraints(Modifier.padding(padding).fillMaxSize().padding(horizontal = 18.dp)) {
            // Side by side on a phone on its side, or the buttons would leave no room for the step.
            if (maxHeight < 420.dp) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(18.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1.2f).fillMaxHeight(), content = step)
                Column(Modifier.weight(1f), content = buttons)
            } else Column(Modifier.fillMaxSize()) { step(); buttons() }
        }
    }
    val blank = rows.filter { it.isBlank }
    if (asking && blank.isNotEmpty()) AnswerDialog(blank, R.plurals.steps_left, listOf(Outcome.DONE, Outcome.NOT_DONE, Outcome.SKIPPED), { asking = false; leave() }) { outcome ->
        asking = false
        model.markSteps(state, blank, outcome)
        leave()
    }
}

@Composable
private fun Step(row: ItemRow, timer: HoldTimer?, ready: Int, onOpen: () -> Unit, onClock: () -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp), Arrangement.Center, Alignment.CenterHorizontally,
) {
    val outcome = row.occurrence?.outcome?.takeIf { it != Outcome.OPEN }
    Text(outcome?.let { stringResource(it.label()) }.orEmpty(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    Text(row.item.text, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
    val note = row.item.note.trim()
    if (note.isNotEmpty()) Text(note, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    row.stepsInWords()?.let {
        Text(it, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onOpen, Modifier.padding(top = 10.dp)) { Text(stringResource(R.string.open_steps)) }
    }
    if (row.item.hold.isSet) Clock(row.item.hold, timer, ready, onClock)
}

@Composable
private fun Clock(hold: Hold, timer: HoldTimer?, ready: Int, onTap: () -> Unit) {
    val length = hold.seconds ?: return
    val full = when (timer?.phase) {
        null -> 0f
        // Runs down, then fills up again as the step is held.
        HoldPhase.READY -> timer.seconds.toFloat() / ready.coerceAtLeast(1)
        HoldPhase.HOLD -> timer.seconds.toFloat() / length
        HoldPhase.END -> 1f
    }
    val share by animateFloatAsState(full, tween(300), label = "hold")
    val colours = MaterialTheme.colorScheme
    Box(Modifier.padding(vertical = 18.dp).size(216.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onTap), Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(8.dp)) {
            val line = Stroke(10.dp.toPx(), cap = StrokeCap.Round)
            val inset = line.width / 2
            val size = Size(size.width - line.width, size.height - line.width)
            drawArc(colours.surfaceContainerHighest, 0f, 360f, false, Offset(inset, inset), size, style = line)
            if (share > 0f) drawArc(colours.primary, -90f, 360 * share, false, Offset(inset, inset), size, style = line)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (timer?.phase == HoldPhase.END) "✓" else (timer?.seconds ?: length).toString(), style = MaterialTheme.typography.displayLarge)
            Text(timer.inWords(hold), style = MaterialTheme.typography.bodyLarge, color = colours.onSurfaceVariant)
        }
    }
}

@Composable
private fun HoldTimer?.inWords(hold: Hold): String {
    if (this == null) return stringResource(if (hold.times > 1) R.string.tap_to_start_times else R.string.tap_to_start, hold.times)
    if (phase == HoldPhase.END) return stringResource(R.string.tap_to_repeat)
    val now = stringResource(if (!isRunning) R.string.paused else if (phase == HoldPhase.HOLD) R.string.say_hold else if (round > 1) R.string.get_ready_again else R.string.get_ready)
    return if (hold.times > 1) stringResource(R.string.round_of, now, round, hold.times) else now
}

/** For the label shown while another step is on screen. */
@Composable
private fun HoldTimer.elsewhere(): String = when {
    phase == HoldPhase.END -> stringResource(R.string.timer_ended, name)
    !isRunning -> stringResource(R.string.timer_paused, name, seconds)
    phase == HoldPhase.READY -> stringResource(R.string.timer_ready, name, seconds)
    else -> stringResource(R.string.timer_holding, name, seconds)
}
