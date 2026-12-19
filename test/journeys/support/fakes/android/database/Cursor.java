package android.database;
public interface Cursor extends java.io.Closeable {
    boolean moveToNext(); boolean moveToFirst(); int getCount(); String getString(int i); long getLong(int i); int getInt(int i);
    boolean isNull(int i); void close();
}
