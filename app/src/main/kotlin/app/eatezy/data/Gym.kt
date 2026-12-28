package app.eatezy.data

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.util.UUID
import kotlin.math.floor
import kotlin.math.roundToLong

/** How an exercise is loaded: weight on the bar, body weight plus extra, or nothing (reps / "done"). */
enum class Load { WEIGHT, BODY, NONE }

data class Exercise(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    /** How to do it: "суммарный вес", "до 0–1 rir", "без учета веса платформы". */
    val note: String = "",
    /** Smallest weight step, kg (2.5 for a plate; 5 for a pair of dumbbells logged as a sum). */
    val step: Double = 2.5,
    /** Top of the rep range: reaching it in every set suggests the next weight. */
    val top: Int = 10,
    val load: Load = Load.WEIGHT,
)

/** One set. [kg] is the whole weight (two dumbbells summed); for [Load.BODY] it is the extra weight. */
data class GymSet(
    val id: String = UUID.randomUUID().toString(),
    val workoutId: String,
    val exerciseId: String,
    /** Order inside the workout. */
    val idx: Int,
    val kg: Double? = null,
    val body: Boolean = false,
    /** Can be fractional ("6,5" = a half rep); null when unknown or not counted ("готово"). */
    val reps: Double? = null,
    val note: String = "",
    /** When it was logged (epoch ms); null for imported sets. */
    val at: Long? = null,
    /** Slot of the workout's plan it was logged in; null for imported sets and older ones. */
    val slot: Int? = null,
)

/** A planned slot of the workout: one exercise (or a choice between [options]) for [sets] sets. */
@Serializable
data class PlanItem(
    val options: List<String>,
    val sets: Int = 3,
    /** The exercise done today; one of [options] or a replacement. */
    val chosen: String? = null,
    val skipped: Boolean = false,
    /** Text kept from the notes ("4/3", "по одной (начиная с правой)"). */
    val label: String = "",
) {
    val exerciseId: String? get() = chosen ?: options.firstOrNull()
}

data class Program(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val pos: Int = 0,
    val items: List<PlanItem> = emptyList(),
)

data class Workout(
    val id: String = UUID.randomUUID().toString(),
    val date: LocalDate,
    val programId: String? = null,
    /** "Фулбади А"; for imported days without a program it may be empty. */
    val title: String = "",
    val start: Long? = null,
    /** Null while the workout is going on. */
    val end: Long? = null,
    val note: String = "",
    val plan: List<PlanItem> = emptyList(),
    /** Notes about one exercise on this day ("после 1 подхода на брусья с весом"), by exercise id. */
    val notes: Map<String, String> = emptyMap(),
    val source: String = "app",
)

/** A dated line that is not a set: body measurements, life notes ("Болезнь"), lines kept as they were. */
data class GymNote(
    val id: String = UUID.randomUUID().toString(),
    val date: LocalDate?,
    /** "life", "measure:<name>" or an exercise id. */
    val topic: String,
    val text: String,
)

/** Defaults from the name: dumbbells logged as a sum step by 5, calves/neck/abs count to 20. */
fun guessExercise(name: String, note: String = ""): Exercise {
    val s = (name + " " + note).lowercase()
    val high = listOf("икр", "шея", "шеи", "пресс", "скруч", "шраг", "предплеч", "запяст", "жук", "планк", "растяж")
    val dumbbells = "гантел" in s && "по очереди" !in s && "на каждую" !in s
    val load = when {
        listOf("планк", "растяж", "жук").any { it in s } -> Load.NONE
        listOf("подтягиван", "брусья", "в висе", "отжиман").any { it in s } -> Load.BODY
        else -> Load.WEIGHT
    }
    return Exercise(name = name, note = note, step = if (dumbbells) 5.0 else 2.5, top = if (high.any { it in s }) 20 else 10, load = load)
}

fun Double.kg(): String = fmt(2).replace('.', ',')

