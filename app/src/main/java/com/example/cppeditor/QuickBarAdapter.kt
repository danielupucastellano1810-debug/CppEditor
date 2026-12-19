package com.example.cppeditor

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * Adaptador para la barra táctil deslizable inferior.
 * Soporta acciones con texto, con ícono vectorial o ambas.
 */
class QuickBarAdapter(
    private val actions: List<QuickAction>,
    private val onActionClick: (QuickAction) -> Unit
) : RecyclerView.Adapter<QuickBarAdapter.ViewHolder>() {

    data class QuickAction(
        val id: String,
        val label: String = "",
        val iconRes: Int? = null
    )

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val textView: TextView = view.findViewById(R.id.quickSymbolText)
        val iconView: ImageView = view.findViewById(R.id.quickSymbolIcon)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_quick_symbol, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val action = actions[position]
        if (action.iconRes != null) {
            holder.iconView.setImageResource(action.iconRes)
            holder.iconView.visibility = View.VISIBLE
            holder.textView.visibility = View.GONE
        } else {
            holder.iconView.visibility = View.GONE
            holder.textView.text = action.label
            holder.textView.visibility = View.VISIBLE
        }
        holder.itemView.setOnClickListener { onActionClick(action) }
    }

    override fun getItemCount(): Int = actions.size
}
