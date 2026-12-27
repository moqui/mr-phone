package android.telecom;
public class CallAudioState {
    public static final int ROUTE_EARPIECE = 1, ROUTE_BLUETOOTH = 2, ROUTE_WIRED_HEADSET = 4, ROUTE_SPEAKER = 8;
    final boolean muted; final int route, mask;
    public CallAudioState(boolean muted, int route, int mask) { this.muted = muted; this.route = route; this.mask = mask; }
    public boolean isMuted() { return muted; }
    public int getRoute() { return route; }
    public int getSupportedRouteMask() { return mask; }
}
