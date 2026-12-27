package local.gearlink;

import java.util.*;

final class HealthLog {
    static final int KEEP = 50;
    static final class Entry { long utc; double restV, crankV, chargingV, longTrim, idleStd; }
    static String fileName(String bikeKey) { return "health-" + bikeKey.replace(':', '_'); }
    static boolean weak(double crankV) { return crankV < 9.6; }
    static boolean mixtureFlag(double longTrim) { return Math.abs(longTrim) > 10; }
    static String num(double v) { return Double.isNaN(v) ? "-" : String.format(Locale.US, "%.2f", v); }
    static double dbl(String s) { try { return "-".equals(s) ? Double.NaN : Double.parseDouble(s); } catch (Exception e) { return Double.NaN; } }
    static List<Entry> parse(String text) {
        List<Entry> out = new ArrayList<>();
        if (text == null) return out;
        for (String line : text.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length != 6) continue;
            try {
                Entry e = new Entry();
                e.utc = Long.parseLong(f[0]);
                e.restV = dbl(f[1]); e.crankV = dbl(f[2]); e.chargingV = dbl(f[3]); e.longTrim = dbl(f[4]); e.idleStd = dbl(f[5]);
                out.add(e);
            } catch (NumberFormatException x) { }
            if (out.size() >= KEEP) break;
        }
        return out;
    }
    static String save(List<Entry> list) {
        StringBuilder b = new StringBuilder();
        for (Entry e : list)
            b.append(e.utc).append('\t').append(num(e.restV)).append('\t').append(num(e.crankV)).append('\t')
                .append(num(e.chargingV)).append('\t').append(num(e.longTrim)).append('\t').append(num(e.idleStd)).append('\n');
        return b.toString();
    }
    static List<Entry> add(List<Entry> list, Entry e) {
        List<Entry> out = new ArrayList<>();
        out.add(e);
        out.addAll(list);
        while (out.size() > KEEP) out.remove(out.size() - 1);
        return out;
    }
}
