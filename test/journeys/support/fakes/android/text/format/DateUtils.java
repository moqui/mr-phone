package android.text.format;
import android.content.Context;
/** Dates shown in UTC with a fixed pattern; "today" is never true, so no step reads the wall clock. */
public class DateUtils {
    public static final int FORMAT_SHOW_TIME = 1, FORMAT_SHOW_DATE = 16, FORMAT_ABBREV_MONTH = 0x10000;
    public static boolean isToday(long when) { return false; }
    public static String formatDateTime(Context c, long millis, int flags) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat((flags & FORMAT_SHOW_TIME) != 0 ? "HH:mm" : "MMM d", java.util.Locale.ROOT);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        return f.format(new java.util.Date(millis));
    }
}
