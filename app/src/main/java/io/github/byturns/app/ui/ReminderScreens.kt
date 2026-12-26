package io.github.byturns.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.byturns.app.R
import io.github.byturns.app.data.Reminder
import io.github.byturns.app.data.isSet
import io.github.byturns.app.remind.Allowed
import java.time.LocalTime

/** "The day before at 19:00". @param hasTime whether the item has a time to be reminded before. */
fun Reminder.inWords(res: Resources, hasTime: Boolean): String {
    val minutes = minutesBefore
    return when {
        time != null -> res.getString(R.string.with_time, daysInWords(res, daysBefore ?: 0), clock(time))
        minutes == null -> res.getString(R.string.no_reminder)
        !hasTime -> res.getString(R.string.reminder_needs_time)
        else -> minutesInWords(res, minutes)
    }
}

@Composable
fun Reminder.inWords(hasTime: Boolean): String {
    // Read so that the words change with the phone's language.
    LocalConfiguration.current
    return inWords(LocalContext.current.resources, hasTime)
}

private fun daysInWords(res: Resources, days: Int) = when (days) {
    0 -> res.getString(R.string.remind_on_day)
    1 -> res.getString(R.string.remind_day_before)
    else -> res.getQuantityString(R.plurals.remind_days_before, days, days)
}

private fun minutesInWords(res: Resources, minutes: Int) = when {
    minutes == 0 -> res.getString(R.string.remind_at_time)
    minutes % 60 == 0 -> res.getQuantityString(R.plurals.remind_hours_before, minutes / 60, minutes / 60)
    else -> res.getQuantityString(R.plurals.remind_minutes_before, minutes, minutes)
}

/** The choices most reminders need. The rest are behind "Choose when". */
internal fun usualReminders(hasTime: Boolean) = listOf(Reminder()) +
    (if (hasTime) listOf(0, 30, 60).map { Reminder(minutesBefore = it) } else emptyList()) +
    Reminder(daysBefore = 0, time = LocalTime.of(8, 0)) + Reminder(daysBefore = 1, time = LocalTime.of(19, 0))

/** One row and one pop-up. Every item starts with no reminder, so a long routine doesn't remind for each of its items. */
@Composable
internal fun ReminderField(reminder: Reminder, hasTime: Boolean, onChange: (Reminder) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    ValueRow(R.string.reminder, reminder.inWords(hasTime)) { open = true }
    if (open) AlertDialog(
        { open = false },
        title = { Text(stringResource(R.string.reminder)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val usual = usualReminders(hasTime)
                for (choice in usual) RadioRow(choice.inWords(hasTime), choice == reminder) { onChange(choice); open = false }
                val own = reminder.takeUnless { it in usual }
                RadioRow(stringResource(R.string.choose_when), own != null, own?.inWords(hasTime)) { open = false; choosing = true }
            }
        },
        confirmButton = { TextButton({ open = false }) { Text(stringResource(R.string.cancel)) } },
    )
    if (choosing) ChooseWhen(reminder, hasTime, { choosing = false }, onChange)
}

private const val MOST_DAYS = 30
private const val MOST_MINUTES = 24 * 60

/** The day and the time together, or how long before the item's time. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChooseWhen(reminder: Reminder, hasTime: Boolean, onClose: () -> Unit, onChange: (Reminder) -> Unit) {
    var beforeTime by rememberSaveable { mutableStateOf(hasTime && reminder.minutesBefore != null) }
    var minutes by rememberSaveable { mutableStateOf((reminder.minutesBefore?.takeIf { it > 0 } ?: 15).toString()) }
    var days by rememberSaveable { mutableIntStateOf(reminder.daysBefore ?: 1) }
    val time = reminder.time ?: LocalTime.of(19, 0)
    val picker = rememberTimePickerState(time.hour, time.minute)
    val chosen = if (beforeTime) minutes.toIntOrNull()?.takeIf { it in 0..MOST_MINUTES }?.let { Reminder(minutesBefore = it) } else Reminder(daysBefore = days, time = LocalTime.of(picker.hour, picker.minute))
    val res = LocalContext.current.resources
    AlertDialog(
        onClose,
        title = { Text(stringResource(R.string.remind_me)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (hasTime) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                    for ((i, choice) in listOf(false to R.string.at_set_time, true to R.string.before_its_time).withIndex()) {
                        SegmentedButton(beforeTime == choice.first, { beforeTime = choice.first }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(stringResource(choice.second)) }
                    }
                }
                if (beforeTime) {
                    OutlinedTextField(
                        minutes, { minutes = it.filter(Char::isDigit).take(4) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.minutes_before)) },
                        supportingText = { Text(stringResource(R.string.up_to_a_day)) }, isError = chosen == null, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                } else {
                    PlusMinusRow(daysInWords(res, days), R.string.fewer_days, R.string.more_days, days, 0..MOST_DAYS) { days = it }
                    TimeInput(picker, Modifier.padding(top = 16.dp))
                }
            }
        },
        confirmButton = { TextButton({ chosen?.let(onChange); onClose() }, enabled = chosen != null) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Read again whenever the app comes back to the screen, as it may have changed in the phone's settings. */
