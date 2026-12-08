package app.eatezy.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import app.eatezy.data.SleepEntry
import app.eatezy.data.SleepPrompt
import app.eatezy.data.SleepState
import app.eatezy.data.averageClock
import app.eatezy.data.bedBefore
import app.eatezy.data.bedButtonShown
import app.eatezy.data.hm
import app.eatezy.data.isFresh
import app.eatezy.data.nearest
import app.eatezy.data.lastSleepDay
import app.eatezy.data.sleepState
import app.eatezy.data.sleepValidationError
import app.eatezy.data.usualBed
import app.eatezy.data.usualWake
import com.composables.icons.lucide.ChevronLeft
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Moon
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.Sun
import com.composables.icons.lucide.X
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

private val HM = DateTimeFormatter.ofPattern("HH:mm")
private val DM = DateTimeFormatter.ofPattern("dd.MM")
private val DFULL = DateTimeFormatter.ofPattern("EEEE, d MMMM")

private fun now(): LocalDateTime = LocalDateTime.now().withSecond(0).withNano(0)

fun LocalTime.hhmm(): String = format(HM)

/** "today" / "yesterday" / a short date, for the day a sleep belongs to. */
private fun dayName(d: LocalDate): String = when (d) {
    LocalDate.now() -> t("today", "сегодня")
    LocalDate.now().minusDays(1) -> t("yesterday", "вчера")
    else -> d.format(DM)
}

/** A full, unambiguous date label for a sleep: "today, Mon 8 Dec". */
private fun dateLabel(d: LocalDate): String =
    t(d.format(DFULL), d.format(DFULL)) + " · " + dayName(d)

/** Time picker in a dialog; 24 h. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(title: String, initial: LocalTime, onDismiss: () -> Unit, onPick: (LocalTime) -> Unit) {
    val state = rememberTimePickerState(initial.hour, initial.minute, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = C.surface,
        title = { Text(title, style = T.h2) },
        text = { TimePicker(state) },
        confirmButton = { TextButton({ onPick(LocalTime.of(state.hour, state.minute)) }) { Text("OK", color = C.accent) } },
        dismissButton = { TextButton(onDismiss) { Text(t("Cancel", "Отмена"), color = C.text) } },
    )
}

/** A tappable "label … 23:40 ›" line in a bordered box. */
@Composable
private fun TimeBox(label: String, value: String, hint: String?, onClick: () -> Unit, extra: @Composable () -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(S.radiusSmall)).border(1.dp, C.line, RoundedCornerShape(S.radiusSmall))
            .clickable(onClick = onClick).padding(S.s12),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = T.body, modifier = Modifier.weight(1f))
            Text(value, style = T.h2)
        }
        if (hint != null) Text(hint, style = T.small)
        extra()
    }
}

@Composable
private fun DialogTitle(text: String, onClose: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = T.h2, modifier = Modifier.weight(1f))
        RoundIcon(Lucide.X, t("Close", "Закрыть"), size = S.s36, bg = Color.Transparent, tint = C.text2, onClick = onClose)
    }
}

