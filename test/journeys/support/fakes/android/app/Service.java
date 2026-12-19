package android.app;
import android.content.ContextWrapper;
import fake.Phone;
public class Service extends ContextWrapper {
    public static final int STOP_FOREGROUND_REMOVE = 1;
    public void onCreate() {}
    public void onDestroy() {}
    public final void startForeground(int id, Notification n) { Phone.now.foregroundId = id; Phone.now.foreground = n; Phone.now.posts.add("foreground " + id); }
    public final void startForeground(int id, Notification n, int type) { startForeground(id, n); }
    public final void stopForeground(int flags) { if (Phone.now.foregroundId != null) Phone.now.posts.add("stop foreground " + Phone.now.foregroundId); Phone.now.foregroundId = null; Phone.now.foreground = null; }
}
