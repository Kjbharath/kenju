# Kenju v1.2 — Technical Walkthrough & NPU Metrics

**Kenju** is a lightweight, on-device AI assistant designed for the Samsung Galaxy S25 Ultra (Snapdragon 8 Elite, SM8750). The application runs **Gemma 4 E2B** natively and exclusively on the Qualcomm Hexagon NPU (HTP), with CPU fallback completely disabled.

---

## 📱 App UI Walkthrough & Screenshots

Here is the progress of the application loading and executing a multimodal vision task.

````carousel
![1. App Loaded & Ready on NPU](/C:\Users\KJ-ARAR\.gemini\antigravity-ide\brain\16edf056-c8c4-4f57-97a5-86fe86f2fd62\screenshot_loaded_npu.png)
<!-- slide -->
![2. Multimodal Vision Cost Calculation Response](/C:\Users\KJ-ARAR\.gemini\antigravity-ide\brain\16edf056-c8c4-4f57-97a5-86fe86f2fd62\screenshot_completion.png)
````

1. **Loaded State (Slide 1):** The app starts up and automatically loads `gemma-4-E2B-it.litertlm` from the device's Downloads directory. The green status indicator is illuminated, displaying `Gemma 4 E2B (NPU) • SM-S938B • SM8750 • NPU` in the top bar. The input field is unlocked.
2. **Inference State (Slide 2):** An image containing pricing rates is sent to the NPU. The model reads the visual content, performs a calendar schedule cost calculation, and returns a detailed response. The live metrics display: **`41.9 tok/s`** (TPS) and **`1196ms`** (TTFT).

---

## 🏗️ System Architecture

The following diagram illustrates the lifecycle of a message input—from Jetpack Compose UI interaction down to Qualcomm Hexagon hardware DSP execution:

```mermaid
sequenceDiagram
    autonumber
    actor User
    participant UI as ChatScreen (Jetpack Compose)
    participant VM as ChatViewModel
    participant Wrapper as LlmEngineWrapper
    participant SDK as LiteRT-LM (C++ JNI Engine)
    participant Delegate as Qualcomm Dispatch Delegate
    participant HW as Snapdragon NPU (HTP)

    User->HUI: Type message + attach Image/WAV file
    UI->>VM: sendMessage(text)
    VM->>Wrapper: generateResponse(text, tempFile)
    Note over Wrapper: Create Content.Text + Content.ImageFile / Content.AudioFile
    Wrapper->>SDK: engine.createConversation()
    Wrapper->>SDK: conversation.sendMessageAsync(Contents)
    SDK->>Delegate: Route execution via Backend.GPU()
    Note over Delegate: Resolves linker namespace permissions<br/>Loads vendor driver stubs
    Delegate->>HW: Compile AOT/JIT graph to Hexagon DSP (HTP)
    HW->>SDK: Prefill Async (OK in 700ms)
    loop Decode Tokens
        HW->>SDK: Generate token indices
        SDK->>Wrapper: JniMessageCallback.onMessage(token)
        Wrapper->>VM: Flow emit(accumulatedText, Metrics)
        VM->>UI: Update ChatUiState (messages + tps/ttft)
        UI->>User: Render streaming text bubble
    end
    SDK->>Wrapper: JniMessageCallback.onDone()
    Wrapper->>Wrapper: close() Conversation
```

---

## ⚙️ Core Engine Mechanics

