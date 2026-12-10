package com.llme.app.storage

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import com.llme.app.LlmeNative
import com.llme.app.data.DiagnosticLogger
import com.llme.bridge.FfiDuplicatePlan
import com.llme.bridge.FfiOutputFolder
import java.io.File

enum class SaveLocationMode {
    AUTO,
    MANUAL,
    EXTERNAL_SAF
}

data class SaveDestination(
    val mode: SaveLocationMode,
    val autoFolder: FfiOutputFolder,
    val manualSubFolder: String = "",
    val externalTreeUri: Uri? = null,
    val externalDisplayLabel: String = ""
) {
    fun relativeSubPath(): String {
        val base = "#/LLME/Media"
        return when (mode) {
            SaveLocationMode.AUTO -> when (autoFolder) {
                FfiOutputFolder.VIDEOS -> "$base/Videos"
                FfiOutputFolder.AUDIO -> "$base/Audio"
                FfiOutputFolder.SUBTITLES -> "$base/Subtitles"
                FfiOutputFolder.MANUAL -> "$base/Manual"
            }
            SaveLocationMode.MANUAL -> {
                val cleanSub = manualSubFolder
                    .split('/', '\\')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && it != "." && it != ".." }
                    .joinToString("/") { LlmeNative.sanitizeFilename(it) }
                if (cleanSub.isEmpty()) "$base/Manual" else "$base/Manual/$cleanSub"
            }
            SaveLocationMode.EXTERNAL_SAF -> ""
        }
    }

    fun humanDisplayPath(): String = when (mode) {
        SaveLocationMode.AUTO, SaveLocationMode.MANUAL -> "Download/${relativeSubPath()}"
        SaveLocationMode.EXTERNAL_SAF -> externalDisplayLabel.ifBlank { "Selected External Folder" }
    }
}

data class PreparedOutput(
    val uri: Uri,
    val pfd: ParcelFileDescriptor,
    val displayName: String,
    val displayPath: String,
    val isMediaStorePending: Boolean,
    val legacyFile: File? = null,
    val baseName: String = "",
    val extension: String = "",
    val relativeSubPath: String = ""
)

data class FinalizedOutput(
    val displayName: String,
    val displayPath: String
)

data class VerifiedDuplicateResult(
    val existingNames: List<String>,
    val duplicatePlan: FfiDuplicatePlan,
    val canRenameExisting: Boolean
)

object StorageManager {
    private const val TAG = "Storage"

