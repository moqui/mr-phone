package fake;

import android.database.Cursor;
import java.util.List;

public final class FakeCursor implements Cursor {
    private final List<Object[]> rows; private int at = -1;
    public FakeCursor(List<Object[]> rows) { this.rows = rows; }
    public boolean moveToNext() { return ++at < rows.size(); }
    public boolean moveToFirst() { at = 0; return !rows.isEmpty(); }
    public int getCount() { return rows.size(); }
    public String getString(int i) { Object v = rows.get(at)[i]; return v == null ? null : v.toString(); }
    public long getLong(int i) { return ((Number) rows.get(at)[i]).longValue(); }
    public int getInt(int i) { return ((Number) rows.get(at)[i]).intValue(); }
    public boolean isNull(int i) { return rows.get(at)[i] == null; }
    public void close() {}
}
