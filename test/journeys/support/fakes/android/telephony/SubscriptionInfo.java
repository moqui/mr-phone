package android.telephony;
public class SubscriptionInfo {
    final fake.Phone.Sim sim;
    public SubscriptionInfo(fake.Phone.Sim s) { sim = s; }
    public int getSubscriptionId() { return sim.subId; }
    public int getSimSlotIndex() { return sim.slot - 1; }
    public CharSequence getCarrierName() { return sim.carrier; }
    public String getCountryIso() { return "us"; }
    public String getIccId() { return "icc" + sim.subId; }
    public String getNumber() { return ""; }
}
