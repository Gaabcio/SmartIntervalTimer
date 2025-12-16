package com.example.smartintervaltimer

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.*

class HistoryActivity : AppCompatActivity() {

    private lateinit var rvHistory: RecyclerView
    private lateinit var btnClearAll: Button
    private val prefsName = "trainer_prefs"
    private val keyHistory = "training_history"

    private val items = mutableListOf<JSONObject>()
    private lateinit var adapter: HistoryAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_history)

        rvHistory = findViewById(R.id.rvHistory)
        btnClearAll = findViewById(R.id.btnClearAll)

        adapter = HistoryAdapter(items,
            onClick = { pos -> openSummaryFor(pos) },
            onLongClick = { pos -> confirmDeleteAt(pos) }
        )

        rvHistory.layoutManager = LinearLayoutManager(this)
        rvHistory.adapter = adapter
        rvHistory.addItemDecoration(DividerItemDecoration(this, DividerItemDecoration.VERTICAL))

        btnClearAll.setOnClickListener { confirmClearAll() }

        loadHistory()
    }

    private fun loadHistory() {
        items.clear()
        val prefs = getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(keyHistory, null) ?: "[]"
        try {
            val arr = JSONArray(jsonStr)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                items.add(obj)
            }
        } catch (e: Exception) {
            // invalid json -> ignore
        }
        adapter.notifyDataSetChanged()
    }

    private fun saveHistoryArray(arr: JSONArray) {
        getSharedPreferences(prefsName, Context.MODE_PRIVATE)
            .edit()
            .putString(keyHistory, arr.toString())
            .apply()
        loadHistory()
    }

    private fun confirmDeleteAt(pos:  Int) {
        val item = items.getOrNull(pos) ?: return
        val dateStr = formatTimestamp(item.optLong("timestamp", 0L))
        AlertDialog.Builder(this)
            .setTitle("Usuń trening")
            .setMessage("Czy na pewno chcesz usunąć trening z dnia $dateStr? ")
            .setPositiveButton("Usuń") { _, _ ->
                deleteAt(pos)
                Toast.makeText(this, "Usunięto trening", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun deleteAt(pos: Int) {
        val prefs = getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val jsonStr = prefs.getString(keyHistory, "[]") ?: "[]"
        try {
            val arr = JSONArray(jsonStr)
            val newArr = JSONArray()
            for (i in 0 until arr.length()) {
                if (i == pos) continue
                newArr.put(arr.get(i))
            }
            saveHistoryArray(newArr)
        } catch (e: Exception) {
            // fallback: reload
            loadHistory()
        }
    }

    private fun confirmClearAll() {
        AlertDialog.Builder(this)
            .setTitle("Wyczyść historię")
            .setMessage("Czy na pewno usunąć wszystkie zapisane treningi?")
            .setPositiveButton("Tak") { _, _ ->
                saveHistoryArray(JSONArray())
            }
            .setNegativeButton("Nie", null)
            .show()
    }

    private fun openSummaryFor(pos: Int) {
        val item = items.getOrNull(pos) ?: return
        // read fields safely and forward to SummaryActivity
        val duration = item.optLong("duration_sec", 0L)
        val distance = item.optDouble("distance_m", 0.0)
        val rounds = item.optInt("rounds", 0)
        val mode = item.optString("mode", "Indoor")
        val route = try {
            val r = item.optJSONArray("route")
            r?.toString() ?: "[]"
        } catch (e: Exception) { "[]" }

        val intent = Intent(this, SummaryActivity::class.java)
        intent.putExtra(SummaryActivity.EXTRA_DURATION_SEC, duration)
        intent.putExtra(SummaryActivity.EXTRA_DISTANCE_M, distance)
        intent.putExtra(SummaryActivity.EXTRA_ROUNDS, rounds)
        intent.putExtra(SummaryActivity.EXTRA_MODE, mode)
        intent.putExtra(SummaryActivity.EXTRA_ROUTE_JSON, route)
        // inform SummaryActivity that we open an already-saved record
        intent.putExtra(SummaryActivity.EXTRA_FROM_HISTORY, true)
        startActivity(intent)
    }

    private fun formatTimestamp(ts: Long): String {
        return if (ts <= 0L) "-" else DateFormat.getDateTimeInstance().format(Date(ts))
    }

    // Adapter inside file for convenience (you can split to separate file)
    class HistoryAdapter(
        private val items: List<JSONObject>,
        private val onClick: (Int) -> Unit,
        private val onLongClick: (Int) -> Unit
    ) : RecyclerView.Adapter<HistoryAdapter.VH>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_history, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val obj = items[position]
            holder.bind(obj, position, onClick, onLongClick)
        }

        override fun getItemCount(): Int = items.size

        class VH(view: View) : RecyclerView.ViewHolder(view) {
            private val tvDate: TextView = view.findViewById(R.id.tvHistDate)
            private val tvMode: TextView = view.findViewById(R.id.tvHistMode)
            private val tvDuration: TextView = view.findViewById(R.id.tvHistDuration)
            private val tvDistance: TextView = view.findViewById(R.id.tvHistDistance)

            fun bind(obj: JSONObject, pos: Int, onClick: (Int) -> Unit, onLongClick: (Int) -> Unit) {
                val ts = obj.optLong("timestamp", 0L)
                val duration = obj.optLong("duration_sec", 0L)
                val distance = obj.optDouble("distance_m", 0.0)
                val mode = obj.optString("mode", "Indoor")

                tvDate.text = if (ts > 0L) DateFormat.getDateTimeInstance().format(Date(ts)) else "-"
                tvMode.text = mode
                tvDuration.text = formatDuration(duration)
                tvDistance.text = formatDistance(distance)

                itemView.setOnClickListener { onClick(bindingAdapterPosition) }
                itemView.setOnLongClickListener {
                    onLongClick(bindingAdapterPosition)
                    true
                }
            }

            private fun formatDuration(sec: Long): String {
                val s = sec % 60
                val m = (sec / 60) % 60
                val h = sec / 3600
                return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
            }

            private fun formatDistance(m: Double): String {
                return if (m >= 1000.0) {
                    String.format(Locale.getDefault(), "%.2f km", m / 1000.0)
                } else {
                    String.format(Locale.getDefault(), "%.0f m", m)
                }
            }
        }
    }
}