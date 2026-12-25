/*
 * SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0
 *
 * Copyright (c) 2026 ZHINFINITY. Mpv∞ Covered Code.
 * See LICENSE for terms.
 */

package app.infinity.mpvz.ui.browser.dialogs

import app.infinity.mpvz.presentation.components.playerGlassOverlay
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import app.infinity.mpvz.domain.media.model.Video
import app.infinity.mpvz.ui.icons.Icon
import app.infinity.mpvz.ui.icons.Icons
import app.infinity.mpvz.ui.theme.AppShapeScale
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AddToPlaylistDialog(
  isOpen: Boolean,
  videos: List<Video>,
  onDismiss: () -> Unit,
  onSuccess: () -> Unit,
  isJellyfin: Boolean = false,
  modifier: Modifier = Modifier,
) {
  val viewModel: AddToPlaylistViewModel = viewModel()
  val playlistOptions by viewModel.playlistOptions.collectAsState()
  val scope = rememberCoroutineScope()
  var showCreateDialog by remember { mutableStateOf(false) }
  val context = LocalContext.current
  val isAudio = remember(videos) { videos.any { it.isAudio } }

  androidx.compose.runtime.LaunchedEffect(isOpen, isAudio, isJellyfin) {
    if (isOpen) {
      viewModel.loadPlaylists(isAudio = null, isJellyfin = isJellyfin)
    }
  }

  if (!isOpen) return

  if (showCreateDialog) {
    CreatePlaylistDialog(
      onDismiss = { showCreateDialog = false },
      onConfirm = { name ->
        scope.launch {
          viewModel.createAndAdd(name, videos, isJellyfin = isJellyfin)
          val message =
            if (isAudio) {
              if (videos.size == 1) {
                "Song added to \"$name\""
              } else {
                "${videos.size} songs added to \"$name\""
              }
            } else {
              if (videos.size == 1) {
                "Video added to \"$name\""
              } else {
                "${videos.size} videos added to \"$name\""
              }
            }
          Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
          showCreateDialog = false
          onSuccess()
          onDismiss()
        }
      },
    )
    return
  }

  val isDarkDialog = MaterialTheme.colorScheme.background.luminance() < 0.5f
  val dialogGlassFill = if (isDarkDialog) Color(0xFF161820).copy(alpha = 0.90f) else Color(0xFFF6F7FB).copy(alpha = 0.94f)
  val dialogGlassBorder = if (isDarkDialog) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.08f)

  AlertDialog(
    modifier = modifier.playerGlassOverlay()
      .background(dialogGlassFill, MaterialTheme.shapes.extraLarge)
      .border(1.dp, dialogGlassBorder, MaterialTheme.shapes.extraLarge),
    containerColor = androidx.compose.ui.graphics.Color.Transparent,
    tonalElevation = 0.dp,
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = stringResource(
          app.infinity.mpvz.R.string.playlist_actions_add_title,
          videos.size,
          if (isAudio) {
            stringResource(
              if (videos.size == 1) app.infinity.mpvz.R.string.playlist_actions_media_song
              else app.infinity.mpvz.R.string.playlist_actions_media_songs,
            )
          } else {
            stringResource(
              if (videos.size == 1) app.infinity.mpvz.R.string.playlist_actions_media_video
              else app.infinity.mpvz.R.string.playlist_actions_media_videos,
            )
          },
        ),
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.Bold,
      )
    },
    text = {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        // Create new playlist button
        OutlinedButton(
          onClick = { showCreateDialog = true },
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.extraLarge,
        ) {
          Icon(
            imageVector = Icons.RoundedFilled.Add,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text =
              androidx.compose.ui.res
                .stringResource(app.infinity.mpvz.R.string.ui_create_new_playlist),
            fontWeight = FontWeight.Medium,
          )
        }

        // Existing playlists
        if (playlistOptions.isNotEmpty()) {
          Text(
            text = stringResource(app.infinity.mpvz.R.string.playlist_actions_existing_heading),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
          )

          LazyColumn(
            modifier = Modifier.height(300.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 4.dp),
          ) {
            items(playlistOptions, key = { it.id }) { option ->
              PlaylistItemCard(
                option = option,
                onClick = {
                  scope.launch {
                    viewModel.addToPlaylist(option, videos, isJellyfin = isJellyfin)
                    val message =
                      if (isAudio) {
                        if (videos.size == 1) {
                          "Song added to \"${option.name}\""
                        } else {
                          "${videos.size} songs added to \"${option.name}\""
                        }
                      } else {
                        if (videos.size == 1) {
                          "Video added to \"${option.name}\""
                        } else {
                          "${videos.size} videos added to \"${option.name}\""
                        }
                      }
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    onSuccess()
                    onDismiss()
                  }
                },
              )
            }
          }
        } else {
          // Empty state
          EmptyPlaylistsMessage()
        }
      }
    },
    confirmButton = {
      Button(
        onClick = {
          onSuccess()
          onDismiss()
        },
        colors =
          ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
          ),
        shape = MaterialTheme.shapes.extraLarge,
      ) {
        Text(
          androidx.compose.ui.res
            .stringResource(app.infinity.mpvz.R.string.ui_done),
          fontWeight = FontWeight.Bold,
        )
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
      ) {
        Text(
          androidx.compose.ui.res
            .stringResource(app.infinity.mpvz.R.string.generic_cancel),
          fontWeight = FontWeight.Medium,
        )
      }
    },
    shape = MaterialTheme.shapes.extraLarge,
  )
}

