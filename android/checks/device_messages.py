"""Contract and safety checks for android/native/DeviceMessages.kt."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
SOURCE_PATH = ROOT / "android" / "native" / "DeviceMessages.kt"


def strip_comments_and_strings(text: str) -> str:
    """Replace comments and string literals with spaces while preserving line structure."""
    out = []
    i = 0
    n = len(text)
    while i < n:
        ch = text[i]
        nxt = text[i + 1] if i + 1 < n else ""
        if ch == "/" and nxt == "/":
            while i < n and text[i] != "\n":
                out.append(" ")
                i += 1
        elif ch == "/" and nxt == "*":
            out.append("  ")
            i += 2
            while i + 1 < n and not (text[i] == "*" and text[i + 1] == "/"):
                out.append("\n" if text[i] == "\n" else " ")
                i += 1
            if i + 1 < n:
                out.append("  ")
                i += 2
        elif ch == '"':
            out.append(" ")
            i += 1
            while i < n:
                if text[i] == "\\":
                    out.append("  ")
                    i += 2
                    continue
                if text[i] == '"':
                    out.append(" ")
                    i += 1
                    break
                out.append("\n" if text[i] == "\n" else " ")
                i += 1
        elif ch == "'":
            out.append(" ")
            i += 1
            while i < n:
                if text[i] == "\\":
                    out.append("  ")
                    i += 2
                    continue
                if text[i] == "'":
                    out.append(" ")
                    i += 1
                    break
                out.append(" ")
                i += 1
        else:
            out.append(ch)
            i += 1
    return "".join(out)


def extract_block(source: str, header_pattern: str) -> str:
    match = re.search(header_pattern, source)
    if not match:
        raise AssertionError(f"Block not found for pattern: {header_pattern}")
    start = source.index("{", match.end() - 1)
    code = strip_comments_and_strings(source)
    depth = 0
    for idx in range(start, len(code)):
        if code[idx] == "{":
            depth += 1
        elif code[idx] == "}":
            depth -= 1
            if depth == 0:
                return source[match.start() : idx + 1]
    raise AssertionError(f"Unclosed block for pattern: {header_pattern}")


class DeviceMessagesChecks(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.source = SOURCE_PATH.read_text(encoding="utf-8")
        cls.code = strip_comments_and_strings(cls.source)

    def test_package_and_public_api(self) -> None:
        self.assertRegex(self.source, r"(?m)^package org\.moqui\.mobile\s*$")
        self.assertIn("object DeviceMessages {", self.source)
        self.assertIn("class DeviceMessageListener : NotificationListenerService() {", self.source)

        expected_signatures = [
            r"fun enabled\(context:\s*Context\):\s*Boolean",
            r"fun setEnabled\(context:\s*Context,\s*enabled:\s*Boolean\)",
            r"fun granted\(context:\s*Context\):\s*Boolean",
            r"fun connected\(\):\s*Boolean",
            r"fun chats\(\):\s*List<Thread>",
            r"fun reply\(key:\s*String,\s*text:\s*String\):\s*Boolean",
            r"fun observe\(callback:\s*\(\(\)\s*->\s*Unit\)\?\)",
        ]
        for pattern in expected_signatures:
            self.assertRegex(self.source, pattern)

        message_block = extract_block(self.source, r"data class Message\(")
        for field in [
            r"val text:\s*String",
            r"val mine:\s*Boolean",
            r"val sender:\s*String",
            r"val time:\s*Long",
        ]:
            self.assertRegex(message_block, field)

        thread_block = extract_block(self.source, r"data class Thread\(")
        for field in [
            r"val key:\s*String",
            r"val title:\s*String",
            r"val messages:\s*List<Message>",
            r"val canReply:\s*Boolean",
            r"val updated:\s*Long",
        ]:
            self.assertRegex(thread_block, field)

    def test_strict_google_messages_scope_and_opt_in(self) -> None:
        self.assertIn('const val GOOGLE_MESSAGES_PACKAGE = "com.google.android.apps.messaging"', self.source)
        self.assertIn("sbn.packageName != GOOGLE_MESSAGES_PACKAGE", self.source)
        self.assertIn("sbn.user == Process.myUserHandle()", self.source)

        for method in [
            r"fun connected\(\):\s*Boolean",
            r"fun chats\(\):\s*List<Thread>",
            r"fun reply\(key:\s*String,\s*text:\s*String\):\s*Boolean",
        ]:
            self.assertRegex(self.source, method)

        # Opt-out must immediately clear in-memory entries and request unbind.
        set_enabled = extract_block(self.source, r"fun setEnabled\(context:\s*Context,\s*enabled:\s*Boolean\)\s*\{")
        self.assertIn("entries.clear()", set_enabled)
        self.assertIn("requestUnbind()", set_enabled)

        # Disconnect and destroy must also clear in-memory state.
        disconnected = extract_block(self.source, r"internal fun onListenerDisconnected\([^)]*\)\s*\{")
        self.assertIn("entries.clear()", disconnected)
        destroyed = extract_block(self.source, r"internal fun onListenerDestroyed\([^)]*\)\s*\{")
        self.assertIn("entries.clear()", destroyed)

    def test_no_logging_network_or_message_persistence(self) -> None:
        forbidden_patterns = [
            r"\bandroid\.util\.Log\b",
            r"\bLog\.[vdiwe]\s*\(",
            r"\bprintln\s*\(",
            r"\bSystem\.(out|err)\b",
            r"\bjava\.net\.",
            r"\bjavax\.net\.",
            r"\bopenFileOutput\b",
            r"\bSQLiteDatabase\b",
            r"\bFileOutputStream\b",
            r"\bFileWriter\b",
        ]
        for pattern in forbidden_patterns:
            self.assertNotRegex(self.code, pattern)

        # SharedPreferences writes only the boolean opt-in key, never strings or message data.
        self.assertNotIn("putString(", self.code)
        self.assertNotIn("putStringSet(", self.code)
        self.assertIn("putBoolean(KEY_ENABLED, enabled)", self.source)

        # Safe toString implementations avoid exposing message content or identifiers.
        msg_to_string = re.search(r"data class Message\(.*?override fun toString\(\):\s*String\s*=\s*([^\n]+)", self.source, re.S)
        self.assertIsNotNone(msg_to_string)
        self.assertNotIn("$text", msg_to_string.group(1))
        self.assertNotIn("$sender", msg_to_string.group(1))

        thread_to_string = re.search(r"data class Thread\(.*?override fun toString\(\):\s*String\s*=\s*([^\n]+)", self.source, re.S)
        self.assertIsNotNone(thread_to_string)
        self.assertNotIn("$title", thread_to_string.group(1))
        self.assertNotIn("$key", thread_to_string.group(1))

    def test_hidden_recipient_has_no_reply_action(self) -> None:
        parse = extract_block(self.source, r"private fun parseNotification.*?\{")
        self.assertIn("identified = recipient != null", parse)
        self.assertIn("if (recipient != null) findReplyAction(notification) else null", parse)
        self.assertIn("canReply = replyAction != null", parse)

    def test_no_auto_reply_and_stale_action_protection(self) -> None:
        reply_block = extract_block(self.source, r"fun reply\(key:\s*String,\s*text:\s*String\):\s*Boolean\s*\{")
        self.assertIn("RemoteInput.addResultsToIntent(", reply_block)
        self.assertIn(".pendingIntent.send(", reply_block)
        self.assertIn("getActiveNotifications(arrayOf(key))", reply_block)
        self.assertIn("PendingIntent.CanceledException", reply_block)
        self.assertIn("markCannotReply(", reply_block)

        # PendingIntent.send and RemoteInput.addResultsToIntent must ONLY occur inside reply().
        self.assertEqual(self.code.count(".send("), 1)
        self.assertEqual(self.code.count("addResultsToIntent("), 1)

        # Direct reply action lookup must require free-form input and reject contextual/immutable/activity actions.
        find_reply = extract_block(self.source, r"private fun findReplyInActions\([^)]*\):\s*ReplyAction\?\s*\{")
        self.assertIn("pendingIntent.creatorPackage != GOOGLE_MESSAGES_PACKAGE", find_reply)
        self.assertIn("liveReply.pendingIntent != cachedEntry.reply?.pendingIntent", self.code)
        self.assertIn("liveEntry.thread.title != cachedEntry.thread.title", self.code)
        self.assertIn("action.isContextual", find_reply)
        self.assertIn("pendingIntent.isImmutable", find_reply)
        self.assertIn("pendingIntent.isActivity", find_reply)
        self.assertIn("input.allowFreeFormInput", find_reply)
        self.assertIn("SEMANTIC_ACTION_REPLY", find_reply)

    def test_reconnect_on_return(self) -> None:
        observe = extract_block(self.source, r"fun observe.*?\{")
        self.assertIn("refreshActive(app)", observe)
        refresh = extract_block(self.source, r"fun refreshActive.*?\{")
        self.assertIn("!enabled(context) || !granted(context)", refresh)
        self.assertIn("requestRebindSafe(", refresh)
        self.assertIn("syncFromListener(", refresh)

    def test_filtering_and_main_thread_observer(self) -> None:
        eligible = extract_block(self.source, r"private fun isEligibleNotification\([^)]*\):\s*Boolean\s*\{")
        for flag in [
            "FLAG_GROUP_SUMMARY",
            "FLAG_ONGOING_EVENT",
            "FLAG_FOREGROUND_SERVICE",
            "VISIBILITY_SECRET",
            "CATEGORY_MESSAGE",
            "EXTRA_PROGRESS_INDETERMINATE",
            "EXTRA_PROGRESS_MAX",
        ]:
            self.assertIn(flag, eligible)

        self.assertIn("NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(", self.source)
        self.assertIn("Handler(Looper.getMainLooper())", self.source)
        self.assertIn("main.post {", self.source)

        listener = extract_block(self.source, r"class DeviceMessageListener : NotificationListenerService\(\)\s*\{")
        for callback in [
            "override fun onListenerConnected()",
            "override fun onListenerDisconnected()",
            "override fun onNotificationPosted(",
            "override fun onNotificationRemoved(",
            "override fun onDestroy()",
        ]:
            self.assertIn(callback, listener)

    def test_balanced_delimiters(self) -> None:
        pairs = {"{": "}", "(": ")", "[": "]"}
        closing = {v: k for k, v in pairs.items()}
        stack = []
        for idx, ch in enumerate(self.code):
            if ch in pairs:
                stack.append((ch, idx))
            elif ch in closing:
                self.assertTrue(stack, f"Unmatched {ch} at index {idx}")
                opener, _ = stack.pop()
                self.assertEqual(opener, closing[ch], f"Mismatched {opener} and {ch} at index {idx}")
        self.assertEqual(stack, [], f"Unclosed delimiters: {stack}")


if __name__ == "__main__":
    unittest.main()