/** A day chooser: ‹ date › with Today/Yesterday shortcuts. The date is the day the sleep belongs to. */
@Composable
private fun DayChooser(day: LocalDate, onDay: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    Column(verticalArrangement = Arrangement.spacedBy(S.s6)) {
        Row(horizontalArrangement = Arrangement.spacedBy(S.s6), verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(Lucide.ChevronLeft, t("Earlier day", "День раньше"), size = S.s36, bg = C.surface2, tint = C.text) { onDay(day.minusDays(1)) }
            Text(dateLabel(day), style = T.bodyBold, modifier = Modifier.weight(1f))
            RoundIcon(Lucide.ChevronRight, t("Later day", "День позже"), size = S.s36, bg = C.surface2, tint = if (day.isBefore(today)) C.text else C.text3) {
                if (day.isBefore(today)) onDay(day.plusDays(1))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(S.s6)) {
            Chip(t("Today", "Сегодня"), day == today, { onDay(today) })
            Chip(t("Yesterday", "Вчера"), day == today.minusDays(1), { onDay(today.minusDays(1)) })
        }
    }
}

/**
 * "Good morning": when did you wake up, and when did you go to bed.
 * The day is shown explicitly: you are logging the night that ended on that morning.
 * Dismissing (cross, tap outside, Back) postpones the question until tomorrow\--it will not
 * pop up again today just because the app was reopened.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WakeDialog(prompt: SleepPrompt, usual: LocalTime?, onDismiss: () -> Unit, onSave: (wake: LocalDateTime, bed: LocalDateTime?, bedSource: String) -> Unit) {
    var wake by remember { mutableStateOf(now()) }
    var wakeChoice by remember { mutableStateOf(0) }
    var bed by remember { mutableStateOf(prompt.bed) }
    var bedEdited by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<String?>(null) }
    val morning = wake.toLocalDate()
    val error = when {
        bed != null && !bed!!.isBefore(wake) -> t("Bedtime is after waking up - tap it to fix.", "Отбой позже подъёма - нажмите, чтобы исправить.")
        else -> null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = C.surface,
        title = { DialogTitle(t("Good morning", "Доброе утро"), onDismiss) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(S.s12)) {
                Text(
                    t("Night that ended on ${dateLabel(morning)}", "Ночь, закончившаяся ${dateLabel(morning)}"),
                    style = T.small,
                )
                TimeBox(
                    t("Woke up", "Проснулся"), wake.toLocalTime().hhmm(), null, { picking = "wake" },
                ) {
                    Spacer(Modifier.height(S.s6))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(S.s6), verticalArrangement = Arrangement.spacedBy(S.s6)) {
                        // "Now" is the moment of the tap, not of opening the dialog.
                        Chip(t("Now", "Сейчас"), wakeChoice == 0, { wakeChoice = 0; wake = now() })
                        Chip(t("15 min ago", "−15 мин"), wakeChoice == 15, { wakeChoice = 15; wake = now().minusMinutes(15) })
                        Chip(t("30 min ago", "−30 мин"), wakeChoice == 30, { wakeChoice = 30; wake = now().minusMinutes(30) })
                        Chip(t("Other…", "Другое…"), wakeChoice == -1, { picking = "wake" })
                    }
                }
                TimeBox(
                    t("Went to bed", "Лёг спать"), bed?.toLocalTime()?.hhmm() ?: t("not set", "не указано"),
                    when {
                        bedEdited -> null
                        prompt.source == "button" || prompt.source == "notification" -> t("as you marked it", "как вы отметили")
                        prompt.source == "usual" && usual != null -> t("you usually go to bed around ${usual.hhmm()}", "обычно вы ложитесь около ${usual.hhmm()}")
                        else -> t("tap to set", "нажмите, чтобы указать")
                    },
                    { picking = "bed" },
                )
                val minutes = bed?.let { Duration.between(it, wake).toMinutes() }?.takeIf { it > 0 }
                if (minutes != null) Text(t("Sleep ≈ ${minutes.hm()}", "Сон ≈ ${minutes.hm()}"), style = T.small)
                if (error != null) Text(error, style = T.small.copy(color = C.accent))
            }
        },
        confirmButton = {
            TextButton(
                {
                    val src = if (bedEdited || bed == null) "manual" else prompt.source
                    onSave(wake, bed, src)
                },
                enabled = error == null,
            ) { Text(t("Save", "Сохранить"), color = if (error == null) C.accent else C.text3) }
        },
    )
    when (picking) {
        "wake" -> TimeDialog(t("Woke up", "Проснулся"), wake.toLocalTime(), { picking = null }) {
            // Today, or yesterday when the time is still ahead.
            val cur = now()
            wake = cur.toLocalDate().atTime(it).let { w -> if (w.isAfter(cur)) w.minusDays(1) else w }
            wakeChoice = -1; picking = null
        }
        "bed" -> TimeDialog(t("Went to bed", "Лёг спать"), bed?.toLocalTime() ?: usual ?: LocalTime.of(23, 0), { picking = null }) {
            if (bed == null || bed!!.toLocalDate() == wake.toLocalDate().minusDays(1) || bed!!.isBefore(wake))
                bed = bedBefore(it, wake)
            else bed = wake.toLocalDate().minusDays(1).atTime(it)
            bedEdited = true; picking = null
        }
    }
}

/** "Going to sleep": now, a bit later or another time. Falling asleep takes a while, it is approximate. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BedDialog(onDismiss: () -> Unit, onSave: (LocalDateTime) -> Unit) {
    var at by remember { mutableStateOf(now()) }
    var choice by remember { mutableStateOf(0) }
    var picking by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = C.surface,
        title = { DialogTitle(t("Going to sleep", "Иду спать"), onDismiss) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(S.s12)) {
                Text(t("About when you go to bed. Falling asleep takes a few minutes more, that is fine.", "Примерно, когда ложитесь. Засыпание займёт ещё 5–10 минут — это нормально."), style = T.small)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(S.s6), verticalArrangement = Arrangement.spacedBy(S.s6)) {
                    Chip(t("Now", "Сейчас"), choice == 0, { choice = 0; at = now() })
                    Chip(t("In 15 min", "Через 15 мин"), choice == 15, { choice = 15; at = now().plusMinutes(15) })
                    Chip(t("In 30 min", "Через 30 мин"), choice == 30, { choice = 30; at = now().plusMinutes(30) })
                    Chip(t("Other…", "Другое…"), choice == -1, { picking = true })
                }
                TimeBox(t("Going to bed at", "Лягу в"), at.toLocalTime().hhmm(), t("Night ending ${dateLabel(at.toLocalDate().let { d -> if (at.hour >= 12) d.plusDays(1) else d })}", "Ночь, закончившаяся ${dateLabel(at.toLocalDate().let { d -> if (at.hour >= 12) d.plusDays(1) else d })}"), { picking = true })
                Text(t("In the morning the app will ask when you woke up.", "Утром приложение спросит время пробуждения."), style = T.small)
            }
        },
        confirmButton = { TextButton({ onSave(at) }) { Text(t("Save", "Записать"), color = C.accent) } },
    )
    if (picking) TimeDialog(t("Going to bed at", "Лягу в"), at.toLocalTime(), { picking = false }) {
        at = nearest(it, now()); choice = -1; picking = false
    }
}

/**
 * A sleep typed in by hand or edited: the day it belongs to and both ends.
 * [kind] is preselected ("night"/"nap"); the day is an explicit date, not chips to tap through.
 * If the day already has a main night, saving replaces it\--the dialog says so.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SleepEditDialog(
    entry: SleepEntry?,
    usual: LocalTime?,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)?,
    onSave: (SleepEntry) -> Unit,
    lastDay: LocalDate = LocalDate.now(),
    usualWakeT: LocalTime? = null,
    logged: Set<LocalDate> = emptySet(),
) {
    val today = LocalDate.now()
    var nap by remember { mutableStateOf(entry != null && !entry.isMain) }
    var morning by remember { mutableStateOf(entry?.date ?: lastDay) }
    var wakeT by remember { mutableStateOf(entry?.wake?.toLocalTime() ?: usualWakeT ?: LocalTime.of(7, 30)) }
    var bedT by remember { mutableStateOf(entry?.bed?.toLocalTime() ?: usual ?: LocalTime.of(23, 30)) }
    var wakeSet by remember { mutableStateOf(entry?.wake != null) }
    var picking by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val wake = morning.atTime(wakeT)
    val hasWake = wakeSet && !wake.isAfter(now())
    val bed = if (nap) morning.atTime(bedT) else bedBefore(bedT, if (hasWake) wake else morning.atTime(12, 0))
    val candidate = SleepEntry(
        id = entry?.id ?: "",
        bed = bed,
        wake = if (hasWake) wake else null,
        source = "manual",
        kind = if (nap) "nap" else "night",
    )
    val validation = sleepValidationError(candidate, now())
    val futureWake = wakeSet && wake.isAfter(now())
    val replaces = !nap && morning != entry?.date && morning in logged
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = C.surface,
        title = { DialogTitle(if (entry == null) t("Log sleep", "Записать сон") else t("Sleep", "Сон"), onDismiss) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(S.s12),
            ) {
                // Night or nap: the one question that decides what the day means.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(S.s6), verticalArrangement = Arrangement.spacedBy(S.s6)) {
                    Chip(t("Night", "Ночь"), !nap, { nap = false })
                    Chip(t("Nap", "Дневной сон"), nap, { nap = true })
                }
                Text(
                    if (nap) t("A nap on ${dateLabel(morning)}", "Дневной сон ${dateLabel(morning)}")
                    else t("Night ending on the morning of ${dateLabel(morning)}", "Ночь, закончившаяся утром ${dateLabel(morning)}"),
                    style = T.small,
                )
                DayChooser(morning) { morning = it }
                TimeBox(t("Went to bed", "Лёг спать"), bedT.hhmm() + "  " + bed.format(DM), null, { picking = "bed" })
                TimeBox(
                    t("Woke up", "Проснулся"),
                    if (hasWake) wakeT.hhmm() else t("not yet", "ещё нет"),
                    when {
                        !wakeSet -> t("tap to set, or leave - saving without it keeps the sleep open", "нажмите, чтобы указать, или оставьте - без подъёма сон останется открытым")
                        futureWake -> t("still ahead - pick another time, or clear it", "ещё не наступил - выберите другое время или уберите")
                        else -> null
                    },
                    { picking = "wake" },
                ) {
                    if (wakeSet) Text(
                        t("Clear wake-up", "Убрать подъём"),
                        style = T.small.copy(color = C.accent),
                        modifier = Modifier.clickable { wakeSet = false }.padding(top = S.s6),
                    )
                }
                if (hasWake) Duration.between(bed, wake).toMinutes().takeIf { it > 0 }?.let {
                    Text(t("Sleep ≈ ${it.hm()}", "Сон ≈ ${it.hm()}"), style = T.small)
                }
                if (replaces) Text(
                    t("A night ending on ${dateLabel(morning)} is already logged: saving replaces it.", "Ночь на ${dateLabel(morning)} уже записана: сохранение заменит её."),
                    style = T.small.copy(color = C.accent),
                )
                if (validation != null) Text(
                    validationMessage(validation),
                    style = T.small.copy(color = C.accent),
                )
                if (onDelete != null && entry != null) Text(
                    t("Delete", "Удалить"), style = T.body.copy(color = C.accent),
                    modifier = Modifier.clickable { confirmDelete = true }.padding(vertical = S.s6),
                )
            }
        },
        confirmButton = {
            TextButton(
                { if (validation == null) onSave(candidate.copy(id = entry?.id ?: java.util.UUID.randomUUID().toString())) },
                enabled = validation == null,
            ) { Text(t("Save", "Сохранить"), color = if (validation == null) C.accent else C.text3) }
        },
    )
    when (picking) {
        "bed" -> TimeDialog(t("Went to bed", "Лёг спать"), bedT, { picking = null }) { bedT = it; picking = null }
        "wake" -> TimeDialog(t("Woke up", "Проснулся"), wakeT, { picking = null }) { wakeT = it; wakeSet = true; picking = null }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        containerColor = C.surface,
        title = { Text(t("Delete this sleep?", "Удалить этот сон?"), style = T.h2) },
        text = { Text(t("It will be gone for good.", "Он будет удалён безвозвратно."), style = T.body) },
        confirmButton = {
            TextButton({ confirmDelete = false; onDelete?.invoke() }) { Text(t("Delete", "Удалить"), color = C.accent) }
        },
        dismissButton = { TextButton({ confirmDelete = false }) { Text(t("Cancel", "Отмена"), color = C.text) } },
    )
}

private fun validationMessage(key: String): String = when (key) {
    "empty" -> t("Set at least a bedtime or a wake-up.", "Укажите хотя бы отбой или подъём.")
    "bed in the future" -> t("Bedtime has not come yet: pick another time.", "Отбой ещё не наступил: выберите другое время.")
    "wake in the future" -> t("Wake-up has not come yet: pick another time or clear it.", "Подъём ещё не наступил: выберите другое время или уберите его.")
    "wake before bed" -> t("Wake-up is before bedtime: fix the times.", "Подъём раньше отбоя: исправьте время.")
    "too long" -> t("That is longer than a sleep can be: fix the times.", "Это дольше, чем бывает сон: исправьте время.")
    else -> key
}

/** Home screen row: the button/asleep/question line for the main night. */
@Composable
fun SleepHomeRow(modifier: Modifier = Modifier) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val open by repo.openSleep.collectAsState(initial = null)
    val nights by repo.sleep.collectAsState(initial = emptyList())
    var bedDialog by remember { mutableStateOf(false) }
    var clock by remember { mutableStateOf(now()) }
    LaunchedEffect(Unit) { while (true) { clock = now(); kotlinx.coroutines.delay(60_000) } }
    val o = open
    val state = sleepState(nights, clock)
    val evening = bedButtonShown(nights, clock)
    if (o == null && state != SleepState.NEED_WAKE && !evening) return
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(S.radiusSmall)).border(1.dp, C.line, RoundedCornerShape(S.radiusSmall))
            .clickable {
                if (o != null || state == SleepState.NEED_WAKE) scope.launch { repo.askWake() } else bedDialog = true
            }
            .padding(horizontal = S.s12, vertical = S.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (state == SleepState.NEED_WAKE) Lucide.Sun else Lucide.Moon, null, tint = C.text2, modifier = Modifier.size(S.s18))
        Spacer(Modifier.width(S.s12))
        when {
            o != null -> {
                Text(t("Asleep since ${o.bed!!.toLocalTime().hhmm()}", "Сплю с ${o.bed!!.toLocalTime().hhmm()}"), style = T.body, modifier = Modifier.weight(1f))
                Text(t("I woke up", "Я проснулся"), style = T.bodyBold)
            }
            state == SleepState.NEED_WAKE -> {
                Text(t("When did you wake up?", "Во сколько проснулись?"), style = T.body, modifier = Modifier.weight(1f))
                Text(t("Log", "Записать"), style = T.bodyBold)
            }
            else -> {
                Text(t("Going to sleep", "Иду спать"), style = T.body, modifier = Modifier.weight(1f))
                nights.firstOrNull { it.isMain && it.bed != null }?.bed?.let { last ->
                    val day = if (last.toLocalDate() == LocalDate.now().minusDays(1)) t("yesterday", "вчера") else last.format(DM)
                    Text("$day ${last.toLocalTime().hhmm()}", style = T.small)
                }
            }
        }
    }
    if (bedDialog) BedDialog({ bedDialog = false }) { at ->
        bedDialog = false
        scope.launch { repo.goToBed(at) }
    }
}

