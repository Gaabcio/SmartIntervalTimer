package com.smart.smartintervaltimer

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.util.Log
import android.widget.Button
import com.google.android.material.materialswitch.MaterialSwitch
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import org.json.JSONArray
import org.json.JSONObject
import androidx.activity.OnBackPressedCallback

class SettingsActivity : AppCompatActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.wrapContext(newBase))
    }

    private lateinit var switchRestAfterEach: MaterialSwitch
    private lateinit var rvIntervals: RecyclerView
    private lateinit var etRest: TextInputEditText
    private lateinit var etRounds: TextInputEditText
    private lateinit var btnSave: Button
    private lateinit var btnBack: Button
    private lateinit var btnAddInterval: Button
    private lateinit var adapter: IntervalAdapter

    private var dirty: Boolean = false

    private val onBackPressedCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (dirty) {
                MaterialAlertDialogBuilder(this@SettingsActivity)
                    .setTitle("Niezapisane zmiany")
                    .setMessage("Czy chcesz zapisać zmiany przed wyjściem?")
                    .setPositiveButton("Zapisz") { _, _ ->
                        saveSettings()
                        Toast.makeText(this@SettingsActivity, "Ustawienia zapisane ✅", Toast.LENGTH_SHORT).show()
                        finish()
                    }
                    .setNegativeButton("Odrzuć") { _, _ ->
                        dirty = false
                        Toast.makeText(this@SettingsActivity, "Zmiany odrzucone", Toast.LENGTH_SHORT).show()
                        finish()
                    }
                    .setNeutralButton("Anuluj", null)
                    .show()
            } else {
                finish()
            }
        }
    }

    companion object {
        private const val TAG = "SettingsActivity"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        onBackPressedDispatcher.addCallback(this, onBackPressedCallback)

        rvIntervals = findViewById(R.id.rvIntervals)
        etRest = findViewById(R.id.etRest)
        etRounds = findViewById(R.id.etRounds)
        btnSave = findViewById(R.id.btnSave)
        btnBack = findViewById(R.id.btnBack)
        btnAddInterval = findViewById(R.id.btnAddInterval)
        switchRestAfterEach = findViewById(R.id.switchRestAfterEach)

        val prefs = getSharedPreferences("trainer_prefs", Context.MODE_PRIVATE)
        switchRestAfterEach.isChecked = prefs.getBoolean("rest_after_each_interval", false)

        // Load intervals (JSON stored under work_intervals) or fallback to work_time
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

        // Adapter:  onRemove only modifies in-memory list and marks dirty; no auto-save, no setResult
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
            val dialogView = layoutInflater.inflate(R.layout.dialog_add_interval, null)
            val etName = dialogView.findViewById<TextInputEditText>(R.id.etNewIntervalName)
            val etDuration = dialogView.findViewById<TextInputEditText>(R.id. etNewIntervalDuration)

            MaterialAlertDialogBuilder(this)
                .setTitle("Dodaj nowy interwał")
                .setView(dialogView)
                .setPositiveButton("Dodaj") { _, _ ->
                    val name = etName.text.toString().ifBlank { "Work ${adapter. itemCount + 1}" }
                    val dur = etDuration.text.toString().toIntOrNull() ?: 30
                    adapter.add(IntervalItem(name, dur))
                    dirty = true
                    Log. d(TAG, "Added interval:  $name, $dur sec; dirty=$dirty")
                }
                .setNegativeButton("Anuluj", null)
                .show()
        }

        // Watch for changes in rest/rounds EditTexts
        etRest.setOnFocusChangeListener { _, _ -> dirty = true }
        etRounds.setOnFocusChangeListener { _, _ -> dirty = true }

        // Watch for switch changes
        switchRestAfterEach.setOnCheckedChangeListener { _, _ -> dirty = true }

        // btnSave: save everything and setResult OK
        btnSave.setOnClickListener {
            saveSettings()
            Toast.makeText(this, "Ustawienia zapisane ✅", Toast.LENGTH_SHORT).show()
            setResult(Activity.RESULT_OK)
            finish()
        }

        // btnBack: ask if dirty, otherwise just go back
        btnBack.setOnClickListener {
            onBackPressed()
        }
    }

    private fun saveSettings() {
        val prefs = getSharedPreferences("trainer_prefs", Context.MODE_PRIVATE)
        val editor = prefs.edit()

        // Save rest time
        val restVal = etRest.text.toString().toIntOrNull() ?: 10
        editor.putInt("rest_time", restVal)

        // Save rounds
        val roundsVal = etRounds.text.toString().toIntOrNull() ?: 8
        editor. putInt("rounds", roundsVal)

        // Save rest after each interval switch
        editor.putBoolean("rest_after_each_interval", switchRestAfterEach.isChecked)

        // Save intervals as JSON
        val intervalsArray = JSONArray()
        for (item in adapter.getItems()) {
            val obj = JSONObject()
            obj.put("name", item.name)
            obj.put("duration", item.duration)
            intervalsArray.put(obj)
        }
        editor.putString("work_intervals", intervalsArray.toString())

        editor.apply()
        dirty = false
        Log.d(TAG, "Settings saved.  Intervals JSON: ${intervalsArray.toString()}")
    }
}