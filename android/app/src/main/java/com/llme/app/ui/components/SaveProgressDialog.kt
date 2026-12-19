package com.llme.app.ui.components
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearEasing

import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.llme.app.R
import com.llme.app.service.ProcessingCoordinator
import com.llme.app.service.ProcessingState
import com.llme.app.storage.SaveLocationMode
import com.llme.app.storage.StorageManager
import com.llme.app.ui.SaveSheetState
import com.llme.app.ui.theme.CategoryColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveAndProgressOverlay(
    isTablet: Boolean,
    sheetState: SaveSheetState,
    processingState: ProcessingState,
    onUpdateFileName: (String) -> Unit,
    onToggleRenameExisting: (Boolean) -> Unit,
    onSelectLocationMode: (SaveLocationMode) -> Unit,
    onUpdateManualSubFolder: (String) -> Unit,
    onSelectManualSubFolder: (String) -> Unit,
    onPickExternalTree: (Uri) -> Unit,
    onGrantMediaRootTree: (Uri) -> Boolean,
    onConfirmSave: () -> Unit,
    onInspectOutput: (Uri) -> Unit,
    onDismiss: () -> Unit
) {
    val canDismiss = processingState !is ProcessingState.Running

    if (isTablet) {
        Dialog(
            onDismissRequest = { if (canDismiss) onDismiss() },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .padding(16.dp)
                    .widthIn(max = 500.dp)
                    .fillMaxWidth()
            ) {
                SaveOverlayContent(
                    sheetState = sheetState,
                    processingState = processingState,
                    canDismiss = canDismiss,
                    onUpdateFileName = onUpdateFileName,
                    onToggleRenameExisting = onToggleRenameExisting,
                    onSelectLocationMode = onSelectLocationMode,
                    onUpdateManualSubFolder = onUpdateManualSubFolder,
                    onSelectManualSubFolder = onSelectManualSubFolder,
                    onPickExternalTree = onPickExternalTree,
                    onGrantMediaRootTree = onGrantMediaRootTree,
                    onConfirmSave = onConfirmSave,
                    onInspectOutput = onInspectOutput,
                    onDismiss = onDismiss
                )
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = { if (canDismiss) onDismiss() },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            dragHandle = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outline) }
        ) {
            SaveOverlayContent(
                sheetState = sheetState,
                processingState = processingState,
                canDismiss = canDismiss,
                onUpdateFileName = onUpdateFileName,
                onToggleRenameExisting = onToggleRenameExisting,
                onSelectLocationMode = onSelectLocationMode,
                onUpdateManualSubFolder = onUpdateManualSubFolder,
                onSelectManualSubFolder = onSelectManualSubFolder,
                onPickExternalTree = onPickExternalTree,
                onGrantMediaRootTree = onGrantMediaRootTree,
                onConfirmSave = onConfirmSave,
                onInspectOutput = onInspectOutput,
                onDismiss = onDismiss
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SaveOverlayContent(
    sheetState: SaveSheetState,
    processingState: ProcessingState,
    canDismiss: Boolean,
    onUpdateFileName: (String) -> Unit,
    onToggleRenameExisting: (Boolean) -> Unit,
    onSelectLocationMode: (SaveLocationMode) -> Unit,
    onUpdateManualSubFolder: (String) -> Unit,
    onSelectManualSubFolder: (String) -> Unit,
    onPickExternalTree: (Uri) -> Unit,
    onGrantMediaRootTree: (Uri) -> Boolean,
    onConfirmSave: () -> Unit,
    onInspectOutput: (Uri) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val okBg = if (isDark) CategoryColors.SuccessDarkBg else CategoryColors.SuccessLightBg
    val okFg = if (isDark) CategoryColors.SuccessDarkFg else CategoryColors.SuccessLightFg

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onPickExternalTree(uri)
    }
    val wrongFolderMsg = stringResource(R.string.wrong_media_folder_toast)
    val mediaRootPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && !onGrantMediaRootTree(uri)) {
            Toast.makeText(context, wrongFolderMsg, Toast.LENGTH_LONG).show()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 22.dp, vertical = 18.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        when (processingState) {
            is ProcessingState.Idle -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(if (sheetState.isContainerRemux) R.string.remux_dialog_title else R.string.save_dialog_title),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = (-0.3).sp
                    )
                    if (canDismiss) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.cancel_btn),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                if (sheetState.isContainerRemux && sheetState.sourceExtension.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = okBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(
                                R.string.remux_dialog_badge_fmt,
                                sheetState.sourceExtension.uppercase(),
                                sheetState.extension.uppercase()
                            ),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = okFg,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
                        )
                    }
                }

                if (sheetState.primaryMetaEditedCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = okBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(
                                R.string.meta_save_badge_fmt,
                                sheetState.primaryMetaEditedCount
                            ),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = okFg,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
                        )
                    }
                }

                if (sheetState.isMergeJob && sheetState.mergeClipCount >= 2) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = okBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(
                                if (sheetState.mergeAutoChapters) R.string.merge_save_badge_ch_fmt
                                else R.string.merge_save_badge_fmt,
                                sheetState.mergeClipCount,
                                formatShortDurUs(sheetState.mergeDurationUs)
                            ),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = okFg,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
                        )
                    }
                }

                sheetState.trimLabel?.let { tLabel ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = okBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(R.string.trim_save_badge_fmt, tLabel),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = okFg,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
                        )
                    }
                }

                if (sheetState.externalAddedCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = okBg,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (sheetState.externalSyncedCount > 0) {
                                stringResource(
                                    R.string.ext_save_badge_synced_fmt,
                                    sheetState.externalAddedCount,
                                    sheetState.externalSyncedCount
                                )
                            } else {
                                stringResource(
                                    R.string.ext_save_badge_fmt,
                                    sheetState.externalAddedCount
                                )
                            },
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = okFg,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp)
                        )
                    }
                }

                // Editable filename with locked monospace extension badge
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.filename_label),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = sheetState.editableBaseName,
                        onValueChange = onUpdateFileName,
                        singleLine = true,
                        suffix = {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text(
                                    text = ".${sheetState.extension}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                )
                            }
                        },
                        shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.background,
                            unfocusedContainerColor = MaterialTheme.colorScheme.background,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Location mode pill chips
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.save_location_label),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LocationPill(
                            label = stringResource(R.string.loc_auto),
                            selected = sheetState.locationMode == SaveLocationMode.AUTO,
                            onClick = { onSelectLocationMode(SaveLocationMode.AUTO) }
                        )
                        LocationPill(
                            label = stringResource(R.string.loc_manual),
                            selected = sheetState.locationMode == SaveLocationMode.MANUAL,
                            onClick = { onSelectLocationMode(SaveLocationMode.MANUAL) }
                        )
                        LocationPill(
                            label = stringResource(R.string.loc_external),
                            selected = sheetState.locationMode == SaveLocationMode.EXTERNAL_SAF,
                            onClick = {
                                onSelectLocationMode(SaveLocationMode.EXTERNAL_SAF)
                                if (sheetState.externalTreeUri == null) folderPicker.launch(null)
                            }
                        )
                    }
                }

                if (sheetState.locationMode == SaveLocationMode.MANUAL) {
                    OutlinedTextField(
                        value = sheetState.manualSubFolder,
                        onValueChange = onUpdateManualSubFolder,
                        placeholder = {
                            Text(
                                text = stringResource(R.string.manual_subfolder_label),
                                fontSize = 13.sp
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(20.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.background,
                            unfocusedContainerColor = MaterialTheme.colorScheme.background,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (sheetState.existingManualSubfolders.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.existing_subfolders_label),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            item {
                                LocationPill(
                                    label = stringResource(R.string.manual_root_chip),
                                    selected = sheetState.manualSubFolder.isBlank(),
                                    compact = true,
                                    onClick = { onSelectManualSubFolder("") }
                                )
                            }
                            items(sheetState.existingManualSubfolders) { sub ->
                                val isSel = sheetState.manualSubFolder.trim().trim('/', '\\')
                                    .equals(sub, ignoreCase = true)
                                LocationPill(
                                    label = sub,
                                    selected = isSel,
                                    compact = true,
                                    leadingFolderIcon = true,
                                    onClick = { onSelectManualSubFolder(sub) }
                                )
                            }
                        }
                    }
                } else if (sheetState.locationMode == SaveLocationMode.EXTERNAL_SAF) {
                    OutlinedButton(
                        onClick = { folderPicker.launch(null) },
                        shape = CircleShape,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Icon(
                            Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = sheetState.externalDisplayLabel.ifBlank {
                                stringResource(R.string.choose_external_folder)
                            },
                            fontSize = 13.sp
                        )
                    }
                }

                // Live destination path preview box
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (sheetState.isCheckingDestination) {
                            "${sheetState.destination.humanDisplayPath()}/… (${stringResource(R.string.checking_folder_hint)})"
                        } else {
                            "${sheetState.destination.humanDisplayPath()}/${sheetState.duplicatePlan.targetFilename}"
                        },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }

                // Storage pre-flight status pill
                val reqStr = Formatter.formatShortFileSize(context, sheetState.estimatedBytes)
                val availStr = if (sheetState.availableBytes > 0L) {
                    Formatter.formatShortFileSize(context, sheetState.availableBytes)
                } else {
                    "—"
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (sheetState.hasEnoughSpace) okBg else MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.storage_check_fmt, reqStr, availStr),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (sheetState.hasEnoughSpace) okFg else MaterialTheme.colorScheme.onErrorContainer
                        )
                        if (!sheetState.hasEnoughSpace) {
                            Text(
                                text = stringResource(R.string.insufficient_space_err),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }

                // Duplicate notice & neutral circular Option B checkbox
                val plainName = StorageManager.formatNormalizedPlainName(
                    sheetState.editableBaseName,
                    sheetState.extension
                )
                val showDupNotice = !sheetState.isCheckingDestination &&
                    !sheetState.duplicatePlan.targetFilename.equals(plainName, ignoreCase = true)

                if (!sheetState.isCheckingDestination && sheetState.duplicatePlan.showRenameCheckbox) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.background,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onToggleRenameExisting(!sheetState.renameExistingChecked) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularCheckMark(
                                checked = sheetState.renameExistingChecked,
                                modifier = Modifier.padding(top = 1.dp)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = stringResource(
                                        R.string.rename_existing_checkbox_fmt,
                                        sheetState.renamePreviewSuffix ?: "(1)"
                                    ),
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (showDupNotice) {
                                    Text(
                                        text = stringResource(
                                            R.string.duplicate_notice,
                                            sheetState.duplicatePlan.targetFilename
                                        ),
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                } else if (showDupNotice) {
                    Text(
                        text = stringResource(R.string.duplicate_notice, sheetState.duplicatePlan.targetFilename),
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Optional SAF hint card
                if (
                    !sheetState.isCheckingDestination &&
                    sheetState.locationMode != SaveLocationMode.EXTERNAL_SAF &&
                    sheetState.mediaRootTreeUri == null
                ) {
                    val isBlocked = sheetState.hasPlainInDest && !sheetState.canRenameExisting
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isBlocked) {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        } else {
                            Color.Transparent
                        },
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(13.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(
                                    if (isBlocked) R.string.saf_rename_blocked_notice
                                    else R.string.saf_save_optional_hint
                                ),
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedButton(
                                onClick = {
                                    val hint = StorageManager.ensureMediaRootExistsAndBuildHintUri(context)
                                    mediaRootPicker.launch(hint)
                                },
                                shape = CircleShape,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.grant_media_folder_btn),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.cancel_btn),
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Button(
                        onClick = onConfirmSave,
                        enabled = sheetState.canSave,
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                    ) {
                        Text(
                            text = "${stringResource(R.string.save_btn)} →",
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            is ProcessingState.Running -> {
                Text(
                    text = stringResource(R.string.saving_title),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = (-0.3).sp
                )
                Text(
                    text = processingState.targetFilename,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val targetProgress = (processingState.progressPct / 100.0).toFloat().coerceIn(0f, 1f)
                val smoothProgress by animateFloatAsState(
                    targetValue = targetProgress,
                    animationSpec = tween(durationMillis = 120, easing = LinearEasing),
                    label = "llme_smooth_progress"
                )
                LinearProgressIndicator(
                    progress = { smoothProgress },
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape)
                )
                val writtenStr = Formatter.formatShortFileSize(context, processingState.bytesWritten)
                val totalStr = Formatter.formatShortFileSize(context, processingState.estimatedTotalBytes)
                val speedMb = processingState.speedBytesPerSec / (1024.0 * 1024.0)
                val etaText = processingState.etaSeconds?.let { " · ETA ${it.coerceAtLeast(1)}s" } ?: ""
                Text(
                    text = "%.1f%%  ·  %.1f MB/s  ·  %s / %s%s".format(
                        processingState.progressPct,
                        speedMb,
                        writtenStr,
                        totalStr,
                        etaText
                    ),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                OutlinedButton(
                    onClick = { ProcessingCoordinator.requestCancel() },
                    shape = CircleShape,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                ) {
                    Text(
                        text = stringResource(R.string.cancel_btn),
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            is ProcessingState.Success -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = okFg
                        )
                        Text(
                            text = stringResource(R.string.saved_success_title),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }

                val oldStr = Formatter.formatShortFileSize(context, processingState.oldSizeBytes)
                val newStr = Formatter.formatShortFileSize(context, processingState.newSizeBytes)
                val sec = processingState.elapsedMs / 1000.0
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = okBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "$oldStr → $newStr  ·  %.2fs  ·  ${processingState.packetsCopied} packets".format(sec),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = okFg,
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp)
                    )
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.background,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = processingState.displayPath,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onInspectOutput(processingState.outputUri) },
                        shape = CircleShape,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.inspect_new_file),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = processingState.mimeType
                                putExtra(Intent.EXTRA_STREAM, processingState.outputUri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(send, processingState.outputFilename))
                        },
                        shape = CircleShape,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        modifier = Modifier.height(40.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Share,
                            contentDescription = stringResource(R.string.share_report),
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }

                Button(
                    onClick = onDismiss,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                ) {
                    Text(
                        text = stringResource(R.string.done_btn),
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            is ProcessingState.Failed -> {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = processingState.message,
                            fontSize = 13.5.sp,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
                Button(
                    onClick = onDismiss,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                ) {
                    Text(
                        text = stringResource(R.string.done_btn),
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
private fun LocationPill(
    label: String,
    selected: Boolean,
    compact: Boolean = false,
    leadingFolderIcon: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier.height(if (compact) 28.dp else 34.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier.padding(horizontal = if (compact) 11.dp else 14.dp)
        ) {
            if (leadingFolderIcon) {
                Icon(
                    Icons.Rounded.Folder,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = label,
                fontSize = if (compact) 12.sp else 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun CircularCheckMark(
    checked: Boolean,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(20.dp)
            .clip(CircleShape)
            .background(if (checked) MaterialTheme.colorScheme.primary else Color.Transparent)
            .border(
                width = 1.5.dp,
                color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        if (checked) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(13.dp)
            )
        }
    }
}
