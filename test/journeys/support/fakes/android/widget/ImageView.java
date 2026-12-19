package android.widget;
import android.content.Context;
import android.graphics.drawable.Drawable;
public class ImageView extends android.view.View {
    public enum ScaleType { CENTER, CENTER_CROP, CENTER_INSIDE, FIT_CENTER }
    Drawable image; ScaleType scale;
    public ImageView(Context c) { super(c); }
    public void setImageDrawable(Drawable d) { image = d; }
    public Drawable getDrawable() { return image; }
    public void setScaleType(ScaleType s) { scale = s; }
    public ScaleType getScaleType() { return scale; }
    public void setImageBitmap(Object b) {}
}
