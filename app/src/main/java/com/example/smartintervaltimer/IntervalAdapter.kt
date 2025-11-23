package com.example.smartintervaltimer

import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.EditText
import androidx.recyclerview.widget.RecyclerView

class IntervalAdapter(
    private val items: MutableList<IntervalItem>,
    private val onRemove: (position: Int) -> Unit
) : RecyclerView.Adapter<IntervalAdapter.VH>() {

    fun getItems(): List<IntervalItem> = items

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_interval, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    // add() wykonuje notifyItemInserted wewnątrz (wyłącznie tutaj)
    fun add(item: IntervalItem) {
        val pos = items.size
        items.add(item)
        notifyItemInserted(pos)
    }

    fun removeAt(position: Int) {
        if (position < 0 || position >= items.size) return
        items.removeAt(position)
        notifyItemRemoved(position)
        notifyItemRangeChanged(position, items.size - position)
    }

    inner class VH(view: View) : RecyclerView.ViewHolder(view) {
        private val etName: EditText = view.findViewById(R.id.etIntervalName)
        private val etDuration: EditText = view.findViewById(R.id.etIntervalDuration)
        private val btnRemove: ImageButton = view.findViewById(R.id.btnRemoveInterval)

        private var nameWatcher: TextWatcher? = null
        private var durationWatcher: TextWatcher? = null

        fun bind(item: IntervalItem) {
            // remove previous watchers
            nameWatcher?.let { etName.removeTextChangedListener(it) }
            durationWatcher?.let { etDuration.removeTextChangedListener(it) }

            etName.setText(item.name)
            etDuration.setText(item.duration.toString())

            nameWatcher = object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    val pos = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: return
                    items[pos].name = s?.toString() ?: ""
                }
                override fun afterTextChanged(s: Editable?) {}
            }
            etName.addTextChangedListener(nameWatcher)

            durationWatcher = object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    val pos = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: return
                    val v = s?.toString()?.toIntOrNull() ?: 0
                    items[pos].duration = v
                }
                override fun afterTextChanged(s: Editable?) {}
            }
            etDuration.addTextChangedListener(durationWatcher)

            btnRemove.setOnClickListener {
                val pos = bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: return@setOnClickListener
                onRemove(pos)
            }
        }
    }
}