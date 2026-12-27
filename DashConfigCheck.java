package local.gearlink;

import java.util.*;

public class DashConfigCheck {
    static int n = 0;
    static void ok(boolean c, String m) { n++; if (!c) throw new AssertionError(m); }
    static List<String> L(String... s) { return Arrays.asList(s); }
    static final List<String> DT = L("Throttle", "Economy", "Battery", "Temp channel", "Fuel flow", "Load", "Intake air", "Injection");
    static void isDefaults(DashConfig c, String m) {
        ok(c.style == DashConfig.Style.HORIZON && c.main.equals("RPM") && c.second.equals("Speed") && c.tiles.equals(DT), m);
    }
    public static void main(String[] a) {
        long start = System.nanoTime();
        DashConfig d = DashConfig.defaults();
        isDefaults(d, "defaults");
        isDefaults(DashConfig.parse(d.save()), "roundtrip defaults");
        DashConfig c = d.style(DashConfig.Style.TWIN).main("Throttle").second("Battery")
            .replace(0, "O₂").replace(1, "FI code");
        DashConfig p = DashConfig.parse(c.save());
        ok(p.style == DashConfig.Style.TWIN && p.main.equals("Throttle") && p.second.equals("Battery")
            && p.tiles.equals(c.tiles) && p.tiles.get(0).equals("O₂") && p.tiles.get(1).equals("FI code"), "custom roundtrip");
        isDefaults(DashConfig.parse(null), "null");
        isDefaults(DashConfig.parse(""), "empty");
        isDefaults(DashConfig.parse("garbage\n\u0000"), "garbage");
        DashConfig q = DashConfig.parse("style=NOPE\nmain=Odometer\nsecond=Mode\n");
        isDefaults(q, "bad values");
        q = DashConfig.parse("style=FOCUS\ntiles=");
        ok(q.style == DashConfig.Style.FOCUS && q.tiles.isEmpty(), "empty tiles");
        q = DashConfig.parse("tiles=Load|Load|Nope|Mode|O₂");
        ok(q.tiles.equals(L("Load", "Mode", "O₂")), "dedupe");
        q = DashConfig.parse("tiles=Load|Economy km/L|Economy|Mode");
        ok(q.tiles.equals(L("Load", "Economy", "Mode")), "drop obsolete economy tile");
        ok(d.add("Load") == d, "dup add");
        ok(d.add("Nope") == d, "unknown add");
        DashConfig f = d;
        for (DashConfig.Reading r : DashConfig.TILES) f = f.add(r.key);
        ok(f.full() && f.tiles.size() == 16, "full");
        ok(f.add("Odometer") == f && f.pinned().equals(f.tiles.subList(0, 4)), "17th");
        ok(d.pinned().size() == 4 && DashConfig.parse("tiles=Load|Mode").pinned().size() == 2, "pinned");
        ok(d.redline == 6000 && DashConfig.parse(d.save()).redline == 6000, "redline default");
        ok(d.redline(7250).redline == 7250 && d.redline(7300).redline == 7250 && d.redline(2000).redline == 3000 && d.redline(9000).redline == 8000, "redline snap");
        ok(DashConfig.parse(d.redline(7250).save()).redline == 7250, "redline roundtrip");
        DashConfig v6 = DashConfig.parse("style=FOCUS\nmain=RPM\nsecond=Speed\ntiles=Load|Mode");
        ok(v6.tiles.equals(L("Load", "Mode")) && v6.redline == 6000, "v0.6 text");
        String[][] nk = {{"Economy","km/L"},{"Consumption","L/100 km"},{"Trip economy","km/L"},{"Fuel used","L"},{"CO₂","g/km"},{"Ratio","km/h per 1,000 rpm"},{"Charging",""},{"Idle time","%"},{"Acceleration","km/h/s"},{"Altitude change","m"},{"Warm-up",""},{"Smoothness","/100"},{"Breathing","%"}};
        List<String> newKeys = new ArrayList<>();
        for (String[] k : nk) {
            newKeys.add(k[0]);
            ok(DashConfig.tile(k[0]) != null && DashConfig.tile(k[0]).unit.equals(k[1]), k[0]);
        }
        List<String> tileKeys = new ArrayList<>();
        for (DashConfig.Reading r : DashConfig.TILES) tileKeys.add(r.key);
        ok(new HashSet<>(tileKeys).size() == tileKeys.size(), "unique tile keys");
        Set<String> est = new HashSet<>(L("Economy", "Consumption", "Trip economy", "Fuel used", "CO₂", "Altitude change"));
        for (DashConfig.Reading r : DashConfig.TILES)
            ok(r.label.equals(est.contains(r.key) ? r.key + " · est." : r.key), "est. label " + r.key + " = " + r.label);
        int legacyTileCount = 21;
        ok(tileKeys.subList(legacyTileCount, tileKeys.size()).equals(newKeys), "exact v0.7 tile keys");
        ok(d.replace(0, "Load") == d, "replace dup elsewhere");
        ok(d.replace(0, "Throttle").tiles.equals(DT), "replace same");
        ok(d.replace(0, "Mode").tiles.get(0).equals("Mode"), "replace ok");
        ok(d.replace(9, "Mode") == d && d.replace(0, "Nope") == d, "replace bad");
        ok(d.remove(-1) == d && d.remove(99) == d, "remove range");
        ok(d.remove(0).tiles.size() == 7, "remove");
        ok(d.move(0, -1) == d && d.move(7, 1) == d, "move ends");
        ok(d.move(0, 1).tiles.get(0).equals("Economy") && d.move(0, 1).tiles.get(1).equals("Throttle"), "move swap");
        ok(d.main("Odometer") == d, "main tile");
        ok(d.main("Speed") != d && d.main("Speed").main.equals("Speed"), "main speed");
        ok(d.shown("Load") && !d.shown("Mode"), "shown");
        Set<String> meter = new HashSet<>(L("RPM", "Speed", "Battery", "Throttle", "Load", "Intake pressure", "Injection", "Ignition", "TPS", "Fuel flow"));
        Set<String> g = new HashSet<>();
        for (DashConfig.Reading r : DashConfig.GAUGES) g.add(r.key);
        ok(g.equals(meter), "gauge keys");
        ok(DashConfig.TILES.size() == 34 && DashConfig.gauge("Nope") == null && DashConfig.tile("Odometer").unit.equals("km"), "catalog");
        try { d.tiles.add("x"); ok(false, "mutable"); } catch (UnsupportedOperationException e) { ok(true, ""); }
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }
}
