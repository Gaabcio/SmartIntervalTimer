package com.example.smartintervaltimer.data

import androidx.lifecycle.LiveData
import androidx.room.*

@Dao
interface TrainingDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(record: TrainingRecord): Long

    @Delete
    suspend fun delete(record: TrainingRecord)

    @Query("DELETE FROM training_records")
    suspend fun deleteAll()

    @Query("SELECT * FROM training_records ORDER BY timestamp DESC")
    fun getAllLive(): LiveData<List<TrainingRecord>>

    @Query("SELECT * FROM training_records ORDER BY timestamp DESC")
    suspend fun getAllOnce(): List<TrainingRecord>
}