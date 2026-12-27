package android.widget;

import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import java.util.ArrayList;

/** A text field whose Editable tells the watchers of each change, as Android's does. */
public class EditText extends TextView {
    int selStart, selEnd;
    final Editable editable = new Editable() {
        final StringBuilder b = new StringBuilder();
        void changed() { selStart = Math.min(selStart, b.length()); selEnd = Math.min(selEnd, b.length()); for (TextWatcher w : new ArrayList<>(watchers)) w.afterTextChanged(this); }
        public int length() { return b.length(); }
        public char charAt(int i) { return b.charAt(i); }
        public CharSequence subSequence(int s, int e) { return b.subSequence(s, e); }
        public String toString() { return b.toString(); }
        public void clear() { b.setLength(0); selStart = selEnd = 0; changed(); }
        public Editable replace(int s, int e, CharSequence t) { b.replace(s, e, t.toString()); selStart = selEnd = s + t.length(); changed(); return this; }
        public Editable delete(int s, int e) { b.delete(s, e); selStart = selEnd = s; changed(); return this; }
        public Editable insert(int at, CharSequence t) { return replace(at, at, t); }
        public Editable append(CharSequence t) { return replace(b.length(), b.length(), t); }
    };
    public EditText(Context c) { super(c); }
    @Override public Editable getText() { return editable; }
    @Override public void setText(CharSequence t) {
        String s = t == null ? "" : t.toString();
        editable.replace(0, editable.length(), s);
    }
    @Override public int length() { return editable.length(); }
    public int getSelectionStart() { return selStart; }
    public int getSelectionEnd() { return selEnd; }
    public void setSelection(int at) { selStart = selEnd = at; }
    public void setSelection(int a, int b) { selStart = a; selEnd = b; }
    @Override public String words() { String t = editable.toString(); return t.isEmpty() && hint != null ? "[" + hint + "]" : t; }
}