/** "80: 7 и 6 и 6; 60: 12" (the user's own notation), sets in order. */
fun formatSets(sets: List<GymSet>): String {
    if (sets.isEmpty()) return ""
    val groups = mutableListOf<MutableList<GymSet>>()
    for (s in sets.sortedBy { it.idx }) {
        val last = groups.lastOrNull()?.lastOrNull()
        if (last != null && last.kg == s.kg && last.body == s.body) groups.last() += s else groups += mutableListOf(s)
    }
    return groups.joinToString("; ") { g ->
        val head = g.first()
        val w = when {
            head.body && (head.kg ?: 0.0) > 0 -> "св+${head.kg!!.kg()}: "
            head.body -> "св: "
            head.kg != null -> "${head.kg.kg()}: "
            else -> ""
        }
        w + g.joinToString(" и ") { s -> (s.reps?.kg() ?: "✓") + if (s.note.isNotBlank()) " (${s.note})" else "" }
    }
}

/** Short form for summaries: "120 × 8·7·6". */
fun formatSetsShort(sets: List<GymSet>): String = formatSets(sets).replace(": ", " × ").replace(" и ", "·")

/** Estimated one-rep max (Epley); null past 12 reps, where it stops being honest. */
fun e1rm(kg: Double, reps: Double): Double? = if (reps <= 0 || reps > 12 || kg <= 0) null else if (reps <= 1) kg else kg * (1 + reps / 30)

/** The weight a set moves: extra weight plus body weight for pull-ups and dips. */
fun moved(s: GymSet, bodyKg: Double?): Double? = when {
    s.body -> bodyKg?.let { it + (s.kg ?: 0.0) }
    else -> s.kg
}

fun bestE1rm(sets: List<GymSet>, bodyKg: Double?): Double? =
    sets.mapNotNull { s -> s.reps?.let { r -> moved(s, bodyKg)?.let { e1rm(it, r) } } }.maxOrNull()

/** Weight × reps of a session, in kg. */
fun tonnage(sets: List<GymSet>, bodyKg: Double?): Double = sets.sumOf { s -> (moved(s, bodyKg) ?: 0.0) * (s.reps ?: 0.0) }

/** Body weight on a day: the last weigh-in on or before it, else the first after. */
fun bodyWeightOn(date: LocalDate, weights: List<WeightEntry>): Double? {
    if (weights.isEmpty()) return null
    val sorted = weights.sortedBy { it.date }
    return sorted.lastOrNull { !it.date.isAfter(date) }?.kg ?: sorted.first().kg
}

/** What the set screen offers: the weight in the field and the reps as a hint. */
data class Suggestion(val kg: Double?, val body: Boolean, val reps: Double?)

/**
 * Double progression, each exercise on its own. Compared with the last time this exercise was done:
 * the same weight and one more rep per set, until every set reaches [Exercise.top]; then the next
 * weight step, with the reps of the first time at the old weight. Nothing is remembered: if the user
 * does fewer reps, the next hint is again "last + 1".
 */
fun suggest(ex: Exercise, history: List<List<GymSet>>, setIndex: Int): Suggestion {
    // Alternating arms: reps are logged for both (24 = 12 a side), progression goes a side at a time.
    if (alternates(ex)) {
        val half = history.map { l -> l.map { it.copy(reps = it.reps?.div(2)) } }
        val s = suggestOneSide(ex, half, setIndex)
        return s.copy(reps = s.reps?.times(2))
    }
    return suggestOneSide(ex, history, setIndex)
}

/** "Молоточки поочерёдно": one arm, then the other, inside one set. */
fun alternates(ex: Exercise): Boolean {
    val s = (ex.name + " " + ex.note).lowercase().replace('ё', 'е')
    return listOf("поочеред", "по очереди", "попеременн").any { it in s }
}

