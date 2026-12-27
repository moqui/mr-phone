package android.content;
import java.util.*;
public final class ContentValues {
    public final Map<String, Object> values = new TreeMap<>();
    public void put(String k, Integer v) { values.put(k, v); }
    public void put(String k, Long v) { values.put(k, v); }
    public void put(String k, String v) { values.put(k, v); }
    public void put(String k, Boolean v) { values.put(k, v); }
}
