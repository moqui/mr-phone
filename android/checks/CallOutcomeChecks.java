import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.moqui.mobile.CallOutcome;

// Run: javac -d out android/native/CallOutcome.java android/checks/CallOutcomeChecks.java
//      java -cp out CallOutcomeChecks android/native/PhoneHomeActivity.kt
class CallOutcomeChecks {
    static int failures;

    static void check(String name, boolean condition) {
        System.out.println((condition ? "ok   " : "FAIL ") + name);
        if (!condition) failures++;
    }

    static void expect(String name, CallOutcome outcome, String code, String messagePart) {
        check(name + " records " + code, code.equals(outcome.code));
        check(name + " shows \"" + messagePart + "\"", outcome.message != null && outcome.message.contains(messagePart));
    }

    public static void main(String[] args) throws Exception {
        CallOutcome placed = CallOutcome.of("placed", null, false);
        check("a placed call shows nothing", placed.message == null);
        check("a placed call records S11", "S11".equals(placed.code));
        expect("refused for permission", CallOutcome.of("refused", "permission", false), "S13", "allow Phone");
        expect("refused for no SIM", CallOutcome.of("refused", "noSim", false), "F13", "SIM");
        expect("refused without Telecom", CallOutcome.of("refused", "noTelecom", false), "F12", "cannot make calls");
        expect("refused for another failure", CallOutcome.of("refused", "failed", false), "S12", "did not start");
        expect("refused with no reason", CallOutcome.of("refused", null, false), "S12", "did not start");
        expect("unexpected state", CallOutcome.of("goOn", null, false), "S12", "did not start");
        expect("emergency refused", CallOutcome.of("refused", "failed", true), "S12", "system emergency dialer");
        expect("emergency in the phone's dialer", CallOutcome.of("dialer", "permission", true), "S13", "Tap Call there");
        check("messages are different per reason", !CallOutcome.of("refused", "permission", false).message
                .equals(CallOutcome.of("refused", "noSim", false).message));

        String activity = Files.readString(Path.of(args[0]), StandardCharsets.UTF_8);
        check("PhoneHomeActivity shows and records the outcome", activity.contains("CallOutcome.of(")
                && activity.contains("IssueReport.trace(it)") && activity.contains("toast(it)"));
        check("PhoneHomeActivity has no generic call failure toast",
                !activity.contains("Call could not start. Check your SIM and phone permissions."));

        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
        System.out.println("all passed");
    }
}
