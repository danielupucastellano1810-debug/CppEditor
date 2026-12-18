package com.example.cppeditor

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * Adaptador para la barra horizontal de símbolos C++.
 * Cada elemento inserta su símbolo en la posición actual del cursor.
 */
class QuickBarAdapter(
    private val symbols: List<String>,
    private val onSymbolClick: (String) -> Unit
) : RecyclerView.Adapter<QuickBarAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val textView: TextView = view.findViewById(R.id.quickSymbolText)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_quick_symbol, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val symbol = symbols[position]
        holder.textView.text = symbol
        holder.textView.setOnClickListener { onSymbolClick(symbol) }
    }

    override fun getItemCount(): Int = symbols.size
}
