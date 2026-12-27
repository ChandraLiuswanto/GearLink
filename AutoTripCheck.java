package local.gearlink;

import java.util.*;

public class AutoTripCheck {
    static int n = 0;
    static void ok(boolean c, String m) { n++; if (!c) throw new AssertionError(m); }
    public static void main(String[] a) {
        long start = System.nanoTime();
        ok(AutoTrip.parse(null) && !AutoTrip.parse("off\n") && AutoTrip.parse("on\n") && AutoTrip.parse("junk"), "parse");
        ok(AutoTrip.parse(AutoTrip.save(true)) && !AutoTrip.parse(AutoTrip.save(false)), "roundtrip");
        ok(AutoTrip.keep(false, 0.1) && !AutoTrip.keep(true, 0.49) && AutoTrip.keep(true, 0.5), "keep");
        AutoTrip.Arm r = new AutoTrip.Arm();
        ok(r.shouldStart(true, false, true), "start");
        ok(!r.shouldStart(false, false, true) && !r.shouldStart(true, true, true) && !r.shouldStart(true, false, false), "no start");
        r.manualStop();
        ok(!r.shouldStart(true, false, true), "after stop");
        r.connected();
        ok(r.shouldStart(true, false, true), "after reconnect");
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }
}
