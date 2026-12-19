package android.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import java.util.Objects;

/** A PendingIntent as Android matches them: the same kind, request code and filterEquals intent is the same one. */
public final class PendingIntent {
    public static final int FLAG_UPDATE_CURRENT = 0x8000000, FLAG_IMMUTABLE = 0x4000000, FLAG_MUTABLE = 0x2000000, FLAG_ONE_SHOT = 0x40000000;
    public final String kind; public final int code; public final Intent intent; final Context context;
    private PendingIntent(String k, Context c, int code, Intent i) { kind = k; context = c; this.code = code; intent = new Intent(i); }
    public static PendingIntent getActivity(Context c, int code, Intent i, int flags) { return new PendingIntent("activity", c, code, i); }
    public static PendingIntent getBroadcast(Context c, int code, Intent i, int flags) { return new PendingIntent("broadcast", c, code, i); }
    public static PendingIntent getService(Context c, int code, Intent i, int flags) { return new PendingIntent("service", c, code, i); }
    /** Fires it as Android would: a broadcast reaches its receiver at once; an activity is started. */
    public BroadcastReceiver send() {
        if (kind.equals("broadcast")) {
            try {
                BroadcastReceiver r = (BroadcastReceiver) Class.forName(intent.getComponent().className).getDeclaredConstructor().newInstance();
                r.onReceive(context, new Intent(intent));
                return r;
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        }
        context.startActivity(new Intent(intent));
        return null;
    }
    @Override public boolean equals(Object o) {
        return o instanceof PendingIntent && ((PendingIntent) o).kind.equals(kind) && ((PendingIntent) o).code == code && intent.filterEquals(((PendingIntent) o).intent);
    }
    @Override public int hashCode() { return Objects.hash(kind, code, intent.getAction(), intent.getData()); }
    @Override public String toString() { return "PendingIntent{" + kind + " " + code + " " + intent + "}"; }
}
