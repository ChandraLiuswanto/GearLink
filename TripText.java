package local.gearlink;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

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

    private static Calendar midnight(long utc, TimeZone zone) {
        Calendar day = Calendar.getInstance(zone);
        day.setTimeInMillis(utc);
        day.set(Calendar.HOUR_OF_DAY, 0);
        day.set(Calendar.MINUTE, 0);
        day.set(Calendar.SECOND, 0);
        day.set(Calendar.MILLISECOND, 0);
        return day;
    }

    static double[] week(List<TripStats.Summary> summaries, long nowUtc, TimeZone zone) {
        double[] totals = new double[7];
        Calendar day = midnight(nowUtc, zone);
        day.add(Calendar.DATE, -6);
        for (int i = 0; i < totals.length; i++) {
            long start = day.getTimeInMillis();
            day.add(Calendar.DATE, 1);
            long end = day.getTimeInMillis();
            for (TripStats.Summary s : summaries) {
                if (s != null && s.startUtc >= start && s.startUtc < end && s.startUtc <= nowUtc
                        && Double.isFinite(s.km) && s.km >= 0) totals[i] += s.km;
            }
        }
        return totals;
    }

    static String weekDistance(double km) { return units(km, km < .05 ? 0 : 1, " km"); }

    static String title(long utc, long nowUtc, TimeZone zone) {
        if (utc <= 0) return "Unknown date";
        Calendar day = midnight(nowUtc, zone);
        long today = day.getTimeInMillis();
        day.add(Calendar.DATE, -1);
        String pattern = utc >= today && utc <= nowUtc ? "'Today · 'HH:mm"
                : utc >= day.getTimeInMillis() && utc < today ? "'Yesterday · 'HH:mm" : "d MMM yyyy · HH:mm";
        SimpleDateFormat date = new SimpleDateFormat(pattern, Locale.getDefault());
        date.setTimeZone(zone);
        return date.format(new Date(utc));
    }

    static String duration(long ms) {
        long s = Math.max(0, ms / 1000);
        return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
    }

    static String units(double v, int decimals, String unit) {
        return Double.isFinite(v) ? String.format(Locale.US, "%,." + decimals + "f%s", v, unit) : "—";
    }

    static List<Records.Best> records(List<TripStats.Summary> summaries, String bike) {
        List<Records.Trip> trips = new ArrayList<>();
        if (bike != null) for (TripStats.Summary s : summaries) {
            if (s == null || !bike.equals(s.bike)) continue;
            Records.Trip t = new Records.Trip();
            t.utc = s.startUtc; t.km = s.km; t.kmL = s.kmL;
            t.maxSpeed = s.maxSpeed; t.maxRpm = s.maxRpm; t.best060 = s.best060;
            trips.add(t);
        }
        return Records.of(trips);
    }

    static String recordValue(Records.Best b) {
        switch (b.label) {
            case "Top speed": return units(b.value, 0, " km/h");
            case "Longest trip": return units(b.value, 1, " km");
            case "Best km/L": return units(b.value, 1, " km/L");
            case "Highest RPM": return units(b.value, 0, " rpm");
            default: return units(b.value, 1, " s");
        }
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
