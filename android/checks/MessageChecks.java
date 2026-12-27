import java.util.*;
import java.nio.charset.StandardCharsets;
import org.moqui.mobile.Bubble;
import org.moqui.mobile.MessageActionsKt;
import org.moqui.mobile.MmsText;
import org.moqui.mobile.MmsFile;
import org.moqui.mobile.PhoneHistoryKt;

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
        var unread = new Bubble("Ready?", false, "Avery", 2L, "", Map.of(), List.of(), "s:2", true);
        var sent = message("Okay", true);
        check(MessageActionsKt.unreadBoundary(List.of(unread)) == 0);
        check(MessageActionsKt.unreadBoundary(List.of(unread, sent)) == -1);
        check(MessageActionsKt.unreadBoundary(List.of(sent, unread, unread)) == 1);
        check(MessageActionsKt.unreadBoundary(List.of()) == -1);
        check(MessageActionsKt.quickReplies(unread).contains("Let me check"));
        check(MessageActionsKt.quickReplies(message("THANK YOU!", false)).contains("Anytime"));
        check(MessageActionsKt.quickReplies(message("Ready?", true)).isEmpty());
        check(MessageActionsKt.quickReplies(message("Message", false)).isEmpty());
        check(MessageActionsKt.quickReplies(null).isEmpty());
        var source = message("Good morning :D", true);
        var heart = message("“\u200b❤️\u200b to “ Good morning :D ””", false);
        var reacted = MessageActionsKt.withReactions(List.of(source, heart));
        check(reacted.size() == 1 && "❤️".equals(reacted.get(0).getReactions().get("Avery")));
        var codec = org.moqui.mobile.ReactionText.INSTANCE;
        for (var emoji : List.of("❤️", "😂", "👍🏽", "👨‍👩‍👧‍👦", "👩🏽‍💻", "🇺🇸", "1️⃣", "🎉", "🫠")) {
            var wire = codec.draft(emoji, source.getText(), null);
            check(wire.equals("\u200b" + emoji + "\u200b to “" + source.getText() + "”"));
            var add = message(wire, false);
            var remove = message(codec.draft(emoji, source.getText(), emoji), false);
            var change = MessageActionsKt.withReactions(List.of(source, heart, add));
            check(change.size() == 1 && emoji.equals(change.get(0).getReactions().get("Avery")));
            var cleared = MessageActionsKt.withReactions(List.of(source, add, remove));
            check(cleared.size() == 1 && cleared.get(0).getReactions().isEmpty());
        }
        check(codec.parse("Reacted 🔥 to \"okay\"").getEmoji().equals("🔥"));
        check(codec.parse("Laughed at “okay”").getEmoji().equals("😂"));
        check(codec.parse("Removed a heart from “okay”").getRemove());
        check(codec.parse("Walk to “the park”") == null);
        check(codec.parse("❤️ to “okay” plus a comment") == null);
        check(codec.parse("❤️ to “ ”") == null);
        check(!codec.valid("😀😀") && !codec.valid("Hi"));
        check(MessageActionsKt.withReactions(List.of(source, source, heart)).size() == 3);
        check(MessageActionsKt.withReactions(List.of(heart, source)).size() == 2);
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
        var token = "a9f7".repeat(12);
        check(PhoneHistoryKt.hiddenAddress(token));
        check(!PhoneHistoryKt.hiddenAddress("BankAlert"));
        check(!PhoneHistoryKt.hiddenAddress(numbers.get(0)));
        check(PhoneHistoryKt.historyKey(7, "m:1", List.of(token)).equals("unknown:thread:7"));
        check(PhoneHistoryKt.historyKey(7, "m:2", List.of()).equals("unknown:thread:7"));
        check(!PhoneHistoryKt.historyKey(8, "m:2", List.of(token)).equals("unknown:thread:7"));
        check(!PhoneHistoryKt.historyKey(0, "m:1", List.of()).equals(PhoneHistoryKt.historyKey(0, "m:2", List.of())));
        check(PhoneHistoryKt.historyKey(7, "m:1", List.of(token, numbers.get(1))).equals("unknown:thread:7"));
        var group = PhoneHistoryKt.conversationKey(numbers);
        check(group.equals(PhoneHistoryKt.conversationKey(List.of(numbers.get(1), numbers.get(0), numbers.get(1)))));
        check(!group.equals(PhoneHistoryKt.conversationKey(List.of(numbers.get(1)))));
        check(PhoneHistoryKt.providerAddress(" TEL:+12025550146/type=PLMN ").equals(numbers.get(0)));
        check(!PhoneHistoryKt.eligibleNumber("insert-address-token"));
        byte[] payload = new byte[16385];
        payload[0] = (byte)0xff;
        payload[16384] = 42;
        var file = new MmsFile("photo.jpg", "image/jpeg", payload);
        for (var caption : List.of("", "Hello")) {
            var mms = MmsText.INSTANCE.encode(numbers, caption, "test", file);
            String wire = new String(mms, StandardCharsets.ISO_8859_1);
            check(wire.contains("\204\243" + (caption.isEmpty() ? "\001" : "\002")));
            check(wire.contains("\026\201\200\001image/jpeg\0\216photo.jpg\0"));
            check(Arrays.equals(payload, Arrays.copyOfRange(mms, mms.length - payload.length, mms.length)));
        }
        for (String name : List.of("../photo", "photo\0.png", "", "a/b")) {
            try {
                new MmsFile(name, "image/png", payload);
                throw new AssertionError();
            } catch (IllegalArgumentException expected) {}
        }
        System.out.println("Unread boundary, suggestions, media, reactions, participants and MMS encoding passed");
    }
}
