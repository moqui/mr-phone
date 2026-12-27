package android.view;
import android.content.Context;
public class Window {
    public int flags; final View decor;
    public Window(Context c) { decor = new View(c); }
    public View getDecorView() { return decor; }
    public void addFlags(int f) { flags |= f; }
    public void clearFlags(int f) { flags &= ~f; }
    public void setGravity(int g) {}
    public void setBackgroundDrawable(android.graphics.drawable.Drawable d) {}
    public void setLayout(int w, int h) {}
    public void setSoftInputMode(int m) {}
}
