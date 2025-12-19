package com.example.smartintervaltimer.data

import android.content.Context
import androidx.lifecycle.LiveData

class TrainingRepository private constructor(private val dao: TrainingDao) {

    fun getAllLive(): LiveData<List<TrainingRecord>> = dao.getAllLive()
    suspend fun getAllOnce(): List<TrainingRecord> = dao.getAllOnce()
    suspend fun insert(record: TrainingRecord): Long = dao.insert(record)
    suspend fun delete(record: TrainingRecord) = dao.delete(record)
    suspend fun deleteAll() = dao.deleteAll()

    companion object {
        @Volatile
        private var INSTANCE: TrainingRepository? = null

        fun getInstance(context: Context): TrainingRepository {
            return INSTANCE ?: synchronized(this) {
                val db = AppDatabase.getInstance(context)
                val repo = TrainingRepository(db.trainingDao())
                INSTANCE = repo
                repo
            }
        }
    }
}