package app.eatezy

import android.Manifest
import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.eatezy.data.Prefs
import app.eatezy.ui.LocalNav
import app.eatezy.ui.LocalRepo
import app.eatezy.ui.Nav
import app.eatezy.ui.SettingsScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Settings say "notifications are off" only while they really are off. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "en-w393dp-h851dp-420dpi")
class NotificationHintTest {
    @get:Rule val rule = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<App>()
    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry(this)
    }

    private fun allow(on: Boolean) = shadowOf(app as Application).run {
        if (on) grantPermissions(Manifest.permission.POST_NOTIFICATIONS) else denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun open() {
        rule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        rule.setContent {
            CompositionLocalProvider(LocalRepo provides app.repository, LocalNav provides Nav(), LocalLifecycleOwner provides owner) {
                SettingsScreen(Prefs())
            }
        }
    }

    private fun hintShown(): Boolean {
        rule.waitForIdle()
        return rule.onAllNodesWithText("Notifications are off", substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun noHintWhenAllowed() {
        allow(true)
        open()
        assertEquals(false, hintShown())
    }

    @Test fun hintGoesAwayAfterAllowingInSystemSettings() {
        allow(false)
        open()
        assertEquals(true, hintShown())
        rule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.STARTED }
        allow(true)
        rule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        assertEquals(false, hintShown())
    }
}
