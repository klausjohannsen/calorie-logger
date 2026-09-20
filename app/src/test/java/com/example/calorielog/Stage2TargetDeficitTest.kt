package com.example.calorielog

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Stage2TargetDeficitTest {
    @Test
    fun defaultTargetIs500AndInvalidValuesUseTheDefault() {
        assertEquals(500.0, parseTargetCalorieDeficit(null), 0.0)
        assertEquals(500.0, parseTargetCalorieDeficit("0"), 0.0)
        assertEquals(500.0, parseTargetCalorieDeficit("-25"), 0.0)
    }

    @Test
    fun configuredPositiveTargetIsReadCorrectly() {
        assertEquals(400.0, parseTargetCalorieDeficit("400"), 0.0)
    }

    @Test
    fun targetEquivalentsUseTheNegativeDifferenceConvention() {
        assertEquals(12.4, calculateTargetEquivalents(-6200.0, 500.0) ?: Double.NaN, 0.0)
        assertEquals(10.0, calculateTargetEquivalents(-4000.0, 400.0) ?: Double.NaN, 0.0)
        assertEquals(-2.0, calculateTargetEquivalents(1000.0, 500.0) ?: Double.NaN, 0.0)
    }

    @Test
    fun missingAndSkippedDaysDoNotContributeAndEnteredZeroDoes() {
        assertEquals(4.0, calculateTargetEquivalents(-2000.0, 500.0) ?: Double.NaN, 0.0)
        assertEquals(-1.0, calculateTargetEquivalents(500.0, 500.0) ?: Double.NaN, 0.0)
        assertNull(calculateTargetEquivalents(null, 500.0))
    }

    @Test
    fun elapsedCalendarDaysUseCurrentHistoricalAndFutureRules() {
        assertEquals(14, elapsedCalendarDays(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 15)))
        assertEquals(31, elapsedCalendarDays(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 9, 15)))
        assertEquals(30, elapsedCalendarDays(LocalDate.of(2026, 4, 1), LocalDate.of(2026, 9, 15)))
        assertEquals(28, elapsedCalendarDays(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 9, 15)))
        assertEquals(29, elapsedCalendarDays(LocalDate.of(2028, 2, 1), LocalDate.of(2028, 3, 15)))
        assertEquals(0, elapsedCalendarDays(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 9, 15)))
    }

    @Test
    fun missingOrSkippedDaysDoNotReduceElapsedCalendarDenominator() {
        assertEquals(19, elapsedCalendarDays(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 20)))
    }

    @Test
    fun targetEquivalentsLineUsesRequiredFormatting() {
        assertEquals(
            "Deficit eq. (500 kcal): 12.4 / 19",
            formatTargetEquivalentsLine(500.0, 12.4, 19)
        )
        assertEquals(
            "Deficit eq. (400 kcal): 10.0 / 19",
            formatTargetEquivalentsLine(400.0, 10.0, 19)
        )
        assertEquals(
            "Deficit eq. (500 kcal): Unavailable / 19",
            formatTargetEquivalentsLine(500.0, null, 19)
        )
    }
}
