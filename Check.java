package local.gearlink;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

public class Check {
    public static void main(String[] args) {
        long start = System.nanoTime();
        Runnable[] checks = { Check::parser, Check::freshness, Check::scalarInfo,
                Check::identifiers, Check::researchInfo, Check::latestRecords,
                Check::rollover, Check::connectionReset, Check::sinkRows, Check::infoSplit,
                Check::fuelTrims, Check::calibratedThrottle };
        for (Runnable check : checks) check.run();
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", checks.length, (System.nanoTime() - start) / 1e9);
    }

    private static byte[] rpmFrame(int high, int low) {
        byte[] f = new byte[40];
        f[0] = 85; f[1] = 1; f[3] = 1; f[4] = 33;
        f[5] = (byte) high; f[6] = (byte) low;
        for (int i = 0; i < 39; i++) f[39] -= f[i];
        return f;
    }

    private static byte[] trimFrame(int shortRaw, int longRaw) {
        byte[] f = rpmFrame(0, 0);
        f[34] = (byte) shortRaw; f[35] = (byte) longRaw; f[39] = 0;
        for (int i = 0; i < 39; i++) f[39] -= f[i];
        return f;
    }

    private static byte[] throttleFrame(int tpsRaw, int throttleRaw, int rpm) {
        byte[] f = rpmFrame(rpm >> 8, rpm & 255);
        f[12] = (byte) tpsRaw; f[13] = (byte) throttleRaw; f[39] = 0;
        for (int i = 0; i < 39; i++) f[39] -= f[i];
        return f;
    }

    // v0.7: a saved calibration changes only the Throttle text; raw bytes and TPS volts stay as received.
    private static void calibratedThrottle() {
        Meter m = new Meter();
        byte[] f = throttleFrame(210, 64, 0);
        m.feed(f);
        assert m.live.get("Throttle").equals("Throttle: 31.3 %") : m.live.get("Throttle");
        String plain = m.rows.getLast();
        m.calibration = new ThrottleCal(0.64, 4.10, Double.NaN);
        m.feed(f);
        assert m.live.get("Throttle").equals("Throttle: 100.0 %") : m.live.get("Throttle");
        assert m.live.get("TPS").equals("TPS: 4.10 V") : m.live.get("TPS");
        String cal = m.rows.getLast();
        assert cal.contains("," + Meter.hex(Arrays.copyOfRange(f, 5, 38)) + ",") : cal;
        assert cal.split(",")[2].equals(plain.split(",")[2]) : "raw hex unchanged";
        assert Math.abs(m.throttle(Arrays.copyOfRange(f, 5, 38)) - 100.0) < 1e-9;
        m.feed(throttleFrame(121, 0, 0)); // 2.36 V
        assert m.live.get("Throttle").equals("Throttle: 49.8 %") : m.live.get("Throttle");
        m.calibration = new ThrottleCal(0.64, 4.10, 0.80);
        m.feed(throttleFrame(Math.round(0.80f * 256 / 5), 0, 1500)); // engine running uses the idle point
        assert m.live.get("Throttle").equals("Throttle: 0.0 %") : m.live.get("Throttle");
        m.calibration = null;
        m.feed(f);
        assert m.live.get("Throttle").equals("Throttle: 31.3 %") : "null calibration keeps the standard formula";
    }

    // The ECU reports "no correction" as raw 0x80, seen in every open-loop and engine-off sample.
    private static void fuelTrims() {
        Meter m = new Meter();
        m.feed(trimFrame(0x80, 0x80));
        assert m.live.get("Short trim").equals("Short trim: 0.0 %") : m.live.get("Short trim");
        assert m.live.get("Long trim").equals("Long trim: 0.0 %");
        m.feed(trimFrame(0x86, 0x78));
        assert m.live.get("Short trim").equals("Short trim: 2.3 %");
        assert m.live.get("Long trim").equals("Long trim: -3.1 %");
    }

    private static void parser() {
        byte[] f = rpmFrame(5, 220);
        Meter m = new Meter();
        assert m.feed(Arrays.copyOf(f, 20)) == -1;
        assert m.feed(Arrays.copyOfRange(f, 20, 40)) == 1500;
        assert m.live.size() == 21 && m.rows.size() == 1;
        byte[] x = {85, 2, 2, 62, 2, 0, 100, 18, 52, 1, 5, 0, 0};
        for (int i = 0; i < 12; i++) x[12] -= x[i];
        m.feed(x);
        assert m.live.get("Fuel flow").endsWith("3.60 L/h") && m.rows.getLast().contains("0x1234,0x05");
        assert m.record(72, new byte[]{0, 0, 0, 100}) == -1 && m.live.get("Odometer").contains("10.0 km");
        f[39]++;
        assert m.feed(f) == -1 && m.rows.size() == 4;
    }

