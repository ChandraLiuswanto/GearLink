package local.gearlink;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.function.Function;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Private on-disk trip: one writer thread appends length-framed records to a journal,
 * fsyncs and atomically publishes the committed offset at least every second.
 */
public final class TripStore {
    static final int VERSION = 1;
    static final int MAX_LINE = 64 * 1024;
    static final int CAPACITY = 4096;
    static final long CHECKPOINT_NS = 500_000_000L;
    static final String GPS_HEADER = "unix_ms,elapsed_ms,latitude,longitude,accuracy_m,speed_kmh\n";
    static final String EVENTS_HEADER = "elapsed_ms,event,speed_kmh,battery_v\n";
    static final String TIMING_HEADER = "row,elapsed_ms\n";
    static final String[] STREAMS = {"ecu", "gps", "events"};
    /** v0.7: saved TripStats.Summary text, and the marker of an automatically started trip. */
    static final String SUMMARY = "summary", AUTO = "auto";
    /** Bike key the trip was armed for; distinct from BIKE ("bike-info.json", the bike's info snapshot). */
    static final String BIKE_KEY = "bike-key";
    private static final int FRAME = 4 + 1 + 8;
    private static final String JOURNAL = "journal", COMMIT = "commit", ACTIVE = "active", START = "start",
            HEADER = "header", STARTUP = "startup", BIKE = "bike-info.json", TRIP = "trip.json";

    private static final class Item {
        final int stream; final long ms; final byte[] data;
        Item(int stream, long ms, byte[] data) { this.stream = stream; this.ms = ms; this.data = data; }
    }
    private static final Item END = new Item(-1, 0, null);

    private final File dir;
    private final ArrayBlockingQueue<Item> queue;
    private final long limit;
    private final CountDownLatch gate;
    private final Thread writer;
    private volatile boolean failed, finished, dead;
    private volatile long saved;
    private volatile String pendingStartup;
    private FileOutputStream fos;

    private TripStore(File dir, int capacity, long limit, CountDownLatch gate) {
        this.dir = dir;
        this.queue = new ArrayBlockingQueue<Item>(capacity);
        this.limit = limit;
        this.gate = gate;
        this.writer = new Thread(this::run, "GearLink trip writer");
        writer.setDaemon(true);
    }

    public static TripStore open(File root, long utc, boolean gps, String header, String startupInfo) throws IOException {
        return open(root, utc, gps, header, startupInfo, CAPACITY, Long.MAX_VALUE, null);
    }

    /** Test seam: queue capacity, injected journal byte limit and writer start gate. */
    static TripStore open(File root, long utc, boolean gps, String header, String startupInfo,
                          int capacity, long limit, CountDownLatch gate) throws IOException {
        if (!root.isDirectory() && !root.mkdirs()) throw new IOException("Cannot create trip storage");
        File dir = null;
        for (int i = 0; i < 1000 && dir == null; i++) {
            File d = new File(root, "trip-" + utc + (i == 0 ? "" : "-" + i));
            if (d.mkdir()) dir = d;
        }
        if (dir == null) throw new IOException("Cannot create trip directory");
        atomic(new File(dir, START), utc + "\n" + gps + "\n");
        atomic(new File(dir, HEADER), header == null ? "" : header);
        atomic(new File(dir, STARTUP), startupInfo == null ? "" : startupInfo);
        atomic(new File(dir, COMMIT), "0\n");
        atomic(new File(dir, ACTIVE), "");
        TripStore s = new TripStore(dir, capacity, limit, gate);
        s.fos = new FileOutputStream(new File(dir, JOURNAL), true);
        s.writer.start();
        return s;
    }

    public File dir() { return dir; }

    /** Writes the trip summary (TripStats.Summary.save) once the trip is sealed. */
    void summary(String text) throws IOException { atomic(new File(dir, SUMMARY), text == null ? "" : text); }

    /** Marks this trip as started automatically. */
    void markAuto() throws IOException { atomic(new File(dir, AUTO), "auto\n"); }

    /** The saved summary text, or null for old trips and unreadable files. */
    static String summaryOf(File dir) {
        File f = new File(dir, SUMMARY);
        if (!f.isFile()) return null;
        try { return text(f); } catch (IOException e) { return null; }
    }

    static boolean auto(File dir) { return new File(dir, AUTO).isFile(); }

    /** Records the bike key this trip was armed for. */
    void markBike(String key) throws IOException {
        if (key != null && !key.trim().isEmpty()) atomic(new File(dir, BIKE_KEY), key.trim() + "\n");
    }

