package com.example.kenju.receiver

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ReplyApprovalReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "KenjuNPU"
        private const val SUGGESTION_NOTIF_ID = 2026
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.example.kenju.ACTION_APPROVE_SEND") return

        val draft = intent.getStringExtra("draft_text") ?: return
        val resultKey = intent.getStringExtra("result_key") ?: return
        val pendingIntent = intent.getParcelableExtra<PendingIntent>("whatsapp_pending_intent") ?: return
        val contactName = intent.getStringExtra("contact_name") ?: return

        Log.i(TAG, "Approving WhatsApp reply draft: \"$draft\"")

        try {
            // Build the remote input results bundle matching WhatsApp's result key
            val results = Bundle().apply {
                putCharSequence(resultKey, draft)
            }

            val replyIntent = Intent().apply {
                // Populate the intent structure with the remote input payload
                val remoteInputs = arrayOf(android.app.RemoteInput.Builder(resultKey).build())
                android.app.RemoteInput.addResultsToIntent(remoteInputs, this, results)
            }

            // Send the intent back to WhatsApp to dispatch the text
            pendingIntent.send(context, 0, replyIntent)
            Log.i(TAG, "Successfully dispatched quick reply directly to WhatsApp.")

            // Log approved reply to local cache database
            val db = com.example.kenju.data.ChatDatabase.getDatabase(context.applicationContext)
            val chatDao = db.chatDao()
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val userReply = com.example.kenju.data.CachedMessage(
                        contactName = contactName,
                        sender = "Me",
                        messageText = draft,
                        timestamp = System.currentTimeMillis()
                    )
                    chatDao.insertMessage(userReply)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to cache approved reply: ${e.message}")
                } finally {
                    pendingResult.finish()
                }
            }

            // Cancel the Kenju suggestion card
            val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.cancel(SUGGESTION_NOTIF_ID)

        } catch (e: Exception) {
            Log.e(TAG, "Failed to dispatch WhatsApp reply: ${e.message}", e)
        }
    }
}
