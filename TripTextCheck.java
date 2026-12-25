package local.gearlink;

import java.util.Locale;

public class TripTextCheck {
    static int n;

    static void eq(Object want, Object got) {
        n++;
        if (!want.equals(got)) throw new AssertionError("want " + want + " got " + got);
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