    /** The bike key the trip was armed for, or null when unknown (older trips, unreadable file). */
    static String bikeOf(File dir) {
        File f = new File(dir, BIKE_KEY);
        if (!f.isFile()) return null;
        try {
            String k = text(f).trim();
            return k.isEmpty() ? null : k;
        } catch (IOException e) { return null; }
    }

    /** Replays the committed 0x1 rows through TripStats with the standard throttle formula. */
    static TripStats stats(File dir) throws IOException { return stats(dir, null); }

    /** Replays the committed 0x1 rows through TripStats, using the bike's calibration when one is given. */
    static TripStats stats(File dir, ThrottleCal cal) throws IOException {
        TripStats t = new TripStats();
        double[] fuel = {Double.NaN};
        long[] fuelAt = {-1};
        read(dir, "ecu", (ms, line) -> {
            String[] p = line.split(",", 4);
            if (p.length < 3 || !p[1].startsWith("0x") || !p[2].startsWith("0x")) return;
            int id;
            byte[] d;
            try { id = Integer.parseInt(p[1].substring(2), 16); d = unhex(p[2].substring(2)); }
            catch (RuntimeException e) { return; }
            if (id == 0x23e && d.length >= 2) { fuel[0] = Meter.word(d, 0) * .036; fuelAt[0] = ms; }
            else if (id == 1 && d.length >= 33) {
                boolean fresh = fuelAt[0] >= 0 && ms >= fuelAt[0] && ms - fuelAt[0] < Meter.FRESH_MS;
                Meter.sample(t, ms, d, Meter.throttle(d, cal), fresh ? fuel[0] : Double.NaN);
            }
        });
        return t;
    }

    private static byte[] unhex(String h) {
        if (h.length() % 2 != 0) throw new IllegalArgumentException("odd hex");
        byte[] out = new byte[h.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(h.charAt(2 * i), 16), lo = Character.digit(h.charAt(2 * i + 1), 16);
            if (hi < 0 || lo < 0) throw new IllegalArgumentException("hex");
            out[i] = (byte) (hi * 16 + lo);
        }
        return out;
    }

    /** A sealed auto trip without a summary: deleted under 0.5 km, otherwise its replayed summary is written. */
    static void settle(File dir) throws IOException { settle(dir, null, null); }

    /** As settle(dir), replaying with the trip's bike calibration and reporting a kept trip's health line. */
    static void settle(File dir, Function<String, ThrottleCal> cals, BiConsumer<String, HealthLog.Entry> health) throws IOException {
        if (!isTrip(dir) || !auto(dir) || summaryOf(dir) != null || new File(dir, ACTIVE).exists()) return;
        String bike = bikeOf(dir);
        TripStats t = stats(dir, bike != null && cals != null ? cals.apply(bike) : null);
        if (!AutoTrip.keep(true, t.distanceKm())) { delete(dir); return; }
        long utc = 0;
        try { utc = Long.parseLong(text(new File(dir, START)).split("\n")[0].trim()); } catch (RuntimeException ignored) { }
        long[] last = {0};
        scan(dir, -1, committed(dir), (stream, ms, line) -> { if (ms > last[0]) last[0] = ms; });
        TripStats.Summary s = t.summary(utc, true, last[0]);
        s.bike = bike;
        atomic(new File(dir, SUMMARY), s.save());
        if (bike != null && health != null) health.accept(bike, Session.health(s));
    }
    public long saved() { return saved; }
    public boolean failed() { return failed; }
    int pending() { return queue.size(); }

    public boolean startup(String info) {
        if (failed || finished || info == null) return false;
        if (info.length() > MAX_LINE) return false;
        pendingStartup = info;
        return true;
    }

    public boolean offer(String stream, long ms, String line) {
        if (failed || finished || line == null) return false;
        int code = code(stream);
        if (code < 0) return false;
        byte[] data = line.getBytes(StandardCharsets.UTF_8);
        if (data.length > MAX_LINE) { failed = true; return false; }
        if (!queue.offer(new Item(code, ms, data))) { failed = true; return false; }
        return true;
    }

