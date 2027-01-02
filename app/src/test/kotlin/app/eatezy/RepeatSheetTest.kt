package app.eatezy

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.eatezy.data.FoodEntry
import app.eatezy.data.Meal
import app.eatezy.data.SleepEntry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** The "Repeat" search: results start at the best match, and scrolling back to it keeps the sheet open. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "ru-w393dp-h851dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RepeatSheetTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val list = hasScrollToIndexAction() and hasAnyDescendant(hasText("200 ккал", substring = true))
    private val placeholder = "Поиск по записанной еде"

    /** Newest first: 15 dishes with cheese somewhere in the name, then 15 that start with it. */
    private fun open() {
        val repo = ApplicationProvider.getApplicationContext<App>().repository
        runBlocking {
            repo.settings.update { it.copy(language = "ru", startSeen = true) }
            // Without a night for this morning the "Good morning" dialog covers the screen.
            val now = LocalDateTime.now().withSecond(0).withNano(0)
            repo.saveSleep(SleepEntry(bed = now.minusHours(8), wake = now, kind = "night"))
            for (i in 0 until 30) repo.save(
                FoodEntry(
                    id = "f$i", date = LocalDate.now().minusDays(i + 1L), time = LocalTime.NOON, meal = Meal.LUNCH,
                    name = if (i < 15) "Омлет с сыром $i" else "Сыр $i",
                    grams = 100.0, kcal = 200.0, protein = 10.0, carbs = 5.0, fat = 15.0, createdAt = 1_000_000L - i,
                ),
            )
        }
        rule.onNodeWithContentDescription("Добавить еду").performClick()
        rule.onNodeWithText("Повторить").performClick()
        rule.waitForIdle()
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Омлет с сыром 0").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun resultsStartAtTheBestMatch() {
        open()
        rule.onNode(hasSetTextAction()).performTextInput("сыр")
        rule.waitForIdle()
        rule.onNodeWithText("Сыр 15").assertIsDisplayed()
    }

    @Test fun aScrolledListGoesBackToTheTopOnANewQuery() {
        open()
        rule.onNode(list).performTouchInput { swipeUp() }
        rule.onNode(hasSetTextAction()).performTextInput("омлет")
        rule.waitForIdle()
        rule.onNodeWithText("Омлет с сыром 0").assertIsDisplayed()
    }

    @Test fun pullingTheListPastItsTopKeepsTheSheetOpen() {
        open()
        rule.onNode(list).performTouchInput { swipeUp() }
        repeat(4) { rule.onNode(list).performTouchInput { swipeDown(durationMillis = 80) } }
        rule.waitForIdle()
        rule.onNodeWithText(placeholder).assertIsDisplayed()
        rule.onNodeWithText("Омлет с сыром 0").assertIsDisplayed()
    }

    @Test fun pullingTheHeaderStillClosesTheSheet() {
        open()
        rule.onNodeWithText(placeholder).performTouchInput { swipeDown(startY = 0f, endY = 1500f, durationMillis = 150) }
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithText(placeholder).fetchSemanticsNodes().size)
    }
}
