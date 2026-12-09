package com.llme.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.llme.app.LlmeNative
import com.llme.app.R
import com.llme.app.ui.ActiveMediaSession
import com.llme.app.ui.theme.CategoryColors
import com.llme.bridge.FfiMediaInfo
import com.llme.bridge.FfiOutputPlan
import com.llme.bridge.FfiTrackInfo
import com.llme.bridge.FfiTrackKind

@Composable
fun WorkspaceScreen(
    isTablet: Boolean,
    darkTheme: Boolean,
    session: ActiveMediaSession?,
    subTab: Int,
    hideFolderPath: Boolean,
    remuxPreviewPlan: FfiOutputPlan?,
    onSelectSubTab: (Int) -> Unit,
    onToggleHideFolderPath: (Boolean) -> Unit,
    onToggleTrack: (Int) -> Unit,
    onExtractTrack: (FfiTrackInfo) -> Unit,
    onSaveRemux: () -> Unit,
    onGoHome: () -> Unit
) {
    if (session == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.no_active_file),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(onClick = onGoHome, shape = RoundedCornerShape(14.dp)) {
                    Text(stringResource(R.string.go_home_btn))
                }
            }
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = subTab) {
            Tab(
                selected = subTab == 0,
                onClick = { onSelectSubTab(0) },
                text = { Text(stringResource(R.string.tab_mediainfo), fontWeight = FontWeight.SemiBold) }
            )
            Tab(
                selected = subTab == 1,
                onClick = { onSelectSubTab(1) },
                text = { Text(stringResource(R.string.tab_track_manager), fontWeight = FontWeight.SemiBold) }
            )
        }

        if (subTab == 0) {
            MediaInfoTabBody(
                isTablet = isTablet,
                darkTheme = darkTheme,
                info = session.info,
                hideFolderPath = hideFolderPath,
                onToggleHideFolderPath = onToggleHideFolderPath,
                modifier = Modifier.weight(1f)
            )
        } else {
            TrackManagerTabBody(
                isTablet = isTablet,
                darkTheme = darkTheme,
                session = session,
                remuxPreviewPlan = remuxPreviewPlan,
                onToggleTrack = onToggleTrack,
                onExtractTrack = onExtractTrack,
                onSaveRemux = onSaveRemux,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun MediaInfoTabBody(
    isTablet: Boolean,
    darkTheme: Boolean,
    info: FfiMediaInfo,
    hideFolderPath: Boolean,
    onToggleHideFolderPath: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var longPressedRow by remember { mutableStateOf<Pair<String, String>?>(null) }

    longPressedRow?.let { (label, value) ->
        AlertDialog(
            onDismissRequest = { longPressedRow = null },
            title = { Text(label) },
            text = { Text(value, fontFamily = FontFamily.Monospace) },
            confirmButton = {
                TextButton(onClick = {
                    copyTextToClipboard(context, label, value)
                    longPressedRow = null
                }) {
                    Text(stringResource(R.string.copy_value))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    copyTextToClipboard(context, label, "$label: $value")
                    longPressedRow = null
                }) {
                    Text(stringResource(R.string.copy_with_label))
                }
            }
        )
    }

    val cards = remember(info, darkTheme) {
        buildMediaInfoCards(context, info, darkTheme)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        // Quick Summary Bar + Export Actions
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = info.fileName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val vCount = info.tracks.count { it.kind == FfiTrackKind.VIDEO }
                val aCount = info.tracks.count { it.kind == FfiTrackKind.AUDIO }
                val sCount = info.tracks.count { it.kind == FfiTrackKind.SUBTITLE }
                val sizeStr = Formatter.formatShortFileSize(context, info.fileSize)
                val durStr = formatDurationUs(info.durationUs)
                Text(
                    text = "${info.formatName.substringBefore(',').uppercase()} · $durStr · $sizeStr · ${vCount}V / ${aCount}A / ${sCount}S",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = hideFolderPath,
                        onClick = { onToggleHideFolderPath(!hideFolderPath) },
                        label = { Text(stringResource(R.string.hide_folder_path)) }
                    )
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(
                        onClick = {
                            val report = LlmeNative.formatReport(info, null, hideFolderPath)
                            copyTextToClipboard(context, info.fileName, report)
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.copy_report))
                    }
                    OutlinedButton(
                        onClick = {
                            val report = LlmeNative.formatReport(info, null, hideFolderPath)
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, info.fileName)
                                putExtra(Intent.EXTRA_TEXT, report)
                            }
                            context.startActivity(Intent.createChooser(send, info.fileName))
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        if (isTablet) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(cards.size) { i ->
                    InfoSectionCard(card = cards[i], onLongPressRow = { l, v -> longPressedRow = l to v })
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(cards.size) { i ->
                    InfoSectionCard(card = cards[i], onLongPressRow = { l, v -> longPressedRow = l to v })
                }
            }
        }
    }
}

