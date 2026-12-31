/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.visualizer

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

private data class RibbonTones(
  val bass: Color,
  val mid: Color,
  val treble: Color,
)

private fun ribbonTones(palette: VisualizerPalette): RibbonTones =
  RibbonTones(
    bass = Color(palette.secondary),
    mid = Color(palette.tertiary),
    treble = Color(palette.primary),
  )

/** Loud audio can accelerate the ribbon motion by at most thirty percent. */
internal fun ribbonSpeedMultiplier(loudness: Float): Float =
  1f + loudness.coerceIn(0f, 1f) * 0.30f

/** Keeps the default lift, then adds explicit system-volume and per-band audio response. */
internal fun ribbonLiftScale(
  outputVolume: Float,
  loudness: Float,
  bandLevel: Float,
): Float {
  val audioLevel =
    (loudness.coerceIn(0f, 1f) * 0.52f + bandLevel.coerceIn(0f, 1f) * 0.48f)
      .coerceIn(0f, 1f)
  return (
    1f + outputVolume.coerceIn(0f, 1f) * (0.08f + audioLevel * 0.47f)
  ).coerceIn(1f, 1.55f)
}

private fun shiftHueColor(color: Color, hueDelta: Float, satBoost: Float, valBoost: Float): Color {
  val argb = android.graphics.Color.argb(
    255,
    (color.red * 255f).toInt().coerceIn(0, 255),
    (color.green * 255f).toInt().coerceIn(0, 255),
    (color.blue * 255f).toInt().coerceIn(0, 255),
  )
  val hsv = FloatArray(3)
  android.graphics.Color.colorToHSV(argb, hsv)
  hsv[0] = (hsv[0] + hueDelta + 360f) % 360f
  hsv[1] = (hsv[1].coerceAtLeast(0.42f) * satBoost).coerceIn(0.48f, 0.94f)
  hsv[2] = (hsv[2].coerceAtLeast(0.55f) * valBoost).coerceIn(0.58f, 0.98f)
  return Color(android.graphics.Color.HSVToColor(hsv))
}

/**
 * One UI 6 media-notification style glass ribbon wave: pure ambient frosted glass shader and
 * texture floating above the elapsed track without audio reactivity, collapsing flat when paused.
 */
