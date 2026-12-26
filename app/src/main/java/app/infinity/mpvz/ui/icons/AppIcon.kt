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
  val heartRotation = remember { Animatable(0f) }
  val burstProgress = remember { Animatable(0f) }

  LaunchedEffect(isFavorite, reduceMotion) {
    if (isFavorite != previousFavorite) {
      previousFavorite = isFavorite
      if (!reduceMotion) {
        if (isFavorite) {
          burstProgress.snapTo(0.01f)
          heartScale.animateTo(0.72f, tween(durationMillis = 55))
          launch {
            heartScale.animateTo(
              targetValue = 1.38f,
              animationSpec = spring(dampingRatio = 0.38f, stiffness = Spring.StiffnessMedium),
            )
            heartScale.animateTo(
              targetValue = 1f,
              animationSpec = spring(dampingRatio = 0.52f, stiffness = Spring.StiffnessMediumLow),
            )
          }
          launch {
            heartRotation.animateTo(-11f, tween(durationMillis = 70))
            heartRotation.animateTo(7f, tween(durationMillis = 90))
            heartRotation.animateTo(0f, spring(dampingRatio = 0.48f, stiffness = Spring.StiffnessMedium))
          }
          launch {
            burstProgress.animateTo(1f, tween(durationMillis = 520))
            burstProgress.snapTo(0f)
          }
        } else {
          heartRotation.snapTo(0f)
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
    animationSpec = tween(durationMillis = if (reduceMotion) 0 else 200),
    label = "favorite_heart_tint",
  )

  Box(
    modifier = modifier.size(size),
    contentAlignment = Alignment.Center,
  ) {
    val burst = burstProgress.value
    if (burst > 0f && burst < 1f) {
      Canvas(modifier = Modifier.size(size * 1.85f)) {
        val center = androidx.compose.ui.geometry.Offset(this.size.width / 2f, this.size.height / 2f)
        val maxR = this.size.minDimension * 0.48f
        val ringProgress = (burst * 1.25f).coerceIn(0f, 1f)
        val ringRadius = (this.size.minDimension * 0.18f) + (this.size.minDimension * 0.28f * ringProgress)
        val ringAlpha = (1f - ringProgress).coerceIn(0f, 1f) * 0.72f
        if (ringAlpha > 0.01f) {
          drawCircle(
            color = activeTint.copy(alpha = ringAlpha),
            radius = ringRadius,
            center = center,
            style = Stroke(width = (2.4.dp.toPx() * (1f - ringProgress * 0.75f)).coerceAtLeast(0.5f)),
          )
        }
        val sparkleCount = 8
        val eased = 1f - (1f - burst) * (1f - burst)
        val dotAlpha = (1f - ((burst - 0.35f) / 0.65f).coerceIn(0f, 1f)) * 0.92f
        if (dotAlpha > 0.01f) {
          for (i in 0 until sparkleCount) {
            val angleRad = Math.toRadians(i * (360.0 / sparkleCount) - 90.0 + (if (i % 2 == 0) 0.0 else 12.0))
            val dist = maxR * (0.36f + (if (i % 2 == 0) 0.64f else 0.48f) * eased)
            val dotRadius = (if (i % 2 == 0) 2.4.dp else 1.7.dp).toPx() * (1f - burst * 0.55f).coerceAtLeast(0.35f)
            val dx = center.x + (kotlin.math.cos(angleRad) * dist).toFloat()
            val dy = center.y + (kotlin.math.sin(angleRad) * dist).toFloat()
            val dotColor = if (i % 2 == 0) activeTint else androidx.compose.ui.graphics.lerp(activeTint, Color.White, 0.55f)
            drawCircle(
              color = dotColor.copy(alpha = dotAlpha),
              radius = dotRadius,
              center = androidx.compose.ui.geometry.Offset(dx, dy),
            )
          }
        }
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
          rotationZ = heartRotation.value
        },
    )
  }
}
