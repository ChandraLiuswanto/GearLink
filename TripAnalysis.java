package local.gearlink;

import java.util.function.BiConsumer;

/** A single trip's rolling summary; callers supply relative elapsed time. */
final class TripAnalysis {
    private static final long GAP_MS = 2000;
    private long firstPositive, lastPositive;
    private boolean hasPair, decreased, zeroDropout;
    // Start checking for silence at the trip origin, even if no packet arrives.
    private long lastEcuMs;
    private boolean inGap;
    private long lastRpmMs = -1;
    private int lastRpm = -1;
    private long lastFixMs = -1;
    private long lastAvailabilityMs = -1;
    private boolean gpsIsAvailable;

    // The sink receives a complete events.csv row, including LF.
    BiConsumer<Long, String> events;

    static double calibrated(int raw) {
        return Math.min(100, 100.0 * raw / 177);
    }

    static double[] sample(byte[] data) {
        double missing = Double.NaN;
        if (data == null || data.length < 33) {
            return new double[] {missing, missing, missing, missing, missing};
        }
        int rpm = rpm(data);
        int throttle = unsigned(data[8]);
        return new double[] {rpm < 0 ? missing : rpm, unsigned(data[2]), throttle * 125.0 / 256,
            voltage(data), calibrated(throttle)};
    }

    private static int unsigned(byte value) {
        return value & 255;
    }

    private static int rpm(byte[] data) {
        int rpm = unsigned(data[0]) * 256 + unsigned(data[1]);
        return rpm <= 15000 ? rpm : -1;
    }

    private static double voltage(byte[] data) {
        return unsigned(data[6]) * 18.75 / 256;
    }

    void ecu(long ms, int id, byte[] data) {
        if (ms < lastEcuMs || data == null) return;
        tick(ms);
        lastEcuMs = ms;
        inGap = false;
        if (id == 0x0001) {
            int current = data.length >= 33 ? rpm(data) : -1;
            boolean transition = current >= 0 && lastRpm >= 0 && !gap(lastRpmMs, ms)
                && (current == 0) != (lastRpm == 0);
            lastRpm = current;
            lastRpmMs = ms;
            if (transition) {
                emit(ms, current == 0 ? "rpm_zero" : "rpm_positive",
                    unsigned(data[2]) + "," + voltage(data));
            }
        } else if (id == 0x0048 && data.length >= 4) {
            long tenths = ((long) unsigned(data[0]) << 24) | (unsigned(data[1]) << 16)
                | (unsigned(data[2]) << 8) | unsigned(data[3]);
            if (tenths == 0) {
                zeroDropout = true;
                return;
            }
            if (firstPositive == 0) {
                firstPositive = tenths;
            } else {
                hasPair = true;
                decreased |= tenths < lastPositive;
            }
            lastPositive = tenths;
        }
    }

    boolean fix(long ms, double lat, double lon, double accuracyM, Double speedKmh) {
        if (ms <= lastFixMs || !inRange(lat, -90, 90) || !inRange(lon, -180, 180)
                || !inRange(accuracyM, 0, Double.MAX_VALUE)
                || (speedKmh != null && !inRange(speedKmh, 0, Double.MAX_VALUE))) {
            return false;
        }
        lastFixMs = ms;
        return true;
    }

    private static boolean inRange(double value, double min, double max) {
        return value >= min && value <= max; // Also rejects NaN and infinities.
    }

    void gpsAvailable(long ms, boolean available) {
        if (ms < 0 || ms < lastAvailabilityMs) return;
        // Emit a due ECU gap before the newer GPS event if a tick has not run yet.
        tick(ms);
        boolean changed = lastAvailabilityMs < 0 || gpsIsAvailable != available;
        lastAvailabilityMs = ms;
        gpsIsAvailable = available;
        if (changed) emit(ms, available ? "gps_available" : "gps_unavailable", ",");
    }

    static boolean gap(long before, long after) {
        return before >= 0 && after >= before && after - before >= GAP_MS;
    }

    void tick(long ms) {
        if (!inGap && gap(lastEcuMs, ms)) {
            inGap = true;
            lastRpm = -1;
            emit(lastEcuMs + GAP_MS, "signal_gap", ",");
        }
    }

    private void emit(long ms, String event, String measurements) {
        if (events != null) events.accept(ms, ms + "," + event + "," + measurements + "\n");
    }

    double distanceKm() {
        return hasPair && !decreased ? (lastPositive - firstPositive) / 10.0 : Double.NaN;
    }

    double averageKmh(long durationMs) {
        return durationMs > 0 ? distanceKm() * 3_600_000 / durationMs : Double.NaN;
    }

    boolean dropout() {
        return zeroDropout;
    }
}
