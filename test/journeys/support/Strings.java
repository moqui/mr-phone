import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * The released string resources as the fake phone's: an R class per package (R.string.name) and fake.Strings, which
 * Context.getString answers from, so the steps read the words the release shows.
 *
 *   java Strings.java <output dir> <package>=<strings.xml>...
 */
public final class Strings {
    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[0]);
        StringBuilder table = new StringBuilder("package fake;\npublic final class Strings {\n    public static String text(int id) {\n        switch (id) {\n");
        int base = 0x7f0e0000;
        for (int a = 1; a < args.length; a++) {
            String pkg = args[a].substring(0, args[a].indexOf('=')), file = args[a].substring(args[a].indexOf('=') + 1);
            NodeList list = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(Path.of(file).toFile()).getElementsByTagName("string");
            StringBuilder r = new StringBuilder("package " + pkg + ";\npublic final class R {\n    public static final class string {\n");
            for (int i = 0; i < list.getLength(); i++) {
                Element e = (Element) list.item(i);
                int id = base++;
                r.append("        public static final int ").append(e.getAttribute("name")).append(" = ").append(id).append(";\n");
                table.append("            case ").append(id).append(": return \"").append(java(unescape(e.getTextContent()))).append("\";\n");
            }
            r.append("    }\n}\n");
            Path dir = out.resolve(pkg.replace('.', '/'));
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("R.java"), r, StandardCharsets.UTF_8);
        }
        table.append("            default: throw new IllegalArgumentException(\"No string \" + id);\n        }\n    }\n}\n");
        Files.createDirectories(out.resolve("fake"));
        Files.writeString(out.resolve("fake/Strings.java"), table, StandardCharsets.UTF_8);
    }

    /** Android's resource escapes: \' \" \\ \n, and %1$d stays for getString(id, args). */
    static String unescape(String s) {
        s = s.trim();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) s = s.substring(1, s.length() - 1);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) { char n = s.charAt(++i); b.append(n == 'n' ? '\n' : n == 't' ? '\t' : n); }
            else b.append(c);
        }
        return b.toString();
    }

    static String java(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c == '\n') b.append("\\n");
            else if (c < 0x20 || c > 0x7e) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.toString();
    }
}
