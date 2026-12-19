package android.app;

import android.content.Context;
import android.content.DialogInterface;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import fake.Phone;
import java.util.ArrayList;
import java.util.List;

/** A dialog a step reads (title, message, items, buttons, view) and taps. Shown dialogs are on Phone.now.dialogs. */
public class AlertDialog implements DialogInterface {
    public static final int BUTTON_POSITIVE = -1, BUTTON_NEGATIVE = -2, BUTTON_NEUTRAL = -3;
    public static final List<AlertDialog> shown = new ArrayList<>();
    public CharSequence title, message; public CharSequence[] items; public OnClickListener itemsListener; public View view;
    public boolean[] checked; public boolean showing, dismissed;
    final Button[] buttons = new Button[3]; final Window window;
    final Context context;
    AlertDialog(Context c) { context = c; window = new Window(c); }
    public Button getButton(int which) { return buttons[-which - 1]; }
    public Window getWindow() { return window; }
    /** As Android's, a shown dialog has its three buttons; one with no text is GONE. */
    public void show() {
        for (int i = 0; i < 3; i++) if (buttons[i] == null) { buttons[i] = new Button(context); buttons[i].setVisibility(View.GONE); }
        showing = true; if (!shown.contains(this)) shown.add(this);
    }
    public void dismiss() { showing = false; dismissed = true; }
    public void cancel() { dismiss(); }
    public boolean isShowing() { return showing; }
    public void setCanceledOnTouchOutside(boolean b) {}
    /** Taps item [i] of its list. */
    public void choose(int i) { itemsListener.onClick(this, i); dismiss(); }
    public String words() {
        StringBuilder b = new StringBuilder().append(title).append(" | ").append(message);
        if (items != null) for (CharSequence i : items) b.append(" | ").append(i);
        for (Button x : buttons) if (x != null && x.getVisibility() == View.VISIBLE) b.append(" [").append(x.getText()).append(']');
        if (view != null) b.append(" | ").append(view.words());
        return b.toString();
    }
    public static class Builder {
        final AlertDialog d;
        public Builder(Context c) { d = new AlertDialog(c); }
        public Context getContext() { return d.context; }
        public Builder setTitle(CharSequence t) { d.title = t; return this; }
        public Builder setTitle(int id) { return setTitle(d.context.getString(id)); }
        public Builder setMessage(int id) { return setMessage(d.context.getString(id)); }
        public Builder setPositiveButton(int id, OnClickListener l) { return setPositiveButton(d.context.getString(id), l); }
        public Builder setNegativeButton(int id, OnClickListener l) { return setNegativeButton(d.context.getString(id), l); }
        public Builder setNeutralButton(int id, OnClickListener l) { return setNeutralButton(d.context.getString(id), l); }
        public Builder setMessage(CharSequence m) { d.message = m; return this; }
        public Builder setView(View v) { d.view = v; return this; }
        public Builder setItems(CharSequence[] items, OnClickListener l) { d.items = items; d.itemsListener = l; return this; }
        public Builder setMultiChoiceItems(CharSequence[] items, boolean[] checked, OnMultiChoiceClickListener l) { d.items = items; d.checked = checked; return this; }
        public Builder setCancelable(boolean b) { return this; }
        public Builder setOnDismissListener(OnDismissListener l) { return this; }
        private Builder button(int which, CharSequence text, OnClickListener l) {
            Button b = new Button(d.context);
            b.setText(text);
            b.setOnClickListener(v -> { if (l != null) l.onClick(d, which); d.dismiss(); });
            d.buttons[-which - 1] = b;
            return this;
        }
        public Builder setPositiveButton(CharSequence t, OnClickListener l) { return button(BUTTON_POSITIVE, t, l); }
        public Builder setNegativeButton(CharSequence t, OnClickListener l) { return button(BUTTON_NEGATIVE, t, l); }
        public Builder setNeutralButton(CharSequence t, OnClickListener l) { return button(BUTTON_NEUTRAL, t, l); }
        public AlertDialog create() { return d; }
        public AlertDialog show() { d.show(); return d; }
    }
}
