package app.eatezy

import android.content.Context
import androidx.room.Room
import app.eatezy.data.Db
import app.eatezy.data.EntryStatus
import app.eatezy.data.FoodEntry
import app.eatezy.data.Meal
import app.eatezy.data.Repository
import app.eatezy.data.Settings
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
import java.time.LocalTime

/**
 * The "Repeat" lists on a real (in-memory) Room database: the whole diary is offered, not a "last N"
 * cut, failed or still-running entries are not offered, and "frequent" counts across all of it.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
class FoodRecentsTest {
    private lateinit var db: Db
    private lateinit var repo: Repository

    @Before fun setUp() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(ctx, Db::class.java).allowMainThreadQueries().build()
        repo = Repository(ctx, db, Settings(ctx), Health(ctx))
    }

    @After fun tearDown() = db.close()

    private fun food(
        name: String,
        daysAgo: Long,
        id: String = "id-$name-$daysAgo",
        status: EntryStatus = EntryStatus.OK,
    ) = FoodEntry(
        id = id, date = LocalDate.now().minusDays(daysAgo), time = LocalTime.NOON, meal = Meal.LUNCH,
        name = name, grams = 100.0, kcal = 100.0, protein = 0.0, carbs = 0.0, fat = 0.0,
        status = status, createdAt = 1_700_000_000_000L - daysAgo * 86_400_000L,
    )

    @Test fun everyDishEverLoggedIsOffered() = runBlocking {
        for (i in 1..60) repo.save(food("Блюдо $i", 100L - i))
        repo.save(food("Самый старый суп", 900))
        val names = repo.recents.first().map { it.name }
        assertEquals(61, names.size)
        assertTrue("Самый старый суп" in names)
    }

    @Test fun olderEntriesAreNotCutByTheRecentQuery() = runBlocking {
        for (i in 0 until 500) repo.save(food("Овсянка", i.toLong(), id = "oats-$i"))
        repo.save(food("Бабушкин пирог", 800))
        assertEquals(listOf("Овсянка", "Бабушкин пирог"), repo.recents.first().map { it.name })
    }

    @Test fun oneDishWithDifferentCaseIsOneRow() = runBlocking {
        repo.save(food("Омлет", 10, id = "omelet-old").copy(kcal = 111.0))
        repo.save(food("омлет", 1, id = "omelet-new").copy(kcal = 222.0))
        val list = repo.recents.first()
        assertEquals(1, list.size)
        assertEquals(222.0, list.single().kcal, 0.01)
    }

    @Test fun unrecognizedEntriesAreNotOffered() = runBlocking {
        repo.save(food("Ужин", 1))
        repo.save(food("Сломалось", 2, status = EntryStatus.ERROR))
        repo.save(food("Ещё считается", 3, status = EntryStatus.PENDING))
        assertEquals(listOf("Ужин"), repo.recents.first().map { it.name })
    }

    @Test fun frequentCountsTheWholeHistory() = runBlocking {
        for (i in 0 until 3) repo.save(food("Паста", i.toLong(), id = "pasta-$i"))
        repo.save(food("Салат", 200, id = "salad-1"))
        repo.save(food("Салат", 500, id = "salad-2"))
        repo.save(food("Суп", 300, id = "soup"))
        // Eaten once → not "frequent"; the far older salad is still counted.
        assertEquals(listOf("Паста", "Салат"), repo.frequent.first().map { it.name })
    }
}
