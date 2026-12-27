package local.gearlink;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

public class RideModelCheck {
    static int n;
    static void eq(Object want, Object got) {
        n++;
        if (!java.util.Objects.equals(want, got)) throw new AssertionError("want " + want + " got " + got);
    }
    static void near(double want, double got) {
        n++;
        if (Math.abs(want - got) > 1e-9) throw new AssertionError("want " + want + " got " + got);
    }

    public static void main(String[] a) {
        long start = System.nanoTime();
        segments();
        states();
        trip();
        derived();
        ring();
        offline();
        misc();
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }

    /** Criterion 12h: segments at or above the redline are coral, lit segments lime, the rest grey. */
    static void segments() {
        int segs = RideModel.SEGMENTS; // 81: one per 100 rpm, 0..8000
        eq(81, segs);
        eq(0, RideModel.segmentRpm(0, segs));
        eq(8000, RideModel.segmentRpm(80, segs));
        eq(6000, RideModel.segmentRpm(60, segs));
        // Redline 6000.
        eq(Palette.ACCENT, RideModel.segmentColor(0, segs, 4240, 6000));
        eq(Palette.ACCENT, RideModel.segmentColor(42, segs, 4240, 6000));
        eq(Palette.SURFACE_2, RideModel.segmentColor(43, segs, 4240, 6000));
        eq(Palette.SURFACE_2, RideModel.segmentColor(59, segs, 4240, 6000));
        eq(RideModel.RED_DIM, RideModel.segmentColor(60, segs, 4240, 6000));
        eq(RideModel.RED_DIM, RideModel.segmentColor(80, segs, 4240, 6000));
        eq(Palette.CORAL, RideModel.segmentColor(60, segs, 6500, 6000));
        eq(Palette.CORAL, RideModel.segmentColor(65, segs, 6500, 6000));
        eq(RideModel.RED_DIM, RideModel.segmentColor(66, segs, 6500, 6000));
        eq(Palette.ACCENT, RideModel.segmentColor(59, segs, 6500, 6000));
        // Redline 7250.
        eq(Palette.SURFACE_2, RideModel.segmentColor(60, segs, 4240, 7250));
        eq(Palette.SURFACE_2, RideModel.segmentColor(72, segs, 4240, 7250));
        eq(RideModel.RED_DIM, RideModel.segmentColor(73, segs, 4240, 7250));
        eq(Palette.ACCENT, RideModel.segmentColor(72, segs, 7300, 7250));
        eq(Palette.CORAL, RideModel.segmentColor(73, segs, 7300, 7250));
        eq(RideModel.RED_DIM, RideModel.segmentColor(74, segs, 7300, 7250));
        // No reading (-1) or engine off lights nothing.
        eq(Palette.SURFACE_2, RideModel.segmentColor(0, segs, -1, 6000));
        eq(Palette.SURFACE_2, RideModel.segmentColor(0, segs, 0, 6000));
        eq(RideModel.RED_DIM, RideModel.segmentColor(80, segs, -1, 6000));
        // Bad input never throws.
        eq(Palette.SURFACE_2, RideModel.segmentColor(-3, segs, 4000, 6000));
        eq(Palette.SURFACE_2, RideModel.segmentColor(5, 1, 4000, 6000));
        // Dial labels 0..8: coral from the redline up.
        eq(false, RideModel.redTick(5, 6000));
        eq(true, RideModel.redTick(6, 6000));
        eq(true, RideModel.redTick(8, 6000));
        eq(false, RideModel.redTick(7, 7250));
        eq(true, RideModel.redTick(8, 7250));
        eq(0xff, RideModel.RED_DIM >>> 24); // opaque, darker coral
        eq(false, RideModel.RED_DIM == Palette.CORAL);
    }

