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
    val externalDisplayLabel: String = "",
    val mediaRootTreeUri: Uri? = null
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
                    .map { part ->
                        val sanitized = LlmeNative.sanitizeFilename(part)
                        if (sanitized == "output" && !part.equals("output", ignoreCase = true)) {
                            ""
                        } else {
                            sanitized
                        }
                    }
                    .filter { it.isNotEmpty() }
                    .joinToString("/")
                if (cleanSub.isEmpty()) "$base/Manual" else "$base/Manual/$cleanSub"
            }
            SaveLocationMode.EXTERNAL_SAF -> ""
        }
    }

    fun relativeSegmentsUnderMediaRoot(): List<String> {
        val sub = relativeSubPath().removePrefix("#/LLME/Media").trim('/')
        return if (sub.isEmpty()) emptyList() else sub.split('/').filter { it.isNotBlank() }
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
    val canRenameExisting: Boolean,
    val hasPlainFile: Boolean
)

object StorageManager {
    private const val TAG = "Storage"

    fun truncateUtf8Bytes(input: String, maxBytes: Int): String {
        if (maxBytes <= 0) return ""
        val sb = StringBuilder(input.length)
        var used = 0
        var i = 0
        while (i < input.length) {
            val cp = input.codePointAt(i)
            val charCount = Character.charCount(cp)
            val bytes = when {
                cp <= 0x7F -> 1
                cp <= 0x7FF -> 2
                cp <= 0xFFFF -> 3
                else -> 4
            }
            if (used + bytes > maxBytes) break
            sb.appendCodePoint(cp)
            used += bytes
            i += charCount
        }
        return sb.toString().trim()
    }

    fun normalizeBaseName(rawBase: String, extension: String): String {
        val cleanExt = extension.trimStart('.').lowercase()
        val maxBase = (255 - (cleanExt.length + 10)).coerceAtLeast(16)
        val clean = truncateUtf8Bytes(LlmeNative.sanitizeFilename(rawBase), maxBase)
        return clean.ifBlank { "output" }
    }

    fun formatNormalizedPlainName(rawBase: String, extension: String): String {
        val cleanExt = extension.trimStart('.').lowercase()
        val safeBase = normalizeBaseName(rawBase, cleanExt)
        return if (cleanExt.isEmpty()) safeBase else "$safeBase.$cleanExt"
    }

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

    fun isExpectedMediaRootTreeUri(treeUri: Uri): Boolean {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return false
        val normalized = docId.replace('\\', '/').trimEnd('/')
        return normalized.endsWith("download/#/llme/media", ignoreCase = true)
    }

