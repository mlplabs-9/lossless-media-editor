package com.llme.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.llme.app.R
import com.llme.app.ui.PrimaryTrackMetadataEdit
import com.llme.bridge.FfiTrackInfo
import com.llme.bridge.FfiTrackKind

data class IsoLangEntry(
    val c3: String,
    val c2: String?,
    val en: String,
    val hi: String,
    val popular: Boolean = false
)

val LLME_LANG_CATALOG: List<IsoLangEntry> = listOf(
    IsoLangEntry("und", null, "Undetermined", "अनिर्दिष्ट", true),
    IsoLangEntry("hin", "hi", "Hindi", "हिन्दी", true),
    IsoLangEntry("eng", "en", "English", "अंग्रेज़ी", true),
    IsoLangEntry("tam", "ta", "Tamil", "तमिल", true),
    IsoLangEntry("tel", "te", "Telugu", "तेलुगु", true),
    IsoLangEntry("jpn", "ja", "Japanese", "जापानी", true),
    IsoLangEntry("mar", "mr", "Marathi", "मराठी"),
    IsoLangEntry("guj", "gu", "Gujarati", "गुजराती"),
    IsoLangEntry("pan", "pa", "Punjabi", "पंजाबी"),
    IsoLangEntry("ben", "bn", "Bengali", "बंगाली"),
    IsoLangEntry("kan", "kn", "Kannada", "कन्नड़"),
    IsoLangEntry("mal", "ml", "Malayalam", "मलयालम"),
    IsoLangEntry("urd", "ur", "Urdu", "उर्दू"),
    IsoLangEntry("ori", "or", "Odia", "ओड़िया"),
    IsoLangEntry("asm", "as", "Assamese", "असमिया"),
    IsoLangEntry("san", "sa", "Sanskrit", "संस्कृत"),
    IsoLangEntry("kas", "ks", "Kashmiri", "कश्मीरी"),
    IsoLangEntry("snd", "sd", "Sindhi", "सिंधी"),
    IsoLangEntry("nep", "ne", "Nepali", "नेपाली"),
    IsoLangEntry("bho", null, "Bhojpuri", "भोजपुरी"),
    IsoLangEntry("raj", null, "Rajasthani", "राजस्थानी"),
    IsoLangEntry("mai", null, "Maithili", "मैथिली"),
    IsoLangEntry("kok", null, "Konkani", "कोंकणी"),
    IsoLangEntry("doi", null, "Dogri", "डोगरी"),
    IsoLangEntry("mni", null, "Manipuri", "मणिपुरी"),
    IsoLangEntry("sat", null, "Santali", "संथाली"),
    IsoLangEntry("kor", "ko", "Korean", "कोरियाई"),
    IsoLangEntry("zho", "zh", "Chinese", "चीनी"),
    IsoLangEntry("spa", "es", "Spanish", "स्पेनिश"),
    IsoLangEntry("fra", "fr", "French", "फ़्रेंच"),
    IsoLangEntry("deu", "de", "German", "जर्मन"),
    IsoLangEntry("ita", "it", "Italian", "इतालवी"),
    IsoLangEntry("por", "pt", "Portuguese", "पुर्तगाली"),
    IsoLangEntry("rus", "ru", "Russian", "रूसी"),
    IsoLangEntry("ara", "ar", "Arabic", "अरबी"),
    IsoLangEntry("tur", "tr", "Turkish", "तुर्की"),
    IsoLangEntry("fas", "fa", "Persian", "फ़ारसी"),
    IsoLangEntry("tha", "th", "Thai", "थाई"),
    IsoLangEntry("vie", "vi", "Vietnamese", "वियतनामी"),
    IsoLangEntry("ind", "id", "Indonesian", "इंडोनेशियाई"),
    IsoLangEntry("msa", "ms", "Malay", "मलय"),
    IsoLangEntry("fil", null, "Filipino", "फ़िलिपिनो"),
    IsoLangEntry("nld", "nl", "Dutch", "डच"),
    IsoLangEntry("pol", "pl", "Polish", "पोलिश"),
    IsoLangEntry("ukr", "uk", "Ukrainian", "यूक्रेनी"),
    IsoLangEntry("swe", "sv", "Swedish", "स्वीडिश"),
    IsoLangEntry("nor", "no", "Norwegian", "नॉर्वेजियन"),
    IsoLangEntry("dan", "da", "Danish", "डेनिश"),
    IsoLangEntry("fin", "fi", "Finnish", "फ़िनिश"),
    IsoLangEntry("ces", "cs", "Czech", "चेक"),
    IsoLangEntry("hun", "hu", "Hungarian", "हंगेरियन"),
    IsoLangEntry("ron", "ro", "Romanian", "रोमानियाई"),
    IsoLangEntry("ell", "el", "Greek", "ग्रीक"),
    IsoLangEntry("heb", "he", "Hebrew", "हिब्रू"),
    IsoLangEntry("bul", "bg", "Bulgarian", "बल्गेरियाई"),
    IsoLangEntry("hrv", "hr", "Croatian", "क्रोएशियाई"),
    IsoLangEntry("srp", "sr", "Serbian", "सर्बियाई"),
    IsoLangEntry("slk", "sk", "Slovak", "स्लोवाक"),
    IsoLangEntry("sin", "si", "Sinhala", "सिंहली"),
    IsoLangEntry("mya", "my", "Burmese", "बर्मी"),
    IsoLangEntry("khm", "km", "Khmer", "खमेर"),
    IsoLangEntry("swa", "sw", "Swahili", "स्वाहिली"),
    IsoLangEntry("afr", "af", "Afrikaans", "अफ़्रीकी"),
    IsoLangEntry("cat", "ca", "Catalan", "कैटलन"),
    IsoLangEntry("lat", "la", "Latin", "लैटिन"),
    IsoLangEntry("zxx", null, "No linguistic content", "कोई भाषा नहीं")
)

