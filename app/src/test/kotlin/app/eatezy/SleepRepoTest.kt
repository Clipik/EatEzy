package app.eatezy

import android.content.Context
import androidx.room.Room
import app.eatezy.data.Db
import app.eatezy.data.Repository
import app.eatezy.data.SleepEntry
import app.eatezy.data.Targets
import app.eatezy.data.exportDiary
import app.eatezy.health.Health
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Repository-level sleep rules on a real (in-memory) Room database: one main night per morning,
 * naps kept apart, invalid sleeps refused, a future bedtime not treated as an open night.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
class SleepRepoTest {
    private lateinit var db: Db
    private lateinit var repo: Repository

    private fun at(day: Int, time: String): LocalDateTime =
        LocalDate.of(2026, 11, day).atTime(LocalTime.parse(time))

    @Before fun setUp() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(ctx, Db::class.java).allowMainThreadQueries().build()
        repo = Repository(ctx, db, app.eatezy.data.Settings(ctx), Health(ctx))
    }

    @After fun tearDown() = db.close()

    @Test fun saveSleepKeepsOneNightPerMorning() = runBlocking {
        repo.saveSleep(SleepEntry(bed = at(27, "23:40"), wake = at(28, "07:55"), kind = "night"))
        repo.saveSleep(SleepEntry(bed = at(27, "23:10"), wake = at(28, "07:30"), kind = "night"))
        val nights = repo.sleepOnce().filter { it.isMain }
        assertEquals(1, nights.size)
        assertEquals(at(27, "23:10"), nights.single().bed)
    }

    @Test fun napsDoNotReplaceTheNight() = runBlocking {
        repo.saveSleep(SleepEntry(bed = at(27, "23:40"), wake = at(28, "07:55"), kind = "night"))
        repo.saveSleep(SleepEntry(bed = at(28, "15:00"), wake = at(28, "16:00"), kind = "nap"))
        val all = repo.sleepOnce()
        assertEquals(1, all.count { it.isMain })
        assertEquals(1, all.count { !it.isMain })
    }

    @Test fun invalidSleepIsRefused() = runBlocking {
        var refused = false
        try {
            repo.saveSleep(SleepEntry(bed = at(28, "07:00"), wake = at(28, "06:00"), kind = "night"))
        } catch (e: IllegalArgumentException) {
            refused = true
        }
        assertTrue(refused)
        assertEquals(0, repo.sleepOnce().size)
    }

    @Test fun importDeduplicatesNightsByMorning() = runBlocking {
        repo.saveSleep(SleepEntry(bed = at(27, "23:40"), wake = at(28, "07:55"), kind = "night"))
        // Same morning, different id (another device): import must replace, not duplicate.
        val other = SleepEntry(id = "other-device", bed = at(27, "23:05"), wake = at(28, "07:20"), kind = "night")
        val text = exportDiary(emptyList(), emptyList(), Targets(), listOf(other))
        repo.import(text)
        val nights = repo.sleepOnce().filter { it.isMain }
        assertEquals(1, nights.size)
        assertEquals("other-device", nights.single().id)
    }

    @Test fun openNightIsMainOnly() = runBlocking {
        repo.saveSleep(SleepEntry(bed = at(27, "15:00"), wake = null, kind = "nap"))
        // An afternoon nap start is not "asleep since 15:00" on the home screen.
        assertEquals(null, repo.openSleep.first())
    }

    @Test fun bedtimeInAQuarterOfAnHourIsSavedAsAnOpenNight() = runBlocking {
        val now = LocalDateTime.now().withSecond(0).withNano(0)
        val soon = now.plusMinutes(15)
        // "Going to bed in 15 minutes" used to fail with "sleep: bed in the future".
        repo.goToBed(soon)
        val open = repo.openSleep.first()
        assertEquals(soon, open?.bed)
        val nights = repo.sleepOnce()
        assertEquals(1, nights.size)
        assertTrue(app.eatezy.data.isUpcoming(nights.single(), now))
        assertEquals(app.eatezy.data.SleepState.ASLEEP, app.eatezy.data.sleepState(nights, now))
    }

    @Test fun planningABedtimeAgainMovesTheSameNight() = runBlocking {
        val now = LocalDateTime.now().withSecond(0).withNano(0)
        repo.goToBed(now.plusMinutes(15))
        val first = repo.sleepOnce().single()
        repo.goToBed(now.plusMinutes(30))
        val moved = repo.sleepOnce().single()
        assertEquals(first.id, moved.id)
        assertEquals(now.plusMinutes(30), moved.bed)
    }

    @Test fun removingAPlannedBedtimeLeavesNoNight() = runBlocking {
        val now = LocalDateTime.now().withSecond(0).withNano(0)
        repo.goToBed(now.plusMinutes(15))
        repo.deleteSleep(repo.sleepOnce().single().id)
        assertTrue(repo.sleepOnce().isEmpty())
        assertEquals(null, repo.openSleep.first())
    }

    @Test fun aBedtimeHoursAheadIsRefused() = runBlocking {
        var refused = false
        try {
            repo.goToBed(LocalDateTime.now().plusHours(6))
        } catch (e: IllegalArgumentException) {
            refused = true
        }
        assertTrue(refused)
        assertEquals(0, repo.sleepOnce().size)
    }

    @Test fun wakeUpKeepsTheBedtimeThatWasLoggedGoingToBed() = runBlocking {
        val now = LocalDateTime.now().withSecond(0).withNano(0)
        // Went to bed 8 hours ago with the "Going to sleep" button; woke 20 minutes ago.
        val bed = now.minusHours(8)
        val wake = now.minusMinutes(20)
        repo.goToBed(bed)
        val prompt = repo.wakeDefaults(now)
        assertEquals(bed, prompt.bed)
        assertEquals("button", prompt.source)
        // Entering the wake-up time in the morning dialog must leave the bedtime exactly as logged.
        repo.wakeUp(wake, prompt.bed, prompt.source)
        val night = repo.sleepOnce().single()
        assertEquals(bed, night.bed)
        assertEquals(wake, night.wake)
        assertEquals("button", night.source)
    }

    @Test fun aBedtimeChangedInTheMorningDialogBecomesManual() = runBlocking {
        val now = LocalDateTime.now().withSecond(0).withNano(0)
        val bed = now.minusHours(8)
        repo.goToBed(bed)
        val prompt = repo.wakeDefaults(now)
        repo.wakeUp(now.minusMinutes(20), prompt.bed!!.plusMinutes(10), "manual")
        val night = repo.sleepOnce().single()
        assertEquals(bed.plusMinutes(10), night.bed)
        assertEquals("manual", night.source)
    }
}