/** The wake-up dialog when the repository asks for it (after a night away, the morning notification). */
@Composable
fun WakePromptHost() {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val prompt by repo.wakePrompt.collectAsState()
    val nights by repo.sleep.collectAsState(initial = emptyList())
    val p = prompt ?: return
    androidx.compose.runtime.key(p.bed, p.source) {
        WakeDialog(p, usualBed(nights), onDismiss = { scope.launch { repo.dismissWake() } }) { wake, bed, src ->
            scope.launch { repo.wakeUp(wake, bed, src) }
        }
    }
}

/**
 * Progress screen: averages, a bar per night, and the history.
 * Tapping a bar selects that day: its sleeps are listed under the chart, and tapping one
 * opens it for editing. A nap is stacked on its day (lighter) and counts into the day's total.
 */
@Composable
fun SleepPanel(days: Int) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val nights by repo.sleep.collectAsState(initial = emptyList())
    var editing by remember { mutableStateOf<SleepEntry?>(null) }
    var adding by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<LocalDate?>(null) }
    var clock by remember { mutableStateOf(now()) }
    LaunchedEffect(Unit) { while (true) { clock = now(); kotlinx.coroutines.delay(60_000) } }
    // Tonight is not a gap until it is over: the chart ends at the last finished night.
    val today = lastSleepDay(nights, clock)
    val from = today.minusDays(days - 1L)
    val inRange = nights.filter { !it.date.isBefore(from) && !it.date.isAfter(today) }
    val shownNights = inRange.filter { it.isMain }
    val shownNaps = inRange.filter { !it.isMain }
    val done = shownNights.filter { it.minutes != null }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t("Sleep", "Сон"), style = T.h2, modifier = Modifier.weight(1f))
            GhostButton(t("Log", "Записать"), icon = Lucide.Plus) { adding = true }
        }
        Spacer(Modifier.height(S.s12))
        val avg = done.mapNotNull { it.minutes }.takeIf { it.isNotEmpty() }?.average()?.toLong()
        val bedAvg = averageClock(done.mapNotNull { it.bed?.toLocalTime() })
        val wakeAvg = averageClock(done.mapNotNull { it.wake?.toLocalTime() })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            SleepStat(avg?.hm() ?: "—", t("Average", "В среднем"))
            SleepStat(bedAvg?.hhmm() ?: "—", t("Bedtime", "Отбой"))
            SleepStat(wakeAvg?.hhmm() ?: "—", t("Wake-up", "Подъём"))
        }
        Spacer(Modifier.height(S.s12))
        val dayList = (0 until days).map { from.plusDays(it.toLong()) }
        val nightByDay = done.groupBy { it.date }.mapValues { (_, l) -> l.sumOf { it.minutes!! } / 60.0 }
        val napByDay = shownNaps.filter { it.minutes != null }.groupBy { it.date }
            .mapValues { (_, l) -> l.sumOf { it.minutes!! } / 60.0 }
        SleepChart(
            dayList,
            nightByDay,
            napByDay,
            selected,
            onSelect = { selected = it },
        )
        if (done.isEmpty() && shownNaps.isEmpty()) {
            Text(t("No nights logged in this period", "За этот период сон не записан"), style = T.small)
        }
        // The selected day: its sleeps, tappable to edit.
        val sel = selected
        if (sel != null && !sel.isBefore(from) && !sel.isAfter(today)) {
            Spacer(Modifier.height(S.s12))
            Text(dateLabel(sel), style = T.bodyBold)
            val daySleeps = nights.filter { it.date == sel }.sortedBy { it.bed ?: it.wake }
            if (daySleeps.isEmpty()) {
                Text(
                    t("Nothing logged. Tap Log to add a night or a nap.", "Ничего не записано. Нажмите «Записать», чтобы добавить ночь или дневной сон."),
                    style = T.small,
                )
            } else for (s in daySleeps) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(S.radiusSmall))
                        .clickable { editing = s }.padding(vertical = S.s6, horizontal = S.s6),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (s.isMain) Lucide.Moon else Lucide.Sun, null, tint = C.text2, modifier = Modifier.size(S.s18))
                    Spacer(Modifier.width(S.s12))
                    Text(
                        (if (s.isMain) t("Night", "Ночь") else t("Nap", "Дневной сон")) + " · " +
                            (s.bed?.toLocalTime()?.hhmm() ?: "?") + " → " +
                            (s.wake?.toLocalTime()?.hhmm() ?: "…") +
                            if (s.source == "usual") " ≈" else "",
                        style = T.body, modifier = Modifier.weight(1f),
                    )
                    Text(s.minutes?.hm() ?: "—", style = T.body.copy(color = C.text2))
                }
            }
        }
        if (nights.isNotEmpty()) Text(
            if (history) t("Hide history", "Скрыть историю") else t("History · ${nights.size}", "История · ${nights.size}"),
            style = T.small.copy(color = C.text),
            modifier = Modifier.clickable { history = !history }.padding(top = S.s12),
        )
        if (history) for (n in nights) {
            Row(
                Modifier.fillMaxWidth().clickable { editing = n }.padding(vertical = S.s6),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (n.isMain) Lucide.Moon else Lucide.Sun, null, tint = C.text3, modifier = Modifier.size(S.s18))
                Spacer(Modifier.width(S.s12))
                Text(
                    n.date.format(DM) + " · " + (n.bed?.toLocalTime()?.hhmm() ?: "?") + " → " + (n.wake?.toLocalTime()?.hhmm() ?: "…") +
                        if (n.source == "usual") " ≈" else "",
                    style = T.body, modifier = Modifier.weight(1f),
                )
                Text(n.minutes?.hm() ?: "—", style = T.body.copy(color = C.text2))
            }
        }
    }
    val usual = usualBed(nights)
    if (adding) SleepEditDialog(null, usual, { adding = false }, null, { e -> adding = false; scope.launch { repo.saveSleep(e) } }, today, usualWake(nights), nights.filter { it.isMain }.map { it.date }.toSet())
    editing?.let { e ->
        androidx.compose.runtime.key(e.id) {
            SleepEditDialog(e, usual, { editing = null }, { editing = null; scope.launch { repo.deleteSleep(e.id) } }, onSave = { n ->
                editing = null; scope.launch { repo.saveSleep(n) }
            }, logged = nights.filter { it.isMain }.map { it.date }.toSet())
        }
    }
}

