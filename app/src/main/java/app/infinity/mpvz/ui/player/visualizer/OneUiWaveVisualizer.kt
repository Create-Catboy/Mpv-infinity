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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.tanh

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
  hsv[1] = (hsv[1].coerceAtLeast(0.66f) * satBoost).coerceIn(0.70f, 0.96f)
  hsv[2] = (hsv[2].coerceAtLeast(0.78f) * valBoost).coerceIn(0.82f, 1.0f)
  return Color(android.graphics.Color.HSVToColor(hsv))
}

private const val TRAIL_SIZE = 64

private class WaveTrail(
  val samples: FloatArray = FloatArray(TRAIL_SIZE),
  var accum: Float = 0f,
) {
  fun advance(dt: Float, stepsPerSec: Float, liveInput: Float) {
    accum += dt * stepsPerSec
    while (accum >= 1f) {
      accum -= 1f
      for (i in TRAIL_SIZE - 1 downTo 1) {
        samples[i] = samples[i - 1]
      }
      // Gentle 2-point blend on injection keeps impulses organic without sharp spikes.
      samples[0] = liveInput * 0.72f + samples[1] * 0.28f
    }
    // Keep head responsive between discrete shifts.
    samples[0] = samples[0] + (liveInput - samples[0]) * min(1f, dt * 18f)
  }

  fun sampleCatmullRom(pos: Float): Float {
    val clamped = pos.coerceIn(0f, (TRAIL_SIZE - 1).toFloat())
    val i1 = clamped.toInt().coerceIn(0, TRAIL_SIZE - 1)
    val t = clamped - i1
    val i0 = (i1 - 1).coerceAtLeast(0)
    val i2 = (i1 + 1).coerceAtMost(TRAIL_SIZE - 1)
    val i3 = (i1 + 2).coerceAtMost(TRAIL_SIZE - 1)
    val p0 = samples[i0]
    val p1 = samples[i1]
    val p2 = samples[i2]
    val p3 = samples[i3]
    val t2 = t * t
    val t3 = t2 * t
    val value = 0.5f * (
      (2f * p1) +
        (-p0 + p2) * t +
        (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
        (-p0 + 3f * p1 - 3f * p2 + p3) * t3
      )
    return value.coerceAtLeast(0f)
  }

  fun clear() {
    samples.fill(0f)
    accum = 0f
  }
}

/**
 * Audio-reactive glass wave visualizer: live frequency impulses launch from the seekbar knob
 * and travel smoothly leftward, settling down cleanly into the left end of the seekbar with
 * soft-knee height compression so peaks never clip flat against the ceiling.
 */
@Composable
internal fun WaveVisualizerOverlay(
  palette: VisualizerPalette,
  isSheetOpen: Boolean,
  volumeScale: Float,
  features: AudioFeatures,
  isPlaying: Boolean,
  progressProvider: () -> Float,
  trackHeight: Dp,
  modifier: Modifier = Modifier,
  glassEnabled: Boolean = false,
  compact: Boolean = false,
  requestPermission: Boolean = true,
) {
  LaunchedEffect(volumeScale) {
    features.volumeScale = volumeScale.coerceIn(0f, 1f)
  }

  SharedAudioSpectrumCaptureEffect(
    features = features,
    enabled = !isSheetOpen,
    isPlaying = isPlaying,
    requestPermission = requestPermission,
  )

  var frameNanos by remember { mutableLongStateOf(0L) }
  var lowLevel by remember { mutableFloatStateOf(0f) }
  var midLevel by remember { mutableFloatStateOf(0f) }
  var highLevel by remember { mutableFloatStateOf(0f) }
  var loudness by remember { mutableFloatStateOf(0f) }
  var outputVolume by remember { mutableFloatStateOf(volumeScale.coerceIn(0f, 1f)) }
  var beatPulse by remember { mutableFloatStateOf(0f) }
  var liveSignalActive by remember { mutableStateOf(false) }

  val lowTrail = remember { WaveTrail() }
  val midTrail = remember { WaveTrail() }
  val highTrail = remember { WaveTrail() }

  LaunchedEffect(isPlaying, isSheetOpen) {
    if (!isPlaying || isSheetOpen) {
      beatPulse = 0f
      liveSignalActive = false
      return@LaunchedEffect
    }
    var previous = 0L
    var beatWasActive = false
    var lastLiveSignalNanos = 0L
    var rollingPeak = 0.32f

    fun shapeBand(raw: Float, peak: Float): Float {
      val norm = (raw / peak.coerceAtLeast(0.20f)).coerceIn(0f, 1f)
      // Keep clear contrast between quiet verses and loud drops without crushing normal audio to 2px.
      return (norm * (0.38f + 0.62f * norm)).coerceIn(0f, 1f)
    }

    while (true) {
      withFrameNanos { now ->
        val dt = if (previous == 0L) 0f else ((now - previous) / 1_000_000_000f).coerceIn(0f, 0.05f)
        previous = now
        val rawPeak = maxOf(features.energy, features.subBass, features.bass, features.mid, features.treble)
        val hasFreshCapture = features.active && features.hasRecentCapture(1_500_000_000L)
        if (hasFreshCapture && rawPeak > 0.008f) {
          lastLiveSignalNanos = now
        }
        val liveSignalFlowing = lastLiveSignalNanos != 0L && (now - lastLiveSignalNanos) < 600_000_000L
        liveSignalActive = liveSignalFlowing

        val rawLow = (features.subBass * 0.54f + features.bass * 0.38f + features.energy * 0.08f).coerceIn(0f, 1f)
        val rawMid = (features.lowMid * 0.30f + features.mid * 0.56f + features.energy * 0.14f).coerceIn(0f, 1f)
        val rawHigh = (features.highMid * 0.30f + features.treble * 0.54f + features.spectralFlux.coerceIn(0f, 1f) * 0.22f).coerceIn(0f, 1f)
        val frameBandMax = maxOf(rawLow, rawMid, rawHigh)
        if (liveSignalFlowing) {
          rollingPeak = if (frameBandMax > rollingPeak) {
            rollingPeak + (frameBandMax - rollingPeak) * min(1f, dt * 8f)
          } else {
            (rollingPeak * exp(-0.55f * dt)).coerceAtLeast(0.22f)
          }
        }

        val lowTarget = if (liveSignalFlowing) shapeBand(rawLow, rollingPeak) else 0f
        val midTarget = if (liveSignalFlowing) shapeBand(rawMid, rollingPeak) else 0f
        val highTarget = if (liveSignalFlowing) shapeBand(rawHigh, rollingPeak) else 0f
        val loudnessTarget = if (liveSignalFlowing) {
          (features.energy * 0.52f +
            features.subBass * 0.14f +
            features.bass * 0.16f +
            features.mid * 0.10f +
            features.treble * 0.08f).coerceIn(0f, 1f)
        } else 0f

        lowLevel += (lowTarget - lowLevel) * min(1f, dt * (if (lowTarget > lowLevel) 24f else 6.5f))
        midLevel += (midTarget - midLevel) * min(1f, dt * (if (midTarget > midLevel) 28f else 8.0f))
        highLevel += (highTarget - highLevel) * min(1f, dt * (if (highTarget > highLevel) 32f else 9.5f))
        loudness += (loudnessTarget - loudness) * min(1f, dt * (if (loudnessTarget > loudness) 20f else 6.5f))

        val volumeTarget = features.volumeScale.coerceIn(0f, 1f)
        outputVolume += (volumeTarget - outputVolume) * min(1f, dt * 10f)

        beatPulse *= exp(-5.8f * dt)
        val beatActive = features.beat >= 0.40f
        if (beatActive && !beatWasActive) {
          beatPulse = 1f
        }
        beatWasActive = beatActive

        val lowImpulse = (lowLevel * 0.95f + beatPulse * 0.42f).coerceIn(0f, 1.45f)
        val midImpulse = (midLevel * 0.92f + beatPulse * 0.28f).coerceIn(0f, 1.35f)
        val highImpulse = (highLevel * 0.88f + beatPulse * 0.22f).coerceIn(0f, 1.28f)

        // Graceful, sculptural propagation from the knob toward the left end of the seekbar.
        val speedScale = ribbonSpeedMultiplier(loudness)
        lowTrail.advance(dt, 7.2f * speedScale, lowImpulse)
        midTrail.advance(dt, 9.6f * speedScale, midImpulse)
        highTrail.advance(dt, 12.0f * speedScale, highImpulse)

        frameNanos = now
      }
    }
  }

  // Wave collapses cleanly to a flat line while paused.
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

    fun smoothstep(value: Float): Float {
      val clamped = value.coerceIn(0f, 1f)
      return clamped * clamped * (3f - 2f * clamped)
    }

    val effectiveVolumeGain = if (outputVolume <= 0.001f) 0f else (0.68f + 0.32f * outputVolume)
    val maxCeiling = (trackTop - 2.dp.toPx()).coerceAtLeast(0f)
    if (maxCeiling <= 0.5f || amplitudeFraction <= 0.005f || effectiveVolumeGain <= 0.001f) return@Canvas

    fun drawTravelingRibbon(
      path: Path,
      color: Color,
      trail: WaveTrail,
      baseLift: Float,
      decayRate: Float,
      sampleSpacingDp: Float,
    ) {
      val joinInset = trackHalf.coerceAtLeast(1.dp.toPx())
      val ribbonStart = joinInset.coerceAtMost(waveEnd / 2f)
      val ribbonEnd = (waveEnd - joinInset).coerceAtLeast(ribbonStart)
      val ribbonSpan = ribbonEnd - ribbonStart
      if (ribbonSpan <= 2f) return

      // Span determines how many historical impulses fit between the knob and left edge so
      // crests stay broad and sculptural instead of cramming repetitive ripples.
      val visibleSamples = (ribbonSpan / sampleSpacingDp.dp.toPx()).coerceIn(4f, 18f)

      fun ribbonTop(x: Float): Float {
        // u = 0 right at the knob (ribbonEnd), u = 1 at the left end of the seekbar (ribbonStart).
        val u = ((ribbonEnd - x) / ribbonSpan).coerceIn(0f, 1f)
        // Smooth emergence right out of the knob, then progressive settling down to 0 at the left end.
        val knobTaper = smoothstep(u / 0.05f)
        val leftSettle = exp(-decayRate * u) * smoothstep((1f - u) / 0.26f)
        val envelope = knobTaper * leftSettle

        val historyPos = (u * visibleSamples - trail.accum).coerceIn(0f, (TRAIL_SIZE - 1).toFloat())
        val impulse = trail.sampleCatmullRom(historyPos)
        val rawHeight = baseLift * impulse * envelope * amplitudeFraction * effectiveVolumeGain
        // Smooth tanh soft-knee guarantees rounded crests that NEVER clip flat at the ceiling.
        val softHeight = maxCeiling * 0.94f * tanh(rawHeight / (maxCeiling * 0.78f))
        return trackTop - softHeight
      }

      val step = 1.5.dp.toPx().coerceAtLeast(1f)
      val baseline = trackTop + min(trackHalf, 1.5.dp.toPx())
      path.reset()
      crestStrokePath.reset()

      var minY = trackTop
      val startY = ribbonTop(ribbonStart)
      if (startY < minY) minY = startY
      path.moveTo(ribbonStart, baseline)
      path.lineTo(ribbonStart, startY)
      crestStrokePath.moveTo(ribbonStart, startY)
      var x = ribbonStart
      while (x < ribbonEnd) {
        x = min(x + step, ribbonEnd)
        val y = ribbonTop(x)
        if (y < minY) minY = y
        path.lineTo(x, y)
        crestStrokePath.lineTo(x, y)
      }
      path.lineTo(ribbonEnd, baseline)
      path.close()

      if (trackTop - minY <= 0.35f) return

      if (glassEnabled) {
        val topY = minY.coerceAtLeast(0f)
        drawPath(
          path = crestStrokePath,
          color = Color.Black.copy(alpha = 0.14f),
          style = androidx.compose.ui.graphics.drawscope.Stroke(
            width = (if (compact) 1.5.dp else 2.0.dp).toPx(),
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
          ),
        )
        val glassBrush = androidx.compose.ui.graphics.Brush.verticalGradient(
          0f to color.copy(alpha = (color.alpha * 0.68f).coerceIn(0.32f, 0.68f)),
          0.42f to androidx.compose.ui.graphics.lerp(color, Color.White, 0.34f).copy(alpha = (color.alpha * 0.42f).coerceIn(0.18f, 0.44f)),
          1f to color.copy(alpha = (color.alpha * 0.18f).coerceIn(0.08f, 0.24f)),
          startY = topY,
          endY = baseline,
        )
        drawPath(path = path, brush = glassBrush)
        drawPath(
          path = crestStrokePath,
          brush = androidx.compose.ui.graphics.Brush.verticalGradient(
            colors = listOf(
              androidx.compose.ui.graphics.lerp(color, Color.White, 0.68f).copy(alpha = 0.90f),
              color.copy(alpha = 0.58f),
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

    // Distinct vibrant triadic hues anchored on the track's accent.
    val anchorColor = tones.treble
    val rearColor = shiftHueColor(anchorColor, -115f, 1.18f, 0.94f).copy(alpha = if (glassEnabled) 0.88f else 0.84f)
    val midColor = shiftHueColor(anchorColor, 0f, 1.20f, 0.98f).copy(alpha = if (glassEnabled) 0.92f else 0.90f)
    val frontColor = shiftHueColor(anchorColor, 115f, 1.22f, 1.0f).copy(alpha = if (glassEnabled) 0.96f else 0.94f)
    val scale = if (compact) 0.72f else 1f

    // Bass (rear, broadest), Mid (middle), Treble (front, crispest) — all launched at the knob and settling left.
    drawTravelingRibbon(
      path = lowRibbonPath,
      color = rearColor,
      trail = lowTrail,
      baseLift = (30f * scale).dp.toPx(),
      decayRate = 1.05f,
      sampleSpacingDp = 26f,
    )
    drawTravelingRibbon(
      path = midRibbonPath,
      color = midColor,
      trail = midTrail,
      baseLift = (24f * scale).dp.toPx(),
      decayRate = 1.22f,
      sampleSpacingDp = 21f,
    )
    drawTravelingRibbon(
      path = highRibbonPath,
      color = frontColor,
      trail = highTrail,
      baseLift = (19f * scale).dp.toPx(),
      decayRate = 1.38f,
      sampleSpacingDp = 17f,
    )
  }
}
