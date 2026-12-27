package android.telephony;
import fake.Phone;
import java.util.ArrayList;
import java.util.List;
public class SubscriptionManager {
    public static final int INVALID_SUBSCRIPTION_ID = -1;
    public static final String EXTRA_SUBSCRIPTION_INDEX = "android.telephony.extra.SUBSCRIPTION_INDEX";
    public List<SubscriptionInfo> getActiveSubscriptionInfoList() {
        List<SubscriptionInfo> list = new ArrayList<>();
        for (Phone.Sim s : Phone.now.sims) list.add(new SubscriptionInfo(s));
        return list;
    }
    public String getPhoneNumber(int subId) { return ""; }
    public static int getDefaultVoiceSubscriptionId() { return Phone.now.sims.isEmpty() ? INVALID_SUBSCRIPTION_ID : Phone.now.sims.get(0).subId; }
    public static int getDefaultSmsSubscriptionId() { return Phone.now.defaultSmsSub; }
    public static boolean isValidSubscriptionId(int id) { return id >= 0; }
}
