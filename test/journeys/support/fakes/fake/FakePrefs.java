package fake;

import android.content.SharedPreferences;
import java.util.*;

public final class FakePrefs implements SharedPreferences {
    public final Map<String, Object> values = new TreeMap<>();
    public Map<String, ?> getAll() { return new TreeMap<>(values); }
    public String getString(String k, String d) { Object v = values.get(k); return v == null ? d : (String) v; }
    public Set<String> getStringSet(String k, Set<String> d) { Object v = values.get(k); return v == null ? d : (Set<String>) v; }
    public int getInt(String k, int d) { Object v = values.get(k); return v == null ? d : (Integer) v; }
    public long getLong(String k, long d) { Object v = values.get(k); return v == null ? d : (Long) v; }
    public float getFloat(String k, float d) { Object v = values.get(k); return v == null ? d : (Float) v; }
    public boolean getBoolean(String k, boolean d) { Object v = values.get(k); return v == null ? d : (Boolean) v; }
    public boolean contains(String k) { return values.containsKey(k); }
    public Editor edit() {
        return new Editor() {
            final Map<String, Object> put = new HashMap<>(); final Set<String> drop = new HashSet<>(); boolean clear;
            public Editor putString(String k, String v) { put.put(k, v); return this; }
            public Editor putStringSet(String k, Set<String> v) { put.put(k, v); return this; }
            public Editor putInt(String k, int v) { put.put(k, v); return this; }
            public Editor putLong(String k, long v) { put.put(k, v); return this; }
            public Editor putFloat(String k, float v) { put.put(k, v); return this; }
            public Editor putBoolean(String k, boolean v) { put.put(k, v); return this; }
            public Editor remove(String k) { drop.add(k); return this; }
            public Editor clear() { clear = true; return this; }
            public boolean commit() { apply(); return true; }
            public void apply() { if (clear) values.clear(); values.keySet().removeAll(drop); values.putAll(put); }
        };
    }
    public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
    public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
}
