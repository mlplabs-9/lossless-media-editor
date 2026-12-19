package com.llme.app

import com.llme.bridge.FfiDuplicatePlan
import com.llme.bridge.FfiMediaInfo
import com.llme.bridge.FfiMuxRequest
import com.llme.bridge.FfiOutputPlan
import com.llme.bridge.FfiRemuxCompatibility
import com.llme.bridge.FfiRemuxRequest
import com.llme.bridge.FfiRemuxStats
import com.llme.bridge.FfiTrackInfo
import com.llme.bridge.LlmeCancelHandle
import com.llme.bridge.LlmeProgressCallback
import com.llme.bridge.llmeEngineVersion
import com.llme.bridge.llmeEvaluateMuxCompatibility
import com.llme.bridge.llmeEvaluateRemuxCompatibility
import com.llme.bridge.llmeFormatMediainfoReport
import com.llme.bridge.llmeGuessLanguageFromFilename
import com.llme.bridge.llmeInspectFd
import com.llme.bridge.llmeMuxFds
import com.llme.bridge.llmePlanExtractOutput
import com.llme.bridge.llmePlanMuxOutputWithTarget
import com.llme.bridge.llmePlanRemuxOutput
import com.llme.bridge.llmePlanRemuxOutputWithTarget
import com.llme.bridge.llmeRemuxFd
import com.llme.bridge.llmeNormalizeLanguageForContainer
import com.llme.bridge.FfiTrackMetaOverride
import com.llme.bridge.llmePlanMergeOutput
import com.llme.bridge.llmeMergeFds
import com.llme.bridge.llmeEvaluateMergeCompatibility
import com.llme.bridge.FfiMergeRequest
import com.llme.bridge.FfiMergeCompatibility
import com.llme.bridge.llmeRemuxRangeFd
import com.llme.bridge.llmeFindKeyframesFd
import com.llme.bridge.FfiKeyframePair
import com.llme.bridge.llmeResolveDuplicateName
import com.llme.bridge.llmeSanitizeFilename

