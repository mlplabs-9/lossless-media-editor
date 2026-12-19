package com.llme.app.ui.screens

import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.llme.app.R
import com.llme.app.ui.MergeClipItem
import com.llme.app.ui.MergeSessionState
import com.llme.app.ui.components.formatHms
import com.llme.app.ui.components.formatShortDurUs
import com.llme.app.ui.components.usToRoundedSec
import com.llme.app.ui.theme.CategoryColors
import com.llme.bridge.FfiMergeCompatibility
import com.llme.bridge.FfiTrackKind
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MergeScreen(
    isTablet: Boolean,
    darkTheme: Boolean,
    mergeState: MergeSessionState,
    compat: FfiMergeCompatibility?,
    bannerMessage: String?,
    onDismissBanner: () -> Unit,
    onAddClips: (List<Uri>) -> Unit,
    onMoveClip: (String, Int) -> Unit,
    onRemoveClip: (String) -> Unit,
    onRemoveIncompatible: () -> Unit,
    onClearAll: () -> Unit,
    onSelectContainer: (String?) -> Unit,
    onToggleAutoChapters: () -> Unit,
    onOpenSave: () -> Unit
) {
    val context = LocalContext.current
    val okBg = if (darkTheme) Color(0xFF0E2A1E) else Color(0xFFE9F8F0)
    val okFg = if (darkTheme) Color(0xFF6EE7B7) else Color(0xFF047857)
    val warnBg = if (darkTheme) CategoryColors.WarnDarkBg else CategoryColors.WarnLightBg
    val warnFg = if (darkTheme) CategoryColors.WarnDarkFg else CategoryColors.WarnLightFg

    val multiPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) onAddClips(uris)
    }
    val launchMultiPicker = {
        multiPicker.launch(arrayOf("*/*", "video/*", "audio/*", "application/octet-stream"))
    }

    val clips = mergeState.clips
    val totalDurUs = compat?.totalDurationUs ?: clips.sumOf { it.info.durationUs.coerceAtLeast(0L) }
    val totalBytes = compat?.totalSizeBytes ?: clips.sumOf { it.info.fileSize.coerceAtLeast(0L) }
    val hasVideo = compat?.hasVideo ?: true
    val baseExt = clips.firstOrNull()?.info?.fileName?.substringAfterLast('.', "")
        ?.lowercase()?.ifBlank { "mkv" } ?: "mkv"
    val effExt = compat?.effectiveContainer ?: mergeState.targetContainer ?: baseExt
    val incompatCount = compat?.incompatibleCount ?: 0
    val canSave = (compat?.isReady == true) && clips.size >= 2 && !mergeState.isAddingClips
    val universalExt = if (hasVideo) "mkv" else "mka"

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
                    bottom = 112.dp
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (mergeState.isAddingClips) {
                    item(key = "merge_loading") {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(CircleShape)
                        )
                    }
                }

                if (bannerMessage != null) {
                    item(key = "merge_banner_err") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = bannerMessage,
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                )
                                IconButton(
                                    onClick = onDismissBanner,
                                    modifier = Modifier.size(28.dp)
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

                // 1. Hero Queue Header Card
                item(key = "merge_hero") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.merge_hero_title),
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = stringResource(R.string.merge_hero_sub),
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Button(
                                    onClick = launchMultiPicker,
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 15.dp, vertical = 0.dp),
                                    modifier = Modifier.height(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = stringResource(R.string.merge_add_clips_btn),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                if (clips.isNotEmpty()) {
                                    OutlinedButton(
                                        onClick = onClearAll,
                                        shape = CircleShape,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                        modifier = Modifier.height(36.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.merge_clear_btn),
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }

                            if (clips.isNotEmpty()) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                val stats = listOf(
                                    stringResource(R.string.merge_stat_clips) to clips.size.toString(),
                                    stringResource(R.string.merge_stat_dur) to "${formatHms(usToRoundedSec(totalDurUs))} (${formatShortDurUs(totalDurUs)})",
                                    stringResource(R.string.merge_stat_out) to "${Formatter.formatShortFileSize(context, totalBytes)} · ${effExt.uppercase()}"
                                )
                                if (isTablet) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        stats.forEach { (k, v) ->
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = k,
                                                    fontSize = 11.5.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = v,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        stats.forEach { (k, v) ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = k,
                                                    fontSize = 12.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = v,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 2. Compatibility Status Banner
                if (clips.isNotEmpty()) {
                    item(key = "merge_compat_banner") {
                        when {
                            clips.size < 2 -> Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = stringResource(R.string.merge_need_two),
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)
                                )
                            }

                            incompatCount > 0 -> Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = warnBg,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalArrangement = Arrangement.spacedBy(9.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.merge_mismatch_banner_fmt, incompatCount),
                                        fontSize = 12.5.sp,
                                        lineHeight = 18.sp,
                                        color = warnFg
                                    )
                                    Button(
                                        onClick = onRemoveIncompatible,
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                        modifier = Modifier.height(32.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.merge_drop_mismatch_btn),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }

                            else -> Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = okBg,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = stringResource(R.string.merge_all_match_fmt, clips.size),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    lineHeight = 18.sp,
                                    color = okFg,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)
                                )
                            }
                        }
                    }
                }

                // 3. Empty State or Clip Queue List
                if (clips.isEmpty()) {
                    item(key = "merge_empty") {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 22.dp, vertical = 30.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.Layers,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = stringResource(R.string.merge_empty_title),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center
                                )
                                Text(
                                    text = stringResource(R.string.merge_empty_sub),
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.widthIn(max = 420.dp)
                                )
                                Button(
                                    onClick = launchMultiPicker,
                                    shape = CircleShape,
                                    modifier = Modifier.padding(top = 4.dp).height(38.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = stringResource(R.string.merge_add_clips_btn),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                } else {
                    itemsIndexed(clips, key = { _, item -> item.uid }) { idx, clip ->
                        val check = compat?.clipChecks?.getOrNull(idx)
                        val isCompatible = check?.isCompatible ?: true
                        val reasons = check?.reasons.orEmpty()
                        MergeClipCard(
                            index = idx,
                            totalCount = clips.size,
                            clip = clip,
                            isCompatible = isCompatible,
                            mismatchReasons = reasons,
                            okBg = okBg,
                            okFg = okFg,
                            warnBg = warnBg,
                            warnFg = warnFg,
                            onMoveUp = { onMoveClip(clip.uid, -1) },
                            onMoveDown = { onMoveClip(clip.uid, 1) },
                            onRemove = { onRemoveClip(clip.uid) }
                        )
                    }
                }

                // 4. Output Container & Auto-Chapters Card (when >= 2 clips)
                if (clips.size >= 2) {
                    item(key = "merge_options") {
                        var cumSec = 0L
                        val chapterPills = clips.mapIndexed { idx, clip ->
                            val marker = "Ch ${idx + 1} · ${formatHms(cumSec)}"
                            cumSec += usToRoundedSec(clip.info.durationUs).coerceAtLeast(1L)
                            marker
                        }

                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.merge_options_title),
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )

                                Text(
                                    text = stringResource(R.string.merge_container_label),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    MergeChoicePill(
                                        label = stringResource(R.string.merge_auto_container_fmt, baseExt.uppercase()),
                                        selected = mergeState.targetContainer == null,
                                        onClick = { onSelectContainer(null) }
                                    )
                                    if (!baseExt.equals(universalExt, ignoreCase = true)) {
                                        MergeChoicePill(
                                            label = stringResource(
                                                if (hasVideo) R.string.merge_universal_mkv
                                                else R.string.merge_universal_mka
                                            ),
                                            selected = mergeState.targetContainer.equals(universalExt, ignoreCase = true),
                                            onClick = { onSelectContainer(universalExt) }
                                        )
                                    }
                                }

                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { onToggleAutoChapters() }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.merge_auto_chapters_title),
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = stringResource(R.string.merge_auto_chapters_sub),
                                            fontSize = 12.sp,
                                            lineHeight = 16.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = mergeState.autoChapters,
                                        onCheckedChange = { onToggleAutoChapters() }
                                    )
                                }

                                if (mergeState.autoChapters) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        chapterPills.forEach { marker ->
                                            Surface(
                                                shape = CircleShape,
                                                color = MaterialTheme.colorScheme.surfaceVariant,
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                                            ) {
                                                Text(
                                                    text = marker,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. Floating Merge & Save Pill Bar
        val barSummary = when {
            clips.size < 2 -> stringResource(R.string.merge_bar_need_two)
            incompatCount > 0 -> stringResource(R.string.merge_bar_blocked_fmt, incompatCount)
            else -> stringResource(
                R.string.merge_bar_summary_fmt,
                clips.size,
                formatShortDurUs(totalDurUs),
                effExt.uppercase()
            )
        }
        val barColor = when {
            incompatCount > 0 -> warnFg
            canSave -> MaterialTheme.colorScheme.onSurface
            else -> MaterialTheme.colorScheme.onSurfaceVariant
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
                        text = barSummary,
                        fontSize = 13.sp,
                        fontWeight = if (canSave || incompatCount > 0) FontWeight.Medium else FontWeight.Normal,
                        color = barColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp)
                    )
                    Button(
                        onClick = onOpenSave,
                        enabled = canSave,
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                        modifier = Modifier.height(38.dp)
                    ) {
                        Text(
                            text = "${stringResource(R.string.merge_save_btn)} →",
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MergeClipCard(
    index: Int,
    totalCount: Int,
    clip: MergeClipItem,
    isCompatible: Boolean,
    mismatchReasons: List<String>,
    okBg: Color,
    okFg: Color,
    warnBg: Color,
    warnFg: Color,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit
) {
    val context = LocalContext.current
    val info = clip.info
    val ext = info.fileName.substringAfterLast('.', "").uppercase().ifBlank {
        info.formatName.substringBefore(',').uppercase()
    }
    val vid = info.tracks.firstOrNull { it.kind == FfiTrackKind.VIDEO && !it.isAttachedPic }
    val aud = info.tracks.firstOrNull { it.kind == FfiTrackKind.AUDIO }

    val specPills = buildList {
        if (vid != null) {
            val fpsTxt = if (vid.fps > 0.0) {
                if (vid.fps % 1.0 < 0.05) "${vid.fps.roundToInt()} fps" else "%.2f fps".format(vid.fps)
            } else null
            val parts = listOfNotNull(
                vid.codecName.uppercase().ifBlank { null },
                if (vid.width > 0 && vid.height > 0) "${vid.width}×${vid.height}" else null,
                fpsTxt
            )
            if (parts.isNotEmpty()) add(parts.joinToString(" · "))
        }
        if (aud != null) {
            val rateTxt = if (aud.sampleRate > 0) {
                val khz = aud.sampleRate / 1000.0
                if (aud.sampleRate % 1000 == 0) "${aud.sampleRate / 1000} kHz" else "%.1f kHz".format(khz)
            } else null
            val parts = listOfNotNull(
                aud.codecName.uppercase().ifBlank { null },
                if (aud.channels > 0) "${aud.channels} ch" else null,
                rateTxt
            )
            if (parts.isNotEmpty()) add(parts.joinToString(" · "))
        }
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (isCompatible) MaterialTheme.colorScheme.outline else warnFg
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (isCompatible) MaterialTheme.colorScheme.surfaceVariant else warnBg,
                    border = BorderStroke(1.dp, if (isCompatible) MaterialTheme.colorScheme.outline else warnFg),
                    modifier = Modifier.size(30.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "#${index + 1}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isCompatible) MaterialTheme.colorScheme.onSurface else warnFg
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = info.fileName,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (ext.isNotBlank()) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Text(
                                    text = ext,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }

                        val (tagBg, tagFg, tagRes) = when {
                            index == 0 -> Triple(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.onPrimary,
                                R.string.merge_base_tag
                            )
                            isCompatible -> Triple(okBg, okFg, R.string.merge_match_tag)
                            else -> Triple(warnBg, warnFg, R.string.merge_mismatch_tag)
                        }
                        Surface(shape = CircleShape, color = tagBg) {
                            Text(
                                text = stringResource(tagRes),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = tagFg,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }

                        Text(
                            text = "${formatShortDurUs(info.durationUs)} · ${Formatter.formatShortFileSize(context, info.fileSize)}",
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (specPills.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            specPills.forEach { sp ->
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                                ) {
                                    Text(
                                        text = sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.5.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (!isCompatible && mismatchReasons.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = warnBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        mismatchReasons.forEach { r ->
                            Text(
                                text = "• $r",
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = warnFg
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MergeSmallIconBtn(
                    enabled = index > 0,
                    onClick = onMoveUp,
                    contentDescription = "Move up"
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowUp,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(6.dp))
                MergeSmallIconBtn(
                    enabled = index < totalCount - 1,
                    onClick = onMoveDown,
                    contentDescription = "Move down"
                ) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(6.dp))
                MergeSmallIconBtn(
                    enabled = true,
                    onClick = onRemove,
                    contentDescription = "Remove"
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MergeSmallIconBtn(
    enabled: Boolean,
    onClick: () -> Unit,
    contentDescription: String,
    icon: @Composable () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.background,
        contentColor = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.size(32.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            icon()
        }
    }
}

@Composable
private fun MergeChoicePill(
    label: String,
    selected: Boolean,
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
        modifier = Modifier.height(34.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 13.dp)
        ) {
            Text(
                text = label,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}
