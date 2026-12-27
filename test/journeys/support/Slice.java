import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Copies Kotlin declarations and statements of the released sources, unchanged, into a test source.
 *
 *   java Slice.java <sources root> <template> <output>
 *
 * A template line `//@slice <file under the sources root> | <start text>` is replaced by the code that starts on the
 * first line whose trimmed text starts with <start text> and ends where its brackets close (a following line that
 * starts with `.`, `?.` or `?:` continues it). `//@slice <file> | <start text> | after <anchor>` starts the search
 * after the first line that contains <anchor>. `//@slice? ...` is left out when the start text is not there (code that
 * only a later branch has). A `//@slice` that is not found fails the build: a renamed function cannot
 * pass by being left out.
 */
public final class Slice {
    public static void main(String[] args) throws IOException {
        Path root = Path.of(args[0]);
        List<String> out = new ArrayList<>();
        for (String line : Files.readAllLines(Path.of(args[1]), StandardCharsets.UTF_8)) {
            String t = line.trim();
            boolean optional = t.startsWith("//@slice? ");
            if (!t.startsWith("//@slice ") && !optional) { out.add(line); continue; }
            String[] parts = t.substring(t.indexOf(' ') + 1).split(" \\| ");
            String file = parts[0].trim(), start = parts[1].trim();
            String anchor = parts.length > 2 && parts[2].trim().startsWith("after ") ? parts[2].trim().substring(6) : null;
            List<String> source = Files.readAllLines(root.resolve(file), StandardCharsets.UTF_8);
            out.add("// sliced from " + file + ": " + start);
            if (optional && source.stream().noneMatch(l -> l.trim().startsWith(start))) continue;
            out.addAll(slice(source, start, anchor, file));
        }
        Files.write(Path.of(args[2]), out, StandardCharsets.UTF_8);
    }

    static List<String> slice(List<String> source, String start, String anchor, String file) {
        int from = 0;
        if (anchor != null) {
            while (from < source.size() && !source.get(from).contains(anchor)) from++;
            if (from == source.size()) throw new IllegalStateException("No line with \"" + anchor + "\" in " + file);
        }
        int at = from;
        while (at < source.size() && !source.get(at).trim().startsWith(start)) at++;
        if (at == source.size()) throw new IllegalStateException("No \"" + start + "\" in " + file);
        Scanner scan = new Scanner();
        List<String> taken = new ArrayList<>();
        for (int i = at; i < source.size(); i++) {
            String line = source.get(i);
            taken.add(line);
            scan.feed(line);
            if (scan.depth() > 0 || scan.inRawString()) continue;
            String end = line.trim();
            if (end.endsWith("=") || end.endsWith("(") || end.endsWith(",") || end.endsWith("->")) continue;
            String next = i + 1 < source.size() ? source.get(i + 1).trim() : "";
            if (next.startsWith(".") || next.startsWith("?.") || next.startsWith("?:")) continue;
            return taken;
        }
        throw new IllegalStateException("Unclosed \"" + start + "\" in " + file);
    }

    /** Bracket depth of Kotlin code, outside strings, characters and comments; `${...}` in a string is code. */
    static final class Scanner {
        private int depth;
        private boolean blockComment;
        private final ArrayList<Character> modes = new ArrayList<>(); // '"' string, 'R' raw string, '$' template code
        private final ArrayList<Integer> templateDepths = new ArrayList<>();

        int depth() { return depth; }
        boolean inRawString() { return !modes.isEmpty() && modes.get(modes.size() - 1) == 'R'; }

        private char mode() { return modes.isEmpty() ? 'C' : modes.get(modes.size() - 1); }

        void feed(String line) {
            int n = line.length();
            for (int i = 0; i < n; i++) {
                char c = line.charAt(i);
                char m = mode();
                if (blockComment) {
                    if (c == '*' && i + 1 < n && line.charAt(i + 1) == '/') { blockComment = false; i++; }
                    continue;
                }
                if (m == '"' || m == 'R') {
                    if (m == '"' && c == '\\') { i++; continue; }
                    if (c == '$' && i + 1 < n && line.charAt(i + 1) == '{') {
                        modes.add('$'); templateDepths.add(depth); depth++; i++; continue;
                    }
                    if (m == '"' && c == '"') { modes.remove(modes.size() - 1); continue; }
                    if (m == 'R' && line.startsWith("\"\"\"", i)) {
                        int j = i + 3;
                        while (j < n && line.charAt(j) == '"') j++;
                        modes.remove(modes.size() - 1); i = j - 1; continue;
                    }
                    continue;
                }
                if (c == '/' && i + 1 < n && line.charAt(i + 1) == '/') return;
                if (c == '/' && i + 1 < n && line.charAt(i + 1) == '*') { blockComment = true; i++; continue; }
                if (c == '\'') {
                    int j = i + 1;
                    if (j < n && line.charAt(j) == '\\') j += 2; else j++;
                    while (j < n && line.charAt(j) != '\'') j++;
                    i = j; continue;
                }
                if (line.startsWith("\"\"\"", i)) { modes.add('R'); i += 2; continue; }
                if (c == '"') { modes.add('"'); continue; }
                if (c == '{' || c == '(' || c == '[') depth++;
                else if (c == '}' || c == ')' || c == ']') {
                    depth--;
                    if (m == '$' && c == '}' && depth == templateDepths.get(templateDepths.size() - 1)) {
                        templateDepths.remove(templateDepths.size() - 1);
                        modes.remove(modes.size() - 1);
                    }
                }
            }
            // a plain string never runs past its line
            while (mode() == '"') modes.remove(modes.size() - 1);
        }
    }
}
