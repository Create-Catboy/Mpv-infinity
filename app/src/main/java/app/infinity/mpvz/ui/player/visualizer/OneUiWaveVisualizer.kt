/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.visualizer

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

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

/**
 * One UI 6 media-notification style visualizer: a solid ribbon grows above the elapsed
 * track, breathes with the music, and tapers back into the seekbar at the playhead.
 */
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
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val realAnalyzerActive = remember(features) { AtomicBoolean(false) }
  var hasRecordPermission by remember {
    mutableStateOf(
      ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED,
    )
  }
  val recordPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      hasRecordPermission = granted
    }

  LaunchedEffect(volumeScale) {
    features.volumeScale = volumeScale.coerceIn(0f, 1f)
  }
  LaunchedEffect(hasRecordPermission, requestPermission) {
    if (requestPermission && !hasRecordPermission) recordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
  }

  // Audio capture stays scoped to the visible visualizer so album-art-only playback
  // never holds the Visualizer effect or polls capture freshness in the background.
  // Dynamically tracks native vs. mpv audio session switches and fails over if a session returns all-zero frames.
  DisposableEffect(hasRecordPermission, features, isSheetOpen, isPlaying) {
    val analyzer = if (hasRecordPermission && !isSheetOpen) AudioSpectrumAnalyzer(features) else null
    val job =
      scope.launch(Dispatchers.Default) {
        var boundSessionId = -1
        var lastPreferredSessionId = -1
        var silentPolls = 0
        while (isActive && analyzer != null) {
          val preferredSessionId =
            (context as? app.infinity.mpvz.ui.player.PlayerActivity)?.nativeAudioSessionId() ?: 0
          val captureFresh = features.active && features.hasRecentCapture(1_500_000_000L)
          val currentPeak = maxOf(features.energy, features.subBass, features.bass, features.mid, features.treble)
          if (isPlaying && captureFresh && currentPeak <= 0.006f) {
            silentPolls++
          } else {
            silentPolls = 0
          }
          val preferredChanged = preferredSessionId != lastPreferredSessionId
          val shouldFailover = silentPolls >= 2 && preferredSessionId > 0
          if (!captureFresh || preferredChanged || shouldFailover) {
            lastPreferredSessionId = preferredSessionId
            val targetSessionId = when {
              shouldFailover -> if (boundSessionId == preferredSessionId) 0 else preferredSessionId
              preferredSessionId > 0 -> preferredSessionId
              else -> 0
            }
            val started = if (targetSessionId > 0) {
              if (analyzer.start(targetSessionId).isSuccess) {
                boundSessionId = targetSessionId
                true
              } else if (analyzer.start(0).isSuccess) {
                boundSessionId = 0
                true
              } else {
                false
              }
            } else {
              if (analyzer.start(0).isSuccess) {
                boundSessionId = 0
                true
              } else {
                false
              }
            }
            if (shouldFailover) silentPolls = 0
            realAnalyzerActive.set(started)
          } else {
            realAnalyzerActive.set(true)
          }
          delay(if (realAnalyzerActive.get()) 750L else 400L)
        }
      }
    onDispose {
      job.cancel()
      realAnalyzerActive.set(false)
      analyzer?.stop(resetFeatures = false)
    }
  }

  // Each ribbon owns a frequency-band envelope; system volume remains a separate live gain.
  var frameNanos by remember { mutableLongStateOf(0L) }
  var lowPhase by remember { mutableFloatStateOf(0f) }
  var midPhase by remember { mutableFloatStateOf(1.8f) }
  var highPhase by remember { mutableFloatStateOf(3.6f) }
  var lowLevel by remember { mutableFloatStateOf(0f) }
  var midLevel by remember { mutableFloatStateOf(0f) }
  var highLevel by remember { mutableFloatStateOf(0f) }
  var loudness by remember { mutableFloatStateOf(0f) }
  var outputVolume by remember { mutableFloatStateOf(volumeScale.coerceIn(0f, 1f)) }
  var beatPulse by remember { mutableFloatStateOf(0f) }
  var liveSignalActive by remember { mutableStateOf(false) }
  LaunchedEffect(isPlaying, isSheetOpen) {
    if (!isPlaying || isSheetOpen) {
      beatPulse = 0f
      liveSignalActive = false
      return@LaunchedEffect
    }
    var previous = 0L
    var beatWasActive = false
    var lastLiveSignalNanos = 0L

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
        val lowTarget = if (liveSignalFlowing) {
          (features.subBass * 0.50f +
            features.bass * 0.42f +
            features.beat * 0.18f +
            features.energy * 0.12f).coerceIn(0f, 1f)
        } else 0f
        val midTarget = if (liveSignalFlowing) {
          (features.lowMid * 0.28f +
            features.mid * 0.54f +
            features.energy * 0.18f +
            features.spectralFlux.coerceIn(0f, 1f) * 0.16f).coerceIn(0f, 1f)
        } else 0f
        val highTarget = if (liveSignalFlowing) {
          (features.highMid * 0.28f +
            features.treble * 0.56f +
            features.spectralFlux.coerceIn(0f, 1f) * 0.24f +
            features.beat * 0.10f).coerceIn(0f, 1f)
        } else 0f
        val loudnessTarget = if (liveSignalFlowing) {
          (features.energy * 0.52f +
            features.subBass * 0.14f +
            features.bass * 0.16f +
            features.mid * 0.16f +
            features.treble * 0.12f).coerceIn(0f, 1f)
        } else 0f

        lowLevel += (lowTarget - lowLevel) * min(1f, dt * (if (lowTarget > lowLevel) 32f else 9.0f))
        midLevel += (midTarget - midLevel) * min(1f, dt * (if (midTarget > midLevel) 36f else 10.5f))
        highLevel += (highTarget - highLevel) * min(1f, dt * (if (highTarget > highLevel) 40f else 12.5f))
        loudness +=
          (loudnessTarget - loudness) *
            min(1f, dt * (if (loudnessTarget > loudness) 28f else 8.5f))
        val volumeTarget = features.volumeScale.coerceIn(0f, 1f)
        outputVolume +=
          (volumeTarget - outputVolume) * min(1f, dt * 10f)
        beatPulse *= exp(-5.2f * dt)
        val beatActive = features.beat >= 0.42f
        if (beatActive && !beatWasActive) {
          beatPulse = 1f
          lowPhase += 0.22f * (0.45f + 0.55f * outputVolume)
          midPhase += 0.34f * (0.45f + 0.55f * outputVolume)
          highPhase += 0.48f * (0.45f + 0.55f * outputVolume)
        }
        beatWasActive = beatActive
        lowPhase +=
          dt * 2.2f * ribbonSpeedMultiplier(outputVolume * (loudness * 0.50f + lowLevel * 0.50f))
        midPhase +=
          dt * 3.6f * ribbonSpeedMultiplier(outputVolume * (loudness * 0.50f + midLevel * 0.50f))
        highPhase +=
          dt * 5.4f * ribbonSpeedMultiplier(outputVolume * (loudness * 0.50f + highLevel * 0.50f))
        frameNanos = now
      }
    }
  }

  // Wave collapses to a flat line while paused, exactly like the One UI notification.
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
    frameNanos // Reading the frame clock keeps the canvas invalidating per frame.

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

    val liveAudioCapture = liveSignalActive
    val spectrumSnapshot = features.logSpectrum
    val effectiveVolumeGain = if (outputVolume <= 0.001f) 0f else (0.55f + 0.45f * outputVolume)

    fun drawRibbon(
      path: Path,
      color: Color,
      wavelength: Float,
      baseLift: Float,
      phase: Float,
      liftScale: Float,
      beatLift: Float,
      bandEnergy: Float,
      bandBinStart: Int,
      bandBinEnd: Int,
    ) {
      val availableLift = (trackTop - 1.dp.toPx()).coerceAtLeast(0f)
      val responsiveLift = if (liveAudioCapture) {
        val energyNormalized = sqrt(bandEnergy.coerceIn(0f, 1f))
        (baseLift * (0.20f + energyNormalized * 1.48f) + beatLift) * effectiveVolumeGain
      } else {
        baseLift * 0.22f * liftScale
      }
      val lift = min(responsiveLift * amplitudeFraction, availableLift)
      val joinInset = trackHalf.coerceAtLeast(1.dp.toPx())
      val ribbonStart = joinInset.coerceAtMost(waveEnd / 2f)
      val ribbonEnd = (waveEnd - joinInset).coerceAtLeast(ribbonStart)
      val ribbonSpan = ribbonEnd - ribbonStart
      if (ribbonSpan <= 1f || lift <= 0.25f) return

      val binSpan = (bandBinEnd - bandBinStart).coerceAtLeast(1)
      fun localSpectrumBoost(x: Float): Float {
        if (!liveAudioCapture || spectrumSnapshot.size < 64) return 1f
        val frac = ((x - ribbonStart) / ribbonSpan).coerceIn(0f, 1f)
        val idx = (bandBinStart + (frac * binSpan).toInt()).coerceIn(0, 63)
        val prevIdx = (idx - 1).coerceAtLeast(0)
        val nextIdx = (idx + 1).coerceAtMost(63)
        val smoothedBin = (spectrumSnapshot[prevIdx] + spectrumSnapshot[idx] * 2f + spectrumSnapshot[nextIdx]) * 0.25f
        return 0.65f + sqrt(smoothedBin.coerceIn(0f, 1f)) * 0.75f
      }

      fun ribbonTop(x: Float): Float {
        val edgeIn = smoothstep((x - ribbonStart) / (wavelength * 0.5f))
        val edgeOut = smoothstep((ribbonEnd - x) / (wavelength * 0.55f))
        val envelope = edgeIn * edgeOut
        val primaryWave = sin((x / wavelength) * twoPi - phase)
        val harmonicWave = sin((x / (wavelength * 0.47f)) * twoPi + phase * 1.45f)
        val harmonicMix = if (liveAudioCapture) 0.20f + sqrt(bandEnergy.coerceIn(0f, 1f)) * 0.40f else 0.14f
        val undulation = ((0.46f + 0.48f * primaryWave + harmonicMix * harmonicWave) * localSpectrumBoost(x)).coerceIn(0.06f, 1.35f)
        return (trackTop - lift * undulation * envelope).coerceAtLeast(1.dp.toPx())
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
        // Subtle depth separation shadow beneath each glass ribbon so stacked layers pop
        drawPath(
          path = crestStrokePath,
          color = Color.Black.copy(alpha = 0.16f),
          style = androidx.compose.ui.graphics.drawscope.Stroke(
            width = (if (compact) 1.6.dp else 2.2.dp).toPx(),
            cap = androidx.compose.ui.graphics.StrokeCap.Round,
          ),
        )
        // Rich multi-hue translucent glass fill with internal luminous refraction band
        val glassBrush = androidx.compose.ui.graphics.Brush.verticalGradient(
          0f to color.copy(alpha = (color.alpha * 0.68f).coerceIn(0.32f, 0.68f)),
          0.38f to androidx.compose.ui.graphics.lerp(color, Color.White, 0.34f).copy(alpha = (color.alpha * 0.44f).coerceIn(0.20f, 0.46f)),
          1f to color.copy(alpha = (color.alpha * 0.22f).coerceIn(0.10f, 0.28f)),
          startY = topY,
          endY = baseline,
        )
        drawPath(path = path, brush = glassBrush)
        // Glossy specular glass rim blending crisp highlight into each layer's own tint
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

    val rearLiftScale = ribbonLiftScale(outputVolume, loudness, lowLevel)
    val middleLiftScale =
      min(
        ribbonLiftScale(outputVolume, loudness, midLevel),
        rearLiftScale * 1.20f,
      )
    val frontLiftScale =
      min(
        ribbonLiftScale(outputVolume, loudness, highLevel),
        middleLiftScale * 1.18f,
      )
    val beatImpact = beatPulse * (0.45f + 0.55f * outputVolume)

    // True triadic color separation anchored on the track's accent so the three
    // overlapping glass ribbons are always unmistakably distinct, vibrant hues.
    val anchorColor = tones.treble
    val rearColor = shiftHueColor(anchorColor, -115f, 1.18f, 0.94f).copy(alpha = if (glassEnabled) 0.88f else 0.84f)
    val midColor = shiftHueColor(anchorColor, 0f, 1.20f, 0.98f).copy(alpha = if (glassEnabled) 0.92f else 0.90f)
    val frontColor = shiftHueColor(anchorColor, 115f, 1.22f, 1.0f).copy(alpha = if (glassEnabled) 0.96f else 0.94f)
    val scale = if (compact) 0.72f else 1f
    val waveLenScale = if (compact) 0.62f else 1f

    // Band-specific motion stays ordered rear > middle > front at every volume.
    drawRibbon(
      path = lowRibbonPath,
      color = rearColor,
      wavelength = (96f * waveLenScale).dp.toPx(),
      baseLift = (23f * scale).dp.toPx(),
      phase = lowPhase,
      liftScale = rearLiftScale,
      beatLift = (11f * scale).dp.toPx() * beatImpact,
      bandEnergy = lowLevel,
      bandBinStart = 0,
      bandBinEnd = 15,
    )
    drawRibbon(
      path = midRibbonPath,
      color = midColor,
      wavelength = (60f * waveLenScale).dp.toPx(),
      baseLift = (18f * scale).dp.toPx(),
      phase = midPhase,
      liftScale = middleLiftScale,
      beatLift = (8.5f * scale).dp.toPx() * beatImpact,
      bandEnergy = midLevel,
      bandBinStart = 16,
      bandBinEnd = 39,
    )
    drawRibbon(
      path = highRibbonPath,
      color = frontColor,
      wavelength = (38f * waveLenScale).dp.toPx(),
      baseLift = (13.5f * scale).dp.toPx(),
      phase = highPhase,
      liftScale = frontLiftScale,
      beatLift = (6.5f * scale).dp.toPx() * beatImpact,
      bandEnergy = highLevel,
      bandBinStart = 40,
      bandBinEnd = 63,
    )
  }
}
