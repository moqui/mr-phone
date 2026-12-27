package android.graphics;
public class Typeface {
    public static final int NORMAL = 0, BOLD = 1;
    public static final Typeface DEFAULT = new Typeface("sans-serif", 0), DEFAULT_BOLD = new Typeface("sans-serif", 1);
    public final String family; public final int style;
    Typeface(String f, int s) { family = f; style = s; }
    public static Typeface create(String family, int style) { return new Typeface(family, style); }
    public boolean isBold() { return style == BOLD; }
}
