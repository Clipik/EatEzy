package app.eatezy.data

import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Defaults for the wake-up dialog; [source] is the source of [bed] ("button"/"notification" when it
 * was actually logged, "usual" when it is the usual bedtime, "none" when there is none).
 */
data class SleepPrompt(val bed: LocalDateTime?, val source: String)

/** The state of the current main sleep, derived from the log: what the home screen should offer. */
enum class SleepState { AWAKE, ASLEEP, NEED_WAKE, FINISHED }

const val MAX_NIGHT_HOURS = 20L

/**
 * How far ahead of the clock a bedtime may be set ("in 15 minutes"): "Going to sleep" is pressed
 * while still up, so the bedtime can be a little later than now.
 */
const val MAX_BED_AHEAD_MINUTES = 4 * 60L

/** An open main night whose bedtime is still ahead: a planned bedtime, not sleep yet. */
fun isUpcoming(e: SleepEntry, now: LocalDateTime = LocalDateTime.now()): Boolean {
    if (e.wake != null || !e.isMain) return false
    val bed = e.bed ?: return false
    return bed.isAfter(now) && !bed.isAfter(now.plusMinutes(MAX_BED_AHEAD_MINUTES))
}

/**
 * A still-open bedtime belongs to the current night while it is younger than [MAX_NIGHT_HOURS]--
 * and a planned bedtime counts while it is no more than [MAX_BED_AHEAD_MINUTES] ahead.
 */
fun isFresh(e: SleepEntry, now: LocalDateTime = LocalDateTime.now()): Boolean {
    val bed = e.bed ?: return false
    if (bed.isAfter(now)) return isUpcoming(e, now)
    return Duration.between(bed, now).toHours() < MAX_NIGHT_HOURS
}

/** Newest sleeps first (by when they ended, or began while still going). */
private fun recent(nights: List<SleepEntry>) = nights.sortedByDescending { it.wake ?: it.bed }

/**
 * Main sleeps that teach the usual times: finished nights of plausible length. A bedtime filled
 * in from the usual one would pull the average towards itself, so [usualBed] additionally drops
 * those; a wake-up-only night (bedtime unknown) still teaches the usual wake-up.
 */
fun usualNights(nights: List<SleepEntry>) =
    nights.filter { it.isMain && it.minutes != null }

/**
 * Usual bedtime: average clock of the last 7 finished main nights whose bedtime was actually
 * logged (a bedtime filled in from the usual one must not teach itself). Null when there are none\--
 * a wake-up-only night has no bedtime to average.
 */
fun usualBed(nights: List<SleepEntry>): LocalTime? =
    averageClock(recent(usualNights(nights).filter { it.bed != null && it.source != "usual" }).take(7).map { it.bed!!.toLocalTime() })

/** Usual wake-up of the last 7 main nights (a wake-up without a bedtime still counts here). */
fun usualWake(nights: List<SleepEntry>): LocalTime? =
    averageClock(recent(nights.filter { it.isMain && it.wake != null }).take(7).map { it.wake!!.toLocalTime() })

/** Main sleeps with both ends: the count the reminders' times are based on. */
fun completeNights(nights: List<SleepEntry>) = nights.count { it.isMain && it.minutes != null }

/** The latest moment at [time] before [before] (a bedtime the night before a wake-up). */
fun bedBefore(time: LocalTime, before: LocalDateTime): LocalDateTime {
    val sameDay = before.toLocalDate().atTime(time)
    return if (sameDay.isBefore(before)) sameDay else sameDay.minusDays(1)
}

/** The moment at [time] closest to [now] (a time picked for "now-ish" events). */
fun nearest(time: LocalTime, now: LocalDateTime): LocalDateTime =
    listOf(-1L, 0L, 1L).map { now.toLocalDate().plusDays(it).atTime(time) }.minBy { Duration.between(it, now).abs() }

/**
 * The latest moment at clock [time] that is not after [now]: "woke up at 23:50" picked at 00:20
 * is yesterday's 23:50.
 */
fun latestNotAfter(time: LocalTime, now: LocalDateTime): LocalDateTime {
    val t = now.toLocalDate().atTime(time)
    return if (t.isAfter(now)) t.minusDays(1) else t
}

/**
 * The bedtime of the night ending on the morning of [morning] at clock [time]: before noon of
 * that morning, so 23:30 is the evening before and 00:30 is just after midnight. It depends on
 * the morning only--the wake-up time never moves the bedtime to another day.
 */
fun bedOnMorning(morning: LocalDate, time: LocalTime): LocalDateTime = bedBefore(time, morning.atTime(12, 0))