/**
 * Bars of sleep per day: the night full height, naps stacked lighter on top. Tapping a day
 * selects it (highlighted); the 8 h target is a dashed line.
 */
@Composable
private fun SleepChart(
    days: List<LocalDate>,
    nightHours: Map<LocalDate, Double>,
    napHours: Map<LocalDate, Double>,
    selected: LocalDate?,
    onSelect: (LocalDate?) -> Unit,
) {
    val max = maxOf((nightHours.values + napHours.values).maxOrNull() ?: 0.0, 8.0) * 1.1
    Box(Modifier.fillMaxWidth()) {
        Canvas(
            Modifier.fillMaxWidth().height(156.dp).pointerInput(days) {
                detectTapGestures { offset ->
                    val n = days.size
                    if (n == 0) return@detectTapGestures
                    val gap = if (n > 31) 1.dp.toPx() else 4.dp.toPx()
                    val w = (size.width - gap * (n - 1)) / n
                    val idx = (offset.x / (w + gap)).toInt().coerceIn(0, n - 1)
                    val day = days[idx]
                    onSelect(if (day == selected) null else day)
                }
            }
        ) {
            val n = days.size
            val gap = if (n > 31) 1.dp.toPx() else 4.dp.toPx()
            val w = (size.width - gap * (n - 1)) / n
            days.forEachIndexed { i, d ->
                val night = nightHours[d] ?: 0.0
                val nap = napHours[d] ?: 0.0
                val x = i * (w + gap)
                val isSel = d == selected
                fun bar(v: Double, color: Color, fromBottom: Double) {
                    if (v <= 0) return
                    val h = (v / max * size.height).toFloat()
                    val top = size.height - ((fromBottom + v) / max * size.height).toFloat()
                    drawRoundRect(
                        color,
                        topLeft = Offset(x, top),
                        size = Size(w, maxOf(h, 3.dp.toPx())),
                        cornerRadius = CornerRadius(minOf(w / 2, 4.dp.toPx())),
                    )
                    if (isSel) drawRoundRect(
                        C.text,
                        topLeft = Offset(x, top),
                        size = Size(w, maxOf(h, 3.dp.toPx())),
                        cornerRadius = CornerRadius(minOf(w / 2, 4.dp.toPx())),
                        style = Stroke(1.dp.toPx()),
                    )
                }
                if (night == 0.0 && nap == 0.0) {
                    drawRoundRect(
                        C.surface2,
                        topLeft = Offset(x, size.height - 3.dp.toPx()),
                        size = Size(w, 3.dp.toPx()),
                        cornerRadius = CornerRadius(minOf(w / 2, 4.dp.toPx())),
                    )
                } else {
                    bar(night, if (isSel) C.text else C.text.copy(alpha = 0.45f), 0.0)
                    bar(nap, C.text2.copy(alpha = 0.6f), night)
                }
            }
            val y = (size.height - 8.0 / max * size.height).toFloat()
            drawLine(C.text2, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 12f)))
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = S.s6)) {
        val fmt = DateTimeFormatter.ofPattern("d.MM")
        val labels = if (days.size <= 7) days else listOf(days.first(), days[days.size / 2], days.last())
        labels.forEachIndexed { i, d ->
            Text(
                if (days.size <= 7) dayShort(d) else d.format(fmt), style = T.small.copy(color = C.text3),
                modifier = Modifier.weight(1f),
                textAlign = when {
                    days.size <= 7 -> androidx.compose.ui.text.style.TextAlign.Center
                    i == 0 -> androidx.compose.ui.text.style.TextAlign.Start
                    i == labels.lastIndex -> androidx.compose.ui.text.style.TextAlign.End
                    else -> androidx.compose.ui.text.style.TextAlign.Center
                },
            )
        }
    }
}

@Composable
private fun SleepStat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = T.h2)
        Text(label, style = T.small)
    }
}
