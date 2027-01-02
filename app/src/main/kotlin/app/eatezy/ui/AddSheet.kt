package app.eatezy.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.eatezy.data.FoodEntry
import app.eatezy.data.Prefs
import app.eatezy.data.fmt
import com.composables.icons.lucide.Camera
import com.composables.icons.lucide.Heart
import com.composables.icons.lucide.History
import com.composables.icons.lucide.Image
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Pencil
import com.composables.icons.lucide.Plus
import com.composables.icons.lucide.Repeat
import com.composables.icons.lucide.ScanBarcode
import com.composables.icons.lucide.Send
import com.composables.icons.lucide.X
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate

/** Camera output goes to the app cache; the repository copies a smaller version into its own files. */
fun newShotUri(context: android.content.Context): Uri {
    val dir = File(context.cacheDir, "shots").apply { mkdirs() }
    val file = File(dir, "shot_${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(context, context.packageName + ".files", file)
}

/**
 * The + button and what it opens, stacked right above it so the thumb reaches everything.
 * Step one is only "what": new food (photo, gallery, barcode, text) or repeat; lists come after.
 */
@Composable
fun BoxScope.AddMenu(p: Prefs, date: LocalDate, open: Boolean, onToggle: (Boolean) -> Unit) {
    val repo = LocalRepo.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var shotUri by rememberSaveable { mutableStateOf<String?>(null) }
    // Photos waiting in the draft sheet, newline-joined so they survive the trip to the camera app.
    var draftRaw by rememberSaveable { mutableStateOf("") }
    var caption by rememberSaveable { mutableStateOf("") }
    val drafts = draftRaw.lines().filter { it.isNotEmpty() }
    fun addDrafts(uris: List<String>) { draftRaw = (draftRaw.lines().filter { it.isNotEmpty() } + uris).distinct().take(MaxPhotos).joinToString(NL) }
    var describing by remember { mutableStateOf(false) }
    var repeating by remember { mutableStateOf(false) }
    val noModel = p.ai.chain.isEmpty()

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        shotUri?.let { if (ok) addDrafts(listOf(it)) }
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MaxPhotos)) { uris ->
        addDrafts(uris.map { it.toString() })
    }
    fun shoot() {
        val u = newShotUri(context)
        shotUri = u.toString()
        camera.launch(u)
    }
    fun pick() = gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    fun needsAi(action: () -> Unit) {
        onToggle(false)
        if (noModel) nav.open(Route.Page("ai")) else action()
    }

    AnimatedVisibility(open, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.matchParentSize()) {
        Box(
            Modifier.fillMaxSize().background(C.bg.copy(alpha = 0.8f))
                .clickable(remember { MutableInteractionSource() }, indication = null) { onToggle(false) },
        )
    }

    Column(
        Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(end = S.s24, bottom = BottomSpace),
        horizontalAlignment = Alignment.End,
    ) {
        AnimatedVisibility(open, enter = fadeIn() + slideInVertically { it / 4 }, exit = fadeOut() + slideOutVertically { it / 4 }) {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(S.s12)) {
                MenuItem(Lucide.Repeat, t("Repeat", "Повторить")) { onToggle(false); repeating = true }
                Spacer(Modifier.height(S.s6))
                if (noModel) Text(t("Connect the AI first", "Сначала подключите нейросеть"), style = T.small.copy(color = C.warn))
                MenuItem(Lucide.Pencil, t("Describe", "Описать")) { needsAi { describing = true } }
                MenuItem(Lucide.ScanBarcode, t("Barcode", "Штрихкод")) { onToggle(false); nav.open(Route.Scan(date)) }
                MenuItem(Lucide.Image, t("Gallery", "Галерея")) {
                    needsAi { pick() }
                }
                MenuItem(Lucide.Camera, t("Photo", "Фото"), primary = true) { needsAi { shoot() } }
                Spacer(Modifier.height(S.s6))
            }
        }
        val angle by animateFloatAsState(if (open) 45f else 0f, label = "fab")
        Box(
            Modifier.size(S.s60).clip(CircleShape).background(if (open) C.surface2 else C.accent).clickable { onToggle(!open) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Lucide.Plus, t("Add food", "Добавить еду"), tint = C.text, modifier = Modifier.size(S.s24 + 4.dp).rotate(angle))
        }
    }

    if (drafts.isNotEmpty()) PhotoDraftSheet(
        photos = drafts,
        caption = caption,
        onCaption = { caption = it },
        onRemove = { u -> draftRaw = (drafts - u).joinToString(NL) },
        onCamera = ::shoot,
        onGallery = ::pick,
        onClose = { draftRaw = ""; caption = "" },
        onSend = {
            val uris = drafts.map(Uri::parse)
            val note = caption.trim()
            scope.launch { repo.logPhotos(date, uris, note) }
            draftRaw = ""; caption = ""
        },
    )
    if (describing) DescribeSheet(onClose = { describing = false }) { text -> scope.launch { repo.logText(date, text) } }
    if (repeating) RepeatSheet(onClose = { repeating = false }) { e -> scope.launch { repo.relog(e, date) } }
}

