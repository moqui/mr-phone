package android.telephony;
public class PhoneNumberUtils {
    /** AOSP's rule: keeps the digits and the non-separators + * # , ; N; every other character is dropped. */
    public static String stripSeparators(String s) {
        if (s == null) return null;
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) if (Character.digit(c, 10) != -1) b.append(Character.digit(c, 10)); else if ("+*#,;N".indexOf(c) >= 0) b.append(c);
        return b.toString();
    }
    public static boolean isEmergencyNumber(String n) { return fake.Phone.now.emergencyNumbers.contains(n); }
    public static String formatNumberToE164(String n, String iso) {
        String d = n.replaceAll("[^0-9+]", "");
        if (d.startsWith("+")) return d;
        if (d.length() == 10) return "+1" + d;
        if (d.length() == 11 && d.startsWith("1")) return "+" + d;
        return null;
    }
    public static boolean compare(String a, String b) { return a.replaceAll("[^0-9]", "").endsWith(b.replaceAll("[^0-9]", "")); }
}
