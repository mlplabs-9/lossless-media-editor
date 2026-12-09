package com.llme.app.ui.screens

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.llme.app.R
import com.llme.app.data.RecentFileEntry

@Composable
fun HomeScreen(
    isTablet: Boolean,
    isOpeningFile: Boolean,
    bannerMessage: String?,
    missingRecentUri: String?,
    recentFiles: List<RecentFileEntry>,
    onPickUri: (Uri) -> Unit,
    onClickRecent: (RecentFileEntry) -> Unit,
    onRemoveMissingRecent: (String) -> Unit,
    onDismissBanner: () -> Unit
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onPickUri(uri)
    }
    val openPicker = {
        picker.launch(arrayOf("*/*", "video/*", "audio/*", "application/octet-stream"))
    }

    if (isTablet) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Column(
                modifier = Modifier.weight(0.45f),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SelectMediaHeroCard(isOpeningFile = isOpeningFile, onBrowse = openPicker)
                BannerCard(bannerMessage, missingRecentUri, onRemoveMissingRecent, onDismissBanner)
            }
            Column(
                modifier = Modifier.weight(0.55f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.recent_files_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                RecentFilesList(
                    recentFiles = recentFiles,
                    onClickRecent = onClickRecent,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                SelectMediaHeroCard(isOpeningFile = isOpeningFile, onBrowse = openPicker)
            }
            if (bannerMessage != null) {
                item {
                    BannerCard(bannerMessage, missingRecentUri, onRemoveMissingRecent, onDismissBanner)
                }
            }
            item {
                Text(
                    text = stringResource(R.string.recent_files_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            if (recentFiles.isEmpty()) {
                item {
                    EmptyRecentsCard()
                }
            } else {
                items(recentFiles, key = { it.uriString }) { entry ->
                    RecentFileRow(entry = entry, onClick = { onClickRecent(entry) })
                }
            }
        }
    }
}

@Composable
private fun SelectMediaHeroCard(
    isOpeningFile: Boolean,
    onBrowse: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    Text("LLME", color = Color.White, fontWeight = FontWeight.Black, fontSize = 15.sp)
                }
                Column {
                    Text(
                        text = stringResource(R.string.select_media_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.app_full_name),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(
                text = stringResource(R.string.select_media_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = onBrowse,
                enabled = !isOpeningFile,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                Spacer(Modifier.width(10.dp))
                Text(
                    text = if (isOpeningFile) "…" else stringResource(R.string.browse_files_btn),
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun BannerCard(
    message: String?,
    missingUri: String?,
    onRemoveMissing: (String) -> Unit,
    onDismiss: () -> Unit
) {
    if (message == null) return
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = message,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            if (missingUri != null) {
                TextButton(onClick = { onRemoveMissing(missingUri) }) {
                    Text(stringResource(R.string.remove_entry))
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.done_btn))
                }
            }
        }
    }
}

@Composable
private fun RecentFilesList(
    recentFiles: List<RecentFileEntry>,
    onClickRecent: (RecentFileEntry) -> Unit,
    modifier: Modifier = Modifier
) {
    if (recentFiles.isEmpty()) {
        EmptyRecentsCard()
    } else {
        LazyColumn(
            modifier = modifier,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(recentFiles, key = { it.uriString }) { entry ->
                RecentFileRow(entry = entry, onClick = { onClickRecent(entry) })
            }
        }
    }
}

@Composable
private fun EmptyRecentsCard() {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = stringResource(R.string.recent_files_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(20.dp)
        )
    }
}

@Composable
private fun RecentFileRow(
    entry: RecentFileEntry,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val isAudio = entry.containerLabel in setOf("M4A", "MP3", "FLAC", "OPUS", "OGG", "WAV", "MKA")
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = if (isAudio) Icons.Rounded.AudioFile else Icons.Rounded.Movie,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val sizeStr = if (entry.fileSizeBytes > 0L) {
                    Formatter.formatShortFileSize(context, entry.fileSizeBytes)
                } else {
                    ""
                }
                Text(
                    text = listOf(entry.containerLabel, sizeStr).filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
