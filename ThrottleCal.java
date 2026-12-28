package local.gearlink;

import java.util.*;

final class ThrottleCal {
    static final double MIN_SPAN = 1.0, MIN_V = 0.2, MAX_V = 4.9, STEADY_V = 0.03;
    static final long STEADY_MS = 2000;

    final double closed, full, idle;
    ThrottleCal(double closed, double full, double idle) { this.closed = closed; this.full = full; this.idle = idle; }

    static String validate(double closed, double full) {
        String error = validateIdle(closed);
        if (error == null) error = validateIdle(full);
        if (error != null) return error;
        if (full - closed < MIN_SPAN) return "Twist further and try again";
        return null;
    }

    static String validateIdle(double v) {
        return v >= MIN_V && v <= MAX_V ? null : "Sensor reading out of range";
    }

    double percent(double tps, int rpm) {
        double c = rpm > 0 && !Double.isNaN(idle) ? idle : closed;
        double p = (tps - c) / (full - c) * 100.0;
        if (Double.isNaN(p)) return 0;
        return Math.max(0, Math.min(100, p));
    }

    static Map<String, ThrottleCal> parseAll(String text) {
        Map<String, ThrottleCal> m = new LinkedHashMap<>();
        if (text == null) return m;
        for (String line : text.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length != 4 || f[0].isEmpty()) continue;
            try {
                double c = Double.parseDouble(f[1]), fu = Double.parseDouble(f[2]);
                double i = f[3].equals("-") ? Double.NaN : Double.parseDouble(f[3]);
                if (validate(c, fu) != null) continue;
                if (!Double.isNaN(i) && validateIdle(i) != null) i = Double.NaN; // keep the span, drop a bad idle
                m.put(f[0], new ThrottleCal(c, fu, i));
            } catch (NumberFormatException e) { }
        }
        return m;
    }

    static String saveAll(Map<String, ThrottleCal> m) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, ThrottleCal> e : m.entrySet()) {
            ThrottleCal t = e.getValue();
            b.append(e.getKey()).append('\t').append(String.format(Locale.US, "%.3f", t.closed)).append('\t')
                .append(String.format(Locale.US, "%.3f", t.full)).append('\t')
                .append(Double.isNaN(t.idle) ? "-" : String.format(Locale.US, "%.3f", t.idle)).append('\n');
        }
        return b.toString();
    }

    static final class Steady {
        private double sum, first = Double.NaN;
        private int count;
        private long startMs;

        Steady() { }
        /** returns saved volts or NaN */
        double feed(long elapsedMs, double tps, boolean fresh) {
            if (!fresh || Double.isNaN(tps)) { reset(); return Double.NaN; }
            if (count > 0 && Math.abs(tps - first) > STEADY_V) reset();
            if (count == 0) { startMs = elapsedMs; first = tps; }
            sum += tps; count++;
            if (elapsedMs - startMs >= STEADY_MS) {
                double mean = sum / count;
                reset();
                return mean;
            }
            return Double.NaN;
        }
        void reset() { sum = 0; count = 0; first = Double.NaN; startMs = -1; }
        float progress(long elapsedMs) {
            if (count == 0) return 0f;
            return Math.max(0f, Math.min(1f, (elapsedMs - startMs) / (float) STEADY_MS));
        }
    }
}
