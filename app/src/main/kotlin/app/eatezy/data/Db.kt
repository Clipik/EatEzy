package app.eatezy.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.LocalTime

val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false; encodeDefaults = true }

@Entity(tableName = "entries", indices = [Index("date")])
data class EntryRow(
    @PrimaryKey val id: String,
    val date: String,
    val time: String,
    val meal: String,
    val name: String,
    val emoji: String,
    val photo: String?,
    val grams: Double,
    val kcal: Double,
    val protein: Double,
    val carbs: Double,
    val fat: Double,
    val nutrients: String,
    val ingredients: String,
    val source: String,
    val note: String,
    val favorite: Boolean,
    val status: String,
    val error: String?,
    val createdAt: Long,
)

@Entity(tableName = "weights", indices = [Index("date")])
data class WeightRow(@PrimaryKey val id: String, val date: String, val kg: Double)

/** A body measurement in cm; [name] is [Measure.key]. Measuring again on the same day replaces it. */
@Entity(tableName = "measures", primaryKeys = ["date", "name"])
data class MeasureRow(val date: String, val name: String, val cm: Double) {
    /** Null for a measurement this version does not know. */
    fun toEntry(): MeasureEntry? = Measure.entries.find { it.key == name }?.let { MeasureEntry(LocalDate.parse(date), it, cm) }
}

@Entity(tableName = "chat")
data class ChatRow(@PrimaryKey(autoGenerate = true) val id: Long, val fromUser: Boolean, val text: String, val at: Long)

@Entity(tableName = "sleep", indices = [Index("bed"), Index("wake")])
data class SleepRow(
    @PrimaryKey val id: String,
    val bed: String?,
    val wake: String?,
    val source: String,
    /** "night" or "nap"; null on rows saved before the split (kind derived from the times). */
    val kind: String? = null,
)

fun SleepEntry.toRow() = SleepRow(id, bed?.toString(), wake?.toString(), source, withKind.kind)

/**
 * A legacy row with both ends null (or unparseable times) has no meaning; it is dropped here so it
 * can never crash [SleepEntry.date] or poison the averages. Null is also the "skip this row" signal
 * for [sleepEntries], which filters it out of every list the app sees.
 */
fun SleepRow.toEntry(): SleepEntry? {
    val bed = bed?.let { runCatching { java.time.LocalDateTime.parse(it) }.getOrNull() }
    val wake = wake?.let { runCatching { java.time.LocalDateTime.parse(it) }.getOrNull() }
    if (bed == null && wake == null) return null
    return SleepEntry(id, bed, wake, source, kind)
}

/** Rows to entries, dropping the meaningless ones (see [toEntry]). */
fun sleepEntries(rows: List<SleepRow>): List<SleepEntry> = rows.mapNotNull { it.toEntry() }

fun FoodEntry.toRow() = EntryRow(
    id, date.toString(), time.toString(), meal.key, name, emoji, photo, grams, kcal, protein, carbs, fat,
    json.encodeToString(nutrients), json.encodeToString(ingredients), source, note, favorite, status.name, error, createdAt,
)

fun EntryRow.toEntry() = FoodEntry(
    id = id, date = LocalDate.parse(date), time = LocalTime.parse(time), meal = Meal.of(meal), name = name, emoji = emoji,
    photo = photo, grams = grams, kcal = kcal, protein = protein, carbs = carbs, fat = fat,
    nutrients = runCatching { json.decodeFromString<Map<String, Double>>(nutrients) }.getOrDefault(emptyMap()),
    ingredients = runCatching { json.decodeFromString<List<Ingredient>>(ingredients) }.getOrDefault(emptyList()),
    source = source, note = note, favorite = favorite,
    status = runCatching { EntryStatus.valueOf(status) }.getOrDefault(EntryStatus.OK), error = error, createdAt = createdAt,
)

@Dao
interface EntryDao {
    @Query("SELECT * FROM entries WHERE date = :date ORDER BY time")
    fun day(date: String): Flow<List<EntryRow>>

    @Query("SELECT * FROM entries WHERE date BETWEEN :from AND :to ORDER BY date, time")
    fun range(from: String, to: String): Flow<List<EntryRow>>

    @Query("SELECT * FROM entries WHERE date BETWEEN :from AND :to ORDER BY date, time")
    suspend fun rangeOnce(from: String, to: String): List<EntryRow>

