package app.eatezy

import android.content.Context
import androidx.room.Room
import app.eatezy.data.Db
import app.eatezy.data.Exercise
import app.eatezy.data.PlanItem
import app.eatezy.data.Program
import app.eatezy.data.Repository
import app.eatezy.data.WorkoutRow
import app.eatezy.data.currentSlot
import app.eatezy.data.slotSets
import app.eatezy.health.Health
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate

/** Adding an exercise to a workout that is going on, on a real (in-memory) Room database. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
class GymRepoTest {
    private lateinit var db: Db
    private lateinit var repo: Repository

    @Before fun setUp() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(ctx, Db::class.java).allowMainThreadQueries().build()
        repo = Repository(ctx, db, app.eatezy.data.Settings(ctx), Health(ctx))
    }

    @After fun tearDown() = db.close()

    @Test fun addedExerciseKeepsTheWorkoutGoingOn() = runBlocking {
        val g = repo.gym
        listOf("a", "b", "c").forEach { g.saveExercise(Exercise(id = it, name = it)) }
        g.saveProgram(Program(id = "p", name = "A", items = listOf(PlanItem(listOf("a")), PlanItem(listOf("b")))))
        // The row as the version before this feature wrote it.
        db.gym().putWorkouts(listOf(WorkoutRow("w", LocalDate.now().toString(), "p", "A", 1000L, null, "", """[{"options":["a"]},{"options":["b"]}]""", "{}", "app")))
        val w = g.all().active!!
        repeat(3) { g.logSet(w, 0, "a", 80.0, false, 8.0, "") }
        g.logSet(w, 1, "b", 60.0, false, 10.0, "")
        val before = g.all()

        assertEquals(2, g.addExercise("w", "c"))

        val after = g.all()
        val now = after.active!!
        assertEquals("w", now.id)
        assertEquals(1000L, now.start)
        assertEquals(before.sets.toSet(), after.sets.toSet())
        assertEquals(w.plan, now.plan.take(2))
        assertEquals(PlanItem(listOf("c"), sets = 3), now.plan[2])
        // The plan is still at the second exercise, and the program is not changed.
        assertEquals(1, currentSlot(now, after.sets))
        assertEquals(before.programs, after.programs)
    }

    @Test fun sameExerciseAgainIsItsOwnSlot() = runBlocking {
        val g = repo.gym
        g.saveExercise(Exercise(id = "a", name = "a"))
        val old = g.start(Program(id = "p", name = "A", items = listOf(PlanItem(listOf("a"), sets = 2))))
        repeat(2) { g.logSet(old, 0, "a", 80.0, false, 8.0, "") }
        g.finish(old, "")
        val w = g.start(Program(id = "p", name = "A", items = listOf(PlanItem(listOf("a"), sets = 1))))
        g.logSet(w, 0, "a", 80.0, false, 8.0, "")
        // As many sets as last time; the set of the first slot does not count in the new one.
        assertEquals(1, g.addExercise(w.id, "a"))
        val d = g.all()
        assertEquals(2, d.active!!.plan[1].sets)
        assertEquals(0, slotSets(d.active!!, d.setsByWorkout[w.id]!!, 1).size)
        assertEquals(1, currentSlot(d.active!!, d.setsByWorkout[w.id]!!))
    }
}
