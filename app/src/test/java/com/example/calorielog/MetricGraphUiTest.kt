package com.example.calorielog

import java.time.LocalDate
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetricGraphUiTest {
    @Test
    fun graphMetricIdentityRoundTrips() {
        val metric = GraphMetricSpec(GraphMetricType.Nutrient, "Protein", "g", 3L)

        assertEquals(metric, graphMetricFromState(graphMetricState(metric)))
        assertEquals(Screen.MetricGraph, screenFromState(screenStateValue(Screen.MetricGraph)))
        assertEquals(SummaryMode.Monthly, summaryModeFromState(summaryModeStateValue(SummaryMode.Monthly)))
    }

    @Test
    fun invalidSavedGraphMetricStateDoesNotRestore() {
        assertNull(graphMetricFromState(emptyList()))
        assertNull(screenFromState("not-a-screen"))
    }

    @Test
    fun dayCellsCoverPlotWidthAndShareBoundaries() {
        val first = dayCellBounds(310f, 31, 0)
        val middle = dayCellBounds(310f, 31, 14)
        val last = dayCellBounds(310f, 31, 30)

        assertEquals(0f, first.first, 0f)
        assertEquals(310f, last.second, 0f)
        assertEquals(first.second, dayCellBounds(310f, 31, 1).first, 0f)
        assertEquals(middle.second, dayCellBounds(310f, 31, 15).first, 0f)
    }

    @Test
    fun graphDataKeepsEveryCalendarDayAndLeavesMissingCellsEmpty() {
        val monthStart = LocalDate.of(2026, 10, 1)
        val series = (0 until monthStart.lengthOfMonth()).map { offset ->
            val date = monthStart.plusDays(offset.toLong())
            DailyMetricSummary(
                date = date,
                hasIntakeEntries = offset == 0 || offset == 2,
                isSkipped = offset == 1,
                isCompleted = offset < 10,
                nutrientTotals = if (offset == 0 || offset == 2) mapOf(3L to if (offset == 2) 0.0 else 10.0) else null,
                caloriesUsed = null,
                calorieDifference = null,
                bodyFatEquivalentGrams = null
            )
        }

        val graph = prepareMetricGraphData(
            monthStart,
            series,
            GraphMetricSpec(GraphMetricType.Nutrient, "Protein", "g", 3L)
        )

        assertEquals(31, graph.points.size)
        assertEquals(10.0, graph.points[0].value ?: Double.NaN, 0.0)
        assertEquals(0.0, graph.points[2].value ?: Double.NaN, 0.0)
        assertNull(graph.points[1].value)
        assertNull(graph.points[10].value)
        assertEquals(9, graph.averageLineEndIndex)
        assertEquals(5.0, graph.average ?: Double.NaN, 0.0)
    }

    @Test
    fun bodyFatGraphUsesDailyValuesAndPreservesSigns() {
        val monthStart = LocalDate.of(2026, 10, 1)
        val series = listOf(
            DailyMetricSummary(monthStart, true, false, true, mapOf(1L to 0.0), null, 770.0, 100.0),
            DailyMetricSummary(monthStart.plusDays(1), true, false, true, mapOf(1L to 0.0), null, -770.0, -100.0)
        )

        val graph = prepareMetricGraphData(
            monthStart,
            series,
            GraphMetricSpec(GraphMetricType.BodyFat, "Fat equivalent", "g")
        )

        assertEquals(100.0, graph.points[0].value ?: Double.NaN, 0.0)
        assertEquals(-100.0, graph.points[1].value ?: Double.NaN, 0.0)
        assertEquals(0.0, graph.average ?: Double.NaN, 0.0)
        assertEquals(true, graph.hasZeroReference)
    }

    @Test
    fun niceScaleRoundsMixedRangeOutwardWithEvenTicks() {
        val scale = niceYAxisScale(listOf(-148.9, 422.2, 155.0), includeZero = false)

        assertEquals(-200.0, scale.min, 0.0)
        assertEquals(500.0, scale.max, 0.0)
        assertEquals(100.0, scale.step, 0.0)
        assertEquals(listOf(-200.0, -100.0, 0.0, 100.0, 200.0, 300.0, 400.0, 500.0), scale.ticks)
    }

    @Test
    fun niceScaleHandlesPositiveNegativeSmallAndLargeRanges() {
        assertEquals(0.0, niceYAxisScale(listOf(12.3, 87.1), false).min, 0.0)
        assertEquals(100.0, niceYAxisScale(listOf(12.3, 87.1), false).max, 0.0)
        assertEquals(-100.0, niceYAxisScale(listOf(-87.1, -12.3), false).min, 0.0)
        assertEquals(0.0, niceYAxisScale(listOf(-87.1, -12.3), false).max, 0.0)
        assertEquals(0.2, niceYAxisScale(listOf(0.12, 0.88), false).step, 0.0)
        assertEquals(2000.0, niceYAxisScale(listOf(1200.0, 9800.0), false).step, 0.0)
    }

    @Test
    fun constantValuesGetARealNiceRangeAndZeroCanBeRequired() {
        val constant = niceYAxisScale(listOf(42.0), includeZero = false)
        val withZero = niceYAxisScale(listOf(10.0, 20.0), includeZero = true)

        assertTrue(constant.max > constant.min)
        assertTrue(constant.ticks.size >= 2)
        assertTrue(withZero.ticks.contains(0.0))
        assertEquals(0.0, withZero.min, 0.0)
        assertEquals(20.0, withZero.max, 0.0)
    }

    @Test
    fun niceScaleContainsAllValuesAndUsesOnlyOneTwoFiveFamily() {
        val values = listOf(-148.9, 422.2, 155.0)
        val scale = niceYAxisScale(values, includeZero = true)
        val normalized = scale.step / 10.0.pow(floor(log10(scale.step)))

        assertTrue(values.all { it in scale.min..scale.max })
        assertTrue(normalized == 1.0 || normalized == 2.0 || normalized == 5.0 || normalized == 10.0)
        assertEquals(100.0, scale.ticks[1] - scale.ticks[0], 0.0)
    }

    @Test
    fun yAxisTickFormattingAvoidsUnnecessaryPrecision() {
        assertEquals("400", formatYAxisTick(400.0, 100.0))
        assertEquals("0.2", formatYAxisTick(0.2, 0.2))
        assertEquals("2.5", formatYAxisTick(2.5, 2.5))
        assertEquals("0", formatYAxisTick(0.0, 0.2))
    }

    @Test
    fun bodyFatBarsUseMonthlyAverageBaselineAndKeepZeroReference() {
        val month = LocalDate.of(2026, 10, 1)
        val graph = prepareMetricGraphData(
            month,
            listOf(
                dailyMetric(month, bodyFat = 40.0),
                dailyMetric(month.plusDays(1), bodyFat = -25.0)
            ),
            GraphMetricSpec(GraphMetricType.BodyFat, "Fat equivalent", "g")
        )

        assertEquals(7.5, graph.barBaseline ?: Double.NaN, 0.0)
        assertEquals(40.0, graph.points[0].value ?: Double.NaN, 0.0)
        assertEquals(-25.0, graph.points[1].value ?: Double.NaN, 0.0)
        assertEquals(7.5, graph.average ?: Double.NaN, 0.0)
        assertEquals(0.0, graph.referenceLine?.value ?: Double.NaN, 0.0)
    }

    @Test
    fun omegaThreeBarsUseOnePointFiveBaselineAndKeepIndependentAverage() {
        val month = LocalDate.of(2026, 10, 1)
        val graph = prepareMetricGraphData(
            month,
            listOf(
                dailyMetric(month, nutrients = mapOf(OMEGA_3_NUTRIENT_ID to 2.0)),
                dailyMetric(month.plusDays(1), nutrients = mapOf(OMEGA_3_NUTRIENT_ID to 1.0))
            ),
            GraphMetricSpec(GraphMetricType.Nutrient, "Omega-3", "g", OMEGA_3_NUTRIENT_ID)
        )

        assertEquals(OMEGA_3_DAILY_REFERENCE_GRAMS, graph.barBaseline ?: Double.NaN, 0.0)
        assertTrue((graph.points[0].value ?: 0.0) > graph.barBaseline!!)
        assertTrue((graph.points[1].value ?: 0.0) < graph.barBaseline!!)
        assertEquals(1.5, graph.average ?: Double.NaN, 0.0)
        assertEquals(OMEGA_3_DAILY_REFERENCE_GRAMS, graph.referenceLine?.value ?: Double.NaN, 0.0)
    }

    @Test
    fun ordinaryAndCalorieDifferenceGraphsKeepAverageBaselineBehavior() {
        val month = LocalDate.of(2026, 10, 1)
        val nutrientGraph = prepareMetricGraphData(
            month,
            listOf(dailyMetric(month, nutrients = mapOf(3L to 100.0)), dailyMetric(month.plusDays(1), nutrients = mapOf(3L to 80.0))),
            GraphMetricSpec(GraphMetricType.Nutrient, "Protein", "g", 3L)
        )
        val differenceGraph = prepareMetricGraphData(
            month,
            listOf(dailyMetric(month, calorieDifference = 200.0), dailyMetric(month.plusDays(1), calorieDifference = -100.0)),
            GraphMetricSpec(GraphMetricType.CalorieDifference, "Calorie difference", "kcal")
        )

        assertEquals(90.0, nutrientGraph.barBaseline ?: Double.NaN, 0.0)
        assertEquals(50.0, differenceGraph.barBaseline ?: Double.NaN, 0.0)
        assertEquals(0.0, differenceGraph.referenceLine?.value ?: Double.NaN, 0.0)
    }

    @Test
    fun dailyDifferenceSlightlyAboveAveragePlotsAboveAverageLine() {
        val average = -281.0
        val dailyValue = -266.1
        val graph = prepareMetricGraphData(
            LocalDate.of(2026, 10, 1),
            listOf(
                dailyMetric(LocalDate.of(2026, 10, 30), calorieDifference = -295.9),
                dailyMetric(LocalDate.of(2026, 10, 31), calorieDifference = dailyValue)
            ),
            GraphMetricSpec(GraphMetricType.CalorieDifference, "Calorie difference", "kcal")
        )

        assertEquals(LocalDate.of(2026, 10, 31), graph.points.last().date)
        assertEquals(average, graph.average ?: Double.NaN, 0.0)
        assertTrue(graphYFraction(dailyValue, graph.yMin, graph.yMax) < graphYFraction(graph.average!!, graph.yMin, graph.yMax))
    }

    @Test
    fun responsiveTickTargetUsesMoreTicksForTallPlotsAndStaysBounded() {
        val landscape = responsiveYAxisTickCount(700f, 250f, 31, minimumGridSpacing = 48f)
        val portrait = responsiveYAxisTickCount(310f, 500f, 31, minimumGridSpacing = 48f)

        assertTrue(portrait > landscape)
        assertTrue(landscape in 6..16)
        assertTrue(portrait in 6..16)
    }

    @Test
    fun specialReferencesAreIncludedInTheirVisibleScales() {
        val bodyScale = niceYAxisScale(listOf(-25.0, 40.0, 7.5, 0.0), includeZero = false)
        val omegaScale = niceYAxisScale(listOf(1.0, 2.0, 1.5), includeZero = false)

        assertTrue(bodyScale.min <= 0.0 && bodyScale.max >= 0.0)
        assertTrue(omegaScale.min <= 1.5 && omegaScale.max >= 1.5)
    }

    private fun dailyMetric(
        date: LocalDate,
        nutrients: Map<Long, Double> = emptyMap(),
        calorieDifference: Double? = null,
        bodyFat: Double? = null
    ): DailyMetricSummary = DailyMetricSummary(
        date = date,
        hasIntakeEntries = true,
        isSkipped = false,
        isCompleted = true,
        nutrientTotals = nutrients,
        caloriesUsed = null,
        calorieDifference = calorieDifference,
        bodyFatEquivalentGrams = bodyFat
    )
}
