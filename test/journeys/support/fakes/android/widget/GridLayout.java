package android.widget;
import android.content.Context;
import android.view.ViewGroup;
public class GridLayout extends ViewGroup {
    public static class LayoutParams extends ViewGroup.MarginLayoutParams { public LayoutParams() { super(-2, -2); } }
    int columns;
    public GridLayout(Context c) { super(c); }
    public void setColumnCount(int n) { columns = n; }
    public int getColumnCount() { return columns; }
}
