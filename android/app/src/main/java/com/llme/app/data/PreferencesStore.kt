package com.llme.app.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.llmeDataStore by preferencesDataStore(name = "llme_prefs")

data class RecentFileEntry(
    val uriString: String,
    val displayName: String,
    val fileSizeBytes: Long,
    val containerLabel: String,
    val lastOpenedEpochMs: Long
)

data class LlmePreferences(
    val darkTheme: Boolean = false,
    val languageTag: String = "en",
    val hideFolderPathOnExport: Boolean = true,
    val recentFiles: List<RecentFileEntry> = emptyList(),
    val mediaRootTreeUri: String? = null,
    val folderAccessPromptDismissed: Boolean = false,
    val isLoaded: Boolean = false
)

class PreferencesStore(private val context: Context) {
    private object Keys {
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val LANGUAGE = stringPreferencesKey("language_tag")
        val HIDE_PATH = booleanPreferencesKey("hide_folder_path")
        val RECENTS_JSON = stringPreferencesKey("recent_files_json")
        val MEDIA_ROOT_TREE_URI = stringPreferencesKey("media_root_tree_uri")
        val FOLDER_PROMPT_DISMISSED = booleanPreferencesKey("folder_access_prompt_dismissed")
    }

    val preferencesFlow: Flow<LlmePreferences> = context.llmeDataStore.data.map { prefs ->
        LlmePreferences(
            darkTheme = prefs[Keys.DARK_THEME] ?: false,
            languageTag = prefs[Keys.LANGUAGE] ?: "en",
            hideFolderPathOnExport = prefs[Keys.HIDE_PATH] ?: true,
            recentFiles = parseRecents(prefs[Keys.RECENTS_JSON]),
            mediaRootTreeUri = prefs[Keys.MEDIA_ROOT_TREE_URI],
            folderAccessPromptDismissed = prefs[Keys.FOLDER_PROMPT_DISMISSED] ?: false,
            isLoaded = true
        )
    }

    suspend fun setDarkTheme(enabled: Boolean) {
        context.llmeDataStore.edit { it[Keys.DARK_THEME] = enabled }
    }

    suspend fun setLanguage(tag: String) {
        context.llmeDataStore.edit { it[Keys.LANGUAGE] = tag }
    }

    suspend fun setHideFolderPath(enabled: Boolean) {
        context.llmeDataStore.edit { it[Keys.HIDE_PATH] = enabled }
    }

    suspend fun setFolderAccessPromptDismissed(dismissed: Boolean) {
        context.llmeDataStore.edit { it[Keys.FOLDER_PROMPT_DISMISSED] = dismissed }
    }

    suspend fun setMediaRootTreeUri(uriString: String?) {
        context.llmeDataStore.edit { prefs ->
            if (uriString.isNullOrBlank()) {
                prefs.remove(Keys.MEDIA_ROOT_TREE_URI)
            } else {
                prefs[Keys.MEDIA_ROOT_TREE_URI] = uriString
            }
        }
    }

    suspend fun addRecentFile(entry: RecentFileEntry) {
        context.llmeDataStore.edit { prefs ->
            val current = parseRecents(prefs[Keys.RECENTS_JSON]).toMutableList()
            current.removeAll { it.uriString == entry.uriString }
            current.add(0, entry)
            prefs[Keys.RECENTS_JSON] = encodeRecents(current.take(12))
        }
    }

    suspend fun removeRecentFile(uriString: String) {
        context.llmeDataStore.edit { prefs ->
            val current = parseRecents(prefs[Keys.RECENTS_JSON]).filterNot { it.uriString == uriString }
            prefs[Keys.RECENTS_JSON] = encodeRecents(current)
        }
    }

    private fun parseRecents(raw: String?): List<RecentFileEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        RecentFileEntry(
                            uriString = o.getString("u"),
                            displayName = o.getString("n"),
                            fileSizeBytes = o.optLong("s", 0L),
                            containerLabel = o.optString("c", ""),
                            lastOpenedEpochMs = o.optLong("t", 0L)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeRecents(list: List<RecentFileEntry>): String {
        val arr = JSONArray()
        for (item in list) {
            arr.put(
                JSONObject().apply {
                    put("u", item.uriString)
                    put("n", item.displayName)
                    put("s", item.fileSizeBytes)
                    put("c", item.containerLabel)
                    put("t", item.lastOpenedEpochMs)
                }
            )
        }
        return arr.toString()
    }
}
