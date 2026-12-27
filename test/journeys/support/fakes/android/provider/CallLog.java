package android.provider;
import android.net.Uri;
public class CallLog {
    public static class Calls {
        public static final Uri CONTENT_URI = Uri.parse("content://call_log/calls");
        public static final String LIMIT_PARAM_KEY = "limit", _ID = "_id", NUMBER = "number", DATE = "date", DURATION = "duration", TYPE = "type",
            PHONE_ACCOUNT_ID = "subscription_id", NEW = "new", CACHED_NAME = "name", IS_READ = "is_read";
        public static final int INCOMING_TYPE = 1, OUTGOING_TYPE = 2, MISSED_TYPE = 3, VOICEMAIL_TYPE = 4, REJECTED_TYPE = 5, BLOCKED_TYPE = 6, ANSWERED_EXTERNALLY_TYPE = 7;
    }
}
