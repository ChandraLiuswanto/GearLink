package local.gearlink;

import java.util.*;

public class ThrottleCalCheck {
    static int n = 0;
    static void ok(boolean c, String m) { n++; if (!c) throw new AssertionError(m); }
    static boolean near(double a, double b) { return Math.abs(a - b) <= 0.05; }
    public static void main(String[] a) {
        long start = System.nanoTime();
        ThrottleCal t = new ThrottleCal(0.64, 4.10, Double.NaN);
        ok(near(t.percent(4.10, 0), 100) && near(t.percent(0.64, 0), 0) && near(t.percent(2.37, 0), 50), "map");
        ok(t.percent(5.0, 0) == 100 && t.percent(0.1, 0) == 0, "clamp");
        ok(near(t.percent(0.66, 3000), 0.58), "idle nan uses closed");
        ThrottleCal i = new ThrottleCal(0.64, 4.10, 0.66);
        ok(near(i.percent(0.66, 1500), 0) && near(i.percent(0.66, 0), 0.58), "idle used when running");
        ok("Twist further and try again".equals(ThrottleCal.validate(0.64, 1.5)), "span");
        ok("Sensor reading out of range".equals(ThrottleCal.validate(0.1, 4.1)) && "Sensor reading out of range".equals(ThrottleCal.validate(0.64, 4.95)), "range");
        ok(ThrottleCal.validate(0.64, 4.10) == null, "valid");
        ok("Twist further and try again".equals(ThrottleCal.validate(4.10, 0.64)), "inverted span");
        ok(ThrottleCal.validateIdle(0.2) == null && ThrottleCal.validateIdle(0.66) == null
            && ThrottleCal.validateIdle(4.9) == null, "idle range inclusive");
        String rangeError = "Sensor reading out of range";
        ok(rangeError.equals(ThrottleCal.validateIdle(0.19)) && rangeError.equals(ThrottleCal.validateIdle(4.91)), "idle out of range");
        ok(rangeError.equals(ThrottleCal.validateIdle(Double.NaN))
            && rangeError.equals(ThrottleCal.validateIdle(Double.POSITIVE_INFINITY)), "idle non-finite");
        Map<String, ThrottleCal> m = new LinkedHashMap<>();
        m.put("bikeA", t); m.put("bikeB", i);
        Map<String, ThrottleCal> p = ThrottleCal.parseAll(ThrottleCal.saveAll(m));
        ok(p.size() == 2 && near(p.get("bikeA").full, 4.10) && Double.isNaN(p.get("bikeA").idle) && near(p.get("bikeB").idle, 0.66), "roundtrip");
        p = ThrottleCal.parseAll("bad\nx\ta\tb\t-\n" + ThrottleCal.saveAll(m));
        ok(p.size() == 2 && ThrottleCal.parseAll(null).isEmpty(), "corrupt");
        p = ThrottleCal.parseAll("inverted\t4.10\t0.64\t-\n" + ThrottleCal.saveAll(m));
        ok(p.keySet().equals(m.keySet()), "skip inverted saved calibration");
        p = ThrottleCal.parseAll("badIdle\t0.64\t4.10\t5.200\n");
        ok(p.size() == 1 && near(p.get("badIdle").full, 4.10) && Double.isNaN(p.get("badIdle").idle), "saved idle out of range dropped, span kept");
        ThrottleCal.Steady s = new ThrottleCal.Steady();
        double r = Double.NaN;
        for (long ms = 0; ms < 2000; ms += 100) r = s.feed(ms, 0.64 + (ms % 200 == 0 ? 0.01 : -0.01), true);
        ok(Double.isNaN(r), "1900 not yet");
        ok(Double.isNaN(s.feed(1999, 0.64, true)), "1999");
        r = s.feed(2000, 0.64, true);
        ok(!Double.isNaN(r) && near(r, 0.64), "2000 mean");
        s.reset();
        s.feed(0, 0.64, true); s.feed(1500, 0.64, true);
        ok(Double.isNaN(s.feed(1600, 0.70, true)), "jump");
        ok(Double.isNaN(s.feed(3500, 0.70, true)), "restarted after jump");
        s.feed(0, 0.64, true);
        s.feed(1000, 0.64, false);
        ok(Double.isNaN(s.feed(2000, 0.64, true)), "stale resets");
        ok(s.progress(2500) > 0f, "progress");
        s.reset();
        for (int ms = 0; ms <= 2000; ms += 125) r = s.feed(ms, 0.64 + 0.05 * ms / 2000, true);
        ok(Double.isNaN(r), "slow drift leaves the initial band");
        ok(Double.isNaN(s.feed(3249, 0.69, true)), "restarted drift window not yet steady");
        ok(near(s.feed(3250, 0.69, true), 0.69), "restarted drift window saves");
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }
}
