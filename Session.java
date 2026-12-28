package local.gearlink;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;

/**
 * Production connection and recording controller. Every method runs on one serialized thread;
 * Android callbacks are posted there by RecorderService. File work goes through {@code io}.
 */
final class Session {
    interface Transport {
        /** Opens a GATT link; {@code background} asks Android to connect whenever the bike appears. */
        Object connect(String key, boolean background);
        boolean discover(Object link);
        Object descriptor(Object link);
        boolean enable(Object link, Object cccd);
        void close(Object link);
        /** Requests a larger ATT MTU; false when the request could not be sent. */
        boolean mtu(Object link, int bytes);
        /** Writes one chunk to the bike's write characteristic; false when it could not be sent now. */
        boolean write(Object link, byte[] value);
        /** Runs {@code r} on the session thread after {@code ms}. */
        void after(long ms, Runnable r);
        /** Phone battery 0–100, or -1 when unknown. */
        int battery();
    }

    interface LoginFile { boolean save(List<String> lines); }

    interface History { boolean save(List<String> keys); }

    interface Disk { TripStore open(long utc, boolean gps, String header, String startup) throws IOException; }

    interface Host {
        void changed();
        /** A trip is armed: promote the service to the foreground, and start GPS when chosen. */
        void recording(int trip, boolean gps);
        /** The trip ended or never started: stop GPS and leave the foreground. */
        void idle(String reason);
        /** An automatic trip is about to arm: enter the foreground; false when Android refuses. */
        boolean promote();
        /** The GPS choice from the Start bar, applied to automatic trips. */
        boolean gps();
        /** A kept trip ended: append its battery and engine health line for the bike. */
        void health(String key, HealthLog.Entry entry);
    }

    static final long CONNECT_MS = 20000, SILENT_MS = 20000, FIX_FRESH_MS = 2000;
    static final String STORAGE_FAILED = "Storage failed or full. Recording stopped; saved rows are kept.";
    /** Quick retries start this long after a drop; then one background connect waits for the bike. */
    static final long[] RETRY_MS = {2000, 4000, 8000};
    /** A recording trip ends this long after the link dropped (or after the trip started, if later). */
    static final long DROP_LIMIT_MS = 300000;
    static final long BACKGROUND_RETRY_MS = 10000; // a failed background link is reissued at most this often
    static final String RECONNECTING = "Reconnecting…";
    static final String DISCONNECTED = "Disconnected. Reconnect when ready.";
    static final long LOGIN_MS = 6000, BEAT_MS = 1000, WRITE_RETRY_MS = 50;
    static final int MTU = 512, WRITE_RETRIES = 20, BEAT_QUEUE = 4;
    static final String LOGGING_IN = "Logging in…";
    static final String LOGIN_REJECTED = "The bike rejected the login. Check Bike login in Devices.";
    static final String LOGIN_TRIP_REASON = "Login rejected";
    static final String LOGIN_NO_ANSWER = "The bike didn't answer the login.";
    static final String NEEDS_LOGIN = "The bike sent no data. It may need its login.";
    static final String LOGIN_SAVE_FAILED = "Could not save the bike login. Try again.";

    /**
     * Set by a manual Disconnect and cleared only by Connect or a new process. Static so it survives the
     * service and Session being recreated after the activity unbinds.
     */
    private static boolean manualOff;

    /** SessionCheck only: clears the process-wide manual-disconnect flag. */
    static void resetManual() { manualOff = false; }

    final Meter meter;
    final Recent recent;
    private final LongSupplier wall, elapsed;
    private final Transport transport;
    private final History history;
    private final Disk disk;
    private final Executor io, main;
    private final Host host;

    private Dashboard.Access access = Dashboard.Access.READY;
    private final Set<String> paired = new LinkedHashSet<String>();
    private Object link, pending;
    private String key, message = "Select an Android-paired bike. Test only while parked.";
    private boolean subscribed;
    private int packets;
    private long deadline;
    // Reconnect state: dropAt >= 0 while a drop of `key` is being recovered; attempt counts direct retries.
    private long dropAt = -1, nextBackground;
    private int attempt;
    private boolean background, tripLost;
    private String[] exporting;

    // Bike login (v0.6): the login frame and heartbeats go out through one write queue.
    private BikeLogin.Store logins;
    private String phoneId;
    private LoginFile loginFile;
    private boolean loggingIn, loggedIn, mtuPending, needsLogin, writing, retryPending, tripLinked;
    private int chunk = 20, inflight, writeOffset, retries, beatCounter;
    private long nextBeat;
    private final ArrayDeque<byte[]> writes = new ArrayDeque<byte[]>();
    /** The queued login frame, by identity: a failed chunk of it drops the link whoever queued it. */
    private byte[] loginWrite;

    // Trip state. tripGeneration identifies one Start; stale callbacks carry an older value.
    private int tripGeneration;
    private boolean arming, tripGps, approximate, gpsAvailable;
    private String tripKey, gpsBlocked, gpsOff;
    private TripStore store;
    private TripAnalysis analysis;
    private long origin, lastFix = -1, lastDuration, lastRows;
    private Meter first;
    private final Set<Integer> firstIds = new HashSet<Integer>();
    private long firstWall, firstElapsed;
    private File lastTrip;
    private int finishing;

