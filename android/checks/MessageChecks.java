import java.util.*;
import java.nio.charset.StandardCharsets;
import org.moqui.mobile.Bubble;
import org.moqui.mobile.MessageActionsKt;
import org.moqui.mobile.MmsText;

// Run with the Android release Kotlin classes, kotlin-stdlib and android.jar on the classpath.
class MessageChecks {
    static Bubble message(String text, boolean mine) {
        return new Bubble(text, mine, mine ? "Me" : "Avery", 1L, "", Map.of(), List.of());
    }
    static void check(boolean condition) {
        if (!condition) throw new AssertionError();
    }
    public static void main(String[] args) {
        var photo = new org.moqui.mobile.ChatPart(1L, "image/jpeg", "holiday.jpg");
        check(org.moqui.mobile.ChatMediaKt.matchesMedia("Photos", "HOLIDAY", "", List.of(photo)));
        check(!org.moqui.mobile.ChatMediaKt.matchesMedia("Videos", "", "", List.of(photo)));
        check(org.moqui.mobile.ChatMediaKt.matchesMedia("Links", "example", "https://example.org", List.of()));
        check(!org.moqui.mobile.ChatMediaKt.matchesMedia("Links", "", "plain text", List.of()));
        var original = message("See you at noon", false);
        var reply = message("Added 👍 to “See you at noon”", true);
        var pair = MessageActionsKt.withReactions(List.of(original, reply));
        check(pair.size() == 1 && "👍".equals(pair.get(0).getReactions().get("You")));
        check(MessageActionsKt.withReactions(List.of(reply)).size() == 1);
        check(MessageActionsKt.withReactions(List.of(original, original, reply)).size() == 3);
        var failed = new Bubble(reply.getText(), true, "Me", 2L, "Failed", Map.of(), List.of());
        check(MessageActionsKt.withReactions(List.of(original, failed)).size() == 2);
        var numbers = List.of("+12025550146", "+12025550147");
        byte[] packet = MmsText.INSTANCE.encode(numbers, reply.getText(), "test");
        String raw = new String(packet, StandardCharsets.ISO_8859_1);
        for (String n : numbers) check(raw.contains(n + "/TYPE=PLMN\0"));
        check((packet[0] & 255) == 0x8c && (packet[1] & 255) == 128);
        byte[] body = reply.getText().getBytes(StandardCharsets.UTF_8);
        check(Arrays.equals(body, Arrays.copyOfRange(packet, packet.length - body.length, packet.length)));
        check(packet[packet.length - body.length - 5] == body.length);
        try {
            MmsText.INSTANCE.encode(List.of("invalid"), "test", "test");
            throw new AssertionError();
        } catch (IllegalArgumentException expected) {}
        System.out.println("Reaction matching and text MMS encoding passed");
    }
}
