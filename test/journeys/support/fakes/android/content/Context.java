package android.content;

import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.os.Looper;
import fake.Phone;
import java.io.File;
import java.util.HashMap;
import java.util.Map;

/** A context of the fake phone: its services, permissions, storage, strings and started activities. */
public class Context {
    public static final int MODE_PRIVATE = 0;
    public static final String NOTIFICATION_SERVICE = "notification";
    private static final Map<Class<?>, Object> services = new HashMap<>();

    public Context getApplicationContext() { return this; }
    public String getPackageName() { return Phone.now.packageName; }
    public int checkSelfPermission(String permission) {
        return Phone.now.granted.contains(permission) ? PackageManager.PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED;
    }
    @SuppressWarnings("unchecked")
    public <T> T getSystemService(Class<T> type) {
        if (type == android.telecom.TelecomManager.class && !Phone.now.telecom) return null;
        synchronized (services) {
            return (T) services.computeIfAbsent(type, t -> {
                try { return t.getDeclaredConstructor().newInstance(); } catch (ReflectiveOperationException e) { return null; }
            });
        }
    }
    public Object getSystemService(String name) {
        return NOTIFICATION_SERVICE.equals(name) ? getSystemService(android.app.NotificationManager.class) : null;
    }
    public SharedPreferences getSharedPreferences(String name, int mode) { return Phone.now.prefs(name); }
    public void startActivity(Intent intent) {
        String pkg = intent.getPackage();
        if (pkg != null && !pkg.equals(getPackageName()) && !Phone.now.dialers.contains(pkg))
            throw new ActivityNotFoundException("No activity in " + pkg);
        Phone.now.started.add(intent);
    }
    public void unregisterReceiver(BroadcastReceiver r) {}
    public void sendBroadcast(Intent intent) { Phone.now.started.add(intent); }
    public String getString(int id) { return fake.Strings.text(id); }
    public String getString(int id, Object... args) { return String.format(fake.Strings.text(id), args); }
    public CharSequence getText(int id) { return getString(id); }
    public Resources getResources() { return Resources.INSTANCE; }
    public ContentResolver getContentResolver() { return ContentResolver.INSTANCE; }
    public PackageManager getPackageManager() { return PackageManager.INSTANCE; }
    public Looper getMainLooper() { return Looper.getMainLooper(); }
    public File getFilesDir() { return new File(System.getProperty("java.io.tmpdir")); }
    public File getCacheDir() { return getFilesDir(); }
    public File getNoBackupFilesDir() { return getFilesDir(); }
}