    // v0.7: automatic trips, live derived readings, alerts and per-trip statistics.
    /** Auto trips setting; off until the service loads it, so a bare Session never starts trips on its own. */
    boolean autoTrips;
    private final AutoTrip.Arm arm = new AutoTrip.Arm();
    private boolean tripAuto;
    private long tripUtc;
    private TripStats stats;
    private Derived.Window window = new Derived.Window();
    /** Regulator and FI code alerts; always present, renewed for each connection. */
    Alerts alerts = new Alerts();
    private java.util.function.Function<String, ThrottleCal> calibrations;
    private double fuelLh = Double.NaN;
    private long fuelAt = -1;
    private String dropReason;

    Session(LongSupplier wall, LongSupplier elapsed, Transport transport, History history, Disk disk,
            Executor io, Executor main, Host host, Recent recent) {
        this.wall = wall;
        this.elapsed = elapsed;
        this.transport = transport;
        this.history = history;
        this.disk = disk;
        this.io = io;
        this.main = main;
        this.host = host;
        this.recent = recent;
        this.meter = new Meter(wall, elapsed);
        meter.sink = this::row;
    }

    // ---- state for the UI ----

    String message() { return message; }
    String key() { return key; }
    private boolean engineRanOnLink; // rpm > 0 seen since the current connection was made
    boolean linked() { return link != null; }
    boolean connecting() { return link != null && !subscribed; }
    boolean subscribed() { return subscribed; }
    int packets() { return packets; }
    Dashboard.Access access() { return access; }
    boolean paired(String k) { return paired.contains(k); }
    Set<String> pairedKeys() { return new LinkedHashSet<String>(paired); }
    boolean recording() { return store != null; }
    boolean arming() { return arming; }
    boolean busy() { return store != null || arming; }
    boolean finishing() { return finishing > 0; }
    TripStore trip() { return store; }
    int tripGeneration() { return tripGeneration; }
    String tripKey() { return busy() ? tripKey : null; }
    File lastTrip() { return lastTrip; }
    long lastDuration() { return lastDuration; }
    long lastRows() { return lastRows; }
    long duration() { return store == null ? 0 : Math.max(0, elapsed.getAsLong() - origin); }
    long saved() { return store == null ? 0 : store.saved(); }
    boolean tripGps() { return tripGps; }
    void autoTrips(boolean on) { autoTrips = on; }
    /** The current trip was started automatically. */
    boolean autoTrip() { return busy() && tripAuto; }
    /** Live trip statistics, null without a recording trip. */
    TripStats stats() { return store == null ? null : stats; }
    /** Rolling Acceleration and Smoothness window for this connection. */
    Derived.Window window() { return window; }
    /** Sets the connected bike's throttle calibration; null restores the standard formula. */
    void calibration(ThrottleCal c) { meter.calibration = c; }
    /** Looks up each bike's saved calibration when it connects. */
    void calibrations(java.util.function.Function<String, ThrottleCal> lookup) {
        calibrations = lookup;
        if (key != null) meter.calibration = lookup == null ? null : lookup.apply(key);
    }
    /** A drop is being recovered: the bike is kept, not subscribed, retries or a background wait run. */
    boolean reconnecting() { return key != null && !subscribed && dropAt >= 0; }
    /** The background (Android autoConnect) link is open. */
    boolean backgroundWait() { return background && link != null; }

    /** The bike to connect to: the current one, else the most recent remembered bike still paired. */
    String preferred() {
        if (key != null) return key;
        for (String k : recent.keys()) if (paired.contains(k)) return k;
        return null;
    }

    String reading(String field) {
        return Dashboard.reading(subscribed, meter.fresh(field, elapsed.getAsLong()));
    }

    // ---- bike login ----

    void logins(BikeLogin.Store store, String phoneId, LoginFile file) {
        this.logins = store;
        this.phoneId = phoneId;
        this.loginFile = file;
    }

    BikeLogin.Credentials login(String k) { return logins == null || k == null ? null : logins.get(k); }
    boolean loggingIn() { return loggingIn; }
    /** The bike stayed silent and has no saved login. */
    boolean needsLogin() { return needsLogin && login(key) == null; }

    /** Saves a login; saving the connected bike's login reconnects once to use it. */
    boolean saveLogin(String k, BikeLogin.Credentials c) {
        if (logins == null || loginFile == null || k == null || c == null) return false;
        logins.put(k, c);
        if (k.equals(key)) needsLogin = false;
        if (!loginFile.save(logins.lines())) {
            note(LOGIN_SAVE_FAILED);
            return false;
        }
        if (k.equals(key) && (link != null || reconnecting())) drop("Bike login changed");
        else host.changed();
        return true;
    }

    void note(String text) {
        message = text;
        host.changed();
    }

    // ---- access and connection ----

