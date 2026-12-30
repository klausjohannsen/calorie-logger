package com.example.calorielog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.LocalDate

class Stage3NavigationTest {
    private val items = listOf(
        FoodItem(1L, "Apple", "1 piece", FoodItemType.FOOD),
        FoodItem(2L, "Coffee", "250ml", FoodItemType.BEVERAGE)
    )

    @Test
    fun selectedDateLabelMarksTodayAndYesterdayOnly() {
        val today = LocalDate.of(2026, 12, 29)
        assertEquals("2026-12-29 (Today)", formatSelectedDateLabel(today, today))
        assertEquals("2026-12-28 (Yesterday)", formatSelectedDateLabel(today.minusDays(1), today))
        assertEquals("2026-12-27", formatSelectedDateLabel(today.minusDays(2), today))
    }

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
        assertEquals("Add food", addDatabaseItemTitle(FoodItemType.FOOD))
        assertEquals("Add beverages", addDatabaseItemTitle(FoodItemType.BEVERAGE))
    }

    @Test
    fun foodDatabaseCategoryFilteringRemainsAvailableForBothTypes() {
        assertEquals(1, filterFoodItemsByType(items, FoodItemType.FOOD).size)
        assertEquals(1, filterFoodItemsByType(items, FoodItemType.BEVERAGE).size)
    }
}
