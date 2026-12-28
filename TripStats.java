package local.gearlink;

import java.util.*;

/** Per-trip accumulator; feed every fresh 0x1 sample in elapsed order. Interval rules use the earlier sample. */
final class TripStats {
    static final long GAP_MS = 2000, REST_MS = 3000, CRANK_BEFORE_MS = 2000, CRANK_AFTER_MS = 3000, IDLE_MIN_MS = 30_000;
    static final double WEAK_V = 9.6, TRIM_FLAG = 10, CO2_KG_PER_L = 2.31, HARD_PCT_S = 50, HOT_INTAKE_C = 50,
        WARM_C = 60, REST_BAND = 0.05, O2_SWITCH = 0.45;

    static boolean weak(double crankV) { return crankV < WEAK_V; }
    static boolean trimFlag(double longTrim) { return Math.abs(longTrim) > TRIM_FLAG; }

    private final Derived.Window window = new Derived.Window();
    private boolean any;
    private long firstMs, lastMs, lastGapEndMs = Long.MIN_VALUE;
    private double pSpeed, pFuel, pThrottle, pTemp, pIntake, pO2;
    private int pRpm, pStatus;

    private double km, litres, totalMs, idleMs, hardMs, coastKm, hotMs, idleQualMs, closedMs;
    private double maxThrottle = Double.NaN, maxSpeed = Double.NaN, maxRpm = Double.NaN, peakIntake = Double.NaN;
    private long lastZeroMs = -1;
    private double best060 = Double.NaN;
    private double p0 = Double.NaN, altitude = Double.NaN, altMin = Double.NaN, altMax = Double.NaN;
    private double warmAfter = Double.NaN;
    private boolean engineRan, restDone;
    private long restStartMs = -1;
    private double restRef, restSum = Double.NaN, restV = Double.NaN;
    private int restN;
    private final ArrayDeque<double[]> recentBattery = new ArrayDeque<>(); // {ms, volts} of the last 2 s
    private long crankStartMs = -1;
    private double crankMin = Double.NaN;
    private final List<Double> dips = new ArrayList<>();
    private double chargingSum; private int chargingN;
    private double trimSum; private int trimN;
    private double idleSum, idleSq; private int idleN;
    private double stoppedSum, movingSum; private int stoppedN, movingN;
    private int o2Crossings;
    private double injSum, fuelSum;

    void sample(long ms, double speed, double fuelLh, int rpm, double throttle, double battery, double tempC,
                double intakeAirC, double ambientKpa, double longTrim, int fuelStatus, double o2, double injectionMs) {
        if (any && ms <= lastMs) return;
        boolean first = !any;
        boolean gap = any && ms - lastMs > GAP_MS;
        double dt = first || gap ? 0 : ms - lastMs;
        if (first) firstMs = ms;
        if (gap) lastGapEndMs = ms;
        window.feed(ms, speed, throttle, true);

        if (dt > 0) {
            double h = dt / 3_600_000.0;
            double dKm = (pSpeed + speed) / 2 * h;
            if (!Double.isNaN(dKm)) km += dKm;
            double dL = (pFuel + fuelLh) / 2 * h;
            if (!Double.isNaN(dL)) litres += dL;
            totalMs += dt;
            if (pRpm > 0 && pSpeed == 0) idleMs += dt;
            if ((throttle - pThrottle) / (dt / 1000.0) > HARD_PCT_S) hardMs += dt;
            if (pFuel == 0 && pSpeed > Derived.MIN_SPEED && !Double.isNaN(dKm)) coastKm += dKm;
            if (pIntake > HOT_INTAKE_C) hotMs += dt;
            if (pSpeed == 0 && pThrottle < 2 && pRpm > 0 && pTemp >= WARM_C) idleQualMs += dt;
            if (pStatus == 2 && fuelStatus == 2) {
                closedMs += dt;
                if (!Double.isNaN(pO2) && !Double.isNaN(o2) && (pO2 >= O2_SWITCH) != (o2 >= O2_SWITCH)) o2Crossings++;
            }
        }

        maxThrottle = max(maxThrottle, throttle);
        maxSpeed = max(maxSpeed, speed);
        maxRpm = max(maxRpm, rpm);

        // 0–60: last sample at 0 to the first at or above 60 with no gap.
        if (gap) lastZeroMs = -1;
        if (speed == 0) lastZeroMs = ms;
        else if (speed >= 60 && lastZeroMs >= 0) {
            best060 = min(best060, (ms - lastZeroMs) / 1000.0);
            lastZeroMs = -1;
        }

        // Altitude against the trip's first ambient pressure.
        if (first && ambientKpa > 0) p0 = ambientKpa;
        if (!Double.isNaN(p0)) {
            altitude = ambientKpa > 0 ? 44330 * (1 - Math.pow(ambientKpa / p0, 0.1903)) : Double.NaN;
            altMin = min(altMin, altitude);
            altMax = max(altMax, altitude);
        }

        // Time to warm; NaN when the trip started warm.
        if (first) startedWarm = tempC >= WARM_C;
        if (!startedWarm && !warmSeen && tempC >= WARM_C) { warmSeen = true; warmAfter = (ms - firstMs) / 1000.0; }

        rest(ms, rpm, battery, gap);
        crank(ms, rpm, battery, gap);

        if (rpm >= 3000 && battery > 0) { chargingSum += battery; chargingN++; }
        if (tempC >= WARM_C && fuelStatus == 2 && !Double.isNaN(longTrim)) { trimSum += longTrim; trimN++; }
        if (speed == 0 && throttle < 2 && rpm > 0 && tempC >= WARM_C) { idleSum += rpm; idleSq += (double) rpm * rpm; idleN++; }
        if (!Double.isNaN(intakeAirC)) {
            peakIntake = max(peakIntake, intakeAirC);
            if (speed == 0 && rpm > 0) { stoppedSum += intakeAirC; stoppedN++; }
            else if (speed > 0) { movingSum += intakeAirC; movingN++; }
        }
        if (!Double.isNaN(injectionMs) && !Double.isNaN(fuelLh)) { injSum += injectionMs * rpm / 2; fuelSum += fuelLh; }

        any = true;
        lastMs = ms;
        pSpeed = speed; pFuel = fuelLh; pRpm = rpm; pThrottle = throttle; pTemp = tempC; pIntake = intakeAirC;
        pO2 = o2; pStatus = fuelStatus;
    }

