package android.telecom;
public class DisconnectCause {
    public static final int UNKNOWN = 0, ERROR = 1, LOCAL = 2, REMOTE = 3, CANCELED = 4, MISSED = 5, REJECTED = 6, BUSY = 7, RESTRICTED = 8, OTHER = 9;
    final int code; final String reason; final CharSequence label;
    public DisconnectCause(int code) { this(code, null, null); }
    public DisconnectCause(int code, CharSequence label, String reason) { this.code = code; this.label = label; this.reason = reason; }
    public int getCode() { return code; }
    public String getReason() { return reason; }
    public CharSequence getLabel() { return label; }
}
