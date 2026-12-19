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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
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
import com.llme.app.ui.ExternalTrackItem
import com.llme.app.ui.PrimaryTrackMetadataEdit
import com.llme.app.ui.components.formatShortDurUs
import com.llme.bridge.FfiChapterInfo
import com.llme.app.ui.components.formatHms
import com.llme.app.ui.components.usToRoundedSec
import com.llme.app.ui.components.TrimPanel
import com.llme.app.ui.TrimStartSnap
import com.llme.app.ui.TrimEndSnap
import com.llme.app.ui.theme.CategoryColors
import com.llme.bridge.FfiContainerCompatStatus
import com.llme.bridge.FfiContainerOption
import com.llme.bridge.FfiMediaInfo
import com.llme.bridge.FfiOutputPlan
import com.llme.bridge.FfiRemuxCompatibility
import com.llme.bridge.FfiTrackInfo
import com.llme.bridge.FfiTrackKind
import kotlin.math.abs

@Composable
fun WorkspaceScreen(
    isTablet: Boolean,
    darkTheme: Boolean,
    session: ActiveMediaSession?,
    subTab: Int,
    hideFolderPath: Boolean,
    isOpeningFile: Boolean = false,
    bannerMessage: String? = null,
    onDismissBanner: () -> Unit = {},
    remuxPreviewPlan: FfiOutputPlan?,
    remuxCompat: FfiRemuxCompatibility?,
    onSelectSubTab: (Int) -> Unit,
    onSelectTargetContainer: (String?) -> Unit,
    onExcludeIncompatibleTracks: () -> Unit,
    onRestoreAllTracks: () -> Unit,
    onAddExternalTrack: () -> Unit,
    onEditExternalTrack: (String) -> Unit,
    onRemoveExternalTrack: (String) -> Unit,
    onToggleHideFolderPath: (Boolean) -> Unit,
    onToggleTrack: (Int) -> Unit,
    onExtractTrack: (FfiTrackInfo) -> Unit,
    onEditPrimaryTrack: (FfiTrackInfo) -> Unit = {},
    onResetAllPrimaryEdits: () -> Unit = {},
    onTrimStartSec: (Long) -> Unit = {},
    onTrimEndSec: (Long) -> Unit = {},
    onTrimCommitStartKf: () -> Unit = {},
    onTrimCommitEndKf: () -> Unit = {},
    onTrimStartSnap: (TrimStartSnap) -> Unit = {},
    onTrimEndSnap: (TrimEndSnap) -> Unit = {},
    onTrimChapter: (FfiChapterInfo) -> Unit = {},
    onTrimReset: () -> Unit = {},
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
    val keptPrimaryCount = selectableTracks.count { it.streamIndex in session.selectedTrackIndices }
    val extCount = session.externalTracks.size
    val totalKept = keptPrimaryCount + extCount
    val allOriginalKept = selectableTracks.isNotEmpty() && keptPrimaryCount == selectableTracks.size
    val editedPrimaryCount = selectableTracks.count {
        it.streamIndex in session.selectedTrackIndices && it.streamIndex in session.primaryTrackEdits
    }
    val allUnchanged = allOriginalKept && extCount == 0 && editedPrimaryCount == 0

    val sourceExt = remember(info) {
        info.fileName.substringAfterLast('.', "")
            .lowercase()
            .ifBlank { info.formatName.substringBefore(',').lowercase() }
    }
    val effExt = remuxCompat?.effectiveContainer
        ?: remuxPreviewPlan?.extension
        ?: sourceExt.ifBlank { "mkv" }
    val isSameAsSource = remuxCompat?.isSameAsSource
        ?: (sourceExt.isNotBlank() && effExt.equals(sourceExt, ignoreCase = true))
    val incompatiblePrimarySet = remember(remuxCompat) {
        remuxCompat?.incompatibleIndices?.toSet().orEmpty()
    }
    val incompatibleExtPosSet = remember(remuxCompat) {
        remuxCompat?.incompatibleExternalPositions?.map { it.toInt() }?.toSet().orEmpty()
    }
    val totalIncompatCount = incompatiblePrimarySet.size + incompatibleExtPosSet.size
    val hasVideoSelected = selectableTracks.any {
        it.kind == FfiTrackKind.VIDEO && it.streamIndex in session.selectedTrackIndices
    }
    val fallbackContainer = if (hasVideoSelected) "mkv" else "mka"
    val videoFps = remember(info, session.selectedTrackIndices) {
        info.tracks.firstOrNull { it.kind == FfiTrackKind.VIDEO && it.streamIndex in session.selectedTrackIndices }?.fps
            ?: info.tracks.firstOrNull { it.kind == FfiTrackKind.VIDEO }?.fps
            ?: 0.0
    }
    val trimSummary = remember(session.trim, info.durationUs, hasVideoSelected) {
        session.trim.computeSummary(info.durationUs, hasVideoSelected)
    }
    val hasFloatingBar = subTab == 1 || subTab == 2 || subTab == 3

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
                    bottom = if (hasFloatingBar) 108.dp else 32.dp
                ),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                if (isOpeningFile) {
                    item(key = "ws_loading") {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(CircleShape)
                        )
                    }
                }

                if (!bannerMessage.isNullOrBlank()) {
                    item(key = "ws_banner") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = bannerMessage,
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = onDismissBanner,
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.cancel_btn),
                                        tint = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    WorkspaceSummaryCard(
                        isTablet = isTablet,
                        darkTheme = darkTheme,
                        info = info,
                        externalTracks = session.externalTracks,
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

                item {
                    WorkspaceSubTabs(
                        isTablet = isTablet,
                        subTab = subTab,
                        isTrimActive = trimSummary.isTrimmed,
                        onSelectSubTab = onSelectSubTab
                    )
                }

                when (subTab) {
                    0 -> {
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
                    }

                    1 -> {
                        if (remuxCompat != null) {
                            item(key = "tm_remux_strip") {
                                TrackManagerRemuxStrip(
                                    darkTheme = darkTheme,
                                    sourceExt = sourceExt,
                                    selectedTarget = session.targetContainer,
                                    hasVideoKept = hasVideoSelected,
                                    fallbackContainer = fallbackContainer,
                                    compat = remuxCompat,
                                    onSelectTarget = onSelectTargetContainer,
                                    onExcludeIncompatible = onExcludeIncompatibleTracks
                                )
                            }
                        }

                        item(key = "tm_add_ext") {
                            ExternalTrackAddBar(onAddExternalTrack = onAddExternalTrack)
                        }

                        if (editedPrimaryCount > 0) {
                            item(key = "tm_meta_edited_strip") {
                                val okBg = if (darkTheme) Color(0xFF0E2A1E) else Color(0xFFE9F8F0)
                                val okFg = if (darkTheme) Color(0xFF6EE7B7) else Color(0xFF047857)
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = okBg,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = stringResource(R.string.meta_strip_summary_fmt, editedPrimaryCount),
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            lineHeight = 17.sp,
                                            color = okFg,
                                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                                        )
                                        OutlinedButton(
                                            onClick = onResetAllPrimaryEdits,
                                            shape = CircleShape,
                                            border = BorderStroke(1.dp, okFg.copy(alpha = 0.45f)),
                                            contentPadding = PaddingValues(horizontal = 11.dp, vertical = 0.dp),
                                            modifier = Modifier.height(28.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.meta_reset_all_btn),
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = okFg,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (allUnchanged && isSameAsSource) {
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
                            val groupPrimary = selectableTracks.filter { it.kind == kind }
                            val groupExternal = session.externalTracks
                                .mapIndexed { idx, item -> idx to item }
                                .filter { (_, item) -> item.trackInfo.kind == kind }

                            if (groupPrimary.isNotEmpty() || groupExternal.isNotEmpty()) {
                                item(key = "tg_${kind.name}") {
                                    TrackGroupCard(
                                        title = stringResource(labelRes),
                                        dotColor = dotColor,
                                        darkTheme = darkTheme,
                                        effExt = effExt,
                                        primaryDurationUs = info.durationUs,
                                        videoFps = videoFps,
                                        isTablet = isTablet,
                                        tracks = groupPrimary,
                                        externalTracks = groupExternal,
                                        selectedIndices = session.selectedTrackIndices,
                                        primaryTrackEdits = session.primaryTrackEdits,
                                        incompatiblePrimaryIndices = incompatiblePrimarySet,
                                        incompatibleExtPositions = incompatibleExtPosSet,
                                        onToggleTrack = onToggleTrack,
                                        onEditPrimaryTrack = onEditPrimaryTrack,
                                        onExtractTrack = onExtractTrack,
                                        onEditExternalTrack = onEditExternalTrack,
                                        onRemoveExternalTrack = onRemoveExternalTrack
                                    )
                                }
                            }
                        }
                    }

                    2 -> {
                        if (remuxCompat != null) {
                            item(key = "remux_hero") {
                                RemuxTargetHeroCard(
                                    isTablet = isTablet,
                                    darkTheme = darkTheme,
                                    sourceExt = sourceExt,
                                    allUnchanged = allUnchanged,
                                    fallbackContainer = fallbackContainer,
                                    compat = remuxCompat,
                                    onSelectTarget = onSelectTargetContainer,
                                    onExcludeIncompatible = onExcludeIncompatibleTracks,
                                    onOpenTrackManager = { onSelectSubTab(1) }
                                )
                            }
                            item(key = "remux_matrix") {
                                StreamCompatibilityMatrixCard(
                                    darkTheme = darkTheme,
                                    tracks = selectableTracks,
                                    externalTracks = session.externalTracks,
                                    selectedIndices = session.selectedTrackIndices,
                                    compat = remuxCompat,
                                    anyOriginalExcluded = !allOriginalKept,
                                    onRestoreAll = onRestoreAllTracks,
                                    onOpenTrackManager = { onSelectSubTab(1) }
                                )
                            }
                        }
                    }

                    3 -> {
                        val estFullBytes = info.fileSize.coerceAtLeast(32L * 1024L)
                        val estClipBytes = if (trimSummary.durationUs > 0L) {
                            (estFullBytes * (trimSummary.clipUs.toDouble() / trimSummary.durationUs.toDouble()))
                                .toLong()
                                .coerceAtLeast(32L * 1024L)
                        } else estFullBytes
                        item(key = "trim_panel") {
                            TrimPanel(
                                isTablet = isTablet,
                                darkTheme = darkTheme,
                                trimState = session.trim,
                                summary = trimSummary,
                                estimatedClipBytes = estClipBytes,
                                chapters = info.chapters,
                                hasExternalConflict = trimSummary.isTrimmed && extCount > 0,
                                onSetStartSec = onTrimStartSec,
                                onSetEndSec = onTrimEndSec,
                                onCommitStartKf = onTrimCommitStartKf,
                                onCommitEndKf = onTrimCommitEndKf,
                                onSetStartSnap = onTrimStartSnap,
                                onSetEndSnap = onTrimEndSnap,
                                onSelectChapter = onTrimChapter,
                                onResetTrim = onTrimReset
                            )
                        }
                    }
                }
            }
        }

        if (hasFloatingBar) {
            val isRemuxTab = subTab == 2
            val isTrimTab = subTab == 3
            val trimExtConflict = trimSummary.isTrimmed && extCount > 0
            val needsNewContainer = isRemuxTab && isSameAsSource && allUnchanged && !trimSummary.isTrimmed
            val needsTrimChange = isTrimTab && !trimSummary.isTrimmed && isSameAsSource && allUnchanged
            val canSave = totalKept > 0 &&
                totalIncompatCount == 0 &&
                trimSummary.isValid &&
                !trimExtConflict &&
                !needsNewContainer &&
                !needsTrimChange
            val warnFg = if (darkTheme) CategoryColors.WarnDarkFg else CategoryColors.WarnLightFg

            val summaryText = when {
                totalKept == 0 -> stringResource(R.string.select_at_least_one)
                !trimSummary.isValid -> stringResource(R.string.trim_invalid_range)
                trimExtConflict -> stringResource(R.string.trim_ext_conflict_notice)
                totalIncompatCount > 0 -> stringResource(
                    R.string.remux_bar_blocked_fmt,
                    totalIncompatCount,
                    effExt.uppercase()
                )
                needsTrimChange -> stringResource(R.string.trim_no_change_hint)
                needsNewContainer -> stringResource(R.string.remux_bar_pick)
                isTrimTab || trimSummary.isTrimmed -> stringResource(
                    R.string.trim_bar_summary_fmt,
                    formatHms(usToRoundedSec(trimSummary.effStartUs, trimSummary.durationSec)),
                    formatHms(usToRoundedSec(trimSummary.displayEndUs, trimSummary.durationSec)),
                    formatShortDurUs(trimSummary.clipUs),
                    effExt.uppercase()
                )
                !isSameAsSource && sourceExt.isNotBlank() && extCount > 0 -> stringResource(
                    R.string.ext_remux_bar_summary_fmt,
                    sourceExt.uppercase(),
                    effExt.uppercase(),
                    totalKept,
                    extCount
                )
                !isSameAsSource && sourceExt.isNotBlank() ->
                    "${sourceExt.uppercase()} → ${effExt.uppercase()} · $totalKept/${selectableTracks.size}"
                extCount > 0 -> stringResource(
                    R.string.ext_bar_summary_fmt,
                    totalKept,
                    extCount,
                    effExt.uppercase()
                )
                editedPrimaryCount > 0 -> stringResource(
                    R.string.meta_bar_summary_fmt,
                    totalKept,
                    editedPrimaryCount,
                    effExt.uppercase()
                )
                else -> "$keptPrimaryCount / ${selectableTracks.size} · ${effExt.uppercase()}"
            }

            val summaryColor = when {
                !trimSummary.isValid -> MaterialTheme.colorScheme.error
                totalIncompatCount > 0 || trimExtConflict -> warnFg
                canSave -> MaterialTheme.colorScheme.onSurface
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }

            val ctaRes = when {
                isTrimTab || trimSummary.isTrimmed -> R.string.trim_save_btn
                isRemuxTab || !isSameAsSource -> R.string.remux_save_btn
                else -> R.string.save_new_file
            }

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
                        Text(
                            text = summaryText,
                            fontSize = 13.sp,
                            fontWeight = if (canSave || totalIncompatCount > 0) FontWeight.Medium else FontWeight.Normal,
                            color = summaryColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp)
                        )
                        Button(
                            onClick = onSaveRemux,
                            enabled = canSave,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                            modifier = Modifier.height(38.dp)
                        ) {
                            Text(
                                text = "${stringResource(ctaRes)} →",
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

@Composable
private fun ExternalTrackAddBar(
    onAddExternalTrack: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = stringResource(R.string.add_ext_title),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(R.string.add_ext_sub),
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Button(
                onClick = onAddExternalTrack,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp)
            ) {
                Text(
                    text = stringResource(R.string.add_ext_btn),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun compatDotColor(status: FfiContainerCompatStatus): Color = when (status) {
    FfiContainerCompatStatus.COMPATIBLE -> Color(0xFF10B981)
    FfiContainerCompatStatus.PARTIAL -> Color(0xFFF59E0B)
    FfiContainerCompatStatus.BLOCKED -> Color(0xFFEF4444)
}

@Composable
private fun containerDescription(containerId: String, isAudioOnly: Boolean): String = when (containerId.lowercase()) {
    "mkv" -> stringResource(R.string.desc_mkv)
    "mp4" -> stringResource(R.string.desc_mp4)
    "mov" -> stringResource(R.string.desc_mov)
    "webm" -> stringResource(if (isAudioOnly) R.string.desc_webm_audio else R.string.desc_webm)
    "mka" -> stringResource(R.string.desc_mka)
    "m4a" -> stringResource(R.string.desc_m4a)
    else -> ""
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrackManagerRemuxStrip(
    darkTheme: Boolean,
    sourceExt: String,
    selectedTarget: String?,
    hasVideoKept: Boolean,
    fallbackContainer: String,
    compat: FfiRemuxCompatibility,
    onSelectTarget: (String?) -> Unit,
    onExcludeIncompatible: () -> Unit
) {
    val autoLabel = if (hasVideoKept && sourceExt.isNotBlank()) {
        stringResource(R.string.original_container_fmt, sourceExt.uppercase())
    } else {
        stringResource(R.string.auto_optimal_label)
    }
    val totalIncompat = compat.incompatibleIndices.size + compat.incompatibleExternalPositions.size

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.output_container_label),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "${sourceExt.uppercase().ifBlank { "—" }} → ${compat.effectiveContainer.uppercase()}",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                FormatChoicePill(
                    label = autoLabel,
                    selected = selectedTarget == null,
                    dotColor = null,
                    onClick = { onSelectTarget(null) }
                )
                compat.options
                    .filterNot { hasVideoKept && it.containerId.equals(sourceExt, ignoreCase = true) }
                    .forEach { opt ->
                        val isSel = selectedTarget?.equals(opt.containerId, ignoreCase = true) == true
                        FormatChoicePill(
                            label = opt.label,
                            selected = isSel,
                            dotColor = compatDotColor(opt.status),
                            onClick = { onSelectTarget(opt.containerId) }
                        )
                    }
            }

            if (totalIncompat > 0) {
                CompatStatusBanner(
                    darkTheme = darkTheme,
                    compat = compat,
                    fallbackContainer = fallbackContainer,
                    showTrackManagerLink = false,
                    onSwitchToUniversal = { onSelectTarget(fallbackContainer) },
                    onExcludeIncompatible = onExcludeIncompatible,
                    onOpenTrackManager = {}
                )
            }
        }
    }
}

@Composable
private fun FormatChoicePill(
    label: String,
    selected: Boolean,
    dotColor: Color?,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.background,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier.height(32.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 13.dp)
        ) {
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }
            Text(
                text = label,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompatStatusBanner(
    darkTheme: Boolean,
    compat: FfiRemuxCompatibility,
    fallbackContainer: String,
    showTrackManagerLink: Boolean,
    onSwitchToUniversal: () -> Unit,
    onExcludeIncompatible: () -> Unit,
    onOpenTrackManager: () -> Unit
) {
    val isBlocked = compat.status == FfiContainerCompatStatus.BLOCKED
    val totalIncompat = compat.incompatibleIndices.size + compat.incompatibleExternalPositions.size
    val canSwitchUniversal = !compat.effectiveContainer.equals(fallbackContainer, ignoreCase = true)
    val warnBg = if (darkTheme) CategoryColors.WarnDarkBg else CategoryColors.WarnLightBg
    val warnFg = if (darkTheme) CategoryColors.WarnDarkFg else CategoryColors.WarnLightFg
    val bg = if (isBlocked) MaterialTheme.colorScheme.errorContainer else warnBg
    val fg = if (isBlocked) MaterialTheme.colorScheme.onErrorContainer else warnFg

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bg,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = if (isBlocked) {
                    stringResource(R.string.incompat_all_banner_fmt, compat.effectiveContainer.uppercase())
                } else {
                    stringResource(
                        R.string.incompat_banner_fmt,
                        totalIncompat,
                        compat.effectiveContainer.uppercase()
                    )
                },
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = fg
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (canSwitchUniversal) {
                    Button(
                        onClick = onSwitchToUniversal,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.switch_container_fmt, fallbackContainer.uppercase()),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
                if (!isBlocked) {
                    if (canSwitchUniversal) {
                        OutlinedButton(
                            onClick = onExcludeIncompatible,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.exclude_incompat_fmt, totalIncompat),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                        }
                    } else {
                        Button(
                            onClick = onExcludeIncompatible,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 13.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.exclude_incompat_fmt, totalIncompat),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                    if (showTrackManagerLink) {
                        OutlinedButton(
                            onClick = onOpenTrackManager,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.edit_in_track_manager),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemuxTargetHeroCard(
    isTablet: Boolean,
    darkTheme: Boolean,
    sourceExt: String,
    allUnchanged: Boolean,
    fallbackContainer: String,
    compat: FfiRemuxCompatibility,
    onSelectTarget: (String?) -> Unit,
    onExcludeIncompatible: () -> Unit,
    onOpenTrackManager: () -> Unit
) {
    val okBg = if (darkTheme) CategoryColors.SuccessDarkBg else CategoryColors.SuccessLightBg
    val okFg = if (darkTheme) CategoryColors.SuccessDarkFg else CategoryColors.SuccessLightFg
    val isAudioOnly = compat.options.none { it.containerId == "mkv" }
    val totalIncompat = compat.incompatibleIndices.size + compat.incompatibleExternalPositions.size
    val cols = if (isTablet && compat.options.size >= 4) 4 else if (isTablet) compat.options.size.coerceAtLeast(2) else 2
    val rows = compat.options.chunked(cols)

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = stringResource(R.string.target_container_title),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.target_container_hint),
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.background,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Text(
                            text = ".${sourceExt.uppercase().ifBlank { "—" }}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                        )
                    }
                    Text(
                        text = "→",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ) {
                        Text(
                            text = ".${compat.effectiveContainer.uppercase()}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                rows.forEach { rowOpts ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowOpts.forEach { opt ->
                            val isSelected = compat.effectiveContainer.equals(opt.containerId, ignoreCase = true)
                            ContainerOptionCard(
                                option = opt,
                                description = containerDescription(opt.containerId, isAudioOnly),
                                selected = isSelected,
                                onClick = {
                                    if (opt.containerId.equals(sourceExt, ignoreCase = true)) {
                                        onSelectTarget(null)
                                    } else {
                                        onSelectTarget(opt.containerId)
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(cols - rowOpts.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            when {
                compat.isSameAsSource && allUnchanged -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.background,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(R.string.remux_same_hint),
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)
                        )
                    }
                }
                totalIncompat > 0 -> {
                    CompatStatusBanner(
                        darkTheme = darkTheme,
                        compat = compat,
                        fallbackContainer = fallbackContainer,
                        showTrackManagerLink = true,
                        onSwitchToUniversal = { onSelectTarget(fallbackContainer) },
                        onExcludeIncompatible = onExcludeIncompatible,
                        onOpenTrackManager = onOpenTrackManager
                    )
                }
                else -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = okBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(
                                R.string.remux_ready_banner_fmt,
                                sourceExt.uppercase().ifBlank { "—" },
                                compat.effectiveContainer.uppercase()
                            ),
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.Medium,
                            color = okFg,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ContainerOptionCard(
    option: FfiContainerOption,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val totalOptionIncompat = option.incompatibleIndices.size + option.incompatibleExternalPositions.size
    val statusText = when (option.status) {
        FfiContainerCompatStatus.COMPATIBLE -> stringResource(R.string.compat_ok)
        FfiContainerCompatStatus.PARTIAL -> stringResource(
            R.string.compat_partial_fmt,
            totalOptionIncompat
        )
        FfiContainerCompatStatus.BLOCKED -> stringResource(R.string.compat_blocked)
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.background,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.outline
        ),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = ".${option.label}",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(compatDotColor(option.status))
                    )
                    Text(
                        text = statusText,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                text = description,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun StreamCompatibilityMatrixCard(
    darkTheme: Boolean,
    tracks: List<FfiTrackInfo>,
    externalTracks: List<ExternalTrackItem>,
    selectedIndices: Set<Int>,
    compat: FfiRemuxCompatibility,
    anyOriginalExcluded: Boolean,
    onRestoreAll: () -> Unit,
    onOpenTrackManager: () -> Unit
) {
    val okBg = if (darkTheme) CategoryColors.SuccessDarkBg else CategoryColors.SuccessLightBg
    val okFg = if (darkTheme) CategoryColors.SuccessDarkFg else CategoryColors.SuccessLightFg
    val warnBg = if (darkTheme) CategoryColors.WarnDarkBg else CategoryColors.WarnLightBg
    val warnFg = if (darkTheme) CategoryColors.WarnDarkFg else CategoryColors.WarnLightFg
    val incompatPrimarySet = remember(compat) { compat.incompatibleIndices.toSet() }
    val incompatExtSet = remember(compat) { compat.incompatibleExternalPositions.map { it.toInt() }.toSet() }
    val effUpper = compat.effectiveContainer.uppercase()

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.stream_compat_title),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (anyOriginalExcluded) {
                    Surface(
                        onClick = onRestoreAll,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.height(28.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 10.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.restore_all_tracks),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = onOpenTrackManager,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(28.dp)
                ) {
                    Text(
                        text = stringResource(R.string.edit_in_track_manager),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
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
                val totalRows = tracks.size + externalTracks.size
                tracks.forEachIndexed { idx, track ->
                    val kept = track.streamIndex in selectedIndices
                    val isIncompat = kept && track.streamIndex in incompatPrimarySet
                    val dotColor = when (track.kind) {
                        FfiTrackKind.VIDEO -> if (darkTheme) CategoryColors.VideoDarkFg else CategoryColors.VideoLightFg
                        FfiTrackKind.AUDIO -> if (darkTheme) CategoryColors.AudioDarkFg else CategoryColors.AudioLightFg
                        else -> if (darkTheme) CategoryColors.SubDarkFg else CategoryColors.SubLightFg
                    }
                    val displayTitle = track.title.ifBlank {
                        when (track.kind) {
                            FfiTrackKind.VIDEO -> "Video #${track.streamIndex}"
                            FfiTrackKind.AUDIO -> "Audio #${track.streamIndex}"
                            FfiTrackKind.SUBTITLE -> "Subtitle #${track.streamIndex}"
                            else -> "Track #${track.streamIndex}"
                        }
                    }
                    val langPart = track.language
                        .takeIf { it.isNotBlank() && !it.equals("und", ignoreCase = true) }
                        ?.uppercase()
                    val subLine = listOfNotNull(
                        track.codecName.uppercase(),
                        langPart,
                        buildTrackDetailLine(track).takeIf { it.isNotBlank() }
                    ).joinToString(" · ")

                    MatrixStreamRow(
                        title = displayTitle,
                        subLine = subLine,
                        dotColor = dotColor,
                        isExternal = false,
                        kept = kept,
                        isIncompat = isIncompat,
                        isFatalVideo = isIncompat && compat.status == FfiContainerCompatStatus.BLOCKED && track.kind == FfiTrackKind.VIDEO,
                        effUpper = effUpper,
                        okBg = okBg,
                        okFg = okFg,
                        warnBg = warnBg,
                        warnFg = warnFg
                    )

                    if (idx < totalRows - 1) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }

                externalTracks.forEachIndexed { extIdx, ext ->
                    val isIncompat = extIdx in incompatExtSet
                    val dotColor = when (ext.trackInfo.kind) {
                        FfiTrackKind.VIDEO -> if (darkTheme) CategoryColors.VideoDarkFg else CategoryColors.VideoLightFg
                        FfiTrackKind.AUDIO -> if (darkTheme) CategoryColors.AudioDarkFg else CategoryColors.AudioLightFg
                        else -> if (darkTheme) CategoryColors.SubDarkFg else CategoryColors.SubLightFg
                    }
                    val langPart = ext.language
                        .takeIf { it.isNotBlank() && !it.equals("und", ignoreCase = true) }
                        ?.uppercase()
                    val subLine = listOfNotNull(
                        ext.trackInfo.codecName.uppercase(),
                        langPart,
                        ext.sourceFileName
                    ).joinToString(" · ")

                    MatrixStreamRow(
                        title = ext.title,
                        subLine = subLine,
                        dotColor = dotColor,
                        isExternal = true,
                        kept = true,
                        isIncompat = isIncompat,
                        isFatalVideo = false,
                        effUpper = effUpper,
                        okBg = okBg,
                        okFg = okFg,
                        warnBg = warnBg,
                        warnFg = warnFg
                    )

                    if (tracks.size + extIdx < totalRows - 1) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun MatrixStreamRow(
    title: String,
    subLine: String,
    dotColor: Color,
    isExternal: Boolean,
    kept: Boolean,
    isIncompat: Boolean,
    isFatalVideo: Boolean,
    effUpper: String,
    okBg: Color,
    okFg: Color,
    warnBg: Color,
    warnFg: Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 58.dp)
            .alpha(if (kept) 1f else 0.45f)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isExternal) {
                    ExternalSolidBadge()
                }
            }
            Text(
                text = subLine,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        when {
            !kept -> TrackMiniTag(stringResource(R.string.compat_excluded))
            !isIncompat -> StatusBadgePill(
                text = "${stringResource(R.string.compat_ok)} ✓",
                bg = okBg,
                fg = okFg
            )
            else -> StatusBadgePill(
                text = stringResource(R.string.incompat_tag_fmt, effUpper),
                bg = if (isFatalVideo) MaterialTheme.colorScheme.errorContainer else warnBg,
                fg = if (isFatalVideo) MaterialTheme.colorScheme.onErrorContainer else warnFg
            )
        }
    }
}

@Composable
private fun ExternalSolidBadge() {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary
    ) {
        Text(
            text = stringResource(R.string.ext_badge),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun StatusBadgePill(text: String, bg: Color, fg: Color) {
    Surface(
        shape = CircleShape,
        color = bg
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = fg,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkspaceSummaryCard(
    isTablet: Boolean,
    darkTheme: Boolean,
    info: FfiMediaInfo,
    externalTracks: List<ExternalTrackItem>,
    onCopyReport: () -> Unit,
    onShareReport: () -> Unit
) {
    val context = LocalContext.current
    val vCount = info.tracks.count { it.kind == FfiTrackKind.VIDEO }
    val aCount = info.tracks.count { it.kind == FfiTrackKind.AUDIO } +
        externalTracks.count { it.trackInfo.kind == FfiTrackKind.AUDIO }
    val sCount = info.tracks.count { it.kind == FfiTrackKind.SUBTITLE } +
        externalTracks.count { it.trackInfo.kind == FfiTrackKind.SUBTITLE }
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
    isTablet: Boolean,
    subTab: Int,
    isTrimActive: Boolean,
    onSelectSubTab: (Int) -> Unit
) {
    Row(
        modifier = Modifier
            .horizontalScroll(rememberScrollState())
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
            compact = !isTablet,
            onClick = { onSelectSubTab(0) }
        )
        SubTabPill(
            label = stringResource(if (isTablet) R.string.tab_track_manager else R.string.tab_track_short),
            selected = subTab == 1,
            compact = !isTablet,
            onClick = { onSelectSubTab(1) }
        )
        SubTabPill(
            label = stringResource(R.string.tab_remux),
            selected = subTab == 2,
            compact = !isTablet,
            onClick = { onSelectSubTab(2) }
        )
        SubTabPill(
            label = if (isTrimActive) "${stringResource(R.string.tab_trim)} •" else stringResource(R.string.tab_trim),
            selected = subTab == 3,
            compact = !isTablet,
            onClick = { onSelectSubTab(3) }
        )
    }
}

@Composable
private fun SubTabPill(
    label: String,
    selected: Boolean,
    compact: Boolean,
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
            modifier = Modifier.padding(horizontal = if (compact) 13.dp else 16.dp)
        ) {
            Text(
                text = label,
                fontSize = if (compact) 13.sp else 13.5.sp,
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
    darkTheme: Boolean,
    effExt: String,
    primaryDurationUs: Long,
    videoFps: Double,
    isTablet: Boolean,
    tracks: List<FfiTrackInfo>,
    externalTracks: List<Pair<Int, ExternalTrackItem>>,
    selectedIndices: Set<Int>,
    primaryTrackEdits: Map<Int, PrimaryTrackMetadataEdit>,
    incompatiblePrimaryIndices: Set<Int>,
    incompatibleExtPositions: Set<Int>,
    onToggleTrack: (Int) -> Unit,
    onEditPrimaryTrack: (FfiTrackInfo) -> Unit,
    onExtractTrack: (FfiTrackInfo) -> Unit,
    onEditExternalTrack: (String) -> Unit,
    onRemoveExternalTrack: (String) -> Unit
) {
    val warnBg = if (darkTheme) CategoryColors.WarnDarkBg else CategoryColors.WarnLightBg
    val warnFg = if (darkTheme) CategoryColors.WarnDarkFg else CategoryColors.WarnLightFg
    val totalItems = tracks.size + externalTracks.size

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
                val okBg = if (darkTheme) Color(0xFF0E2A1E) else Color(0xFFE9F8F0)
                val okFg = if (darkTheme) Color(0xFF6EE7B7) else Color(0xFF047857)
                tracks.forEachIndexed { idx, track ->
                    val kept = track.streamIndex in selectedIndices
                    val isIncompat = kept && track.streamIndex in incompatiblePrimaryIndices
                    val metaEdit = primaryTrackEdits[track.streamIndex]
                    val isEdited = metaEdit != null
                    val effTitle = metaEdit?.title ?: track.title
                    val effLang = (metaEdit?.language ?: track.language).trim().lowercase()
                    val effDefault = metaEdit?.isDefault ?: track.isDefault
                    val effForced = metaEdit?.isForced ?: track.isForced
                    val displayTitle = effTitle.ifBlank {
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
                                if (isEdited) {
                                    StatusBadgePill(
                                        text = stringResource(R.string.meta_edited_tag),
                                        bg = okBg,
                                        fg = okFg
                                    )
                                }
                                TrackMiniTag(track.codecName.uppercase())
                                if (effLang.isNotBlank() && effLang != "und") {
                                    TrackMiniTag(effLang)
                                }
                                if (effDefault) TrackMiniTag("Default")
                                if (effForced) TrackMiniTag("Forced")
                                if (track.kind == FfiTrackKind.SUBTITLE) {
                                    TrackMiniTag(if (track.isBitmapSubtitle) "IMAGE" else "TEXT")
                                }
                                if (isIncompat) {
                                    StatusBadgePill(
                                        text = stringResource(R.string.incompat_tag_fmt, effExt.uppercase()),
                                        bg = warnBg,
                                        fg = warnFg
                                    )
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

                        if (isTablet) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = { onEditPrimaryTrack(track) },
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.meta_edit_btn),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1
                                    )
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
                        } else {
                            Column(
                                horizontalAlignment = Alignment.End,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { onEditPrimaryTrack(track) },
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                    modifier = Modifier.height(30.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.meta_edit_btn),
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1
                                    )
                                }
                                OutlinedButton(
                                    onClick = { onExtractTrack(track) },
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                    modifier = Modifier.height(30.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.extract_track),
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    if (idx < totalItems - 1) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }

                externalTracks.forEachIndexed { localIdx, (globalExtIdx, ext) ->
                    val isIncompat = globalExtIdx in incompatibleExtPositions
                    val diffUs = if (primaryDurationUs > 0L && ext.sourceDurationUs > 0L) {
                        ext.sourceDurationUs - primaryDurationUs
                    } else {
                        0L
                    }
                    val hasMismatch = abs(diffUs) > 5_000_000L
                    val vFpsFmt = if (videoFps > 0.0) "%.3f".format(videoFps).trimEnd('0').trimEnd('.') else ""

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 72.dp)
                            .clickable { onEditExternalTrack(ext.uid) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(13.dp)
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = ext.title,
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
                                ExternalSolidBadge()
                                TrackMiniTag(ext.trackInfo.codecName.uppercase())
                                if (ext.language.isNotBlank() && !ext.language.equals("und", ignoreCase = true)) {
                                    TrackMiniTag(ext.language.lowercase())
                                }
                                if (ext.isDefault) TrackMiniTag("Default")
                                if (ext.isForced) TrackMiniTag("Forced")
                                if (ext.delayMs != 0L) {
                                    val prefix = if (ext.delayMs > 0L) "+" else ""
                                    TrackMiniTag("${prefix}${ext.delayMs} ms")
                                }
                                if (ext.isTextSubtitle && ext.fpsFrom != "match" && vFpsFmt.isNotEmpty()) {
                                    TrackMiniTag("${ext.fpsFrom}→$vFpsFmt fps")
                                }
                                if (ext.clampToVideo) {
                                    TrackMiniTag("Clamp")
                                }
                                if (isIncompat) {
                                    StatusBadgePill(
                                        text = stringResource(R.string.incompat_tag_fmt, effExt.uppercase()),
                                        bg = warnBg,
                                        fg = warnFg
                                    )
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = ext.sourceFileName,
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (hasMismatch) {
                                    val sign = if (diffUs > 0L) "+" else "-"
                                    Text(
                                        text = "· ${stringResource(R.string.dur_mismatch_short_fmt, "$sign${formatShortDurUs(abs(diffUs))}")}",
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = warnFg,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { onEditExternalTrack(ext.uid) },
                                shape = CircleShape,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.sync_edit_btn),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1
                                )
                            }
                            Surface(
                                onClick = { onRemoveExternalTrack(ext.uid) },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.background,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier.size(32.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.remove_ext_cd),
                                        modifier = Modifier.size(15.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    if (tracks.size + localIdx < totalItems - 1) {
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
