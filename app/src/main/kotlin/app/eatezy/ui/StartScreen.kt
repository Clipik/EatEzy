package app.eatezy.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.eatezy.data.Prefs

/** Where a Decadans key is made. */
const val DECADANS_KEYS_URL = "https://decadans.com/?settings=api"

/** The same steps with screenshots, prices and fixes for common errors. Russian only. */
private const val GUIDE_URL = "https://decadans.com/guides/kalorii-po-foto-nejroset"

fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

/** The start screen is for a new user: once it is closed, or any AI is set up, it does not come back. */
fun needsStart(p: Prefs) = !p.startSeen && p.ai.chain.isEmpty() && p.ai.connected.isEmpty()

/** First launch: how to connect AI, because photos do not work without it. */
@Composable
fun StartScreen(onSetUp: () -> Unit, onSkip: () -> Unit) {
    val context = LocalContext.current
    BackHandler(onBack = onSkip)
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = S.s24)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = S.s36, bottom = S.s18)) {
            Text(t("Calories from a photo", "Калории по фото"), style = T.h1)
            Spacer(Modifier.height(S.s6))
            Text(
                t("Take a photo of your plate and AI fills in calories, protein, fat and carbs.",
                    "Сфотографируйте тарелку, и нейросеть сама запишет калории, белки, жиры и углеводы."),
                style = T.body.copy(color = C.text2),
            )
            Spacer(Modifier.height(S.s24))
            Text(
                t("It connects in one tap: the site opens, you sign in and come back here. New accounts get a gift to start with.",
                    "Она подключается одной кнопкой: откроется сайт, вы войдёте и вернётесь сюда. За новый аккаунт дарим запас на первые записи."),
                style = T.body.copy(color = C.text2),
            )
            Spacer(Modifier.height(S.s12))
            Text(
                t("The site is Decadans, a paid service by the author of EatEzy, no subscription.",
                    "Сайт называется Декаданс. Это платный сервис автора EatEzy, без подписки."),
                style = T.small,
            )
        }
        PrimaryButton(t("Connect AI", "Подключить нейросеть"), Modifier.fillMaxWidth()) { openConnectPage(context) }
        Box(Modifier.fillMaxWidth().clickable(onClick = onSetUp).padding(S.s12), contentAlignment = Alignment.Center) {
            Text(t("I have my own key", "У меня есть свой ключ"), style = T.body.copy(color = C.text2))
        }
        Box(Modifier.fillMaxWidth().clickable(onClick = onSkip).padding(S.s18), contentAlignment = Alignment.Center) {
            Text(t("Later", "Позже"), style = T.bodyBold.copy(color = C.text2))
        }
    }
}

/** The steps by hand, for those who paste a key, shown from the AI models page. */
@Composable
fun AiGuide() {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(S.s18)) {
        Step(1, t("Get a key", "Получите ключ"),
            t("In Decadans open Settings → API, create a key and copy it. It starts with fai- and is shown once.",
                "В Декадансе откройте «Настройки» → «API», создайте ключ и скопируйте его. Он начинается с fai- и показывается один раз."),
        ) {
            Spacer(Modifier.height(S.s12))
            GhostButton(t("Open Decadans", "Открыть Декаданс")) { openUrl(context, DECADANS_KEYS_URL) }
            Spacer(Modifier.height(S.s6))
            Text(
                t("A paid service by the author of EatEzy. OpenRouter and Google Gemini keys work too.",
                    "Это платный сервис автора EatEzy. Подойдёт и ключ OpenRouter или Google Gemini."),
                style = T.small,
            )
        }
        Step(2, t("Paste it into EatEzy", "Вставьте его в EatEzy"),
            t("Settings → AI models, the Decadans field. Tap the check mark to save.",
                "«Настройки» → «ИИ-модели», поле «Декаданс». Чтобы сохранить, нажмите галочку."))
        Step(3, t("Add a model", "Добавьте модель"),
            t("Under food recognition models tap Add model. The cheapest ones are at the top and are enough for food. Then tap Test.",
                "В блоке «Модели для распознавания еды» нажмите «Добавить». Дешёвые стоят сверху, для еды их хватает. Затем нажмите «Проверить»."))
        Step(4, t("Take a photo of your food", "Сфотографируйте еду"),
            t("On the home screen tap + and Photo. Shoot from above and write what the photo does not show: “fried in oil”, “300 g”.",
                "На главной нажмите «+», затем «Фото». Снимайте сверху и подпишите то, чего не видно: «жарил на масле», «порция 300 г»."))
        if (Lang.current == "ru") Text(
            "Инструкция с картинками и ценами →",
            style = T.bodyBold,
            modifier = Modifier.clickable { openUrl(context, GUIDE_URL) }.padding(vertical = S.s12),
        )
    }
}

@Composable
private fun Step(number: Int, title: String, text: String, extra: @Composable () -> Unit = {}) {
    Row {
        Box(Modifier.size(S.s24).clip(CircleShape).background(C.selected), contentAlignment = Alignment.Center) {
            Text("$number", style = T.smallBold.copy(color = C.text))
        }
        Spacer(Modifier.width(S.s12))
        Column(Modifier.weight(1f).padding(top = 3.dp)) {
            Text(title, style = T.bodyBold)
            Spacer(Modifier.height(2.dp))
            Text(text, style = T.body.copy(color = C.text2))
            extra()
        }
    }
}
