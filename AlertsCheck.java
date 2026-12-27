package local.gearlink;

import java.util.*;

public class AlertsCheck {
    static int n = 0;
    static void ok(boolean c, String m) { n++; if (!c) throw new AssertionError(m); }
    public static void main(String[] x) {
        long start = System.nanoTime();
        Alerts a = new Alerts();
        ok(a.feed(0, 15.2, 2000, "0000", 0, true).isEmpty(), "start");
        ok(a.feed(9000, 15.2, 2000, "0000", 0, true).isEmpty() && a.active().isEmpty(), "9s no");
        ok(a.feed(10000, 15.2, 2000, "0000", 0, true).equals(Arrays.asList("regulator_high")), "high");
        ok(a.active().get(0).message.equals("Charging voltage high"), "msg");
        ok(a.feed(11000, 15.2, 2000, "0000", 0, true).isEmpty(), "once");
        a.feed(12000, 0, 2000, "0000", 0, true);
        a.feed(30000, 0, 2000, "0000", 0, true);
        ok(a.active().size() == 1, "0.00 V ignored");
        a.feed(40000, 14.0, 2000, "0000", 0, true);
        ok(a.feed(50000, 14.0, 2000, "0000", 0, true).equals(Arrays.asList("regulator_clear")) && a.active().isEmpty(), "clear");
        a.feed(60000, 12.8, 4000, "0000", 0, true);
        ok(a.feed(70000, 12.8, 4000, "0000", 0, true).equals(Arrays.asList("regulator_low")), "low");
        ok(a.active().get(0).message.equals("Battery not charging"), "low msg");
        Alerts b = new Alerts();
        b.feed(0, 12.8, 1000, "0000", 0, true);
        ok(b.feed(20000, 12.8, 1000, "0000", 0, true).isEmpty(), "low rpm no alert");
        ok(b.feed(30000, 12.8, 4000, "0000", 0, false).isEmpty(), "stale ignored");
        Alerts f = new Alerts();
        ok(f.feed(0, 14, 1000, "0000", 0, true).isEmpty(), "fi none");
        ok(f.feed(1000, 14, 1000, "0123", 1, true).equals(Arrays.asList("fi_code")), "fi raised");
        ok(f.active().get(0).code.equals("0123"), "code");
        ok(f.feed(2000, 14, 1000, "0123", 1, true).isEmpty(), "no repeat");
        ok(f.feed(3000, 14, 1000, "0123", 2, true).equals(Arrays.asList("fi_code")), "count rise");
        f.feed(4000, 14, 1000, "0000", 2, true);
        ok(f.active().isEmpty(), "fi clears");
        Alerts g = new Alerts();
        ok(g.feed(0, 14, 1000, "0042", 3, true).equals(Arrays.asList("fi_code")), "fi at connect");
        ok(g.feed(1000, 14, 1000, "0042", 3, true).isEmpty(), "once");
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }
}
