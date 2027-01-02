package app.eatezy.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import app.eatezy.ai.AiClient
import app.eatezy.ai.AiException
import app.eatezy.ai.DECADANS
import app.eatezy.ai.GEMINI
import app.eatezy.ai.Msg
import app.eatezy.ai.OpenFoodFacts
import app.eatezy.ai.Product
import app.eatezy.ai.recognizeFood
import app.eatezy.ai.withFallbacks
import app.eatezy.health.Health
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import androidx.room.withTransaction
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale

/** Starts a coach message that is an error, not an answer. */
const val ERROR_MARK = "⚠️ "

private const val MODEL_TTL_MS = 3L * 24 * 3600 * 1000

sealed interface ConnectState {
    /** There is a Decadans key already: replace it? */
    data class Replace(val code: String) : ConnectState
    data object Busy : ConnectState
    /** [records] is how many foods the [balance] is enough for, 0 when unknown. */
    data class Done(val balance: Int, val records: Int) : ConnectState
    /** [reason] comes from the site; null means there was no connection. */
    data class Failed(val reason: String?) : ConnectState
}

class Repository(private val context: Context, val db: Db, val settings: Settings, val health: Health) {
    val ai = AiClient()
    val off = OpenFoodFacts()
    val gym = GymRepo(context, db, settings, ai)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ---------- entries ----------

    fun day(date: LocalDate): Flow<List<FoodEntry>> = db.entries().day(date.toString()).map { it.map(EntryRow::toEntry) }
    fun range(from: LocalDate, to: LocalDate): Flow<List<FoodEntry>> =
        db.entries().range(from.toString(), to.toString()).map { it.map(EntryRow::toEntry) }
    fun watch(id: String): Flow<FoodEntry?> = db.entries().watch(id).map { it?.toEntry() }
    val favorites: Flow<List<FoodEntry>> = db.entries().favorites().map { it.map(EntryRow::toEntry) }

    /** Distinct foods ever logged, newest first: nothing is cut off, so the search covers the whole diary. */
    val recents: Flow<List<FoodEntry>> = db.entries().history().map { rows ->
        rows.map(EntryRow::toEntry).distinctBy { it.name.lowercase() }
    }

    /** Foods eaten more than once, most frequent first; ties keep the newest-first order. */
    val frequent: Flow<List<FoodEntry>> = db.entries().history().map { rows ->
        rows.map(EntryRow::toEntry).groupBy { it.name.lowercase() }
            .filterValues { it.size > 1 }
            .entries.sortedByDescending { it.value.size }
            .map { it.value.first() }
    }

    suspend fun get(id: String): FoodEntry? = db.entries().get(id)?.toEntry()
    suspend fun save(e: FoodEntry) = db.entries().put(e.toRow())
    suspend fun delete(id: String) {
        get(id)?.let { e -> photoFiles(e.photo).forEach { it.delete() } }
        db.entries().delete(id)
    }

    suspend fun relog(e: FoodEntry, date: LocalDate) = save(e.copyTo(date, nowOn(date)))

    /** Current clock time; a past day gets it too, so the meal is guessed the same way. */
    private fun nowOn(@Suppress("unused") date: LocalDate): LocalTime = LocalTime.now().withSecond(0).withNano(0)

    // ---------- AI logging ----------

    /** Logs right away as "recognizing…" and fills in the entry when the AI answers. */
    suspend fun logPhoto(date: LocalDate, uri: Uri, note: String = "", barcode: String? = null): String =
        logPhotos(date, listOf(uri), note, barcode)

    /**
     * Several photos of one meal become one entry; all of them go to the AI together.
     * The first is the entry's photo, the rest sit next to it as `<id>_2.jpg`, `<id>_3.jpg`…
     */
    suspend fun logPhotos(date: LocalDate, uris: List<Uri>, note: String = "", barcode: String? = null): String {
        val time = nowOn(date)
        val id = java.util.UUID.randomUUID().toString()
        val photo = withContext(Dispatchers.IO) {
            val jpegs = uris.mapNotNull { readPhoto(it) }
            jpegs.mapIndexed { i, jpeg -> storePhoto(jpeg, if (i == 0) id else "${id}_${i + 1}") }.firstOrNull()
        }
        val pending = FoodEntry(
            id = id, date = date, time = time, meal = Meal.at(time), name = "", grams = 0.0, kcal = 0.0,
            protein = 0.0, carbs = 0.0, fat = 0.0, photo = photo?.path, note = note, status = EntryStatus.PENDING,
        )
        save(pending)
        recognize(id, note, barcode)
        return id
    }

