package com.llme.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.llme.app.BuildConfig
import com.llme.app.R
import com.llme.app.data.DiagnosticLogger
import com.llme.app.data.LlmePreferences
import com.llme.app.storage.StorageManager
import com.llme.app.ui.LlmeBrandMark

@Composable
fun SettingsScreen(
    preferences: LlmePreferences,
    engineVersion: String,
    hasMediaFolderAccess: Boolean,
    onToggleDarkTheme: (Boolean) -> Unit,
    onSelectLanguage: (String) -> Unit,
    onGrantMediaRootTree: (Uri) -> Boolean,
    onRevokeMediaRootAccess: () -> Unit
) {
    val context = LocalContext.current
    var showAboutDialog by remember { mutableStateOf(false) }
    val wrongFolderMsg = stringResource(R.string.wrong_media_folder_toast)
    val mediaRootPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null && !onGrantMediaRootTree(uri)) {
            Toast.makeText(context, wrongFolderMsg, Toast.LENGTH_LONG).show()
        }
    }

    if (showAboutDialog) {
        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            containerColor = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(24.dp),
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    LlmeBrandMark(sizeDp = 36)
                    Text(
                        text = stringResource(R.string.app_name),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Version: ${BuildConfig.VERSION_NAME}",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Engine: $engineVersion",
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text(
                        text = "Open-Source Notices:\n" +
                            "• FFmpeg (dynamically linked under LGPL v2.1+; built without GPL/nonfree components)\n" +
                            "• Rust Core Engine + Mozilla UniFFI (MPL-2.0) + JNA (Apache-2.0 / LGPL)\n" +
                            "• AndroidX Jetpack Compose & Material 3 (Apache-2.0)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { showAboutDialog = false },
                    shape = CircleShape
                ) {
                    Text(stringResource(R.string.done_btn))
                }
            }
        )
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        contentAlignment = Alignment.TopCenter
    ) {
        val isCompact = maxWidth < 540.dp
        val isHindi = preferences.languageTag.startsWith("hi")

        Column(
            modifier = Modifier
                .widthIn(max = 700.dp)
                .fillMaxWidth()
                .padding(
                    horizontal = if (isCompact) 14.dp else 20.dp,
                    vertical = if (isCompact) 16.dp else 24.dp
                ),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Box(
                modifier = Modifier.height(36.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = stringResource(R.string.nav_settings),
                    fontSize = 26.sp,
                    lineHeight = 36.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = (-0.6).sp,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // 1. Appearance (Light | Dark)
                    SettingsItemRow(
                        isCompact = isCompact,
                        title = stringResource(R.string.appearance_title),
                        subtitle = stringResource(R.string.appearance_sub)
                    ) {
                        SegmentedPillToggle(
                            leftLabel = stringResource(R.string.theme_light),
                            rightLabel = stringResource(R.string.theme_dark),
                            rightSelected = preferences.darkTheme,
                            onSelectLeft = { onToggleDarkTheme(false) },
                            onSelectRight = { onToggleDarkTheme(true) }
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // 2. Language (English | हिंदी)
                    SettingsItemRow(
                        isCompact = isCompact,
                        title = stringResource(R.string.language_title),
                        subtitle = stringResource(R.string.language_sub)
                    ) {
                        SegmentedPillToggle(
                            leftLabel = "English",
                            rightLabel = "हिंदी",
                            rightSelected = isHindi,
                            onSelectLeft = { onSelectLanguage("en") },
                            onSelectRight = { onSelectLanguage("hi") }
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // 3. Default Output Folder
                    SettingsItemRow(
                        isCompact = isCompact,
                        title = stringResource(R.string.default_output_title),
                        subtitle = "Download/#/LLME/Media/ (Videos, Audio, Subtitles, Manual)",
                        monoSubtitle = true
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // 4. Optional SAF Folder Access
                    SettingsItemRow(
                        isCompact = isCompact,
                        title = stringResource(R.string.media_folder_access_title),
                        subtitle = stringResource(
                            if (hasMediaFolderAccess) R.string.media_folder_access_granted
                            else R.string.media_folder_access_not_granted
                        )
                    ) {
                        if (hasMediaFolderAccess) {
                            OutlinedButton(
                                onClick = onRevokeMediaRootAccess,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                                modifier = Modifier.height(36.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.revoke_media_folder_btn),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        } else {
                            Button(
                                onClick = {
                                    val hint = StorageManager.ensureMediaRootExistsAndBuildHintUri(context)
                                    mediaRootPicker.launch(hint)
                                },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                                modifier = Modifier.height(36.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.grant_media_folder_btn),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // 5. Export Diagnostic Logs
                    SettingsItemRow(
                        isCompact = isCompact,
                        title = stringResource(R.string.export_logs_title),
                        subtitle = stringResource(R.string.export_logs_sub)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val file = DiagnosticLogger.prepareExportFile(context, engineVersion)
                                val uri = FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.fileprovider",
                                    file
                                )
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(send, file.name))
                            },
                            shape = CircleShape,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.export_logs_btn),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // 6. About LLME & Open-Source Licenses
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 76.dp)
                            .clickable { showAboutDialog = true }
                            .padding(horizontal = if (isCompact) 16.dp else 20.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        LlmeBrandMark(sizeDp = 36)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.about_title),
                                fontSize = 14.5.sp,
                                lineHeight = 22.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${stringResource(R.string.app_full_name)} · v${BuildConfig.VERSION_NAME}",
                                fontSize = 13.sp,
                                lineHeight = 20.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsItemRow(
    isCompact: Boolean,
    title: String,
    subtitle: String,
    monoSubtitle: Boolean = false,
    trailing: (@Composable () -> Unit)? = null
) {
    val hPad = if (isCompact) 16.dp else 20.dp
    if (isCompact && trailing != null) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 76.dp)
                .padding(horizontal = hPad, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    fontSize = 14.5.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    fontFamily = if (monoSubtitle) FontFamily.Monospace else FontFamily.Default,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            trailing()
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 76.dp)
                .padding(horizontal = hPad, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    fontSize = 14.5.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    fontFamily = if (monoSubtitle) FontFamily.Monospace else FontFamily.Default,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (trailing != null) {
                trailing()
            }
        }
    }
}

@Composable
private fun SegmentedPillToggle(
    leftLabel: String,
    rightLabel: String,
    rightSelected: Boolean,
    onSelectLeft: () -> Unit,
    onSelectRight: () -> Unit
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
        SegmentedPillOption(
            label = leftLabel,
            selected = !rightSelected,
            onClick = onSelectLeft
        )
        SegmentedPillOption(
            label = rightLabel,
            selected = rightSelected,
            onClick = onSelectRight
        )
    }
}

@Composable
private fun SegmentedPillOption(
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
            modifier = Modifier.padding(horizontal = 14.dp)
        ) {
            Text(
                text = label,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}
