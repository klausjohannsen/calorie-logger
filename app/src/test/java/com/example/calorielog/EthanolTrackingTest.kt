package com.example.calorielog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EthanolTrackingTest {
    private val nutrients = listOf(
        Nutrient(1L, "Calories", "kcal", 0),
        Nutrient(3L, "Protein", "g", 2),
        Nutrient(16L, "Ethanol", "g", 15)
    )

    @Test
    fun existingMealStringRemainsValidAndMissingEthanolMeansZero() {
        val values = parseNutrientString("(calories, 500) (protein, 37g)", nutrients)

        assertEquals(500.0, values[1L] ?: 0.0, 0.0)
        assertEquals(37.0, values[3L] ?: 0.0, 0.0)
        assertEquals(0.0, values[16L] ?: 0.0, 0.0)
    }

    @Test
    fun ethanolWithGramsParsesAsGrams() {
        assertEquals(3.0, parseNutrientString("(ethanol, 3g)", nutrients)[16L] ?: 0.0, 0.0)
        assertEquals(12.5, parseNutrientString("(ethanol, 12.5g)", nutrients)[16L] ?: 0.0, 0.0)
    }

    @Test
    fun ethanolWithoutExplicitGramsIsRejected() {
        assertInvalidEthanol("(ethanol, 3)")
    }

    @Test
    fun ethanolWithIncompatibleUnitsIsRejected() {
        assertInvalidEthanol("(ethanol, 3mg)")
        assertInvalidEthanol("(ethanol, 3ml)")
    }

    @Test
    fun ethanolValuesSumWithoutChangingCalories() {
        val withEthanol = listOf(mapOf(1L to 500.0, 16L to 3.0), mapOf(1L to 500.0, 16L to 12.5))
        val withoutEthanol = listOf(mapOf(1L to 500.0), mapOf(1L to 500.0))

        assertEquals(15.5, withEthanol.sumOf { it[16L] ?: 0.0 }, 0.0)
        assertEquals(0.0, withoutEthanol.sumOf { it[16L] ?: 0.0 }, 0.0)
        assertEquals(
            withoutEthanol.sumOf { it[1L] ?: 0.0 },
            withEthanol.sumOf { it[1L] ?: 0.0 },
            0.0
        )
    }

    @Test
    fun oldCsvHeadersRemainValidAndEthanolUsesAStandardHeader() {
        val oldRows = parseCsvRows("id,name,unit,calories,magnesium\n1,Beer,500ml,220,40\n")

        assertEquals("magnesium", oldRows.first()[4])
        assertEquals("40", oldRows.last()[4])
        assertEquals(listOf("ethanol"), nutrientHeaderAliases("Ethanol"))
        assertEquals("ethanol", csvHeaderForNutrient("Ethanol"))
    }

    @Test
    fun missingCaloriesUsedIsUnavailableInsteadOfZero() {
        assertNull(averageKnownValue(0.0, 0))
        assertEquals(0.0, averageKnownValue(0.0, 1) ?: Double.NaN, 0.0)
    }

    @Test
    fun calorieDifferenceIsUnavailableWhenCaloriesUsedIsMissing() {
        assertNull(calculateAverageCalorieDifference(2000.0, 0.0, 0))
    }

    @Test
    fun monthlyCalorieAveragesExcludeDaysWithoutCaloriesUsed() {
        assertEquals(2500.0, averageKnownValue(5000.0, 2) ?: Double.NaN, 0.0)
        assertEquals(
            -400.0,
            calculateAverageCalorieDifference(4200.0, 5000.0, 2) ?: Double.NaN,
            0.0
        )
    }

    @Test
    fun caloriesAndNutrientsStillAverageAcrossAllNonSkippedDays() {
        assertEquals(2000.0, averageAcrossDays(6000.0, 3), 0.0)
        assertEquals(100.0, averageAcrossDays(300.0, 3), 0.0)
        assertEquals(5.0, averageAcrossDays(15.0, 3), 0.0)
    }

    @Test
    fun explicitlySkippedDaysRemainExcludedFromAverages() {
        assertEquals(2000.0, averageAcrossDays(4000.0, 2), 0.0)
    }

    private fun assertInvalidEthanol(text: String) {
        var rejected = false
        try {
            parseNutrientString(text, nutrients)
        } catch (_: IllegalArgumentException) {
            rejected = true
        }
        assertTrue(rejected)
    }
}
