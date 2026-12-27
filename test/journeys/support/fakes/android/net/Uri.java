package android.net;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** An opaque (tel:) or hierarchical (scheme://authority/path?query) URI, as android.net.Uri parses them. */
public final class Uri {
    public static final Uri EMPTY = new Uri("");
    private final String text;
    private Uri(String text) { this.text = text; }
    public static Uri parse(String s) { return new Uri(s); }
    public static Uri fromParts(String scheme, String ssp, String fragment) {
        return new Uri(scheme + ":" + ssp + (fragment == null ? "" : "#" + fragment));
    }
    public static Uri withAppendedPath(Uri base, String segment) {
        return new Uri(base.text.endsWith("/") ? base.text + segment : base.text + "/" + segment);
    }
    public static String encode(String s) { return s == null ? null : URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20"); }
    public static String decode(String s) { return s == null ? null : URLDecoder.decode(s.replace("+", "%2B"), StandardCharsets.UTF_8); }
    public String getScheme() { int i = text.indexOf(':'); return i < 0 ? null : text.substring(0, i); }
    public String getSchemeSpecificPart() { int i = text.indexOf(':'); String s = i < 0 ? text : text.substring(i + 1); int f = s.indexOf('#'); return f < 0 ? s : s.substring(0, f); }
    private boolean hierarchical() { int i = text.indexOf(':'); return i >= 0 && text.startsWith("//", i + 1); }
    private String rest() { int i = text.indexOf(':'); return text.substring(i + 3); }
    public String getHost() { return getAuthority(); }
    public String getAuthority() { if (!hierarchical()) return null; String r = rest(); int s = r.indexOf('/'); int q = r.indexOf('?'); int end = s < 0 ? (q < 0 ? r.length() : q) : (q >= 0 && q < s ? q : s); return r.substring(0, end); }
    public String getPath() { if (!hierarchical()) return null; String r = rest(); int s = r.indexOf('/'); if (s < 0) return ""; int q = r.indexOf('?', s); return r.substring(s, q < 0 ? r.length() : q); }
    public List<String> getPathSegments() {
        String p = getPath(); List<String> out = new ArrayList<>();
        if (p != null) for (String seg : p.split("/")) if (!seg.isEmpty()) out.add(decode(seg));
        return out;
    }
    public String getLastPathSegment() { List<String> s = getPathSegments(); return s.isEmpty() ? null : s.get(s.size() - 1); }
    public String getQueryParameter(String key) {
        int q = text.indexOf('?'); if (q < 0) return null;
        for (String pair : text.substring(q + 1).split("&")) { int e = pair.indexOf('='); if (e > 0 && decode(pair.substring(0, e)).equals(key)) return decode(pair.substring(e + 1)); }
        return null;
    }
    public Builder buildUpon() { return new Builder(text); }
    public static final class Builder {
        private final StringBuilder b;
        Builder(String s) { b = new StringBuilder(s); }
        public Builder appendQueryParameter(String k, String v) { b.append(b.indexOf("?") < 0 ? '?' : '&').append(encode(k)).append('=').append(encode(v)); return this; }
        public Uri build() { return new Uri(b.toString()); }
    }
    @Override public String toString() { return text; }
    @Override public boolean equals(Object o) { return o instanceof Uri && ((Uri) o).text.equals(text); }
    @Override public int hashCode() { return text.hashCode(); }
}