    /** Applies the latest Android access state; returns whether anything visible changed. */
    boolean access(Dashboard.Access next, Collection<String> keys) {
        Set<String> now = new LinkedHashSet<String>(keys);
        boolean changed = next != access || !paired.equals(now);
        access = next;
        paired.clear();
        paired.addAll(now);
        if (key != null) {
            if (access == Dashboard.Access.PERMISSION) {
                stop("Nearby devices permission required.");
                return true;
            }
            if (access == Dashboard.Access.BLUETOOTH) {
                // Bluetooth off is a drop: the link dies, the trip stays, attempts resume when it returns.
                if (link != null || dropAt < 0) {
                    drop("Bluetooth is off.");
                    return true;
                }
            } else if (!paired.contains(key)) {
                stop("This bike is no longer paired. Pair it in Android to reconnect.");
                return true;
            }
        }
        if (changed) host.changed();
        return changed;
    }

    /** Auto-connect on open: the preferred bike, unless linked, reconnecting or manually disconnected. */
    boolean autoConnect() {
        if (manualOff || access != Dashboard.Access.READY || link != null || reconnecting()) return false;
        String k = preferred();
        return k != null && connect(k) && link != null;
    }

    /** User or start-driven Connect: clears the manual flag and any reconnect state, then connects. */
    boolean connect(String k) {
        if (k == null || access != Dashboard.Access.READY || !paired.contains(k)) return false;
        if (k.equals(key) && dropAt < 0) { manualOff = false; return true; }
        if (busy() && !k.equals(tripKey)) {
            note("Stop the trip before switching bikes.");
            return false;
        }
        manualOff = false;
        cancelReconnect();
        closeLink();
        meter.rows.clear();
        meter.dropped = 0;
        packets = 0;
        message = "Connecting…";
        key = k;
        arm.connected();
        window = new Derived.Window();
        alerts = new Alerts();
        meter.calibration = calibrations == null ? null : calibrations.apply(k);
        try {
            link = transport.connect(k, false);
        } catch (SecurityException e) {
            stop("Nearby devices permission required.");
            return false;
        }
        if (link == null) {
            stop("Connection unavailable. Check ignition and retry.");
            return false;
        }
        deadline = elapsed.getAsLong() + CONNECT_MS;
        host.changed();
        return true;
    }

    /** Manual Disconnect: no auto-connect or reconnect until Connect or a new process. */
    void disconnect(String reason) {
        manualOff = true;
        stop(reason);
    }

    /** Service teardown: stops everything without counting as a manual Disconnect. */
    void shutdown(String reason) { stop(reason); }

    /** The activity left the screen without a trip: stop connecting, but keep auto-connect allowed. */
    void hide() {
        if (busy()) return;
        cancelReconnect();
        closeLink();
        message = DISCONNECTED;
        host.changed();
    }

    /** Forgets a remembered bike; forgetting the current one stops the link and any reconnecting. */
    void forget(String k) {
        if (logins != null && k != null && logins.remove(k) && loginFile != null && !loginFile.save(logins.lines())) {
            message = LOGIN_SAVE_FAILED;
        }
        recent.forget(k);
        boolean saved = history.save(recent.lines());
        if (k != null && k.equals(key)) stop("Bike forgotten.");
        else if (!saved) note("Could not save remembered devices. Try again.");
        else host.changed();
    }

    void connection(Object g, boolean success, boolean connected, int code) {
        if (!Dashboard.current(link, g)) return;
        if (!success || !connected) {
            drop("Disconnected · GATT " + code);
            return;
        }
        try {
            if (!transport.discover(g)) stop("Cannot read services. Retry connection.");
        } catch (SecurityException e) {
            stop("Nearby devices permission required.");
        }
    }

    void services(Object g, boolean success, int code) {
        if (!Dashboard.current(link, g) || pending != null || subscribed) return;
        try {
            Object cccd = success ? transport.descriptor(g) : null;
            if (cccd == null) {
                stop("Expected telemetry service not found · GATT " + code);
                return;
            }
            pending = cccd;
            if (!transport.enable(g, cccd)) stop("Cannot subscribe. Retry connection.");
        } catch (SecurityException e) {
            stop("Nearby devices permission required.");
        }
    }

    void descriptor(Object g, Object written, boolean success, int code) {
        if (!Dashboard.subscription(link, g, pending, written)) return;
        if (!success) {
            stop("Subscription failed · GATT " + code);
            return;
        }
        pending = null;
        subscribed = true;
        long now = elapsed.getAsLong();
        BikeLogin.Credentials c = login(key);
        boolean login = c != null && phoneId != null;
        if (login) {
            // linked() waits for acceptance: login time counts toward the drop limit and no-answer stays one drop.
            loggingIn = true;
            message = LOGGING_IN;
            deadline = now + LOGIN_MS;
            chunk = 20;
        } else {
            linked(now);
            deadline = now + SILENT_MS;
            message = "Connected · waiting for data";
        }
        recent.subscription(key, true, wall.getAsLong());
        if (!history.save(recent.lines())) message = "Could not save remembered devices. Try again.";
        if (login) {
            try {
                mtuPending = transport.mtu(link, MTU);
            } catch (SecurityException e) {
                stop("Nearby devices permission required.");
                return;
            }
            if (!mtuPending) queueLogin(c);
        }
        host.changed();
    }