    private static void freshness() {
        assert new Meter().fresh("RPM", 0).equals("—");
        long wallAtReceipt = 1_800_000_000_000L;
        long[] w = {wallAtReceipt}, e = {5000};
        Meter m = new Meter(() -> w[0], () -> e[0]);
        assert m.feed(rpmFrame(0, 0)) == 0;
        assert m.fresh("RPM", e[0]).equals("RPM: 0");
        for (long wallJump : new long[]{86_400_000, -86_400_000}) {
            w[0] = wallAtReceipt + wallJump;
            assert m.fresh("RPM", e[0] + 1999).equals("RPM: 0");
            assert m.fresh("Speed", e[0] + 1999).equals("Speed: 0 km/h");
            assert m.fresh("Battery", e[0] + 1999).equals("Battery: 0.00 V");
            for (String key : new String[]{"RPM", "Speed", "Battery"}) assert m.fresh(key, e[0] + 2000).equals("—");
        }
        assert m.info().contains("RPM: 0;");
        assert m.info().contains("Received (unix ms): " + wallAtReceipt + "\n");
        assert m.rows.getLast().startsWith(wallAtReceipt + ",0x1,");
    }

    private static void scalarInfo() {
        Meter m = new Meter();
        assert m.info().contains("F1A1 · ECU powered hours: —");
        assert m.info().contains("0048 · Odometer: —");
        m.record(0xf1a1, new byte[]{0, 0, 14, 16});
        assert m.info().contains("F1A1 · ECU powered hours: 1.00 h");
        assert m.rows.getLast().endsWith(",0xf1a1,0x00000E10,\n");
        m.record(0xf1a1, new byte[]{-1, -1, -1, -1});
        assert m.info().contains("F1A1 · ECU powered hours: 1193046.47 h");
        m.record(0xf1a2, new byte[]{-1, -1});
        m.record(0xf421, new byte[]{(byte) 0x80, 0x01});
        m.record(0xf44d, new byte[]{0, 0});
        m.record(0x0048, new byte[]{-1, -1, -1, -1});
        assert m.info().contains("F1A2 · Ignition count: 65535");
        assert m.info().contains("F421 · Raw warning-lamp counter: 32769");
        assert m.info().contains("F44D · Raw warning-lamp counter: 0");
        assert m.info().contains("0048 · Odometer: 429496729.5 km");
        m.record(0xf1a1, new byte[3]);
        m.record(0xf1a2, new byte[1]);
        m.record(0xf421, new byte[1]);
        m.record(0xf44d, new byte[1]);
        m.record(0x0048, new byte[3]);
        assert m.info().contains("F1A1 · ECU powered hours: —");
        assert m.info().contains("F1A2 · Ignition count: —");
        assert m.info().contains("F421 · Raw warning-lamp counter: —");
        assert m.info().contains("F44D · Raw warning-lamp counter: —");
        assert m.info().contains("0048 · Odometer: —");
    }

    private static void identifiers() {
        Meter m = new Meter();
        String vin = "SYNTHETIC00000001";
        byte[] ascii = vin.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        m.record(0xf190, ascii);
        m.record(0xf197, new byte[]{0x00, 0x12, 0x34, 0x56});
        m.record(0xf194, new byte[]{(byte) 0x89, (byte) 0xab, (byte) 0xcd, (byte) 0xef});
        assert m.info().contains("F190 · VIN: " + vin);
        assert m.info().contains("F197 · Model code: 0x00123456");
        assert m.info().contains("F194 · ECU software ID: 0x89ABCDEF");
        m.record(0xf190, Arrays.copyOf(ascii, 16));
        m.record(0xf197, new byte[3]);
        m.record(0xf194, new byte[3]);
        assert !m.info().contains(vin) && m.info().contains("F190 · VIN: —");
        assert m.info().contains("F197 · Model code: —");
        assert m.info().contains("F194 · ECU software ID: —");
        ascii[0] = (byte) 0xff;
        m.record(0xf190, ascii);
        assert m.info().contains("F190 · VIN: —");
    }

    private static void researchInfo() {
        Meter m = new Meter();
        byte[] b = new byte[70];
        for (int i = 0; i < 35; i++) {
            b[2 * i] = (byte) 0x80;
            b[2 * i + 1] = (byte) i;
        }
        m.record(0xff62, b);
        m.record(0xff63, b);
        m.record(0xff65, b);
        Arrays.fill(b, 48, 52, (byte) 0xff);
        m.record(0xff67, b);
        assert m.info().contains("FF62 · Histogram: " + series(32768, 30));
        assert m.info().contains("FF63 · Counters: " + series(32768, 4));
        assert m.info().contains("FF65 · Start-temperature bins: " + series(32784, 12));
        assert m.info().contains("FF67 · Distance: 429496729.5 km");
        for (int id : new int[]{0xff62, 0xff63, 0xff65, 0xff67}) m.record(id, new byte[69]);
        assert m.info().contains("FF62 · Histogram: —");
        assert m.info().contains("FF63 · Counters: —");
        assert m.info().contains("FF65 · Start-temperature bins: —");
        assert m.info().contains("FF67 · Distance: —");
    }

