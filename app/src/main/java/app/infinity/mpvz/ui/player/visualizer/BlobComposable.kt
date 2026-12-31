/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.visualizer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.opengl.GLSurfaceView
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sin

@Composable
internal fun BlobOverlay(
  modifier: Modifier = Modifier,
  palette: VisualizerPalette,
  isSheetOpen: Boolean = false,
  volumeScale: Float = 1f,
  features: AudioFeatures,
) = VisualizerOverlay(
  modifier = modifier,
  palette = palette,
  isSheetOpen = isSheetOpen,
  volumeScale = volumeScale,
  features = features,
  factory = { ctx, features, p -> BlobVisualizerView(ctx, features, p) },
)

@Composable
internal fun GalaxyOverlay(
  modifier: Modifier = Modifier,
  palette: VisualizerPalette,
  isSheetOpen: Boolean = false,
  volumeScale: Float = 1f,
  features: AudioFeatures,
) = VisualizerOverlay(
  modifier = modifier,
  palette = palette,
  isSheetOpen = isSheetOpen,
  volumeScale = volumeScale,
  features = features,
  factory = { ctx, features, p -> GalaxyVisualizerView(ctx, features, p) },
)

@Composable
internal fun ParticleOverlay(
  modifier: Modifier = Modifier,
  palette: VisualizerPalette,
  isSheetOpen: Boolean = false,
  volumeScale: Float = 1f,
  features: AudioFeatures,
) = VisualizerOverlay(
  modifier = modifier,
  palette = palette,
  isSheetOpen = isSheetOpen,
  volumeScale = volumeScale,
  features = features,
  factory = { ctx, features, p -> ParticleVisualizerView(ctx, features, p) },
)

internal interface PaletteConsumer {
  fun updatePalette(value: VisualizerPalette)
}

@Composable
private fun <T> VisualizerOverlay(
  modifier: Modifier = Modifier,
  palette: VisualizerPalette,
  isSheetOpen: Boolean = false,
  volumeScale: Float = 1f,
  features: AudioFeatures,
  factory: (android.content.Context, AudioFeatures, VisualizerPalette) -> T,
) where T : VisualizerTextureView, T : PaletteConsumer {
  LaunchedEffect(volumeScale) {
    features.volumeScale = volumeScale
  }

  // Share a single AudioSpectrumAnalyzer per AudioFeatures instance so Blob/Galaxy/Particle and
  // the seekbar waves never spawn competing Android Visualizer instances on the same session.
  SharedAudioSpectrumCaptureEffect(
    features = features,
    enabled = !isSheetOpen,
  )

  AndroidView(
    factory = { ctx ->
      factory(ctx, features, palette).apply {
        layoutParams =
          ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
          )
      }
    },
    modifier = modifier,
    update = { view ->
      view.updatePalette(palette)
      if (isSheetOpen) {
        // A sheet fully covers the expensive renderer. Keep the last frame but stop the
        // continuous render loop (particle/galaxy renderers otherwise burn GPU underneath it).
        view.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
      } else {
        view.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
      }
    },
  )
}

/** Lightweight feature state shared by every renderer and the audio-reactive seekbar. */
@Composable
internal fun rememberAudioVisualizerFeatures(
  isPlaying: Boolean,
  volumeScale: Float,
): AudioFeatures {
  val features = remember { AudioFeatures() }
  val scope = rememberCoroutineScope()

  LaunchedEffect(volumeScale) {
    features.volumeScale = volumeScale.coerceIn(0f, 1f)
  }

  DisposableEffect(isPlaying) {
    val job =
      scope.launch(Dispatchers.Default) {
        while (isActive) {
          val captureEpoch = features.lastCaptureNanos
          val realCapture = features.active && features.hasRecentCapture(1_500_000_000L)
          if (!realCapture && isPlaying) {
            val time = System.nanoTime() / 1_000_000_000f
            // A real capture can land while the idle frame is being synthesized. Re-check the
            // capture epoch right before writing so fresh analyzer data is never clobbered.
            if (features.lastCaptureNanos == captureEpoch) {
              features.energy = 0.025f + sin(time * 0.72f) * 0.006f
              features.bass = 0.018f + sin(time * 0.55f) * 0.004f
              features.mid = 0.014f + sin(time * 0.83f) * 0.003f
              features.treble = 0.010f + sin(time * 1.05f) * 0.002f
              features.beat = 0f
              features.centroid = 0.35f
              features.active = false
            }
          } else if (!isPlaying) {
            features.decay(0.90f, beatFactor = 0.75f)
          }
          delay(33)
        }
      }
    onDispose { job.cancel() }
  }
  return features
}

