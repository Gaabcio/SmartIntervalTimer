package com.example.smartintervaltimer.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

object MigrationHelper {
    /**
     * Jeśli w SharedPreferences jest training_history, zaimportuj do Room i wyczyść pref.
     * Uruchom w coroutine (IO).
     */
    suspend fun importPrefsToRoomIfNeeded(context: Context) = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences("trainer_prefs", Context.MODE_PRIVATE)
        val history = prefs.getString("training_history", null) ?: return@withContext
        try {
            val arr = JSONArray(history)
            if (arr.length() == 0) return@withContext
            val repo = TrainingRepository.getInstance(context)
            val existing = repo.getAllOnce()
            // Optional: jeśli już mamy dane w DB, pomiń import
            if (existing.isNotEmpty()) {
                return@withContext
            }
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val ts = obj.optLong("timestamp", System.currentTimeMillis())
                val duration = obj.optLong("duration_sec", 0L)
                val distance = obj.optDouble("distance_m", 0.0)
                val rounds = obj.optInt("rounds", 0)
                val mode = obj.optString("mode", "Indoor")
                val routeJson = obj.optJSONArray("route")?.toString() ?: "[]"

                val rec = TrainingRecord(
                    timestamp = ts,
                    durationSec = duration,
                    distanceM = distance,
                    rounds = rounds,
                    mode = mode,
                    routeJson = routeJson
                )
                repo.insert(rec)
            }
            // Optional: usuń pref po udanej migracji:
            prefs.edit().remove("training_history").apply()
        } catch (_: Exception) {
            // ignore parse errors
        }
    }
}