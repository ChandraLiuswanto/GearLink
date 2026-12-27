package local.gearlink;

import java.util.Locale;

public class UiStateCheck {
    static int n;
    static void eq(Object want, Object got) {
        n++;
        if (!want.equals(got)) throw new AssertionError("want " + want + " got " + got);
    }
    static void near(double want, double got) {
        n++;
        if (Double.isNaN(want) ? !Double.isNaN(got) : Math.abs(want - got) > 1e-9) throw new AssertionError("want " + want + " got " + got);
    }
    static long at(java.util.TimeZone z, int y, int mo, int d, int h, int mi) {
        java.util.Calendar c = java.util.Calendar.getInstance(z, Locale.US);
        c.clear();
        c.set(y, mo, d, h, mi, 0);
        return c.getTimeInMillis();
    }
    public static void main(String[] a) {
        long start = System.nanoTime();
        UiState.Tab[] t = UiState.Tab.values();
        String[] names = {"Ride", "Trips", "Bike"};
        eq(3, t.length);
        for (int i = 0; i < 3; i++) eq(names[i], t[i].label);
        eq("[RIDE, TRIPS, BIKE]", java.util.Arrays.toString(t));
        // v0.6 saved ordinals: 0 Ride, 1 Trips, 2 Data, 3 Devices; Data and Devices now live under Bike.
        eq(UiState.Tab.RIDE, UiState.Tab.restore(0));
        eq(UiState.Tab.TRIPS, UiState.Tab.restore(1));
        eq(UiState.Tab.BIKE, UiState.Tab.restore(2));
        eq(UiState.Tab.BIKE, UiState.Tab.restore(3));
        eq(UiState.Tab.RIDE, UiState.Tab.restore(-1));
        eq(UiState.Tab.RIDE, UiState.Tab.restore(9));
        eq("Disconnected", UiState.status(false, false, false));
        eq("Connecting…", UiState.status(true, false, true));
        eq("Live", UiState.status(true, true, true));
        eq("No data · 2 s", UiState.status(true, true, false));
        for (int i = 0; i < 8; i++)
            eq("Reconnecting…", UiState.status((i & 1) != 0, (i & 2) != 0, (i & 4) != 0, true));
        eq("Live", UiState.status(true, true, true, false));
        eq("Disconnected", UiState.status(false, false, false, false));
        eq("Logging in…", UiState.status(true, true, false, false, true));
        eq("Logging in…", UiState.status(true, true, true, false, true));
        eq("Reconnecting…", UiState.status(true, true, false, true, true));
        eq("Reconnecting…", UiState.status(false, false, false, true, true));
        eq("Connecting…", UiState.status(true, false, false, false, true));
        eq("Disconnected", UiState.status(false, false, false, false, true));
        eq("Live", UiState.status(true, true, true, false, false));
        eq("No data · 2 s", UiState.status(true, true, false, false, false));
        eq("Connecting…", UiState.status(true, false, true, false));
        java.util.TimeZone jk = java.util.TimeZone.getTimeZone("Asia/Jakarta");
        long now = at(jk, 2026, 11, 25, 8, 5);
        eq("Last connected today 08:05", UiState.lastConnected(now, now, jk, Locale.US, true));
        eq("Last connected today 8:05 AM", UiState.lastConnected(now, now, jk, Locale.US, false));
        eq("Last connected today 09:05", UiState.lastConnected(now + 3_600_000, now, jk, Locale.US, true));
        eq("Last connected yesterday 23:59", UiState.lastConnected(at(jk, 2026, 11, 24, 23, 59), now, jk, Locale.US, true));
        eq("Last connected 22 Dec 08:05", UiState.lastConnected(at(jk, 2026, 11, 22, 8, 5), now, jk, Locale.US, true));
        long ny = at(jk, 2027, 0, 1, 0, 30);
        eq("Last connected yesterday 23:50", UiState.lastConnected(at(jk, 2026, 11, 31, 23, 50), ny, jk, Locale.US, true));
        eq("Last connected today 00:10", UiState.lastConnected(at(jk, 2027, 0, 1, 0, 10), ny, jk, Locale.US, true));
        eq("Last connected 30 Dec 23:50", UiState.lastConnected(at(jk, 2026, 11, 30, 23, 50), ny, jk, Locale.US, true));
        eq(true, UiState.lastConnected(0, now, jk, Locale.US, true) == null);
        eq(true, UiState.lastConnected(-1, now, jk, Locale.US, true) == null);
        eq("4,107", UiState.value("RPM", "4107"));
        eq("21", UiState.value("Speed", "21 km/h"));
        eq("14.06", UiState.value("Battery", "14.06 V"));
        eq("0000", UiState.value("FI code", "0000"));
        eq("—", UiState.value("x", "—"));
        eq("—", UiState.value("x", null));
        near(21.5, UiState.number("21.5 %"));
        near(-3.2, UiState.number("-3.2 %"));
        near(Double.NaN, UiState.number("—"));
        near(Double.NaN, UiState.number("abc"));
        near(Double.NaN, UiState.number(null));
        near(0, UiState.fraction(0, 0, 10));
        near(1, UiState.fraction(10, 0, 10));
        near(0, UiState.fraction(-5, 0, 10));
        near(1, UiState.fraction(50, 0, 10));
        near(0, UiState.fraction(Double.NaN, 0, 10));
        near(0, UiState.fraction(5, 10, 10));
        eq(0, UiState.segments(0, 32));
        eq(32, UiState.segments(1, 32));
        eq(16, UiState.segments(0.5, 32));
        eq(32, UiState.segments(1.7, 32));
        eq(0, UiState.segments(Double.NaN, 32));
        eq("00:00", UiState.clock(0));
        eq("00:59", UiState.clock(59_999));
        eq("59:59", UiState.clock(3_599_000));
        eq("1:00:00", UiState.clock(3_600_000));
        eq("10:00:00", UiState.clock(36_000_000));
        eq("00:00", UiState.clock(-5));

        long[] el = {0};
        Meter m = new Meter(() -> 1000L, () -> el[0]);
        m.record(0x23e, new byte[]{0, 50});
        byte[] f = new byte[33];
        f[8] = 44;
        m.record(0x0001, f);
        for (String k : new String[]{"Fuel flow", "Throttle"}) {
            eq(false, Dashboard.reading(true, m.fresh(k, 1999)).equals("—"));
            eq("—", Dashboard.reading(true, m.fresh(k, 2000)));
        }
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }
}
