package app.eatezy

import app.eatezy.ai.AiClient
import app.eatezy.ai.Connection
import app.eatezy.ai.DECADANS
import app.eatezy.ai.GEMINI
import app.eatezy.ai.Msg
import app.eatezy.ai.OPENROUTER
import app.eatezy.ai.foodSystemPrompt
import app.eatezy.ai.parseFoodGuess
import app.eatezy.ai.parseGeminiModels
import app.eatezy.ai.parseDecadansModels
import app.eatezy.ai.parseOpenrouterModels
import app.eatezy.ai.parseProduct
import app.eatezy.ai.plausible
import app.eatezy.data.AiConfig
import app.eatezy.data.FoodEntry
import app.eatezy.data.Ingredient
import app.eatezy.data.Meal
import app.eatezy.data.ModelRef
import app.eatezy.data.Nutrients
import app.eatezy.data.Targets
import app.eatezy.data.exportDiary
import app.eatezy.data.importDiary
import app.eatezy.ui.searchFoods
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalTime

class LogicTest {
    private val sample = """
    {"export":{"app":"Fud AI","format_version":"1.5"},"days":[{"date":"2026-11-24",
     "targets":{"calories":2100,"protein_g":160.0,"carbs_g":298.0,"fat_g":30.0},
     "meals":[{"type":"lunch","items":[{"entry_id":"e1","name":"Spaghetti","quantity_g":80.0,"calories":103,
       "protein_g":3.2,"carbs_g":17.1,"fat_g":2.3,"sugar_g":2.0,"vitamin_c_mg":null,"sodium_mg":120.0,
       "supplemental_nutrients_g":{"taurine":0.4,"creatine":0.0},"time":"12:19","source":"ai_estimated","note":"n",
       "ingredients":[{"name":"Pasta","quantity_g":45.7,"calories":71,"protein_g":2.5,"carbs_g":14.4,"fat_g":0.3},
                      {"name":"Sauce","quantity_g":34.3,"calories":32,"protein_g":0.7,"carbs_g":2.7,"fat_g":2.0}]}]}],
     "water_entries":[],"water_total_ml":0}]}
    """

    @Test fun importsFudExport() {
        val r = importDiary(sample)
        assertEquals(1, r.entries.size)
        val e = r.entries.first()
        assertEquals("e1", e.id)
        assertEquals(Meal.LUNCH, e.meal)
        assertEquals(LocalTime.of(12, 19), e.time)
        assertEquals(103.0, e.kcal, 0.01)
        assertEquals(2, e.ingredients.size)
        assertEquals(0.4, e.nutrients["taurine_g"]!!, 0.001)
        assertNull(e.nutrients["creatine_g"])
        assertEquals(120.0, e.nutrients["sodium_mg"]!!, 0.01)
        assertEquals(2100.0, r.targets!!.kcal, 0.01)
    }

    @Test fun exportImportRoundTrip() {
        val r = importDiary(sample)
        val back = importDiary(exportDiary(r.entries, emptyList(), Targets(kcal = 2100.0)))
        val a = r.entries.first()
        val b = back.entries.first()
        assertEquals(a.id, b.id)
        assertEquals(a.name, b.name)
        assertEquals(a.nutrients, b.nutrients)
        assertEquals(a.ingredients.map { it.name }, b.ingredients.map { it.name })
    }

    /** A real Fud AI export, when FUD_EXPORT points to one (personal data stays out of the repo). */
    @Test fun importsRealExportWithoutLoss() {
        val f = File(System.getenv("FUD_EXPORT") ?: "none")
        if (!f.exists()) return
        val text = f.readText()
        val r = importDiary(text)
        assertEquals(707, r.entries.size)
        assertEquals(292, r.entries.count { it.ingredients.isNotEmpty() })
        val again = importDiary(exportDiary(r.entries, emptyList(), r.targets!!))
        assertEquals(r.entries.size, again.entries.size)
        val byId = again.entries.associateBy { it.id }
        for (e in r.entries) {
            val x = byId.getValue(e.id)
            assertEquals(e.name, x.name)
            assertEquals(e.kcal, x.kcal, 0.51)
            assertEquals(e.protein, x.protein, 0.051)
            assertEquals(e.nutrients.keys, x.nutrients.keys)
            assertEquals(e.ingredients.size, x.ingredients.size)
        }
    }

