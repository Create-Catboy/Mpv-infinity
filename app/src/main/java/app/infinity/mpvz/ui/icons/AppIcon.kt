/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.icons

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.infinity.mpvz.ui.theme.LocalMotionPolicy
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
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
  val likeProgress = remember { Animatable(if (isFavorite) 1f else 0f) }
  val unlikeProgress = remember { Animatable(0f) }

  LaunchedEffect(isFavorite, reduceMotion) {
    if (isFavorite != previousFavorite) {
      previousFavorite = isFavorite
      if (reduceMotion) {
        likeProgress.snapTo(if (isFavorite) 1f else 0f)
        unlikeProgress.snapTo(0f)
      } else if (isFavorite) {
        unlikeProgress.snapTo(0f)
        likeProgress.snapTo(0f)
        likeProgress.animateTo(
          targetValue = 1f,
          animationSpec = tween(durationMillis = 680, easing = LinearEasing),
        )
      } else {
        likeProgress.snapTo(0f)
        unlikeProgress.snapTo(0f)
        unlikeProgress.animateTo(
          targetValue = 1f,
          animationSpec = tween(durationMillis = 320, easing = LinearEasing),
        )
        unlikeProgress.snapTo(0f)
      }
    }
  }

  val t = likeProgress.value
  val u = unlikeProgress.value
  val isLiking = isFavorite && t > 0f && t < 1f
  val isUnliking = !isFavorite && u > 0f && u < 1f

  val showFilledHeart = if (isLiking) t >= 0.18f else isFavorite

  var sx = 1f
  var sy = 1f
  var shakeFraction = 0f

  if (isLiking) {
    if (t < 0.18f) {
      val p = (t / 0.18f).coerceIn(0f, 1f)
      val eased = if (p < 0.5f) 2f * p * p else 1f - (-2f * p + 2f) * (-2f * p + 2f) / 2f
      sx = 1f + 0.14f * eased
      sy = 1f - 0.22f * eased
    } else {
      val p = ((t - 0.18f) / 0.82f).coerceIn(0f, 1f)
      val osc = (exp(-5.8 * p) * cos(14.0 * p)).toFloat()
      sx = 1f - 0.22f * osc
      sy = 1f + 0.26f * osc
    }
  } else if (isUnliking) {
    val p = u.coerceIn(0f, 1f)
    val deflate = 1f - (sin(p * PI) * 0.16).toFloat()
    sx = deflate
    sy = deflate
    shakeFraction = (sin(p * PI * 3.0) * (1.0 - p) * 0.10).toFloat()
  }

  val animatedTint by animateColorAsState(
    targetValue = if (showFilledHeart) activeTint else inactiveTint,
    animationSpec = tween(durationMillis = if (reduceMotion) 0 else 140),
    label = "favorite_heart_tint",
  )

  val sheenProgress = if (isLiking && t in 0.28f..0.90f) {
    ((t - 0.28f) / 0.62f).coerceIn(0f, 1f)
  } else {
    0f
  }

  Box(
    modifier = modifier
      .size(size)
      .graphicsLayer { clip = false },
    contentAlignment = Alignment.Center,
  ) {
    if (isLiking && t > 0.14f) {
      Canvas(
        modifier = Modifier
          .size(size)
          .graphicsLayer { clip = false },
      ) {
        val gp = ((t - 0.14f) / 0.86f).coerceIn(0f, 1f)
        val easedGp = 1f - (1f - gp) * (1f - gp) * (1f - gp)
        val glowAlpha = (sin(gp * PI) * 0.44).toFloat().coerceIn(0f, 1f)
        if (glowAlpha > 0.01f) {
          val center = Offset(this.size.width / 2f, this.size.height / 2f)
          val glowRadius = this.size.minDimension * (0.62f + 0.36f * easedGp)
          drawCircle(
            brush = Brush.radialGradient(
              colors = listOf(activeTint.copy(alpha = glowAlpha), Color.Transparent),
              center = center,
              radius = glowRadius,
            ),
            radius = glowRadius,
            center = center,
          )
        }
      }
    }

    MaterialIcon(
      imageVector = (if (showFilledHeart) Icons.RoundedFilled.Favorite else Icons.RoundedFilled.FavoriteBorder).resolve(false),
      contentDescription = contentDescription,
      tint = animatedTint,
      modifier = Modifier
        .size(size)
        .graphicsLayer {
          scaleX = sx
          scaleY = sy
          translationX = shakeFraction * this.size.width
          compositingStrategy = if (sheenProgress > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
        }
        .drawWithContent {
          drawContent()
          if (sheenProgress > 0f && sheenProgress < 1f) {
            val easedSp = 1f - (1f - sheenProgress) * (1f - sheenProgress) * (1f - sheenProgress)
            val sweepX = (-0.65f + 2.30f * easedSp) * this.size.width
            val bandHalf = this.size.width * 0.36f
            val sheenAlpha = (sin(sheenProgress * PI) * 0.58).toFloat().coerceIn(0f, 1f)
            drawRect(
              brush = Brush.linearGradient(
                colors = listOf(
                  Color.Transparent,
                  Color.White.copy(alpha = sheenAlpha),
                  Color.Transparent,
                ),
                start = Offset(sweepX - bandHalf, 0f),
                end = Offset(sweepX + bandHalf, this.size.height),
              ),
              blendMode = BlendMode.SrcAtop,
            )
          }
        },
    )
  }
}
