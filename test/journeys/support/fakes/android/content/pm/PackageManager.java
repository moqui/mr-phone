package android.content.pm;

import android.content.Intent;
import fake.Phone;
import java.util.ArrayList;
import java.util.List;

public class PackageManager {
    public static final PackageManager INSTANCE = new PackageManager();
    public static final int PERMISSION_GRANTED = 0, PERMISSION_DENIED = -1;
    public List<ResolveInfo> queryIntentActivities(Intent intent, int flags) {
        List<ResolveInfo> list = new ArrayList<>();
        if (Intent.ACTION_DIAL.equals(intent.getAction())) for (String p : Phone.now.dialers) list.add(new ResolveInfo(p));
        return list;
    }
}