    @Test fun scalingIngredientRecomputesDish() {
        val e = FoodEntry(
            date = LocalDate.now(), time = LocalTime.NOON, meal = Meal.LUNCH, name = "x", grams = 200.0,
            kcal = 300.0, protein = 20.0, carbs = 30.0, fat = 10.0,
        ).withIngredients(
            listOf(
                Ingredient("rice", 150.0, 195.0, 4.0, 42.0, 0.5, mapOf("fiber_g" to 1.0)),
                Ingredient("chicken", 100.0, 165.0, 31.0, 0.0, 3.6),
            ),
        )
        assertEquals(360.0, e.kcal, 0.01)
        val doubled = e.withIngredientGrams(0, 300.0)
        assertEquals(195.0 * 2 + 165.0, doubled.kcal, 0.01)
        assertEquals(400.0, doubled.grams, 0.01)
        assertEquals(2.0, doubled.nutrients["fiber_g"]!!, 0.001)
        val half = doubled.withGrams(200.0)
        assertEquals((195.0 * 2 + 165.0) / 2, half.kcal, 0.01)
        assertEquals(150.0, half.ingredients[0].grams, 0.01)
    }

    /** Typing an amount passes through 0 ("300" → "00" → "300"); it must not wipe the nutrition. */
    @Test fun zeroAmountDoesNotZeroNutrition() {
        val one = FoodEntry(
            date = LocalDate.now(), time = LocalTime.NOON, meal = Meal.LUNCH, name = "Non Fat Milk", grams = 100.0,
            kcal = 35.0, protein = 3.4, carbs = 5.0, fat = 0.1,
            nutrients = mapOf("sugar_g" to 5.0),
        ).withIngredients(listOf(Ingredient("Non Fat Milk", 300.0, 105.0, 10.2, 15.0, 0.3, mapOf("sugar_g" to 15.0))))
        assertEquals(105.0, one.kcal, 0.01)
        assertEquals(300.0, one.grams, 0.01)

        // Ingredient field: "300" → "00" → "300"
        val atZero = one.withIngredientGrams(0, 0.0)
        assertEquals(105.0, atZero.kcal, 0.01)
        assertEquals(300.0, atZero.grams, 0.01)
        val back = atZero.withIngredientGrams(0, 300.0)
        assertEquals(105.0, back.kcal, 0.01)
        assertEquals(10.2, back.protein, 0.01)
        assertEquals(15.0, back.ingredients[0].nutrients["sugar_g"]!!, 0.01)
        val halfIng = back.withIngredientGrams(0, 150.0)
        assertEquals(52.5, halfIng.kcal, 0.01)
        assertEquals(150.0, halfIng.grams, 0.01)

        // Amount field: "300" → "00" → "150"
        val amountZero = one.withGrams(0.0)
        assertEquals(105.0, amountZero.kcal, 0.01)
        assertEquals(300.0, amountZero.ingredients[0].grams, 0.01)
        val half = amountZero.withGrams(150.0)
        assertEquals(52.5, half.kcal, 0.01)
        assertEquals(150.0, half.grams, 0.01)
        assertEquals(150.0, half.ingredients[0].grams, 0.01)
    }

    /** An entry without its own weight still scales off its ingredients when its amount is set. */
    @Test fun weightlessEntryScalesFromIngredients() {
        val e = FoodEntry(
            date = LocalDate.now(), time = LocalTime.NOON, meal = Meal.LUNCH, name = "x", grams = 0.0,
            kcal = 0.0, protein = 0.0, carbs = 0.0, fat = 0.0,
        ).withIngredients(listOf(Ingredient("milk", 200.0, 100.0, 6.0, 10.0, 2.0)))
        assertEquals(200.0, e.grams, 0.01)
        val half = e.copy(grams = 0.0).withGrams(100.0)
        assertEquals(100.0, half.grams, 0.01)
        assertEquals(50.0, half.kcal, 0.01)
        assertEquals(100.0, half.ingredients[0].grams, 0.01)
    }

    @Test fun parsesAiAnswerWrappedInText() {
        val g = parseFoodGuess(
            """Here you go:
```json
{"name":"Паста","emoji":"🍝","items":[{"n":"Спагетти","g":"150","kcal":220,"p":8,"c":43.5,"f":"1,3","x":{"fiber_g":2.5,"bogus":5,"sugar_g":0}}]}
```""",
        )
        assertEquals("Паста", g.name)
        assertEquals(1, g.ingredients.size)
        assertEquals(150.0, g.ingredients[0].grams, 0.01)
        assertEquals(1.3, g.ingredients[0].fat, 0.01)
        assertEquals(mapOf("fiber_g" to 2.5), g.ingredients[0].nutrients)
    }