private class SharedCaptureHandle(
  val analyzer: AudioSpectrumAnalyzer,
  var refCount: Int = 0,
  var job: kotlinx.coroutines.Job? = null,
  @Volatile var isPlaying: Boolean = true,
  @Volatile var preferredSessionIdProvider: () -> Int = { 0 },
)

private object SharedAudioSpectrumCaptureRegistry {
  private val lock = Any()
  private val handles = java.util.IdentityHashMap<AudioFeatures, SharedCaptureHandle>()
  private val scope = kotlinx.coroutines.CoroutineScope(
    kotlinx.coroutines.SupervisorJob() + Dispatchers.Default,
  )

  fun acquire(
    features: AudioFeatures,
    preferredSessionIdProvider: () -> Int,
    isPlaying: Boolean,
  ) {
    synchronized(lock) {
      val handle = handles.getOrPut(features) {
        SharedCaptureHandle(AudioSpectrumAnalyzer(features))
      }
      handle.preferredSessionIdProvider = preferredSessionIdProvider
      handle.isPlaying = isPlaying
      handle.refCount++
      if (handle.job == null) {
        handle.job = scope.launch {
          var boundSessionId = -1
          var lastPreferredSessionId = -1
          var silentPolls = 0
          var startedOnce = false
          while (isActive) {
            val preferredSessionId = runCatching { handle.preferredSessionIdProvider() }.getOrDefault(0)
            val captureFresh = features.active && features.hasRecentCapture(1_500_000_000L)
            val currentPeak = maxOf(features.energy, features.subBass, features.bass, features.mid, features.treble)
            if (handle.isPlaying && captureFresh && currentPeak <= 0.006f) {
              silentPolls++
            } else {
              silentPolls = 0
            }
            val preferredChanged = preferredSessionId != lastPreferredSessionId
            val shouldFailover = silentPolls >= 2 && preferredSessionId > 0
            if (!startedOnce || !captureFresh || preferredChanged || shouldFailover) {
              lastPreferredSessionId = preferredSessionId
              val targetSessionId = when {
                shouldFailover -> if (boundSessionId == preferredSessionId) 0 else preferredSessionId
                preferredSessionId > 0 -> preferredSessionId
                else -> 0
              }
              val ok = if (targetSessionId > 0) {
                if (handle.analyzer.start(targetSessionId).isSuccess) {
                  boundSessionId = targetSessionId
                  true
                } else if (handle.analyzer.start(0).isSuccess) {
                  boundSessionId = 0
                  true
                } else {
                  false
                }
              } else {
                if (handle.analyzer.start(0).isSuccess) {
                  boundSessionId = 0
                  true
                } else {
                  false
                }
              }
              if (ok) startedOnce = true
              if (shouldFailover) silentPolls = 0
            }
            delay(if (startedOnce) 750L else 400L)
          }
        }
      }
    }
  }

  fun updatePlaying(features: AudioFeatures, isPlaying: Boolean) {
    synchronized(lock) {
      handles[features]?.isPlaying = isPlaying
    }
  }

  fun release(features: AudioFeatures) {
    val analyzerToStop: AudioSpectrumAnalyzer?
    synchronized(lock) {
      val handle = handles[features] ?: return
      handle.refCount = (handle.refCount - 1).coerceAtLeast(0)
      if (handle.refCount == 0) {
        handles.remove(features)
        handle.job?.cancel()
        handle.job = null
        analyzerToStop = handle.analyzer
      } else {
        analyzerToStop = null
      }
    }
    analyzerToStop?.stop(resetFeatures = false)
  }
}

/** Single-owner reference-counted Visualizer capture shared across all overlays using [features]. */
@Composable
internal fun SharedAudioSpectrumCaptureEffect(
  features: AudioFeatures,
  enabled: Boolean,
  isPlaying: Boolean = true,
  requestPermission: Boolean = true,
) {
  val context = LocalContext.current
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

  LaunchedEffect(enabled, hasRecordPermission, requestPermission) {
    if (enabled && requestPermission && !hasRecordPermission) {
      recordPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }
  }

  LaunchedEffect(features, isPlaying) {
    SharedAudioSpectrumCaptureRegistry.updatePlaying(features, isPlaying)
  }

  DisposableEffect(enabled, hasRecordPermission, features) {
    val active = enabled && hasRecordPermission
    if (active) {
      SharedAudioSpectrumCaptureRegistry.acquire(
        features = features,
        preferredSessionIdProvider = {
          (context as? app.infinity.mpvz.ui.player.PlayerActivity)?.nativeAudioSessionId() ?: 0
        },
        isPlaying = isPlaying,
      )
    }
    onDispose {
      if (active) {
        SharedAudioSpectrumCaptureRegistry.release(features)
      }
    }
  }
}
