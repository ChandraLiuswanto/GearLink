package local.gearlink;

import java.util.*;

public class DerivedCheck {
    static int n = 0;
    static void ok(boolean c, String m) { n++; if (!c) throw new AssertionError(m); }
    static boolean near(double a, double b, double e) { return Math.abs(a - b) <= e; }
    static boolean nan(double v) { return Double.isNaN(v); }

    static Derived.Snap snap(double speed, double fuel, double rpm, double throttle, double battery,
                             double temp, double intake, double ambient, boolean fresh) {
        Derived.Snap s = new Derived.Snap();
        s.speed = speed; s.fuelLh = fuel; s.rpm = rpm; s.throttle = throttle; s.battery = battery;
        s.tempC = temp; s.intakeKpa = intake; s.ambientKpa = ambient; s.fresh = fresh;
        return s;
    }
    static Derived.Snap ride(double speed, double fuel) { return snap(speed, fuel, 4000, 20, 14.2, 70, 50, 101, true); }

    public static void main(String[] a) {
        long start = System.nanoTime();

        // Criterion 7: economy and consumption with thresholds.
        Derived.Snap s = ride(40, 1.00);
        ok(near(Derived.economy(s), 40.0, 1e-9), "economy 40");
        ok(near(Derived.consumption(s), 2.5, 1e-9), "consumption 2.5");
        ok(Derived.format("Economy", Derived.economy(s)).equals("Economy: 40.0 km/L"), "economy text");
        ok(Derived.format("Economy km/L", 40).equals("Economy km/L: 40.0"), "obsolete key uses generic format");
        ok(Derived.format("Consumption", Derived.consumption(s)).equals("Consumption: 2.5 L/100 km"), "consumption text");
        ok(nan(Derived.economy(ride(3, 1))) && nan(Derived.consumption(ride(3, 1))), "speed 3");
        ok(Derived.format("Economy", Derived.economy(ride(3, 1))).equals("Economy: —"), "speed 3 text");
        ok(nan(Derived.economy(ride(4.99, 1))) && !nan(Derived.economy(ride(5, 1))), "speed threshold 5");
        ok(nan(Derived.economy(ride(40, 0.049))) && !nan(Derived.economy(ride(40, 0.05))), "fuel threshold 0.05");
        ok(nan(Derived.economy(ride(40, 0))) && nan(Derived.consumption(ride(40, 0))), "engine braking no infinity");
        ok(nan(Derived.consumption(ride(40, 0.049))) && nan(Derived.consumption(ride(4.99, 1))), "consumption thresholds");
        Derived.Snap stale = snap(40, 1, 4000, 20, 14.2, 70, 50, 101, false);
        ok(nan(Derived.economy(stale)) && nan(Derived.consumption(stale)) && nan(Derived.co2(stale))
            && nan(Derived.ratio(stale)) && nan(Derived.breathing(stale)) && Derived.charging(stale) == null, "stale");
        ok(nan(Derived.economy(ride(Double.NaN, 1))) && nan(Derived.economy(ride(40, Double.NaN))), "missing inputs");

        // CO2 = consumption × 23.1.
        ok(near(Derived.co2(s), 2.5 * 23.1, 1e-9), "co2");
        ok(nan(Derived.co2(ride(3, 1))) && nan(Derived.co2(ride(40, 0))), "co2 thresholds");
        ok(Derived.format("CO₂", Derived.co2(s)).equals("CO₂: 58 g/km"), "co2 text");

        // Ratio.
        Derived.Snap r = snap(40, 1, 4000, 20, 14.2, 70, 50, 101, true);
        ok(near(Derived.ratio(r), 10.0, 1e-9), "ratio");
        ok(Derived.format("Ratio", 10.0).equals("Ratio: 10.0 km/h per 1,000 rpm"), "ratio text");
        ok(nan(Derived.ratio(snap(4.99, 1, 4000, 20, 14, 70, 50, 101, true))), "ratio speed");
        ok(nan(Derived.ratio(snap(40, 1, 0, 20, 14, 70, 50, 101, true))), "ratio rpm 0");
        ok(nan(Derived.ratio(snap(40, 1, -5, 20, 14, 70, 50, 101, true))), "ratio rpm negative");

        // Criterion 9: charging.
        ok(Derived.charging(snap(0, 0, 0, 0, 12.6, 30, 100, 101, true)) == null, "charging rpm 0");
        ok(Derived.text("Charging", Derived.charging(snap(0, 0, 0, 0, 12.6, 30, 100, 101, true))).equals("Charging: —"), "charging dash");
        ok("Charging".equals(Derived.charging(snap(0, 0, 1500, 0, 13.5, 30, 100, 101, true))), "charging 13.5");
        ok("Not charging".equals(Derived.charging(snap(0, 0, 1500, 0, 13.49, 30, 100, 101, true))), "not charging");
        ok(Derived.charging(snap(0, 0, 1500, 0, 0, 30, 100, 101, true)) == null, "battery 0");
        ok(Derived.text("Charging", "Charging").equals("Charging: Charging"), "charging text");

        // Criterion 9c: warm-up.
        ok("Cold".equals(Derived.warmUp(39)) && "Cold".equals(Derived.warmUp(39.9)), "cold");
        ok("Warming".equals(Derived.warmUp(40)) && "Warming".equals(Derived.warmUp(59.9)), "warming");
        ok("Warm".equals(Derived.warmUp(60)) && "Warm".equals(Derived.warmUp(90)), "warm");
        ok(Derived.warmUp(Double.NaN) == null, "warm-up NaN");

        // Criterion 9d: breathing.
        Derived.Snap b = snap(0, 0.2, 1500, 0, 14, 60, 50.6, 101.2, true);
        ok(near(Derived.breathing(b), 50.0, 1e-9), "breathing");
        ok(Derived.format("Breathing", Derived.breathing(b)).equals("Breathing: 50.0 %"), "breathing text");
        ok(nan(Derived.breathing(snap(0, 0, 0, 0, 12.6, 30, 100, 101.2, true))), "breathing rpm 0");
        ok(nan(Derived.breathing(snap(0, 0, 1500, 0, 14, 60, 50, 0, true))), "breathing ambient 0");
        ok(nan(Derived.breathing(snap(0, 0, 1500, 0, 14, 60, Double.NaN, 101, true))), "breathing missing");

        // Format.
        ok(Derived.format("Fuel used", 0.4567).equals("Fuel used: 0.46 L"), "fuel used");
        ok(Derived.format("Acceleration", -3.25).equals("Acceleration: -3.3 km/h/s")
            || Derived.format("Acceleration", -3.25).equals("Acceleration: -3.2 km/h/s"), "accel neg");
        ok(Derived.format("Altitude change", 100.4).equals("Altitude change: +100 m"), "altitude +");
        ok(Derived.format("Altitude change", -12.0).equals("Altitude change: -12 m"), "altitude -");
        ok(Derived.format("Smoothness", 87.4).equals("Smoothness: 87 /100"), "smoothness");
        ok(Derived.format("Idle time", 12.6).equals("Idle time: 13 %"), "idle");
        ok(Derived.format("Trip economy", 37.84).equals("Trip economy: 37.8 km/L"), "trip economy");
        ok(Derived.format("Economy", Double.POSITIVE_INFINITY).equals("Economy: —"), "infinity dash");
        ok(Derived.format("Smoothness", Double.NaN).equals("Smoothness: —"), "nan dash");

        // Criterion 9a: Window acceleration over the last 1 s.
        Derived.Window w = new Derived.Window();
        ok(nan(w.accel()) && nan(w.smoothness()), "empty window");
        for (int i = 0; i <= 10; i++) w.feed(1000 + i * 100, i * 2.0, 10, true);
        ok(near(w.accel(), 20.0, 1e-9), "accel 0-20 in 1 s");
        ok(Derived.format("Acceleration", w.accel()).equals("Acceleration: 20.0 km/h/s"), "accel text");
        for (int i = 11; i <= 20; i++) w.feed(1000 + i * 100, 20, 10, true);
        ok(near(w.accel(), 0.0, 1e-9), "accel steady");
        for (int i = 21; i <= 30; i++) w.feed(1000 + i * 100, 20 - (i - 20), 10, true);
        ok(near(w.accel(), -10.0, 1e-9), "braking negative");
        ok(near(w.smoothness(), 100.0, 1e-9), "steady throttle 100");
        w.feed(5000, 10, 10, false);
        ok(nan(w.accel()) && nan(w.smoothness()), "stale clears");
        w.feed(5100, 10, 10, true);
        ok(nan(w.accel()), "one sample");
        w.feed(8000, 30, 10, true);
        ok(nan(w.accel()), "gap clears");
        w.feed(7000, 0, 10, true);
        ok(nan(w.accel()), "older ignored");

        // Smoothness: 100 − mean |Δthrottle|/s over the last 10 s, clamped at 0.
        Derived.Window sm = new Derived.Window();
        for (int i = 0; i <= 200; i++) sm.feed(i * 100, 30, (i % 2 == 0) ? 10 : 11, true);
        ok(near(sm.smoothness(), 90.0, 1e-6), "jitter 1%/sample = 10%/s → 90");
        Derived.Window rough = new Derived.Window();
        for (int i = 0; i <= 200; i++) rough.feed(i * 100, 30, (i % 2 == 0) ? 0 : 50, true);
        ok(near(rough.smoothness(), 0.0, 1e-9), "clamp 0");
        Derived.Window ten = new Derived.Window();
        for (int i = 0; i <= 100; i++) ten.feed(i * 100, 30, i < 50 ? 0 : 50, true); // one jump at 5 s
        for (int i = 101; i <= 250; i++) ten.feed(i * 100, 30, 50, true);           // jump leaves the 10 s window
        ok(near(ten.smoothness(), 100.0, 1e-9), "last 10 s only");

        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }
}
