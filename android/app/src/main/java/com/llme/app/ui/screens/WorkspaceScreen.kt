package com.llme.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.widthIn(max = 360.dp)
            ) {
                Text(
                    text = stringResource(R.string.no_active_file),
                    fontSize = 15.sp,
                    lineHeight = 22.sp,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = onGoHome,
                    shape = CircleShape,
                    modifier = Modifier.height(40.dp)
                ) {
                    Text(
                        text = stringResource(R.string.go_home_btn),
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
        return
    }

    val context = LocalContext.current
    val info = session.info
    var copyChoiceRow by remember { mutableStateOf<Pair<String, String>?>(null) }

    copyChoiceRow?.let { (label, value) ->
        AlertDialog(
            onDismissRequest = { copyChoiceRow = null },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(22.dp),
            title = {
                Text(
                    text = label,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium
                )
            },
            text = {
                Text(
                    text = value,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        copyTextToClipboard(context, label, value)
                        copyChoiceRow = null
                    },
                    shape = CircleShape
                ) {
                    Text(stringResource(R.string.copy_value))
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = {
                        copyTextToClipboard(context, label, "$label: $value")
                        copyChoiceRow = null
                    },
                    shape = CircleShape,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Text(stringResource(R.string.copy_with_label))
                }
            }
        )
    }

    val selectableTracks = remember(info) {
        info.tracks.filter {
            it.kind == FfiTrackKind.VIDEO ||
                it.kind == FfiTrackKind.AUDIO ||
                it.kind == FfiTrackKind.SUBTITLE
        }
    }
    val keptCount = selectableTracks.count { it.streamIndex in session.selectedTrackIndices }
    val allKept = selectableTracks.isNotEmpty() && keptCount == selectableTracks.size

    val reportText = remember(info, session.uri, hideFolderPath) {
        LlmeNative.formatReport(info, session.uri.toString(), hideFolderPath)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .widthIn(max = 820.dp)
                    .fillMaxSize(),
                contentPadding = PaddingValues(
                    start = if (isTablet) 20.dp else 14.dp,
                    end = if (isTablet) 20.dp else 14.dp,
                    top = if (isTablet) 16.dp else 12.dp,
                    bottom = if (subTab == 1) 108.dp else 32.dp
                ),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                // 1. Top File Summary Card
                item {
                    WorkspaceSummaryCard(
                        isTablet = isTablet,
                        darkTheme = darkTheme,
                        info = info,
                        onCopyReport = { copyTextToClipboard(context, "MediaInfo", reportText) },
                        onShareReport = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, info.fileName)
                                putExtra(Intent.EXTRA_TEXT, reportText)
                            }
                            context.startActivity(Intent.createChooser(send, info.fileName))
                        }
                    )
                }

                // 2. Segmented Pill Sub-Tabs (MediaInfo | Track Manager)
                item {
                    WorkspaceSubTabs(
                        subTab = subTab,
                        onSelectSubTab = onSelectSubTab
                    )
                }

                // 3. Active Tab Content
                if (subTab == 0) {
                    val cards = buildMediaInfoCards(
                        context = context,
                        info = info,
                        darkTheme = darkTheme,
                        generalTitle = context.getString(R.string.label_general),
                        chaptersTitle = context.getString(R.string.label_chapters)
                    )
                    cards.forEachIndexed { idx, card ->
                        item(key = "mi_${idx}_${card.title}") {
                            SpecSectionBlock(
                                card = card,
                                showHidePathToggle = idx == 0,
                                hideFolderPath = hideFolderPath,
                                onToggleHideFolderPath = onToggleHideFolderPath,
                                onTapRow = { k, v -> copyTextToClipboard(context, k, v) },
                                onLongPressRow = { k, v -> copyChoiceRow = k to v }
                            )
                        }
                    }
                } else {
                    if (allKept) {
                        item(key = "no_change_warn") {
                            val warnBg = if (darkTheme) CategoryColors.WarnDarkBg else CategoryColors.WarnLightBg
                            val warnFg = if (darkTheme) CategoryColors.WarnDarkFg else CategoryColors.WarnLightFg
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = warnBg,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = stringResource(R.string.no_change_hint),
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                    color = warnFg,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                )
                            }
                        }
                    }

                    val groups = listOf(
                        Triple(
                            FfiTrackKind.VIDEO,
                            R.string.label_video,
                            if (darkTheme) CategoryColors.VideoDarkFg else CategoryColors.VideoLightFg
                        ),
                        Triple(
                            FfiTrackKind.AUDIO,
                            R.string.label_audio,
                            if (darkTheme) CategoryColors.AudioDarkFg else CategoryColors.AudioLightFg
                        ),
                        Triple(
                            FfiTrackKind.SUBTITLE,
                            R.string.label_subtitles,
                            if (darkTheme) CategoryColors.SubDarkFg else CategoryColors.SubLightFg
                        )
                    )

                    groups.forEach { (kind, labelRes, dotColor) ->
                        val groupTracks = selectableTracks.filter { it.kind == kind }
                        if (groupTracks.isNotEmpty()) {
                            item(key = "tg_${kind.name}") {
                                TrackGroupCard(
                                    title = stringResource(labelRes),
                                    dotColor = dotColor,
                                    tracks = groupTracks,
                                    selectedIndices = session.selectedTrackIndices,
                                    onToggleTrack = onToggleTrack,
                                    onExtractTrack = onExtractTrack
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. Floating Pill Save Action Bar (Track Manager Tab Only)
        if (subTab == 1) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                MaterialTheme.colorScheme.background.copy(alpha = 0.92f),
                                MaterialTheme.colorScheme.background
                            )
                        )
                    )
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val extLabel = remuxPreviewPlan?.extension?.uppercase() ?: "—"
                        val summaryText = if (keptCount > 0) {
                            "$keptCount / ${selectableTracks.size} · $extLabel"
                        } else {
                            stringResource(R.string.select_at_least_one)
                        }
                        Text(
                            text = summaryText,
                            fontSize = 13.sp,
                            fontWeight = if (keptCount > 0) FontWeight.Medium else FontWeight.Normal,
                            color = if (keptCount > 0) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp)
                        )
                        Button(
                            onClick = onSaveRemux,
                            enabled = keptCount > 0,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                            modifier = Modifier.height(38.dp)
                        ) {
                            Text(
                                text = "${stringResource(R.string.save_new_file)} →",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkspaceSummaryCard(
    isTablet: Boolean,
    darkTheme: Boolean,
    info: FfiMediaInfo,
    onCopyReport: () -> Unit,
    onShareReport: () -> Unit
) {
    val context = LocalContext.current
    val vCount = info.tracks.count { it.kind == FfiTrackKind.VIDEO }
    val aCount = info.tracks.count { it.kind == FfiTrackKind.AUDIO }
    val sCount = info.tracks.count { it.kind == FfiTrackKind.SUBTITLE }
    val vDot = if (darkTheme) CategoryColors.VideoDarkFg else CategoryColors.VideoLightFg
    val aDot = if (darkTheme) CategoryColors.AudioDarkFg else CategoryColors.AudioLightFg
    val sDot = if (darkTheme) CategoryColors.SubDarkFg else CategoryColors.SubLightFg

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = info.fileName,
                    fontSize = if (isTablet) 21.sp else 18.sp,
                    lineHeight = if (isTablet) 28.sp else 24.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = (-0.4).sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.align(Alignment.CenterVertically)
                    ) {
                        if (vCount > 0) CountDotPill(vDot, "${vCount}V")
                        if (aCount > 0) CountDotPill(aDot, "${aCount}A")
                        if (sCount > 0) CountDotPill(sDot, "${sCount}S")
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SoftActionPill(
                            icon = Icons.Rounded.ContentCopy,
                            label = stringResource(R.string.copy_report),
                            onClick = onCopyReport
                        )
                        SoftActionPill(
                            icon = Icons.Rounded.Share,
                            label = stringResource(R.string.share_report),
                            onClick = onShareReport
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            val stats = listOf(
                stringResource(R.string.label_format) to info.formatName.substringBefore(',').uppercase(),
                stringResource(R.string.label_size) to Formatter.formatShortFileSize(context, info.fileSize),
                stringResource(R.string.label_duration) to formatDurationUs(info.durationUs),
                stringResource(R.string.label_bitrate) to formatBitrate(info.overallBitrate)
            )

            if (isTablet) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    stats.forEach { (k, v) ->
                        StatCell(label = k, value = v, modifier = Modifier.weight(1f))
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        StatCell(stats[0].first, stats[0].second, Modifier.weight(1f))
                        StatCell(stats[1].first, stats[1].second, Modifier.weight(1f))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        StatCell(stats[2].first, stats[2].second, Modifier.weight(1f))
                        StatCell(stats[3].first, stats[3].second, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun CountDotPill(dotColor: Color, text: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = text,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SoftActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.height(32.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun StatCell(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            fontSize = 11.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun WorkspaceSubTabs(
    subTab: Int,
    onSelectSubTab: (Int) -> Unit
) {
    Row(
        modifier = Modifier
            .height(38.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        SubTabPill(
            label = stringResource(R.string.tab_mediainfo),
            selected = subTab == 0,
            onClick = { onSelectSubTab(0) }
        )
        SubTabPill(
            label = stringResource(R.string.tab_track_manager),
            selected = subTab == 1,
            onClick = { onSelectSubTab(1) }
        )
    }
}

@Composable
private fun SubTabPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.height(30.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 16.dp)
        ) {
            Text(
                text = label,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

private data class InfoCardModel(
    val title: String,
    val dotColor: Color?,
    val badgeText: String?,
    val rows: List<Pair<String, String>>
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SpecSectionBlock(
    card: InfoCardModel,
    showHidePathToggle: Boolean,
    hideFolderPath: Boolean,
    onToggleHideFolderPath: (Boolean) -> Unit,
    onTapRow: (String, String) -> Unit,
    onLongPressRow: (String, String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (card.dotColor != null) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(card.dotColor)
                    )
                }
                Text(
                    text = card.title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!card.badgeText.isNullOrBlank()) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Text(
                            text = card.badgeText,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            if (showHidePathToggle) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { onToggleHideFolderPath(!hideFolderPath) }
                        .padding(horizontal = 4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.hide_folder_path),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Switch(
                        checked = hideFolderPath,
                        onCheckedChange = onToggleHideFolderPath,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                            checkedTrackColor = MaterialTheme.colorScheme.primary,
                            uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                            uncheckedBorderColor = MaterialTheme.colorScheme.outline
                        )
                    )
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                card.rows.forEachIndexed { idx, (k, v) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 46.dp)
                            .combinedClickable(
                                onClick = { onTapRow(k, v) },
                                onLongClick = { onLongPressRow(k, v) }
                            )
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = k,
                            fontSize = 13.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 14.dp)
                        )
                        Text(
                            text = v,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.End,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                    if (idx < card.rows.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrackGroupCard(
    title: String,
    dotColor: Color,
    tracks: List<FfiTrackInfo>,
    selectedIndices: Set<Int>,
    onToggleTrack: (Int) -> Unit,
    onExtractTrack: (FfiTrackInfo) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 2.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = title,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                tracks.forEachIndexed { idx, track ->
                    val kept = track.streamIndex in selectedIndices
                    val displayTitle = track.title.ifBlank {
                        when (track.kind) {
                            FfiTrackKind.VIDEO -> "Video #${track.streamIndex}"
                            FfiTrackKind.AUDIO -> "Audio #${track.streamIndex}"
                            FfiTrackKind.SUBTITLE -> "Subtitle #${track.streamIndex}"
                            else -> "Track #${track.streamIndex}"
                        }
                    }
                    val detailLine = buildTrackDetailLine(track)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 68.dp)
                            .clickable { onToggleTrack(track.streamIndex) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(if (kept) MaterialTheme.colorScheme.primary else Color.Transparent)
                                .border(
                                    width = 1.5.dp,
                                    color = if (kept) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (kept) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .alpha(if (kept) 1f else 0.45f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = displayTitle,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                TrackMiniTag(track.codecName.uppercase())
                                if (track.language.isNotBlank() && !track.language.equals("und", ignoreCase = true)) {
                                    TrackMiniTag(track.language.uppercase())
                                }
                                if (track.isDefault) TrackMiniTag("Default")
                                if (track.isForced) TrackMiniTag("Forced")
                                if (track.kind == FfiTrackKind.SUBTITLE) {
                                    TrackMiniTag(if (track.isBitmapSubtitle) "IMAGE" else "TEXT")
                                }
                            }
                            if (detailLine.isNotBlank()) {
                                Text(
                                    text = detailLine,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = { onExtractTrack(track) },
                            shape = CircleShape,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            contentPadding = PaddingValues(horizontal = 13.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.extract_track),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }

                    if (idx < tracks.lastIndex) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackMiniTag(text: String) {
    Surface(
        shape = CircleShape,
        color = Color.Transparent,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

private fun buildTrackDetailLine(track: FfiTrackInfo): String = when (track.kind) {
    FfiTrackKind.VIDEO -> buildList {
        if (track.width > 0 && track.height > 0) add("${track.width}×${track.height}")
        if (track.fps > 0.0) add("%.2f fps".format(track.fps))
        if (track.hdrType.isNotBlank()) add(track.hdrType)
    }.joinToString(" · ")
    FfiTrackKind.AUDIO -> buildList {
        if (track.channels > 0) {
            val ch = if (track.channelLayout.isNotBlank()) "${track.channels} ch (${track.channelLayout})" else "${track.channels} ch"
            add(ch)
        }
        if (track.sampleRate > 0) add("${track.sampleRate / 1000} kHz")
        if (track.bitrate > 0L) add(formatBitrate(track.bitrate))
    }.joinToString(" · ")
    FfiTrackKind.SUBTITLE -> if (track.isBitmapSubtitle) "Bitmap subtitle" else "Text subtitle"
    else -> ""
}

private fun buildMediaInfoCards(
    context: Context,
    info: FfiMediaInfo,
    darkTheme: Boolean,
    generalTitle: String,
    chaptersTitle: String
): List<InfoCardModel> {
    val list = mutableListOf<InfoCardModel>()
    val vDot = if (darkTheme) CategoryColors.VideoDarkFg else CategoryColors.VideoLightFg
    val aDot = if (darkTheme) CategoryColors.AudioDarkFg else CategoryColors.AudioLightFg
    val sDot = if (darkTheme) CategoryColors.SubDarkFg else CategoryColors.SubLightFg

    list.add(
        InfoCardModel(
            title = generalTitle,
            dotColor = null,
            badgeText = info.formatName.substringBefore(',').uppercase(),
            rows = listOf(
                "File" to info.fileName,
                "Format" to "${info.formatName.uppercase()} (${info.formatLongName})",
                "Size" to Formatter.formatShortFileSize(context, info.fileSize),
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
                    dotColor = vDot,
                    badgeText = tr.hdrType.ifBlank { null },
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
                    dotColor = aDot,
                    badgeText = tr.language.ifBlank { "UND" }.uppercase(),
                    rows = buildList {
                        add("Codec" to "${tr.codecName.uppercase()} (${tr.codecLongName})")
                        add("Channels" to "${tr.channels} (${tr.channelLayout})")
                        add("Sample rate" to "${tr.sampleRate} Hz")
                        if (tr.bitrate > 0L) add("Bitrate" to formatBitrate(tr.bitrate))
                        add("Language" to tr.language)
                        if (tr.title.isNotBlank()) add("Title" to tr.title)
                        if (tr.isDefault || tr.isForced) {
                            add(
                                "Flags" to listOfNotNull(
                                    "Default".takeIf { tr.isDefault },
                                    "Forced".takeIf { tr.isForced }
                                ).joinToString(", ")
                            )
                        }
                    }
                )
            )
            FfiTrackKind.SUBTITLE -> list.add(
                InfoCardModel(
                    title = "Subtitle #${tr.streamIndex}",
                    dotColor = sDot,
                    badgeText = if (tr.isBitmapSubtitle) "IMAGE" else "TEXT",
                    rows = buildList {
                        add("Format" to tr.codecName.uppercase())
                        add("Type" to if (tr.isBitmapSubtitle) "Image / Bitmap" else "Text")
                        add("Language" to tr.language)
                        if (tr.title.isNotBlank()) add("Title" to tr.title)
                        if (tr.isDefault || tr.isForced) {
                            add(
                                "Flags" to listOfNotNull(
                                    "Default".takeIf { tr.isDefault },
                                    "Forced".takeIf { tr.isForced }
                                ).joinToString(", ")
                            )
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
                title = chaptersTitle,
                dotColor = null,
                badgeText = null,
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