    fun getValidMediaRootUri(context: Context, savedUriString: String?): Uri? {
        if (savedUriString.isNullOrBlank()) return null
        val uri = runCatching { Uri.parse(savedUriString) }.getOrNull() ?: return null
        val hasPerm = runCatching {
            context.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission && it.isWritePermission
            }
        }.getOrDefault(false)
        if (!hasPerm) return null
        val doc = runCatching { DocumentFile.fromTreeUri(context, uri) }.getOrNull() ?: return null
        return if (doc.exists() && doc.isDirectory) uri else null
    }

    fun ensureMediaRootExistsAndBuildHintUri(context: Context): Uri? {
        runCatching {
            val mediaDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "#/LLME/Media"
            )
            if (!mediaDir.exists()) {
                mediaDir.mkdirs()
            }
            if (!mediaDir.exists() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val cv = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, ".llme_folder_init")
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/#/LLME/Media/")
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                val u = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                if (u != null) {
                    runCatching { context.contentResolver.delete(u, null, null) }
                }
            }
        }
        return runCatching {
            DocumentsContract.buildDocumentUri(
                "com.android.externalstorage.documents",
                "primary:Download/#/LLME/Media"
            )
        }.getOrNull()
    }

    private fun findChildCaseInsensitive(dir: DocumentFile, name: String): DocumentFile? {
        return dir.listFiles().firstOrNull { it.name?.equals(name, ignoreCase = true) == true }
    }

    private fun resolveSafDirForDestination(
        context: Context,
        destination: SaveDestination,
        createIfMissing: Boolean
    ): DocumentFile? {
        return when (destination.mode) {
            SaveLocationMode.EXTERNAL_SAF -> {
                val tree = destination.externalTreeUri ?: return null
                DocumentFile.fromTreeUri(context, tree)?.takeIf { it.exists() && it.isDirectory }
            }
            SaveLocationMode.AUTO, SaveLocationMode.MANUAL -> {
                val rootUri = destination.mediaRootTreeUri ?: return null
                var cur = DocumentFile.fromTreeUri(context, rootUri)
                    ?.takeIf { it.exists() && it.isDirectory } ?: return null
                for (segment in destination.relativeSegmentsUnderMediaRoot()) {
                    val existing = cur.listFiles().firstOrNull {
                        it.isDirectory && it.name?.equals(segment, ignoreCase = true) == true
                    }
                    cur = if (existing != null) {
                        existing
                    } else if (createIfMissing) {
                        cur.createDirectory(segment) ?: return null
                    } else {
                        return null
                    }
                }
                cur
            }
        }
    }

    private fun isSafBacked(context: Context, destination: SaveDestination): Boolean {
        if (destination.mode == SaveLocationMode.EXTERNAL_SAF) return destination.externalTreeUri != null
        val rootUri = destination.mediaRootTreeUri ?: return false
        val doc = runCatching { DocumentFile.fromTreeUri(context, rootUri) }.getOrNull()
        return doc != null && doc.exists() && doc.isDirectory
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

    fun listManualSubfolders(context: Context, mediaRootTreeUri: Uri? = null): List<String> {
        val found = linkedMapOf<String, String>()
        fun record(rawRel: String) {
            val cleaned = rawRel.trim().trim('/', '\\')
            if (cleaned.isEmpty()) return
            val key = cleaned.lowercase()
            if (!found.containsKey(key)) found[key] = cleaned
        }

        // 1. If SAF access to Download/#/LLME/Media is granted, scan Manual/ directly via DocumentFile
        if (mediaRootTreeUri != null) {
            runCatching {
                val rootDoc = DocumentFile.fromTreeUri(context, mediaRootTreeUri)
                val manualDoc = rootDoc?.listFiles()?.firstOrNull {
                    it.isDirectory && it.name?.equals("Manual", ignoreCase = true) == true
                }
                fun walkDocDirs(dir: DocumentFile, prefix: String, depth: Int) {
                    if (depth > 3) return
                    for (child in dir.listFiles()) {
                        val n = child.name ?: continue
                        if (child.isDirectory && !n.startsWith(".")) {
                            val rel = if (prefix.isEmpty()) n else "$prefix/$n"
                            record(rel)
                            walkDocDirs(child, rel, depth + 1)
                        }
                    }
                }
                if (manualDoc != null) walkDocDirs(manualDoc, "", 1)
            }
        }

        // 2. Walk real directories under Download/#/LLME/Media/Manual (depth 1..3)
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

        // 3. Merge subfolders known to MediaStore (Downloads + Files) under Manual/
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
        if (isSafBacked(context, destination)) {
            val dir = resolveSafDirForDestination(context, destination, createIfMissing = false)
                ?: return emptyList()
            return dir.listFiles().filter { it.isFile }.mapNotNull { it.name }
        }

        val rel = "${Environment.DIRECTORY_DOWNLOADS}/${destination.relativeSubPath()}/"
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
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
        if (isSafBacked(context, destination)) {
            val dir = resolveSafDirForDestination(context, destination, createIfMissing = false) ?: return true
            return findChildCaseInsensitive(dir, candidate) == null
        }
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
        val cleanExt = extension.trimStart('.').lowercase()
        val cleanBase = normalizeBaseName(baseName, cleanExt)
        val plainName = if (cleanExt.isEmpty()) cleanBase else "$cleanBase.$cleanExt"

        // Full SAF access (either Other Folder or granted Download/#/LLME/Media) or legacy API < 29:
        // Direct listing sees 100% of files and allows renaming any file regardless of external renames.
        if (isSafBacked(context, destination) || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val hasPlain = visible.any { it.equals(plainName, ignoreCase = true) }
            val plan = LlmeNative.resolveDuplicateName(visible, cleanBase, cleanExt, renameExistingTo1, true)
            return VerifiedDuplicateResult(visible, plan, canRenameExisting = true, hasPlainFile = hasPlain)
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

        val plainOwned = hasOwnedMediaStoreEntry(context, destination, plainName)
        var hasPlain = false
        if (plainOwned) {
            hasPlain = true
            addKnown(plainName)
        } else if (!isFreeCached(plainName)) {
            hasPlain = true
            addKnown(plainName)
        }

        // Probe hidden numbered files (1..50) for THIS specific filename whenever no numbered match is visible yet
        if (known.none { isNumberedMatch(it) }) {
            for (n in 1..50) {
                val numbered = fmtName(n)
                if (!isFreeCached(numbered)) {
                    addKnown(numbered)
                    break
                }
            }
        }

        // Verify both targetFilename and renameExistingTo are genuinely free on disk
        var plan = LlmeNative.resolveDuplicateName(known, cleanBase, cleanExt, renameExistingTo1, plainOwned)
        for (attempt in 0 until 64) {
            val renameTarget = plan.renameExistingTo
            if (renameTarget != null && !isFreeCached(renameTarget)) {
                addKnown(renameTarget)
                plan = LlmeNative.resolveDuplicateName(known, cleanBase, cleanExt, renameExistingTo1, plainOwned)
                continue
            }
            if (!isFreeCached(plan.targetFilename)) {
                addKnown(plan.targetFilename)
                plan = LlmeNative.resolveDuplicateName(known, cleanBase, cleanExt, renameExistingTo1, plainOwned)
                continue
            }
            return VerifiedDuplicateResult(known, plan, canRenameExisting = plainOwned, hasPlainFile = hasPlain)
        }
        return VerifiedDuplicateResult(known, plan, canRenameExisting = plainOwned, hasPlainFile = hasPlain)
    }

    fun tryRenameExistingToOne(
        context: Context,
        destination: SaveDestination,
        existingName: String,
        newName: String
    ): Boolean {
        return runCatching {
            if (isSafBacked(context, destination)) {
                val dir = resolveSafDirForDestination(context, destination, createIfMissing = false)
                    ?: return false
                // Guard against colliding with an existing file at newName
                if (findChildCaseInsensitive(dir, newName) != null) return false
                val target = findChildCaseInsensitive(dir, existingName) ?: return false
                return target.renameTo(newName)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val ext = newName.substringAfterLast('.', "")
                val mime = mimeForExtension(ext)
                if (!isSlotFreeOnDisk(context, destination, newName, mime)) {
                    DiagnosticLogger.log(context, TAG, "Skipped rename $existingName -> $newName (slot already occupied)")
                    return false
                }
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
                val target = File(dir, newName)
                if (target.exists()) return false
                File(dir, existingName).renameTo(target)
            }
        }.onFailure { err ->
            DiagnosticLogger.logError(context, TAG, "Safe fallback: could not rename existing file to $newName", err)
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
        val cleanExt = extension.trimStart('.').lowercase()
        val cleanBase = normalizeBaseName(
            baseName.ifBlank { targetFilename.substringBeforeLast('.', targetFilename) },
            cleanExt
        )

        if (isSafBacked(context, destination)) {
            val dir = resolveSafDirForDestination(context, destination, createIfMissing = true)
                ?: error("Cannot access or create target folder")

            var resolvedName = targetFilename
            if (findChildCaseInsensitive(dir, resolvedName) != null) {
                val plainName = if (cleanExt.isEmpty()) cleanBase else "$cleanBase.$cleanExt"
                val startNum = if (findChildCaseInsensitive(dir, plainName) == null) 1 else 2
                for (n in startNum..999) {
                    val candidate = if (cleanExt.isEmpty()) "$cleanBase ($n)" else "$cleanBase ($n).$cleanExt"
                    if (findChildCaseInsensitive(dir, candidate) == null) {
                        resolvedName = candidate
                        break
                    }
                }
            }

            // Use application/octet-stream when MIME could cause DocumentsProvider to append .txt
            val safMime = if (mimeType.startsWith("text/")) "application/octet-stream" else mimeType
            val doc = dir.createFile(safMime, resolvedName)
                ?: error("Could not create output file in selected folder")
            val pfd = context.contentResolver.openFileDescriptor(doc.uri, "rw")
                ?: run {
                    doc.delete()
                    error("Could not open output file descriptor")
                }
            val finalName = doc.name ?: resolvedName
            return PreparedOutput(
                uri = doc.uri,
                pfd = pfd,
                displayName = finalName,
                displayPath = "${destination.humanDisplayPath()}/$finalName",
                isMediaStorePending = false,
                baseName = cleanBase,
                extension = cleanExt,
                relativeSubPath = destination.relativeSubPath()
            )
        }

        val subPath = destination.relativeSubPath()
        val relDir = "${Environment.DIRECTORY_DOWNLOADS}/$subPath"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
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
            return PreparedOutput(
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
            return PreparedOutput(
                uri = Uri.fromFile(file),
                pfd = pfd,
                displayName = targetFilename,
                displayPath = "Download/$subPath/$targetFilename",
                isMediaStorePending = false,
                legacyFile = file
            )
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
        "ass" -> "application/octet-stream"
        "vtt" -> "text/vtt"
        "sup", "mks" -> "application/octet-stream"
        else -> "application/octet-stream"
    }
}
