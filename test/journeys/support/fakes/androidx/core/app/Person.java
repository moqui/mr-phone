package androidx.core.app;
import androidx.core.graphics.drawable.IconCompat;
public class Person {
    public final CharSequence name; public final String key; public final boolean important; public final IconCompat icon;
    Person(Builder b) { name = b.name; key = b.key; important = b.important; icon = b.icon; }
    public CharSequence getName() { return name; }
    public static class Builder {
        CharSequence name; String key; boolean important; IconCompat icon;
        public Builder setName(CharSequence n) { name = n; return this; }
        public Builder setKey(String k) { key = k; return this; }
        public Builder setImportant(boolean b) { important = b; return this; }
        public Builder setIcon(IconCompat i) { icon = i; return this; }
        public Person build() { return new Person(this); }
    }
}
