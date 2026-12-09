package com.llme.app

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFFF6F7F9)) {
                    PipelineVerifyScreen()
                }
            }
        }
    }
}

@Composable
private fun PipelineVerifyScreen() {
    val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
    Box(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
            modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier.size(68.dp).clip(RoundedCornerShape(16.dp)).background(Color.Black),
                    contentAlignment = Alignment.Center
                ) {
                    Text("LLME", color = Color.White, fontWeight = FontWeight.Black, fontSize = 19.sp)
                }
                Text("Lossless Media Editor", fontWeight = FontWeight.Bold, fontSize = 20.sp, color = Color(0xFF14171C))
                Text("v0.1.0-alpha.1 · M0 Pipeline Verified", fontSize = 13.sp, color = Color(0xFF146C2E), fontWeight = FontWeight.SemiBold)
                HorizontalDivider(color = Color(0xFFE6E9EF))
                Text(
                    text = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ABI: $primaryAbi",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.5.sp,
                    color = Color(0xFF535A66)
                )
            }
        }
    }
}
