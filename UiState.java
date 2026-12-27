package local.gearlink;

import java.util.Locale;

final class UiState {
    private UiState() {}

    enum Tab {
        RIDE("Ride"), TRIPS("Trips"), BIKE("Bike");
        final String label;
        Tab(String label) { this.label = label; }
        /** Saved ordinal to tab; v0.6 ordinals 2 (Data) and 3 (Devices) open Bike, anything else unknown opens Ride. */
        static Tab restore(int ordinal) {
            switch (ordinal) {
                case 1: return TRIPS;
                case 2: case 3: return BIKE;
                default: return RIDE;
            }
        }
    }

    static String status(boolean linked, boolean subscribed, boolean fresh) {
        return status(linked, subscribed, fresh, false);
    }

    static String status(boolean linked, boolean subscribed, boolean fresh, boolean reconnecting) {
        return status(linked, subscribed, fresh, reconnecting, false);
    }

    static String status(boolean linked, boolean subscribed, boolean fresh, boolean reconnecting, boolean loggingIn) {
        if (reconnecting) return "Reconnecting…";
        if (!linked) return "Disconnected";
        if (!subscribed) return "Connecting…";
        if (loggingIn) return "Logging in…";
        return fresh ? "Live" : "No data · 2 s";
    }

    static String lastConnected(long thenMs, long nowMs, java.util.TimeZone zone, Locale locale, boolean h24) {
        if (thenMs <= 0) return null;
        java.util.Calendar then = java.util.Calendar.getInstance(zone, locale);
        then.setTimeInMillis(thenMs);
        java.util.Calendar now = java.util.Calendar.getInstance(zone, locale);
        now.setTimeInMillis(nowMs);
        java.text.SimpleDateFormat tf = new java.text.SimpleDateFormat(h24 ? "HH:mm" : "h:mm a", locale);
        tf.setTimeZone(zone);
        String time = tf.format(new java.util.Date(thenMs));
        if (sameDay(then, now)) return "Last connected today " + time;
        now.add(java.util.Calendar.DAY_OF_YEAR, -1);
        if (sameDay(then, now)) return "Last connected yesterday " + time;
        java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("d MMM", locale);
        df.setTimeZone(zone);
        return "Last connected " + df.format(new java.util.Date(thenMs)) + " " + time;
    }

    private static boolean sameDay(java.util.Calendar a, java.util.Calendar b) {
        return a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR)
                && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR);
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
