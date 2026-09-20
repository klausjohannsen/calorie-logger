package com.example.calorielog

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import java.time.LocalDate
import java.io.OutputStreamWriter
import java.util.Locale

// ---------- Data model ----------

data class Nutrient(
    val id: Long,
    val name: String,
    val unit: String,
    val sortOrder: Int
)

const val FOOD_DATABASE_VERSION = 106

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

data class SkippedDay(
    val date: String,
    val comment: String
)

data class MonthlyAverageSummary(
    val monthStart: LocalDate,
    val includedCalendarDays: Int,
    val skippedDays: Int,
    val nonSkippedDays: Int,
    val averages: Map<Long, Double>,
    val averageCaloriesUsed: Double?,
    val averageCalorieDifference: Double?,
    val totalCalorieDifference: Double?,
    val elapsedCalendarDays: Int
)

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

fun calculateTargetEquivalents(totalCalorieDifference: Double?, targetCalorieDeficit: Double): Double? =
    if (totalCalorieDifference != null && targetCalorieDeficit > 0.0) {
        -totalCalorieDifference / targetCalorieDeficit
    } else {
        null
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

        val skippedDays = db.rawQuery(
            "SELECT COUNT(*) FROM skipped_days WHERE date >= ? AND date <= ?",
            arrayOf(startDate, endDate)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }

        val nonSkippedDays = (window.includedCalendarDays - skippedDays).coerceAtLeast(0)
        if (nonSkippedDays <= 0) {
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
            arrayOf(nonSkippedDays.toString(), startDate, endDate, nutrientId.toString())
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

    fun getMonthlyAverageSummary(monthStart: LocalDate, nutrients: List<Nutrient>): MonthlyAverageSummary {
        val db = helper.readableDatabase
        val window = getMonthlySummaryWindow(monthStart)
        val startLocalDate = window.startLocalDate
        val endLocalDate = window.endLocalDate
        val zeroAverages = nutrients.associate { it.id to 0.0 }

        if (window.includedCalendarDays <= 0 || endLocalDate.isBefore(startLocalDate)) {
            return MonthlyAverageSummary(
                monthStart = startLocalDate,
                includedCalendarDays = 0,
                skippedDays = 0,
                nonSkippedDays = 0,
                averages = zeroAverages,
                averageCaloriesUsed = null,
                averageCalorieDifference = null,
                totalCalorieDifference = null,
                elapsedCalendarDays = window.elapsedCalendarDays
            )
        }

        val startDate = startLocalDate.toString()
        val endDate = endLocalDate.toString()

        val skippedDays = db.rawQuery(
            "SELECT COUNT(*) FROM skipped_days WHERE date >= ? AND date <= ?",
            arrayOf(startDate, endDate)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }

        val totals = nutrients.associate { it.id to 0.0 }.toMutableMap()
        db.rawQuery(
            """
            SELECT n.nutrient_id, SUM(n.amount)
            FROM daily_log_entries e
            JOIN daily_log_nutrients n ON n.entry_id = e.id
            LEFT JOIN skipped_days s ON s.date = e.date
            WHERE e.date >= ? AND e.date <= ? AND s.date IS NULL
            GROUP BY n.nutrient_id
            """.trimIndent(),
            arrayOf(startDate, endDate)
        ).use { cursor ->
            while (cursor.moveToNext()) {
                totals[cursor.getLong(0)] = cursor.getDouble(1)
            }
        }

        val caloriesUsedStats = db.rawQuery(
            """
            SELECT COUNT(*), COALESCE(SUM(d.calories_used), 0)
            FROM day_energy d
            LEFT JOIN skipped_days s ON s.date = d.date
            WHERE d.date >= ? AND d.date <= ? AND s.date IS NULL
            """.trimIndent(),
            arrayOf(startDate, endDate)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) to cursor.getDouble(1) else 0 to 0.0
        }

        val totalCaloriesEatenOnKnownUseDays = db.rawQuery(
            """
            SELECT COALESCE(SUM(n.amount), 0)
            FROM daily_log_entries e
            JOIN daily_log_nutrients n ON n.entry_id = e.id AND n.nutrient_id = 1
            JOIN day_energy d ON d.date = e.date
            LEFT JOIN skipped_days s ON s.date = e.date
            WHERE e.date >= ? AND e.date <= ? AND s.date IS NULL
            """.trimIndent(),
            arrayOf(startDate, endDate)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getDouble(0) else 0.0
        }

        val includedCalendarDays = window.includedCalendarDays
        val nonSkippedDays = (includedCalendarDays - skippedDays).coerceAtLeast(0)
        val averages = nutrients.associate { nutrient ->
            nutrient.id to averageAcrossDays(totals[nutrient.id] ?: 0.0, nonSkippedDays)
        }
        val knownUseDays = caloriesUsedStats.first
        val totalCaloriesUsed = caloriesUsedStats.second
        val averageCaloriesUsed = averageKnownValue(totalCaloriesUsed, knownUseDays)
        val averageCalorieDifference = calculateAverageCalorieDifference(
            totalCaloriesEatenOnKnownUseDays = totalCaloriesEatenOnKnownUseDays,
            totalCaloriesUsed = totalCaloriesUsed,
            knownUseDays = knownUseDays
        )
        val totalCalorieDifference = if (knownUseDays > 0) {
            totalCaloriesEatenOnKnownUseDays - totalCaloriesUsed
        } else {
            null
        }

        return MonthlyAverageSummary(
            monthStart = startLocalDate,
            includedCalendarDays = includedCalendarDays,
            skippedDays = skippedDays,
            nonSkippedDays = nonSkippedDays,
            averages = averages,
            averageCaloriesUsed = averageCaloriesUsed,
            averageCalorieDifference = averageCalorieDifference,
            totalCalorieDifference = totalCalorieDifference,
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
    CaloriesUsed
}


fun screenAfterBack(screen: Screen): Screen = when (screen) {
    Screen.Today -> Screen.Today
    Screen.FoodDatabase -> Screen.Today
    Screen.AddFoodItem, Screen.EditFoodItem -> Screen.FoodDatabase
    Screen.AddFoodToDay, Screen.AddBeveragesToDay, Screen.AddIndividualMeal,
    Screen.SkipDay, Screen.CaloriesUsed, Screen.EditDailyEntry -> Screen.Today
}

fun addDatabaseItemTitle(itemType: FoodItemType): String =
    if (itemType == FoodItemType.BEVERAGE) "Add Beverages" else "Add Food"

enum class ThemePreset {
    CalmLavender,
    SlateBlue,
    Forest,
    WarmNeutral
}

enum class SummaryMode {
    Daily,
    Monthly
}

private val defaultThemePreset = ThemePreset.CalmLavender
private const val SETTINGS_PREFS_NAME = "calorie_log_settings"
private const val THEME_PRESET_PREFS_KEY = "theme_preset"
private const val SHOW_BACK_BUTTONS_PREFS_KEY = "show_back_buttons"
const val TARGET_CALORIE_DEFICIT_PREFS_KEY = "target_calorie_deficit"
const val DEFAULT_TARGET_CALORIE_DEFICIT = 500.0

private fun ThemePreset.displayName(): String = when (this) {
    ThemePreset.CalmLavender -> "Calm lavender"
    ThemePreset.SlateBlue -> "Slate blue"
    ThemePreset.Forest -> "Forest"
    ThemePreset.WarmNeutral -> "Warm neutral"
}

private fun loadSavedThemePreset(context: Context): ThemePreset {
    val storedName = context
        .getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
        .getString(THEME_PRESET_PREFS_KEY, null)
    return ThemePreset.values().firstOrNull { it.name == storedName } ?: defaultThemePreset
}

private fun saveThemePreset(context: Context, preset: ThemePreset) {
    context
        .getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(THEME_PRESET_PREFS_KEY, preset.name)
        .apply()
}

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

fun parseTargetCalorieDeficit(value: String?): Double =
    value?.let(::parseDouble)?.takeIf { it > 0.0 } ?: DEFAULT_TARGET_CALORIE_DEFICIT

private fun loadTargetCalorieDeficit(context: Context): Double {
    return parseTargetCalorieDeficit(
        context
            .getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(TARGET_CALORIE_DEFICIT_PREFS_KEY, null)
    )
}

private fun saveTargetCalorieDeficit(context: Context, target: Double) {
    if (target <= 0.0) return
    context
        .getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
        .edit()
        .putString(TARGET_CALORIE_DEFICIT_PREFS_KEY, target.toString())
        .apply()
}

private fun colorSchemeForTheme(preset: ThemePreset): ColorScheme = when (preset) {
    ThemePreset.CalmLavender -> lightColorScheme(
        primary = Color(0xFF5E5A87),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFE8E4F6),
        onPrimaryContainer = Color(0xFF211D39),
        secondary = Color(0xFF6A667D),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFE9E6F0),
        onSecondaryContainer = Color(0xFF232033),
        tertiary = Color(0xFF7B5F7C),
        onTertiary = Color(0xFFFFFFFF),
        background = Color(0xFFE9E4F0),
        onBackground = Color(0xFF1A1B21),
        surface = Color(0xFFFDFBFF),
        onSurface = Color(0xFF1A1B21),
        surfaceVariant = Color(0xFFDDD5E4),
        onSurfaceVariant = Color(0xFF484553),
        outline = Color(0xFF7A7686),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002)
    )
    ThemePreset.SlateBlue -> lightColorScheme(
        primary = Color(0xFF385A84),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFD7E3F8),
        onPrimaryContainer = Color(0xFF0F1B2C),
        secondary = Color(0xFF56606F),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFDDE3ED),
        onSecondaryContainer = Color(0xFF17202B),
        tertiary = Color(0xFF6A5B7E),
        onTertiary = Color(0xFFFFFFFF),
        background = Color(0xFFE7EDF5),
        onBackground = Color(0xFF181C22),
        surface = Color(0xFFFCFDFF),
        onSurface = Color(0xFF181C22),
        surfaceVariant = Color(0xFFD4DDE8),
        onSurfaceVariant = Color(0xFF434A55),
        outline = Color(0xFF737A86),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002)
    )
    ThemePreset.Forest -> lightColorScheme(
        primary = Color(0xFF3E6655),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFD3ECDC),
        onPrimaryContainer = Color(0xFF112018),
        secondary = Color(0xFF586159),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFDCE5DB),
        onSecondaryContainer = Color(0xFF161E17),
        tertiary = Color(0xFF6A5D47),
        onTertiary = Color(0xFFFFFFFF),
        background = Color(0xFFE6EDE4),
        onBackground = Color(0xFF181D19),
        surface = Color(0xFFFCFEFA),
        onSurface = Color(0xFF181D19),
        surfaceVariant = Color(0xFFD1DBCE),
        onSurfaceVariant = Color(0xFF434941),
        outline = Color(0xFF73796F),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002)
    )
    ThemePreset.WarmNeutral -> lightColorScheme(
        primary = Color(0xFF7A5C45),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFFFDBC8),
        onPrimaryContainer = Color(0xFF2C170A),
        secondary = Color(0xFF6B5D53),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFF3DFD1),
        onSecondaryContainer = Color(0xFF251A13),
        tertiary = Color(0xFF59643B),
        onTertiary = Color(0xFFFFFFFF),
        background = Color(0xFFEEE5DE),
        onBackground = Color(0xFF201A17),
        surface = Color(0xFFFFFCF9),
        onSurface = Color(0xFF201A17),
        surfaceVariant = Color(0xFFE3CEC0),
        onSurfaceVariant = Color(0xFF51443C),
        outline = Color(0xFF84746A),
        error = Color(0xFFBA1A1A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002)
    )
}

