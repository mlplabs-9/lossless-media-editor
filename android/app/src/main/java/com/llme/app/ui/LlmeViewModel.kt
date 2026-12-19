package com.llme.app.ui
import com.llme.bridge.FfiMergeCompatibility
import com.llme.app.service.MergeClipJobInput
import com.llme.app.service.PrimaryTrackMetaJobOverride
import android.provider.OpenableColumns
import android.content.Intent
import kotlin.math.abs
import com.llme.bridge.FfiKeyframePair
import com.llme.bridge.FfiChapterInfo
import com.llme.app.ui.components.formatShortDurUs
import com.llme.app.ui.components.formatHms
import com.llme.app.ui.components.usToRoundedSec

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
import com.llme.app.R
import com.llme.app.service.ExternalSourceJobInput
import com.llme.app.service.ExternalTrackJobSpec
import com.llme.app.service.ProcessingCoordinator
import com.llme.app.service.ProcessingJobConfig
import com.llme.app.service.ProcessingState
import java.util.UUID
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
    MERGE,
    SETTINGS
}

data class ExternalTrackItem(
    val uid: String,
    val sourceUri: Uri,
    val sourceFileName: String,
    val sourceFileSize: Long = 0L,
    val sourceTrackCount: Int = 1,
    val sourceDurationUs: Long,
    val trackInfo: FfiTrackInfo,
    val title: String,
    val language: String,
    val isDefault: Boolean,
    val isForced: Boolean,
    val delayMs: Long = 0L,
    val fpsFrom: String = "match",
    val clampToVideo: Boolean = false
) {
    val isTextSubtitle: Boolean
        get() = trackInfo.kind == FfiTrackKind.SUBTITLE && !trackInfo.isBitmapSubtitle

    fun toFfiTrackInfo(): FfiTrackInfo = trackInfo.copy(
        title = title,
        language = language,
        isDefault = isDefault,
        isForced = isForced
    )

    fun computeTsScale(videoFps: Double): Double {
        if (!isTextSubtitle || fpsFrom == "match" || videoFps <= 0.0) return 1.0
        val srcFps = fpsFrom.toDoubleOrNull() ?: return 1.0
        if (srcFps <= 0.0) return 1.0
        return srcFps / videoFps
    }

    fun hasSyncAdjustment(): Boolean =
        delayMs != 0L || fpsFrom != "match" || clampToVideo
}

data class PendingExternalImport(
    val uri: Uri,
    val fileName: String,
    val info: FfiMediaInfo,
    val selectedStreamIndices: Set<Int>
)

enum class TrimStartSnap { PREV, NEXT }
enum class TrimEndSnap { EXACT, PREV, NEXT }

data class TrimSummary(
    val durationUs: Long,
    val durationSec: Long,
    val hasVideo: Boolean,
    val effStartUs: Long,
    val effEndUs: Long?,
    val displayEndUs: Long,
    val clipUs: Long,
    val isTrimmed: Boolean,
    val isValid: Boolean
)

data class TrimSessionState(
    val startSec: Long = 0L,
    val endSec: Long = 0L,
    val startSnap: TrimStartSnap = TrimStartSnap.PREV,
    val endSnap: TrimEndSnap = TrimEndSnap.EXACT,
    val startKf: FfiKeyframePair? = null,
    val endKf: FfiKeyframePair? = null,
    val isLoadingStartKf: Boolean = false,
    val isLoadingEndKf: Boolean = false
) {
    companion object {
        fun forDurationUs(durationUs: Long): TrimSessionState {
            val durSec = (durationUs / 1_000_000L).coerceAtLeast(1L)
            return TrimSessionState(startSec = 0L, endSec = durSec)
        }
    }

    fun computeSummary(durationUs: Long, hasVideo: Boolean): TrimSummary {
        val safeDurUs = durationUs.coerceAtLeast(1_000_000L)
        val durSec = (safeDurUs / 1_000_000L).coerceAtLeast(1L)
        val clampedStartSec = startSec.coerceIn(0L, durSec)
        val clampedEndSec = endSec.coerceIn(0L, durSec)

        val effStartUs = when {
            clampedStartSec <= 0L -> 0L
            clampedStartSec >= durSec -> safeDurUs
            !hasVideo -> clampedStartSec * 1_000_000L
            startKf != null && startKf.hasVideo -> {
                if (startKf.isExact) {
                    val targetUs = clampedStartSec * 1_000_000L
                    if (abs(targetUs - startKf.prevKeyframeUs) <= abs(startKf.nextKeyframeUs - targetUs)) {
                        startKf.prevKeyframeUs
                    } else {
                        startKf.nextKeyframeUs
                    }
                } else {
                    when (startSnap) {
                        TrimStartSnap.PREV -> startKf.prevKeyframeUs
                        TrimStartSnap.NEXT -> startKf.nextKeyframeUs
                    }
                }
            }
            else -> clampedStartSec * 1_000_000L
        }.coerceIn(0L, safeDurUs)

        val effEndUs: Long? = when {
            clampedEndSec >= durSec -> null
            clampedEndSec <= 0L -> 0L
            !hasVideo || endSnap == TrimEndSnap.EXACT -> clampedEndSec * 1_000_000L
            endKf != null && endKf.hasVideo && !endKf.isExact -> {
                when (endSnap) {
                    TrimEndSnap.PREV -> endKf.prevKeyframeUs
                    TrimEndSnap.NEXT -> endKf.nextKeyframeUs
                    TrimEndSnap.EXACT -> clampedEndSec * 1_000_000L
                }
            }
            else -> clampedEndSec * 1_000_000L
        }?.coerceIn(0L, safeDurUs)

        val displayEndUs = effEndUs ?: safeDurUs
        val clipUs = (displayEndUs - effStartUs).coerceAtLeast(0L)
        val minClipUs = if (safeDurUs >= 1_000_000L) 500_000L else 1L
        val isValid = clampedStartSec < durSec &&
            clampedEndSec > 0L &&
            displayEndUs > effStartUs &&
            clipUs >= minClipUs
        val isTrimmed = effStartUs > 0L || effEndUs != null
        return TrimSummary(
            durationUs = safeDurUs,
            durationSec = durSec,
            hasVideo = hasVideo,
            effStartUs = effStartUs,
            effEndUs = effEndUs,
            displayEndUs = displayEndUs,
            clipUs = clipUs,
            isTrimmed = isTrimmed,
            isValid = isValid
        )
    }
}

