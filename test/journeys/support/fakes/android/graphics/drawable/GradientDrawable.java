package android.graphics.drawable;
public class GradientDrawable extends Drawable {
    public static final int RECTANGLE = 0, OVAL = 1;
    public int color, shape; public float cornerRadius; public float[] cornerRadii;
    public void setColor(int c) { color = c; }
    public void setShape(int s) { shape = s; }
    public int getShape() { return shape; }
    public void setCornerRadius(float r) { cornerRadius = r; }
    public float getCornerRadius() { return cornerRadius; }
    public void setCornerRadii(float[] r) { cornerRadii = r; }
    public float[] getCornerRadii() { return cornerRadii; }
    public void setStroke(int w, int c) {}
}
