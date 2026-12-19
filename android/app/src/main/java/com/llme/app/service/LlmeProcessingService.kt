package com.llme.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.llme.app.LlmeNative
import com.llme.app.MainActivity
import com.llme.app.R
import com.llme.app.data.DiagnosticLogger
import com.llme.app.storage.PreparedOutput
import com.llme.app.storage.SaveDestination
import com.llme.app.storage.StorageManager
import com.llme.bridge.FfiProgressUpdate
import com.llme.bridge.FfiExternalInput
import com.llme.bridge.FfiExternalTrackSpec
import com.llme.bridge.FfiMuxRequest
import com.llme.bridge.FfiRemuxRequest
import com.llme.bridge.FfiTrackMetaOverride
import com.llme.bridge.FfiMergeRequest
import com.llme.bridge.FfiMergeClipInput
import com.llme.bridge.LlmeCancelHandle
import com.llme.bridge.LlmeProgressCallback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class ExternalTrackJobSpec(
    val streamIndex: Int,
    val delayMs: Long,
    val tsScale: Double,
    val clampDurationUs: Long,
    val title: String?,
    val language: String?,
    val setDefault: Boolean?,
    val setForced: Boolean?
)

data class ExternalSourceJobInput(
    val uri: Uri,
    val fileName: String,
    val tracks: List<ExternalTrackJobSpec>
)

data class MergeClipJobInput(
    val uri: Uri,
    val fileName: String,
    val chapterTitle: String? = null
)

data class PrimaryTrackMetaJobOverride(
    val streamIndex: Int,
    val title: String? = null,
    val language: String? = null,
    val setDefault: Boolean? = null,
    val setForced: Boolean? = null
)

data class ProcessingJobConfig(
    val inputUri: Uri,
    val inputFileName: String,
    val sourceFileSizeBytes: Long,
    val estimatedOutputBytes: Long,
    val keepIndices: List<Int>,
    val externalInputs: List<ExternalSourceJobInput> = emptyList(),
    val trimStartUs: Long = 0L,
    val trimEndUs: Long = 0L,
    val mergeInputs: List<MergeClipJobInput> = emptyList(),
    val mergeCreateChapters: Boolean = false,
    val primaryMetaOverrides: List<PrimaryTrackMetaJobOverride> = emptyList(),
    val muxerFormat: String,
    val extension: String,
    val baseName: String,
    val targetFilename: String,
    val existingToRenameFrom: String?,
    val existingToRenameTo: String?,
    val destination: SaveDestination
)

sealed interface ProcessingState {
    data object Idle : ProcessingState
    data class Running(
        val targetFilename: String,
        val displayPath: String,
        val progressPct: Double,
        val bytesWritten: Long,
        val estimatedTotalBytes: Long,
        val speedBytesPerSec: Double,
        val etaSeconds: Long?,
        val packetsCopied: Long
    ) : ProcessingState

    data class Success(
        val outputUri: Uri,
        val outputFilename: String,
        val displayPath: String,
        val mimeType: String,
        val oldSizeBytes: Long,
        val newSizeBytes: Long,
        val elapsedMs: Long,
        val packetsCopied: Long
    ) : ProcessingState

    data class Failed(
        val message: String,
        val isCancelled: Boolean
    ) : ProcessingState
}

object ProcessingCoordinator {
    private val _state = MutableStateFlow<ProcessingState>(ProcessingState.Idle)
    val state: StateFlow<ProcessingState> = _state.asStateFlow()

    @Volatile
    var pendingConfig: ProcessingJobConfig? = null

    @Volatile
    var activeCancelHandle: LlmeCancelHandle? = null