@Composable
internal fun WaveVisualizerOverlay(
  palette: VisualizerPalette,
  isSheetOpen: Boolean,
  @Suppress("UNUSED_PARAMETER") volumeScale: Float,
  @Suppress("UNUSED_PARAMETER") features: AudioFeatures,
  isPlaying: Boolean,
  progressProvider: () -> Float,
  trackHeight: Dp,
  modifier: Modifier = Modifier,
  glassEnabled: Boolean = false,
  compact: Boolean = false,
  @Suppress("UNUSED_PARAMETER") requestPermission: Boolean = true,
) {
  var frameNanos by remember { mutableLongStateOf(0L) }
  var lowPhase by remember { mutableFloatStateOf(0f) }
  var midPhase by remember { mutableFloatStateOf(1.8f) }
  var highPhase by remember { mutableFloatStateOf(3.6f) }

  LaunchedEffect(isPlaying, isSheetOpen) {
    if (!isPlaying || isSheetOpen) return@LaunchedEffect
    var previous = 0L
    while (true) {
      withFrameNanos { now ->
        val dt = if (previous == 0L) 0f else ((now - previous) / 1_000_000_000f).coerceIn(0f, 0.05f)
        previous = now
        lowPhase += dt * 1.15f
        midPhase += dt * 2.0f
        highPhase += dt * 3.4f
        frameNanos = now
      }
    }
  }

  val amplitudeFraction by animateFloatAsState(
    targetValue = if (isPlaying) 1f else 0f,
    animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessLow),
    label = "wave_amplitude",
  )

  val lowRibbonPath = remember { Path() }
  val midRibbonPath = remember { Path() }
  val highRibbonPath = remember { Path() }
  val crestStrokePath = remember { Path() }
  val tones = remember(palette) { ribbonTones(palette) }

  Canvas(modifier = modifier) {
    @Suppress("UNUSED_EXPRESSION")
    frameNanos

    val width = size.width
    val centerY = size.height / 2f
    if (width <= 0f) return@Canvas

    val trackHalf = trackHeight.toPx() / 2f
    val trackTop = centerY - trackHalf
    val progress = progressProvider().coerceIn(0f, 1f)
    val waveEnd = (width * progress).coerceIn(0f, width)
    val twoPi = (2.0 * PI).toFloat()

    fun smoothstep(value: Float): Float {
      val clamped = value.coerceIn(0f, 1f)
      return clamped * clamped * (3f - 2f * clamped)
    }

    fun drawRibbon(
      path: Path,
      color: Color,
      wavelength: Float,
      baseLift: Float,
      phase: Float,
    ) {
      val availableLift = (trackTop - 1.dp.toPx()).coerceAtLeast(0f)
      val lift = min(baseLift * amplitudeFraction, availableLift)
      val joinInset = trackHalf.coerceAtLeast(1.dp.toPx())
      val ribbonStart = joinInset.coerceAtMost(waveEnd / 2f)
      val ribbonEnd = (waveEnd - joinInset).coerceAtLeast(ribbonStart)
      if (ribbonEnd - ribbonStart <= 1f || lift <= 0.25f) return

      fun ribbonTop(x: Float): Float {
        val edgeIn = smoothstep((x - ribbonStart) / (wavelength * 0.5f))
        val edgeOut = smoothstep((ribbonEnd - x) / (wavelength * 0.55f))
        val envelope = edgeIn * edgeOut
        val primaryWave = sin((x / wavelength) * twoPi - phase)
        val harmonicWave = sin((x / (wavelength * 0.47f)) * twoPi + phase * 1.45f)
        val undulation = (0.46f + 0.42f * primaryWave + 0.16f * harmonicWave).coerceIn(0.06f, 1.15f)
        return trackTop - lift * undulation * envelope
      }

      val step = 1.dp.toPx().coerceAtLeast(1f)
      val baseline = trackTop + min(trackHalf, 1.5.dp.toPx())
      path.reset()
      crestStrokePath.reset()
      val startY = ribbonTop(ribbonStart)
      path.moveTo(ribbonStart, baseline)
      path.lineTo(ribbonStart, startY)
      crestStrokePath.moveTo(ribbonStart, startY)
      var x = ribbonStart
      while (x < ribbonEnd) {
        x = min(x + step, ribbonEnd)
        val y = ribbonTop(x)
        path.lineTo(x, y)
        crestStrokePath.lineTo(x, y)
      }
      path.lineTo(ribbonEnd, baseline)
      path.close()
      if (glassEnabled) {
        val topY = (trackTop - lift).coerceAtLeast(0f)
        drawPath(
          path = crestStrokePath,
          color = Color.Black.copy(alpha = 0.16f),
          style = androidx.compose.ui.graphics.drawscope.Stroke(
            width = (if (compact) 1.6.dp else 2.2.dp).toPx(),
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
          ),
        )
        val glassBrush = androidx.compose.ui.graphics.Brush.verticalGradient(
          0f to color.copy(alpha = (color.alpha * 0.68f).coerceIn(0.32f, 0.68f)),
          0.38f to androidx.compose.ui.graphics.lerp(color, Color.White, 0.34f).copy(alpha = (color.alpha * 0.44f).coerceIn(0.20f, 0.46f)),
          1f to color.copy(alpha = (color.alpha * 0.22f).coerceIn(0.10f, 0.28f)),
          startY = topY,
          endY = baseline,
        )
        drawPath(path = path, brush = glassBrush)
        drawPath(
          path = crestStrokePath,
          brush = androidx.compose.ui.graphics.Brush.verticalGradient(
            colors = listOf(
              androidx.compose.ui.graphics.lerp(color, Color.White, 0.68f).copy(alpha = 0.90f),
              color.copy(alpha = 0.62f),
            ),
            startY = topY,
            endY = baseline,
          ),
          style = androidx.compose.ui.graphics.drawscope.Stroke(
            width = (if (compact) 1.0.dp else 1.25.dp).toPx(),
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
          ),
        )
      } else {
        drawPath(path = path, color = color)
      }
    }

    val rearColor = if (glassEnabled) shiftHueColor(tones.bass, -12f, 1.10f, 0.88f).copy(alpha = 0.84f) else tones.bass.copy(alpha = 0.82f)
    val midColor = if (glassEnabled) shiftHueColor(tones.mid, 0f, 1.12f, 0.96f).copy(alpha = 0.88f) else tones.mid.copy(alpha = 0.88f)
    val frontColor = if (glassEnabled) shiftHueColor(tones.treble, 12f, 1.14f, 1.0f).copy(alpha = 0.94f) else tones.treble.copy(alpha = 0.94f)
    val scale = if (compact) 0.72f else 1f
    val waveLenScale = if (compact) 0.62f else 1f

    drawRibbon(
      path = lowRibbonPath,
      color = rearColor,
      wavelength = (108f * waveLenScale).dp.toPx(),
      baseLift = (15.5f * scale).dp.toPx(),
      phase = lowPhase,
    )
    drawRibbon(
      path = midRibbonPath,
      color = midColor,
      wavelength = (66f * waveLenScale).dp.toPx(),
      baseLift = (12f * scale).dp.toPx(),
      phase = midPhase,
    )
    drawRibbon(
      path = highRibbonPath,
      color = frontColor,
      wavelength = (40f * waveLenScale).dp.toPx(),
      baseLift = (9f * scale).dp.toPx(),
      phase = highPhase,
    )
  }
}
