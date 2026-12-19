package com.llme.app.ui

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import com.llme.app.ui.components.ExternalTrackImportDialog
import com.llme.app.ui.components.ExternalTrackSyncDialog
import com.llme.app.ui.components.PrimaryTrackMetadataDialog
import com.llme.bridge.FfiTrackKind
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.llme.app.BuildConfig
import com.llme.app.R
import com.llme.app.data.LlmePreferences
import com.llme.app.service.ProcessingCoordinator
import com.llme.app.storage.StorageManager
import com.llme.app.ui.components.SaveAndProgressOverlay
import com.llme.app.ui.screens.HomeScreen
import com.llme.app.ui.screens.MergeScreen
import androidx.compose.material.icons.rounded.Layers
import com.llme.app.ui.screens.SettingsScreen
import com.llme.app.ui.screens.WorkspaceScreen
import com.llme.app.ui.theme.LlmeTheme
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun LlmeApp(viewModel: LlmeViewModel) {
    val context = LocalContext.current
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    val processingState by ProcessingCoordinator.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    val quickFilePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.openMediaUri(uri, switchToWorkspace = true)
    }
    val launchFilePicker = {
        quickFilePicker.launch(arrayOf("*/*", "video/*", "audio/*", "application/octet-stream"))
    }
    val externalTrackPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.handlePickedExternalUri(uri)
    }
    val launchExternalTrackPicker = {
        externalTrackPicker.launch(
            arrayOf("*/*", "audio/*", "video/*", "text/*", "application/x-subrip", "application/octet-stream")
        )
    }

    val wrongFolderMsg = stringResource(R.string.wrong_media_folder_toast)
    val firstLaunchFolderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null && !viewModel.setMediaRootFolderUri(uri)) {
            Toast.makeText(context, wrongFolderMsg, Toast.LENGTH_LONG).show()
        }
    }

    DisposableEffect(context) {
        val owner = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<LifecycleOwner>()
            .firstOrNull()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshActiveSaveSheetIfOpen()
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val baseConfig = LocalConfiguration.current
    val activeLangTag = if (prefs.isLoaded) prefs.languageTag.ifBlank { "en" } else null
    val localizedConfig = remember(baseConfig, activeLangTag) {
        if (activeLangTag == null) {
            baseConfig
        } else {
            Configuration(baseConfig).apply {
                setLocale(Locale.forLanguageTag(activeLangTag))
            }
        }
    }
    val localizedContext = remember(context, localizedConfig, activeLangTag) {
        if (activeLangTag == null) {
            context
        } else {
            val res = context.createConfigurationContext(localizedConfig).resources
            LocalizedContextWrapper(context, res)
        }
    }

    CompositionLocalProvider(
        LocalContext provides localizedContext,
        LocalConfiguration provides localizedConfig
    ) {
    LlmeTheme(darkTheme = prefs.darkTheme) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            val isTablet = maxWidth >= 600.dp
            val showInlineHeaderNav = maxWidth >= 760.dp
            val isHindi = prefs.languageTag.startsWith("hi")
            val toggleLang = { viewModel.setLanguage(if (isHindi) "en" else "hi") }
            val toggleTheme = { viewModel.setDarkTheme(!prefs.darkTheme) }

            if (isTablet) {
                val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
                BackHandler(enabled = drawerState.isOpen || ui.currentTab != AppTab.HOME) {
                    when {
                        drawerState.isOpen -> scope.launch { drawerState.close() }
                        ui.currentTab != AppTab.HOME -> viewModel.selectTab(AppTab.HOME)
                    }
                }
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    scrimColor = Color.Black.copy(alpha = if (prefs.darkTheme) 0.72f else 0.30f),
                    drawerContent = {
                        ModalDrawerSheet(
                            modifier = Modifier.width(280.dp),
                            drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            drawerContentColor = MaterialTheme.colorScheme.onBackground,
                            drawerShape = RoundedCornerShape(0.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .statusBarsPadding()
                                    .navigationBarsPadding()
                                    .padding(horizontal = 12.dp, vertical = 12.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 4.dp, end = 2.dp, bottom = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        LlmeBrandMark(sizeDp = 26)
                                        Text(
                                            text = stringResource(R.string.app_name),
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 15.5.sp,
                                            letterSpacing = (-0.3).sp
                                        )
                                    }
                                    IconButton(
                                        onClick = { scope.launch { drawerState.close() } },
                                        modifier = Modifier.size(36.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.Close,
                                            contentDescription = stringResource(R.string.cancel_btn),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }

                                DrawerNavRow(
                                    icon = Icons.Rounded.Home,
                                    label = stringResource(R.string.nav_home),
                                    selected = ui.currentTab == AppTab.HOME,
                                    onClick = {
                                        viewModel.selectTab(AppTab.HOME)
                                        scope.launch { drawerState.close() }
                                    }
                                )
                                DrawerNavRow(
                                    icon = Icons.Rounded.Tune,
                                    label = stringResource(R.string.nav_workspace),
                                    selected = ui.currentTab == AppTab.WORKSPACE,
                                    onClick = {
                                        viewModel.selectTab(AppTab.WORKSPACE)
                                        scope.launch { drawerState.close() }
                                    }
                                )
                                DrawerNavRow(
                                    icon = Icons.Rounded.Layers,
                                    label = stringResource(R.string.nav_merge),
                                    selected = ui.currentTab == AppTab.MERGE,
                                    onClick = {
                                        viewModel.selectTab(AppTab.MERGE)
                                        scope.launch { drawerState.close() }
                                    }
                                )
                                DrawerNavRow(
                                    icon = Icons.Rounded.Settings,
                                    label = stringResource(R.string.nav_settings),
                                    selected = ui.currentTab == AppTab.SETTINGS,
                                    onClick = {
                                        viewModel.selectTab(AppTab.SETTINGS)
                                        scope.launch { drawerState.close() }
                                    }
                                )

                                if (prefs.recentFiles.isNotEmpty()) {
                                    Spacer(Modifier.height(14.dp))
                                    Text(
                                        text = stringResource(R.string.recent_files_title),
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                    LazyColumn(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        items(prefs.recentFiles, key = { it.uriString }) { entry ->
                                            val isActive = ui.activeSession?.uri?.toString() == entry.uriString &&
                                                ui.currentTab == AppTab.WORKSPACE
                                            Surface(
                                                onClick = {
                                                    viewModel.openRecentEntry(entry)
                                                    scope.launch { drawerState.close() }
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (isActive) {
                                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                                } else {
                                                    Color.Transparent
                                                },
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(38.dp)
                                                        .padding(horizontal = 12.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween
                                                ) {
                                                    Text(
                                                        text = entry.displayName,
                                                        fontSize = 13.sp,
                                                        fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f)
                                                    )
                                                    Spacer(Modifier.width(8.dp))
                                                    Surface(
                                                        shape = CircleShape,
                                                        color = Color.Transparent,
                                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                                                    ) {
                                                        Text(
                                                            text = entry.containerLabel.uppercase(),
                                                            fontSize = 10.sp,
                                                            fontFamily = FontFamily.Monospace,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    Spacer(Modifier.weight(1f))
                                }

                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Text(
                                    text = "LLME · v${BuildConfig.VERSION_NAME} · Offline",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 10.dp, top = 12.dp)
                                )
                            }
                        }
                    }
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .statusBarsPadding()
                                .navigationBarsPadding()
                        ) {
                            MinimalTopHeader(
                                isTablet = true,
                                showInlineNav = showInlineHeaderNav,
                                darkTheme = prefs.darkTheme,
                                isHindi = isHindi,
                                currentTab = ui.currentTab,
                                hasSession = ui.activeSession != null,
                                onOpenDrawer = { scope.launch { drawerState.open() } },
                                onSelectTab = viewModel::selectTab,
                                onToggleLanguage = toggleLang,
                                onToggleTheme = toggleTheme,
                                onOpenFile = launchFilePicker
                            )
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                ScreenHost(
                                    isTablet = true,
                                    darkTheme = prefs.darkTheme,
                                    prefs = prefs,
                                    ui = ui,
                                    viewModel = viewModel,
                                    onAddExternalTrack = launchExternalTrackPicker
                                )
                            }
                        }
                    }
                }
            } else {
                // Phone layout: Clean top bar + Bottom Navigation Bar (no side drawer)
                BackHandler(enabled = ui.currentTab != AppTab.HOME) {
                    viewModel.selectTab(AppTab.HOME)
                }
                Surface(
                    color = MaterialTheme.colorScheme.background,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                    ) {
                        MinimalTopHeader(
                            isTablet = false,
                            showInlineNav = false,
                            darkTheme = prefs.darkTheme,
                            isHindi = isHindi,
                            currentTab = ui.currentTab,
                            hasSession = ui.activeSession != null,
                            onOpenDrawer = {},
                            onSelectTab = viewModel::selectTab,
                            onToggleLanguage = toggleLang,
                            onToggleTheme = toggleTheme,
                            onOpenFile = launchFilePicker
                        )
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            ScreenHost(
                                isTablet = false,
                                darkTheme = prefs.darkTheme,
                                prefs = prefs,
                                ui = ui,
                                viewModel = viewModel,
                                onAddExternalTrack = launchExternalTrackPicker
                            )
                        }
                        MinimalBottomNav(
                            currentTab = ui.currentTab,
                            onSelectTab = viewModel::selectTab
                        )
                    }
                }
            }

            ui.pendingExternalImport?.let { pending ->
                ExternalTrackImportDialog(
                    pending = pending,
                    darkTheme = prefs.darkTheme,
                    onToggleStream = viewModel::togglePendingImportStream,
                    onConfirmImport = viewModel::confirmPendingExternalImport,
                    onDismiss = viewModel::dismissPendingExternalImport
                )
            }

            ui.editingExternalTrack?.let { extItem ->
                val session = ui.activeSession
                val videoFps = session?.info?.tracks
                    ?.firstOrNull { it.kind == FfiTrackKind.VIDEO && it.streamIndex in session.selectedTrackIndices }
                    ?.fps
                    ?: session?.info?.tracks?.firstOrNull { it.kind == FfiTrackKind.VIDEO }?.fps
                    ?: 0.0
                ExternalTrackSyncDialog(
                    item = extItem,
                    videoDurationUs = session?.info?.durationUs ?: 0L,
                    videoFps = videoFps,
                    darkTheme = prefs.darkTheme,
                    onApply = { title, lang, def, forced, delayMs, fpsFrom, clamp ->
                        viewModel.applyEditExternalTrack(
                            uid = extItem.uid,
                            title = title,
                            language = lang,
                            isDefault = def,
                            isForced = forced,
                            delayMs = delayMs,
                            fpsFrom = fpsFrom,
                            clampToVideo = clamp
                        )
                    },
                    onDismiss = viewModel::dismissEditExternalTrack
                )
            }

            ui.editingPrimaryTrack?.let { primTrack ->
                val session = ui.activeSession
                val effContainer = remember(session) {
                    viewModel.evaluateRemuxCompatibility()?.effectiveContainer
                        ?: session?.targetContainer
                        ?: session?.info?.fileName?.substringAfterLast('.', "")
                            ?.lowercase()
                            ?.ifBlank { "mkv" }
                        ?: "mkv"
                }
                PrimaryTrackMetadataDialog(
                    track = primTrack,
                    currentEdit = session?.primaryTrackEdits?.get(primTrack.streamIndex),
                    effectiveContainer = effContainer,
                    onApply = { title, lang, def, forced ->
                        viewModel.applyEditPrimaryTrack(
                            streamIndex = primTrack.streamIndex,
                            title = title,
                            language = lang,
                            isDefault = def,
                            isForced = forced
                        )
                    },
                    onReset = { viewModel.resetPrimaryTrackEdit(primTrack.streamIndex) },
                    onDismiss = viewModel::dismissEditPrimaryTrack
                )
            }

            ui.saveSheet?.let { sheet ->
                SaveAndProgressOverlay(
                    isTablet = isTablet,
                    sheetState = sheet,
                    processingState = processingState,
                    onUpdateFileName = viewModel::updateSaveFileName,
                    onToggleRenameExisting = viewModel::updateRenameExistingCheckbox,
                    onSelectLocationMode = viewModel::updateSaveLocationMode,
                    onUpdateManualSubFolder = viewModel::updateManualSubFolder,
                    onSelectManualSubFolder = viewModel::selectExistingManualSubfolder,
                    onPickExternalTree = viewModel::setExternalFolderUri,
                    onGrantMediaRootTree = viewModel::setMediaRootFolderUri,
                    onConfirmSave = viewModel::confirmAndStartSave,
                    onInspectOutput = { outUri ->
                        viewModel.dismissSaveSheet()
                        viewModel.openMediaUri(outUri, switchToWorkspace = true)
                    },
                    onDismiss = viewModel::dismissSaveSheet
                )
            }

            val hasValidMediaAccess = remember(prefs.mediaRootTreeUri) {
                StorageManager.getValidMediaRootUri(context, prefs.mediaRootTreeUri) != null
            }
            if (prefs.isLoaded && !prefs.folderAccessPromptDismissed && !hasValidMediaAccess) {
                AlertDialog(
                    onDismissRequest = { viewModel.dismissFolderAccessPrompt() },
                    containerColor = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(24.dp),
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null
                        )
                    },
                    title = {
                        Text(
                            text = stringResource(R.string.first_launch_folder_title),
                            fontWeight = FontWeight.Medium
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.first_launch_folder_body),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.background,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Text(
                                    text = "Download/#/LLME/Media",
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                val hint = StorageManager.ensureMediaRootExistsAndBuildHintUri(context)
                                firstLaunchFolderPicker.launch(hint)
                            },
                            shape = CircleShape
                        ) {
                            Text(stringResource(R.string.grant_media_folder_btn))
                        }
                    },
                    dismissButton = {
                        OutlinedButton(
                            onClick = { viewModel.dismissFolderAccessPrompt() },
                            shape = CircleShape,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Text(stringResource(R.string.not_now_btn))
                        }
                    }
                )
            }
        }
    }
    }
}

