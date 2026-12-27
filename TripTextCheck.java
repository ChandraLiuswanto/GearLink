package local.gearlink;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

public class TripTextCheck {
    static int n;

    static void eq(Object want, Object got) {
        n++;
        if (!want.equals(got)) throw new AssertionError("want " + want + " got " + got);
    }

    private static TripStats.Summary trip(long start, double km, String bike) {
        TripStats.Summary s = new TripStats.Summary();
        s.startUtc = start;
        s.km = km;
        s.bike = bike;
        return s;
    }

    public static void main(String[] a) {
        long start = System.nanoTime();
        eq("Recording", TripText.state(true, false, null));
        eq("Interrupted", TripText.state(false, false, "interrupted"));
        eq("Complete", TripText.state(false, true, "stopped"));
        eq("Incomplete", TripText.state(false, false, "Unreadable"));
        eq("Incomplete", TripText.state(false, false, null));

        eq("28:44 · 120,680 rows · GPS · Complete", TripText.detail(1724000, 120680, true, false, true, "stopped"));
        eq("05:01 · 3,010 rows · Bike only · Interrupted", TripText.detail(301000, 3010, false, false, false, "interrupted"));
        eq("Recording now", TripText.detail(0, 0, true, true, false, null));
        eq("10:00:00 · 99,999 rows · Bike only · Complete", TripText.detail(36000000, 99999, false, false, true, "stopped"));
        eq("59:59 · 0 rows · GPS · Incomplete", TripText.detail(3599999, 0, true, false, false, "disconnected"));

        eq("—", TripText.distance(Double.NaN));
        eq("9.8 km", TripText.distance(9.84));
        eq("0.0 km", TripText.distance(0));
        eq("—", TripText.average(Double.NaN));
        eq("20.5", TripText.average(20.46));

        TimeZone zone = TimeZone.getTimeZone("America/New_York");
        Calendar day = Calendar.getInstance(zone);
        day.clear();
        day.set(2026, Calendar.MARCH, 9); // First midnight after the DST transition.
        long midnight = day.getTimeInMillis(), now = midnight + 3_600_000;
        day.add(Calendar.DATE, -6);
        long first = day.getTimeInMillis();
        eq("[0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0]", Arrays.toString(TripText.week(Collections.emptyList(), now, zone)));
        eq("0 km", TripText.weekDistance(0));
        eq("60.5 km", TripText.weekDistance(60.54));
        eq("[8.0, 0.0, 0.0, 0.0, 0.0, 17.0, 12.0]", Arrays.toString(TripText.week(Arrays.asList(
                trip(first - 1, 100, "A"), trip(first, 8, "B"), trip(midnight - 1, 9, null),
                trip(midnight - 2, 8, "A"), trip(midnight, 12, "A"), trip(now + 1, 100, "A"),
                trip(now, Double.NaN, "A"), null), now, zone)));
        eq("Today · 00:00", TripText.title(midnight, now, zone));
        eq("Yesterday · 23:59", TripText.title(midnight - 1, now, zone));
        eq("3 Mar 2026 · 00:00", TripText.title(first, now, zone));
        eq("Unknown date", TripText.title(0, now, zone));
        eq("00:33:30", TripText.duration(2_010_999));
        eq("100:00:00", TripText.duration(360_000_000));
        eq("37.8 km/L", TripText.units(37.8, 1, " km/L"));
        eq("—", TripText.units(Double.NaN, 1, " km/L"));
        TripStats.Summary aTrip = trip(11, 6, "A");
        aTrip.kmL = 44; aTrip.maxSpeed = 70; aTrip.maxRpm = 7555; aTrip.best060 = 11.5;
        List<TripStats.Summary> summaries = Arrays.asList(trip(22, 150, "B"), trip(33, 260, null), aTrip, null);
        eq(0, TripText.records(summaries, null).size());
        List<Records.Best> best = TripText.records(summaries, "A");
        eq(5, best.size());
        for (Records.Best b : best) eq(11L, b.tripUtc);
        eq("7,555 rpm", TripText.recordValue(best.get(3)));
        eq("11.5 s", TripText.recordValue(best.get(4)));

        // Expected strings copied from v0.4 TripScreen.eventText.
        eq("00:00 · Trip started", TripText.event(new String[] {"0", "start"}));
        eq("01:05 · Trip ended", TripText.event(new String[] {"65000", "end", "", ""}));
        eq("00:12 · Signal gap · no ECU records for 2 s or more", TripText.event(new String[] {"12000", "signal_gap"}));
        eq("00:20 · Phone GPS available", TripText.event(new String[] {"20999", "gps_available"}));
        eq("00:21 · Phone GPS unavailable", TripText.event(new String[] {"21000", "gps_unavailable"}));
        eq("03:00 · RPM reached zero · 0 km/h · 12.40 V", TripText.event(new String[] {"180000", "rpm_zero", "0", "12.4"}));
        eq("03:10 · RPM rose above zero · 3 km/h", TripText.event(new String[] {"190000", "rpm_positive", "3"}));
        eq("03:10 · RPM rose above zero · 14.06 V", TripText.event(new String[] {"190000", "rpm_positive", "", "14.06"}));
        eq("03:10 · RPM reached zero · 5 km/h", TripText.event(new String[] {"190000", "rpm_zero", "5", "bad"}));
        eq("1:00:00 · future_kind", TripText.event(new String[] {"3600000", "future_kind"}));
        eq("00:00 · Trip started", TripText.event(new String[] {" x ", "start"}));
        eq("00:10 · Bluetooth lost", TripText.event(new String[] {"10000", "bt_lost"}, -1));
        eq("01:15 · Bluetooth restored after 01:05", TripText.event(new String[] {"75000", "bt_restored"}, 10_000));
        eq("01:15 · Bluetooth restored", TripText.event(new String[] {"75000", "bt_restored"}, -1));
        eq("01:15 · Bluetooth restored", TripText.event(new String[] {"75000", "bt_restored"}, 80_000));
        eq("01:15 · Bluetooth restored after 00:00", TripText.event(new String[] {"75000", "bt_restored"}, 75_000));
        eq("01:15 · Bluetooth restored", TripText.event(new String[] {"75000", "bt_restored"}));
        eq("00:12 · Trip started", TripText.event(new String[] {"12000", "start"}, 5));
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }
}
