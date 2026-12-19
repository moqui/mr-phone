package android.os;
import fake.Phone;
public class PowerManager {
    public static final int PROXIMITY_SCREEN_OFF_WAKE_LOCK = 32, RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY = 1;
    public boolean isWakeLockLevelSupported(int level) { return true; }
    public WakeLock newWakeLock(int level, String tag) { return new WakeLock(tag); }
    public final class WakeLock {
        final String tag; boolean held;
        WakeLock(String t) { tag = t; }
        public void setReferenceCounted(boolean b) {}
        public void acquire(long timeout) { held = true; Phone.now.wakeLocks.add("acquire " + tag + " " + timeout); }
        public void release(int flags) { held = false; Phone.now.wakeLocks.add("release " + tag); }
        public boolean isHeld() { return held; }
    }
}
