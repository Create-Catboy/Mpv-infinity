/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.player.controls.components.sheets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.infinity.mpvz.presentation.components.PlayerSheet

data class AudioPropertyItem(
  val label: String,
  val value: String,
)

@Composable
fun AudioPropertiesSheet(
  properties: List<AudioPropertyItem>,
  engineLabel: String = "MPV",
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
  val sheetBackdropColor = if (isDark) Color(0xFF14161D).copy(alpha = 0.86f) else Color(0xFFF6F7FB).copy(alpha = 0.92f)
  val cardFill = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f)
  val cardBorder = if (isDark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.08f)
  val titleColor = if (isDark) Color.White.copy(alpha = 0.72f) else MaterialTheme.colorScheme.onSurfaceVariant
  val valueColor = if (isDark) Color.White.copy(alpha = 0.94f) else MaterialTheme.colorScheme.onSurface
  val engineChipFill = MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.24f else 0.14f)
  val engineChipBorder = MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.48f else 0.32f)
  val engineChipText = if (isDark) Color.White else MaterialTheme.colorScheme.primary

  PlayerSheet(
    onDismissRequest = onDismissRequest,
    surfaceColor = sheetBackdropColor,
    modifier = modifier,
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .background(sheetBackdropColor)
          .verticalScroll(rememberScrollState())
          .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 48.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "AUDIO PROPERTIES",
          style = MaterialTheme.typography.labelMedium,
          color = titleColor,
          letterSpacing = 2.sp,
          fontWeight = FontWeight.SemiBold,
        )
        Surface(
          shape = RoundedCornerShape(10.dp),
          color = engineChipFill,
          border = BorderStroke(0.85.dp, engineChipBorder),
        ) {
          Text(
            text = "ENGINE · $engineLabel",
            style = MaterialTheme.typography.labelSmall,
            color = engineChipText,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
          )
        }
      }

      Spacer(modifier = Modifier.height(16.dp))

      properties.forEachIndexed { index, prop ->
        Column(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(14.dp))
              .background(cardFill)
              .border(0.75.dp, cardBorder, RoundedCornerShape(14.dp))
              .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
          Text(
            text = prop.label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.sp,
          )
          Spacer(modifier = Modifier.height(4.dp))
          Text(
            text = prop.value.ifBlank { "Unknown" },
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = valueColor,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
          )
        }
        if (index < properties.lastIndex) {
          Spacer(modifier = Modifier.height(10.dp))
        }
      }
    }
  }
}