    /** The link is usable: ends reconnect state and restores the trip's Bluetooth link. */
    private void linked(long now) {
        engineRanOnLink = false;
        if (stats != null) stats.connected(false);
        if (dropAt >= 0) {
            packets = 0;
            if (store == null && !arming) arm.connected(); // a reconnect without a trip is a new connection
        }
        cancelReconnect();
        if (tripLost && store != null) {
            long ms = Math.max(0, now - origin);
            analysis.tick(ms);
            offer("events", ms, ms + ",bt_restored,,\n");
        }
        tripLost = false;
        if (store != null) tripLinked = true;
    }

    void mtu(Object g, int mtu, boolean success) {
        if (!Dashboard.current(link, g) || !mtuPending) return;
        mtuPending = false;
        chunk = success ? Math.max(20, mtu - 3) : 20;
        BikeLogin.Credentials c = login(key);
        if (c != null && phoneId != null) queueLogin(c);
    }

    void written(Object g, boolean success, int code) {
        if (!Dashboard.current(link, g) || !writing) return;
        writing = false;
        if (!success) {
            if (loginHead()) {
                drop("Login write failed · GATT " + code);
                return;
            }
            writes.poll();
            writeOffset = 0;
            pump();
            return;
        }
        writeOffset += inflight;
        byte[] head = writes.peek();
        if (head == null || writeOffset >= head.length) {
            writes.poll();
            writeOffset = 0;
        }
        pump();
    }

    private void queueLogin(BikeLogin.Credentials c) {
        loginWrite = BikeLogin.loginFrame(c, phoneId);
        queue(loginWrite);
    }

    private boolean loginHead() {
        byte[] head = writes.peek();
        return head != null && head == loginWrite;
    }

    private void queue(byte[] f) {
        writes.add(f);
        pump();
    }

    /** Sends the next chunk of the head frame; refused writes retry every WRITE_RETRY_MS. */
    private void pump() {
        if (writing || retryPending || writes.isEmpty() || link == null) return;
        byte[] head = writes.peek();
        int n = Math.min(chunk, head.length - writeOffset);
        byte[] part = Arrays.copyOfRange(head, writeOffset, writeOffset + n);
        boolean sent;
        try {
            sent = transport.write(link, part);
        } catch (SecurityException e) {
            stop("Nearby devices permission required.");
            return;
        }
        if (sent) {
            writing = true;
            inflight = part.length;
            retries = 0;
        } else if (++retries > WRITE_RETRIES) {
            drop(loggingIn || loginHead() ? LOGIN_NO_ANSWER : "Bluetooth write failed.");
        } else {
            retryPending = true;
            final Object l = link;
            transport.after(WRITE_RETRY_MS, () -> {
                if (l == link) {
                    retryPending = false;
                    pump();
                }
            });
        }
    }

    private void accept() {
        loggingIn = false;
        loggedIn = true;
        long now = elapsed.getAsLong();
        linked(now);
        message = "Connected · waiting for data";
        deadline = now + SILENT_MS;
        if (mtuPending) {
            // Telemetry before the MTU answer: stop waiting and send the login first, in 20-byte chunks.
            mtuPending = false;
            chunk = 20;
            BikeLogin.Credentials c = login(key);
            if (c != null && phoneId != null) queueLogin(c);
            if (link == null) return;
        }
        beatCounter = 0;
        nextBeat = now;
        beat(now);
        host.changed();
    }

    /** Queues one heartbeat pair unless the queue is full; a skipped tick does not use a counter value. */
    private void beat(long now) {
        if (writes.size() <= BEAT_QUEUE - 2) {
            int c = beatCounter;
            beatCounter = (beatCounter + 1) & 0xFF;
            queue(BikeLogin.heartbeatA(wall.getAsLong(), TimeZone.getDefault(), transport.battery(), c));
            queue(BikeLogin.heartbeatB(c));
        }
        nextBeat += BEAT_MS;
        if (nextBeat <= now) nextBeat = now + BEAT_MS;
    }

    /** The bike refused the login: stop like a manual Disconnect so it is not retried in a loop. */
    private void reject() {
        endTrip(LOGIN_TRIP_REASON, true);
        manualOff = true;
        cancelReconnect();
        closeLink();
        message = LOGIN_REJECTED;
        host.changed();
    }

    void data(Object g, byte[] bytes) {
        if (!Dashboard.current(link, g) || !subscribed) return;
        int before = meter.records;
        meter.feed(bytes);
        int reply = meter.takeLoginReply();
        boolean telemetry = meter.records > before;
        // A reject reply wins over telemetry in the same or an earlier notification, so splitting never matters.
        if ((loggingIn || loggedIn) && reply >= 0 && reply != 1) {
            reject();
            return;
        }
        if (loggingIn && (reply == 1 || telemetry)) {
            accept();
            if (link == null) return;
        }
        if (reply >= 0 && !telemetry) return; // a login reply alone is not a packet
        // With a login, only complete telemetry records count: a fragment (maybe half a login reply) never does.
        if ((loggingIn || loggedIn) && !telemetry) return;
        packets++;
        if (packets == 1) {
            needsLogin = false;
            message = "Connected · receiving telemetry";
            host.changed();
        }
        if (telemetry) autoStart();
    }

