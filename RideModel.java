package local.gearlink;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Pure Ride tab decisions: tick labels, slot names, picker titles and descriptions. */
final class RideModel {
    private RideModel() {}

    static final class NameCache {
        private String key, value;
        private boolean has;
        String get(String k, java.util.function.Function<String, String> lookup) {
            if (k == null) return null;
            if (!has || !k.equals(key)) { value = lookup.apply(k); key = k; has = true; }
            return value;
        }
        void clear() { key = null; value = null; has = false; }
    }

    static boolean changed(CharSequence current, String next) {
        return !java.util.Objects.equals(current == null ? null : current.toString(), next);
    }

    static String[] ticks(DashConfig.Reading r) {
        boolean rpm = "RPM".equals(r.key);
        double scale = rpm ? 1000 : 1;
        String[] out = new String[5];
        for (int i = 0; i < 5; i++) out[i] = trim((r.min + (r.max - r.min) * i / 4.0) / scale);
        return out;
    }

    private static String trim(double v) {
        BigDecimal d = new BigDecimal(v).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros();
        if (d.signum() == 0) return "0";
        return d.toPlainString();
    }

    static String scaleLabel(DashConfig.Reading r) {
        if ("RPM".equals(r.key)) return "Engine RPM ×1000";
        return r.unit.isEmpty() ? r.label : r.label + " · " + r.unit;
    }

    static String slot(DashConfig.Style s, boolean second) {
        if (s == DashConfig.Style.TWIN) return second ? "Ring 2" : "Ring 1";
        return second ? "Second" : "Main";
    }

    static String pickerTitle(DashConfig.Style s, String slot, int tileIndex) {
        if (tileIndex == -1) return "Add a reading";
        if (slot == null) return "Tile shows";
        boolean second = "Second".equals(slot) || "Ring 2".equals(slot);
        if (!second) return "Main gauge shows";
        return s == DashConfig.Style.TWIN ? "Second ring shows" : "Second reading shows";
    }

    static boolean selectable(DashConfig c, int tileIndex, String key) {
        int at = c.tiles.indexOf(key);
        return at < 0 || at == tileIndex;
    }

    static String description(String slotName, String label) {
        String what;
        if ("Main".equals(slotName)) what = "main gauge";
        else if ("Second".equals(slotName)) what = "second reading";
        else what = slotName.toLowerCase(java.util.Locale.ROOT);
        return "Change " + what + ", now " + label;
    }
}
