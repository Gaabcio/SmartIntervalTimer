package com.example.smartintervaltimer

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.widget.Button
import android.widget.EditText
import android.widget.Switch
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONArray
import org.json.JSONObject

class SettingsActivity : AppCompatActivity() {

    private lateinit var switchRestAfterEach: Switch
    private lateinit var rvIntervals: RecyclerView
    private lateinit var etRest: TextInputEditText
    private lateinit var etRounds: TextInputEditText
    private lateinit var btnSave: Button
    private lateinit var btnBack: Button
    private lateinit var btnAddInterval: Button
    private lateinit var adapter: IntervalAdapter

    private var dirty: Boolean = false

    companion object {
        private const val TAG = "SettingsActivity"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        rvIntervals = findViewById(R.id.rvIntervals)
        etRest = findViewById(R.id.etRest)
        etRounds = findViewById(R.id.etRounds)
        btnSave = findViewById(R.id.btnSave)
        btnBack = findViewById(R.id.btnBack)
        btnAddInterval = findViewById(R.id.btnAddInterval)
        switchRestAfterEach = findViewById(R.id.switchRestAfterEach)


        val prefs = getSharedPreferences("trainer_prefs", Context.MODE_PRIVATE)
        switchRestAfterEach.isChecked = prefs.getBoolean("rest_after_each_interval", false)


        // load intervals (JSON stored under work_intervals) or fallback to work_time
        val intervalsList = mutableListOf<IntervalItem>()
        val intervalsJson = prefs.getString("work_intervals", null)
        if (intervalsJson != null) {
            try {
                val arr = JSONArray(intervalsJson)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val name = obj.optString("name", "Work ${i + 1}")
                    val dur = obj.optInt("duration", 30)
                    intervalsList.add(IntervalItem(name, dur))
                }
            } catch (e: Exception) {
                val single = prefs.getInt("work_time", 30)
                intervalsList.add(IntervalItem("Work 1", single))
            }
        } else {
            val single = prefs.getInt("work_time", 30)
            intervalsList.add(IntervalItem("Work 1", single))
        }

        etRest.setText(prefs.getInt("rest_time", 10).toString())
        etRounds.setText(prefs.getInt("rounds", 8).toString())

        // Adapter: onRemove only modifies in-memory list and marks dirty; no auto-save, no setResult
        adapter = IntervalAdapter(intervalsList.toMutableList(),
            onRemove = { position ->
                if (adapter.itemCount <= 1) {
                    Toast.makeText(this, "Musisz mieć przynajmniej jeden interwał pracy", Toast.LENGTH_SHORT).show()
                    return@IntervalAdapter
                }
                val removedName = adapter.getItems()[position].name
                adapter.removeAt(position)
                dirty = true
                Toast.makeText(this, "Usunięto interwał: $removedName (zmiany niezapisane)", Toast.LENGTH_SHORT).show()
                Log.d(TAG, "Removed interval: $removedName; dirty=$dirty")
            }
        )

        rvIntervals.layoutManager = LinearLayoutManager(this)
        rvIntervals.adapter = adapter

        btnAddInterval.setOnClickListener {
            showAddIntervalDialog()
        }

        btnSave.setOnClickListener {
            // validate and save from adapter items and rest/rounds fields
            val rest = etRest.text.toString().toIntOrNull() ?: 10
            val rounds = etRounds.text.toString().toIntOrNull() ?: 8

            val items = adapter.getItems().filter { it.duration > 0 }
            if (items.isEmpty()) {
                Toast.makeText(this, "Dodaj przynajmniej jeden poprawny interwał", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            // persist
            saveIntervalsToPrefs(restOverride = rest, roundsOverride = rounds)
            dirty = false
            setResult(Activity.RESULT_OK)
            Toast.makeText(this, "Ustawienia zapisane ✅", Toast.LENGTH_SHORT).show()
            Log.d(TAG, "Saved intervals to prefs; dirty=$dirty")
            // remain on this screen by design
        }

        btnBack.setOnClickListener { onBackPressed() }
    }

    private fun showAddIntervalDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_add_interval, null)
        val etName = dialogView.findViewById<TextInputEditText>(R.id.etNewIntervalName)
        val etDuration = dialogView.findViewById<TextInputEditText>(R.id.etNewIntervalDuration)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Dodaj interwał")
            .setView(dialogView)
            .setPositiveButton("Dodaj", null)
            .setNegativeButton("Anuluj", null)
            .create()