/**
 * Where a new nap on [day] starts: the last 40 minutes when it is today (a nap is logged right
 * after waking up), otherwise an afternoon slot of that day.
 */
fun napDefaults(day: LocalDate, now: LocalDateTime = LocalDateTime.now()): Pair<LocalDateTime, LocalDateTime> {
    if (day == now.toLocalDate()) {
        val wake = now.withSecond(0).withNano(0)
        return wake.minusMinutes(40) to wake
    }
    val bed = day.atTime(15, 0)
    return bed to bed.plusMinutes(40)
}

/**
 * The morning of the night that is about to begin, when logging now most likely means "going to
 * bed": "Going to sleep" is offered (see [bedButtonShown]) and it is no earlier than an hour before
 * the usual bedtime. Null otherwise: during the day, and in the morning when the wake-up is due.
 */
fun startingNight(nights: List<SleepEntry>, now: LocalDateTime = LocalDateTime.now()): LocalDate? {
    if (!bedButtonShown(nights, now)) return null
    val evening = now.hour >= 20
    if (!evening && sleepState(nights, now) == SleepState.NEED_WAKE) return null
    val morning = if (evening) now.toLocalDate().plusDays(1) else now.toLocalDate()
    val usual = usualBed(nights) ?: return morning
    return morning.takeIf { !now.isBefore(bedOnMorning(morning, usual).minusHours(1)) }
}

/**
 * The morning "Log sleep" starts on: that of the night about to begin at bedtime (see
 * [startingNight]), today's when its night is over or already logged (the morning question is due),
 * otherwise the last morning that has a finished night.
 */
fun defaultLogDay(nights: List<SleepEntry>, now: LocalDateTime = LocalDateTime.now()): LocalDate {
    startingNight(nights, now)?.let { return it }
    val today = now.toLocalDate()
    if (sleepState(nights, now) == SleepState.NEED_WAKE) return today
    return lastSleepDay(nights, now)
}

/**
 * The main night logged for the morning of [day], or null. The day is the morning the night ended,
 * so a bedtime after midnight and one the evening before are both found on the same day.
 */
fun nightOf(nights: List<SleepEntry>, day: LocalDate): SleepEntry? {
    val there = nights.filter { it.isMain && it.date == day }
    return there.firstOrNull { it.wake != null } ?: there.firstOrNull()
}

/**
 * The night "Log sleep" opens with: the one still going (logging finishes it), else the one already
 * logged for the day it starts on (logging again corrects it). Null when that night is new.
 */
fun nightToLog(nights: List<SleepEntry>, now: LocalDateTime = LocalDateTime.now()): SleepEntry? =
    nights.firstOrNull { it.isMain && it.wake == null && isFresh(it, now) } ?: nightOf(nights, defaultLogDay(nights, now))

/** The newest nap that was started but not finished yet, while it can still be finished as one. */
fun openNap(nights: List<SleepEntry>, now: LocalDateTime = LocalDateTime.now()): SleepEntry? =
    nights.filter { e ->
        !e.isMain && e.wake == null && e.bed != null &&
            Duration.between(e.bed, now).toMinutes() in -MAX_BED_AHEAD_MINUTES..MAX_NAP_MINUTES
    }.maxByOrNull { it.bed!! }

/**
 * What "Log sleep" opens with: a nap still going (logging finishes it), else [nightToLog]. At
 * bedtime, or when a later night is still going, a nap left open does not get in the way.
 */
fun sleepToLog(nights: List<SleepEntry>, now: LocalDateTime = LocalDateTime.now()): SleepEntry? {
    val night = nightToLog(nights, now)
    val nap = openNap(nights, now) ?: return night
    if (startingNight(nights, now) != null) return night
    val nightIsLater = night != null && night.wake == null && night.bed?.isAfter(nap.bed) == true
    return if (nightIsLater) night else nap
}

/** Evening reminder: 30 min before the usual bedtime once 3 nights are logged, else 22:30. */
fun eveningReminder(nights: List<SleepEntry>): LocalTime =
    usualBed(nights)?.takeIf { completeNights(nights) >= 3 }?.minusMinutes(30) ?: LocalTime.of(22, 30)

/** Morning reminder: 15 min after the usual wake-up once 3 nights are logged, else 08:15. */
fun morningReminder(nights: List<SleepEntry>): LocalTime =
    usualWake(nights)?.takeIf { completeNights(nights) >= 3 }?.plusMinutes(15) ?: LocalTime.of(8, 15)

/** The moment this morning's night starts to count as over: usual wake-up + 3 h (noon when unknown). */
fun dayStartsAt(nights: List<SleepEntry>): LocalTime = usualWake(nights)?.plusHours(3) ?: LocalTime.NOON

