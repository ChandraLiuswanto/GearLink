package local.gearlink;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.Locale;

/** Instant readings derived from one live snapshot; NaN or null means show "—". */
final class Derived {
    static final String MISSING = "—";
    static final long GAP_MS = 2000, WINDOW_MS = 10_000, ACCEL_MS = 1000;
    static final double MIN_SPEED = 5, MIN_FUEL = 0.05, CO2_G_PER_L100 = 23.1, CHARGING_V = 13.5;

    private Derived() {}

    /** Inputs from one snapshot; fresh is false when any input is stale. */
    static final class Snap {
        double speed, fuelLh, rpm, throttle, battery, tempC, intakeKpa, ambientKpa;
        boolean fresh;
    }

    private static boolean economyOk(Snap s) {
        return s.fresh && s.speed >= MIN_SPEED && s.fuelLh >= MIN_FUEL;
    }

    /** km/L. */
    static double economy(Snap s) { return economyOk(s) ? s.speed / s.fuelLh : Double.NaN; }

    /** L/100 km. */
    static double consumption(Snap s) { return economyOk(s) ? s.fuelLh / s.speed * 100 : Double.NaN; }

    /** g/km: 2.31 kg CO₂ per litre of petrol. */
    static double co2(Snap s) { return consumption(s) * CO2_G_PER_L100; }

    /** km/h per 1,000 rpm. */
    static double ratio(Snap s) {
        return s.fresh && s.speed >= MIN_SPEED && s.rpm > 0 ? s.speed / s.rpm * 1000 : Double.NaN;
    }

    static String charging(Snap s) {
        if (!s.fresh || !(s.rpm > 0) || !(s.battery > 0)) return null;
        return s.battery >= CHARGING_V ? "Charging" : "Not charging";
    }

    static String warmUp(double tempC) {
        if (Double.isNaN(tempC)) return null;
        return tempC < 40 ? "Cold" : tempC < 60 ? "Warming" : "Warm";
    }

    /** Intake pressure as % of ambient. */
    static double breathing(Snap s) {
        if (!s.fresh || !(s.rpm > 0) || !(s.ambientKpa > 0)) return Double.NaN;
        return s.intakeKpa / s.ambientKpa * 100;
    }

    /** "Economy: 40.0 km/L"; non-finite values show "—". */
    static String format(String key, double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return key + ": " + MISSING;
        String num, unit;
        switch (key) {
            case "Economy": case "Economy km/L": case "Trip economy": num = f(1, v); unit = " km/L"; break;
            case "Consumption": num = f(1, v); unit = " L/100 km"; break;
            case "Fuel used": num = f(2, v); unit = " L"; break;
            case "CO₂": num = f(0, v); unit = " g/km"; break;
            case "Ratio": num = f(1, v); unit = " km/h per 1,000 rpm"; break;
            case "Idle time": num = f(0, v); unit = " %"; break;
            case "Acceleration": num = f(1, v); unit = " km/h/s"; break;
            case "Altitude change": num = String.format(Locale.US, "%+.0f", v); unit = " m"; break;
            case "Smoothness": num = f(0, v); unit = "/100"; break;
            case "Breathing": num = f(1, v); unit = " %"; break;
            default: num = f(1, v); unit = ""; break;
        }
        return key + ": " + num + unit;
    }

    /** Text readings (Charging, Warm-up); null shows "—". */
    static String text(String key, String v) { return key + ": " + (v == null ? MISSING : v); }

    private static String f(int decimals, double v) { return String.format(Locale.US, "%." + decimals + "f", v); }

    /** The last 10 s of fresh samples for Acceleration and Smoothness, independent of trips. */
    static final class Window {
        private final ArrayDeque<double[]> samples = new ArrayDeque<>(); // {ms, speed, throttle}

        void feed(long ms, double speed, double throttle, boolean fresh) {
            if (!fresh) { samples.clear(); return; }
            double[] last = samples.peekLast();
            if (last != null) {
                if (ms <= (long) last[0]) return;
                if (ms - (long) last[0] > GAP_MS) samples.clear();
            }
            samples.addLast(new double[] {ms, speed, throttle});
            while (ms - (long) samples.peekFirst()[0] > WINDOW_MS) samples.removeFirst();
        }

        /** km/h/s over the last 1 s; negative when braking. */
        double accel() {
            double[] last = samples.peekLast();
            if (last == null) return Double.NaN;
            for (double[] s : samples) {
                if (last[0] - s[0] > ACCEL_MS) continue;
                if (s == last || Double.isNaN(s[1]) || Double.isNaN(last[1])) return Double.NaN;
                return (last[1] - s[1]) / ((last[0] - s[0]) / 1000.0);
            }
            return Double.NaN;
        }

        /** 100 − mean absolute Throttle change per second, clamped to 0..100. */
        double smoothness() {
            if (samples.size() < 2) return Double.NaN;
            double change = 0, span = 0;
            Iterator<double[]> it = samples.iterator();
            double[] prev = it.next();
            while (it.hasNext()) {
                double[] cur = it.next();
                if (!Double.isNaN(prev[2]) && !Double.isNaN(cur[2])) {
                    change += Math.abs(cur[2] - prev[2]);
                    span += cur[0] - prev[0];
                }
                prev = cur;
            }
            if (span <= 0) return Double.NaN;
            return Math.max(0, Math.min(100, 100 - change / (span / 1000.0)));
        }
    }
}
