package com.example.kenju.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.kenju.engine.LlmEngineWrapper
import com.example.kenju.receiver.ReplyApprovalReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class WhatsappAgentService : NotificationListenerService() {

    companion object {
        private const val TAG = "KenjuNPU"
        private const val CHANNEL_ID = "kenju_suggestions"
        private const val SUGGESTION_NOTIF_ID = 2026
    }

    private val serviceScope = CoroutineScope(Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        Log.i(TAG, "WhatsappAgentService created.")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != "com.whatsapp") return

        val extras = sbn.notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""

        // Skip system/group actions or empty notifications
        if (title.isBlank() || text.isBlank() || title.contains("WhatsApp") || text.contains("new messages")) return

        Log.i(TAG, "Intercepted WhatsApp message from $title: \"$text\"")

        // Detect if the message was sent by the user
        var isSentByUser = text.startsWith("You: ", ignoreCase = true) || 
                           text.startsWith("Me: ", ignoreCase = true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
            if (messages != null && messages.isNotEmpty()) {
                val lastMessage = messages.lastOrNull() as? Bundle
                if (lastMessage != null) {
                    val senderName = lastMessage.getCharSequence("sender")?.toString() ?: ""
                    if (senderName.equals("You", ignoreCase = true) || senderName.equals("Me", ignoreCase = true)) {
                        isSentByUser = true
                    }
                }
            }
        }

        val cleanText = if (isSentByUser) {
            if (text.startsWith("You: ", ignoreCase = true) || text.startsWith("Me: ", ignoreCase = true)) {
                text.substring(5).trim()
            } else {
                text.trim()
            }
        } else {
            text.trim()
        }

        if (isSentByUser) {
            serviceScope.launch {
                val db = com.example.kenju.data.ChatDatabase.getDatabase(applicationContext)
                val chatDao = db.chatDao()
                val userMessage = com.example.kenju.data.CachedMessage(
                    contactName = title,
                    sender = "Me",
                    messageText = cleanText,
                    timestamp = System.currentTimeMillis()
                )
                // Avoid logging duplicates
                val lastMsg = chatDao.getRecentMessages(title, 1).firstOrNull()
                if (lastMsg != null && lastMsg.sender == "Me" && lastMsg.messageText == cleanText) {
                    return@launch
                }
                chatDao.insertMessage(userMessage)
                Log.i(TAG, "Logged outgoing user message: \"$cleanText\" for $title")
            }
            return
        }

        // Try to extract the quick reply action from WhatsApp's notification
        val actions = sbn.notification.actions ?: return
        var replyAction: Notification.Action? = null
        var resultKey: String? = null

        for (action in actions) {
            val remoteInputs = action.remoteInputs ?: continue
            for (input in remoteInputs) {
                if (input.resultKey != null) {
                    replyAction = action
                    resultKey = input.resultKey
                    break
                }
            }
            if (replyAction != null) break
        }

        if (replyAction == null || resultKey == null) {
            Log.d(TAG, "No RemoteInput reply action found for WhatsApp notification.")
            return
        }

        val whatsappPendingIntent = replyAction.actionIntent

        // Draft response asynchronously on the NPU
        serviceScope.launch {
            if (!LlmEngineWrapper.isLoaded) {
                Log.w(TAG, "Cannot draft: Gemma model is not loaded yet.")
                return@launch
            }

            // Save incoming message in database
            val db = com.example.kenju.data.ChatDatabase.getDatabase(applicationContext)
            val chatDao = db.chatDao()
            val incomingMessage = com.example.kenju.data.CachedMessage(
                contactName = title,
                sender = title,
                messageText = cleanText,
                timestamp = System.currentTimeMillis()
            )

            // Check if this incoming message is already recorded (avoid duplicates from notification updates)
            val lastMsg = chatDao.getRecentMessages(title, 1).firstOrNull()
            if (lastMsg != null && lastMsg.sender == title && lastMsg.messageText == cleanText) {
                Log.d(TAG, "Message already cached. Skipping suggestion.")
                return@launch
            }

            chatDao.insertMessage(incomingMessage)

            // Fetch the profile for this contact
            val profile = chatDao.getProfile(title)
            val relationship = profile?.relationship ?: "Friend"
            val customRules = profile?.customRules ?: "Be brief, casual, and helpful."

            // Fetch the last 15 messages for context
            val history = chatDao.getRecentMessages(title, 15).reversed()
            val historyTranscript = history.joinToString(separator = "\n") { msg ->
                "${msg.sender}: ${msg.messageText}"
            }

            Log.i(TAG, "Drafting response on NPU for WhatsApp notification...")
            val prompt = """
                You are a personal AI writing assistant. Help me draft a reply to this WhatsApp conversation.
                
                Recipient Relationship Profile: $relationship
                Instructions: $customRules
                
                Recent Conversation History:
                $historyTranscript
                
                Draft a single, brief, natural, context-aware reply to the last message from $title.
                Output ONLY the raw reply text. Do not include quotes, headers, intros, or markdown.
            """.trimIndent()

            val draft = LlmEngineWrapper.generateResponseSync(prompt).trim()

            Log.i(TAG, "NPU Draft generated: \"$draft\"")
            postSuggestionNotification(title, cleanText, draft, whatsappPendingIntent, resultKey)
        }
    }

    private fun postSuggestionNotification(
        sender: String,
        message: String,
        draft: String,
        whatsappPendingIntent: PendingIntent,
        resultKey: String
    ) {
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // Broadcast to trigger the WhatsApp reply on approval
        val approveIntent = Intent(this, ReplyApprovalReceiver::class.java).apply {
            action = "com.example.kenju.ACTION_APPROVE_SEND"
            putExtra("whatsapp_pending_intent", whatsappPendingIntent)
            putExtra("result_key", resultKey)
            putExtra("draft_text", draft)
            putExtra("contact_name", sender)
        }

        // Flags: mutable to allow remote input insertion, flag_immutable for receiver triggers
        val approvePendingIntent = PendingIntent.getBroadcast(
            this,
            SUGGESTION_NOTIF_ID,
            approveIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle("Suggestion for $sender")
            .setContentText(draft)
            .setStyle(NotificationCompat.BigTextStyle()
                .bigText("Message: \"$message\"\n\nDraft: \"$draft\"")
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .addAction(
                android.R.drawable.ic_menu_send,
                "Approve & Send",
                approvePendingIntent
            )
            .build()

        notificationManager.notify(SUGGESTION_NOTIF_ID, notification)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "Suggested Replies"
            val descriptionText = "Gemma NPU suggested replies for incoming WhatsApp messages"
            val importance = NotificationManager.IMPORTANCE_HIGH
            val channel = NotificationChannel(CHANNEL_ID, name, importance).apply {
                description = descriptionText
            }
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }
}