fun containerSupportsIso2(ext: String): Boolean {
    return when (ext.trim().lowercase()) {
        "mkv", "mka", "webm", "mks" -> true
        else -> false
    }
}

private fun findIsoLangEntry(code: String): IsoLangEntry? {
    val c = code.trim().lowercase()
    if (c.isEmpty()) return null
    return LLME_LANG_CATALOG.firstOrNull { it.c3 == c || it.c2 == c }
}

private fun convertIsoLangToStd(code: String, targetStd: Int): String {
    val c = code.trim().lowercase()
    if (c.isEmpty()) return if (targetStd == 3) "und" else ""
    val entry = findIsoLangEntry(c)
    if (entry != null) {
        return if (targetStd == 2) (entry.c2 ?: "") else entry.c3
    }
    return c.take(targetStd)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PrimaryTrackMetadataDialog(
    track: FfiTrackInfo,
    currentEdit: PrimaryTrackMetadataEdit?,
    effectiveContainer: String,
    onApply: (title: String, language: String, isDefault: Boolean, isForced: Boolean) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val isHindi = LocalConfiguration.current.locales[0]?.language == "hi"
    val allowIso2 = remember(effectiveContainer) { containerSupportsIso2(effectiveContainer) }

    val origTitle = track.title.trim()
    val origLang = track.language.trim().lowercase().ifBlank { "und" }

    val initialTitle = currentEdit?.title ?: origTitle
    val initialLangRaw = (currentEdit?.language ?: origLang).trim().lowercase()
    val initialStd = remember(track.streamIndex, allowIso2) {
        if (allowIso2 && initialLangRaw.length == 2) 2 else 3
    }
    val initialLang = remember(track.streamIndex, allowIso2) {
        if (initialStd == 3) convertIsoLangToStd(initialLangRaw, 3) else initialLangRaw
    }

    var title by remember(track.streamIndex) { mutableStateOf(initialTitle) }
    var langStd by remember(track.streamIndex, allowIso2) { mutableIntStateOf(initialStd) }
    var language by remember(track.streamIndex, allowIso2) { mutableStateOf(initialLang) }
    var langSearch by remember(track.streamIndex) { mutableStateOf("") }
    var isDefault by remember(track.streamIndex) { mutableStateOf(currentEdit?.isDefault ?: track.isDefault) }
    var isForced by remember(track.streamIndex) { mutableStateOf(currentEdit?.isForced ?: track.isForced) }

    val normDraftLang = language.trim().lowercase().ifBlank { if (langStd == 3) "und" else "" }
    val isDirty = title.trim() != origTitle ||
        normDraftLang != origLang ||
        isDefault != track.isDefault ||
        isForced != track.isForced ||
        currentEdit != null

    val quickLangs = remember(langStd) {
        LLME_LANG_CATALOG.filter { it.popular && (langStd == 3 || it.c2 != null) }
    }
    val filteredLangs = remember(langStd, langSearch) {
        val q = langSearch.trim().lowercase()
        LLME_LANG_CATALOG.filter { entry ->
            if (langStd == 2 && entry.c2 == null) return@filter false
            if (q.isEmpty()) return@filter true
            entry.en.lowercase().contains(q) ||
                entry.hi.lowercase().contains(q) ||
                entry.c3.contains(q) ||
                (entry.c2?.contains(q) == true)
        }
    }

    val kindTag = when (track.kind) {
        FfiTrackKind.VIDEO -> "VIDEO"
        FfiTrackKind.AUDIO -> "AUDIO"
        FfiTrackKind.SUBTITLE -> "SUBTITLE"
        else -> "TRACK"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .widthIn(max = 560.dp)
                .imePadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.meta_modal_title),
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "$kindTag #${track.streamIndex} · ${track.codecName.uppercase()}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cancel_btn),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Scrollable Body
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // 1. Track Title
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.ext_track_title_label),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = title,
                            onValueChange = { title = it },
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.meta_title_placeholder),
                                    fontSize = 13.sp
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    // 2. Language Section (ISO 639-2 / 639-1, lowercase)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.meta_lang_section_label),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            MetaStdPill(
                                label = stringResource(R.string.meta_std_3),
                                selected = langStd == 3,
                                enabled = true,
                                onClick = {
                                    if (langStd != 3) {
                                        langStd = 3
                                        language = convertIsoLangToStd(language, 3)
                                    }
                                }
                            )
                            MetaStdPill(
                                label = stringResource(R.string.meta_std_2),
                                selected = langStd == 2,
                                enabled = allowIso2,
                                onClick = {
                                    if (allowIso2 && langStd != 2) {
                                        langStd = 2
                                        language = convertIsoLangToStd(language, 2)
                                    }
                                }
                            )
                        }

                        Text(
                            text = if (allowIso2) {
                                stringResource(R.string.meta_std_auto_note_fmt, langStd)
                            } else {
                                stringResource(R.string.meta_std_mp4_note)
                            },
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = langSearch,
                                onValueChange = { langSearch = it },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Search,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                placeholder = {
                                    Text(
                                        text = stringResource(R.string.meta_lang_search_hint),
                                        fontSize = 12.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = language,
                                onValueChange = { raw ->
                                    language = raw.filter { it in 'a'..'z' || it in 'A'..'Z' }
                                        .lowercase()
                                        .take(langStd)
                                },
                                placeholder = {
                                    Text(
                                        text = if (langStd == 3) "und" else "en",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 13.sp
                                    )
                                },
                                singleLine = true,
                                textStyle = LocalTextStyle.current.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 13.5.sp
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.width(92.dp)
                            )
                        }

                        // Popular quick pills (lowercase code)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            quickLangs.forEach { entry ->
                                val code = if (langStd == 2) (entry.c2 ?: "") else entry.c3
                                val shortNm = if (isHindi) entry.hi else entry.en
                                val selected = language.equals(code, ignoreCase = true)
                                Surface(
                                    onClick = { language = code.lowercase() },
                                    shape = CircleShape,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.background,
                                    contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                    ),
                                    modifier = Modifier.height(30.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Text(
                                            text = shortNm,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1
                                        )
                                        Text(
                                            text = code.lowercase(),
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }

                        // Searchable language list box
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.background,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 64.dp, max = 168.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(4.dp)
                            ) {
                                if (filteredLangs.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.meta_lang_no_match),
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                } else {
                                    filteredLangs.forEach { entry ->
                                        val code = if (langStd == 2) (entry.c2 ?: "") else entry.c3
                                        val selected = language.equals(code, ignoreCase = true)
                                        val displayName = if (isHindi) "${entry.hi} (${entry.en})" else entry.en
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable { language = code.lowercase() }
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = displayName,
                                                fontSize = 12.5.sp,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                                            )
                                            Surface(
                                                shape = CircleShape,
                                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                                )
                                            ) {
                                                Text(
                                                    text = code.lowercase(),
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 11.sp,
                                                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 3. Default & Forced Flag Toggle Cards
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.ext_track_flags_label),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        MetaFlagToggleCard(
                            title = stringResource(R.string.flag_default),
                            description = stringResource(R.string.meta_default_desc),
                            checked = isDefault,
                            onToggle = { isDefault = !isDefault }
                        )
                        MetaFlagToggleCard(
                            title = stringResource(R.string.flag_forced),
                            description = stringResource(
                                if (track.kind == FfiTrackKind.SUBTITLE) R.string.meta_forced_sub_desc
                                else R.string.meta_forced_other_desc
                            ),
                            checked = isForced,
                            onToggle = { isForced = !isForced }
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Footer Actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(
                        onClick = {
                            title = origTitle
                            langStd = if (allowIso2 && origLang.length == 2) 2 else 3
                            language = if (langStd == 3) convertIsoLangToStd(origLang, 3) else origLang
                            isDefault = track.isDefault
                            isForced = track.isForced
                            onReset()
                        },
                        enabled = isDirty,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.meta_reset_btn),
                            fontSize = 12.5.sp,
                            maxLines = 1
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.cancel_btn),
                                fontSize = 12.5.sp
                            )
                        }
                        Button(
                            onClick = {
                                val finalLang = language.trim().lowercase()
                                    .ifBlank { "und" }
                                    .take(if (langStd == 2 && allowIso2) 2 else 3)
                                onApply(title.trim(), finalLang, isDefault, isForced)
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.meta_apply_btn),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetaStdPill(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.background,
        contentColor = when {
            !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
            selected -> MaterialTheme.colorScheme.onPrimary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        border = BorderStroke(
            1.dp,
            when {
                !enabled -> MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                selected -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.outline
            }
        ),
        modifier = Modifier.height(30.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 11.dp)
        ) {
            Text(
                text = label,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun MetaFlagToggleCard(
    title: String,
    description: String,
    checked: Boolean,
    onToggle: () -> Unit
) {
    Surface(
        onClick = onToggle,
        shape = RoundedCornerShape(14.dp),
        color = if (checked) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.background,
        border = BorderStroke(
            1.dp,
            if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = description,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = checked,
                onCheckedChange = { onToggle() }
            )
        }
    }
}
