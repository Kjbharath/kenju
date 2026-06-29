package com.example.kenju.viewmodel

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.kenju.data.ChatDatabase
import com.example.kenju.data.ContactProfile
import com.example.kenju.data.CachedMessage
import com.example.kenju.util.ChatExportParser
import com.example.kenju.engine.InferenceMetrics
import com.example.kenju.engine.LlmEngineWrapper
import com.example.kenju.media.AudioHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

/**
 * Represents a single message in the chat.
 */
data class ChatMessage(
    val id: Long = System.currentTimeMillis(),
    val text: String,
    val isUser: Boolean,
    val imageUri: Uri? = null,
    val audioPath: String? = null,
    val metrics: InferenceMetrics? = null
)

/**
 * UI state for the chat screen.
 */
data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val isModelLoaded: Boolean = false,
    val isLoading: Boolean = false,
    val isGenerating: Boolean = false,
    val isRecording: Boolean = false,
    val modelName: String = "Not loaded",
    val loadError: String? = null,
    val hardwareInfo: String = "",
    val currentMetrics: InferenceMetrics? = null,
    val pendingImageUri: Uri? = null,
    val isNotificationListenerEnabled: Boolean = false
)

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "KenjuViewModel"
    }

    private val engine = LlmEngineWrapper
    private val audioHelper = AudioHelper(application)
    private val chatDao = ChatDatabase.getDatabase(application).chatDao()

    private val _uiState = MutableStateFlow(ChatUiState(
        hardwareInfo = engine.getHardwareInfo()
    ))
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    val contactProfiles: StateFlow<List<ContactProfile>> = chatDao.getAllProfilesFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        checkPermissions()
    }

    // Attached image/audio for the next query
    private var pendingImageFile: File? = null
    private var pendingAudioFile: File? = null

    fun loadModel(uri: Uri) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, loadError = null)
            engine.loadModel(getApplication(), uri)
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                isModelLoaded = engine.isLoaded,
                modelName = engine.modelName,
                loadError = engine.loadError,
                hardwareInfo = engine.getHardwareInfo()
            )
        }
    }

    fun attachImage(uri: Uri) {
        _uiState.value = _uiState.value.copy(pendingImageUri = uri)
        // Copy image from uri to cache file so LiteRT-LM can access it via direct filepath
        viewModelScope.launch {
            try {
                val cacheFile = File(getApplication<Application>().cacheDir, "input_image.jpg")
                getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                    cacheFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                pendingImageFile = cacheFile
                Log.i(TAG, "Copied attached image Uri to cache file: ${cacheFile.absolutePath}")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to copy attached image to cache file: ${e.message}")
                pendingImageFile = null
            }
        }
    }

    fun clearAttachedImage() {
        pendingImageFile = null
        _uiState.value = _uiState.value.copy(pendingImageUri = null)
    }

    fun sendMessage(text: String) {
        if (text.isBlank() && pendingImageFile == null && pendingAudioFile == null) return

        val userMessage = ChatMessage(
            text = text,
            isUser = true,
            imageUri = _uiState.value.pendingImageUri,
            audioPath = pendingAudioFile?.absolutePath
        )

        // Capture files for query execution and clear active selections
        val queryFile = pendingImageFile ?: pendingAudioFile
        clearAttachedImage()
        pendingAudioFile = null

        _uiState.value = _uiState.value.copy(
            messages = _uiState.value.messages + userMessage,
            isGenerating = true,
            currentMetrics = null
        )

        viewModelScope.launch {
            val aiMessageId = System.currentTimeMillis()
            engine.generateResponse(text, queryFile).collect { (responseText, metrics) ->
                val aiMessage = ChatMessage(
                    id = aiMessageId,
                    text = responseText,
                    isUser = false,
                    metrics = metrics
                )

                // Replace the AI message in the list (streaming update)
                val messages = _uiState.value.messages.toMutableList()
                val existingIndex = messages.indexOfFirst { it.id == aiMessageId }
                if (existingIndex >= 0) {
                    messages[existingIndex] = aiMessage
                } else {
                    messages.add(aiMessage)
                }

                _uiState.value = _uiState.value.copy(
                    messages = messages,
                    currentMetrics = metrics
                )
            }

            _uiState.value = _uiState.value.copy(isGenerating = false)
        }
    }

    fun toggleRecording() {
        if (audioHelper.isRecordingActive) {
            val path = audioHelper.stopRecording()
            _uiState.value = _uiState.value.copy(isRecording = false)
            if (path != null) {
                val file = File(path)
                pendingAudioFile = file
                
                // For audio query, trigger inference with standard text context
                sendMessage("🎤 Listen to this voice message and transcribe/respond:")
            }
        } else {
            audioHelper.startRecording()
            _uiState.value = _uiState.value.copy(isRecording = true)
        }
    }

    fun playAudio(path: String) {
        audioHelper.play(path)
    }

    fun checkPermissions() {
        val cn = android.content.ComponentName(getApplication(), com.example.kenju.service.WhatsappAgentService::class.java)
        val flat = android.provider.Settings.Secure.getString(
            getApplication<Application>().contentResolver,
            "enabled_notification_listeners"
        )
        val enabled = flat != null && flat.contains(cn.flattenToString())
        _uiState.value = _uiState.value.copy(
            isNotificationListenerEnabled = enabled
        )
    }

    fun saveContactProfile(name: String, relationship: String, customRules: String) {
        viewModelScope.launch {
            chatDao.insertProfile(ContactProfile(name, relationship, customRules))
        }
    }

    fun deleteContactProfile(profile: ContactProfile) {
        viewModelScope.launch {
            chatDao.deleteProfile(profile)
            chatDao.deleteMessagesForContact(profile.name)
        }
    }

    fun importChatHistory(uri: Uri, contactName: String, onComplete: (Boolean, Int) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val contentResolver = getApplication<Application>().contentResolver
                contentResolver.openInputStream(uri)?.use { inputStream ->
                    val parsedMessages = ChatExportParser.parse(inputStream, contactName)
                    if (parsedMessages.isNotEmpty()) {
                        chatDao.bulkInsertMessages(parsedMessages)
                        // Create profile if none exists
                        val existing = chatDao.getProfile(contactName)
                        if (existing == null) {
                            chatDao.insertProfile(ContactProfile(contactName, "Friend", "Be brief and casual"))
                        }
                        onComplete(true, parsedMessages.size)
                    } else {
                        onComplete(false, 0)
                    }
                } ?: onComplete(false, 0)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to import chat history: ${e.message}", e)
                onComplete(false, 0)
            }
        }
    }

    fun getCachedMessages(contactName: String, onResult: (List<CachedMessage>) -> Unit) {
        viewModelScope.launch {
            val list = chatDao.getRecentMessages(contactName, 50)
            onResult(list.reversed()) // Return oldest first for chronological viewing
        }
    }

    override fun onCleared() {
        super.onCleared()
        engine.release()
        audioHelper.release()
    }
}
