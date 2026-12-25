package local.gearlink;

import java.util.*;

final class DashConfig {
    enum Style {
        HALO("Halo"), HORIZON("Horizon"), FOCUS("Focus"), TWIN("Twin");
        final String label;
        Style(String l) { label = l; }
    }

    static final class Reading {
        final String key, label, unit;
        final double min, max;
        final int decimals;
        Reading(String key, String label, String unit, double min, double max, int decimals) {
            this.key = key; this.label = label; this.unit = unit; this.min = min; this.max = max; this.decimals = decimals;
        }
    }

    private static Reading g(String k, String l, String u, double mn, double mx, int d) { return new Reading(k, l, u, mn, mx, d); }
    private static Reading t(String k, String u) { return new Reading(k, k, u, 0, 0, 0); }

    static final List<Reading> GAUGES = Collections.unmodifiableList(Arrays.asList(
        g("RPM", "Engine RPM", "", 0, 8000, 0), g("Speed", "Speed", "km/h", 0, 120, 0),
        g("Throttle", "Throttle", "%", 0, 100, 1), g("Load", "Load", "%", 0, 100, 1),
        g("Battery", "Battery", "V", 11, 15, 2), g("Fuel flow", "Fuel flow", "L/h", 0, 3, 2),
        g("Intake pressure", "Intake pressure", "kPa", 0, 110, 1), g("Injection", "Injection", "ms", 0, 10, 1),
        g("Ignition", "Ignition", "°", 0, 50, 0), g("TPS", "TPS", "V", 0, 5, 2)));
    static final List<Reading> TILES = Collections.unmodifiableList(Arrays.asList(
        t("Throttle", "%"), t("Fuel flow", "L/h"), t("Load", "%"), t("Intake air", "°C"), t("Temp channel", "°C"),
        t("Injection", "ms"), t("Ignition", "°"), t("TPS", "V"), t("Intake pressure", "kPa"), t("Ambient pressure", "kPa"),
        t("O₂", "V"), t("Idle control", ""), t("O₂ correction", "%"), t("Short trim", "%"), t("Long trim", "%"),
        t("Fuel status", ""), t("Mode", ""), t("FI count", ""), t("FI code", ""), t("Odometer", "km")));
    static final int MAX_TILES = 8;

    final Style style;
    final String main, second;
    final List<String> tiles;

    private DashConfig(Style s, String m, String sec, List<String> t) {
        style = s; main = m; second = sec;
        tiles = Collections.unmodifiableList(new ArrayList<>(t));
    }

    static DashConfig defaults() {
        return new DashConfig(Style.HORIZON, "RPM", "Speed", defaultTiles());
    }
    private static List<String> defaultTiles() {
        return Arrays.asList("Throttle", "Fuel flow", "Load", "Intake air", "Injection", "Ignition");
    }

    static Reading gauge(String key) {
        for (Reading r : GAUGES) if (r.key.equals(key)) return r;
        return null;
    }
    static Reading tile(String key) {
        for (Reading r : TILES) if (r.key.equals(key)) return r;
        return null;
    }

    DashConfig style(Style s) { return s == null ? this : new DashConfig(s, main, second, tiles); }
    DashConfig main(String key) { return gauge(key) == null ? this : new DashConfig(style, key, second, tiles); }
    DashConfig second(String key) { return gauge(key) == null ? this : new DashConfig(style, main, key, tiles); }
    DashConfig add(String key) {
        if (tile(key) == null || tiles.contains(key) || full()) return this;
        List<String> l = new ArrayList<>(tiles); l.add(key);
        return new DashConfig(style, main, second, l);
    }
    DashConfig replace(int i, String key) {
        if (i < 0 || i >= tiles.size() || tile(key) == null) return this;
        int at = tiles.indexOf(key);
        if (at >= 0 && at != i) return this;
        List<String> l = new ArrayList<>(tiles); l.set(i, key);
        return new DashConfig(style, main, second, l);
    }
    DashConfig remove(int i) {
        if (i < 0 || i >= tiles.size()) return this;
        List<String> l = new ArrayList<>(tiles); l.remove(i);
        return new DashConfig(style, main, second, l);
    }
    DashConfig move(int i, int delta) {
        int j = i + delta;
        if (i < 0 || i >= tiles.size() || j < 0 || j >= tiles.size()) return this;
        List<String> l = new ArrayList<>(tiles); Collections.swap(l, i, j);
        return new DashConfig(style, main, second, l);
    }
    boolean full() { return tiles.size() >= MAX_TILES; }
    boolean shown(String key) { return tiles.contains(key); }

    String save() {
        return "style=" + style.name() + "\nmain=" + main + "\nsecond=" + second + "\ntiles=" + String.join("|", tiles) + "\n";
    }

    static DashConfig parse(String text) {
        if (text == null) return defaults();
        String st = null, m = null, s = null, tl = null;
        boolean any = false;
        for (String line : text.split("\n")) {
            int eq = line.indexOf('=');
            if (eq < 0) continue;
            String k = line.substring(0, eq).trim(), v = line.substring(eq + 1).trim();
            switch (k) {
                case "style": st = v; any = true; break;
                case "main": m = v; any = true; break;
                case "second": s = v; any = true; break;
                case "tiles": tl = v; any = true; break;
                default:
            }
        }
        if (!any) return defaults();
        Style style = Style.HORIZON;
        for (Style x : Style.values()) if (x.name().equals(st)) style = x;
        if (gauge(m) == null) m = "RPM";
        if (gauge(s) == null) s = "Speed";
        List<String> tiles = new ArrayList<>();
        if (tl == null) tiles.addAll(defaultTiles());
        else for (String k : tl.split("\\|")) {
            if (tiles.size() >= MAX_TILES) break;
            if (tile(k) != null && !tiles.contains(k)) tiles.add(k);
        }
        return new DashConfig(style, m, s, tiles);
    }
}
