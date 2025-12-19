package com.example.smartintervaltimer.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "training_records")
data class TrainingRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val durationSec: Long,
    val distanceM: Double,
    val rounds: Int,
    val mode: String,
    val routeJson: String
)