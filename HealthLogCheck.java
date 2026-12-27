package local.gearlink;

import java.util.*;

public class HealthLogCheck {
    static int n = 0;
    static void ok(boolean c, String m) { n++; if (!c) throw new AssertionError(m); }
    static HealthLog.Entry e(long u) { HealthLog.Entry x = new HealthLog.Entry(); x.utc = u; x.restV = 12.6; x.crankV = 10.1; x.chargingV = 14.2; x.longTrim = 3; x.idleStd = Double.NaN; return x; }
    public static void main(String[] a) {
        long start = System.nanoTime();
        List<HealthLog.Entry> l = new ArrayList<>();
        for (int i = 1; i <= 51; i++) l = HealthLog.add(l, e(i));
        ok(l.size() == 50 && l.get(0).utc == 51 && l.get(49).utc == 2, "51st dropped, newest first");
        List<HealthLog.Entry> p = HealthLog.parse(HealthLog.save(l));
        ok(p.size() == 50 && p.get(0).utc == 51 && Double.isNaN(p.get(0).idleStd) && p.get(0).crankV == 10.1, "roundtrip");
        ok(HealthLog.parse(null).isEmpty() && HealthLog.parse("junk\n1\t2").isEmpty(), "garbage");
        ok(HealthLog.weak(9.5) && !HealthLog.weak(9.6), "weak");
        ok(HealthLog.mixtureFlag(10.1) && HealthLog.mixtureFlag(-10.1) && !HealthLog.mixtureFlag(10), "mixture");
        ok(HealthLog.fileName("AA:BB").equals("health-AA_BB"), "file");
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }
}
