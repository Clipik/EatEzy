package app.eatezy

import android.content.Context
import androidx.room.Room
import app.eatezy.data.Db
import app.eatezy.data.Measure
import app.eatezy.data.MeasureEntry
import app.eatezy.data.MeasureRow
import app.eatezy.data.Repository
import app.eatezy.data.Settings
import app.eatezy.data.WeightRow
import app.eatezy.data.exportDiary
import app.eatezy.data.Targets
import app.eatezy.health.Health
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

/** Body measurements: a dated history next to the current values in the profile. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], application = android.app.Application::class)
class MeasureRepoTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private lateinit var db: Db
    private lateinit var repo: Repository
    private val today = LocalDate.now()

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ctx, Db::class.java).allowMainThreadQueries().build()
        repo = Repository(ctx, db, Settings(ctx), Health(ctx))
        runBlocking { repo.settings.update { app.eatezy.data.Prefs() } }
    }

    @After fun tearDown() = db.close()

    private suspend fun current() = repo.settings.now().profile.measures

    @Test fun aNewValueKeepsTheOldOne() = runBlocking {
        db.measures().put(MeasureRow(today.minusDays(7).toString(), "waist", 86.0))
        // Typed digit by digit: one record for the day.
        for (v in listOf(8.0, 84.0, 84.5)) repo.setMeasure(Measure.WAIST, v)
        assertEquals(listOf(86.0, 84.5), repo.measuresOnce().map { it.cm })
        assertEquals(mapOf("waist" to 84.5), current())
        // Clearing the field drops today's record only.
        repo.setMeasure(Measure.WAIST, 0.0)
        assertEquals(listOf(86.0), repo.measuresOnce().map { it.cm })
        assertTrue(current().isEmpty())
    }

    @Test fun valuesWithoutADateBecomeTheFirstRecord() = runBlocking {
        repo.settings.update { it.copy(profile = it.profile.withMeasure(Measure.WAIST, 90.0).withMeasure(Measure.HIPS, 100.0)) }
        repo.setMeasure(Measure.CALF, 38.0)
        val first = minOf(today, LocalDate.of(2027, 1, 2))
        assertEquals(
            setOf(MeasureEntry(first, Measure.WAIST, 90.0), MeasureEntry(first, Measure.HIPS, 100.0), MeasureEntry(today, Measure.CALF, 38.0)),
            repo.measuresOnce().toSet(),
        )
    }

    @Test fun deletingTheLatestGoesBackToThePrevious() = runBlocking {
        db.measures().put(MeasureRow(today.minusDays(7).toString(), "waist", 86.0))
        repo.setMeasure(Measure.WAIST, 84.5)
        repo.deleteMeasure(MeasureEntry(today, Measure.WAIST, 84.5))
        assertEquals(mapOf("waist" to 86.0), current())
        repo.deleteMeasure(repo.measuresOnce().single())
        assertTrue(current().isEmpty())
        assertTrue(repo.measuresOnce().isEmpty())
    }

    @Test fun backupKeepsTheHistory() = runBlocking {
        val list = listOf(MeasureEntry(today.minusDays(7), Measure.THIGH, 58.0), MeasureEntry(today, Measure.THIGH, 57.0))
        repo.import(exportDiary(emptyList(), emptyList(), Targets(), measures = list))
        assertEquals(list, repo.measuresOnce())
        assertEquals(mapOf("thigh" to 57.0), current())
    }

    @Test fun anInstalledDatabaseIsUpgraded() = runBlocking<Unit> {
        // Version 6 is the current database without the measures table.
        Db.open(ctx).apply { weights().put(WeightRow("w", "2026-12-01", 80.0)); close() }
        android.database.sqlite.SQLiteDatabase.openDatabase(ctx.getDatabasePath("eatezy.db").path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("DROP TABLE measures")
            it.version = 6
        }
        Db.open(ctx).apply {
            measures().put(MeasureRow("2027-01-02", "waist", 84.5))
            assertEquals(1, measures().allOnce().size)
            assertEquals(80.0, weights().allOnce().single().kg, 0.0)
            close()
        }
    }
}
