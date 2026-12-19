package org.moqui.mobile;

/**
 * What the person sees and what the session recorder gets after SimCalls.place answers. Pure logic, so a JVM check
 * can test it. The code is a fixed recorder code in the call family (S1x, F1x: phone.call.place). Its letter is the step
 * (S service, F system) and its last digit the outcome (1 ok, 2 failed, 3 blocked). It never holds the number.
 */
public final class CallOutcome {
    /** Null when there is nothing to show. */
    public final String message;
    /** Null when there is nothing to record. */
    public final String code;

    private CallOutcome(String message, String code) {
        this.message = message;
        this.code = code;
    }

    /** [state] and [reason] are the "state" and "reason" of the SimCalls.place answer; [reason] may be null. */
    public static CallOutcome of(String state, String reason, boolean emergency) {
        if ("placed".equals(state)) return new CallOutcome(null, "S11");
        String why = reason == null ? "" : reason;
        String code;
        String detail;
        switch (why) {
            case "permission":
                code = "S13";
                detail = "Android did not allow this call. Open Settings, Apps, MR Phone, Permissions and allow Phone.";
                break;
            case "noSim":
                code = "F13";
                detail = "This SIM cannot make calls now. Check the SIM in Settings and try again.";
                break;
            case "noTelecom":
                code = "F12";
                detail = "This phone cannot make calls from apps.";
                break;
            default:
                code = "S12";
                detail = "The call did not start. Try again.";
        }
        if (emergency) {
            if ("dialer".equals(state)) return new CallOutcome("The phone's dialer opened with the emergency number. Tap Call there.", code);
            return new CallOutcome("Emergency call failed. Use the system emergency dialer.", code);
        }
        return new CallOutcome("Call failed. " + detail, code);
    }
}