    private boolean startedWarm, warmSeen;

    /** A new bike connection: resting voltage may be measured once per connection, before the engine runs on it. */
    void connected(boolean engineRanOnLink) {
        if (!Double.isNaN(restV)) return; // already measured during this trip
        restDone = false;
        engineRan = engineRanOnLink;
        restStartMs = -1;
    }

    private void rest(long ms, int rpm, double battery, boolean gap) {
        if (rpm > 0) engineRan = true;
        if (restDone || engineRan) return;
        if (gap) restStartMs = -1;
        if (!(battery > 0)) return;
        if (restStartMs < 0 || Math.abs(battery - restRef) > REST_BAND) {
            restStartMs = ms; restRef = battery; restSum = 0; restN = 0;
        }
        restSum += battery; restN++;
        if (ms - restStartMs >= REST_MS) { restV = restSum / restN; restDone = true; }
    }

    private void crank(long ms, int rpm, double battery, boolean gap) {
        if (gap) { recentBattery.clear(); crankStartMs = -1; }
        if (crankStartMs >= 0 && ms > crankStartMs + CRANK_AFTER_MS) closeCrank();
        if (crankStartMs < 0 && rpm > 0 && pRpm == 0 && any && !gap) {
            if (lastGapEndMs <= ms - CRANK_BEFORE_MS) { // a stale stretch before the start drops this dip
                crankStartMs = ms;
                crankMin = Double.NaN;
                for (double[] b : recentBattery) if (b[0] >= ms - CRANK_BEFORE_MS) crankMin = min(crankMin, b[1]);
            }
        }
        if (crankStartMs >= 0 && battery > 0) crankMin = min(crankMin, battery);
        if (battery > 0) recentBattery.addLast(new double[] {ms, battery});
        while (!recentBattery.isEmpty() && ms - recentBattery.peekFirst()[0] > CRANK_BEFORE_MS) recentBattery.removeFirst();
    }

    private void closeCrank() {
        if (!Double.isNaN(crankMin)) dips.add(crankMin);
        crankStartMs = -1;
    }

    private static double max(double a, double b) { return Double.isNaN(b) ? a : Double.isNaN(a) ? b : Math.max(a, b); }
    private static double min(double a, double b) { return Double.isNaN(b) ? a : Double.isNaN(a) ? b : Math.min(a, b); }
    private static double ratio(double a, double b) { return b > 0 ? a / b : Double.NaN; }

