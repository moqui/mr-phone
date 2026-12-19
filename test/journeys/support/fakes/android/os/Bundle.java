package android.os;
import java.util.*;
public class Bundle {
    public final Map<String, Object> values = new TreeMap<>();
    public void putParcelable(String k, Object v) { values.put(k, v); }
    public Object getParcelable(String k) { return values.get(k); }
    public void putString(String k, String v) { values.put(k, v); }
    public String getString(String k) { return (String) values.get(k); }
    public void putBoolean(String k, boolean v) { values.put(k, v); }
    public boolean getBoolean(String k) { return Boolean.TRUE.equals(values.get(k)); }
    public void putCharSequence(String k, CharSequence v) { values.put(k, v); }
    public CharSequence getCharSequence(String k) { return (CharSequence) values.get(k); }
    public void putInt(String k, int v) { values.put(k, v); }
    public int getInt(String k) { Object v = values.get(k); return v instanceof Integer ? (Integer) v : 0; }
    public void putLong(String k, long v) { values.put(k, v); }
    @SuppressWarnings("unchecked") public <T> java.util.ArrayList<T> getParcelableArrayList(String k) { return (java.util.ArrayList<T>) values.get(k); }
    public Object get(String k) { return values.get(k); }
    public boolean containsKey(String k) { return values.containsKey(k); }
    public void putAll(Bundle b) { values.putAll(b.values); }
    @Override public String toString() { return "Bundle" + values; }
}
