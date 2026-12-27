package android.service.notification;
import android.app.Notification;
public class StatusBarNotification {
    final String tag; final int id; final Notification n;
    public StatusBarNotification(String tag, int id, Notification n) { this.tag = tag; this.id = id; this.n = n; }
    public String getTag() { return tag; }
    public int getId() { return id; }
    public Notification getNotification() { return n; }
}