    /** Periodic check on the elapsed clock: connection and silence deadlines, gaps and storage health. */
    void tick() {
        long now = elapsed.getAsLong();
        if (reconnecting()) retry(now);
        else if (link != null && !subscribed && now >= deadline) drop("Connection timed out. Check ignition and retry.");
        else if (loggingIn && now >= deadline) drop(LOGIN_NO_ANSWER);
        else if (subscribed && packets == 0 && now >= deadline) {
            if (login(key) == null) needsLogin = true;
            drop("No telemetry received. Check ignition and retry.");
        }
        if (loggedIn && link != null && subscribed && now >= nextBeat) beat(now);
        if (store != null && dropAt >= 0 && now - Math.max(dropAt, origin) >= DROP_LIMIT_MS) {
            endTrip("Disconnected", true, dropReason); // reconnecting continues without a trip
            host.changed();
        }
        if (store != null) {
            if (store.failed()) storageFailed();
            else analysis.tick(now - origin);
        }
        if (store != null && tripGps && !approximate && gpsBlocked == null && gpsOff == null && gpsAvailable
                && lastFix >= 0 && now - lastFix >= FIX_FRESH_MS) {
            gpsAvailable = false;
            analysis.gpsAvailable(Math.max(0, now - origin), false);
            host.changed();
        }
    }

    /**
     * One reconnect step: retry i starts at dropAt + RETRY_MS[i]; a silent attempt is closed at the next
     * start (the last one after CONNECT_MS); then one background connect stays open. Attempts whose slot
     * already passed (Bluetooth was off) are skipped. Nothing starts while access is not READY.
     */
    private void retry(long now) {
        if (access != Dashboard.Access.READY) return;
        if (link != null && !background && now >= deadline) closeAttempt();
        if (link != null) return;
        while (attempt < RETRY_MS.length && now >= slotEnd(attempt)) attempt++;
        if (attempt < RETRY_MS.length) {
            if (now >= dropAt + RETRY_MS[attempt]) open(false, now);
        } else if (now >= nextBackground) {
            open(true, now);
        }
    }

    private long slotEnd(int i) {
        return i + 1 < RETRY_MS.length ? dropAt + RETRY_MS[i + 1] : dropAt + RETRY_MS[i] + CONNECT_MS;
    }

    private void open(boolean bg, long now) {
        Object l;
        try {
            l = transport.connect(key, bg);
        } catch (SecurityException e) {
            stop("Nearby devices permission required.");
            return;
        }
        if (l == null) {
            stop("Connection unavailable. Check ignition and retry.");
            return;
        }
        link = l;
        background = bg;
        if (!bg) {
            attempt++;
            deadline = attempt < RETRY_MS.length ? Math.min(now + CONNECT_MS, dropAt + RETRY_MS[attempt]) : now + CONNECT_MS;
        }
        host.changed();
    }

    /**
     * A drop GearLink did not cause (GATT disconnect, timeout, silence, Bluetooth off): keep the bike and
     * the trip, and reconnect. After a manual Disconnect it stops as before.
     */
    private void drop(String reason) {
        if (manualOff || key == null) {
            stop(reason);
            return;
        }
        if (background && access == Dashboard.Access.READY) nextBackground = elapsed.getAsLong() + BACKGROUND_RETRY_MS;
        closeAttempt();
        meter.clearLive();
        if (dropAt < 0) {
            long now = elapsed.getAsLong();
            dropAt = now;
            dropReason = reason;
            attempt = 0;
            message = RECONNECTING;
            if (store != null && tripLinked) { // #17: no bt_lost before the trip's first subscription
                long ms = Math.max(0, now - origin);
                analysis.tick(ms); // keep a due signal_gap ahead of bt_lost
                tripLost = true;
                offer("events", ms, ms + ",bt_lost,,\n");
            }
        }
        if (LOGIN_NO_ANSWER.equals(reason)) message = LOGIN_NO_ANSWER + " " + RECONNECTING;
        host.changed();
    }

    private void stop(String reason) {
        endTrip(reason, true); // finalize before clearLive drops the latest snapshot
        cancelReconnect();
        closeLink();
        message = reason;
        host.changed();
    }

    private void cancelReconnect() {
        dropAt = -1;
        attempt = 0;
        background = false;
    }

    /** Closes the current link object but keeps the bike, for the next attempt. */
    private void closeAttempt() {
        Object old = link;
        link = null;
        pending = null;
        subscribed = false;
        background = false;
        clearWrites();
        if (old != null) try { transport.close(old); } catch (SecurityException ignored) { }
    }

    private void closeLink() {
        Object old = link;
        link = null;
        key = null;
        pending = null;
        subscribed = false;
        needsLogin = false;
        clearWrites();
        meter.clearLive();
        if (old != null) try { transport.close(old); } catch (SecurityException ignored) { }
    }