    @Test fun rejectsBrokenAiAnswer() {
        assertTrue(runCatching { parseFoodGuess("sorry, I can't") }.isFailure)
        assertTrue(runCatching { parseFoodGuess("""{"name":"x","items":[]}""") }.isFailure)
        // Template echoed back with zeros and placeholders.
        assertTrue(runCatching { parseFoodGuess("""{"name":"x","items":[{"n":"bread","g":"grams","kcal":0,"p":0,"c":0,"f":0,"x":{"key":"value"}}]}""") }.isFailure)
    }

    @Test fun offPlausibility() {
        assertTrue(plausible(389.0, 13.0, 68.0, 7.0)) // oats
        assertTrue(plausible(0.0, 0.0, 0.0, 0.0)) // water
        assertFalse(plausible(52.0, 13.0, 68.0, 7.0)) // per-serving kcal mixed with per-100g macros
        assertFalse(plausible(500.0, 80.0, 60.0, 10.0)) // more than 100 g of macros in 100 g
    }

    @Test fun offProductNeedsCompleteData() {
        val ok = """{"product":{"product_name":"Milk","brands":"Foremost","nutriments":{"energy-kcal_100g":64,"proteins_100g":3.3,"carbohydrates_100g":4.8,"fat_100g":3.6,"sodium_100g":0.044},"serving_quantity":"200"}}"""
        val p = parseProduct("123", ok)
        assertNotNull(p)
        assertEquals(200.0, p!!.suggestedGrams, 0.01)
        assertEquals(44.0, p.per100.nutrients["sodium_mg"]!!, 0.01)
        val missing = """{"product":{"product_name":"Milk","nutriments":{"energy-kcal_100g":64,"proteins_100g":3.3}}}"""
        assertNull(parseProduct("123", missing))
    }

    @Test fun openrouterListKeepsBigProvidersAndMarksVision() {
        val text = """{"data":[
          {"id":"openai/gpt-5-mini","name":"GPT-5 mini","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]},"pricing":{"prompt":"0.0000002","completion":"0.000001"}},
          {"id":"google/gemma-3-27b-it:free","name":"Gemma 3","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]},"pricing":{"prompt":"0","completion":"0"}},
          {"id":"qwen/qwen3-max","name":"Qwen3 Max","architecture":{"input_modalities":["text"],"output_modalities":["text"]},"pricing":{"prompt":"0.000001","completion":"0.000005"}},
          {"id":"deepseek/deepseek-chat","name":"DeepSeek","architecture":{"input_modalities":["text"],"output_modalities":["text"]},"pricing":{"prompt":"0","completion":"0"}},
          {"id":"openai/gpt-image","name":"Img","architecture":{"input_modalities":["text","image"],"output_modalities":["image","text"]},"pricing":{"prompt":"0","completion":"0"}},
          {"id":"someone/vision","name":"Other","architecture":{"input_modalities":["image"],"output_modalities":["text"]},"pricing":{"prompt":"0","completion":"0"}}
        ]}"""
        val all = parseOpenrouterModels(text)
        assertEquals(listOf("openrouter/auto", "openrouter/free", "openai/gpt-5-mini", "google/gemma-3-27b-it:free", "qwen/qwen3-max"), all.map { it.id })
        // Text-only models stay for the coach but are marked, so food recognition can skip them.
        assertFalse(all.first { it.id == "qwen/qwen3-max" }.vision)
        assertTrue(all.first { it.id == "openai/gpt-5-mini" }.vision)
        assertTrue(parseOpenrouterModels(text).first { it.id.startsWith("google") }.free)
    }

