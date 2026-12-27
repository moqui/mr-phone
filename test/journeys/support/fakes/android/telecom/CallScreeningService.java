package android.telecom;
import android.app.Service;
import java.util.concurrent.CountDownLatch;
public abstract class CallScreeningService extends Service {
    public CallResponse response; public final CountDownLatch responded = new CountDownLatch(1);
    public abstract void onScreenCall(Call.Details details);
    public final void respondToCall(Call.Details d, CallResponse r) { response = r; responded.countDown(); }
    public static class CallResponse {
        public boolean disallow, reject, skipNotification, skipCallLog, silence;
        public static class Builder {
            final CallResponse r = new CallResponse();
            public Builder setDisallowCall(boolean b) { r.disallow = b; return this; }
            public Builder setRejectCall(boolean b) { r.reject = b; return this; }
            public Builder setSkipNotification(boolean b) { r.skipNotification = b; return this; }
            public Builder setSkipCallLog(boolean b) { r.skipCallLog = b; return this; }
            public Builder setSilenceCall(boolean b) { r.silence = b; return this; }
            public CallResponse build() { return r; }
        }
    }
}
