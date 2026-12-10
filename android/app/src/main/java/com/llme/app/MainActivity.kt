package com.llme.app

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import com.llme.app.ui.LlmeApp
import com.llme.app.ui.LlmeViewModel

class MainActivity : AppCompatActivity() {
    private val viewModel: LlmeViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            LlmeApp(viewModel = viewModel)
        }
    }
}
