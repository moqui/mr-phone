package android.app.role;
public class RoleManager {
    public static final String ROLE_DIALER = "android.app.role.DIALER", ROLE_SMS = "android.app.role.SMS";
    public boolean isRoleHeld(String role) { return ROLE_DIALER.equals(role) ? fake.Phone.now.dialerRole : fake.Phone.now.smsRole; }
    public boolean isRoleAvailable(String role) { return true; }
}
