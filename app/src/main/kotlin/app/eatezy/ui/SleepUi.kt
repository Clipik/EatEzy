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
import app.eatezy.data.MAX_BED_AHEAD_MINUTES
import app.eatezy.data.SleepState
import app.eatezy.data.averageClock
import app.eatezy.data.bedBefore
import app.eatezy.data.bedButtonShown
import app.eatezy.data.bedOnMorning
import app.eatezy.data.defaultLogDay
import app.eatezy.data.hm
import app.eatezy.data.isUpcoming
import app.eatezy.data.lastSleepDay
import app.eatezy.data.latestNotAfter
import app.eatezy.data.napDefaults
import app.eatezy.data.nearest
import app.eatezy.data.nightOf
import app.eatezy.data.openNap
import app.eatezy.data.sleepState
import app.eatezy.data.sleepToLog
import app.eatezy.data.startingNight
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
import java.time.temporal.ChronoUnit


private val HM = DateTimeFormatter.ofPattern("HH:mm")
private val DM = DateTimeFormatter.ofPattern("dd.MM")
private val DFULL = DateTimeFormatter.ofPattern("EEEE, d MMMM")

private fun now(): LocalDateTime = LocalDateTime.now().withSecond(0).withNano(0)

fun LocalTime.hhmm(): String = format(HM)

/** "today" / "yesterday" / "tomorrow" / a short date, for the day a sleep belongs to. */
private fun dayName(d: LocalDate): String = when (d) {
    LocalDate.now() -> t("today", "сегодня")
    LocalDate.now().minusDays(1) -> t("yesterday", "вчера")
    LocalDate.now().plusDays(1) -> t("tomorrow", "завтра")
    else -> d.format(DM)
}

/** A full, unambiguous date label for a sleep: "today, Mon 8 Dec". */
private fun dateLabel(d: LocalDate): String =
    t(d.format(DFULL), d.format(DFULL)) + " · " + dayName(d)

/**
 * A moment as clock time and day: "23:40 · yesterday" (or "23:40 · 20.12"). Never just the clock,
 * so a bedtime that landed on another day is visible at once.
 */
private fun LocalDateTime.atClock(): String = toLocalTime().hhmm() + " · " + dayName(toLocalDate())

/** The bedtime clock a night starts with when there is no usual one yet. */
private val DEFAULT_BED = LocalTime.of(23, 30)