@Composable
private fun PlaylistItemCard(
  option: PlaylistOption,
  onClick: () -> Unit,
) {
  val isDarkCard = MaterialTheme.colorScheme.background.luminance() < 0.5f
  Card(
    modifier =
      Modifier
        .fillMaxWidth()
        .heightIn(min = 64.dp)
        .clip(AppShapeScale.medium)
        .clickable(onClick = onClick),
    shape = AppShapeScale.medium,
    border = BorderStroke(
      0.75.dp,
      if (isDarkCard) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.08f),
    ),
    colors =
      CardDefaults.cardColors(
        containerColor = if (isDarkCard) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f),
      ),
  ) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(16.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = Icons.RoundedFilled.PlaylistPlay,
        contentDescription = null,
        modifier = Modifier.size(40.dp),
        tint = MaterialTheme.colorScheme.primary,
      )
      Spacer(modifier = Modifier.width(12.dp))
      Column(
        modifier = Modifier.weight(1f),
      ) {
        Text(
          text = option.name,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
          text = option.subtitle ?: stringResource(
            app.infinity.mpvz.R.string.playlist_actions_playlist_count,
            option.itemCount,
          ),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun EmptyPlaylistsMessage() {
  Card(
    modifier = Modifier.fillMaxWidth(),
    shape = AppShapeScale.medium,
    colors =
      CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
      ),
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .padding(24.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = Icons.RoundedFilled.PlaylistAdd,
        contentDescription = null,
        modifier = Modifier.size(48.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        text =
          androidx.compose.ui.res
            .stringResource(app.infinity.mpvz.R.string.ui_no_playlists_yet),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        text =
          androidx.compose.ui.res
            .stringResource(app.infinity.mpvz.R.string.ui_create_your_first_playlist_above),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun CreatePlaylistDialog(
  onDismiss: () -> Unit,
  onConfirm: (String) -> Unit,
) {
  var playlistName by remember { mutableStateOf("") }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text =
          androidx.compose.ui.res
            .stringResource(app.infinity.mpvz.R.string.ui_create_new_playlist),
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
      )
    },
    text = {
      OutlinedTextField(
        value = playlistName,
        onValueChange = { playlistName = it },
        label = {
          Text(
            androidx.compose.ui.res
              .stringResource(app.infinity.mpvz.R.string.ui_playlist_name),
          )
        },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
      )
    },
    confirmButton = {
      Button(
        onClick = {
          if (playlistName.isNotBlank()) {
            onConfirm(playlistName.trim())
          }
        },
        enabled = playlistName.isNotBlank(),
        shape = MaterialTheme.shapes.extraLarge,
      ) {
        Text(
          androidx.compose.ui.res
            .stringResource(app.infinity.mpvz.R.string.ui_create),
          fontWeight = FontWeight.Bold,
        )
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        shape = MaterialTheme.shapes.extraLarge,
      ) {
        Text(
          androidx.compose.ui.res
            .stringResource(app.infinity.mpvz.R.string.generic_cancel),
          fontWeight = FontWeight.Medium,
        )
      }
    },
    containerColor = MaterialTheme.colorScheme.surface,
    tonalElevation = 6.dp,
    shape = MaterialTheme.shapes.extraLarge,
  )
}

private fun formatDate(timestamp: Long): String {
  val sdf = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
  return sdf.format(Date(timestamp))
}