    fun tryTakePersistableReadPermission(context: Context, uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    fun tryTakePersistableReadWritePermission(context: Context, uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
    }

    fun queryDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx) ?: "media_file"
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "media_file"
    }

    fun queryFileSize(context: Context, uri: Uri): Long {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !c.isNull(idx)) return c.getLong(idx)
                }
            }
        }
        return 0L
    }

    fun isUriAccessible(context: Context, uri: Uri): Boolean {
        return runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrDefault(false)
    }

    fun describeTreeUri(context: Context, treeUri: Uri): String {
        val doc = DocumentFile.fromTreeUri(context, treeUri)
        val name = doc?.name
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        return when {
            !docId.isNullOrBlank() -> docId.replace("primary:", "Internal/").replace(':', '/')
            !name.isNullOrBlank() -> name
            else -> treeUri.lastPathSegment ?: "External Folder"
        }
    }

    fun getAvailableBytes(destination: SaveDestination): Long {
        if (destination.mode == SaveLocationMode.EXTERNAL_SAF && destination.externalTreeUri != null) {
            val docId = runCatching { DocumentsContract.getTreeDocumentId(destination.externalTreeUri) }.getOrNull()
            if (docId != null && !docId.startsWith("primary:") && docId.contains(':')) {
                val vol = docId.substringBefore(':')
                val volDir = File("/storage/$vol")
                if (volDir.exists()) {
                    return runCatching { StatFs(volDir.path).availableBytes }.getOrDefault(internalAvailableBytes())
                }
            }
        }
        return internalAvailableBytes()
    }

    private fun internalAvailableBytes(): Long {
        return runCatching {
            StatFs(Environment.getExternalStorageDirectory().path).availableBytes
        }.getOrDefault(0L)
    }

    fun listManualSubfolders(context: Context): List<String> {
        val found = linkedMapOf<String, String>()
        fun record(rawRel: String) {
            val cleaned = rawRel.trim().trim('/', '\\')
            if (cleaned.isEmpty()) return
            val key = cleaned.lowercase()
            if (!found.containsKey(key)) found[key] = cleaned
        }

        // 1. Walk real directories under Download/#/LLME/Media/Manual (depth 1..3)
        val manualRoot = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "#/LLME/Media/Manual"
        )
        fun walkDirs(dir: File, prefix: String, depth: Int) {
            if (depth > 3 || !dir.isDirectory) return
            val children = runCatching { dir.listFiles() }.getOrNull() ?: return
            for (child in children) {
                if (child.isDirectory && !child.name.startsWith(".")) {
                    val rel = if (prefix.isEmpty()) child.name else "$prefix/${child.name}"
                    record(rel)
                    walkDirs(child, rel, depth + 1)
                }
            }
        }
        walkDirs(manualRoot, "", 1)

        // 2. Merge subfolders known to MediaStore (Downloads + Files) under Manual/
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val basePrefix = "${Environment.DIRECTORY_DOWNLOADS}/#/LLME/Media/Manual/"
            val sel = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? COLLATE NOCASE"
            val uris = listOf(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                MediaStore.Files.getContentUri("external")
            )
            for (queryUri in uris) {
                runCatching {
                    context.contentResolver.query(
                        queryUri,
                        arrayOf(MediaStore.MediaColumns.RELATIVE_PATH),
                        sel,
                        arrayOf("$basePrefix%"),
                        null
                    )?.use { c ->
                        val col = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                        while (c.moveToNext()) {
                            val rp = if (col >= 0) c.getString(col) else null
                            if (rp != null && rp.length > basePrefix.length) {
                                val sub = rp.substring(basePrefix.length).trim('/')
                                if (sub.isNotEmpty()) {
                                    var acc = ""
                                    for (part in sub.split('/').filter { it.isNotBlank() }) {
                                        acc = if (acc.isEmpty()) part else "$acc/$part"
                                        record(acc)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        return found.values.sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    fun listExistingFilenames(context: Context, destination: SaveDestination): List<String> {
        return when (destination.mode) {
            SaveLocationMode.EXTERNAL_SAF -> {
                val tree = destination.externalTreeUri ?: return emptyList()
                val dir = DocumentFile.fromTreeUri(context, tree) ?: return emptyList()
                dir.listFiles().mapNotNull { it.name }
            }
            SaveLocationMode.AUTO, SaveLocationMode.MANUAL -> {
                val rel = "${Environment.DIRECTORY_DOWNLOADS}/${destination.relativeSubPath()}/"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val names = mutableListOf<String>()
                    val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
                    val sel = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? COLLATE NOCASE"
                    runCatching {
                        context.contentResolver.query(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            projection,
                            sel,
                            arrayOf(rel),
                            null
                        )?.use { c ->
                            val col = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                            while (c.moveToNext()) {
                                if (col >= 0) c.getString(col)?.let(names::add)
                            }
                        }
                    }
                    val directDir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        destination.relativeSubPath()
                    )
                    directDir.listFiles()?.forEach { f ->
                        if (f.isFile && names.none { it.equals(f.name, ignoreCase = true) }) {
                            names.add(f.name)
                        }
                    }
                    names
                } else {
                    val dir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        destination.relativeSubPath()
                    )
                    dir.listFiles()?.filter { it.isFile }?.map { it.name } ?: emptyList()
                }
            }
        }
    }

    private fun matchesCandidate(assigned: String, candidate: String): Boolean {
        return assigned.equals(candidate, ignoreCase = true) ||
            assigned.startsWith("$candidate.", ignoreCase = true)
    }

    private fun hasOwnedMediaStoreEntry(
        context: Context,
        destination: SaveDestination,
        displayName: String
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val rel = "${Environment.DIRECTORY_DOWNLOADS}/${destination.relativeSubPath()}/"
        val sel = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? COLLATE NOCASE AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ? COLLATE NOCASE"
        return runCatching {
            context.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns._ID),
                sel,
                arrayOf(rel, displayName),
                null
            )?.use { it.moveToFirst() } ?: false
        }.getOrDefault(false)
    }

    private fun isSlotFreeOnDisk(
        context: Context,
        destination: SaveDestination,
        candidate: String,
        mimeType: String
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true
        val subPath = destination.relativeSubPath()
        val relDir = "${Environment.DIRECTORY_DOWNLOADS}/$subPath"
        val downloadsRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val targetDir = File(downloadsRoot, subPath)

        var nearestExisting: File? = targetDir
        while (nearestExisting != null && !nearestExisting.exists()) {
            nearestExisting = nearestExisting.parentFile
        }

        val cv = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, candidate)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$relDir/")
            put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        val probeUri = runCatching {
            context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
        }.getOrNull() ?: return false
        return try {
            val assigned = queryDisplayName(context, probeUri)
            matchesCandidate(assigned, candidate)
        } finally {
            runCatching { context.contentResolver.delete(probeUri, null, null) }
            var cur: File? = targetDir
            while (cur != null && cur != nearestExisting && cur != downloadsRoot) {
                val empty = runCatching { cur.isDirectory && (cur.list()?.isEmpty() == true) }.getOrDefault(false)
                if (!empty) break
                runCatching { cur.delete() }
                cur = cur.parentFile
            }
        }
    }

    fun resolveVerifiedDuplicatePlan(
        context: Context,
        destination: SaveDestination,
        baseName: String,
        extension: String,
        renameExistingTo1: Boolean
    ): VerifiedDuplicateResult {
        val visible = listExistingFilenames(context, destination)
        val cleanBase = LlmeNative.sanitizeFilename(baseName).ifBlank { "output" }
        val cleanExt = extension.trimStart('.').lowercase()

        if (destination.mode == SaveLocationMode.EXTERNAL_SAF || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val plan = LlmeNative.resolveDuplicateName(visible, cleanBase, cleanExt, renameExistingTo1, true)
            return VerifiedDuplicateResult(visible, plan, true)
        }

        val mime = mimeForExtension(cleanExt)
        val known = visible.toMutableList()
        val probeCache = mutableMapOf<String, Boolean>()

        fun isFreeCached(candidate: String): Boolean {
            val key = candidate.lowercase()
            return probeCache.getOrPut(key) {
                isSlotFreeOnDisk(context, destination, candidate, mime)
            }
        }

        fun addKnown(name: String) {
            if (known.none { it.equals(name, ignoreCase = true) }) known.add(name)
        }

        fun fmtName(num: Int?): String = when {
            num == null && cleanExt.isEmpty() -> cleanBase
            num == null -> "$cleanBase.$cleanExt"
            cleanExt.isEmpty() -> "$cleanBase ($num)"
            else -> "$cleanBase ($num).$cleanExt"
        }

        val prefixLower = "${cleanBase.lowercase()} ("
        val suffixLower = if (cleanExt.isEmpty()) ")" else ").$cleanExt"
        fun isNumberedMatch(name: String): Boolean {
            val lower = name.trim().lowercase()
            if (!lower.startsWith(prefixLower) || !lower.endsWith(suffixLower)) return false
            val midStart = prefixLower.length
            val midEnd = lower.length - suffixLower.length
            if (midStart >= midEnd) return false
            return lower.substring(midStart, midEnd).toIntOrNull()?.let { it >= 1 } == true
        }

        val plainName = fmtName(null)
        val plainOwned = hasOwnedMediaStoreEntry(context, destination, plainName)
        if (plainOwned) {
            addKnown(plainName)
            val oneName = fmtName(1)
            if (known.none { it.equals(oneName, ignoreCase = true) } && !isFreeCached(oneName)) {
                addKnown(oneName)
            }
        } else if (!isFreeCached(plainName)) {
            // Hidden non-owned plain file exists on disk -> skip (1) and hide rename checkbox
            addKnown(plainName)
        }

        // Probe hidden numbered files (1..30) for THIS specific filename whenever no numbered match is visible yet
        if (known.none { isNumberedMatch(it) }) {
            for (n in 1..30) {
                val numbered = fmtName(n)
                if (!isFreeCached(numbered)) {
                    addKnown(numbered)
                    break
                }
            }
        }

        var plan = LlmeNative.resolveDuplicateName(known, cleanBase, cleanExt, renameExistingTo1, plainOwned)
        for (attempt in 0 until 64) {
            if (isFreeCached(plan.targetFilename)) {
                return VerifiedDuplicateResult(known, plan, plainOwned)
            }
            addKnown(plan.targetFilename)
            plan = LlmeNative.resolveDuplicateName(known, cleanBase, cleanExt, renameExistingTo1, plainOwned)
        }
        return VerifiedDuplicateResult(known, plan, plainOwned)
    }

    fun tryRenameExistingToOne(
        context: Context,
        destination: SaveDestination,
        existingName: String,
        newName: String
    ): Boolean {
        return runCatching {
            when (destination.mode) {
                SaveLocationMode.EXTERNAL_SAF -> {
                    val tree = destination.externalTreeUri ?: return false
                    val dir = DocumentFile.fromTreeUri(context, tree) ?: return false
                    val target = dir.findFile(existingName) ?: return false
                    target.renameTo(newName)
                }
                SaveLocationMode.AUTO, SaveLocationMode.MANUAL -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val rel = "${Environment.DIRECTORY_DOWNLOADS}/${destination.relativeSubPath()}/"
                        val sel = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? COLLATE NOCASE AND ${MediaStore.MediaColumns.DISPLAY_NAME} = ? COLLATE NOCASE"
                        var foundId: Long? = null
                        context.contentResolver.query(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            arrayOf(MediaStore.MediaColumns._ID),
                            sel,
                            arrayOf(rel, existingName),
                            null
                        )?.use { c ->
                            if (c.moveToFirst()) foundId = c.getLong(0)
                        }
                        val id = foundId ?: return false
                        val itemUri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
                        val cv = ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, newName)
                        }
                        context.contentResolver.update(itemUri, cv, null, null) > 0
                    } else {
                        val dir = File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                            destination.relativeSubPath()
                        )
                        File(dir, existingName).renameTo(File(dir, newName))
                    }
                }
            }
        }.onFailure { err ->
            DiagnosticLogger.logError(context, TAG, "Safe fallback: could not rename existing file to (1)", err)
        }.getOrDefault(false)
    }

    fun prepareOutputFile(
        context: Context,
        destination: SaveDestination,
        targetFilename: String,
        baseName: String,
        extension: String,
        mimeType: String
    ): PreparedOutput {
        return when (destination.mode) {
            SaveLocationMode.EXTERNAL_SAF -> {
                val tree = destination.externalTreeUri ?: error("External folder not selected")
                val dir = DocumentFile.fromTreeUri(context, tree) ?: error("Cannot access selected external folder")
                val doc = dir.createFile(mimeType, targetFilename)
                    ?: error("Could not create output file in selected folder")
                val pfd = context.contentResolver.openFileDescriptor(doc.uri, "rw")
                    ?: run {
                        doc.delete()
                        error("Could not open output file descriptor")
                    }
                PreparedOutput(
                    uri = doc.uri,
                    pfd = pfd,
                    displayName = doc.name ?: targetFilename,
                    displayPath = "${destination.humanDisplayPath()}/${doc.name ?: targetFilename}",
                    isMediaStorePending = false
                )
            }
            SaveLocationMode.AUTO, SaveLocationMode.MANUAL -> {
                val subPath = destination.relativeSubPath()
                val relDir = "${Environment.DIRECTORY_DOWNLOADS}/$subPath"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val cleanBase = baseName.ifBlank {
                        targetFilename.substringBeforeLast('.', targetFilename)
                    }
                    val cleanExt = extension.trimStart('.').lowercase()

                    var resolvedName = targetFilename
                    if (!isSlotFreeOnDisk(context, destination, targetFilename, mimeType)) {
                        val plainName = if (cleanExt.isEmpty()) cleanBase else "$cleanBase.$cleanExt"
                        val startNum = if (isSlotFreeOnDisk(context, destination, plainName, mimeType)) 1 else 2
                        for (n in startNum..999) {
                            val candidate = if (cleanExt.isEmpty()) {
                                "$cleanBase ($n)"
                            } else {
                                "$cleanBase ($n).$cleanExt"
                            }
                            if (candidate.equals(targetFilename, ignoreCase = true)) continue
                            if (isSlotFreeOnDisk(context, destination, candidate, mimeType)) {
                                resolvedName = candidate
                                DiagnosticLogger.log(
                                    context,
                                    TAG,
                                    "Hidden collision on $targetFilename -> pre-selected $resolvedName"
                                )
                                break
                            }
                        }
                    }

                    val cv = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, resolvedName)
                        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "$relDir/")
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                        ?: error("Could not allocate MediaStore output file")
                    val pfd = context.contentResolver.openFileDescriptor(uri, "rw")
                        ?: run {
                            context.contentResolver.delete(uri, null, null)
                            error("Could not open output File Descriptor")
                        }
                    PreparedOutput(
                        uri = uri,
                        pfd = pfd,
                        displayName = resolvedName,
                        displayPath = "Download/$subPath/$resolvedName",
                        isMediaStorePending = true,
                        baseName = cleanBase,
                        extension = cleanExt,
                        relativeSubPath = subPath
                    )
                } else {
                    val dir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        subPath
                    ).apply { mkdirs() }
                    val file = File(dir, targetFilename)
                    val pfd = ParcelFileDescriptor.open(
                        file,
                        ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_TRUNCATE
                    )
                    PreparedOutput(
                        uri = Uri.fromFile(file),
                        pfd = pfd,
                        displayName = targetFilename,
                        displayPath = "Download/$subPath/$targetFilename",
                        isMediaStorePending = false,
                        legacyFile = file
                    )
                }
            }
        }
    }

    fun finalizeOutput(context: Context, output: PreparedOutput): FinalizedOutput {
        runCatching { output.pfd.close() }
        if (output.isMediaStorePending && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cv = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            runCatching { context.contentResolver.update(output.uri, cv, null, null) }

            var actualName = queryDisplayName(context, output.uri)
            val matched = actualName.equals(output.displayName, ignoreCase = true) ||
                actualName.startsWith("${output.displayName}.", ignoreCase = true)

            if (!matched && output.baseName.isNotBlank()) {
                val plainName = if (output.extension.isEmpty()) output.baseName else "${output.baseName}.${output.extension}"
                val probeDest = when {
                    output.relativeSubPath.startsWith("#/LLME/Media/Manual") -> SaveDestination(
                        mode = SaveLocationMode.MANUAL,
                        autoFolder = FfiOutputFolder.MANUAL,
                        manualSubFolder = output.relativeSubPath.removePrefix("#/LLME/Media/Manual").trim('/')
                    )
                    output.relativeSubPath.endsWith("/Audio") -> SaveDestination(
                        mode = SaveLocationMode.AUTO,
                        autoFolder = FfiOutputFolder.AUDIO
                    )
                    output.relativeSubPath.endsWith("/Subtitles") -> SaveDestination(
                        mode = SaveLocationMode.AUTO,
                        autoFolder = FfiOutputFolder.SUBTITLES
                    )
                    else -> SaveDestination(
                        mode = SaveLocationMode.AUTO,
                        autoFolder = FfiOutputFolder.VIDEOS
                    )
                }
                val startNum = if (isSlotFreeOnDisk(context, probeDest, plainName, mimeForExtension(output.extension))) 1 else 2
                for (n in startNum..999) {
                    val candidate = if (output.extension.isEmpty()) {
                        "${output.baseName} ($n)"
                    } else {
                        "${output.baseName} ($n).${output.extension}"
                    }
                    val renameCv = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, candidate)
                    }
                    val updated = runCatching {
                        context.contentResolver.update(output.uri, renameCv, null, null) > 0
                    }.getOrDefault(false)
                    if (updated) {
                        val after = queryDisplayName(context, output.uri)
                        if (after.equals(candidate, ignoreCase = true) ||
                            after.startsWith("$candidate.", ignoreCase = true)
                        ) {
                            DiagnosticLogger.log(
                                context,
                                TAG,
                                "Post-finalize collision guard renamed $actualName -> $after"
                            )
                            actualName = after
                            break
                        }
                    }
                }
            }
            val finalPath = if (output.relativeSubPath.isNotBlank()) {
                "Download/${output.relativeSubPath}/$actualName"
            } else {
                output.displayPath
            }
            return FinalizedOutput(actualName, finalPath)
        }
        return FinalizedOutput(output.displayName, output.displayPath)
    }

    fun abortAndDeleteOutput(context: Context, output: PreparedOutput) {
        runCatching { output.pfd.close() }
        runCatching {
            when {
                output.legacyFile != null -> output.legacyFile.delete()
                output.isMediaStorePending -> context.contentResolver.delete(output.uri, null, null)
                else -> DocumentFile.fromSingleUri(context, output.uri)?.delete()
            }
        }
        DiagnosticLogger.log(context, TAG, "Deleted incomplete output cleanly: ${output.displayName}")
    }

    fun mimeForExtension(ext: String): String = when (ext.lowercase().trimStart('.')) {
        "mkv" -> "video/x-matroska"
        "mp4" -> "video/mp4"
        "mov" -> "video/quicktime"
        "webm" -> "video/webm"
        "m4a" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"
        "opus" -> "audio/opus"
        "ogg" -> "audio/ogg"
        "wav" -> "audio/wav"
        "mka" -> "audio/x-matroska"
        "srt" -> "application/x-subrip"
        "ass" -> "text/plain"
        "vtt" -> "text/vtt"
        "sup", "mks" -> "application/octet-stream"
        else -> "application/octet-stream"
    }
}