    @Query("SELECT * FROM entries ORDER BY date, time")
    suspend fun all(): List<EntryRow>

    @Query("SELECT * FROM entries WHERE id = :id")
    suspend fun get(id: String): EntryRow?

    @Query("SELECT * FROM entries WHERE id = :id")
    fun watch(id: String): Flow<EntryRow?>

    /** Every recognized entry, newest first: the whole diary, so the repeat search sees all of it. */
    @Query("SELECT * FROM entries WHERE status = 'OK' ORDER BY createdAt DESC")
    fun history(): Flow<List<EntryRow>>

    @Query("SELECT * FROM entries WHERE status = 'PENDING'")
    suspend fun pending(): List<EntryRow>

    @Query("SELECT * FROM entries WHERE favorite = 1 ORDER BY name")
    fun favorites(): Flow<List<EntryRow>>

    @Query("SELECT MIN(date) FROM entries")
    suspend fun firstDate(): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: EntryRow)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAll(rows: List<EntryRow>)

    @Query("DELETE FROM entries WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM entries")
    suspend fun clear()
}

@Dao
interface WeightDao {
    @Query("SELECT * FROM weights ORDER BY date")
    fun all(): Flow<List<WeightRow>>

    @Query("SELECT * FROM weights ORDER BY date")
    suspend fun allOnce(): List<WeightRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: WeightRow)

    @Query("DELETE FROM weights WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM weights")
    suspend fun clear()
}

@Dao
interface MeasureDao {
    @Query("SELECT * FROM measures ORDER BY date")
    fun all(): Flow<List<MeasureRow>>

    @Query("SELECT * FROM measures ORDER BY date")
    suspend fun allOnce(): List<MeasureRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: MeasureRow)

    @Query("DELETE FROM measures WHERE date = :date AND name = :name")
    suspend fun delete(date: String, name: String)

    @Query("DELETE FROM measures")
    suspend fun clear()
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat ORDER BY id")
    fun all(): Flow<List<ChatRow>>

    @Query("SELECT * FROM chat ORDER BY id DESC LIMIT :n")
    suspend fun last(n: Int): List<ChatRow>

    @Insert
    suspend fun put(row: ChatRow): Long

    @Query("DELETE FROM chat")
    suspend fun clear()
}

@Dao
interface SleepDao {
    /** Newest first, by wake time or bed time for a night still going. */
    @Query("SELECT * FROM sleep ORDER BY COALESCE(wake, bed) DESC")
    fun all(): Flow<List<SleepRow>>

    @Query("SELECT * FROM sleep ORDER BY COALESCE(wake, bed) DESC")
    suspend fun allOnce(): List<SleepRow>

    /** A night with a bedtime and no wake-up yet. */
    @Query("SELECT * FROM sleep WHERE wake IS NULL ORDER BY bed DESC LIMIT 1")
    suspend fun open(): SleepRow?

    @Query("SELECT * FROM sleep WHERE wake IS NULL ORDER BY bed DESC LIMIT 1")
    fun watchOpen(): Flow<SleepRow?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: SleepRow)

    @Query("DELETE FROM sleep WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM sleep")
    suspend fun clear()
}

@Entity(tableName = "gym_exercises")
@kotlinx.serialization.Serializable
data class ExerciseRow(@PrimaryKey val id: String, val name: String, val note: String, val step: Double, val top: Int, val load: String)

@Entity(tableName = "gym_workouts", indices = [Index("date")])
@kotlinx.serialization.Serializable
data class WorkoutRow(
    @PrimaryKey val id: String, val date: String, val programId: String?, val title: String, val startAt: Long?, val endAt: Long?,
    val note: String, val plan: String, val notes: String, val source: String,
)

@Entity(tableName = "gym_sets", indices = [Index("workoutId"), Index("exerciseId")])
@kotlinx.serialization.Serializable
data class SetRow(
    @PrimaryKey val id: String, val workoutId: String, val exerciseId: String, val idx: Int, val kg: Double?, val body: Boolean,
    val reps: Double?, val note: String, val at: Long?, val slot: Int? = null,
)

@Entity(tableName = "gym_programs")
@kotlinx.serialization.Serializable
data class ProgramRow(@PrimaryKey val id: String, val name: String, val pos: Int, val items: String)

@Entity(tableName = "gym_notes", indices = [Index("topic")])
@kotlinx.serialization.Serializable
data class GymNoteRow(@PrimaryKey val id: String, val date: String?, val topic: String, val text: String)