    public void finish(long ms, String reason, boolean complete, String latestInfo) throws IOException {
        synchronized (this) {
            if (finished) return;
            finished = true;
        }
        boolean interrupted = false;
        while (true) {
            try { queue.put(END); break; } catch (InterruptedException e) { interrupted = true; }
        }
        while (true) {
            try { writer.join(); break; } catch (InterruptedException e) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
        long offset = committed(dir);
        truncate(new File(dir, JOURNAL), offset);
        long[] counts = new long[3];
        scan(dir, -1, offset, (stream, ms2, line) -> counts[stream]++);
        atomic(new File(dir, BIKE), bikeJson(text(new File(dir, STARTUP)), latestInfo));
        atomic(new File(dir, TRIP), meta(dir, ms, counts, complete && !failed, reason));
        if (!new File(dir, ACTIVE).delete()) throw new IOException("Cannot seal trip");
    }

    /** Test seam: simulate process death without draining or a final checkpoint. */
    void crash() throws InterruptedException {
        finished = true;
        dead = true;
        writer.interrupt();
        writer.join();
    }

    private void run() {
        long written = 0, committedBytes = 0, rows = 0;
        String durableStartup = null;
        boolean broken = false, salvaged = false;
        BufferedOutputStream out = new BufferedOutputStream(fos, 64 * 1024);
        DataOutputStream data = new DataOutputStream(out);
        long next = System.nanoTime() + CHECKPOINT_NS;
        try {
            if (gate != null) gate.await();
            while (true) {
                Item item = queue.poll(Math.max(0, next - System.nanoTime()), TimeUnit.NANOSECONDS);
                if (dead) return;
                boolean end = item == END;
                if (item != null && !end && !broken) {
                    try {
                        long size = FRAME + item.data.length;
                        if (written + size > limit) throw new IOException("No space left on device");
                        data.writeInt(item.data.length);
                        data.writeByte(item.stream);
                        data.writeLong(item.ms);
                        data.write(item.data);
                        written += size;
                        if (item.stream == 0) rows++;
                    } catch (IOException e) {
                        broken = true;
                        failed = true;
                    }
                }
                // Checkpoint on schedule even while the queue stays busy, on finish, and once after a write failure.
                if (!salvaged && (committedBytes < written || pendingStartup != durableStartup || end)) {
                    if (broken || end || System.nanoTime() - next >= 0) {
                        salvaged = broken;
                        String s = pendingStartup;
                        try {
                            checkpoint(out, written, s == durableStartup ? null : s);
                            durableStartup = s;
                            saved = rows;
                        } catch (IOException e) {
                            broken = true;
                            failed = true;
                        }
                        committedBytes = written;
                    }
                }
                if (System.nanoTime() - next >= 0) next = System.nanoTime() + CHECKPOINT_NS;
                if (end) return;
            }
        } catch (InterruptedException e) {
            // crash simulation: no final checkpoint
        } finally {
            try { fos.close(); } catch (IOException ignored) { }
        }
    }

    private void checkpoint(BufferedOutputStream out, long offset, String startup) throws IOException {
        out.flush();
        fos.getFD().sync();
        if (startup != null) atomic(new File(dir, STARTUP), startup);
        atomic(new File(dir, COMMIT), offset + "\n");
    }

    /** Cold start only: seal every trip still marked active as interrupted. */
    public static void recover(File root) throws IOException { recover(root, null, null); }

    public static void recover(File root, Function<String, ThrottleCal> cals, BiConsumer<String, HealthLog.Entry> health) throws IOException {
        File[] dirs = root.listFiles();
        if (dirs == null) return;
        for (File dir : dirs) {
            if (!isTrip(dir) || !new File(dir, ACTIVE).exists()) continue;
            if (!new File(dir, TRIP).exists()) {
                long offset = valid(dir);
                truncate(new File(dir, JOURNAL), offset);
                atomic(new File(dir, COMMIT), offset + "\n");
                long[] counts = new long[3];
                long[] last = {0};
                scan(dir, -1, offset, (stream, ms, line) -> { counts[stream]++; if (ms > last[0]) last[0] = ms; });
                atomic(new File(dir, BIKE), bikeJson(text(new File(dir, STARTUP)), null));
                atomic(new File(dir, TRIP), meta(dir, last[0], counts, false, "interrupted"));
            }
            if (!new File(dir, ACTIVE).delete()) throw new IOException("Cannot recover trip");
        }
        // Interrupted auto trips (and any sealed before their summary was written) get the 0.5 km rule.
        for (File dir : dirs) {
            try { settle(dir, cals, health); } catch (IOException | RuntimeException ignored) { }
        }
    }

    /** Trip directories, newest start first. */
    public static List<File> list(File root) {
        List<File> out = new ArrayList<File>();
        File[] dirs = root.listFiles();
        if (dirs != null) for (File d : dirs) if (isTrip(d)) out.add(d);
        Collections.sort(out, (a, b) -> {
            long[] x = order(a), y = order(b);
            int c = Long.compare(y[0], x[0]);
            return c != 0 ? c : Long.compare(y[1], x[1]);
        });
        return out;
    }

    private static long[] order(File dir) {
        String[] p = dir.getName().substring(5).split("-");
        try { return new long[]{Long.parseLong(p[0]), p.length > 1 ? Long.parseLong(p[1]) : 0}; }
        catch (NumberFormatException e) { return new long[]{0, 0}; }
    }

    /** Deletes one sealed trip directory and only its own files. */
    public static void delete(File dir) throws IOException {
        if (!isTrip(dir)) throw new IOException("Not a trip");
        if (new File(dir, ACTIVE).exists()) throw new IOException("Trip is still recording");
        Set<String> own = new HashSet<String>(Arrays.asList(JOURNAL, COMMIT, START, HEADER, STARTUP, BIKE, TRIP, SUMMARY, AUTO, BIKE_KEY));
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) {
            String name = f.getName();
            boolean mine = own.contains(name) || name.endsWith(".tmp") && own.contains(name.substring(0, name.length() - 4));
            if (mine && f.isFile() && !f.delete()) throw new IOException("Cannot delete trip");
        }
        if (!dir.delete()) throw new IOException("Cannot delete trip");
    }