@Composable
fun CalorieLogTheme(
    themePreset: ThemePreset,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = colorSchemeForTheme(themePreset),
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
    subtitle: String? = null,
    headerTrailingContent: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    AppCard(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surface,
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
    AppCard(
        modifier = modifier,
        containerColor = lerp(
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

@Composable
fun AppButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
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
        contentPadding = AppButtonContentPadding,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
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
    content: @Composable RowScope.() -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = AppPrimaryButtonMinHeight),
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            1.dp,
            if (enabled) {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)
            }
        ),
        contentPadding = AppButtonContentPadding,
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            disabledContainerColor = MaterialTheme.colorScheme.surface,
            disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        ),
        content = content
    )
}

@Composable
fun AppTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit
) {
    TextButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = AppTextButtonMinHeight),
        enabled = enabled,
        shape = MaterialTheme.shapes.small,
        contentPadding = AppTextButtonContentPadding,
        colors = ButtonDefaults.textButtonColors(
            contentColor = MaterialTheme.colorScheme.primary,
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
fun AppFormScreen(
    title: String,
    subtitle: String? = null,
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
        Header(title, subtitle)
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
    var screen by remember { mutableStateOf(Screen.Today) }
    var refresh by remember { mutableIntStateOf(0) }
    var selectedFoodItemId by remember { mutableStateOf<Long?>(null) }
    var selectedDailyEntryId by remember { mutableStateOf<Long?>(null) }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var selectedSummaryMonth by remember { mutableStateOf(LocalDate.now().withDayOfMonth(1)) }
    var selectedThemePreset by remember { mutableStateOf(loadSavedThemePreset(context)) }
    var showBackButtons by remember { mutableStateOf(loadShowBackButtons(context)) }
    var targetCalorieDeficit by remember { mutableStateOf(loadTargetCalorieDeficit(context)) }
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
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(16.dp)
            ) {
                when (screen) {
                    Screen.Today -> TodayScreen(
                        repository = repository,
                        selectedDate = selectedDate,
                        selectedSummaryMonth = selectedSummaryMonth,
                        selectedThemePreset = selectedThemePreset,
                        showBackButtons = showBackButtons,
                        targetCalorieDeficit = targetCalorieDeficit,
                        refresh = refresh,
                        onPreviousDay = { selectedDate = selectedDate.minusDays(1) },
                        onNextDay = { selectedDate = selectedDate.plusDays(1) },
                        onToday = { selectedDate = LocalDate.now() },
                        onPreviousSummaryMonth = { selectedSummaryMonth = selectedSummaryMonth.minusMonths(1).withDayOfMonth(1) },
                        onNextSummaryMonth = { selectedSummaryMonth = selectedSummaryMonth.plusMonths(1).withDayOfMonth(1) },
                        onSummaryMonthOfSelectedDay = { selectedSummaryMonth = selectedDate.withDayOfMonth(1) },
                        onAddFood = { screen = Screen.AddFoodToDay },
                        onAddBeverages = { screen = Screen.AddBeveragesToDay },
                        onAddMeal = { screen = Screen.AddIndividualMeal },
                        onSkipDay = { screen = Screen.SkipDay },
                        onCaloriesUsed = { screen = Screen.CaloriesUsed },
                        onClearCaloriesUsed = {
                            repository.clearCaloriesUsed(selectedDate.toString())
                            refresh++
                        },
                        onFoodDb = { screen = Screen.FoodDatabase },
                        onThemeSelected = { preset ->
                            selectedThemePreset = preset
                            saveThemePreset(context, preset)
                        },
                        onShowBackButtonsChanged = { show ->
                            showBackButtons = show
                            saveShowBackButtons(context, show)
                        },
                        onTargetCalorieDeficitChanged = { target ->
                            targetCalorieDeficit = target
                            saveTargetCalorieDeficit(context, target)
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
                }
            }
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

@Composable
fun TodayScreen(
    repository: CalorieRepository,
    selectedDate: LocalDate,
    selectedSummaryMonth: LocalDate,
    selectedThemePreset: ThemePreset,
    showBackButtons: Boolean,
    targetCalorieDeficit: Double,
    refresh: Int,
    onPreviousDay: () -> Unit,
    onNextDay: () -> Unit,
    onToday: () -> Unit,
    onPreviousSummaryMonth: () -> Unit,
    onNextSummaryMonth: () -> Unit,
    onSummaryMonthOfSelectedDay: () -> Unit,
    onAddFood: () -> Unit,
    onAddBeverages: () -> Unit,
    onAddMeal: () -> Unit,
    onSkipDay: () -> Unit,
    onCaloriesUsed: () -> Unit,
    onClearCaloriesUsed: () -> Unit,
    onFoodDb: () -> Unit,
    onThemeSelected: (ThemePreset) -> Unit,
    onShowBackButtonsChanged: (Boolean) -> Unit,
    onTargetCalorieDeficitChanged: (Double) -> Unit,
    onEditEntry: (DailyEntry) -> Unit,
    onChanged: () -> Unit
) {
    val dateString = selectedDate.toString()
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
    var summaryMode by remember { mutableStateOf(SummaryMode.Daily) }
    var selectedEntryForDialog by remember(dateString, refresh) { mutableStateOf<DailyEntry?>(null) }
    var nutrientContributionDialogState by remember(dateString, selectedSummaryMonth.toString(), refresh) {
        mutableStateOf<NutrientContributionDialogState?>(null)
    }
    var showSettingsDialog by remember { mutableStateOf(false) }
    val targetEquivalents = calculateTargetEquivalents(
        totalCalorieDifference = monthlySummary.totalCalorieDifference,
        targetCalorieDeficit = targetCalorieDeficit
    )

    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Header("Calorie Log", dateString)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            AppTextButton(onClick = { showSettingsDialog = true }) { Text("Settings") }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AppSecondaryButton(onClick = onPreviousDay) { Text("<") }
            AppTextButton(onClick = onToday) { Text("Today") }
            AppSecondaryButton(onClick = onNextDay) { Text(">") }
        }

        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton(onClick = onAddFood) { Text("Add food") }
            AppButton(onClick = onAddBeverages) { Text("Add beverages") }
            AppButton(onClick = onAddMeal) { Text("Add meal") }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppSecondaryButton(onClick = onSkipDay) { Text(if (skippedComment.isNullOrBlank()) "Skip day" else "Edit skip comment") }
            AppSecondaryButton(onClick = onCaloriesUsed) { Text(if (caloriesUsed == null) "Add used calories" else "Edit used calories") }
        }
        if (caloriesUsed != null) {
            Spacer(Modifier.height(8.dp))
            AppTextButton(onClick = onClearCaloriesUsed) { Text("Remove used calories") }
        }
        Spacer(Modifier.height(8.dp))
        AppTextButton(onClick = onFoodDb) { Text("Food database") }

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
            subtitle = when (summaryMode) {
                SummaryMode.Daily -> if (skippedComment.isNullOrBlank()) {
                    null
                } else {
                    "Daily totals are hidden for skipped days."
                }
                SummaryMode.Monthly -> if (monthlySummary.includedCalendarDays > 0) {
                    "Based on ${monthlySummary.nonSkippedDays} non-skipped day(s) in the included part of the month; ${monthlySummary.skippedDays} skipped."
                } else {
                    "No completed days to average in this month."
                }
            },
            headerTrailingContent = {
                SummaryModeSwitch(
                    selectedMode = summaryMode,
                    onModeSelected = { summaryMode = it }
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
                            value = monthlySummary.averages[nutrient.id] ?: 0.0,
                            onClick = {
                                nutrientContributionDialogState = NutrientContributionDialogState(
                                    nutrient = nutrient,
                                    title = nutrient.name,
                                    subtitle = if (monthlySummary.nonSkippedDays > 0) {
                                        "Monthly average for ${formatMonthYear(monthlySummary.monthStart)} per non-skipped day (${monthlySummary.nonSkippedDays} day(s))"
                                    } else {
                                        "Monthly average for ${formatMonthYear(monthlySummary.monthStart)}"
                                    },
                                    contributions = repository.getMonthlyAverageNutrientSourceContributions(
                                        monthStart = selectedSummaryMonth,
                                        nutrientId = nutrient.id
                                    )
                                )
                            }
                        )
                    }
                    HorizontalDivider()
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SummaryLine("Calories used", monthlySummary.averageCaloriesUsed, "kcal")
                        SummaryLine("Calorie difference", monthlySummary.averageCalorieDifference, "kcal")
                        Row(Modifier.fillMaxWidth()) {
                            Text(
                                "Deficit eq. (" + formatNumber(targetCalorieDeficit) + " kcal):",
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                (targetEquivalents?.let { formatTargetEquivalent(it) } ?: "Unavailable") +
                                    " / " + monthlySummary.elapsedCalendarDays
                            )
                        }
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
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { selectedEntryForDialog = entry }
                            ) {
                                Text(
                                    text = "${entry.name}, ${formatEntryAmount(entry.quantity, entry.unit)}",
                                    modifier = Modifier.weight(1f),
                                    fontWeight = FontWeight.Bold
                                )
                                AppTextButton(onClick = { onEditEntry(entry) }) { Text("Edit") }
                                AppTextButton(onClick = {
                                    repository.deleteDailyEntry(entry.id)
                                    onChanged()
                                }) { Text("Delete") }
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
                targetCalorieDeficit = targetCalorieDeficit,
                onTargetCalorieDeficitChanged = onTargetCalorieDeficitChanged,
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

        nutrientContributionDialogState?.let { dialogState ->
            NutrientSourceContributionDialog(
                state = dialogState,
                onDismiss = { nutrientContributionDialogState = null }
            )
        }
    }
}

