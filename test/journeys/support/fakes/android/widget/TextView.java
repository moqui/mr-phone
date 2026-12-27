package android.widget;

import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextWatcher;
import java.util.ArrayList;
import java.util.List;

public class TextView extends android.view.View {
    CharSequence text = "", hint, error; float textSize; int color, gravity, maxWidth, maxLines, inputType; Typeface typeface;
    boolean allCaps = true, selectable, singleLine; final List<TextWatcher> watchers = new ArrayList<>();
    public TextView(Context c) { super(c); }
    public CharSequence getText() { return text; }
    public void setText(CharSequence t) { text = t == null ? "" : t; for (TextWatcher w : new ArrayList<>(watchers)) w.afterTextChanged(null); }
    public void setText(int id) { setText(context.getString(id)); }
    public int length() { return text.length(); }
    public void setTextSize(float s) { textSize = s; }
    public void setTextSize(int unit, float s) { textSize = s; }
    public float getTextSize() { return textSize; }
    public void setTextColor(int c) { color = c; }
    public int getCurrentTextColor() { return color; }
    public void setHintTextColor(int c) {}
    public void setHighlightColor(int c) {}
    public int getHighlightColor() { return 0; }
    public void setGravity(int g) { gravity = g; }
    public int getGravity() { return gravity; }
    public void setTypeface(Typeface t) { typeface = t; }
    public Typeface getTypeface() { return typeface; }
    public void setHint(CharSequence h) { hint = h; }
    public CharSequence getHint() { return hint; }
    public void setError(CharSequence e) { error = e; }
    public CharSequence getError() { return error; }
    public void setAllCaps(boolean b) { allCaps = b; }
    public boolean isAllCaps() { return allCaps; }
    public void setMaxWidth(int w) { maxWidth = w; }
    public int getMaxWidth() { return maxWidth; }
    public void setMaxLines(int m) { maxLines = m; }
    public int getMaxLines() { return maxLines; }
    public void setMinWidth(int w) {}
    public int getMinWidth() { return 0; }
    public void setMinHeight(int h) {}
    public int getMinHeight() { return 0; }
    public void setLineSpacing(float a, float m) {}
    public void setTextIsSelectable(boolean b) { selectable = b; }
    public void setSingleLine() { singleLine = true; }
    public void setSingleLine(boolean b) { singleLine = b; }
    public void setInputType(int t) { inputType = t; }
    public int getInputType() { return inputType; }
    public void setLetterSpacing(float s) {}
    public float getLetterSpacing() { return 0; }
    public void setIncludeFontPadding(boolean b) {}
    public boolean getIncludeFontPadding() { return true; }
    public void setFontFeatureSettings(String s) {}
    public String getFontFeatureSettings() { return null; }
    public void setCursorVisible(boolean b) {}
    public boolean isCursorVisible() { return true; }
    public void setShowSoftInputOnFocus(boolean b) {}
    public boolean getShowSoftInputOnFocus() { return false; }
    public void setEllipsize(Object e) {}
    public void addTextChangedListener(TextWatcher w) { watchers.add(w); }
    public void removeTextChangedListener(TextWatcher w) { watchers.remove(w); }
    @Override public String words() {
        String t = text == null ? "" : text.toString();
        String d = super.words();
        return d.isEmpty() || d.equals(t) ? t : (t.isEmpty() ? d : t + " (" + d + ")");
    }
}