        dialog.setOnShowListener {
            val addBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            addBtn.setOnClickListener {
                val name = etName.text.toString().trim().ifBlank { "Work ${adapter.itemCount + 1}" }
                val dur = etDuration.text.toString().toIntOrNull() ?: 0
                if (dur <= 0) {
                    Toast.makeText(this, "Podaj czas trwania w sekundach (>=1)", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val newItem = IntervalItem(name, dur)
                // Use adapter.add which performs notifyItemInserted internally
                adapter.add(newItem)
                dirty = true
                // only scroll, do NOT call notifyItemInserted here (avoid double notify)
                rvIntervals.post {
                    rvIntervals.smoothScrollToPosition(adapter.itemCount - 1)
                }
                Toast.makeText(this, "Dodano interwał (zmiany niezapisane): $name ($dur s)", Toast.LENGTH_SHORT).show()
                Log.d(TAG, "Added interval: $name ($dur s); dirty=$dirty")
                dialog.dismiss()
            }
        }

        dialog.show()
    }

    private fun saveIntervalsToPrefs(restOverride: Int? = null, roundsOverride: Int? = null) {
        val prefs = getSharedPreferences("trainer_prefs", Context.MODE_PRIVATE)
        val editor = prefs.edit()
        val arr = JSONArray()
        val items = adapter.getItems()
        for (item in items) {
            val obj = JSONObject()
            obj.put("name", item.name.ifBlank { "Work" })
            obj.put("duration", item.duration)
            arr.put(obj)
        }
        editor.putString("work_intervals", arr.toString())
        if (items.isNotEmpty()) editor.putInt("work_time", items.first().duration)
        if (restOverride != null) editor.putInt("rest_time", restOverride) else editor.putInt("rest_time", etRest.text.toString().toIntOrNull() ?: 10)
        if (roundsOverride != null) editor.putInt("rounds", roundsOverride) else editor.putInt("rounds", etRounds.text.toString().toIntOrNull() ?: 8)
        editor.putBoolean("rest_after_each_interval", switchRestAfterEach.isChecked)
        editor.apply()
    }

    @SuppressLint("GestureBackNavigation")
    override fun onBackPressed() {
        if (!dirty) {
            super.onBackPressed()
            return
        }

        // If dirty, confirm with user
        MaterialAlertDialogBuilder(this)
            .setTitle("Niezapisane zmiany")
            .setMessage("Masz niezapisane zmiany. Co chcesz zrobić?")
            .setPositiveButton("Zapisz") { _, _ ->
                val rest = etRest.text.toString().toIntOrNull() ?: 10
                val rounds = etRounds.text.toString().toIntOrNull() ?: 8
                val items = adapter.getItems().filter { it.duration > 0 }
                if (items.isEmpty()) {
                    Toast.makeText(this, "Dodaj przynajmniej jeden poprawny interwał", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                saveIntervalsToPrefs(restOverride = rest, roundsOverride = rounds)
                dirty = false
                setResult(Activity.RESULT_OK)
                Toast.makeText(this, "Ustawienia zapisane ✅", Toast.LENGTH_SHORT).show()
                super.onBackPressed()
            }
            .setNegativeButton("Odrzuć") { _, _ ->
                // Discard changes and go back
                dirty = false
                Toast.makeText(this, "Zmiany odrzucone", Toast.LENGTH_SHORT).show()
                super.onBackPressed()
            }
            .setNeutralButton("Anuluj", null)
            .show()
    }
}