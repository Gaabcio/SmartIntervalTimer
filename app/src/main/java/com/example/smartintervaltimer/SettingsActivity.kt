package com.example.smartintervaltimer

import android.content.Context
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val etWork = findViewById<EditText>(R.id.etWork)
        val etRest = findViewById<EditText>(R.id.etRest)
        val etRounds = findViewById<EditText>(R.id.etRounds)
        val btnSave = findViewById<Button>(R.id.btnSave)
        val btnBack = findViewById<Button>(R.id.btnBack)

        val prefs = getSharedPreferences("trainer_prefs", Context.MODE_PRIVATE)

        // Wczytaj istniejące wartości
        etWork.setText(prefs.getInt("work_time", 30).toString())
        etRest.setText(prefs.getInt("rest_time", 10).toString())
        etRounds.setText(prefs.getInt("rounds", 8).toString())

        btnSave.setOnClickListener {
            val work = etWork.text.toString().toIntOrNull() ?: 30
            val rest = etRest.text.toString().toIntOrNull() ?: 10
            val rounds = etRounds.text.toString().toIntOrNull() ?: 8

            prefs.edit()
                .putInt("work_time", work)
                .putInt("rest_time", rest)
                .putInt("rounds", rounds)
                .apply()

            Toast.makeText(this, "Ustawienia zapisane ✅", Toast.LENGTH_SHORT).show()
        }

        btnBack.setOnClickListener { finish() }
    }
}