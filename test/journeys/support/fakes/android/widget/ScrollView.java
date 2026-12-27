package android.widget;
import android.content.Context;
public class ScrollView extends FrameLayout {
    public ScrollView(Context c) { super(c); }
    public void setFillViewport(boolean b) {}
    public boolean isFillViewport() { return true; }
    public boolean fullScroll(int d) { return true; }
    public void setHorizontalScrollBarEnabled(boolean b) {}
}