    private void clearWrites() {
        writes.clear();
        loginWrite = null;
        writing = retryPending = loggingIn = loggedIn = mtuPending = false;
        writeOffset = inflight = retries = 0;
    }

    // ---- rolling export (v0.3 live buffer) ----

    String[] rollingRows() {
        if (meter.rows.isEmpty() || exporting != null || busy()) return null;
        exporting = meter.rows.toArray(new String[0]);
        return exporting;
    }

    void rollingDone() { exporting = null; }

    boolean rollingBusy() { return exporting != null; }

    // ---- trips ----

    /** Visible Start: arms storage first, then attaches to the existing link or connects. */
    boolean startTrip(String k, boolean gps) { return startTrip(k, gps, false); }

    /** First telemetry of a connection with Auto trips on starts a trip, once per connection after a manual stop. */
    private void autoStart() {
        if (!autoTrips || key == null || !subscribed || !arm.shouldStart(true, busy(), true)) return;
        if (!host.promote()) {
            arm.manualStop(); // no retry on every packet; the next connection tries again
            note("Android did not allow the automatic trip to start. Tap Start trip.");
            return;
        }
        if (!startTrip(key, host.gps(), true)) {
            arm.manualStop();
            host.idle(message);
        }
    }

    private boolean startTrip(String k, boolean gps, boolean auto) {
        if (busy() || k == null || access != Dashboard.Access.READY || !paired.contains(k)) return false;
        if (key != null && !k.equals(key)) {
            note("Disconnect the other bike before starting a trip.");
            return false;
        }
        final int gen = ++tripGeneration;
        final boolean attach = key != null; // linked, connecting or reconnecting to this bike
        final long utc = wall.getAsLong();
        final String startup = attach ? meter.info() : "";
        arming = true;
        tripKey = k;
        tripGps = gps;
        tripAuto = auto;
        tripUtc = utc;
        message = "Preparing trip storage…";
        host.changed();
        io.execute(() -> {
            TripStore opened;
            try { opened = disk.open(utc, gps, Meter.header, startup); } catch (IOException | RuntimeException e) { opened = null; }
            if (opened != null && auto) try { opened.markAuto(); } catch (IOException | RuntimeException ignored) { }
            if (opened != null) try { opened.markBike(k); } catch (IOException | RuntimeException ignored) { }
            final TripStore s = opened;
            main.execute(() -> armed(gen, s, attach, k, gps));
        });
        return true;
    }

    private void armed(int gen, TripStore s, boolean attach, String k, boolean gps) {
        if (gen != tripGeneration || !arming) {
            // Stopped while arming: remove the empty trip instead of leaving a sealed 0-row folder.
            if (s != null) io.execute(() -> {
                try {
                    s.finish(0, "Stopped before recording started", false, null);
                    TripStore.delete(s.dir());
                } catch (IOException | RuntimeException ignored) { }
            });
            return;
        }
        arming = false;
        if (s == null) {
            message = "Cannot create trip storage. Free space and retry.";
            host.idle(message);
            host.changed();
            return;
        }
        if (attach && !k.equals(key)) {
            seal(s, 0, "Disconnected before the trip started", false, null, null, false);
            message = "Disconnected before the trip started.";
            host.idle(message);
            host.changed();
            return;
        }
        store = s;
        tripLinked = attach && subscribed;
        origin = elapsed.getAsLong();
        analysis = new TripAnalysis();
        analysis.events = (ms, line) -> offer("events", ms, line);
        stats = new TripStats();
        stats.connected(engineRanOnLink);
        lastFix = -1;
        gpsBlocked = gpsOff = null;
        gpsAvailable = approximate = false;
        tripLost = false;
        firstIds.clear();
        first = attach ? null : new Meter(() -> firstWall, () -> firstElapsed);
        offer("events", 0, "0,start,,\n");
        if (tripAuto) offer("events", 0, "0,auto_start,,\n");
        if (attach && !s.startup(meter.info())) { storageFailed(); return; }
        message = "Recording trip";
        host.recording(gen, gps);
        if (!attach) connect(k);
        host.changed();
    }

    private void row(long wallMs, long elapsedMs, int id, byte[] data, String csv) {
        if (id == 0x23e && data.length >= 2) { fuelLh = Meter.word(data, 0) * .036; fuelAt = elapsedMs; }
        record(wallMs, elapsedMs, id, data, csv);
        if (id == 1 && data.length >= 33) live(elapsedMs, data);
    }

    private void record(long wallMs, long elapsedMs, int id, byte[] data, String csv) {
        TripStore s = store;
        if (s == null) return;
        long ms = elapsedMs - origin;
        if (ms < 0) return;
        if (!s.offer("ecu", ms, csv)) { storageFailed(); return; }
        analysis.ecu(ms, id, data);
        if (store != null && first != null && firstIds.add(id)) {
            firstWall = wallMs;
            firstElapsed = elapsedMs;
            first.record(id, data);
            if (!s.startup(first.info())) storageFailed();
        }
    }

