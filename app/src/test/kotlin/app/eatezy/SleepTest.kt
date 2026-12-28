package app.eatezy

import app.eatezy.data.SleepEntry
import app.eatezy.data.SleepState
import app.eatezy.data.averageClock
import app.eatezy.data.bedBefore
import app.eatezy.data.eveningReminder
import app.eatezy.data.exportDiary
import app.eatezy.data.importDiary
import app.eatezy.data.isMainSleep
import app.eatezy.data.morningReminder
import app.eatezy.data.nearest
import app.eatezy.data.sleepState
import app.eatezy.data.sleepValidationError
import app.eatezy.data.Targets
import app.eatezy.data.usualBed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class SleepTest {
    private fun night(day: Int, bed: String, wake: String): SleepEntry {
        val w = LocalDate.of(2026, 11, day).atTime(LocalTime.parse(wake))
        return SleepEntry(bed = bedBefore(LocalTime.parse(bed), w), wake = w)
    }

    @Test fun averagesAroundMidnight() {
        assertEquals(LocalTime.of(0, 0), averageClock(listOf(LocalTime.of(23, 30), LocalTime.of(0, 30))))
        assertEquals(LocalTime.of(7, 30), averageClock(listOf(LocalTime.of(7, 0), LocalTime.of(8, 0))))
        // Wake-ups around noon: 11:05, 12:06 and 10:30 ×4 used to average to 06:51.
        val wakes = listOf("11:05", "12:06", "10:30", "10:30", "10:30", "10:30").map(LocalTime::parse)
        assertEquals(LocalTime.of(10, 52), averageClock(wakes))
        assertTrue(app.eatezy.data.clockSpread(wakes) < 40)
        assertEquals(30L, app.eatezy.data.clockSpread(listOf(LocalTime.of(23, 30), LocalTime.of(0, 30))))
    }

    @Test fun reportHasWorkouts() {
        val ex = app.eatezy.data.Exercise(id = "bench", name = "Жим лёжа")
        val start = LocalDateTime.of(2026, 11, 27, 18, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val w = app.eatezy.data.Workout(id = "w1", date = LocalDate.of(2026, 11, 27), title = "Фулбади А", start = start, end = start + 75 * 60_000)
        val sets = listOf(80.0 to 7.0, 80.0 to 6.0, 60.0 to 12.0).mapIndexed { i, (kg, r) ->
            app.eatezy.data.GymSet(workoutId = "w1", exerciseId = "bench", idx = i, kg = kg, reps = r)
        }
        val r = app.eatezy.data.aiReport(
            LocalDate.of(2026, 11, 26), LocalDate.of(2026, 11, 27), emptyList(), emptyList(), emptyMap(),
            app.eatezy.data.Prefs(), ru = true, now = LocalDateTime.of(2026, 11, 27, 20, 0),
            gym = app.eatezy.data.GymData(exercises = listOf(ex), workouts = listOf(w), sets = sets),
        )
        assertTrue(r, r.contains("Тренировки: 1 (2026-11-27 Фулбади А)"))
        assertTrue(r, r.contains("- Тренировка: Фулбади А, 18:00–19:15 (1 ч 15 мин), подходов 3"))
        assertTrue(r, r.contains("  - Жим лёжа: 80 × 7·6; 60 × 12"))
    }

    @Test fun reportOptionsLeaveOutParts() {
        val n = night(27, "23:40", "07:55")
        val w = app.eatezy.data.Workout(id = "w1", date = LocalDate.of(2026, 11, 27), title = "Фулбади А")
        val food = app.eatezy.data.FoodEntry(
            date = LocalDate.of(2026, 11, 27), time = LocalTime.of(12, 0), meal = app.eatezy.data.Meal.LUNCH,
            name = "Скумбрия", grams = 155.0, kcal = 237.0, protein = 23.7, carbs = 7.3, fat = 12.8,
            nutrients = mapOf("fiber_g" to 0.9),
        )
        fun report(o: app.eatezy.data.ReportOptions) = app.eatezy.data.aiReport(
            LocalDate.of(2026, 11, 25), LocalDate.of(2026, 11, 27), listOf(food), emptyList(), emptyMap(),
            app.eatezy.data.Prefs(), ru = true, now = LocalDateTime.of(2026, 11, 27, 20, 0), sleep = listOf(n),
            gym = app.eatezy.data.GymData(workouts = listOf(w)), options = o,
        )
        val all = report(app.eatezy.data.ReportOptions())
        assertTrue(all, all.contains("Сон: отбой") && all.contains("Тренировка: Фулбади А") && all.contains("    нутриенты: "))
        val bare = report(app.eatezy.data.ReportOptions(foodNutrients = false, sleep = false, workouts = false))
        assertTrue(bare, !bare.contains("Сон") && !bare.contains("Тренировк") && !bare.contains("    нутриенты: "))
        assertTrue(bare, bare.contains("- Нутриенты: "))
        assertEquals(LocalDate.of(2026, 11, 26), app.eatezy.data.Period.THREE_DAYS.from(LocalDate.of(2026, 11, 28), null))
    }

    @Test fun nightBelongsToWakeDay() {
        val n = night(28, "23:40", "07:55")
        assertEquals(LocalDate.of(2026, 11, 28), n.date)
        assertEquals(LocalDateTime.of(2026, 11, 27, 23, 40), n.bed)
        assertEquals(8 * 60 + 15L, n.minutes)
        // Still asleep: a night started in the evening belongs to the next morning.
        assertEquals(LocalDate.of(2026, 11, 28), SleepEntry(bed = LocalDateTime.of(2026, 11, 27, 23, 0), wake = null).date)
    }

    private fun napAt(day: Int, bed: String, mins: Long): SleepEntry {
        val b = LocalDate.of(2026, 11, day).atTime(LocalTime.parse(bed))
        return SleepEntry(bed = b, wake = b.plusMinutes(mins), kind = "nap")
    }

    @Test fun napIsNotANight() {
        val nap = napAt(28, "15:00", 60)
        assertFalse(nap.isMain)
        assertEquals(LocalDate.of(2026, 11, 28), nap.date)
        // Legacy rows without kind: a short daytime sleep is a nap, a long one is a night.
        assertFalse(isMainSleep(LocalDateTime.of(2026, 11, 28, 15, 0), LocalDateTime.of(2026, 11, 28, 16, 0)))
        assertTrue(isMainSleep(LocalDateTime.of(2026, 11, 28, 13, 0), LocalDateTime.of(2026, 11, 28, 21, 0)))
        assertTrue(isMainSleep(LocalDateTime.of(2026, 11, 27, 23, 0), LocalDateTime.of(2026, 11, 28, 7, 0)))
        // Naps do not teach the usual times and do not count towards the reminders.
        val nights = listOf(night(27, "23:40", "07:55")) + (1..3).map { napAt(26 + it, "15:00", 45) }
        assertEquals(LocalTime.of(23, 40), usualBed(nights))
        assertEquals(1, app.eatezy.data.completeNights(nights))
        assertEquals(LocalTime.of(22, 30), eveningReminder(nights))
    }

    @Test fun usualTimesIgnoreFilledInBedtimes() {
        // A night whose bedtime came from the average must not pull the average towards itself.
        val real = night(27, "23:00", "07:00")
        val filled = SleepEntry(bed = LocalDateTime.of(2026, 11, 27, 23, 0), wake = LocalDateTime.of(2026, 11, 28, 7, 0), source = "usual")
        assertEquals(LocalTime.of(23, 0), usualBed(listOf(real, filled)))
        assertNull(usualBed(listOf(filled)))
    }

    @Test fun validationRejectsBrokenSleeps() {
        val now = LocalDateTime.of(2026, 11, 28, 20, 0)
        assertNull(sleepValidationError(night(28, "23:40", "07:55"), LocalDateTime.of(2026, 11, 28, 20, 0)))
        assertEquals("empty", sleepValidationError(SleepEntry(bed = null, wake = null), now))
        assertEquals(
            "wake before bed",
            sleepValidationError(
                SleepEntry(bed = LocalDateTime.of(2026, 11, 28, 7, 0), wake = LocalDateTime.of(2026, 11, 28, 6, 0)),
                now,
            ),
        )
        assertEquals(
            "wake in the future",
            sleepValidationError(
                SleepEntry(bed = LocalDateTime.of(2026, 11, 27, 23, 0), wake = LocalDateTime.of(2026, 11, 28, 21, 0)),
                now,
            ),
        )
        assertEquals(
            "too long",
            sleepValidationError(
                SleepEntry(bed = LocalDateTime.of(2026, 11, 27, 1, 0), wake = LocalDateTime.of(2026, 11, 28, 2, 0), kind = "night"),
                LocalDateTime.of(2026, 11, 28, 12, 0),
            ),
        )
        // A long nap is still a nap (14:50 -> 19:19 used to be refused); half a day and more is not.
        val nap = SleepEntry(bed = LocalDateTime.of(2026, 11, 28, 14, 50), wake = LocalDateTime.of(2026, 11, 28, 19, 19), kind = "nap")
        assertNull(sleepValidationError(nap, LocalDateTime.of(2026, 11, 28, 19, 19)))
        assertEquals("too long", sleepValidationError(nap.copy(bed = LocalDateTime.of(2026, 11, 28, 7, 0)), LocalDateTime.of(2026, 11, 28, 19, 19)))
    }

    @Test fun sleepStateFollowsTheLog() {
        val sat = night(28, "23:40", "07:55")
        val satAt = LocalDateTime.of(2026, 11, 28, 12, 0)
        // Open night (bedtime logged, no wake-up): asleep.
        val open = SleepEntry(bed = LocalDateTime.of(2026, 11, 28, 23, 0), wake = null, kind = "night")
        assertEquals(SleepState.ASLEEP, sleepState(listOf(sat, open), LocalDateTime.of(2026, 11, 29, 2, 0)))
        // Morning, wake-up not logged: the question is due.
        assertEquals(SleepState.NEED_WAKE, sleepState(listOf(sat), LocalDateTime.of(2026, 11, 29, 9, 0)))
        // Wake-up logged this morning: finished (no repeated question).
        assertEquals(SleepState.FINISHED, sleepState(listOf(sat, night(29, "23:40", "07:30")), LocalDateTime.of(2026, 11, 29, 15, 0)))
        // Still night, nothing logged for this morning yet: awake, not due.
        assertEquals(SleepState.AWAKE, sleepState(listOf(sat), LocalDateTime.of(2026, 11, 29, 2, 0)))
        // A noon wake-up: the question is not due before the usual wake-up time.
        val noon = listOf(night(28, "02:00", "11:05"))
        assertEquals(SleepState.AWAKE, sleepState(noon, LocalDateTime.of(2026, 11, 29, 10, 0)))
        assertEquals(SleepState.NEED_WAKE, sleepState(noon, LocalDateTime.of(2026, 11, 29, 12, 0)))
        // A nap does not finish the morning.
        assertEquals(SleepState.NEED_WAKE, sleepState(listOf(sat, napAt(29, "13:00", 30)), LocalDateTime.of(2026, 11, 29, 15, 0)))
    }

    @Test fun openNightOlderThanTwentyHoursIsForgotten() {
        val old = SleepEntry(bed = LocalDateTime.of(2026, 11, 26, 23, 0), wake = null, kind = "night")
        assertFalse(app.eatezy.data.isFresh(old, LocalDateTime.of(2026, 11, 28, 12, 0)))
        // A bedtime days ahead is not a fresh open night either.
        val future = SleepEntry(bed = LocalDateTime.of(2026, 11, 30, 23, 0), wake = null, kind = "night")
        assertFalse(app.eatezy.data.isFresh(future, LocalDateTime.of(2026, 11, 28, 20, 0)))
    }

    @Test fun bedtimeMayBePlannedALittleAhead() {
        val now = LocalDateTime.of(2026, 11, 28, 23, 30)
        // "Going to bed in 15 minutes": an open main night may start a little ahead of the clock.
        val soon = SleepEntry(bed = now.plusMinutes(15), wake = null, kind = "night")
        assertNull(sleepValidationError(soon, now))
        assertTrue(app.eatezy.data.isUpcoming(soon, now))
        assertTrue(app.eatezy.data.isFresh(soon, now))
        assertEquals(SleepState.ASLEEP, sleepState(listOf(soon), now))
        // The evening button is not offered twice: that bedtime is already logged.
        assertFalse(app.eatezy.data.bedButtonShown(listOf(soon), now))
        // Once the bedtime has come it is an ordinary open night ("asleep since ...").
        assertFalse(app.eatezy.data.isUpcoming(soon, now.plusMinutes(15)))
        assertTrue(app.eatezy.data.isFresh(soon, now.plusHours(1)))
        // Too far ahead is refused, and a finished sleep cannot start in the future.
        assertEquals(
            "bed too far",
            sleepValidationError(SleepEntry(bed = now.plusMinutes(app.eatezy.data.MAX_BED_AHEAD_MINUTES + 1), wake = null, kind = "night"), now),
        )
        assertEquals(
            "bed in the future",
            sleepValidationError(SleepEntry(bed = now.plusMinutes(15), wake = now.plusHours(8), kind = "night"), now),
        )
        // A nap may be planned the same way.
        assertNull(sleepValidationError(SleepEntry(bed = now.plusMinutes(2), wake = null, kind = "nap"), now))
        // A nap start is not an open night on the home screen.
        assertFalse(app.eatezy.data.isFresh(SleepEntry(bed = now.plusMinutes(15), wake = null, kind = "nap"), now))
    }

    @Test fun bedOnMorningIsAnchoredToTheMorningOnly() {
        val morning = LocalDate.of(2026, 11, 28)
        val evening = LocalDateTime.of(2026, 11, 28, 20, 0)
        // The evening before for an evening clock, just after midnight for a night clock.
        assertEquals(LocalDateTime.of(2026, 11, 27, 23, 30), app.eatezy.data.bedOnMorning(morning, LocalTime.of(23, 30)))
        assertEquals(LocalDateTime.of(2026, 11, 28, 0, 30), app.eatezy.data.bedOnMorning(morning, LocalTime.of(0, 30)))
        // Entering the wake-up time never moves the bedtime: the bed comes from the morning and
        // the bed clock only, so the night stays 23:30 -> any wake-up the user picks.
        val bed = app.eatezy.data.bedOnMorning(morning, LocalTime.of(23, 30))
        for (wake in listOf("06:00", "07:50", "09:30", "13:00")) {
            assertNull(sleepValidationError(SleepEntry(bed = bed, wake = morning.atTime(LocalTime.parse(wake)), kind = "night"), evening))
        }
        assertEquals(LocalDateTime.of(2026, 11, 27, 23, 30), bed)
        // A wake-up before the bedtime is reported, not hidden by moving the bed to another day.
        val late = app.eatezy.data.bedOnMorning(morning, LocalTime.of(0, 30))
        assertEquals(
            "wake before bed",
            sleepValidationError(SleepEntry(bed = late, wake = morning.atTime(0, 15), kind = "night"), evening),
        )
    }

    @Test fun wakePickerNeverLandsInTheFuture() {
        val justAfterMidnight = LocalDateTime.of(2026, 11, 29, 0, 20)
        // Woke at 23:50 and asked at 00:20: yesterday's 23:50.
        assertEquals(LocalDateTime.of(2026, 11, 28, 23, 50), app.eatezy.data.latestNotAfter(LocalTime.of(23, 50), justAfterMidnight))
        val morning = LocalDateTime.of(2026, 11, 29, 9, 0)
        assertEquals(LocalDateTime.of(2026, 11, 29, 7, 50), app.eatezy.data.latestNotAfter(LocalTime.of(7, 50), morning))
        assertEquals(LocalDateTime.of(2026, 11, 29, 9, 0), app.eatezy.data.latestNotAfter(LocalTime.of(9, 0), morning))
    }

    @Test fun napStartsAtTheLastFortyMinutesOrAnAfternoonSlot() {
        val now = LocalDateTime.of(2026, 11, 28, 14, 20)
        val (bed, wake) = app.eatezy.data.napDefaults(now.toLocalDate(), now)
        assertEquals(LocalDateTime.of(2026, 11, 28, 13, 40), bed)
        assertEquals(now, wake)
        val (pastBed, pastWake) = app.eatezy.data.napDefaults(LocalDate.of(2026, 11, 26), now)
        assertEquals(LocalDateTime.of(2026, 11, 26, 15, 0), pastBed)
        assertEquals(LocalDateTime.of(2026, 11, 26, 15, 40), pastWake)
    }

    @Test fun logSleepStartsOnTodaysMorningWhenTheNightIsOver() {
        val n = night(28, "23:40", "07:55")
        // 02:00, past the usual 23:40 and not in bed yet: logging means going to bed now.
        assertEquals(LocalDate.of(2026, 11, 29), app.eatezy.data.defaultLogDay(listOf(n), LocalDateTime.of(2026, 11, 29, 2, 0)))
        // 09:00 after the usual 07:55 wake-up: the night is over, the morning question is due...
        assertEquals(SleepState.NEED_WAKE, sleepState(listOf(n), LocalDateTime.of(2026, 11, 29, 9, 0)))
        // ...so logging starts on today's morning, not on yesterday's (which already has a night).
        assertEquals(LocalDate.of(2026, 11, 29), app.eatezy.data.defaultLogDay(listOf(n), LocalDateTime.of(2026, 11, 29, 9, 0)))
    }

    @Test fun logSleepOpensTheNightAlreadyLogged() {
        val sat = night(28, "23:40", "07:55")
        // In bed after midnight, up at noon: the night belongs to Sunday, the day it ended.
        val sun = night(29, "03:20", "12:10")
        val nap = napAt(29, "16:00", 40)
        val all = listOf(nap, sun, sat)
        assertEquals(sun, app.eatezy.data.nightToLog(all, LocalDateTime.of(2026, 11, 29, 18, 0)))
        // The evening, hours before the usual bedtime (01:30): still Sunday's night.
        assertEquals(sun, app.eatezy.data.nightToLog(all, LocalDateTime.of(2026, 11, 29, 21, 0)))
        // Past the usual bedtime and still up: a new night.
        assertNull(app.eatezy.data.nightToLog(all, LocalDateTime.of(2026, 11, 30, 2, 0)))
        // Monday's night is over but not logged: a new one, not a copy of Sunday's.
        assertNull(app.eatezy.data.nightToLog(all, LocalDateTime.of(2026, 11, 30, 18, 0)))
        // The night still going comes first: logging finishes it.
        val open = SleepEntry(bed = LocalDateTime.of(2026, 11, 30, 3, 0), wake = null, kind = "night")
        assertEquals(open, app.eatezy.data.nightToLog(all + open, LocalDateTime.of(2026, 11, 30, 11, 0)))
        assertEquals(sat, app.eatezy.data.nightOf(all, LocalDate.of(2026, 11, 28)))
        assertNull(app.eatezy.data.nightOf(all, LocalDate.of(2026, 11, 27)))
    }

    @Test fun logSleepFinishesTheNapStillGoing() {
        val n = night(28, "01:30", "10:00")
        val nap = SleepEntry(bed = LocalDateTime.of(2026, 11, 28, 14, 50), wake = null, kind = "nap")
        fun at(day: Int, h: Int, m: Int) = LocalDateTime.of(2026, 11, day, h, m)
        // Planned two minutes ahead, going, and hours later.
        for (now in listOf(at(28, 14, 48), at(28, 15, 30), at(28, 19, 19))) assertEquals(nap, app.eatezy.data.sleepToLog(listOf(nap, n), now))
        // Finished: logging opens the night again.
        assertEquals(n, app.eatezy.data.sleepToLog(listOf(nap.copy(wake = at(28, 19, 19)), n), at(28, 19, 30)))
        // Forgotten: it does not get in the way of the coming night, nor of one already going.
        assertNull(app.eatezy.data.sleepToLog(listOf(nap, n), at(29, 1, 0)))
        val open = SleepEntry(bed = at(28, 23, 0), wake = null, kind = "night")
        assertEquals(open, app.eatezy.data.sleepToLog(listOf(open, nap, n), at(29, 1, 0)))
    }

    @Test fun atBedtimeLoggingStartsTheComingNight() {
        fun start(n: List<SleepEntry>, day: Int, h: Int, m: Int = 0) =
            app.eatezy.data.startingNight(n, LocalDateTime.of(2026, 11, day, h, m))
        // Usual bedtime 01:30, usual wake-up 10:00; the night belongs to the 30th on both sides of midnight.
        val late = listOf(night(29, "01:30", "10:00"))
        assertNull(start(late, 29, 22))
        assertEquals(LocalDate.of(2026, 11, 30), start(late, 30, 0, 30))
        assertEquals(LocalDate.of(2026, 11, 30), start(late, 30, 4))
        // Morning: the wake-up is due, not a bedtime. Afternoon: neither.
        assertNull(start(late, 30, 10, 30))
        assertNull(start(late, 30, 16))
        val early = listOf(night(29, "23:00", "07:00"))
        assertEquals(LocalDate.of(2026, 11, 30), start(early, 29, 23, 40))
        // Already in bed: that night is continued, not started again.
        val open = SleepEntry(bed = LocalDateTime.of(2026, 11, 29, 23, 0), wake = null, kind = "night")
        assertNull(start(early + open, 29, 23, 40))
    }

    @Test fun reportSeparatesNapsAndOpenNight() {
        val finished = night(27, "23:40", "07:55")
        val open = SleepEntry(bed = LocalDateTime.of(2026, 11, 27, 23, 10), wake = null, kind = "night")
        val nap = napAt(27, "15:00", 40)
        val r = app.eatezy.data.aiReport(
            LocalDate.of(2026, 11, 26), LocalDate.of(2026, 11, 28), emptyList(), emptyList(), emptyMap(),
            app.eatezy.data.Prefs(), ru = true, now = LocalDateTime.of(2026, 11, 28, 9, 0),
            sleep = listOf(finished, open, nap),
        )
        assertTrue(r, r.contains("дневной сон") && r.contains("Дневной сон"))
        assertTrue(r, r.contains("ночь ещё идёт"))
        // The open night is listed for its morning, but not counted as a logged night.
        assertTrue(r, r.contains("записано ночей 1"))
    }

    @Test fun napSurvivesBackup() {
        val nap = napAt(28, "15:00", 45)
        val back = importDiary(exportDiary(emptyList(), emptyList(), Targets(), listOf(nap))).sleep
        assertEquals(listOf(nap.copy(kind = "nap")), back)
    }

    @Test fun usualBedIsLastSevenNights() {
        val old = (1..5).map { night(it, "21:00", "06:00") }
        val recent = (10..16).map { night(it, "23:00", "07:00") }
        assertEquals(LocalTime.of(23, 0), usualBed(old + recent))
    }

    @Test fun remindersFollowSleepAfterThreeNights() {
        assertEquals(LocalTime.of(22, 30), eveningReminder(emptyList()))
        assertEquals(LocalTime.of(8, 15), morningReminder(listOf(night(1, "00:00", "07:00"), night(2, "00:00", "07:00"))))
        val three = listOf(night(1, "00:00", "07:00"), night(2, "00:00", "07:00"), night(3, "00:00", "07:00"))
        assertEquals(LocalTime.of(23, 30), eveningReminder(three))
        assertEquals(LocalTime.of(7, 15), morningReminder(three))
    }

    @Test fun pickedTimesLandOnTheRightDay() {
        val now = LocalDateTime.of(2026, 11, 28, 23, 50)
        assertEquals(LocalDateTime.of(2026, 11, 29, 0, 20), nearest(LocalTime.of(0, 20), now))
        assertEquals(LocalDateTime.of(2026, 11, 28, 23, 10), nearest(LocalTime.of(23, 10), now))
    }

    @Test fun sleepSurvivesBackup() {
        val n = night(28, "23:40", "07:55")
        val back = importDiary(exportDiary(emptyList(), emptyList(), Targets(), listOf(n))).sleep
        assertEquals(listOf(n.withKind), back)
    }

    @Test fun reportHasSleep() {
        val n = night(27, "23:40", "07:55")
        val r = app.eatezy.data.aiReport(
            LocalDate.of(2026, 11, 26), LocalDate.of(2026, 11, 27), emptyList(), emptyList(), emptyMap(),
            app.eatezy.data.Prefs(), ru = true, now = LocalDateTime.of(2026, 11, 27, 20, 0), sleep = listOf(n),
        )
        assertTrue(r, r.contains("Сон: отбой 23:40, подъём 07:55, спал 8 ч 15 мин"))
        assertTrue(r, r.contains("записано ночей 1"))
    }

    @Test fun tonightIsNotMissedBeforeItIsOver() {
        val sat = night(28, "00:30", "08:00")
        // Sunday 01:56, not asleep yet: the last finished night is Saturday's.
        assertEquals(LocalDate.of(2026, 11, 28), app.eatezy.data.lastSleepDay(listOf(sat), LocalDateTime.of(2026, 11, 29, 1, 56)))
        // Sunday 13:00 with no wake-up logged: Sunday's night is over (and missing).
        assertEquals(LocalDate.of(2026, 11, 29), app.eatezy.data.lastSleepDay(listOf(sat), LocalDateTime.of(2026, 11, 29, 13, 0)))
        // Woke up and logged it at 07:40: today counts right away.
        val sun = night(29, "02:17", "07:40")
        assertEquals(LocalDate.of(2026, 11, 29), app.eatezy.data.lastSleepDay(listOf(sat, sun), LocalDateTime.of(2026, 11, 29, 7, 45)))
    }

    @Test fun goingToSleepLateAtNight() {
        fun shown(n: List<SleepEntry>, t: LocalDateTime) = app.eatezy.data.bedButtonShown(n, t)
        val sat = night(28, "00:30", "08:00")
        // 04:00 and 05:30 are still bedtimes: the button used to vanish at 4 am.
        assertTrue(shown(listOf(sat), LocalDateTime.of(2026, 11, 29, 4, 0)))
        assertTrue(shown(listOf(sat), LocalDateTime.of(2026, 11, 29, 5, 30)))
        assertTrue(shown(listOf(sat), LocalDateTime.of(2026, 11, 29, 22, 0)))
        // The afternoon is not bedtime.
        assertTrue(!shown(listOf(sat), LocalDateTime.of(2026, 11, 29, 15, 0)))
        // Woke up and logged it: no "Going to sleep" in the morning.
        val sun = night(29, "02:17", "07:40")
        assertTrue(!shown(listOf(sat, sun), LocalDateTime.of(2026, 11, 29, 7, 45)))
    }
}
