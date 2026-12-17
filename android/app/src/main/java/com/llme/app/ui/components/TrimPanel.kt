package com.llme.app.ui.components

import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.llme.app.R
import com.llme.app.ui.TrimEndSnap
import com.llme.app.ui.TrimSessionState
import com.llme.app.ui.TrimStartSnap
import com.llme.app.ui.TrimSummary
import com.llme.app.ui.theme.CategoryColors
import com.llme.bridge.FfiChapterInfo
import kotlin.math.abs
import kotlin.math.roundToLong

fun usToRoundedSec(us: Long, maxSec: Long = Long.MAX_VALUE): Long {
    val sec = (us.coerceAtLeast(0L) + 500_000L) / 1_000_000L
    return sec.coerceIn(0L, maxSec.coerceAtLeast(0L))
}

fun formatHms(totalSeconds: Long): String {
    val s = totalSeconds.coerceAtLeast(0L)
    val h = s / 3600L
    val m = (s % 3600L) / 60L
    val rem = s % 60L
    return "%02d:%02d:%02d".format(h, m, rem)
}

fun parseHmsSeconds(raw: String, maxSeconds: Long): Long? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val parts = trimmed.split(":").map { it.trim() }
    if (parts.any { it.isEmpty() || !it.all(Char::isDigit) }) return null
    val total = when (parts.size) {
        3 -> (parts[0].toLongOrNull() ?: return null) * 3600L +
            (parts[1].toLongOrNull() ?: return null) * 60L +
            (parts[2].toLongOrNull() ?: return null)
        2 -> (parts[0].toLongOrNull() ?: return null) * 60L +
            (parts[1].toLongOrNull() ?: return null)
        1 -> parts[0].toLongOrNull() ?: return null
        else -> return null
    }
    return total.coerceIn(0L, maxSeconds.coerceAtLeast(1L))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrimPanel(
    isTablet: Boolean,
    darkTheme: Boolean,
    trimState: TrimSessionState,
    summary: TrimSummary,
    estimatedClipBytes: Long,
    chapters: List<FfiChapterInfo>,
    hasExternalConflict: Boolean,
    onSetStartSec: (Long) -> Unit,
    onSetEndSec: (Long) -> Unit,
    onCommitStartKf: () -> Unit = {},
    onCommitEndKf: () -> Unit = {},
    onSetStartSnap: (TrimStartSnap) -> Unit,
    onSetEndSnap: (TrimEndSnap) -> Unit,
    onSelectChapter: (FfiChapterInfo) -> Unit,
    onResetTrim: () -> Unit
) {
    val context = LocalContext.current
    val okBg = if (darkTheme) Color(0xFF0E2A1E) else Color(0xFFE9F8F0)
    val okFg = if (darkTheme) Color(0xFF6EE7B7) else Color(0xFF047857)
    val warnBg = if (darkTheme) CategoryColors.WarnDarkBg else CategoryColors.WarnLightBg
    val warnFg = if (darkTheme) CategoryColors.WarnDarkFg else CategoryColors.WarnLightFg

    val durSec = summary.durationSec.coerceAtLeast(1L)
    val safeDurUs = summary.durationUs.coerceAtLeast(1L).toFloat()
    val leftFrac = (summary.effStartUs.toFloat() / safeDurUs).coerceIn(0f, 1f)
    val rightFrac = (summary.displayEndUs.toFloat() / safeDurUs).coerceIn(0f, 1f)
    val clipPct = ((summary.clipUs * 100L) / summary.durationUs.coerceAtLeast(1L)).coerceIn(1L, 100L)
    val effStartSec = usToRoundedSec(summary.effStartUs, durSec)
    val effEndSec = usToRoundedSec(summary.displayEndUs, durSec)

    Column(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        // 1. Hero Summary Card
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
                            text = stringResource(R.string.trim_hero_title),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.trim_hero_sub),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (summary.isTrimmed) {
                        OutlinedButton(
                            onClick = onResetTrim,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            contentPadding = PaddingValues(horizontal = 13.dp, vertical = 0.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.trim_reset_btn),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                // Visual Trim Range Bar
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(CircleShape)
                            .background(
                                if (summary.isValid) MaterialTheme.colorScheme.surfaceVariant
                                else MaterialTheme.colorScheme.errorContainer
                            )
                    ) {
                        if (summary.isValid && rightFrac > leftFrac) {
                            val barW = maxWidth
                            val fillW = (barW * (rightFrac - leftFrac)).coerceIn(6.dp, barW)
                            val maxOffset = (barW - fillW).coerceAtLeast(0.dp)
                            val startOff = (barW * leftFrac).coerceIn(0.dp, maxOffset)
                            Box(
                                modifier = Modifier
                                    .offset(x = startOff)
                                    .width(fillW)
                                    .fillMaxHeight()
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "00:00:00",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = formatHms(durSec),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                val statsItems = listOf(
                    stringResource(R.string.trim_eff_cut) to if (summary.isValid) {
                        "${formatHms(effStartSec)} → ${formatHms(effEndSec)}"
                    } else "—",
                    stringResource(R.string.trim_clip_dur) to if (summary.isValid) {
                        "${formatShortDurUs(summary.clipUs)} ($clipPct%)"
                    } else "—",
                    stringResource(R.string.trim_est_size) to if (summary.isValid) {
                        Formatter.formatShortFileSize(context, estimatedClipBytes)
                    } else "—"
                )

                if (isTablet) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        statsItems.forEach { (k, v) ->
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
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        statsItems.forEach { (k, v) ->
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
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }

        // Validation / Conflict banners
        if (!summary.isValid) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.trim_invalid_range),
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
        }

        if (hasExternalConflict) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = warnBg,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.trim_ext_conflict_notice),
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = warnFg,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
        }

        // 2. Start & End Timestamp Cards (2-col on tablet, stacked on phone)
        val startCard: @Composable (Modifier) -> Unit = { mod ->
            TrimPointCard(
                modifier = mod,
                title = stringResource(R.string.trim_start_title),
                subtitle = stringResource(R.string.trim_start_sub),
                seconds = trimState.startSec,
                maxSeconds = durSec,
                onSecondsChange = onSetStartSec,
                onSliderFinished = onCommitStartKf,
                kfSectionLabel = stringResource(R.string.trim_kf_start_label),
                isLoadingKf = trimState.isLoadingStartKf,
                kfContent = {
                    val kf = trimState.startKf
                    when {
                        !summary.hasVideo -> ExactStatusPill(
                            text = stringResource(R.string.trim_exact_audio),
                            bg = okBg,
                            fg = okFg
                        )
                        trimState.startSec <= 0L -> ExactStatusPill(
                            text = stringResource(R.string.trim_on_kf_fmt, "00:00:00"),
                            bg = okBg,
                            fg = okFg
                        )
                        trimState.startSec >= durSec -> Text(
                            text = stringResource(R.string.trim_invalid_range),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                        kf != null -> {
                            val prevSec = usToRoundedSec(kf.prevKeyframeUs, durSec)
                            val nextSec = usToRoundedSec(kf.nextKeyframeUs, durSec).coerceAtLeast(prevSec)
                            if (kf.isExact || prevSec == nextSec) {
                                ExactStatusPill(
                                    text = stringResource(R.string.trim_on_kf_fmt, formatHms(effStartSec)),
                                    bg = okBg,
                                    fg = okFg
                                )
                            } else {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    KfChoicePill(
                                        label = stringResource(R.string.trim_prev_kf_fmt, formatHms(prevSec)),
                                        selected = trimState.startSnap == TrimStartSnap.PREV,
                                        onClick = { onSetStartSnap(TrimStartSnap.PREV) }
                                    )
                                    KfChoicePill(
                                        label = stringResource(R.string.trim_next_kf_fmt, formatHms(nextSec)),
                                        selected = trimState.startSnap == TrimStartSnap.NEXT,
                                        onClick = { onSetStartSnap(TrimStartSnap.NEXT) }
                                    )
                                }
                                val deltaSec = if (trimState.startSnap == TrimStartSnap.NEXT) {
                                    abs(nextSec - trimState.startSec).coerceAtLeast(1L)
                                } else {
                                    abs(trimState.startSec - prevSec).coerceAtLeast(1L)
                                }
                                Text(
                                    text = stringResource(
                                        if (trimState.startSnap == TrimStartSnap.NEXT) R.string.trim_start_help_next_fmt
                                        else R.string.trim_start_help_prev_fmt,
                                        deltaSec
                                    ),
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        else -> Text(
                            text = stringResource(R.string.trim_kf_scanning),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            )
        }

        val endCard: @Composable (Modifier) -> Unit = { mod ->
            TrimPointCard(
                modifier = mod,
                title = stringResource(R.string.trim_end_title),
                subtitle = stringResource(R.string.trim_end_sub),
                seconds = trimState.endSec,
                maxSeconds = durSec,
                onSecondsChange = onSetEndSec,
                onSliderFinished = onCommitEndKf,
                kfSectionLabel = stringResource(R.string.trim_kf_end_label),
                isLoadingKf = trimState.isLoadingEndKf,
                kfContent = {
                    val kf = trimState.endKf
                    when {
                        !summary.hasVideo -> ExactStatusPill(
                            text = stringResource(R.string.trim_exact_audio),
                            bg = okBg,
                            fg = okFg
                        )
                        trimState.endSec <= 0L -> Text(
                            text = stringResource(R.string.trim_invalid_range),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                        trimState.endSec >= durSec -> ExactStatusPill(
                            text = stringResource(R.string.trim_end_at_eof),
                            bg = okBg,
                            fg = okFg
                        )
                        kf != null -> {
                            val prevSec = usToRoundedSec(kf.prevKeyframeUs, durSec)
                            val nextSec = usToRoundedSec(kf.nextKeyframeUs, durSec).coerceAtLeast(prevSec)
                            if (kf.isExact || prevSec == nextSec) {
                                ExactStatusPill(
                                    text = stringResource(R.string.trim_on_kf_fmt, formatHms(trimState.endSec)),
                                    bg = okBg,
                                    fg = okFg
                                )
                            } else {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    KfChoicePill(
                                        label = stringResource(R.string.trim_exact_opt_fmt, formatHms(trimState.endSec)),
                                        selected = trimState.endSnap == TrimEndSnap.EXACT,
                                        onClick = { onSetEndSnap(TrimEndSnap.EXACT) }
                                    )
                                    KfChoicePill(
                                        label = stringResource(R.string.trim_prev_kf_fmt, formatHms(prevSec)),
                                        selected = trimState.endSnap == TrimEndSnap.PREV,
                                        onClick = { onSetEndSnap(TrimEndSnap.PREV) }
                                    )
                                    KfChoicePill(
                                        label = stringResource(R.string.trim_next_kf_fmt, formatHms(nextSec)),
                                        selected = trimState.endSnap == TrimEndSnap.NEXT,
                                        onClick = { onSetEndSnap(TrimEndSnap.NEXT) }
                                    )
                                }
                                val helpText = when (trimState.endSnap) {
                                    TrimEndSnap.EXACT -> stringResource(R.string.trim_end_help_exact)
                                    TrimEndSnap.PREV -> stringResource(
                                        R.string.trim_end_help_prev_fmt,
                                        abs(trimState.endSec - prevSec).coerceAtLeast(1L)
                                    )
                                    TrimEndSnap.NEXT -> stringResource(
                                        R.string.trim_end_help_next_fmt,
                                        abs(nextSec - trimState.endSec).coerceAtLeast(1L)
                                    )
                                }
                                Text(
                                    text = helpText,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        else -> ExactStatusPill(
                            text = stringResource(R.string.trim_exact_opt_fmt, formatHms(trimState.endSec)),
                            bg = okBg,
                            fg = okFg
                        )
                    }
                }
            )
        }

        if (isTablet) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                startCard(Modifier.weight(1f))
                endCard(Modifier.weight(1f))
            }
        } else {
            startCard(Modifier.fillMaxWidth())
            endCard(Modifier.fillMaxWidth())
        }

        // 3. Chapters Quick-Fill Card (real FFmpeg chapters)
        if (chapters.isNotEmpty()) {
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
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.trim_chapters_title),
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.trim_chapters_sub),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        chapters.forEach { ch ->
                            val chStartSec = usToRoundedSec(ch.startUs, durSec)
                            val chEndSec = usToRoundedSec(ch.endUs, durSec).coerceIn(chStartSec, durSec)
                            val isActive = trimState.startSec == chStartSec && trimState.endSec == chEndSec
                            Surface(
                                onClick = { onSelectChapter(ch) },
                                shape = RoundedCornerShape(14.dp),
                                color = if (isActive) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.background,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                )
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = ch.title,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${formatHms(chStartSec)} → ${formatHms(chEndSec)}",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TrimPointCard(
    modifier: Modifier,
    title: String,
    subtitle: String,
    seconds: Long,
    maxSeconds: Long,
    onSecondsChange: (Long) -> Unit,
    onSliderFinished: () -> Unit,
    kfSectionLabel: String,
    isLoadingKf: Boolean,
    kfContent: @Composable ColumnScope.() -> Unit
) {
    val focusManager = LocalFocusManager.current
    var textValue by remember { mutableStateOf(formatHms(seconds)) }
    var isFocused by remember { mutableStateOf(false) }

    LaunchedEffect(seconds, isFocused) {
        if (!isFocused) {
            textValue = formatHms(seconds)
        }
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            OutlinedTextField(
                value = textValue,
                onValueChange = { raw ->
                    val filtered = raw.filter { it.isDigit() || it == ':' }.take(8)
                    textValue = filtered
                    if (Regex("^\\d{2}:\\d{2}:\\d{2}$").matches(filtered)) {
                        parseHmsSeconds(filtered, maxSeconds)?.let { parsed ->
                            if (parsed != seconds) onSecondsChange(parsed)
                        }
                    }
                },
                singleLine = true,
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                ),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        val parsed = parseHmsSeconds(textValue, maxSeconds)
                        if (parsed != null) {
                            onSecondsChange(parsed)
                            textValue = formatHms(parsed)
                        } else {
                            textValue = formatHms(seconds)
                        }
                        focusManager.clearFocus()
                    }
                ),
                shape = RoundedCornerShape(24.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.background,
                    unfocusedContainerColor = MaterialTheme.colorScheme.background,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { fs ->
                        val wasFocused = isFocused
                        isFocused = fs.isFocused
                        if (wasFocused && !fs.isFocused) {
                            val parsed = parseHmsSeconds(textValue, maxSeconds)
                            if (parsed != null) {
                                onSecondsChange(parsed)
                                textValue = formatHms(parsed)
                            } else {
                                textValue = formatHms(seconds)
                            }
                        }
                    }
            )

            Slider(
                value = seconds.toFloat().coerceIn(0f, maxSeconds.coerceAtLeast(1L).toFloat()),
                onValueChange = { v ->
                    if (isFocused) focusManager.clearFocus()
                    val sec = v.roundToLong().coerceIn(0L, maxSeconds)
                    if (sec != seconds) {
                        textValue = formatHms(sec)
                        onSecondsChange(sec)
                    }
                },
                onValueChangeFinished = onSliderFinished,
                valueRange = 0f..maxSeconds.coerceAtLeast(1L).toFloat(),
                modifier = Modifier.fillMaxWidth()
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(-60L, -10L, -1L, 1L, 10L, 60L).forEach { delta ->
                    val label = if (delta > 0) "+${delta}s" else "${delta}s"
                    Surface(
                        onClick = {
                            if (isFocused) focusManager.clearFocus()
                            val next = (seconds + delta).coerceIn(0L, maxSeconds)
                            textValue = formatHms(next)
                            onSecondsChange(next)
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
                                text = label,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = kfSectionLabel,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (isLoadingKf) {
                        CircularProgressIndicator(
                            strokeWidth = 1.5.dp,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
                kfContent()
            }
        }
    }
}

@Composable
private fun KfChoicePill(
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
        modifier = Modifier.height(32.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Text(
                text = label,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ExactStatusPill(
    text: String,
    bg: Color,
    fg: Color
) {
    Surface(
        shape = CircleShape,
        color = bg
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = fg,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
        )
    }
}
