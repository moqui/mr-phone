package android.content;
public final class ComponentName {
    public final String packageName, className;
    public ComponentName(String p, String c) { packageName = p; className = c; }
    public ComponentName(Context c, Class<?> k) { this(c.getPackageName(), k.getName()); }
    public String getPackageName() { return packageName; }
    public String getClassName() { return className; }
    @Override public boolean equals(Object o) { return o instanceof ComponentName && ((ComponentName) o).className.equals(className) && ((ComponentName) o).packageName.equals(packageName); }
    @Override public int hashCode() { return className.hashCode(); }
    @Override public String toString() { return packageName + "/" + className; }
}
