package com.example.kenju.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Settings
import com.example.kenju.theme.*
import com.example.kenju.viewmodel.ChatMessage
import com.example.kenju.viewmodel.ChatUiState
import com.example.kenju.viewmodel.ChatViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    uiState: ChatUiState,
    onSendMessage: (String) -> Unit,
    onAttachImage: (Uri) -> Unit,
    onClearImage: () -> Unit,
    onToggleRecording: () -> Unit,
    onPlayAudio: (String) -> Unit,
    onLoadModel: (Uri) -> Unit,
    pendingImageUri: Uri?,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()

    // Auto-scroll to bottom on new messages
    LaunchedEffect(uiState.messages.size, uiState.messages.lastOrNull()?.text) {
        if (uiState.messages.isNotEmpty()) {
            listState.animateScrollToItem(uiState.messages.size - 1)
        }
    }

    // Model file picker
    val modelPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { onLoadModel(it) }
    }

    // Image picker
    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let { onAttachImage(it) }
    }

    var showSettings by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopBar(
                uiState = uiState,
                onLoadModel = { modelPicker.launch(arrayOf("*/*")) },
                onOpenSettings = { showSettings = true }
            )
        },
        containerColor = DarkBackground
    ) { padding ->
        if (showSettings) {
            WhatsAppSettingsDialog(
                viewModel = viewModel,
                onDismiss = { showSettings = false }
            )
        }

        Column(
            modifier = modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (uiState.isLoading) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = AccentBlue,
                    trackColor = DarkBackground
                )
            }

            // Metrics bar (shown during/after generation)
            if (uiState.currentMetrics != null) {
                MetricsBar(uiState)
            }

            // WhatsApp Agent activation banner
            if (!uiState.isNotificationListenerEnabled) {
                val context = LocalContext.current
                Surface(
                    onClick = {
                        try {
                            context.startActivity(android.content.Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                        } catch (_: Exception) {}
                    },
                    color = ErrorRed.copy(alpha = 0.15f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.NotificationsActive,
                            contentDescription = null,
                            tint = ErrorRed,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "WhatsApp Agent inactive. Tap to enable Notification Access.",
                            color = TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // Empty state or Chat messages
            if (uiState.messages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (uiState.isLoading) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            CircularProgressIndicator(
                                color = AccentBlue,
                                strokeWidth = 3.dp,
                                modifier = Modifier.size(44.dp)
                            )
                            Spacer(Modifier.height(16.dp))
                            Text(
                                "Compiling Gemma 4 Graph onto HTP NPU...",
                                color = TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Allocating 2.6 GB model weights (approx. 5s)",
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                Icons.Default.Chat,
                                contentDescription = null,
                                tint = TextSecondary.copy(alpha = 0.2f),
                                modifier = Modifier.size(56.dp)
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                if (uiState.isModelLoaded) "Ask Kenju anything"
                                else "Model not loaded. Tap folder icon to load.",
                                color = TextSecondary,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            } else {
                // Chat messages
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(uiState.messages, key = { "${it.id}_${it.text.length}" }) { message ->
                        MessageBubble(
                            message = message,
                            onPlayAudio = onPlayAudio
                        )
                    }

                    // Typing indicator
                    if (uiState.isGenerating) {
                        item {
                            Row(
                                modifier = Modifier.padding(start = 12.dp, top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = AccentBlue
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Generating...", color = TextSecondary, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            // Pending image preview
            if (pendingImageUri != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .background(DarkSurfaceVariant, RoundedCornerShape(8.dp))
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AsyncImage(
                        model = pendingImageUri,
                        contentDescription = "Attached image",
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(6.dp)),
                        contentScale = ContentScale.Crop
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Image attached", color = TextSecondary, fontSize = 13.sp)
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = onClearImage, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.Close, "Remove", tint = TextSecondary, modifier = Modifier.size(18.dp))
                    }
                }
            }

            // Input bar
            InputBar(
                onSendMessage = onSendMessage,
                onAttachImage = { imagePicker.launch("image/*") },
                onToggleRecording = onToggleRecording,
                isRecording = uiState.isRecording,
                isGenerating = uiState.isGenerating,
                isModelLoaded = uiState.isModelLoaded
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopBar(uiState: ChatUiState, onLoadModel: () -> Unit, onOpenSettings: () -> Unit) {
    TopAppBar(
        title = {
            Column {
                Text(
                    "Kenju",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = TextPrimary
                )
                Text(
                    buildString {
                        append(uiState.modelName)
                        if (uiState.hardwareInfo.isNotEmpty()) {
                            append(" • ")
                            append(uiState.hardwareInfo)
                        }
                    },
                    fontSize = 11.sp,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        actions = {
            // Model status indicator
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            uiState.isLoading -> AccentBlue
                            uiState.isModelLoaded -> SuccessGreen
                            uiState.loadError != null -> ErrorRed
                            else -> TextSecondary
                        }
                    )
            )
            Spacer(Modifier.width(8.dp))
            IconButton(onClick = onLoadModel) {
                Icon(
                    Icons.Default.FolderOpen,
                    contentDescription = "Load model",
                    tint = TextPrimary
                )
            }
            IconButton(onClick = onOpenSettings) {
                Icon(
                    Icons.Default.Settings,
                    contentDescription = "WhatsApp Agent Settings",
                    tint = TextPrimary
                )
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = DarkSurface
        )
    )
}

@Composable
private fun MetricsBar(uiState: ChatUiState) {
    val metrics = uiState.currentMetrics ?: return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(DarkSurface)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        MetricChip("TTFT", "${metrics.ttftMs}ms")
        MetricChip("TPS", String.format("%.1f", metrics.tps))
        MetricChip("Tokens", "${metrics.totalTokens}")
        MetricChip("Time", "${metrics.totalTimeMs}ms")
    }
}

@Composable
private fun MetricChip(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 10.sp, color = TextSecondary, fontWeight = FontWeight.Medium)
        Text(value, fontSize = 13.sp, color = AccentBlue, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun MessageBubble(message: ChatMessage, onPlayAudio: (String) -> Unit) {
    val alignment = if (message.isUser) Alignment.End else Alignment.Start
    val bubbleColor = if (message.isUser) UserBubble else AiBubble
    val shape = if (message.isUser) {
        RoundedCornerShape(16.dp, 16.dp, 4.dp, 16.dp)
    } else {
        RoundedCornerShape(16.dp, 16.dp, 16.dp, 4.dp)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = alignment
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 300.dp)
                .background(bubbleColor, shape)
                .padding(10.dp)
        ) {
            Column {
                // Image attachment
                if (message.imageUri != null) {
                    AsyncImage(
                        model = message.imageUri,
                        contentDescription = "Attached image",
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp)
                            .clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Fit
                    )
                    if (message.text.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                    }
                }

                // Audio attachment
                if (message.audioPath != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(DarkSurfaceVariant)
                            .clickable { onPlayAudio(message.audioPath) }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = "Play",
                            tint = AccentBlue,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Voice message", color = TextPrimary, fontSize = 13.sp)
                    }
                    if (message.text.isNotBlank() && message.text != "🎤 Voice message") {
                        Spacer(Modifier.height(6.dp))
                    }
                }

                // Text content
                if (message.text.isNotBlank() && message.audioPath == null) {
                    Text(
                        text = message.text,
                        color = TextPrimary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    )
                }

                // Metrics for AI messages
                if (!message.isUser && message.metrics != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "${String.format("%.1f", message.metrics.tps)} tok/s • ${message.metrics.ttftMs}ms TTFT",
                        color = TextSecondary,
                        fontSize = 10.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun InputBar(
    onSendMessage: (String) -> Unit,
    onAttachImage: () -> Unit,
    onToggleRecording: () -> Unit,
    isRecording: Boolean,
    isGenerating: Boolean,
    isModelLoaded: Boolean
) {
    var text by remember { mutableStateOf("") }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(DarkSurface)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Image attach button
        IconButton(
            onClick = onAttachImage,
            enabled = !isGenerating,
            modifier = Modifier.size(40.dp)
        ) {
            Icon(
                Icons.Default.Image,
                contentDescription = "Attach image",
                tint = if (isGenerating) TextSecondary else AccentBlue,
                modifier = Modifier.size(22.dp)
            )
        }

        // Mic button
        IconButton(
            onClick = onToggleRecording,
            enabled = !isGenerating,
            modifier = Modifier.size(40.dp)
        ) {
            Icon(
                if (isRecording) Icons.Default.Stop else Icons.Default.Mic,
                contentDescription = if (isRecording) "Stop recording" else "Record",
                tint = if (isRecording) ErrorRed else if (isGenerating) TextSecondary else AccentBlue,
                modifier = Modifier.size(22.dp)
            )
        }

        // Text field
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.weight(1f),
            placeholder = {
                Text(
                    if (!isModelLoaded) "Load model first..."
                    else "Type a message...",
                    fontSize = 14.sp
                )
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AccentBlue,
                unfocusedBorderColor = DarkSurfaceVariant,
                focusedContainerColor = DarkBackground,
                unfocusedContainerColor = DarkBackground,
                cursorColor = AccentBlue
            ),
            shape = RoundedCornerShape(20.dp),
            maxLines = 4,
            textStyle = LocalTextStyle.current.copy(fontSize = 14.sp, color = TextPrimary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(
                onSend = {
                    if (text.isNotBlank() && !isGenerating) {
                        onSendMessage(text)
                        text = ""
                    }
                }
            )
        )

        Spacer(Modifier.width(4.dp))

        // Send button
        IconButton(
            onClick = {
                if (text.isNotBlank() && !isGenerating) {
                    onSendMessage(text)
                    text = ""
                }
            },
            enabled = text.isNotBlank() && !isGenerating,
            modifier = Modifier.size(40.dp)
        ) {
            Icon(
                Icons.AutoMirrored.Filled.Send,
                contentDescription = "Send",
                tint = if (text.isNotBlank() && !isGenerating) AccentBlue else TextSecondary,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun LocalTextStyle() = MaterialTheme.typography.bodyMedium

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WhatsAppSettingsDialog(
    viewModel: com.example.kenju.viewmodel.ChatViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val contactProfiles by viewModel.contactProfiles.collectAsState()
    val uiState by viewModel.uiState.collectAsState()

    var showAddDialog by remember { mutableStateOf(false) }
    var selectedContactForImport by remember { mutableStateOf<String?>(null) }
    var viewHistoryContact by remember { mutableStateOf<String?>(null) }
    var cachedMessagesList by remember { mutableStateOf<List<com.example.kenju.data.CachedMessage>>(emptyList()) }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        val contact = selectedContactForImport
        if (uri != null && contact != null) {
            viewModel.importChatHistory(uri, contact) { success, count ->
                (context as? android.app.Activity)?.runOnUiThread {
                    val message = if (success) "Successfully imported $count messages!" else "Import failed."
                    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
        selectedContactForImport = null
    }

    if (viewHistoryContact != null) {
        LaunchedEffect(viewHistoryContact) {
            viewModel.getCachedMessages(viewHistoryContact!!) { list ->
                cachedMessagesList = list
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "WhatsApp Agent Settings",
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Surface(
                    onClick = {
                        try {
                            context.startActivity(android.content.Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                        } catch (_: Exception) {}
                    },
                    color = if (uiState.isNotificationListenerEnabled) SuccessGreen.copy(alpha = 0.12f) else ErrorRed.copy(alpha = 0.12f),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (uiState.isNotificationListenerEnabled) Icons.Default.CheckCircle else Icons.Default.Warning,
                            contentDescription = null,
                            tint = if (uiState.isNotificationListenerEnabled) SuccessGreen else ErrorRed,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = if (uiState.isNotificationListenerEnabled) "Notification Access: Active" else "Notification Access: Inactive",
                                color = TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Tap here to manage permission in settings.",
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Contact Profiles",
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    TextButton(onClick = { showAddDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add Profile", fontSize = 12.sp)
                    }
                }

                if (contactProfiles.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "No contact profiles registered.",
                            color = TextSecondary,
                            fontSize = 12.sp
                        )
                    }
                } else {
                    contactProfiles.forEach { profile ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = DarkSurface),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(
                                            text = profile.name,
                                            color = TextPrimary,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp
                                        )
                                        Text(
                                            text = "Relationship: ${profile.relationship}",
                                            color = AccentBlue,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                    Row {
                                        IconButton(onClick = { viewHistoryContact = profile.name }) {
                                            Icon(
                                                Icons.Default.History,
                                                contentDescription = "View History",
                                                tint = TextSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        IconButton(onClick = {
                                            selectedContactForImport = profile.name
                                            filePicker.launch("text/plain")
                                        }) {
                                            Icon(
                                                Icons.Default.UploadFile,
                                                contentDescription = "Import Chat Backup",
                                                tint = TextSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        IconButton(onClick = { viewModel.deleteContactProfile(profile) }) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = "Delete Profile",
                                                tint = ErrorRed,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Rules: ${profile.customRules}",
                                    color = TextSecondary,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
            ) {
                Text("Close", color = TextPrimary)
            }
        },
        containerColor = DarkBackground
    )

    if (showAddDialog) {
        var contactName by remember { mutableStateOf("") }
        var relationship by remember { mutableStateOf("Friend") }
        var customRules by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("Add Contact Profile", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = contactName,
                        onValueChange = { contactName = it },
                        label = { Text("Contact Name (WhatsApp Title)") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentBlue,
                            unfocusedBorderColor = DarkSurfaceVariant,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("Relationship Tone:", color = TextSecondary, fontSize = 12.sp)
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).clickable { relationship = "Friend" },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = (relationship == "Friend"),
                                onClick = { relationship = "Friend" },
                                colors = RadioButtonDefaults.colors(selectedColor = AccentBlue)
                            )
                            Text("Friend", color = TextPrimary, fontSize = 12.sp)
                        }
                        Row(
                            modifier = Modifier.weight(1f).clickable { relationship = "Boss" },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = (relationship == "Boss"),
                                onClick = { relationship = "Boss" },
                                colors = RadioButtonDefaults.colors(selectedColor = AccentBlue)
                            )
                            Text("Boss/Manager", color = TextPrimary, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).clickable { relationship = "Partner" },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = (relationship == "Partner"),
                                onClick = { relationship = "Partner" },
                                colors = RadioButtonDefaults.colors(selectedColor = AccentBlue)
                            )
                            Text("Partner/Spouse", color = TextPrimary, fontSize = 12.sp)
                        }
                        Row(
                            modifier = Modifier.weight(1f).clickable { relationship = "Client" },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = (relationship == "Client"),
                                onClick = { relationship = "Client" },
                                colors = RadioButtonDefaults.colors(selectedColor = AccentBlue)
                            )
                            Text("Client/Customer", color = TextPrimary, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = customRules,
                        onValueChange = { customRules = it },
                        label = { Text("Prompt Rules / Instructions") },
                        placeholder = { Text("E.g. Keep it formal, use politeness filters.") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentBlue,
                            unfocusedBorderColor = DarkSurfaceVariant,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (contactName.isNotBlank()) {
                            viewModel.saveContactProfile(
                                name = contactName.trim(),
                                relationship = relationship,
                                customRules = if (customRules.isNotBlank()) customRules.trim() else "Be brief, casual, and natural."
                            )
                            showAddDialog = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue),
                    enabled = contactName.isNotBlank()
                ) {
                    Text("Save", color = TextPrimary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            },
            containerColor = DarkBackground
        )
    }

    if (viewHistoryContact != null) {
        AlertDialog(
            onDismissRequest = {
                viewHistoryContact = null
                cachedMessagesList = emptyList()
            },
            title = { Text("History: $viewHistoryContact", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Box(modifier = Modifier.sizeIn(maxHeight = 300.dp, minWidth = 280.dp)) {
                    if (cachedMessagesList.isEmpty()) {
                        Text("No cached message logs for this contact.", color = TextSecondary, modifier = Modifier.padding(16.dp))
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxWidth()) {
                            items(cachedMessagesList) { msg ->
                                val alignment = if (msg.sender == "Me") Alignment.End else Alignment.Start
                                val bubbleColor = if (msg.sender == "Me") AccentBlue.copy(alpha = 0.2f) else DarkSurface
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    horizontalAlignment = alignment
                                ) {
                                    Surface(
                                        color = bubbleColor,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Column(modifier = Modifier.padding(8.dp)) {
                                            Text(
                                                text = "${msg.sender}: ${msg.messageText}",
                                                color = TextPrimary,
                                                fontSize = 12.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewHistoryContact = null
                        cachedMessagesList = emptyList()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AccentBlue)
                ) {
                    Text("Close", color = TextPrimary)
                }
            },
            containerColor = DarkBackground
        )
    }
}