    @Test fun decadansListIsCheapestFirstWithoutRouters() {
        val text = """{"text":[
          {"name":"Авто","id":"openrouter/auto-beta","vision":true,"price_per_m":{"in":862.5,"out":4312.5}},
          {"name":"Claude Opus 5.6","id":"anthropic/claude-opus-5.6","vision":true,"price_per_m":{"in":1150,"out":5750}},
          {"name":"Claude Haiku 5.5","id":"anthropic/claude-haiku-5.5","vision":true,"price_per_m":{"in":28.75,"out":143.75}},
          {"name":"Text only","id":"some/text","vision":false,"price_per_m":null}
        ],"image":[{"name":"Img","id":"some/image"}]}"""
        val list = parseDecadansModels(text)
        assertEquals(listOf("anthropic/claude-haiku-5.5", "anthropic/claude-opus-5.6", "some/text"), list.map { it.id })
        assertTrue(list.all { it.provider == DECADANS && !it.free })
        assertTrue(list.first().vision)
        assertFalse(list.last().vision)
    }

    @Test fun decadansGetsThePhotoAndItsOwnKey() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"choices":[{"finish_reason":"stop","message":{"content":"{}"}}]}"""))
            val client = AiClient(decadansBase = server.url("").toString().trimEnd('/'))
            val answer = runBlocking {
                client.complete(ModelRef(DECADANS, "anthropic/claude-haiku-5.5"), "fai-1", "s", listOf(Msg(true, "food", listOf(byteArrayOf(1)))), true)
            }
            assertEquals("{}", answer)
            val request = server.takeRequest()
            assertEquals("/v1/chat/completions", request.path)
            assertEquals("Bearer fai-1", request.getHeader("Authorization"))
            val body = request.body.readUtf8()
            assertTrue("anthropic/claude-haiku-5.5" in body && "data:image/jpeg;base64," in body)
        }
    }

    @Test fun theSitesCodeBecomesAKeyAndAModel() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"key":"fai-9","model":{"id":"anthropic/claude-haiku-5.5","name":"Claude Haiku 5.5"},"balance":150,"records":520}"""))
            server.enqueue(MockResponse().setResponseCode(410).setBody("""{"error":"Ссылка устарела","code":"connect_code_invalid"}"""))
            val client = AiClient(decadansBase = server.url("").toString().trimEnd('/'))
            val c = runBlocking { client.connectDecadans("ABCD-EFGH") }
            assertEquals(Connection("fai-9", ModelRef(DECADANS, "anthropic/claude-haiku-5.5", "Claude Haiku 5.5"), 150, 520), c)
            val request = server.takeRequest()
            assertEquals("/v1/connect/exchange", request.path)
            assertEquals("""{"code":"ABCD-EFGH","app":"eatezy"}""", request.body.readUtf8())
            val refused = runCatching { runBlocking { client.connectDecadans("ABCD-EFGH") } }.exceptionOrNull()
            assertEquals("Ссылка устарела", refused?.message)
        }
    }

    @Test fun connectingKeepsTheModelsChosenBefore() {
        val haiku = ModelRef(DECADANS, "anthropic/claude-haiku-5.5")
        val gemini = ModelRef(GEMINI, "gemini-2.5-flash")
        val opus = ModelRef(DECADANS, "anthropic/claude-opus-5.6")
        assertEquals(listOf(haiku), AiConfig().withDecadans("fai-1", haiku).chain)
        assertEquals(listOf(haiku, gemini), AiConfig(chain = listOf(gemini)).withDecadans("fai-1", haiku).chain)
        assertEquals(listOf(opus), AiConfig(decadansKey = "old", chain = listOf(opus)).withDecadans("fai-1", haiku).chain)
    }

    @Test fun eachProviderUsesItsOwnKey() {
        val cfg = AiConfig(decadansKey = "fai-1", geminiKey = "AIza")
        assertEquals("fai-1", cfg.keyFor(DECADANS))
        assertEquals("", cfg.keyFor(OPENROUTER))
        assertEquals(listOf(DECADANS, GEMINI), cfg.connected)
    }

    @Test fun geminiListMarksFree() {
        val text = """{"models":[
          {"name":"models/gemini-2.5-pro","displayName":"Gemini 2.5 Pro","supportedGenerationMethods":["generateContent"]},
          {"name":"models/gemini-2.5-flash","displayName":"Gemini 2.5 Flash","supportedGenerationMethods":["generateContent"]},
          {"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]},
          {"name":"models/gemini-2.5-flash-preview-tts","supportedGenerationMethods":["generateContent"]}
        ]}"""
        val list = parseGeminiModels(text)
        assertEquals(setOf("gemini-2.5-pro", "gemini-2.5-flash"), list.map { it.id }.toSet())
        assertTrue(list.first { it.id == "gemini-2.5-flash" }.free)
        assertFalse(list.first { it.id == "gemini-2.5-pro" }.free)
    }

    @Test fun promptAsksForEveryNutrient() {
        val all = Nutrients.aiCoreKeys + Nutrients.aiOptionalKeys + Nutrients.aiRareKeys
        assertEquals(Nutrients.all.map { it.key }.toSet(), all.toSet())
        assertEquals(all.size, all.toSet().size)
        val prompt = foodSystemPrompt("ru")
        assertTrue(prompt.contains("fiber_g") && prompt.contains("sodium_mg"))
    }

    @Test fun aiReportHasDaysStepsAndNutrients() {
        val d1 = LocalDate.of(2026, 11, 26)
        val d2 = LocalDate.of(2026, 11, 27)
        val e = FoodEntry(
            date = d1, time = LocalTime.of(13, 5), meal = Meal.LUNCH, name = "Borscht", grams = 350.0, kcal = 280.0,
            protein = 12.0, carbs = 30.0, fat = 11.0, nutrients = mapOf("fiber_g" to 6.0, "sodium_mg" to 900.0),
            ingredients = listOf(Ingredient("Beet", 150.0, 60.0, 2.0, 13.0, 0.2), Ingredient("Beef", 80.0, 150.0, 18.0, 0.0, 8.0)),
        )
        val r = app.eatezy.data.aiReport(
            d1, d2, listOf(e), listOf(app.eatezy.data.WeightEntry(date = d2, kg = 80.4)),
            mapOf(d1 to app.eatezy.health.DayActivity(9500, 2600.0)), app.eatezy.data.Prefs(), ru = true,
            now = d2.atTime(20, 0),
        )
        println(r)
        assertTrue(r.contains("2026-11-26 — 2026-11-27"))
        assertTrue(r.contains("Borscht, 350 g"))
        assertTrue(r.contains("Beet 150 g"))
        assertTrue(r.contains("Шаги: 9500"))
        assertTrue(r.contains("баланс -2320 kcal"))
        assertTrue(r.contains("Клетчатка 6"))
        assertTrue(r.contains("Еда не записана"))
        assertTrue(r.contains("80.4 kg"))
        assertEquals(LocalDate.of(2026, 11, 22), app.eatezy.data.Period.WEEK.from(LocalDate.of(2026, 11, 28), null))
    }

    @Test fun measurementsAreOptionalAndReported() {
        val waist = app.eatezy.data.Measure.WAIST
        // A profile saved before measurements existed still loads.
        val old = app.eatezy.data.json.decodeFromString<app.eatezy.data.Prefs>("""{"profile":{"heightCm":180.0,"weightKg":80.0}}""")
        assertTrue(old.profile.measured.isEmpty())
        val p = old.copy(profile = old.profile.withMeasure(app.eatezy.data.Measure.BICEPS, 36.0).withMeasure(waist, 84.5))
        assertEquals(old.goals, p.goals)
        val d = LocalDate.of(2026, 11, 27)
        fun report(x: app.eatezy.data.Prefs) = app.eatezy.data.aiReport(d, d, emptyList(), emptyList(), emptyMap(), x, ru = true, now = d.atTime(20, 0))
        assertTrue(report(p).contains("Обхваты: талия 84.5 cm, бицепс 36 cm"))
        assertFalse(report(old).contains("Обхваты"))
        assertEquals(setOf("biceps"), p.profile.withMeasure(waist, 0.0).measures.keys)
    }

    @Test fun repeatSearchIgnoresCaseAndPutsPrefixFirst() {
        fun f(name: String, id: String) = FoodEntry(
            id = id, date = LocalDate.now(), time = LocalTime.NOON, meal = Meal.LUNCH,
            name = name, grams = 100.0, kcal = 100.0, protein = 0.0, carbs = 0.0, fat = 0.0,
        )
        val list = listOf(f("Салат с курицей", "a"), f("Курица гриль", "b"), f("Плов", "c"))
        // Cyrillic case folds too ("Курица" is found by "кур"), and a name starting with the query comes first.
        assertEquals(listOf("Курица гриль", "Салат с курицей"), searchFoods(list, " КУР ").map { it.name })
        assertEquals(list, searchFoods(list, "   "))
        assertEquals(emptyList<FoodEntry>(), searchFoods(list, "рыба"))
        assertEquals(listOf("Плов"), searchFoods(list, "пло").map { it.name })
    }
}
