package app.eatezy

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.eatezy.data.SleepEntry
import app.eatezy.data.nightOf
import app.eatezy.ui.SleepEditDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** "+ Log" on a day whose night is already logged: its own times are shown and corrected. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "en-w393dp-h851dp-420dpi")
class SleepLogDialogTest {
    @get:Rule val rule = createComposeRule()

    private val day = LocalDate.now().minusDays(3)
    // In bed after midnight; the usual times (01:30 and 09:30) are different on purpose.
    private val late = SleepEntry(id = "late", bed = day.atTime(3, 20), wake = day.atTime(11, 45), source = "button", kind = "night")
    private val before = SleepEntry(id = "before", bed = day.minusDays(2).atTime(23, 40), wake = day.minusDays(1).atTime(7, 50), kind = "night")
    private var saved: SleepEntry? = null

    private fun open() = rule.setContent {
        SleepEditDialog(
            late, LocalTime.of(1, 30), onDismiss = {}, onDelete = null, onSave = { saved = it },
            lastDay = day, usualWakeT = LocalTime.of(9, 30), nightOn = { nightOf(listOf(late, before), it) },
        )
    }

    private fun shown(time: String) = rule.onAllNodesWithText("$time ·", substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun desc(en: String) = rule.onNodeWithContentDescription(en).performClick()
    private fun save() = rule.onNodeWithText("Save").performClick()

    @Test fun showsTheLoggedTimesAndSavesOverTheSameNight() {
        open()
        assertTrue(shown("03:20") && shown("11:45"))
        save()
        assertEquals(late, saved)
    }

    @Test fun anotherDayShowsItsOwnNight() {
        open()
        desc("Earlier day")
        assertTrue(shown("23:40") && shown("07:50"))
        // Nothing logged there: only now the usual times.
        desc("Earlier day")
        assertTrue(shown("01:30") && shown("09:30"))
        desc("Later day")
        save()
        assertEquals(before, saved)
    }

    @Test fun atBedtimeTheBedtimeIsNowAndTheWakeUpIsOpen() {
        val tonight = SleepEntry(bed = LocalDateTime.now(), wake = null, kind = "night").date
        rule.setContent {
            SleepEditDialog(
                null, LocalTime.now().minusHours(2), onDismiss = {}, onDelete = null, onSave = { saved = it },
                lastDay = tonight, usualWakeT = LocalTime.of(9, 30), nightOn = { null }, tonight = tonight,
            )
        }
        // Away and back, through a nap as well: still the current time.
        desc("Earlier day")
        desc("Later day")
        rule.onNodeWithText("Nap").performClick()
        rule.onNodeWithText("Night").performClick()
        save()
        assertTrue(Duration.between(saved!!.bed, LocalDateTime.now()).toMinutes() in 0..2)
        assertEquals(null, saved!!.wake)
        assertEquals(tonight, saved!!.date)
    }

    @Test fun aNapDoesNotOverwriteTheNight() {
        open()
        rule.onNodeWithText("Nap").performClick()
        save()
        assertEquals("nap", saved!!.kind)
        assertNotEquals("late", saved!!.id)
        rule.onNodeWithText("Night").performClick()
        assertTrue(shown("03:20") && shown("11:45"))
    }

    @Test fun aNapStillGoingIsFinishedNotDuplicated() {
        val going = SleepEntry(id = "going", bed = LocalDateTime.now().minusMinutes(1), wake = null, kind = "nap")
        rule.setContent {
            SleepEditDialog(
                going, LocalTime.of(1, 30), onDismiss = {}, onDelete = null, onSave = { saved = it },
                lastDay = day, usualWakeT = LocalTime.of(9, 30), nightOn = { nightOf(listOf(late, before), it) }, napGoing = going,
            )
        }
        // Through the night and through another day: still the same nap.
        rule.onNodeWithText("Night").performClick()
        rule.onNodeWithText("Nap").performClick()
        desc("Earlier day")
        save()
        assertNotEquals("going", saved!!.id)
        desc("Later day")
        save()
        assertEquals(going, saved)
    }
}
