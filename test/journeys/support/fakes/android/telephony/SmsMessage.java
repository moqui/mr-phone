package android.telephony;
public class SmsMessage {
    final String from, body; final long at;
    public SmsMessage(String from, String body, long at) { this.from = from; this.body = body; this.at = at; }
    public String getDisplayOriginatingAddress() { return from; }
    public String getOriginatingAddress() { return from; }
    public String getDisplayMessageBody() { return body; }
    public String getMessageBody() { return body; }
    public long getTimestampMillis() { return at; }
    public int getStatus() { return 0; }
    public static SmsMessage createFromPdu(byte[] pdu, String format) { return null; }
}
