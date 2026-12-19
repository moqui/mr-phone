package android.provider;
import android.content.Context;
import android.content.Intent;
import android.telephony.SmsMessage;
public final class Telephony {
    public static final class Sms {
        public static String getDefaultSmsPackage(Context c) { return fake.Phone.now.smsRole ? c.getPackageName() : "com.google.android.apps.messaging"; }
        public static final class Intents {
            public static final String SMS_DELIVER_ACTION = "android.provider.Telephony.SMS_DELIVER";
            /** A step puts the parts in the intent's extras under "parts", as the PDUs Android hands the receiver. */
            public static SmsMessage[] getMessagesFromIntent(Intent i) { return (SmsMessage[]) i.extras.get("parts"); }
        }
    }
}
