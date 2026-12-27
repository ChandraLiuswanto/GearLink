package local.gearlink;

import java.util.Locale;
import java.util.function.Function;

/** Pure Ride tab decisions: dial colours, state text, trip bar labels, derived tile values and sparkline buffers. */
final class RideModel {
    private RideModel() {}

    /** Dial scale 0..8000 rpm, one segment per 100 rpm. */
    static final int SCALE_RPM = 8000, SEGMENTS = 81;
    /** Unlit redline segment: coral mixed 45 % into the background. */
    static final int RED_DIM = mix(Palette.CORAL, Palette.BG, 0.45);

    static int mix(int a, int b, double share) {
        int r = (int) Math.round(((a >> 16) & 0xff) * share + ((b >> 16) & 0xff) * (1 - share));
        int g = (int) Math.round(((a >> 8) & 0xff) * share + ((b >> 8) & 0xff) * (1 - share));
        int bl = (int) Math.round((a & 0xff) * share + (b & 0xff) * (1 - share));
        return (0xff << 24) | (r << 16) | (g << 8) | bl;
    }

    static final class NameCache {
        private String key, value;
        private boolean has;
        String get(String k, Function<String, String> lookup) {
            if (k == null) return null;
            if (!has || !k.equals(key)) { value = lookup.apply(k); key = k; has = true; }
            return value;
        }
        void clear() { key = null; value = null; has = false; }
    }

    static boolean changed(CharSequence current, String next) {
        return !java.util.Objects.equals(current == null ? null : current.toString(), next);
    }

    // ---- dial ----

    static int segmentRpm(int index, int segments) {
        if (segments < 2) return 0;
        return Math.round(index * (float) SCALE_RPM / (segments - 1));
    }

    /** Segments at or above the redline are coral (dim until reached); lit segments lime; the rest grey. rpm -1 = no reading. */
    static int segmentColor(int index, int segments, int rpm, int redline) {
        if (segments < 2 || index < 0 || index >= segments) return Palette.SURFACE_2;
        int at = segmentRpm(index, segments);
        boolean lit = rpm > 0 && at <= rpm;
        if (at >= redline) return lit ? Palette.CORAL : RED_DIM;
        return lit ? Palette.ACCENT : Palette.SURFACE_2;
    }

    /** Dial label {@code thousands} (0..8) shows coral from the redline up. */
    static boolean redTick(int thousands, int redline) { return thousands * 1000 >= redline; }

    static String dialDescription(String speed, String rpm) {
        return "Speed " + (missing(speed) ? "no data" : speed + " km/h") + ", RPM " + (missing(rpm) ? "no data" : rpm);
    }

    // ---- state ----

    static String state(boolean linked, boolean subscribed, boolean reconnecting, boolean busy, boolean auto) {
        if (reconnecting) return "Reconnecting";
        if (!linked) return "Offline";
        if (!subscribed) return "Connecting";
        if (busy) return auto ? "Recording · Auto" : "Recording";
        return "Live";
    }

    static boolean live(String state) { return "Live".equals(state) || state.startsWith("Recording"); }

    static int stateColor(String state) {
        if (live(state)) return Palette.ACCENT;
        if ("Reconnecting".equals(state) || "Connecting".equals(state)) return Palette.GOLD;
        return Palette.MUTED;
    }

    static int alertColor(Alerts.Kind kind) { return kind == Alerts.Kind.FI_CODE ? Palette.CORAL : Palette.GOLD; }

    // ---- trip bar ----

    static String clock(long ms) {
        long s = Math.max(0, ms) / 1000;
        return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
    }

    static String tripLabel(boolean busy, boolean arming, long ms) {
        if (!busy) return "Start trip";
        return arming ? "Preparing…" : "Stop trip " + clock(ms);
    }

    static String gpsLabel(boolean on) { return on ? "GPS on" : "GPS off"; }

    static String redlineText(int rpm) { return String.format(Locale.US, "%,d rpm", rpm); }

    /** The offline Edit dashboard row's value: "8 readings · 6,000 rpm". */
    static String dashSummary(int tiles, int redline) {
        String n = tiles == 0 ? "No readings" : tiles == 1 ? "1 reading" : tiles + " readings";
        return n + " · " + redlineText(redline);
    }

    // ---- offline card ----

    static String offlineTitle(Dashboard.Access a, boolean saved, String state) {
        if (a == Dashboard.Access.PERMISSION) return "Allow nearby devices";
        if (a == Dashboard.Access.BLUETOOTH) return "Bluetooth is off";
        if (a == Dashboard.Access.PAIRING) return "Bike not paired";
        if ("Reconnecting".equals(state)) return "Reconnecting…";
        if ("Connecting".equals(state)) return "Connecting…";
        return saved ? "Ready to connect" : "Add your bike";
    }

    static String offlineBody(Dashboard.Access a, String name, String state) {
        String who = name == null ? "your bike" : name;
        if (a == Dashboard.Access.PERMISSION) return "GearLink needs permission to connect to " + who + ".";
        if (a == Dashboard.Access.BLUETOOTH) return "Turn on Bluetooth to reach your bike.";
        if (a == Dashboard.Access.PAIRING) return "Pair " + who + " in Android Bluetooth settings first.";
        if (name == null) return "Pair your bike in Android to get started.";
        if ("Reconnecting".equals(state) || "Connecting".equals(state)) return "Waiting for " + name + " to answer.";
        return name;
    }

