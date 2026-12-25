package local.gearlink;

import java.util.Locale;

/** Trip list and review wording. Pure: no android imports. */
final class TripText {
    private TripText() {}

    static String state(boolean active, boolean complete, String reason) {
        if (active) return "Recording";
        if ("interrupted".equals(reason)) return "Interrupted";
        return complete ? "Complete" : "Incomplete";
    }

    static String detail(long durationMs, long rows, boolean gps, boolean active, boolean complete, String reason) {
        if (active) return "Recording now";
        return String.format(Locale.US, "%s · %,d rows · %s · %s", UiState.clock(durationMs), rows,
                gps ? "GPS" : "Bike only", state(false, complete, reason));
    }

    static String distance(double km) {
        return Double.isNaN(km) ? "—" : String.format(Locale.US, "%.1f km", km);
    }

    static String average(double kmh) {
        return Double.isNaN(kmh) ? "—" : String.format(Locale.US, "%.1f", kmh);
    }

    static String event(String[] e) {
        return event(e, -1);
    }

    static String event(String[] e, long lostMs) {
        long ms;
        try { ms = Long.parseLong(e[0].trim()); } catch (NumberFormatException x) { ms = 0; }
        String name;
        switch (e[1]) {
            case "start": name = "Trip started"; break;
            case "end": name = "Trip ended"; break;
            case "signal_gap": name = "Signal gap · no ECU records for 2 s or more"; break;
            case "gps_available": name = "Phone GPS available"; break;
            case "gps_unavailable": name = "Phone GPS unavailable"; break;
            case "rpm_zero": name = "RPM reached zero"; break;
            case "rpm_positive": name = "RPM rose above zero"; break;
            case "bt_lost": name = "Bluetooth lost"; break;
            case "bt_restored":
                name = lostMs >= 0 && lostMs <= ms ? "Bluetooth restored after " + UiState.clock(ms - lostMs) : "Bluetooth restored";
                break;
            default: name = e[1];
        }
        StringBuilder s = new StringBuilder(UiState.clock(ms)).append(" · ").append(name);
        if (e.length > 2 && !e[2].isEmpty()) s.append(" · ").append(e[2]).append(" km/h");
        if (e.length > 3 && !e[3].isEmpty()) {
            try { s.append(String.format(Locale.US, " · %.2f V", Double.parseDouble(e[3]))); } catch (NumberFormatException ignored) { }
        }
        return s.toString();
    }
}