@Composable
fun allowedNow(model: AppViewModel): Allowed {
    var allowed by remember { mutableStateOf(model.reminders.allowed()) }
    LifecycleResumeEffect(Unit) {
        val latest = model.reminders.allowed()
        // The alarm that is set already doesn't become exact by itself.
        if (latest != allowed) model.launch { model.reminders.refresh() }
        allowed = latest
        onPauseOrDispose { }
    }
    return allowed
}

/** What the phone allows, each with its own way to change it. */
@Composable
fun RemindersScreen(model: AppViewModel, nav: Navigator) = Scaffold(topBar = { BackBar(stringResource(R.string.reminders), nav::back) }) { padding ->
    val context = LocalContext.current
    val allowed = allowedNow(model)
    Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
        ValueRow(R.string.notifications, stringResource(if (allowed.notifications) R.string.notifications_on else R.string.notifications_off)) { context.openNotificationSettings() }
        if (Build.VERSION.SDK_INT >= 31) ValueRow(R.string.exact_time, stringResource(if (allowed.exact) R.string.exact_on else R.string.exact_off)) { context.open(context.exactSettings()) }
        ValueRow(R.string.battery_saver, stringResource(if (allowed.battery) R.string.battery_ok else R.string.battery_not_ok)) {
            if (allowed.battery) context.open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) else context.open(context.batteryQuestion())
        }
        ValueRow(R.string.still_late, stringResource(R.string.still_late_note)) { context.open(Intent(Intent.ACTION_VIEW, Uri.parse("https://dontkillmyapp.com"))) }
    }
}

/** The questions asked when the first reminder is set, one after another. Each is skipped if it is allowed already. */
enum class ReminderQuestion { NOTIFICATIONS, BATTERY, EXACT }

@Composable
fun ReminderQuestions(model: AppViewModel) {
    val asking = model.reminderQuestion.collectAsStateWithLifecycle().value ?: return
    val context = LocalContext.current
    fun next() {
        model.reminderQuestion.value = ReminderQuestion.entries.getOrNull(asking.ordinal + 1)
        if (model.reminderQuestion.value == null) model.launch { model.reminders.refresh() }
    }
    val askNotifications = rememberLauncherForActivityResult(RequestPermission()) { next() }
    // Waits for the answer, as an app the battery saver leaves alone may be exact as well, with no need to ask.
    val askPhone = rememberLauncherForActivityResult(StartActivityForResult()) { next() }
    fun ask(intent: Intent) { try { askPhone.launch(intent) } catch (_: ActivityNotFoundException) { next() } }
    var show by remember(asking) { mutableStateOf(false) }
    LaunchedEffect(asking) {
        val allowed = model.reminders.allowed()
        when (asking) {
            // Android itself stops asking after two refusals.
            ReminderQuestion.NOTIFICATIONS -> if (!allowed.notifications && Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) else next()
            ReminderQuestion.BATTERY -> if (!allowed.battery && model.reminders.firstTimeAsking("battery")) show = true else next()
            ReminderQuestion.EXACT -> if (!allowed.exact && model.reminders.firstTimeAsking("exact")) show = true else next()
        }
    }
    if (show) when (asking) {
        ReminderQuestion.BATTERY -> Question(R.string.battery_question, R.string.battery_question_note, { next() }) { show = false; ask(context.batteryQuestion()) }
        ReminderQuestion.EXACT -> if (Build.VERSION.SDK_INT >= 31) Question(R.string.exact_question, R.string.exact_question_note, { next() }) { show = false; ask(context.exactSettings()) }
        else -> {}
    }
}

@Composable
private fun Question(@StringRes title: Int, @StringRes note: Int, onClose: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onClose, title = { Text(stringResource(title)) }, text = { Text(stringResource(note)) },
    confirmButton = { TextButton(onYes) { Text(stringResource(R.string.next)) } },
    dismissButton = { TextButton(onClose) { Text(stringResource(R.string.not_now)) } },
)

private val Context.itself get() = Uri.fromParts("package", packageName, null)

private fun Context.openNotificationSettings() = open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))

@RequiresApi(31)
private fun Context.exactSettings() = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, itself)

/** Reminders on time are what this app is for, which is what Android allows this question for. */
@SuppressLint("BatteryLife")
private fun Context.batteryQuestion() = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, itself)

/** Some phones leave a settings page out, and some have no browser. */
private fun Context.open(intent: Intent) {
    try { startActivity(intent) } catch (_: ActivityNotFoundException) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, itself)) }
}

/** On Today, when a reminder is set but the phone doesn't let it show. */
@Composable
fun remindersBlocked(model: AppViewModel): Boolean {
    val anySet = model.items.collectAsStateWithLifecycle().value.orEmpty().any { it.reminder.isSet }
    return !allowedNow(model).notifications && anySet
}