private fun suggestOneSide(ex: Exercise, history: List<List<GymSet>>, setIndex: Int): Suggestion {
    val last = history.lastOrNull()?.sortedBy { it.idx }.orEmpty()
    if (last.isEmpty()) return Suggestion(null, ex.load == Load.BODY, null)
    // A set more than last time (the plan grew from 1 set to 2) has nothing to add a rep to:
    // the weight is offered, the reps are left to the user, so 1 × 12 is not read as 2 × 12.
    val prev = last.getOrNull(setIndex) ?: return last.last().let { Suggestion(it.kg, it.body, null) }
    val topKg = last.mapNotNull { it.kg }.maxOrNull()
    val atTop = last.filter { it.kg == topKg }
    val allTop = ex.load != Load.NONE && atTop.isNotEmpty() && last.size >= 2 &&
        last.all { (it.reps ?: 0.0) >= ex.top } && (topKg != null || ex.load == Load.BODY)
    if (allTop && ex.load == Load.WEIGHT && topKg != null) {
        val firstAtWeight = history.firstOrNull { s -> s.any { it.kg == topKg } }?.sortedBy { it.idx }
        val reps = firstAtWeight?.getOrNull(setIndex)?.reps ?: (ex.top - 4).toDouble()
        return Suggestion(roundToStep(topKg + ex.step, ex.step), false, reps.coerceAtMost(ex.top - 1.0))
    }
    val reps = prev.reps?.let { floor(it) + 1 }
    return Suggestion(prev.kg, prev.body, reps)
}

/**
 * The rep hint for the weight in the field, which the user may have changed from the suggested one:
 * one more rep than the last time this set was done with that weight ([history] first, then [all]
 * sessions). The suggested weight, an empty field and a weight never used in this set keep [suggest]'s reps.
 */
fun repsHint(ex: Exercise, history: List<List<GymSet>>, all: List<List<GymSet>>, setIndex: Int, kg: Double?): Double? {
    val sug = suggest(ex, history, setIndex)
    if (kg == null && ex.load == Load.WEIGHT) return sug.reps
    val weight = kg ?: 0.0
    if (weight == (sug.kg ?: 0.0)) return sug.reps
    fun lastAt(sessions: List<List<GymSet>>): Double? = sessions.asReversed().firstNotNullOfOrNull { l ->
        l.sortedBy { it.idx }.getOrNull(setIndex)?.takeIf { (it.kg ?: 0.0) == weight }?.reps
    }
    val last = lastAt(history) ?: lastAt(all) ?: return sug.reps
    // Both arms counted together grow by one rep an arm.
    return if (alternates(ex)) (floor(last / 2) + 1) * 2 else floor(last) + 1
}

/** Exercises done before [exerciseId] in one workout's [sets]; all of them when it is not done yet. */
fun doneBefore(sets: List<GymSet>, exerciseId: String): Set<String> {
    val first = sets.filter { it.exerciseId == exerciseId }.minOfOrNull { it.idx } ?: Int.MAX_VALUE
    return sets.filter { it.idx < first && it.exerciseId != exerciseId }.map { it.exerciseId }.toSet()
}

/**
 * Sessions of an exercise to compare today with: those done after the same exercises as today
 * (an exercise after two others for the same muscles is weaker than after one), oldest first.
 * The fewest differences win; [setsOf] gives all sets of a workout.
 */
fun <W> comparable(
    history: List<Pair<W, List<GymSet>>>, exerciseId: String, before: Set<String>, setsOf: (W) -> List<GymSet>,
): List<Pair<W, List<GymSet>>> {
    if (history.size < 2) return history
    val diff = history.map { (w, _) -> doneBefore(setsOf(w), exerciseId).let { (it - before).size + (before - it).size } }
    val best = diff.min()
    return history.filterIndexed { i, _ -> diff[i] == best }
}

/** Sets logged in slot [i] of the plan, whatever exercise it was replaced with; older sets go by the exercise. */
fun slotSets(w: Workout, sets: List<GymSet>, i: Int): List<GymSet> {
    val item = w.plan.getOrNull(i) ?: return emptyList()
    return sets.filter { s -> if (s.slot != null) s.slot == i else s.exerciseId == item.exerciseId }
}

/** The slot that is going on: the first one not skipped and not done; null when all are. */
fun currentSlot(w: Workout, sets: List<GymSet>): Int? =
    w.plan.indices.firstOrNull { i -> !w.plan[i].skipped && slotSets(w, sets, i).size < w.plan[i].sets }