    double fuelL() { return litres; }
    double distanceKm() { return km; }
    double tripEconomy() { return km > 0 && litres > 0 ? km / litres : Double.NaN; }
    double litresPer100() { return km > 0 ? litres / km * 100 : Double.NaN; }
    double idleShare() { return ratio(idleMs, totalMs); }
    double co2Kg() { return litres * CO2_KG_PER_L; }
    double maxThrottle() { return maxThrottle; }
    double maxSpeed() { return maxSpeed; }
    double maxRpm() { return maxRpm; }
    double accel() { return window.accel(); }
    double best060s() { return best060; }
    double altitudeM() { return altitude; }
    double altMin() { return altMin; }
    double altMax() { return altMax; }
    double warmAfterS() { return warmAfter; }
    double smoothness() { return window.smoothness(); }
    double hardShare() { return ratio(hardMs, totalMs); }
    double coastShare() { return ratio(coastKm, km); }
    double restV() { return restV; }
    double chargingV() { return chargingN > 0 ? chargingSum / chargingN : Double.NaN; }
    double longTrimWarm() { return trimN > 0 ? trimSum / trimN : Double.NaN; }
    double idleStdRpm() {
        if (idleQualMs < IDLE_MIN_MS || idleN == 0) return Double.NaN;
        double mean = idleSum / idleN;
        return Math.sqrt(Math.max(0, idleSq / idleN - mean * mean));
    }
    double peakIntakeC() { return peakIntake; }
    double hotIntakeS() { return hotMs / 1000.0; }
    double intakeStoppedC() { return stoppedN > 0 ? stoppedSum / stoppedN : Double.NaN; }
    double intakeMovingC() { return movingN > 0 ? movingSum / movingN : Double.NaN; }
    double o2PerMin() { return closedMs > 0 ? o2Crossings / (closedMs / 60_000.0) : Double.NaN; }
    double fuelFlowCheck() { return fuelSum != 0 ? injSum / fuelSum : Double.NaN; }

    /** Each engine start's dip, including a start whose 3 s window is still open. */
    List<Double> crankDips() {
        List<Double> out = new ArrayList<>(dips);
        if (crankStartMs >= 0 && !Double.isNaN(crankMin)) out.add(crankMin);
        return Collections.unmodifiableList(out);
    }

    double minCrankV() {
        double m = Double.NaN;
        for (double d : crankDips()) m = min(m, d);
        return m;
    }

    Summary summary(long startUtc, boolean auto, long durationMs) {
        Summary s = new Summary();
        s.startUtc = startUtc; s.auto = auto;
        s.km = km; s.minutes = durationMs / 60_000.0; s.kmL = tripEconomy();
        s.maxSpeed = maxSpeed; s.maxRpm = maxRpm; s.best060 = best060;
        s.fuelL = litres; s.lPer100 = litresPer100(); s.idleShare = idleShare(); s.co2Kg = co2Kg();
        s.maxThrottle = maxThrottle; s.altMin = altMin; s.altMax = altMax; s.warmAfterS = warmAfter;
        s.hardShare = hardShare(); s.coastShare = coastShare(); s.restV = restV; s.minCrankV = minCrankV();
        s.chargingV = chargingV(); s.longTrimWarm = longTrimWarm(); s.idleStdRpm = idleStdRpm();
        s.peakIntakeC = peakIntake; s.hotIntakeS = hotIntakeS(); s.intakeStoppedC = intakeStoppedC();
        s.intakeMovingC = intakeMovingC(); s.o2PerMin = o2PerMin(); s.fuelFlowCheck = fuelFlowCheck();
        s.crankDips = crankDips();
        return s;
    }

    /** Stored trip totals; NaN fields are written as "-". */
    static final class Summary {
        long startUtc;
        boolean auto;
        /** Paired bike key (BLE address) the trip was recorded with; null means unknown (older trips). */
        String bike;
        double km = Double.NaN, minutes = Double.NaN, kmL = Double.NaN, maxSpeed = Double.NaN, maxRpm = Double.NaN,
            best060 = Double.NaN, fuelL = Double.NaN, lPer100 = Double.NaN, idleShare = Double.NaN, co2Kg = Double.NaN,
            maxThrottle = Double.NaN, altMin = Double.NaN, altMax = Double.NaN, warmAfterS = Double.NaN,
            hardShare = Double.NaN, coastShare = Double.NaN, restV = Double.NaN, minCrankV = Double.NaN,
            chargingV = Double.NaN, longTrimWarm = Double.NaN, idleStdRpm = Double.NaN, peakIntakeC = Double.NaN,
            hotIntakeS = Double.NaN, intakeStoppedC = Double.NaN, intakeMovingC = Double.NaN, o2PerMin = Double.NaN,
            fuelFlowCheck = Double.NaN;
        List<Double> crankDips = Collections.emptyList();

