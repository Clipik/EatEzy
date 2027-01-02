package app.eatezy.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.eatezy.data.ConnectState

private const val CONNECT_PAGE = "https://decadans.com/connect/eatezy"

/** The site's page that signs the user up and sends them back with a code; no keys to copy. */
fun openConnectPage(context: Context) = openPage(context, "$CONNECT_PAGE?from=app")

private fun openTopUp(context: Context) = openPage(context, "$CONNECT_PAGE?from=app&topup=1")

private fun openPage(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

/** Shows how connecting from the site goes, over whatever is on the screen. */
@Composable
fun ConnectHost() {
    val repo = LocalRepo.current
    val context = LocalContext.current
    val state by repo.connect.collectAsState()
    when (val s = state) {
        null -> {}
        is ConnectState.Busy -> ConnectDialog(t("Connecting…", "Подключаю…"), onDismiss = {}) {
            CircularProgressIndicator(Modifier.size(S.s24), color = C.text2, strokeWidth = 2.dp)
        }
        is ConnectState.Replace -> ConnectDialog(
            t("Connect again?", "Подключить заново?"), onDismiss = repo::closeConnect,
            text = t("Decadans is already connected. The app will switch to the account you opened on the site.",
                "Декаданс уже подключён. Приложение перейдёт на аккаунт, который открыт на сайте."),
            action = t("Connect", "Подключить"), onAction = { repo.confirmConnect(s.code) },
            second = t("Cancel", "Отмена"), onSecond = repo::closeConnect,
        )
        is ConnectState.Done -> ConnectDialog(
            t("AI is connected", "Нейросеть подключена"), onDismiss = repo::closeConnect,
            text = connectedText(s.balance, s.records),
            action = t("Start", "Начать"), onAction = repo::closeConnect,
            second = t("Top up", "Пополнить баланс"), onSecond = { repo.closeConnect(); openTopUp(context) },
        )
        is ConnectState.Failed -> ConnectDialog(
            t("Could not connect", "Не получилось подключить"), onDismiss = repo::closeConnect,
            text = s.reason ?: t("No connection. Check the internet and press the button on the site again.",
                "Нет связи. Проверьте интернет и ещё раз нажмите кнопку на сайте."),
            action = t("Back to the site", "Вернуться на сайт"), onAction = { repo.closeConnect(); openConnectPage(context) },
            second = t("Close", "Закрыть"), onSecond = repo::closeConnect,
        )
    }
}

fun connectedText(balance: Int, records: Int): String = when {
    balance <= 0 -> t("The balance is empty. Top it up to add food by photo.", "На балансе пока пусто. Пополните его, чтобы добавлять еду по фото.")
    records <= 0 -> t("You have $balance neurons on the balance.", "На балансе нейронов: $balance.")
    else -> t(
        "You have $balance neurons on the balance, enough for about $records foods. Photograph your plate and the calories will be counted.",
        "На балансе нейронов: $balance. Этого хватит примерно на $records записей питания. Сфотографируйте тарелку, и калории посчитаются сами.",
    )
}

@Composable
private fun ConnectDialog(
    title: String,
    onDismiss: () -> Unit,
    text: String? = null,
    action: String? = null,
    onAction: () -> Unit = {},
    second: String? = null,
    onSecond: () -> Unit = {},
    content: @Composable () -> Unit = {},
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = C.surface,
        title = { Text(title, style = T.h2) },
        text = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (text != null) Text(text, style = T.body)
                content()
            }
        },
        confirmButton = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(S.s6)) {
                if (action != null) PrimaryButton(action, Modifier.fillMaxWidth(), onClick = onAction)
                if (second != null) GhostButton(second, Modifier.fillMaxWidth(), onClick = onSecond)
            }
        },
    )
}