fun roundToStep(kg: Double, step: Double): Double = if (step <= 0) kg else (kg / step).roundToLong() * step

/** Next workout in the rotation: the one after the last finished workout's program. */
fun nextProgram(programs: List<Program>, workouts: List<Workout>): Program? {
    val sorted = programs.sortedBy { it.pos }
    if (sorted.isEmpty()) return null
    val last = workouts.filter { it.programId != null && (it.end != null || it.source == "import") }
        .maxWithOrNull(compareBy({ it.date }, { it.start ?: 0L }))
    val i = sorted.indexOfFirst { it.id == last?.programId }
    return if (i < 0) sorted.first() else sorted[(i + 1) % sorted.size]
}

/** Average rest between sets: gaps between log times inside one exercise, longer than 15 min ignored. */
fun averageRestSec(sets: List<GymSet>): Long? = restGaps(sets).takeIf { it.isNotEmpty() }?.average()?.toLong()

private fun restGaps(sets: List<GymSet>): List<Long> = sets.filter { it.at != null }.sortedBy { it.at }.zipWithNext()
    .map { (a, b) -> (b.at!! - a.at!!) / 1000 }
    .filter { it in 10..900 }

/** Average rest over many workouts: every gap between sets of one exercise counts once (a long workout weighs more). */
fun averageRestOf(workouts: List<List<GymSet>>): Long? =
    workouts.flatMap { sets -> sets.groupBy { it.exerciseId }.values.flatMap(::restGaps) }.takeIf { it.isNotEmpty() }?.average()?.toLong()

/** 754 → "12:34", 4000 → "1:06:40". */
fun Long.clock(): String {
    val h = this / 3600; val m = (this % 3600) / 60; val s = this % 60
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}" else "$m:${s.toString().padStart(2, '0')}"
}

/** A SUP board session: not part of the program, logged on a workout day or a rest day. */
data class SupSession(
    val id: String = UUID.randomUUID().toString(),
    val date: LocalDate,
    val start: Long? = null,
    /** Null while on the water. */
    val end: Long? = null,
    /** From the notes ("1 час на сапе"), where there are no times. */
    val minutes: Int? = null,
    val note: String = "",
    val source: String = "app",
) {
    val length: Int? get() = if (start != null && end != null) ((end - start) / 60_000).toInt() else minutes
}

private val SUP_WORD = Regex("""(?<!\p{L})(сап|sup)(а|е|у|ом|ы)?(?!\p{L})""", RegexOption.IGNORE_CASE)

/** "час на сапе + надувал его", "25.11.26 сап и надувал его". */
fun isSupNote(text: String): Boolean = SUP_WORD.containsMatchIn(text)

/** "1 час" / "час" → 60, "полтора часа" → 90, "1,5 ч" → 90, "40 мин" → 40; null when not said. */
fun supMinutes(text: String): Int? {
    val s = text.lowercase()
    var total = 0.0
    var found = false
    Regex("""(\d+(?:[.,]\d+)?)?\s*(полтора\s+)?час""").find(s)?.let { m ->
        total += when { m.groupValues[2].isNotBlank() -> 1.5; else -> m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: 1.0 } * 60; found = true
    } ?: Regex("""(\d+(?:[.,]\d+)?)\s*ч(?!\p{L})""").find(s)?.let { m -> total += m.groupValues[1].replace(',', '.').toDouble() * 60; found = true }
    Regex("""(\d+)\s*мин""").find(s)?.let { m -> total += m.groupValues[1].toDouble(); found = true }
    return if (found) total.toInt() else null
}

/** 95 → "1 ч 35 мин", 60 → "1 ч", 40 → "40 мин". */
fun hoursMinutes(min: Int, ru: Boolean = true): String {
    val h = min / 60; val m = min % 60
    val hh = if (ru) "ч" else "h"; val mm = if (ru) "мин" else "min"
    return listOfNotNull(if (h > 0) "$h $hh" else null, if (m > 0 || h == 0) "$m $mm" else null).joinToString(" ")
}
