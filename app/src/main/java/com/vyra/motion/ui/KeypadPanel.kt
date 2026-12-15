package com.vyra.motion.ui

import android.view.View
import android.widget.TextView
import com.vyra.motion.R
import com.vyra.motion.data.NumberEntry

/**
 * The number keypad that covers the bottom panel while a number is typed. [open] shows the current
 * number; the first digit typed replaces it. The check key hands the number to the caller, the cross
 * (or the back button) closes without changing anything.
 */
class KeypadPanel(private val root: View) {

    private val label: TextView = root.findViewById(R.id.keypadLabel)
    private val valueText: TextView = root.findViewById(R.id.keypadValue)
    private var entry: NumberEntry? = null
    private var onOk: ((Float) -> Unit)? = null

    val isOpen: Boolean get() = root.visibility == View.VISIBLE

    init {
        val digitIds = intArrayOf(
            R.id.key0, R.id.key1, R.id.key2, R.id.key3, R.id.key4,
            R.id.key5, R.id.key6, R.id.key7, R.id.key8, R.id.key9
        )
        for (digit in digitIds.indices) {
            root.findViewById<View>(digitIds[digit]).setOnClickListener { edit { it.digit(digit) } }
        }
        root.findViewById<View>(R.id.keyDot).setOnClickListener { edit { it.dot() } }
        root.findViewById<View>(R.id.keySign).setOnClickListener { edit { it.toggleSign() } }
        root.findViewById<View>(R.id.keyBack).setOnClickListener { edit { it.backspace() } }
        root.findViewById<View>(R.id.keyClear).setOnClickListener { edit { it.clear() } }
        root.findViewById<View>(R.id.keypadCancel).setOnClickListener { close() }
        root.findViewById<View>(R.id.keyOk).setOnClickListener {
            val value = entry?.value()
            val callback = onOk
            close()
            if (value != null && callback != null) callback(value)
        }
    }

    fun open(title: String, initial: String, ok: (Float) -> Unit) {
        label.text = title
        entry = NumberEntry(initial)
        onOk = ok
        show()
        root.visibility = View.VISIBLE
    }

    fun close() {
        root.visibility = View.GONE
        entry = null
        onOk = null
    }

    private fun edit(change: (NumberEntry) -> Unit) {
        val e = entry ?: return
        change(e)
        show()
    }

    private fun show() {
        valueText.text = entry?.shown() ?: ""
    }
}
