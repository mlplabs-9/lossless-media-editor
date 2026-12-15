package com.llme.app.ui

import android.app.Application
import android.net.Uri
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.llme.app.LlmeNative
import com.llme.app.data.DiagnosticLogger
import com.llme.app.data.LlmePreferences
import com.llme.app.data.PreferencesStore
import com.llme.app.data.RecentFileEntry
import com.llme.app.service.ProcessingCoordinator
import com.llme.app.service.ProcessingState
import com.llme.app.service.ProcessingJobConfig
import com.llme.app.storage.SaveDestination
import com.llme.app.storage.SaveLocationMode
import com.llme.app.storage.StorageManager
import com.llme.bridge.FfiDuplicatePlan
import com.llme.bridge.FfiMediaInfo
import com.llme.bridge.FfiOutputFolder
import com.llme.bridge.FfiContainerCompatStatus
import com.llme.bridge.FfiOutputPlan
import com.llme.bridge.FfiRemuxCompatibility
import com.llme.bridge.FfiTrackInfo
import com.llme.bridge.FfiTrackKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AppTab {
    HOME,
    WORKSPACE,
    SETTINGS
}

data class ActiveMediaSession(
    val uri: Uri,
    val info: FfiMediaInfo,
    val selectedTrackIndices: Set<Int>,
    val targetContainer: String? = null
)

data class SaveSheetState(
    val isSingleExtract: Boolean,
    val isContainerRemux: Boolean = false,
    val sourceExtension: String = "",
    val keepIndices: List<Int>,
    val basePlan: FfiOutputPlan,
    val editableBaseName: String,
    val extension: String,
    val muxerFormat: String,
    val locationMode: SaveLocationMode,
    val manualSubFolder: String,
    val existingManualSubfolders: List<String> = emptyList(),
    val externalTreeUri: Uri?,
    val externalDisplayLabel: String,
    val existingNamesInDest: List<String>,
    val duplicatePlan: FfiDuplicatePlan,
    val renameExistingChecked: Boolean,
    val canRenameExisting: Boolean = true,
    val hasPlainInDest: Boolean = false,
    val renamePreviewSuffix: String? = null,
    val mediaRootTreeUri: Uri? = null,
    val isCheckingDestination: Boolean = false,
    val estimatedBytes: Long,
    val availableBytes: Long
) {
    val destination: SaveDestination
        get() = SaveDestination(
            mode = locationMode,
            autoFolder = basePlan.autoFolder,
            manualSubFolder = manualSubFolder,
            externalTreeUri = externalTreeUri,
            externalDisplayLabel = externalDisplayLabel,
            mediaRootTreeUri = mediaRootTreeUri
        )

    val hasEnoughSpace: Boolean
        get() = availableBytes <= 0L || availableBytes > estimatedBytes + (4L * 1024L * 1024L)

    val canSave: Boolean
        get() = !isCheckingDestination &&
            editableBaseName.isNotBlank() &&
            hasEnoughSpace &&
            (locationMode != SaveLocationMode.EXTERNAL_SAF || externalTreeUri != null)
}

data class UiState(
    val currentTab: AppTab = AppTab.HOME,
    val workspaceSubTab: Int = 0, // 0 = MediaInfo, 1 = Track Manager
    val engineVersion: String = "",
    val engineError: String? = null,
    val isOpeningFile: Boolean = false,
    val bannerMessage: String? = null,
    val missingRecentUri: String? = null,
    val activeSession: ActiveMediaSession? = null,
    val saveSheet: SaveSheetState? = null
)

class LlmeViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val prefsStore = PreferencesStore(appContext)

    val preferences: StateFlow<LlmePreferences> = prefsStore.preferencesFlow.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000L),
        LlmePreferences()
    )

    private var refreshDestJob: Job? = null

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    init {
        val verResult = runCatching { LlmeNative.engineVersion() }
        verResult.onSuccess { ver ->
            _uiState.update { it.copy(engineVersion = ver) }
            DiagnosticLogger.log(appContext, "Init", "Engine loaded: $ver")
        }.onFailure { err ->
            _uiState.update { it.copy(engineError = err.message ?: "Native engine load error") }
            DiagnosticLogger.logError(appContext, "Init", "Engine failed to load", err)
        }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(currentTab = tab) }
    }

    fun selectWorkspaceSubTab(index: Int) {
        _uiState.update { it.copy(workspaceSubTab = index) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(bannerMessage = null, missingRecentUri = null) }
    }

    fun openMediaUri(uri: Uri, switchToWorkspace: Boolean = true) {
        StorageManager.tryTakePersistableReadPermission(appContext, uri)
        _uiState.update { it.copy(isOpeningFile = true, bannerMessage = null, missingRecentUri = null) }

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val displayName = StorageManager.queryDisplayName(appContext, uri)
                    val pfd = appContext.contentResolver.openFileDescriptor(uri, "r")
                        ?: error("Cannot open selected file")
                    pfd.use { fdObj ->
                        LlmeNative.inspectFd(fdObj.fd, displayName)
                    }
                }
            }

            result.onSuccess { info ->
                val defaultSelected = info.tracks
                    .filter { it.kind == FfiTrackKind.VIDEO || it.kind == FfiTrackKind.AUDIO || it.kind == FfiTrackKind.SUBTITLE }
                    .map { it.streamIndex }
                    .toSet()

                _uiState.update {
                    it.copy(
                        isOpeningFile = false,
                        activeSession = ActiveMediaSession(
                            uri = uri,
                            info = info,
                            selectedTrackIndices = defaultSelected
                        ),
                        currentTab = if (switchToWorkspace) AppTab.WORKSPACE else it.currentTab
                    )
                }

                prefsStore.addRecentFile(
                    RecentFileEntry(
                        uriString = uri.toString(),
                        displayName = info.fileName,
                        fileSizeBytes = info.fileSize,
                        containerLabel = info.formatName.substringBefore(',').uppercase(),
                        lastOpenedEpochMs = System.currentTimeMillis()
                    )
                )
                DiagnosticLogger.log(appContext, "Probe", "Opened ${info.fileName} (${info.tracks.size} tracks)")
            }.onFailure { err ->
                DiagnosticLogger.logError(appContext, "Probe", "Failed to open $uri", err)
                _uiState.update {
                    it.copy(
                        isOpeningFile = false,
                        bannerMessage = err.message ?: "Unable to read media file"
                    )
                }
            }
        }
    }

    fun openRecentEntry(entry: RecentFileEntry) {
        val uri = Uri.parse(entry.uriString)
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { StorageManager.isUriAccessible(appContext, uri) }
            if (ok) {
                openMediaUri(uri, switchToWorkspace = true)
            } else {
                _uiState.update {
                    it.copy(
                        bannerMessage = "File not found or permission expired: ${entry.displayName}",
                        missingRecentUri = entry.uriString
                    )
                }
            }
        }
    }

    fun removeRecentEntry(uriString: String) {
        viewModelScope.launch {
            prefsStore.removeRecentFile(uriString)
            _uiState.update { it.copy(bannerMessage = null, missingRecentUri = null) }
        }
    }

    fun toggleTrackSelection(streamIndex: Int) {
        _uiState.update { state ->
            val session = state.activeSession ?: return@update state
            val next = session.selectedTrackIndices.toMutableSet()
            if (!next.add(streamIndex)) next.remove(streamIndex)
            state.copy(activeSession = session.copy(selectedTrackIndices = next))
        }
    }

    fun selectTargetContainer(containerId: String?) {
        val normalized = containerId
            ?.trim()
            ?.trimStart('.')
            ?.lowercase()
            ?.takeIf { it.isNotEmpty() && it != "auto" }
        _uiState.update { state ->
            val session = state.activeSession ?: return@update state
            state.copy(activeSession = session.copy(targetContainer = normalized))
        }
    }

    fun excludeIncompatibleTracks() {
        val session = _uiState.value.activeSession ?: return
        val compat = evaluateRemuxCompatibility() ?: return
        if (compat.incompatibleIndices.isEmpty()) return
        val toDrop = compat.incompatibleIndices.toSet()
        _uiState.update { state ->
            val cur = state.activeSession ?: return@update state
            state.copy(
                activeSession = cur.copy(
                    selectedTrackIndices = cur.selectedTrackIndices - toDrop
                )
            )
        }
    }

    fun restoreAllTracks() {
        _uiState.update { state ->
            val cur = state.activeSession ?: return@update state
            val allSelectable = cur.info.tracks
                .filter {
                    it.kind == com.llme.bridge.FfiTrackKind.VIDEO ||
                        it.kind == com.llme.bridge.FfiTrackKind.AUDIO ||
                        it.kind == com.llme.bridge.FfiTrackKind.SUBTITLE
                }
                .map { it.streamIndex }
                .toSet()
            state.copy(activeSession = cur.copy(selectedTrackIndices = allSelectable))
        }
    }

    fun evaluateRemuxCompatibility(): FfiRemuxCompatibility? {
        val session = _uiState.value.activeSession ?: return null
        val ordered = session.info.tracks
            .filter { session.selectedTrackIndices.contains(it.streamIndex) }
            .map { it.streamIndex }
        return runCatching {
            LlmeNative.evaluateRemuxCompatibility(session.info, ordered, session.targetContainer)
        }.getOrNull()
    }

    fun previewRemuxOutputPlan(): FfiOutputPlan? {
        val session = _uiState.value.activeSession ?: return null
        val ordered = session.info.tracks
            .filter { session.selectedTrackIndices.contains(it.streamIndex) }
            .map { it.streamIndex }
        if (ordered.isEmpty()) return null
        return runCatching {
            LlmeNative.planRemuxOutputWithTarget(session.info, ordered, session.targetContainer)
        }.getOrNull()
    }

    fun openRemuxSaveDialog() {
        val session = _uiState.value.activeSession ?: return
        val ordered = session.info.tracks
            .filter { session.selectedTrackIndices.contains(it.streamIndex) }
            .map { it.streamIndex }
        if (ordered.isEmpty()) return

        val compat = runCatching {
            LlmeNative.evaluateRemuxCompatibility(session.info, ordered, session.targetContainer)
        }.getOrNull()
        if (compat != null && compat.status != FfiContainerCompatStatus.COMPATIBLE) return

        val plan = LlmeNative.planRemuxOutputWithTarget(session.info, ordered, session.targetContainer)
        val srcExt = session.info.fileName.substringAfterLast('.', "")
            .lowercase()
            .ifBlank { session.info.formatName.substringBefore(',').lowercase() }
        val isRemux = srcExt.isNotBlank() && !plan.extension.equals(srcExt, ignoreCase = true)
        val estBytes = estimateOutputBytes(session.info, ordered)
        openSaveSheetInternal(
            isSingleExtract = false,
            keepIndices = ordered,
            plan = plan,
            estimatedBytes = estBytes,
            isContainerRemux = isRemux,
            sourceExtension = srcExt
        )
    }

    fun openExtractSaveDialog(track: FfiTrackInfo) {
        val session = _uiState.value.activeSession ?: return
        val plan = LlmeNative.planExtractOutput(session.info, track)
        val estBytes = estimateOutputBytes(session.info, listOf(track.streamIndex))
        openSaveSheetInternal(
            isSingleExtract = true,
            keepIndices = listOf(track.streamIndex),
            plan = plan,
            estimatedBytes = estBytes
        )
    }

    private fun openSaveSheetInternal(
        isSingleExtract: Boolean,
        keepIndices: List<Int>,
        plan: FfiOutputPlan,
        estimatedBytes: Long,
        isContainerRemux: Boolean = false,
        sourceExtension: String = ""
    ) {
        viewModelScope.launch {
            val mediaRoot = activeMediaRootUri()
            val dest = SaveDestination(
                mode = SaveLocationMode.AUTO,
                autoFolder = plan.autoFolder,
                mediaRootTreeUri = mediaRoot
            )
            val (verified, avail, manualSubs) = withContext(Dispatchers.IO) {
                Triple(
                    StorageManager.resolveVerifiedDuplicatePlan(
                        context = appContext,
                        destination = dest,
                        baseName = plan.baseName,
                        extension = plan.extension,
                        renameExistingTo1 = true
                    ),
                    StorageManager.getAvailableBytes(dest),
                    StorageManager.listManualSubfolders(appContext, mediaRoot)
                )
            }
            val renSuffix = computeRenameSuffix(verified.existingNames, plan.baseName, plan.extension)
            _uiState.update {
                it.copy(
                    saveSheet = SaveSheetState(
                        isSingleExtract = isSingleExtract,
                        isContainerRemux = isContainerRemux,
                        sourceExtension = sourceExtension,
                        keepIndices = keepIndices,
                        basePlan = plan,
                        editableBaseName = plan.baseName,
                        extension = plan.extension,
                        muxerFormat = plan.muxerFormat,
                        locationMode = SaveLocationMode.AUTO,
                        manualSubFolder = "",
                        existingManualSubfolders = manualSubs,
                        externalTreeUri = null,
                        externalDisplayLabel = "",
                        existingNamesInDest = verified.existingNames,
                        duplicatePlan = verified.duplicatePlan,
                        renameExistingChecked = true,
                        canRenameExisting = verified.canRenameExisting,
                        hasPlainInDest = verified.hasPlainFile,
                        renamePreviewSuffix = renSuffix,
                        mediaRootTreeUri = mediaRoot,
                        isCheckingDestination = false,
                        estimatedBytes = estimatedBytes,
                        availableBytes = avail
                    )
                )
            }
        }
    }

    fun dismissSaveSheet() {
        ProcessingCoordinator.resetToIdle()
        _uiState.update { it.copy(saveSheet = null) }
    }

    fun updateSaveFileName(newBaseName: String) {
        _uiState.update { state ->
            val current = state.saveSheet ?: return@update state
            val dup = LlmeNative.resolveDuplicateName(
                existingNames = current.existingNamesInDest,
                baseName = newBaseName,
                extension = current.extension,
                renameExistingTo1 = current.renameExistingChecked,
                canRenameExisting = current.canRenameExisting
            )
            state.copy(
                saveSheet = current.copy(
                    editableBaseName = newBaseName,
                    duplicatePlan = dup,
                    isCheckingDestination = true
                )
            )
        }
        scheduleDestinationRefresh(debounceMs = 220L)
    }

    fun updateRenameExistingCheckbox(checked: Boolean) {
        _uiState.update { state ->
            val current = state.saveSheet ?: return@update state
            val dup = LlmeNative.resolveDuplicateName(
                existingNames = current.existingNamesInDest,
                baseName = current.editableBaseName,
                extension = current.extension,
                renameExistingTo1 = checked,
                canRenameExisting = current.canRenameExisting
            )
            state.copy(saveSheet = current.copy(renameExistingChecked = checked, duplicatePlan = dup))
        }
    }

    fun updateSaveLocationMode(mode: SaveLocationMode) {
        _uiState.update { state ->
            val current = state.saveSheet ?: return@update state
            state.copy(
                saveSheet = current.copy(
                    locationMode = mode,
                    isCheckingDestination = true
                )
            )
        }
        scheduleDestinationRefresh(debounceMs = 0L, refreshManualFolders = (mode == SaveLocationMode.MANUAL))
    }

    fun updateManualSubFolder(sub: String) {
        _uiState.update { state ->
            val current = state.saveSheet ?: return@update state
            state.copy(
                saveSheet = current.copy(
                    manualSubFolder = sub,
                    isCheckingDestination = true
                )
            )
        }
        scheduleDestinationRefresh(debounceMs = 220L)
    }

    fun selectExistingManualSubfolder(sub: String) {
        _uiState.update { state ->
            val current = state.saveSheet ?: return@update state
            state.copy(
                saveSheet = current.copy(
                    locationMode = SaveLocationMode.MANUAL,
                    manualSubFolder = sub,
                    isCheckingDestination = true
                )
            )
        }
        scheduleDestinationRefresh(debounceMs = 0L)
    }

    fun setExternalFolderUri(treeUri: Uri) {
        StorageManager.tryTakePersistableReadWritePermission(appContext, treeUri)
        val label = StorageManager.describeTreeUri(appContext, treeUri)
        _uiState.update { state ->
            val current = state.saveSheet ?: return@update state
            state.copy(
                saveSheet = current.copy(
                    locationMode = SaveLocationMode.EXTERNAL_SAF,
                    externalTreeUri = treeUri,
                    externalDisplayLabel = label,
                    isCheckingDestination = true
                )
            )
        }
        scheduleDestinationRefresh(debounceMs = 0L)
    }

    private fun activeMediaRootUri(): Uri? =
        StorageManager.getValidMediaRootUri(appContext, preferences.value.mediaRootTreeUri)

    private fun computeRenameSuffix(
        existingNames: List<String>,
        baseName: String,
        extension: String
    ): String? {
        val probe = LlmeNative.resolveDuplicateName(
            existingNames = existingNames,
            baseName = baseName,
            extension = extension,
            renameExistingTo1 = true,
            canRenameExisting = true
        )
        val target = probe.renameExistingTo ?: return null
        val match = Regex("""\((\d+)\)(?:\.[^.]+)?$""").find(target)
        return match?.groupValues?.getOrNull(1)?.let { "($it)" } ?: "(1)"
    }

    fun setMediaRootFolderUri(treeUri: Uri): Boolean {
        if (!StorageManager.isExpectedMediaRootTreeUri(treeUri)) {
            return false
        }
        StorageManager.tryTakePersistableReadWritePermission(appContext, treeUri)
        viewModelScope.launch {
            prefsStore.setMediaRootTreeUri(treeUri.toString())
            prefsStore.setFolderAccessPromptDismissed(true)
        }
        _uiState.update { state ->
            val current = state.saveSheet ?: return@update state
            state.copy(
                saveSheet = current.copy(
                    mediaRootTreeUri = treeUri,
                    isCheckingDestination = true
                )
            )
        }
        if (_uiState.value.saveSheet != null) {
            scheduleDestinationRefresh(debounceMs = 0L, refreshManualFolders = true)
        }
        return true
    }

    fun dismissFolderAccessPrompt() {
        viewModelScope.launch {
            prefsStore.setFolderAccessPromptDismissed(true)
        }
    }

    fun revokeMediaRootFolderAccess() {
        viewModelScope.launch {
            prefsStore.setMediaRootTreeUri(null)
        }
        _uiState.update { state ->
            val current = state.saveSheet ?: return@update state
            state.copy(
                saveSheet = current.copy(
                    mediaRootTreeUri = null,
                    isCheckingDestination = true
                )
            )
        }
        if (_uiState.value.saveSheet != null) {
            scheduleDestinationRefresh(debounceMs = 0L, refreshManualFolders = true)
        }
    }

    fun refreshActiveSaveSheetIfOpen() {
        if (_uiState.value.saveSheet == null) return
        if (ProcessingCoordinator.state.value !is ProcessingState.Idle) return
        val mediaRoot = activeMediaRootUri()
        _uiState.update { state ->
            val current = state.saveSheet ?: return@update state
            state.copy(
                saveSheet = current.copy(
                    mediaRootTreeUri = mediaRoot,
                    isCheckingDestination = true
                )
            )
        }
        scheduleDestinationRefresh(debounceMs = 0L, refreshManualFolders = true)
    }

    private fun scheduleDestinationRefresh(debounceMs: Long, refreshManualFolders: Boolean = false) {
        refreshDestJob?.cancel()
        refreshDestJob = viewModelScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            val snapshot = _uiState.value.saveSheet ?: return@launch
            val mediaRoot = snapshot.mediaRootTreeUri ?: activeMediaRootUri()
            val targetDest = snapshot.destination.copy(mediaRootTreeUri = mediaRoot)
            val targetBase = snapshot.editableBaseName
            val (verified, avail, manualSubs) = withContext(Dispatchers.IO) {
                Triple(
                    StorageManager.resolveVerifiedDuplicatePlan(
                        context = appContext,
                        destination = targetDest,
                        baseName = targetBase,
                        extension = snapshot.extension,
                        renameExistingTo1 = snapshot.renameExistingChecked
                    ),
                    StorageManager.getAvailableBytes(targetDest),
                    if (refreshManualFolders) StorageManager.listManualSubfolders(appContext, mediaRoot) else null
                )
            }
            _uiState.update { state ->
                val latest = state.saveSheet ?: return@update state
                val latestDest = latest.destination.copy(mediaRootTreeUri = mediaRoot)
                if (latestDest != targetDest || latest.editableBaseName != targetBase) {
                    return@update state
                }
                val dup = LlmeNative.resolveDuplicateName(
                    existingNames = verified.existingNames,
                    baseName = latest.editableBaseName,
                    extension = latest.extension,
                    renameExistingTo1 = latest.renameExistingChecked,
                    canRenameExisting = verified.canRenameExisting
                )
                val renSuffix = computeRenameSuffix(verified.existingNames, latest.editableBaseName, latest.extension)
                state.copy(
                    saveSheet = latest.copy(
                        existingManualSubfolders = manualSubs ?: latest.existingManualSubfolders,
                        existingNamesInDest = verified.existingNames,
                        duplicatePlan = dup,
                        canRenameExisting = verified.canRenameExisting,
                        hasPlainInDest = verified.hasPlainFile,
                        renamePreviewSuffix = renSuffix,
                        mediaRootTreeUri = mediaRoot,
                        isCheckingDestination = false,
                        availableBytes = avail
                    )
                )
            }
        }
    }

    fun confirmAndStartSave() {
        val session = _uiState.value.activeSession ?: return
        val sheet = _uiState.value.saveSheet ?: return
        if (!sheet.canSave) return

        val cleanBase = StorageManager.normalizeBaseName(sheet.editableBaseName, sheet.extension)
        val finalDup = LlmeNative.resolveDuplicateName(
            existingNames = sheet.existingNamesInDest,
            baseName = cleanBase,
            extension = sheet.extension,
            renameExistingTo1 = sheet.renameExistingChecked,
            canRenameExisting = sheet.canRenameExisting
        )
        val plainExistingName = StorageManager.formatNormalizedPlainName(cleanBase, sheet.extension)

        val config = ProcessingJobConfig(
            inputUri = session.uri,
            inputFileName = session.info.fileName,
            sourceFileSizeBytes = session.info.fileSize,
            estimatedOutputBytes = sheet.estimatedBytes,
            keepIndices = sheet.keepIndices,
            muxerFormat = sheet.muxerFormat,
            extension = sheet.extension,
            baseName = cleanBase,
            targetFilename = finalDup.targetFilename,
            existingToRenameFrom = if (finalDup.renameExistingTo != null) plainExistingName else null,
            existingToRenameTo = finalDup.renameExistingTo,
            destination = sheet.destination
        )
        ProcessingCoordinator.startJob(appContext, config)
    }

    fun setDarkTheme(enabled: Boolean) {
        viewModelScope.launch { prefsStore.setDarkTheme(enabled) }
    }

    fun setLanguage(tag: String) {
        if (preferences.value.languageTag == tag) return
        viewModelScope.launch {
            prefsStore.setLanguage(tag)
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))
        }
    }

    fun setHideFolderPath(enabled: Boolean) {
        viewModelScope.launch { prefsStore.setHideFolderPath(enabled) }
    }

    private fun estimateOutputBytes(info: FfiMediaInfo, keepIndices: List<Int>): Long {
        if (info.fileSize <= 0L) return 1024L * 1024L
        if (keepIndices.size >= info.tracks.size) return info.fileSize
        val durSec = (info.durationUs.coerceAtLeast(1_000_000L)) / 1_000_000.0
        var sumTrackBytes = 0L
        for (idx in keepIndices) {
            val tr = info.tracks.find { it.streamIndex == idx } ?: continue
            if (tr.bitrate > 0L) {
                sumTrackBytes += ((tr.bitrate / 8.0) * durSec).toLong()
            } else if (tr.kind == FfiTrackKind.VIDEO) {
                sumTrackBytes += (info.fileSize * 0.85).toLong()
            } else if (tr.kind == FfiTrackKind.AUDIO) {
                sumTrackBytes += (192_000.0 / 8.0 * durSec).toLong()
            } else {
                sumTrackBytes += 64L * 1024L
            }
        }
        return sumTrackBytes.coerceIn(32L * 1024L, info.fileSize)
    }
}
