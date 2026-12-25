package local.gearlink;

final class TripAnalysis {
    private long firstPositive, lastPositive;
    private boolean hasPair, decreased, zeroDropout;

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
        if (id == 0x0048 && data != null && data.length >= 4) {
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
