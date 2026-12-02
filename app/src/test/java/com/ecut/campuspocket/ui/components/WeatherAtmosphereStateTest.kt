package com.ecut.campuspocket.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherAtmosphereStateTest {

    @Test
    fun mapsWmoWeatherCodesToExpectedScenes() {
        assertEquals(WeatherScene.CLEAR, WeatherAtmosphereState.sceneForWmoCode(0))
        assertEquals(WeatherScene.CLEAR, WeatherAtmosphereState.sceneForWmoCode(1))
        assertEquals(WeatherScene.CLOUDY, WeatherAtmosphereState.sceneForWmoCode(2))
        assertEquals(WeatherScene.CLOUDY, WeatherAtmosphereState.sceneForWmoCode(3))
        assertEquals(WeatherScene.FOG, WeatherAtmosphereState.sceneForWmoCode(45))
        assertEquals(WeatherScene.FOG, WeatherAtmosphereState.sceneForWmoCode(48))
        assertEquals(WeatherScene.RAIN, WeatherAtmosphereState.sceneForWmoCode(61))
        assertEquals(WeatherScene.RAIN, WeatherAtmosphereState.sceneForWmoCode(80))
        assertEquals(WeatherScene.SNOW, WeatherAtmosphereState.sceneForWmoCode(73))
        assertEquals(WeatherScene.THUNDER, WeatherAtmosphereState.sceneForWmoCode(95))
        assertEquals(WeatherScene.CLOUDY, WeatherAtmosphereState.sceneForWmoCode(999))
    }

    @Test
    fun mapsRainAndSnowIntensityLevels() {
        assertEquals(PrecipitationIntensity.LIGHT, WeatherAtmosphereState.intensityForWmoCode(61))
        assertEquals(PrecipitationIntensity.LIGHT, WeatherAtmosphereState.intensityForWmoCode(80))
        assertEquals(PrecipitationIntensity.MODERATE, WeatherAtmosphereState.intensityForWmoCode(63))
        assertEquals(PrecipitationIntensity.HEAVY, WeatherAtmosphereState.intensityForWmoCode(65))
        assertEquals(PrecipitationIntensity.HEAVY, WeatherAtmosphereState.intensityForWmoCode(95))
        assertEquals(PrecipitationIntensity.LIGHT, WeatherAtmosphereState.intensityForWmoCode(71))
        assertEquals(PrecipitationIntensity.MODERATE, WeatherAtmosphereState.intensityForWmoCode(73))
        assertEquals(PrecipitationIntensity.HEAVY, WeatherAtmosphereState.intensityForWmoCode(75))
        assertEquals(PrecipitationIntensity.NONE, WeatherAtmosphereState.intensityForWmoCode(0))
    }

    @Test
    fun updatesDayAndNightFlagCorrectly() {
        WeatherAtmosphereState.update(weatherCode = 0, hour = 14)
        assertEquals(WeatherScene.CLEAR, WeatherAtmosphereState.state.value.scene)
        assertEquals(PrecipitationIntensity.NONE, WeatherAtmosphereState.state.value.intensity)
        assertFalse(WeatherAtmosphereState.state.value.isNight)

        WeatherAtmosphereState.update(weatherCode = 65, hour = 22)
        assertEquals(WeatherScene.RAIN, WeatherAtmosphereState.state.value.scene)
        assertEquals(PrecipitationIntensity.HEAVY, WeatherAtmosphereState.state.value.intensity)
        assertTrue(WeatherAtmosphereState.state.value.isNight)
    }
}