    private static String series(int first, int count) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < count; i++) {
            if (i > 0) out.append(", ");
            out.append(first + i);
        }
        return out.append(']').toString();
    }

    private static void latestRecords() {
        Meter m = new Meter();
        byte[] data = {0x55};
        m.record(0xabcd, data);
        data[0] = 0x11;
        assert m.info().contains("ABCD · —") && m.info().contains("Raw: 0x55");
        m.record(0xabcd, data);
        String[] row = m.rows.getLast().split(",");
        assert m.info().contains("Received (unix ms): " + row[0]);
        assert m.info().contains("Raw: 0x11") && !m.info().contains("Raw: 0x55");
    }

    private static void rollover() {
        Meter m = new Meter();
        m.record(0xf1a2, new byte[]{0, 1});
        for (int i = 0; i < 10000; i++) m.record(0xabcd, new byte[]{0x00});
        assert m.rows.size() == 10000 && m.dropped == 1;
        assert m.rows.getFirst().endsWith(",0xabcd,0x00,\n");
        assert m.info().contains("F1A2 · Ignition count: 1");
    }

    private static void sinkRows() {
        long[] w = {1000}, e = {10};
        Meter m = new Meter(() -> w[0], () -> e[0]);
        List<String> received = new ArrayList<>();
        m.sink = (wallMs, elapsedMs, id, data, csv) -> {
            assert wallMs == w[0] && elapsedMs == e[0];
            assert csv.equals(m.rows.getLast()) && csv.endsWith("\n");
            assert csv.startsWith(wallMs + ",0x" + Integer.toHexString(id) + "," + Meter.hex(data) + ",");
            received.add(csv);
            data[0] = 0x11;
        };

        byte[] frame = rpmFrame(0, 0);
        m.feed(Arrays.copyOf(frame, 20));
        assert received.isEmpty();
        m.feed(Arrays.copyOfRange(frame, 20, frame.length));
        assert received.size() == 1 && received.get(0).contains(",RPM: 0;");
        frame[39]++;
        m.feed(frame);
        assert received.size() == 1;

        byte[] unknown = {85, 1, 18, 52, 1, 5, 0, 0};
        for (int i = 0; i < 7; i++) unknown[7] -= unknown[i];
        ++w[0]; ++e[0];
        m.feed(unknown);
        assert received.size() == 2 && received.get(1).equals("1001,0x1234,0x05,\n");
        assert m.info().contains("1234 · —\nReceived (unix ms): 1001\nRaw: 0x05\n");

        byte[] original = {0x55};
        for (int i = 0; i < 9999; i++) {
            ++w[0]; ++e[0];
            m.record(0xabcd, original);
        }
        assert original[0] == 0x55;
        assert received.size() == 10001 && m.rows.size() == 10000 && m.dropped == 1;
        assert new ArrayList<>(m.rows).equals(received.subList(1, received.size()));
    }

    private static void connectionReset() {
        Meter m = new Meter();
        byte[] frame = rpmFrame(0, 1);
        m.feed(rpmFrame(0, 0));
        m.record(0xabcd, new byte[]{0x12});
        m.feed(Arrays.copyOf(frame, 20));
        String export = m.rows.toString();
        assert new Meter().fresh("RPM", System.currentTimeMillis()).equals("—");
        m.clearLive();
        assert m.live.isEmpty() && m.seen.isEmpty() && m.buf.length == 0;
        assert m.fresh("RPM", System.currentTimeMillis()).equals("—");
        assert !m.info().contains("ABCD") && !m.info().contains("Received (unix ms)");
        assert m.feed(Arrays.copyOfRange(frame, 20, frame.length)) == -1;
        assert m.rows.toString().equals(export);
        assert m.feed(frame) == 1;
        assert m.info().contains("RPM: 1;") && !m.info().contains("ABCD");
    }

    private static void infoSplit() {
        Meter m = new Meter();
        m.record(0xf190, "SYNTHETIC00000001".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        m.record(0xf197, new byte[]{0x00, 0x12, 0x34, 0x56});
        m.record(0xabcd, new byte[]{1, 2});
        assert m.info().equals("Experimental bike information\n" + m.bikeInfo() + m.records());
        assert m.bikeInfo().contains("F190 · VIN:") && !m.bikeInfo().contains("ABCD");
        assert m.records().contains("ABCD") && !m.records().contains("F190");
    }
}
