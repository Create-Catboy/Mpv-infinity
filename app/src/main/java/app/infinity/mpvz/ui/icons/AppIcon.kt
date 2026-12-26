/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.icons

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.ui.theme.LocalMotionPolicy
import kotlinx.coroutines.launch
import androidx.compose.material3.Icon as MaterialIcon

@Immutable
class AppIcon(
  private val ltrImageVector: ImageVector,
  private val rtlImageVector: ImageVector? = null,
  val mirrorInRtl: Boolean = false,
) {
  internal fun resolve(isRtl: Boolean): ImageVector = if (isRtl) rtlImageVector ?: ltrImageVector else ltrImageVector

  internal fun hasExplicitRtlSource(): Boolean = rtlImageVector != null
}

@Composable
fun Icon(
  imageVector: AppIcon,
  contentDescription: String?,
  modifier: Modifier = Modifier,
  tint: Color = LocalContentColor.current,
) {
  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  val resolvedVector = imageVector.resolve(isRtl)
  val reduceMotion = LocalMotionPolicy.current.reduceMotion

  var lastVector by remember { mutableStateOf(resolvedVector) }
  val morphScale = remember { Animatable(1f) }
  val morphAlpha = remember { Animatable(1f) }
  val morphRotation = remember { Animatable(0f) }

  LaunchedEffect(resolvedVector, reduceMotion) {
    if (resolvedVector != lastVector) {
      lastVector = resolvedVector
      if (!reduceMotion) {
        morphScale.snapTo(0.70f)
        morphAlpha.snapTo(0.35f)
        morphRotation.snapTo(-10f)
        launch {
          morphScale.animateTo(
            1f,
            spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
          )
        }
        launch {
          morphAlpha.animateTo(1f, tween(durationMillis = 160))
        }
        launch {
          morphRotation.animateTo(
            0f,
            spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
          )
        }
      }
    }
  }

  val animatedTint by animateColorAsState(
    targetValue = tint,
    animationSpec = tween(durationMillis = if (reduceMotion) 0 else 180),
    label = "app_icon_tint",
  )

  val mirroredModifier =
    if (isRtl && !imageVector.hasExplicitRtlSource() && imageVector.mirrorInRtl) {
      modifier.scale(scaleX = -1f, scaleY = 1f)
    } else {
      modifier
    }

  MaterialIcon(
    imageVector = resolvedVector,
    contentDescription = contentDescription,
    modifier = mirroredModifier.graphicsLayer {
      scaleX = morphScale.value
      scaleY = morphScale.value
      alpha = morphAlpha.value
      rotationZ = morphRotation.value
    },
    tint = animatedTint,
  )
}

@Composable
fun AnimatedFavoriteIcon(
  isFavorite: Boolean,
  contentDescription: String?,
  activeTint: Color,
  inactiveTint: Color,
  size: Dp = 30.dp,
  modifier: Modifier = Modifier,
) {
  val reduceMotion = LocalMotionPolicy.current.reduceMotion
  var previousFavorite by remember { mutableStateOf(isFavorite) }
  val heartScale = remember { Animatable(1f) }
  val burstProgress = remember { Animatable(0f) }

  LaunchedEffect(isFavorite, reduceMotion) {
    if (isFavorite != previousFavorite) {
      previousFavorite = isFavorite
      if (!reduceMotion) {
        if (isFavorite) {
          heartScale.snapTo(0.62f)
          burstProgress.snapTo(0.01f)
          launch {
            heartScale.animateTo(
              targetValue = 1.28f,
              animationSpec = spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMedium),
            )
            heartScale.animateTo(
              targetValue = 1f,
              animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
            )
          }
          launch {
            burstProgress.animateTo(1f, tween(durationMillis = 420))
            burstProgress.snapTo(0f)
          }
        } else {
          heartScale.snapTo(0.82f)
          heartScale.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
          )
        }
      }
    }
  }

  val animatedTint by animateColorAsState(
    targetValue = if (isFavorite) activeTint else inactiveTint,
    animationSpec = tween(durationMillis = if (reduceMotion) 0 else 220),
    label = "favorite_heart_tint",
  )

  Box(
    modifier = modifier.size(size),
    contentAlignment = Alignment.Center,
  ) {
    val burst = burstProgress.value
    if (burst > 0f && burst < 1f) {
      Canvas(modifier = Modifier.size(size * 1.45f)) {
        val ringRadius = (this.size.minDimension * 0.24f) + (this.size.minDimension * 0.30f * burst)
        val ringAlpha = (1f - burst).coerceIn(0f, 1f) * 0.65f
        drawCircle(
          color = activeTint.copy(alpha = ringAlpha),
          radius = ringRadius,
          style = Stroke(width = (2.2.dp.toPx() * (1f - burst * 0.65f)).coerceAtLeast(0.6f)),
        )
      }
    }
    MaterialIcon(
      imageVector = (if (isFavorite) Icons.RoundedFilled.Favorite else Icons.RoundedFilled.FavoriteBorder).resolve(false),
      contentDescription = contentDescription,
      tint = animatedTint,
      modifier = Modifier
        .size(size)
        .graphicsLayer {
          scaleX = heartScale.value
          scaleY = heartScale.value
        },
    )
  }
}
