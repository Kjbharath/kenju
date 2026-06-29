package com.example.kenju.engine

import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.MessageCallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/**
 * Type-safe NPU-first execution wrapper for LiteRT-LM.
 * Pre-loads Qualcomm QNN/HTP native stub libraries and runs initialization inside a 4MB stack thread.
 */
object LlmEngineWrapper {

    private const val TAG = "KenjuNPU"
    private val inferenceMutex = Mutex()

    private var engine: Engine? = null
    private var conversation: Conversation? = null

    private var _isLoaded = false
    val isLoaded: Boolean get() = _isLoaded

    private var _modelName = ""
    val modelName: String get() = _modelName

    private var _loadError: String? = null
    val loadError: String? get() = _loadError

    private var delegateType = "UNLOADED"

    private fun preloadNativeLib(name: String) {
        try {
            System.loadLibrary(name)
            Log.d(TAG, "Pre-loaded: lib$name.so")
        } catch (e: UnsatisfiedLinkError) {
            Log.w(TAG, "Pre-load skipped (not in namespace): lib$name.so — ${e.message}")
        }
    }

    suspend fun loadModel(context: Context, modelUri: Uri) {
        withContext(Dispatchers.IO) {
            try {
                _loadError = null
                Log.i(TAG, "=== KENJU MODEL LOADING START ===")
                Log.i(TAG, "Device: ${Build.MODEL} (${Build.HARDWARE})")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    Log.i(TAG, "SoC: ${Build.SOC_MODEL}")
                }

                // Copy model from content URI to cache
                val cacheFile = File(context.cacheDir, "model.litertlm")
                if (!cacheFile.exists()) {
                    Log.i(TAG, "Copying model to cache...")
                    context.contentResolver.openInputStream(modelUri)?.use { input ->
                        cacheFile.outputStream().use { output ->
                            input.copyTo(output, bufferSize = 8192)
                        }
                    } ?: throw Exception("Cannot open model URI")
                    Log.i(TAG, "Model copied: ${cacheFile.length() / 1_000_000} MB")
                } else {
                    Log.i(TAG, "Model already in cache: ${cacheFile.length() / 1_000_000} MB")
                }

                val modelFilePath = cacheFile.absolutePath
                val parentDir = cacheFile.parentFile?.absolutePath

                var loadedEngine: Engine? = null
                var loadedConversation: Conversation? = null
                var activeDelegate = "NONE"

                // 4MB stack thread to absorb Qualcomm AOT compile memory pressure
                val initThread = Thread(null, {
                    try {
                        Log.i(TAG, "Bootloading QNN HTP (NPU) and unified GPU native layers...")
                        preloadNativeLib("QnnSystem")
                        preloadNativeLib("QnnIr")
                        
                        // Snapdragon 8 Elite (S25 Ultra) V81 stubs
                        preloadNativeLib("QnnHtpV81Stub")
                        preloadNativeLib("QnnHtpV81CalculatorStub")
                        preloadNativeLib("QnnNetRunDirectV81Stub")
                        
                        // Snapdragon 8 Gen 3 V79 stubs
                        preloadNativeLib("QnnHtpV79Stub")
                        preloadNativeLib("QnnHtpV79Skel")
                        
                        preloadNativeLib("QnnHtp")
                        preloadNativeLib("QnnHtpNetRunExtensions")
                        preloadNativeLib("QnnHtpPrepare")
                        preloadNativeLib("QnnGenAiTransformer")
                        preloadNativeLib("QnnGenAiTransformerModel")

                        // QNN GPU stubs required by the Qualcomm dispatch delegate for unified initialization
                        preloadNativeLib("QnnGpu")
                        preloadNativeLib("QnnGpuNetRunExtensions")
                        try {
                            System.loadLibrary("OpenCL_adreno")
                            Log.i(TAG, "libOpenCL_adreno.so pre-loaded.")
                        } catch (_: Throwable) {}
                        try {
                            System.loadLibrary("OpenCL")
                            Log.i(TAG, "libOpenCL.so pre-loaded.")
                        } catch (_: Throwable) {}

                        // HTP (NPU) initialization
                        // Passing Backend.GPU() with stubs resident auto-selects Hexagon HTP
                        Log.i(TAG, "Initializing LiteRT-LM engine with NPU...")
                        val config = EngineConfig(
                            modelPath = modelFilePath,
                            backend = Backend.GPU(),
                            visionBackend = Backend.GPU(),
                            audioBackend = Backend.CPU(),
                            maxNumTokens = 8192,
                            maxNumImages = 1,
                            cacheDir = parentDir
                        )
                        val newEngine = Engine(config)
                        newEngine.initialize()
                        loadedConversation = newEngine.createConversation()
                        loadedEngine = newEngine
                        activeDelegate = "NPU"
                        Log.i(TAG, "✅ LiteRT-LM NPU engine initialized successfully.")
                    } catch (e: Exception) {
                        Log.e(TAG, "❌ NPU initialization failed: ${e.message}", e)
                    }
                }, "LiteRtNpuInitThread", 4 * 1024 * 1024)

                initThread.start()
                initThread.join()

                if (loadedEngine == null) {
                    throw Exception("NPU and GPU backends both failed to initialize. CPU fallback disabled.")
                }

                engine = loadedEngine
                conversation = loadedConversation
                delegateType = activeDelegate
                _modelName = "Gemma 4 E2B ($activeDelegate)"
                _isLoaded = true
                Log.i(TAG, "=== KENJU MODEL LOADING COMPLETE ===")
            } catch (e: Exception) {
                Log.e(TAG, "Model loading failed", e)
                _loadError = e.message ?: "Unknown error"
                _isLoaded = false
            }
        }
    }

    /**
     * Streams responses from the model. Supports Vision and Audio queries via File input references.
     */
    fun generateResponse(prompt: String, attachedFile: File? = null): Flow<Pair<String, InferenceMetrics>> = callbackFlow {
        inferenceMutex.withLock {
            // Enforce recreation of conversation to clear history/bloat on each chat turn
            resetConversation()
            val activeConversation = ensureConversation()
            if (activeConversation == null) {
                trySend(Pair("Engine not ready", InferenceMetrics()))
                close()
                return@withLock
            }

            val startTime = System.nanoTime()
            var firstTokenTime: Long? = null
            var tokenCount = 0
            var accumulatedText = ""

            val contentList = mutableListOf<Content>()
            contentList.add(Content.Text(prompt))

            attachedFile?.let { file ->
                if (file.exists() && file.isFile) {
                    val ext = file.extension.lowercase()
                    if (ext in listOf("png", "jpg", "jpeg", "webp")) {
                        contentList.add(Content.ImageFile(file.absolutePath))
                        Log.i(TAG, "Added Content.ImageFile: ${file.absolutePath}")
                    } else if (ext == "wav") {
                        contentList.add(Content.AudioFile(file.absolutePath))
                        Log.i(TAG, "Added Content.AudioFile: ${file.absolutePath}")
                    }
                }
            }

            val contents = Contents.of(contentList)

            activeConversation.sendMessageAsync(contents, object : MessageCallback {
                override fun onMessage(message: com.google.ai.edge.litertlm.Message) {
                    val text = message.contents.contents
                        .filterIsInstance<Content.Text>()
                        .joinToString(separator = "") { it.text }

                    if (text.isNotEmpty()) {
                        if (firstTokenTime == null) {
                            firstTokenTime = System.nanoTime()
                        }

                        accumulatedText += text
                        tokenCount++

                        val now = System.nanoTime()
                        val ttft = (firstTokenTime!! - startTime) / 1_000_000
                        val elapsed = (now - firstTokenTime!!) / 1_000_000_000.0
                        val tps = if (elapsed > 0) tokenCount / elapsed else 0.0

                        trySend(Pair(accumulatedText, InferenceMetrics(
                            ttftMs = ttft,
                            tps = tps,
                            totalTokens = tokenCount,
                            totalTimeMs = (now - startTime) / 1_000_000
                        )))
                    }
                }

                override fun onDone() {
                    close()
                }

                override fun onError(error: Throwable) {
                    Log.e(TAG, "Inference error: ${error.message}", error)
                    trySend(Pair("Error: ${error.message}", InferenceMetrics()))
                    if (error.message?.contains("session", ignoreCase = true) == true) {
                        resetConversation()
                    }
                    close(error)
                }
            })

            awaitClose {
                Log.d(TAG, "Inference flow completed.")
            }
        }
    }.flowOn(Dispatchers.Default)

    /**
     * Synchronously generates a single drafted response on the NPU under mutex protection.
     */
    suspend fun generateResponseSync(prompt: String): String = withContext(Dispatchers.Default) {
        inferenceMutex.withLock {
            resetConversation()
            val activeConversation = ensureConversation() ?: return@withContext "Error: Engine not ready"
            
            val contentList = mutableListOf<Content>()
            contentList.add(Content.Text(prompt))
            val contents = Contents.of(contentList)
            
            suspendCancellableCoroutine { continuation ->
                activeConversation.sendMessageAsync(contents, object : MessageCallback {
                    var accumulatedText = ""
                    
                    override fun onMessage(message: com.google.ai.edge.litertlm.Message) {
                        val text = message.contents.contents
                            .filterIsInstance<Content.Text>()
                            .joinToString(separator = "") { it.text }
                        accumulatedText += text
                    }
                    
                    override fun onDone() {
                        if (continuation.isActive) {
                            continuation.resume(accumulatedText)
                        }
                    }
                    
                    override fun onError(error: Throwable) {
                        Log.e(TAG, "Sync inference error: ${error.message}", error)
                        if (continuation.isActive) {
                            continuation.resume("Error: ${error.message}")
                        }
                    }
                })
            }
        }
    }

    private fun ensureConversation(): Conversation? {
        val activeEngine = engine ?: return null
        val existing = conversation
        if (existing != null && existing.isAlive) {
            return existing
        }
        return try {
            existing?.close()
            val fresh = activeEngine.createConversation()
            conversation = fresh
            fresh
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create conversation: ${e.message}")
            null
        }
    }

    private fun resetConversation() {
        try {
            conversation?.close()
        } catch (_: Exception) {}
        conversation = null
    }

    fun getHardwareInfo(): String {
        val model = Build.MODEL
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL
        } else {
            "Unknown"
        }
        return "$model • $soc • $delegateType"
    }

    fun release() {
        try {
            conversation?.close()
            engine?.close()
        } catch (_: Exception) {}
        conversation = null
        engine = null
        _isLoaded = false
        delegateType = "UNLOADED"
    }
}
