package fake;

import android.app.Notification;
import android.app.NotificationChannel;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import java.util.*;

/**
 * The fake phone that the released code runs on: its SIMs, Telecom, permissions, roles, notifications, toasts, the
 * activities it started and its storage. One per class loader, so each step starts on a fresh phone. Nothing here
 * reads the wall clock; the main thread's queue runs only when a step drains it.
 */
public final class Phone {
    public static Phone now = new Phone();

    public static final class Sim {
        public final int subId, slot; public final String carrier, handleId;
        public Sim(int subId, int slot, String carrier) { this.subId = subId; this.slot = slot; this.carrier = carrier; this.handleId = "icc" + subId; }
    }
    /** What Telecom does with placeCall. */
    public enum Place { OK, SECURITY, ERROR }

    public String packageName = "org.moqui.phone";
    public final Set<String> granted = new HashSet<>();
    public boolean dialerRole = true, smsRole = true, telecom = true, locked = false;
    public String defaultDialer = "org.moqui.phone", systemDialer = "com.android.dialer";
    /** Packages that open ACTION_DIAL. */
    public final List<String> dialers = new ArrayList<>(List.of("com.android.dialer"));
    public final List<Sim> sims = new ArrayList<>();
    public final Set<String> emergencyNumbers = new HashSet<>(List.of("911", "112"));
    public Place place = Place.OK;
    public final List<Uri> placed = new ArrayList<>();
    public final List<Bundle> placedExtras = new ArrayList<>();
    public final List<Intent> started = new ArrayList<>();
    public final List<String> toasts = new ArrayList<>();
    public final List<String> logs = new ArrayList<>();
    public final List<String> traces = new ArrayList<>();
    public final Map<String, FakePrefs> prefs = new HashMap<>();
    public final Map<String, String> contacts = new HashMap<>();
    public final List<Object[]> callLog = new ArrayList<>();
    public String callLogOrder;
    public int defaultSmsSub = 1;

    // the app's Rust library, as its Kotlin callers see it
    public int screenLook = 0;
    public final List<String> told = Collections.synchronizedList(new ArrayList<>());
    public final List<String> textsSent = new ArrayList<>(), replies = new ArrayList<>(), provider = new ArrayList<>();
    /** What the SIM send answers: null sends, else the error the library returns. */
    public String sendError;

    // notifications
    public boolean notificationsEnabled = true, fullScreenAllowed = true;
    public final Map<String, NotificationChannel> channels = new LinkedHashMap<>();
    public final Map<String, Notification> active = new LinkedHashMap<>();
    public final List<String> posts = new ArrayList<>();
    public Integer foregroundId; public Notification foreground;

    // power and screen
    public final List<String> wakeLocks = new ArrayList<>();
    public long elapsed = 1_000_000L;

    // the main thread: posted tasks run only when a step drains them
    public static final class Task { public final Runnable run; public final long delay; Task(Runnable r, long d) { run = r; delay = d; } }
    public final List<Task> main = new ArrayList<>();

    public static String key(String tag, int id) { return (tag == null ? "" : tag) + "#" + id; }

    /** Runs the tasks posted with no delay, and those they post, in order. */
    public void drain() {
        for (int guard = 0; guard < 10_000; guard++) {
            Task next = null;
            for (Task t : main) if (t.delay == 0) { next = t; break; }
            if (next == null) return;
            main.remove(next);
            next.run.run();
        }
        throw new AssertionError("The main thread never became idle");
    }

    /** Runs the delayed tasks once (a delay passing), after the immediate ones. */
    public void elapse() {
        drain();
        List<Task> due = new ArrayList<>();
        for (Task t : main) if (t.delay > 0) due.add(t);
        main.removeAll(due);
        for (Task t : due) t.run.run();
        drain();
    }

    public void grantAll() {
        granted.addAll(List.of("android.permission.CALL_PHONE", "android.permission.READ_CALL_LOG", "android.permission.WRITE_CALL_LOG",
            "android.permission.READ_PHONE_STATE", "android.permission.POST_NOTIFICATIONS", "android.permission.READ_CONTACTS",
            "android.permission.SEND_SMS", "android.permission.READ_SMS", "android.permission.RECEIVE_SMS"));
    }

    public FakePrefs prefs(String name) { return prefs.computeIfAbsent(name, n -> new FakePrefs()); }
}
