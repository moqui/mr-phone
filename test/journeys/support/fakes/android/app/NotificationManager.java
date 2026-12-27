package android.app;

import android.service.notification.StatusBarNotification;
import fake.Phone;
import java.util.*;

/** The fake phone's notification shade: channels the user may have changed, the active notifications, every post. */
public class NotificationManager {
    public static final int IMPORTANCE_NONE = 0, IMPORTANCE_MIN = 1, IMPORTANCE_LOW = 2, IMPORTANCE_DEFAULT = 3, IMPORTANCE_HIGH = 4;
    public void createNotificationChannel(NotificationChannel c) {
        NotificationChannel had = Phone.now.channels.get(c.id);
        if (had == null) Phone.now.channels.put(c.id, c);
    }
    public void createNotificationChannels(List<NotificationChannel> list) { for (NotificationChannel c : list) createNotificationChannel(c); }
    public NotificationChannel getNotificationChannel(String id) { return Phone.now.channels.get(id); }
    public boolean areNotificationsEnabled() { return Phone.now.notificationsEnabled; }
    public boolean canUseFullScreenIntent() { return Phone.now.fullScreenAllowed; }
    public void notify(int id, Notification n) { notify(null, id, n); }
    public void notify(String tag, int id, Notification n) {
        if (!Phone.now.notificationsEnabled) return;
        Phone.now.active.put(Phone.key(tag, id), n);
        Phone.now.posts.add("notify " + Phone.key(tag, id));
    }
    public void cancel(int id) { cancel(null, id); }
    public void cancel(String tag, int id) {
        if (Phone.now.active.remove(Phone.key(tag, id)) != null) Phone.now.posts.add("cancel " + Phone.key(tag, id));
    }
    public StatusBarNotification[] getActiveNotifications() {
        List<StatusBarNotification> list = new ArrayList<>();
        for (Map.Entry<String, Notification> e : Phone.now.active.entrySet()) {
            String[] k = e.getKey().split("#");
            list.add(new StatusBarNotification(k[0].isEmpty() ? null : k[0], Integer.parseInt(k[1]), e.getValue()));
        }
        if (Phone.now.foregroundId != null) list.add(new StatusBarNotification(null, Phone.now.foregroundId, Phone.now.foreground));
        return list.toArray(new StatusBarNotification[0]);
    }
}