    fun startJob(context: Context, config: ProcessingJobConfig) {
        pendingConfig = config
        _state.value = ProcessingState.Running(
            targetFilename = config.targetFilename,
            displayPath = "${config.destination.humanDisplayPath()}/${config.targetFilename}",
            progressPct = 0.0,
            bytesWritten = 0L,
            estimatedTotalBytes = config.estimatedOutputBytes,
            speedBytesPerSec = 0.0,
            etaSeconds = null,
            packetsCopied = 0L
        )
        val intent = Intent(context, LlmeProcessingService::class.java).apply {
            action = LlmeProcessingService.ACTION_START
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    fun requestCancel() {
        activeCancelHandle?.cancel()
    }

    fun resetToIdle() {
        if (_state.value !is ProcessingState.Running) {
            _state.value = ProcessingState.Idle
        }
    }

    internal fun updateState(newState: ProcessingState) {
        _state.value = newState
    }
}

class LlmeProcessingService : Service() {
    companion object {
        const val ACTION_START = "com.llme.app.action.START"
        const val ACTION_CANCEL = "com.llme.app.action.CANCEL"
        private const val CHANNEL_ID = "llme_processing_channel"
        private const val COMPLETE_CHANNEL_ID = "llme_completion_channel"
        private const val NOTIF_ID = 1001
        private const val COMPLETE_NOTIF_ID = 1002
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            ProcessingCoordinator.requestCancel()
            return START_NOT_STICKY
        }

        val config = ProcessingCoordinator.pendingConfig
        if (config == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        ProcessingCoordinator.pendingConfig = null

        val initialNotif = buildNotification(config.targetFilename, 0, indeterminate = true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                initialNotif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIF_ID, initialNotif)
        }

        scope.launch {
            runJob(config)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun runJob(config: ProcessingJobConfig) {
        val cancelHandle = LlmeNative.createCancelHandle()
        ProcessingCoordinator.activeCancelHandle = cancelHandle

        var prepared: PreparedOutput? = null
        val startMs = SystemClock.elapsedRealtime()
        var lastUiUpdateMs = 0L
        var lastNotifUpdateMs = 0L

        try {
            DiagnosticLogger.log(
                this,
                "Service",
                "Starting remux: tracks=${config.keepIndices} fmt=${config.muxerFormat} out=${config.targetFilename}"
            )

            // 2. Open input FD (Zero-Cache) and allocate atomic output FD
            val inPfd = if (config.mergeInputs.size >= 2) {
                null
            } else {
                contentResolver.openFileDescriptor(config.inputUri, "r")
                    ?: error("Unable to open source media file")
            }
            val mime = StorageManager.mimeForExtension(config.extension)
            prepared = StorageManager.prepareOutputFile(
                context = this,
                destination = config.destination,
                targetFilename = config.targetFilename,
                baseName = config.baseName,
                extension = config.extension,
                mimeType = mime
            )
            val outObj = prepared
            ProcessingCoordinator.updateState(
                ProcessingState.Running(
                    targetFilename = outObj.displayName,
                    displayPath = outObj.displayPath,
                    progressPct = 0.0,
                    bytesWritten = 0L,
                    estimatedTotalBytes = config.estimatedOutputBytes,
                    speedBytesPerSec = 0.0,
                    etaSeconds = null,
                    packetsCopied = 0L
                )
            )

            var maxReportedPct = 0.0
            var lastSpeedSampleMs = startMs
            var lastSpeedSampleBytes = 0L
            var smoothedSpeedBps = 0.0
            var lastEtaUpdateMs = 0L
            var cachedEtaSec: Long? = null

            val progressCallback = object : LlmeProgressCallback {
                override fun onProgress(update: FfiProgressUpdate) {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUiUpdateMs < 33L && update.progressPct < 99.9) return
                    lastUiUpdateMs = now

                    val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                    val written = update.bytesWritten.toLong()
                    val dtSpeedMs = now - lastSpeedSampleMs
                    if (dtSpeedMs >= 250L) {
                        val deltaBytes = (written - lastSpeedSampleBytes).coerceAtLeast(0L)
                        val instantBps = deltaBytes / (dtSpeedMs / 1000.0)
                        smoothedSpeedBps = if (smoothedSpeedBps <= 0.0) {
                            instantBps
                        } else {
                            (0.35 * instantBps) + (0.65 * smoothedSpeedBps)
                        }
                        lastSpeedSampleMs = now
                        lastSpeedSampleBytes = written
                    } else if (smoothedSpeedBps <= 0.0) {
                        smoothedSpeedBps = written / elapsedSec
                    }

                    val pct = update.progressPct.coerceIn(0.0, 100.0).coerceAtLeast(maxReportedPct)
                    maxReportedPct = pct

                    if (now - lastEtaUpdateMs >= 400L || cachedEtaSec == null) {
                        cachedEtaSec = if (pct > 1.5 && pct < 100.0) {
                            ((elapsedSec * (100.0 - pct)) / pct).toLong().coerceAtLeast(1L)
                        } else {
                            null
                        }
                        lastEtaUpdateMs = now
                    }

                    val displayTotal = maxOf(config.estimatedOutputBytes, written)
                    ProcessingCoordinator.updateState(
                        ProcessingState.Running(
                            targetFilename = outObj.displayName,
                            displayPath = outObj.displayPath,
                            progressPct = pct,
                            bytesWritten = written,
                            estimatedTotalBytes = displayTotal,
                            speedBytesPerSec = smoothedSpeedBps,
                            etaSeconds = cachedEtaSec,
                            packetsCopied = update.packetsCopied.toLong()
                        )
                    )

                    if (now - lastNotifUpdateMs >= 450L) {
                        lastNotifUpdateMs = now
                        val nm = getSystemService(NotificationManager::class.java)
                        nm.notify(NOTIF_ID, buildNotification(outObj.displayName, pct.toInt(), false))
                    }
                }
            }

            val stats = if (config.mergeInputs.size >= 2) {
                val openedMerge = mutableListOf<Pair<MergeClipJobInput, ParcelFileDescriptor>>()
                try {
                    for (clip in config.mergeInputs) {
                        val pfd = contentResolver.openFileDescriptor(clip.uri, "r")
                            ?: error("Unable to open clip: ${clip.fileName}")
                        openedMerge.add(clip to pfd)
                    }
                    val req = FfiMergeRequest(
                        inputs = openedMerge.map { (clip, pfd) ->
                            FfiMergeClipInput(
                                inputFd = pfd.fd,
                                inputHint = clip.fileName,
                                chapterTitle = clip.chapterTitle
                            )
                        },
                        outputFd = outObj.pfd.fd,
                        outputFormat = config.muxerFormat,
                        outputHint = outObj.displayName,
                        createChapters = config.mergeCreateChapters
                    )
                    LlmeNative.mergeFds(
                        request = req,
                        cancel = cancelHandle,
                        callback = progressCallback
                    )
                } finally {
                    openedMerge.forEach { (_, pfd) -> runCatching { pfd.close() } }
                }
            } else inPfd!!.use { srcFd ->
                val ffiPrimaryOverrides = config.primaryMetaOverrides.map { ov ->
                    FfiTrackMetaOverride(
                        streamIndex = ov.streamIndex,
                        title = ov.title,
                        language = ov.language,
                        setDefault = ov.setDefault,
                        setForced = ov.setForced
                    )
                }
                if (config.externalInputs.isEmpty() && (config.trimStartUs > 0L || config.trimEndUs > 0L)) {
                    LlmeNative.remuxRangeFd(
                        inputFd = srcFd.fd,
                        inputHint = config.inputFileName,
                        outputFd = outObj.pfd.fd,
                        outputFormat = config.muxerFormat,
                        outputHint = outObj.displayName,
                        keepIndices = config.keepIndices,
                        trackOverrides = ffiPrimaryOverrides,
                        trimStartUs = config.trimStartUs,
                        trimEndUs = config.trimEndUs,
                        cancel = cancelHandle,
                        callback = progressCallback
                    )
                } else if (config.externalInputs.isEmpty()) {
                    val req = FfiRemuxRequest(
                        inputFd = srcFd.fd,
                        inputHint = config.inputFileName,
                        outputFd = outObj.pfd.fd,
                        outputFormat = config.muxerFormat,
                        outputHint = outObj.displayName,
                        keepIndices = config.keepIndices,
                        trackOverrides = ffiPrimaryOverrides
                    )
                    LlmeNative.remuxFd(
                        request = req,
                        cancel = cancelHandle,
                        callback = progressCallback
                    )
                } else {
                    val openedExternal = mutableListOf<Pair<ExternalSourceJobInput, ParcelFileDescriptor>>()
                    try {
                        for (extSrc in config.externalInputs) {
                            val pfd = contentResolver.openFileDescriptor(extSrc.uri, "r")
                                ?: error("Unable to open external file: ${extSrc.fileName}")
                            openedExternal.add(extSrc to pfd)
                        }
                        val ffiExtInputs = openedExternal.map { (src, pfd) ->
                            FfiExternalInput(
                                inputFd = pfd.fd,
                                inputHint = src.fileName,
                                tracks = src.tracks.map { tr ->
                                    FfiExternalTrackSpec(
                                        streamIndex = tr.streamIndex,
                                        delayMs = tr.delayMs,
                                        tsScale = tr.tsScale,
                                        clampDurationUs = tr.clampDurationUs,
                                        title = tr.title,
                                        language = tr.language,
                                        setDefault = tr.setDefault,
                                        setForced = tr.setForced
                                    )
                                }
                            )
                        }
                        val req = FfiMuxRequest(
                            primaryFd = srcFd.fd,
                            primaryHint = config.inputFileName,
                            keepIndices = config.keepIndices,
                            primaryOverrides = ffiPrimaryOverrides,
                            externalInputs = ffiExtInputs,
                            outputFd = outObj.pfd.fd,
                            outputFormat = config.muxerFormat,
                            outputHint = outObj.displayName
                        )
                        LlmeNative.muxFds(
                            request = req,
                            cancel = cancelHandle,
                            callback = progressCallback
                        )
                    } finally {
                        openedExternal.forEach { (_, pfd) -> runCatching { pfd.close() } }
                    }
                }
            }

            // 3. Atomic commit (IS_PENDING = 0) with post-finalize naming verification
            val finalized = StorageManager.finalizeOutput(this, outObj)

            // 3b. Rename existing plain file ONLY after the new lossless file succeeded (never on cancel/error)
            if (config.existingToRenameFrom != null && config.existingToRenameTo != null) {
                StorageManager.tryRenameExistingFile(
                    this,
                    config.destination,
                    config.existingToRenameFrom,
                    config.existingToRenameTo
                )
            }
            val elapsedMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(1L)
            val finalSize = StorageManager.queryFileSize(this, outObj.uri)
                .takeIf { it > 0L } ?: stats.bytesWritten.toLong()

            DiagnosticLogger.log(
                this,
                "Service",
                "Completed: ${finalized.displayName} bytes=$finalSize pkts=${stats.packetsCopied} ms=$elapsedMs"
            )
            ProcessingCoordinator.updateState(
                ProcessingState.Success(
                    outputUri = outObj.uri,
                    outputFilename = finalized.displayName,
                    displayPath = finalized.displayPath,
                    mimeType = mime,
                    oldSizeBytes = config.sourceFileSizeBytes,
                    newSizeBytes = finalSize,
                    elapsedMs = elapsedMs,
                    packetsCopied = stats.packetsCopied.toLong()
                )
            )
            postCompletionNotification(finalized.displayName, finalSize, elapsedMs)
        } catch (t: Throwable) {
            prepared?.let { StorageManager.abortAndDeleteOutput(this, it) }
            val isCancelled = cancelHandle.isCancelled() ||
                (t::class.simpleName?.contains("Cancel", ignoreCase = true) == true) ||
                (t.message?.contains("cancelled", ignoreCase = true) == true)
            if (isCancelled) {
                DiagnosticLogger.log(this, "Service", "Job cancelled cleanly by user")
                ProcessingCoordinator.updateState(
                    ProcessingState.Failed("Operation cancelled. No partial file was kept.", isCancelled = true)
                )
            } else {
                val cleanErr = humanizeError(t)
                DiagnosticLogger.logError(this, "Service", "Job failed: $cleanErr", t)
                ProcessingCoordinator.updateState(
                    ProcessingState.Failed(cleanErr, isCancelled = false)
                )
                postFailureNotification(config.targetFilename, cleanErr)
            }
        } finally {
            ProcessingCoordinator.activeCancelHandle = null
        }
    }

    private fun humanizeError(t: Throwable): String {
        val raw = (t.message ?: t::class.simpleName ?: "Unknown error").removePrefix("msg=").trim()
        return when {
            raw.contains("NoSpace", ignoreCase = true) || raw.contains("storage space", ignoreCase = true) ->
                "Not enough storage space to finish saving this file."
            raw.contains("Unsupported", ignoreCase = true) || raw.contains("does not accept", ignoreCase = true) ->
                "The selected track combination is not supported by this container."
            raw.contains("InvalidMedia", ignoreCase = true) ->
                "This file appears damaged or unreadable."
            else -> raw
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Media Processing",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows lossless track remux & extract progress"
            }
            nm.createNotificationChannel(channel)
            val completeChannel = NotificationChannel(
                COMPLETE_CHANNEL_ID,
                "Export Completed",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifies when lossless export finishes"
            }
            nm.createNotificationChannel(completeChannel)
        }
    }

    private fun postCompletionNotification(filename: String, sizeBytes: Long, elapsedMs: Long) {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 2, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val sizeStr = Formatter.formatShortFileSize(this, sizeBytes)
        val sec = elapsedMs / 1000.0
        val notif = NotificationCompat.Builder(this, COMPLETE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.notif_saved_title))
            .setContentText("$filename · $sizeStr (%.1fs)".format(sec))
            .setStyle(NotificationCompat.BigTextStyle().bigText("$filename\n$sizeStr · %.1fs".format(sec)))
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .build()
        getSystemService(NotificationManager::class.java).notify(COMPLETE_NOTIF_ID, notif)
    }

    private fun postFailureNotification(filename: String, errorMsg: String) {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 3, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = NotificationCompat.Builder(this, COMPLETE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.notif_failed_title))
            .setContentText("$filename: $errorMsg")
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .build()
        getSystemService(NotificationManager::class.java).notify(COMPLETE_NOTIF_ID, notif)
    }

    private fun buildNotification(filename: String, pct: Int, indeterminate: Boolean): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val cancelIntent = Intent(this, LlmeProcessingService::class.java).apply {
            action = ACTION_CANCEL
        }
        val cancelPending = PendingIntent.getService(
            this, 1, cancelIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("LLME · Saving $filename")
            .setContentText(if (indeterminate) "Preparing lossless stream copy..." else "$pct% complete")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, pct, indeterminate)
            .setContentIntent(openPending)
            .addAction(0, "Cancel", cancelPending)
            .build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
