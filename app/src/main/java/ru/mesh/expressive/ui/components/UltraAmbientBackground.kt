package ru.mesh.expressive.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import ru.mesh.expressive.ui.theme.LocalIsDarkTheme
import ru.mesh.expressive.ui.theme.UltraBackgroundEffect
import ru.mesh.expressive.ui.theme.UltraEdgeGlowStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

private data class AmbientParticle(
    val x: Float,
    val y: Float,
    val size: Float,
    val speed: Float,
    val phase: Float,
    val sway: Float,
    val colorSlot: Int,
)

/**
 * GPU-ускоренный слой живых анимированных фонов (9 режимов) для v1.5 Ultra Style Studio.
 * Изолирован в RenderNode (`graphicsLayer`), поддерживает настройку скорости (включая 0x — стоп-кадр)
 * и интенсивности, автоматически подстраивается под активную палитру Material 3.
 */
@Composable
fun UltraAmbientBackground(
    effect: UltraBackgroundEffect,
    intensity: Float = 0.7f,
    speed: Float = 1.0f,
    baseColor: Color,
    hasPhotoWallpaper: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (effect == UltraBackgroundEffect.NONE) return

    val isDark = LocalIsDarkTheme.current
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val tertiary = MaterialTheme.colorScheme.tertiary

    val currentSpeed by rememberUpdatedState(speed.coerceIn(0f, 2.5f))
    val alphaFactor = intensity.coerceIn(0.15f, 1.0f) * if (isDark) 1.0f else 0.72f

    var timeSec by remember(effect) { mutableFloatStateOf(0f) }

    LaunchedEffect(effect) {
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nanos ->
                if (lastNanos != 0L && currentSpeed > 0.001f) {
                    val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceAtMost(0.05f)
                    timeSec = (timeSec + dt * currentSpeed) % 3600f
                }
                lastNanos = nanos
            }
        }
    }

    val particles = remember(effect) {
        val count = when (effect) {
            UltraBackgroundEffect.STARFIELD -> 85
            UltraBackgroundEffect.MATRIX_RAIN -> 28
            UltraBackgroundEffect.SAKURA_PETALS -> 32
            UltraBackgroundEffect.FIREFLIES -> 38
            else -> 0
        }
        val rng = Random(2026 + effect.ordinal * 997)
        List(count) { idx ->
            AmbientParticle(
                x = rng.nextFloat(),
                y = rng.nextFloat(),
                size = 0.5f + rng.nextFloat() * 1.4f,
                speed = 0.35f + rng.nextFloat() * 0.95f,
                phase = rng.nextFloat() * (2f * PI.toFloat()),
                sway = 0.4f + rng.nextFloat() * 1.1f,
                colorSlot = idx % 3,
            )
        }
    }

    val wavePath = remember { Path() }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer(),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        if (!hasPhotoWallpaper) {
            drawRect(color = baseColor)
        }

        val t = timeSec
        val pColor = primary
        val sColor = secondary
        val tColor = tertiary

        when (effect) {
            UltraBackgroundEffect.NONE -> Unit

            UltraBackgroundEffect.AURORA -> {
                val bandColors = listOf(pColor, tColor, sColor)
                for (b in 0 until 3) {
                    val phase = t * (0.42f + b * 0.14f) + b * 2.1f
                    val centerX = w * (0.22f + b * 0.28f + 0.16f * sin(phase))
                    val centerY = h * (0.20f + b * 0.24f + 0.10f * cos(phase * 0.8f))
                    val radius = maxOf(w, h) * (0.58f + 0.10f * sin(phase * 1.3f))
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                bandColors[b].copy(alpha = (0.34f * alphaFactor).coerceIn(0f, 0.72f)),
                                bandColors[b].copy(alpha = (0.10f * alphaFactor).coerceIn(0f, 0.35f)),
                                Color.Transparent,
                            ),
                            center = Offset(centerX, centerY),
                            radius = radius,
                        ),
                        radius = radius,
                        center = Offset(centerX, centerY),
                    )
                }
                // Шелковистый перелив по диагонали
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            pColor.copy(alpha = (0.16f * alphaFactor).coerceIn(0f, 0.4f)),
                            Color.Transparent,
                            tColor.copy(alpha = (0.18f * alphaFactor).coerceIn(0f, 0.4f)),
                        ),
                        start = Offset(w * (0.5f + 0.5f * sin(t * 0.3f)), 0f),
                        end = Offset(w * (0.5f - 0.5f * sin(t * 0.3f)), h),
                    ),
                )
            }

            UltraBackgroundEffect.MESH_ORBS -> {
                val orbs = listOf(
                    Triple(pColor, 0.24f, 0.22f),
                    Triple(tColor, 0.78f, 0.30f),
                    Triple(sColor, 0.30f, 0.76f),
                    Triple(lerp(pColor, tColor, 0.5f), 0.76f, 0.72f),
                )
                orbs.forEachIndexed { idx, (col, bx, by) ->
                    val angle = t * (0.55f + idx * 0.11f) + idx * 1.57f
                    val cx = w * (bx + 0.14f * cos(angle))
                    val cy = h * (by + 0.12f * sin(angle * 0.85f))
                    val r = minOf(w, h) * (0.48f + 0.08f * sin(angle * 1.2f))
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                col.copy(alpha = (0.46f * alphaFactor).coerceIn(0f, 0.78f)),
                                col.copy(alpha = (0.14f * alphaFactor).coerceIn(0f, 0.38f)),
                                Color.Transparent,
                            ),
                            center = Offset(cx, cy),
                            radius = r,
                        ),
                        radius = r,
                        center = Offset(cx, cy),
                    )
                }
            }

            UltraBackgroundEffect.STARFIELD -> {
                // Туманность в глубине космоса
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            pColor.copy(alpha = (0.22f * alphaFactor).coerceIn(0f, 0.5f)),
                            Color.Transparent,
                        ),
                        center = Offset(w * 0.75f, h * 0.24f),
                        radius = w * 0.75f,
                    ),
                    radius = w * 0.75f,
                    center = Offset(w * 0.75f, h * 0.24f),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            tColor.copy(alpha = (0.18f * alphaFactor).coerceIn(0f, 0.45f)),
                            Color.Transparent,
                        ),
                        center = Offset(w * 0.22f, h * 0.78f),
                        radius = w * 0.65f,
                    ),
                    radius = w * 0.65f,
                    center = Offset(w * 0.22f, h * 0.78f),
                )
                // Мерцающие звёзды
                val starBase = if (isDark) Color.White else pColor
                for (p in particles) {
                    val twinkle = 0.35f + 0.65f * (0.5f + 0.5f * sin(t * (1.5f + p.speed * 2f) + p.phase))
                    val px = ((p.x + t * 0.004f * p.speed) % 1f) * w
                    val py = p.y * h
                    val r = (1.0f + p.size * 1.6f) * density
                    val col = when (p.colorSlot) {
                        0 -> starBase
                        1 -> lerp(starBase, pColor, 0.45f)
                        else -> lerp(starBase, tColor, 0.45f)
                    }
                    drawCircle(
                        color = col.copy(alpha = (twinkle * 0.85f * alphaFactor).coerceIn(0f, 0.95f)),
                        radius = r,
                        center = Offset(px, py),
                    )
                }
                // Периодический метеор
                val meteorCycle = (t * 0.35f) % 4.0f
                if (meteorCycle < 0.75f) {
                    val prog = meteorCycle / 0.75f
                    val startX = w * (0.15f + 0.6f * ((t * 0.1f).toInt() % 3) / 2f) + prog * w * 0.38f
                    val startY = h * 0.08f + prog * h * 0.26f
                    val tailLen = 95f * density
                    val fade = sin(prog * PI.toFloat()).coerceIn(0f, 1f)
                    drawLine(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = (fade * 0.85f * alphaFactor).coerceIn(0f, 0.95f)),
                                pColor.copy(alpha = 0f),
                            ),
                            start = Offset(startX, startY),
                            end = Offset(startX - tailLen, startY - tailLen * 0.65f),
                        ),
                        start = Offset(startX, startY),
                        end = Offset(startX - tailLen, startY - tailLen * 0.65f),
                        strokeWidth = 2.2f * density,
                        cap = StrokeCap.Round,
                    )
                }
            }

            UltraBackgroundEffect.CYBER_GRID -> {
                val horizonY = h * 0.52f
                // Горизонтное неоновое зарево
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            tColor.copy(alpha = (0.28f * alphaFactor).coerceIn(0f, 0.65f)),
                            pColor.copy(alpha = (0.34f * alphaFactor).coerceIn(0f, 0.72f)),
                            Color.Transparent,
                        ),
                        startY = horizonY - h * 0.22f,
                        endY = horizonY + h * 0.25f,
                    ),
                )
                // Солнце Synthwave над горизонтом
                val sunR = minOf(w, h) * 0.20f
                drawCircle(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            tColor.copy(alpha = (0.36f * alphaFactor).coerceIn(0f, 0.7f)),
                            pColor.copy(alpha = (0.24f * alphaFactor).coerceIn(0f, 0.55f)),
                        ),
                        startY = horizonY - sunR * 2f,
                        endY = horizonY,
                    ),
                    radius = sunR,
                    center = Offset(w * 0.5f, horizonY - sunR * 0.25f),
                )
                // Перспективные вертикальные лучи
                val lineColor = pColor.copy(alpha = (0.42f * alphaFactor).coerceIn(0f, 0.8f))
                val strokeW = 1.2f * density
                val rays = 12
                for (i in -rays / 2..rays / 2) {
                    val topX = w * 0.5f + i * (w * 0.055f)
                    val botX = w * 0.5f + i * (w * 0.22f)
                    drawLine(lineColor, Offset(topX, horizonY), Offset(botX, h), strokeWidth = strokeW)
                }
                // Бегущие горизонтальные линии перспективы
                val rows = 10
                val scroll = (t * 0.55f) % 1f
                for (r in 0 until rows) {
                    val frac = ((r + scroll) / rows.toFloat()).coerceIn(0f, 1f)
                    val eased = frac * frac
                    val y = horizonY + eased * (h - horizonY)
                    drawLine(
                        color = lerp(tColor, pColor, eased).copy(alpha = ((0.18f + 0.42f * eased) * alphaFactor).coerceIn(0f, 0.85f)),
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = (0.9f + eased * 1.1f) * density,
                    )
                }
            }

            UltraBackgroundEffect.MATRIX_RAIN -> {
                val colWidth = w / particles.size.coerceAtLeast(1)
                particles.forEachIndexed { idx, p ->
                    val x = idx * colWidth + colWidth * 0.5f
                    val headY = (((p.y + t * 0.22f * p.speed) % 1.35f) - 0.15f) * h
                    val trailLen = (90f + p.size * 110f) * density
                    drawLine(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                pColor.copy(alpha = (0.36f * alphaFactor).coerceIn(0f, 0.72f)),
                                lerp(pColor, Color.White, 0.45f).copy(alpha = (0.72f * alphaFactor).coerceIn(0f, 0.92f)),
                            ),
                            startY = headY - trailLen,
                            endY = headY,
                        ),
                        start = Offset(x, headY - trailLen),
                        end = Offset(x, headY),
                        strokeWidth = (2.0f + p.size * 1.3f) * density,
                        cap = StrokeCap.Round,
                    )
                    // Светящиеся «биты» вдоль луча
                    for (seg in 0 until 5) {
                        val dotY = headY - seg * (trailLen / 5.5f)
                        val dotAlpha = ((1f - seg / 5.5f) * 0.55f * alphaFactor).coerceIn(0f, 0.85f)
                        drawRect(
                            color = pColor.copy(alpha = dotAlpha),
                            topLeft = Offset(x - 2.2f * density, dotY - 2.2f * density),
                            size = Size(4.4f * density, 4.4f * density),
                        )
                    }
                }
            }

            UltraBackgroundEffect.SAKURA_PETALS -> {
                val petalA = lerp(Color(0xFFF9A8D4), pColor, 0.35f)
                val petalB = lerp(Color(0xFFFBCFE8), tColor, 0.25f)
                for (p in particles) {
                    val py = ((p.y + t * 0.065f * p.speed) % 1.15f - 0.07f) * h
                    val px = (((p.x + t * 0.025f * p.sway) % 1.1f) * w) + sin(t * 1.3f + p.phase) * 24f * density
                    val pw = (6.5f + p.size * 5.0f) * density
                    val ph = pw * 0.58f
                    val deg = (t * 40f * p.sway + p.phase * 57f) % 360f
                    val col = if (p.colorSlot == 0) petalA else petalB
                    rotate(degrees = deg, pivot = Offset(px, py)) {
                        drawOval(
                            color = col.copy(alpha = (0.62f * alphaFactor).coerceIn(0f, 0.88f)),
                            topLeft = Offset(px - pw / 2f, py - ph / 2f),
                            size = Size(pw, ph),
                        )
                    }
                }
            }

            UltraBackgroundEffect.FIREFLIES -> {
                for (p in particles) {
                    val pulse = 0.25f + 0.75f * (0.5f + 0.5f * sin(t * (1.2f + p.speed * 1.6f) + p.phase))
                    val px = (p.x * w + sin(t * 0.5f * p.sway + p.phase) * 42f * density).coerceIn(0f, w)
                    val py = (((p.y - t * 0.028f * p.speed) % 1f + 1f) % 1f) * h
                    val col = when (p.colorSlot) {
                        0 -> pColor
                        1 -> tColor
                        else -> lerp(pColor, Color(0xFFFDE047), 0.5f)
                    }
                    val glowR = (10f + p.size * 14f) * density
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                col.copy(alpha = (pulse * 0.55f * alphaFactor).coerceIn(0f, 0.85f)),
                                Color.Transparent,
                            ),
                            center = Offset(px, py),
                            radius = glowR,
                        ),
                        radius = glowR,
                        center = Offset(px, py),
                    )
                    drawCircle(
                        color = lerp(col, Color.White, 0.55f).copy(alpha = (pulse * 0.9f * alphaFactor).coerceIn(0f, 0.95f)),
                        radius = (1.8f + p.size * 1.1f) * density,
                        center = Offset(px, py),
                    )
                }
            }

            UltraBackgroundEffect.GEOMETRIC_WAVES -> {
                val waveColors = listOf(pColor, tColor, sColor, lerp(pColor, tColor, 0.5f))
                val steps = 32
                waveColors.forEachIndexed { idx, col ->
                    val baseY = h * (0.48f + idx * 0.13f)
                    val amp = (22f + idx * 8f) * density
                    val freq = 2.2f + idx * 0.45f
                    val phase = t * (0.7f + idx * 0.18f) + idx * 1.3f
                    wavePath.reset()
                    wavePath.moveTo(0f, h)
                    for (s in 0..steps) {
                        val x = w * (s.toFloat() / steps.toFloat())
                        val y = baseY + sin((s.toFloat() / steps.toFloat()) * freq * PI.toFloat() + phase) * amp
                        wavePath.lineTo(x, y)
                    }
                    wavePath.lineTo(w, h)
                    wavePath.close()
                    drawPath(
                        path = wavePath,
                        color = col.copy(alpha = ((0.14f + idx * 0.04f) * alphaFactor).coerceIn(0f, 0.48f)),
                    )
                }
            }
        }
    }
}

