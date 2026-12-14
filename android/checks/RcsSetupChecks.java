import org.moqui.mobile.RcsSetupKt;
import org.moqui.mobile.SetupIssue;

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
        expect("Forbidden", SetupIssue.UNKNOWN, true);
        expect("Retry after 0 because of reason: RequireCellularNetworkOrMsisdn", SetupIssue.NUMBER, true);
        expect("NetworkIO", SetupIssue.NETWORK, false);
        expect("ServiceUnavailable", SetupIssue.LATER, false);
        expect("InvalidArgument", SetupIssue.SIM, false);
        System.out.println("9 RCS setup classifications passed");
    }
}
