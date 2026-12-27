package android.telephony;
import android.telecom.PhoneAccountHandle;
import fake.Phone;
public class TelephonyManager {
    public boolean isEmergencyNumber(String number) { return Phone.now.emergencyNumbers.contains(number.trim()); }
    public int getSubscriptionId(PhoneAccountHandle h) {
        for (Phone.Sim s : Phone.now.sims) if (s.handleId.equals(h.getId())) return s.subId;
        return SubscriptionManager.INVALID_SUBSCRIPTION_ID;
    }
    public TelephonyManager createForSubscriptionId(int id) { return this; }
    public String getVoiceMailNumber() { return null; }
    public String getNetworkCountryIso() { return "us"; }
    public String getSimCountryIso() { return "us"; }
}