/** The wake-up clock a night starts with when there is no usual one yet. */
private val DEFAULT_WAKE = LocalTime.of(7, 30)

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
private fun DayChooser(day: LocalDate, last: LocalDate = LocalDate.now(), onDay: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    Column(verticalArrangement = Arrangement.spacedBy(S.s6)) {
        Row(horizontalArrangement = Arrangement.spacedBy(S.s6), verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(Lucide.ChevronLeft, t("Earlier day", "День раньше"), size = S.s36, bg = C.surface2, tint = C.text) { onDay(day.minusDays(1)) }
            Text(dateLabel(day), style = T.bodyBold, modifier = Modifier.weight(1f))
            RoundIcon(Lucide.ChevronRight, t("Later day", "День позже"), size = S.s36, bg = C.surface2, tint = if (day.isBefore(last)) C.text else C.text3) {
                if (day.isBefore(last)) onDay(day.plusDays(1))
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
 * Both ends are absolute moments shown with their day ("23:40 · yesterday"): changing one never
 * moves the other--only an impossible pair is reported, under the fields.
 * The night belongs to the morning in the heading. Dismissing (cross, tap outside, Back)
 * postpones the question until tomorrow--it will not pop up again today just because the app was
 * reopened. [logged] are mornings that already have a finished night: saving on one replaces it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WakeDialog(
    prompt: SleepPrompt,
    usual: LocalTime?,
    onDismiss: () -> Unit,
    onSave: (wake: LocalDateTime, bed: LocalDateTime?, bedSource: String) -> Unit,
    logged: Set<LocalDate> = emptySet(),
) {
    var wake by remember { mutableStateOf(now()) }
    var wakeChoice by remember { mutableStateOf(0) }
    var bed by remember { mutableStateOf(prompt.bed) }
    var bedEdited by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<String?>(null) }
    val morning = wake.toLocalDate()
    val problem = sleepValidationError(SleepEntry(bed = bed, wake = wake, kind = "night"), now())
    val replaces = morning in logged
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = C.surface,
        title = { DialogTitle(t("Good morning", "Доброе утро"), onDismiss) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(S.s12)) {
                Column(verticalArrangement = Arrangement.spacedBy(S.s6)) {
                    Text(t("Night that ended that morning", "Ночь, закончившаяся утром"), style = T.small)
                    Text(dateLabel(morning), style = T.bodyBold)
                }
                TimeBox(
                    t("Woke up", "Проснулся"), wake.atClock(), null, { picking = "wake" },
                ) {
                    Spacer(Modifier.height(S.s6))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(S.s6), verticalArrangement = Arrangement.spacedBy(S.s6)) {
                        // "Now" is the moment of the tap, not of opening the dialog.
                        val cur = now()
                        Chip(t("Now", "Сейчас"), wakeChoice == 0, { wakeChoice = 0; wake = cur })
                        Chip(t("15 min ago", "−15 мин"), wakeChoice == 15, { wakeChoice = 15; wake = cur.minusMinutes(15) })
                        Chip(t("30 min ago", "−30 мин"), wakeChoice == 30, { wakeChoice = 30; wake = cur.minusMinutes(30) })
                        Chip(t("Other…", "Другое…"), wakeChoice == -1, { picking = "wake" })
                    }
                }
                TimeBox(
                    t("Went to bed", "Лёг спать"), bed?.atClock() ?: t("not set", "не указано"),
                    when {
                        bedEdited -> null
                        prompt.source == "button" || prompt.source == "notification" -> t("as you marked it", "как вы отметили")
                        prompt.source == "usual" && usual != null -> t("you usually go to bed around ${usual.hhmm()}", "обычно вы ложитесь около ${usual.hhmm()}")
                        else -> t("tap to set", "нажмите, чтобы указать")
                    },
                    { picking = "bed" },
                )
                val minutes = bed?.let { Duration.between(it, wake).toMinutes() }?.takeIf { it > 0 }
                if (minutes != null && problem == null) Text(t("Sleep ≈ ${minutes.hm()}", "Сон ≈ ${minutes.hm()}"), style = T.small)
                if (replaces) Text(
                    t("That night is already logged: saving replaces it.", "Эта ночь уже записана: сохранение заменит её."),
                    style = T.small.copy(color = C.accent),
                )
                if (problem != null) Text(validationMessage(problem), style = T.small.copy(color = C.accent))
            }
        },
        confirmButton = {
            TextButton(
                {
                    val src = if (bedEdited || bed == null) "manual" else prompt.source
                    onSave(wake, bed, src)
                },
                enabled = problem == null,
            ) { Text(t("Save", "Сохранить"), color = if (problem == null) C.accent else C.text3) }
        },
    )
    when (picking) {
        "wake" -> TimeDialog(t("Woke up", "Проснулся"), wake.toLocalTime(), { picking = null }) {
            // The latest time that has already come: "woke at 23:50" asked at 00:20 is yesterday's.
            wake = latestNotAfter(it, now())
            wakeChoice = -1; picking = null
        }
        "bed" -> TimeDialog(t("Went to bed", "Лёг спать"), bed?.toLocalTime() ?: usual ?: LocalTime.of(23, 0), { picking = null }) {
            bed = bedBefore(it, wake); bedEdited = true; picking = null
        }
    }
}

