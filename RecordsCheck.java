package local.gearlink;

import java.util.*;

public class RecordsCheck {
    static int n = 0;
    static void ok(boolean c, String m) { n++; if (!c) throw new AssertionError(m); }
    static Records.Trip t(long u, double km, double kmL, double sp, double rpm, double z) {
        Records.Trip x = new Records.Trip(); x.utc = u; x.km = km; x.kmL = kmL; x.maxSpeed = sp; x.maxRpm = rpm; x.best060 = z; return x;
    }
    static Records.Best get(List<Records.Best> l, String s) { for (Records.Best b : l) if (b.label.equals(s)) return b; return null; }
    public static void main(String[] a) {
        long start = System.nanoTime();
        List<Records.Trip> ts = new ArrayList<>(Arrays.asList(t(1, 20, 40, 90, 7000, 6.5), t(2, 3, 80, 110, 7500, 5.9), t(3, 30, 45, 100, 6000, 0)));
        List<Records.Best> r = Records.of(ts);
        ok(get(r, "Top speed").value == 110 && get(r, "Top speed").tripUtc == 2, "speed");
        ok(get(r, "Longest trip").value == 30, "longest");
        ok(get(r, "Best km/L").value == 45 && get(r, "Best km/L").tripUtc == 3, "kmL ignores <5 km");
        ok(get(r, "Highest RPM").value == 7500, "rpm");
        ok(get(r, "Best 0–60").value == 5.9, "060");
        ts.remove(1);
        r = Records.of(ts);
        ok(get(r, "Top speed").value == 100 && get(r, "Highest RPM").value == 7000 && get(r, "Best 0–60").value == 6.5, "delete changes");
        ok(Records.of(new ArrayList<Records.Trip>()).isEmpty(), "empty");
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }
}
