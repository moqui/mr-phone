package androidx.core.widget

import android.text.Editable
import android.text.TextWatcher
import android.widget.TextView

fun TextView.doAfterTextChanged(action: (text: Editable?) -> Unit): TextWatcher {
    val watcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) = action(s)
    }
    addTextChangedListener(watcher)
    return watcher
}
