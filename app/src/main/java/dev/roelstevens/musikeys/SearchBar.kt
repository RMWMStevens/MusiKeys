package dev.roelstevens.musikeys

import android.app.Activity
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView

/** The fixed search field of one song screen. Its query stays in memory only. */
class SearchBar(
    private val activity: Activity,
    private val header: View,
    private val list: ListView,
    private val listHeader: View,
    private val onQuery: (String) -> Unit,
    private val onOpenChange: (Boolean) -> Unit,
    private val onKeyboardChange: (Boolean) -> Unit = {},
) {
    var isOpen = false
        private set
    var query = ""
        private set
    var keyboardVisible = false
        private set

    private val back = header.findViewById<View>(R.id.search_back)
    private val input = header.findViewById<EditText>(R.id.search_input)
    private val clear = header.findViewById<View>(R.id.search_clear)
    private val count = header.findViewById<TextView>(R.id.search_count)
    private val contentHeight get() = header.layoutParams.height
    private val listBottom = list.paddingBottom
    private val ime = activity.getSystemService(InputMethodManager::class.java)
    private var imeBottom = 0
    private var writing = false
    private var resultCount = 0

    private val showIme = Runnable {
        if (isOpen) ime.showSoftInput(input, 0)
    }

    init {
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        input.imeOptions = EditorInfo.IME_ACTION_SEARCH or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        input.isSaveEnabled = false
        input.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: Editable?) {
                if (writing) return
                query = text?.toString().orEmpty()
                clear.visibility = visibleIf(query.isNotEmpty())
                onQuery(query)
                showCount()
                scrollToSearchTop()
            }
        })
        input.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            hideKeyboard()
            true
        }
        clear.setOnClickListener {
            input.setText("")
            showKeyboard()
        }
        back.setOnClickListener { close() }
    }

    fun setFaces(plain: Typeface) {
        input.typeface = plain
        count.typeface = plain
    }

    /** Opens the field and asks for the keyboard. An existing query is retained. */
    fun open() {
        if (isOpen) {
            showKeyboard()
            return
        }
        isOpen = true
        header.visibility = View.VISIBLE
        setListOpen(true)
        writeText(query)
        clear.visibility = visibleIf(query.isNotEmpty())
        showCount()
        onQuery(query)
        onOpenChange(true)
        scrollToSearchTop()
        showKeyboard()
    }

    /** Closes the field and restores the unfiltered list. */
    fun close() {
        val wasOpen = isOpen
        isOpen = false
        query = ""
        writeText("")
        clear.visibility = View.GONE
        count.visibility = View.GONE
        hideKeyboard()
        header.visibility = View.GONE
        setListOpen(false)
        if (wasOpen) {
            onQuery(query)
            onOpenChange(false)
        }
    }

    /** The phone's back: first the keyboard, then the field. */
    fun back(): Boolean {
        if (!isOpen) return false
        if (keyboardVisible) hideKeyboard() else close()
        return true
    }

    fun hideKeyboard() {
        input.removeCallbacks(showIme)
        input.clearFocus()
        ime.hideSoftInputFromWindow(input.windowToken, 0)
        setKeyboardVisible(false, 0)
    }

    fun setKeyboardVisible(visible: Boolean, bottom: Int) {
        val changed = keyboardVisible != visible
        keyboardVisible = visible
        imeBottom = if (visible) bottom else 0
        updateListInsets()
        if (!changed) return
        onKeyboardChange(visible)
    }

    private fun setListOpen(open: Boolean) {
        listHeader.visibility = visibleIf(!open)
        // ListView treats a header height of 0 as wrap_content; 1 px keeps the hidden header out of scroll corrections
        listHeader.layoutParams.height = if (open) 1 else ViewGroup.LayoutParams.WRAP_CONTENT
        listHeader.requestLayout()
        list.clipToPadding = open
        list.requestLayout()
        updateListInsets()
    }

    private fun updateListInsets() {
        val top = if (isOpen) contentHeight else 0
        val bottom = listBottom + if (keyboardVisible) imeBottom else 0
        list.setPadding(list.paddingLeft, top, list.paddingRight, bottom)
    }

    /** Puts the first result below the fixed field; the list adds its top padding to a y of zero itself. */
    private fun scrollToSearchTop() {
        list.post {
            if (isOpen) list.setSelectionFromTop(list.headerViewsCount, 0)
        }
    }

    /** Keeps typing in the field when new rows take the focus during a layout. */
    fun keepFocus() {
        if (!isOpen || input.isFocused) return
        input.post {
            if (isOpen && !input.isFocused) input.requestFocus()
        }
    }

    fun setResultCount(number: Int) {
        resultCount = number
        count.text = if (number == 0) {
            activity.getString(R.string.no_songs_found)
        } else {
            activity.resources.getQuantityString(R.plurals.search_results, number, number)
        }
        showCount()
    }

    private fun showKeyboard() {
        if (!isOpen) return
        input.requestFocus()
        input.removeCallbacks(showIme)
        input.post(showIme)
    }

    private fun writeText(text: String) {
        writing = true
        input.setText(text)
        input.setSelection(text.length)
        writing = false
    }

    private fun showCount() {
        count.visibility = visibleIf(isOpen && query.isNotEmpty())
        if (count.visibility == View.VISIBLE && resultCount == 0) {
            count.text = activity.getString(R.string.no_songs_found)
        }
        val dimension = if (count.visibility == View.VISIBLE) {
            R.dimen.search_header_height
        } else {
            R.dimen.search_header_empty_height
        }
        val height = activity.resources.getDimensionPixelSize(dimension)
        if (header.layoutParams.height != height) {
            header.layoutParams.height = height
            header.requestLayout()
        }
        updateListInsets()
    }
}