    static void states() {
        // linked, subscribed, reconnecting, busy, auto
        eq("Offline", RideModel.state(false, false, false, false, false));
        eq("Reconnecting", RideModel.state(false, false, true, false, false));
        eq("Reconnecting", RideModel.state(false, false, true, true, false));
        eq("Connecting", RideModel.state(true, false, false, false, false));
        eq("Live", RideModel.state(true, true, false, false, false));
        eq("Recording", RideModel.state(true, true, false, true, false));
        eq("Recording · Auto", RideModel.state(true, true, false, true, true));
        eq(Palette.ACCENT, RideModel.stateColor("Live"));
        eq(Palette.ACCENT, RideModel.stateColor("Recording"));
        eq(Palette.ACCENT, RideModel.stateColor("Recording · Auto"));
        eq(Palette.GOLD, RideModel.stateColor("Reconnecting"));
        eq(Palette.GOLD, RideModel.stateColor("Connecting"));
        eq(Palette.MUTED, RideModel.stateColor("Offline"));
        eq(true, RideModel.live("Live"));
        eq(true, RideModel.live("Recording · Auto"));
        eq(false, RideModel.live("Connecting"));
        eq(false, RideModel.live("Offline"));
    }

    static void trip() {
        eq("00:00:00", RideModel.clock(0));
        eq("00:12:42", RideModel.clock(762_400));
        eq("01:02:03", RideModel.clock(3_723_000));
        eq("00:00:00", RideModel.clock(-5));
        eq("Start trip", RideModel.tripLabel(false, false, 0));
        eq("Preparing…", RideModel.tripLabel(true, true, 0));
        eq("Stop trip 00:12:42", RideModel.tripLabel(true, false, 762_400));
        eq("GPS on", RideModel.gpsLabel(true));
        eq("GPS off", RideModel.gpsLabel(false));
        eq("Speed 46 km/h, RPM 4,240", RideModel.dialDescription("46", "4,240"));
        eq("Speed no data, RPM no data", RideModel.dialDescription("—", "—"));
        eq("Throttle, 27 %", RideModel.tileDescription("Throttle", "27", "%"));
        eq("Fuel status, Closed loop", RideModel.tileDescription("Fuel status", "Closed loop", ""));
        eq("Battery, no data", RideModel.tileDescription("Battery", "—", "V"));
        eq("Warm-up, Warm, from Temp channel", RideModel.tileDescription("Warm-up", "Warm-up", "Warm", ""));
        eq("Warm-up, no data, from Temp channel", RideModel.tileDescription("Warm-up", "Warm-up", "—", ""));
        eq("Economy · est., 40.0 km/L", RideModel.tileDescription("Economy", DashConfig.tile("Economy").label, "40.0", "km/L"));
        eq("6,000 rpm", RideModel.redlineText(6000));
        eq("7,250 rpm", RideModel.redlineText(7250));
        eq("8 readings · 6,000 rpm", RideModel.dashSummary(8, 6000));
        eq("1 reading · 7,250 rpm", RideModel.dashSummary(1, 7250));
        eq("No readings · 6,000 rpm", RideModel.dashSummary(0, 6000));
    }

