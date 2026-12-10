package com.llme.app.ui.components

import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.llme.app.R
import com.llme.app.service.ProcessingCoordinator
import com.llme.app.service.ProcessingState
import com.llme.app.storage.SaveLocationMode
import com.llme.app.storage.StorageManager
import com.llme.app.ui.SaveSheetState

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
        Dialog(onDismissRequest = { if (canDismiss) onDismiss() }) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 4.dp,
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
            ) {
                SaveAndProgressBody(
                    sheetState = sheetState,
                    processingState = processingState,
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
        val modalSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { if (canDismiss) onDismiss() },
            sheetState = modalSheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            SaveAndProgressBody(
                sheetState = sheetState,
                processingState = processingState,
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

@Composable
private fun SaveAndProgressBody(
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
    val context = LocalContext.current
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
            .padding(start = 22.dp, end = 22.dp, top = 8.dp, bottom = 24.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        when (processingState) {
            is ProcessingState.Idle -> {
                Text(
                    text = stringResource(R.string.save_dialog_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )

                OutlinedTextField(
                    value = sheetState.editableBaseName,
                    onValueChange = onUpdateFileName,
                    label = { Text(stringResource(R.string.filename_label)) },
                    singleLine = true,
                    suffix = {
                        Text(
                            text = ".${sheetState.extension}",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold
                        )
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = stringResource(R.string.save_location_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = sheetState.locationMode == SaveLocationMode.AUTO,
                        onClick = { onSelectLocationMode(SaveLocationMode.AUTO) },
                        label = { Text(stringResource(R.string.loc_auto)) }
                    )
                    FilterChip(
                        selected = sheetState.locationMode == SaveLocationMode.MANUAL,
                        onClick = { onSelectLocationMode(SaveLocationMode.MANUAL) },
                        label = { Text(stringResource(R.string.loc_manual)) }
                    )
                    FilterChip(
                        selected = sheetState.locationMode == SaveLocationMode.EXTERNAL_SAF,
                        onClick = {
                            onSelectLocationMode(SaveLocationMode.EXTERNAL_SAF)
                            if (sheetState.externalTreeUri == null) folderPicker.launch(null)
                        },
                        label = { Text(stringResource(R.string.loc_external)) }
                    )
                }

                if (sheetState.locationMode == SaveLocationMode.MANUAL) {
                    OutlinedTextField(
                        value = sheetState.manualSubFolder,
                        onValueChange = onUpdateManualSubFolder,
                        label = { Text(stringResource(R.string.manual_subfolder_label)) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (sheetState.existingManualSubfolders.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.existing_subfolders_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            item {
                                FilterChip(
                                    selected = sheetState.manualSubFolder.isBlank(),
                                    onClick = { onSelectManualSubFolder("") },
                                    label = { Text(stringResource(R.string.manual_root_chip)) }
                                )
                            }
                            items(sheetState.existingManualSubfolders) { sub ->
                                val isSel = sheetState.manualSubFolder.trim().trim('/', '\\')
                                    .equals(sub, ignoreCase = true)
                                FilterChip(
                                    selected = isSel,
                                    onClick = { onSelectManualSubFolder(sub) },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Rounded.Folder,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    },
                                    label = { Text(sub) }
                                )
                            }
                        }
                    }
                } else if (sheetState.locationMode == SaveLocationMode.EXTERNAL_SAF) {
                    OutlinedButton(
                        onClick = { folderPicker.launch(null) },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            sheetState.externalDisplayLabel.ifBlank {
                                stringResource(R.string.choose_external_folder)
                            }
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (sheetState.isCheckingDestination) {
                                "${sheetState.destination.humanDisplayPath()}/… (${stringResource(R.string.checking_folder_hint)})"
                            } else {
                                "${sheetState.destination.humanDisplayPath()}/${sheetState.duplicatePlan.targetFilename}"
                            },
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall
                        )
                        val reqStr = Formatter.formatShortFileSize(context, sheetState.estimatedBytes)
                        val availStr = if (sheetState.availableBytes > 0L) {
                            Formatter.formatShortFileSize(context, sheetState.availableBytes)
                        } else {
                            "—"
                        }
                        Text(
                            text = stringResource(R.string.storage_check_fmt, reqStr, availStr),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (sheetState.hasEnoughSpace) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                    }
                }

                if (!sheetState.hasEnoughSpace) {
                    Text(
                        text = stringResource(R.string.insufficient_space_err),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                // Duplicate notice & dynamic Option B rename checkbox right above Cancel / Save
                val plainName = StorageManager.formatNormalizedPlainName(
                    sheetState.editableBaseName,
                    sheetState.extension
                )
                if (!sheetState.isCheckingDestination &&
                    !sheetState.duplicatePlan.targetFilename.equals(plainName, ignoreCase = true)
                ) {
                    Text(
                        text = stringResource(R.string.duplicate_notice, sheetState.duplicatePlan.targetFilename),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (!sheetState.isCheckingDestination && sheetState.duplicatePlan.showRenameCheckbox) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Checkbox(
                            checked = sheetState.renameExistingChecked,
                            onCheckedChange = onToggleRenameExisting
                        )
                        Text(
                            text = stringResource(
                                R.string.rename_existing_checkbox_fmt,
                                sheetState.renamePreviewSuffix ?: "(1)"
                            ),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }

                if (
                    !sheetState.isCheckingDestination &&
                    sheetState.locationMode != SaveLocationMode.EXTERNAL_SAF &&
                    sheetState.mediaRootTreeUri == null
                ) {
                    val isBlocked = sheetState.hasPlainInDest && !sheetState.canRenameExisting
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isBlocked) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(
                                    if (isBlocked) {
                                        R.string.saf_rename_blocked_notice
                                    } else {
                                        R.string.saf_save_optional_hint
                                    }
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isBlocked) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                            FilledTonalButton(
                                onClick = {
                                    val hint = StorageManager.ensureMediaRootExistsAndBuildHintUri(context)
                                    mediaRootPicker.launch(hint)
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.FolderOpen,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.grant_media_folder_btn))
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.cancel_btn))
                    }
                    Button(
                        onClick = onConfirmSave,
                        enabled = sheetState.canSave,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.save_btn))
                    }
                }
            }

            is ProcessingState.Running -> {
                Text(
                    text = stringResource(R.string.saving_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = processingState.targetFilename,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodyMedium
                )
                LinearProgressIndicator(
                    progress = { (processingState.progressPct / 100.0).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                )
                val writtenStr = Formatter.formatShortFileSize(context, processingState.bytesWritten)
                val totalStr = Formatter.formatShortFileSize(context, processingState.estimatedTotalBytes)
                val speedMb = processingState.speedBytesPerSec / (1024.0 * 1024.0)
                val etaText = processingState.etaSeconds?.let { " · ETA ${it}s" } ?: ""
                Text(
                    text = "%.1f%%  ·  %.1f MB/s  ·  %s / %s%s".format(
                        processingState.progressPct,
                        speedMb,
                        writtenStr,
                        totalStr,
                        etaText
                    ),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = { ProcessingCoordinator.requestCancel() },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.cancel_btn))
                }
            }

            is ProcessingState.Success -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.saved_success_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = processingState.displayPath,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall
                        )
                        val oldStr = Formatter.formatShortFileSize(context, processingState.oldSizeBytes)
                        val newStr = Formatter.formatShortFileSize(context, processingState.newSizeBytes)
                        val sec = processingState.elapsedMs / 1000.0
                        Text(
                            text = "$oldStr → $newStr  ·  %.2fs  ·  ${processingState.packetsCopied} packets".format(sec),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onInspectOutput(processingState.outputUri) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.inspect_new_file))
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
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = stringResource(R.string.share_report))
                    }
                }

                Button(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.done_btn))
                }
            }

            is ProcessingState.Failed -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                    Text(
                        text = processingState.message,
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
                Button(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.done_btn))
                }
            }
        }
    }
}
