package local.gearlink;

import java.util.Arrays;
import java.util.Locale;

public class RideModelCheck {
    static int n;
    static void eq(Object want, Object got) {
        n++;
        if (!want.equals(got)) throw new AssertionError("want " + want + " got " + got);
    }
    static void near(double want, double got) {
        n++;
        if (Math.abs(want - got) > 1e-9) throw new AssertionError("want " + want + " got " + got);
    }
    static void ticks(String key, String... want) {
        eq(Arrays.asList(want), Arrays.asList(RideModel.ticks(DashConfig.gauge(key))));
    }
    public static void main(String[] a) {
        long start = System.nanoTime();
        ticks("RPM", "0", "2", "4", "6", "8");
        ticks("Speed", "0", "30", "60", "90", "120");
        ticks("Battery", "11", "12", "13", "14", "15");
        ticks("TPS", "0", "1.25", "2.5", "3.75", "5");

        eq("Engine RPM ×1000", RideModel.scaleLabel(DashConfig.gauge("RPM")));
        eq("Speed · km/h", RideModel.scaleLabel(DashConfig.gauge("Speed")));

        eq("Ring 1", RideModel.slot(DashConfig.Style.TWIN, false));
        eq("Ring 2", RideModel.slot(DashConfig.Style.TWIN, true));
        eq("Main", RideModel.slot(DashConfig.Style.HALO, false));
        eq("Second", RideModel.slot(DashConfig.Style.HALO, true));

        eq("Main gauge shows", RideModel.pickerTitle(DashConfig.Style.HALO, "Main", 0));
        eq("Second reading shows", RideModel.pickerTitle(DashConfig.Style.HORIZON, "Second", 0));
        eq("Second ring shows", RideModel.pickerTitle(DashConfig.Style.TWIN, "Ring 2", 0));
        eq("Tile shows", RideModel.pickerTitle(DashConfig.Style.FOCUS, null, 2));
        eq("Add a reading", RideModel.pickerTitle(DashConfig.Style.FOCUS, null, -1));

        DashConfig c = DashConfig.defaults(); // v0.7: Throttle, Economy, Battery, Temp channel, Fuel flow, Load, ...
        eq(false, RideModel.selectable(c, 0, "Load"));
        eq(true, RideModel.selectable(c, c.tiles.indexOf("Load"), "Load"));
        eq(true, RideModel.selectable(c, 0, "TPS"));
        eq(false, RideModel.selectable(c, -1, "Load"));
        eq(true, RideModel.selectable(c, -1, "TPS"));

        eq("Change main gauge, now Engine RPM", RideModel.description("Main", "Engine RPM"));
        eq("Change second reading, now Speed", RideModel.description("Second", "Speed"));
        eq("Change ring 1, now Speed", RideModel.description("Ring 1", "Speed"));
        eq("Change tile, now Load", RideModel.description("Tile", "Load"));

        for (DashConfig.Reading r : DashConfig.GAUGES) {
            near(0, UiState.fraction(r.min, r.min, r.max));
            near(1, UiState.fraction(r.max, r.min, r.max));
            near(0, UiState.fraction(r.min - 1, r.min, r.max));
            near(1, UiState.fraction(r.max + 1, r.min, r.max));
            near(0, UiState.fraction(UiState.number("—"), r.min, r.max));
        }
        DashConfig.Reading b = DashConfig.gauge("Battery");
        near(0, UiState.fraction(10.5, b.min, b.max));
        near(0, UiState.fraction(11, b.min, b.max));
        near(0.5, UiState.fraction(13, b.min, b.max));
        near(1, UiState.fraction(15, b.min, b.max));
        near(1, UiState.fraction(15.5, b.min, b.max));

        int[] calls = {0};
        java.util.function.Function<String, String> look = k -> { calls[0]++; return k.toUpperCase(); };
        RideModel.NameCache nc = new RideModel.NameCache();
        eq("A", nc.get("a", look)); eq("A", nc.get("a", look)); eq(1, calls[0]);
        eq("B", nc.get("b", look)); eq(2, calls[0]);
        nc.clear();
        eq("B", nc.get("b", look)); eq(3, calls[0]);
        eq(true, nc.get(null, look) == null); eq(3, calls[0]);
        eq(true, nc.get("b", look).equals("B")); eq(true, nc.get(null, look) == null);
        eq(false, RideModel.changed("x", "x"));
        eq(true, RideModel.changed("x", "y"));
        eq(true, RideModel.changed(null, "y"));
        eq(true, RideModel.changed("x", null));
        eq(false, RideModel.changed(null, null));
        eq(false, RideModel.changed(new StringBuilder("x"), "x"));
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }
}
