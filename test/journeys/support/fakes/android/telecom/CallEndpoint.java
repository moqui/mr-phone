package android.telecom;
import android.os.ParcelUuid;
public final class CallEndpoint {
    public static final int TYPE_UNKNOWN = -1, TYPE_EARPIECE = 1, TYPE_BLUETOOTH = 2, TYPE_WIRED_HEADSET = 3, TYPE_SPEAKER = 4, TYPE_STREAMING = 5;
    final CharSequence name; final int type; final ParcelUuid id;
    public CallEndpoint(CharSequence name, int type, ParcelUuid id) { this.name = name; this.type = type; this.id = id; }
    public CharSequence getEndpointName() { return name; }
    public int getEndpointType() { return type; }
    public ParcelUuid getIdentifier() { return id; }
}