/**
 * "Going to sleep": now, in 15/30 minutes or another time. The bedtime may be a little ahead of
 * the clock--falling asleep takes a while and the button is pressed while still up. Saving again
 * while the night is open just moves it to the new time.
 * [editing] is a planned bedtime that is already logged: it can be moved or removed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BedDialog(
    onDismiss: () -> Unit,
    onSave: (LocalDateTime) -> Unit,
    editing: LocalDateTime? = null,
    onRemove: (() -> Unit)? = null,
) {
    var at by remember { mutableStateOf(editing ?: now()) }
    var choice by remember { mutableStateOf(if (editing == null) 0 else -1) }
    var picking by remember { mutableStateOf(false) }
    val night = SleepEntry(bed = at, wake = null, kind = "night")
    val problem = sleepValidationError(night, now())
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = C.surface,
        title = { DialogTitle(if (editing == null) t("Going to sleep", "Иду спать") else t("Bedtime", "Отбой"), onDismiss) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(S.s12)) {
                Text(
                    t("About when you go to bed. It may be a little later than now - that is fine, falling asleep takes a few minutes more.",
                        "Примерно, когда ложитесь. Можно указать время чуть позже — это нормально: засыпание займёт ещё 5–10 минут."),
                    style = T.small,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(S.s6), verticalArrangement = Arrangement.spacedBy(S.s6)) {
                    Chip(t("Now", "Сейчас"), choice == 0, { choice = 0; at = now() })
                    Chip(t("In 15 min", "Через 15 мин"), choice == 15, { choice = 15; at = now().plusMinutes(15) })
                    Chip(t("In 30 min", "Через 30 мин"), choice == 30, { choice = 30; at = now().plusMinutes(30) })
                    Chip(t("Other…", "Другое…"), choice == -1, { picking = true })
                }
                TimeBox(
                    t("Going to bed at", "Лягу в"), at.atClock(),
                    t("Night ending ${dayName(night.date)}", "Ночь, которая закончится ${dayName(night.date)}"),
                    { picking = true },
                )
                Text(t("In the morning the app will ask when you woke up.", "Утром приложение спросит время пробуждения."), style = T.small)
                if (problem != null) Text(validationMessage(problem), style = T.small.copy(color = C.accent))
                if (onRemove != null) Text(
                    t("Remove the bedtime", "Убрать отбой"), style = T.body.copy(color = C.accent),
                    modifier = Modifier.clickable(onClick = onRemove).padding(vertical = S.s6),
                )
            }
        },
        confirmButton = {
            TextButton({ onSave(at) }, enabled = problem == null) {
                Text(t("Save", "Записать"), color = if (problem == null) C.accent else C.text3)
            }
        },
    )
    if (picking) TimeDialog(t("Going to bed at", "Лягу в"), at.toLocalTime(), { picking = false }) {
        at = nearest(it, now()); choice = -1; picking = false
    }
}

/**
 * A sleep typed in by hand or edited: night or nap, the day it belongs to and both ends.
 * The day is the morning a night ended (a nap belongs to its own day), and both ends are absolute
 * moments shown with their day: changing the wake-up time never moves the bedtime to another day.
 * A new night takes the usual times (the wake-up only when it has already come); a nap starts at
 * the last 40 minutes when it is today. If the day already has a main night, saving replaces it--
 * the dialog says so.
 * [nightOn] is given when logging ("+ Log") rather than editing one entry: the dialog then shows the
 * night already logged for the chosen day, with its own times, and saving corrects that night. The
 * usual times are only offered for a day without one. A nap logged there is a new sleep, unless
 * [napGoing] is a nap started earlier and not finished yet: then logging finishes that one.
 * [tonight] is the morning of the night about to begin: its bedtime starts at the current time, not
 * at the usual one, and its wake-up is left open. An earlier bedtime can still be picked.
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
    nightOn: ((LocalDate) -> SleepEntry?)? = null,
    tonight: LocalDate? = null,
    napGoing: SleepEntry? = null,
) {
    val clock = now()
    val today = clock.toLocalDate()
    // The sleep that saving overwrites; null when saving adds a new one.
    var base by remember { mutableStateOf(entry) }
    val startDay = entry?.date ?: lastDay
    val bedClock = usual ?: DEFAULT_BED
    val wakeClock = usualWakeT ?: DEFAULT_WAKE
    // What a night that is not logged yet starts with.
    fun newBed(d: LocalDate): LocalDateTime = if (d == tonight) clock else bedOnMorning(d, bedClock)
    fun newWake(d: LocalDate): LocalDateTime? = if (d == tonight) null else d.atTime(wakeClock).takeIf { !it.isAfter(clock) }
    var nap by remember { mutableStateOf(entry != null && !entry.isMain) }
    var morning by remember { mutableStateOf(startDay) }
    // A wake-up-only night has no bedtime: it stays empty until the user sets one.
    var bedAt by remember {
        mutableStateOf<LocalDateTime?>(entry?.bed ?: (if (entry == null) newBed(startDay) else null))
    }
    var wakeAt by remember {
        mutableStateOf(if (entry != null) entry.wake else newWake(startDay))
    }
    var bedEdited by remember { mutableStateOf(false) }
    var wakeEdited by remember { mutableStateOf(false) }
    // Any time set by hand: it is kept when moving to a day that has no night yet.
    var edited by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val candidate = SleepEntry(
        id = base?.id ?: "",
        bed = bedAt,
        wake = wakeAt,
        source = if (bedEdited) "manual" else base?.source ?: "manual",
        kind = if (nap) "nap" else "night",
    )
    val problem = sleepValidationError(candidate, clock)
    val replaces = !nap && morning != base?.date && morning in logged

    // The night of day [d] when logging: the one already logged there, else a new one at the usual times.
    fun loadNight(d: LocalDate) {
        val there = nightOn?.invoke(d)
        base = there
        bedAt = if (there != null) there.bed else newBed(d)
        wakeAt = if (there != null) there.wake else newWake(d)
        bedEdited = false
        edited = false
    }

    fun loadNap(there: SleepEntry) {
        base = there
        morning = there.date
        bedAt = there.bed
        wakeAt = there.wake
        bedEdited = false
        wakeEdited = false
        edited = false
    }

    // Night <-> nap starts over with the times that fit the other kind.
    fun setKind(toNap: Boolean) {
        if (toNap == nap) return
        nap = toNap
        bedEdited = false
        wakeEdited = false
        edited = false
        if (toNap) {
            if (nightOn != null && napGoing != null) return loadNap(napGoing)
            // Logging a nap must not overwrite the night that was on screen.
            if (nightOn != null) base = null
            // The coming night belongs to tomorrow; a nap cannot.
            if (morning.isAfter(today)) morning = today
            val (b, w) = napDefaults(morning, clock)
            bedAt = b
            wakeAt = w
        } else if (nightOn != null) {
            if (morning == today && startDay.isAfter(today)) morning = startDay
            loadNight(morning)
        } else {
            bedAt = bedOnMorning(morning, bedClock)
            wakeAt = morning.atTime(wakeClock).takeIf { !it.isAfter(clock) }
        }
    }

    // When logging a night, another day shows that day's own night. Otherwise it moves both ends with
    // it; a wake-up that would land in the future is left open.
    fun setDay(d: LocalDate) {
        val delta = ChronoUnit.DAYS.between(morning, d)
        if (delta == 0L) return
        morning = d
        if (nightOn != null && !nap) {
            if (!edited || nightOn(d) != null) return loadNight(d)
            base = null
        }
        if (nightOn != null && nap && napGoing != null) {
            // Only its own day finishes the nap still going; on any other day the nap is a new one.
            if (d == napGoing.date) return loadNap(napGoing)
            base = null
        }
        bedAt = bedAt?.plusDays(delta)
        val shifted = wakeAt?.plusDays(delta)
        wakeAt = when {
            shifted != null && !shifted.isAfter(clock) -> shifted
            d.isBefore(today) -> if (nap) bedAt?.plusMinutes(40) else d.atTime(wakeClock)
            else -> null
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = C.surface,
        title = { DialogTitle(if (nightOn != null && base?.wake == null) t("Log sleep", "Записать сон") else t("Sleep", "Сон"), onDismiss) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(S.s12),
            ) {
                // Night or nap: the one question that decides what the day means.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(S.s6), verticalArrangement = Arrangement.spacedBy(S.s6)) {
                    Chip(t("Night", "Ночь"), !nap, { setKind(false) })
                    Chip(t("Nap", "Дневной сон"), nap, { setKind(true) })
                }
                Text(
                    if (nap) t("A nap on that day", "Дневной сон") else if (wakeAt == null) t("Night ending that morning", "Ночь, которая закончится утром")
                    else t("Night that ended that morning", "Ночь, закончившаяся утром"),
                    style = T.small,
                )
                DayChooser(morning, if (!nap && startDay.isAfter(today)) startDay else today) { setDay(it) }
                if (nightOn != null && base?.wake != null) Text(
                    t("Already logged: these are its times, change what is wrong.", "Уже записано: это сохранённое время, исправьте, что нужно."),
                    style = T.small.copy(color = C.accent),
                )
                TimeBox(
                    t("Went to bed", "Лёг спать"), bedAt?.atClock() ?: t("not set", "не указано"),
                    if (bedAt == null) t("tap to set", "нажмите, чтобы указать") else null, { picking = "bed" },
                )
                TimeBox(
                    t("Woke up", "Проснулся"),
                    wakeAt?.atClock() ?: t("not yet", "ещё нет"),
                    if (wakeAt == null) t("tap to set, or leave - saving without it keeps the sleep open", "нажмите, чтобы указать, или оставьте - без подъёма сон останется открытым") else null,
                    { picking = "wake" },
                ) {
                    if (wakeAt != null) Text(
                        t("Clear wake-up", "Убрать подъём"),
                        style = T.small.copy(color = C.accent),
                        modifier = Modifier.clickable { wakeAt = null; wakeEdited = true; edited = true }.padding(top = S.s6),
                    )
                }
                if (bedAt != null && wakeAt != null) Duration.between(bedAt, wakeAt).toMinutes().takeIf { it > 0 }?.let {
                    Text(t("Sleep ≈ ${it.hm()}", "Сон ≈ ${it.hm()}"), style = T.small)
                }
                if (replaces) Text(
                    t("That night is already logged: saving replaces it.", "Эта ночь уже записана: сохранение заменит её."),
                    style = T.small.copy(color = C.accent),
                )
                if (problem != null) Text(validationMessage(problem), style = T.small.copy(color = C.accent))
                if (onDelete != null && base != null) Text(
                    t("Delete", "Удалить"), style = T.body.copy(color = C.accent),
                    modifier = Modifier.clickable { confirmDelete = true }.padding(vertical = S.s6),
                )
            }
        },
        confirmButton = {
            TextButton(
                { if (problem == null) onSave(candidate.copy(id = base?.id ?: java.util.UUID.randomUUID().toString())) },
                enabled = problem == null,
            ) { Text(t("Save", "Сохранить"), color = if (problem == null) C.accent else C.text3) }
        },
    )
    when (picking) {
        "bed" -> TimeDialog(t("Went to bed", "Лёг спать"), bedAt?.toLocalTime() ?: bedClock, { picking = null }) {
            val at = if (nap) morning.atTime(it) else bedOnMorning(morning, it)
            bedAt = at
            // Lying down for a nap now or in a few minutes: the suggested wake-up no longer applies.
            if (nap && base == null && !wakeEdited && wakeAt?.isAfter(at) == false) wakeAt = null
            bedEdited = true; edited = true; picking = null
        }
        "wake" -> TimeDialog(t("Woke up", "Проснулся"), wakeAt?.toLocalTime() ?: if (nap) clock.toLocalTime() else wakeClock, { picking = null }) {
            val at = morning.atTime(it)
            // A nap still going past midnight ends on the next day.
            val next = at.plusDays(1)
            wakeAt = if (nap && bedAt?.isBefore(at) == false && !next.isAfter(clock)) next else at
            wakeEdited = true; edited = true; picking = null
        }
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
    "bed too far" -> t("Bedtime can be set at most ${MAX_BED_AHEAD_MINUTES / 60} hours ahead: pick a time closer to now.", "Отбой можно указать не дальше чем на ${MAX_BED_AHEAD_MINUTES / 60} ч вперёд: выберите время поближе.")
    "wake in the future" -> t("Wake-up has not come yet: pick another time or clear it.", "Подъём ещё не наступил: выберите другое время или уберите его.")
    "wake before bed" -> t("Wake-up is before bedtime: fix the times.", "Подъём раньше отбоя: исправьте время.")
    "too long" -> t("That is longer than a sleep can be: fix the times.", "Это дольше, чем бывает сон: исправьте время.")
    else -> key
}

/** Home screen row: the button / planned bedtime / asleep / morning question line for the main night. */
@Composable
fun SleepHomeRow(modifier: Modifier = Modifier) {
    val repo = LocalRepo.current
    val scope = rememberCoroutineScope()
    val open by repo.openSleep.collectAsState(initial = null)
    val nights by repo.sleep.collectAsState(initial = emptyList())
    var bedDialog by remember { mutableStateOf(false) }
    var editOpen by remember { mutableStateOf<SleepEntry?>(null) }
    var clock by remember { mutableStateOf(now()) }
    LaunchedEffect(Unit) { while (true) { clock = now(); kotlinx.coroutines.delay(60_000) } }
    val o = open
    val oBed = o?.bed
    val state = sleepState(nights, clock)
    val evening = bedButtonShown(nights, clock)
    if (o == null && state != SleepState.NEED_WAKE && !evening) return
    // A bedtime a little ahead ("in 15 minutes") is planned, not sleep yet: it can still be moved.
    val planned = o != null && oBed != null && isUpcoming(o, clock)
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(S.radiusSmall)).border(1.dp, C.line, RoundedCornerShape(S.radiusSmall))
            .clickable {
                when {
                    o != null && !planned -> scope.launch { repo.askWake() }
                    o != null -> { editOpen = o; bedDialog = true }
                    state == SleepState.NEED_WAKE -> scope.launch { repo.askWake() }
                    else -> { editOpen = null; bedDialog = true }
                }
            }
            .padding(horizontal = S.s12, vertical = S.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (o == null && state == SleepState.NEED_WAKE) Lucide.Sun else Lucide.Moon, null, tint = C.text2, modifier = Modifier.size(S.s18))
        Spacer(Modifier.width(S.s12))
        when {
            o != null && oBed != null && planned -> {
                val hm = oBed.toLocalTime().hhmm()
                Text(t("Bedtime at $hm", "Лягу спать в $hm"), style = T.body, modifier = Modifier.weight(1f))
                Text(t("Change", "Изменить"), style = T.bodyBold)
            }
            o != null && oBed != null -> {
                val hm = oBed.toLocalTime().hhmm()
                Text(t("Asleep since $hm", "Сплю с $hm"), style = T.body, modifier = Modifier.weight(1f))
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
    if (bedDialog) {
        val editing = editOpen
        BedDialog(
            onDismiss = { bedDialog = false; editOpen = null },
            onSave = { at -> bedDialog = false; editOpen = null; scope.launch { runCatching { repo.goToBed(at) } } },
            editing = editing?.bed,
            onRemove = editing?.let { p ->
                { bedDialog = false; editOpen = null; scope.launch { runCatching { repo.deleteSleep(p.id) } } }
            },
        )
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
        WakeDialog(
            p, usualBed(nights),
            onDismiss = { scope.launch { repo.dismissWake() } },
            onSave = { wake, bed, src -> scope.launch { runCatching { repo.wakeUp(wake, bed, src) } } },
            logged = nights.filter { it.isMain && it.wake != null }.map { it.date }.toSet(),
        )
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
    val finishedDays = nights.filter { it.isMain && it.wake != null }.map { it.date }.toSet()
    if (adding) {
        // The nap or night still going, or the night already logged for that day, with its own times: logging
        // again corrects it. The usual times are only a start for a night that is not logged yet.
        SleepEditDialog(
            sleepToLog(nights, clock), usual,
            onDismiss = { adding = false },
            onDelete = null,
            onSave = { e -> adding = false; scope.launch { runCatching { repo.saveSleep(e) } } },
            lastDay = defaultLogDay(nights, clock),
            usualWakeT = usualWake(nights),
            nightOn = { d -> nightOf(nights, d) },
            tonight = startingNight(nights, clock),
            napGoing = openNap(nights, clock),
        )
    }
    editing?.let { e ->
        androidx.compose.runtime.key(e.id) {
            SleepEditDialog(
                e, usual, { editing = null },
                { editing = null; scope.launch { runCatching { repo.deleteSleep(e.id) } } },
                onSave = { n -> editing = null; scope.launch { runCatching { repo.saveSleep(n) } } },
                logged = finishedDays,
            )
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