data class MergeClipItem(
    val uid: String,
    val uri: Uri,
    val info: FfiMediaInfo
)

data class MergeSessionState(
    val clips: List<MergeClipItem> = emptyList(),
    val autoChapters: Boolean = true,
    val targetContainer: String? = null,
    val isAddingClips: Boolean = false
)

data class PrimaryTrackMetadataEdit(
    val title: String,
    val language: String,
    val isDefault: Boolean,
    val isForced: Boolean
)

data class ActiveMediaSession(
    val uri: Uri,
    val info: FfiMediaInfo,
    val selectedTrackIndices: Set<Int>,
    val primaryTrackEdits: Map<Int, PrimaryTrackMetadataEdit> = emptyMap(),
    val externalTracks: List<ExternalTrackItem> = emptyList(),
    val targetContainer: String? = null,
    val trim: TrimSessionState = TrimSessionState.forDurationUs(info.durationUs)
)

data class SaveSheetState(
    val isSingleExtract: Boolean,
    val isContainerRemux: Boolean = false,
    val sourceExtension: String = "",
    val externalAddedCount: Int = 0,
    val externalSyncedCount: Int = 0,
    val trimStartUs: Long = 0L,
    val trimEndUs: Long = 0L,
    val trimLabel: String? = null,
    val isMergeJob: Boolean = false,
    val mergeClipCount: Int = 0,
    val mergeDurationUs: Long = 0L,
    val mergeAutoChapters: Boolean = false,
    val primaryMetaEditedCount: Int = 0,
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
    val pendingExternalImport: PendingExternalImport? = null,
    val editingExternalTrack: ExternalTrackItem? = null,
    val editingPrimaryTrack: FfiTrackInfo? = null,
    val mergeState: MergeSessionState = MergeSessionState(),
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
    private var startKfJob: Job? = null
    private var endKfJob: Job? = null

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
                        pendingExternalImport = null,
                        editingExternalTrack = null,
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

    fun handlePickedExternalUri(uri: Uri) {
        if (_uiState.value.activeSession == null) return
        StorageManager.tryTakePersistableReadPermission(appContext, uri)
        _uiState.update { it.copy(isOpeningFile = true, bannerMessage = null) }

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val displayName = StorageManager.queryDisplayName(appContext, uri)
                    val pfd = appContext.contentResolver.openFileDescriptor(uri, "r")
                        ?: error("Cannot open selected external file")
                    val info = pfd.use { fdObj ->
                        LlmeNative.inspectFd(fdObj.fd, displayName)
                    }
                    displayName to info
                }
            }

            result.onSuccess { (displayName, extInfo) ->
                val importable = extInfo.tracks.filter {
                    it.kind == FfiTrackKind.AUDIO || it.kind == FfiTrackKind.SUBTITLE
                }
                if (importable.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            isOpeningFile = false,
                            bannerMessage = appContext.getString(R.string.no_importable_tracks_toast)
                        )
                    }
                    return@onSuccess
                }

                val hasVideo = extInfo.tracks.any { it.kind == FfiTrackKind.VIDEO }
                if (!hasVideo && importable.size == 1) {
                    val item = buildExternalTrackItem(uri, displayName, extInfo, importable.first())
                    _uiState.update { state ->
                        val cur = state.activeSession ?: return@update state.copy(isOpeningFile = false)
                        state.copy(
                            isOpeningFile = false,
                            activeSession = cur.copy(externalTracks = cur.externalTracks + item)
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isOpeningFile = false,
                            pendingExternalImport = PendingExternalImport(
                                uri = uri,
                                fileName = displayName,
                                info = extInfo,
                                selectedStreamIndices = setOf(importable.first().streamIndex)
                            )
                        )
                    }
                }
            }.onFailure { err ->
                DiagnosticLogger.logError(appContext, "ExternalMux", "Failed to probe external $uri", err)
                _uiState.update {
                    it.copy(
                        isOpeningFile = false,
                        bannerMessage = err.message ?: "Unable to read external media file"
                    )
                }
            }
        }
    }

    fun togglePendingImportStream(streamIndex: Int) {
        _uiState.update { state ->
            val pending = state.pendingExternalImport ?: return@update state
            val next = pending.selectedStreamIndices.toMutableSet()
            if (!next.add(streamIndex)) next.remove(streamIndex)
            state.copy(pendingExternalImport = pending.copy(selectedStreamIndices = next))
        }
    }

    fun dismissPendingExternalImport() {
        _uiState.update { it.copy(pendingExternalImport = null) }
    }

    fun confirmPendingExternalImport() {
        _uiState.update { state ->
            val pending = state.pendingExternalImport ?: return@update state
            val session = state.activeSession ?: return@update state.copy(pendingExternalImport = null)
            val chosen = pending.info.tracks
                .filter {
                    (it.kind == FfiTrackKind.AUDIO || it.kind == FfiTrackKind.SUBTITLE) &&
                        it.streamIndex in pending.selectedStreamIndices
                }
                .map { buildExternalTrackItem(pending.uri, pending.fileName, pending.info, it) }

            state.copy(
                pendingExternalImport = null,
                activeSession = session.copy(externalTracks = session.externalTracks + chosen)
            )
        }
    }

    fun openEditExternalTrack(uid: String) {
        val item = _uiState.value.activeSession?.externalTracks?.find { it.uid == uid } ?: return
        _uiState.update { it.copy(editingExternalTrack = item) }
    }

    fun dismissEditExternalTrack() {
        _uiState.update { it.copy(editingExternalTrack = null) }
    }

    fun applyEditExternalTrack(
        uid: String,
        title: String,
        language: String,
        isDefault: Boolean,
        isForced: Boolean,
        delayMs: Long,
        fpsFrom: String,
        clampToVideo: Boolean
    ) {
        _uiState.update { state ->
            val session = state.activeSession ?: return@update state.copy(editingExternalTrack = null)
            val updatedList = session.externalTracks.map { item ->
                if (item.uid == uid) {
                    item.copy(
                        title = title,
                        language = language,
                        isDefault = isDefault,
                        isForced = isForced,
                        delayMs = delayMs,
                        fpsFrom = fpsFrom,
                        clampToVideo = clampToVideo
                    )
                } else {
                    item
                }
            }
            state.copy(
                editingExternalTrack = null,
                activeSession = session.copy(externalTracks = updatedList)
            )
        }
    }

    fun removeExternalTrack(uid: String) {
        _uiState.update { state ->
            val session = state.activeSession ?: return@update state
            state.copy(
                activeSession = session.copy(
                    externalTracks = session.externalTracks.filterNot { it.uid == uid }
                )
            )
        }
    }

    private fun buildExternalTrackItem(
        uri: Uri,
        fileName: String,
        extInfo: FfiMediaInfo,
        track: FfiTrackInfo
    ): ExternalTrackItem {
        val guessedLang = if (track.language.isBlank() || track.language.equals("und", ignoreCase = true)) {
            runCatching { LlmeNative.guessLanguageFromFilename(fileName) }.getOrDefault("und")
        } else {
            track.language
        }
        val cleanTitle = track.title.ifBlank {
            fileName.substringBeforeLast('.').ifBlank { fileName }
        }
        return ExternalTrackItem(
            uid = UUID.randomUUID().toString(),
            sourceUri = uri,
            sourceFileName = fileName,
            sourceFileSize = extInfo.fileSize,
            sourceTrackCount = extInfo.tracks.count {
                it.kind == FfiTrackKind.VIDEO || it.kind == FfiTrackKind.AUDIO || it.kind == FfiTrackKind.SUBTITLE
            }.coerceAtLeast(1),
            sourceDurationUs = extInfo.durationUs,
            trackInfo = track,
            title = cleanTitle,
            language = guessedLang,
            isDefault = track.isDefault,
            isForced = track.isForced
        )
    }

    fun excludeIncompatibleTracks() {
        val compat = evaluateRemuxCompatibility() ?: return
        val dropPrimary = compat.incompatibleIndices.toSet()
        val dropExtPositions = compat.incompatibleExternalPositions.map { it.toInt() }.toSet()
        if (dropPrimary.isEmpty() && dropExtPositions.isEmpty()) return
        _uiState.update { state ->
            val cur = state.activeSession ?: return@update state
            val keptExt = cur.externalTracks.filterIndexed { idx, _ -> idx !in dropExtPositions }
            state.copy(
                activeSession = cur.copy(
                    selectedTrackIndices = cur.selectedTrackIndices - dropPrimary,
                    externalTracks = keptExt
                )
            )
        }
    }

    fun restoreAllTracks() {
        _uiState.update { state ->
            val cur = state.activeSession ?: return@update state
            val allSelectable = cur.info.tracks
                .filter {
                    it.kind == FfiTrackKind.VIDEO ||
                        it.kind == FfiTrackKind.AUDIO ||
                        it.kind == FfiTrackKind.SUBTITLE
                }
                .map { it.streamIndex }
                .toSet()
            state.copy(activeSession = cur.copy(selectedTrackIndices = allSelectable))
        }
    }

    fun updateTrimStartSec(seconds: Long) {
        val session = _uiState.value.activeSession ?: return
        val durSec = (session.info.durationUs / 1_000_000L).coerceAtLeast(1L)
        val clamped = seconds.coerceIn(0L, durSec)
        val hasVideo = session.info.tracks.any {
            it.kind == FfiTrackKind.VIDEO && it.streamIndex in session.selectedTrackIndices
        }
        val needsKf = hasVideo && clamped > 0L && clamped < durSec
        _uiState.update { state ->
            val cur = state.activeSession ?: return@update state
            state.copy(
                activeSession = cur.copy(
                    trim = cur.trim.copy(
                        startSec = clamped,
                        startKf = null,
                        isLoadingStartKf = needsKf
                    )
                )
            )
        }
        if (needsKf) {
            scheduleKeyframeLookup(isStart = true, targetSec = clamped, debounceMs = 180L)
        } else {
            startKfJob?.cancel()
        }
    }

    fun updateTrimEndSec(seconds: Long) {
        val session = _uiState.value.activeSession ?: return
        val durSec = (session.info.durationUs / 1_000_000L).coerceAtLeast(1L)
        val clamped = seconds.coerceIn(0L, durSec)
        val hasVideo = session.info.tracks.any {
            it.kind == FfiTrackKind.VIDEO && it.streamIndex in session.selectedTrackIndices
        }
        val needsKf = hasVideo && clamped > 0L && clamped < durSec
        _uiState.update { state ->
            val cur = state.activeSession ?: return@update state
            state.copy(
                activeSession = cur.copy(
                    trim = cur.trim.copy(
                        endSec = clamped,
                        endKf = null,
                        isLoadingEndKf = needsKf
                    )
                )
            )
        }
        if (needsKf) {
            scheduleKeyframeLookup(isStart = false, targetSec = clamped, debounceMs = 180L)
        } else {
            endKfJob?.cancel()
        }
    }

    fun commitTrimStartKfNow() {
        val session = _uiState.value.activeSession ?: return
        val durSec = (session.info.durationUs / 1_000_000L).coerceAtLeast(1L)
        val hasVideo = session.info.tracks.any {
            it.kind == FfiTrackKind.VIDEO && it.streamIndex in session.selectedTrackIndices
        }
        val sec = session.trim.startSec.coerceIn(0L, durSec)
        if (hasVideo && sec > 0L && sec < durSec && session.trim.startKf == null) {
            scheduleKeyframeLookup(isStart = true, targetSec = sec, debounceMs = 0L)
        }
    }

    fun commitTrimEndKfNow() {
        val session = _uiState.value.activeSession ?: return
        val durSec = (session.info.durationUs / 1_000_000L).coerceAtLeast(1L)
        val hasVideo = session.info.tracks.any {
            it.kind == FfiTrackKind.VIDEO && it.streamIndex in session.selectedTrackIndices
        }
        val sec = session.trim.endSec.coerceIn(0L, durSec)
        if (hasVideo && sec > 0L && sec < durSec && session.trim.endKf == null) {
            scheduleKeyframeLookup(isStart = false, targetSec = sec, debounceMs = 0L)
        }
    }

    fun setTrimStartSnap(snap: TrimStartSnap) {
        _uiState.update { state ->
            val cur = state.activeSession ?: return@update state
            state.copy(activeSession = cur.copy(trim = cur.trim.copy(startSnap = snap)))
        }
    }

    fun setTrimEndSnap(snap: TrimEndSnap) {
        _uiState.update { state ->
            val cur = state.activeSession ?: return@update state
            state.copy(activeSession = cur.copy(trim = cur.trim.copy(endSnap = snap)))
        }
    }

    fun applyTrimChapter(chapter: FfiChapterInfo) {
        val session = _uiState.value.activeSession ?: return
        val durSec = (session.info.durationUs / 1_000_000L).coerceAtLeast(1L)
        val sSec = (chapter.startUs / 1_000_000L).coerceIn(0L, durSec)
        val eSec = (chapter.endUs / 1_000_000L).coerceIn(sSec, durSec)
        _uiState.update { state ->
            val cur = state.activeSession ?: return@update state
            state.copy(
                activeSession = cur.copy(
                    trim = cur.trim.copy(
                        startSnap = TrimStartSnap.PREV,
                        endSnap = TrimEndSnap.EXACT
                    )
                )
            )
        }
        updateTrimStartSec(sSec)
        updateTrimEndSec(eSec)
    }

    fun resetTrimRange() {
        startKfJob?.cancel()
        endKfJob?.cancel()
        _uiState.update { state ->
            val cur = state.activeSession ?: return@update state
            state.copy(
                activeSession = cur.copy(
                    trim = TrimSessionState.forDurationUs(cur.info.durationUs)
                )
            )
        }
    }

    private fun scheduleKeyframeLookup(isStart: Boolean, targetSec: Long, debounceMs: Long = 180L) {
        val sessionSnapshot = _uiState.value.activeSession ?: return
        val videoIdx = sessionSnapshot.info.tracks
            .firstOrNull { it.kind == FfiTrackKind.VIDEO && it.streamIndex in sessionSnapshot.selectedTrackIndices }
            ?.streamIndex
            ?: sessionSnapshot.info.tracks.firstOrNull { it.kind == FfiTrackKind.VIDEO }?.streamIndex
            ?: -1

        val job = viewModelScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            val pair = withContext(Dispatchers.IO) {
                runCatching {
                    val pfd = appContext.contentResolver.openFileDescriptor(sessionSnapshot.uri, "r")
                        ?: return@runCatching null
                    pfd.use { fdObj ->
                        LlmeNative.findKeyframesFd(
                            fd = fdObj.fd,
                            fileName = sessionSnapshot.info.fileName,
                            videoStreamIndex = videoIdx,
                            targetUs = targetSec * 1_000_000L
                        )
                    }
                }.getOrNull()
            }
            _uiState.update { state ->
                val cur = state.activeSession ?: return@update state
                if (cur.uri != sessionSnapshot.uri) return@update state
                if (isStart) {
                    if (cur.trim.startSec != targetSec) return@update state
                    state.copy(
                        activeSession = cur.copy(
                            trim = cur.trim.copy(startKf = pair, isLoadingStartKf = false)
                        )
                    )
                } else {
                    if (cur.trim.endSec != targetSec) return@update state
                    state.copy(
                        activeSession = cur.copy(
                            trim = cur.trim.copy(endKf = pair, isLoadingEndKf = false)
                        )
                    )
                }
            }
        }
        if (isStart) {
            startKfJob?.cancel()
            startKfJob = job
        } else {
            endKfJob?.cancel()
            endKfJob = job
        }
    }

    private fun resolveUriDisplayName(uri: Uri): String {
        runCatching {
            appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "clip.mkv" } ?: "clip.mkv"
    }

    fun addMergeClipUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _uiState.update {
            it.copy(
                bannerMessage = null,
                mergeState = it.mergeState.copy(isAddingClips = true)
            )
        }
        viewModelScope.launch {
            val probed = mutableListOf<MergeClipItem>()
            var failedCount = 0
            withContext(Dispatchers.IO) {
                for (uri in uris) {
                    runCatching {
                        appContext.contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    }
                    val name = resolveUriDisplayName(uri)
                    val info = runCatching {
                        val pfd = appContext.contentResolver.openFileDescriptor(uri, "r")
                            ?: error("Unable to open clip")
                        pfd.use { fdObj ->
                            LlmeNative.inspectFd(fdObj.fd, name)
                        }
                    }.getOrNull()
                    if (info != null) {
                        probed.add(
                            MergeClipItem(
                                uid = UUID.randomUUID().toString(),
                                uri = uri,
                                info = info
                            )
                        )
                    } else {
                        failedCount++
                    }
                }
            }
            _uiState.update { state ->
                state.copy(
                    bannerMessage = if (failedCount > 0) {
                        appContext.getString(R.string.merge_probe_failed_fmt, failedCount)
                    } else state.bannerMessage,
                    mergeState = state.mergeState.copy(
                        clips = state.mergeState.clips + probed,
                        isAddingClips = false
                    )
                )
            }
        }
    }

    fun moveMergeClip(uid: String, delta: Int) {
        _uiState.update { state ->
            val list = state.mergeState.clips.toMutableList()
            val idx = list.indexOfFirst { it.uid == uid }
            val target = idx + delta
            if (idx !in list.indices || target !in list.indices) return@update state
            val item = list.removeAt(idx)
            list.add(target, item)
            state.copy(mergeState = state.mergeState.copy(clips = list))
        }
    }

    fun removeMergeClip(uid: String) {
        _uiState.update { state ->
            val kept = state.mergeState.clips.filterNot { it.uid == uid }
            state.copy(
                mergeState = state.mergeState.copy(
                    clips = kept,
                    targetContainer = if (kept.isEmpty()) null else state.mergeState.targetContainer
                )
            )
        }
    }

    fun removeIncompatibleMergeClips() {
        val compat = evaluateMergeCompatibility() ?: return
        val keepIndices = compat.clipChecks
            .filter { it.isCompatible }
            .map { it.clipIndex }
            .toSet()
        _uiState.update { state ->
            val kept = state.mergeState.clips.filterIndexed { idx, _ -> idx in keepIndices }
            state.copy(mergeState = state.mergeState.copy(clips = kept))
        }
    }

    fun clearMergeClips() {
        _uiState.update { state ->
            state.copy(
                mergeState = state.mergeState.copy(
                    clips = emptyList(),
                    targetContainer = null
                )
            )
        }
    }

    fun setMergeTargetContainer(container: String?) {
        _uiState.update { state ->
            state.copy(mergeState = state.mergeState.copy(targetContainer = container))
        }
    }

    fun toggleMergeAutoChapters() {
        _uiState.update { state ->
            state.copy(
                mergeState = state.mergeState.copy(autoChapters = !state.mergeState.autoChapters)
            )
        }
    }

    fun evaluateMergeCompatibility(): FfiMergeCompatibility? {
        val ms = _uiState.value.mergeState
        if (ms.clips.isEmpty()) return null
        return runCatching {
            LlmeNative.evaluateMergeCompatibility(
                ms.clips.map { it.info },
                ms.targetContainer
            )
        }.getOrNull()
    }

    fun openMergeSaveDialog() {
        val ms = _uiState.value.mergeState
        if (ms.clips.size < 2) return
        val compat = evaluateMergeCompatibility() ?: return
        if (!compat.isReady) return

        val plan = LlmeNative.planMergeOutput(ms.clips.first().info, ms.targetContainer)
        val estBytes = compat.totalSizeBytes.coerceAtLeast(32L * 1024L)
        openSaveSheetInternal(
            isSingleExtract = false,
            keepIndices = emptyList(),
            plan = plan,
            estimatedBytes = estBytes,
            isMergeJob = true,
            mergeClipCount = ms.clips.size,
            mergeDurationUs = compat.totalDurationUs,
            mergeAutoChapters = ms.autoChapters
        )
    }

    fun evaluateRemuxCompatibility(): FfiRemuxCompatibility? {
        val session = _uiState.value.activeSession ?: return null
        val ordered = session.info.tracks
            .filter { session.selectedTrackIndices.contains(it.streamIndex) }
            .map { it.streamIndex }
        val extFfi = session.externalTracks.map { it.toFfiTrackInfo() }
        return runCatching {
            LlmeNative.evaluateMuxCompatibility(session.info, ordered, extFfi, session.targetContainer)
        }.getOrNull()
    }

    fun previewRemuxOutputPlan(): FfiOutputPlan? {
        val session = _uiState.value.activeSession ?: return null
        val ordered = session.info.tracks
            .filter { session.selectedTrackIndices.contains(it.streamIndex) }
            .map { it.streamIndex }
        val extFfi = session.externalTracks.map { it.toFfiTrackInfo() }
        if (ordered.isEmpty() && extFfi.isEmpty()) return null
        return runCatching {
            LlmeNative.planMuxOutputWithTarget(session.info, ordered, extFfi, session.targetContainer)
        }.getOrNull()
    }

    fun openEditPrimaryTrack(track: FfiTrackInfo) {
        _uiState.update { it.copy(editingPrimaryTrack = track) }
    }

    fun dismissEditPrimaryTrack() {
        _uiState.update { it.copy(editingPrimaryTrack = null) }
    }

    fun applyEditPrimaryTrack(
        streamIndex: Int,
        title: String,
        language: String,
        isDefault: Boolean,
        isForced: Boolean
    ) {
        _uiState.update { state ->
            val session = state.activeSession ?: return@update state
            val orig = session.info.tracks.firstOrNull { it.streamIndex == streamIndex }
                ?: return@update state.copy(editingPrimaryTrack = null)
            val cleanTitle = title.trim()
            val cleanLang = language.trim().lowercase().ifBlank { "und" }
            val origTitle = orig.title.trim()
            val origLang = orig.language.trim().lowercase().ifBlank { "und" }
            val nextEdits = session.primaryTrackEdits.toMutableMap()
            if (cleanTitle == origTitle &&
                cleanLang == origLang &&
                isDefault == orig.isDefault &&
                isForced == orig.isForced
            ) {
                nextEdits.remove(streamIndex)
            } else {
                nextEdits[streamIndex] = PrimaryTrackMetadataEdit(
                    title = cleanTitle,
                    language = cleanLang,
                    isDefault = isDefault,
                    isForced = isForced
                )
            }
            state.copy(
                activeSession = session.copy(primaryTrackEdits = nextEdits),
                editingPrimaryTrack = null
            )
        }
    }

    fun resetPrimaryTrackEdit(streamIndex: Int) {
        _uiState.update { state ->
            val session = state.activeSession ?: return@update state
            val nextEdits = session.primaryTrackEdits.toMutableMap()
            nextEdits.remove(streamIndex)
            state.copy(activeSession = session.copy(primaryTrackEdits = nextEdits))
        }
    }

    fun resetAllPrimaryTrackEdits() {
        _uiState.update { state ->
            val session = state.activeSession ?: return@update state
            state.copy(activeSession = session.copy(primaryTrackEdits = emptyMap()))
        }
    }

    fun openRemuxSaveDialog() {
        val session = _uiState.value.activeSession ?: return
        val ordered = session.info.tracks
            .filter { session.selectedTrackIndices.contains(it.streamIndex) }
            .map { it.streamIndex }
        val extFfi = session.externalTracks.map { it.toFfiTrackInfo() }
        if (ordered.isEmpty() && extFfi.isEmpty()) return

        val compat = runCatching {
            LlmeNative.evaluateMuxCompatibility(session.info, ordered, extFfi, session.targetContainer)
        }.getOrNull()
        if (compat != null && compat.status != FfiContainerCompatStatus.COMPATIBLE) return

        val hasVideoSelected = session.info.tracks.any {
            it.kind == FfiTrackKind.VIDEO && it.streamIndex in session.selectedTrackIndices
        }
        val trimSummary = session.trim.computeSummary(session.info.durationUs, hasVideoSelected)
        if (trimSummary.isTrimmed && (!trimSummary.isValid || session.externalTracks.isNotEmpty())) return

        val rawPlan = LlmeNative.planMuxOutputWithTarget(session.info, ordered, extFfi, session.targetContainer)
        val plan = if (trimSummary.isTrimmed && !rawPlan.baseName.endsWith("_trim", ignoreCase = true)) {
            rawPlan.copy(baseName = "${rawPlan.baseName}_trim")
        } else {
            rawPlan
        }
        val srcExt = session.info.fileName.substringAfterLast('.', "")
            .lowercase()
            .ifBlank { session.info.formatName.substringBefore(',').lowercase() }
        val isRemux = srcExt.isNotBlank() && !plan.extension.equals(srcExt, ignoreCase = true)
        val rawEstBytes = estimateOutputBytes(session.info, ordered) +
            estimateExternalBytes(session.externalTracks, session.info.durationUs)
        val estBytes = if (trimSummary.isTrimmed && trimSummary.durationUs > 0L) {
            val ratio = (trimSummary.clipUs.toDouble() / trimSummary.durationUs.toDouble()).coerceIn(0.02, 1.0)
            (rawEstBytes * ratio).toLong().coerceAtLeast(32L * 1024L)
        } else {
            rawEstBytes
        }
        val extAdded = session.externalTracks.size
        val extSynced = session.externalTracks.count { it.hasSyncAdjustment() }
        val trimLabel = if (trimSummary.isTrimmed) {
            val sHms = formatHms(usToRoundedSec(trimSummary.effStartUs, trimSummary.durationSec))
            val eHms = formatHms(usToRoundedSec(trimSummary.displayEndUs, trimSummary.durationSec))
            "$sHms → $eHms (${formatShortDurUs(trimSummary.clipUs)})"
        } else {
            null
        }
        openSaveSheetInternal(
            isSingleExtract = false,
            keepIndices = ordered,
            plan = plan,
            estimatedBytes = estBytes,
            isContainerRemux = isRemux,
            sourceExtension = srcExt,
            externalAddedCount = extAdded,
            externalSyncedCount = extSynced,
            trimStartUs = if (trimSummary.isTrimmed) trimSummary.effStartUs else 0L,
            trimEndUs = if (trimSummary.isTrimmed) (trimSummary.effEndUs ?: 0L) else 0L,
            trimLabel = trimLabel,
            primaryMetaEditedCount = ordered.count { it in session.primaryTrackEdits }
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
        sourceExtension: String = "",
        externalAddedCount: Int = 0,
        externalSyncedCount: Int = 0,
        trimStartUs: Long = 0L,
        trimEndUs: Long = 0L,
        trimLabel: String? = null,
        isMergeJob: Boolean = false,
        mergeClipCount: Int = 0,
        mergeDurationUs: Long = 0L,
        mergeAutoChapters: Boolean = false,
        primaryMetaEditedCount: Int = 0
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
                        externalAddedCount = externalAddedCount,
                        externalSyncedCount = externalSyncedCount,
                        trimStartUs = trimStartUs,
                        trimEndUs = trimEndUs,
                        trimLabel = trimLabel,
                        isMergeJob = isMergeJob,
                        mergeClipCount = mergeClipCount,
                        mergeDurationUs = mergeDurationUs,
                        mergeAutoChapters = mergeAutoChapters,
                        primaryMetaEditedCount = primaryMetaEditedCount,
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

        if (sheet.isMergeJob) {
            val ms = _uiState.value.mergeState
            if (ms.clips.size < 2) return
            val mergeJobInputs = ms.clips.map { clip ->
                MergeClipJobInput(
                    uri = clip.uri,
                    fileName = clip.info.fileName,
                    chapterTitle = clip.info.fileName.substringBeforeLast('.').ifBlank { clip.info.fileName }
                )
            }
            val totalSourceSize = ms.clips.sumOf { it.info.fileSize.coerceAtLeast(0L) }
            val config = ProcessingJobConfig(
                inputUri = ms.clips.first().uri,
                inputFileName = ms.clips.first().info.fileName,
                sourceFileSizeBytes = totalSourceSize,
                estimatedOutputBytes = sheet.estimatedBytes,
                keepIndices = emptyList(),
                externalInputs = emptyList(),
                mergeInputs = mergeJobInputs,
                mergeCreateChapters = ms.autoChapters,
                muxerFormat = sheet.muxerFormat,
                extension = sheet.extension,
                baseName = cleanBase,
                targetFilename = finalDup.targetFilename,
                existingToRenameFrom = if (finalDup.renameExistingTo != null) plainExistingName else null,
                existingToRenameTo = finalDup.renameExistingTo,
                destination = sheet.destination
            )
            ProcessingCoordinator.startJob(appContext, config)
            return
        }

        val session = _uiState.value.activeSession ?: return

        val videoFps = session.info.tracks
            .firstOrNull { it.kind == FfiTrackKind.VIDEO && it.streamIndex in session.selectedTrackIndices }
            ?.fps
            ?: session.info.tracks.firstOrNull { it.kind == FfiTrackKind.VIDEO }?.fps
            ?: 0.0

        val externalJobInputs = if (sheet.isSingleExtract || session.externalTracks.isEmpty()) {
            emptyList()
        } else {
            session.externalTracks
                .groupBy { it.sourceUri }
                .map { (uri, items) ->
                    ExternalSourceJobInput(
                        uri = uri,
                        fileName = items.first().sourceFileName,
                        tracks = items.map { ext ->
                            ExternalTrackJobSpec(
                                streamIndex = ext.trackInfo.streamIndex,
                                delayMs = ext.delayMs,
                                tsScale = ext.computeTsScale(videoFps),
                                clampDurationUs = if (ext.clampToVideo && session.info.durationUs > 0L) {
                                    session.info.durationUs
                                } else {
                                    0L
                                },
                                title = ext.title.ifBlank { null },
                                language = ext.language.ifBlank { null },
                                setDefault = ext.isDefault,
                                setForced = ext.isForced
                            )
                        }
                    )
                }
        }

        val primaryMetaJobOverrides = if (sheet.isSingleExtract || session.primaryTrackEdits.isEmpty()) {
            emptyList()
        } else {
            sheet.keepIndices.mapNotNull { idx ->
                val ed = session.primaryTrackEdits[idx] ?: return@mapNotNull null
                PrimaryTrackMetaJobOverride(
                    streamIndex = idx,
                    title = ed.title,
                    language = ed.language,
                    setDefault = ed.isDefault,
                    setForced = ed.isForced
                )
            }
        }

        val config = ProcessingJobConfig(
            inputUri = session.uri,
            inputFileName = session.info.fileName,
            sourceFileSizeBytes = session.info.fileSize,
            estimatedOutputBytes = sheet.estimatedBytes,
            keepIndices = sheet.keepIndices,
            externalInputs = externalJobInputs,
            primaryMetaOverrides = primaryMetaJobOverrides,
            trimStartUs = if (sheet.isSingleExtract) 0L else sheet.trimStartUs,
            trimEndUs = if (sheet.isSingleExtract) 0L else sheet.trimEndUs,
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
        val selectableCount = info.tracks.count {
            it.kind == FfiTrackKind.VIDEO || it.kind == FfiTrackKind.AUDIO || it.kind == FfiTrackKind.SUBTITLE
        }
        if (selectableCount > 0 && keepIndices.size >= selectableCount) return info.fileSize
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

    private fun estimateExternalBytes(tracks: List<ExternalTrackItem>, fallbackDurUs: Long): Long {
        var total = 0L
        for (ext in tracks) {
            val durUs = if (ext.sourceDurationUs > 0L) ext.sourceDurationUs else fallbackDurUs
            val durSec = (durUs.coerceAtLeast(1_000_000L)) / 1_000_000.0
            total += when {
                ext.sourceTrackCount == 1 && ext.sourceFileSize > 0L -> ext.sourceFileSize
                ext.trackInfo.bitrate > 0L -> ((ext.trackInfo.bitrate / 8.0) * durSec).toLong()
                ext.trackInfo.kind == FfiTrackKind.AUDIO -> (320_000.0 / 8.0 * durSec).toLong()
                else -> 128L * 1024L
            }
        }
        return total
    }
}
