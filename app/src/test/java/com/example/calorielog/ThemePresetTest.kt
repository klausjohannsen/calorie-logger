package com.example.calorielog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.graphics.toArgb
import org.junit.Test

class ThemePresetTest {
    @Test
    fun onlyTwoLightAppearanceOptionsExistInOrder() {
        assertEquals(
            listOf(ThemePreset.Turquoise, ThemePreset.Blue),
            ThemePreset.values().toList()
        )
    }

    @Test
    fun storedThemeValuesResolveSafely() {
        listOf("Forest", "Forest4", "Forest3", "ForestDark").forEach {
            assertEquals(ThemePreset.Turquoise, themePresetFromStoredName(it))
        }
        listOf(
            "CoolBlueGray", "CoolBlueGray4", "CoolBlueGray3", "CoolBlueGrayDark",
            "MintLight", "Yazio", "YazioLight", "Yazio Light", "Sage"
        ).forEach { assertEquals(ThemePreset.Blue, themePresetFromStoredName(it)) }
        assertEquals(ThemePreset.Turquoise, themePresetFromStoredName("unknown-theme"))
        assertEquals(ThemePreset.Turquoise, themePresetFromStoredName(null))
        assertEquals(ThemePreset.Blue, themePresetFromStoredName(" bLuE "))
    }

    @Test
    fun allThemeSelectionsRoundTripThroughStoredNames() {
        ThemePreset.values().forEach { preset ->
            val storedName = themePresetStoredName(preset)

            assertEquals(preset, themePresetFromStoredName(storedName))
            assertEquals(preset.name, canonicalThemePresetStoredName(storedName))
            assertTrue(ThemePreset.values().map { it.name }.contains(storedName))
        }
    }

    @Test
    fun legacyNamesCanonicalizeWhenLoadedAndSaved() {
        assertEquals("Turquoise", canonicalThemePresetStoredName("Forest4"))
        assertEquals("Blue", canonicalThemePresetStoredName("CoolBlueGray4"))
    }

    @Test
    fun mainScreenUsesExpectedTwentyFivePercentBlendForBothThemes() {
        val turquoise = calorieLogPaletteForTheme(ThemePreset.Turquoise)
        assertEquals(0xFF9EB4B8.toInt(), turquoise.mainTitleBackground.toArgb())
        assertEquals(0xFFB0C6CA.toInt(), turquoise.mainPrimaryBackground.toArgb())
        assertEquals(0xFFC0D6DA.toInt(), turquoise.mainSecondaryBackground.toArgb())

        val blue = calorieLogPaletteForTheme(ThemePreset.Blue)
        assertEquals(0xFF9DB4D7.toInt(), blue.mainTitleBackground.toArgb())
        assertEquals(0xFFBACAE3.toInt(), blue.mainPrimaryBackground.toArgb())
        assertEquals(0xFFDDE5F1.toInt(), blue.mainSecondaryBackground.toArgb())
        assertEquals(0xFFDDE5F1.toInt(), blue.listItemBackground.toArgb())
        assertTrue(luminance(blue.mainTitleBackground.toArgb()) < luminance(blue.mainPrimaryBackground.toArgb()))
        assertTrue(luminance(blue.mainPrimaryBackground.toArgb()) < luminance(blue.mainSecondaryBackground.toArgb()))
    }

    @Test
    fun nutritionalPanelUsesTheSameNeutralGrayForBothThemes() {
        val expected = 0xFFF3F4F5.toInt()
        assertEquals(expected, calorieLogPaletteForTheme(ThemePreset.Turquoise).nutritionalPanelBackground.toArgb())
        assertEquals(expected, calorieLogPaletteForTheme(ThemePreset.Blue).nutritionalPanelBackground.toArgb())
    }

    @Test
    fun editDeleteAndDatabaseColorsComeFromSelectedTheme() {
        ThemePreset.values().forEach { preset ->
            val palette = calorieLogPaletteForTheme(preset)
            assertEquals(palette.colorScheme.primary, palette.editButtonColor)
            assertEquals(palette.colorScheme.secondaryContainer, palette.listItemBackground)
            assertNotEquals(palette.editButtonColor, palette.deleteButtonColor)
            assertTrue(contrast(palette.deleteButtonColor.toArgb(), palette.colorScheme.surface.toArgb()) >= 4.5)
            val expectedDelete = when (preset) {
                ThemePreset.Turquoise -> 0xFF3B7883.toInt()
                ThemePreset.Blue -> 0xFF3C5986.toInt()
            }
            assertEquals(expectedDelete, palette.deleteButtonColor.toArgb())
        }
    }

    @Test
    fun themeTextContrastIsReadable() {
        ThemePreset.values().forEach { preset ->
            val palette = calorieLogPaletteForTheme(preset)
            assertTrue(contrast(palette.colorScheme.onSurface.toArgb(), palette.mainTitleBackground.toArgb()) >= 4.5)
            assertTrue(contrast(palette.colorScheme.onSurface.toArgb(), palette.mainPrimaryBackground.toArgb()) >= 4.5)
            assertTrue(contrast(palette.colorScheme.onSurface.toArgb(), palette.mainSecondaryBackground.toArgb()) >= 4.5)
            assertTrue(contrast(palette.colorScheme.onPrimary.toArgb(), palette.colorScheme.primary.toArgb()) >= 4.5)
            assertTrue(luminance(palette.colorScheme.background.toArgb()) > 0.8)
        }
    }

    private fun luminance(argb: Int): Double {
        fun channel(shift: Int): Double {
            val value = ((argb ushr shift) and 0xFF) / 255.0
            return if (value <= 0.04045) value / 12.92 else Math.pow((value + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    private fun contrast(first: Int, second: Int): Double {
        val a = luminance(first)
        val b = luminance(second)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }

    @Test
    fun databaseVersionRemainsUnchanged() {
        assertEquals(106, FOOD_DATABASE_VERSION)
    }
}