@Entity(tableName = "gym_sup", indices = [Index("date")])
@kotlinx.serialization.Serializable
data class SupRow(
    @PrimaryKey val id: String, val date: String, val startAt: Long?, val endAt: Long?, val minutes: Int?, val note: String, val source: String,
)

fun SupSession.toRow() = SupRow(id, date.toString(), start, end, minutes, note, source)
fun SupRow.toModel() = SupSession(id, LocalDate.parse(date), startAt, endAt, minutes, note, source)

fun Exercise.toRow() = ExerciseRow(id, name, note, step, top, load.name)
fun ExerciseRow.toModel() = Exercise(id, name, note, step, top, runCatching { Load.valueOf(load) }.getOrDefault(Load.WEIGHT))
fun Workout.toRow() = WorkoutRow(id, date.toString(), programId, title, start, end, note, json.encodeToString(plan), json.encodeToString(notes), source)
fun WorkoutRow.toModel() = Workout(
    id, LocalDate.parse(date), programId, title, startAt, endAt, note,
    runCatching { json.decodeFromString<List<PlanItem>>(plan) }.getOrDefault(emptyList()),
    runCatching { json.decodeFromString<Map<String, String>>(notes) }.getOrDefault(emptyMap()), source,
)
fun GymSet.toRow() = SetRow(id, workoutId, exerciseId, idx, kg, body, reps, note, at, slot)
fun SetRow.toModel() = GymSet(id, workoutId, exerciseId, idx, kg, body, reps, note, at, slot)
fun Program.toRow() = ProgramRow(id, name, pos, json.encodeToString(items))
fun ProgramRow.toModel() = Program(id, name, pos, runCatching { json.decodeFromString<List<PlanItem>>(items) }.getOrDefault(emptyList()))
fun GymNote.toRow() = GymNoteRow(id, date?.toString(), topic, text)
fun GymNoteRow.toModel() = GymNote(id, date?.let(LocalDate::parse), topic, text)

