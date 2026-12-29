package com.example.calorielog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemePresetTest {
    @Test
    fun fourAppearanceOptionsExistInOrder() {
        assertEquals(
            listOf(
                ThemePreset.Forest,
                ThemePreset.Forest4,
                ThemePreset.CoolBlueGray,
                ThemePreset.CoolBlueGray4
            ),
            ThemePreset.values().toList()
        )
    }

    @Test
    fun storedThemeValuesResolveSafely() {
        assertEquals(ThemePreset.Forest, themePresetFromStoredName(ThemePreset.Forest.name))
        assertEquals(ThemePreset.Forest4, themePresetFromStoredName(ThemePreset.Forest4.name))
        assertEquals(ThemePreset.CoolBlueGray, themePresetFromStoredName(ThemePreset.CoolBlueGray.name))
        assertEquals(ThemePreset.CoolBlueGray4, themePresetFromStoredName(ThemePreset.CoolBlueGray4.name))
        assertEquals(ThemePreset.Forest4, themePresetFromStoredName("Forest3"))
        assertEquals(ThemePreset.Forest4, themePresetFromStoredName("ForestDark"))
        assertEquals(ThemePreset.CoolBlueGray4, themePresetFromStoredName("CoolBlueGray3"))
        assertEquals(ThemePreset.CoolBlueGray4, themePresetFromStoredName("CoolBlueGrayDark"))
        assertEquals(ThemePreset.CoolBlueGray, themePresetFromStoredName("MintLight"))
        assertEquals(ThemePreset.CoolBlueGray, themePresetFromStoredName("Yazio"))
        assertEquals(ThemePreset.CoolBlueGray, themePresetFromStoredName("YazioLight"))
        assertEquals(ThemePreset.CoolBlueGray, themePresetFromStoredName("Yazio Light"))
        assertEquals(ThemePreset.CoolBlueGray, themePresetFromStoredName("Sage"))
        assertEquals(ThemePreset.Forest, themePresetFromStoredName("CalmLavender"))
        assertEquals(ThemePreset.Forest, themePresetFromStoredName("SlateBlue"))
        assertEquals(ThemePreset.Forest, themePresetFromStoredName("WarmNeutral"))
        assertEquals(ThemePreset.Forest, themePresetFromStoredName("unknown-theme"))
        assertEquals(ThemePreset.Forest, themePresetFromStoredName(null))
    }

    @Test
    fun coolBlueGraySelectionRoundTripsThroughStoredName() {
        val storedName = ThemePreset.CoolBlueGray.name

        assertEquals(ThemePreset.CoolBlueGray, themePresetFromStoredName(storedName))
        assertTrue(ThemePreset.values().map { it.name }.contains(storedName))
    }

    @Test
    fun allThemeSelectionsRoundTripThroughStoredNames() {
        ThemePreset.values().forEach { preset ->
            val storedName = preset.name

            assertEquals(preset, themePresetFromStoredName(storedName))
            assertTrue(ThemePreset.values().map { it.name }.contains(storedName))
        }
    }

    @Test
    fun databaseVersionRemainsUnchanged() {
        assertEquals(106, FOOD_DATABASE_VERSION)
    }
}
