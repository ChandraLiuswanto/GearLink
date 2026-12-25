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
    public static void main(String[] a) {
        long start = System.nanoTime();
        UiState.Tab[] t = UiState.Tab.values();
        String[] names = {"Ride", "Trips", "Data", "Devices"};
        eq(4, t.length);
        for (int i = 0; i < 4; i++) eq(names[i], t[i].label);
        eq(UiState.Tab.RIDE, UiState.Tab.restore(-1));
        eq(UiState.Tab.RIDE, UiState.Tab.restore(4));
        eq(UiState.Tab.DATA, UiState.Tab.restore(2));
        eq("Disconnected", UiState.status(false, false, false));
        eq("Connecting…", UiState.status(true, false, true));
        eq("Live", UiState.status(true, true, true));
        eq("No data · 2 s", UiState.status(true, true, false));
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
