package local.gearlink;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;

/** Drives the production Session with fake clocks, transport, history and disk. */
public class SessionCheck {
    static int n;
    static final String BIKE = "00:11:22:33:44:55", OTHER = "66:77:88:99:AA:BB";

    static void ok(boolean c, String what) { if (!c) throw new AssertionError(what); n++; }
    static void eq(Object a, Object b) { if (!String.valueOf(a).equals(String.valueOf(b))) throw new AssertionError(a + " != " + b); n++; }

    static final List<File> temps = new ArrayList<File>();

    static File tmp() throws IOException {
        File d = File.createTempFile("gearlink-session", "");
        if (!d.delete() || !d.mkdirs()) throw new IOException("tmp");
        temps.add(d);
        return d;
    }

    static void wipe(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) wipe(k);
        f.delete();
    }

    /** Builds one checksummed telemetry frame carrying a single record. */
    static byte[] frame(int id, byte[] data) {
        byte[] f = new byte[2 + 3 + data.length + 2];
        f[0] = 85; f[1] = 1; f[2] = (byte) (id >> 8); f[3] = (byte) id; f[4] = (byte) data.length;
        System.arraycopy(data, 0, f, 5, data.length);
        for (int i = 0; i < f.length - 1; i++) f[f.length - 1] -= f[i];
        return f;
    }

    static byte[] engine(int rpm, int speed, int voltByte, int throttle) {
        byte[] d = new byte[33];
        d[0] = (byte) (rpm >> 8); d[1] = (byte) rpm; d[2] = (byte) speed; d[6] = (byte) voltByte; d[8] = (byte) throttle;
        return d;
    }

    static byte[] odo(long tenths) {
        return new byte[]{(byte) (tenths >> 24), (byte) (tenths >> 16), (byte) (tenths >> 8), (byte) tenths};
    }

    static final class Transport implements Session.Transport {
        final List<Object> links = new ArrayList<Object>(), closed = new ArrayList<Object>();
        final Map<Object, Object> cccds = new HashMap<Object, Object>();
        boolean fail, denied, missing, enableFails;
        int discovers, enables;
        public Object connect(String key) {
            if (denied) throw new SecurityException("denied");
            if (fail) return null;
            Object link = new Object();
            links.add(link);
            cccds.put(link, new Object());
            return link;
        }
        public boolean discover(Object link) { discovers++; return true; }
        public Object descriptor(Object link) { return missing ? null : cccds.get(link); }
        public boolean enable(Object link, Object cccd) { enables++; return !enableFails; }
        public void close(Object link) { closed.add(link); }
        Object last() { return links.get(links.size() - 1); }
    }

    static final class Host implements Session.Host {
        int changes, started, idle;
        int trip = -1;
        boolean gps;
        String reason;
        public void changed() { changes++; }
        public void recording(int trip, boolean gps) { started++; this.trip = trip; this.gps = gps; }
        public void idle(String reason) { idle++; this.reason = reason; }
    }

    static final class Rig {
        final long[] wall = {1_800_000_000_000L}, elapsed = {10_000};
        final Transport transport = new Transport();
        final Host host = new Host();
        final List<List<String>> saves = new ArrayList<List<String>>();
        boolean saveFails, diskFails;
        final File root;
        final Deque<Runnable> queued = new ArrayDeque<Runnable>();
        boolean queueIo;
        Session.Disk disk;
        final Session s;

        Rig() throws IOException {
            root = tmp();
            disk = (utc, gps, header, startup) -> {
                if (diskFails) throw new IOException("full");
                return TripStore.open(root, utc, gps, header, startup);
            };
            Executor io = r -> { if (queueIo) queued.add(r); else r.run(); };
            s = new Session(() -> wall[0], () -> elapsed[0], transport,
                    keys -> { saves.add(keys); return !saveFails; },
                    (utc, gps, header, startup) -> disk.open(utc, gps, header, startup),
                    io, Runnable::run, host, new Recent(new ArrayList<String>()));
            s.access(Dashboard.Access.READY, Arrays.asList(BIKE, OTHER));
        }

        void advance(long ms) { wall[0] += ms; elapsed[0] += ms; }
        void drain() { while (!queued.isEmpty()) queued.poll().run(); }

        Object subscribe(String key) {
            s.connect(key);
            Object link = transport.last();
            s.connection(link, true, true, 0);
            s.services(link, true, 0);
            s.descriptor(link, transport.cccds.get(link), true, 0);
            return link;
        }

        void feed(Object link, int id, byte[] data) { s.data(link, frame(id, data)); }
    }

    static List<String> lines(File dir, String stream) throws IOException {
        final List<String> out = new ArrayList<String>();
        TripStore.read(dir, stream, (ms, line) -> out.add(ms + "|" + line));
        return out;
    }

    public static void main(String[] x) throws Exception {
        long start = System.nanoTime();
        connection();
        staleCallbacks();
        accessLoss();
        duplicatesAndExpiry();
        rollingExport();
        tripFresh();
        tripAttached();
        finishOnce();
        overload();
        storageFailure();
        gps();
        gpsPolicy();
        pendingStart();
        notices();
        clocks();
        endToEnd();
        for (File t : temps) wipe(t);
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }

    static void connection() throws Exception {
        Rig r = new Rig();
        ok(r.s.connect(BIKE), "connect accepted");
        Object link = r.transport.last();
        ok(!r.s.subscribed() && r.s.connecting(), "connecting");
        r.s.connection(link, true, true, 0);
        eq(r.transport.discovers, 1);
        r.s.services(link, true, 0);
        eq(r.transport.enables, 1);
        eq(r.saves.size(), 0);
        r.s.descriptor(link, r.transport.cccds.get(link), true, 0);
        ok(r.s.subscribed(), "subscribed after matching CCCD");
        eq(r.s.recent.keys(), Arrays.asList(BIKE));
        eq(r.saves, Arrays.asList(Arrays.asList(BIKE)));
        r.feed(link, 1, engine(1500, 20, 191, 64));
        eq(r.s.packets(), 1);
        eq(r.s.reading("RPM"), "1500");
        r.s.disconnect("Disconnected. Reconnect when ready.");
        ok(r.transport.closed.contains(link), "closed");
        eq(r.s.reading("RPM"), "—");
        eq(r.s.message(), "Disconnected. Reconnect when ready.");

        // Failed subscription never promotes a device.
        Rig f = new Rig();
        f.s.connect(OTHER);
        Object l2 = f.transport.last();
        f.s.connection(l2, true, true, 0);
        f.s.services(l2, true, 0);
        f.s.descriptor(l2, f.transport.cccds.get(l2), false, 133);
        ok(!f.s.subscribed() && f.s.recent.keys().isEmpty() && f.saves.isEmpty(), "failed CCCD not promoted");
        eq(f.s.message(), "Subscription failed · GATT 133");
        ok(f.transport.closed.contains(l2), "failed link closed");

        // Failed connect, denied permission, missing service and failed write.
        Rig c = new Rig();
        c.transport.fail = true;
        c.s.connect(BIKE);
        ok(!c.s.connecting() && c.s.message().startsWith("Connection unavailable"), c.s.message());
        c.transport.fail = false;
        c.transport.denied = true;
        c.s.connect(BIKE);
        eq(c.s.message(), "Nearby devices permission required.");
        c.transport.denied = false;
        c.transport.missing = true;
        c.s.connect(BIKE);
        Object l3 = c.transport.last();
        c.s.connection(l3, true, true, 0);
        c.s.services(l3, true, 0);
        ok(c.s.message().startsWith("Expected telemetry service not found"), c.s.message());
        c.transport.missing = false;
        c.transport.enableFails = true;
        c.s.connect(BIKE);
        Object l4 = c.transport.last();
        c.s.connection(l4, true, true, 0);
        c.s.services(l4, true, 0);
        eq(c.s.message(), "Cannot subscribe. Retry connection.");
        ok(c.s.recent.keys().isEmpty(), "never promoted");

        // History save failure is reported but the link stays.
        Rig h = new Rig();
        h.saveFails = true;
        h.subscribe(BIKE);
        ok(h.s.subscribed(), "still subscribed");
        eq(h.s.message(), "Could not save remembered devices. Try again.");
    }

    static void staleCallbacks() throws Exception {
        Rig r = new Rig();
        Object old = r.subscribe(BIKE);
        r.s.disconnect("Disconnected. Reconnect when ready.");
        r.s.connect(BIKE);
        Object now = r.transport.last();
        // Old link events and old descriptors must not mutate the new connection.
        r.s.connection(old, false, false, 8);
        ok(r.s.connecting(), "old disconnect ignored");
        r.s.connection(now, true, true, 0);
        r.s.services(now, true, 0);
        r.s.descriptor(old, r.transport.cccds.get(old), true, 0);
        ok(!r.s.subscribed(), "old link descriptor ignored");
        r.s.descriptor(now, r.transport.cccds.get(old), true, 0);
        ok(!r.s.subscribed(), "old descriptor on new link ignored");
        r.feed(old, 1, engine(900, 1, 1, 1));
        eq(r.s.packets(), 0);
        r.s.descriptor(now, r.transport.cccds.get(now), true, 0);
        ok(r.s.subscribed(), "matching subscription");
        r.feed(old, 1, engine(900, 1, 1, 1));
        eq(r.s.packets(), 0);
        r.feed(now, 1, engine(900, 1, 1, 1));
        eq(r.s.packets(), 1);
        // A late duplicate success does not save history again.
        int saves = r.saves.size();
        r.s.descriptor(now, r.transport.cccds.get(now), true, 0);
        eq(r.saves.size(), saves);
        // Data before subscription is ignored.
        Rig p = new Rig();
        p.s.connect(BIKE);
        Object pl = p.transport.last();
        p.feed(pl, 1, engine(900, 1, 1, 1));
        eq(p.s.packets(), 0);
    }

    static void accessLoss() throws Exception {
        String[][] cases = {
                {"PERMISSION", "Nearby devices permission required."},
                {"BLUETOOTH", "Bluetooth is off."},
                {"READY", "This bike is no longer paired. Pair it in Android to reconnect."}};
        for (String[] c : cases) {
            Rig r = new Rig();
            Object link = r.subscribe(BIKE);
            ok(r.s.startTrip(BIKE, false), "trip");
            r.feed(link, 1, engine(1200, 5, 191, 20));
            Dashboard.Access a = Dashboard.Access.valueOf(c[0]);
            ok(r.s.access(a, a == Dashboard.Access.READY ? Arrays.asList(OTHER) : Collections.<String>emptyList()), "changed");
            eq(r.s.message(), c[1]);
            ok(!r.s.recording() && r.transport.closed.contains(link), "stopped " + c[0]);
            File dir = r.s.lastTrip();
            ok(TripStore.metadata(dir).contains("\"reason\":" + TripStore.quote(c[1])), TripStore.metadata(dir));
            eq(r.s.access(), a);
            ok(!r.s.connect(BIKE), "cannot connect without access");
            ok(!r.s.startTrip(BIKE, false), "cannot start without access");
        }
        // Unchanged access reports no change.
        Rig u = new Rig();
        ok(!u.s.access(Dashboard.Access.READY, Arrays.asList(BIKE, OTHER)), "unchanged");
    }

    static void duplicatesAndExpiry() throws Exception {
        Rig r = new Rig();
        r.s.connect(BIKE);
        r.s.connect(BIKE);
        eq(r.transport.links.size(), 1);
        r.advance(Session.CONNECT_MS - 1);
        r.s.tick();
        ok(r.s.connecting(), "before deadline");
        r.advance(1);
        r.s.tick();
        ok(!r.s.connecting(), "expired");
        eq(r.s.message(), "Connection timed out. Check ignition and retry.");
        // Subscribed but packet-free link expires; packets keep it alive.
        Rig p = new Rig();
        Object link = p.subscribe(BIKE);
        p.advance(Session.SILENT_MS);
        p.s.tick();
        ok(!p.s.subscribed(), "packet-free expiry");
        eq(p.s.message(), "No telemetry received. Check ignition and retry.");
        Rig q = new Rig();
        Object ql = q.subscribe(BIKE);
        q.feed(ql, 1, engine(0, 0, 191, 0));
        q.advance(Session.SILENT_MS * 3);
        q.s.tick();
        ok(q.s.subscribed(), "packets once is enough; zero RPM keeps the link");
        // Reconnect to another bike while idle replaces the link and clears rows.
        q.s.connect(OTHER);
        ok(q.transport.closed.contains(ql), "old link closed");
        eq(q.s.meter.rows.size(), 0);
        eq(q.s.key(), OTHER);
        // Unpaired target never connects.
        Rig z = new Rig();
        ok(!z.s.connect("AA:AA:AA:AA:AA:AA"), "unpaired");
        eq(z.transport.links.size(), 0);
    }

    static void rollingExport() throws Exception {
        Rig r = new Rig();
        ok(r.s.rollingRows() == null, "nothing to export");
        Object link = r.subscribe(BIKE);
        r.feed(link, 1, engine(1000, 3, 191, 10));
        r.feed(link, 0x7f3, new byte[]{1, 2});
        r.s.connection(link, true, false, 19);
        eq(r.s.message(), "Disconnected · GATT 19");
        String[] rows = r.s.rollingRows();
        ok(rows != null && rows.length == 2 && rows[1].contains(",0x7f3,0x0102,"), "export after disconnect");
        ok(r.s.rollingRows() == null, "one export at a time");
        r.s.rollingDone();
        ok(r.s.rollingRows() != null, "export again");
        r.s.rollingDone();
        // While a trip records, rolling export is refused.
        Rig t = new Rig();
        Object tl = t.subscribe(BIKE);
        t.feed(tl, 1, engine(1000, 3, 191, 10));
        t.s.startTrip(BIKE, false);
        ok(t.s.rollingRows() == null, "no rolling export during a trip");
    }

    static void tripFresh() throws Exception {
        Rig r = new Rig();
        ok(r.s.startTrip(BIKE, true), "start");
        ok(r.s.recording() && r.host.started == 1 && r.host.gps, "service promoted with gps");
        eq(r.transport.links.size(), 1);
        File dir = r.s.trip().dir();
        ok(new File(dir, "active").exists(), "storage armed before subscription");
        ok(!r.s.startTrip(BIKE, true), "duplicate start ignored");
        ok(!r.s.connect(OTHER), "no bike switching mid-trip");
        eq(r.s.message(), "Stop the trip before switching bikes.");
        Object link = r.transport.last();
        r.s.connection(link, true, true, 0);
        r.s.services(link, true, 0);
        r.s.descriptor(link, r.transport.cccds.get(link), true, 0);
        long firstWall = r.wall[0];
        r.advance(14);
        r.feed(link, 0xf190, "SYNTHETIC00000001".getBytes(StandardCharsets.US_ASCII));
        long vinWall = r.wall[0];
        r.advance(14);
        r.feed(link, 1, engine(1500, 20, 191, 64));
        r.advance(14);
        r.feed(link, 0xf190, "SYNTHETIC00000002".getBytes(StandardCharsets.US_ASCII));
        r.advance(14);
        r.feed(link, 1, engine(0, 0, 191, 0));
        ok(r.s.recording(), "zero RPM keeps recording");
        for (int i = 0; i < 10_050; i++) { r.advance(14); r.feed(link, 0x7f3, new byte[]{(byte) i}); }
        eq(r.s.meter.rows.size(), 10_000);
        r.advance(1000);
        r.s.stopTrip(r.host.trip, "Stopped by user");
        ok(!r.s.recording() && r.host.idle == 1, "idle");
        ok(r.s.subscribed(), "user stop keeps live link");
        List<String> ecu = lines(dir, "ecu");
        eq(ecu.size(), 4 + 10_050);
        ok(ecu.get(0).startsWith("14|" + vinWall + ",0xf190,"), ecu.get(0));
        String bike = TripStore.bike(dir);
        ok(bike.contains("SYNTHETIC00000001") && bike.contains("Received (unix ms): " + vinWall), "startup keeps first receipt " + bike);
        ok(bike.contains("\"latest\":") && bike.substring(bike.indexOf("\"latest\":")).contains("SYNTHETIC00000002"), "latest separate");
        ok(!bike.substring(0, bike.indexOf("\"latest\":")).contains("SYNTHETIC00000002"), "startup not replaced by later receipt");
        List<String> events = lines(dir, "events");
        ok(events.get(0).equals("0|0,start,,\n"), events.get(0));
        ok(events.toString().contains(",rpm_zero,0,"), events.toString());
        ok(events.get(events.size() - 1).endsWith(",end,,\n"), events.toString());
        String meta = TripStore.metadata(dir);
        ok(meta.contains("\"reason\":\"Stopped by user\"") && meta.contains("\"complete\":true") && meta.contains("\"gps\":true"), meta);
        ok(firstWall > 0, "wall");
    }

    static void tripAttached() throws Exception {
        Rig r = new Rig();
        Object link = r.subscribe(BIKE);
        long vinWall = r.wall[0];
        r.feed(link, 0xf190, "SYNTHETIC00000003".getBytes(StandardCharsets.US_ASCII));
        r.advance(500);
        r.feed(link, 1, engine(1100, 9, 191, 30));
        r.advance(500);
        ok(r.s.startTrip(BIKE, false), "attach to existing link");
        eq(r.transport.links.size(), 1);
        eq(r.transport.enables, 1);
        File dir = r.s.trip().dir();
        ok(TripStore.bike(dir).contains("SYNTHETIC00000003") && TripStore.bike(dir).contains("Received (unix ms): " + vinWall),
                "existing snapshot with original receipt time");
        r.advance(14);
        r.feed(link, 1, engine(1200, 10, 191, 30));
        r.s.stopTrip(r.host.trip, "Stopped by user");
        List<String> ecu = lines(dir, "ecu");
        eq(ecu.size(), 1);
        ok(ecu.get(0).startsWith("14|"), "no invented earlier rows " + ecu);
        // Starting on a bike other than the connected one is refused.
        Rig o = new Rig();
        o.subscribe(BIKE);
        ok(!o.s.startTrip(OTHER, false), "other bike refused");
        // Disk failure: no trip, no connection attempt.
        Rig d = new Rig();
        d.diskFails = true;
        ok(d.s.startTrip(BIKE, false), "start accepted then fails");
        ok(!d.s.recording() && d.transport.links.isEmpty(), "no subscription without storage");
        eq(d.s.message(), "Cannot create trip storage. Free space and retry.");
        eq(d.host.idle, 1);
        // Asynchronous arming: Stop while arming cancels and the late store is sealed.
        Rig a = new Rig();
        a.queueIo = true;
        a.s.startTrip(BIKE, false);
        ok(a.s.arming() && a.transport.links.isEmpty(), "arming");
        a.s.stopTrip(a.s.tripGeneration(), "Stopped by user");
        a.drain();
        a.drain();
        ok(!a.s.recording() && a.transport.links.isEmpty(), "cancelled start never connects");
        List<File> trips = TripStore.list(a.root);
        eq(trips.size(), 1);
        ok(!new File(trips.get(0), "active").exists(), "late store sealed");
    }

    static void finishOnce() throws Exception {
        Rig r = new Rig();
        Object link = r.subscribe(BIKE);
        r.s.startTrip(BIKE, false);
        int gen = r.host.trip;
        r.feed(link, 1, engine(1000, 3, 191, 10));
        ok(!r.s.stopTrip(gen + 1, "old"), "other generation stop ignored");
        ok(r.s.recording(), "still recording");
        r.s.connection(link, false, false, 8);
        ok(!r.s.recording(), "disconnect stops trip");
        File dir = r.s.lastTrip();
        String meta = TripStore.metadata(dir);
        ok(meta.contains("\"reason\":\"Disconnected · GATT 8\""), meta);
        ok(!r.s.stopTrip(gen, "again"), "repeated stop");
        r.s.disconnect("x");
        eq(TripStore.metadata(dir), meta);
        eq(r.host.idle, 1);
        // Reconnect isolation: a new link's rows never reach the sealed trip.
        Object next = r.subscribe(BIKE);
        r.feed(next, 1, engine(1000, 3, 191, 10));
        eq(lines(dir, "ecu").size(), 1);
        ok(!r.s.recording(), "no silent restart");
        // Notification Stop for an old trip after a new trip started is ignored.
        r.s.startTrip(BIKE, false);
        ok(!r.s.stopTrip(gen, "stale notification"), "stale notification");
        ok(r.s.recording(), "new trip continues");
        eq(TripStore.list(r.root).size(), 2);
        ok(!r.s.trip().dir().equals(dir), "separate session, no merge");
    }

    static void overload() throws Exception {
        Rig r = new Rig();
        CountDownLatch gate = new CountDownLatch(1);
        r.disk = (utc, gps, header, startup) -> TripStore.open(r.root, utc, gps, header, startup, 4, Long.MAX_VALUE, gate);
        Object link = r.subscribe(BIKE);
        r.s.startTrip(BIKE, false);
        r.queueIo = true;
        for (int i = 0; i < 20 && r.s.recording(); i++) r.feed(link, 1, engine(1000 + i, 3, 191, 10));
        ok(!r.s.recording(), "overload stops trip");
        eq(r.s.message(), "Storage failed or full. Recording stopped; saved rows are kept.");
        ok(r.s.subscribed(), "live view continues");
        gate.countDown();
        r.drain();
        String meta = TripStore.metadata(r.s.lastTrip());
        ok(meta.contains("\"complete\":false"), meta);
    }

    static void storageFailure() throws Exception {
        Rig r = new Rig();
        r.disk = (utc, gps, header, startup) -> TripStore.open(r.root, utc, gps, header, startup, 64, 200, null);
        Object link = r.subscribe(BIKE);
        r.s.startTrip(BIKE, false);
        for (int i = 0; i < 200 && r.s.recording(); i++) {
            r.feed(link, 1, engine(1000, 3, 191, 10));
            if (i % 10 == 0) Thread.sleep(20);
            r.s.tick();
        }
        ok(!r.s.recording(), "write failure stops trip");
        ok(TripStore.metadata(r.s.lastTrip()).contains("\"complete\":false"), "incomplete");
    }

    static void gps() throws Exception {
        Rig r = new Rig();
        long preTrip = r.elapsed[0] - 1;
        Object link = r.subscribe(BIKE);
        r.s.startTrip(BIKE, true);
        int gen = r.host.trip;
        eq(r.s.gpsLabel(), "Waiting for GPS fix");
        ok(!r.s.fix(gen, preTrip, r.wall[0], 1.3, 103.8, 5, 10.0), "stale pre-trip fix");
        r.advance(1000);
        ok(r.s.fix(gen, r.elapsed[0], r.wall[0], 1.3000001, 103.8000002, 4.5, null), "fix without speed");
        ok(!r.s.fix(gen, r.elapsed[0], r.wall[0], 1.3, 103.8, 4.5, null), "duplicate");
        ok(!r.s.fix(gen + 1, r.elapsed[0] + 1, r.wall[0], 1.3, 103.8, 4.5, null), "other generation");
        eq(r.s.gpsLabel(), "GPS · precise");
        r.s.gpsAccess(false);
        eq(r.s.gpsLabel(), "GPS · approximate");
        r.advance(2000);
        r.s.tick();
        eq(r.s.gpsLabel(), "No recent GPS fix");
        r.advance(10);
        ok(r.s.fix(gen, r.elapsed[0], r.wall[0], 1.31, 103.81, 3.0, 36.0), "fix with speed");
        r.s.gpsUnavailable(gen, "Location permission removed");
        eq(r.s.gpsLabel(), "Location permission removed");
        r.feed(link, 1, engine(1000, 3, 191, 10));
        ok(r.s.recording(), "GPS loss keeps ECU recording");
        ok(!r.s.fix(gen, r.elapsed[0] + 5, r.wall[0], 1.32, 103.82, 3.0, 36.0), "no fixes after revocation");
        File dir = r.s.trip().dir();
        r.s.stopTrip(gen, "Stopped by user");
        ok(!r.s.fix(gen, r.elapsed[0] + 9, r.wall[0], 1.33, 103.83, 3.0, null), "late callback after stop");
        List<String> g = lines(dir, "gps");
        eq(g.size(), 2);
        eq(g.get(0), "1000|" + (r.wall[0] - 2010) + ",1000,1.3000001,103.8000002,4.5,\n");
        eq(g.get(1), "3010|" + r.wall[0] + ",3010,1.31,103.81,3.0,36.00\n");
        String ev = lines(dir, "events").toString();
        ok(ev.contains("1000,gps_available,,") && ev.contains(",gps_unavailable,,"), ev);
        // GPS off: no fixes accepted, header-only gps.csv.
        Rig o = new Rig();
        o.subscribe(BIKE);
        o.s.startTrip(BIKE, false);
        eq(o.s.gpsLabel(), "Bike only");
        ok(!o.s.fix(o.host.trip, o.elapsed[0] + 1, o.wall[0], 1, 1, 1, null), "gps off");
        o.s.stopTrip(o.host.trip, "x");
        ByteArrayOutputStream zip = new ByteArrayOutputStream();
        TripStore.export(o.s.lastTrip(), true, zip);
        ok(zip.size() > 0, "zip");
        eq(lines(o.s.lastTrip(), "gps").size(), 0);
    }

    static void clocks() throws Exception {
        Rig r = new Rig();
        Object link = r.subscribe(BIKE);
        r.s.startTrip(BIKE, false);
        r.feed(link, 1, engine(0, 0, 191, 0));
        for (long jump : new long[]{86_400_000L, -86_400_000L}) {
            r.wall[0] += jump;
            r.elapsed[0] += 1999;
            eq(r.s.reading("RPM"), "0");
            r.elapsed[0] += 1;
            eq(r.s.reading("RPM"), "—");
            r.elapsed[0] -= 2000;
        }
        r.wall[0] -= 3_600_000L;
        r.elapsed[0] += 100;
        r.feed(link, 1, engine(800, 0, 191, 0));
        long duration = r.s.duration();
        eq(duration, 100);
        File dir = r.s.trip().dir();
        r.s.stopTrip(r.host.trip, "Stopped by user");
        List<String> ecu = lines(dir, "ecu");
        ok(ecu.get(1).startsWith("100|"), "elapsed order despite wall jump " + ecu);
    }

    static void endToEnd() throws Exception {
        Rig r = new Rig();
        Object link = r.subscribe(BIKE);
        r.s.startTrip(BIKE, false);
        StringBuilder want = new StringBuilder(Meter.header);
        long odometer = 123450;
        for (int i = 0; i < 7000; i++) {
            r.advance(i % 70 == 69 ? 20 : 14);
            if (i % 70 == 0) r.feed(link, 0x48, odo(odometer + i / 70));
            else r.feed(link, 1, engine(1500 + i % 100, 30, 191, i & 255));
            want.append(r.s.meter.rows.getLast());
        }
        long duration = r.s.duration();
        File dir = r.s.trip().dir();
        r.s.stopTrip(r.host.trip, "Stopped by user");
        ByteArrayOutputStream csv = new ByteArrayOutputStream();
        TripStore.export(dir, false, csv);
        eq(csv.toString("UTF-8").length(), want.length());
        ok(csv.toString("UTF-8").equals(want.toString()), "exported csv equals meter rows");
        // Replay saved rows through analysis and summarize.
        final TripAnalysis a = new TripAnalysis();
        final int[] count = {0};
        TripStore.read(dir, "ecu", (ms, line) -> {
            String[] p = line.split(",", 4);
            int id = Integer.parseInt(p[1].substring(2), 16);
            String hex = p[2].substring(2);
            byte[] data = new byte[hex.length() / 2];
            for (int k = 0; k < data.length; k++) data[k] = (byte) Integer.parseInt(hex.substring(2 * k, 2 * k + 2), 16);
            a.ecu(ms, id, data);
            count[0]++;
        });
        eq(count[0], 7000);
        eq(String.format(Locale.ROOT, "%.1f", a.distanceKm()), "9.9");
        ok(Math.abs(a.averageKmh(duration) - 9.9 * 3_600_000 / duration) < 1e-9, "average including stops");
        ok(!a.dropout(), "no dropout");
        ByteArrayOutputStream zip = new ByteArrayOutputStream();
        TripStore.export(dir, true, zip);
        java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(new ByteArrayInputStream(zip.toByteArray()));
        java.util.zip.ZipEntry e = in.getNextEntry();
        eq(e.getName(), "ecu.csv");
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int k; (k = in.read(buf)) > 0; ) b.write(buf, 0, k);
        ok(Arrays.equals(b.toByteArray(), csv.toByteArray()), "zip ecu matches csv");
    }

    static void gpsPolicy() throws Exception {
        Set<String> on = new HashSet<String>(Arrays.asList("gps", "network", "fused"));
        eq(Session.provider(true, true, on::contains), "gps");
        eq(Session.provider(false, true, on::contains), "fused");
        on.remove("gps");
        eq(Session.provider(true, true, on::contains), "fused");
        on.remove("fused");
        eq(Session.provider(false, true, on::contains), "network");
        on.clear();
        ok(Session.provider(true, true, on::contains) == null, "no enabled provider");
        ok(Session.provider(false, false, p -> true) == null, "no permission, no provider");
        eq(Session.elapsedMs(5_123_999_999L), 5123);
        Rig r = new Rig();
        Object link = r.subscribe(BIKE);
        r.s.startTrip(BIKE, true);
        int gen = r.host.trip;
        r.advance(500);
        ok(r.s.fix(gen, r.elapsed[0], r.wall[0], 1.3, 103.8, 5, 1.0), "fix");
        r.advance(500);
        r.s.gpsProvider(gen, false);
        eq(r.s.gpsLabel(), "GPS turned off in Android");
        r.s.gpsProvider(gen, false);
        r.advance(500);
        r.s.gpsProvider(gen, true);
        ok(!r.s.fix(gen, r.elapsed[0] - 1000, r.wall[0], 1.3, 103.8, 5, 1.0), "old cached fix after provider returns");
        ok(r.s.fix(gen, r.elapsed[0], r.wall[0], 1.31, 103.8, 5, 1.0), "fresh fix after provider returns");
        r.feed(link, 1, engine(1000, 3, 191, 10));
        File dir = r.s.trip().dir();
        r.s.stopTrip(gen, "Stopped by user");
        r.s.gpsProvider(gen, false);
        String ev = lines(dir, "events").toString();
        eq(ev.split("gps_unavailable", -1).length - 1, 1);
        eq(ev.split("gps_available", -1).length - 1, 2);
        eq(lines(dir, "gps").size(), 2);
    }

    static void notices() {
        long t = 1000;
        Session.PendingStart p = new Session.PendingStart();
        p.request("b", t); p.result(true, t + 5);
        eq(p.takeNotice(), Session.PendingStart.INTERRUPTED);
        ok(p.takeNotice() == null, "once");
        p.request("b", t); p.result(false, t + Session.PendingStart.WINDOW_MS);
        eq(p.takeNotice(), Session.PendingStart.EXPIRED);
        p.request("b", t); p.result(false, t + 1);
        ok(p.take(true, true, t + 2).equals("b"), "grant");
        ok(p.takeNotice() == null, "no notice on success");
        p.request("b", t);
        ok(p.take(true, true, t + Session.PendingStart.WINDOW_MS) == null, "expired");
        eq(p.takeNotice(), Session.PendingStart.EXPIRED);
        p.request("b", t); p.result(true, t + 1);
        p.request("c", t);
        ok(p.takeNotice() == null, "request clears");
        p.result(true, t + 1); p.clear();
        ok(p.takeNotice() == null, "clear clears");
        p.request("b", t);
        ok(Session.PendingStart.restore(p.save()).takeNotice() == null, "restore");
    }

    static void pendingStart() {
        long t = 50_000;
        // Android delivers the permission result while paused; Start waits for resume instead of being lost.
        Session.PendingStart p = new Session.PendingStart();
        p.request(BIKE, t);
        ok(p.waiting(), "waiting for result");
        ok(p.take(true, true, t + 10) == null, "no start before the result");
        p.result(false, t + 100);
        ok(p.take(false, true, t + 100) == null, "paused result defers");
        eq(p.take(true, true, t + 300), BIKE);
        ok(p.take(true, true, t + 301) == null, "consumed once");
        ok(!p.waiting(), "cleared");

        // Grant and deny both start: notifications and location are optional.
        for (boolean granted : new boolean[]{true, false}) {
            Session.PendingStart g = new Session.PendingStart();
            g.request(OTHER, t);
            g.result(false, t + 50);
            eq(g.take(true, true, t + 60), OTHER);
            ok(granted || g.take(true, true, t + 61) == null, "deny consumed once");
        }

        // Repeated resume after consumption never restarts.
        Session.PendingStart r = new Session.PendingStart();
        r.request(BIKE, t);
        r.result(false, t);
        eq(r.take(true, true, t + 1), BIKE);
        for (int i = 0; i < 3; i++) ok(r.take(true, true, t + 2 + i) == null, "repeated resume");

        // Late binder: resumed before the service is bound, starts once binding completes.
        Session.PendingStart b = new Session.PendingStart();
        b.request(BIKE, t);
        b.result(false, t + 10);
        ok(b.take(true, false, t + 20) == null, "waits for binder");
        eq(b.take(true, true, t + 900), BIKE);

        // Bounded: a result or resume long after the tap does not start a trip.
        Session.PendingStart late = new Session.PendingStart();
        late.request(BIKE, t);
        late.result(false, t + Session.PendingStart.WINDOW_MS + 1);
        ok(late.take(true, true, t + Session.PendingStart.WINDOW_MS + 2) == null, "expired after result");
        ok(!late.waiting(), "expired cleared");
        Session.PendingStart slow = new Session.PendingStart();
        slow.request(BIKE, t);
        slow.result(false, t + 10);
        ok(slow.take(true, true, t + Session.PendingStart.WINDOW_MS) == null, "resume past the window");

        // Interrupted dialog (empty grants) cancels instead of starting.
        Session.PendingStart i = new Session.PendingStart();
        i.request(BIKE, t);
        i.result(true, t + 10);
        ok(i.take(true, true, t + 20) == null && !i.waiting(), "interrupted request cancelled");

        // Result without a request (e.g. stray delivery) does nothing.
        Session.PendingStart none = new Session.PendingStart();
        none.result(false, t);
        ok(none.take(true, true, t) == null, "no request");

        // Recreation: saved state restores the same pending start on the same elapsed clock.
        Session.PendingStart before = new Session.PendingStart();
        before.request(BIKE, t);
        String saved = before.save();
        Session.PendingStart after = Session.PendingStart.restore(saved);
        ok(after.waiting(), "restored");
        after.result(false, t + 40);
        ok(after.take(false, false, t + 41) == null, "restored waits for resume and binder");
        eq(after.take(true, true, t + 50), BIKE);
        Session.PendingStart delivered = new Session.PendingStart();
        delivered.request(BIKE, t);
        delivered.result(false, t + 5);
        eq(Session.PendingStart.restore(delivered.save()).take(true, true, t + 6), BIKE);
        ok(Session.PendingStart.restore(new Session.PendingStart().save()).take(true, true, t) == null, "empty save");
        for (String bad : new String[]{null, "", "x", "1|2", "AA|nope|1", "AA|5|2"})
            ok(Session.PendingStart.restore(bad).take(true, true, t) == null, "corrupt state ignored " + bad);
        // A restored request older than the window is dropped.
        ok(Session.PendingStart.restore(saved).take(true, true, t + Session.PendingStart.WINDOW_MS + 5) == null, "stale restore");
        // A new tap replaces an earlier pending request.
        Session.PendingStart twice = new Session.PendingStart();
        twice.request(BIKE, t);
        twice.request(OTHER, t + 5);
        twice.result(false, t + 6);
        eq(twice.take(true, true, t + 7), OTHER);
        ok(twice.take(true, true, t + 8) == null, "only one start");
    }
}