@Composable
private fun MenuItem(icon: ImageVector, label: String, primary: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.clip(CircleShape).clickable(onClick = onClick).padding(start = S.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = T.bodyBold)
        Spacer(Modifier.width(S.s12))
        Box(
            Modifier.size(S.s48).clip(CircleShape).background(if (primary) C.accent else C.surface2),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, label, tint = C.text, modifier = Modifier.size(S.s18 + 2.dp)) }
        Spacer(Modifier.width(6.dp))
    }
}

/** How many photos one meal can have; each goes to the AI, so keep the request small. */
private const val MaxPhotos = 6
private const val NL = "\n"

/** Photos of one meal before they are sent: add more, drop some, write a caption. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhotoDraftSheet(
    photos: List<String>,
    caption: String,
    onCaption: (String) -> Unit,
    onRemove: (String) -> Unit,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onClose: () -> Unit,
    onSend: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = C.surface) {
        Column(Modifier.navigationBarsPadding().imePadding().padding(bottom = S.s18)) {
            Text(
                t("Photos", "Фото") + " · ${photos.size}/$MaxPhotos",
                style = T.h2, modifier = Modifier.padding(horizontal = S.s18),
            )
            Spacer(Modifier.height(S.s12))
            LazyRow(
                contentPadding = PaddingValues(horizontal = S.s18),
                horizontalArrangement = Arrangement.spacedBy(S.s6),
            ) {
                items(photos, key = { it }) { u ->
                    Box(Modifier.size(96.dp).clip(RoundedCornerShape(S.radiusSmall)).background(C.surface2)) {
                        AsyncImage(Uri.parse(u), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        RoundIcon(
                            Lucide.X, t("Remove", "Убрать"), Modifier.align(Alignment.TopEnd).padding(4.dp),
                            size = S.s24 + 4.dp, bg = C.bg.copy(alpha = 0.7f),
                        ) { onRemove(u) }
                    }
                }
                if (photos.size < MaxPhotos) item {
                    Column(verticalArrangement = Arrangement.spacedBy(S.s6)) {
                        AddTile(Lucide.Camera, t("Take another photo", "Сделать ещё фото"), onCamera)
                        AddTile(Lucide.Image, t("Add from gallery", "Добавить из галереи"), onGallery)
                    }
                }
            }
            Spacer(Modifier.height(S.s12))
            Row(Modifier.padding(horizontal = S.s18), verticalAlignment = Alignment.Bottom) {
                Field(
                    caption, onCaption, Modifier.weight(1f),
                    placeholder = t("Caption: what it is, how much, how it was cooked", "Подпись: что это, сколько, как готовили"),
                    singleLine = false, minLines = 2,
                )
                Spacer(Modifier.width(S.s6))
                RoundIcon(Lucide.Send, t("Send", "Отправить"), bg = C.accent, onClick = onSend)
            }
        }
    }
}

@Composable
private fun AddTile(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(96.dp, 45.dp).clip(RoundedCornerShape(S.radiusSmall)).background(C.surface2).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = C.text, modifier = Modifier.size(S.s18 + 2.dp)) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DescribeSheet(onClose: () -> Unit, onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = C.surface) {
        Column(Modifier.navigationBarsPadding().imePadding().padding(horizontal = S.s18).padding(bottom = S.s18)) {
            Text(t("What did you eat?", "Что вы съели?"), style = T.h2)
            Spacer(Modifier.height(S.s12))
            Row(verticalAlignment = Alignment.Bottom) {
                Field(
                    text, { text = it }, Modifier.weight(1f),
                    placeholder = t("2 eggs, toast with butter, coffee with milk", "2 яйца, тост с маслом, кофе с молоком"),
                    singleLine = false, minLines = 2,
                )
                Spacer(Modifier.width(S.s6))
                RoundIcon(Lucide.Send, t("Send", "Отправить"), bg = if (text.isBlank()) C.surface2 else C.accent) {
                    if (text.isNotBlank()) { onSend(text.trim()); onClose() }
                }
            }
        }
    }
}

/**
 * Takes the scroll a list has no room for, so pulling the list past its top does not drag the sheet
 * around it and close it. The sheet still closes by its handle, its header or a tap outside.
 */
