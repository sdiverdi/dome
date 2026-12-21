package com.sdiverdi.dome.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import java.time.Instant

@Dao
interface ItemDao {
    @Query("SELECT * FROM items WHERE doneAt IS NULL")
    fun observeOpen(): Flow<List<Item>>

    @Query("SELECT * FROM items WHERE doneAt IS NULL")
    suspend fun getOpen(): List<Item>

    @Query("SELECT * FROM items WHERE doneAt IS NOT NULL ORDER BY doneAt DESC LIMIT :limit")
    fun observeDone(limit: Int = 200): Flow<List<Item>>

    @Query("SELECT * FROM items WHERE doneAt >= :since ORDER BY doneAt DESC")
    suspend fun getDoneSince(since: Instant): List<Item>

    @Query("SELECT * FROM items ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLastAdded(): Item?

    @Query("SELECT * FROM items WHERE id = :id")
    suspend fun get(id: String): Item?

    @Upsert
    suspend fun upsert(item: Item)

    @Query("DELETE FROM items WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface CommandDao {
    @Query("SELECT * FROM commands ORDER BY createdAt DESC LIMIT :limit")
    fun observeRecent(limit: Int = 50): Flow<List<Command>>

    @Query("SELECT * FROM commands WHERE status = 'PENDING' ORDER BY createdAt")
    suspend fun getPending(): List<Command>

    /** Commands that still need attention: not yet processed, or not understood. */
    @Query("SELECT * FROM commands WHERE status IN ('PENDING', 'FAILED') ORDER BY createdAt")
    fun observeUnresolved(): Flow<List<Command>>

    @Query("DELETE FROM commands WHERE id = :id")
    suspend fun delete(id: String)

    @Insert
    suspend fun insert(command: Command)

    @Update
    suspend fun update(command: Command)
}
