package local.gearlink;

import java.util.*;

public class AlertsCheck {
    static int n = 0;
    static void ok(boolean c, String m) { n++; if (!c) throw new AssertionError(m); }
    public static void main(String[] x) {
        long start = System.nanoTime();
        Alerts a = new Alerts();
        ok(a.feed(0, 15.2, 2000, "0000", 0, true).isEmpty(), "start");
        for (long t = 1000; t < 10000; t += 1000)
            ok(a.feed(t, 15.2, 2000, "0000", 0, true).isEmpty() && a.active().isEmpty(), "9s no");
        ok(a.feed(10000, 15.2, 2000, "0000", 0, true).equals(Arrays.asList("regulator_high")), "high");
        ok(a.active().get(0).message.equals("Charging voltage high"), "msg");
        ok(a.feed(11000, 15.2, 2000, "0000", 0, true).isEmpty(), "once");
        for (long t = 12000; t <= 30000; t += 1000) a.feed(t, 0, 2000, "0000", 0, true);
        ok(a.active().size() == 1, "0.00 V ignored");
        for (long t = 31000; t < 41000; t += 1000) ok(a.feed(t, 14.0, 2000, "0000", 0, true).isEmpty(), "clear hold");
        ok(a.feed(41000, 14.0, 2000, "0000", 0, true).equals(Arrays.asList("regulator_clear")) && a.active().isEmpty(), "clear");
        for (long t = 42000; t < 52000; t += 1000) a.feed(t, 12.8, 4000, "0000", 0, true);
        ok(a.feed(52000, 12.8, 4000, "0000", 0, true).equals(Arrays.asList("regulator_low")), "low");
        ok(a.active().get(0).message.equals("Battery not charging"), "low msg");
        Alerts b = new Alerts();
        for (long t = 0; t <= 20000; t += 1000) ok(b.feed(t, 12.8, 1000, "0000", 0, true).isEmpty(), "low rpm no alert");
        ok(b.feed(21000, 12.8, 4000, "0000", 0, false).isEmpty(), "stale ignored");
        Alerts f = new Alerts();
        ok(f.feed(0, 14, 1000, "0000", 0, true).isEmpty(), "fi none");
        ok(f.feed(1000, 14, 1000, "0123", 1, true).equals(Arrays.asList("fi_code")), "fi raised");
        ok(f.active().get(0).code.equals("0123"), "code");
        ok(f.feed(2000, 14, 1000, "0123", 1, true).isEmpty(), "no repeat");
        ok(f.feed(3000, 14, 1000, "0123", 2, true).equals(Arrays.asList("fi_code")), "count rise");
        f.feed(4000, 14, 1000, "0000", 2, true);
        ok(f.active().isEmpty(), "fi clears");
        Alerts h = new Alerts();
        for (long t = 0; t <= 5000; t += 1000) h.feed(t, 15.2, 2000, "0000", 0, true);
        ok(h.feed(65000, 15.2, 2000, "0000", 0, true).isEmpty() && h.active().isEmpty(), "60 s gap resets hold");
        ok(h.feed(66000, 15.2, 2000, "0000", 0, true).isEmpty(), "hold restarts after gap");
        Alerts sg = new Alerts();
        for (long t = 0; t <= 5000; t += 1000) sg.feed(t, 15.2, 2000, "0000", 0, true);
        sg.feed(6000, 15.2, 2000, "0000", 0, false);
        ok(sg.feed(10000, 15.2, 2000, "0000", 0, true).isEmpty() && sg.active().isEmpty(), "stale sample resets hold");
        Alerts c = new Alerts();
        for (long t = 0; t <= 10000; t += 1000) c.feed(t, 15.2, 2000, "0000", 0, true);
        ok(c.active().size() == 1, "high for clear test");
        for (long t = 11000; t <= 15000; t += 1000) c.feed(t, 14.0, 2000, "0000", 0, true);
        ok(c.feed(80000, 14.0, 2000, "0000", 0, true).isEmpty() && c.active().size() == 1, "gap resets clear");
        Alerts z = new Alerts();
        z.feed(0, 14, 1000, "0000", 1, true);
        ok(z.feed(1000, 14, 1000, "0000", 2, true).equals(Arrays.asList("fi_code")) && z.active().isEmpty(), "count rise with 0000 logs, no banner");
        ok(z.feed(2000, 14, 1000, "0000", 2, true).isEmpty(), "0000 no repeat");
        Alerts g = new Alerts();
        ok(g.feed(0, 14, 1000, "0042", 3, true).equals(Arrays.asList("fi_code")), "fi at connect");
        ok(g.feed(1000, 14, 1000, "0042", 3, true).isEmpty(), "once");
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }
}