    /** Streams the committed trip as CSV or ZIP to a caller-owned stream; the trip is never modified. */
    public static void export(File dir, boolean zip, OutputStream out) throws IOException {
        if (!isTrip(dir)) throw new IOException("Not a trip");
        if (!zip) {
            BufferedOutputStream b = new BufferedOutputStream(new Shield(out), 64 * 1024);
            ecu(dir, b);
            b.flush();
            return;
        }
        ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(new Shield(out), 64 * 1024), StandardCharsets.UTF_8);
        z.putNextEntry(new ZipEntry("ecu.csv"));
        ecu(dir, z);
        z.closeEntry();
        stream(z, "gps.csv", GPS_HEADER, dir, 1);
        stream(z, "events.csv", EVENTS_HEADER, dir, 2);
        z.putNextEntry(new ZipEntry("timing.csv"));
        z.write(TIMING_HEADER.getBytes(StandardCharsets.UTF_8));
        long[] row = {0};
        scan(dir, 0, committed(dir), (s, ms, line) -> z.write(((++row[0]) + "," + ms + "\n").getBytes(StandardCharsets.UTF_8)));
        z.closeEntry();
        entry(z, "bike-info.json", bike(dir));
        entry(z, "trip.json", metadata(dir));
        z.finish();
        z.flush();
    }

    /** The single ECU writer shared by the standalone CSV and the ZIP's ecu.csv. */
    private static void ecu(File dir, OutputStream out) throws IOException {
        String header = text(new File(dir, HEADER));
        out.write((header == null ? "" : header).getBytes(StandardCharsets.UTF_8));
        scan(dir, 0, committed(dir), (s, ms, line) -> out.write(line.getBytes(StandardCharsets.UTF_8)));
    }

    private static void stream(ZipOutputStream z, String name, String header, File dir, int code) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(header.getBytes(StandardCharsets.UTF_8));
        scan(dir, code, committed(dir), (s, ms, line) -> z.write(line.getBytes(StandardCharsets.UTF_8)));
        z.closeEntry();
    }

    private static void entry(ZipOutputStream z, String name, String text) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(text.getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
    }

    /** Keeps the caller's stream open; the file picker owns closing it. */
    private static final class Shield extends FilterOutputStream {
        Shield(OutputStream out) { super(out); }
        @Override public void write(byte[] b, int off, int len) throws IOException { out.write(b, off, len); }
        @Override public void close() throws IOException { flush(); }
    }

    public static String metadata(File dir) throws IOException {
        File f = new File(dir, TRIP);
        if (f.exists()) return text(f);
        long offset = committed(dir);
        long[] counts = new long[3];
        long[] last = {0};
        scan(dir, -1, offset, (stream, ms, line) -> { counts[stream]++; if (ms > last[0]) last[0] = ms; });
        return meta(dir, last[0], counts, false, "recording");
    }

    public static String bike(File dir) throws IOException {
        File f = new File(dir, BIKE);
        if (f.exists()) return text(f);
        return bikeJson(text(new File(dir, STARTUP)), null);
    }

    public static void read(File dir, String stream, BiConsumer<Long, String> each) throws IOException {
        int code = code(stream);
        if (code < 0) throw new IOException("Unknown stream");
        scan(dir, code, committed(dir), (s, ms, line) -> each.accept(ms, line));
    }

    // ---- journal reading ----

    private interface Frame { void accept(int stream, long ms, String line) throws IOException; }

    /** Reads whole frames up to the committed offset; stops at the first partial or corrupt frame. */
    private static long scan(File dir, int only, long offset, Frame each) throws IOException {
        File j = new File(dir, JOURNAL);
        long end = Math.min(offset, j.length());
        long pos = 0;
        if (end <= 0) return 0;
        byte[] buf = new byte[256];
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(j), 64 * 1024))) {
            while (end - pos >= FRAME) {
                int len = in.readInt();
                int stream = in.readByte();
                long ms = in.readLong();
                if (len < 0 || len > MAX_LINE || stream < 0 || stream > 2 || len > end - pos - FRAME) break;
                if (only >= 0 && stream != only) {
                    long left = len;
                    while (left > 0) { long k = in.skip(left); if (k <= 0) throw new EOFException(); left -= k; }
                } else {
                    if (buf.length < len) buf = new byte[Math.max(len, buf.length * 2)];
                    in.readFully(buf, 0, len);
                    each.accept(stream, ms, new String(buf, 0, len, StandardCharsets.UTF_8));
                }
                pos += FRAME + len;
            }
        }
        return pos;
    }

    private static long valid(File dir) throws IOException {
        return scan(dir, 3, committed(dir), (s, ms, line) -> { });
    }

    private static long committed(File dir) throws IOException {
        File f = new File(dir, COMMIT);
        if (!f.exists()) return 0;
        try {
            long v = Long.parseLong(text(f).trim());
            return v < 0 ? 0 : v;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    // ---- files and JSON ----

    static boolean isTrip(File dir) {
        return dir != null && dir.isDirectory() && dir.getName().matches("trip-\\d+(-\\d+)?") && new File(dir, START).isFile();
    }

    private static int code(String stream) {
        for (int i = 0; i < STREAMS.length; i++) if (STREAMS[i].equals(stream)) return i;
        return -1;
    }

    private static void truncate(File f, long length) throws IOException {
        if (f.length() <= length) return;
        try (RandomAccessFile r = new RandomAccessFile(f, "rw")) { r.setLength(length); r.getFD().sync(); }
    }

    static void atomic(File f, String text) throws IOException {
        File t = new File(f.getParentFile(), f.getName() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(t)) {
            o.write(text.getBytes(StandardCharsets.UTF_8));
            o.getFD().sync();
        }
        Files.move(t.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    static String text(File f) throws IOException {
        if (!f.exists()) return null;
        if (f.length() > 4L * MAX_LINE) throw new IOException("Unexpected file size");
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static String meta(File dir, long duration, long[] counts, boolean complete, String reason) throws IOException {
        String[] start = String.valueOf(text(new File(dir, START))).split("\n");
        long utc = 0;
        boolean gps = false;
        try { utc = Long.parseLong(start[0].trim()); gps = start.length > 1 && Boolean.parseBoolean(start[1].trim()); }
        catch (NumberFormatException ignored) { }
        return "{\"version\":" + VERSION + ",\"start_utc_ms\":" + utc + ",\"duration_ms\":" + Math.max(0, duration)
                + ",\"rows\":" + counts[0] + ",\"gps\":" + gps + ",\"complete\":" + complete
                + ",\"reason\":" + quote(reason)
                + ",\"units\":{\"unix_ms\":\"ms since 1970-01-01 UTC\",\"elapsed_ms\":\"ms since trip start\",\"latitude\":\"degrees\","
                + "\"longitude\":\"degrees\",\"accuracy_m\":\"m\",\"speed_kmh\":\"km/h\",\"battery_v\":\"V\"}"
                + ",\"counts\":{\"ecu\":" + counts[0] + ",\"gps\":" + counts[1] + ",\"events\":" + counts[2] + "}}\n";
    }

    private static String bikeJson(String startup, String latest) {
        return "{\"version\":" + VERSION + ",\"startup\":" + quote(startup == null || startup.isEmpty() ? null : startup)
                + ",\"latest\":" + quote(latest) + "}\n";
    }

    static String quote(String s) {
        if (s == null) return "null";
        StringBuilder b = new StringBuilder(s.length() + 2).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.append('"').toString();
    }
}
