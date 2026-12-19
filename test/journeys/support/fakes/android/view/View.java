package android.view;

import android.content.Context;
import android.graphics.drawable.Drawable;

/** A view a step can read and tap: its words, its state, its children (in ViewGroup) and its listeners. */
public class View {
    public static final int VISIBLE = 0, INVISIBLE = 4, GONE = 8, IMPORTANT_FOR_ACCESSIBILITY_NO = 2, IMPORTANT_FOR_ACCESSIBILITY_YES = 1;
    public interface OnClickListener { void onClick(View v); }
    public interface OnLongClickListener { boolean onLongClick(View v); }
    public interface OnFocusChangeListener { void onFocusChange(View v, boolean focused); }
    protected final Context context;
    ViewGroup parent; int visibility = VISIBLE; boolean enabled = true, focusable, clickable, filterTouches, attached = true;
    float alpha = 1f; CharSequence description, tooltip; Drawable background; OnClickListener click; OnLongClickListener longClick;
    ViewGroup.LayoutParams params; Object tag; public int minimumWidth, minimumHeight, paddingTop; int importantForAccessibility;
    public View(Context c) { context = c; }
    public Context getContext() { return context; }
    public int getVisibility() { return visibility; }
    public void setVisibility(int v) { visibility = v; }
    public boolean isShown() { return visibility == VISIBLE && (parent == null ? attached : parent.isShown()); }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean e) { enabled = e; }
    public float getAlpha() { return alpha; }
    public void setAlpha(float a) { alpha = a; }
    public CharSequence getContentDescription() { return description; }
    public void setContentDescription(CharSequence d) { description = d; }
    public void setTooltipText(CharSequence t) { tooltip = t; }
    public CharSequence getTooltipText() { return tooltip; }
    public Drawable getBackground() { return background; }
    public void setBackground(Drawable d) { background = d; }
    public void setBackgroundColor(int c) {}
    public void setOnClickListener(OnClickListener l) { click = l; clickable = true; }
    public void setOnLongClickListener(OnLongClickListener l) { longClick = l; }
    public void setOnFocusChangeListener(OnFocusChangeListener l) {}
    public boolean performClick() { if (click == null) return false; click.onClick(this); return true; }
    public boolean performLongClick() { return longClick != null && longClick.onLongClick(this); }
    public boolean hasClick() { return click != null; }
    public void setPadding(int l, int t, int r, int b) { paddingTop = t; }
    public void setFocusable(boolean f) { focusable = f; }
    public boolean isFocusable() { return focusable; }
    public void setClickable(boolean c) { clickable = c; }
    public boolean requestFocus() { return true; }
    public boolean getFilterTouchesWhenObscured() { return filterTouches; }
    public void setFilterTouchesWhenObscured(boolean f) { filterTouches = f; }
    public ViewGroup.LayoutParams getLayoutParams() { return params; }
    public void setLayoutParams(ViewGroup.LayoutParams p) { params = p; }
    public void setTag(Object t) { tag = t; }
    public Object getTag() { return tag; }
    public void setMinimumWidth(int w) { minimumWidth = w; }
    public void setMinimumHeight(int h) { minimumHeight = h; }
    public void setElevation(float e) {}
    public float getElevation() { return 0; }
    public void setStateListAnimator(Object a) {}
    public Object getStateListAnimator() { return null; }
    public void setImportantForAccessibility(int i) { importantForAccessibility = i; }
    public int getImportantForAccessibility() { return importantForAccessibility; }
    public boolean performHapticFeedback(int f) { return true; }
    public boolean isAttachedToWindow() { return attached; }
    public ViewParent getParent() { return parent; }
    public boolean post(Runnable r) { return new android.os.Handler().post(r); }
    public int getHeight() { return 0; }
    public int getWidth() { return 0; }
    public int getScrollY() { return 0; }
    public void scrollTo(int x, int y) {}
    public View getRootView() { View v = this; while (v.parent != null) v = v.parent; return v; }
    /** The words of this view and its children, as a screen reader or a person reads them. */
    public String words() { return description == null ? "" : description.toString(); }
}
