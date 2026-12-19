package android.provider;
import android.net.Uri;
public final class ContactsContract {
    public static final class PhoneLookup {
        public static final Uri CONTENT_FILTER_URI = Uri.parse("content://com.android.contacts/phone_lookup");
        public static final String DISPLAY_NAME = "display_name", PHOTO_URI = "photo_uri";
    }
    public static final class Contacts { public static final Uri CONTENT_URI = Uri.parse("content://com.android.contacts/contacts"); }
    public static final class Intents { public static final class Insert { public static final String PHONE = "phone"; } }
}
