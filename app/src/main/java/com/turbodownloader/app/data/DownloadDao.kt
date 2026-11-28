package com.turbodownloader.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {
    @Insert
    suspend fun insert(entity: DownloadEntity): Long

    @Update
    suspend fun update(entity: DownloadEntity)

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun get(id: Long): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE id = :id")
    fun observe(id: Long): Flow<DownloadEntity?>

    @Query("SELECT * FROM downloads WHERE status NOT IN ('COMPLETED','CANCELLED') ORDER BY createdAt ASC")
    fun observeUnfinished(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE status = 'COMPLETED' ORDER BY completedAt DESC")
    fun observeCompleted(): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE status = 'QUEUED' ORDER BY createdAt ASC")
    suspend fun queued(): List<DownloadEntity>

    @Query("SELECT * FROM downloads WHERE status IN (:statuses)")
    suspend fun withStatus(statuses: List<DownloadStatus>): List<DownloadEntity>

    @Query(
        "SELECT * FROM downloads WHERE mediaUrl = :mediaUrl AND formatLabel = :formatLabel " +
            "AND status NOT IN ('CANCELLED','FAILED') ORDER BY createdAt DESC LIMIT 1"
    )
    suspend fun findDuplicate(mediaUrl: String, formatLabel: String): DownloadEntity?

    @Query("UPDATE downloads SET status = :status, errorMessage = :error WHERE id = :id")
    suspend fun setStatus(id: Long, status: DownloadStatus, error: String?)

    @Query("UPDATE downloads SET downloadedBytes = :downloaded, totalBytes = :total, partsState = :parts WHERE id = :id")
    suspend fun updateProgress(id: Long, downloaded: Long, total: Long, parts: String?)

    @Query("UPDATE downloads SET stageProgress = :progress WHERE id = :id")
    suspend fun updateStageProgress(id: Long, progress: Int)

    @Query("UPDATE downloads SET resumable = :resumable, totalBytes = :total WHERE id = :id")
    suspend fun updateProbe(id: Long, resumable: Boolean, total: Long)

    @Query("UPDATE downloads SET tempPath = :path WHERE id = :id")
    suspend fun updateTempPath(id: Long, path: String?)

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM downloads WHERE status IN ('COMPLETED','CANCELLED','FAILED')")
    suspend fun clearHistory()
}
