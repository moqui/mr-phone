package android.telephony;
import java.util.ArrayList;
public class SmsManager {
    public static final String EXTRA_MMS_DATA = "android.telephony.extra.MMS_DATA";
    public android.os.Bundle getCarrierConfigValues() { return new android.os.Bundle(); }
    public void sendMultimediaMessage(android.content.Context c, android.net.Uri u, String url, android.os.Bundle b, android.app.PendingIntent p) {}
    public SmsManager createForSubscriptionId(int id) { return this; }
    public ArrayList<String> divideMessage(String text) { ArrayList<String> l = new ArrayList<>(); l.add(text); return l; }
    public void sendMultipartTextMessage(String to, String sc, ArrayList<String> parts, ArrayList<?> sent, ArrayList<?> delivered) {
        fake.Phone.now.textsSent.add(to + ": " + String.join("", parts));
    }
}
