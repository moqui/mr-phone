import java.util.List;
import org.moqui.simdialer.SimCallRules;

/** Simulated clock and Telecom states. No radio, network or real calls. */
class LongCallChecks {
    static void check(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) {
        var rules = SimCallRules.INSTANCE;
        var live = List.of(new SimCallRules.Shown(4, false, false));
        var waiting = List.of(live.get(0), new SimCallRules.Shown(2, false, false));
        check(rules.current(waiting) == 1);
        check(rules.acceptsRing("second", "second", 2));
        check(rules.acceptsRing("second", "second", 13));
        check(!rules.acceptsRing("old", "second", 2));
        check(!rules.acceptsRing(null, "second", 2));
        for (int state : new int[]{3, 4, 7, 10}) check(!rules.acceptsRing("second", "second", state));
        long expires = 0;
        int acquisitions = 0;
        for (long now = 0; now <= 26 * 3600_000L; now += 1000) {
            if (rules.renewEar(expires > now, expires, now)) {
                check(expires == 0 || expires > now);
                expires = now + SimCallRules.EAR_LEASE_MS;
                acquisitions++;
            }
            check(rules.current(live) == 0);
            check(!rules.acceptsEnd("old", "live", 4));
            check(!rules.acceptsEnd(null, "live", 4));
        }
        check(acquisitions == 7);
        check(rules.renewEar(false, Long.MAX_VALUE, 1));
        check(rules.duration(1, 900001).equals("15:00"));
        check(rules.duration(1, 86400001).equals("24:00:00"));
        check(rules.duration(1, 93600001).equals("26:00:00"));
        check(rules.acceptsEnd("live", "live", 4));
        for (int state : new int[]{2, 7, 10, 13}) check(!rules.acceptsEnd("live", "live", state));
        System.out.println("26 simulated hours, proximity renewal, timestamps and stale End checks passed");
    }
}
