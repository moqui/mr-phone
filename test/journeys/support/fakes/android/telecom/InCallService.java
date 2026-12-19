package android.telecom;
import android.app.Service;
import java.util.ArrayList;
import java.util.List;
public abstract class InCallService extends Service {
    public final List<String> asked = new ArrayList<>();
    public CallAudioState audio; public CallEndpoint endpoint;
    public void onCallAdded(Call call) {}
    public void onCallRemoved(Call call) {}
    public void onAvailableCallEndpointsChanged(List<CallEndpoint> e) {}
    public void onCallEndpointChanged(CallEndpoint e) {}
    public void onMuteStateChanged(boolean muted) {}
    @Deprecated public void onCallAudioStateChanged(CallAudioState s) {}
    public final void setMuted(boolean on) { asked.add("mute " + on); }
    @Deprecated public final void setAudioRoute(int route) { asked.add("route " + route); }
    @Deprecated public final CallAudioState getCallAudioState() { return audio; }
    public final CallEndpoint getCurrentCallEndpoint() { return endpoint; }
    public final void requestCallEndpointChange(CallEndpoint e, java.util.concurrent.Executor x, android.os.OutcomeReceiver<Void, CallEndpointException> r) { asked.add("endpoint " + e.getEndpointName()); }
}
