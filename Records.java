package local.gearlink;

import java.util.*;

final class Records {
    static final class Best { String label; double value; long tripUtc; }
    static final class Trip { long utc; double km, kmL, maxSpeed, maxRpm, best060; }
    static void pick(List<Best> out, String label, Trip t, double v, boolean low) {
        if (Double.isNaN(v) || v <= 0) return;
        for (Best b : out) if (b.label.equals(label)) {
            if (low ? v < b.value : v > b.value) { b.value = v; b.tripUtc = t.utc; }
            return;
        }
        Best b = new Best(); b.label = label; b.value = v; b.tripUtc = t.utc; out.add(b);
    }
    static List<Best> of(List<Trip> trips) {
        List<Best> raw = new ArrayList<>();
        for (Trip t : trips) {
            pick(raw, "Top speed", t, t.maxSpeed, false);
            pick(raw, "Longest trip", t, t.km, false);
            if (t.km >= 5) pick(raw, "Best km/L", t, t.kmL, false);
            pick(raw, "Highest RPM", t, t.maxRpm, false);
            pick(raw, "Best 0–60", t, t.best060, true);
        }
        List<Best> out = new ArrayList<>();
        for (String l : new String[] {"Top speed", "Longest trip", "Best km/L", "Highest RPM", "Best 0–60"})
            for (Best b : raw) if (b.label.equals(l)) out.add(b);
        return out;
    }
}
