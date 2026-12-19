package android.content;

import android.net.Uri;
import android.os.Bundle;
import java.util.Objects;

public class Intent {
    public static final String ACTION_MAIN = "android.intent.action.MAIN", ACTION_VIEW = "android.intent.action.VIEW",
        ACTION_DIAL = "android.intent.action.DIAL", ACTION_CALL = "android.intent.action.CALL", ACTION_INSERT = "android.intent.action.INSERT",
        ACTION_SEND = "android.intent.action.SEND", ACTION_CHOOSER = "android.intent.action.CHOOSER", EXTRA_TEXT = "android.intent.extra.TEXT",
        EXTRA_INTENT = "android.intent.extra.INTENT";
    public static final int FLAG_ACTIVITY_NEW_TASK = 0x10000000, FLAG_ACTIVITY_SINGLE_TOP = 0x20000000, FLAG_ACTIVITY_CLEAR_TOP = 0x4000000,
        FLAG_ACTIVITY_NO_HISTORY = 0x40000000;
    private String action, pkg, type; private Uri data; private ComponentName component; private int flags;
    public final Bundle extras = new Bundle();
    public Intent() {}
    public Intent(String action) { this.action = action; }
    public Intent(String action, Uri data) { this.action = action; this.data = data; }
    public Intent(Context c, Class<?> k) { component = new ComponentName(c, k); }
    public Intent(Intent o) { action = o.action; pkg = o.pkg; type = o.type; data = o.data; component = o.component; flags = o.flags; extras.putAll(o.extras); }
    public String getAction() { return action; }
    public Intent setAction(String a) { action = a; return this; }
    public Uri getData() { return data; }
    public Intent setData(Uri d) { data = d; return this; }
    public String getPackage() { return pkg; }
    public Intent setPackage(String p) { pkg = p; return this; }
    public ComponentName getComponent() { return component; }
    public Intent setComponent(ComponentName c) { component = c; return this; }
    public Intent setType(String t) { type = t; return this; }
    public String getType() { return type; }
    public int getFlags() { return flags; }
    public Intent addFlags(int f) { flags |= f; return this; }
    public Intent setFlags(int f) { flags = f; return this; }
    public Intent putExtra(String k, String v) { extras.putString(k, v); return this; }
    public Intent putExtra(String k, CharSequence v) { extras.putCharSequence(k, v); return this; }
    public Intent putExtra(String k, long v) { extras.putLong(k, v); return this; }
    public Intent putExtra(String k, int v) { extras.putInt(k, v); return this; }
    public Intent putExtra(String k, boolean v) { extras.putBoolean(k, v); return this; }
    public Intent putExtra(String k, Bundle v) { extras.putParcelable(k, v); return this; }
    public Intent putExtra(String k, Intent v) { extras.putParcelable(k, v); return this; }
    public Intent putExtra(String k, byte[] v) { extras.values.put(k, v); return this; }
    public String getStringExtra(String k) { Object v = extras.get(k); return v == null ? null : v.toString(); }
    public long getLongExtra(String k, long d) { Object v = extras.get(k); return v instanceof Number ? ((Number) v).longValue() : d; }
    public int getIntExtra(String k, int d) { Object v = extras.get(k); return v instanceof Number ? ((Number) v).intValue() : d; }
    public boolean getBooleanExtra(String k, boolean d) { Object v = extras.get(k); return v instanceof Boolean ? (Boolean) v : d; }
    public byte[] getByteArrayExtra(String k) { return (byte[]) extras.get(k); }
    public Bundle getExtras() { return extras; }
    public static Intent createChooser(Intent target, CharSequence title) { return new Intent(ACTION_CHOOSER).putExtra(EXTRA_INTENT, target).putExtra("title", title); }
    /** Intent.filterEquals: action, data, type, package and component (not the extras). */
    public boolean filterEquals(Intent o) {
        return o != null && Objects.equals(action, o.action) && Objects.equals(data, o.data) && Objects.equals(type, o.type)
            && Objects.equals(pkg, o.pkg) && Objects.equals(component, o.component);
    }
    @Override public String toString() { return "Intent{" + action + " " + data + (pkg == null ? "" : " pkg=" + pkg) + (component == null ? "" : " " + component.className) + " " + extras + "}"; }
}
