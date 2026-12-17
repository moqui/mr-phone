import org.moqui.mobile.RcsSetupKt;
import org.moqui.mobile.SetupIssue;
import org.moqui.mobile.SetupPhase;

class RcsSetupChecks {
    static void expect(String status, SetupIssue issue, boolean number) {
        var result = RcsSetupKt.setupIssue("Auto-config failed: " + status);
        if (result != issue || result.getOfferNumber() != number) throw new AssertionError(status);
    }
    public static void main(String[] args) {
        expect("Forbidden:DiscoveryHttp403", SetupIssue.DISCOVERY, false);
        expect("Forbidden:SetupHttps403", SetupIssue.REFUSED, true);
        expect("Forbidden:MissingProfile", SetupIssue.PROFILE, false);
        expect("Forbidden:DisabledProfile", SetupIssue.DISABLED, false);
        expect("Forbidden:NoProfileDocument", SetupIssue.NO_DOCUMENT, true);
        expect("Forbidden:NoRcsApplication", SetupIssue.NO_RCS, true);
        expect("Forbidden:NoIndependentIms", SetupIssue.NO_INDEPENDENT_IMS, false);
        expect("Forbidden:NoImsApplication", SetupIssue.NO_IMS_APP, false);
        expect("Forbidden:NoImsAccount", SetupIssue.NO_IMS_ACCOUNT, false);
        expect("Forbidden:NoImsReference", SetupIssue.NO_IMS_REF, false);
        expect("Forbidden:NoMatchingIms", SetupIssue.NO_IMS, false);
        expect("Forbidden:ResetProfile", SetupIssue.RESET, false);
        Long[] delays = {null, 5000L, 30000L, 120000L, null};
        for (int i = 0; i < delays.length; i++) {
            if (!java.util.Objects.equals(delays[i], RcsSetupKt.registrationRetry(i - 1)))
                throw new AssertionError("retry " + (i - 1));
        }
        expect("Forbidden", SetupIssue.UNKNOWN, true);
        expect("Retry after 0 because of reason: RequireCellularNetworkOrMsisdn", SetupIssue.NUMBER, true);
        expect("NetworkIO", SetupIssue.NETWORK, false);
        expect("ServiceUnavailable", SetupIssue.LATER, false);
        expect("InvalidArgument", SetupIssue.SIM, false);
        expect("CodeExpired", SetupIssue.EXPIRED, false);
        expect("SetupTimeout", SetupIssue.TIMEOUT, false);
        var states = new String[]{"", "configuring", "otp_required", "verifying", "error", "configuring", "configured"};
        var expected = new SetupPhase[]{SetupPhase.IDLE, SetupPhase.CONNECTING, SetupPhase.CODE,
            SetupPhase.VERIFYING, SetupPhase.ERROR, SetupPhase.CONNECTING, SetupPhase.READY};
        for (int i = 0; i < states.length; i++) {
            if (RcsSetupKt.setupPhase(i == 6, states[i]) != expected[i]) throw new AssertionError(states[i]);
        }
        if (!RcsSetupKt.validCarrierCode("001234")) throw new AssertionError("leading zero");
        for (String code : new String[]{"", "12+4", " 123", "12345678901234567", "12&x=3"}) {
            if (RcsSetupKt.validCarrierCode(code)) throw new AssertionError("invalid input");
        }
        System.out.println("19 setup errors, 5 retry cases, 7 registration transitions and 6 code formats passed");
    }
}
