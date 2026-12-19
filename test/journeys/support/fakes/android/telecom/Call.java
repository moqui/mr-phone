package android.telecom;

import android.net.Uri;
import android.os.Handler;
import java.util.*;

/** A Telecom call that a step drives: its state changes reach the registered callbacks, as Telecom's do. */
public class Call {
    public static final int STATE_NEW = 0, STATE_DIALING = 1, STATE_RINGING = 2, STATE_HOLDING = 3, STATE_ACTIVE = 4,
        STATE_DISCONNECTED = 7, STATE_SELECT_PHONE_ACCOUNT = 8, STATE_CONNECTING = 9, STATE_DISCONNECTING = 10,
        STATE_PULLING_CALL = 11, STATE_AUDIO_PROCESSING = 12, STATE_SIMULATED_RINGING = 13;
    public static final String AVAILABLE_PHONE_ACCOUNTS = "selectPhoneAccountAccounts", EXTRA_SUGGESTED_PHONE_ACCOUNTS = "android.telecom.extra.SUGGESTED_PHONE_ACCOUNTS";

    public static abstract class Callback {
        public void onStateChanged(Call call, int state) {}
        public void onDetailsChanged(Call call, Details details) {}
        public void onConferenceableCallsChanged(Call call, List<Call> calls) {}
        public void onParentChanged(Call call, Call parent) {}
        public void onChildrenChanged(Call call, List<Call> children) {}
    }

    public static class Details {
        public static final int DIRECTION_INCOMING = 0, DIRECTION_OUTGOING = 1;
        public static final int PROPERTY_CONFERENCE = 0x1, PROPERTY_EMERGENCY_CALLBACK_MODE = 0x4, PROPERTY_WIFI = 0x8,
            PROPERTY_HIGH_DEF_AUDIO = 0x10, PROPERTY_NETWORK_IDENTIFIED_EMERGENCY_CALL = 0x800;
        public int state, capabilities, properties, presentation = TelecomManager.PRESENTATION_ALLOWED, direction = DIRECTION_OUTGOING;
        public Uri handle; public String callerDisplayName, contactDisplayName; public long connectTimeMillis;
        public DisconnectCause disconnectCause; public PhoneAccountHandle account;
        public int getState() { return state; }
        public Uri getHandle() { return handle; }
        public int getHandlePresentation() { return presentation; }
        public String getCallerDisplayName() { return callerDisplayName; }
        public String getContactDisplayName() { return contactDisplayName; }
        public long getConnectTimeMillis() { return connectTimeMillis; }
        public int getCallCapabilities() { return capabilities; }
        public int getCallProperties() { return properties; }
        public boolean hasProperty(int p) { return (properties & p) == p; }
        public DisconnectCause getDisconnectCause() { return disconnectCause; }
        public int getCallDirection() { return direction; }
        public PhoneAccountHandle getAccountHandle() { return account; }
        public final android.os.Bundle extras = new android.os.Bundle();
        public android.os.Bundle getExtras() { return extras; }
    }

    public final Details details = new Details();
    public final List<Call> children = new ArrayList<>(), conferenceable = new ArrayList<>();
    public Call parent;
    private final Map<Callback, Handler> callbacks = new LinkedHashMap<>();
    /** What the app asked of the call: answer 0, reject true text, disconnect, hold. */
    public final List<String> asked = new ArrayList<>();

    public Call(String number, int state) {
        details.state = state;
        details.handle = number == null ? null : Uri.fromParts("tel", number, null);
        if (state == STATE_RINGING) details.direction = Details.DIRECTION_INCOMING;
    }

    public Details getDetails() { return details; }
    @Deprecated public int getState() { return details.state; }
    public Call getParent() { return parent; }
    public List<Call> getChildren() { return children; }
    public List<Call> getConferenceableCalls() { return conferenceable; }
    public void registerCallback(Callback c, Handler h) { callbacks.put(c, h); }
    public void unregisterCallback(Callback c) { callbacks.remove(c); }
    public int callbacks() { return callbacks.size(); }
    public void answer(int videoState) { asked.add("answer " + videoState); }
    public void reject(boolean withText, String text) { asked.add("reject " + withText + " " + text); }
    public void disconnect() { asked.add("disconnect"); }
    public void hold() { asked.add("hold"); }
    public void unhold() { asked.add("unhold"); }
    public void playDtmfTone(char c) { asked.add("dtmf " + c); }
    public void stopDtmfTone() {}
    public void mergeConference() { asked.add("merge"); }
    public void swapConference() { asked.add("swap"); }
    public void conference(Call other) { asked.add("conference"); }
    public void phoneAccountSelected(PhoneAccountHandle h, boolean d) { asked.add("account " + h.getId()); }

    /** Telecom moves the call to [state]: each callback hears it, as Telecom's do on their handler. */
    public void become(int state) {
        details.state = state;
        for (Callback c : new ArrayList<>(callbacks.keySet())) c.onStateChanged(this, state);
    }
}
