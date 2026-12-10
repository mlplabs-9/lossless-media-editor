package com.llme.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import android.content.ContextWrapper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.llme.app.storage.StorageManager
import com.llme.app.R
import com.llme.app.service.ProcessingCoordinator
import com.llme.app.ui.components.SaveAndProgressOverlay
import com.llme.app.ui.screens.HomeScreen
import com.llme.app.ui.screens.SettingsScreen
import com.llme.app.ui.screens.WorkspaceScreen
import com.llme.app.ui.theme.LlmeTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LlmeApp(viewModel: LlmeViewModel) {
    val context = LocalContext.current
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    val processingState by ProcessingCoordinator.state.collectAsStateWithLifecycle()

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    val quickFilePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.openMediaUri(uri, switchToWorkspace = true)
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
        onDispose {
            owner?.lifecycle?.removeObserver(observer)
        }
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

    LlmeTheme(darkTheme = prefs.darkTheme) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isTablet = maxWidth >= 600.dp

            val headerTitle = when (ui.currentTab) {
                AppTab.HOME -> stringResource(R.string.app_name)
                AppTab.WORKSPACE -> ui.activeSession?.info?.fileName ?: stringResource(R.string.nav_workspace)
                AppTab.SETTINGS -> stringResource(R.string.nav_settings)
            }

            val topBar: @Composable () -> Unit = {
                Column {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_llme_logo),
                                    contentDescription = "LLME",
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                )
                                Text(
                                    text = headerTitle,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        },
                        actions = {
                            if (ui.currentTab == AppTab.WORKSPACE && ui.activeSession != null) {
                                val openPicker = {
                                    quickFilePicker.launch(
                                        arrayOf("*/*", "video/*", "audio/*", "application/octet-stream")
                                    )
                                }
                                if (isTablet) {
                                    FilledTonalButton(
                                        onClick = openPicker,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.padding(end = 12.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.FolderOpen,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(R.string.select_media_title))
                                    }
                                } else {
                                    IconButton(onClick = openPicker) {
                                        Icon(
                                            Icons.Rounded.FolderOpen,
                                            contentDescription = stringResource(R.string.select_media_title)
                                        )
                                    }
                                }
                            }
                        }
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }

            if (isTablet) {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        topBar()
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .navigationBarsPadding()
                        ) {
                            NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                                Spacer(Modifier.height(12.dp))
                                NavigationRailItem(
                                    selected = ui.currentTab == AppTab.HOME,
                                    onClick = { viewModel.selectTab(AppTab.HOME) },
                                    icon = { Icon(Icons.Rounded.Home, contentDescription = null) },
                                    label = { Text(stringResource(R.string.nav_home)) }
                                )
                                NavigationRailItem(
                                    selected = ui.currentTab == AppTab.WORKSPACE,
                                    onClick = { viewModel.selectTab(AppTab.WORKSPACE) },
                                    icon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
                                    label = { Text(stringResource(R.string.nav_workspace)) }
                                )
                                NavigationRailItem(
                                    selected = ui.currentTab == AppTab.SETTINGS,
                                    onClick = { viewModel.selectTab(AppTab.SETTINGS) },
                                    icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                                    label = { Text(stringResource(R.string.nav_settings)) }
                                )
                            }
                            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                                ScreenHost(
                                    isTablet = true,
                                    darkTheme = prefs.darkTheme,
                                    prefs = prefs,
                                    ui = ui,
                                    viewModel = viewModel
                                )
                            }
                        }
                    }
                }
            } else {
                Scaffold(
                    topBar = topBar,
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(
                                selected = ui.currentTab == AppTab.HOME,
                                onClick = { viewModel.selectTab(AppTab.HOME) },
                                icon = { Icon(Icons.Rounded.Home, contentDescription = null) },
                                label = { Text(stringResource(R.string.nav_home)) }
                            )
                            NavigationBarItem(
                                selected = ui.currentTab == AppTab.WORKSPACE,
                                onClick = { viewModel.selectTab(AppTab.WORKSPACE) },
                                icon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
                                label = { Text(stringResource(R.string.nav_workspace)) }
                            )
                            NavigationBarItem(
                                selected = ui.currentTab == AppTab.SETTINGS,
                                onClick = { viewModel.selectTab(AppTab.SETTINGS) },
                                icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                                label = { Text(stringResource(R.string.nav_settings)) }
                            )
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.background
                ) { innerPadding ->
                    Box(modifier = Modifier.padding(innerPadding).fillMaxSize()) {
                        ScreenHost(
                            isTablet = false,
                            darkTheme = prefs.darkTheme,
                            prefs = prefs,
                            ui = ui,
                            viewModel = viewModel
                        )
                    }
                }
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
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null
                        )
                    },
                    title = {
                        Text(text = stringResource(R.string.first_launch_folder_title))
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.first_launch_folder_body),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = "Download/#/LLME/Media",
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                val hint = StorageManager.ensureMediaRootExistsAndBuildHintUri(context)
                                firstLaunchFolderPicker.launch(hint)
                            },
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(stringResource(R.string.grant_media_folder_btn))
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { viewModel.dismissFolderAccessPrompt() }) {
                            Text(stringResource(R.string.not_now_btn))
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun ScreenHost(
    isTablet: Boolean,
    darkTheme: Boolean,
    prefs: com.llme.app.data.LlmePreferences,
    ui: UiState,
    viewModel: LlmeViewModel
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
            onDismissBanner = viewModel::clearBanner
        )
        AppTab.WORKSPACE -> WorkspaceScreen(
            isTablet = isTablet,
            darkTheme = darkTheme,
            session = ui.activeSession,
            subTab = ui.workspaceSubTab,
            hideFolderPath = prefs.hideFolderPathOnExport,
            remuxPreviewPlan = viewModel.previewRemuxOutputPlan(),
            onSelectSubTab = viewModel::selectWorkspaceSubTab,
            onToggleHideFolderPath = viewModel::setHideFolderPath,
            onToggleTrack = viewModel::toggleTrackSelection,
            onExtractTrack = viewModel::openExtractSaveDialog,
            onSaveRemux = viewModel::openRemuxSaveDialog,
            onGoHome = { viewModel.selectTab(AppTab.HOME) }
        )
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
