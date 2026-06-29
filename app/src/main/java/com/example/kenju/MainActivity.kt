package com.example.kenju

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.kenju.theme.DarkBackground
import com.example.kenju.theme.KenjuTheme
import com.example.kenju.ui.ChatScreen
import com.example.kenju.viewmodel.ChatViewModel

class MainActivity : ComponentActivity() {

    private val requestPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* handle granted permissions */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Request audio and notifications permissions early
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        requestPermissions.launch(perms.toTypedArray())

        enableEdgeToEdge()
        setContent {
            KenjuTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = DarkBackground
                ) {
                    val viewModel: ChatViewModel = viewModel()
                    val uiState by viewModel.uiState.collectAsState()

                    // Re-check permissions when the activity is resumed from settings
                    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                        viewModel.checkPermissions()
                    }

                    LaunchedEffect(uiState.isModelLoaded) {
                        if (!uiState.isModelLoaded && !uiState.isLoading) {
                            val downloadDir = android.os.Environment.getExternalStoragePublicDirectory(
                                android.os.Environment.DIRECTORY_DOWNLOADS
                            )
                            val candidates = listOf(
                                java.io.File(downloadDir, "gemma-4-E2B-it.litertlm"),
                                java.io.File("/storage/emulated/0/Android/data/com.google.ai.edge.gallery/files/Gemma_4_E2B_it/6e5c4f1e395deb959c494953478fa5cec4b8008f/gemma-4-E2B-it.litertlm"),
                                java.io.File("/sdcard/Download/gemma-4-E2B-it.litertlm")
                            )
                            val modelFile = candidates.firstOrNull { it.exists() && it.isFile }
                            if (modelFile != null) {
                                viewModel.loadModel(android.net.Uri.fromFile(modelFile))
                            }
                        }
                    }

                    ChatScreen(
                        viewModel = viewModel,
                        uiState = uiState,
                        onSendMessage = { viewModel.sendMessage(it) },
                        onAttachImage = { viewModel.attachImage(it) },
                        onClearImage = { viewModel.clearAttachedImage() },
                        onToggleRecording = { viewModel.toggleRecording() },
                        onPlayAudio = { viewModel.playAudio(it) },
                        onLoadModel = { viewModel.loadModel(it) },
                        pendingImageUri = uiState.pendingImageUri
                    )
                }
            }
        }
    }
}
