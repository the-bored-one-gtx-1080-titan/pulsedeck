package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import com.example.data.local.SeasonalParticleMode
import com.example.ui.theme.LocalUseDarkTheme
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private data class ParticleSeed(
    val xFraction: Float,
    val yFraction: Float,
    val verticalCycles: Int,
    val driftCycles: Int,
    val radiusDp: Float,
    val driftPhase: Float,
    val driftAmplitudeDp: Float,
    val alpha: Float,
    val rotationCycles: Int
)

@Composable
fun SeasonalParticlesOverlay(
    mode: SeasonalParticleMode,
    pixelStyle: Boolean,
    modifier: Modifier = Modifier
) {
    val activeSeason = remember(mode) {
        if (mode == SeasonalParticleMode.AUTO) {
            val monthOneBased = Calendar.getInstance().get(Calendar.MONTH) + 1
            SeasonalParticleMode.resolveSeasonForMonth(monthOneBased)
        } else {
            mode
        }
    }

    if (activeSeason == SeasonalParticleMode.OFF) return

    val useDark = LocalUseDarkTheme.current
    val seeds = remember(activeSeason) {
        val rng = Random(activeSeason.ordinal * 997 + 42)
        List(26) {
            ParticleSeed(
                xFraction = rng.nextFloat(),
                yFraction = rng.nextFloat(),
                verticalCycles = 1 + rng.nextInt(3),
                driftCycles = 2 + rng.nextInt(4),
                radiusDp = 2.0f + rng.nextFloat() * 3.2f,
                driftPhase = rng.nextFloat() * (2f * PI.toFloat()),
                driftAmplitudeDp = 8f + rng.nextFloat() * 18f,
                alpha = 0.24f + rng.nextFloat() * 0.36f,
                rotationCycles = if (rng.nextBoolean()) 2 else -2
            )
        }
    }

    val transition = rememberInfiniteTransition(label = "seasonalParticles")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 28_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "particlePhase"
    )

    val particleColor = when (activeSeason) {
        SeasonalParticleMode.WINTER_SNOW -> if (useDark) Color(0xFFE6F4FF) else Color(0xFF64748B)
        SeasonalParticleMode.SPRING_PETALS -> if (useDark) Color(0xFFFFB7C5) else Color(0xFFE11D48)
        SeasonalParticleMode.SUMMER_FIREFLIES -> if (useDark) Color(0xFFFDE047) else Color(0xFFD97706)
        SeasonalParticleMode.AUTUMN_LEAVES -> if (useDark) Color(0xFFFB923C) else Color(0xFFC2410C)
        else -> Color.Transparent
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val twoPi = 2f * PI.toFloat()
        seeds.forEach { p ->
            val upward = activeSeason == SeasonalParticleMode.SUMMER_FIREFLIES
            val rawY = if (upward) {
                (p.yFraction - phase * p.verticalCycles) % 1f
            } else {
                (p.yFraction + phase * p.verticalCycles) % 1f
            }
            val normY = if (rawY < 0f) rawY + 1f else rawY
            val driftX = sin(phase * p.driftCycles * twoPi + p.driftPhase) * p.driftAmplitudeDp.dp.toPx()
            val windOffset = if (activeSeason == SeasonalParticleMode.SPRING_PETALS || activeSeason == SeasonalParticleMode.AUTUMN_LEAVES) {
                phase
            } else {
                0f
            }
            val normX = (p.xFraction + windOffset) % 1f
            val px = (normX * w + driftX).let { x ->
                when {
                    x < 0f -> x + w
                    x > w -> x - w
                    else -> x
                }
            }
            val py = normY * h

            val radiusPx = p.radiusDp.dp.toPx()
            val pulseAlpha = if (activeSeason == SeasonalParticleMode.SUMMER_FIREFLIES) {
                (p.alpha * (0.45f + 0.55f * (0.5f + 0.5f * cos(phase * 6f * twoPi + p.driftPhase)))).coerceIn(0.08f, 0.75f)
            } else {
                p.alpha
            }
            val drawColor = particleColor.copy(alpha = pulseAlpha)

            if (pixelStyle) {
                val side = radiusPx * 2.1f
                drawRect(
                    color = drawColor,
                    topLeft = Offset(px - side / 2f, py - side / 2f),
                    size = Size(side, side)
                )
            } else {
                when (activeSeason) {
                    SeasonalParticleMode.WINTER_SNOW -> {
                        drawCircle(
                            color = drawColor,
                            radius = radiusPx,
                            center = Offset(px, py)
                        )
                    }
                    SeasonalParticleMode.SUMMER_FIREFLIES -> {
                        drawCircle(
                            color = drawColor.copy(alpha = pulseAlpha * 0.28f),
                            radius = radiusPx * 2.6f,
                            center = Offset(px, py)
                        )
                        drawCircle(
                            color = drawColor,
                            radius = radiusPx * 0.9f,
                            center = Offset(px, py)
                        )
                    }
                    SeasonalParticleMode.SPRING_PETALS,
                    SeasonalParticleMode.AUTUMN_LEAVES -> {
                        val angle = phase * p.rotationCycles * 360f
                        rotate(degrees = angle, pivot = Offset(px, py)) {
                            val path = Path().apply {
                                moveTo(px, py - radiusPx * 1.4f)
                                lineTo(px + radiusPx, py)
                                lineTo(px, py + radiusPx * 1.4f)
                                lineTo(px - radiusPx, py)
                                close()
                            }
                            drawPath(path = path, color = drawColor)
                        }
                    }
                    else -> Unit
                }
            }
        }
    }
}