private val KeepScrollInList = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = available
    override suspend fun onPostFling(consumed: Velocity, available: Velocity) = available
}

/**
 * Foods logged before: search on top, the list right under it, the tabs at the bottom next to the
 * thumb. The list is the whole diary, not a "last N" cut, so anything ever eaten can be found
 * and repeated.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RepeatSheet(onClose: () -> Unit, onPick: (FoodEntry) -> Unit) {
    val repo = LocalRepo.current
    var list by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = C.surface) {
        Column(Modifier.navigationBarsPadding().imePadding().padding(horizontal = S.s18).padding(bottom = S.s12)) {
            Text(t("Repeat", "Повторить"), style = T.h2)
            Spacer(Modifier.height(S.s12))
            Field(
                query, { query = it }, Modifier.fillMaxWidth(),
                placeholder = t("Search logged food", "Поиск по записанной еде"),
            )
            Spacer(Modifier.height(S.s6))
            val flow = remember(list) { listOf(repo.recents, repo.frequent, repo.favorites)[list] }
            val foods by flow.collectAsState(initial = emptyList())
            // Matching is done here, not in SQL: SQLite's NOCASE folds ASCII only, so "Плов" would not find "плов".
            val shown = remember(foods, query) { searchFoods(foods, query) }
            if (shown.isEmpty()) Text(
                when {
                    query.isNotBlank() -> t("Nothing found", "Ничего не найдено")
                    list == 2 -> t("Mark foods with ♥ to see them here", "Отмечайте блюда ♥, чтобы они появились здесь")
                    list == 1 -> t("Foods you eat often will show up here", "Здесь появятся блюда, которые вы едите часто")
                    else -> t("Nothing yet", "Пока пусто")
                },
                style = T.small, modifier = Modifier.padding(vertical = S.s24),
            )
            // Takes what is left of the sheet with the keyboard open, so the field and the tabs stay put.
            // Every query and tab starts at the top. No item keys: with them the list stays at the row that
            // was first before, and better matches that appear above it are out of sight.
            val scroll = remember(list, query) { LazyListState() }
            LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 420.dp).nestedScroll(KeepScrollInList), state = scroll) {
                items(shown) { e -> RelogRow(e) { onPick(e); onClose() } }
            }
            Spacer(Modifier.height(S.s12))
            Row(horizontalArrangement = Arrangement.spacedBy(S.s6)) {
                Chip(t("Recent", "Недавние"), list == 0, { list = 0 }, Lucide.History)
                Chip(t("Frequent", "Частые"), list == 1, { list = 1 }, Lucide.Repeat)
                Chip(t("Favorites", "Избранное"), list == 2, { list = 2 }, Lucide.Heart)
            }
        }
    }
}

/**
 * Foods whose name contains [query], whatever the case (any script, unlike SQL's NOCASE that folds
 * ASCII only). Prefix hits go first; the rest keep their order, so newest-first stays newest-first.
 */
fun searchFoods(foods: List<FoodEntry>, query: String): List<FoodEntry> {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return foods
    return foods.filter { q in it.name.lowercase() }.sortedBy { if (it.name.lowercase().startsWith(q)) 0 else 1 }
}

@Composable
private fun RelogRow(e: FoodEntry, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(S.radiusSmall)).clickable(onClick = onClick).padding(vertical = S.s6),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FoodThumb(e, Modifier.size(S.s36))
        Spacer(Modifier.width(S.s12))
        Column(Modifier.weight(1f)) {
            Text(e.name, style = T.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${e.kcal.fmt(0)} ${unitLabel("kcal")} · ${e.grams.fmt(0)} ${unitLabel("g")}", style = T.small)
        }
        Icon(Lucide.Plus, null, tint = C.text2, modifier = Modifier.size(S.s18))
    }
}
