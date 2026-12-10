package com.llme.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.llme.app.BuildConfig
import com.llme.app.R
import com.llme.app.data.DiagnosticLogger
import com.llme.app.data.LlmePreferences
import com.llme.app.storage.StorageManager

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
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_llme_logo),
                        contentDescription = "LLME",
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(11.dp))
                    )
                    Text("LLME")
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Version: ${BuildConfig.VERSION_NAME}")
                    Text("Engine: $engineVersion", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                    Text(
                        text = "Open-Source Notices:\n" +
                            "• FFmpeg (dynamically linked under LGPL v2.1+; built without GPL/nonfree components)\n" +
                            "• Rust Core Engine + Mozilla UniFFI (MPL-2.0) + JNA (Apache-2.0 / LGPL)\n" +
                            "• AndroidX Jetpack Compose & Material 3 (Apache-2.0)",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showAboutDialog = false }) {
                    Text(stringResource(R.string.done_btn))
                }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_appearance),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.dark_theme_title), fontWeight = FontWeight.SemiBold)
                            Text(
                                stringResource(R.string.dark_theme_sub),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = preferences.darkTheme,
                            onCheckedChange = onToggleDarkTheme
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.language_title), fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FilterChip(
                                selected = preferences.languageTag == "en",
                                onClick = { onSelectLanguage("en") },
                                label = { Text("English") }
                            )
                            FilterChip(
                                selected = preferences.languageTag == "hi",
                                onClick = { onSelectLanguage("hi") },
                                label = { Text("हिन्दी") }
                            )
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.settings_storage),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.default_output_title), fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "Download/#/LLME/Media/",
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.media_folder_access_title), fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (hasMediaFolderAccess) {
                                stringResource(R.string.media_folder_access_granted)
                            } else {
                                stringResource(R.string.media_folder_access_not_granted)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (hasMediaFolderAccess) {
                                OutlinedButton(
                                    onClick = onRevokeMediaRootAccess,
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(stringResource(R.string.revoke_media_folder_btn))
                                }
                            } else {
                                FilledTonalButton(
                                    onClick = {
                                        val hint = StorageManager.ensureMediaRootExistsAndBuildHintUri(context)
                                        mediaRootPicker.launch(hint)
                                    },
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(stringResource(R.string.grant_media_folder_btn))
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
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
                            }
                            .padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(stringResource(R.string.export_logs_title), fontWeight = FontWeight.SemiBold)
                        Text(
                            text = stringResource(R.string.export_logs_sub),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showAboutDialog = true }
                            .padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(stringResource(R.string.about_title), fontWeight = FontWeight.SemiBold)
                        Text(
                            text = stringResource(R.string.about_sub),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
