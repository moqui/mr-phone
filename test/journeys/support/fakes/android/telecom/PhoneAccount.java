package android.telecom;
public final class PhoneAccount {
    public static final String SCHEME_TEL = "tel", SCHEME_SIP = "sip";
    public static final int CAPABILITY_CALL_PROVIDER = 0x2, CAPABILITY_SIM_SUBSCRIPTION = 0x4, CAPABILITY_SELF_MANAGED = 0x800;
    private final int capabilities; private final CharSequence label;
    public PhoneAccount(int c, CharSequence l) { capabilities = c; label = l; }
    public boolean hasCapabilities(int c) { return (capabilities & c) == c; }
    public CharSequence getLabel() { return label; }
}
