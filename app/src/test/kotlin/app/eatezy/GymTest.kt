package app.eatezy

import app.eatezy.data.Exercise
import app.eatezy.data.PlanItem
import app.eatezy.data.comparable
import app.eatezy.data.currentSlot
import app.eatezy.data.guessExercise
import app.eatezy.data.slotSets
import app.eatezy.data.GymSet
import app.eatezy.data.HeaderName
import app.eatezy.data.Load
import app.eatezy.data.Program
import app.eatezy.data.Workout
import app.eatezy.data.buildGymImport
import app.eatezy.data.formatSets
import app.eatezy.data.nextProgram
import app.eatezy.data.numbersIn
import app.eatezy.data.parseNotes
import app.eatezy.data.parseSets
import app.eatezy.data.repsHint
import app.eatezy.data.suggest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class GymTest {
    @Test fun readsSetLines() {
        val s = parseSets("80кг: 6 и 6; 60кг: 6")
        assertEquals(listOf(80.0, 80.0, 60.0), s.map { it.kg })
        assertEquals(listOf(6.0, 6.0, 6.0), s.map { it.reps })

        val b = parseSets("собственный вес: 8 и 6 и 4")
        assertTrue(b.all { it.body && it.kg == null })

        val n = parseSets("65кг: 7 (рука устала и не сгибается); 55кг: 9 и 7")
        assertEquals("рука устала и не сгибается", n[0].note)
        assertEquals(3, n.size)

        val d = parseSets("45кг(по 22,5кг): 9 и 6,5 и 6")
        assertEquals(45.0, d[0].kg)
        assertEquals(6.5, d[1].reps)
        assertEquals("по 22,5кг", d[0].note)

        val f = parseSets("110кг: 10 и 7 пиздец устают квадры и 8")
        assertEquals(listOf(10.0, 7.0, 8.0), f.map { it.reps })
        assertEquals("пиздец устают квадры", f[1].note)

        val g = parseSets("готово")
        assertEquals(1, g.size); assertEquals(null, g[0].reps); assertEquals("готово", g[0].note)

        assertEquals(listOf(20.0), parseSets("20").map { it.reps })
        val q = parseSets("собственный вес:  ? и 6 и 10")
        assertEquals(listOf(null, 6.0, 10.0), q.map { it.reps })
    }

    @Test fun blocksNotesAndPrograms() {
        val text = """
            Таиланд тренировки

            Тренировка фулбади А
            3 Ноги гак + 3 Спина подтягивания или тяга вертикальная

            Тренировка фулбади Б
            4/3 Ноги разгибания сидя по одной + 2 шея

            ТРЕНИРОВКА ФУЛБАДИ А
            Тяга на спину вертикальная:
            04.10.26 80кг: 5; 70кг: 7 и 7
            Теперь за спину завожу
            16.10.26 65кг: 10 и 7 и 8

            Заменяем

            Вес утром:
            06.10.26: 77.40кг
            Болезнь
            12.10.26 75.2кг
            18.10.26 1 час на сапе

            10.02.26 Талия: 75 см
            06.05.26 77см
        """.trimIndent()
        val p = parseNotes(listOf(text))
        assertEquals(2, p.sessions.size)
        assertEquals("Фулбади А", p.sessions[0].section)
        assertTrue(p.sessions[1].note.startsWith("Теперь за спину завожу"))
        assertEquals(listOf(77.4, 75.2), p.weights.map { it.second })
        assertTrue(p.notes.any { it.text == "Болезнь" && it.date == LocalDate.of(2026, 10, 12) })
        assertTrue(p.notes.any { it.text == "1 час на сапе" })
        assertEquals(2, p.notes.count { it.topic == "measure:Талия" })
        assertEquals(listOf("Фулбади А", "Фулбади Б"), p.programs[0]!!.map { it.name })
        // "Заменяем" belongs to the last day of the block above.
        assertTrue(p.sessions[1].note.contains("Заменяем"))
    }

    @Test fun repeatedDaysAreKeptOnce() {
        val a = "Жим лёжа:\n20.11.26 80кг: 8 и 7 и 5\n24.11.26 80кг: 8 и 8"
        val b = "Жим лежа:\n24.11.26 80кг: 8 и 8\n28.11.26 82,5кг: 6"
        val p = parseNotes(listOf(a, b))
        val r = buildGymImport(p, emptyMap(), emptyMap(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        assertEquals(1, r.exercises.size)
        assertEquals(3, r.workouts.size)
        assertEquals(1, r.duplicates)
        assertEquals(6, r.sets.size)
        // Importing again adds nothing.
        val again = buildGymImport(p, emptyMap(), emptyMap(), r.exercises, r.workouts, r.sets, r.notes, r.weights, r.programs)
        assertEquals(0, again.sets.size)
        assertEquals(0, again.workouts.size)
    }

    @Test fun doubleProgression() {
        val ex = Exercise(name = "Жим", top = 10, step = 2.5)
        fun s(kg: Double, vararg reps: Int) = reps.mapIndexed { i, r -> GymSet(workoutId = "w", exerciseId = ex.id, idx = i, kg = kg, reps = r.toDouble()) }
        val h1 = listOf(s(80.0, 8, 7, 5))
        assertEquals(80.0, suggest(ex, h1, 0).kg)
        assertEquals(9.0, suggest(ex, h1, 0).reps)
        assertEquals(6.0, suggest(ex, h1, 2).reps)
        // Every set at the top: next weight, reps of the first time at the old weight.
        val h2 = listOf(s(80.0, 8, 7, 5), s(80.0, 10, 10, 10))
        assertEquals(82.5, suggest(ex, h2, 0).kg)
        assertEquals(8.0, suggest(ex, h2, 0).reps)
        // Heavier weight, fewer reps: grow reps from there.
        val h3 = h2 + listOf(s(82.5, 6, 5, 5))
        assertEquals(82.5, suggest(ex, h3, 1).kg)
        assertEquals(6.0, suggest(ex, h3, 1).reps)
    }

    @Test fun alternatingRepsAreBothArms() {
        val ex = guessExercise("Бицепс гантелями молоточки поочередно")
        fun s(kg: Double, vararg reps: Int) = reps.mapIndexed { i, r -> GymSet(workoutId = "w", exerciseId = ex.id, idx = i, kg = kg, reps = r.toDouble()) }
        // 24 = 12 a side: one more rep a side is 26.
        val h = listOf(s(20.0, 16, 14, 12))
        assertEquals(20.0, suggest(ex, h, 0).kg)
        assertEquals(18.0, suggest(ex, h, 0).reps)
        assertEquals(14.0, suggest(ex, h, 2).reps)
        // 30, 22, 20 is 15, 11, 10 a side: every set at the top of 10, next weight at 9 a side.
        val h2 = listOf(s(25.0, 36, 24, 18), s(25.0, 30, 22, 20))
        assertEquals(30.0, suggest(ex, h2, 0).kg)
        assertEquals(18.0, suggest(ex, h2, 0).reps)
    }

    @Test fun repsHintFollowsTheWeight() {
        fun s(ex: Exercise, kg: Double, vararg reps: Int) = reps.mapIndexed { i, r -> GymSet(workoutId = "w", exerciseId = ex.id, idx = i, kg = kg, reps = r.toDouble()) }
        // 24 is both arms together, but the name does not say so: 40 × 9 is suggested, the user goes back to 35.
        val ham = guessExercise("Молоточки с гантелями")
        val h = listOf(s(ham, 35.0, 24, 20, 20))
        assertEquals(40.0, suggest(ham, h, 1).kg)
        assertEquals(9.0, repsHint(ham, h, h, 1, 40.0))
        assertEquals(25.0, repsHint(ham, h, h, 0, 35.0))
        assertEquals(21.0, repsHint(ham, h, h, 1, 35.0))
        // An empty field or a weight never used: the suggestion stays.
        assertEquals(9.0, repsHint(ham, h, h, 1, null))
        assertEquals(9.0, repsHint(ham, h, h, 1, 37.5))
        // A weight from an older session, or from one in another order of exercises.
        val older = listOf(s(ham, 30.0, 26, 25, 24))
        assertEquals(26.0, repsHint(ham, older + h, older + h, 1, 30.0))
        assertEquals(26.0, repsHint(ham, h, older + h, 1, 30.0))
        // Marked as alternating: one more rep an arm. With the top at 12 an arm the weight stays by itself.
        val alt = ham.copy(note = "поочерёдно")
        assertEquals(22.0, repsHint(alt, h, h, 1, 35.0))
        assertEquals(35.0, suggest(alt.copy(top = 12), h, 0).kg)
        assertEquals(26.0, suggest(alt.copy(top = 12), h, 0).reps)
        // Body weight: an empty field is no extra weight.
        val dips = Exercise(name = "Брусья", load = Load.BODY)
        val b = listOf(s(dips, 0.0, 9).map { it.copy(kg = null, body = true) }, s(dips, 10.0, 6).map { it.copy(body = true) })
        assertEquals(7.0, repsHint(dips, b, b, 0, 10.0))
        assertEquals(10.0, repsHint(dips, b, b, 0, null))
    }

    @Test fun comparedWithTheSameOrder() {
        // Hammers after one biceps exercise on the 1st and 3rd, after two on the 2nd.
        fun set(w: String, ex: String, idx: Int, reps: Int) = GymSet(workoutId = w, exerciseId = ex, idx = idx, kg = 20.0, reps = reps.toDouble())
        val sets = listOf(
            set("1", "curl", 0, 10), set("1", "ham", 1, 12),
            set("2", "curl", 0, 10), set("2", "preacher", 1, 10), set("2", "ham", 2, 8),
            set("3", "curl", 0, 10), set("3", "ham", 1, 13),
        )
        val history = listOf("1", "2", "3").map { w -> w to sets.filter { it.workoutId == w && it.exerciseId == "ham" } }
        val setsOf = { w: String -> sets.filter { it.workoutId == w } }
        assertEquals(listOf("2"), comparable(history, "ham", setOf("curl", "preacher"), setsOf).map { it.first })
        assertEquals(listOf("1", "3"), comparable(history, "ham", setOf("curl"), setsOf).map { it.first })
    }

    @Test fun replacedSlotKeepsItsSets() {
        val w = Workout(date = java.time.LocalDate.now(), plan = listOf(PlanItem(listOf("a"), sets = 3, chosen = "b"), PlanItem(listOf("c"))))
        // One set of "a", then the slot was replaced with "b": the next one is set 2, not set 1.
        val sets = listOf(GymSet(workoutId = w.id, exerciseId = "a", idx = 0, slot = 0, reps = 8.0))
        assertEquals(1, slotSets(w, sets, 0).size)
        assertEquals(0, currentSlot(w, sets))
        val full = sets + (1..2).map { GymSet(workoutId = w.id, exerciseId = "b", idx = it, slot = 0, reps = 8.0) }
        assertEquals(1, currentSlot(w, full))
    }

    @Test fun splitSetsCountOnce() {
        val p = parseNotes(listOf("Тренировка Б\n4/3 Ноги разгибания сидя по одной + 2 шея\n"))
        val items = p.programs[0]!!.single().items
        assertEquals(3, items[0].first)
        assertEquals(2, items[1].first)
    }

    @Test fun oneSideStaysItsOwnExercise() {
        val text = "Ноги разгибания сидя (на каждую ногу):\n26.11.26 30кг: 12 и 11 и 12\n\nРазгибания правой ноги (памп):\n27.11.26 без веса: 20"
        val p = parseNotes(listOf(text))
        // The AI gave both the same name; the one-side header keeps its own.
        val names = p.headers.associateWith { HeaderName("Разгибания ног сидя") }
        val r = buildGymImport(p, names, emptyMap(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        assertEquals(2, r.exercises.size)
        assertTrue(r.exercises.any { it.name == "Разгибания правой ноги" })
    }

    @Test fun extraSetHasNoRepHint() {
        val ex = Exercise(name = "Шея", top = 20)
        val h = listOf(listOf(GymSet(workoutId = "w", exerciseId = ex.id, idx = 0, kg = 25.0, reps = 18.0)))
        assertEquals(19.0, suggest(ex, h, 0).reps)
        assertEquals(25.0, suggest(ex, h, 1).kg)
        assertEquals(null, suggest(ex, h, 1).reps)
    }

    @Test fun rotation() {
        val a = Program(name = "А", pos = 0); val b = Program(name = "Б", pos = 1); val c = Program(name = "Выходная", pos = 2)
        val list = listOf(a, b, c)
        assertEquals(a, nextProgram(list, emptyList()))
        val w = Workout(date = LocalDate.now(), programId = c.id, start = 1, end = 2)
        assertEquals(a, nextProgram(list, listOf(w)))
        assertEquals(c, nextProgram(list, listOf(w.copy(programId = b.id))))
    }

    @Test fun formatsLikeTheNotes() {
        val sets = listOf(80.0 to 7.0, 80.0 to 6.0, 60.0 to 12.0).mapIndexed { i, (k, r) -> GymSet(workoutId = "", exerciseId = "", idx = i, kg = k, reps = r) }
        assertEquals("80: 7 и 6; 60: 12", formatSets(sets))
    }

    /** Set GYM_NOTES to a folder with the user's .txt notes to check the parser on them. */
    @Test fun realNotes() {
        val dir = System.getenv("GYM_NOTES")?.let(::File)?.takeIf { it.isDirectory } ?: return
        val files = dir.listFiles { f -> f.extension == "txt" }!!.sortedBy { it.name }
        val texts = files.map { it.readText() }
        val p = parseNotes(texts)
        // Every number of every dated exercise line is in the parsed sets (as weight, reps or note).
        var lines = 0
        for (s in p.sessions) {
            val src = texts[s.file].replace("\r", "").split('\n')[s.line]
            val rest = src.trim().replace(Regex("""^\d{1,2}[.\s]\d{1,2}[.\s](\d{4}|\d{2})\s*:?"""), "")
            val got = s.sets.flatMap { listOfNotNull(it.kg, it.reps) + numbersIn(it.note) } + numbersIn(s.note)
            val want = numbersIn(rest)
            val missing = want.toMutableList().also { m -> got.forEach { g -> m.remove(g) } }
            assertTrue("${files[s.file].name}:${s.line + 1} «$src» lost $missing from ${s.sets}", missing.isEmpty())
            lines++
        }
        val r = buildGymImport(p, emptyMap(), emptyMap(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        val out = StringBuilder()
        out.appendLine("lines $lines, sessions ${p.sessions.size}, exercises ${r.exercises.size}, workouts ${r.workouts.size}, sets ${r.sets.size}, weights ${r.weights.size}, notes ${r.notes.size}, dup ${r.duplicates}, conflicts ${r.conflicts.size}")
        r.conflicts.forEach { out.appendLine("conflict: $it") }
        r.exercises.sortedBy { it.name }.forEach { e -> out.appendLine("ex: ${e.name} | ${e.note} | step ${e.step} top ${e.top} ${e.load}") }
        r.programs.forEach { pr -> out.appendLine("program ${pr.name}: " + pr.items.joinToString(" + ") { it.sets.toString() + " " + it.options.joinToString("/") { id -> r.exercises.first { e -> e.id == id }.name } }) }
        p.notes.forEach { out.appendLine("note ${it.date} ${it.topic}: ${it.text}") }
        r.workouts.sortedBy { it.date }.forEach { w ->
            out.appendLine("${w.date} ${w.title}: " + r.sets.filter { it.workoutId == w.id }.groupBy { it.exerciseId }.entries.joinToString(" | ") { (id, l) ->
                r.exercises.first { it.id == id }.name + " " + formatSets(l) + (w.notes[id]?.let { " [$it]" } ?: "")
            })
        }
        File("build/gym-import.txt").writeText(out.toString())
        assertTrue(r.sets.isNotEmpty())
        assertTrue(r.exercises.none { it.load == Load.WEIGHT && it.name.isBlank() })
    }

    @Test fun supLinesBecomeSessions() {
        val notes = listOf(
            "Вес утром на голодный желудок:", "18.10.26 1 час на сапе", "21.10.26 76.1кг",
            "14.11.26 76.6кг и час на сапе + надувал его", "25.11.26 сап и надувал его", "26.11.26 сапоги купил",
        ).joinToString("\n")
        val r = buildGymImport(parseNotes(listOf(notes)), emptyMap(), emptyMap(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        assertEquals(listOf("2026-10-18", "2026-11-14", "2026-11-25"), r.sup.map { it.date.toString() })
        assertEquals(listOf(60, 60, null), r.sup.map { it.minutes })
        assertTrue(r.notes.none { app.eatezy.data.isSupNote(it.text) })
        assertEquals(listOf(76.1, 76.6), r.weights.sortedBy { it.date }.map { it.kg })
        // Again: nothing new.
        val again = buildGymImport(parseNotes(listOf(notes)), emptyMap(), emptyMap(), emptyList(), emptyList(), emptyList(), r.notes, r.weights, emptyList(), r.sup)
        assertEquals(0, again.sup.size)
        assertEquals(90, app.eatezy.data.supMinutes("полтора часа на сапе"))
        assertEquals(40, app.eatezy.data.supMinutes("сап 40 мин"))
        assertEquals(90, app.eatezy.data.supMinutes("сап 1,5 ч"))
    }
}
