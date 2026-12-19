package android.util;
public final class Log {
    private static int put(String level, String tag, String m) { fake.Phone.now.logs.add(level + " " + tag + ": " + m); return 0; }
    public static int v(String t, String m) { return put("V", t, m); }
    public static int d(String t, String m) { return put("D", t, m); }
    public static int i(String t, String m) { return put("I", t, m); }
    public static int w(String t, String m) { return put("W", t, m); }
    public static int w(String t, String m, Throwable e) { return put("W", t, m + " " + e); }
    public static int e(String t, String m) { return put("E", t, m); }
    public static int e(String t, String m, Throwable e) { return put("E", t, m + " " + e); }
}
