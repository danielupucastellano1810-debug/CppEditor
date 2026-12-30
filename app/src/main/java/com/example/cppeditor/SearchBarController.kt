package com.example.cppeditor

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import com.example.cppeditor.editor.BufferSearchEngine
import com.example.cppeditor.editor.SearchMatch

class SearchBarController(
    private val activity: MainActivity,
    private val editorView: EditorView,
    private val applyPressFeedback: (View) -> Unit
) {
    private var barView: View? = null
    private var caseSensitive = false
    private var wholeWord = false
    private var matches: List<SearchMatch> = emptyList()
    private var matchIndex = -1

    val isVisible: Boolean
        get() = barView?.visibility == View.VISIBLE

    fun hideAndClear() {
        barView?.visibility = View.GONE
        editorView.dismissAutocomplete()
        editorView.clearSearchHighlights()
    }

    fun clearMatchesOnTabSwitch() {
        matches = emptyList()
        matchIndex = -1
        editorView.clearSearchHighlights()
    }

    fun toggle() {
        val existing = barView
        if (existing != null) {
            val show = existing.visibility != View.VISIBLE
            existing.visibility = if (show) View.VISIBLE else View.GONE
            if (!show) {
                hideAndClear()
            } else {
                editorView.setSearchHighlights(matches, matchIndex)
            }
            return
        }

        val parent = editorView.parent as? ViewGroup ?: return
        val editorIndex = parent.indexOfChild(editorView)
        if (editorIndex < 0) return

        val d = activity.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()
        val secondaryTint = ColorStateList.valueOf(ContextCompat.getColor(activity, R.color.text_secondary))

        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF181C22.toInt())
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val rowFind = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36f))
        }

        val findBox = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_search_input)
            setPadding(dp(10f), 0, dp(8f), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }

        val ivFindIcon = ImageView(activity).apply {
            setImageResource(R.drawable.ic_search)
            ImageViewCompat.setImageTintList(this, secondaryTint)
            alpha = 0.85f
            layoutParams = LinearLayout.LayoutParams(dp(16f), dp(16f)).apply { marginEnd = dp(8f) }
        }

        val etFind = EditText(activity).apply {
            hint = "Buscar..."
            textSize = 13f
            background = null
            setPadding(0, 0, 0, 0)
            setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(activity, R.color.text_muted))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setSingleLine(true)
        }

        val tvCount = TextView(activity).apply {
            text = "0/0"
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
            setPadding(dp(6f), 0, 0, 0)
        }

        findBox.addView(ivFindIcon)
        findBox.addView(etFind)
        findBox.addView(tvCount)

        fun makeActionButton(contentDesc: String): ImageButton = ImageButton(activity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(34f), dp(34f)).apply { marginStart = dp(6f) }
            background = ContextCompat.getDrawable(activity, R.drawable.bg_btn_icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            ImageViewCompat.setImageTintList(this, secondaryTint)
            this.contentDescription = contentDesc
            applyPressFeedback(this)
        }

        val btnCase = AppCompatButton(activity).apply {
            text = "Aa"
            textSize = 11.5f
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(9f), 0, dp(9f), 0)
            background = ContextCompat.getDrawable(activity, R.drawable.bg_btn_settings)
            setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
            alpha = 0.6f
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34f)).apply {
                marginStart = dp(6f)
            }
            applyPressFeedback(this)
        }

        val btnPrev = makeActionButton("Coincidencia anterior").apply {
            setImageResource(R.drawable.ic_chevron_down)
            rotation = 180f
        }
        val btnNext = makeActionButton("Siguiente coincidencia").apply {
            setImageResource(R.drawable.ic_chevron_down)
        }
        val btnClose = TextView(activity).apply {
            text = "×"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(activity, R.color.text_secondary))
            background = ContextCompat.getDrawable(activity, R.drawable.bg_btn_icon)
            layoutParams = LinearLayout.LayoutParams(dp(34f), dp(34f)).apply { marginStart = dp(6f) }
            applyPressFeedback(this)
        }

        rowFind.addView(findBox)
        rowFind.addView(btnCase)
        rowFind.addView(btnPrev)
        rowFind.addView(btnNext)
        rowFind.addView(btnClose)

        val rowReplace = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36f)).apply {
                topMargin = dp(6f)
            }
        }

        val etReplace = EditText(activity).apply {
            hint = "Reemplazar con..."
            textSize = 13f
            setBackgroundResource(R.drawable.bg_search_input)
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(activity, R.color.text_muted))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            setSingleLine(true)
        }

        fun makeReplaceButton(label: String): AppCompatButton = AppCompatButton(activity).apply {
            text = label
            textSize = 11.5f
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            setPadding(dp(11f), 0, dp(11f), 0)
            background = ContextCompat.getDrawable(activity, R.drawable.bg_btn_settings)
            setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34f)).apply {
                marginStart = dp(6f)
            }
            applyPressFeedback(this)
        }

        val btnReplaceOne = makeReplaceButton("Reemplazar")
        val btnReplaceAll = makeReplaceButton("Todo")

        rowReplace.addView(etReplace)
        rowReplace.addView(btnReplaceOne)
        rowReplace.addView(btnReplaceAll)

        bar.addView(rowFind)
        bar.addView(rowReplace)

        fun refreshMatches(scrollToCurrent: Boolean) {
            val query = etFind.text?.toString().orEmpty()
            val text = editorView.text?.toString().orEmpty()
            matches = BufferSearchEngine.findMatches(
                text = text,
                query = query,
                caseSensitive = caseSensitive,
                wholeWord = wholeWord
            )
            matchIndex = if (matches.isEmpty()) {
                -1
            } else {
                BufferSearchEngine.indexClosestToCursor(matches, editorView.selectionStart.coerceAtLeast(0))
            }
            tvCount.text = if (matches.isEmpty()) "0/0" else "${matchIndex + 1}/${matches.size}"
            editorView.setSearchHighlights(matches, matchIndex)

            if (scrollToCurrent && matchIndex in matches.indices) {
                val m = matches[matchIndex]
                editorView.dismissAutocomplete()
                editorView.scrollToOffsetPreview(m.start)
            }
        }

        etFind.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = refreshMatches(scrollToCurrent = false)
        })

        btnCase.setOnClickListener {
            caseSensitive = !caseSensitive
            btnCase.alpha = if (caseSensitive) 1f else 0.6f
            refreshMatches(scrollToCurrent = false)
        }

        btnPrev.setOnClickListener {
            if (matches.isEmpty()) refreshMatches(scrollToCurrent = false)
            if (matches.isNotEmpty()) {
                matchIndex = BufferSearchEngine.previousIndex(matchIndex, matches.size)
                tvCount.text = "${matchIndex + 1}/${matches.size}"
                val m = matches[matchIndex]
                editorView.setSearchHighlights(matches, matchIndex)
                editorView.dismissAutocomplete()
                editorView.scrollToOffsetPreview(m.start)
            }
        }

        btnNext.setOnClickListener {
            if (matches.isEmpty()) refreshMatches(scrollToCurrent = false)
            if (matches.isNotEmpty()) {
                matchIndex = BufferSearchEngine.nextIndex(matchIndex, matches.size)
                tvCount.text = "${matchIndex + 1}/${matches.size}"
                val m = matches[matchIndex]
                editorView.setSearchHighlights(matches, matchIndex)
                editorView.dismissAutocomplete()
                editorView.scrollToOffsetPreview(m.start)
            }
        }

        btnReplaceOne.setOnClickListener {
            val query = etFind.text?.toString().orEmpty()
            if (query.isEmpty()) return@setOnClickListener
            if (matches.isEmpty()) refreshMatches(scrollToCurrent = false)
            val currentMatch = matches.getOrNull(matchIndex) ?: return@setOnClickListener
            val replacement = etReplace.text?.toString().orEmpty()
            editorView.replaceRangeAtomic(currentMatch.start, currentMatch.end, replacement)
            refreshMatches(scrollToCurrent = false)
        }

        btnReplaceAll.setOnClickListener {
            val query = etFind.text?.toString().orEmpty()
            if (query.isEmpty()) return@setOnClickListener
            val replacement = etReplace.text?.toString().orEmpty()
            val count = editorView.replaceAllMatches(
                query = query,
                replacement = replacement,
                caseSensitive = caseSensitive,
                wholeWord = wholeWord
            )
            Toast.makeText(activity, "Reemplazos: $count", Toast.LENGTH_SHORT).show()
            refreshMatches(scrollToCurrent = false)
        }

        btnClose.setOnClickListener { hideAndClear() }

        parent.addView(bar, editorIndex)
        barView = bar
        etFind.requestFocus()
    }
}
