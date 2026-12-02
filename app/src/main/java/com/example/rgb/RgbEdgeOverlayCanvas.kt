package com.example.rgb

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.core.settings.RgbAnimationStyle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val CyanGlow = Color(0xFF00F0FF)
private val ElectricBlueGlow = Color(0xFF2979FF)
private val PurpleGlow = Color(0xFF9D4EDD)
private val MagentaGlow = Color(0xFFFF2E93)
private val SubtlePinkGlow = Color(0xFFFF70A6)
private val ErrorRedGlow = Color(0xFFFF4D6D)

/**
 * Lightweight, ultra-thin four-sided RGB screen perimeter animation.
 * Never obscures UI content or intercepts touch events.
 */
@Composable
fun RgbEdgeOverlayCanvas(
    rgbState: RgbEdgeUiState,
    modifier: Modifier = Modifier
) {
    val shouldShow = rgbState.enabled && (
        rgbState.state != RgbAssistantState.IDLE && rgbState.state != RgbAssistantState.STOPPED ||
            (rgbState.state == RgbAssistantState.IDLE && rgbState.ambientIdle)
        )

    val targetAlpha = when {
        !shouldShow -> 0f
        rgbState.state == RgbAssistantState.IDLE -> rgbState.opacity * 0.28f
        rgbState.state == RgbAssistantState.WAKE_DETECTED -> rgbState.opacity
        rgbState.state == RgbAssistantState.SPEAKING -> (rgbState.opacity * (0.72f + 0.28f * rgbState.voicePulse)).coerceIn(0f, 1f)
        else -> rgbState.opacity
    }

    val animatedAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(durationMillis = 280),
        label = "rgb_alpha"
    )

    if (animatedAlpha <= 0.01f) return

    val durationMs = (3600f / rgbState.speed.coerceIn(0.4f, 2.0f)).toInt().coerceIn(1200, 8000)
    val transition = rememberInfiniteTransition(label = "rgb_perimeter")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = durationMs, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rgb_phase"
    )
    val breathe by transition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200),
            repeatMode = RepeatMode.Reverse
        ),
        label = "rgb_breathe"
    )

    val palette = when (rgbState.state) {
        RgbAssistantState.LISTENING -> listOf(CyanGlow, ElectricBlueGlow, CyanGlow, SubtlePinkGlow, CyanGlow)
        RgbAssistantState.THINKING -> listOf(PurpleGlow, ElectricBlueGlow, MagentaGlow, PurpleGlow, CyanGlow, PurpleGlow)
        RgbAssistantState.ERROR -> listOf(ErrorRedGlow, MagentaGlow, ErrorRedGlow, Color(0xFFFF8FA3), ErrorRedGlow)
        else -> listOf(CyanGlow, ElectricBlueGlow, PurpleGlow, MagentaGlow, SubtlePinkGlow, CyanGlow)
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val borderPx = rgbState.thicknessDp.dp.toPx() * (if (rgbState.state == RgbAssistantState.SPEAKING) breathe else 1f)
        val glowPx = borderPx * 3.8f
        val cornerPx = 34.dp.toPx()

        // Smooth rotating sweep gradient centered on the screen
        val angleRad = phase * 2f * PI.toFloat()
        val offsetX = cos(angleRad) * (w * 0.22f)
        val offsetY = sin(angleRad) * (h * 0.22f)
        val center = Offset(w / 2f + offsetX, h / 2f + offsetY)

        val sweepBrush = Brush.sweepGradient(
            colors = palette.map { it.copy(alpha = animatedAlpha) },
            center = center
        )

        val outerGlowBrush = Brush.sweepGradient(
            colors = palette.map { it.copy(alpha = animatedAlpha * 0.28f) },
            center = center
        )

        val inset = borderPx / 2f
        val rectSize = Size(w - borderPx, h - borderPx)
        val corner = CornerRadius(cornerPx, cornerPx)

        // 1. Soft atmospheric outer glow
        drawRoundRect(
            brush = outerGlowBrush,
            topLeft = Offset(inset, inset),
            size = rectSize,
            cornerRadius = corner,
            style = Stroke(width = glowPx)
        )

        // 2. Crisp ultra-thin perimeter RGB line
        drawRoundRect(
            brush = sweepBrush,
            topLeft = Offset(inset, inset),
            size = rectSize,
            cornerRadius = corner,
            style = Stroke(width = borderPx)
        )

        // 3. Moving light particles along perimeter for Aurora / Cyber Pulse styles
        if (rgbState.style != RgbAnimationStyle.MINIMAL_GLOW && rgbState.state != RgbAssistantState.IDLE) {
            val particleCount = if (rgbState.style == RgbAnimationStyle.CYBER_PULSE) 4 else 2
            for (i in 0 until particleCount) {
                val p = (phase + i.toFloat() / particleCount) % 1f
                val pos = perimeterPoint(p, w - borderPx, h - borderPx, inset)
                val pColor = palette[i % palette.size].copy(alpha = animatedAlpha * 0.9f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color.White.copy(alpha = animatedAlpha * 0.85f), pColor, Color.Transparent),
                        center = pos,
                        radius = borderPx * 5.5f
                    ),
                    radius = borderPx * 5.5f,
                    center = pos,
                    blendMode = BlendMode.Plus
                )
            }
        }
    }
}

private fun perimeterPoint(t: Float, w: Float, h: Float, inset: Float): Offset {
    val perimeter = 2f * (w + h)
    var d = (t % 1f) * perimeter
    return when {
        d < w -> Offset(inset + d, inset)
        d < w + h -> {
            d -= w
            Offset(inset + w, inset + d)
        }
        d < 2f * w + h -> {
            d -= (w + h)
            Offset(inset + w - d, inset + h)
        }
        else -> {
            d -= (2f * w + h)
            Offset(inset, inset + h - d)
        }
    }
}
