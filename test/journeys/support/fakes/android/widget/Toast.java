package android.widget;
import android.content.Context;
public class Toast {
    public static final int LENGTH_SHORT = 0, LENGTH_LONG = 1;
    final CharSequence text;
    Toast(CharSequence t) { text = t; }
    public static Toast makeText(Context c, CharSequence t, int d) { return new Toast(t); }
    public static Toast makeText(Context c, int id, int d) { return new Toast(c.getString(id)); }
    public void show() { fake.Phone.now.toasts.add(String.valueOf(text)); }
}
