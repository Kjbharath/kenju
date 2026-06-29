package com.example.kenju.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {

    // --- Contact Profiles ---
    @Query("SELECT * FROM contact_profiles ORDER BY name ASC")
    fun getAllProfilesFlow(): Flow<List<ContactProfile>>

    @Query("SELECT * FROM contact_profiles WHERE name = :contactName LIMIT 1")
    suspend fun getProfile(contactName: String): ContactProfile?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProfile(profile: ContactProfile)

    @Delete
    suspend fun deleteProfile(profile: ContactProfile)


    // --- Cached Messages ---
    @Query("SELECT * FROM cached_messages WHERE contactName = :contactName ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentMessages(contactName: String, limit: Int): List<CachedMessage>

    @Query("SELECT * FROM cached_messages WHERE contactName = :contactName ORDER BY timestamp ASC")
    fun getMessagesFlow(contactName: String): Flow<List<CachedMessage>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: CachedMessage)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun bulkInsertMessages(messages: List<CachedMessage>)

    @Query("DELETE FROM cached_messages WHERE contactName = :contactName")
    suspend fun deleteMessagesForContact(contactName: String)
}
