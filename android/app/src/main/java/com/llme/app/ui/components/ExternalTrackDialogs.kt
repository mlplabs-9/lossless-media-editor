package com.llme.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.llme.app.R
import com.llme.app.ui.ExternalTrackItem
import com.llme.app.ui.PendingExternalImport
import com.llme.app.ui.theme.CategoryColors
import com.llme.bridge.FfiTrackKind
import kotlin.math.abs

@Composable
fun ExternalTrackImportDialog(
    pending: PendingExternalImport,
    darkTheme: Boolean,
    onToggleStream: (Int) -> Unit,
    onConfirmImport: () -> Unit,
    onDismiss: () -> Unit
) {
    val vDot = if (darkTheme) CategoryColors.VideoDarkFg else CategoryColors.VideoLightFg
    val aDot = if (darkTheme) CategoryColors.AudioDarkFg else CategoryColors.AudioLightFg
    val sDot = if (darkTheme) CategoryColors.SubDarkFg else CategoryColors.SubLightFg

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = stringResource(R.string.import_tracks_title),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = pending.fileName,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cancel_btn),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    pending.info.tracks.forEach { tr ->
                        val isImportable = tr.kind == FfiTrackKind.AUDIO || tr.kind == FfiTrackKind.SUBTITLE
                        val selected = isImportable && tr.streamIndex in pending.selectedStreamIndices
                        val dotColor = when (tr.kind) {
                            FfiTrackKind.VIDEO -> vDot
                            FfiTrackKind.AUDIO -> aDot
                            else -> sDot
                        }
                        val title = tr.title.ifBlank {
                            when (tr.kind) {
                                FfiTrackKind.VIDEO -> "Video #${tr.streamIndex}"
                                FfiTrackKind.AUDIO -> "Audio #${tr.streamIndex}"
                                FfiTrackKind.SUBTITLE -> "Subtitle #${tr.streamIndex}"
                                else -> "Track #${tr.streamIndex}"
                            }
                        }
                        val subLine = if (!isImportable) {
                            stringResource(R.string.import_video_skipped)
                        } else {
                            listOfNotNull(
                                tr.codecName.uppercase(),
                                tr.language.takeIf { it.isNotBlank() && !it.equals("und", true) }?.uppercase(),
                                if (tr.kind == FfiTrackKind.AUDIO && tr.channels > 0) "${tr.channels} ch" else null
                            ).joinToString(" · ")
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.background,
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.outline
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(if (isImportable) 1f else 0.45f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(enabled = isImportable) { onToggleStream(tr.streamIndex) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 13.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(11.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
                                        .border(
                                            width = 1.5.dp,
                                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            shape = CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = subLine,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Text(stringResource(R.string.cancel_btn))
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = onConfirmImport,
                        enabled = pending.selectedStreamIndices.isNotEmpty(),
                        shape = CircleShape
                    ) {
                        Text(stringResource(R.string.import_selected_fmt, pending.selectedStreamIndices.size))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExternalTrackSyncDialog(
    item: ExternalTrackItem,
    videoDurationUs: Long,
    videoFps: Double,
    darkTheme: Boolean,
    onApply: (
        title: String,
        language: String,
        isDefault: Boolean,
        isForced: Boolean,
        delayMs: Long,
        fpsFrom: String,
        clampToVideo: Boolean
    ) -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember(item.uid) { mutableStateOf(item.title) }
    var language by remember(item.uid) { mutableStateOf(item.language.ifBlank { "und" }) }
    var isDefault by remember(item.uid) { mutableStateOf(item.isDefault) }
    var isForced by remember(item.uid) { mutableStateOf(item.isForced) }
    var delayText by remember(item.uid) { mutableStateOf(item.delayMs.toString()) }
    var fpsFrom by remember(item.uid) { mutableStateOf(item.fpsFrom) }
    var clampToVideo by remember(item.uid) { mutableStateOf(item.clampToVideo) }

    val parsedDelay = delayText.toLongOrNull() ?: 0L
    val warnBg = if (darkTheme) CategoryColors.WarnDarkBg else CategoryColors.WarnLightBg
    val warnFg = if (darkTheme) CategoryColors.WarnDarkFg else CategoryColors.WarnLightFg
    val okFg = if (darkTheme) CategoryColors.SuccessDarkFg else CategoryColors.SuccessLightFg

    val diffUs = if (videoDurationUs > 0L && item.sourceDurationUs > 0L) {
        item.sourceDurationUs - videoDurationUs
    } else {
        0L
    }
    val hasMismatch = abs(diffUs) > 5_000_000L
    val isTrackLonger = diffUs > 5_000_000L

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .widthIn(max = 540.dp)
                .fillMaxWidth()
                .imePadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = stringResource(R.string.sync_modal_title),
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${item.sourceFileName} · ${item.trackInfo.codecName.uppercase()}",
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cancel_btn),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // Duration mismatch banner
                if (hasMismatch) {
                    val sign = if (diffUs > 0L) "+" else "-"
                    val diffStr = "$sign${formatShortDurUs(abs(diffUs))}"
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = warnBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(
                                R.string.dur_mismatch_title_fmt,
                                formatShortDurUs(videoDurationUs),
                                formatShortDurUs(item.sourceDurationUs),
                                diffStr
                            ),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = warnFg,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                        )
                    }
                }

                // Title input
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.track_title_label),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        singleLine = true,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Language pills
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.track_lang_label),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("hin", "eng", "tam", "tel", "mal", "ben", "jpn", "und").forEach { code ->
                            SelectableMiniPill(
                                label = code.uppercase(),
                                selected = language.equals(code, ignoreCase = true),
                                onClick = { language = code }
                            )
                        }
                    }
                }

                // Flags
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.track_flags_label),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SelectableMiniPill(
                            label = stringResource(R.string.flag_default),
                            selected = isDefault,
                            onClick = { isDefault = !isDefault }
                        )
                        SelectableMiniPill(
                            label = stringResource(R.string.flag_forced),
                            selected = isForced,
                            onClick = { isForced = !isForced }
                        )
                    }
                }

                // Sync Delay (±ms)
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(
                        text = stringResource(R.string.delay_label),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = delayText,
                        onValueChange = { raw ->
                            if (raw.isEmpty() || raw == "-" || raw.toLongOrNull() != null) {
                                delayText = raw
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        suffix = {
                            Text(
                                text = "ms",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(-1000L, -250L, -50L, 0L, 50L, 250L, 1000L).forEach { step ->
                            val lbl = when {
                                step == 0L -> "0"
                                step > 0L -> "+$step"
                                else -> "$step"
                            }
                            Surface(
                                onClick = {
                                    val next = if (step == 0L) 0L else parsedDelay + step
                                    delayText = next.toString()
                                },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.background,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier.height(28.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 10.dp)
                                ) {
                                    Text(
                                        text = lbl,
                                        fontSize = 11.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                    val helpText = when {
                        parsedDelay < 0L -> stringResource(R.string.delay_help_neg_fmt, abs(parsedDelay))
                        parsedDelay > 0L -> stringResource(R.string.delay_help_pos_fmt, parsedDelay)
                        else -> stringResource(R.string.delay_help_zero)
                    }
                    Text(
                        text = helpText,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Subtitle FPS Rescale OR Audio drift info
                if (item.isTextSubtitle && videoFps > 0.0) {
                    val vFpsFmt = "%.3f".format(videoFps).trimEnd('0').trimEnd('.')
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.fps_rescale_label),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf("match", "23.976", "24", "25", "29.97", "30").forEach { opt ->
                                SelectableMiniPill(
                                    label = if (opt == "match") stringResource(R.string.fps_match_option) else "$opt fps",
                                    selected = fpsFrom == opt,
                                    onClick = { fpsFrom = opt }
                                )
                            }
                        }
                        if (fpsFrom != "match") {
                            val srcFps = fpsFrom.toDoubleOrNull() ?: videoFps
                            val ratioStr = "%.4f".format(srcFps / videoFps)
                            Text(
                                text = stringResource(R.string.fps_video_info_fmt, vFpsFmt, fpsFrom, ratioStr),
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = okFg
                            )
                        }
                    }
                } else if (item.trackInfo.kind == FfiTrackKind.AUDIO) {
                    Text(
                        text = stringResource(R.string.fps_audio_note),
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Clamp to video duration switch when external track is longer
                if (isTrackLonger) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.background,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { clampToVideo = !clampToVideo }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 13.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.clamp_title),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = stringResource(R.string.clamp_sub),
                                    fontSize = 11.5.sp,
                                    lineHeight = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = clampToVideo,
                                onCheckedChange = { clampToVideo = it }
                            )
                        }
                    }
                }

                // Footer buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Text(stringResource(R.string.cancel_btn))
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            onApply(
                                title.trim().ifBlank { item.title },
                                language,
                                isDefault,
                                isForced,
                                parsedDelay,
                                fpsFrom,
                                clampToVideo
                            )
                        },
                        shape = CircleShape
                    ) {
                        Text(stringResource(R.string.apply_btn))
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectableMiniPill(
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
        modifier = Modifier.height(30.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

fun formatShortDurUs(us: Long): String {
    val totalSec = (us.coerceAtLeast(0L)) / 1_000_000L
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return when {
        h > 0L -> "${h}h ${m}m"
        m > 0L -> "${m}m ${s}s"
        else -> "${s}s"
    }
}
