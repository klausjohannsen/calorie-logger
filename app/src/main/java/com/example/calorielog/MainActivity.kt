package com.example.calorielog

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Paint
import android.app.DatePickerDialog
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CardElevation
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.compose.foundation.shape.RoundedCornerShape
import java.time.LocalDate
import java.io.OutputStreamWriter
import java.io.File
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- Data model ----------

data class Nutrient(
    val id: Long,
    val name: String,
    val unit: String,
    val sortOrder: Int
)

const val FOOD_DATABASE_VERSION = 106
const val OMEGA_3_NUTRIENT_ID = 9L
const val OMEGA_3_DAILY_REFERENCE_GRAMS = 1.5

enum class FoodItemType(val databaseValue: String, val displayLabel: String) {
    FOOD("food", "Food"),
    BEVERAGE("beverage", "Beverage");

    companion object {
        fun fromDatabaseValue(value: String?): FoodItemType =
            values().firstOrNull { it.databaseValue == value?.trim()?.lowercase() } ?: FOOD
    }
}

fun filterFoodItemsByType(items: List<FoodItem>, type: FoodItemType): List<FoodItem> =
    items.filter { it.type == type }

fun normalizeFoodDatabaseName(name: String): String = name.trim().lowercase(Locale.ROOT)

fun duplicateNormalizedFoodNames(names: Iterable<String>): List<String> =
    names.groupBy(::normalizeFoodDatabaseName)
        .filterValues { it.size > 1 }
        .keys
        .sorted()

fun foodDatabaseCsvHeader(nutrients: List<Nutrient>): List<String> =
    listOf("id", "name", "unit", "type") + nutrients.map { csvHeaderForNutrient(it.name) }

data class FoodItem(
    val id: Long,
    val name: String,
    val defaultUnit: String,
    val type: FoodItemType = FoodItemType.FOOD
)

data class DailyEntry(
    val id: Long,
    val date: String,
    val name: String,
    val entryType: String,
    val quantity: Double,
    val unit: String,
    val nutrients: Map<Long, Double>
)

data class PendingDatabaseCopy(
    val entry: DailyEntry,
    val type: FoodItemType
)

data class SkippedDay(
    val date: String,
    val comment: String
)

data class MonthlyAverageSummary(
    val monthStart: LocalDate,
    val includedCalendarDays: Int,
    val skippedDays: Int,
    val observedIntakeDays: Int,
    val averages: Map<Long, Double>,
    val averageCaloriesConsumed: Double?,
    val averageCaloriesUsed: Double?,
    val averageCalorieDifference: Double?,
    val totalCalorieDifference: Double?,
    val elapsedCalendarDays: Int
)

data class DailyMetricSummary(
    val date: LocalDate,
    val hasIntakeEntries: Boolean,
    val isSkipped: Boolean,
    val isCompleted: Boolean,
    val nutrientTotals: Map<Long, Double>?,
    val caloriesUsed: Double?,
    val calorieDifference: Double?,
    val bodyFatEquivalentGrams: Double?,
    val caloriesConsumed: Double? = null
) {
    val isObservedIntakeDay: Boolean
        get() = isCompleted && hasIntakeEntries && !isSkipped
}

fun averageAcrossDays(total: Double, dayCount: Int): Double =
    if (dayCount > 0) total / dayCount else 0.0

fun averageKnownValue(total: Double, knownDayCount: Int): Double? =
    if (knownDayCount > 0) total / knownDayCount else null

fun calculateAverageCalorieDifference(
    totalCaloriesEatenOnKnownUseDays: Double,
    totalCaloriesUsed: Double,
    knownUseDays: Int
): Double? = averageKnownValue(
    totalCaloriesEatenOnKnownUseDays - totalCaloriesUsed,
    knownUseDays
)

const val KCAL_PER_GRAM_BODY_FAT = 7.7

fun calculateBodyFatEquivalentGrams(totalCalorieDifference: Double?): Double? =
    totalCalorieDifference?.div(KCAL_PER_GRAM_BODY_FAT)

fun buildMonthlyDailySeries(
    monthStart: LocalDate,
    today: LocalDate,
    nutrients: List<Nutrient>,
    intakeDates: Set<LocalDate>,
    nutrientTotalsByDate: Map<LocalDate, Map<Long, Double>>,
    skippedDates: Set<LocalDate>,
    caloriesUsedByDate: Map<LocalDate, Double>
): List<DailyMetricSummary> {
    val start = monthStart.withDayOfMonth(1)
    return (0 until start.lengthOfMonth()).map { offset ->
        val date = start.plusDays(offset.toLong())
        val hasIntakeEntries = date in intakeDates
        val isSkipped = date in skippedDates
        val isCompleted = date.isBefore(today)
        val observed = isCompleted && hasIntakeEntries && !isSkipped
        val isCompletedNonSkipped = isCompleted && !isSkipped
        val totals = if (observed) {
            nutrients.associate { nutrient ->
                nutrient.id to (nutrientTotalsByDate[date]?.get(nutrient.id) ?: 0.0)
            }
        } else {
            null
        }
        val caloriesConsumed = if (observed) nutrientTotalsByDate[date]?.get(1L) else null
        val caloriesUsed = if (isCompletedNonSkipped) caloriesUsedByDate[date] else null
        val calorieDifference = if (caloriesConsumed != null && caloriesUsed != null) {
            caloriesConsumed - caloriesUsed
        } else {
            null
        }
        DailyMetricSummary(
            date = date,
            hasIntakeEntries = hasIntakeEntries,
            isSkipped = isSkipped,
            isCompleted = isCompleted,
            nutrientTotals = totals,
            caloriesConsumed = caloriesConsumed,
            caloriesUsed = caloriesUsed,
            calorieDifference = calorieDifference,
            bodyFatEquivalentGrams = calculateBodyFatEquivalentGrams(calorieDifference)
        )
    }
}

fun summarizeMonthlyDailySeries(
    monthStart: LocalDate,
    dailySeries: List<DailyMetricSummary>,
    nutrients: List<Nutrient>,
    includedCalendarDays: Int,
    elapsedCalendarDays: Int
): MonthlyAverageSummary {
    val observedDays = dailySeries.filter { it.isObservedIntakeDay }
    val validIntakeDays = observedDays.filter { it.caloriesConsumed != null }
    val validUseDays = dailySeries.filter {
        it.isCompleted && !it.isSkipped && it.caloriesUsed != null
    }
    val validCalorieDifferenceDays = dailySeries.filter {
        it.isCompleted && !it.isSkipped &&
            it.caloriesConsumed != null && it.caloriesUsed != null
    }.mapNotNull { it.calorieDifference }
    val totalCalorieDifference = validCalorieDifferenceDays.takeIf { it.isNotEmpty() }?.sum()
    val totalCaloriesConsumed = validIntakeDays.sumOf { it.caloriesConsumed ?: 0.0 }
    val totalCaloriesUsed = validUseDays.sumOf { it.caloriesUsed ?: 0.0 }
    val averages = nutrients.associate { nutrient ->
        nutrient.id to averageAcrossDays(
            observedDays.sumOf { it.nutrientTotals?.get(nutrient.id) ?: 0.0 },
            observedDays.size
        )
    }
    return MonthlyAverageSummary(
        monthStart = monthStart.withDayOfMonth(1),
        includedCalendarDays = includedCalendarDays,
        skippedDays = dailySeries.count { it.isCompleted && it.isSkipped },
        observedIntakeDays = observedDays.size,
        averages = averages,
        averageCaloriesConsumed = averageKnownValue(totalCaloriesConsumed, validIntakeDays.size),
        averageCaloriesUsed = averageKnownValue(totalCaloriesUsed, validUseDays.size),
        averageCalorieDifference = averageKnownValue(
            validCalorieDifferenceDays.sum(),
            validCalorieDifferenceDays.size
        ),
        totalCalorieDifference = totalCalorieDifference,
        elapsedCalendarDays = elapsedCalendarDays
    )
}

fun elapsedCalendarDays(monthStart: LocalDate, today: LocalDate): Int {
    val month = monthStart.withDayOfMonth(1)
    val currentMonth = today.withDayOfMonth(1)
    return when {
        month.isBefore(currentMonth) -> month.lengthOfMonth()
        month == currentMonth -> (today.dayOfMonth - 1).coerceAtLeast(0)
        else -> 0
    }
}

data class NutrientSourceContribution(
    val sourceName: String,
    val amount: Double
)

data class NutrientContributionDialogState(
    val nutrient: Nutrient,
    val title: String,
    val subtitle: String,
    val contributions: List<NutrientSourceContribution>
)

data class FoodImportResult(
    val inserted: Int,
    val updated: Int,
    val skipped: Int,
    val errors: List<String>
)

// ---------- Local SQLite database ----------

