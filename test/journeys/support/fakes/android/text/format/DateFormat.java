package android.text.format;
import android.content.Context;
public class DateFormat {
    public static java.text.DateFormat getTimeFormat(Context c) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f;
    }
}
