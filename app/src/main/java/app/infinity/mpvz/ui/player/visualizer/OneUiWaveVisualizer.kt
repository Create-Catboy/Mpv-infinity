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
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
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
@Composable
internal fun WaveVisualizerOverlay(
  palette: VisualizerPalette,
  isSheetOpen: Boolean,
  volumeScale: Float,
  features: AudioFeatures,
  isPlaying: Boolean,
  progressProvider: () -> Float,
  trackHeight: Dp,
  wavyTrackAmplitudePx: Float = 0f,
  wavyPhaseOffsetProvider: () -> Float = { 0f },
  wavyHeightFractionProvider: () -> Float = { 1f },
  modifier: Modifier = Modifier,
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
  LaunchedEffect(hasRecordPermission) {
    if (!hasRecordPermission) recordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
  }

  // Audio capture stays scoped to the visible visualizer so album-art-only playback
  // never holds the Visualizer effect or polls capture freshness in the background.
  DisposableEffect(hasRecordPermission, features, isSheetOpen) {
    val analyzer = if (hasRecordPermission && !isSheetOpen) AudioSpectrumAnalyzer(features) else null
    val job =
      scope.launch(Dispatchers.Default) {
        while (isActive && analyzer != null) {
          val captureFresh = features.active && features.hasRecentCapture(1_500_000_000L)
          if (!realAnalyzerActive.get() || !captureFresh) {
            realAnalyzerActive.set(analyzer.start(0).isSuccess)
          }
          delay(if (realAnalyzerActive.get()) 1_500L else 400L)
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
  LaunchedEffect(isPlaying, isSheetOpen) {
    if (!isPlaying || isSheetOpen) {
      beatPulse = 0f
      return@LaunchedEffect
    }
    var previous = 0L
    var beatWasActive = false
    fun responsiveLevel(value: Float): Float = sqrt(value.coerceIn(0f, 1f))

    while (true) {
      withFrameNanos { now ->
        val dt = if (previous == 0L) 0f else (now - previous) / 1_000_000_000f
        previous = now
        val lowTarget =
          responsiveLevel(
            features.subBass * 0.45f +
              features.bass * 0.35f +
              features.beat * 0.12f +
              features.energy * 0.08f,
          )
        val midTarget =
          responsiveLevel(
            features.lowMid * 0.25f +
              features.mid * 0.45f +
              features.energy * 0.20f +
              features.spectralFlux.coerceIn(0f, 1f) * 0.10f,
          )
        val highTarget =
          responsiveLevel(
            features.highMid * 0.25f +
              features.treble * 0.45f +
              features.spectralFlux.coerceIn(0f, 1f) * 0.22f +
              features.beat * 0.08f,
          )
        val loudnessTarget =
          responsiveLevel(
            features.energy * 0.50f +
              features.subBass * 0.10f +
              features.bass * 0.15f +
              features.mid * 0.15f +
              features.treble * 0.10f,
          )

        lowLevel += (lowTarget - lowLevel) * min(1f, dt * (if (lowTarget > lowLevel) 10f else 3f))
        midLevel += (midTarget - midLevel) * min(1f, dt * (if (midTarget > midLevel) 12f else 4f))
        highLevel += (highTarget - highLevel) * min(1f, dt * (if (highTarget > highLevel) 15f else 6f))
        loudness +=
          (loudnessTarget - loudness) *
            min(1f, dt * (if (loudnessTarget > loudness) 10f else 3.5f))
        val volumeTarget = features.volumeScale.coerceIn(0f, 1f)
        outputVolume +=
          (volumeTarget - outputVolume) * min(1f, dt * 8f)
        beatPulse *= exp(-6f * dt)
        val beatActive = features.beat >= 0.5f
        if (beatActive && !beatWasActive) {
          beatPulse = 1f
          lowPhase += 0.10f * outputVolume
          midPhase += 0.16f * outputVolume
          highPhase += 0.22f * outputVolume
        }
        beatWasActive = beatActive
        lowPhase +=
          dt * 1.15f * ribbonSpeedMultiplier(outputVolume * (loudness * 0.55f + lowLevel * 0.45f))
        midPhase +=
          dt * 2f * ribbonSpeedMultiplier(outputVolume * (loudness * 0.55f + midLevel * 0.45f))
        highPhase +=
          dt * 3.4f * ribbonSpeedMultiplier(outputVolume * (loudness * 0.55f + highLevel * 0.45f))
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
  val crestPath = remember { Path() }
  val tones = remember(palette) { ribbonTones(palette) }
  val isLightSurface = MaterialTheme.colorScheme.background.luminance() > 0.5f

  Canvas(modifier = modifier) {
    @Suppress("UNUSED_EXPRESSION")
    frameNanos // Reading the frame clock keeps the canvas invalidating per frame.

    val width = size.width
    val centerY = size.height / 2f
    if (width <= 0f) return@Canvas

    val trackHalf = trackHeight.toPx() / 2f
    val progress = progressProvider().coerceIn(0f, 1f)
    val waveEnd = (width * progress).coerceIn(0f, width)
    val twoPi = (2.0 * PI).toFloat()
    val wavyPhase = wavyPhaseOffsetProvider()
    val wavyHeightFrac = wavyHeightFractionProvider().coerceIn(0f, 1f)
    val wavyActive = wavyTrackAmplitudePx > 0.01f && wavyHeightFrac > 0.005f
    val wavyLength = 80f
    val wavyHalfLen = wavyLength / 2f
    val wavyTransitionLen = 1.5f * wavyLength
    val wavyStart = -wavyPhase - wavyHalfLen
    val trackTop = centerY - trackHalf
    val flatBaseline = trackTop + min(trackHalf, 1.5.dp.toPx())
    val wavyTuckPx = min(trackHalf * 0.45f, 0.9.dp.toPx())

    fun wavyAmpAt(x: Float, sign: Float): Float {
      val coeff = ((waveEnd + wavyTransitionLen / 2f - x) / wavyTransitionLen).coerceIn(0f, 1f)
      return sign * wavyHeightFrac * wavyTrackAmplitudePx * coeff
    }

    // Exact Hermite contour matching SquigglySeekbar's cubicTo segments so glass waves
    // hug every peak and trough with zero gap and never bleed underneath the wavy stroke.
    fun baselineYAt(x: Float): Float {
      if (!wavyActive) return flatBaseline
      val segFloat = (x - wavyStart) / wavyHalfLen
      val segIdx = kotlin.math.floor(segFloat.toDouble()).toInt()
      val t = (segFloat - segIdx).coerceIn(0f, 1f)
      val x0 = wavyStart + segIdx * wavyHalfLen
      val x1 = x0 + wavyHalfLen
      val sign0 = if (segIdx % 2 == 0) 1f else -1f
      val y0 = centerY + wavyAmpAt(x0, sign0)
      val y1 = centerY + wavyAmpAt(x1, -sign0)
      val hermite = t * t * (3f - 2f * t)
      val waveCenterY = y0 + (y1 - y0) * hermite
      return waveCenterY - trackHalf + wavyTuckPx
    }

    fun smoothstep(value: Float): Float {
      val clamped = value.coerceIn(0f, 1f)
      return clamped * clamped * (3f - 2f * clamped)
    }

    fun drawRibbon(
      path: Path,
      tint: Color,
      topAlpha: Float,
      midAlpha: Float,
      bottomAlpha: Float,
      rimAlpha: Float,
      wavelength: Float,
      baseLift: Float,
      phase: Float,
      liftScale: Float,
      beatLift: Float,
    ) {
      val highestCrestBase = if (wavyActive) (centerY - trackHalf - wavyTrackAmplitudePx * wavyHeightFrac) else trackTop
      val availableLift = (highestCrestBase - 1.dp.toPx()).coerceAtLeast(0f)
      val lift = min((baseLift * liftScale + beatLift) * amplitudeFraction, availableLift)
      val joinInset = trackHalf.coerceAtLeast(1.dp.toPx())
      val ribbonStart = joinInset.coerceAtMost(waveEnd / 2f)
      val ribbonEnd = (waveEnd - joinInset).coerceAtLeast(ribbonStart)
      if (ribbonEnd - ribbonStart <= 1f || lift <= 0.25f) return

      fun ribbonTop(x: Float): Float {
        val edgeIn = smoothstep((x - ribbonStart) / (wavelength * 0.5f))
        val edgeOut = smoothstep((ribbonEnd - x) / (wavelength * 0.55f))
        val envelope = edgeIn * edgeOut
        val undulation = 0.60f + 0.40f * sin((x / wavelength) * twoPi - phase)
        val anchorY = if (wavyActive) min(highestCrestBase, baselineYAt(x)) else trackTop
        val targetY = anchorY - lift * undulation * envelope
        return min(targetY, baselineYAt(x)).coerceAtLeast(0f)
      }

      val step = 1.dp.toPx().coerceAtLeast(1f)
      val maxBaseline = if (wavyActive) (centerY - trackHalf + wavyTrackAmplitudePx * wavyHeightFrac + wavyTuckPx) else flatBaseline
      val topY = (highestCrestBase - lift).coerceAtLeast(0f)
      val startBaseY = baselineYAt(ribbonStart)
      val startY = ribbonTop(ribbonStart)

      path.reset()
      path.moveTo(ribbonStart, startBaseY)
      path.lineTo(ribbonStart, startY)
      crestPath.reset()
      crestPath.moveTo(ribbonStart, startY)
      var x = ribbonStart
      while (x < ribbonEnd) {
        x = min(x + step, ribbonEnd)
        val y = ribbonTop(x)
        path.lineTo(x, y)
        crestPath.lineTo(x, y)
      }
      if (wavyActive) {
        // Trace the bottom edge backwards along the exact top contour of the wavy seekbar.
        var bx = ribbonEnd
        path.lineTo(bx, baselineYAt(bx))
        while (bx > ribbonStart) {
          bx = (bx - step).coerceAtLeast(ribbonStart)
          path.lineTo(bx, baselineYAt(bx))
        }
      } else {
        path.lineTo(ribbonEnd, flatBaseline)
      }
      path.close()

      val glassTop: Color
      val glassMid: Color
      val glassCore: Color
      val glassBottom: Color
      val rimColor: Color
      val depthShadowColor: Color
      val sheenColor: Color
      if (isLightSurface) {
        // Luminous color-tinted ambient glass for light mode: vivid HSV hue without black mud.
        val hsv = FloatArray(3)
        android.graphics.Color.RGBToHSV(
          (tint.red * 255f).toInt().coerceIn(0, 255),
          (tint.green * 255f).toInt().coerceIn(0, 255),
          (tint.blue * 255f).toInt().coerceIn(0, 255),
          hsv,
        )
        hsv[1] = (hsv[1] * 1.38f).coerceIn(0.46f, 0.90f)
        hsv[2] = hsv[2].coerceIn(0.58f, 0.88f)
        val ambientTint = Color(android.graphics.Color.HSVToColor(hsv))
        glassTop = lerp(ambientTint, Color.White, 0.34f).copy(alpha = (topAlpha * 0.92f).coerceIn(0.32f, 0.50f))
        glassMid = ambientTint.copy(alpha = (midAlpha * 0.78f).coerceIn(0.18f, 0.32f))
        glassCore = lerp(ambientTint, Color.White, 0.08f).copy(alpha = (bottomAlpha * 0.86f).coerceIn(0.30f, 0.46f))
        glassBottom = ambientTint.copy(alpha = (bottomAlpha * 0.94f).coerceIn(0.36f, 0.54f))
        rimColor = lerp(ambientTint, Color.White, 0.22f).copy(alpha = (rimAlpha * 0.92f).coerceIn(0.54f, 0.82f))
        depthShadowColor = ambientTint.copy(alpha = 0.16f)
        sheenColor = lerp(ambientTint, Color.White, 0.52f).copy(alpha = 0.20f)
      } else {
        glassTop = lerp(tint, Color.White, 0.30f).copy(alpha = (topAlpha + 0.12f).coerceAtMost(0.72f))
        glassMid = tint.copy(alpha = (midAlpha + 0.14f).coerceAtMost(0.56f))
        glassCore = lerp(tint, Color.Black, 0.32f).copy(alpha = (bottomAlpha + 0.16f).coerceAtMost(0.70f))
        glassBottom = lerp(tint, Color.Black, 0.16f).copy(alpha = (bottomAlpha + 0.10f).coerceAtMost(0.64f))
        rimColor = lerp(tint, Color.White, 0.66f).copy(alpha = (rimAlpha + 0.08f).coerceAtMost(0.94f))
        depthShadowColor = Color.Black.copy(alpha = 0.28f)
        sheenColor = Color.White.copy(alpha = 0.26f)
      }

      // Soft ambient halo along each wave silhouette so stacked glass ribbons separate in 3D
      drawPath(
        path = crestPath,
        color = depthShadowColor,
        style =
          Stroke(
            width = 2.6.dp.toPx().coerceAtLeast(1.5f),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
          ),
      )

      drawPath(
        path = path,
        brush =
          Brush.verticalGradient(
            colorStops =
              arrayOf(
                0.00f to glassTop,
                0.38f to glassMid,
                0.78f to glassCore,
                1.00f to glassBottom,
              ),
            startY = topY,
            endY = maxBaseline,
          ),
      )

      // Tight upper glass refraction + subtle lower inner ambient depth
      val layerH = (maxBaseline - topY).coerceAtLeast(1f)
      val sheenHeight = layerH * (if (isLightSurface) 0.26f else 0.34f)
      clipPath(path) {
        drawRect(
          brush =
            Brush.verticalGradient(
              colors = listOf(sheenColor, Color.Transparent),
              startY = topY,
              endY = topY + sheenHeight,
            ),
          topLeft = Offset(ribbonStart, topY),
          size = Size(ribbonEnd - ribbonStart, sheenHeight),
        )
        val innerDepthH = layerH * 0.34f
        drawRect(
          brush =
            Brush.verticalGradient(
              colors = listOf(Color.Transparent, depthShadowColor.copy(alpha = if (isLightSurface) 0.16f else 0.28f)),
              startY = maxBaseline - innerDepthH,
              endY = maxBaseline,
            ),
          topLeft = Offset(ribbonStart, maxBaseline - innerDepthH),
          size = Size(ribbonEnd - ribbonStart, innerDepthH),
        )
      }

      // Crisp tinted glass rim separating stacked layers
      drawPath(
        path = crestPath,
        color = rimColor,
        style =
          Stroke(
            width = (if (isLightSurface) 1.35.dp else 1.25.dp).toPx().coerceAtLeast(1f),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
          ),
      )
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
    val beatImpact = beatPulse * outputVolume

    // Band-specific motion stays ordered rear > middle > front as stacked tinted glass layers.
    drawRibbon(
      path = lowRibbonPath,
      tint = tones.bass,
      topAlpha = 0.42f,
      midAlpha = 0.30f,
      bottomAlpha = 0.44f,
      rimAlpha = 0.56f,
      wavelength = 108.dp.toPx(),
      baseLift = 15.5.dp.toPx(),
      phase = lowPhase,
      liftScale = rearLiftScale,
      beatLift = 4.dp.toPx() * beatImpact,
    )
    drawRibbon(
      path = midRibbonPath,
      tint = tones.mid,
      topAlpha = 0.48f,
      midAlpha = 0.34f,
      bottomAlpha = 0.50f,
      rimAlpha = 0.68f,
      wavelength = 66.dp.toPx(),
      baseLift = 12.dp.toPx(),
      phase = midPhase,
      liftScale = middleLiftScale,
      beatLift = 3.dp.toPx() * beatImpact,
    )
    drawRibbon(
      path = highRibbonPath,
      tint = tones.treble,
      topAlpha = 0.54f,
      midAlpha = 0.38f,
      bottomAlpha = 0.56f,
      rimAlpha = 0.82f,
      wavelength = 40.dp.toPx(),
      baseLift = 9.dp.toPx(),
      phase = highPhase,
      liftScale = frontLiftScale,
      beatLift = 2.dp.toPx() * beatImpact,
    )
  }
}