    /** The card's main button shows unless a link is already in progress with nothing to fix. */
    static boolean offerAction(Dashboard.Access a, String state) {
        return (a != null && a != Dashboard.Access.READY) || "Offline".equals(state);
    }

    // ---- tiles ----

    private static boolean missing(String s) { return s == null || s.equals(Derived.MISSING); }

    static double number(String reading) { return UiState.number(reading); }

    /** Displayed value: the number part, or the whole text for unitless readings. */
    static String value(String reading, String unit) {
        if (missing(reading)) return Derived.MISSING;
        if (unit == null || unit.isEmpty()) return reading;
        int sp = reading.indexOf(' ');
        return sp < 0 ? reading : reading.substring(0, sp);
    }

    static String tileDescription(String label, String value, String unit) {
        if (missing(value)) return label + ", no data";
        return unit == null || unit.isEmpty() ? label + ", " + value : label + ", " + value + " " + unit;
    }

    /** As above, naming the source channel where the tile rests on one (Warm-up reads the Temp channel). */
    static String tileDescription(String key, String label, String value, String unit) {
        String d = tileDescription(label, value, unit);
        return "Warm-up".equals(key) ? d + ", from Temp channel" : d;
    }

    /**
     * Reading text for a derived tile ("40.0 km/L", or "—" when any input is stale), or null when {@code key}
     * is a decoder reading. {@code stats} is the live trip, null when none.
     */
    static String derived(String key, Function<String, String> reading, Derived.Window window, TripStats stats) {
        String[] inputs;
        switch (key) {
            case "Economy": case "Consumption": case "CO₂": inputs = new String[] {"Speed", "Fuel flow"}; break;
            case "Ratio": inputs = new String[] {"Speed", "RPM"}; break;
            case "Charging": inputs = new String[] {"RPM", "Battery"}; break;
            case "Warm-up": inputs = new String[] {"Temp channel"}; break;
            case "Breathing": inputs = new String[] {"RPM", "Intake pressure", "Ambient pressure"}; break;
            case "Acceleration": case "Smoothness":
            case "Trip economy": case "Fuel used": case "Idle time": case "Altitude change":
                inputs = new String[] {"Speed"}; break;
            default: return null;
        }
        boolean fresh = true;
        for (String in : inputs) if (Double.isNaN(number(reading.apply(in)))) fresh = false;
        if (!fresh) return Derived.MISSING;
        Derived.Snap s = new Derived.Snap();
        s.speed = number(reading.apply("Speed"));
        s.fuelLh = number(reading.apply("Fuel flow"));
        s.rpm = number(reading.apply("RPM"));
        s.battery = number(reading.apply("Battery"));
        s.tempC = number(reading.apply("Temp channel"));
        s.intakeKpa = number(reading.apply("Intake pressure"));
        s.ambientKpa = number(reading.apply("Ambient pressure"));
        s.fresh = true;
        String text;
        switch (key) {
            case "Economy": text = Derived.format(key, Derived.economy(s)); break;
            case "Consumption": text = Derived.format(key, Derived.consumption(s)); break;
            case "CO₂": text = Derived.format(key, Derived.co2(s)); break;
            case "Ratio": text = Derived.format(key, Derived.ratio(s)); break;
            case "Charging": text = Derived.text(key, Derived.charging(s)); break;
            case "Warm-up": text = Derived.text(key, Derived.warmUp(s.tempC)); break;
            case "Breathing": text = Derived.format(key, Derived.breathing(s)); break;
            case "Acceleration": text = Derived.format(key, window == null ? Double.NaN : window.accel()); break;
            case "Smoothness": text = Derived.format(key, window == null ? Double.NaN : window.smoothness()); break;
            case "Trip economy": text = Derived.format(key, stats == null ? Double.NaN : stats.tripEconomy()); break;
            case "Fuel used": text = Derived.format(key, stats == null ? Double.NaN : stats.fuelL()); break;
            case "Idle time": text = Derived.format(key, stats == null ? Double.NaN : stats.idleShare() * 100); break;
            default: text = Derived.format(key, stats == null ? Double.NaN : stats.altitudeM()); break;
        }
        return Dashboard.reading(true, text);
    }

    /** Fixed-size history sampled at most once a second, oldest first; NaN marks a gap. */
    static final class Ring {
        private final double[] buf;
        private int head, size;
        private long last;
        private boolean has;

        Ring(int capacity) { buf = new double[Math.max(1, capacity)]; }

        /** Adds {@code v} when a second has passed since the last sample (or the clock went back). */
        boolean sample(long ms, double v) {
            if (has && ms >= last && ms - last < 1000) return false;
            has = true;
            last = ms;
            buf[(head + size) % buf.length] = v;
            if (size < buf.length) size++;
            else head = (head + 1) % buf.length;
            return true;
        }

        int size() { return size; }
        int capacity() { return buf.length; }
        double get(int i) { return buf[(head + i) % buf.length]; }

        /** {min, max} of the finite samples; NaN when there are none. */
        double[] range() {
            double lo = Double.NaN, hi = Double.NaN;
            for (int i = 0; i < size; i++) {
                double v = get(i);
                if (Double.isNaN(v) || Double.isInfinite(v)) continue;
                if (Double.isNaN(lo) || v < lo) lo = v;
                if (Double.isNaN(hi) || v > hi) hi = v;
            }
            return new double[] {lo, hi};
        }
    }
}