/**
 * Поверхностный неоновый ореол по краям экрана (не перехватывает касания).
 */
@Composable
fun UltraEdgeGlowOverlay(
    style: UltraEdgeGlowStyle,
    modifier: Modifier = Modifier,
) {
    if (style == UltraEdgeGlowStyle.NONE) return
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val isDark = LocalIsDarkTheme.current
    val alphaScale = if (isDark) 1.0f else 0.65f

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer(),
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        when (style) {
            UltraEdgeGlowStyle.NONE -> Unit
            UltraEdgeGlowStyle.TOP_AURA -> {
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            primary.copy(alpha = 0.28f * alphaScale),
                            tertiary.copy(alpha = 0.08f * alphaScale),
                            Color.Transparent,
                        ),
                        startY = 0f,
                        endY = h * 0.24f,
                    ),
                )
            }
            UltraEdgeGlowStyle.FULL_FRAME -> {
                val strokePx = 3.dp.toPx()
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            primary.copy(alpha = 0.72f * alphaScale),
                            tertiary.copy(alpha = 0.68f * alphaScale),
                            primary.copy(alpha = 0.72f * alphaScale),
                        ),
                    ),
                    style = Stroke(width = strokePx),
                )
            }
            UltraEdgeGlowStyle.CYBER_CORNERS -> {
                val r = minOf(w, h) * 0.55f
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(primary.copy(alpha = 0.28f * alphaScale), Color.Transparent),
                        center = Offset(0f, 0f),
                        radius = r,
                    ),
                    radius = r,
                    center = Offset(0f, 0f),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(tertiary.copy(alpha = 0.28f * alphaScale), Color.Transparent),
                        center = Offset(w, h),
                        radius = r,
                    ),
                    radius = r,
                    center = Offset(w, h),
                )
            }
        }
    }
}
