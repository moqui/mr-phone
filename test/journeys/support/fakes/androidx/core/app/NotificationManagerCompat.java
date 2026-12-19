package androidx.core.app;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
public class NotificationManagerCompat {
    final NotificationManager m;
    NotificationManagerCompat(Context c) { m = c.getSystemService(NotificationManager.class); }
    public static NotificationManagerCompat from(Context c) { return new NotificationManagerCompat(c); }
    public void notify(String tag, int id, Notification n) {
        if (!fake.Phone.now.granted.contains("android.permission.POST_NOTIFICATIONS")) throw new SecurityException("POST_NOTIFICATIONS");
        m.notify(tag, id, n);
    }
    public void cancel(String tag, int id) { m.cancel(tag, id); }
    public boolean areNotificationsEnabled() { return m.areNotificationsEnabled(); }
}
