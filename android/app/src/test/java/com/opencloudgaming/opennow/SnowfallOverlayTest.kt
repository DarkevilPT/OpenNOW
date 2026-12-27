package com.opencloudgaming.opennow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SnowfallOverlayTest {
    @Test
    fun `snow generator is deterministic and bounded`() {
        val first = snowflakes()
        val second = snowflakes()
        assertEquals(first, second)
        assertEquals(64, first.size)
        first.forEach { flake ->
            assertTrue(flake.x in 0f..1f)
            assertTrue(flake.startY in 0f..1f)
            assertTrue(flake.radiusDp in 0.8f..2.4f)
            assertTrue(flake.speed in 0.025f..0.075f)
            assertTrue(flake.alpha in 0.28f..0.78f)
        }
    }

    @Test
    fun `snow falls downward and stays inside the viewport`() {
        val flake = Snowflake(
            x = 0.5f,
            startY = 0.1f,
            radiusDp = 1f,
            speed = 0.05f,
            drift = 0.01f,
            swayFrequency = 0.3f,
            phase = 0f,
            alpha = 0.5f,
        )
        val start = snowflakePosition(flake, 0f, width = 1000f, height = 2000f)
        val later = snowflakePosition(flake, 2f, width = 1000f, height = 2000f)
        assertEquals(200f, start.y, 0.01f)
        assertEquals(400f, later.y, 0.01f)
        assertTrue(later.y > start.y)

        val wrapped = snowflakePosition(flake, 30f, width = 1000f, height = 2000f)
        assertTrue(wrapped.x in 0f..1000f)
        assertTrue(wrapped.y in 0f..2000f)
    }

    @Test
    fun `snow hides while streaming`() {
        assertTrue(shouldShowSnowfall(AppPage.Home))
        assertTrue(shouldShowSnowfall(AppPage.Library))
        assertTrue(shouldShowSnowfall(AppPage.Settings))
        assertFalse(shouldShowSnowfall(AppPage.Stream))
    }
}