    /** One fresh 0x1 sample: rolling window, alerts (logged as trip events) and trip statistics. */
    private void live(long elapsedMs, byte[] data) {
        double throttle = meter.throttle(data);
        int speed = Meter.u(data, 2), rpm = Meter.word(data, 0);
        double battery = Meter.u(data, 6) * 18.75 / 256;
        if (rpm > 0 && rpm <= 15000) engineRanOnLink = true;
        window.feed(elapsedMs, speed, throttle, true);
        String code = String.format(Locale.US, "%04X", Meter.word(data, 24));
        List<String> events = alerts.feed(elapsedMs, battery, rpm > 15000 ? -1 : rpm, code, Meter.u(data, 23), true);
        long ms = elapsedMs - origin;
        if (store == null || ms < 0) return;
        for (String e : events) {
            String name = e.equals("fi_code") ? "fi_code:" + code : e;
            offer("events", ms, ms + "," + name + "," + speed + "," + String.format(Locale.US, "%.2f", battery) + "\n");
        }
        if (store != null && stats != null) {
            boolean fuelFresh = fuelAt >= 0 && elapsedMs >= fuelAt && elapsedMs - fuelAt < Meter.FRESH_MS;
            Meter.sample(stats, ms, data, throttle, fuelFresh ? fuelLh : Double.NaN);
        }
    }

    private void offer(String stream, long ms, String line) {
        TripStore s = store;
        if (s != null && !s.offer(stream, ms, line)) storageFailed();
    }

    private void storageFailed() {
        endTrip(STORAGE_FAILED, false);
        host.changed();
    }

    /** User or notification Stop scoped to one trip; other generations are ignored. */
    boolean stopTrip(int gen, String reason) {
        if (gen != tripGeneration) return false;
        if (arming) {
            arming = false;
            arm.manualStop(); // an auto trip stopped while arming must not restart on the next telemetry
            message = reason;
            host.idle(reason);
            host.changed();
            return true;
        }
        if (store == null) return false;
        arm.manualStop();
        endTrip(reason, true);
        host.changed();
        return true;
    }

    private void endTrip(String reason, boolean complete) { endTrip(reason, complete, reason); }

    /** Ends the trip; {@code why} is the auto_stop event's reason (the drop reason after a reconnect timeout). */
    private void endTrip(String reason, boolean complete, String why) {
        if (arming) {
            arming = false;
            host.idle(reason);
        }
        TripStore s = store;
        if (s == null) return;
        store = null;
        tripLinked = false;
        long ms = Math.max(0, elapsed.getAsLong() - origin);
        TripAnalysis a = analysis;
        a.events = (t, line) -> s.offer("events", t, line);
        a.tick(ms);
        boolean auto = tripAuto;
        if (auto) s.offer("events", ms, ms + ",auto_stop:" + (why == null ? reason : why).replace(',', ' ').replace('\n', ' ') + ",,\n");
        s.offer("events", ms, ms + ",end,,\n");
        TripStats st = stats == null ? new TripStats() : stats;
        stats = null;
        tripAuto = false;
        boolean keep = AutoTrip.keep(auto, st.distanceKm());
        TripStats.Summary summary = st.summary(tripUtc, auto, ms);
        summary.bike = tripKey;
        lastTrip = keep ? s.dir() : null;
        lastDuration = ms;
        lastRows = s.saved();
        message = reason;
        seal(s, ms, reason, complete, meter.info(), keep ? summary.save() : null, !keep);
        tripGps = false;
        if (keep && tripKey != null) host.health(tripKey, health(summary));
        host.idle(reason);
    }

    static HealthLog.Entry health(TripStats.Summary s) {
        HealthLog.Entry e = new HealthLog.Entry();
        e.utc = s.startUtc;
        e.restV = s.restV;
        e.crankV = s.minCrankV;
        e.chargingV = s.chargingV;
        e.longTrim = s.longTrimWarm;
        e.idleStd = s.idleStdRpm;
        return e;
    }

    /** Finishes on io; then writes the summary, or deletes a discarded auto trip. */
    private void seal(TripStore s, long ms, String reason, boolean complete, String latest, String summary, boolean discard) {
        finishing++;
        io.execute(() -> {
            String failure = null;
            try { s.finish(ms, reason, complete, latest); } catch (IOException | RuntimeException e) { failure = "Could not finish the trip. It will be recovered on next start."; }
            if (failure == null) try {
                if (discard) TripStore.delete(s.dir());
                else if (summary != null) s.summary(summary);
            } catch (IOException | RuntimeException ignored) { } // a missing summary is replayed from the rows later
            final String f = failure;
            final long rows = s.saved();
            main.execute(() -> {
                finishing--;
                if (s.dir().equals(lastTrip)) lastRows = rows;
                if (f != null) message = f;
                host.changed();
            });
        });
    }

    // ---- phone GPS ----

    void gpsAccess(boolean fine) {
        approximate = !fine;
        host.changed();
    }