@Dao
interface GymDao {
    @Query("SELECT * FROM gym_exercises ORDER BY name") fun exercises(): Flow<List<ExerciseRow>>
    @Query("SELECT * FROM gym_exercises") suspend fun exercisesOnce(): List<ExerciseRow>
    @Query("SELECT * FROM gym_workouts ORDER BY date, startAt") fun workouts(): Flow<List<WorkoutRow>>
    @Query("SELECT * FROM gym_workouts ORDER BY date, startAt") suspend fun workoutsOnce(): List<WorkoutRow>
    @Query("SELECT * FROM gym_workouts WHERE id = :id") suspend fun workout(id: String): WorkoutRow?
    @Query("SELECT * FROM gym_sets") fun sets(): Flow<List<SetRow>>
    @Query("SELECT * FROM gym_sets") suspend fun setsOnce(): List<SetRow>
    @Query("SELECT * FROM gym_programs ORDER BY pos") fun programs(): Flow<List<ProgramRow>>
    @Query("SELECT * FROM gym_programs ORDER BY pos") suspend fun programsOnce(): List<ProgramRow>
    @Query("SELECT * FROM gym_notes") fun notes(): Flow<List<GymNoteRow>>
    @Query("SELECT * FROM gym_notes") suspend fun notesOnce(): List<GymNoteRow>
    @Query("SELECT * FROM gym_sup ORDER BY date, startAt") fun sup(): Flow<List<SupRow>>
    @Query("SELECT * FROM gym_sup ORDER BY date, startAt") suspend fun supOnce(): List<SupRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putExercises(rows: List<ExerciseRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putWorkouts(rows: List<WorkoutRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putSets(rows: List<SetRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putPrograms(rows: List<ProgramRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putNotes(rows: List<GymNoteRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putSup(rows: List<SupRow>)

    @Query("DELETE FROM gym_sets WHERE id = :id") suspend fun deleteSet(id: String)
    @Query("DELETE FROM gym_sets WHERE workoutId = :id") suspend fun deleteSetsOf(id: String)
    @Query("DELETE FROM gym_workouts WHERE id = :id") suspend fun deleteWorkout(id: String)
    @Query("DELETE FROM gym_programs WHERE id = :id") suspend fun deleteProgram(id: String)
    @Query("DELETE FROM gym_sets WHERE workoutId IN (SELECT id FROM gym_workouts WHERE source = 'import')") suspend fun deleteImportedSets()
    @Query("DELETE FROM gym_workouts WHERE source = 'import'") suspend fun deleteImportedWorkouts()
    @Query("DELETE FROM gym_exercises WHERE id IN (:ids)") suspend fun deleteExercises(ids: List<String>)
    @Query("DELETE FROM gym_notes WHERE id IN (:ids)") suspend fun deleteNotes(ids: List<String>)
    @Query("DELETE FROM gym_sup WHERE id = :id") suspend fun deleteSup(id: String)
    @Query("DELETE FROM gym_sup WHERE source = 'import'") suspend fun deleteImportedSup()

    @Query("DELETE FROM gym_exercises") suspend fun clearExercises()
    @Query("DELETE FROM gym_workouts") suspend fun clearWorkouts()
    @Query("DELETE FROM gym_sets") suspend fun clearSets()
    @Query("DELETE FROM gym_programs") suspend fun clearPrograms()
    @Query("DELETE FROM gym_notes") suspend fun clearNotes()
    @Query("DELETE FROM gym_sup") suspend fun clearSup()
}

@Database(entities = [EntryRow::class, WeightRow::class, ChatRow::class, SleepRow::class, ExerciseRow::class, WorkoutRow::class, SetRow::class, ProgramRow::class, GymNoteRow::class, SupRow::class, MeasureRow::class], version = 7, exportSchema = false)
abstract class Db : RoomDatabase() {
    abstract fun entries(): EntryDao
    abstract fun weights(): WeightDao
    abstract fun measures(): MeasureDao
    abstract fun chat(): ChatDao
    abstract fun sleep(): SleepDao
    abstract fun gym(): GymDao

    companion object {
        private val V1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `sleep` (`id` TEXT NOT NULL, `bed` TEXT, `wake` TEXT, `source` TEXT NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sleep_bed` ON `sleep` (`bed`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sleep_wake` ON `sleep` (`wake`)")
            }
        }

        private val V2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `gym_exercises` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `note` TEXT NOT NULL, `step` REAL NOT NULL, `top` INTEGER NOT NULL, `load` TEXT NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `gym_workouts` (`id` TEXT NOT NULL, `date` TEXT NOT NULL, `programId` TEXT, `title` TEXT NOT NULL, `startAt` INTEGER, `endAt` INTEGER, `note` TEXT NOT NULL, `plan` TEXT NOT NULL, `notes` TEXT NOT NULL, `source` TEXT NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_gym_workouts_date` ON `gym_workouts` (`date`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `gym_sets` (`id` TEXT NOT NULL, `workoutId` TEXT NOT NULL, `exerciseId` TEXT NOT NULL, `idx` INTEGER NOT NULL, `kg` REAL, `body` INTEGER NOT NULL, `reps` REAL, `note` TEXT NOT NULL, `at` INTEGER, PRIMARY KEY(`id`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_gym_sets_workoutId` ON `gym_sets` (`workoutId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_gym_sets_exerciseId` ON `gym_sets` (`exerciseId`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `gym_programs` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `pos` INTEGER NOT NULL, `items` TEXT NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `gym_notes` (`id` TEXT NOT NULL, `date` TEXT, `topic` TEXT NOT NULL, `text` TEXT NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_gym_notes_topic` ON `gym_notes` (`topic`)")
            }
        }

        private val V3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `gym_sets` ADD COLUMN `slot` INTEGER")
            }
        }

        private val V4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `gym_sup` (`id` TEXT NOT NULL, `date` TEXT NOT NULL, `startAt` INTEGER, `endAt` INTEGER, `minutes` INTEGER, `note` TEXT NOT NULL, `source` TEXT NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_gym_sup_date` ON `gym_sup` (`date`)")
            }
        }

        private val V5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                // Night vs nap: old rows keep kind NULL and derive it from their times.
                db.execSQL("ALTER TABLE `sleep` ADD COLUMN `kind` TEXT")
            }
        }

        private val V6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `measures` (`date` TEXT NOT NULL, `name` TEXT NOT NULL, `cm` REAL NOT NULL, PRIMARY KEY(`date`, `name`))")
            }
        }

        fun open(context: Context): Db = Room.databaseBuilder(context, Db::class.java, "eatezy.db").addMigrations(V1_2, V2_3, V3_4, V4_5, V5_6, V6_7).build()
    }
}
