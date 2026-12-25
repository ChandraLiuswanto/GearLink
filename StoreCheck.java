package local.gearlink;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CountDownLatch;

public class StoreCheck {
    static int n;
    static final String H = "unix_ms,record_id,raw_hex,experimental_readings\n";

    static void ok(boolean c, String what) { if (!c) throw new AssertionError(what); n++; }
    static void eq(Object a, Object b) { if (!String.valueOf(a).equals(String.valueOf(b))) throw new AssertionError(a + " != " + b); n++; }

    static final List<File> temps = new ArrayList<File>();

    static File tmp() throws IOException {
        File d = File.createTempFile("gearlink-store", "");
        if (!d.delete() || !d.mkdirs()) throw new IOException("tmp");
        temps.add(d);
        return d;
    }

    static void wipe(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) wipe(k);
        f.delete();
    }

    static Map<String, byte[]> unzip(byte[] zip) throws IOException {
        Map<String, byte[]> out = new LinkedHashMap<String, byte[]>();
        try (java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(new ByteArrayInputStream(zip))) {
            java.util.zip.ZipEntry e;
            byte[] buf = new byte[8192];
            while ((e = in.getNextEntry()) != null) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                int k;
                while ((k = in.read(buf)) > 0) b.write(buf, 0, k);
                out.put(e.getName(), b.toByteArray());
            }
        }
        return out;
    }

    static String utf(byte[] b) { return new String(b, StandardCharsets.UTF_8); }

    static final class Broken extends OutputStream {
        int left;
        Broken(int left) { this.left = left; }
        @Override public void write(int b) throws IOException { if (left-- <= 0) throw new IOException("destination failed"); }
    }

    static String row(long unix, int id, String raw, String fields) {
        return unix + ",0x" + Integer.toHexString(id) + "," + raw + "," + fields + "\n";
    }

    static List<String> lines(File dir, String stream) throws IOException {
        final List<String> out = new ArrayList<String>();
        TripStore.read(dir, stream, (ms, line) -> out.add(ms + "|" + line));
        return out;
    }

    static void waitSaved(TripStore s, long rows) throws InterruptedException {
        long until = System.nanoTime() + 5_000_000_000L;
        while (s.saved() < rows && System.nanoTime() < until) Thread.sleep(20);
    }

    public static void main(String[] x) throws Exception {
        long start = System.nanoTime();
        journal();
        exports();
        for (File t : temps) wipe(t);
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }

    static void journal() throws Exception {
        File root = tmp();
        // Startup snapshot replaced after open becomes durable at checkpoint; latest stored separately.
        TripStore a = TripStore.open(root, 1000, false, H, "");
        ok(new File(a.dir(), "active").exists(), "active marker while recording");
        ok(a.startup("first \"VIN\"\nline"), "startup accepted");
        ok(a.offer("ecu", 5, row(1005, 1, "00ff", "RPM: 0")), "offer");
        ok(a.offer("ecu", 5, row(1005, 0x48, "0a000000", "Odometer: 1.0 km")), "same elapsed");
        waitSaved(a, 2);
        eq(a.saved(), 2);
        a.finish(2500, "Stopped by user", true, "latest");
        ok(!new File(a.dir(), "active").exists(), "marker removed after seal");
        String bike = TripStore.bike(a.dir());
        ok(bike.contains("\"startup\":\"first \\\"VIN\\\"\\nline\""), "startup escaped " + bike);
        ok(bike.contains("\"latest\":\"latest\""), "latest stored " + bike);
        String meta = TripStore.metadata(a.dir());
        for (String k : new String[]{"\"version\":", "\"start_utc_ms\":1000", "\"duration_ms\":2500", "\"rows\":2", "\"gps\":false",
                "\"complete\":true", "\"reason\":\"Stopped by user\"", "\"units\":", "\"counts\":"})
            ok(meta.contains(k), k + " in " + meta);
        List<String> ecu = lines(a.dir(), "ecu");
        eq(ecu.size(), 2);
        ok(ecu.get(0).startsWith("5|1005,0x1,") && ecu.get(1).startsWith("5|1005,0x48,"), "scan order at identical elapsed");
        // Repeated finish is a no-op.
        a.finish(9999, "again", false, "other");
        eq(TripStore.metadata(a.dir()), meta);
        ok(!a.offer("ecu", 6, row(1, 1, "00", "")), "offer after finish rejected");

        // Unique dirs with the same start time.
        TripStore b = TripStore.open(root, 1000, true, H, "s");
        TripStore c = TripStore.open(root, 1000, true, H, "s");
        ok(!b.dir().equals(c.dir()), "unique dirs");
        b.finish(0, "x", true, null);
        c.finish(0, "x", true, null);
        ok(TripStore.bike(b.dir()).contains("\"latest\":null"), "null latest");

        // Interrupted: committed prefix survives a crash, recovery marks interrupted with first snapshot.
        File r2 = tmp();
        TripStore d = TripStore.open(r2, 7000, true, H, "");
        d.startup("first");
        for (int i = 0; i < 3; i++) d.offer("ecu", i * 14, row(7000 + i * 14, 1, "01", ""));
        d.offer("gps", 20, "7020,20,1.5,103.8,4.0,\n");
        d.offer("events", 0, "0,start,,\n");
        waitSaved(d, 3);
        Thread.sleep(1100);
        d.crash();
        try (FileOutputStream f = new FileOutputStream(new File(d.dir(), "journal"), true)) {
            f.write(new byte[]{0, 0, 0, 40, 0, 0, 0}); // partial frame beyond the committed offset
        }
        TripStore.recover(r2);
        ok(!new File(d.dir(), "active").exists(), "recover clears marker");
        String dm = TripStore.metadata(d.dir());
        ok(dm.contains("\"complete\":false") && dm.contains("\"reason\":\"interrupted\"") && dm.contains("\"rows\":3")
                && dm.contains("\"duration_ms\":28") && dm.contains("\"gps\":true"), dm);
        ok(TripStore.bike(d.dir()).contains("\"startup\":\"first\""), "first in interrupted recovery");
        eq(lines(d.dir(), "ecu").size(), 3);
        eq(lines(d.dir(), "gps"), Arrays.asList("20|7020,20,1.5,103.8,4.0,\n"));
        TripStore.recover(r2); // idempotent
        eq(TripStore.metadata(d.dir()), dm);

        // Corrupt length beyond the commit and a partial frame inside a claimed commit never over-read.
        File r3 = tmp();
        TripStore e = TripStore.open(r3, 8000, false, H, "");
        e.offer("ecu", 1, row(8001, 1, "01", ""));
        waitSaved(e, 1);
        e.crash();
        File j = new File(e.dir(), "journal");
        long good = j.length();
        try (DataOutputStream f = new DataOutputStream(new FileOutputStream(j, true))) {
            f.writeInt(Integer.MAX_VALUE); f.writeByte(0); f.writeLong(2); f.write(1);
        }
        try (Writer w = new OutputStreamWriter(new FileOutputStream(new File(e.dir(), "commit")), StandardCharsets.UTF_8)) {
            w.write(j.length() + 1000 + "\n");
        }
        eq(lines(e.dir(), "ecu").size(), 1);
        TripStore.recover(r3);
        eq(lines(e.dir(), "ecu").size(), 1);
        eq(j.length(), good);
        ok(TripStore.metadata(e.dir()).contains("\"rows\":1"), "rows after corrupt tail");

        // Unwritable root.
        File plain = new File(tmp(), "file");
        new FileOutputStream(plain).close();
        boolean threw = false;
        try { TripStore.open(plain, 1, false, H, ""); } catch (IOException ex) { threw = true; }
        ok(threw, "unwritable path throws");

        // Overflow rejects without blocking and exposes failure.
        File r4 = tmp();
        CountDownLatch gate = new CountDownLatch(1);
        TripStore f = TripStore.open(r4, 9000, false, H, "", 2, Long.MAX_VALUE, gate);
        long t0 = System.nanoTime();
        int accepted = 0;
        for (int i = 0; i < 10; i++) if (f.offer("ecu", i, row(9000 + i, 1, "01", ""))) accepted++;
        ok(System.nanoTime() - t0 < 1_000_000_000L, "offer never blocks");
        ok(accepted <= 3 && accepted >= 1, "bounded queue accepted " + accepted);
        ok(f.failed(), "overflow exposes failure");
        ok(!f.startup("late"), "startup false after failure");
        gate.countDown();
        f.finish(10, "Storage overload", false, null);
        String fm = TripStore.metadata(f.dir());
        ok(fm.contains("\"complete\":false") && fm.contains("\"rows\":" + f.saved()), fm);

        // Oversized startup snapshot is rejected without failure.
        TripStore g0 = TripStore.open(r4, 9500, false, H, "");
        char[] big = new char[TripStore.MAX_LINE + 1];
        Arrays.fill(big, 'a');
        ok(!g0.startup(new String(big)), "oversized startup rejected");
        g0.finish(1, "x", true, null);

        // Injected full disk: committed rows preserved, later rows rejected, completeness false.
        File r5 = tmp();
        TripStore g = TripStore.open(r5, 10000, false, H, "", 64, 300, null);
        for (int i = 0; i < 50; i++) g.offer("ecu", i, row(10000 + i, 1, "0102030405", "RPM: 1"));
        g.finish(50, "Stopped by user", true, null);
        ok(g.failed(), "full disk failure exposed");
        ok(!g.offer("ecu", 60, row(1, 1, "01", "")), "rejects after failure");
        String gm = TripStore.metadata(g.dir());
        ok(gm.contains("\"complete\":false"), gm);
        eq(lines(g.dir(), "ecu").size(), g.saved());
        ok(g.saved() < 50, "not all rows claimed saved");
    }

    static void exports() throws Exception {
        File root = tmp();
        TripStore t = TripStore.open(root, 2000, true, H, "Bike \"A\"");
        String r1 = row(2001, 1, "00ff", "RPM: 0;Speed: 0 km/h");
        String r2 = row(2016, 0x1234, "0102", "");
        t.offer("ecu", 1, r1);
        t.offer("gps", 3, "2003,3,1.234567,103.987654,5.0,\n"); // missing speed stays empty
        t.offer("events", 0, "0,start,,12.50\n");
        t.offer("ecu", 16, r2);
        t.offer("events", 16, "16,end,0,\n");
        t.finish(16, "Stopped \"by\" user", true, "Latest \"B\"");

        ByteArrayOutputStream csv = new ByteArrayOutputStream();
        TripStore.export(t.dir(), false, csv);
        eq(utf(csv.toByteArray()), H + r1 + r2);

        ByteArrayOutputStream zb = new ByteArrayOutputStream();
        TripStore.export(t.dir(), true, zb);
        Map<String, byte[]> z = unzip(zb.toByteArray());
        eq(z.keySet(), Arrays.asList("ecu.csv", "gps.csv", "events.csv", "timing.csv", "bike-info.json", "trip.json"));
        ok(Arrays.equals(z.get("ecu.csv"), csv.toByteArray()), "zip ecu identical to csv");
        eq(utf(z.get("gps.csv")), TripStore.GPS_HEADER + "2003,3,1.234567,103.987654,5.0,\n");
        eq(utf(z.get("events.csv")), TripStore.EVENTS_HEADER + "0,start,,12.50\n16,end,0,\n");
        eq(utf(z.get("timing.csv")), "row,elapsed_ms\n1,1\n2,16\n");
        eq(utf(z.get("bike-info.json")), TripStore.bike(t.dir()));
        ok(utf(z.get("bike-info.json")).contains("\"startup\":\"Bike \\\"A\\\"\""), utf(z.get("bike-info.json")));
        eq(utf(z.get("trip.json")), TripStore.metadata(t.dir()));
        ok(utf(z.get("trip.json")).contains("\"reason\":\"Stopped \\\"by\\\" user\""), "reason escaped");
        ok(utf(z.get("trip.json")).contains("\"counts\":{\"ecu\":2,\"gps\":1,\"events\":2}"), utf(z.get("trip.json")));

        // Empty trip with GPS off: every entry present with headers only.
        TripStore e = TripStore.open(root, 1000, false, H, "");
        e.finish(0, "Disconnected", true, null);
        ByteArrayOutputStream ec = new ByteArrayOutputStream();
        TripStore.export(e.dir(), false, ec);
        eq(utf(ec.toByteArray()), H);
        ByteArrayOutputStream ez = new ByteArrayOutputStream();
        TripStore.export(e.dir(), true, ez);
        Map<String, byte[]> ze = unzip(ez.toByteArray());
        eq(ze.size(), 6);
        eq(utf(ze.get("ecu.csv")), H);
        eq(utf(ze.get("gps.csv")), TripStore.GPS_HEADER);
        eq(utf(ze.get("events.csv")), TripStore.EVENTS_HEADER);
        eq(utf(ze.get("timing.csv")), TripStore.TIMING_HEADER);
        ok(utf(ze.get("bike-info.json")).contains("\"startup\":null"), "null startup");

        // Broken destination: export fails, trip intact.
        for (boolean zip : new boolean[]{false, true}) {
            boolean threw = false;
            try { TripStore.export(t.dir(), zip, new Broken(10)); } catch (IOException ex) { threw = true; }
            ok(threw, "broken output throws zip=" + zip);
        }
        eq(lines(t.dir(), "ecu").size(), 2);
        ByteArrayOutputStream again = new ByteArrayOutputStream();
        TripStore.export(t.dir(), false, again);
        ok(Arrays.equals(again.toByteArray(), csv.toByteArray()), "trip intact after failed export");

        // Newest first, then delete only the explicit trip.
        TripStore late = TripStore.open(root, 3000, false, H, "");
        late.finish(0, "x", true, null);
        List<File> all = TripStore.list(root);
        eq(all, Arrays.asList(late.dir(), t.dir(), e.dir()));
        File stray = new File(root, "notes");
        stray.mkdir();
        new FileOutputStream(new File(stray, "keep")).close();
        eq(TripStore.list(root).size(), 3);
        for (File bad : new File[]{root, stray, new File(root, "trip-9")}) {
            boolean threw = false;
            try { TripStore.delete(bad); } catch (IOException ex) { threw = true; }
            ok(threw && (!bad.exists() || bad.isDirectory()), "refuses non-trip " + bad.getName());
        }
        ok(new File(stray, "keep").exists(), "stray untouched");
        TripStore.delete(e.dir());
        ok(!e.dir().exists(), "deleted trip gone");
        eq(TripStore.list(root), Arrays.asList(late.dir(), t.dir()));
        eq(lines(t.dir(), "ecu").size(), 2);
        eq(TripStore.list(new File(root, "missing")).size(), 0);
    }
}