object LlmeNative {
    @Volatile
    private var loaded = false

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            System.loadLibrary("avutil")
            System.loadLibrary("avcodec")
            System.loadLibrary("avformat")
            System.loadLibrary("llme_ffi")
            loaded = true
        }
    }

    fun engineVersion(): String {
        ensureLoaded()
        return llmeEngineVersion()
    }

    fun inspectFd(fd: Int, fileName: String): FfiMediaInfo {
        ensureLoaded()
        return llmeInspectFd(fd, fileName)
    }

    fun remuxFd(
        request: FfiRemuxRequest,
        cancel: LlmeCancelHandle?,
        callback: LlmeProgressCallback?
    ): FfiRemuxStats {
        ensureLoaded()
        return llmeRemuxFd(request, cancel, callback)
    }

    fun findKeyframesFd(
        fd: Int,
        fileName: String,
        videoStreamIndex: Int,
        targetUs: Long
    ): FfiKeyframePair {
        ensureLoaded()
        return llmeFindKeyframesFd(fd, fileName, videoStreamIndex, targetUs)
    }

    fun remuxRangeFd(
        inputFd: Int,
        inputHint: String,
        outputFd: Int,
        outputFormat: String?,
        outputHint: String,
        keepIndices: List<Int>,
        trackOverrides: List<FfiTrackMetaOverride> = emptyList(),
        trimStartUs: Long,
        trimEndUs: Long,
        cancel: LlmeCancelHandle?,
        callback: LlmeProgressCallback?
    ): FfiRemuxStats {
        ensureLoaded()
        return llmeRemuxRangeFd(
            inputFd,
            inputHint,
            outputFd,
            outputFormat,
            outputHint,
            keepIndices,
            trackOverrides,
            trimStartUs,
            trimEndUs,
            cancel,
            callback
        )
    }

    fun normalizeLanguageForContainer(lang: String, containerHint: String?): String {
        ensureLoaded()
        return llmeNormalizeLanguageForContainer(lang, containerHint)
    }

    fun muxFds(
        request: FfiMuxRequest,
        cancel: LlmeCancelHandle?,
        callback: LlmeProgressCallback?
    ): FfiRemuxStats {
        ensureLoaded()
        return llmeMuxFds(request, cancel, callback)
    }

    fun planRemuxOutput(info: FfiMediaInfo, keepIndices: List<Int>): FfiOutputPlan {
        ensureLoaded()
        return llmePlanRemuxOutput(info, keepIndices)
    }

    fun planRemuxOutputWithTarget(
        info: FfiMediaInfo,
        keepIndices: List<Int>,
        targetContainer: String?
    ): FfiOutputPlan {
        ensureLoaded()
        return llmePlanRemuxOutputWithTarget(info, keepIndices, targetContainer)
    }

    fun planMuxOutputWithTarget(
        info: FfiMediaInfo,
        keepIndices: List<Int>,
        externalTracks: List<FfiTrackInfo>,
        targetContainer: String?
    ): FfiOutputPlan {
        ensureLoaded()
        return llmePlanMuxOutputWithTarget(info, keepIndices, externalTracks, targetContainer)
    }

    fun evaluateRemuxCompatibility(
        info: FfiMediaInfo,
        keepIndices: List<Int>,
        targetContainer: String?
    ): FfiRemuxCompatibility {
        ensureLoaded()
        return llmeEvaluateRemuxCompatibility(info, keepIndices, targetContainer)
    }

    fun evaluateMuxCompatibility(
        info: FfiMediaInfo,
        keepIndices: List<Int>,
        externalTracks: List<FfiTrackInfo>,
        targetContainer: String?
    ): FfiRemuxCompatibility {
        ensureLoaded()
        return llmeEvaluateMuxCompatibility(info, keepIndices, externalTracks, targetContainer)
    }

    fun guessLanguageFromFilename(filename: String): String {
        ensureLoaded()
        return llmeGuessLanguageFromFilename(filename)
    }

    fun planExtractOutput(info: FfiMediaInfo, track: FfiTrackInfo): FfiOutputPlan {
        ensureLoaded()
        return llmePlanExtractOutput(info, track)
    }

    fun resolveDuplicateName(
        existingNames: List<String>,
        baseName: String,
        extension: String,
        renameExistingTo1: Boolean,
        canRenameExisting: Boolean
    ): FfiDuplicatePlan {
        ensureLoaded()
        return llmeResolveDuplicateName(
            existingNames,
            baseName,
            extension,
            renameExistingTo1,
            canRenameExisting
        )
    }

    fun formatReport(info: FfiMediaInfo, fullPath: String?, hidePath: Boolean): String {
        ensureLoaded()
        return llmeFormatMediainfoReport(info, fullPath, hidePath)
    }

    fun sanitizeFilename(raw: String): String {
        ensureLoaded()
        return llmeSanitizeFilename(raw)
    }

    fun evaluateMergeCompatibility(
        clips: List<FfiMediaInfo>,
        targetContainer: String?
    ): FfiMergeCompatibility {
        ensureLoaded()
        return llmeEvaluateMergeCompatibility(clips, targetContainer)
    }

    fun planMergeOutput(
        base: FfiMediaInfo,
        targetContainer: String?
    ): FfiOutputPlan {
        ensureLoaded()
        return llmePlanMergeOutput(base, targetContainer)
    }

    fun mergeFds(
        request: FfiMergeRequest,
        cancel: LlmeCancelHandle?,
        callback: LlmeProgressCallback?
    ): FfiRemuxStats {
        ensureLoaded()
        return llmeMergeFds(request, cancel, callback)
    }

    fun createCancelHandle(): LlmeCancelHandle {
        ensureLoaded()
        return LlmeCancelHandle()
    }
}