/**
 * The latest day whose main night is over. Before the day starts (see [dayStartsAt]) today's night
 * is still going\--even when the user has not gone to bed yet: it is not a missed night.
 */
fun lastSleepDay(nights: List<SleepEntry>, now: LocalDateTime = LocalDateTime.now()): LocalDate {
    val today = now.toLocalDate()
    if (nights.any { it.isMain && it.date == today && it.wake != null }) return today
    return if (now.toLocalTime() >= dayStartsAt(nights)) today else today.minusDays(1)
}

/**
 * One state for the whole app (home row, dialogs, prompts):
 *  - [SleepState.ASLEEP]: the main night is open (bedtime logged, no wake-up yet), including a
 *    planned bedtime a little ahead of the clock (see [isUpcoming]);
 *  - [SleepState.NEED_WAKE]: the night is over (usual wake-up passed) but its wake-up is not logged\--
 *    the morning question is due;
 *  - [SleepState.FINISHED]: today's main wake-up is logged;
 *  - [SleepState.AWAKE]: otherwise (the evening has not come yet, or the new day has not started).
 */
fun sleepState(nights: List<SleepEntry>, now: LocalDateTime = LocalDateTime.now()): SleepState {
    if (nights.any { it.isMain && it.bed != null && it.wake == null && isFresh(it, now) }) return SleepState.ASLEEP
    val today = now.toLocalDate()
    if (nights.any { it.isMain && it.date == today && it.wake != null }) return SleepState.FINISHED
    val dayStarts = dayStartsAt(nights)
    // After the usual wake-up the night that ends this morning is missing its wake-up\--
    // unless it is still before the day starts, when the user may simply still be asleep.
    if (now.toLocalTime() >= dayStarts) return SleepState.NEED_WAKE
    val usualWakeT = usualWake(nights)
    if (usualWakeT != null && !now.toLocalTime().isBefore(usualWakeT)) return SleepState.NEED_WAKE
    return SleepState.AWAKE
}

/**
 * Whether "Going to sleep" is offered: from 20:00, and through the night until the day starts
 * (the same boundary as [lastSleepDay]) unless today's wake-up is already logged. Going to bed at
 * 4 or 5 am is still going to bed.
 */
fun bedButtonShown(nights: List<SleepEntry>, now: LocalDateTime = LocalDateTime.now()): Boolean {
    if (nights.any { it.isMain && it.bed != null && it.wake == null && isFresh(it, now) }) return false
    if (now.hour >= 20) return true
    return lastSleepDay(nights, now) != now.toLocalDate()
}

/** Generous on purpose: after a short night a daytime sleep easily takes 4-6 hours. */
const val MAX_NAP_MINUTES = 12 * 60L

/**
 * Why a sleep cannot be saved, or null when it can. Checked in the repository (and mirrored by the
 * dialogs), so no caller can store a wake-up before its bedtime, a night of 30 hours, or a time
 * from the future. A nap may be at most [MAX_NAP_MINUTES]; a night at most [MAX_NIGHT_HOURS].
 * An open sleep, night or nap, may start up to [MAX_BED_AHEAD_MINUTES] ahead of the clock ("going to bed in
 * 15 minutes"); everything else must be in the past.
 */
fun sleepValidationError(e: SleepEntry, now: LocalDateTime = LocalDateTime.now()): String? {
    val bed = e.bed
    val wake = e.wake
    if (bed == null && wake == null) return "empty"
    if (bed != null && bed.isAfter(now)) {
        if (wake != null) return "bed in the future"
        if (bed.isAfter(now.plusMinutes(MAX_BED_AHEAD_MINUTES))) return "bed too far"
    }
    if (wake != null && wake.isAfter(now)) return "wake in the future"
    if (bed != null && wake != null) {
        val minutes = Duration.between(bed, wake).toMinutes()
        if (minutes <= 0) return "wake before bed"
        val limit = if (e.isMain) MAX_NIGHT_HOURS * 60 else MAX_NAP_MINUTES
        if (minutes > limit) return "too long"
    }
    return null
}

/**
 * Whether [bed]..[wake] is a main sleep (the one that ends the night), as opposed to a nap.
 * A finished sleep longer than 4 hours is a night wherever it happened; a short one is a night
 * only when it ends in the morning (or starts in the evening).
 */
fun isMainSleep(bed: LocalDateTime?, wake: LocalDateTime?): Boolean {
    if (wake != null) {
        if (bed != null && Duration.between(bed, wake).toHours() > 4) return true
        val hour = wake.toLocalTime().hour
        return hour >= 20 || hour < 12
    }
    val b = bed ?: return false
    return b.toLocalTime().hour >= 20 || b.toLocalTime().hour < 12
}