    suspend fun logText(date: LocalDate, text: String): String {
        val time = nowOn(date)
        val e = FoodEntry(
            date = date, time = time, meal = Meal.at(time), name = "", grams = 0.0, kcal = 0.0, protein = 0.0,
            carbs = 0.0, fat = 0.0, note = text, status = EntryStatus.PENDING,
        )
        save(e)
        recognize(e.id, text, null)
        return e.id
    }

    /** Run the AI again, optionally with a new hint, keeping date, time and meal. */
    suspend fun reprocess(id: String, note: String) {
        val e = get(id) ?: return
        save(e.copy(note = note, status = EntryStatus.PENDING, error = null))
        recognize(id, note, null)
    }

    private val _recognizing = MutableStateFlow(0)

    /** How many entries the AI is working on; [RecognizeService] runs while it is above zero. */
    val recognizing: StateFlow<Int> = _recognizing

    /** Entries left "recognizing…" when the process died: start them again. */
    fun resumePending() {
        scope.launch {
            db.entries().pending().map(EntryRow::toEntry).forEach { recognize(it.id, it.note, null) }
            gym.resume()
            runCatching { gym.moveSupNotes() }
        }
    }

    private fun recognize(id: String, note: String, barcode: String?) {
        _recognizing.update { it + 1 }
        app.eatezy.RecognizeService.start(context)
        scope.launch {
            try {
                recognizeNow(id, note, barcode)
            } finally {
                _recognizing.update { it - 1 }
            }
        }
    }

    private suspend fun recognizeNow(id: String, note: String, barcode: String?) {
        val e = get(id) ?: return
        val prefs = settings.now()
        try {
            val images = photoFiles(e.photo).map { it.readBytes() }
            val guess = ai.recognizeFood(prefs.ai, language(prefs), note, images, barcode)
            val cur = get(id) ?: return
            save(
                cur.copy(name = guess.name, emoji = guess.emoji, source = "ai", status = EntryStatus.OK, error = null)
                    .copy(nutrients = emptyMap()).withIngredients(guess.ingredients),
            )
        } catch (ex: Exception) {
            if (ex is kotlinx.coroutines.CancellationException) throw ex
            val cur = get(id) ?: return
            save(cur.copy(status = EntryStatus.ERROR, error = ex.message ?: ex.toString()))
        }
    }

    /** Product from Open Food Facts, eaten in [grams]. */
    suspend fun logProduct(date: LocalDate, p: Product, grams: Double) {
        val time = nowOn(date)
        val base = FoodEntry(
            date = date, time = time, meal = Meal.at(time), name = p.name, emoji = "🛒", grams = 100.0,
            kcal = p.per100.kcal, protein = p.per100.protein, carbs = p.per100.carbs, fat = p.per100.fat,
            nutrients = p.per100.nutrients, source = "barcode", note = p.barcode,
        )
        save(base.withGrams(grams))
    }

    /** A food typed by the user inside an entry: one more ingredient guessed by the AI. */
    suspend fun guessIngredients(text: String): List<Ingredient> {
        val prefs = settings.now()
        return ai.recognizeFood(prefs.ai, language(prefs), text, emptyList()).ingredients
    }

