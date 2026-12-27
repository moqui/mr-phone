package android.text;
public interface Editable extends CharSequence {
    void clear(); Editable replace(int s, int e, CharSequence t); Editable delete(int s, int e); Editable insert(int at, CharSequence t); Editable append(CharSequence t);
}