class CalorieDbHelper(context: Context) : SQLiteOpenHelper(context, "calorie_log.db", null, FOOD_DATABASE_VERSION) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE nutrients (
                id INTEGER PRIMARY KEY,
                name TEXT NOT NULL,
                unit TEXT NOT NULL,
                sort_order INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE food_items (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                default_unit TEXT NOT NULL,
                item_type TEXT NOT NULL DEFAULT 'food'
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE food_nutrients (
                food_item_id INTEGER NOT NULL,
                nutrient_id INTEGER NOT NULL,
                amount_per_unit REAL NOT NULL,
                PRIMARY KEY(food_item_id, nutrient_id)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE daily_log_entries (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                date TEXT NOT NULL,
                name TEXT NOT NULL,
                entry_type TEXT NOT NULL,
                quantity REAL NOT NULL,
                unit TEXT NOT NULL,
                source_food_item_id INTEGER,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE daily_log_nutrients (
                entry_id INTEGER NOT NULL,
                nutrient_id INTEGER NOT NULL,
                amount REAL NOT NULL,
                PRIMARY KEY(entry_id, nutrient_id)
            )
            """.trimIndent()
        )
        ensureSkippedDaysTable(db)
        ensureDayEnergyTable(db)
        ensureMetadataTable(db)
        seedNutrients(db)
        seedStarterFoodsIfNeeded(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (!columnExists(db, "daily_log_entries", "unit")) {
            db.execSQL("ALTER TABLE daily_log_entries ADD COLUMN unit TEXT NOT NULL DEFAULT ''")
        }
        if (!columnExists(db, "daily_log_entries", "source_food_item_id")) {
            db.execSQL("ALTER TABLE daily_log_entries ADD COLUMN source_food_item_id INTEGER")
        }
        if (!columnExists(db, "daily_log_entries", "created_at")) {
            db.execSQL("ALTER TABLE daily_log_entries ADD COLUMN created_at INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 106 && !columnExists(db, "food_items", "item_type")) {
            db.execSQL("ALTER TABLE food_items ADD COLUMN item_type TEXT NOT NULL DEFAULT 'food'")
        }
        ensureSkippedDaysTable(db)
        ensureDayEnergyTable(db)
        ensureMetadataTable(db)
        seedNutrients(db)
        seedStarterFoodsIfNeeded(db)
    }


    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // During development we may accidentally install a build with a lower DB version.
        // Treat it like an upgrade so the app does not crash on start.
        onUpgrade(db, oldVersion, newVersion)
    }

    private fun ensureSkippedDaysTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS skipped_days (
                date TEXT PRIMARY KEY,
                comment TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }


    private fun ensureDayEnergyTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS day_energy (
                date TEXT PRIMARY KEY,
                calories_used REAL NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun ensureMetadataTable(db: SQLiteDatabase) {
        // No metadata table is needed in this version.
        // Keeping this no-op avoids migration trouble with older local databases.
    }

    private fun columnExists(db: SQLiteDatabase, tableName: String, columnName: String): Boolean {
        val cursor = db.rawQuery("PRAGMA table_info($tableName)", emptyArray())
        cursor.use {
            while (it.moveToNext()) {
                if (it.getString(1) == columnName) return true
            }
        }
        return false
    }

    private fun seedNutrients(db: SQLiteDatabase) {
        val defaults = listOf(
            NutrientSeed(1L, "Calories", "kcal", 0),
            NutrientSeed(2L, "Carbs", "g", 1),
            NutrientSeed(3L, "Protein", "g", 2),
            NutrientSeed(4L, "Fat", "g", 3),
            NutrientSeed(5L, "SFA", "g", 4),
            NutrientSeed(6L, "MUFA", "g", 5),
            NutrientSeed(7L, "PUFA", "g", 6),
            NutrientSeed(9L, "Omega-3", "g", 7),
            NutrientSeed(8L, "Omega-6", "g", 8),
            NutrientSeed(10L, "Fiber", "g", 9),
            NutrientSeed(11L, "Vitamin C", "mg", 10),
            NutrientSeed(12L, "Vitamin B12", "mcg", 11),
            NutrientSeed(13L, "Vitamin D", "mcg", 12),
            NutrientSeed(14L, "Calcium", "mg", 13),
            NutrientSeed(15L, "Magnesium", "mg", 14),
            NutrientSeed(16L, "Ethanol", "g", 15)
        )
        defaults.forEach { item ->
            val values = ContentValues().apply {
                put("id", item.id)
                put("name", item.name)
                put("unit", item.unit)
                put("sort_order", item.sortOrder)
            }
            db.insertWithOnConflict("nutrients", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    private fun seedStarterFoodsIfNeeded(db: SQLiteDatabase) {
        // No bundled starter food database.
        // Food items are managed through CSV import/export or manual editing.
    }

    private data class NutrientSeed(
        val id: Long,
        val name: String,
        val unit: String,
        val sortOrder: Int
    )
}

// ---------- Repository: app logic separated from GUI ----------

class CalorieRepository(context: Context) {
    private val helper = CalorieDbHelper(context.applicationContext)

    fun createConsistentDatabaseSnapshot(output: File) {
        output.parentFile?.mkdirs()
        if (output.exists()) output.delete()
        val path = output.absolutePath.replace("'", "''")
        try {
            // execSQL eagerly executes VACUUM INTO. A rawQuery cursor is lazy on Android
            // and closing it without reading could leave the destination file absent.
            helper.readableDatabase.execSQL("VACUUM INTO '$path'")
        } catch (error: Exception) {
            throw IllegalStateException("Could not create the SQLite backup snapshot at ${output.absolutePath}.", error)
        }
        requireSnapshotFile(output)
    }

    fun closeDatabase() {
        helper.close()
    }

    private data class MonthlySummaryWindow(
        val startLocalDate: LocalDate,
        val endLocalDate: LocalDate,
        val includedCalendarDays: Int,
        val elapsedCalendarDays: Int
    )

    private fun getMonthlySummaryWindow(monthStart: LocalDate): MonthlySummaryWindow {
        val today = LocalDate.now()
        val startLocalDate = monthStart.withDayOfMonth(1)
        val currentMonthStart = today.withDayOfMonth(1)
        val endLocalDate = when {
            startLocalDate.isBefore(currentMonthStart) -> startLocalDate.withDayOfMonth(startLocalDate.lengthOfMonth())
            startLocalDate == currentMonthStart -> today.minusDays(1)
            else -> startLocalDate.minusDays(1)
        }
        val includedCalendarDays = if (endLocalDate.isBefore(startLocalDate)) {
            0
        } else {
            (endLocalDate.toEpochDay() - startLocalDate.toEpochDay() + 1).toInt()
        }
        return MonthlySummaryWindow(
            startLocalDate = startLocalDate,
            endLocalDate = endLocalDate,
            includedCalendarDays = includedCalendarDays,
            elapsedCalendarDays = elapsedCalendarDays(startLocalDate, today)
        )
    }

    fun getNutrients(): List<Nutrient> {
        val db = helper.readableDatabase
        val cursor = db.rawQuery(
            "SELECT id, name, unit, sort_order FROM nutrients ORDER BY sort_order",
            emptyArray()
        )
        val result = mutableListOf<Nutrient>()
        cursor.use {
            while (it.moveToNext()) {
                result.add(
                    Nutrient(
                        id = it.getLong(0),
                        name = it.getString(1),
                        unit = it.getString(2),
                        sortOrder = it.getInt(3)
                    )
                )
            }
        }
        return result
    }

    fun getFoodItems(): List<FoodItem> {
        val db = helper.readableDatabase
        val cursor = db.rawQuery(
            "SELECT id, name, default_unit, item_type FROM food_items ORDER BY name COLLATE NOCASE",
            emptyArray()
        )
        val result = mutableListOf<FoodItem>()
        cursor.use {
            while (it.moveToNext()) {
                result.add(FoodItem(it.getLong(0), it.getString(1), it.getString(2), FoodItemType.fromDatabaseValue(it.getString(3))))
            }
        }
        return result
    }

    fun findFoodItemWithNormalizedName(name: String, excludingId: Long? = null): FoodItem? =
        getFoodItems().firstOrNull { item ->
            item.id != excludingId && normalizeFoodDatabaseName(item.name) == normalizeFoodDatabaseName(name)
        }

    fun getFoodItem(foodItemId: Long): FoodItem? {
        val db = helper.readableDatabase
        val cursor = db.rawQuery(
            "SELECT id, name, default_unit, item_type FROM food_items WHERE id = ?",
            arrayOf(foodItemId.toString())
        )
        cursor.use {
            return if (it.moveToNext()) {
                FoodItem(it.getLong(0), it.getString(1), it.getString(2), FoodItemType.fromDatabaseValue(it.getString(3)))
            } else {
                null
            }
        }
    }

    fun addFoodItem(name: String, defaultUnit: String, nutrientAmounts: Map<Long, Double>, type: FoodItemType = FoodItemType.FOOD) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val foodId = db.insert("food_items", null, ContentValues().apply {
                put("name", name.trim())
                put("default_unit", defaultUnit.trim())
                put("item_type", type.databaseValue)
            })
            nutrientAmounts.forEach { (nutrientId, amount) ->
                db.insert("food_nutrients", null, ContentValues().apply {
                    put("food_item_id", foodId)
                    put("nutrient_id", nutrientId)
                    put("amount_per_unit", amount)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun updateFoodItem(foodItemId: Long, name: String, defaultUnit: String, nutrientAmounts: Map<Long, Double>, type: FoodItemType = FoodItemType.FOOD) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.update("food_items", ContentValues().apply {
                put("name", name.trim())
                put("default_unit", defaultUnit.trim())
                put("item_type", type.databaseValue)
            }, "id = ?", arrayOf(foodItemId.toString()))

            db.delete("food_nutrients", "food_item_id = ?", arrayOf(foodItemId.toString()))
            nutrientAmounts.forEach { (nutrientId, amount) ->
                db.insert("food_nutrients", null, ContentValues().apply {
                    put("food_item_id", foodItemId)
                    put("nutrient_id", nutrientId)
                    put("amount_per_unit", amount)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteFoodItem(foodItemId: Long) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("food_nutrients", "food_item_id = ?", arrayOf(foodItemId.toString()))
            db.delete("food_items", "id = ?", arrayOf(foodItemId.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getFoodNutrients(foodItemId: Long): Map<Long, Double> {
        val db = helper.readableDatabase
        val cursor = db.rawQuery(
            "SELECT nutrient_id, amount_per_unit FROM food_nutrients WHERE food_item_id = ?",
            arrayOf(foodItemId.toString())
        )
        val result = mutableMapOf<Long, Double>()
        cursor.use {
            while (it.moveToNext()) {
                result[it.getLong(0)] = it.getDouble(1)
            }
        }
        return result
    }

    fun addFoodToDay(date: String, foodItem: FoodItem, quantity: Double) {
        val scaledNutrients = getFoodNutrients(foodItem.id).mapValues { it.value * quantity }
        insertDailyEntry(
            date = date,
            name = foodItem.name,
            entryType = "food",
            quantity = quantity,
            unit = foodItem.defaultUnit,
            sourceFoodItemId = foodItem.id,
            nutrients = scaledNutrients
        )
    }

    fun copyDailyEntryToDate(entry: DailyEntry, date: String) {
        val copy = entry.copy(date = date)
        insertDailyEntry(
            date = copy.date,
            name = copy.name,
            entryType = copy.entryType,
            quantity = copy.quantity,
            unit = copy.unit,
            sourceFoodItemId = null,
            nutrients = copy.nutrients
        )
    }

    fun addIndividualMeal(date: String, name: String, quantity: Double, unit: String, nutrients: Map<Long, Double>) {
        insertDailyEntry(
            date = date,
            name = name,
            entryType = "meal",
            quantity = quantity,
            unit = unit,
            sourceFoodItemId = null,
            nutrients = nutrients
        )
    }

    private fun insertDailyEntry(
        date: String,
        name: String,
        entryType: String,
        quantity: Double,
        unit: String,
        sourceFoodItemId: Long?,
        nutrients: Map<Long, Double>
    ) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("skipped_days", "date = ?", arrayOf(date))
            val entryId = db.insert("daily_log_entries", null, ContentValues().apply {
                put("date", date)
                put("name", name.trim())
                put("entry_type", entryType)
                put("quantity", quantity)
                put("unit", unit.trim())
                if (sourceFoodItemId != null) put("source_food_item_id", sourceFoodItemId)
                put("created_at", System.currentTimeMillis())
            })
            nutrients.forEach { (nutrientId, amount) ->
                db.insert("daily_log_nutrients", null, ContentValues().apply {
                    put("entry_id", entryId)
                    put("nutrient_id", nutrientId)
                    put("amount", amount)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getEntriesForDate(date: String): List<DailyEntry> {
        val db = helper.readableDatabase
        val cursor = db.rawQuery(
            """
            SELECT id, date, name, entry_type, quantity, unit
            FROM daily_log_entries
            WHERE date = ?
            ORDER BY created_at ASC
            """.trimIndent(),
            arrayOf(date)
        )
        val entries = mutableListOf<DailyEntry>()
        cursor.use {
            while (it.moveToNext()) {
                val entryId = it.getLong(0)
                entries.add(
                    DailyEntry(
                        id = entryId,
                        date = it.getString(1),
                        name = it.getString(2),
                        entryType = it.getString(3),
                        quantity = it.getDouble(4),
                        unit = it.getString(5),
                        nutrients = getEntryNutrients(entryId)
                    )
                )
            }
        }
        return entries
    }

    private fun getEntryNutrients(entryId: Long): Map<Long, Double> {
        val db = helper.readableDatabase
        val cursor = db.rawQuery(
            "SELECT nutrient_id, amount FROM daily_log_nutrients WHERE entry_id = ?",
            arrayOf(entryId.toString())
        )
        val result = mutableMapOf<Long, Double>()
        cursor.use {
            while (it.moveToNext()) {
                result[it.getLong(0)] = it.getDouble(1)
            }
        }
        return result
    }

    fun getDailyEntry(entryId: Long): DailyEntry? {
        val db = helper.readableDatabase
        val cursor = db.rawQuery(
            """
            SELECT id, date, name, entry_type, quantity, unit
            FROM daily_log_entries
            WHERE id = ?
            """.trimIndent(),
            arrayOf(entryId.toString())
        )
        cursor.use {
            return if (it.moveToNext()) {
                DailyEntry(
                    id = it.getLong(0),
                    date = it.getString(1),
                    name = it.getString(2),
                    entryType = it.getString(3),
                    quantity = it.getDouble(4),
                    unit = it.getString(5),
                    nutrients = getEntryNutrients(entryId)
                )
            } else {
                null
            }
        }
    }

    fun updateDailyEntry(entryId: Long, name: String, quantity: Double, unit: String, nutrients: Map<Long, Double>) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.update("daily_log_entries", ContentValues().apply {
                put("name", name.trim())
                put("quantity", quantity)
                put("unit", unit.trim())
            }, "id = ?", arrayOf(entryId.toString()))

            db.delete("daily_log_nutrients", "entry_id = ?", arrayOf(entryId.toString()))
            nutrients.forEach { (nutrientId, amount) ->
                db.insert("daily_log_nutrients", null, ContentValues().apply {
                    put("entry_id", entryId)
                    put("nutrient_id", nutrientId)
                    put("amount", amount)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteDailyEntry(entryId: Long) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("daily_log_nutrients", "entry_id = ?", arrayOf(entryId.toString()))
            db.delete("daily_log_entries", "id = ?", arrayOf(entryId.toString()))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getSkippedDayComment(date: String): String? {
        val db = helper.readableDatabase
        val cursor = db.rawQuery(
            "SELECT comment FROM skipped_days WHERE date = ?",
            arrayOf(date)
        )
        cursor.use {
            return if (it.moveToNext()) it.getString(0) else null
        }
    }

    fun saveSkippedDay(date: String, comment: String) {
        val db = helper.writableDatabase
        db.insertWithOnConflict("skipped_days", null, ContentValues().apply {
            put("date", date)
            put("comment", comment.trim())
            put("updated_at", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun clearSkippedDay(date: String) {
        val db = helper.writableDatabase
        db.delete("skipped_days", "date = ?", arrayOf(date))
    }


    fun getCaloriesUsed(date: String): Double? {
        val db = helper.readableDatabase
        val cursor = db.rawQuery(
            "SELECT calories_used FROM day_energy WHERE date = ?",
            arrayOf(date)
        )
        cursor.use {
            return if (it.moveToNext()) it.getDouble(0) else null
        }
    }

    fun saveCaloriesUsed(date: String, caloriesUsed: Double) {
        val db = helper.writableDatabase
        db.insertWithOnConflict("day_energy", null, ContentValues().apply {
            put("date", date)
            put("calories_used", caloriesUsed)
            put("updated_at", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun clearCaloriesUsed(date: String) {
        val db = helper.writableDatabase
        db.delete("day_energy", "date = ?", arrayOf(date))
    }

    fun getDailyNutrientSourceContributions(date: String, nutrientId: Long): List<NutrientSourceContribution> {
        val db = helper.readableDatabase
        val cursor = db.rawQuery(
            """
            SELECT e.name, SUM(n.amount) AS total_amount
            FROM daily_log_entries e
            JOIN daily_log_nutrients n ON n.entry_id = e.id
            WHERE e.date = ? AND n.nutrient_id = ?
            GROUP BY e.name
            ORDER BY total_amount DESC, e.name COLLATE NOCASE ASC
            """.trimIndent(),
            arrayOf(date, nutrientId.toString())
        )
        val result = mutableListOf<NutrientSourceContribution>()
        cursor.use {
            while (it.moveToNext()) {
                result.add(
                    NutrientSourceContribution(
                        sourceName = it.getString(0),
                        amount = it.getDouble(1)
                    )
                )
            }
        }
        return result
    }

    fun getMonthlyAverageNutrientSourceContributions(
        monthStart: LocalDate,
        nutrientId: Long
    ): List<NutrientSourceContribution> {
        val db = helper.readableDatabase
        val window = getMonthlySummaryWindow(monthStart)
        if (window.includedCalendarDays <= 0 || window.endLocalDate.isBefore(window.startLocalDate)) {
            return emptyList()
        }

        val startDate = window.startLocalDate.toString()
        val endDate = window.endLocalDate.toString()

        val observedIntakeDays = db.rawQuery(
            """
            SELECT COUNT(DISTINCT e.date)
            FROM daily_log_entries e
            LEFT JOIN skipped_days s ON s.date = e.date
            WHERE e.date >= ? AND e.date <= ? AND s.date IS NULL
            """.trimIndent(),
            arrayOf(startDate, endDate)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }

        if (observedIntakeDays <= 0) {
            return emptyList()
        }

        val cursor = db.rawQuery(
            """
            SELECT e.name, SUM(n.amount) / ? AS average_amount
            FROM daily_log_entries e
            JOIN daily_log_nutrients n ON n.entry_id = e.id
            LEFT JOIN skipped_days s ON s.date = e.date
            WHERE e.date >= ? AND e.date <= ? AND s.date IS NULL AND n.nutrient_id = ?
            GROUP BY e.name
            ORDER BY average_amount DESC, e.name COLLATE NOCASE ASC
            """.trimIndent(),
            arrayOf(observedIntakeDays.toString(), startDate, endDate, nutrientId.toString())
        )
        val result = mutableListOf<NutrientSourceContribution>()
        cursor.use {
            while (it.moveToNext()) {
                result.add(
                    NutrientSourceContribution(
                        sourceName = it.getString(0),
                        amount = it.getDouble(1)
                    )
                )
            }
        }
        return result
    }

    fun getMonthlyDailyMetrics(monthStart: LocalDate, nutrients: List<Nutrient>): List<DailyMetricSummary> {
        val db = helper.readableDatabase
        val startLocalDate = monthStart.withDayOfMonth(1)
        val endLocalDate = startLocalDate.withDayOfMonth(startLocalDate.lengthOfMonth())
        val startDate = startLocalDate.toString()
        val endDate = endLocalDate.toString()

        val intakeDates = mutableSetOf<LocalDate>()
        db.rawQuery(
            "SELECT date FROM daily_log_entries WHERE date >= ? AND date <= ? GROUP BY date",
            arrayOf(startDate, endDate)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                intakeDates.add(LocalDate.parse(cursor.getString(0)))
            }
        }

        val nutrientTotalsByDate = mutableMapOf<LocalDate, MutableMap<Long, Double>>()
        db.rawQuery(
            """
            SELECT e.date, n.nutrient_id, SUM(n.amount)
            FROM daily_log_entries e
            JOIN daily_log_nutrients n ON n.entry_id = e.id
            WHERE e.date >= ? AND e.date <= ?
            GROUP BY e.date, n.nutrient_id
            """.trimIndent(),
            arrayOf(startDate, endDate)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val date = LocalDate.parse(cursor.getString(0))
                nutrientTotalsByDate.getOrPut(date) { mutableMapOf() }[cursor.getLong(1)] = cursor.getDouble(2)
            }
        }

        val skippedDates = mutableSetOf<LocalDate>()
        db.rawQuery(
            "SELECT date FROM skipped_days WHERE date >= ? AND date <= ?",
            arrayOf(startDate, endDate)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                skippedDates.add(LocalDate.parse(cursor.getString(0)))
            }
        }

        val caloriesUsedByDate = mutableMapOf<LocalDate, Double>()
        db.rawQuery(
            "SELECT date, calories_used FROM day_energy WHERE date >= ? AND date <= ?",
            arrayOf(startDate, endDate)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                caloriesUsedByDate[LocalDate.parse(cursor.getString(0))] = cursor.getDouble(1)
            }
        }

        return buildMonthlyDailySeries(
            monthStart = startLocalDate,
            today = LocalDate.now(),
            nutrients = nutrients,
            intakeDates = intakeDates,
            nutrientTotalsByDate = nutrientTotalsByDate,
            skippedDates = skippedDates,
            caloriesUsedByDate = caloriesUsedByDate
        )
    }

    fun getMonthlyAverageSummary(monthStart: LocalDate, nutrients: List<Nutrient>): MonthlyAverageSummary {
        val window = getMonthlySummaryWindow(monthStart)
        val dailyMetrics = getMonthlyDailyMetrics(monthStart, nutrients)
        return summarizeMonthlyDailySeries(
            monthStart = window.startLocalDate,
            dailySeries = dailyMetrics,
            nutrients = nutrients,
            includedCalendarDays = window.includedCalendarDays,
            elapsedCalendarDays = window.elapsedCalendarDays
        )
    }

    fun exportFoodDatabaseAsCsv(): String {
        val nutrients = getNutrients()
        // The stable id is important: it lets a CSV import update an existing item
        // even if you changed the name or the unit in Linux.
        val header = foodDatabaseCsvHeader(nutrients)
        val lines = mutableListOf(header.joinToString(",") { csvEscape(it) })

        getFoodItems().forEach { food ->
            val amounts = getFoodNutrients(food.id)
            val row = mutableListOf(food.id.toString(), food.name, food.defaultUnit, food.type.databaseValue)
            nutrients.forEach { nutrient ->
                row.add(formatCsvNumber(amounts[nutrient.id] ?: 0.0))
            }
            lines.add(row.joinToString(",") { csvEscape(it) })
        }
        return lines.joinToString("\n") + "\n"
    }

    fun importFoodDatabaseFromCsv(csvText: String): FoodImportResult {
        val rows = parseCsvRows(csvText).filter { row -> row.any { it.isNotBlank() } }
        if (rows.isEmpty()) {
            return FoodImportResult(0, 0, 0, listOf("CSV file is empty."))
        }

        val header = rows.first()
        val headerMap = header.mapIndexed { index, value -> normalizeCsvHeader(value) to index }.toMap().toMutableMap()
        if (!headerMap.containsKey("name")) headerMap["name"] = 0
        if (!headerMap.containsKey("unit") && !headerMap.containsKey("defaultunit")) headerMap["unit"] = 1

        val idIndex = headerMap["id"]
        val typeIndex = headerMap["type"]
        val nameIndex = headerMap["name"] ?: 0
        val unitIndex = headerMap["unit"] ?: headerMap["defaultunit"] ?: 1
        val nutrients = getNutrients()

        data class ParsedFoodRow(
            val csvId: Long?,
            val name: String,
            val unit: String,
            val type: FoodItemType,
            val amounts: Map<Long, Double>
        )

        val parsedRows = mutableListOf<ParsedFoodRow>()
        var skipped = 0
        val errors = mutableListOf<String>()

        rows.drop(1).forEachIndexed { rowNumber0, row ->
            val rowNumber = rowNumber0 + 2
            val name = row.getOrNull(nameIndex)?.trim().orEmpty()
            if (name.isBlank()) {
                skipped++
                return@forEachIndexed
            }
            val unit = row.getOrNull(unitIndex)?.trim().orEmpty().ifBlank { "unit" }
            val type = FoodItemType.fromDatabaseValue(typeIndex?.let { row.getOrNull(it) })
            val csvId = idIndex?.let { idx -> row.getOrNull(idx)?.trim()?.toLongOrNull() }

            val amounts = nutrients.associate { nutrient ->
                val index = nutrientHeaderAliases(nutrient.name)
                    .map { normalizeCsvHeader(it) }
                    .mapNotNull { alias -> headerMap[alias] }
                    .firstOrNull()
                val raw = if (index != null) row.getOrNull(index).orEmpty() else ""
                val value = parseDouble(raw)
                if (raw.isNotBlank() && value == null) {
                    errors.add("Row $rowNumber: could not read ${nutrient.name} value '$raw'. Stored as 0.")
                }
                nutrient.id to (value ?: 0.0)
            }
            parsedRows.add(ParsedFoodRow(csvId, name, unit, type, amounts))
        }

        val duplicateNames = duplicateNormalizedFoodNames(parsedRows.map { it.name })
        if (duplicateNames.isNotEmpty()) {
            return FoodImportResult(
                inserted = 0,
                updated = 0,
                skipped = skipped,
                errors = errors + duplicateNames.sorted().map { "Duplicate item name: $it" }
            )
        }

        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            db.delete("food_nutrients", null, null)
            db.delete("food_items", null, null)

            parsedRows.forEach { row ->
                val foodId = db.insert("food_items", null, ContentValues().apply {
                    if (row.csvId != null && row.csvId > 0L) put("id", row.csvId)
                    put("name", row.name)
                    put("default_unit", row.unit)
                    put("item_type", row.type.databaseValue)
                })
                row.amounts.forEach { (nutrientId, amount) ->
                    db.insert("food_nutrients", null, ContentValues().apply {
                        put("food_item_id", foodId)
                        put("nutrient_id", nutrientId)
                        put("amount_per_unit", amount)
                    })
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }

        return FoodImportResult(inserted = parsedRows.size, updated = 0, skipped = skipped, errors = errors)
    }

}

fun requireSnapshotFile(snapshot: File): File {
    require(snapshot.isFile && snapshot.length() > 0L) {
        "SQLite backup snapshot was not created: ${snapshot.absolutePath}"
    }
    return snapshot
}

// ---------- CSV helpers ----------

fun csvHeaderForNutrient(name: String): String = when (name) {
    "Omega-3" -> "omega-3"
    "Omega-6" -> "omega-6"
    else -> name.lowercase()
}

fun nutrientHeaderAliases(name: String): List<String> {
    return when (name) {
        "Calories" -> listOf("calories", "kcal", "energy")
        "Carbs" -> listOf("carbs", "carbohydrates", "carbohydrate")
        "Protein" -> listOf("protein")
        "Fat" -> listOf("fat", "totalfat")
        "SFA" -> listOf("sfa", "saturatedfat", "saturated")
        "MUFA" -> listOf("mufa", "monounsaturatedfat")
        "PUFA" -> listOf("pufa", "polyunsaturatedfat")
        "Omega-3" -> listOf("omega3", "omega-3", "omega_3", "n3")
        "Omega-6" -> listOf("omega6", "omega-6", "omega_6", "n6")
        "Fiber" -> listOf("fiber", "fibre")
        "Vitamin C" -> listOf("vitaminc", "vitamin c", "vit c", "ascorbicacid", "ascorbic acid")
        "Vitamin B12" -> listOf("vitaminb12", "vitamin b12", "b12", "vit b12", "cobalamin", "b12complex", "b12 complex")
        "Vitamin D" -> listOf("vitamind", "vitamin d", "vit d", "vitamind3", "vitamin d3", "d3")
        "Calcium" -> listOf("calcium", "ca")
        "Magnesium" -> listOf("magnesium", "mg", "mag")
        "Ethanol" -> listOf("ethanol")
        else -> listOf(normalizeCsvHeader(name))
    }
}

fun normalizeCsvHeader(value: String): String {
    return value.trim()
        .lowercase()
        .replace(" ", "")
        .replace("_", "")
        .replace("-", "")
}

fun csvEscape(value: String): String {
    val needsQuotes = value.contains(',') || value.contains('"') || value.contains('\n') || value.contains('\r')
    val escaped = value.replace("\"", "\"\"")
    return if (needsQuotes) "\"$escaped\"" else escaped
}

fun formatCsvNumber(value: Double): String {
    return if (kotlin.math.abs(value - value.toLong()) < 0.0000001) {
        value.toLong().toString()
    } else {
        String.format(Locale.US, "%.6f", value).trimEnd('0').trimEnd('.')
    }
}

fun parseCsvRows(text: String): List<List<String>> {
    return text.lineSequence()
        .filter { it.isNotBlank() }
        .map { parseCsvLine(it) }
        .toList()
}

fun parseCsvLine(line: String): List<String> {
    val result = mutableListOf<String>()
    val current = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < line.length) {
        val ch = line[i]
        when {
            ch == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> {
                current.append('"')
                i++
            }
            ch == '"' -> inQuotes = !inQuotes
            ch == ',' && !inQuotes -> {
                result.add(current.toString())
                current.clear()
            }
            else -> current.append(ch)
        }
        i++
    }
    result.add(current.toString())
    return result
}

// ---------- Nutrient-string parser for individual meals ----------

fun parseNutrientString(text: String, nutrients: List<Nutrient>): Map<Long, Double> {
    val valuesByAlias = mutableMapOf<String, Double>()
    val pairRegex = Regex("\\(([^,]+),\\s*([^)]*)\\)")

    pairRegex.findAll(text).forEach { match ->
        val rawLabel = match.groupValues[1]
        val rawValue = match.groupValues[2]
        val normalizedLabel = normalizeNutritionLabel(rawLabel)
        if (normalizedLabel == "ethanol" && !Regex("^\\s*[-+]?[0-9]+(?:[.,][0-9]+)?\\s*g\\s*$", RegexOption.IGNORE_CASE).matches(rawValue)) {
            throw IllegalArgumentException("Ethanol must include a value in grams, such as 3g.")
        }
        val numericPart = Regex("[-+]?[0-9]+(?:[.,][0-9]+)?").find(rawValue)?.value
        val value = numericPart?.let { parseDouble(it) }
        if (value != null) {
            valuesByAlias[normalizedLabel] = value
        }
    }

    return nutrients.mapNotNull { nutrient ->
        val aliases = nutrientHeaderAliases(nutrient.name).map { normalizeNutritionLabel(it) }
        val value = aliases.asSequence().mapNotNull { valuesByAlias[it] }.firstOrNull()
        if (value == null) null else nutrient.id to value
    }.toMap()
}

fun normalizeNutritionLabel(value: String): String {
    return value.trim()
        .lowercase()
        .replace(" ", "")
        .replace("_", "")
        .replace("-", "")
}

// ---------- Android app ----------

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            CalorieLogApp(CalorieRepository(this))
        }
    }
}

enum class Screen {
    Today,
    AddFoodToDay,
    AddBeveragesToDay,
    AddIndividualMeal,
    FoodDatabase,
    AddFoodItem,
    EditFoodItem,
    EditDailyEntry,
    SkipDay,
    CaloriesUsed,
    MetricGraph
}


fun screenAfterBack(screen: Screen): Screen = when (screen) {
    Screen.Today -> Screen.Today
    Screen.FoodDatabase -> Screen.Today
    Screen.AddFoodItem, Screen.EditFoodItem -> Screen.FoodDatabase
    Screen.AddFoodToDay, Screen.AddBeveragesToDay, Screen.AddIndividualMeal,
    Screen.SkipDay, Screen.CaloriesUsed, Screen.EditDailyEntry, Screen.MetricGraph -> Screen.Today
}

fun addDatabaseItemTitle(itemType: FoodItemType): String =
    if (itemType == FoodItemType.BEVERAGE) "Add beverages" else "Add food"

enum class ThemePreset(val displayName: String) {
    Turquoise("Turquoise"),
    Blue("Blue")
}

enum class SummaryMode {
    Daily,
    Monthly
}

enum class GraphMetricType {
    Nutrient,
    CaloriesUsed,
    CalorieDifference,
    BodyFat
}

data class GraphMetricSpec(
    val type: GraphMetricType,
    val label: String,
    val unit: String,
    val nutrientId: Long? = null
)

data class MetricGraphPoint(
    val date: LocalDate,
    val value: Double?
)

data class MetricGraphData(
    val points: List<MetricGraphPoint>,
    val average: Double?,
    val averageLineEndIndex: Int,
    val yMin: Double,
    val yMax: Double,
    val hasZeroReference: Boolean,
    val yAxisTicks: List<Double> = emptyList(),
    val yAxisTickStep: Double = 1.0,
    val barBaseline: Double? = null,
    val referenceLine: GraphReferenceLine? = null,
    val axisValues: List<Double> = emptyList()
)

data class GraphReferenceLine(
    val value: Double,
    val isDashed: Boolean
)

data class NiceYAxisScale(
    val min: Double,
    val max: Double,
    val step: Double,
    val ticks: List<Double>
)

fun niceYAxisScale(
    values: List<Double>,
    includeZero: Boolean,
    targetTickCount: Int = 7
): NiceYAxisScale {
    val finiteValues = values.filter { it.isFinite() }.toMutableList()
    if (includeZero) finiteValues += 0.0
    val rawMin = finiteValues.minOrNull() ?: 0.0
    val rawMax = finiteValues.maxOrNull() ?: 1.0
    val adjustedMin: Double
    val adjustedMax: Double
    if (rawMin == rawMax) {
        val padding = maxOf(kotlin.math.abs(rawMin) * 0.2, 1.0)
        adjustedMin = rawMin - padding
        adjustedMax = rawMax + padding
    } else {
        adjustedMin = rawMin
        adjustedMax = rawMax
    }

    val roughStep = (adjustedMax - adjustedMin) /
        (targetTickCount.coerceAtLeast(2) - 1).toDouble()
    val magnitude = 10.0.pow(kotlin.math.floor(kotlin.math.log10(roughStep)))
    val normalizedStep = roughStep / magnitude
    val niceFactor = when {
        normalizedStep <= 1.0 -> 1.0
        normalizedStep <= 2.0 -> 2.0
        normalizedStep <= 5.0 -> 5.0
        else -> 10.0
    }
    val step = niceFactor * magnitude
    val min = kotlin.math.floor(adjustedMin / step) * step
    val max = kotlin.math.ceil(adjustedMax / step) * step
    val tickCount = ((max - min) / step).roundToInt().coerceAtLeast(1)
    val ticks = (0..tickCount).map { index ->
        val value = min + index * step
        if (kotlin.math.abs(value) < step * 0.000001) 0.0 else value
    }
    return NiceYAxisScale(min, max, step, ticks)
}

fun responsiveYAxisTickCount(
    plotWidth: Float,
    plotHeight: Float,
    daysInMonth: Int,
    minimumGridSpacing: Float = 48f,
    minimumIntervals: Int = 5,
    maximumIntervals: Int = 15
): Int {
    require(plotWidth > 0f)
    require(plotHeight > 0f)
    require(daysInMonth > 0)
    require(minimumGridSpacing > 0f)
    require(minimumIntervals >= 1)
    require(maximumIntervals >= minimumIntervals)
    val dayWidth = plotWidth / daysInMonth
    val targetSpacing = maxOf(dayWidth, minimumGridSpacing)
    val intervals = (plotHeight / targetSpacing).roundToInt()
        .coerceIn(minimumIntervals, maximumIntervals)
    return intervals + 1
}

fun formatYAxisTick(value: Double, step: Double): String {
    var decimalPlaces = 0
    var scaledStep = kotlin.math.abs(step)
    while (kotlin.math.abs(scaledStep - scaledStep.roundToInt()) > 0.0000001 && decimalPlaces < 8) {
        scaledStep *= 10.0
        decimalPlaces++
    }
    val formatted = String.format(Locale.US, "%.${decimalPlaces}f", value)
    return if (formatted.contains('.')) {
        formatted.trimEnd('0').trimEnd('.').ifEmpty { "0" }
    } else {
        formatted
    }
}

fun dayCellBounds(plotWidth: Float, daysInMonth: Int, dayIndex: Int): Pair<Float, Float> {
    require(plotWidth >= 0f)
    require(daysInMonth > 0)
    require(dayIndex in 0 until daysInMonth)
    val dayWidth = plotWidth / daysInMonth
    return dayIndex * dayWidth to (dayIndex + 1) * dayWidth
}

fun graphMetricState(metric: GraphMetricSpec): List<String> = listOf(
    metric.type.name,
    metric.label,
    metric.unit,
    metric.nutrientId?.toString().orEmpty()
)

fun graphMetricFromState(state: List<String>): GraphMetricSpec? {
    if (state.size < 3) return null
    val type = runCatching { GraphMetricType.valueOf(state[0]) }.getOrNull() ?: return null
    val nutrientId = state.getOrNull(3)?.takeIf { it.isNotBlank() }?.toLongOrNull()
    return GraphMetricSpec(type, state[1], state[2], nutrientId)
}

fun screenStateValue(screen: Screen): String = screen.name

fun screenFromState(value: String): Screen? =
    runCatching { Screen.valueOf(value) }.getOrNull()

fun summaryModeStateValue(mode: SummaryMode): String = mode.name

fun summaryModeFromState(value: String): SummaryMode? =
    runCatching { SummaryMode.valueOf(value) }.getOrNull()

private val screenSaver = Saver<Screen, String>(
    save = { screenStateValue(it) },
    restore = { Screen.valueOf(it) }
)

private val localDateSaver = Saver<LocalDate, String>(
    save = { it.toString() },
    restore = { LocalDate.parse(it) }
)

private val summaryModeSaver = Saver<SummaryMode, String>(
    save = { summaryModeStateValue(it) },
    restore = ::summaryModeFromState
)

private val graphMetricSaver = Saver<GraphMetricSpec?, List<String>>(
    save = { it?.let(::graphMetricState) ?: emptyList() },
    restore = ::graphMetricFromState
)

fun graphMetricForNutrient(nutrient: Nutrient): GraphMetricSpec =
    GraphMetricSpec(GraphMetricType.Nutrient, nutrient.name, nutrient.unit, nutrient.id)

fun GraphMetricSpec.isOmega3(): Boolean =
    type == GraphMetricType.Nutrient && nutrientId == OMEGA_3_NUTRIENT_ID

fun prepareMetricGraphData(
    monthStart: LocalDate,
    dailyMetrics: List<DailyMetricSummary>,
    metric: GraphMetricSpec
): MetricGraphData {
    val points = dailyMetrics.map { day ->
        val value = when (metric.type) {
            GraphMetricType.Nutrient -> {
                if (day.isObservedIntakeDay) day.nutrientTotals?.get(metric.nutrientId) else null
            }
            GraphMetricType.CaloriesUsed -> day.caloriesUsed
            GraphMetricType.CalorieDifference -> day.calorieDifference
            GraphMetricType.BodyFat -> day.bodyFatEquivalentGrams
        }
        MetricGraphPoint(day.date, value)
    }
    val validValues = points.mapNotNull { it.value }
    val average = validValues.takeIf { it.isNotEmpty() }?.average()
    val hasZeroReference = metric.type == GraphMetricType.CalorieDifference || metric.type == GraphMetricType.BodyFat
    val referenceLine = when {
        metric.type == GraphMetricType.BodyFat || metric.type == GraphMetricType.CalorieDifference ->
            GraphReferenceLine(0.0, isDashed = true)
        metric.isOmega3() -> GraphReferenceLine(OMEGA_3_DAILY_REFERENCE_GRAMS, isDashed = false)
        else -> null
    }
    val barBaseline = when {
        metric.isOmega3() -> OMEGA_3_DAILY_REFERENCE_GRAMS
        else -> average
    }
    val scaleValues = buildList {
        addAll(validValues)
        average?.let(::add)
        referenceLine?.value?.let(::add)
    }
    val yAxisScale = niceYAxisScale(scaleValues, includeZero = hasZeroReference)
    return MetricGraphData(
        points = points,
        average = average,
        averageLineEndIndex = dailyMetrics.indexOfLast { it.isCompleted },
        yMin = yAxisScale.min,
        yMax = yAxisScale.max,
        hasZeroReference = hasZeroReference,
        yAxisTicks = yAxisScale.ticks,
        yAxisTickStep = yAxisScale.step,
        barBaseline = barBaseline,
        referenceLine = referenceLine,
        axisValues = scaleValues
    )
}

fun graphYFraction(value: Double, yMin: Double, yMax: Double): Double {
    require(yMax > yMin)
    return (yMax - value) / (yMax - yMin)
}

const val SETTINGS_PREFS_NAME = "calorie_log_settings"
const val THEME_PRESET_PREFS_KEY = "theme_preset"
const val SHOW_BACK_BUTTONS_PREFS_KEY = "show_back_buttons"

fun themePresetFromStoredName(storedName: String?): ThemePreset = when (
    storedName?.trim()?.lowercase(Locale.ROOT)
) {
    "turquoise", "forest", "forest4", "forest3", "forestdark" -> ThemePreset.Turquoise
    "blue", "coolbluegray", "coolbluegray4", "coolbluegray3", "coolbluegraydark",
    "mintlight", "yazio", "yaziolight", "yazio light", "sage" -> ThemePreset.Blue
    else -> ThemePreset.Turquoise
}

fun canonicalThemePresetStoredName(storedName: String?): String =
    themePresetFromStoredName(storedName).name

private fun loadSavedThemePreset(context: Context): ThemePreset {
    val storedName = context
        .getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
        .getString(THEME_PRESET_PREFS_KEY, null)
    val preset = themePresetFromStoredName(storedName)
    if (storedName != null && storedName != preset.name) {
        saveThemePreset(context, preset)
    }
    return preset
}

private fun saveThemePreset(context: Context, preset: ThemePreset) {
    context
        .getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(THEME_PRESET_PREFS_KEY, themePresetStoredName(preset))
        .apply()
}

fun themePresetStoredName(preset: ThemePreset): String = preset.name

private fun loadShowBackButtons(context: Context): Boolean {
    return context
        .getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
        .getBoolean(SHOW_BACK_BUTTONS_PREFS_KEY, true)
}

private fun saveShowBackButtons(context: Context, show: Boolean) {
    context
        .getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putBoolean(SHOW_BACK_BUTTONS_PREFS_KEY, show)
        .apply()
}

data class CalorieLogPalette(
    val colorScheme: ColorScheme,
    val mainTitleBackground: Color,
    val mainTitleBorder: Color,
    val mainPrimaryBackground: Color,
    val mainPrimaryBorder: Color,
    val mainSecondaryBackground: Color,
    val mainSecondaryBorder: Color,
    val nutritionalPanelBackground: Color,
    val listItemBackground: Color,
    val editButtonColor: Color,
    val deleteButtonColor: Color
)

fun colorSchemeForTheme(preset: ThemePreset): ColorScheme = when (preset) {
    ThemePreset.Turquoise -> lightColorScheme(
        primary = Color(0xFF317B86),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFC0D6DA),
        onPrimaryContainer = Color(0xFF172D31),
        secondary = Color(0xFF4FA8B8),
        onSecondary = Color(0xFF10282B),
        secondaryContainer = Color(0xFFD8E8EA),
        onSecondaryContainer = Color(0xFF1B2C2F),
        tertiary = Color(0xFF477F89),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFD4E5E8),
        onTertiaryContainer = Color(0xFF172D31),
        background = Color(0xFFF3F7F8),
        onBackground = Color(0xFF182326),
        surface = Color(0xFFFCFEFE),
        onSurface = Color(0xFF182326),
        surfaceVariant = Color(0xFFE2EBED),
        onSurfaceVariant = Color(0xFF46575A),
        outline = Color(0xFF748589),
        outlineVariant = Color(0xFFD1DDDF),
        error = Color(0xFFA34448),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFF6DEDE),
        onErrorContainer = Color(0xFF3E1415)
    )
    ThemePreset.Blue -> lightColorScheme(
        primary = Color(0xFF3B5E99),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFC0CADA),
        onPrimaryContainer = Color(0xFF18283E),
        secondary = Color(0xFF4F78B8),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFDDE5F1),
        onSecondaryContainer = Color(0xFF1D2A3C),
        tertiary = Color(0xFF536E9F),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFD9E2EF),
        onTertiaryContainer = Color(0xFF1A2A42),
        background = Color(0xFFF3F6FA),
        onBackground = Color(0xFF1A222C),
        surface = Color(0xFFFCFDFF),
        onSurface = Color(0xFF1B2430),
        surfaceVariant = Color(0xFFE0E7F0),
        onSurfaceVariant = Color(0xFF455263),
        outline = Color(0xFF7A8797),
        outlineVariant = Color(0xFFD1D9E3),
        error = Color(0xFFA04458),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFF5DEE4),
        onErrorContainer = Color(0xFF3B1720)
    )
}

private fun blendSrgb(base: Color, tint: Color, tintFraction: Float): Color {
    val baseArgb = base.toArgb()
    val tintArgb = tint.toArgb()
    fun channel(shift: Int): Int {
        val baseValue = (baseArgb ushr shift) and 0xFF
        val tintValue = (tintArgb ushr shift) and 0xFF
        return (baseValue * (1f - tintFraction) + tintValue * tintFraction).roundToInt()
    }
    return Color(
        red = channel(16) / 255f,
        green = channel(8) / 255f,
        blue = channel(0) / 255f,
        alpha = base.alpha
    )
}

fun calorieLogPaletteForTheme(preset: ThemePreset): CalorieLogPalette {
    val referenceAccent = when (preset) {
        ThemePreset.Turquoise -> Color(0xFF4FA8B8)
        ThemePreset.Blue -> Color(0xFF4F78B8)
    }
    val scheme = colorSchemeForTheme(preset)
    fun tintGray(gray: Int) = blendSrgb(Color(gray), referenceAccent, 0.25f)
    val blueCardReference = Color(0xFFDDE5F1)
    val isBlue = preset == ThemePreset.Blue
    return CalorieLogPalette(
        colorScheme = scheme,
        mainTitleBackground = if (isBlue) blendSrgb(blueCardReference, referenceAccent, 0.45f)
            else tintGray(0xFFB8B8B8.toInt()),
        mainTitleBorder = if (isBlue) blendSrgb(blueCardReference, referenceAccent, 0.60f)
            else tintGray(0xFFA1A1A1.toInt()),
        mainPrimaryBackground = if (isBlue) blendSrgb(blueCardReference, referenceAccent, 0.25f)
            else tintGray(0xFFD0D0D0.toInt()),
        mainPrimaryBorder = if (isBlue) blendSrgb(blueCardReference, referenceAccent, 0.35f)
            else tintGray(0xFFB8B8B8.toInt()),
        mainSecondaryBackground = if (isBlue) blueCardReference
            else tintGray(0xFFE5E5E5.toInt()),
        mainSecondaryBorder = if (isBlue) blendSrgb(blueCardReference, referenceAccent, 0.10f)
            else tintGray(0xFFCFCFCF.toInt()),
        nutritionalPanelBackground = Color(0xFFF3F4F5),
        listItemBackground = scheme.secondaryContainer,
        editButtonColor = scheme.primary,
        deleteButtonColor = blendSrgb(
            referenceAccent,
            if (preset == ThemePreset.Turquoise) Color(0xFF182326) else Color(0xFF1A222C),
            0.36f
        )
    )
}

@Composable
@Suppress("DEPRECATION")
fun CalorieLogTheme(
    themePreset: ThemePreset,
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    val activity = view.context as? Activity
    val palette = calorieLogPaletteForTheme(themePreset)
    val colorScheme = palette.colorScheme

    SideEffect {
        val currentActivity = activity ?: return@SideEffect
        val window = currentActivity.window
        val controller = WindowCompat.getInsetsController(window, view)
        window.navigationBarColor = Color.Transparent.toArgb()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        window.statusBarColor = colorScheme.background.toArgb()
        controller.isAppearanceLightStatusBars = true
        controller.isAppearanceLightNavigationBars = true
    }

    CompositionLocalProvider(
        LocalEntryCardColor provides palette.listItemBackground,
        LocalAppPalette provides palette
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography(),
            shapes = Shapes(
                extraSmall = RoundedCornerShape(8.dp),
                small = RoundedCornerShape(10.dp),
                medium = RoundedCornerShape(12.dp),
                large = RoundedCornerShape(16.dp),
                extraLarge = RoundedCornerShape(20.dp)
            ),
            content = content
        )
    }
}

private val LocalEntryCardColor = staticCompositionLocalOf<Color?> { null }
private val LocalAppPalette = staticCompositionLocalOf {
    calorieLogPaletteForTheme(ThemePreset.Turquoise)
}

private val AppSectionPadding = 16.dp
private val AppSectionSpacing = 12.dp

@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    elevation: CardElevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    containerColor: Color = MaterialTheme.colorScheme.surface,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    borderColor: Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f),
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        elevation = elevation,
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor
        ),
        border = BorderStroke(1.dp, borderColor),
        content = content
    )
}

@Composable
fun AppSectionCard(
    title: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    subtitle: String? = null,
    headerTrailingContent: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    AppCard(
        modifier = modifier,
        containerColor = containerColor,
        borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.20f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(AppSectionPadding),
            verticalArrangement = Arrangement.spacedBy(AppSectionSpacing)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (headerTrailingContent != null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        content = headerTrailingContent
                    )
                }
            }
            content()
        }
    }
}

@Composable
fun AppListItemCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit
) {
    val entryCardColor = LocalEntryCardColor.current
    AppCard(
        modifier = modifier,
        containerColor = entryCardColor ?: lerp(
                MaterialTheme.colorScheme.surface,
                MaterialTheme.colorScheme.surfaceVariant,
                0.50f
            ),
        borderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
    ) {
        val rowModifier = if (onClick != null) {
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp)
        } else {
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        }

        Row(
            modifier = rowModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

private val AppPrimaryButtonMinHeight = 42.dp
private val AppTextButtonMinHeight = 38.dp
private val AppButtonContentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
private val AppTextButtonContentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
private val MainTopBoxHeight = 42.dp

@Composable
fun AppButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = AppButtonContentPadding,
    containerColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    border: BorderStroke? = null,
    content: @Composable RowScope.() -> Unit
) {
    Button(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = AppPrimaryButtonMinHeight),
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        elevation = ButtonDefaults.buttonElevation(
            defaultElevation = 0.dp,
            pressedElevation = 1.dp,
            focusedElevation = 0.dp,
            hoveredElevation = 0.dp,
            disabledElevation = 0.dp
        ),
        contentPadding = contentPadding,
        border = border,
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f),
            disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        ),
        content = content
    )
}

@Composable
fun AppSecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = AppButtonContentPadding,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    borderColor: Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
    content: @Composable RowScope.() -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = AppPrimaryButtonMinHeight),
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, borderColor),
        contentPadding = contentPadding,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = containerColor,
            contentColor = contentColor,
            disabledContainerColor = containerColor,
            disabledContentColor = contentColor.copy(alpha = 0.38f)
        ),
        content = content
    )
}

@Composable
fun AppTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentColor: Color = MaterialTheme.colorScheme.primary,
    content: @Composable RowScope.() -> Unit
) {
    TextButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = AppTextButtonMinHeight),
        enabled = enabled,
        shape = MaterialTheme.shapes.small,
        contentPadding = AppTextButtonContentPadding,
        colors = ButtonDefaults.textButtonColors(
            contentColor = contentColor,
            disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        ),
        content = content
    )
}


@Composable
fun SummaryModeSwitch(
    selectedMode: SummaryMode,
    onModeSelected: (SummaryMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = lerp(
            MaterialTheme.colorScheme.surface,
            MaterialTheme.colorScheme.surfaceVariant,
            0.42f
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.18f))
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SummaryMode.values().forEach { mode ->
                val selected = mode == selectedMode
                val label = when (mode) {
                    SummaryMode.Daily -> "Daily"
                    SummaryMode.Monthly -> "Monthly"
                }

                Surface(
                    modifier = Modifier.clickable {
                        if (!selected) {
                            onModeSelected(mode)
                        }
                    },
                    shape = MaterialTheme.shapes.small,
                    color = if (selected) {
                        MaterialTheme.colorScheme.surface
                    } else {
                        Color.Transparent
                    },
                    border = if (selected) {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.22f))
                    } else {
                        null
                    }
                ) {
                    Text(
                        text = label,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun AppOutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    minLines: Int = 1
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        modifier = modifier,
        keyboardOptions = keyboardOptions,
        minLines = minLines,
        shape = MaterialTheme.shapes.medium,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            focusedLabelColor = MaterialTheme.colorScheme.primary,
            unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
            cursorColor = MaterialTheme.colorScheme.primary,
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            focusedTextColor = MaterialTheme.colorScheme.onSurface,
            unfocusedTextColor = MaterialTheme.colorScheme.onSurface
        )
    )
}


private val AppFormScreenSpacing = 16.dp
private val AppFormSectionFieldSpacing = 12.dp
private val AppDialogSectionSpacing = 12.dp

@Composable
fun AppMainStyledTitle(title: String) {
    val palette = LocalAppPalette.current
    Surface(
        modifier = Modifier.height(MainTopBoxHeight),
        shape = MaterialTheme.shapes.medium,
        color = palette.mainTitleBackground,
        border = BorderStroke(1.dp, palette.mainTitleBorder)
    ) {
        Box(
            modifier = Modifier.height(MainTopBoxHeight).padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
    }
}

@Composable
fun AppMainStyledHeading(title: String, subtitle: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AppMainStyledTitle(title)
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
fun AppMainPrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = AppButtonContentPadding,
    content: @Composable RowScope.() -> Unit
) {
    val palette = LocalAppPalette.current
    AppButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        contentPadding = contentPadding,
        containerColor = palette.mainPrimaryBackground,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, palette.mainPrimaryBorder),
        content = content
    )
}

@Composable
fun AppMainSecondaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = AppButtonContentPadding,
    content: @Composable RowScope.() -> Unit
) {
    val palette = LocalAppPalette.current
    AppSecondaryButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        contentPadding = contentPadding,
        containerColor = palette.mainSecondaryBackground,
        contentColor = MaterialTheme.colorScheme.onSurface,
        borderColor = palette.mainSecondaryBorder,
        content = content
    )
}

@Composable
fun AppFormScreen(
    title: String,
    subtitle: String? = null,
    mainStyledTitle: Boolean = false,
    onBack: () -> Unit,
    showBackButtons: Boolean,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(AppFormScreenSpacing)
    ) {
        if (mainStyledTitle) {
            AppMainStyledHeading(title, subtitle)
        } else {
            Header(title, subtitle)
        }
        if (showBackButtons) {
            BackAppButton(onBack)
        }
        content()
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
fun AppFormSection(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    AppSectionCard(
        title = title,
        modifier = modifier.fillMaxWidth(),
        subtitle = subtitle
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(AppFormSectionFieldSpacing)
        ) {
            content()
        }
    }
}

@Composable
fun AppSupportingMessage(
    text: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false
) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
fun AppDialogSection(
    modifier: Modifier = Modifier,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = lerp(
            MaterialTheme.colorScheme.surface,
            MaterialTheme.colorScheme.surfaceVariant,
            0.56f
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!title.isNullOrBlank()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            content()
        }
    }
}

@Composable
fun AppDialogBody(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(AppDialogSectionSpacing),
        content = content
    )
}

@Composable
fun AppAlertDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = title,
        text = text,
        confirmButton = confirmButton,
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.surface,
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        tonalElevation = 2.dp
    )
}

@Composable
fun CalorieLogApp(repository: CalorieRepository) {
    val context = LocalContext.current
    val backupManager = remember { BackupManager(context, repository) }
    val backupScope = rememberCoroutineScope()
    var showDataManagement by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (backupManager.automaticEnabled()) {
            BackupManager.scheduleAutomaticWork(context)
            BackupManager.scheduleImmediateAutomaticWork(context)
        }
    }
    var screen by rememberSaveable(stateSaver = screenSaver) { mutableStateOf(Screen.Today) }
    var refresh by remember { mutableIntStateOf(0) }
    var selectedFoodItemId by remember { mutableStateOf<Long?>(null) }
    var selectedDailyEntryId by remember { mutableStateOf<Long?>(null) }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var selectedSummaryMonth by rememberSaveable(stateSaver = localDateSaver) {
        mutableStateOf(LocalDate.now().withDayOfMonth(1))
    }
    var selectedGraphMetric by rememberSaveable(stateSaver = graphMetricSaver) {
        mutableStateOf<GraphMetricSpec?>(null)
    }
    var summaryMode by rememberSaveable(stateSaver = summaryModeSaver) {
        mutableStateOf(SummaryMode.Daily)
    }
    var selectedThemePreset by remember { mutableStateOf(loadSavedThemePreset(context)) }
    var showBackButtons by remember { mutableStateOf(loadShowBackButtons(context)) }
    val navigateBack: () -> Unit = { screen = screenAfterBack(screen) }

    BackHandler(enabled = screen != Screen.Today, onBack = navigateBack)

    CalorieLogTheme(themePreset = selectedThemePreset) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .imePadding()
                    .padding(16.dp)
            ) {
                when (screen) {
                    Screen.Today -> TodayScreen(
                        repository = repository,
                        selectedDate = selectedDate,
                        selectedSummaryMonth = selectedSummaryMonth,
                        summaryMode = summaryMode,
                        selectedThemePreset = selectedThemePreset,
                        showBackButtons = showBackButtons,
                        refresh = refresh,
                        onPreviousDay = { selectedDate = selectedDate.minusDays(1) },
                        onNextDay = { selectedDate = selectedDate.plusDays(1) },
                        onToday = { selectedDate = LocalDate.now() },
                        onPreviousSummaryMonth = { selectedSummaryMonth = selectedSummaryMonth.minusMonths(1).withDayOfMonth(1) },
                        onNextSummaryMonth = { selectedSummaryMonth = selectedSummaryMonth.plusMonths(1).withDayOfMonth(1) },
                        onSummaryMonthOfSelectedDay = { selectedSummaryMonth = selectedDate.withDayOfMonth(1) },
                        onSummaryModeSelected = { summaryMode = it },
                        onAddFood = { screen = Screen.AddFoodToDay },
                        onAddBeverages = { screen = Screen.AddBeveragesToDay },
                        onAddMeal = { screen = Screen.AddIndividualMeal },
                        onSkipDay = { screen = Screen.SkipDay },
                        onCaloriesUsed = { screen = Screen.CaloriesUsed },
                        onFoodDb = { screen = Screen.FoodDatabase },
                        onThemeSelected = { preset ->
                            selectedThemePreset = preset
                            saveThemePreset(context, preset)
                        },
                        onShowBackButtonsChanged = { show ->
                            showBackButtons = show
                            saveShowBackButtons(context, show)
                        },
                        onDataManagement = { showDataManagement = true },
                        onOpenMetricGraph = { metric ->
                            selectedGraphMetric = metric
                            screen = Screen.MetricGraph
                        },
                        onEditEntry = { entry ->
                            selectedDailyEntryId = entry.id
                            screen = Screen.EditDailyEntry
                        },
                        onChanged = { refresh++ }
                    )
                    Screen.AddFoodToDay -> AddDatabaseItemScreen(
                        repository = repository,
                        date = selectedDate.toString(),
                        itemType = FoodItemType.FOOD,
                        onBack = navigateBack,
                        showBackButtons = showBackButtons,
                        onSaved = {
                            refresh++
                            screen = Screen.Today
                        }
                    )
                    Screen.AddBeveragesToDay -> AddDatabaseItemScreen(
                        repository = repository,
                        date = selectedDate.toString(),
                        itemType = FoodItemType.BEVERAGE,
                        onBack = navigateBack,
                        showBackButtons = showBackButtons,
                        onSaved = {
                            refresh++
                            screen = Screen.Today
                        }
                    )
                    Screen.AddIndividualMeal -> AddIndividualMealScreen(
                        repository = repository,
                        date = selectedDate.toString(),
                        onBack = navigateBack,
                        showBackButtons = showBackButtons,
                        onSaved = {
                            refresh++
                            screen = Screen.Today
                        }
                    )
                    Screen.SkipDay -> SkipDayScreen(
                        repository = repository,
                        date = selectedDate.toString(),
                        onBack = navigateBack,
                        showBackButtons = showBackButtons,
                        onSaved = {
                            refresh++
                            screen = Screen.Today
                        }
                    )
                    Screen.CaloriesUsed -> CaloriesUsedScreen(
                        repository = repository,
                        date = selectedDate.toString(),
                        onBack = navigateBack,
                        showBackButtons = showBackButtons,
                        onSaved = {
                            refresh++
                            screen = Screen.Today
                        }
                    )
                    Screen.FoodDatabase -> FoodDatabaseScreen(
                        repository = repository,
                        refresh = refresh,
                        onBack = navigateBack,
                        showBackButtons = showBackButtons,
                        onAddFoodItem = { screen = Screen.AddFoodItem },
                        onEditFoodItem = { item ->
                            selectedFoodItemId = item.id
                            screen = Screen.EditFoodItem
                        },
                        onChanged = { refresh++ }
                    )
                    Screen.AddFoodItem -> AddFoodItemScreen(
                        repository = repository,
                        onBack = navigateBack,
                        showBackButtons = showBackButtons,
                        onSaved = {
                            refresh++
                            screen = Screen.FoodDatabase
                        }
                    )
                    Screen.EditFoodItem -> EditFoodItemScreen(
                        repository = repository,
                        foodItemId = selectedFoodItemId,
                        onBack = navigateBack,
                        showBackButtons = showBackButtons,
                        onSaved = {
                            refresh++
                            screen = Screen.FoodDatabase
                        }
                    )
                    Screen.EditDailyEntry -> EditDailyEntryScreen(
                        repository = repository,
                        entryId = selectedDailyEntryId,
                        onBack = navigateBack,
                        showBackButtons = showBackButtons,
                        onSaved = {
                            refresh++
                            screen = Screen.Today
                        }
                    )
                    Screen.MetricGraph -> MetricGraphScreen(
                        repository = repository,
                        monthStart = selectedSummaryMonth,
                        metric = selectedGraphMetric,
                        onBack = navigateBack,
                        showBackButtons = showBackButtons
                    )
                }
            }
        }
        if (showDataManagement) {
            DataManagementDialog(
                manager = backupManager,
                onDismiss = { showDataManagement = false },
                onRestored = {
                    refresh++
                    selectedThemePreset = loadSavedThemePreset(context)
                    showBackButtons = loadShowBackButtons(context)
                },
                scope = backupScope
            )
        }
    }
}

@Composable
fun Header(title: String, subtitle: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    Spacer(Modifier.height(8.dp))
}

fun formatSelectedDateLabel(selectedDate: LocalDate, today: LocalDate): String {
    val dateString = selectedDate.toString()
    return when (selectedDate) {
        today -> "$dateString (Today)"
        today.minusDays(1) -> "$dateString (Yesterday)"
        else -> dateString
    }
}

@Composable
fun TodayScreen(
    repository: CalorieRepository,
    selectedDate: LocalDate,
    selectedSummaryMonth: LocalDate,
    summaryMode: SummaryMode,
    selectedThemePreset: ThemePreset,
    showBackButtons: Boolean,
    refresh: Int,
    onPreviousDay: () -> Unit,
    onNextDay: () -> Unit,
    onToday: () -> Unit,
    onPreviousSummaryMonth: () -> Unit,
    onNextSummaryMonth: () -> Unit,
    onSummaryMonthOfSelectedDay: () -> Unit,
    onSummaryModeSelected: (SummaryMode) -> Unit,
    onAddFood: () -> Unit,
    onAddBeverages: () -> Unit,
    onAddMeal: () -> Unit,
    onSkipDay: () -> Unit,
    onCaloriesUsed: () -> Unit,
    onFoodDb: () -> Unit,
    onDataManagement: () -> Unit,
    onThemeSelected: (ThemePreset) -> Unit,
    onShowBackButtonsChanged: (Boolean) -> Unit,
    onOpenMetricGraph: (GraphMetricSpec) -> Unit,
    onEditEntry: (DailyEntry) -> Unit,
    onChanged: () -> Unit
) {
    val context = LocalContext.current
    val dateString = selectedDate.toString()
    val dateLabel = formatSelectedDateLabel(selectedDate, LocalDate.now())
    val palette = LocalAppPalette.current
    val titleGray = palette.mainTitleBackground
    val actionGray = palette.mainPrimaryBackground
    val secondaryGray = palette.mainSecondaryBackground
    val titleGrayBorder = palette.mainTitleBorder
    val actionGrayBorder = palette.mainPrimaryBorder
    val secondaryGrayBorder = palette.mainSecondaryBorder
    val upperSectionContent = MaterialTheme.colorScheme.onSurface
    val nutrients = remember(refresh) { repository.getNutrients() }
    val entries = remember(refresh, dateString) { repository.getEntriesForDate(dateString) }
    val skippedComment = remember(refresh, dateString) { repository.getSkippedDayComment(dateString) }
    val caloriesUsed = remember(refresh, dateString) { repository.getCaloriesUsed(dateString) }
    val totals = nutrients.associate { nutrient ->
        nutrient.id to entries.sumOf { it.nutrients[nutrient.id] ?: 0.0 }
    }
    val monthlySummary = remember(refresh, selectedSummaryMonth.toString()) {
        repository.getMonthlyAverageSummary(selectedSummaryMonth, nutrients)
    }
    var selectedEntryForDialog by remember(dateString, refresh) { mutableStateOf<DailyEntry?>(null) }
    var selectedEntryForActions by remember(dateString, refresh) { mutableStateOf<DailyEntry?>(null) }
    var selectedEntryForDatabase by remember(dateString, refresh) { mutableStateOf<DailyEntry?>(null) }
    var pendingDatabaseCopy by remember(dateString, refresh) { mutableStateOf<PendingDatabaseCopy?>(null) }
    var showDatabaseConflict by remember(dateString, refresh) { mutableStateOf(false) }
    var showRenameDatabaseCopy by remember(dateString, refresh) { mutableStateOf(false) }
    var renameDatabaseCopyText by remember(dateString, refresh) { mutableStateOf("") }
    var renameDatabaseCopyError by remember(dateString, refresh) { mutableStateOf<String?>(null) }
    var nutrientContributionDialogState by remember(dateString, selectedSummaryMonth.toString(), refresh) {
        mutableStateOf<NutrientContributionDialogState?>(null)
    }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var copyMessage by remember(dateString, refresh) { mutableStateOf<String?>(null) }
    val bodyFatEquivalentGrams = calculateBodyFatEquivalentGrams(monthlySummary.totalCalorieDifference)

    fun copyEntryToDatabase(entry: DailyEntry, type: FoodItemType, name: String = entry.name) {
        val conflict = repository.findFoodItemWithNormalizedName(name)
        if (conflict != null) {
            pendingDatabaseCopy = PendingDatabaseCopy(entry, type)
            renameDatabaseCopyText = name
            renameDatabaseCopyError = null
            showDatabaseConflict = true
            return
        }
        repository.addFoodItem(
            name = name,
            defaultUnit = formatEntryAmount(entry.quantity, entry.unit),
            nutrientAmounts = entry.nutrients,
            type = type
        )
    }

    fun openCopyDatePicker(entry: DailyEntry) {
        selectedEntryForActions = null
        DatePickerDialog(
            context,
            { _, year, month, day ->
                repository.copyDailyEntryToDate(entry, LocalDate.of(year, month + 1, day).toString())
                copyMessage = "Copied ${entry.name} to ${LocalDate.of(year, month + 1, day)}."
                onChanged()
            },
            selectedDate.year,
            selectedDate.monthValue - 1,
            selectedDate.dayOfMonth
        ).show()
    }

    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Row(
            modifier = Modifier.fillMaxWidth().height(MainTopBoxHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Surface(
                modifier = Modifier.height(MainTopBoxHeight),
                shape = MaterialTheme.shapes.medium,
                color = titleGray,
                border = BorderStroke(1.dp, titleGrayBorder)
            ) {
                Box(
                    modifier = Modifier.height(MainTopBoxHeight).padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Calorie Logger",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Bold,
                        color = upperSectionContent
                    )
                }
            }
            AppSecondaryButton(
                onClick = { showSettingsDialog = true },
                modifier = Modifier.height(MainTopBoxHeight),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                containerColor = secondaryGray,
                contentColor = upperSectionContent,
                borderColor = secondaryGrayBorder
            ) {
                Text("Settings", style = MaterialTheme.typography.labelLarge)
            }
        }

        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth().height(MainTopBoxHeight),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AppSecondaryButton(
                onClick = onPreviousDay,
                modifier = Modifier.weight(1f).height(MainTopBoxHeight),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                containerColor = secondaryGray,
                contentColor = upperSectionContent,
                borderColor = secondaryGrayBorder
            ) {
                Text("<", style = MaterialTheme.typography.bodyLarge, color = upperSectionContent)
            }
            AppSecondaryButton(
                onClick = onToday,
                modifier = Modifier.weight(1f).height(MainTopBoxHeight),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                containerColor = secondaryGray,
                contentColor = upperSectionContent,
                borderColor = secondaryGrayBorder
            ) {
                Text("Today", style = MaterialTheme.typography.bodyLarge, color = upperSectionContent)
            }
            AppSecondaryButton(
                onClick = onNextDay,
                modifier = Modifier.weight(1f).height(MainTopBoxHeight),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                containerColor = secondaryGray,
                contentColor = upperSectionContent,
                borderColor = secondaryGrayBorder
            ) {
                Text(">", style = MaterialTheme.typography.bodyLarge, color = upperSectionContent)
            }
        }

        Spacer(Modifier.height(6.dp))
        Surface(
            modifier = Modifier.fillMaxWidth().height(MainTopBoxHeight),
            shape = MaterialTheme.shapes.medium,
            color = secondaryGray,
            border = BorderStroke(1.dp, secondaryGrayBorder)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = dateLabel,
                    style = MaterialTheme.typography.bodyLarge,
                    color = upperSectionContent,
                    maxLines = 1
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton(onClick = onAddFood, modifier = Modifier.weight(1f).height(MainTopBoxHeight), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp), containerColor = actionGray, contentColor = upperSectionContent, border = BorderStroke(1.dp, actionGrayBorder)) {
                Text("Add food", style = MaterialTheme.typography.bodyLarge, maxLines = 1, softWrap = false)
            }
            AppButton(onClick = onAddBeverages, modifier = Modifier.weight(1f).height(MainTopBoxHeight), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp), containerColor = actionGray, contentColor = upperSectionContent, border = BorderStroke(1.dp, actionGrayBorder)) {
                Text("Add drink", style = MaterialTheme.typography.bodyLarge, maxLines = 1, softWrap = false)
            }
            AppButton(onClick = onAddMeal, modifier = Modifier.weight(1f).height(MainTopBoxHeight), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp), containerColor = actionGray, contentColor = upperSectionContent, border = BorderStroke(1.dp, actionGrayBorder)) {
                Text("Add meal", style = MaterialTheme.typography.bodyLarge, maxLines = 1, softWrap = false)
            }
        }
        if (copyMessage != null) {
            Spacer(Modifier.height(4.dp))
            Text(copyMessage!!, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppSecondaryButton(onClick = onCaloriesUsed, modifier = Modifier.weight(1f).height(MainTopBoxHeight), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp), containerColor = secondaryGray, contentColor = upperSectionContent, borderColor = secondaryGrayBorder) {
                Text("Used kcal", style = MaterialTheme.typography.bodyLarge, color = upperSectionContent, maxLines = 1, softWrap = false)
            }
            AppSecondaryButton(onClick = onSkipDay, modifier = Modifier.weight(1f).height(MainTopBoxHeight), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp), containerColor = secondaryGray, contentColor = upperSectionContent, borderColor = secondaryGrayBorder) {
                Text("Skip day", style = MaterialTheme.typography.bodyLarge, color = upperSectionContent, maxLines = 1, softWrap = false)
            }
            AppSecondaryButton(onClick = onFoodDb, modifier = Modifier.weight(1f).height(MainTopBoxHeight), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp), containerColor = secondaryGray, contentColor = upperSectionContent, borderColor = secondaryGrayBorder) {
                Text("Food DB", style = MaterialTheme.typography.bodyLarge, color = upperSectionContent, maxLines = 1, softWrap = false)
            }
        }
        if (!skippedComment.isNullOrBlank()) {
            Spacer(Modifier.height(12.dp))
            AppSectionCard(
                title = "Skipped day",
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(skippedComment)
            }
        }

        Spacer(Modifier.height(12.dp))
        AppSectionCard(
            title = when (summaryMode) {
                SummaryMode.Daily -> "Daily totals"
                SummaryMode.Monthly -> "Monthly averages (${formatMonthYear(monthlySummary.monthStart)})"
            },
            modifier = Modifier.fillMaxWidth(),
            containerColor = palette.nutritionalPanelBackground,
            subtitle = when (summaryMode) {
                SummaryMode.Daily -> if (skippedComment.isNullOrBlank()) {
                    null
                } else {
                    "Daily totals are hidden for skipped days."
                }
                SummaryMode.Monthly -> if (monthlySummary.includedCalendarDays > 0) {
                    "Based on ${monthlySummary.observedIntakeDays} observed intake day(s) in the included part of the month; ${monthlySummary.skippedDays} skipped."
                } else {
                    "No completed days to average in this month."
                }
            },
            headerTrailingContent = {
                SummaryModeSwitch(
                    selectedMode = summaryMode,
                    onModeSelected = onSummaryModeSelected
                )
            }
        ) {
            when (summaryMode) {
                SummaryMode.Daily -> {
                    if (skippedComment.isNullOrBlank()) {
                        nutrients.forEach { nutrient ->
                            NutrientLine(
                                nutrient = nutrient,
                                value = totals[nutrient.id] ?: 0.0,
                                onClick = {
                                    nutrientContributionDialogState = NutrientContributionDialogState(
                                        nutrient = nutrient,
                                        title = nutrient.name,
                                        subtitle = "Daily totals for $dateString",
                                        contributions = repository.getDailyNutrientSourceContributions(
                                            date = dateString,
                                            nutrientId = nutrient.id
                                        )
                                    )
                                }
                            )
                        }
                        if (caloriesUsed != null) {
                            val caloriesIn = totals[1L] ?: 0.0
                            HorizontalDivider()
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Calories used: ${formatNumber(caloriesUsed)} kcal")
                                Text("Calorie difference: ${formatNumber(caloriesIn - caloriesUsed)} kcal")
                            }
                        }
                    }
                }
                SummaryMode.Monthly -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppSecondaryButton(onClick = onPreviousSummaryMonth) { Text("<") }
                        AppTextButton(onClick = onSummaryMonthOfSelectedDay) { Text("Select") }
                        AppSecondaryButton(onClick = onNextSummaryMonth) { Text(">") }
                    }
                    nutrients.forEach { nutrient ->
                        NutrientLine(
                            nutrient = nutrient,
                            value = if (nutrient.id == 1L) {
                                monthlySummary.averageCaloriesConsumed ?: 0.0
                            } else {
                                monthlySummary.averages[nutrient.id] ?: 0.0
                            },
                            onClick = { onOpenMetricGraph(graphMetricForNutrient(nutrient)) }
                        )
                    }
                    HorizontalDivider()
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        MonthlyMetricLine(
                            label = "Calories used",
                            value = monthlySummary.averageCaloriesUsed,
                            unit = "kcal",
                            onClick = {
                                onOpenMetricGraph(GraphMetricSpec(GraphMetricType.CaloriesUsed, "Calories used", "kcal"))
                            }
                        )
                        MonthlyMetricLine(
                            label = "Calorie difference",
                            value = monthlySummary.averageCalorieDifference,
                            unit = "kcal",
                            onClick = {
                                onOpenMetricGraph(GraphMetricSpec(GraphMetricType.CalorieDifference, "Calorie difference", "kcal"))
                            }
                        )
                        MonthlyMetricLine(
                            label = "Fat equivalent (total)",
                            valueText = formatBodyFatEquivalentGrams(bodyFatEquivalentGrams),
                            onClick = {
                                onOpenMetricGraph(GraphMetricSpec(GraphMetricType.BodyFat, "Fat equivalent", "g"))
                            }
                        )
                    }
                }
            }
        }

        if (skippedComment.isNullOrBlank()) {
            Spacer(Modifier.height(16.dp))
            AppSectionCard(
                title = "Entries",
                modifier = Modifier.fillMaxWidth(),
                subtitle = if (entries.isEmpty()) "No entries yet." else "${entries.size} item(s)"
            ) {
                if (entries.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        entries.forEach { entry ->
                            AppListItemCard(
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .pointerInput(entry.id) {
                                            detectTapGestures(
                                                onTap = { selectedEntryForDialog = entry },
                                                onLongPress = { selectedEntryForActions = entry }
                                            )
                                        }
                                ) {
                                    Text(
                                        text = "${entry.name}, ${formatEntryAmount(entry.quantity, entry.unit)}",
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                AppTextButton(
                                    onClick = { onEditEntry(entry) },
                                    contentColor = palette.editButtonColor
                                ) { Text("Edit") }
                                AppTextButton(onClick = {
                                    repository.deleteDailyEntry(entry.id)
                                    onChanged()
                                }, contentColor = palette.deleteButtonColor) { Text("Delete") }
                            }
                        }
                    }
                }
            }
        }

        if (showSettingsDialog) {
            SettingsDialog(
                selectedThemePreset = selectedThemePreset,
                onThemeSelected = onThemeSelected,
                showBackButtons = showBackButtons,
                onShowBackButtonsChanged = onShowBackButtonsChanged,
                onDataManagement = onDataManagement,
                onDismiss = { showSettingsDialog = false }
            )
        }

        selectedEntryForDialog?.let { entry ->
            DailyEntryNutrientDialog(
                entry = entry,
                nutrients = nutrients,
                onDismiss = { selectedEntryForDialog = null }
            )
        }

        selectedEntryForActions?.let { entry ->
            DailyEntryActionsDialog(
                entry = entry,
                onCopyToToday = {
                    repository.copyDailyEntryToDate(entry, LocalDate.now().toString())
                    selectedEntryForActions = null
                    copyMessage = "Copied ${entry.name} to today."
                    onChanged()
                },
                onCopyToAnotherDay = { openCopyDatePicker(entry) },
                onAddToDatabase = {
                    selectedEntryForActions = null
                    selectedEntryForDatabase = entry
                },
                onDismiss = { selectedEntryForActions = null }
            )
        }

        selectedEntryForDatabase?.let { entry ->
            DatabaseCategoryDialog(
                entry = entry,
                onCategorySelected = { type ->
                    selectedEntryForDatabase = null
                    copyEntryToDatabase(entry, type)
                },
                onDismiss = { selectedEntryForDatabase = null }
            )
        }

        if (showDatabaseConflict) {
            DatabaseNameConflictDialog(
                onRenameCopy = {
                    showDatabaseConflict = false
                    showRenameDatabaseCopy = true
                },
                onDismiss = {
                    showDatabaseConflict = false
                    pendingDatabaseCopy = null
                }
            )
        }

        if (showRenameDatabaseCopy) {
            RenameDatabaseCopyDialog(
                name = renameDatabaseCopyText,
                error = renameDatabaseCopyError,
                onNameChanged = {
                    renameDatabaseCopyText = it
                    renameDatabaseCopyError = null
                },
                onSave = {
                    val pending = pendingDatabaseCopy
                    val name = renameDatabaseCopyText.trim()
                    when {
                        name.isBlank() -> renameDatabaseCopyError = "Enter a name."
                        repository.findFoodItemWithNormalizedName(name) != null ->
                            renameDatabaseCopyError = "An item with this name already exists."
                        pending == null -> {
                            showRenameDatabaseCopy = false
                        }
                        else -> {
                            copyEntryToDatabase(pending.entry, pending.type, name)
                            pendingDatabaseCopy = null
                            showRenameDatabaseCopy = false
                        }
                    }
                },
                onDismiss = {
                    showRenameDatabaseCopy = false
                    pendingDatabaseCopy = null
                }
            )
        }

        nutrientContributionDialogState?.let { dialogState ->
            NutrientSourceContributionDialog(
                state = dialogState,
                onDismiss = { nutrientContributionDialogState = null }
            )
        }
    }
}

@Composable
fun MetricGraphScreen(
    repository: CalorieRepository,
    monthStart: LocalDate,
    metric: GraphMetricSpec?,
    onBack: () -> Unit,
    showBackButtons: Boolean
) {
    if (metric == null) {
        Header("Metric graph")
        Text("No metric selected.")
        if (showBackButtons) BackAppButton(onBack)
        return
    }

    val nutrients = remember { repository.getNutrients() }
    val dailyMetrics = remember(monthStart.toString()) {
        repository.getMonthlyDailyMetrics(monthStart, nutrients)
    }
    val graphData = remember(monthStart.toString(), metric) {
        prepareMetricGraphData(monthStart, dailyMetrics, metric)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Header(metric.label, formatMonthYear(monthStart))
        MetricBarChart(
            data = graphData,
            unit = metric.unit,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )
        if (graphData.average == null) {
            AppSupportingMessage("No valid data for this metric in the completed portion of the month.")
        } else {
            Text(
                "Average: ${formatNumber(graphData.average)} ${metric.unit}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (showBackButtons) {
            Spacer(Modifier.height(8.dp))
            BackAppButton(onBack)
        }
    }
}

@Composable
fun MetricBarChart(
    data: MetricGraphData,
    unit: String,
    modifier: Modifier = Modifier
) {
    val axisColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val averageColor = MaterialTheme.colorScheme.tertiary
    val barColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.62f)
    val separatorColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f)
    val zeroColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.9f)
    val tickTextColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()

    Box(modifier = modifier.fillMaxWidth()) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val leftInset = 56.dp.toPx()
            val rightInset = 12.dp.toPx()
            val topInset = 20.dp.toPx()
            val bottomInset = 4.dp.toPx()
            val xLabelHeight = 20.dp.toPx()
            val plotLeft = leftInset
            val plotTop = topInset
            val plotWidth = (size.width - leftInset - rightInset).coerceAtLeast(1f)
            val plotHeight = (size.height - topInset - bottomInset - xLabelHeight).coerceAtLeast(1f)
            val plotBottom = plotTop + plotHeight
            val pointCount = data.points.size.coerceAtLeast(1)
            val targetTickCount = responsiveYAxisTickCount(
                plotWidth = plotWidth,
                plotHeight = plotHeight,
                daysInMonth = pointCount,
                minimumGridSpacing = 48.dp.toPx()
            )
            val axisScale = niceYAxisScale(
                values = data.axisValues.ifEmpty { listOf(data.yMin, data.yMax) },
                includeZero = false,
                targetTickCount = targetTickCount
            )
            val valueRange = (axisScale.max - axisScale.min).coerceAtLeast(0.000001)
            fun yFor(value: Double): Float =
                (plotTop + graphYFraction(value, axisScale.min, axisScale.max) * plotHeight).toFloat()

            // Major grid lines establish the rounded y-axis scale behind the data.
            axisScale.ticks.forEach { tick ->
                val tickY = yFor(tick)
                drawLine(
                    gridColor,
                    Offset(plotLeft, tickY),
                    Offset(plotLeft + plotWidth, tickY),
                    strokeWidth = 1.dp.toPx()
                )
            }

            // Draw the average first so a close daily bar remains visible.
            data.average?.let { average ->
                if (data.averageLineEndIndex >= 0) {
                    val endIndex = data.averageLineEndIndex.coerceAtMost(pointCount - 1)
                    val endX = dayCellBounds(plotWidth, pointCount, endIndex).second
                    val averageY = yFor(average)
                    drawLine(
                        averageColor,
                        Offset(plotLeft, averageY),
                        Offset(plotLeft + endX, averageY),
                        strokeWidth = 3.dp.toPx()
                    )
                }
            }

            data.barBaseline?.let { baseline ->
                val baselineY = yFor(baseline)
                data.points.forEachIndexed { index, point ->
                    point.value?.let { value ->
                        val valueY = yFor(value)
                        val (left, right) = dayCellBounds(plotWidth, pointCount, index)
                        val barHeight = kotlin.math.abs(valueY - baselineY)
                        if (barHeight > 0f) {
                            drawRect(
                                color = barColor,
                                topLeft = Offset(plotLeft + left, minOf(baselineY, valueY)),
                                size = Size(right - left, barHeight)
                            )
                        }
                    }
                }
            }

            // Day separators distinguish adjacent cells without introducing gaps.
            (1 until pointCount).forEach { boundaryIndex ->
                val boundaryX = plotLeft + dayCellBounds(plotWidth, pointCount, boundaryIndex).first
                drawLine(
                    separatorColor,
                    Offset(boundaryX, plotTop),
                    Offset(boundaryX, plotBottom),
                    strokeWidth = 1.dp.toPx()
                )
            }

            data.referenceLine?.let { referenceLine ->
                val referenceY = yFor(referenceLine.value)
                drawLine(
                    zeroColor,
                    Offset(plotLeft, referenceY),
                    Offset(plotLeft + plotWidth, referenceY),
                    strokeWidth = 1.5.dp.toPx(),
                    pathEffect = if (referenceLine.isDashed) {
                        PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
                    } else {
                        null
                    }
                )
            }

            // Axes are drawn above the plot styling, followed by labels.
            drawLine(axisColor, Offset(plotLeft, plotTop), Offset(plotLeft, plotBottom), strokeWidth = 1.dp.toPx())
            drawLine(axisColor, Offset(plotLeft, plotBottom), Offset(plotLeft + plotWidth, plotBottom), strokeWidth = 1.dp.toPx())

            val tickDays = setOf(1, 5, 10, 15, 20, 25, pointCount)
            val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = tickTextColor
                textAlign = Paint.Align.CENTER
                textSize = 10.sp.toPx()
            }
            val yTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = tickTextColor
                textAlign = Paint.Align.RIGHT
                textSize = 10.sp.toPx()
            }
            drawIntoCanvas { canvas ->
                axisScale.ticks.forEach { tick ->
                    canvas.nativeCanvas.drawText(
                        formatYAxisTick(tick, axisScale.step),
                        plotLeft - 8.dp.toPx(),
                        yFor(tick) + yTickPaint.textSize / 3f,
                        yTickPaint
                    )
                }
                data.points.forEachIndexed { index, point ->
                    if (point.date.dayOfMonth in tickDays) {
                        val (left, right) = dayCellBounds(plotWidth, pointCount, index)
                        canvas.nativeCanvas.drawText(
                            point.date.dayOfMonth.toString(),
                            plotLeft + (left + right) / 2f,
                            plotBottom + xLabelHeight * 0.72f,
                            tickPaint
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsDialog(
    selectedThemePreset: ThemePreset,
    onThemeSelected: (ThemePreset) -> Unit,
    showBackButtons: Boolean,
    onShowBackButtonsChanged: (Boolean) -> Unit,
    onDataManagement: () -> Unit,
    onDismiss: () -> Unit
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Settings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "Choose the app appearance.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            AppDialogBody {
                AppDialogSection(title = "Appearance") {
                    ThemePreset.values().forEach { preset ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onThemeSelected(preset) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            RadioButton(
                                selected = preset == selectedThemePreset,
                                onClick = { onThemeSelected(preset) }
                            )
                            Text(
                                text = preset.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
                AppDialogSection(title = "Controls") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Show back buttons",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Switch(
                            checked = showBackButtons,
                            onCheckedChange = onShowBackButtonsChanged
                        )
                    }
                }
                AppDialogSection(title = "Data") {
                    AppSecondaryButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = onDataManagement
                    ) { Text("Data management") }
                }

            }
        },
        confirmButton = {
            AppTextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@Composable
fun DataManagementDialog(
    manager: BackupManager,
    onDismiss: () -> Unit,
    onRestored: () -> Unit,
    scope: CoroutineScope
) {
    var state by remember { mutableStateOf(manager.state()) }
    var automaticEnabled by remember { mutableStateOf(manager.automaticEnabled()) }
    var error by remember { mutableStateOf<String?>(null) }
    var restoreUri by remember { mutableStateOf<Uri?>(null) }

    fun runBackup(action: suspend () -> Unit) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                error = null
                state = manager.state()
            } catch (exception: Exception) {
                error = exception.message ?: "The backup operation failed."
                state = manager.state()
            }
        }
    }

    val manualBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) runBackup { manager.writeManualBackup(uri) }
    }
    val restoreLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runBackup {
                manager.validateBackup(uri)
                withContext(Dispatchers.Main) { restoreUri = uri }
            }
        }
    }
    val directoryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                manager.setAutomaticDirectory(uri)
                state = manager.state()
                error = null
            } catch (exception: Exception) {
                error = exception.message ?: "The backup directory could not be selected."
            }
        }
    }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Data management", fontWeight = FontWeight.SemiBold) },
        text = {
            AppDialogBody {
                AppDialogSection(title = "Backups") {
                    AppButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { manualBackupLauncher.launch("CalorieLog-${LocalDate.now()}.zip") }
                    ) { Text("Backup now") }
                    AppSecondaryButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream")) }
                    ) { Text("Restore from backup") }
                }
                AppDialogSection(title = "Automatic daily backup") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(if (automaticEnabled) "On" else "Off")
                        Switch(
                            checked = automaticEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled && state.directoryUri == null) {
                                    error = "Select an automatic backup location first."
                                } else {
                                    automaticEnabled = enabled
                                    manager.setAutomaticEnabled(enabled)
                                }
                            }
                        )
                    }
                    AppSecondaryButton(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { directoryLauncher.launch(null) }
                    ) { Text("Automatic backup location") }
                    Text(
                        text = if (state.directoryUri == null) "Not selected" else "Location selected",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "Last successful backup: ${state.lastSuccess ?: "Never"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!state.lastFailure.isNullOrBlank()) {
                        Text(
                            text = "Automatic backup failed: ${state.lastFailure}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                if (error != null) {
                    AppSupportingMessage(text = error!!, isError = true)
                }
            }
        },
        confirmButton = { AppTextButton(onClick = onDismiss) { Text("Close") } }
    )

    restoreUri?.let { uri ->
        AppAlertDialog(
            onDismissRequest = { restoreUri = null },
            title = { Text("Restore application data?", fontWeight = FontWeight.SemiBold) },
            text = { Text("Current CalorieLog data will be replaced. A safety backup will be created first.") },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppTextButton(onClick = { restoreUri = null }) { Text("Cancel") }
                    AppButton(onClick = {
                        restoreUri = null
                        runBackup {
                            manager.restore(uri)
                            withContext(Dispatchers.Main) {
                                onRestored()
                                onDismiss()
                            }
                        }
                    }) { Text("Restore") }
                }
            }
        )
    }
}

@Composable
fun CaloriesUsedScreen(
    repository: CalorieRepository,
    date: String,
    onBack: () -> Unit,
    showBackButtons: Boolean,
    onSaved: () -> Unit
) {
    val existing = remember(date) { repository.getCaloriesUsed(date)?.let { formatNumber(it) }.orEmpty() }
    var caloriesText by remember(date) { mutableStateOf(existing) }
    var error by remember { mutableStateOf<String?>(null) }

    AppFormScreen(
        title = "Used calories",
        mainStyledTitle = true,
        onBack = onBack,
        showBackButtons = showBackButtons
    ) {
        AppFormSection(
            title = "Daily expenditure",
            subtitle = "Enter the calorie expenditure for this day. It can be added the next day."
        ) {
            AppOutlinedTextField(
                value = caloriesText,
                onValueChange = { caloriesText = it },
                label = { Text("Calories used") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )
            if (error != null) {
                AppSupportingMessage(text = error!!, isError = true)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AppMainPrimaryButton(onClick = {
                    val value = caloriesText.toDoubleOrNull()
                    if (value == null || value < 0.0) {
                        error = "Enter a valid number."
                    } else {
                        repository.saveCaloriesUsed(date, value)
                        onSaved()
                    }
                }) { Text("Save") }
                AppMainSecondaryButton(onClick = {
                    repository.clearCaloriesUsed(date)
                    onSaved()
                }) { Text("Remove used calories") }
            }
        }
    }
}

@Composable
fun SkipDayScreen(
    repository: CalorieRepository,
    date: String,
    onBack: () -> Unit,
    showBackButtons: Boolean,
    onSaved: () -> Unit
) {
    val existingComment = remember(date) { repository.getSkippedDayComment(date).orEmpty() }
    var comment by remember(date) { mutableStateOf(existingComment) }
    var error by remember { mutableStateOf<String?>(null) }

    AppFormScreen(
        title = "Skip day",
        subtitle = date,
        mainStyledTitle = true,
        onBack = onBack,
        showBackButtons = showBackButtons
    ) {
        AppFormSection(
            title = "Skip comment",
            subtitle = "Use this for days you do not want to count normally."
        ) {
            AppOutlinedTextField(
                value = comment,
                onValueChange = { comment = it },
                label = { Text("Comment") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3
            )
            if (error != null) {
                AppSupportingMessage(text = error!!, isError = true)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AppMainPrimaryButton(onClick = {
                    if (comment.isBlank()) {
                        error = "Enter a comment."
                    } else {
                        repository.saveSkippedDay(date, comment)
                        onSaved()
                    }
                }) { Text("Save skip") }
                AppMainSecondaryButton(onClick = {
                    repository.clearSkippedDay(date)
                    onSaved()
                }) { Text("Clear skip") }
            }
        }
    }
}

@Composable
fun FoodTypeSelector(
    selectedType: FoodItemType,
    onTypeSelected: (FoodItemType) -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FoodItemType.values().forEach { type ->
            val label = if (type == FoodItemType.BEVERAGE) "Beverages" else "Food"
            if (type == selectedType) {
                AppMainPrimaryButton(onClick = { onTypeSelected(type) }) { Text(label) }
            } else {
                AppMainSecondaryButton(onClick = { onTypeSelected(type) }) { Text(label) }
            }
        }
    }
}

@Composable
fun AddDatabaseItemScreen(
    repository: CalorieRepository,
    date: String,
    itemType: FoodItemType,
    onBack: () -> Unit,
    showBackButtons: Boolean,
    onSaved: () -> Unit
) {
    val foodItems = remember { repository.getFoodItems() }
    val visibleFoodItems = filterFoodItemsByType(foodItems, itemType)
    var quantityText by remember { mutableStateOf("1") }
    var error by remember { mutableStateOf<String?>(null) }

    AppFormScreen(
        title = addDatabaseItemTitle(itemType),
        mainStyledTitle = true,
        onBack = onBack,
        showBackButtons = showBackButtons
    ) {
        if (visibleFoodItems.isEmpty()) {
            AppFormSection(title = "Available items") {
                Text("No items in this category yet. Add some in the food database first.")
            }
            return@AppFormScreen
        }

        AppFormSection(title = "Quantity") {
            AppOutlinedTextField(
                value = quantityText,
                onValueChange = { quantityText = it },
                label = { Text("Quantity") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )
            if (error != null) {
                AppSupportingMessage(text = error!!, isError = true)
            }
        }

        AppFormSection(
            title = "Available items",
            subtitle = visibleFoodItems.size.toString() + " item(s)"
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                visibleFoodItems.forEach { food ->
                    AppListItemCard(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text(food.name, fontWeight = FontWeight.Bold)
                            Text("Unit: ${food.defaultUnit}")
                        }
                        AppSecondaryButton(onClick = {
                            val quantity = parseDouble(quantityText)
                            if (quantity == null || quantity <= 0.0) {
                                error = "Enter a positive quantity."
                            } else {
                                repository.addFoodToDay(date, food, quantity)
                                onSaved()
                            }
                        }) { Text("Add") }
                    }
                }
            }
        }
    }
}

@Composable
fun AddIndividualMealScreen(
    repository: CalorieRepository,
    date: String,
    onBack: () -> Unit,
    showBackButtons: Boolean,
    onSaved: () -> Unit
) {
    val nutrients = remember { repository.getNutrients() }
    var name by remember { mutableStateOf("") }
    var quantity by remember { mutableStateOf("1") }
    var unit by remember { mutableStateOf("portion") }
    var pasteText by remember { mutableStateOf("") }
    val fields = remember {
        nutrients.associate { nutrient ->
            nutrient.id to mutableStateOf(if (nutrient.id == 16L) "0" else "")
        }
    }
    var error by remember { mutableStateOf<String?>(null) }

    AppFormScreen(
        title = "Add meal",
        mainStyledTitle = true,
        onBack = onBack,
        showBackButtons = showBackButtons
    ) {
        AppFormSection(title = "Basic details") {
            AppOutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name") },
                modifier = Modifier.fillMaxWidth()
            )
            AppOutlinedTextField(
                value = quantity,
                onValueChange = { quantity = it },
                label = { Text("Quantity") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )
            AppOutlinedTextField(
                value = unit,
                onValueChange = { unit = it },
                label = { Text("Unit") },
                modifier = Modifier.fillMaxWidth()
            )
        }

        AppFormSection(
            title = "Paste nutrition string",
            subtitle = "Paste a nutrition block to prefill the fields below."
        ) {
            AppOutlinedTextField(
                value = pasteText,
                onValueChange = { pasteText = it },
                label = { Text("e.g. (calories, 41), (carbohydrates, 9.6g), ...") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3
            )
            AppSecondaryButton(onClick = {
                try {
                    val parsed = parseNutrientString(pasteText, nutrients)
                    parsed.forEach { (nutrientId, value) ->
                        fields[nutrientId]?.value = formatInputNumber(value)
                    }
                    error = if (parsed.isEmpty()) "No recognizable nutrient values found." else null
                } catch (e: IllegalArgumentException) {
                    error = e.message
                }
            }) { Text("Read string") }
        }

        AppFormSection(title = "Nutrients") {
            nutrients.forEach { nutrient ->
                NutrientInput(nutrient, fields[nutrient.id]!!.value) { fields[nutrient.id]!!.value = it }
            }
        }

        if (error != null) {
            AppSupportingMessage(text = error!!, isError = true)
        }
        AppButton(onClick = {
            val q = parseDouble(quantity)
            if (name.isBlank()) {
                error = "Enter a name."
            } else if (q == null || q <= 0.0) {
                error = "Enter a positive quantity."
            } else {
                val amounts = nutrients.associate { nutrient ->
                    nutrient.id to (parseDouble(fields[nutrient.id]!!.value) ?: 0.0)
                }
                repository.addIndividualMeal(date, name, q, unit.ifBlank { "portion" }, amounts)
                onSaved()
            }
        }) { Text("Save meal") }
    }
}

@Composable
fun EditDailyEntryScreen(
    repository: CalorieRepository,
    entryId: Long?,
    onBack: () -> Unit,
    showBackButtons: Boolean,
    onSaved: () -> Unit
) {
    if (entryId == null) {
        Header("Edit daily entry")
        Text("No entry selected.")
        if (showBackButtons) {
            BackAppButton(onBack)
        }
        return
    }

    val nutrients = remember { repository.getNutrients() }
    val entry = remember(entryId) { repository.getDailyEntry(entryId) }

    if (entry == null) {
        Header("Edit daily entry")
        Text("Entry not found.")
        if (showBackButtons) {
            BackAppButton(onBack)
        }
        return
    }

    var name by remember(entryId) { mutableStateOf(entry.name) }
    var quantity by remember(entryId) { mutableStateOf(formatInputNumber(entry.quantity)) }
    var unit by remember(entryId) { mutableStateOf(entry.unit) }
    var lastQuantityForScaling by remember(entryId) { mutableStateOf(entry.quantity) }
    val fields = remember(entryId) {
        nutrients.associate { nutrient ->
            nutrient.id to mutableStateOf(
                formatInputNumber(entry.nutrients[nutrient.id] ?: if (nutrient.id == 16L) 0.0 else null)
            )
        }
    }
    var error by remember(entryId) { mutableStateOf<String?>(null) }

    fun scaleNutrientsIfPossible(newQuantityText: String) {
        val newQuantity = parseDouble(newQuantityText)
        if (newQuantity == null || newQuantity <= 0.0 || lastQuantityForScaling <= 0.0) return
        val ratio = newQuantity / lastQuantityForScaling
        if (kotlin.math.abs(ratio - 1.0) < 0.0000001) return

        nutrients.forEach { nutrient ->
            val current = parseDouble(fields[nutrient.id]!!.value) ?: 0.0
            fields[nutrient.id]!!.value = formatInputNumber(current * ratio)
        }
        lastQuantityForScaling = newQuantity
    }

    AppFormScreen(
        title = "Edit daily entry",
        subtitle = entry.date,
        onBack = onBack,
        showBackButtons = showBackButtons
    ) {
        AppFormSection(title = "Basic details") {
            AppOutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name") },
                modifier = Modifier.fillMaxWidth()
            )
            AppOutlinedTextField(
                value = quantity,
                onValueChange = {
                    quantity = it
                    scaleNutrientsIfPossible(it)
                },
                label = { Text("Quantity") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )
            AppOutlinedTextField(
                value = unit,
                onValueChange = { unit = it },
                label = { Text("Unit") },
                modifier = Modifier.fillMaxWidth()
            )
        }

        AppFormSection(
            title = "Stored nutrients for this entry",
            subtitle = "Changing quantity scales the nutrient values shown below."
        ) {
            nutrients.forEach { nutrient ->
                NutrientInput(nutrient, fields[nutrient.id]!!.value) { fields[nutrient.id]!!.value = it }
            }
        }

        if (error != null) {
            AppSupportingMessage(text = error!!, isError = true)
        }
        AppButton(onClick = {
            val q = parseDouble(quantity)
            if (name.isBlank()) {
                error = "Enter a name."
            } else if (q == null || q <= 0.0) {
                error = "Enter a positive quantity."
            } else {
                val amounts = nutrients.associate { nutrient ->
                    nutrient.id to (parseDouble(fields[nutrient.id]!!.value) ?: 0.0)
                }
                repository.updateDailyEntry(entryId, name, q, unit.ifBlank { "unit" }, amounts)
                onSaved()
            }
        }) { Text("Save changes") }
    }
}

@Composable
fun FoodDatabaseScreen(
    repository: CalorieRepository,
    refresh: Int,
    onBack: () -> Unit,
    showBackButtons: Boolean,
    onAddFoodItem: () -> Unit,
    onEditFoodItem: (FoodItem) -> Unit,
    onChanged: () -> Unit
) {
    val context = LocalContext.current
    val palette = LocalAppPalette.current
    val foodItems = remember(refresh) { repository.getFoodItems() }
    val nutrients = remember { repository.getNutrients() }
    var selectedType by remember { mutableStateOf(FoodItemType.FOOD) }
    val visibleFoodItems = filterFoodItemsByType(foodItems, selectedType)
    var message by remember { mutableStateOf<String?>(null) }
    var selectedFoodItemForDialog by remember { mutableStateOf<FoodItem?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    OutputStreamWriter(output).use { writer ->
                        writer.write(repository.exportFoodDatabaseAsCsv())
                    }
                }
                message = "Food database exported."
            } catch (e: Exception) {
                message = "Export failed: ${e.message ?: "unknown error"}"
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val csvText = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                val result = repository.importFoodDatabaseFromCsv(csvText)
                val errorText = if (result.errors.isEmpty()) "" else " ${result.errors.size} value warnings."
                val duplicateErrors = result.errors.filter { it.startsWith("Duplicate item name:") }
                message = if (duplicateErrors.isNotEmpty()) {
                    "Import rejected: ${duplicateErrors.joinToString()}"
                } else {
                    "Food database replaced: ${result.inserted} items, ${result.skipped} skipped.$errorText"
                }
                onChanged()
            } catch (e: Exception) {
                message = "Import failed: ${e.message ?: "unknown error"}"
            }
        }
    }

    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        AppMainStyledHeading("Food database", "Standard items with your practical units")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppMainPrimaryButton(onClick = onAddFoodItem) { Text("Add item") }
            if (showBackButtons) {
                AppMainSecondaryButton(onClick = onBack) { Text("Back") }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppMainSecondaryButton(onClick = { exportLauncher.launch("food-db.csv") }) { Text("Export CSV") }
            AppMainSecondaryButton(onClick = { importLauncher.launch(arrayOf("text/*", "text/csv", "application/csv", "application/vnd.ms-excel", "*/*")) }) { Text("Import CSV") }
        }
        Spacer(Modifier.height(8.dp))
        FoodTypeSelector(selectedType = selectedType, onTypeSelected = { selectedType = it })
        if (message != null) {
            Spacer(Modifier.height(8.dp))
            Text(message!!, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(12.dp))

        if (visibleFoodItems.isEmpty()) {
            Text("No items in this category yet.")
        } else {
            AppSectionCard(
                title = "Items",
                modifier = Modifier.fillMaxWidth(),
                subtitle = visibleFoodItems.size.toString() + " item(s)"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    visibleFoodItems.forEach { item ->
                        AppListItemCard(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { selectedFoodItemForDialog = item }
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(item.name, fontWeight = FontWeight.Bold)
                                Text("Unit: ${item.defaultUnit}")
                            }
                            AppTextButton(
                                onClick = { onEditFoodItem(item) },
                                contentColor = palette.editButtonColor
                            ) { Text("Edit") }
                            AppTextButton(onClick = {
                                repository.deleteFoodItem(item.id)
                                onChanged()
                            }, contentColor = palette.deleteButtonColor) { Text("Delete") }
                        }
                    }
                }
            }
        }
    }

    selectedFoodItemForDialog?.let { item ->
        val foodNutrients = remember(item.id) { repository.getFoodNutrients(item.id) }
        NutrientDetailsDialog(
            title = item.name,
            subtitle = foodItemDetailsSubtitle(item),
            nutrients = nutrients,
            values = foodNutrients,
            onDismiss = { selectedFoodItemForDialog = null }
        )
    }
}

@Composable
fun AddFoodItemScreen(
    repository: CalorieRepository,
    onBack: () -> Unit,
    showBackButtons: Boolean,
    onSaved: () -> Unit
) {
    val nutrients = remember { repository.getNutrients() }
    var name by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("1 piece") }
    var itemType by remember { mutableStateOf(FoodItemType.FOOD) }
    var pasteText by remember { mutableStateOf("") }
    val fields = remember {
        nutrients.associate { nutrient ->
            nutrient.id to mutableStateOf(if (nutrient.id == 16L) "0" else "")
        }
    }
    var error by remember { mutableStateOf<String?>(null) }

    AppFormScreen(
        title = "Add food item",
        subtitle = "Values are per practical unit, not per 100 g",
        onBack = onBack,
        showBackButtons = showBackButtons
    ) {
        AppFormSection(title = "Basic details") {
            AppOutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name") },
                modifier = Modifier.fillMaxWidth()
            )
            AppOutlinedTextField(
                value = unit,
                onValueChange = { unit = it },
                label = { Text("Default unit") },
                modifier = Modifier.fillMaxWidth()
            )
            FoodTypeSelector(selectedType = itemType, onTypeSelected = { itemType = it })
        }

        AppFormSection(
            title = "Paste nutrition string",
            subtitle = "Paste a nutrition block to prefill the nutrient fields below."
        ) {
            AppOutlinedTextField(
                value = pasteText,
                onValueChange = { pasteText = it },
                label = { Text("e.g. (calories, 41), (carbohydrates, 9.6g), ...") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3
            )
            AppSecondaryButton(onClick = {
                try {
                    val parsed = parseNutrientString(pasteText, nutrients)
                    parsed.forEach { (nutrientId, value) ->
                        fields[nutrientId]?.value = formatInputNumber(value)
                    }
                    error = if (parsed.isEmpty()) "No recognizable nutrient values found." else null
                } catch (e: IllegalArgumentException) {
                    error = e.message
                }
            }) { Text("Read string") }
        }

        AppFormSection(title = "Nutrients per unit") {
            nutrients.forEach { nutrient ->
                NutrientInput(nutrient, fields[nutrient.id]!!.value) { fields[nutrient.id]!!.value = it }
            }
        }

        if (error != null) {
            AppSupportingMessage(text = error!!, isError = true)
        }
        AppButton(onClick = {
            if (name.isBlank()) {
                error = "Enter a name."
            } else {
                val amounts = nutrients.associate { nutrient ->
                    nutrient.id to (parseDouble(fields[nutrient.id]!!.value) ?: 0.0)
                }
                if (repository.findFoodItemWithNormalizedName(name) != null) {
                    error = "An item with this name already exists."
                } else {
                    repository.addFoodItem(name, unit.ifBlank { "unit" }, amounts, itemType)
                    onSaved()
                }
            }
        }) { Text("Save food item") }
    }
}

@Composable
fun EditFoodItemScreen(
    repository: CalorieRepository,
    foodItemId: Long?,
    onBack: () -> Unit,
    showBackButtons: Boolean,
    onSaved: () -> Unit
) {
    if (foodItemId == null) {
        Header("Edit food item")
        Text("No food item selected.")
        if (showBackButtons) {
            BackAppButton(onBack)
        }
        return
    }

    val nutrients = remember { repository.getNutrients() }
    val foodItem = remember(foodItemId) { repository.getFoodItem(foodItemId) }
    val existingAmounts = remember(foodItemId) { repository.getFoodNutrients(foodItemId) }

    if (foodItem == null) {
        Header("Edit food item")
        Text("Food item not found.")
        if (showBackButtons) {
            BackAppButton(onBack)
        }
        return
    }

    var name by remember(foodItemId) { mutableStateOf(foodItem.name) }
    var unit by remember(foodItemId) { mutableStateOf(foodItem.defaultUnit) }
    var itemType by remember(foodItemId) { mutableStateOf(foodItem.type) }
    var pasteText by remember(foodItemId) { mutableStateOf("") }
    val fields = remember(foodItemId) {
        nutrients.associate { nutrient ->
            nutrient.id to mutableStateOf(
                formatInputNumber(existingAmounts[nutrient.id] ?: if (nutrient.id == 16L) 0.0 else null)
            )
        }
    }
    var error by remember { mutableStateOf<String?>(null) }

    AppFormScreen(
        title = "Edit food item",
        subtitle = "Changes affect future log entries only",
        onBack = onBack,
        showBackButtons = showBackButtons
    ) {
        AppFormSection(title = "Basic details") {
            AppOutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name") },
                modifier = Modifier.fillMaxWidth()
            )
            AppOutlinedTextField(
                value = unit,
                onValueChange = { unit = it },
                label = { Text("Default unit") },
                modifier = Modifier.fillMaxWidth()
            )
            FoodTypeSelector(selectedType = itemType, onTypeSelected = { itemType = it })
        }

        AppFormSection(
            title = "Paste nutrition string",
            subtitle = "Paste a nutrition block to overwrite the nutrient fields below."
        ) {
            AppOutlinedTextField(
                value = pasteText,
                onValueChange = { pasteText = it },
                label = { Text("e.g. (calories, 41), (carbohydrates, 9.6g), ...") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3
            )
            AppSecondaryButton(onClick = {
                try {
                    val parsed = parseNutrientString(pasteText, nutrients)
                    parsed.forEach { (nutrientId, value) ->
                        fields[nutrientId]?.value = formatInputNumber(value)
                    }
                    error = if (parsed.isEmpty()) "No recognizable nutrient values found." else null
                } catch (e: IllegalArgumentException) {
                    error = e.message
                }
            }) { Text("Read string") }
        }

        AppFormSection(title = "Nutrients per unit") {
            nutrients.forEach { nutrient ->
                NutrientInput(nutrient, fields[nutrient.id]!!.value) { fields[nutrient.id]!!.value = it }
            }
        }

        if (error != null) {
            AppSupportingMessage(text = error!!, isError = true)
        }
        AppButton(onClick = {
            if (name.isBlank()) {
                error = "Enter a name."
            } else {
                val amounts = nutrients.associate { nutrient ->
                    nutrient.id to (parseDouble(fields[nutrient.id]!!.value) ?: 0.0)
                }
                if (repository.findFoodItemWithNormalizedName(name, excludingId = foodItemId) != null) {
                    error = "An item with this name already exists."
                } else {
                    repository.updateFoodItem(foodItemId, name, unit.ifBlank { "unit" }, amounts, itemType)
                    onSaved()
                }
            }
        }) { Text("Save changes") }
    }
}

@Composable
fun NutrientInput(nutrient: Nutrient, value: String, onChange: (String) -> Unit) {
    AppOutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text("${nutrient.name} (${nutrient.unit})") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = nutrientIndent(nutrient))
    )
}

@Composable
fun NutrientLine(
    nutrient: Nutrient,
    value: Double,
    onClick: (() -> Unit)? = null
) {
    val rowModifier = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = nutrientIndent(nutrient))
    } else {
        Modifier
            .fillMaxWidth()
            .padding(start = nutrientIndent(nutrient))
    }

    Row(rowModifier) {
        Text(nutrient.name, modifier = Modifier.weight(1f))
        Text("${formatNumber(value)} ${nutrient.unit}")
    }
}

@Composable
fun SummaryLine(label: String, value: Double?, unit: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f))
        Text(value?.let { "${formatNumber(it)} $unit" } ?: "Unavailable")
    }
}

@Composable
fun MonthlyMetricLine(
    label: String,
    value: Double? = null,
    unit: String = "",
    valueText: String? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Text(valueText ?: value?.let { "${formatNumber(it)} $unit" } ?: "Unavailable")
    }
}

@Composable
fun NutrientSourceContributionDialog(
    state: NutrientContributionDialogState,
    onDismiss: () -> Unit
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(state.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    state.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            AppDialogBody {
                AppDialogSection(title = "Source breakdown") {
                    if (state.contributions.isEmpty()) {
                        Text("No contributing entries.")
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            state.contributions.forEachIndexed { index, contribution ->
                                if (index > 0) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        contribution.sourceName,
                                        modifier = Modifier.weight(1f),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        "${formatNumber(contribution.amount)} ${state.nutrient.unit}",
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            AppTextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
fun DailyEntryActionsDialog(
    entry: DailyEntry,
    onCopyToToday: () -> Unit,
    onCopyToAnotherDay: () -> Unit,
    onAddToDatabase: () -> Unit,
    onDismiss: () -> Unit
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.name, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                AppTextButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onCopyToToday
                ) { Text("Copy to today") }
                AppTextButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onCopyToAnotherDay
                ) { Text("Copy to another day") }
                AppTextButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onAddToDatabase
                ) { Text("Add to database") }
            }
        },
        confirmButton = { AppTextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun DatabaseCategoryDialog(
    entry: DailyEntry,
    onCategorySelected: (FoodItemType) -> Unit,
    onDismiss: () -> Unit
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to database", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Save ${entry.name} as:")
                AppTextButton(onClick = { onCategorySelected(FoodItemType.FOOD) }) { Text("Food") }
                AppTextButton(onClick = { onCategorySelected(FoodItemType.BEVERAGE) }) { Text("Beverage") }
            }
        },
        confirmButton = { AppTextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun DatabaseNameConflictDialog(
    onRenameCopy: () -> Unit,
    onDismiss: () -> Unit
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Item already exists", fontWeight = FontWeight.SemiBold) },
        text = { Text("An item with this name already exists in the food database.") },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppTextButton(onClick = onDismiss) { Text("Cancel") }
                AppTextButton(onClick = onRenameCopy) { Text("Rename copy") }
            }
        }
    )
}

@Composable
fun RenameDatabaseCopyDialog(
    name: String,
    error: String?,
    onNameChanged: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename copy", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AppOutlinedTextField(
                    value = name,
                    onValueChange = onNameChanged,
                    label = { Text("Name") },
                    modifier = Modifier.fillMaxWidth()
                )
                if (error != null) {
                    AppSupportingMessage(text = error, isError = true)
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppTextButton(onClick = onDismiss) { Text("Cancel") }
                AppTextButton(onClick = onSave) { Text("Save") }
            }
        }
    )
}

@Composable
fun NutrientDetailsDialog(
    title: String,
    subtitle: String,
    nutrients: List<Nutrient>,
    values: Map<Long, Double>,
    onDismiss: () -> Unit
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            AppDialogBody {
                AppDialogSection(title = "Nutrients") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        nutrients.forEach { nutrient ->
                            NutrientLine(nutrient, values[nutrient.id] ?: 0.0)
                        }
                    }
                }
            }
        },
        confirmButton = {
            AppTextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

fun formatMonthYear(monthStart: LocalDate): String {
    return monthStart.month.name.lowercase().replaceFirstChar { it.titlecase() } + " " + monthStart.year
}

fun nutrientIndent(nutrient: Nutrient): Dp = when (nutrient.name) {
    "SFA", "MUFA", "PUFA" -> 16.dp
    "Omega-3", "Omega-6" -> 32.dp
    else -> 0.dp
}

fun formatEntryAmount(quantity: Double, unit: String): String {
    val cleanUnit = unit.trim()
    val q = formatNumber(quantity)

    if (cleanUnit.isBlank()) return q

    if (cleanUnit.equals("g", ignoreCase = true) || cleanUnit.equals("ml", ignoreCase = true)) {
        return "$q$cleanUnit"
    }

    if (cleanUnit.startsWith("1 ")) {
        val base = cleanUnit.removePrefix("1 ").trim()
        val pluralBase = if (kotlin.math.abs(quantity - 1.0) < 0.0000001) base else pluralizeSimple(base)
        return "$q $pluralBase"
    }

    val match = Regex("^([0-9]+(?:[.,][0-9]+)?)(\\s*)([a-zA-Z]+)$").matchEntire(cleanUnit)
    if (match != null) {
        val baseAmount = parseDouble(match.groupValues[1]) ?: 0.0
        val measureUnit = match.groupValues[3]
        val total = baseAmount * quantity
        return "${formatNumber(total)}$measureUnit"
    }

    return "$q $cleanUnit"
}

fun foodItemDetailsSubtitle(item: FoodItem): String =
    "Per ${formatEntryAmount(1.0, item.defaultUnit)}"

fun pluralizeSimple(word: String): String {
    return when (word.lowercase()) {
        "piece" -> "pieces"
        "slice" -> "slices"
        "portion" -> "portions"
        "egg" -> "eggs"
        else -> "${word}s"
    }
}

@Composable
fun DailyEntryNutrientDialog(
    entry: DailyEntry,
    nutrients: List<Nutrient>,
    onDismiss: () -> Unit
) {
    NutrientDetailsDialog(
        title = entry.name,
        subtitle = formatEntryAmount(entry.quantity, entry.unit),
        nutrients = nutrients,
        values = entry.nutrients,
        onDismiss = onDismiss
    )
}

@Composable
fun BackAppButton(onBack: () -> Unit) {
    AppTextButton(onClick = onBack) { Text("Back") }
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.16f))
    Spacer(Modifier.height(6.dp))
}

fun parseDouble(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()

fun formatNumber(value: Double): String {
    return if (kotlin.math.abs(value - value.toLong()) < 0.05) {
        value.toLong().toString()
    } else {
        "%.1f".format(value)
    }
}

fun formatBodyFatEquivalentGrams(value: Double?): String {
    if (value == null) return "Unavailable"
    val rounded = kotlin.math.round(value).toLong()
    return "$rounded g"
}

fun formatInputNumber(value: Double?): String {
    if (value == null) return ""
    return if (kotlin.math.abs(value - value.toLong()) < 0.0000001) {
        value.toLong().toString()
    } else {
        value.toString()
    }
}
