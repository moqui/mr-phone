package android.content;

import android.database.Cursor;
import android.net.Uri;
import fake.FakeCursor;
import fake.Phone;
import java.io.InputStream;
import java.util.*;

/** Answers the two queries the call code makes: a number's contact name, and the call log. */
public class ContentResolver {
    public static final ContentResolver INSTANCE = new ContentResolver();
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        String text = uri.toString();
        if (text.startsWith("content://com.android.contacts/phone_lookup/")) {
            String number = Uri.decode(uri.getLastPathSegment());
            String name = Phone.now.contacts.get(number);
            List<Object[]> rows = new ArrayList<>();
            if (name != null) rows.add(new Object[]{name, null});
            return new FakeCursor(rows);
        }
        if (text.startsWith("content://call_log/calls")) {
            Phone.now.callLogOrder = order;
            return new FakeCursor(Phone.now.callLog);
        }
        return null;
    }
    public String getType(Uri uri) { return null; }
    public int update(Uri uri, ContentValues values, String where, String[] args) { return 0; }
    public InputStream openInputStream(Uri uri) { return null; }
}