    static void derived() {
        Map<String, String> live = new HashMap<>();
        live.put("Speed", "40 km/h");
        live.put("Fuel flow", "1.00 L/h");
        live.put("RPM", "4000");
        live.put("Battery", "14.20 V");
        live.put("Temp channel", "76 °C");
        live.put("Intake pressure", "50.0 kPa");
        live.put("Ambient pressure", "100.0 kPa");
        java.util.function.Function<String, String> r = k -> live.getOrDefault(k, "—");
        Derived.Window w = new Derived.Window();
        eq(null, RideModel.derived("Throttle", r, w, null)); // a decoder reading, not derived
        eq("40.0 km/L", RideModel.derived("Economy", r, w, null));
        eq("2.5 L/100 km", RideModel.derived("Consumption", r, w, null));
        eq("58 g/km", RideModel.derived("CO₂", r, w, null));
        eq("10.0 km/h per 1,000 rpm", RideModel.derived("Ratio", r, w, null));
        eq("Charging", RideModel.derived("Charging", r, w, null));
        eq("Warm", RideModel.derived("Warm-up", r, w, null));
        eq("50.0 %", RideModel.derived("Breathing", r, w, null));
        eq("—", RideModel.derived("Acceleration", r, w, null));
        eq("—", RideModel.derived("Trip economy", r, w, null));
        eq("—", RideModel.derived("Fuel used", r, w, null));
        eq("—", RideModel.derived("Idle time", r, w, null));
        eq("—", RideModel.derived("Altitude change", r, w, null));
        w.feed(0, 30, 10, true);
        w.feed(1000, 40, 10, true);
        eq("10.0 km/h/s", RideModel.derived("Acceleration", r, w, null));
        eq("100 /100", RideModel.derived("Smoothness", r, w, null));
        eq("100", RideModel.value(RideModel.derived("Smoothness", r, w, null), "/100"));
        eq("Smoothness, 100 /100", RideModel.tileDescription("Smoothness", "Smoothness", "100", "/100"));
        TripStats t = new TripStats();
        for (long ms = 0; ms <= 3_600_000; ms += 1000) t.sample(ms, 0, 0.5, 1500, 0, 14, 70, 30, 100, 0, 2, 0.5, 2);
        eq("100 %", RideModel.derived("Idle time", r, w, t));
        eq("0.50 L", RideModel.derived("Fuel used", r, w, t));
        eq("+0 m", RideModel.derived("Altitude change", r, w, t));
        eq("—", RideModel.derived("Trip economy", r, w, t));
        // Any stale input makes the reading stale.
        live.remove("Fuel flow");
        eq("—", RideModel.derived("Economy", r, w, null));
        eq("—", RideModel.derived("Consumption", r, w, null));
        eq("10.0 km/h per 1,000 rpm", RideModel.derived("Ratio", r, w, null));
        live.remove("Speed");
        eq("—", RideModel.derived("Ratio", r, w, null));
        eq("—", RideModel.derived("Acceleration", r, w, null)); // window kept, but Speed is stale
        eq("—", RideModel.derived("Idle time", r, w, t));
        live.remove("Temp channel");
        eq("—", RideModel.derived("Warm-up", r, w, null));
        live.remove("RPM");
        eq("—", RideModel.derived("Charging", r, w, null));
        eq("—", RideModel.derived("Breathing", r, w, null));

        // Display: the number part, or the whole text when there is no unit.
        eq("40.0", RideModel.value("40.0 km/L", "km/L"));
        eq("Not charging", RideModel.value("Not charging", ""));
        eq("Closed loop", RideModel.value("Closed loop", ""));
        eq("—", RideModel.value("—", "V"));
        eq("—", RideModel.value(null, "V"));
        near(40.0, RideModel.number("40.0 km/L"));
        eq(true, Double.isNaN(RideModel.number("Charging")));
    }

    static void ring() {
        RideModel.Ring ring = new RideModel.Ring(60);
        eq(0, ring.size());
        eq(true, ring.sample(0, 1));
        eq(false, ring.sample(400, 2)); // 1 Hz
        eq(true, ring.sample(1000, 3));
        eq(2, ring.size());
        near(1, ring.get(0));
        near(3, ring.get(1));
        for (int i = 2; i < 70; i++) ring.sample(i * 1000L, i * 10);
        eq(60, ring.size());
        near(100, ring.get(0));
        near(690, ring.get(59));
        ring.sample(70_000, Double.NaN);
        eq(true, Double.isNaN(ring.get(59)));
        double[] mm = ring.range();
        near(110, mm[0]);
        near(690, mm[1]);
        RideModel.Ring empty = new RideModel.Ring(60);
        eq(true, Double.isNaN(empty.range()[0]));
        // A clock jump backwards restarts the 1 Hz timer.
        RideModel.Ring back = new RideModel.Ring(3);
        back.sample(5000, 1);
        eq(true, back.sample(10, 2));
    }

