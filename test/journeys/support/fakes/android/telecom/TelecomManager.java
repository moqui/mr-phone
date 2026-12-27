package android.telecom;

import android.content.ComponentName;
import android.net.Uri;
import android.os.Bundle;
import fake.Phone;
import java.util.ArrayList;
import java.util.List;

/** Telecom of the fake phone: its SIM accounts, the default dialers, and placeCall as the phone is set up to answer. */
public class TelecomManager {
    public static final String EXTRA_PHONE_ACCOUNT_HANDLE = "android.telecom.extra.PHONE_ACCOUNT_HANDLE";
    public static final int PRESENTATION_ALLOWED = 1, PRESENTATION_RESTRICTED = 2, PRESENTATION_UNKNOWN = 3;
    static PhoneAccountHandle handle(Phone.Sim s) { return new PhoneAccountHandle(new ComponentName("com.android.phone", "TelephonyConnectionService"), s.handleId); }
    public List<PhoneAccountHandle> getCallCapablePhoneAccounts() {
        if (!Phone.now.granted.contains("android.permission.READ_PHONE_STATE")) throw new SecurityException("READ_PHONE_STATE");
        List<PhoneAccountHandle> list = new ArrayList<>();
        for (Phone.Sim s : Phone.now.sims) list.add(handle(s));
        return list;
    }
    public PhoneAccount getPhoneAccount(PhoneAccountHandle h) {
        for (Phone.Sim s : Phone.now.sims) if (s.handleId.equals(h.getId())) return new PhoneAccount(PhoneAccount.CAPABILITY_SIM_SUBSCRIPTION | PhoneAccount.CAPABILITY_CALL_PROVIDER, s.carrier);
        return null;
    }
    public String getDefaultDialerPackage() { return Phone.now.defaultDialer; }
    public String getSystemDialerPackage() { return Phone.now.systemDialer; }
    public void placeCall(Uri address, Bundle extras) {
        switch (Phone.now.place) {
            case SECURITY: throw new SecurityException("Permission Denial: CALL_PHONE");
            case ERROR: throw new IllegalStateException("Telecom is not ready");
            default: Phone.now.placed.add(address); Phone.now.placedExtras.add(extras);
        }
    }
    public boolean isInCall() { return false; }
}