@Composable
fun SettingsDialog(
    selectedThemePreset: ThemePreset,
    onThemeSelected: (ThemePreset) -> Unit,
    showBackButtons: Boolean,
    targetCalorieDeficit: Double,
    onShowBackButtonsChanged: (Boolean) -> Unit,
    onTargetCalorieDeficitChanged: (Double) -> Unit,
    onDismiss: () -> Unit
) {
    var targetText by remember(targetCalorieDeficit) { mutableStateOf(formatInputNumber(targetCalorieDeficit)) }
    var targetError by remember { mutableStateOf<String?>(null) }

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
                                text = preset.displayName(),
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
                            text = "Show Back buttons",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Switch(
                            checked = showBackButtons,
                            onCheckedChange = onShowBackButtonsChanged
                        )
                    }
                    AppOutlinedTextField(
                        value = targetText,
                        onValueChange = { value ->
                            targetText = value
                            val target = parseDouble(value)?.takeIf { it > 0.0 }
                            if (target == null) {
                                targetError = "Enter a positive target calorie deficit."
                            } else {
                                targetError = null
                                onTargetCalorieDeficitChanged(target)
                            }
                        },
                        label = { Text("Target calorie deficit per day (kcal)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (targetError != null) {
                        AppSupportingMessage(text = targetError!!, isError = true)
                    }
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
        title = "Calories used",
        subtitle = date,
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
                AppButton(onClick = {
                    val value = caloriesText.toDoubleOrNull()
                    if (value == null || value < 0.0) {
                        error = "Enter a valid number."
                    } else {
                        repository.saveCaloriesUsed(date, value)
                        onSaved()
                    }
                }) { Text("Save") }
                AppTextButton(onClick = {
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
                AppButton(onClick = {
                    if (comment.isBlank()) {
                        error = "Enter a comment."
                    } else {
                        repository.saveSkippedDay(date, comment)
                        onSaved()
                    }
                }) { Text("Save skip") }
                AppTextButton(onClick = {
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
                AppButton(onClick = { onTypeSelected(type) }) { Text(label) }
            } else {
                AppSecondaryButton(onClick = { onTypeSelected(type) }) { Text(label) }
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
        subtitle = "For $date",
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
        title = "Add individual meal",
        subtitle = "For $date",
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
    val foodItems = remember(refresh) { repository.getFoodItems() }
    var selectedType by remember { mutableStateOf(FoodItemType.FOOD) }
    val visibleFoodItems = filterFoodItemsByType(foodItems, selectedType)
    var message by remember { mutableStateOf<String?>(null) }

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
                message = "Food database replaced: ${result.inserted} items, ${result.skipped} skipped.$errorText"
                onChanged()
            } catch (e: Exception) {
                message = "Import failed: ${e.message ?: "unknown error"}"
            }
        }
    }

    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        Header("Food database", "Standard items with your practical units")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton(onClick = onAddFoodItem) { Text("Add item") }
            if (showBackButtons) {
                AppTextButton(onClick = onBack) { Text("Back") }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppSecondaryButton(onClick = { exportLauncher.launch("food-db.csv") }) { Text("Export CSV") }
            AppSecondaryButton(onClick = { importLauncher.launch(arrayOf("text/*", "text/csv", "application/csv", "application/vnd.ms-excel", "*/*")) }) { Text("Import CSV") }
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
                        AppListItemCard(modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(item.name, fontWeight = FontWeight.Bold)
                                Text("Unit: ${item.defaultUnit}")
                            }
                            AppTextButton(onClick = { onEditFoodItem(item) }) { Text("Edit") }
                            AppTextButton(onClick = {
                                repository.deleteFoodItem(item.id)
                                onChanged()
                            }) { Text("Delete") }
                        }
                    }
                }
            }
        }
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
                repository.addFoodItem(name, unit.ifBlank { "unit" }, amounts, itemType)
                onSaved()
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
                repository.updateFoodItem(foodItemId, name, unit.ifBlank { "unit" }, amounts, itemType)
                onSaved()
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
fun DailyEntryNutrientDialog(
    entry: DailyEntry,
    nutrients: List<Nutrient>,
    onDismiss: () -> Unit
) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(entry.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(
                    formatEntryAmount(entry.quantity, entry.unit),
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
                            NutrientLine(nutrient, entry.nutrients[nutrient.id] ?: 0.0)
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

fun formatTargetEquivalent(value: Double): String = "%.1f".format(Locale.US, value)

fun formatTargetEquivalentsLine(targetCalorieDeficit: Double, equivalents: Double?, elapsedCalendarDays: Int): String =
    "Deficit eq. (" + formatNumber(targetCalorieDeficit) + " kcal): " +
        (equivalents?.let { formatTargetEquivalent(it) } ?: "Unavailable") +
        " / " + elapsedCalendarDays

fun formatInputNumber(value: Double?): String {
    if (value == null) return ""
    return if (kotlin.math.abs(value - value.toLong()) < 0.0000001) {
        value.toLong().toString()
    } else {
        value.toString()
    }
}