        private static final String[] KEYS = {"km", "minutes", "kmL", "maxSpeed", "maxRpm", "best060", "fuelL",
            "lPer100", "idleShare", "co2Kg", "maxThrottle", "altMin", "altMax", "warmAfterS", "hardShare", "coastShare",
            "restV", "minCrankV", "chargingV", "longTrimWarm", "idleStdRpm", "peakIntakeC", "hotIntakeS",
            "intakeStoppedC", "intakeMovingC", "o2PerMin", "fuelFlowCheck"};

        private double[] values() {
            return new double[] {km, minutes, kmL, maxSpeed, maxRpm, best060, fuelL, lPer100, idleShare, co2Kg,
                maxThrottle, altMin, altMax, warmAfterS, hardShare, coastShare, restV, minCrankV, chargingV,
                longTrimWarm, idleStdRpm, peakIntakeC, hotIntakeS, intakeStoppedC, intakeMovingC, o2PerMin, fuelFlowCheck};
        }

        private void set(int i, double v) {
            switch (i) {
                case 0: km = v; break; case 1: minutes = v; break; case 2: kmL = v; break;
                case 3: maxSpeed = v; break; case 4: maxRpm = v; break; case 5: best060 = v; break;
                case 6: fuelL = v; break; case 7: lPer100 = v; break; case 8: idleShare = v; break;
                case 9: co2Kg = v; break; case 10: maxThrottle = v; break; case 11: altMin = v; break;
                case 12: altMax = v; break; case 13: warmAfterS = v; break; case 14: hardShare = v; break;
                case 15: coastShare = v; break; case 16: restV = v; break; case 17: minCrankV = v; break;
                case 18: chargingV = v; break; case 19: longTrimWarm = v; break; case 20: idleStdRpm = v; break;
                case 21: peakIntakeC = v; break; case 22: hotIntakeS = v; break; case 23: intakeStoppedC = v; break;
                case 24: intakeMovingC = v; break; case 25: o2PerMin = v; break; case 26: fuelFlowCheck = v; break;
                default: break;
            }
        }

        private static String num(double v) { return Double.isNaN(v) || Double.isInfinite(v) ? "-" : Double.toString(v); }

        private static double parseNum(String s) {
            try {
                double v = Double.parseDouble(s);
                return Double.isInfinite(v) ? Double.NaN : v;
            } catch (NumberFormatException e) {
                return Double.NaN;
            }
        }

        String save() {
            StringBuilder b = new StringBuilder();
            b.append("start=").append(startUtc).append('\n');
            b.append("auto=").append(auto).append('\n');
            String k = bike == null ? "" : bike.replace('\n', ' ').replace('\r', ' ').trim();
            if (!k.isEmpty()) b.append("bike=").append(k).append('\n');
            double[] v = values();
            for (int i = 0; i < KEYS.length; i++) b.append(KEYS[i]).append('=').append(num(v[i])).append('\n');
            b.append("crankDips=");
            for (int i = 0; i < crankDips.size(); i++) b.append(i == 0 ? "" : "|").append(num(crankDips.get(i)));
            return b.append('\n').toString();
        }

        /** Null for missing or unreadable text (no valid start line). */
        static Summary parse(String text) {
            if (text == null) return null;
            Summary s = new Summary();
            boolean started = false;
            for (String line : text.split("\n")) {
                int eq = line.indexOf('=');
                if (eq < 0) continue;
                String k = line.substring(0, eq).trim(), v = line.substring(eq + 1).trim();
                if (k.equals("start")) {
                    try { s.startUtc = Long.parseLong(v); started = true; } catch (NumberFormatException e) { return null; }
                } else if (k.equals("auto")) {
                    s.auto = v.equals("true");
                } else if (k.equals("bike")) {
                    s.bike = v.isEmpty() ? null : v;
                } else if (k.equals("crankDips")) {
                    List<Double> d = new ArrayList<>();
                    if (!v.isEmpty()) for (String p : v.split("\\|")) {
                        double x = parseNum(p);
                        if (!Double.isNaN(x)) d.add(x);
                    }
                    s.crankDips = Collections.unmodifiableList(d);
                } else {
                    for (int i = 0; i < KEYS.length; i++) if (KEYS[i].equals(k)) { s.set(i, parseNum(v)); break; }
                }
            }
            return started ? s : null;
        }
    }
}
