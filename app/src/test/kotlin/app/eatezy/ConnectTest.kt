package app.eatezy

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.eatezy.data.AiConfig
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The "Connect" button on the site: the link opens the app, and the AI works without copying a key. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "ru-w393dp-h851dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConnectTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val repo get() = ApplicationProvider.getApplicationContext<App>().repository

    /** Settings outlive a test. */
    @Before fun forgetTheKey() = runBlocking { repo.settings.update { it.copy(ai = AiConfig()) } }

    private fun link(code: String) = Intent(Intent.ACTION_VIEW, Uri.parse("eatezy://connect?code=$code"))
        .addCategory(Intent.CATEGORY_BROWSABLE)

    private fun open(code: String) = rule.runOnUiThread { rule.activity.onNewIntent(link(code)) }

    private fun await(text: String) =
        rule.waitUntil(10_000) { rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun shot(name: String) {
        rule.waitForIdle()
        val dir = File("build/screens").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use {
            rule.onNode(isDialog()).captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun theLinkBelongsToThisApp() {
        val found = rule.activity.packageManager.resolveActivity(link("X").setPackage(rule.activity.packageName), 0)
        assertEquals(MainActivity::class.java.name, found?.activityInfo?.name)
    }

    @Test fun connectsAndOffersATopUp() = MockWebServer().use { server ->
        server.enqueue(MockResponse().setBody("""{"key":"fai-1","model":{"id":"anthropic/claude-haiku-5.5","name":"Claude Haiku 5.5"},"balance":150,"records":520}"""))
        repo.ai.decadansBase = server.url("").toString().trimEnd('/')
        open("ABCD-EFGH")
        await("хватит примерно на 520 записей питания")
        shot("connect_done")
        val ai = runBlocking { repo.settings.now().ai }
        assertEquals("fai-1", ai.decadansKey)
        assertEquals("anthropic/claude-haiku-5.5", ai.chain.single().id)

        rule.onNodeWithText("Пополнить баланс").performClick()
        rule.waitForIdle()
        assertEquals("https://decadans.com/connect/eatezy?from=app&topup=1", shadowOf(rule.activity).nextStartedActivity.dataString)
    }

    @Test fun aKeyThatIsThereIsReplacedOnlyAfterAYes() = MockWebServer().use { server ->
        repo.ai.decadansBase = server.url("").toString().trimEnd('/')
        runBlocking { repo.settings.update { it.copy(ai = it.ai.copy(decadansKey = "fai-old")) } }
        open("ABCD-EFGH")
        await("Подключить заново?")
        assertEquals(0, server.requestCount)
        rule.onNodeWithText("Отмена").performClick()
        assertEquals("fai-old", runBlocking { repo.settings.now().ai.decadansKey })

        server.enqueue(MockResponse().setResponseCode(410).setBody("""{"error":"Ссылка устарела. Вернитесь на сайт и нажмите «Подключить» ещё раз"}"""))
        open("ABCD-EFGH")
        await("Подключить заново?")
        rule.onNodeWithText("Подключить").performClick()
        await("Ссылка устарела")
        shot("connect_failed")
        assertTrue(runBlocking { repo.settings.now().ai.decadansKey } == "fai-old")
    }
}