private data class InfoCardModel(
    val title: String,
    val badgeText: String?,
    val badgeBg: Color,
    val badgeFg: Color,
    val rows: List<Pair<String, String>>
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InfoSectionCard(
    card: InfoCardModel,
    onLongPressRow: (String, String) -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = card.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                if (card.badgeText != null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = card.badgeBg
                    ) {
                        Text(
                            text = card.badgeText,
                            color = card.badgeFg,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            for ((label, value) in card.rows) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .combinedClickable(
                            onClick = {},
                            onLongClick = { onLongPressRow(label, value) }
                        )
                        .padding(vertical = 4.dp, horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.width(110.dp)
                    )
                    Text(
                        text = value,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun TrackManagerTabBody(
    isTablet: Boolean,
    darkTheme: Boolean,
    session: ActiveMediaSession,
    remuxPreviewPlan: FfiOutputPlan?,
    onToggleTrack: (Int) -> Unit,
    onExtractTrack: (FfiTrackInfo) -> Unit,
    onSaveRemux: () -> Unit,
    modifier: Modifier = Modifier
) {
    val editableTracks = remember(session.info) {
        session.info.tracks.filter {
            it.kind == FfiTrackKind.VIDEO || it.kind == FfiTrackKind.AUDIO || it.kind == FfiTrackKind.SUBTITLE
        }
    }
    val selectedCount = session.selectedTrackIndices.size
    val allKept = selectedCount == editableTracks.size

    Column(modifier = modifier.fillMaxWidth()) {
        if (isTablet) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(editableTracks.size) { idx ->
                    val tr = editableTracks[idx]
                    TrackItemCard(
                        track = tr,
                        darkTheme = darkTheme,
                        checked = session.selectedTrackIndices.contains(tr.streamIndex),
                        onToggle = { onToggleTrack(tr.streamIndex) },
                        onExtract = { onExtractTrack(tr) }
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(editableTracks.size) { idx ->
                    val tr = editableTracks[idx]
                    TrackItemCard(
                        track = tr,
                        darkTheme = darkTheme,
                        checked = session.selectedTrackIndices.contains(tr.streamIndex),
                        onToggle = { onToggleTrack(tr.streamIndex) },
                        onExtract = { onExtractTrack(tr) }
                    )
                }
            }
        }

        // Sticky Save Bottom Bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 3.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (selectedCount == 0) {
                    Text(
                        text = stringResource(R.string.select_at_least_one),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                } else if (allKept) {
                    Text(
                        text = stringResource(R.string.no_change_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        val extLabel = remuxPreviewPlan?.extension?.uppercase() ?: "—"
                        Text(
                            text = "$selectedCount / ${editableTracks.size} tracks · .$extLabel",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Button(
                        onClick = onSaveRemux,
                        enabled = selectedCount > 0,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(stringResource(R.string.save_new_file), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackItemCard(
    track: FfiTrackInfo,
    darkTheme: Boolean,
    checked: Boolean,
    onToggle: () -> Unit,
    onExtract: () -> Unit
) {
    val (kindLabel, bg, fg) = when (track.kind) {
        FfiTrackKind.VIDEO -> Triple(
            "VIDEO",
            if (darkTheme) CategoryColors.VideoDarkBg else CategoryColors.VideoLightBg,
            if (darkTheme) CategoryColors.VideoDarkFg else CategoryColors.VideoLightFg
        )
        FfiTrackKind.AUDIO -> Triple(
            "AUDIO",
            if (darkTheme) CategoryColors.AudioDarkBg else CategoryColors.AudioLightBg,
            if (darkTheme) CategoryColors.AudioDarkFg else CategoryColors.AudioLightFg
        )
        else -> Triple(
            "SUB",
            if (darkTheme) CategoryColors.SubDarkBg else CategoryColors.SubLightBg,
            if (darkTheme) CategoryColors.SubDarkFg else CategoryColors.SubLightFg
        )
    }

    val detail = when (track.kind) {
        FfiTrackKind.VIDEO -> "${track.codecName.uppercase()} · ${track.width}x${track.height} · ${"%.2f".format(track.fps)} fps · ${track.hdrType}"
        FfiTrackKind.AUDIO -> "${track.codecName.uppercase()} · ${track.channels}ch (${track.channelLayout}) · ${track.sampleRate} Hz · ${track.language}"
        else -> "${track.codecName.uppercase()} · ${if (track.isBitmapSubtitle) "Image" else "Text"} · ${track.language}"
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Checkbox(checked = checked, onCheckedChange = { onToggle() })
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(shape = RoundedCornerShape(6.dp), color = bg) {
                        Text(
                            text = "$kindLabel #${track.streamIndex}",
                            color = fg,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    if (track.isDefault) {
                        Text("Default", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (track.isForced) {
                        Text("Forced", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
                if (track.title.isNotBlank()) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            FilledTonalIconButton(onClick = onExtract) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = stringResource(R.string.extract_track)
                )
            }
        }
    }
}

private fun buildMediaInfoCards(
    context: Context,
    info: FfiMediaInfo,
    darkTheme: Boolean
): List<InfoCardModel> {
    val list = mutableListOf<InfoCardModel>()
    val neutralBg = if (darkTheme) Color(0xFF262B34) else Color(0xFFE9ECF2)
    val neutralFg = if (darkTheme) Color(0xFFE2E6EE) else Color(0xFF1A1D24)

    list.add(
        InfoCardModel(
            title = "General",
            badgeText = info.formatName.substringBefore(',').uppercase(),
            badgeBg = neutralBg,
            badgeFg = neutralFg,
            rows = listOf(
                "File name" to info.fileName,
                "Format" to "${info.formatName} (${info.formatLongName})",
                "File size" to Formatter.formatShortFileSize(context, info.fileSize),
                "Duration" to formatDurationUs(info.durationUs),
                "Overall rate" to formatBitrate(info.overallBitrate)
            )
        )
    )

    for (tr in info.tracks) {
        when (tr.kind) {
            FfiTrackKind.VIDEO -> list.add(
                InfoCardModel(
                    title = "Video #${tr.streamIndex}",
                    badgeText = tr.hdrType,
                    badgeBg = if (darkTheme) CategoryColors.VideoDarkBg else CategoryColors.VideoLightBg,
                    badgeFg = if (darkTheme) CategoryColors.VideoDarkFg else CategoryColors.VideoLightFg,
                    rows = buildList {
                        add("Codec" to "${tr.codecName.uppercase()} (${tr.codecLongName})")
                        add("Resolution" to "${tr.width}x${tr.height} (SAR ${tr.sarNum}:${tr.sarDen})")
                        if (tr.fps > 0.0) add("Frame rate" to "%.3f fps".format(tr.fps))
                        if (tr.bitrate > 0L) add("Bitrate" to formatBitrate(tr.bitrate))
                        add("Bit depth" to "${tr.bitDepth}-bit (${tr.hdrType})")
                        if (tr.rotation != 0) add("Rotation" to "${tr.rotation}°")
                    }
                )
            )
            FfiTrackKind.AUDIO -> list.add(
                InfoCardModel(
                    title = "Audio #${tr.streamIndex}",
                    badgeText = tr.language.uppercase(),
                    badgeBg = if (darkTheme) CategoryColors.AudioDarkBg else CategoryColors.AudioLightBg,
                    badgeFg = if (darkTheme) CategoryColors.AudioDarkFg else CategoryColors.AudioLightFg,
                    rows = buildList {
                        add("Codec" to "${tr.codecName.uppercase()} (${tr.codecLongName})")
                        add("Channels" to "${tr.channels} (${tr.channelLayout})")
                        add("Sample rate" to "${tr.sampleRate} Hz")
                        if (tr.bitrate > 0L) add("Bitrate" to formatBitrate(tr.bitrate))
                        add("Language" to tr.language)
                        if (tr.title.isNotBlank()) add("Title" to tr.title)
                        if (tr.isDefault || tr.isForced) {
                            add("Flags" to listOfNotNull("Default".takeIf { tr.isDefault }, "Forced".takeIf { tr.isForced }).joinToString(", "))
                        }
                    }
                )
            )
            FfiTrackKind.SUBTITLE -> list.add(
                InfoCardModel(
                    title = "Subtitle #${tr.streamIndex}",
                    badgeText = if (tr.isBitmapSubtitle) "IMAGE" else "TEXT",
                    badgeBg = if (darkTheme) CategoryColors.SubDarkBg else CategoryColors.SubLightBg,
                    badgeFg = if (darkTheme) CategoryColors.SubDarkFg else CategoryColors.SubLightFg,
                    rows = buildList {
                        add("Format" to tr.codecName.uppercase())
                        add("Type" to if (tr.isBitmapSubtitle) "Image / Bitmap" else "Text")
                        add("Language" to tr.language)
                        if (tr.title.isNotBlank()) add("Title" to tr.title)
                        if (tr.isDefault || tr.isForced) {
                            add("Flags" to listOfNotNull("Default".takeIf { tr.isDefault }, "Forced".takeIf { tr.isForced }).joinToString(", "))
                        }
                    }
                )
            )
            else -> {}
        }
    }

    if (info.chapterCount > 0 || info.attachmentCount > 0) {
        list.add(
            InfoCardModel(
                title = "Chapters & Attachments",
                badgeText = null,
                badgeBg = neutralBg,
                badgeFg = neutralFg,
                rows = buildList {
                    if (info.chapterCount > 0) add("Chapters" to "${info.chapterCount} Chapters")
                    if (info.attachmentCount > 0) add("Attachments" to "${info.attachmentCount} present")
                }
            )
        )
    }

    return list
}

private fun formatDurationUs(us: Long): String {
    if (us <= 0L) return "00:00:00"
    val total = us / 1_000_000L
    val h = total / 3600L
    val m = (total % 3600L) / 60L
    val s = total % 60L
    return "%02d:%02d:%02d".format(h, m, s)
}

private fun formatBitrate(bps: Long): String {
    if (bps <= 0L) return "N/A"
    return if (bps >= 1_000_000L) "%.2f Mb/s".format(bps / 1_000_000.0) else "${bps / 1000L} kb/s"
}

private fun copyTextToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, context.getString(R.string.copied_toast), Toast.LENGTH_SHORT).show()
}
