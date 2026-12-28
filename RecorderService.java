package local.gearlink;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.*;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.security.SecureRandom;

/**
 * Owns the one Bluetooth link, the trip writer and phone GPS. Bound for viewing; started in the
 * foreground only from a visible Start. All Session calls run on the main looper.
 */
public class RecorderService extends Service {
    static final String START = "local.gearlink.START", STOP = "local.gearlink.STOP", TRIP = "trip";
    static final String BLUETOOTH = "android.permission.BLUETOOTH_CONNECT";
    static final String FINE = "android.permission.ACCESS_FINE_LOCATION", COARSE = "android.permission.ACCESS_COARSE_LOCATION";
    private static final UUID WRITE = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID SERVICE = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e"),
            NOTIFY = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e"),
            CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final int NOTIFICATION = 1;
    private static final String CHANNEL = "trip";

    /** Trip lifecycle, recovery, listing and small preference files, in order. */
    static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> daemon(r, "GearLink io"));
    /** Reviews, exports and deletions, serialized with each other. */
    static final ExecutorService FILES = Executors.newSingleThreadExecutor(r -> daemon(r, "GearLink files"));
    private static boolean recovered;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<String, BluetoothDevice> paired = new LinkedHashMap<>();
    private final List<Runnable> listeners = new ArrayList<>();
    private BluetoothAdapter adapter;
    private AtomicFile loginFile, phoneFile, history, gpsFile, dashFile, calFile, autoFile;
    /** v0.7 settings: throttle calibration per bike, Auto trips (on by default), battery and engine history per bike. */
    private final Map<String, ThrottleCal> cals = new LinkedHashMap<>();
    private boolean autoTrips = true;
    private final Map<String, List<HealthLog.Entry>> healthCache = new HashMap<>();
    private final java.util.Set<String> healthLoading = new java.util.HashSet<>();
    private DashConfig dash = DashConfig.defaults();
    private LocationManager locations;
    private LocationListener gpsListener;
    private String gpsProvider;
    private boolean gpsChoice, foreground, changePosted, notifiedReconnecting;
    /** The armed trip shown in the notification, or -1 while preparing. */
    private int shownTrip = -1;
    Session session;
    File root;

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    final class Local extends Binder {
        RecorderService service() { return RecorderService.this; }
    }

    private final Local binder = new Local();

    private final Runnable tick = new Runnable() {
        public void run() {
            updateAccess();
            session.tick();
            checkLocationPermission();
            ui.postDelayed(this, 1000);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        root = new File(getNoBackupFilesDir(), "trips");
        history = new AtomicFile(new File(getNoBackupFilesDir(), "recent-devices"));
        loginFile = new AtomicFile(new File(getNoBackupFilesDir(), "bike-logins"));
        phoneFile = new AtomicFile(new File(getNoBackupFilesDir(), "phone-id"));
        gpsFile = new AtomicFile(new File(getNoBackupFilesDir(), "gps-choice"));
        dashFile = new AtomicFile(new File(getNoBackupFilesDir(), "dashboard"));
        calFile = new AtomicFile(new File(getNoBackupFilesDir(), "throttle-cal"));
        autoFile = new AtomicFile(new File(getNoBackupFilesDir(), "auto-trips"));
        adapter = getSystemService(BluetoothManager.class).getAdapter();
        locations = getSystemService(LocationManager.class);
        String note = null;
        Recent recent;
        try { recent = Recent.parse(read(history), BluetoothAdapter::checkBluetoothAddress); }
        catch (IOException e) { recent = new Recent(new ArrayList<>()); note = "Could not read remembered devices."; }
        List<String> loginLines, phoneLines;
        try { loginLines = read(loginFile); } catch (IOException e) { loginLines = new ArrayList<>(); note = "Could not read the bike login."; }
        try { phoneLines = read(phoneFile); } catch (IOException e) { phoneLines = new ArrayList<>(); note = "Could not read the bike login."; }
        BikeLogin.Store logins = BikeLogin.Store.parse(loginLines, BluetoothAdapter::checkBluetoothAddress);
        String phone = BikeLogin.phoneId(phoneLines, new SecureRandom());
        if (phoneLines.isEmpty() || !phone.equals(phoneLines.get(0).trim())) {
            AtomicFile pf = phoneFile;
            String text = phone + "\n";
            IO.execute(() -> { try { write(pf, text); } catch (IOException ignored) { } });
        }
        try { gpsChoice = read(gpsFile).contains("on"); } catch (IOException ignored) { gpsChoice = false; }
        try {
            List<String> lines = read(dashFile);
            dash = lines.isEmpty() ? DashConfig.defaults() : DashConfig.parse(String.join("\n", lines));
        } catch (IOException ignored) { dash = DashConfig.defaults(); }
        try { cals.putAll(ThrottleCal.parseAll(String.join("\n", read(calFile)))); } catch (IOException ignored) { } // corrupt = uncalibrated
        try { autoTrips = AutoTrip.parse(String.join("\n", read(autoFile))); } catch (IOException ignored) { autoTrips = true; }
        session = new Session(System::currentTimeMillis, SystemClock::elapsedRealtime, transport, this::saveHistory,
                (utc, gps, header, startup) -> TripStore.open(root, utc, gps, header, startup),
                IO, ui::post, host, recent);
        session.logins(logins, phone, this::saveLogins);
        session.autoTrips(autoTrips);
        session.calibrations(cals::get); // applied on every connect, so a bike change loads that bike's calibration
        if (note != null) session.note(note);
        synchronized (RecorderService.class) {
            if (!recovered) {
                recovered = true;
                // Cold start only: runs before any trip can open on the same executor.
                File trips = root;
                Map<String, ThrottleCal> calSnapshot = new HashMap<>(cals);
                IO.execute(() -> { try { TripStore.recover(trips, calSnapshot::get, this::addHealth); } catch (IOException ignored) { } });
            }
        }
        updateAccess();
        tick.run();
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (STOP.equals(action)) session.stopTrip(intent.getIntExtra(TRIP, -1), "Stopped from notification");
        if (!session.busy()) leaveForeground();
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        stopLocation();
        session.shutdown(Session.DISCONNECTED);
        listeners.clear();
        super.onDestroy();
    }

    // ---- API for the visible activity ----

    void listen(Runnable listener) { if (!listeners.contains(listener)) listeners.add(listener); }
    void unlisten(Runnable listener) { listeners.remove(listener); }
    Map<String, BluetoothDevice> paired() { return paired; }
    boolean gpsChoice() { return gpsChoice; }

    /** Session saves the remembered-devices file itself; the bike's calibration and battery trend go too. */
    void forget(String key) {
        session.forget(key);
        if (key == null) return;
        if (cals.remove(key) != null) saveCals();
        healthCache.remove(key);
        AtomicFile file = healthFile(key);
        IO.execute(() -> file.delete());
    }

    ThrottleCal calibration(String key) { return key == null ? null : cals.get(key); }

    /** Saves or (with null) resets a bike's calibration; the connected bike uses it at once. */
    void calibration(String key, ThrottleCal cal) {
        if (key == null) return;
        if (cal == null) cals.remove(key);
        else cals.put(key, cal);
        saveCals();
        if (key.equals(session.key())) session.calibration(cal);
    }

    private void saveCals() {
        String text = ThrottleCal.saveAll(new LinkedHashMap<>(cals));
        AtomicFile file = calFile;
        IO.execute(() -> { try { write(file, text); } catch (IOException e) { ui.post(() -> session.note("Could not save the throttle calibration.")); } });
    }

    boolean autoTrips() { return autoTrips; }

    void autoTrips(boolean on) {
        autoTrips = on;
        session.autoTrips(on);
        AtomicFile file = autoFile;
        String text = AutoTrip.save(on);
        IO.execute(() -> { try { write(file, text); } catch (IOException e) { ui.post(() -> session.note("Could not save the Auto trips setting.")); } });
    }

    /** Battery and engine health per trip for one bike, newest first. */
    /** Empty until the file has been read on IO; listeners are told when it arrives. */
    List<HealthLog.Entry> health(String key) {
        if (key == null) return Collections.emptyList();
        List<HealthLog.Entry> list = healthCache.get(key);
        if (list == null) {
            if (healthLoading.add(key)) {
                AtomicFile file = healthFile(key);
                IO.execute(() -> {
                    List<HealthLog.Entry> read = readHealth(file);
                    ui.post(() -> { healthLoading.remove(key); if (!healthCache.containsKey(key)) healthCache.put(key, read); host.changed(); });
                });
            }
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(list);
    }

    private static List<HealthLog.Entry> readHealth(AtomicFile file) {
        try { return HealthLog.parse(String.join("\n", read(file))); } catch (IOException | RuntimeException e) { return new ArrayList<>(); }
    }

    private AtomicFile healthFile(String key) {
        return new AtomicFile(new File(getNoBackupFilesDir(), HealthLog.fileName(key)));
    }

    /** Any thread: read, append and write on IO (one thread, so appends never race), then refresh the cache. */
    private void addHealth(String key, HealthLog.Entry entry) {
        if (key == null || entry == null) return;
        AtomicFile file = healthFile(key);
        IO.execute(() -> {
            List<HealthLog.Entry> next = HealthLog.add(readHealth(file), entry);
            try { write(file, HealthLog.save(next)); } catch (IOException ignored) { }
            ui.post(() -> { healthCache.put(key, next); host.changed(); });
        });
    }

    void gpsChoice(boolean on) {
        gpsChoice = on;
        AtomicFile file = gpsFile;
        IO.execute(() -> { try { write(file, on ? "on\n" : "off\n"); } catch (IOException e) { ui.post(() -> session.note("Could not save the GPS choice.")); } });
    }

    DashConfig dash() { return dash; }

    void dash(DashConfig config) {
        if (config == null) return;
        dash = config;
        AtomicFile file = dashFile;
        String text = config.save();
        IO.execute(() -> { try { write(file, text); } catch (IOException e) { ui.post(() -> session.note("Could not save the dashboard layout.")); } });
    }

    /** Visible Start only. Returns an error message, or null when the trip is arming. */
    String beginTrip(String key, boolean gps) {
        if (session.busy()) return null;
        if (!foreground(gps)) return "Android did not allow recording to start. Keep GearLink open and retry.";
        if (!session.startTrip(key, gps)) {
            leaveForeground();
            return session.message();
        }
        return null;
    }

    /** Enters the foreground for a trip; false (and back to background) when Android refuses. */
    private boolean foreground(boolean gps) {
        boolean location = gps && (granted(FINE) || granted(COARSE));
        try {
            startForegroundService(new Intent(this, RecorderService.class).setAction(START));
            startForeground(NOTIFICATION, notification(-1), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                    | (location ? ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION : 0));
            foreground = true;
            return true;
        } catch (RuntimeException e) {
            leaveForeground();
            return false;
        }
    }

    void updateAccess() {
        Map<String, BluetoothDevice> current = new LinkedHashMap<>();
        Dashboard.Access next = readPaired(current);
        paired.clear();
        paired.putAll(current);
        session.access(next, current.keySet());
    }

    private Dashboard.Access readPaired(Map<String, BluetoothDevice> result) {
        if (!granted(BLUETOOTH)) return Dashboard.access(false, false, false);
        try {
            if (adapter == null || !adapter.isEnabled()) return Dashboard.access(true, false, false);
            for (BluetoothDevice bike : adapter.getBondedDevices()) result.put(bike.getAddress(), bike);
            return Dashboard.access(true, true, !result.isEmpty());
        } catch (SecurityException e) {
            result.clear();
            return Dashboard.Access.PERMISSION;
        }
    }

    boolean granted(String permission) { return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED; }

    // ---- Session wiring ----

    private final Session.Host host = new Session.Host() {
        public void changed() {
            boolean reconnecting = session.reconnecting();
            if (foreground && reconnecting != notifiedReconnecting) {
                notifiedReconnecting = reconnecting;
                getSystemService(NotificationManager.class).notify(NOTIFICATION, notification(shownTrip));
            }
            if (changePosted) return;
            changePosted = true;
            ui.post(() -> {
                changePosted = false;
                for (Runnable r : new ArrayList<>(listeners)) r.run();
            });
        }

        public void recording(int trip, boolean gps) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            shownTrip = trip;
            if (foreground) manager.notify(NOTIFICATION, notification(trip));
            if (gps) startLocation(trip);
        }

        public void idle(String reason) {
            stopLocation();
            leaveForeground();
        }

        public boolean promote() { return foreground(gpsChoice); }

        public boolean gps() { return gpsChoice; }

        public void health(String key, HealthLog.Entry entry) { addHealth(key, entry); }
    };

    private void leaveForeground() {
        foreground = false;
        shownTrip = -1;
        notifiedReconnecting = false;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf(); // a bound activity keeps the service alive for viewing
    }

    /** Writes {@link Recent#lines()} as given. */
    private boolean saveHistory(List<String> lines) {
        StringBuilder text = new StringBuilder();
        for (String line : lines) text.append(line).append('\n');
        AtomicFile file = history;
        IO.execute(() -> {
            try { write(file, text.toString()); }
            catch (IOException e) { ui.post(() -> session.note("Could not save remembered devices. Try again.")); }
        });
        return true;
    }

    private boolean saveLogins(List<String> lines) {
        StringBuilder text = new StringBuilder();
        for (String line : lines) text.append(line).append('\n');
        AtomicFile file = loginFile;
        IO.execute(() -> {
            try { write(file, text.toString()); }
            catch (IOException e) { ui.post(() -> session.note(Session.LOGIN_SAVE_FAILED)); }
        });
        return true;
    }

    private final Session.Transport transport = new Session.Transport() {
        public Object connect(String key, boolean background) {
            BluetoothDevice bike = paired.get(key);
            return bike == null ? null : bike.connectGatt(RecorderService.this, background, events, BluetoothDevice.TRANSPORT_LE);
        }

        public boolean discover(Object link) { return ((BluetoothGatt) link).discoverServices(); }

        public Object descriptor(Object link) {
            BluetoothGattService service = ((BluetoothGatt) link).getService(SERVICE);
            BluetoothGattCharacteristic c = service == null ? null : service.getCharacteristic(NOTIFY);
            return c == null ? null : c.getDescriptor(CCCD);
        }

        @SuppressWarnings("deprecation")
        public boolean enable(Object link, Object cccd) {
            BluetoothGatt g = (BluetoothGatt) link;
            BluetoothGattDescriptor d = (BluetoothGattDescriptor) cccd;
            if (!g.setCharacteristicNotification(d.getCharacteristic(), true)) return false;
            // Notification enable; the login and heartbeat go through write().
            if (android.os.Build.VERSION.SDK_INT >= 33)
                return g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS;
            return d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) && g.writeDescriptor(d);
        }

        public boolean mtu(Object link, int bytes) { return ((BluetoothGatt) link).requestMtu(bytes); }

        @SuppressWarnings("deprecation")
        public boolean write(Object link, byte[] value) {
            BluetoothGatt g = (BluetoothGatt) link;
            BluetoothGattService service = g.getService(SERVICE);
            BluetoothGattCharacteristic c = service == null ? null : service.getCharacteristic(WRITE);
            if (c == null) return false;
            if (android.os.Build.VERSION.SDK_INT >= 33)
                return g.writeCharacteristic(c, value, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS;
            c.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            c.setValue(value);
            return g.writeCharacteristic(c);
        }

        public void after(long ms, Runnable r) { ui.postDelayed(r, ms); }

        public int battery() {
            Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (b == null) return -1;
            int level = b.getIntExtra("level", -1), scale = b.getIntExtra("scale", -1);
            return level > 0 && scale > 0 ? level * 100 / scale : -1;
        }

        public void close(Object link) { ((BluetoothGatt) link).close(); }
    };

    private final BluetoothGattCallback events = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int code, int state) {
            ui.post(() -> session.connection(g, code == BluetoothGatt.GATT_SUCCESS, state == BluetoothProfile.STATE_CONNECTED, code));
        }

        @Override public void onServicesDiscovered(BluetoothGatt g, int code) {
            ui.post(() -> session.services(g, code == BluetoothGatt.GATT_SUCCESS, code));
        }

        @Override public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            ui.post(() -> session.mtu(g, mtu, status == BluetoothGatt.GATT_SUCCESS));
        }

        @Override public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            if (!WRITE.equals(c.getUuid())) return;
            ui.post(() -> session.written(g, status == BluetoothGatt.GATT_SUCCESS, status));
        }

        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int code) {
            ui.post(() -> session.descriptor(g, d, code == BluetoothGatt.GATT_SUCCESS, code));
        }

        @SuppressWarnings("deprecation")
        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            byte[] value = c.getValue();
            if (value != null) onCharacteristicChanged(g, c, value);
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            if (!NOTIFY.equals(c.getUuid()) || c.getService() == null || !SERVICE.equals(c.getService().getUuid())) return;
            byte[] bytes = value.clone();
            ui.post(() -> session.data(g, bytes));
        }
    };

    // ---- phone GPS ----

    private void startLocation(int trip) {
        stopLocation();
        boolean fine = granted(FINE), coarse = granted(COARSE);
        if (!fine && !coarse) {
            session.gpsUnavailable(trip, "Location permission denied · bike only");
            return;
        }
        session.gpsAccess(fine);
        String provider = Session.provider(fine, coarse, this::enabled);
        if (provider == null) {
            provider = fine ? LocationManager.GPS_PROVIDER
                    : locations.hasProvider(LocationManager.FUSED_PROVIDER) ? LocationManager.FUSED_PROVIDER : LocationManager.NETWORK_PROVIDER;
        }
        final String chosen = provider;
        gpsListener = new LocationListener() {
            @Override public void onLocationChanged(Location l) {
                session.fix(trip, Session.elapsedMs(l.getElapsedRealtimeNanos()), l.getTime(), l.getLatitude(), l.getLongitude(),
                        l.hasAccuracy() ? l.getAccuracy() : Double.NaN, l.hasSpeed() ? (Double) (l.getSpeed() * 3.6) : null);
            }
            @Override public void onProviderEnabled(String p) { if (chosen.equals(p)) session.gpsProvider(trip, true); }
            @Override public void onProviderDisabled(String p) { if (chosen.equals(p)) session.gpsProvider(trip, false); }
            @SuppressWarnings("deprecation")
            @Override public void onStatusChanged(String p, int status, Bundle extras) { }
        };
        try {
            locations.requestLocationUpdates(chosen, 1000L, 0f, gpsListener, Looper.getMainLooper());
            gpsProvider = chosen;
            session.gpsProvider(trip, enabled(chosen));
        } catch (SecurityException | IllegalArgumentException e) {
            gpsListener = null;
            session.gpsUnavailable(trip, "Phone GPS unavailable · bike only");
        }
    }

    private boolean enabled(String provider) {
        try { return locations.isProviderEnabled(provider); } catch (RuntimeException e) { return false; }
    }

    private void checkLocationPermission() {
        if (gpsListener == null || granted(FINE) || granted(COARSE)) return;
        int trip = session.tripGeneration();
        stopLocation();
        session.gpsUnavailable(trip, "Location permission removed · bike only");
    }

    private void stopLocation() {
        LocationListener old = gpsListener;
        gpsListener = null;
        gpsProvider = null;
        if (old != null) try { locations.removeUpdates(old); } catch (RuntimeException ignored) { }
    }

    // ---- notification ----

    private Notification notification(int trip) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Trip recording", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, Main.class)
                .setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("GearLink is recording a trip")
                .setContentText(trip < 0 ? "Preparing…"
                        : session != null && session.reconnecting() ? "Reconnecting to the bike…" : "Tap Stop to end the trip.")
                .setContentIntent(open)
                .setOngoing(true)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        if (trip >= 0) {
            PendingIntent stop = PendingIntent.getService(this, trip, new Intent(this, RecorderService.class)
                    .setAction(STOP).putExtra(TRIP, trip), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            b.addAction(new Notification.Action.Builder(null, "Stop", stop).build());
        }
        return b.build();
    }

    // ---- small private files ----

    static List<String> read(AtomicFile file) throws IOException {
        List<String> lines = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(file.openRead(), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null; ) lines.add(line);
        } catch (FileNotFoundException ignored) {
            // First run.
        }
        return lines;
    }

    static void write(AtomicFile file, String text) throws IOException {
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            out.write(text.getBytes(StandardCharsets.UTF_8));
            file.finishWrite(out);
        } catch (IOException e) {
            if (out != null) file.failWrite(out);
            throw e;
        }
    }
}
