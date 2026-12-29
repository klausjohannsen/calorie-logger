package com.example.calorielog

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BodyFatEquivalentTest {
    private val nutrients = listOf(
        Nutrient(1L, "Calories", "kcal", 0),
        Nutrient(2L, "Carbs", "g", 1),
        Nutrient(3L, "Protein", "g", 2),
        Nutrient(4L, "Fat", "g", 3)
    )

    @Test
    fun positive1200CaloriesBecomePositiveBodyFatEquivalent() {
        assertEquals(155.844155, calculateBodyFatEquivalentGrams(1200.0) ?: Double.NaN, 0.000001)
    }

    @Test
    fun negative1200CaloriesBecomeNegativeBodyFatEquivalent() {
        assertEquals(-155.844155, calculateBodyFatEquivalentGrams(-1200.0) ?: Double.NaN, 0.000001)
    }

    @Test
    fun sevenThousandSevenHundredCaloriesBecomeOneThousandGrams() {
        assertEquals(1000.0, calculateBodyFatEquivalentGrams(7700.0) ?: Double.NaN, 0.0)
        assertEquals(-1000.0, calculateBodyFatEquivalentGrams(-7700.0) ?: Double.NaN, 0.0)
    }

    @Test
    fun zeroAndMissingDifferencesBecomeZeroAndUnavailable() {
        assertEquals(0.0, calculateBodyFatEquivalentGrams(0.0) ?: Double.NaN, 0.0)
        assertEquals("Unavailable", formatBodyFatEquivalentGrams(null))
    }

    @Test
    fun displayRoundsToWholeGramsAndPreservesSign() {
        assertEquals("156 g", formatBodyFatEquivalentGrams(155.844155))
        assertEquals("-156 g", formatBodyFatEquivalentGrams(-155.844155))
        assertEquals("0 g", formatBodyFatEquivalentGrams(0.0))
    }

    @Test
    fun calorieDifferenceSignIsPreserved() {
        assertEquals(true, (calculateBodyFatEquivalentGrams(1200.0) ?: 0.0) > 0.0)
        assertEquals(true, (calculateBodyFatEquivalentGrams(-1200.0) ?: 0.0) < 0.0)
    }

    @Test
    fun missingEntryDayIsExcludedFromNutrientDenominator() {
        val series = series(
            intakeDates = setOf(1, 3),
            nutrientTotals = mapOf(
                1 to mapOf(3L to 100.0),
                3 to mapOf(3L to 80.0)
            )
        )

        val summary = summarize(series)

        assertEquals(2, summary.observedIntakeDays)
        assertEquals(90.0, summary.averages[3L] ?: Double.NaN, 0.0)
    }

    @Test
    fun zeroCaloriesEntryStillCountsAsObservedAndPreservesZeroNutrients() {
        val series = series(
            intakeDates = setOf(1),
            nutrientTotals = mapOf(1 to mapOf(1L to 0.0, 3L to 0.0))
        )

        val summary = summarize(series)

        assertEquals(1, summary.observedIntakeDays)
        assertEquals(0.0, summary.averages[1L] ?: Double.NaN, 0.0)
        assertEquals(0.0, summary.averages[3L] ?: Double.NaN, 0.0)
    }

    @Test
    fun skippedDateIsExcludedEvenWhenItHasEntries() {
        val series = series(
            intakeDates = setOf(1, 2),
            nutrientTotals = mapOf(1 to mapOf(3L to 100.0), 2 to mapOf(3L to 10.0)),
            skippedDates = setOf(2)
        )

        val summary = summarize(series)

        assertEquals(1, summary.observedIntakeDays)
        assertEquals(100.0, summary.averages[3L] ?: Double.NaN, 0.0)
        assertEquals(1, summary.skippedDays)
    }

    @Test
    fun currentDayAndFutureDaysRemainInSeriesButAreNotObserved() {
        val series = series(
            intakeDates = setOf(4, 5),
            nutrientTotals = mapOf(4 to mapOf(3L to 100.0), 5 to mapOf(3L to 200.0))
        )

        assertEquals(30, series.size)
        assertEquals(false, series[3].isCompleted)
        assertEquals(false, series[3].isObservedIntakeDay)
        assertNull(series[3].nutrientTotals)
        assertNull(series[4].nutrientTotals)
    }

    @Test
    fun caloriesUsedOnlyDateWithoutIntakeIsIncludedInUsedAverage() {
        val series = series(caloriesUsed = mapOf(1 to 2000.0))

        val summary = summarize(series)

        assertEquals(0, summary.observedIntakeDays)
        assertEquals(2000.0, summary.averageCaloriesUsed ?: Double.NaN, 0.0)
        assertEquals(2000.0, series[0].caloriesUsed ?: Double.NaN, 0.0)
    }

    @Test
    fun intakeWithoutCaloriesUsedHasMissingDifference() {
        val day = series(intakeDates = setOf(1))[0]

        assertNull(day.caloriesUsed)
        assertNull(day.calorieDifference)
        assertNull(day.bodyFatEquivalentGrams)
    }

    @Test
    fun intakeAndCaloriesUsedProduceDailyDifference() {
        val day = series(
            intakeDates = setOf(1),
            nutrientTotals = mapOf(1 to mapOf(1L to 2200.0)),
            caloriesUsed = mapOf(1 to 2000.0)
        )[0]

        assertEquals(200.0, day.calorieDifference ?: Double.NaN, 0.0)
    }

    @Test
    fun monthlyCalorieDifferenceAverageUsesOnlyValidDailyDifferences() {
        val series = series(
            intakeDates = setOf(1, 2, 3),
            nutrientTotals = mapOf(
                1 to mapOf(1L to 2100.0),
                2 to mapOf(1L to 9999.0),
                3 to mapOf(1L to 1700.0)
            ),
            caloriesUsed = mapOf(1 to 2000.0, 3 to 2000.0)
        )

        val summary = summarize(series)

        assertEquals(4599.6666667, summary.averageCaloriesConsumed ?: Double.NaN, 0.000001)
        assertEquals(2000.0, summary.averageCaloriesUsed ?: Double.NaN, 0.0)
        assertEquals(-100.0, summary.averageCalorieDifference ?: Double.NaN, 0.0)
        assertEquals(-200.0, summary.totalCalorieDifference ?: Double.NaN, 0.0)
    }

    @Test
    fun calorieSummaryAveragesUseIndependentDenominators() {
        val series = series(
            intakeDates = setOf(1, 2),
            nutrientTotals = mapOf(
                1 to mapOf(1L to 2100.0),
                2 to mapOf(1L to 9999.0)
            ),
            caloriesUsed = mapOf(1 to 2000.0)
        )

        val summary = summarize(series)

        assertEquals(6049.5, summary.averageCaloriesConsumed ?: Double.NaN, 0.0)
        assertEquals(2000.0, summary.averageCaloriesUsed ?: Double.NaN, 0.0)
        assertEquals(100.0, summary.averageCalorieDifference ?: Double.NaN, 0.0)
        assertEquals(2, summary.observedIntakeDays)
    }

    @Test
    fun verifiedOctoberTotalsUseTheThreeExpectedDenominators() {
        val month = LocalDate.of(2026, 10, 1)
        val pairedIntake = 65683.82 / 29.0
        val pairedUsed = 73832.0 / 29.0
        val series = (1..29).map { day ->
            DailyMetricSummary(
                date = month.withDayOfMonth(day),
                hasIntakeEntries = true,
                isSkipped = false,
                isCompleted = true,
                nutrientTotals = mapOf(1L to pairedIntake),
                caloriesUsed = pairedUsed,
                calorieDifference = pairedIntake - pairedUsed,
                bodyFatEquivalentGrams = null,
                caloriesConsumed = pairedIntake
            )
        } + DailyMetricSummary(
            date = month.withDayOfMonth(30),
            hasIntakeEntries = true,
            isSkipped = false,
            isCompleted = true,
            nutrientTotals = mapOf(1L to 2841.4),
            caloriesUsed = null,
            calorieDifference = null,
            bodyFatEquivalentGrams = null,
            caloriesConsumed = 2841.4
        )

        val summary = summarizeMonthlyDailySeries(month, series, nutrients, 30, 30)

        assertEquals(2284.174, summary.averageCaloriesConsumed ?: Double.NaN, 0.000001)
        assertEquals(2545.931034, summary.averageCaloriesUsed ?: Double.NaN, 0.000001)
        assertEquals(-280.971724, summary.averageCalorieDifference ?: Double.NaN, 0.000001)
    }

    @Test
    fun bodyFatTotalUsesSumOfValidDailyDifferences() {
        val series = series(
            intakeDates = setOf(1, 2),
            nutrientTotals = mapOf(1 to mapOf(1L to 9700.0), 2 to mapOf(1L to 0.0)),
            caloriesUsed = mapOf(1 to 2000.0, 2 to 0.0)
        )

        val summary = summarize(series)

        assertEquals(7700.0, summary.totalCalorieDifference ?: Double.NaN, 0.0)
        assertEquals(1000.0, calculateBodyFatEquivalentGrams(summary.totalCalorieDifference) ?: Double.NaN, 0.0)
    }

    @Test
    fun dailyBodyFatEquivalentUsesDailyDifference() {
        val day = series(
            intakeDates = setOf(1),
            nutrientTotals = mapOf(1 to mapOf(1L to 9700.0)),
            caloriesUsed = mapOf(1 to 2000.0)
        )[0]

        assertEquals(1000.0, day.bodyFatEquivalentGrams ?: Double.NaN, 0.0)
    }

    @Test
    fun missingSkippedAndCurrentFutureDaysHaveNoGraphableMetrics() {
        val series = series(
            intakeDates = setOf(1, 2, 4),
            nutrientTotals = mapOf(1 to mapOf(1L to 100.0), 2 to mapOf(1L to 200.0), 4 to mapOf(1L to 400.0)),
            skippedDates = setOf(2),
            caloriesUsed = mapOf(1 to 100.0, 2 to 100.0, 4 to 100.0)
        )

        assertNull(series[2].nutrientTotals)
        assertNull(series[2].calorieDifference)
        assertNull(series[3].nutrientTotals)
        assertNull(series[3].calorieDifference)
        assertNull(series[4].nutrientTotals)
    }

    @Test
    fun graphDataKeepsEveryCalendarDayAndStopsAverageAtYesterday() {
        val dailySeries = series(
            intakeDates = setOf(1, 3),
            nutrientTotals = mapOf(1 to mapOf(3L to 100.0), 3 to mapOf(3L to 200.0))
        )

        val graph = prepareMetricGraphData(
            LocalDate.of(2026, 9, 1),
            dailySeries,
            graphMetricForNutrient(nutrients[2])
        )

        assertEquals(30, graph.points.size)
        assertEquals(150.0, graph.average ?: Double.NaN, 0.0)
        assertEquals(2, graph.averageLineEndIndex)
    }

    @Test
    fun historicalGraphAverageLineReachesMonthEnd() {
        val month = LocalDate.of(2026, 8, 1)
        val historicalSeries = buildMonthlyDailySeries(
            monthStart = month,
            today = LocalDate.of(2026, 9, 4),
            nutrients = nutrients,
            intakeDates = setOf(month.withDayOfMonth(1)),
            nutrientTotalsByDate = mapOf(month to mapOf(3L to 100.0)),
            skippedDates = emptySet(),
            caloriesUsedByDate = emptyMap()
        )

        val graph = prepareMetricGraphData(month, historicalSeries, graphMetricForNutrient(nutrients[2]))

        assertEquals(31, graph.points.size)
        assertEquals(30, graph.averageLineEndIndex)
    }

    @Test
    fun graphDataPreservesZeroAndOmitsMissingMetricValues() {
        val dailySeries = series(
            intakeDates = setOf(1, 2, 3),
            nutrientTotals = mapOf(
                1 to mapOf(3L to 0.0),
                2 to mapOf(3L to 100.0)
            ),
            skippedDates = setOf(3)
        )

        val graph = prepareMetricGraphData(
            LocalDate.of(2026, 9, 1),
            dailySeries,
            graphMetricForNutrient(nutrients[2])
        )

        assertEquals(0.0, graph.points[0].value ?: Double.NaN, 0.0)
        assertEquals(100.0, graph.points[1].value ?: Double.NaN, 0.0)
        assertNull(graph.points[2].value)
        assertNull(graph.points[3].value)
    }

    @Test
    fun graphDataUsesDailyBodyFatValuesAndValidDayAverage() {
        val dailySeries = series(
            intakeDates = setOf(1, 2, 3),
            nutrientTotals = mapOf(
                1 to mapOf(1L to 9700.0),
                2 to mapOf(1L to 1000.0),
                3 to mapOf(1L to 0.0)
            ),
            caloriesUsed = mapOf(1 to 2000.0, 2 to 2000.0)
        )

        val graph = prepareMetricGraphData(
            LocalDate.of(2026, 9, 1),
            dailySeries,
            GraphMetricSpec(GraphMetricType.BodyFat, "Fat equivalent", "g")
        )

        assertEquals(1000.0, graph.points[0].value ?: Double.NaN, 0.0)
        assertEquals(-129.87012987012987, graph.points[1].value ?: Double.NaN, 0.000001)
        assertNull(graph.points[2].value)
        assertEquals(435.0649350649351, graph.average ?: Double.NaN, 0.000001)
        assertEquals(true, graph.points[0].value!! > 0.0)
        assertEquals(true, graph.points[1].value!! < 0.0)
    }

    @Test
    fun caloriesUsedAndDifferenceGraphValuesAreNullableIndependently() {
        val dailySeries = series(
            intakeDates = setOf(1, 2),
            nutrientTotals = mapOf(1 to mapOf(1L to 2200.0), 2 to mapOf(1L to 1800.0)),
            caloriesUsed = mapOf(1 to 2000.0)
        )

        val caloriesUsedGraph = prepareMetricGraphData(
            LocalDate.of(2026, 9, 1),
            dailySeries,
            GraphMetricSpec(GraphMetricType.CaloriesUsed, "Calories used", "kcal")
        )
        val differenceGraph = prepareMetricGraphData(
            LocalDate.of(2026, 9, 1),
            dailySeries,
            GraphMetricSpec(GraphMetricType.CalorieDifference, "Calorie difference", "kcal")
        )

        assertEquals(2000.0, caloriesUsedGraph.points[0].value ?: Double.NaN, 0.0)
        assertNull(caloriesUsedGraph.points[1].value)
        assertEquals(200.0, differenceGraph.points[0].value ?: Double.NaN, 0.0)
        assertNull(differenceGraph.points[1].value)
        assertEquals(true, differenceGraph.hasZeroReference)
    }

    private fun series(
        intakeDates: Set<Int> = emptySet(),
        nutrientTotals: Map<Int, Map<Long, Double>> = emptyMap(),
        skippedDates: Set<Int> = emptySet(),
        caloriesUsed: Map<Int, Double> = emptyMap()
    ): List<DailyMetricSummary> {
        val month = LocalDate.of(2026, 9, 1)
        return buildMonthlyDailySeries(
            monthStart = month,
            today = LocalDate.of(2026, 9, 4),
            nutrients = nutrients,
            intakeDates = intakeDates.map { month.withDayOfMonth(it) }.toSet(),
            nutrientTotalsByDate = nutrientTotals.mapKeys { month.withDayOfMonth(it.key) },
            skippedDates = skippedDates.map { month.withDayOfMonth(it) }.toSet(),
            caloriesUsedByDate = caloriesUsed.mapKeys { month.withDayOfMonth(it.key) }
        )
    }

    private fun summarize(series: List<DailyMetricSummary>): MonthlyAverageSummary =
        summarizeMonthlyDailySeries(
            monthStart = LocalDate.of(2026, 9, 1),
            dailySeries = series,
            nutrients = nutrients,
            includedCalendarDays = 3,
            elapsedCalendarDays = 3
        )
}
