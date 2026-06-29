package com.example.kenju.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "contact_profiles")
data class ContactProfile(
    @PrimaryKey val name: String,
    val relationship: String,
    val customRules: String
)

@Entity(tableName = "cached_messages")
data class CachedMessage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val contactName: String,
    val sender: String,
    val messageText: String,
    val timestamp: Long
)
