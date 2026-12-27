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
    static final String UNIT = "0A1B2C3D4E5F60", PASSKEY = "123456", PHONE = "0123456789abcdef0123456789abcdef";
    static final BikeLogin.Credentials CREDS = new BikeLogin.Credentials(UNIT, PASSKEY);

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

    /** One recorded Transport.connect call on the elapsed clock. */
    static final class Call {
        final String key;
        final boolean background;
        final long at;
        final Object link;
        Call(String key, boolean background, long at, Object link) { this.key = key; this.background = background; this.at = at; this.link = link; }
    }

    static final class Transport implements Session.Transport {
        final List<Object> links = new ArrayList<Object>(), closed = new ArrayList<Object>();
        final List<Call> calls = new ArrayList<Call>();
        final Map<Object, Object> cccds = new HashMap<Object, Object>();
        final long[] clock;
        boolean fail, denied, missing, enableFails;
        int discovers, enables;
        Transport(long[] clock) { this.clock = clock; }
        public Object connect(String key, boolean background) {
            if (denied) throw new SecurityException("denied");
            if (fail) return null;
            Object link = new Object();
            links.add(link);
            calls.add(new Call(key, background, clock[0], link));
            cccds.put(link, new Object());
            return link;
        }
        public boolean discover(Object link) { discovers++; return true; }
        public Object descriptor(Object link) { return missing ? null : cccds.get(link); }
        public boolean enable(Object link, Object cccd) { enables++; return !enableFails; }
        public void close(Object link) { closed.add(link); }
        Object last() { return links.get(links.size() - 1); }
        // v0.6 bike login: every accepted write, MTU requests and scheduled retries on the fake clock.
        final List<byte[]> writes = new ArrayList<byte[]>();
        final List<Object> writeLinks = new ArrayList<Object>();
        boolean mtuRefused, writeRefused;
        int writeRefusals, mtuCalls, battery = 85;
        final List<long[]> due = new ArrayList<long[]>();
        final List<Runnable> scheduled = new ArrayList<Runnable>();
        public boolean mtu(Object link, int bytes) { mtuCalls++; return !mtuRefused; }
        public boolean write(Object link, byte[] value) {
            if (writeRefused) return false;
            if (writeRefusals > 0) { writeRefusals--; return false; }
            writes.add(value.clone());
            writeLinks.add(link);
            return true;
        }
        public void after(long ms, Runnable r) { due.add(new long[]{clock[0] + ms}); scheduled.add(r); }
        public int battery() { return battery; }
    }

    static final class Host implements Session.Host {
        int changes, started, idle, promoted;
        int trip = -1;
        boolean gps, refuse, gpsChoice;
        String reason, healthKey;
        final List<HealthLog.Entry> healths = new ArrayList<HealthLog.Entry>();
        public void changed() { changes++; }
        public boolean promote() { promoted++; return !refuse; }
        public boolean gps() { return gpsChoice; }
        public void health(String key, HealthLog.Entry e) { healthKey = key; healths.add(e); }
        public void recording(int trip, boolean gps) { started++; this.trip = trip; this.gps = gps; }
        public void idle(String reason) { idle++; this.reason = reason; }
    }

    static final class Rig {
        final long[] wall = {1_800_000_000_000L}, elapsed = {10_000};
        final Transport transport = new Transport(elapsed);
        final Host host = new Host();
        final List<List<String>> saves = new ArrayList<List<String>>();
        boolean saveFails, diskFails;
        final File root;
        final Deque<Runnable> queued = new ArrayDeque<Runnable>();
        boolean queueIo;
        Session.Disk disk;
        final Session s;

        Rig() throws IOException { this(new Recent(new ArrayList<String>()), true); }

        /** reset=false keeps the process-wide manual-disconnect flag, as when the service is recreated. */
        Rig(Recent recent, boolean reset) throws IOException {
            if (reset) Session.resetManual();
            root = tmp();
            disk = (utc, gps, header, startup) -> {
                if (diskFails) throw new IOException("full");
                return TripStore.open(root, utc, gps, header, startup);
            };
            Executor io = r -> { if (queueIo) queued.add(r); else r.run(); };
            s = new Session(() -> wall[0], () -> elapsed[0], transport,
                    keys -> { saves.add(keys); return !saveFails; },
                    (utc, gps, header, startup) -> disk.open(utc, gps, header, startup),
                    io, Runnable::run, host, recent);
            s.access(Dashboard.Access.READY, Arrays.asList(BIKE, OTHER));
        }

        void advance(long ms) { wall[0] += ms; elapsed[0] += ms; }

        final List<List<String>> loginSaves = new ArrayList<List<String>>();
        boolean loginSaveFails, autoAck;
        int acked;

        /** Installs a login store holding the synthetic login for BIKE. */
        Rig withLogin() { return logins(Arrays.asList(BIKE + "," + UNIT + "," + PASSKEY)); }

        Rig logins(List<String> lines) {
            s.logins(BikeLogin.Store.parse(lines, m -> true), PHONE, l -> { loginSaves.add(l); return !loginSaveFails; });
            return this;
        }

        /** Runs due {@code after} callbacks and, with autoAck, acknowledges every accepted write. */
        void runDue() {
            boolean ran = true;
            while (ran) {
                ran = false;
                for (int i = 0; i < transport.due.size(); i++) {
                    if (transport.due.get(i)[0] <= elapsed[0]) {
                        transport.due.remove(i);
                        transport.scheduled.remove(i).run();
                        ran = true;
                        break;
                    }
                }
                if (!ran && autoAck && acked < transport.writes.size()) {
                    s.written(transport.writeLinks.get(acked++), true, 0);
                    ran = true;
                }
            }
        }

        void ack(Object link, int n) { for (int i = 0; i < n; i++) s.written(link, true, 0); }

        void reply(Object link, int flag) { s.data(link, BikeLogin.frame(0x5A, 0x7F01, new byte[]{(byte) flag}, 0)); }

        /** Subscribes BIKE with its login, answers the MTU request and acknowledges the login frame. */
        Object loginSent() {
            Object link = subscribe(BIKE);
            s.mtu(link, 247, true);
            ack(link, 1);
            return link;
        }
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

        /** Completes connection, services and subscription on an already opened link. */
        void succeed(Object link) {
            s.connection(link, true, true, 0);
            s.services(link, true, 0);
            s.descriptor(link, transport.cccds.get(link), true, 0);
        }

        /** Ticks every 250 ms until elapsed reaches {@code until}; failing direct attempts at once when asked. */
        void tickTo(long until, boolean failDirect) {
            while (elapsed[0] < until) {
                advance(Math.min(250, until - elapsed[0]));
                runDue();
                int before = transport.calls.size();
                s.tick();
                if (failDirect) for (int i = before; i < transport.calls.size(); i++) {
                    Call c = transport.calls.get(i);
                    if (!c.background) s.connection(c.link, false, false, 133);
                }
            }
            runDue();
        }

        List<Call> callsSince(int from) { return transport.calls.subList(from, transport.calls.size()); }

        /** Subscribes, then drops with a remote GATT disconnect; returns the drop time. */
        long subscribeAndDrop(String key) {
            Object link = subscribe(key);
            feed(link, 1, engine(1200, 5, 191, 20));
            advance(100);
            s.connection(link, false, false, 8);
            return elapsed[0];
        }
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
        autoConnect();
        retrySchedule();
        pendingReplaced();
        retrySuccess();
        tripContinuity();
        tripInBackgroundWait();
        backgroundBackOff();
        approximateNoStale();
        dropLimit();
        manualControl();
        bluetoothOff();
        permissionWhileReconnecting();
        staleWhileReconnecting();
        startWhileReconnecting();
        armingStopDeletes();
        gpsWithoutAccuracy();
        gpsStale();
        loginFlow();
        loginAccept();
        loginReject();
        loginNoAnswer();
        loginReplyNotRecorded();
        noLogin();
        heartbeat();
        writeRefused();
        writeFailed();
        loginStale();
        saveLogin();
        loginDropLimit();
        splitReply();
        tripLinkedOnly();
        telemetryBeforeMtu();
        rejectWithTelemetry();
        splitReplyAfterAccept();
        loginChunkFailsAfterAccept();
        autoStart();
        autoStop();
        autoDiscard();
        autoRearm();
        tripEndRecords();
        calibrationLive();
        liveWindow();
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
        eq(r.saves, Arrays.asList(Arrays.asList(BIKE + "," + r.wall[0])));
        eq(r.s.recent.when(BIKE), r.wall[0]);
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
        // Fatal access loss stops the link and ends the trip; Bluetooth off reconnects instead (bluetoothOff).
        String[][] cases = {
                {"PERMISSION", "Nearby devices permission required."},
                {"PAIRING", "This bike is no longer paired. Pair it in Android to reconnect."},
                {"READY", "This bike is no longer paired. Pair it in Android to reconnect."}};
        for (String[] c : cases) {
            Rig r = new Rig();
            Object link = r.subscribe(BIKE);
            ok(r.s.startTrip(BIKE, false), "trip");
            r.feed(link, 1, engine(1200, 5, 191, 20));
            Dashboard.Access a = Dashboard.Access.valueOf(c[0]);
            ok(r.s.access(a, a == Dashboard.Access.READY ? Arrays.asList(OTHER) : Collections.<String>emptyList()), "changed");
            eq(r.s.message(), c[1]);
            ok(!r.s.recording() && r.transport.closed.contains(link) && !r.s.reconnecting(), "stopped " + c[0]);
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
        Object first = r.transport.last();
        r.s.tick();
        ok(!r.s.linked() && r.transport.closed.contains(first), "expired attempt closed");
        ok(r.s.reconnecting(), "a timed-out connect reconnects");
        eq(r.s.message(), Session.RECONNECTING);
        // A manual Disconnect while connecting cancels it for good.
        Rig m = new Rig();
        m.s.connect(BIKE);
        m.s.disconnect("Disconnected. Reconnect when ready.");
        m.tickTo(m.elapsed[0] + Session.CONNECT_MS * 2, false);
        eq(m.transport.calls.size(), 1);
        // Subscribed but packet-free link expires into reconnecting; packets keep it alive.
        Rig p = new Rig();
        Object link = p.subscribe(BIKE);
        p.advance(Session.SILENT_MS - 1);
        p.s.tick();
        ok(p.s.subscribed(), "before silence deadline");
        p.advance(1);
        p.s.tick();
        ok(!p.s.subscribed() && p.s.reconnecting() && p.transport.closed.contains(link), "packet-free expiry reconnects");
        eq(p.s.message(), Session.RECONNECTING);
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
        eq(r.s.message(), Session.RECONNECTING);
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
        // Asynchronous arming: Stop while arming cancels and the late store is deleted (#6).
        Rig a = new Rig();
        a.queueIo = true;
        a.s.startTrip(BIKE, false);
        ok(a.s.arming() && a.transport.links.isEmpty(), "arming");
        a.s.stopTrip(a.s.tripGeneration(), "Stopped by user");
        a.drain();
        a.drain();
        ok(!a.s.recording() && a.transport.links.isEmpty(), "cancelled start never connects");
        eq(TripStore.list(a.root).size(), 0);
        String[] left = a.root.list();
        ok(left == null || left.length == 0, "no trip folder left " + Arrays.toString(left));
    }

    static void finishOnce() throws Exception {
        Rig r = new Rig();
        Object link = r.subscribe(BIKE);
        r.s.startTrip(BIKE, false);
        int gen = r.host.trip;
        r.feed(link, 1, engine(1000, 3, 191, 10));
        ok(!r.s.stopTrip(gen + 1, "old"), "other generation stop ignored");
        ok(r.s.recording(), "still recording");
        r.s.disconnect("Disconnected. Reconnect when ready.");
        ok(!r.s.recording(), "manual disconnect stops trip");
        File dir = r.s.lastTrip();
        String meta = TripStore.metadata(dir);
        ok(meta.contains("\"reason\":\"Disconnected. Reconnect when ready.\""), meta);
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

    static final String GONE = "AA:BB:CC:00:00:01"; // remembered but no longer paired

    static Recent remembered(String... keys) { return new Recent(Arrays.asList(keys)); }

    static void autoConnect() throws Exception {
        Rig r = new Rig(remembered(GONE, BIKE), true);
        eq(r.s.preferred(), BIKE);
        ok(r.s.autoConnect(), "auto-connect to the most recent paired bike");
        eq(r.transport.calls.size(), 1);
        Call c = r.transport.calls.get(0);
        ok(BIKE.equals(c.key) && !c.background, "direct connect");
        ok(!r.s.autoConnect(), "already linked");
        eq(r.transport.calls.size(), 1);
        eq(r.s.preferred(), BIKE);
        // Nothing remembered, or nothing remembered still paired.
        Rig none = new Rig();
        ok(none.s.preferred() == null && !none.s.autoConnect(), "nothing remembered");
        Rig gone = new Rig(remembered(GONE), true);
        ok(gone.s.preferred() == null && !gone.s.autoConnect(), "remembered bike not paired");
        eq(none.transport.calls.size() + gone.transport.calls.size(), 0);
        // Permission missing.
        Rig perm = new Rig(remembered(BIKE), true);
        perm.s.access(Dashboard.Access.PERMISSION, Collections.<String>emptyList());
        ok(!perm.s.autoConnect() && perm.transport.calls.isEmpty(), "no permission");
        // Manual Disconnect suppresses auto-connect in this process, across a recreated service.
        Rig m = new Rig(remembered(BIKE), true);
        m.subscribe(BIKE);
        m.s.disconnect("Disconnected. Reconnect when ready.");
        ok(!m.s.autoConnect(), "after manual disconnect");
        Rig again = new Rig(remembered(BIKE), false);
        ok(!again.s.autoConnect() && again.transport.calls.isEmpty(), "recreated session keeps the manual flag");
        ok(again.s.connect(BIKE), "Connect clears the flag");
        Rig later = new Rig(remembered(BIKE), false);
        ok(later.s.autoConnect(), "auto-connect allowed after Connect");
        // Service teardown does not count as a manual disconnect.
        Rig t = new Rig(remembered(BIKE), true);
        t.subscribe(BIKE);
        t.s.shutdown("Disconnected. Reconnect when ready.");
        Rig after = new Rig(remembered(BIKE), false);
        ok(after.s.autoConnect(), "shutdown leaves auto-connect on");
        // Never while reconnecting.
        Rig rc = new Rig(remembered(BIKE), true);
        rc.subscribeAndDrop(BIKE);
        int calls = rc.transport.calls.size();
        ok(!rc.s.autoConnect() && rc.transport.calls.size() == calls, "not while reconnecting");
    }

    static void retrySchedule() throws Exception {
        Rig r = new Rig();
        long drop = r.subscribeAndDrop(BIKE);
        ok(r.s.reconnecting() && !r.s.linked() && !r.s.subscribed(), "reconnecting after a remote drop");
        eq(r.s.key(), BIKE);
        eq(r.s.message(), Session.RECONNECTING);
        eq(r.s.reading("RPM"), "—");
        int from = r.transport.calls.size();
        r.tickTo(drop + 8000 + 60_000 + 1000, true);
        List<Call> calls = r.callsSince(from);
        eq(calls.size(), 4);
        for (int i = 0; i < 3; i++) {
            ok(!calls.get(i).background && BIKE.equals(calls.get(i).key), "direct " + i);
            ok(Math.abs(calls.get(i).at - (drop + Session.RETRY_MS[i])) <= 250, "attempt " + i + " at " + (calls.get(i).at - drop));
        }
        ok(calls.get(3).background && BIKE.equals(calls.get(3).key), "then one background connect");
        ok(calls.get(3).at - drop <= 8000 + 250, "background right after the third failure " + (calls.get(3).at - drop));
        ok(r.s.reconnecting() && r.s.backgroundWait(), "waiting in the background");
        ok(!r.transport.closed.contains(calls.get(3).link), "background link stays open");
        eq(r.s.message(), Session.RECONNECTING);
    }

    static void pendingReplaced() throws Exception {
        Rig r = new Rig();
        long drop = r.subscribeAndDrop(BIKE);
        int from = r.transport.calls.size();
        r.tickTo(drop + 8000 + Session.CONNECT_MS + 1000, false);
        List<Call> calls = r.callsSince(from);
        eq(calls.size(), 4);
        for (int i = 0; i < 3; i++) ok(Math.abs(calls.get(i).at - (drop + Session.RETRY_MS[i])) <= 250, "start " + i);
        ok(r.transport.closed.contains(calls.get(0).link) && r.transport.closed.contains(calls.get(1).link)
                && r.transport.closed.contains(calls.get(2).link), "silent attempts closed");
        ok(calls.get(3).background, "background after the third");
        ok(Math.abs(calls.get(3).at - (drop + 8000 + Session.CONNECT_MS)) <= 250, "background at +8 s + CONNECT_MS: " + (calls.get(3).at - drop));
        // A late callback from a replaced attempt is ignored.
        r.s.connection(calls.get(0).link, true, true, 0);
        ok(r.s.backgroundWait(), "replaced attempt ignored");
    }

    static void retrySuccess() throws Exception {
        Rig r = new Rig();
        long drop = r.subscribeAndDrop(BIKE);
        int from = r.transport.calls.size();
        r.tickTo(drop + 2000, true);
        r.tickTo(drop + 4000, false);
        eq(r.callsSince(from).size(), 2);
        Object second = r.transport.last();
        int saves = r.saves.size();
        r.advance(300);
        r.succeed(second);
        ok(r.s.subscribed() && !r.s.reconnecting(), "resubscribed");
        eq(r.s.message(), "Connected · waiting for data");
        eq(r.saves.size(), saves + 1);
        eq(r.saves.get(r.saves.size() - 1), Arrays.asList(BIKE + "," + r.wall[0]));
        r.feed(second, 1, engine(1300, 6, 191, 20));
        eq(r.s.reading("RPM"), "1300");
        r.tickTo(drop + 70_000, false);
        eq(r.callsSince(from).size(), 2);
        ok(r.s.subscribed(), "still subscribed");
        // A silent resubscribed link drops again into a fresh schedule.
        Rig q = new Rig();
        long d2 = q.subscribeAndDrop(BIKE);
        q.tickTo(d2 + 2000, false);
        Object l = q.transport.last();
        q.succeed(l);
        long sub = q.elapsed[0];
        q.tickTo(sub + Session.SILENT_MS, false);
        ok(q.s.reconnecting() && q.transport.closed.contains(l), "silent after resubscribe");
    }

    static void tripContinuity() throws Exception {
        Rig r = new Rig();
        Object link = r.subscribe(BIKE);
        r.feed(link, 1, engine(1200, 5, 191, 20));
        ok(r.s.startTrip(BIKE, false), "trip");
        TripStore store = r.s.trip();
        r.advance(100);
        r.feed(link, 1, engine(1250, 6, 191, 20));
        r.advance(400);
        r.s.connection(link, false, false, 8);
        long lostAt = r.s.duration();
        ok(r.s.recording() && r.s.reconnecting(), "trip survives the drop");
        r.tickTo(r.elapsed[0] + 2000, false);
        Object next = r.transport.last();
        ok(next != link, "retry link");
        r.advance(1000);
        r.succeed(next);
        long restoredAt = r.s.duration();
        ok(r.s.recording() && r.s.trip() == store && !r.s.reconnecting(), "same trip after resubscribe");
        r.advance(14);
        r.feed(next, 1, engine(1400, 7, 191, 20));
        long rowAt = r.s.duration();
        int gen = r.host.trip;
        File dir = store.dir();
        r.s.stopTrip(gen, "Stopped by user");
        List<String> ecu = lines(dir, "ecu");
        eq(ecu.size(), 2);
        ok(ecu.get(1).startsWith(rowAt + "|"), "row after resubscribe in the same trip " + ecu);
        List<String> ev = lines(dir, "events");
        int lost = ev.indexOf(lostAt + "|" + lostAt + ",bt_lost,,\n"), restored = ev.indexOf(restoredAt + "|" + restoredAt + ",bt_restored,,\n");
        ok(lost > 0 && restored > lost, ev.toString());
        eq(r.host.idle, 1);
        ok(TripStore.metadata(dir).contains("\"reason\":\"Stopped by user\""), TripStore.metadata(dir));
        // A second drop in the same trip writes a second pair.
        Rig t = new Rig();
        Object tl = t.subscribe(BIKE);
        t.s.startTrip(BIKE, false);
        for (int i = 0; i < 2; i++) {
            t.advance(100);
            t.s.connection(tl, false, false, 8);
            t.tickTo(t.elapsed[0] + 2000, false);
            tl = t.transport.last();
            t.succeed(tl);
        }
        File td = t.s.trip().dir();
        t.s.stopTrip(t.host.trip, "Stopped by user");
        String all = lines(td, "events").toString();
        eq(all.split("bt_lost", -1).length - 1, 2);
        eq(all.split("bt_restored", -1).length - 1, 2);
    }

    static void backgroundBackOff() throws Exception {
        Rig r = new Rig();
        r.tickTo(r.subscribeAndDrop(BIKE) + 9000, true);
        for (long end = r.elapsed[0] + 30_000; r.elapsed[0] < end; r.advance(250), r.s.tick()) {
            Call c = r.transport.calls.get(r.transport.calls.size() - 1);
            if (c.background && r.s.backgroundWait()) r.s.connection(c.link, false, false, 133);
        }
        long bg = r.transport.calls.stream().filter(c -> c.background).count();
        ok(bg >= 3 && bg <= 4, "failing background link reissued every 10 s, not every tick: " + bg);
    }

    static void approximateNoStale() throws Exception {
        Rig r = new Rig();
        r.subscribe(BIKE);
        r.s.startTrip(BIKE, true);
        r.s.gpsAccess(false); // approximate fixes arrive minutes apart by design
        ok(r.s.fix(r.host.trip, r.elapsed[0], r.wall[0], 1.3, 103.8, 900, null), "fix");
        r.advance(5000);
        r.s.tick();
        File dir = r.s.trip().dir();
        r.s.stopTrip(r.host.trip, "Stopped by user");
        ok(!lines(dir, "events").toString().contains("gps_unavailable"), "no staleness event when approximate");
    }

    static void tripInBackgroundWait() throws Exception {
        Rig r = new Rig();
        long drop = r.subscribeAndDrop(BIKE);
        r.tickTo(drop + 360_000, true);
        ok(r.s.backgroundWait(), "background wait");
        int calls = r.transport.calls.size();
        ok(r.s.startTrip(BIKE, false), "start while waiting");
        long origin = r.elapsed[0];
        ok(r.s.recording(), "recording");
        eq(r.transport.calls.size(), calls);
        r.s.tick();
        ok(r.s.recording(), "not ended on the next tick");
        r.tickTo(origin + Session.DROP_LIMIT_MS - 1, false);
        ok(r.s.recording(), "still recording 1 ms before its own limit");
        r.tickTo(origin + Session.DROP_LIMIT_MS, false);
        ok(!r.s.recording(), "ended at its own limit");
        ok(TripStore.metadata(r.s.lastTrip()).contains("\"reason\":\"Disconnected\""), TripStore.metadata(r.s.lastTrip()));
        ok(r.s.backgroundWait() && r.transport.calls.size() == calls, "background wait continues");
    }

    static void dropLimit() throws Exception {
        Rig r = new Rig();
        Object link = r.subscribe(BIKE);
        r.s.startTrip(BIKE, false);
        r.feed(link, 1, engine(1200, 5, 191, 20));
        r.advance(1000);
        r.s.connection(link, false, false, 8);
        long drop = r.elapsed[0];
        r.tickTo(drop + Session.DROP_LIMIT_MS - 1, true);
        ok(r.s.recording() && r.s.reconnecting(), "still recording at 299,999 ms");
        Object bg = r.transport.last();
        ok(r.s.backgroundWait(), "background open");
        File dir = r.s.trip().dir();
        r.tickTo(drop + Session.DROP_LIMIT_MS, true);
        ok(!r.s.recording(), "ended at 300,000 ms");
        String meta = TripStore.metadata(dir);
        ok(meta.contains("\"reason\":\"Disconnected\"") && meta.contains("\"complete\":true"), meta);
        eq(r.s.message(), "Disconnected");
        ok(r.s.reconnecting() && r.s.backgroundWait() && !r.transport.closed.contains(bg), "reconnecting continues");
        eq(r.host.idle, 1);
        r.tickTo(r.elapsed[0] + 5000, true);
        eq(r.s.message(), "Disconnected");
        // The bike returning later resubscribes without a trip.
        r.succeed(bg);
        ok(r.s.subscribed() && !r.s.recording(), "resubscribed without a trip");
        eq(TripStore.list(r.root).size(), 1);
    }

    static void manualControl() throws Exception {
        // Disconnect during the background wait closes every link and stops all attempts.
        Rig d = new Rig(remembered(BIKE), true);
        long drop = d.subscribeAndDrop(BIKE);
        d.tickTo(drop + 9000, true);
        Object bg = d.transport.last();
        ok(d.s.backgroundWait(), "bg");
        d.s.disconnect("Disconnected. Reconnect when ready.");
        ok(d.transport.closed.contains(bg) && !d.s.reconnecting() && !d.s.linked(), "disconnect closes background");
        int calls = d.transport.calls.size();
        d.tickTo(d.elapsed[0] + 60_000, false);
        eq(d.transport.calls.size(), calls);
        ok(!d.s.autoConnect(), "manual");
        // Disconnect during a pending direct attempt.
        Rig p = new Rig();
        long pd = p.subscribeAndDrop(BIKE);
        p.tickTo(pd + 2000, false);
        Object attempt = p.transport.last();
        p.s.disconnect("Disconnected. Reconnect when ready.");
        ok(p.transport.closed.contains(attempt), "pending attempt closed");
        calls = p.transport.calls.size();
        p.tickTo(p.elapsed[0] + 60_000, false);
        eq(p.transport.calls.size(), calls);
        // Connect after Disconnect re-enables reconnecting.
        Object fresh = p.subscribe(BIKE);
        p.s.connection(fresh, false, false, 8);
        ok(p.s.reconnecting(), "Connect re-enables reconnecting");
        // Forget closes the background link and stops reconnecting to that bike.
        Rig f = new Rig(remembered(BIKE), true);
        long fd = f.subscribeAndDrop(BIKE);
        f.tickTo(fd + 9000, true);
        Object fbg = f.transport.last();
        int saves = f.saves.size();
        f.s.forget(BIKE);
        ok(f.transport.closed.contains(fbg) && !f.s.reconnecting() && f.s.key() == null, "forget closes");
        eq(f.s.message(), "Bike forgotten.");
        eq(f.s.recent.keys(), Collections.emptyList());
        eq(f.saves.size(), saves + 1);
        eq(f.saves.get(saves), Collections.emptyList());
        calls = f.transport.calls.size();
        f.tickTo(f.elapsed[0] + 60_000, false);
        ok(f.transport.calls.size() == calls && !f.s.autoConnect(), "no more attempts after forget");
        // Forgetting another bike leaves the link alone.
        Rig o = new Rig(remembered(OTHER), true);
        Object ol = o.subscribe(BIKE);
        o.s.forget(OTHER);
        ok(o.s.subscribed() && !o.transport.closed.contains(ol), "other bike forgotten only");
        eq(o.s.recent.keys(), Arrays.asList(BIKE));
        // hide() without a trip closes the link without the manual flag.
        Rig h = new Rig(remembered(BIKE), true);
        long hd = h.subscribeAndDrop(BIKE);
        h.tickTo(hd + 2000, false);
        Object hl = h.transport.last();
        h.s.hide();
        ok(h.transport.closed.contains(hl) && !h.s.reconnecting() && !h.s.linked(), "hide closes");
        eq(h.s.message(), "Disconnected. Reconnect when ready.");
        calls = h.transport.calls.size();
        h.tickTo(h.elapsed[0] + 30_000, false);
        eq(h.transport.calls.size(), calls);
        ok(h.s.autoConnect(), "hide keeps auto-connect allowed");
        // hide() is a no-op while a trip records.
        Rig b = new Rig();
        Object bl = b.subscribe(BIKE);
        b.s.startTrip(BIKE, false);
        b.s.hide();
        ok(b.s.recording() && b.s.subscribed() && !b.transport.closed.contains(bl), "hide ignored while recording");
    }

    static void bluetoothOff() throws Exception {
        Rig r = new Rig();
        Object link = r.subscribe(BIKE);
        r.feed(link, 1, engine(1200, 5, 191, 20));
        r.s.startTrip(BIKE, false);
        int calls = r.transport.calls.size();
        ok(r.s.access(Dashboard.Access.BLUETOOTH, Collections.<String>emptyList()), "changed");
        long drop = r.elapsed[0];
        ok(r.s.reconnecting() && r.s.recording() && r.transport.closed.contains(link), "Bluetooth off reconnects");
        eq(r.s.key(), BIKE);
        ok(!r.s.connect(BIKE), "no manual connect without Bluetooth");
        r.tickTo(drop + 30_000, false);
        eq(r.transport.calls.size(), calls);
        r.s.access(Dashboard.Access.READY, Arrays.asList(BIKE, OTHER));
        r.advance(250);
        r.s.tick();
        eq(r.transport.calls.size(), calls + 1);
        ok(r.transport.last() != link && r.transport.calls.get(calls).background, "background reissued within one tick");
        ok(r.s.recording(), "trip stays open");
        // Bluetooth off during the background wait closes it; turning it on reissues it.
        Object bg = r.transport.last();
        r.s.access(Dashboard.Access.BLUETOOTH, Collections.<String>emptyList());
        ok(r.transport.closed.contains(bg) && r.s.reconnecting(), "background closed while off");
        r.tickTo(r.elapsed[0] + 5000, false);
        eq(r.transport.calls.size(), calls + 1);
        r.s.access(Dashboard.Access.READY, Arrays.asList(BIKE, OTHER));
        r.advance(250);
        r.s.tick();
        ok(r.transport.calls.size() == calls + 2 && r.transport.calls.get(calls + 1).background, "reissued again");
        r.succeed(r.transport.last());
        ok(r.s.subscribed() && r.s.recording(), "back with the trip");
        File dir = r.s.trip().dir();
        r.s.stopTrip(r.host.trip, "Stopped by user");
        String ev = lines(dir, "events").toString();
        eq(ev.split("bt_lost", -1).length - 1, 1);
        eq(ev.split("bt_restored", -1).length - 1, 1);
        // Bluetooth back on shortly after the drop resumes the direct schedule.
        Rig q = new Rig();
        q.subscribe(BIKE);
        q.s.access(Dashboard.Access.BLUETOOTH, Collections.<String>emptyList());
        long qd = q.elapsed[0];
        int qc = q.transport.calls.size();
        q.tickTo(qd + 5000, false);
        q.s.access(Dashboard.Access.READY, Arrays.asList(BIKE, OTHER));
        q.advance(250);
        q.s.tick();
        eq(q.transport.calls.size(), qc + 1);
        ok(!q.transport.calls.get(qc).background, "due direct attempt");
    }

    static void permissionWhileReconnecting() throws Exception {
        Rig r = new Rig();
        Object link = r.subscribe(BIKE);
        r.s.startTrip(BIKE, false);
        r.feed(link, 1, engine(1200, 5, 191, 20));
        r.s.connection(link, false, false, 8);
        r.tickTo(r.elapsed[0] + 2000, false);
        Object attempt = r.transport.last();
        r.s.access(Dashboard.Access.PERMISSION, Collections.<String>emptyList());
        eq(r.s.message(), "Nearby devices permission required.");
        ok(!r.s.recording() && !r.s.reconnecting() && r.s.key() == null && r.transport.closed.contains(attempt), "stopped");
        ok(TripStore.metadata(r.s.lastTrip()).contains("\"reason\":\"Nearby devices permission required.\""), "trip ended");
        int calls = r.transport.calls.size();
        r.s.access(Dashboard.Access.READY, Arrays.asList(BIKE, OTHER));
        r.tickTo(r.elapsed[0] + 30_000, false);
        eq(r.transport.calls.size(), calls);
        // A SecurityException on a retry stops too.
        Rig s = new Rig();
        long d = s.subscribeAndDrop(BIKE);
        s.transport.denied = true;
        s.tickTo(d + 2000, false);
        eq(s.s.message(), "Nearby devices permission required.");
        ok(!s.s.reconnecting(), "security exception stops");
        // The bike unpaired while reconnecting stops with the existing message.
        Rig u = new Rig();
        u.subscribeAndDrop(BIKE);
        u.s.access(Dashboard.Access.READY, Arrays.asList(OTHER));
        eq(u.s.message(), "This bike is no longer paired. Pair it in Android to reconnect.");
        ok(!u.s.reconnecting(), "unpaired stops");
    }

    static void staleWhileReconnecting() throws Exception {
        Rig r = new Rig();
        Object old = r.subscribe(BIKE);
        r.s.connection(old, false, false, 8);
        long drop = r.elapsed[0];
        r.tickTo(drop + 2000, false);
        Object a1 = r.transport.last();
        int discovers = r.transport.discovers;
        r.s.connection(old, true, true, 0);
        r.s.services(old, true, 0);
        r.s.descriptor(old, r.transport.cccds.get(old), true, 0);
        r.feed(old, 1, engine(900, 1, 1, 1));
        ok(r.s.reconnecting() && r.transport.discovers == discovers && r.s.packets() == 0, "old link ignored");
        r.tickTo(drop + 4000, false);
        Object a2 = r.transport.last();
        ok(a2 != a1 && r.transport.closed.contains(a1), "replaced");
        int calls = r.transport.calls.size();
        r.s.connection(a1, false, false, 133);
        r.s.connection(a1, true, true, 0);
        ok(r.s.linked() && r.transport.discovers == discovers && r.transport.calls.size() == calls, "closed attempt ignored");
        r.succeed(a2);
        ok(r.s.subscribed(), "current attempt subscribes");
    }

    static void startWhileReconnecting() throws Exception {
        Rig r = new Rig();
        long drop = r.subscribeAndDrop(BIKE);
        r.tickTo(drop + 1000, false);
        int calls = r.transport.calls.size();
        ok(!r.s.startTrip(OTHER, false), "other bike refused while reconnecting");
        ok(r.s.startTrip(BIKE, false), "start while reconnecting");
        ok(r.s.recording() && r.s.reconnecting(), "attached");
        eq(r.transport.calls.size(), calls);
        ok(!r.s.message().startsWith("Disconnected before"), r.s.message());
        r.tickTo(drop + 2000, false);
        eq(r.transport.calls.size(), calls + 1);
        r.succeed(r.transport.last());
        Object l = r.transport.last();
        r.advance(14);
        r.feed(l, 1, engine(1500, 9, 191, 20));
        File dir = r.s.trip().dir();
        r.s.stopTrip(r.host.trip, "Stopped by user");
        eq(lines(dir, "ecu").size(), 1);
        // Arming that resolves after the link moved to another bike is still refused.
        Rig a = new Rig();
        a.queueIo = true;
        a.subscribeAndDrop(BIKE);
        a.s.startTrip(BIKE, false);
        a.s.disconnect("Disconnected. Reconnect when ready.");
        a.s.connect(OTHER);
        a.drain();
        ok(!a.s.recording(), "stale arming refused");
    }

    static void armingStopDeletes() throws Exception {
        Rig a = new Rig();
        a.queueIo = true;
        Object link = a.subscribe(BIKE);
        a.s.startTrip(BIKE, false);
        a.s.stopTrip(a.s.tripGeneration(), "Stopped by user");
        a.drain();
        a.drain();
        ok(!a.s.recording() && a.s.subscribed() && !a.transport.closed.contains(link), "stop while arming keeps the link");
        eq(TripStore.list(a.root).size(), 0);
    }

    static void gpsWithoutAccuracy() throws Exception {
        Rig r = new Rig();
        r.subscribe(BIKE);
        r.s.startTrip(BIKE, true);
        int gen = r.host.trip;
        r.advance(500);
        ok(r.s.fix(gen, r.elapsed[0], r.wall[0], 1.3, 103.8, Double.NaN, null), "fix without accuracy");
        long w1 = r.wall[0];
        r.advance(500);
        ok(r.s.fix(gen, r.elapsed[0], r.wall[0], 1.31, 103.81, Double.POSITIVE_INFINITY, 10.0), "infinite accuracy");
        long w2 = r.wall[0];
        r.advance(500);
        ok(!r.s.fix(gen, r.elapsed[0], r.wall[0], 1.32, 103.82, -1, null), "negative accuracy rejected");
        File dir = r.s.trip().dir();
        r.s.stopTrip(gen, "Stopped by user");
        List<String> g = lines(dir, "gps");
        eq(g.size(), 2);
        eq(g.get(0), "500|" + w1 + ",500,1.3,103.8,,\n");
        eq(g.get(0).split(",", -1)[4], "");
        eq(g.get(1), "1000|" + w2 + ",1000,1.31,103.81,,10.00\n");
    }

    static void gpsStale() throws Exception {
        Rig r = new Rig();
        Object link = r.subscribe(BIKE);
        r.feed(link, 1, engine(1200, 5, 191, 20));
        r.s.startTrip(BIKE, true);
        int gen = r.host.trip;
        r.advance(1000);
        ok(r.s.fix(gen, r.elapsed[0], r.wall[0], 1.3, 103.8, 4, null), "fix");
        long fixMs = 1000; // trip-relative time of the first fix
        r.advance(1999);
        r.feed(link, 1, engine(1200, 5, 191, 20));
        r.s.tick();
        r.advance(1);
        r.feed(link, 1, engine(1200, 5, 191, 20));
        r.s.tick();
        r.advance(500);
        r.feed(link, 1, engine(1200, 5, 191, 20));
        r.s.tick();
        r.advance(500);
        ok(r.s.fix(gen, r.elapsed[0], r.wall[0], 1.31, 103.81, 4, null), "new fix");
        long again = r.s.duration();
        r.s.tick();
        File dir = r.s.trip().dir();
        r.s.stopTrip(gen, "Stopped by user");
        List<String> ev = lines(dir, "events");
        List<String> gps = new ArrayList<String>();
        for (String e : ev) if (e.contains(",gps_")) gps.add(e);
        eq(gps, Arrays.asList(fixMs + "|" + fixMs + ",gps_available,,\n",
                (fixMs + 2000) + "|" + (fixMs + 2000) + ",gps_unavailable,,\n",
                again + "|" + again + ",gps_available,,\n"));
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
            int[] grants = {granted ? 0 : -1}; // as Main.onRequestPermissionsResult receives them
            g.result(grants.length == 0, t + 50);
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

    // ---- v0.6 bike login ----

    static int u(byte[] b, int i) { return b[i] & 255; }

    static boolean starts(byte[] f, int... head) {
        if (f.length < head.length) return false;
        for (int i = 0; i < head.length; i++) if (u(f, i) != head[i]) return false;
        return true;
    }

    /** Heartbeat frames of one kind (0x8A or 0x8B) among the accepted writes. */
    static List<byte[]> beats(Rig r, int lo) {
        List<byte[]> out = new ArrayList<byte[]>();
        for (byte[] w : r.transport.writes) if (starts(w, 0xA6, 0x01, 0x05, lo)) out.add(w);
        return out;
    }

    static byte[] concat(List<byte[]> parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) o.write(p, 0, p.length);
        return o.toByteArray();
    }

    static void loginFlow() throws Exception {
        byte[] login = BikeLogin.loginFrame(CREDS, PHONE);
        eq(login.length, 60);
        Rig r = new Rig().withLogin();
        Object link = r.subscribe(BIKE);
        eq(r.transport.mtuCalls, 1);
        eq(r.s.message(), Session.LOGGING_IN);
        ok(r.s.loggingIn() && r.transport.writes.isEmpty(), "waits for the MTU answer");
        r.s.mtu(link, 247, true);
        eq(r.transport.writes.size(), 1);
        ok(Arrays.equals(r.transport.writes.get(0), login), "whole login in one write");
        r.ack(link, 1);
        r.tickTo(r.elapsed[0] + 3000, false);
        eq(r.transport.writes.size(), 1); // no heartbeat before acceptance
        // MTU 23: three 20-byte chunks, each after the previous acknowledgement.
        Rig m = new Rig().withLogin();
        Object ml = m.subscribe(BIKE);
        m.s.mtu(ml, 23, true);
        eq(m.transport.writes.size(), 1);
        m.ack(ml, 1);
        eq(m.transport.writes.size(), 2);
        m.ack(ml, 1);
        eq(m.transport.writes.size(), 3);
        for (byte[] w : m.transport.writes) eq(w.length, 20);
        ok(Arrays.equals(concat(m.transport.writes), login), "chunks rebuild the login");
        // MTU request refused: 20-byte chunks start at once; a late MTU answer is ignored.
        Rig f = new Rig().withLogin();
        f.transport.mtuRefused = true;
        Object fl = f.subscribe(BIKE);
        eq(f.transport.writes.size(), 1);
        eq(f.transport.writes.get(0).length, 20);
        f.s.mtu(fl, 247, true);
        eq(f.transport.writes.size(), 1);
        // MTU change failed: 20-byte chunks.
        Rig z = new Rig().withLogin();
        Object zl = z.subscribe(BIKE);
        z.s.mtu(zl, 0, false);
        eq(z.transport.writes.get(0).length, 20);
    }

    static void loginAccept() throws Exception {
        Rig r = new Rig().withLogin();
        Object link = r.loginSent();
        r.reply(link, 1);
        eq(r.s.message(), "Connected · waiting for data");
        ok(!r.s.loggingIn(), "logged in");
        eq(r.transport.writes.size(), 2);
        byte[] a = r.transport.writes.get(1);
        ok(starts(a, 0xA6, 0x01, 0x05, 0x8A, 0x08), "heartbeat A");
        eq(a.length, 15);
        eq(u(a, 12), 0xAA);
        eq(u(a, 13), 0);
        r.ack(link, 1);
        byte[] b = r.transport.writes.get(2);
        ok(starts(b, 0xA6, 0x01, 0x05, 0x8B, 0x02), "heartbeat B");
        eq(u(b, 7), 0);
        // Telemetry before the reply accepts and counts as a packet.
        Rig t = new Rig().withLogin();
        Object tl = t.loginSent();
        t.feed(tl, 1, engine(1500, 20, 191, 64));
        ok(!t.s.loggingIn(), "accepted by telemetry");
        eq(t.s.packets(), 1);
        eq(t.s.message(), "Connected · receiving telemetry");
    }

    static void loginReject() throws Exception {
        Rig r = new Rig().withLogin();
        ok(r.s.startTrip(BIKE, false), "trip");
        Object link = r.transport.last();
        r.succeed(link);
        r.s.mtu(link, 247, true);
        r.ack(link, 1);
        File dir = r.s.trip().dir();
        r.reply(link, 0);
        eq(r.s.message(), Session.LOGIN_REJECTED);
        ok(r.transport.closed.contains(link) && !r.s.linked() && !r.s.recording(), "closed and trip ended");
        eq(r.host.reason, "Login rejected");
        ok(TripStore.metadata(dir).contains("\"reason\":\"Login rejected\""), TripStore.metadata(dir));
        int calls = r.transport.calls.size();
        r.tickTo(r.elapsed[0] + 60_000, false);
        eq(r.transport.calls.size(), calls);
        ok(r.s.connect(BIKE), "connect again");
        eq(r.transport.calls.size(), calls + 1);
    }

    static void loginNoAnswer() throws Exception {
        Rig r = new Rig().withLogin();
        Object link = r.subscribe(BIKE);
        long sub = r.elapsed[0];
        r.s.mtu(link, 247, true);
        r.ack(link, 1);
        r.tickTo(sub + 5_999, false);
        ok(r.s.loggingIn() && !r.s.reconnecting(), "still logging in");
        r.tickTo(sub + 6_000, false);
        eq(r.s.message(), Session.LOGIN_NO_ANSWER + " " + Session.RECONNECTING);
        ok(r.s.reconnecting(), "reconnecting");
        int calls = r.transport.calls.size();
        long dropT = r.elapsed[0];
        r.tickTo(dropT + 1_999, false);
        eq(r.transport.calls.size(), calls);
        r.tickTo(dropT + 2_000, false);
        eq(r.transport.calls.size(), calls + 1);
        eq(r.transport.calls.get(calls).at, dropT + 2_000);
    }

    static void loginReplyNotRecorded() throws Exception {
        Rig r = new Rig().withLogin();
        ok(r.s.startTrip(BIKE, false), "trip");
        Object link = r.transport.last();
        r.succeed(link);
        r.s.mtu(link, 247, true);
        r.ack(link, 1);
        File dir = r.s.trip().dir();
        int rows = r.s.meter.rows.size();
        r.reply(link, 1);
        eq(r.s.meter.rows.size(), rows);
        eq(r.s.packets(), 0);
        r.reply(link, 1);
        eq(r.s.meter.rows.size(), rows);
        eq(r.s.packets(), 0);
        r.advance(14);
        r.feed(link, 1, engine(1200, 5, 191, 20));
        eq(r.s.packets(), 1);
        eq(r.s.meter.rows.size(), rows + 1);
        r.s.stopTrip(r.host.trip, "Stopped by user");
        eq(lines(dir, "ecu").size(), 1);
    }

    static void noLogin() throws Exception {
        Rig r = new Rig().logins(Collections.<String>emptyList());
        r.subscribe(BIKE);
        long sub = r.elapsed[0];
        ok(r.transport.writes.isEmpty() && r.transport.mtuCalls == 0, "no bike writes without a login");
        eq(r.s.message(), "Connected · waiting for data");
        ok(!r.s.needsLogin(), "not yet");
        r.tickTo(sub + Session.SILENT_MS, false);
        ok(r.s.reconnecting() && r.s.needsLogin(), "silent bike may need its login");
        ok(r.s.saveLogin(BIKE, CREDS), "saved");
        ok(!r.s.needsLogin(), "login saved");
        // Telemetry clears it (no login store at all).
        Rig t = new Rig();
        t.subscribe(BIKE);
        t.tickTo(t.elapsed[0] + Session.SILENT_MS, false);
        ok(t.s.needsLogin() && t.s.login(BIKE) == null, "needs login");
        long d = t.elapsed[0];
        t.tickTo(d + 2000, false);
        Object next = t.transport.last();
        t.succeed(next);
        t.feed(next, 1, engine(1200, 5, 191, 20));
        ok(!t.s.needsLogin(), "telemetry clears it");
        ok(!t.s.saveLogin(BIKE, CREDS), "no store, no save");
    }

    static void heartbeat() throws Exception {
        Rig r = new Rig().withLogin();
        r.autoAck = true;
        Object link = r.subscribe(BIKE);
        r.s.mtu(link, 247, true);
        r.runDue();
        r.reply(link, 1);
        long acc = r.elapsed[0];
        r.runDue();
        r.tickTo(acc + 3_000, false);
        List<byte[]> as = beats(r, 0x8A), bs = beats(r, 0x8B);
        eq(as.size(), 4);
        eq(bs.size(), 4);
        for (int i = 0; i < 4; i++) { eq(u(as.get(i), 13), i); eq(u(bs.get(i), 7), i); }
        r.feed(link, 1, engine(1200, 5, 191, 20)); // keeps the no-telemetry check quiet
        r.tickTo(acc + 256_000, false);
        as = beats(r, 0x8A);
        eq(as.size(), 257);
        eq(u(as.get(255), 13), 255);
        eq(u(as.get(256), 13), 0);
        eq(u(beats(r, 0x8B).get(256), 7), 0);
        // After a drop no more heartbeat writes.
        r.s.connection(link, false, false, 8);
        int w = r.transport.writes.size();
        r.tickTo(r.elapsed[0] + 5_000, false);
        eq(r.transport.writes.size(), w);
        // Acks withheld: at most four frames queued, skipped ticks keep the counter.
        Rig h = new Rig().withLogin();
        Object hl = h.loginSent();
        h.reply(hl, 1);
        long a = h.elapsed[0];
        h.tickTo(a + 5_000, false);
        eq(h.transport.writes.size(), 2); // login, A0 in flight
        h.ack(hl, 10);
        eq(h.transport.writes.size(), 5);
        List<byte[]> f = h.transport.writes.subList(1, 5);
        ok(starts(f.get(0), 0xA6, 1, 5, 0x8A) && starts(f.get(1), 0xA6, 1, 5, 0x8B)
                && starts(f.get(2), 0xA6, 1, 5, 0x8A) && starts(f.get(3), 0xA6, 1, 5, 0x8B), "A0 B0 A1 B1");
        eq(u(f.get(0), 13), 0);
        eq(u(f.get(1), 7), 0);
        eq(u(f.get(2), 13), 1);
        eq(u(f.get(3), 7), 1);
        h.tickTo(a + 6_000, false);
        eq(h.transport.writes.size(), 6);
        eq(u(h.transport.writes.get(5), 13), 2);
    }

    static void writeRefused() throws Exception {
        Rig r = new Rig().withLogin();
        r.transport.writeRefusals = 3;
        Object link = r.subscribe(BIKE);
        r.s.mtu(link, 247, true);
        for (int i = 0; i < 2; i++) { r.advance(50); r.runDue(); }
        eq(r.transport.writes.size(), 0);
        r.advance(50);
        r.runDue();
        eq(r.transport.writes.size(), 1);
        ok(r.s.loggingIn(), "still logging in");
        Rig f = new Rig().withLogin();
        f.transport.writeRefusals = 21;
        Object fl = f.subscribe(BIKE);
        f.s.mtu(fl, 247, true);
        for (int i = 0; i < 25; i++) { f.advance(50); f.runDue(); }
        ok(f.s.reconnecting() && f.s.message().startsWith(Session.LOGIN_NO_ANSWER), f.s.message());
        eq(f.transport.writes.size(), 0);
    }

    static void writeFailed() throws Exception {
        Rig r = new Rig().withLogin();
        Object link = r.subscribe(BIKE);
        r.s.mtu(link, 247, true);
        r.s.written(link, false, 133);
        ok(r.s.reconnecting() && r.transport.closed.contains(link), "failed login write drops");
        Rig h = new Rig().withLogin();
        Object hl = h.loginSent();
        h.reply(hl, 1);
        eq(h.transport.writes.size(), 2);
        h.s.written(hl, false, 133);
        eq(h.transport.writes.size(), 3);
        ok(starts(h.transport.writes.get(2), 0xA6, 1, 5, 0x8B) && h.s.subscribed(), "next frame still sent");
    }

    static void loginStale() throws Exception {
        Rig r = new Rig().withLogin();
        Object old = r.subscribe(BIKE);
        r.transport.writeRefusals = 1;
        r.s.mtu(old, 247, true); // refused once: a retry is scheduled for the old link
        r.s.connection(old, false, false, 8);
        r.advance(2000);
        r.s.tick();
        Object next = r.transport.last();
        ok(next != old, "retry link");
        r.succeed(next);
        ok(r.s.loggingIn(), "logging in on the new link");
        int w = r.transport.writes.size();
        r.s.mtu(old, 247, true);
        r.s.written(old, true, 0);
        r.advance(100);
        r.runDue();
        eq(r.transport.writes.size(), w);
        r.s.mtu(next, 247, true);
        eq(r.transport.writes.size(), w + 1);
        eq(r.transport.writeLinks.get(w), next);
    }

    static void saveLogin() throws Exception {
        Rig r = new Rig().logins(Collections.<String>emptyList());
        Object link = r.subscribe(BIKE);
        r.feed(link, 1, engine(1200, 5, 191, 20));
        ok(r.s.saveLogin(BIKE, CREDS), "saved");
        ok(r.s.reconnecting(), "reconnects with the new login");
        eq(r.loginSaves.get(r.loginSaves.size() - 1), Arrays.asList(BIKE + "," + UNIT + "," + PASSKEY));
        eq(r.s.login(BIKE), CREDS);
        Rig f = new Rig().logins(Collections.<String>emptyList());
        f.loginSaveFails = true;
        f.subscribe(BIKE);
        ok(!f.s.saveLogin(BIKE, CREDS), "save failed");
        eq(f.s.message(), Session.LOGIN_SAVE_FAILED);
        ok(!f.s.reconnecting() && f.s.subscribed(), "no reconnect");
        Rig o = new Rig().logins(Collections.<String>emptyList());
        o.subscribe(BIKE);
        ok(o.s.saveLogin(OTHER, CREDS), "other bike saved");
        ok(!o.s.reconnecting() && o.s.subscribed(), "other bike: no reconnect");
        // Forget deletes the login.
        Rig g = new Rig().withLogin();
        g.s.forget(BIKE);
        ok(g.s.login(BIKE) == null, "login forgotten");
        eq(g.loginSaves.get(g.loginSaves.size() - 1), Collections.emptyList());
    }

    static void loginDropLimit() throws Exception {
        Rig r = new Rig().withLogin();
        Object link = r.loginSent();
        r.reply(link, 1);
        r.feed(link, 1, engine(1200, 5, 191, 20));
        ok(r.s.startTrip(BIKE, false), "trip");
        File dir = r.s.trip().dir();
        r.advance(100);
        r.s.connection(link, false, false, 8);
        long drop = r.elapsed[0];
        int seen = r.transport.calls.size(), subscribed = 0;
        while (r.s.recording() && r.elapsed[0] < drop + Session.DROP_LIMIT_MS + 1000) {
            r.advance(250);
            r.s.tick();
            while (seen < r.transport.calls.size()) { r.succeed(r.transport.calls.get(seen++).link); subscribed++; }
        }
        ok(!r.s.recording() && subscribed > 3, "trip ended after " + subscribed + " login attempts");
        eq(r.elapsed[0], drop + Session.DROP_LIMIT_MS);
        ok(TripStore.metadata(dir).contains("\"reason\":\"Disconnected\""), TripStore.metadata(dir));
        String ev = lines(dir, "events").toString();
        eq(ev.split("bt_lost", -1).length - 1, 1);
        eq(ev.split("bt_restored", -1).length - 1, 0);
        // An accepted attempt restores at acceptance, not at subscription.
        for (int accept = 0; accept < 2; accept++) {
            Rig a = new Rig().withLogin();
            Object al = a.loginSent();
            a.reply(al, 1);
            a.s.startTrip(BIKE, false);
            File ad = a.s.trip().dir();
            a.s.connection(al, false, false, 8);
            a.tickTo(a.elapsed[0] + 2000, false);
            Object next = a.transport.last();
            a.succeed(next);
            a.s.mtu(next, 247, true);
            a.ack(next, 1);
            if (accept == 1) a.reply(next, 1);
            a.s.stopTrip(a.host.trip, "Stopped by user");
            String aev = lines(ad, "events").toString();
            eq(aev.split("bt_restored", -1).length - 1, accept);
        }
    }

    static void splitReply() throws Exception {
        Rig r = new Rig().withLogin();
        Object link = r.loginSent();
        r.s.data(link, new byte[]{0x5A, 0x01, 0x7F, 0x01});
        ok(r.s.loggingIn(), "fragment does not accept");
        eq(r.s.message(), Session.LOGGING_IN);
        eq(r.s.packets(), 0);
        r.s.data(link, new byte[]{0x01, 0x01, 0x00, 0x23});
        ok(!r.s.loggingIn(), "accepted after the second half");
        eq(r.s.message(), "Connected · waiting for data");
        eq(r.s.packets(), 0);
        long acc = r.elapsed[0];
        r.tickTo(acc + Session.SILENT_MS - 1, false);
        ok(r.s.subscribed(), "not yet");
        r.tickTo(acc + Session.SILENT_MS, false);
        ok(r.s.reconnecting() && !r.s.needsLogin(), "no-telemetry drop after acceptance");
    }

    /** #17: bt_lost only after the trip's link first subscribed. */
    static void tripLinkedOnly() throws Exception {
        Rig r = new Rig();
        ok(r.s.startTrip(BIKE, false), "trip");
        File dir = r.s.trip().dir();
        r.tickTo(r.elapsed[0] + Session.CONNECT_MS, false);
        ok(r.s.reconnecting() && r.s.recording(), "timed out, still recording");
        r.tickTo(r.elapsed[0] + 2000, false);
        Object link = r.transport.last();
        r.succeed(link);
        r.feed(link, 1, engine(1200, 5, 191, 20));
        r.advance(100);
        r.s.connection(link, false, false, 8);
        r.tickTo(r.elapsed[0] + 2000, false);
        r.succeed(r.transport.last());
        r.s.stopTrip(r.host.trip, "Stopped by user");
        List<String> ev = lines(dir, "events");
        String all = ev.toString();
        eq(all.split("bt_lost", -1).length - 1, 1);
        eq(all.split("bt_restored", -1).length - 1, 1);
        ok(all.indexOf("bt_lost") < all.indexOf("bt_restored"), all);
    }

    /** 1uf: telemetry before the MTU answer accepts, but the login still goes out first, whole, before any heartbeat. */
    static void telemetryBeforeMtu() throws Exception {
        byte[] login = BikeLogin.loginFrame(CREDS, PHONE);
        Rig r = new Rig().withLogin();
        Object link = r.subscribe(BIKE);
        r.feed(link, 1, engine(1500, 20, 191, 64));
        ok(!r.s.loggingIn() && r.s.packets() == 1, "accepted by telemetry");
        eq(r.transport.writes.size(), 1);
        ok(starts(r.transport.writes.get(0), 0xAA, 0x01, 0x7F, 0x00), "login first");
        r.s.mtu(link, 247, true); // late MTU answer queues nothing more
        r.tickTo(r.elapsed[0] + 3_000, false);
        eq(r.transport.writes.size(), 1);
        r.ack(link, 1);
        r.ack(link, 1);
        eq(r.transport.writes.size(), 3);
        ok(Arrays.equals(concat(r.transport.writes), login), "whole login before any heartbeat");
        r.ack(link, 1);
        eq(r.transport.writes.size(), 4);
        ok(starts(r.transport.writes.get(3), 0xA6, 0x01, 0x05, 0x8A), "then the heartbeat");
        eq(beats(r, 0x8A).size() + beats(r, 0x8B).size(), 1);
    }

    /** drw: a reject reply ends the trip and disconnects however the bike splits it from telemetry. */
    static void rejectWithTelemetry() throws Exception {
        byte[] no = BikeLogin.frame(0x5A, 0x7F01, new byte[]{0}, 0), tel = frame(1, engine(1500, 20, 191, 64));
        byte[] noThenTel = concat(Arrays.asList(no, tel)), telThenNo = concat(Arrays.asList(tel, no));
        for (int v = 0; v < 4; v++) {
            Rig r = new Rig().withLogin();
            ok(r.s.startTrip(BIKE, false), "trip");
            Object link = r.transport.last();
            r.succeed(link);
            r.s.mtu(link, 247, true);
            r.ack(link, 1);
            File dir = r.s.trip().dir();
            if (v == 0) r.s.data(link, noThenTel);
            else if (v == 1) r.s.data(link, telThenNo);
            else if (v == 2) { r.s.data(link, no); r.s.data(link, tel); }
            else { r.s.data(link, tel); r.s.data(link, no); }
            eq(r.s.message(), Session.LOGIN_REJECTED);
            ok(r.transport.closed.contains(link) && !r.s.linked() && !r.s.recording(), "variant " + v + " disconnects");
            eq(r.host.reason, "Login rejected");
            ok(TripStore.metadata(dir).contains("\"reason\":\"Login rejected\""), "variant " + v + " " + TripStore.metadata(dir));
            int calls = r.transport.calls.size();
            r.tickTo(r.elapsed[0] + 60_000, false);
            eq(r.transport.calls.size(), calls);
        }
    }

    /** qj9: after acceptance, login-reply bytes (whole or split) never count as telemetry or stop the silence check. */
    static void splitReplyAfterAccept() throws Exception {
        for (int v = 0; v < 2; v++) {
            Rig r = new Rig().withLogin();
            Object link = r.loginSent();
            r.reply(link, 1);
            long acc = r.elapsed[0];
            if (v == 0) {
                r.s.data(link, new byte[]{0x5A, 0x01, 0x7F, 0x01});
                r.s.data(link, new byte[]{0x01, 0x01, 0x00, 0x23});
            } else {
                r.reply(link, 1);
            }
            eq(r.s.packets(), 0);
            eq(r.s.message(), "Connected · waiting for data");
            r.tickTo(acc + Session.SILENT_MS, false);
            ok(r.s.reconnecting(), "variant " + v + ": silence drop still fires");
        }
        // Real telemetry split across notifications still counts once complete.
        Rig t = new Rig().withLogin();
        Object tl = t.loginSent();
        t.reply(tl, 1);
        byte[] f = frame(1, engine(1500, 20, 191, 64));
        t.s.data(tl, Arrays.copyOfRange(f, 0, 10));
        eq(t.s.packets(), 0);
        t.s.data(tl, Arrays.copyOfRange(f, 10, f.length));
        eq(t.s.packets(), 1);
        eq(t.s.message(), "Connected · receiving telemetry");
    }

    /** eq4: a failed or refused login chunk drops the link even after early telemetry accepted; heartbeats never follow. */
    static void loginChunkFailsAfterAccept() throws Exception {
        // Failed write callback on the first or a later login chunk (login queued by accept()).
        for (int acks = 0; acks < 3; acks++) {
            Rig r = new Rig().withLogin();
            Object link = r.subscribe(BIKE);
            r.feed(link, 1, engine(1500, 20, 191, 64));
            ok(!r.s.loggingIn(), "accepted by telemetry");
            r.ack(link, acks);
            eq(r.transport.writes.size(), acks + 1);
            r.s.written(link, false, 133);
            ok(r.s.reconnecting() && r.transport.closed.contains(link), "chunk " + acks + " failure drops");
            eq(r.s.message(), Session.RECONNECTING);
            eq(beats(r, 0x8A).size() + beats(r, 0x8B).size(), 0);
            r.tickTo(r.elapsed[0] + 1_500, false);
            eq(r.transport.writes.size(), acks + 1);
        }
        // Failed write on a login queued by mtu() still drops (unchanged path).
        Rig m = new Rig().withLogin();
        Object ml = m.subscribe(BIKE);
        m.s.mtu(ml, 23, true);
        m.ack(ml, 1);
        m.s.written(ml, false, 133);
        ok(m.s.reconnecting(), "mtu-queued login chunk failure drops");
        // Refused writes after early acceptance: 20 retries then a login drop, never a heartbeat.
        Rig f = new Rig().withLogin();
        Object fl = f.subscribe(BIKE);
        f.transport.writeRefusals = 21;
        f.feed(fl, 1, engine(1500, 20, 191, 64));
        for (int i = 0; i < 25; i++) { f.advance(50); f.runDue(); }
        ok(f.s.reconnecting() && f.s.message().startsWith(Session.LOGIN_NO_ANSWER), f.s.message());
        eq(f.transport.writes.size(), 0);
        // A failed heartbeat write still just skips that frame.
        Rig h = new Rig().withLogin();
        Object hl = h.subscribe(BIKE);
        h.feed(hl, 1, engine(1500, 20, 191, 64));
        h.ack(hl, 3);
        eq(h.transport.writes.size(), 4);
        h.s.written(hl, false, 133);
        eq(h.transport.writes.size(), 5);
        ok(starts(h.transport.writes.get(4), 0xA6, 1, 5, 0x8B) && h.s.subscribed(), "heartbeat failure skips the frame");
    }

    // ---- v0.7: automatic trips, calibration and trip statistics ----

    static Rig auto() throws IOException { Rig r = new Rig(); r.s.autoTrips(true); return r; }

    /** Feeds a 0x1 record at {@code speed} every 500 ms for {@code ms}, preceded by a fuel-flow record. */
    static void drive(Rig r, Object link, int speed, long ms) {
        for (long t = 0; t < ms; t += 500) {
            r.advance(500);
            r.feed(link, 0x23e, new byte[]{0, 28});
            r.feed(link, 1, engine(4000, speed, 191, 20));
        }
    }

    static int count(String all, String what) { return all.split(java.util.regex.Pattern.quote(what), -1).length - 1; }

    static void autoStart() throws Exception {
        Rig r = auto();
        Object link = r.subscribe(BIKE);
        ok(!r.s.busy() && r.host.promoted == 0, "no trip before telemetry");
        r.feed(link, 1, engine(1200, 0, 191, 20));
        ok(r.s.recording() && r.s.autoTrip() && r.host.promoted == 1 && r.host.started == 1, "first telemetry starts an auto trip");
        ok(r.s.stats() != null && r.s.window() != null && r.s.alerts != null, "live stats while recording");
        File dir = r.s.trip().dir();
        ok(TripStore.auto(dir), "auto marker written");
        r.advance(100);
        r.feed(link, 1, engine(1200, 0, 191, 20));
        eq(r.host.started, 1);
        // Auto trips off: nothing starts.
        Rig d = new Rig();
        Object dl = d.subscribe(BIKE);
        d.feed(dl, 1, engine(1200, 0, 191, 20));
        ok(!d.s.busy() && !d.s.autoTrip() && d.host.promoted == 0 && d.s.stats() == null, "off: nothing starts");
        // Login rejected: no trip.
        Rig l = new Rig().withLogin();
        l.s.autoTrips(true);
        Object ll = l.loginSent();
        ok(!l.s.busy(), "no trip while logging in");
        l.reply(ll, 0);
        ok(!l.s.busy() && l.host.promoted == 0, "rejected login: no trip");
        // Accepted login without telemetry: no trip until telemetry arrives.
        Rig a = new Rig().withLogin();
        a.s.autoTrips(true);
        Object al = a.loginSent();
        a.reply(al, 1);
        ok(!a.s.busy(), "accepted login alone starts nothing");
        a.feed(al, 1, engine(1200, 0, 191, 20));
        ok(a.s.recording() && a.s.autoTrip(), "telemetry after login starts the trip");
        // No telemetry: the silence drop starts nothing.
        Rig q = auto();
        q.subscribe(BIKE);
        q.tickTo(q.elapsed[0] + Session.SILENT_MS + 500, false);
        ok(!q.s.busy() && q.host.promoted == 0, "silent bike: no trip");
        // Android refuses the foreground service: no trip and no retry on every packet.
        Rig f = auto();
        f.host.refuse = true;
        Object fl = f.subscribe(BIKE);
        f.feed(fl, 1, engine(1200, 0, 191, 20));
        f.advance(100);
        f.feed(fl, 1, engine(1200, 0, 191, 20));
        ok(!f.s.busy() && f.host.promoted == 1, "refused once, not retried");
        // A manual Start before telemetry stays manual.
        Rig m = auto();
        Object ml = m.subscribe(BIKE);
        ok(m.s.startTrip(BIKE, false), "manual start");
        m.feed(ml, 1, engine(1200, 0, 191, 20));
        ok(m.s.recording() && !m.s.autoTrip() && m.host.started == 1 && m.host.promoted == 0, "manual trip not auto");
        ok(!TripStore.auto(m.s.trip().dir()), "no auto marker on manual trip");
        // The GPS choice applies to auto trips.
        Rig g = auto();
        g.host.gpsChoice = true;
        Object gl = g.subscribe(BIKE);
        g.feed(gl, 1, engine(1200, 0, 191, 20));
        ok(g.s.recording() && g.s.tripGps() && g.host.gps, "auto trip uses GPS choice");
    }

    static void autoStop() throws Exception {
        Rig r = auto();
        Object link = r.subscribe(BIKE);
        r.feed(link, 1, engine(4000, 60, 191, 20));
        File dir = r.s.trip().dir();
        drive(r, link, 60, 40_000);
        r.s.connection(link, false, false, 8);
        ok(r.s.recording() && r.s.reconnecting(), "drop keeps the auto trip");
        r.tickTo(r.elapsed[0] + 2000, false);
        Object next = r.transport.last();
        r.succeed(next);
        r.advance(100);
        r.feed(next, 1, engine(4000, 60, 191, 20));
        ok(r.s.recording() && r.s.trip().dir().equals(dir) && r.host.started == 1, "reconnect within 5 min continues");
        r.s.connection(next, false, false, 19);
        long drop = r.elapsed[0];
        r.tickTo(drop + Session.DROP_LIMIT_MS, true);
        ok(!r.s.recording(), "ended after 5 min");
        ok(TripStore.metadata(dir).contains("\"reason\":\"Disconnected\""), TripStore.metadata(dir));
        String ev = lines(dir, "events").toString();
        ok(ev.contains("bt_lost") && ev.contains("bt_restored") && count(ev, "0,auto_start,,") == 1, ev);
        ok(ev.contains(",auto_stop:Disconnected · GATT 19,,") && ev.indexOf("auto_stop") < ev.indexOf(",end,"), ev);
        // The bike returning later is a new connection: a new auto trip.
        Object bg = r.transport.last();
        r.succeed(bg);
        r.feed(bg, 1, engine(1200, 0, 191, 20));
        ok(r.s.recording() && r.s.autoTrip() && !r.s.trip().dir().equals(dir), "new auto trip after reconnect");
        // Disconnect ends at once.
        Rig x = auto();
        Object xl = x.subscribe(BIKE);
        x.feed(xl, 1, engine(4000, 60, 191, 20));
        File xd = x.s.trip().dir();
        drive(x, xl, 60, 40_000);
        x.s.disconnect("Disconnected. Reconnect when ready.");
        ok(!x.s.recording() && !x.s.autoTrip(), "disconnect ends at once");
        ok(lines(xd, "events").toString().contains("auto_stop:Disconnected. Reconnect when ready."), lines(xd, "events").toString());
    }

    static void autoDiscard() throws Exception {
        // Auto trip of 0.3 km: deleted at its end.
        Rig r = auto();
        Object link = r.subscribe(BIKE);
        r.feed(link, 1, engine(4000, 36, 191, 20));
        File dir = r.s.trip().dir();
        drive(r, link, 36, 30_000);
        double km = r.s.stats().distanceKm();
        ok(km > 0.25 && km < 0.35, "0.3 km " + km);
        r.s.disconnect("Disconnected. Reconnect when ready.");
        ok(!dir.exists() && TripStore.list(r.root).isEmpty(), "short auto trip deleted");
        ok(r.s.lastTrip() == null && r.host.healths.isEmpty(), "no last trip or health entry for a discarded trip");
        // Manual trip of 0.3 km: kept with a summary.
        Rig m = new Rig();
        Object ml = m.subscribe(BIKE);
        m.s.startTrip(BIKE, false);
        File md = m.s.trip().dir();
        m.feed(ml, 1, engine(4000, 36, 191, 20));
        drive(m, ml, 36, 30_000);
        m.s.stopTrip(m.host.trip, "Stopped by user");
        TripStats.Summary ms = TripStats.Summary.parse(TripStore.summaryOf(md));
        ok(md.exists() && ms != null && !ms.auto && ms.km > 0.25 && ms.km < 0.35 && !TripStore.auto(md), "manual short trip kept");
        ok(BIKE.equals(ms.bike) && BIKE.equals(TripStore.bikeOf(md)), "manual trip summary and folder carry the bike key");
        ok(m.host.healths.size() == 1 && BIKE.equals(m.host.healthKey), "health entry for a kept trip");
        // Auto trip of 0.6 km: kept, marked auto.
        Rig k = auto();
        Object kl = k.subscribe(BIKE);
        k.feed(kl, 1, engine(4000, 36, 191, 20));
        File kd = k.s.trip().dir();
        drive(k, kl, 36, 60_000);
        k.s.disconnect("Disconnected. Reconnect when ready.");
        TripStats.Summary ks = TripStats.Summary.parse(TripStore.summaryOf(kd));
        ok(kd.exists() && ks != null && ks.auto && ks.km >= 0.5 && TripStore.auto(kd), "long auto trip kept");
        ok(BIKE.equals(ks.bike) && BIKE.equals(TripStore.bikeOf(kd)), "auto trip summary and folder carry the bike key");
        eq(k.s.lastTrip(), kd);
    }

    static void autoRearm() throws Exception {
        Rig r = auto();
        Object link = r.subscribe(BIKE);
        r.feed(link, 1, engine(1200, 0, 191, 20));
        ok(r.s.autoTrip(), "auto");
        r.s.stopTrip(r.host.trip, "Stopped by user");
        r.advance(500);
        r.feed(link, 1, engine(1200, 0, 191, 20));
        r.advance(500);
        r.feed(link, 1, engine(1200, 0, 191, 20));
        ok(!r.s.busy() && r.host.started == 1, "no auto start after a manual stop while connected");
        ok(r.s.startTrip(BIKE, false) && r.s.recording() && !r.s.autoTrip(), "manual Start still works");
        r.s.stopTrip(r.host.trip, "Stopped by user");
        r.s.disconnect("Disconnected. Reconnect when ready.");
        Object again = r.subscribe(BIKE);
        r.feed(again, 1, engine(1200, 0, 191, 20));
        ok(r.s.recording() && r.s.autoTrip(), "next connection starts an auto trip");
        // Stopped from the notification counts as a manual stop too.
        Rig n2 = auto();
        Object nl = n2.subscribe(BIKE);
        n2.feed(nl, 1, engine(1200, 0, 191, 20));
        n2.s.stopTrip(n2.host.trip, "Stopped from notification");
        n2.advance(500);
        n2.feed(nl, 1, engine(1200, 0, 191, 20));
        ok(!n2.s.busy(), "notification stop re-arms only on the next connection");
        // Switching Auto trips off while connected stops new auto trips.
        Rig o = auto();
        o.s.autoTrips(false);
        Object ol = o.subscribe(BIKE);
        o.feed(ol, 1, engine(1200, 0, 191, 20));
        ok(!o.s.busy() && !o.s.autoTrips, "setting off");
        // Stop while an auto trip is still arming counts as a manual stop.
        Rig w = auto();
        w.queueIo = true;
        Object wl = w.subscribe(BIKE);
        w.feed(wl, 1, engine(1200, 0, 191, 20));
        ok(w.s.arming() && w.s.autoTrip(), "auto trip arming");
        w.s.stopTrip(w.s.tripGeneration(), "Stopped by user");
        w.drain();
        w.drain();
        w.advance(500);
        w.feed(wl, 1, engine(1200, 0, 191, 20));
        w.drain();
        w.drain();
        ok(!w.s.busy() && !w.s.arming() && TripStore.list(w.root).isEmpty(), "no new auto trip after a stop while arming");
    }

    static byte[] engineFi(int rpm, int speed, int count, int code) {
        byte[] d = engine(rpm, speed, 191, 20);
        d[23] = (byte) count; d[24] = (byte) (code >> 8); d[25] = (byte) code;
        return d;
    }

    static void tripEndRecords() throws Exception {
        Rig r = auto();
        Object link = r.subscribe(BIKE);
        r.feed(link, 1, engine(0, 0, 172, 0)); // key on, engine off, 12.6 V
        File dir = r.s.trip().dir();
        long wallStart = r.wall[0];
        for (int i = 0; i < 40; i++) { r.advance(100); r.feed(link, 1, engine(0, 0, 172, 0)); }
        drive(r, link, 36, 60_000);
        r.advance(500);
        r.feed(link, 1, engineFi(4000, 36, 1, 0x0123));
        ok(r.s.alerts.active().size() == 1 && "0123".equals(r.s.alerts.active().get(0).code), "FI alert active");
        r.s.stopTrip(r.host.trip, "Stopped by user");
        String ev = lines(dir, "events").toString();
        ok(ev.contains(",fi_code:0123,36,"), ev);
        TripStats.Summary s = TripStats.Summary.parse(TripStore.summaryOf(dir));
        ok(s != null && s.auto && s.startUtc == wallStart && s.fuelL > 0 && s.kmL > 30 && s.kmL < 40, "summary " + TripStore.summaryOf(dir));
        ok(Math.abs(s.restV - 172 * 18.75 / 256) < 0.01, "rest V " + s.restV);
        ok(r.host.healths.size() == 1, "health entry");
        HealthLog.Entry h = r.host.healths.get(0);
        ok(h.utc == wallStart && Math.abs(h.restV - s.restV) < 1e-9 && Math.abs(h.chargingV - 191 * 18.75 / 256) < 0.01, "health values");
        eq(r.host.healthKey, BIKE);
        ok(r.s.stats() == null && !r.s.autoTrip(), "stats cleared after the trip");
        // Alerts are present without a trip too.
        Rig n = new Rig();
        Object nl = n.subscribe(BIKE);
        n.feed(nl, 1, engineFi(1200, 0, 1, 0x0123));
        ok(n.s.alerts.active().size() == 1, "alerts without trip");
    }

    static void calibrationLive() throws Exception {
        ThrottleCal cal = new ThrottleCal(0.64, 4.10, Double.NaN);
        Rig r = auto();
        r.s.calibrations(k -> BIKE.equals(k) ? cal : null);
        Object link = r.subscribe(BIKE);
        ok(r.s.meter.calibration == cal, "current bike's calibration loaded on connect");
        r.feed(link, 1, engine(0, 0, 172, 0));
        File dir = r.s.trip().dir();
        r.s.calibration(null);
        ok(r.s.meter.calibration == null && r.s.recording(), "reset keeps recording");
        r.s.calibration(cal);
        for (int i = 0; i < 100; i++) { r.advance(100); r.feed(link, 1, engine(0, 0, 172, 0)); }
        ok(r.s.recording() && r.s.stats() != null && r.s.stats().maxRpm() == 0, "calibration suppresses nothing");
        r.s.disconnect("Disconnected. Reconnect when ready.");
        ok(!dir.exists(), "parked calibration trip discarded by the 0.5 km rule");
        r.subscribe(OTHER);
        ok(r.s.meter.calibration == null, "bike change loads that bike's calibration");
    }

    static void liveWindow() throws Exception {
        Rig r = new Rig();
        Object link = r.subscribe(BIKE);
        for (int i = 0; i <= 10; i++) { r.feed(link, 1, engine(3000, i * 2, 191, 20)); r.advance(100); }
        ok(Math.abs(r.s.window().accel() - 20) < 1e-9 && !r.s.busy(), "window works without a trip " + r.s.window().accel());
        r.s.disconnect("Disconnected. Reconnect when ready.");
        r.subscribe(BIKE);
        ok(Double.isNaN(r.s.window().accel()), "new connection, new window");
    }
}
