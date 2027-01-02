package app.eatezy

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.eatezy.ai.OR_AUTO_FREE
import app.eatezy.data.FoodEntry
import app.eatezy.data.Ingredient
import app.eatezy.data.Meal
import app.eatezy.data.ModelRef
import app.eatezy.data.EntryStatus
import app.eatezy.data.toRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.LocalTime

/** Renders the main screens to PNG files in app/build/screens, to look at the design without a phone. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "ru-w393dp-h851dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val repo get() = ApplicationProvider.getApplicationContext<App>().repository

    private fun shot(name: String) {
        rule.waitForIdle()
        val dir = File("build/screens").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use {
            rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun tap(text: String) = rule.onAllNodesWithText(text, substring = true).onFirst().performClick()

    private fun waitFor(text: String) =
        rule.waitUntil(5000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun waitForHome() = rule.waitUntil(5000) { rule.onAllNodesWithTag("home").fetchSemanticsNodes().isNotEmpty() }

    /** Like runBlocking, but the main thread keeps running: the app writes settings on it at launch, and blocking it can wait forever. */
    private fun <R> offMain(block: suspend CoroutineScope.() -> R): R {
        val job = CoroutineScope(Dispatchers.IO).async(block = block)
        rule.waitUntil(10000) { job.isCompleted }
        @OptIn(ExperimentalCoroutinesApi::class)
        return job.getCompleted()
    }

    private fun setPrefs(change: (app.eatezy.data.Prefs) -> app.eatezy.data.Prefs) = offMain { repo.settings.update(change) }

    /** The other tests are about a user who is past the first launch. */
    @Before fun pastTheStartScreen() {
        setPrefs { it.copy(startSeen = true) }
        waitForHome()
    }

    private fun seed() {
        val today = LocalDate.now()
        offMain {
            repo.settings.update {
                it.copy(language = "ru", ai = it.ai.copy(openrouterKey = "x", chain = listOf(OR_AUTO_FREE, ModelRef("gemini", "gemini-2.5-flash", "Gemini 2.5 Flash", true))))
            }
            val real = File(System.getenv("FUD_EXPORT") ?: "none")
            if (real.exists()) {
                // Shift the old diary so its last day is today.
                val r = app.eatezy.data.importDiary(real.readText())
                val shift = java.time.temporal.ChronoUnit.DAYS.between(r.entries.maxOf { it.date }, today)
                repo.db.entries().putAll(r.entries.map { it.copy(date = it.date.plusDays(shift)).toRow() })
            }
            repo.save(
                FoodEntry(
                    id = "pasta", date = today, time = LocalTime.of(12, 19), meal = Meal.LUNCH, name = "Спагетти с томатной пастой",
                    emoji = "🍝", grams = 0.0, kcal = 0.0, protein = 0.0, carbs = 0.0, fat = 0.0,
                ).withIngredients(
                    listOf(
                        Ingredient("Спагетти", 45.7, 71.0, 2.5, 14.4, 0.3, mapOf("fiber_g" to 1.2, "iron_mg" to 0.6)),
                        Ingredient("Томатная паста", 13.7, 12.0, 0.6, 2.3, 0.1, mapOf("vitamin_c_mg" to 3.0, "potassium_mg" to 140.0)),
                        Ingredient("Чеснок", 6.9, 9.0, 0.4, 2.0, 0.0),
                        Ingredient("Грибы эноки", 13.7, 12.0, 0.4, 1.0, 1.8),
                    ),
                ),
            )
            repo.save(FoodEntry(id = "p", date = today, time = LocalTime.of(13, 5), meal = Meal.LUNCH, name = "", grams = 0.0, kcal = 0.0, protein = 0.0, carbs = 0.0, fat = 0.0, status = EntryStatus.PENDING))
            repo.save(FoodEntry(id = "err", date = today, time = LocalTime.of(14, 0), meal = Meal.SNACK, name = "", grams = 0.0, kcal = 0.0, protein = 0.0, carbs = 0.0, fat = 0.0, status = EntryStatus.ERROR, error = "HTTP 429: rate limited"))
            for (i in 0..20) repo.addWeight(today.minusDays(i * 3L), 78.0 - i * 0.15 + (i % 3) * 0.2)
        }
    }

    /** First launch: one button, or the way to one's own key, the AI page; once closed it does not come back. */
    @Test fun startScreen() {
        setPrefs { app.eatezy.data.Prefs(language = "ru") }
        waitFor("У меня есть свой ключ")
        shot("00_start")
        tap("У меня есть свой ключ")
        waitFor("Google Gemini")
        shot("00b_ai")
        tap("Как подключить ИИ")
        waitFor("Инструкция с картинками")
        shot("00c_guide")
        // Back from the instruction to the AI page, and from there home: the start screen is over.
        rule.onNodeWithContentDescription("Назад").performClick()
        waitFor("Google Gemini")
        rule.onNodeWithContentDescription("Назад").performClick()
        waitForHome()

        setPrefs { app.eatezy.data.Prefs(language = "ru") }
        waitFor("Позже")
        tap("Позже")
        waitForHome()
    }

    @Test fun addMenu() {
        seed()
        rule.onNodeWithContentDescription("Добавить еду").performClick()
        shot("02_add_menu")
        tap("Повторить")
        shot("02b_repeat")
        // Search over everything ever logged: an old dish is found by a prefix, whatever the case.
        offMain {
            repo.save(
                FoodEntry(
                    id = "oats", date = LocalDate.now().minusDays(5), time = LocalTime.of(8, 0), meal = Meal.BREAKFAST,
                    name = "Овсянка с бананом", grams = 250.0, kcal = 300.0, protein = 10.0, carbs = 45.0, fat = 8.0,
                ),
            )
        }
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextInput("ОВС")
        rule.waitForIdle()
        shot("02c_repeat_search")
    }

    @Test fun nutrientsSheet() {
        seed()
        tap("Все нутриенты")
        shot("03_nutrients")
    }

    @Test fun editSheet() {
        seed()
        rule.onNodeWithTag("home").performScrollToNode(androidx.compose.ui.test.hasText("Спагетти с томатной", substring = true))
        shot("01b_home_list")
        tap("Спагетти с томатной")
        shot("04_edit")
        // The end of the list: the sheet must stay put (Material's sheet shook here).
        rule.onAllNodesWithText("Пересчитать", substring = true).onLast().performScrollTo()
        rule.onNodeWithText("Нутриенты").performTouchInput { swipeUp() }
        rule.waitForIdle()
        shot("04b_edit_end")
    }


    /** Without a night for this morning the "Good morning" dialog covers the screens. */
    private suspend fun logLastNight() {
        val today = LocalDate.now()
        val now = java.time.LocalDateTime.now().withSecond(0).withNano(0)
        repo.saveSleep(app.eatezy.data.SleepEntry(bed = today.minusDays(1).atTime(23, 40), wake = minOf(now, today.atTime(7, 50)), kind = "night"))
    }

    /** Gym tab with the user's notes imported (GYM_NOTES folder) or a small sample, and a workout run through. */
    @Test fun gymScreens() {
        offMain {
            repo.settings.update { it.copy(language = "ru", ai = app.eatezy.data.AiConfig()) }
            logLastNight()
            val dir = System.getenv("GYM_NOTES")?.let(::File)?.takeIf { it.isDirectory }
            val texts = dir?.listFiles { f -> f.extension == "txt" }?.sortedBy { it.name }?.map { it.readText() }
                ?: listOf(SAMPLE_GYM)
            val g = repo.gym
            val p = app.eatezy.data.parseNotes(texts)
            val r = app.eatezy.data.buildGymImport(p, emptyMap(), emptyMap(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
            g.restore(app.eatezy.data.GymData(r.exercises, r.workouts, r.sets, r.programs, r.notes, r.sup))
            r.weights.forEach { repo.db.weights().put(app.eatezy.data.WeightRow(it.id, it.date.toString(), it.kg)) }
        }
        rule.waitForIdle()
        tap("Зал")
        // "Начать" is on the SUP card from the first frame: wait for the program's own one.
        rule.waitUntil(5000) { rule.onAllNodesWithText("Начать").fetchSemanticsNodes().size >= 2 }
        shot("20_gym")
        rule.onRoot().performTouchInput { swipeUp() }
        shot("20b_gym_stats")
        rule.onAllNodesWithText("Начать").onFirst().performScrollTo().performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithText("Записать").fetchSemanticsNodes().isNotEmpty() }
        rule.mainClock.advanceTimeBy(1000)
        shot("21_set")
        tap("Записать")
        rule.waitUntil(5000) { rule.onAllNodesWithText("Подход 2", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("22_set2")
        rule.onNodeWithContentDescription("Заменить").performClick()
        rule.mainClock.advanceTimeBy(600)
        shot("23_replace")
        rule.activity.onBackPressedDispatcher.onBackPressed()
        rule.mainClock.advanceTimeBy(600)
        tap("Закончить")
        rule.waitUntil(5000) { rule.onAllNodesWithText("Готово").fetchSemanticsNodes().isNotEmpty() }
        shot("24_finish")
        tap("Готово")
        rule.waitForIdle()
        rule.onRoot().performTouchInput { swipeUp() }
        rule.onRoot().performTouchInput { swipeUp() }
        rule.waitForIdle()
        shot("25_gym_after")
        // SUP board sessions (from the notes). A running SUP timer never lets the test go idle, so it is not started here.
        rule.onAllNodesWithText("Прошлый:", substring = true).onFirst().performScrollTo().performClick()
        rule.waitForIdle()
        shot("26_sup_list")
    }

    /** An exercise added in the middle of a workout: it opens at once, "back" returns to the plan, sets stay. */
    @Test fun addExerciseInWorkout() {
        offMain {
            repo.settings.update { it.copy(language = "ru", ai = app.eatezy.data.AiConfig()) }
            logLastNight()
            val g = repo.gym
            g.clear()
            listOf("Жим лежа", "Тяга блока", "Шея").forEach { g.saveExercise(app.eatezy.data.Exercise(id = it, name = it)) }
            val w = g.start(app.eatezy.data.Program(name = "Тренировка А", items = listOf("Жим лежа", "Тяга блока").map { app.eatezy.data.PlanItem(listOf(it)) }))
            g.logSet(w, 0, "Жим лежа", 80.0, false, 8.0, "")
        }
        fun wait(text: String) = rule.waitUntil(5000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        tap("Зал")
        wait("Продолжить")
        tap("Продолжить")
        wait("Подход 2 из 3")
        shot("27_workout_add")
        rule.onNodeWithContentDescription("Добавить упражнение").performClick()
        wait("Шея")
        shot("27b_add_sheet")
        tap("Шея")
        wait("3 / 3")
        wait("Подход 1 из 3")
        shot("27c_added")
        rule.onNodeWithContentDescription("Предыдущее упражнение").performClick()
        wait("Подход 2 из 3")
        wait("1 / 3")
        tap("Закончить")
        wait("Готово")
        shot("27d_finish")
        // From the last screen too: the new exercise opens after the pick.
        tap("Добавить упражнение")
        wait("Поиск или новое")
        // The last one: the finish screen under the sheet has a note field too.
        rule.onAllNodes(hasSetTextAction()).onLast().performTextInput("Пресс")
        wait("Новое: Пресс")
        tap("Новое: Пресс")
        wait("4 / 4")
        shot("27e_added_new")
        val d = offMain { repo.gym.all() }
        org.junit.Assert.assertEquals(4, d.active!!.plan.size)
        org.junit.Assert.assertEquals(listOf(0), d.sets.map { it.slot })
    }

    /** Body measurements in the profile: empty until typed, saved, and forgotten when cleared. */
    @Test fun bodyMeasurements() {
        offMain {
            repo.settings.update { it.copy(language = "ru", ai = app.eatezy.data.AiConfig()) }
            logLastNight()
        }
        fun measures() = offMain { repo.settings.now().profile.measures }
        rule.waitForIdle()
        tap("Настройки")
        rule.waitForIdle()
        tap("Профиль и цели")
        rule.waitUntil(5000) { rule.onAllNodesWithText("Обхваты тела").fetchSemanticsNodes().isNotEmpty() }
        shot("40_measures_empty")
        // Fields in order: birth year, height, weight, neck, chest, biceps, waist...
        val waist = rule.onAllNodes(hasSetTextAction())[6]
        waist.performScrollTo().performTextInput("84,5")
        rule.waitUntil(5000) { measures() == mapOf("waist" to 84.5) }
        shot("41_measures_waist")
        waist.performTextClearance()
        rule.waitUntil(5000) { measures().isEmpty() }
        // Older records are listed in Progress.
        offMain {
            val today = LocalDate.now()
            listOf(40L to 88.0, 20L to 86.5, 0L to 84.5).forEach { (ago, cm) -> repo.db.measures().put(app.eatezy.data.MeasureRow(today.minusDays(ago).toString(), "waist", cm)) }
            repo.db.measures().put(app.eatezy.data.MeasureRow(today.toString(), "thigh", 57.0))
        }
        rule.onNodeWithContentDescription("Назад").performClick()
        rule.waitForIdle()
        tap("Прогресс")
        rule.waitUntil(5000) { rule.onAllNodesWithText("Бедро (ляжка)").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("Талия").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Бедро (ляжка)").performScrollTo()
        // The morning question may have come up before the night was logged.
        if (rule.onAllNodesWithText("Доброе утро").fetchSemanticsNodes().isNotEmpty()) rule.onNodeWithContentDescription("Закрыть").performClick()
        shot("42_measures_history")
    }

    /** Sleep logging: the Progress panel, "Log sleep" (night and nap) and the morning dialog. */
    @Test fun sleepScreens() {
        seed()
        val now = java.time.LocalDateTime.now().withSecond(0).withNano(0)
        // A night ending this morning - or yesterday's morning when 07:50 has not come yet.
        val morning = if (now.toLocalTime() >= LocalTime.of(9, 0)) now.toLocalDate() else now.toLocalDate().minusDays(1)
        offMain {
            repo.saveSleep(app.eatezy.data.SleepEntry(bed = morning.minusDays(1).atTime(23, 40), wake = morning.atTime(7, 50), kind = "night"))
            repo.saveSleep(app.eatezy.data.SleepEntry(bed = morning.minusDays(1).atTime(0, 20), wake = morning.minusDays(1).atTime(8, 5), kind = "night"))
            repo.saveSleep(app.eatezy.data.SleepEntry(bed = morning.minusDays(1).atTime(15, 20), wake = morning.minusDays(1).atTime(16, 0), kind = "nap"))
        }
        rule.waitForIdle()
        tap("Прогресс")
        rule.waitUntil(5000) { rule.onAllNodesWithText("Сон").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("Сон").onFirst().performScrollTo()
        rule.waitForIdle()
        shot("30_sleep_panel")
        // The sleep panel's own "Log" button: the weight panel above has one too.
        rule.onAllNodesWithText("Записать").onLast().performScrollTo().performClick()
        rule.waitForIdle()
        shot("31_sleep_log")
        tap("Дневной сон")
        rule.waitForIdle()
        shot("32_sleep_nap")
        rule.onNodeWithContentDescription("Закрыть").performClick()
        rule.waitForIdle()
        // A bedtime planned 15 minutes ahead: the home row shows it as planned, not "asleep".
        tap("Главная")
        offMain { repo.goToBed(now.plusMinutes(15)) }
        rule.waitForIdle()
        rule.onNodeWithTag("home").performScrollToNode(androidx.compose.ui.test.hasText("Лягу спать", substring = true))
        rule.waitForIdle()
        shot("33_home_planned")
        // The morning question after a night that was marked "Going to sleep" 7 h 40 min ago.
        offMain {
            repo.sleepOnce().filter { it.wake == null }.forEach { repo.deleteSleep(it.id) }
            repo.goToBed(now.minusMinutes(7 * 60 + 40))
            repo.askWake()
        }
        rule.waitForIdle()
        shot("34_good_morning")
    }

    @Test fun renderScreens() {
        seed()
        shot("01_home")
        tap("Прогресс")
        rule.waitUntil(5000) { rule.onAllNodesWithText("в среднем 0").fetchSemanticsNodes().isEmpty() }
        shot("05_progress")
        tap("30 дн.")
        shot("06_progress30")
        tap("Коуч")
        shot("07_coach")
        tap("Настройки")
        shot("08_settings")
        tap("ИИ-модели")
        shot("09_ai")
        rule.onNodeWithContentDescription("Назад").performClick()
        tap("Профиль и цели")
        shot("10_profile")
    }
}

private const val SAMPLE_GYM = """Тренировка А
3 Жим лежа + 3 Тяга блока

ТРЕНИРОВКА А
Жим лежа:
20.11.26 80кг: 8 и 7 и 5
24.11.26 80кг: 8 и 8 и 6

Тяга блока:
24.11.26 65кг: 10 и 8 и 6"""