    private fun readPhoto(uri: Uri): ByteArray? = runCatching {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }?.let { shrinkJpeg(it, 1280) }
    }.getOrNull()

    private fun storePhoto(jpeg: ByteArray, name: String): File {
        val dir = File(context.filesDir, "photos").apply { mkdirs() }
        return File(dir, "$name.jpg").apply { writeBytes(jpeg) }
    }

    // ---------- weights ----------

    val weights: Flow<List<WeightEntry>> = db.weights().all().map { rows -> rows.map { WeightEntry(it.id, LocalDate.parse(it.date), it.kg) } }

    suspend fun addWeight(date: LocalDate, kg: Double) {
        db.weights().put(WeightRow(java.util.UUID.randomUUID().toString(), date.toString(), kg))
        val latest = latestWeight() ?: kg
        settings.update { it.copy(profile = it.profile.copy(weightKg = latest)) }
        if (settings.now().healthConnect) health.writeWeight(date, kg)
    }

    suspend fun deleteWeight(id: String) = db.weights().delete(id)

    private suspend fun latestWeight(): Double? = db.weights().allOnce().maxByOrNull { it.date }?.kg

    // ---------- body measurements ----------

    val measures: Flow<List<MeasureEntry>> = db.measures().all().map { rows -> rows.mapNotNull { it.toEntry() } }

    suspend fun measuresOnce(): List<MeasureEntry> = db.measures().allOnce().mapNotNull { it.toEntry() }

    /** Typing saves on every key press: the lock keeps the saves in order. */
    private val measureLock = Mutex()

    private suspend fun <R> measuring(block: suspend () -> R): R = withContext(NonCancellable) { measureLock.withLock { block() } }

    /** The current value, kept in the history under today. 0 empties the field and drops today's record; older ones stay. */
    suspend fun setMeasure(m: Measure, cm: Double) = measuring {
        keepUndatedMeasures()
        val today = LocalDate.now().toString()
        if (cm > 0) db.measures().put(MeasureRow(today, m.key, cm)) else db.measures().delete(today, m.key)
        settings.update { it.copy(profile = it.profile.withMeasure(m, cm)) }
    }

    /** Deletes one record of the history; the profile goes back to the latest one left. */
    suspend fun deleteMeasure(e: MeasureEntry) = measuring {
        keepUndatedMeasures()
        db.measures().delete(e.date.toString(), e.measure.key)
        measuresToProfile(setOf(e.measure))
    }

    private suspend fun measuresToProfile(which: Set<Measure>) {
        val latest = measuresOnce().associate { it.measure to it.cm }
        settings.update { p -> p.copy(profile = which.fold(p.profile) { a, m -> a.withMeasure(m, latest[m] ?: 0.0) }) }
    }

    /** Version 1.0.30 kept only the current values, without a date: they become the first records, on the day it came out. */
    private suspend fun keepUndatedMeasures() {
        val have = measuresOnce().map { it.measure }.toSet()
        val date = minOf(LocalDate.now(), LocalDate.of(2027, 1, 2)).toString()
        for ((m, cm) in settings.now().profile.measured) if (m !in have) db.measures().put(MeasureRow(date, m.key, cm))
    }

    /** Weights from Health Connect that are not in the app yet. */
    suspend fun syncWeightsFromHealth() {
        if (!settings.now().healthConnect || !health.granted()) return
        val have = db.weights().allOnce().map { it.date }.toSet()
        health.weights(LocalDate.now().minusYears(1))
            .groupBy { it.first }.mapValues { it.value.last().second }
            .filterKeys { it.toString() !in have }
            .forEach { (d, kg) -> db.weights().put(WeightRow(java.util.UUID.randomUUID().toString(), d.toString(), kg)) }
        latestWeight()?.let { kg -> settings.update { it.copy(profile = it.profile.copy(weightKg = kg)) } }
    }

    // ---------- sleep ----------

    val sleep: Flow<List<SleepEntry>> = db.sleep().all().map { rows -> sleepEntries(rows) }

    /** Bedtime logged but no wake-up yet (the open main night). */
    val openSleep: Flow<SleepEntry?> =
        db.sleep().watchOpen().map { it?.toEntry()?.takeIf { e -> e.isMain && isFresh(e) } }

    private suspend fun openNight(): SleepEntry? =
        db.sleep().open()?.toEntry()?.takeIf { e -> e.isMain && isFresh(e) }

    suspend fun sleepOnce(): List<SleepEntry> = sleepEntries(db.sleep().allOnce())

    // ---------- connecting the AI from the site ----------

    private val _connect = MutableStateFlow<ConnectState?>(null)

    /** The dialog about connecting to Decadans, if any. */
    val connect: StateFlow<ConnectState?> = _connect

    /** A code came from the site. A key that is already there is replaced only after a yes. */
    fun offerConnect(code: String) {
        scope.launch {
            if (settings.now().ai.decadansKey.isBlank()) connect(code) else _connect.value = ConnectState.Replace(code)
        }
    }

    fun confirmConnect(code: String) {
        scope.launch { connect(code) }
    }

    fun closeConnect() { _connect.value = null }

    private suspend fun connect(code: String) {
        _connect.value = ConnectState.Busy
        _connect.value = try {
            val c = ai.connectDecadans(code)
            settings.update { it.copy(ai = it.ai.withDecadans(c.key, c.model)) }
            ConnectState.Done(c.balance, c.records)
        } catch (e: AiException) {
            ConnectState.Failed(e.message)
        } catch (_: java.io.IOException) {
            ConnectState.Failed(null)
        }
    }

    private val _wakePrompt = MutableStateFlow<SleepPrompt?>(null)

    /** The "Good morning" dialog to show, if any. */
    val wakePrompt: StateFlow<SleepPrompt?> = _wakePrompt

    /**
     * Saves a sleep. One main night per morning: a night saved for a morning that already has one
     * replaces it (the dialogs warn about that first). Naps never replace anything. Delete+put run
     * in one transaction, so the log can never be left without either. An invalid sleep (wake
     * before bed, future times, absurd length) throws instead of being stored.
     */
    suspend fun saveSleep(e: SleepEntry) {
        val now = java.time.LocalDateTime.now()
        sleepValidationError(e, now)?.let { throw IllegalArgumentException("sleep: $it") }
        val entry = e.withKind
        db.withTransaction {
            val all = sleepEntries(db.sleep().allOnce())
            if (entry.isMain)
                all.filter { it.id != entry.id && it.isMain && it.date == entry.date }
                    .forEach { db.sleep().delete(it.id) }
            db.sleep().put(entry.toRow())
        }
        settings.setWakeSnoozedUntil(0)
        sleepChanged()
    }

    suspend fun deleteSleep(id: String) { db.sleep().delete(id); sleepChanged() }

    /** "Going to sleep": opens the night (an open one is moved to the new time). */
    suspend fun goToBed(at: java.time.LocalDateTime, source: String = "button") {
        val open = openNight()
        saveSleep(
            SleepEntry(
                id = open?.id ?: java.util.UUID.randomUUID().toString(),
                bed = at, wake = null, source = source, kind = "night",
            )
        )
    }

    /** Woke up: closes the open night, or logs a new one. [bedSource] says where [bed] came from. */
    suspend fun wakeUp(wake: java.time.LocalDateTime, bed: java.time.LocalDateTime?, bedSource: String) {
        val open = openNight()
        val source = if (open != null && bed == open.bed) open.source else bedSource
        saveSleep(
            SleepEntry(
                id = open?.id ?: java.util.UUID.randomUUID().toString(),
                bed = bed, wake = wake, source = source, kind = "night",
            )
        )
        _wakePrompt.value = null
    }

    /** What the wake-up dialog starts with: the logged bedtime, else the usual one (last 7 nights). */
    suspend fun wakeDefaults(now: java.time.LocalDateTime = java.time.LocalDateTime.now()): SleepPrompt {
        openNight()?.let { return SleepPrompt(it.bed, it.source) }
        val usual = usualBed(sleepOnce()) ?: return SleepPrompt(null, "none")
        return SleepPrompt(bedBefore(usual, now), "usual")
    }

    /** Shows the wake-up dialog now (the morning notification, the "I woke up" row). */
    suspend fun askWake() {
        settings.setWakeAsked(System.currentTimeMillis())
        _wakePrompt.value = wakeDefaults()
    }

    /** Closes the dialog without saving and postpones the morning question until tomorrow. */
    suspend fun dismissWake() {
        _wakePrompt.value = null
        val until = java.time.LocalDate.now().plusDays(1).atStartOfDay()
        settings.setWakeSnoozedUntil(until.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())
    }

    /**
     * The app came to the screen. The morning question is due when [sleepState] says so and it was
     * not postponed\--a deterministic check on the log, not a guess from how long the app was away.
     * As a secondary trigger, coming back after hours away with no wake-up logged since then also
     * asks (the user may have slept past the usual wake-up).
     */
    suspend fun onAppShown(nowMs: Long = System.currentTimeMillis(), gapHours: Int = 6) {
        val last = settings.lastSeen()
        settings.setLastSeen(nowMs)
        val now = java.time.LocalDateTime.now()
        val nights = sleepOnce()
        val state = sleepState(nights, now)
        val snoozed = settings.wakeSnoozedUntil()
        val due = state == SleepState.NEED_WAKE && nowMs >= snoozed
        val gap = last > 0 && nowMs - last >= gapHours * 3600_000L
        val gapDue = gap && state != SleepState.FINISHED && state != SleepState.ASLEEP && nowMs >= snoozed &&
            (sleepOnce().mapNotNull { it.wake }.maxOrNull()?.isAfter(
                java.time.Instant.ofEpochMilli(last).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
            ) != true)
        if (due || gapDue) askWake()
    }

    suspend fun onAppHidden() = settings.setLastSeen(System.currentTimeMillis())

    private suspend fun sleepChanged() {
        app.eatezy.SleepReminders.schedule(context, this)
        app.eatezy.SleepReminders.cancelShown(context)
    }

    // ---------- coach ----------    // ---------- coach ----------

    val chat: Flow<List<ChatMessage>> = db.chat().all().map { rows -> rows.map { ChatMessage(it.id, it.fromUser, it.text, it.at) } }

    suspend fun clearChat() = db.chat().clear()

    suspend fun ask(text: String) {
        db.chat().put(ChatRow(0, true, text, System.currentTimeMillis()))
        val prefs = settings.now()
        // Failed answers ("⚠️ …") are shown in the chat but are not something the coach said.
        val history = db.chat().last(24).reversed()
            .filterNot { !it.fromUser && it.text.startsWith(ERROR_MARK) }
            .takeLast(16)
            .map { Msg(it.fromUser, it.text) }
        val answer = try {
            ai.withFallbacks(prefs.ai.forCoach(), coachPrompt(prefs), history, false) { it.trim() }
        } catch (e: AiException) {
            ERROR_MARK + (e.message ?: "error")
        }
        db.chat().put(ChatRow(0, false, answer, System.currentTimeMillis()))
    }

    private suspend fun coachPrompt(prefs: Prefs): String {
        val now = java.time.LocalDateTime.now().withSecond(0).withNano(0)
        val today = now.toLocalDate()
        val from = today.minusDays(13)
        val all = db.entries().rangeOnce(from.toString(), today.toString()).map(EntryRow::toEntry)
        val entries = all.filter { it.status == EntryStatus.OK }
        val unfinished = all.count { it.date == today && it.status != EntryStatus.OK }
        val g = prefs.goals
        val p = prefs.profile
        val activity: Map<LocalDate, app.eatezy.health.DayActivity> =
            if (prefs.healthConnect && health.granted()) {
                generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }
                    .associateWith { health.day(it) }
                    .filterValues { it.steps > 0 || it.burnedKcal > 0 }
            } else emptyMap()

        fun nutrientLine(n: Map<String, Double>) =
            n.filterValues { it > 0 }.toSortedMap().entries.joinToString(", ") { (k, v) -> "$k ${v.fmt(if (v >= 100) 0 else 1)}" }

        val byDay = entries.groupBy { it.date }
        val allNights = sleepOnce()
        val nights = allNights
            .filter { !it.date.isBefore(from) && !it.date.isAfter(today) && it.isMain }
            .groupBy { it.date }
        val naps = allNights
            .filter { !it.date.isBefore(from) && !it.date.isAfter(today) && !it.isMain && it.minutes != null }
            .groupBy { it.date }
        val days = (byDay.keys + activity.keys + nights.keys).toSortedSet().joinToString("\n\n") { d ->
            val list = byDay[d].orEmpty().sortedBy { it.time }
            val t = list.fold(Totals()) { a, e -> a + e.totals }
            buildString {
                append("$d")
                if (d == today) append(" (today, day not over)")
                append(": eaten ${t.kcal.fmt(0)} kcal P${t.protein.fmt(0)} C${t.carbs.fmt(0)} F${t.fat.fmt(0)}")
                activity[d]?.let { a ->
                    append("; steps ${a.steps}")
                    if (a.burnedKcal > 0) append(", burned ${a.burnedKcal.fmt(0)} kcal${if (d == today) " so far" else ""}, balance ${(t.kcal - a.burnedKcal).fmt(0)} kcal")
                }
                for (n in nights[d].orEmpty()) {
                    append("; slept ${n.bed?.toLocalTime()?.toString()?.take(5) ?: "?"}→${n.wake?.toLocalTime()?.toString()?.take(5) ?: "still asleep"}")
                    n.minutes?.let { append(" (${it.hm()})") }
                }
                for (n in naps[d].orEmpty()) {
                    append("; nap ${n.bed?.toLocalTime()?.toString()?.take(5) ?: "?"}→${n.wake?.toLocalTime()?.toString()?.take(5) ?: "still asleep"}")
                    n.minutes?.let { append(" (${it.hm()})") }
                }
                nutrientLine(t.nutrients).takeIf { it.isNotEmpty() }?.let { append("\n  nutrients: ").append(it) }
                for (e in list) {
                    append("\n  - ${e.time.toString().take(5)} ${e.meal.name.lowercase()}: ${e.name}, ${e.grams.fmt(0)} g, ")
                    append("${e.kcal.fmt(0)} kcal P${e.protein.fmt(1)} C${e.carbs.fmt(1)} F${e.fat.fmt(1)}")
                    if (e.ingredients.size > 1) append(" [" + e.ingredients.joinToString(", ") { "${it.name} ${it.grams.fmt(0)} g" } + "]")
                    if (e.note.isNotBlank() && e.source == "ai") append(" (note: ${e.note.trim().take(120)})")
                }
            }
        }
        val trackedKeys = entries.flatMap { it.nutrients.keys }.toSortedSet()
        val nutrientTargets = trackedKeys.mapNotNull { k -> g.of(k)?.let { "$k ${it.fmt(if (it >= 100) 0 else 1)}" } }.joinToString(", ")
        val weights = db.weights().allOnce().takeLast(10).joinToString(", ") { "${it.date}: ${it.kg}" }
        val measures = measuresOnce().groupBy { it.measure }.toSortedMap().entries
            .joinToString("; ") { (m, l) -> "${m.en.lowercase()} " + l.takeLast(6).joinToString(", ") { "${it.date}: ${it.cm.fmt(1)}" } }
        val lang = if (language(prefs) == "ru") "Russian" else "English"
        return """
You are the nutrition coach inside the EatEzy food diary. Answer in $lang, short and practical, plain text without markdown tables.
Now: $now (${today.dayOfWeek.name.lowercase()}). Today's numbers are partial until the day is over.
Profile: ${if (p.male) "male" else "female"}, born ${p.birthYear}, ${p.heightCm.fmt(0)} cm, ${p.weightKg.fmt(1)} kg, ${p.measured.joinToString("") { (m, cm) -> "${m.en.lowercase()} ${cm.fmt(1)} cm, " }}activity factor ${p.activity}, goal ${p.rateKgWeek} kg/week.
Daily targets: ${g.kcal.fmt(0)} kcal, protein ${g.protein.fmt(0)} g, carbs ${g.carbs.fmt(0)} g, fat ${g.fat.fmt(0)} g.
Nutrient targets per day (key names carry the unit): ${nutrientTargets.ifEmpty { "none tracked" }}
Weight log: ${weights.ifEmpty { "none" }}
Body measurements log, cm: ${measures.ifEmpty { "none" }}
Sleep: ${usualBed(allNights)?.let { "usual bedtime ~${it.toString().take(5)}, usual wake-up ~${usualWake(allNights)?.toString()?.take(5)}; per night below (approximate, logged by the user)" } ?: "not logged"}
Activity: ${if (activity.isEmpty()) "no data (Health Connect off or empty)" else "steps and burned calories from Health Connect, per day below"}
${if (unfinished > 0) "Today $unfinished more food(s) are still being recognized or failed; they are not in the numbers.\n" else ""}Diary, last 14 days:
${days.ifEmpty { "empty" }}
""".trim()
    }

    // ---------- models ----------

    /** Refreshes the model list of a provider when it is older than three days (or when forced). */
    suspend fun refreshModels(provider: String, force: Boolean = false): List<ModelRef> {
        val prefs = settings.now()
        val cache = prefs.modelCache[provider]
        if (!force && cache != null && cache.models.isNotEmpty() && System.currentTimeMillis() - cache.fetchedAt < MODEL_TTL_MS) return cache.models
        val models = when (provider) {
            DECADANS -> ai.decadansModels()
            GEMINI -> ai.geminiModels(prefs.ai.geminiKey)
            else -> ai.openrouterModels(prefs.ai.openrouterKey)
        }
        settings.update { it.copy(modelCache = it.modelCache + (provider to ModelCache(System.currentTimeMillis(), models))) }
        return models
    }

    fun refreshModelsInBackground() {
        scope.launch {
            runCatching { measuring { keepUndatedMeasures() } }
            val prefs = settings.now()
            for (provider in prefs.ai.connected) runCatching { refreshModels(provider) }
            runCatching { syncWeightsFromHealth() }
            runCatching { app.eatezy.SleepReminders.schedule(context, this@Repository) }
            runCatching { backupIfDue() }
        }
    }

    // ---------- import / export ----------

    suspend fun import(text: String): Imported {
        val data = importDiary(text)
        db.entries().putAll(data.entries.map { it.toRow() })
        data.weights.forEach { db.weights().put(WeightRow(it.id, it.date.toString(), it.kg)) }
        if (data.measures.isNotEmpty()) measuring {
            keepUndatedMeasures()
            data.measures.forEach { db.measures().put(MeasureRow(it.date.toString(), it.measure.key, it.cm)) }
            measuresToProfile(data.measures.map { it.measure }.toSet())
        }
        // Sleep goes through the same rules as a manual save: one main night per morning, so a
        // backup from another device cannot duplicate nights; invalid rows are skipped, not stored.
        val now = java.time.LocalDateTime.now()
        db.withTransaction {
            val existing = sleepEntries(db.sleep().allOnce()).associateBy { it.date to it.isMain }
            data.sleep.filter { sleepValidationError(it, now) == null }.forEach { e ->
                val entry = e.withKind
                if (entry.isMain) existing[entry.date to true]?.let { db.sleep().delete(it.id) }
                db.sleep().put(entry.toRow())
            }
        }
        data.gym?.let { gym.restore(it) }
        if (data.sleep.isNotEmpty()) sleepChanged()
        data.targets?.let { t -> settings.update { it.copy(targets = it.targets.copy(manual = true, kcal = t.kcal, protein = t.protein, carbs = t.carbs, fat = t.fat)) } }
        return data
    }

    suspend fun export(period: Period = Period.ALL): String {
        val from = period.days?.let { LocalDate.now().minusDays(it - 1L) }
        return exportDiary(
            db.entries().all().map(EntryRow::toEntry).filter { from == null || !it.date.isBefore(from) },
            db.weights().allOnce().map { WeightEntry(it.id, LocalDate.parse(it.date), it.kg) }.filter { from == null || !it.date.isBefore(from) },
            settings.now().goals,
            sleepOnce().filter { from == null || !it.date.isBefore(from) },
            gym.all().let { g ->
                if (from == null) g else {
                    val ws = g.workouts.filter { !it.date.isBefore(from) }
                    val ids = ws.map { it.id }.toSet()
                    g.copy(workouts = ws, sets = g.sets.filter { it.workoutId in ids }, notes = g.notes.filter { it.date == null || !it.date.isBefore(from) }, sup = g.sup.filter { !it.date.isBefore(from) })
                }
            },
            measuresOnce().filter { from == null || !it.date.isBefore(from) },
        )
    }

    /** Markdown report of the period for an AI chat: foods, nutrients, steps, burned calories, weight. */
    suspend fun report(period: Period): String {
        val options = settings.now().report
        val prefs = settings.now()
        val today = LocalDate.now()
        val from = period.from(today, firstDate())
        val entries = db.entries().rangeOnce(from.toString(), today.toString()).map(EntryRow::toEntry)
        val healthOn = prefs.healthConnect && health.granted()
        val activity = if (healthOn) {
            generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }.associateWith { health.day(it) }
        } else emptyMap()
        val weights = db.weights().allOnce().map { WeightEntry(it.id, LocalDate.parse(it.date), it.kg) }
        return aiReport(from, today, entries, weights, activity, prefs, language(prefs) == "ru", healthOn = healthOn, sleep = sleepOnce(), gym = gym.all(), options = options, measures = measuresOnce())
    }

    /** Sends the whole diary (food, weight, sleep, workouts) as a .json file to the Telegram channel. */
    suspend fun backupToTelegram() {
        val prefs = settings.now()
        if (prefs.telegramToken.isBlank() || prefs.telegramChat.isBlank()) throw IllegalStateException("no bot token or channel")
        val text = export(Period.ALL)
        val name = "EatEzy-backup-${LocalDate.now()}.json"
        withContext(Dispatchers.IO) {
            val body = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
                .addFormDataPart("chat_id", prefs.telegramChat.trim())
                .addFormDataPart("caption", "EatEzy ${LocalDate.now()}")
                .addFormDataPart("document", name, text.encodeToByteArray().toRequestBody("application/json".toMediaType()))
                .build()
            val req = okhttp3.Request.Builder().url("https://api.telegram.org/bot${prefs.telegramToken.trim()}/sendDocument").post(body).build()
            app.eatezy.ai.http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) {
                    val desc = runCatching { json.parseToJsonElement(r.body!!.string()).let { (it as kotlinx.serialization.json.JsonObject)["description"]?.toString() } }.getOrNull()
                    throw IllegalStateException("Telegram ${r.code}${desc?.let { ": $it" } ?: ""}")
                }
            }
        }
        settings.update { it.copy(telegramLast = System.currentTimeMillis()) }
    }

    /** Once a month, when the app starts. */
    private suspend fun backupIfDue() {
        val p = settings.now()
        if (p.telegramToken.isBlank() || p.telegramChat.isBlank()) return
        if (System.currentTimeMillis() - p.telegramLast < 30L * 24 * 3600 * 1000) return
        backupToTelegram()
    }

    suspend fun wipe() {
        db.entries().clear(); db.weights().clear(); measuring { db.measures().clear(); settings.update { it.copy(profile = it.profile.copy(measures = emptyMap())) } }; db.chat().clear(); db.sleep().clear(); gym.clear()
        File(context.filesDir, "photos").deleteRecursively()
    }

    suspend fun firstDate(): LocalDate? = db.entries().firstDate()?.let(LocalDate::parse)
}