    static void offline() {
        eq("Ready to connect", RideModel.offlineTitle(Dashboard.Access.READY, true, "Offline"));
        eq("Add your bike", RideModel.offlineTitle(Dashboard.Access.READY, false, "Offline"));
        eq("Allow nearby devices", RideModel.offlineTitle(Dashboard.Access.PERMISSION, true, "Offline"));
        eq("Bluetooth is off", RideModel.offlineTitle(Dashboard.Access.BLUETOOTH, true, "Offline"));
        eq("Bike not paired", RideModel.offlineTitle(Dashboard.Access.PAIRING, true, "Offline"));
        eq("Reconnecting…", RideModel.offlineTitle(Dashboard.Access.READY, true, "Reconnecting"));
        eq("Connecting…", RideModel.offlineTitle(Dashboard.Access.READY, true, "Connecting"));
        eq("Allow nearby devices", RideModel.offlineTitle(Dashboard.Access.PERMISSION, true, "Reconnecting"));
        eq("Pair your bike in Android to get started.", RideModel.offlineBody(Dashboard.Access.READY, null, "Offline"));
        eq("GearLink needs permission to connect to YCCU_44:55.", RideModel.offlineBody(Dashboard.Access.PERMISSION, "YCCU_44:55", "Offline"));
        eq("GearLink needs permission to connect to your bike.", RideModel.offlineBody(Dashboard.Access.PERMISSION, null, "Offline"));
        eq("Turn on Bluetooth to reach your bike.", RideModel.offlineBody(Dashboard.Access.BLUETOOTH, "YCCU_44:55", "Offline"));
        eq("Pair YCCU_44:55 in Android Bluetooth settings first.", RideModel.offlineBody(Dashboard.Access.PAIRING, "YCCU_44:55", "Offline"));
        eq("YCCU_44:55", RideModel.offlineBody(Dashboard.Access.READY, "YCCU_44:55", "Offline"));
        eq("Waiting for YCCU_44:55 to answer.", RideModel.offlineBody(Dashboard.Access.READY, "YCCU_44:55", "Reconnecting"));
        // The one next action: no button while a link is in progress and access is fine.
        eq(true, RideModel.offerAction(Dashboard.Access.READY, "Offline"));
        eq(false, RideModel.offerAction(Dashboard.Access.READY, "Reconnecting"));
        eq(false, RideModel.offerAction(Dashboard.Access.READY, "Connecting"));
        eq(true, RideModel.offerAction(Dashboard.Access.BLUETOOTH, "Reconnecting"));
    }

    static void misc() {
        eq(Palette.GOLD, RideModel.alertColor(Alerts.Kind.HIGH_VOLTAGE));
        eq(Palette.GOLD, RideModel.alertColor(Alerts.Kind.NOT_CHARGING));
        eq(Palette.CORAL, RideModel.alertColor(Alerts.Kind.FI_CODE));

        int[] calls = {0};
        java.util.function.Function<String, String> look = k -> { calls[0]++; return k.toUpperCase(); };
        RideModel.NameCache nc = new RideModel.NameCache();
        eq("A", nc.get("a", look)); eq("A", nc.get("a", look)); eq(1, calls[0]);
        eq("B", nc.get("b", look)); eq(2, calls[0]);
        nc.clear();
        eq("B", nc.get("b", look)); eq(3, calls[0]);
        eq(true, nc.get(null, look) == null); eq(3, calls[0]);
        eq(false, RideModel.changed("x", "x"));
        eq(true, RideModel.changed("x", "y"));
        eq(true, RideModel.changed(null, "y"));
        eq(true, RideModel.changed("x", null));
        eq(false, RideModel.changed(null, null));
        eq(false, RideModel.changed(new StringBuilder("x"), "x"));
    }
}
