package android.telecom;
import android.content.ComponentName;
public final class PhoneAccountHandle {
    private final ComponentName component; private final String id;
    public PhoneAccountHandle(ComponentName c, String id) { component = c; this.id = id; }
    public String getId() { return id; }
    public ComponentName getComponentName() { return component; }
    @Override public boolean equals(Object o) { return o instanceof PhoneAccountHandle && ((PhoneAccountHandle) o).id.equals(id); }
    @Override public int hashCode() { return id.hashCode(); }
    @Override public String toString() { return "PhoneAccountHandle{" + id + "}"; }
}