@Composable
private fun MinimalTopHeader(
    isTablet: Boolean,
    showInlineNav: Boolean,
    darkTheme: Boolean,
    isHindi: Boolean,
    currentTab: AppTab,
    hasSession: Boolean,
    onOpenDrawer: () -> Unit,
    onSelectTab: (AppTab) -> Unit,
    onToggleLanguage: () -> Unit,
    onToggleTheme: () -> Unit,
    onOpenFile: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (isTablet) 62.dp else 56.dp)
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = if (isTablet) 20.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isTablet) 10.dp else 8.dp)
        ) {
            if (isTablet) {
                Surface(
                    onClick = onOpenDrawer,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.size(36.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .width(13.dp)
                                .height(1.5.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onBackground)
                        )
                        Box(
                            modifier = Modifier
                                .width(13.dp)
                                .height(1.5.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onBackground)
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onSelectTab(AppTab.HOME) }
                    .padding(horizontal = 4.dp, vertical = 4.dp)
            ) {
                LlmeBrandMark(sizeDp = 26)
                Text(
                    text = stringResource(R.string.app_name),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.3).sp,
                    maxLines = 1
                )
            }

            if (showInlineNav) {
                Spacer(Modifier.width(6.dp))
                HeaderNavPill(
                    label = stringResource(R.string.nav_home),
                    selected = currentTab == AppTab.HOME,
                    onClick = { onSelectTab(AppTab.HOME) }
                )
                HeaderNavPill(
                    label = stringResource(R.string.nav_workspace),
                    selected = currentTab == AppTab.WORKSPACE,
                    muted = !hasSession && currentTab != AppTab.WORKSPACE,
                    onClick = { onSelectTab(AppTab.WORKSPACE) }
                )
                HeaderNavPill(
                    label = stringResource(R.string.nav_merge),
                    selected = currentTab == AppTab.MERGE,
                    onClick = { onSelectTab(AppTab.MERGE) }
                )
                HeaderNavPill(
                    label = stringResource(R.string.nav_settings),
                    selected = currentTab == AppTab.SETTINGS,
                    onClick = { onSelectTab(AppTab.SETTINGS) }
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (isTablet) 8.dp else 6.dp)
        ) {
            // EN | हिं soft pill
            Surface(
                onClick = onToggleLanguage,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .height(if (isTablet) 36.dp else 32.dp)
                    .widthIn(min = if (isTablet) 72.dp else 64.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(horizontal = if (isTablet) 12.dp else 10.dp)
                ) {
                    Text(
                        text = if (isHindi) "हिं | EN" else "EN | हिं",
                        fontSize = if (isTablet) 13.sp else 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }

            // Bordered circular theme toggle (matching top-left "=" style)
            Surface(
                onClick = onToggleTheme,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.size(if (isTablet) 36.dp else 34.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (darkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                        contentDescription = stringResource(R.string.appearance_title),
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }

            // Primary Open File CTA (full pill on Tablet, circular "+" on Phone)
            if (isTablet) {
                Surface(
                    onClick = onOpenFile,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.height(36.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    ) {
                        Text(
                            text = "${stringResource(R.string.open_file_short)} ↗",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            } else {
                Surface(
                    onClick = onOpenFile,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.open_file_short),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderNavPill(
    label: String,
    selected: Boolean,
    muted: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Color.Transparent,
        modifier = Modifier.height(34.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 13.dp)
        ) {
            Text(
                text = label,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                color = when {
                    selected -> MaterialTheme.colorScheme.onBackground
                    muted -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1
            )
        }
    }
}

@Composable
private fun DrawerNavRow(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = label,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onBackground
            )
        }
    }
}

@Composable
private fun MinimalBottomNav(
    currentTab: AppTab,
    onSelectTab: (AppTab) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            BottomNavButton(
                icon = Icons.Rounded.Home,
                label = stringResource(R.string.nav_home),
                selected = currentTab == AppTab.HOME,
                onClick = { onSelectTab(AppTab.HOME) }
            )
            BottomNavButton(
                icon = Icons.Rounded.Tune,
                label = stringResource(R.string.nav_workspace),
                selected = currentTab == AppTab.WORKSPACE,
                onClick = { onSelectTab(AppTab.WORKSPACE) }
            )
            BottomNavButton(
                icon = Icons.Rounded.Layers,
                label = stringResource(R.string.nav_merge),
                selected = currentTab == AppTab.MERGE,
                onClick = { onSelectTab(AppTab.MERGE) }
            )
            BottomNavButton(
                icon = Icons.Rounded.Settings,
                label = stringResource(R.string.nav_settings),
                selected = currentTab == AppTab.SETTINGS,
                onClick = { onSelectTab(AppTab.SETTINGS) }
            )
        }
    }
}

@Composable
private fun BottomNavButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .widthIn(min = 84.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Box(
            modifier = Modifier
                .width(50.dp)
                .height(28.dp)
                .clip(CircleShape)
                .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(19.dp)
            )
        }
        Text(
            text = label,
            fontSize = 11.5.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
    }
}

@Composable
fun LlmeBrandMark(sizeDp: Int = 26) {
    Image(
        painter = painterResource(id = R.drawable.ic_llme_logo),
        contentDescription = "LLME",
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(RoundedCornerShape((sizeDp * 0.27f).dp))
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outline,
                shape = RoundedCornerShape((sizeDp * 0.27f).dp)
            )
    )
}

@Composable
private fun ScreenHost(
    isTablet: Boolean,
    darkTheme: Boolean,
    prefs: LlmePreferences,
    ui: UiState,
    viewModel: LlmeViewModel,
    onAddExternalTrack: () -> Unit
) {
    when (ui.currentTab) {
        AppTab.HOME -> HomeScreen(
            isTablet = isTablet,
            isOpeningFile = ui.isOpeningFile,
            bannerMessage = ui.bannerMessage,
            missingRecentUri = ui.missingRecentUri,
            recentFiles = prefs.recentFiles,
            onPickUri = { uri -> viewModel.openMediaUri(uri, switchToWorkspace = true) },
            onClickRecent = viewModel::openRecentEntry,
            onRemoveMissingRecent = viewModel::removeRecentEntry,
            onDismissBanner = viewModel::clearBanner,
            onOpenMerge = { viewModel.selectTab(AppTab.MERGE) }
        )
        AppTab.WORKSPACE -> {
            val cachedPreviewPlan = remember(ui.activeSession) { viewModel.previewRemuxOutputPlan() }
            val cachedRemuxCompat = remember(ui.activeSession) { viewModel.evaluateRemuxCompatibility() }
            WorkspaceScreen(
                isTablet = isTablet,
                darkTheme = darkTheme,
                session = ui.activeSession,
                subTab = ui.workspaceSubTab,
                hideFolderPath = prefs.hideFolderPathOnExport,
                isOpeningFile = ui.isOpeningFile,
                bannerMessage = ui.bannerMessage,
                onDismissBanner = viewModel::clearBanner,
                remuxPreviewPlan = cachedPreviewPlan,
                remuxCompat = cachedRemuxCompat,
                onSelectSubTab = viewModel::selectWorkspaceSubTab,
            onSelectTargetContainer = viewModel::selectTargetContainer,
            onExcludeIncompatibleTracks = viewModel::excludeIncompatibleTracks,
            onRestoreAllTracks = viewModel::restoreAllTracks,
            onAddExternalTrack = onAddExternalTrack,
            onEditExternalTrack = viewModel::openEditExternalTrack,
            onRemoveExternalTrack = viewModel::removeExternalTrack,
            onToggleHideFolderPath = viewModel::setHideFolderPath,
            onToggleTrack = viewModel::toggleTrackSelection,
            onExtractTrack = viewModel::openExtractSaveDialog,
            onEditPrimaryTrack = viewModel::openEditPrimaryTrack,
            onResetAllPrimaryEdits = viewModel::resetAllPrimaryTrackEdits,
            onTrimStartSec = viewModel::updateTrimStartSec,
            onTrimEndSec = viewModel::updateTrimEndSec,
            onTrimCommitStartKf = viewModel::commitTrimStartKfNow,
            onTrimCommitEndKf = viewModel::commitTrimEndKfNow,
            onTrimStartSnap = viewModel::setTrimStartSnap,
            onTrimEndSnap = viewModel::setTrimEndSnap,
            onTrimChapter = viewModel::applyTrimChapter,
            onTrimReset = viewModel::resetTrimRange,
            onSaveRemux = viewModel::openRemuxSaveDialog,
            onGoHome = { viewModel.selectTab(AppTab.HOME) }
            )
        }
        AppTab.MERGE -> {
            val cachedMergeCompat = remember(ui.mergeState.clips, ui.mergeState.targetContainer) {
                viewModel.evaluateMergeCompatibility()
            }
            MergeScreen(
                isTablet = isTablet,
                darkTheme = darkTheme,
                mergeState = ui.mergeState,
                compat = cachedMergeCompat,
                bannerMessage = ui.bannerMessage,
                onDismissBanner = viewModel::clearBanner,
                onAddClips = viewModel::addMergeClipUris,
                onMoveClip = viewModel::moveMergeClip,
                onRemoveClip = viewModel::removeMergeClip,
                onRemoveIncompatible = viewModel::removeIncompatibleMergeClips,
                onClearAll = viewModel::clearMergeClips,
                onSelectContainer = viewModel::setMergeTargetContainer,
                onToggleAutoChapters = viewModel::toggleMergeAutoChapters,
                onOpenSave = viewModel::openMergeSaveDialog
            )
        }
        AppTab.SETTINGS -> {
            val ctx = LocalContext.current
            val hasMediaAccess = remember(prefs.mediaRootTreeUri) {
                StorageManager.getValidMediaRootUri(ctx, prefs.mediaRootTreeUri) != null
            }
            SettingsScreen(
                preferences = prefs,
                engineVersion = ui.engineVersion,
                hasMediaFolderAccess = hasMediaAccess,
                onToggleDarkTheme = viewModel::setDarkTheme,
                onSelectLanguage = viewModel::setLanguage,
                onGrantMediaRootTree = viewModel::setMediaRootFolderUri,
                onRevokeMediaRootAccess = viewModel::revokeMediaRootFolderAccess
            )
        }
    }
}

private class LocalizedContextWrapper(
    base: Context,
    private val localizedResources: Resources
) : ContextWrapper(base) {
    override fun getResources(): Resources = localizedResources
    override fun getAssets(): AssetManager = localizedResources.assets
}
