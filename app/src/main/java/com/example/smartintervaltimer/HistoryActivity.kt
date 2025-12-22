package com.example.smartintervaltimer

import android.annotation.SuppressLint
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
import androidx.lifecycle.Observer
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.chip.Chip
import com.example.smartintervaltimer.data.TrainingRecord
import com.example.smartintervaltimer.data.TrainingRepository
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.*

class HistoryActivity : AppCompatActivity() {

    private lateinit var rvHistory: RecyclerView
    private lateinit var btnClearAll: Button
    private lateinit var tvHistoryEmpty: TextView

    private val items = mutableListOf<TrainingRecord>()
    private lateinit var adapter: HistoryAdapter
    private lateinit var repo: TrainingRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_history)

        rvHistory = findViewById(R.id.rvHistory)
        btnClearAll = findViewById(R.id.btnClearAll)
        tvHistoryEmpty = findViewById(R.id.tvHistoryEmpty)

        repo = TrainingRepository.getInstance(applicationContext)

        adapter = HistoryAdapter(items,
            onClick = { pos -> openSummaryFor(pos) },
            onLongClick = { pos -> confirmDeleteAt(pos) }
        )

        rvHistory.layoutManager = LinearLayoutManager(this)
        rvHistory.adapter = adapter
        rvHistory.addItemDecoration(DividerItemDecoration(this, DividerItemDecoration.VERTICAL))

        btnClearAll.setOnClickListener { confirmClearAll() }

        // observe LiveData from Room
        repo.getAllLive().observe(this, Observer { list ->
            items.clear()
            items.addAll(list)
            adapter.notifyDataSetChanged()
            tvHistoryEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            rvHistory.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        })
    }

    private fun confirmDeleteAt(pos: Int) {
        val item = items.getOrNull(pos) ?: return
        val dateStr = formatTimestamp(item.timestamp)
        MaterialAlertDialogBuilder(this)
            .setTitle("Usuń rekord")
            .setMessage("Czy na pewno chcesz usunąć trening z dnia $dateStr?")
            .setPositiveButton("Usuń") { _, _ ->
                lifecycleScope.launch {
                    repo.delete(item)
                    Toast.makeText(this@HistoryActivity, "Usunięto trening", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun confirmClearAll() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Wyczyść historię")
            .setMessage("Czy na pewno usunąć wszystkie zapisane treningi?")
            .setPositiveButton("Tak") { _, _ ->
                lifecycleScope.launch {
                    repo.deleteAll()
                }
            }
            .setNegativeButton("Nie", null)
            .show()
    }

    private fun openSummaryFor(pos: Int) {
        val item = items.getOrNull(pos) ?: return
        val intent = Intent(this, SummaryActivity::class.java)
        intent.putExtra(SummaryActivity.EXTRA_DURATION_SEC, item.durationSec)
        intent.putExtra(SummaryActivity.EXTRA_DISTANCE_M, item.distanceM)
        intent.putExtra(SummaryActivity.EXTRA_ROUNDS, item.rounds)
        intent.putExtra(SummaryActivity.EXTRA_MODE, item.mode)
        intent.putExtra(SummaryActivity.EXTRA_ROUTE_JSON, item.routeJson)
        intent.putExtra(SummaryActivity.EXTRA_FROM_HISTORY, true)
        startActivity(intent)
    }

    private fun formatTimestamp(ts: Long): String {
        return if (ts <= 0L) "-" else DateFormat.getDateTimeInstance().format(Date(ts))
    }

    // Adapter for TrainingRecord
    class HistoryAdapter(
        private val items: List<TrainingRecord>,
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
            private val tvMode:  Chip = view.findViewById(R. id.tvHistMode)

            private val tvDuration: TextView = view.findViewById(R.id.tvHistDuration)
            private val tvDistance: TextView = view.findViewById(R.id.tvHistDistance)

            fun bind(obj: TrainingRecord, pos: Int, onClick: (Int) -> Unit, onLongClick: (Int) -> Unit) {
                tvDate.text = if (obj.timestamp > 0L) DateFormat.getDateTimeInstance().format(Date(obj.timestamp)) else "-"
                tvMode.text = obj.mode
                tvDuration.text = formatDuration(obj.durationSec)
                tvDistance.text = formatDistance(obj.distanceM)

                itemView.setOnClickListener { onClick(bindingAdapterPosition) }
                itemView.setOnLongClickListener {
                    onLongClick(bindingAdapterPosition)
                    true
                }
            }

            @SuppressLint("DefaultLocale")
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