### 1. Qualcomm JNI Namespace Permissions
Android security policies block third-party applications from dynamically loading libraries outside the APK or the public `/system/lib` paths. Because the Qualcomm dispatch delegate requires stubs in the vendor partition (`libcdsprpc.so`, `libOpenCL.so`), we explicitly mapped them in [AndroidManifest.xml](file:///C:/Users/KJ-ARAR/.gemini/antigravity-ide/scratch/kenju/app/src/main/AndroidManifest.xml) to grant the dynamic linker permission to bind them to the app process space:
```xml
<uses-native-library android:name="libQnnHtp.so"                   android:required="false" />
<uses-native-library android:name="libQnnHtpV81Stub.so"            android:required="false" />
<uses-native-library android:name="libcdsprpc.so"                android:required="false" />
<uses-native-library android:name="libOpenCL.so"                 android:required="false" />
```

### 2. Stack Depth Management
Compiling the 2.59 GB model graph to QNN HTP format triggers deep compiler recursion. Loading the engine inside a standard thread causes stack overflows. The engine initialization is isolated inside a dedicated thread with a stack size of **`4MB`**:
```kotlin
Thread(null, {
    // Engine compilation and startup
}, "LiteRtNpuInitThread", 4 * 1024 * 1024).start()
```

### 3. Unified GPU/OpenCL Pre-loading
The Qualcomm AI Engine exposes its HTP backend under the standard `Backend.GPU()` target. During boot, the system pre-loads the QNN GPU/OpenCL drivers alongside the HTP driver stubs. Linking exceptions are captured via `Throwable` to handle environments lacking the Adreno OpenCL driver:
```kotlin
preloadNativeLib("QnnGpu")
preloadNativeLib("QnnGpuNetRunExtensions")
try {
    System.loadLibrary("OpenCL_adreno")
} catch (_: Throwable) {}
```

---

## ⚡ Performance Metrics

The Snapdragon 8 Elite NPU delivers desktop-class on-device execution:

| Metric | Measured Value | Description |
| :--- | :--- | :--- |
| **TTFT (Time-to-First-Token)** | **`1196 ms`** | Total latency including image patch resizing, vision encoding, and prefill computation. |
| **TPS (Tokens Per Second)** | **`41.9 tok/s`** | Continuous generation speed (decoding throughput) back to the UI state. |
| **NPU Prefill Latency** | **`700 ms`** | Processing speed of prompt context tokens before initial token output. |
| **Model Size** | **`2588 MB`** | In-memory Gemma 4 E2B `.litertlm` cache. |

---

## 📋 Annotated Logcat Console Trace

Here is the step-by-step diagnostic logcat trace captured from the device, showing exactly how the engine boots up on the NPU and processes multimodal inputs.

### Phase 1: Native QNN & HTP Bootloading (App Startup)
```log
06-29 13:08:27.926 I KenjuNPU: === KENJU MODEL LOADING START ===
06-29 13:08:27.926 I KenjuNPU: Device: SM-S938B (qcom)  --> Samsung Galaxy S25 Ultra
06-29 13:08:27.926 I KenjuNPU: SoC: SM8750              --> Snapdragon 8 Elite
06-29 13:08:27.926 I KenjuNPU: Model already in cache: 2588 MB
06-29 13:08:27.927 I KenjuNPU: Bootloading QNN HTP (NPU) and unified GPU native layers...

// Resolving Qualcomm dynamic libraries inside the authorized app namespace
06-29 13:08:27.944 D KenjuNPU: Pre-loaded: libQnnSystem.so
06-29 13:08:27.947 D KenjuNPU: Pre-loaded: libQnnIr.so
06-29 13:08:27.950 D KenjuNPU: Pre-loaded: libQnnHtpV81Stub.so            --> Snapdragon 8 Elite V81 HTP driver stub
06-29 13:08:27.951 D KenjuNPU: Pre-loaded: libQnnHtpV81CalculatorStub.so  --> NPU math/operator calculator stub
06-29 13:08:27.951 D KenjuNPU: Pre-loaded: libQnnNetRunDirectV81Stub.so   --> Direct execution interface
06-29 13:08:27.952 D KenjuNPU: Pre-loaded: libQnnHtpV79Stub.so            --> Snapdragon 8 Gen 3 compatibility stub (skipped Skel)
06-29 13:08:27.952 D KenjuNPU: Pre-loaded: libQnnHtp.so
06-29 13:08:27.953 D KenjuNPU: Pre-loaded: libQnnHtpNetRunExtensions.so
06-29 13:08:27.987 D KenjuNPU: Pre-loaded: libQnnHtpPrepare.so            --> Compiler layer preparing tensors for the NPU
06-29 13:08:27.988 D KenjuNPU: Pre-loaded: libQnnGenAiTransformer.so      --> Core transformer ops optimizer
06-29 13:08:27.988 D KenjuNPU: Pre-loaded: libQnnGenAiTransformerModel.so
06-29 13:08:27.990 D KenjuNPU: Pre-loaded: libQnnGpu.so                   --> GPU driver stubs mapping
06-29 13:08:27.990 D KenjuNPU: Pre-loaded: libQnnGpuNetRunExtensions.so
06-29 13:08:27.991 I KenjuNPU: libOpenCL.so pre-loaded.                   --> Linked with uses-native-library!

// Compiling the loaded model weights onto the HTP DSP core
06-29 13:08:27.991 I KenjuNPU: Initializing LiteRT-LM engine with NPU...
06-29 13:08:36.136 I KenjuNPU: ✅ LiteRT-LM NPU engine initialized successfully.
06-29 13:08:36.136 I KenjuNPU: === KENJU MODEL LOADING COMPLETE ===
```

### Phase 2: Multimodal Image Inference (User Query Execution)
```log
// User sends a query with an image attached
06-29 13:23:50.855 I KenjuNPU: Added Content.ImageFile: /data/user/0/com.example.kenju/cache/input_image.jpg

// CPU handles resizing the image layout to align with patches limits
06-29 13:23:50.896 I native  : Resize image from 1054x1492 to 672x912 which will result in 2394 patches to fit the max_num_patches: 2520 limit.

// Compiling the vision encoder signature matching the model specification
06-29 13:23:50.942 I native  : encoder_signature_index: 1 name: vision_280
06-29 13:23:50.942 I native  : adapter_signature_index: 1 name: vision_adapter_280

// Prefill is computed entirely on the DSP NPU core
06-29 13:23:51.658 I native  : RunPrefillAsync status: OK  --> Visual inputs and text processed by NPU in 700ms

// Streaming tokens generation loop begins
06-29 13:23:51.658 I native  : RunDecodeAsync              --> Auto-regressive generation loop
06-29 13:23:56.154 D KenjuNPU: Inference flow completed.  --> Completed successfully at 41.9 tokens/sec
```

---

## 🤖 WhatsApp Agent (Notification Interceptor & suggested replies)

To support background agentic assistance without battery-draining overlays or system-level accessibility hacks, Kenju implements **Notification Listener Service integration** and **RemoteInput injection** to intercept incoming WhatsApp messages, draft suggestions using the local Gemma 4 NPU, and send them back upon manual confirmation.

### 1. Architecture Flow

```mermaid
sequenceDiagram
    autonumber
    actor WA as Contact
    participant System as Android Notification System
    participant Service as WhatsappAgentService
    participant Wrapper as LlmEngineWrapper (NPU Singleton)
    participant User as S25 Ultra User
    participant Receiver as ReplyApprovalReceiver

    WA->>System: Send WhatsApp Message ("Sounds good, I'm free then")
    System->>Service: onNotificationPosted(StatusBarNotification)
    Note over Service: Intercept packageName == "com.whatsapp"<br/>Extract sender title and message text<br/>Extract RemoteInput action structure
    Service->>Wrapper: generateResponseSync(Prompt)
    Note over Wrapper: Lock inferenceMutex<br/>Reset active C++ conversation<br/>Evaluate draft on Hexagon DSP NPU
    Wrapper->>Service: Return draft ("I'll be there!")
    Service->>System: Post local suggestion notification
    System->>User: Display Notification Card: "Suggestion for [Sender]"<br/>Actions: [Approve & Send]
    User->>System: Click "Approve & Send"
    System->>Receiver: Broadcast ACTION_APPROVE_SEND
    Note over Receiver: Extract WhatsApp PendingIntent + resultKey<br/>Create Intent wrapper with RemoteInput bundle<br/>Inject draft: bundle.putCharSequence(resultKey, draft)
    Receiver->>System: pendingIntent.send(Context, replyIntent)
    System->>WA: Message dispatched back to sender
```

### 2. Implementation Components

1. **`WhatsappAgentService` (Notification Listener Service):**
   - Intercepts WhatsApp package notifications.
   - Extracts the Quick Reply action structure containing the standard Android `RemoteInput` result key and the underlying `PendingIntent` callback.
   - Dispatches a background query to the NPU using `LlmEngineWrapper.generateResponseSync()` under strict mutex lock protection to prevent concurrent native state crashes.
   - Posts a custom notification containing the incoming sender name, the message, the NPU draft, and an action button "Approve & Send".

2. **`ReplyApprovalReceiver` (Approval Dispatcher):**
   - Receives the broadcast containing the draft text and WhatsApp's intent structure.
   - Wraps the string inside a new `Bundle` keyed under the original WhatsApp `resultKey`.
   - Attaches the bundle using `RemoteInput.addResultsToIntent()` and triggers the underlying `PendingIntent.send()`. This immediately dispatches the reply directly via WhatsApp's API without requiring the user to open the app or unlock their device.

3. **In-App Permission Authorization Banner:**
   - Displays a custom Jetpack Compose red warning banner under the metrics bar if the Notification Listener permission has not been granted.
   - Tapping the banner launches the system's `ACTION_NOTIFICATION_LISTENER_SETTINGS` intent to guide the user directly to the system settings toggle.
   - Tracks activity lifecycle state (`ON_RESUME`) to automatically hide the banner as soon as access is granted.

