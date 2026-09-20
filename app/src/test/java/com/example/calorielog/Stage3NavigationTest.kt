package com.example.calorielog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class Stage3NavigationTest {
    private val items = listOf(
        FoodItem(1L, "Apple", "1 piece", FoodItemType.FOOD),
        FoodItem(2L, "Coffee", "250ml", FoodItemType.BEVERAGE)
    )

    @Test
    fun addFoodAndAddBeveragesUseDistinctDestinationsAndBackReturnsToToday() {
        assertNotEquals(Screen.AddFoodToDay, Screen.AddBeveragesToDay)
        assertEquals(Screen.Today, screenAfterBack(Screen.AddFoodToDay))
        assertEquals(Screen.Today, screenAfterBack(Screen.AddBeveragesToDay))
    }

    @Test
    fun addScreensFilterToTheirRequestedCategory() {
        assertEquals(listOf("Apple"), filterFoodItemsByType(items, FoodItemType.FOOD).map { it.name })
        assertEquals(listOf("Coffee"), filterFoodItemsByType(items, FoodItemType.BEVERAGE).map { it.name })
    }

    @Test
    fun addScreenTitlesDistinguishFoodAndBeverages() {
        assertEquals("Add Food", addDatabaseItemTitle(FoodItemType.FOOD))
        assertEquals("Add Beverages", addDatabaseItemTitle(FoodItemType.BEVERAGE))
    }

    @Test
    fun foodDatabaseCategoryFilteringRemainsAvailableForBothTypes() {
        assertEquals(1, filterFoodItemsByType(items, FoodItemType.FOOD).size)
        assertEquals(1, filterFoodItemsByType(items, FoodItemType.BEVERAGE).size)
    }
}
