# Kenju 📱 — On-Device NPU Assistant & WhatsApp Agent

[![Platform](https://img.shields.io/badge/Platform-Android%2012+-green.svg)](https://developer.android.com/)
[![Processor](https://img.shields.io/badge/Processor-Snapdragon%208%20Elite-blue.svg)](https://www.qualcomm.com/)
[![NPU Backend](https://img.shields.io/badge/NPU-Hexagon%20HTP-orange.svg)](https://www.qualcomm.com/products/features/artificial-intelligence)
[![Model](https://img.shields.io/badge/Model-Gemma%204%20E2B-purple.svg)](https://ai.google.dev/gemma)

**Kenju** is a production-grade, local-first mobile application optimized for the **Samsung Galaxy S25 Ultra** (Snapdragon 8 Elite / SM8750). It deploys Google's **Gemma 4 E2B** model exclusively on the Qualcomm Hexagon HTP (NPU) with CPU fallback completely disabled, achieving desktop-class token-generation throughput and sub-second prefill latency directly on-device.

Beyond basic chat, Kenju features a background **WhatsApp Auto-Drafting Agent** that intercepts messages, generates local suggestions, and replies with one tap via Android's notification pipeline.

---

## ✨ Key Features

- ⚡ **HTP NPU Acceleration:** Fully accelerated native Gemma inference utilizing the Snapdragon 8 Elite's Hexagon DSP with a decoding throughput of **41.9 tokens/sec**.
- 👁️ **Local Multimodal Vision:** Direct image inputs processed locally. Auto-scales images to fit within the NPU's patch limits, enabling instant text/image correlation (e.g., invoice calculations, schedule parsing).
- 🎙️ **On-Device Audio Inference:** Records high-fidelity 16kHz mono WAV audio samples via PCM, feeding them straight to the local model.
- 🤖 **WhatsApp Assistant (Notification Interceptor + RemoteInput Dispatch):** 
  - Listens to incoming WhatsApp notifications.
  - Generates context-aware draft suggestions on the NPU asynchronously using a thread-safe mutex singleton wrapper.
  - Exposes an **"Approve & Send"** quick-action notification card that injects the draft directly back into the WhatsApp notification's `RemoteInput` callback.
  - **Loop-back Prevention:** Smart detection of self-replies to prevent the agent from suggesting responses to your own sent messages.
- 🗄️ **Local Database & Context History:** Integrates a local SQLite database (Room DB) to store conversational history. The WhatsApp assistant reads up to the last 15 messages for rich context before generating a response draft.
- ⚙️ **Custom Tone Profiles & Settings:**
  - A settings pane with a 2x2 grid for selecting custom relationships (e.g., *Friend*, *Family*, *Manager*, *Professional*).
  - Customizable system prompt rules per-contact to tailor the agent's tone.
  - Import/backup utility that parses raw WhatsApp text exports (`.txt` files) using a robust regex engine with multiline support, populating the local database instantly.
- 🎨 **Jetpack Compose UI:** Material 3 dark-themed chat interface with real-time hardware status metrics (TTFT, TPS, Token Count), an animated loading bar for NPU model initialization, and a settings dialog.

---

## 🏗️ System Architecture

Kenju routes incoming inputs (Text, Images, Audio) and background service triggers down to the Hexagon NPU using a thread-safe Singleton model engine.

```mermaid
sequenceDiagram
    autonumber
    actor User
    participant UI as ChatScreen (Compose)
    participant VM as ChatViewModel
    participant Service as WhatsappAgentService
    participant Wrapper as LlmEngineWrapper (Singleton)
    participant LiteRT as LiteRT-LM (JNI Runtime)
    participant HTP as Hexagon HTP NPU

    alt Interactive Mode
        User->>UI: Type message / Attach image or WAV
        UI->>VM: sendMessage()
        VM->>Wrapper: generateResponse(prompt)
    else Background Agent Mode
        actor Contact as WhatsApp Contact
        Contact->>Service: Send Message
        Note over Service: Intercept com.whatsapp notification<br/>Extract remote replies + sender info
        Service->>Wrapper: generateResponseSync(prompt)
    end

    activate Wrapper
    Note over Wrapper: Acquire inferenceMutex Lock
    Wrapper->>LiteRT: Create fresh Conversation context
    Wrapper->>LiteRT: sendMessageAsync(Contents)
    LiteRT->>HTP: Direct QNN HTP hardware execution
    HTP-->>LiteRT: Streaming token indexes
    deactivate Wrapper

    alt Interactive Mode
        LiteRT-->>VM: Streaming Flow
        VM-->>UI: Update ChatUiState
        UI-->>User: Streaming Chat Bubbles
    else Background Agent Mode
        LiteRT-->>Service: Return final draft text
        Service->>User: Post Local Notification Card with "Approve & Send"
        User->>User: Click "Approve & Send"
        Note over User: Triggers ReplyApprovalReceiver<br/>Injects draft into RemoteInput Bundle
        User->>Contact: Dispatched directly to WhatsApp
    end
```

---

## ⚡ Performance & Hardware Metrics

Measured on a retail **Samsung Galaxy S25 Ultra** (SM-S938B, Snapdragon 8 Elite SoC):

| Metric | Measured Value | Technical Context |
| :--- | :--- | :--- |
| **TTFT (Time-To-First-Token)** | **`1196 ms`** | Total latency for image resizing, patch tokenization, and NPU prefill stage. |
| **TPS (Tokens Per Second)** | **`41.9 tok/s`** | Continuous auto-regressive decoding throughput back to UI. |
| **NPU Prefill Latency** | **`700 ms`** | Speed of processing prompt context tokens on Hexagon DSP. |
| **Model Size** | **`2588 MB`** | Google Gemma 4 E2B in-memory cache format. |
| **Compilation Memory Alloc** | **`2.6 GB`** | Initialized via a dedicated thread with **`4MB`** JVM stack depth. |

---

## ⚙️ Core Engine Mechanics

### 1. Vendor Library Binding (JNI Linking)
Android's standard runtime blocks applications from loading libraries outside of the APK or the public `/system/lib` paths. Since Qualcomm's AI Engine relies on vendor driver stubs to access the DSP cores, Kenju maps the required libraries in `AndroidManifest.xml` to authorize the linker to bind them:
```xml
<uses-native-library android:name="libQnnHtp.so"                   android:required="false" />
<uses-native-library android:name="libQnnHtpV81Stub.so"            android:required="false" />
<uses-native-library android:name="libcdsprpc.so"                android:required="false" />
<uses-native-library android:name="libOpenCL.so"                 android:required="false" />
```

### 2. Thread Stack Depth Tuning
Compiling the 2.6GB model graph to QNN HTP format triggers deep compiler recursion. Performing this on standard JVM threads causes stack overflows. Kenju isolates the engine initialization within a dedicated thread with a stack size of **`4MB`**:
```kotlin
Thread(null, {
    // Compile and initialize LiteRT-LM HTP engine
}, "LiteRtNpuInitThread", 4 * 1024 * 1024).start()
```

### 3. Background Agent Pipeline
To dispatch suggestions back to WhatsApp seamlessly, Kenju extracts the Quick Reply callback structures containing standard Android `RemoteInput` metadata and the underlying WhatsApp `PendingIntent`:
```kotlin
// Build the reply intent containing RemoteInput payload
val results = Bundle().apply {
    putCharSequence(resultKey, draftText)
}
val replyIntent = Intent().apply {
    val remoteInputs = arrayOf(RemoteInput.Builder(resultKey).build())
    RemoteInput.addResultsToIntent(remoteInputs, this, results)
}
// Dispatch the intent directly to WhatsApp in the background
whatsappPendingIntent.send(context, 0, replyIntent)
```

---

## 🛠️ Build & Installation Guide

### Prerequisites
1. **Physical Device:** Samsung Galaxy S25 Ultra (SM-S938B or compatible Snapdragon 8 Elite device) with USB Debugging enabled.
2. **Model File:** Google Gemma 4 E2B `.litertlm` file placed in the device's default `Download/` directory (named `gemma-4-E2B-it.litertlm`).
3. **Android Studio:** Ladybug (2024.2.1+) or newer. JDK 17+ configured.

### Compilation
1. Clone this repository.
2. Ensure the Snapdragon QNN / LiteRT-LM driver binaries are bundled under the `app/src/main/jniLibs` directory matching your hardware target structure (`arm64-v8a`).
3. Compile and build the debug APK using Gradle:
   ```bash
   ./gradlew assembleDebug
   ```
4. Install the APK to the connected device:
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

### Enabling the WhatsApp Assistant
1. Open **Kenju** on your device.
2. You will be greeted with a red status banner: *"WhatsApp Agent inactive. Tap to enable Notification Access."*
3. Tap the banner to open the system Settings panel and enable **Kenju** under the Notification Listeners list.
4. Return to the app. The warning banner will disappear, and the background listener will begin drafting context-aware suggestions for incoming WhatsApp chats!

---

## 🔒 Privacy & Local Execution
Kenju is a **local-first** app. Text processing, voice recordings, and image calculations never leave the device. No servers, trackers, or telemetry are used. 

---

## 📄 License
This project is licensed under the Apache License 2.0. See the `LICENSE` file for details.
