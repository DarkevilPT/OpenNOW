package com.opencloudgaming.opennow

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import com.opencloudgaming.opennow.ui.theme.LocalReduceMotion
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * A sparse, slow snowfall drawn over the app shell.
 *
 * The flakes are generated once from a fixed seed so the pattern is stable across recompositions.
 * The animation drives a single normalized clock and the Canvas redraws at most 30 times a second,
 * which keeps the effect far cheaper than a screen-sized shader while remaining smooth to the eye.
 * Respects the app's reduce-motion and lightweight-UI switches by drawing nothing.
 */
@Composable
internal fun SnowfallOverlay(modifier: Modifier = Modifier) {
    val reduceMotion = LocalReduceMotion.current
    val lightweight = LocalLightweightUi.current
    val flakes = remember { snowflakes() }
    var elapsedSeconds by remember { mutableFloatStateOf(0f) }
    val animate = !reduceMotion && !lightweight

    if (animate) {
        LaunchedEffect(Unit) {
            var startNanos = -1L
            var lastUpdateNanos = -1L
            while (true) {
                withFrameNanos { frameNanos ->
                    if (startNanos < 0L) {
                        startNanos = frameNanos
                        lastUpdateNanos = frameNanos
                    }
                    val sinceUpdate = frameNanos - lastUpdateNanos
                    if (sinceUpdate >= SNOW_FRAME_INTERVAL_NANOS) {
                        lastUpdateNanos = frameNanos
                        elapsedSeconds = (frameNanos - startNanos) / 1_000_000_000f
                    }
                }
            }
        }
    }

    if (!animate) return

    Canvas(modifier.fillMaxSize()) {
        val pixelDensity = density
        flakes.forEach { flake ->
            val position = snowflakePosition(flake, elapsedSeconds, size.width, size.height)
            drawCircle(
                color = SNOW_COLOR.copy(alpha = flake.alpha),
                radius = flake.radiusDp * pixelDensity,
                center = position,
            )
        }
    }
}

internal fun shouldShowSnowfall(page: AppPage): Boolean = page != AppPage.Stream

internal data class Snowflake(
    val x: Float,
    val startY: Float,
    val radiusDp: Float,
    val speed: Float,
    val drift: Float,
    val swayFrequency: Float,
    val phase: Float,
    val alpha: Float,
)

internal fun snowflakes(
    count: Int = SNOWFLAKE_COUNT,
    seed: Long = SNOWFLAKE_SEED,
): List<Snowflake> {
    val random = Random(seed)
    return List(count) {
        Snowflake(
            x = random.nextFloat(),
            startY = random.nextFloat(),
            radiusDp = SNOW_MIN_RADIUS_DP + random.nextFloat() * (SNOW_MAX_RADIUS_DP - SNOW_MIN_RADIUS_DP),
            speed = SNOW_MIN_SPEED + random.nextFloat() * (SNOW_MAX_SPEED - SNOW_MIN_SPEED),
            drift = SNOW_MIN_DRIFT + random.nextFloat() * (SNOW_MAX_DRIFT - SNOW_MIN_DRIFT),
            swayFrequency = 0.18f + random.nextFloat() * 0.34f,
            phase = random.nextFloat(),
            alpha = SNOW_MIN_ALPHA + random.nextFloat() * (SNOW_MAX_ALPHA - SNOW_MIN_ALPHA),
        )
    }
}

/** Position of [flake] in pixels at [timeSeconds], wrapping both axes into the viewport. */
internal fun snowflakePosition(
    flake: Snowflake,
    timeSeconds: Float,
    width: Float,
    height: Float,
): Offset {
    val fall = wrapUnit(flake.startY + timeSeconds * flake.speed)
    val sway = sin((timeSeconds * flake.swayFrequency + flake.phase) * 2f * PI.toFloat()) * flake.drift
    val across = wrapUnit(flake.x + sway)
    return Offset(across * width, fall * height)
}

private fun wrapUnit(value: Float): Float {
    val wrapped = value % 1f
    return if (wrapped < 0f) wrapped + 1f else wrapped
}

private const val SNOWFLAKE_COUNT = 64
private const val SNOWFLAKE_SEED = 20261227L
private const val SNOW_MIN_RADIUS_DP = 0.8f
private const val SNOW_MAX_RADIUS_DP = 2.4f
private const val SNOW_MIN_SPEED = 0.025f
private const val SNOW_MAX_SPEED = 0.075f
private const val SNOW_MIN_DRIFT = 0.008f
private const val SNOW_MAX_DRIFT = 0.035f
private const val SNOW_MIN_ALPHA = 0.28f
private const val SNOW_MAX_ALPHA = 0.78f
private const val SNOW_FRAME_INTERVAL_NANOS = 1_000_000_000L / 30L
private val SNOW_COLOR = Color(0xFFF3F8FF)
