package local.gearlink;

import java.util.Locale;

final class UiState {
    private UiState() {}

    enum Tab {
        RIDE("Ride"), TRIPS("Trips"), DATA("Data"), DEVICES("Devices");
        final String label;
        Tab(String label) { this.label = label; }
        static Tab restore(int ordinal) {
            Tab[] all = values();
            return ordinal < 0 || ordinal >= all.length ? RIDE : all[ordinal];
        }
    }

    static String status(boolean linked, boolean subscribed, boolean fresh) {
        if (!linked) return "Disconnected";
        if (!subscribed) return "Connecting…";
        return fresh ? "Live" : "No data · 2 s";
    }

    static String value(String key, String reading) {
        if (reading == null || reading.equals("—")) return "—";
        int sp = reading.indexOf(' ');
        String v = sp < 0 ? reading : reading.substring(0, sp);
        if ("RPM".equals(key)) {
            try { return String.format(Locale.US, "%,d", Long.parseLong(v)); } catch (NumberFormatException e) { return v; }
        }
        return v;
    }

    static double number(String reading) {
        if (reading == null || reading.equals("—")) return Double.NaN;
        int sp = reading.indexOf(' ');
        String v = sp < 0 ? reading : reading.substring(0, sp);
        if (!v.matches("[+-]?\\d+(\\.\\d+)?")) return Double.NaN;
        return Double.parseDouble(v);
    }

    static double fraction(double v, double min, double max) {
        if (Double.isNaN(v) || Double.isNaN(min) || Double.isNaN(max) || max <= min) return 0;
        return Math.max(0, Math.min(1, (v - min) / (max - min)));
    }

    static int segments(double fraction, int total) {
        if (Double.isNaN(fraction)) return 0;
        return (int) Math.max(0, Math.min(total, Math.round(fraction * total)));
    }

    static String clock(long ms) {
        long s = Math.max(0, ms) / 1000;
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.US, "%02d:%02d", s / 60, s % 60);
    }
}
