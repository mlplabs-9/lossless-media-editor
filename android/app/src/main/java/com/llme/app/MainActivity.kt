package com.llme.app

import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFFF6F7F9)) {
                    M2BridgeVerifyScreen()
                }
            }
        }
    }
}

@Composable
private fun M2BridgeVerifyScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"

    val engineStatus = remember {
        runCatching { LlmeNative.engineVersion() }
            .fold(
                onSuccess = { "OK: $it" to true },
                onFailure = { "LOAD ERROR: ${it.message ?: it::class.simpleName}" to false }
            )
    }

    var isProbing by remember { mutableStateOf(false) }
    var probeOutput by remember { mutableStateOf<String?>(null) }
    var probeError by remember { mutableStateOf<String?>(null) }

    fun queryDisplayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx) ?: "media_file"
            }
        }
        return uri.lastPathSegment ?: "media_file"
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        isProbing = true
        probeError = null
        probeOutput = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = queryDisplayName(uri)
                    val t0 = System.nanoTime()
                    val pfd = context.contentResolver.openFileDescriptor(uri, "r")
                        ?: error("System returned null File Descriptor")
                    pfd.use { fdObj ->
                        val info = LlmeNative.inspectFd(fdObj.fd, name)
                        val ms = (System.nanoTime() - t0) / 1_000_000.0
                        val report = LlmeNative.formatReport(info, null, true)
                        "Probed via Zero-Cache FD in %.1f ms\n\n%s".format(ms, report)
                    }
                }
            }
            isProbing = false
            result.onSuccess { probeOutput = it }
            result.onFailure { probeError = it.message ?: it.toString() }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            modifier = Modifier
                .widthIn(max = 620.dp)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .padding(22.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    Text("LLME", color = Color.White, fontWeight = FontWeight.Black, fontSize = 18.sp)
                }
                Text("Lossless Media Editor", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Color(0xFF14171C))
                Text(
                    text = "v0.1.0-alpha.2 · M2 UniFFI Bridge Verify",
                    fontSize = 13.sp,
                    color = if (engineStatus.second) Color(0xFF146C2E) else Color(0xFFB3261E),
                    fontWeight = FontWeight.SemiBold
                )
                HorizontalDivider(color = Color(0xFFE6E9EF))
                Text(
                    text = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ABI: $primaryAbi",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = Color(0xFF535A66)
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (engineStatus.second) Color(0xFFEBF7EE) else Color(0xFFFCEEEE),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Rust Core: ${engineStatus.first}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.5.sp,
                        color = if (engineStatus.second) Color(0xFF146C2E) else Color(0xFFB3261E),
                        modifier = Modifier.padding(12.dp)
                    )
                }

                Button(
                    onClick = { picker.launch(arrayOf("video/*", "audio/*", "application/octet-stream", "*/*")) },
                    enabled = engineStatus.second && !isProbing,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF14171C)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (isProbing) "Inspecting FD..." else "Test Real Media File (Zero-Cache FD)")
                }

                probeError?.let { err ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFFFCEEEE),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(err, color = Color(0xFFB3261E), fontSize = 12.5.sp, modifier = Modifier.padding(12.dp))
                    }
                }

                probeOutput?.let { out ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFFF3F4F7),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = out,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            color = Color(0xFF14171C),
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }
    }
}
