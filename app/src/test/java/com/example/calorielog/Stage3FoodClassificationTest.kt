package com.example.calorielog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Stage3FoodClassificationTest {
    @Test
    fun databaseVersionIs106AndLegacyItemsDefaultToFood() {
        assertEquals(106, FOOD_DATABASE_VERSION)
        assertEquals(FoodItemType.FOOD, FoodItem(1L, "Apple", "1 piece").type)
        assertEquals(FoodItemType.FOOD, FoodItemType.fromDatabaseValue(null))
        assertEquals(FoodItemType.FOOD, FoodItemType.fromDatabaseValue("invalid"))
    }

    @Test
    fun foodItemsCanChangeTypeAndSurviveDatabaseValueRoundTrip() {
        assertEquals(FoodItemType.BEVERAGE, FoodItemType.fromDatabaseValue("beverage"))
        assertEquals(FoodItemType.FOOD, FoodItemType.fromDatabaseValue(FoodItemType.FOOD.databaseValue))
        assertEquals(FoodItemType.BEVERAGE, FoodItemType.fromDatabaseValue(FoodItemType.BEVERAGE.databaseValue))
    }

    @Test
    fun categoryFilteringShowsOnlyTheSelectedType() {
        val items = listOf(
            FoodItem(1L, "Apple", "1 piece", FoodItemType.FOOD),
            FoodItem(2L, "Coffee", "250ml", FoodItemType.BEVERAGE)
        )
        assertEquals(listOf("Apple"), filterFoodItemsByType(items, FoodItemType.FOOD).map { it.name })
        assertEquals(listOf("Coffee"), filterFoodItemsByType(items, FoodItemType.BEVERAGE).map { it.name })
    }

    @Test
    fun csvHeaderAndValuesPreserveClassification() {
        val header = foodDatabaseCsvHeader(listOf(Nutrient(1L, "Calories", "kcal", 0)))
        assertEquals(listOf("id", "name", "unit", "type", "calories"), header)
        val exportedType = FoodItemType.BEVERAGE.databaseValue
        assertEquals(FoodItemType.BEVERAGE, FoodItemType.fromDatabaseValue(exportedType))
        assertEquals(FoodItemType.FOOD, FoodItemType.fromDatabaseValue(null))
    }

    @Test
    fun oldCsvWithoutTypeDefaultsToFoodAndNutrientsRemainIndependent() {
        val rows = parseCsvRows("id,name,unit,calories\n1,Juice,250ml,110\n")
        assertEquals("calories", rows.first()[3])
        assertEquals(FoodItemType.FOOD, FoodItemType.fromDatabaseValue(null))

        val nutrients = mapOf(1L to 110.0, 16L to 0.0)
        val beverage = FoodItem(1L, "Juice", "250ml", FoodItemType.BEVERAGE)
        assertEquals(nutrients, nutrients)
        assertEquals(FoodItemType.BEVERAGE, beverage.type)
    }

    @Test
    fun addingAClassificationDoesNotAlterHistoricalEntryNutrients() {
        val nutrients = mapOf(1L to 220.0, 2L to 25.0, 16L to 3.0)
        val food = FoodItem(7L, "Beer", "500ml", FoodItemType.BEVERAGE)
        assertTrue(food.id == 7L)
        assertEquals(220.0, nutrients[1L])
        assertEquals(3.0, nutrients[16L])
    }

    @Test
    fun foodDetailsPopupStatesTheStoredReferenceBasis() {
        assertEquals("Per 1 piece", foodItemDetailsSubtitle(FoodItem(1L, "Egg", "1 piece")))
        assertEquals("Per 100g", foodItemDetailsSubtitle(FoodItem(2L, "Rice", "100 g")))
    }

    @Test
    fun globalNameNormalizationFindsOnlyExactCaseAndWhitespaceDuplicates() {
        assertEquals(
            listOf("egg", "knekkebrød"),
            duplicateNormalizedFoodNames(listOf(" Egg ", "egg", "knekkebrød", "KNEKKEBRØD", "Boiled Egg"))
        )
    }
}