fun language(prefs: Prefs): String = when (prefs.language) {
    "ru", "en" -> prefs.language
    else -> if (Locale.getDefault().language == "ru") "ru" else "en"
}

/** Downscales a photo so the AI request stays small, honoring the EXIF rotation. */
fun shrinkJpeg(bytes: ByteArray, maxSide: Int): ByteArray {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
    var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return bytes
    val scale = maxSide.toFloat() / maxOf(bmp.width, bmp.height)
    val rotation = runCatching { ExifInterface(bytes.inputStream()).rotationDegrees }.getOrDefault(0)
    if (scale < 1f || rotation != 0) {
        val m = Matrix().apply {
            if (scale < 1f) postScale(scale, scale)
            if (rotation != 0) postRotate(rotation.toFloat())
        }
        bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    }
    return ByteArrayOutputStream().use { out ->
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
        out.toByteArray()
    }
}

/** An entry's photo plus the extra shots stored beside it (`<name>_2.jpg`, `<name>_3.jpg`…). */
fun photoFiles(photo: String?): List<File> {
    val first = photo?.let { File(it) }?.takeIf { it.exists() } ?: return emptyList()
    val extra = generateSequence(2) { it + 1 }
        .map { File(first.parentFile, "${first.nameWithoutExtension}_$it.jpg") }
        .takeWhile { it.exists() }
    return listOf(first) + extra
}