    /** Accepts one in-trip phone fix; rejects stale, duplicate, late and invalid fixes. */
    boolean fix(int gen, long fixElapsedMs, long utc, double lat, double lon, double accuracyM, Double speedKmh) {
        if (gen != tripGeneration || store == null || !tripGps || gpsBlocked != null) return false;
        long ms = fixElapsedMs - origin;
        // Android may report no horizontal accuracy (NaN): keep the fix and leave accuracy_m empty.
        boolean known = !Double.isNaN(accuracyM) && !Double.isInfinite(accuracyM);
        if (ms < 0 || !analysis.fix(ms, lat, lon, known ? accuracyM : 0, speedKmh)) return false;
        if (!gpsAvailable) {
            gpsAvailable = true;
            gpsOff = null;
            analysis.gpsAvailable(ms, true);
        }
        lastFix = fixElapsedMs;
        offer("gps", ms, utc + "," + ms + "," + plain(lat) + "," + plain(lon) + "," + (known ? plain(accuracyM) : "") + ","
                + (speedKmh == null ? "" : String.format(Locale.ROOT, "%.2f", speedKmh)) + "\n");
        return true;
    }

    /** The provider was switched off or on in Android; fixes resume when it returns. */
    void gpsProvider(int gen, boolean enabled) {
        if (gen != tripGeneration || store == null || !tripGps || gpsBlocked != null) return;
        gpsOff = enabled ? null : "GPS turned off in Android";
        if (gpsAvailable != enabled) {
            gpsAvailable = enabled;
            analysis.gpsAvailable(Math.max(0, elapsed.getAsLong() - origin), enabled);
        }
        host.changed();
    }

    /** Denial, revocation or SecurityException: GPS stops for this trip, ECU recording continues. */
    void gpsUnavailable(int gen, String why) {
        if (gen != tripGeneration || store == null || !tripGps || gpsBlocked != null) return;
        gpsBlocked = why;
        gpsAvailable = false;
        analysis.gpsAvailable(Math.max(0, elapsed.getAsLong() - origin), false);
        host.changed();
    }

    String gpsLabel() {
        if (!tripGps) return "Bike only";
        if (gpsBlocked != null) return gpsBlocked;
        if (gpsOff != null) return gpsOff;
        if (lastFix < 0) return "Waiting for GPS fix";
        if (elapsed.getAsLong() - lastFix >= FIX_FRESH_MS) return "No recent GPS fix";
        return approximate ? "GPS · approximate" : "GPS · precise";
    }

    /** Chooses an enabled location provider the granted permission allows; GPS needs precise access. */
    static String provider(boolean fine, boolean coarse, java.util.function.Predicate<String> enabled) {
        if (fine && enabled.test("gps")) return "gps";
        if (!fine && !coarse) return null;
        if (enabled.test("fused")) return "fused";
        if (enabled.test("network")) return "network";
        return null;
    }

    /** Location.getElapsedRealtimeNanos() on the same clock as SystemClock.elapsedRealtime(). */
    static long elapsedMs(long nanos) { return nanos / 1000000L; }

    /**
     * A visible Start waiting on Android's permission prompt. The result arrives while the activity is
     * paused, so the trip starts on the next resume with a bound service, once, within a short window.
     * Denial still starts: notifications and location are optional. Times use the elapsed clock.
     */
    static final class PendingStart {
        static final long WINDOW_MS = 60000;
        private String key;
        static final String INTERRUPTED = "Start was interrupted. Tap Start trip again.";
        static final String EXPIRED = "Start request expired. Tap Start trip again.";
        private long requested, delivered = -1;
        private String notice;

        String takeNotice() { String n = notice; notice = null; return n; }

        void request(String bike, long now) {
            notice = null;
            key = bike;
            requested = now;
            delivered = -1;
        }

        /** Permission result; interrupted means Android returned no grants, so the user made no choice. */
        void result(boolean interrupted, long now) {
            if (key == null) return;
            if (interrupted) { clear(); notice = INTERRUPTED; }
            else if (now - requested >= WINDOW_MS || now < requested) { clear(); notice = EXPIRED; }
            else delivered = now;
        }

        boolean waiting() { return key != null; }

        /** Returns the bike to start exactly once when visible and bound; otherwise keeps waiting or expires. */
        String take(boolean resumed, boolean bound, long now) {
            if (key == null) return null;
            if (now - requested >= WINDOW_MS || now < requested) { clear(); notice = EXPIRED; return null; }
            if (delivered < 0 || !resumed || !bound) return null;
            String bike = key;
            clear();
            return bike;
        }

        void clear() {
            notice = null;
            key = null;
            delivered = -1;
        }

        String save() { return key == null ? "" : key + "|" + requested + "|" + delivered; }

        static PendingStart restore(String saved) {
            PendingStart p = new PendingStart();
            if (saved == null) return p;
            String[] parts = saved.split("\\|", -1);
            if (parts.length != 3 || parts[0].isEmpty()) return p;
            try {
                long at = Long.parseLong(parts[1]), done = Long.parseLong(parts[2]);
                if (done != -1 && done < at) return p;
                p.key = parts[0];
                p.requested = at;
                p.delivered = done;
            } catch (NumberFormatException e) {
                return p;
            }
            return p;
        }
    }

    private static String plain(double v) { return BigDecimal.valueOf(v).toPlainString(); }
}
