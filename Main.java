package local.gearlink;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.bluetooth.BluetoothDevice;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

public class Main extends Activity {
    static final int BG = 0xff0b1117, PANEL = 0xff141f29, BUTTON = 0xff192630,
            MINT = 0xff64f5cf, GOLD = 0xffffd889, STOP = 0xffffaba4, WHITE = 0xfff4f8fa, MUTED = 0xffadc1cf;
    private static final String NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS";
    private static final int ROLLING = 5, TRIP_CSV = 11, TRIP_ZIP = 12, PERMISSIONS = 1, START_PERMISSIONS = 2;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private RecorderService service;
    private Session session;
    private boolean resumed, motionPlayed, showInfo, showLive, permissionDenied, exporting;
    private int tab = 1, infoFrames;
    private String notice, exportPath, reviewPath, tripsStamp;
    private boolean exportZip;
    private Session.PendingStart pendingStart = new Session.PendingStart();
    private List<TripScreen.Saved> trips;
    private TripScreen review;
    private LinearLayout page, nav, root;
    private ScrollView scroll;
    private TextView rpm, speed, battery, captureState, rows, info, sensors, dashboardStatus, tripTime, tripRows, tripGps;
    private ProgressBar capacity;
    private Button exportButton;
    private Dial dial;
    private ValueAnimator sweep;
    private String[] exportRows;
    private final Runnable changed = this::onSessionChanged;

    private final Runnable refresh = new Runnable() {
        public void run() {
            if (!resumed) return;
            updateReadings();
            ui.postDelayed(this, 250);
        }
    };

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((RecorderService.Local) binder).service();
            session = service.session;
            service.listen(changed);
            service.updateAccess();
            if (reviewPath != null && review == null && new File(reviewPath).isDirectory()) review = new TripScreen(Main.this, new File(reviewPath));
            reviewPath = null;
            loadTrips();
            render();
            startPending();
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            service = null;
            session = null;
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            tab = state.getInt("tab", 1);
            exportPath = state.getString("exportPath");
            exportZip = state.getBoolean("exportZip");
            reviewPath = state.getString("reviewPath");
            showLive = state.getBoolean("showLive");
            pendingStart = Session.PendingStart.restore(state.getString("pendingStart"));
        }
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        root = column();
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            root.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return WindowInsets.CONSUMED;
        });
        TextView brand = label(root, "GearLink", 23, MINT);
        brand.setPadding(dp(20), dp(12), dp(20), dp(8));
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        nav = new LinearLayout(this);
        nav.setPadding(dp(10), dp(4), dp(10), dp(8));
        root.addView(nav);
        setContentView(root);
        render();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
        out.putString("exportPath", exportPath);
        out.putBoolean("exportZip", exportZip);
        out.putString("reviewPath", review == null ? null : review.dir.getPath());
        out.putBoolean("showLive", showLive);
        out.putString("pendingStart", pendingStart.save());
    }

    @Override protected void onStart() {
        super.onStart();
        bindService(new Intent(this, RecorderService.class), connection, Context.BIND_AUTO_CREATE);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (service != null) service.updateAccess();
        startPending();
        refresh.run();
        playSweep();
    }

    @Override protected void onPause() {
        resumed = false;
        ui.removeCallbacks(refresh);
        cancelSweep();
        super.onPause();
    }

    @Override protected void onStop() {
        // Without a trip the service is only bound, so it disconnects as v0.3 did when hidden.
        if (service != null) service.unlisten(changed);
        if (session != null && !session.busy() && session.linked()) session.disconnect("Disconnected. Reconnect when ready.");
        unbindService(connection);
        service = null;
        session = null;
        super.onStop();
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        cancelSweep();
        super.onDestroy();
    }

    private void onSessionChanged() {
        if (session == null) return;
        String stamp = session.lastTrip() + "|" + session.finishing() + "|" + session.busy();
        if (!stamp.equals(tripsStamp)) {
            tripsStamp = stamp;
            loadTrips();
        }
        render();
    }

    void note(String text) {
        notice = text;
        render();
    }

    // ---- access ----

    private Dashboard.Access access() { return session == null ? Dashboard.Access.READY : session.access(); }

    private void recover(Dashboard.Access reason) {
        if (reason == Dashboard.Access.PERMISSION) {
            if (!permissionDenied || shouldShowRequestPermissionRationale(RecorderService.BLUETOOTH)) {
                requestPermissions(new String[]{RecorderService.BLUETOOTH}, PERMISSIONS);
            } else {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
            }
        } else {
            startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == PERMISSIONS) {
            permissionDenied = grants.length > 0 && grants[0] != PackageManager.PERMISSION_GRANTED;
            if (session != null) session.note(permissionDenied ? "Allow Nearby devices in Android to connect." : "Choose an Android-paired bike.");
            if (service != null) service.updateAccess();
            render();
        } else if (request == START_PERMISSIONS) {
            // Delivered while paused; the trip starts on resume, whether or not the optional permissions were granted.
            pendingStart.result(grants.length == 0, android.os.SystemClock.elapsedRealtime());
            if (!pendingStart.waiting() && grants.length == 0) notice = "Start was interrupted. Tap Start trip again.";
            startPending();
        }
    }

    private boolean granted(String permission) { return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED; }

    // ---- trips ----

    private void startOrStop() {
        if (session == null) return;
        if (session.busy()) {
            session.stopTrip(session.tripGeneration(), "Stopped by user");
            return;
        }
        String key = session.key() != null ? session.key() : mostRecent();
        if (key == null || !session.paired(key)) {
            notice = "Choose a paired bike before starting a trip.";
            changeTab(2);
            return;
        }
        List<String> ask = new ArrayList<>();
        if (!granted(NOTIFICATIONS)) ask.add(NOTIFICATIONS);
        if (service.gpsChoice() && !granted(RecorderService.FINE) && !granted(RecorderService.COARSE)) {
            ask.add(RecorderService.FINE);
            ask.add(RecorderService.COARSE);
        }
        if (ask.isEmpty()) begin(key);
        else {
            pendingStart.request(key, android.os.SystemClock.elapsedRealtime());
            requestPermissions(ask.toArray(new String[0]), START_PERMISSIONS);
        }
    }

    private void startPending() {
        String key = pendingStart.take(resumed, service != null, android.os.SystemClock.elapsedRealtime());
        if (key != null) begin(key);
    }

    private void begin(String key) {
        notice = null;
        String error = service.beginTrip(key, service.gpsChoice());
        if (error != null) notice = error;
        render();
    }

    private void loadTrips() {
        File dir = new File(getNoBackupFilesDir(), "trips");
        // Same executor as recovery and finishing, so recovered trips are sealed before they are listed.
        RecorderService.IO.execute(() -> {
            List<TripScreen.Saved> found = TripScreen.Saved.list(dir);
            ui.post(() -> {
                if (isDestroyed()) return;
                trips = found;
                if (review == null && tab == 1) render();
            });
        });
    }

    void openTrip(TripScreen.Saved trip) {
        review = new TripScreen(this, trip.dir);
        render(0);
    }

    void closeTrip() {
        review = null;
        render(0);
    }

    void confirmTripExport(File dir, boolean zip) {
        if (exporting) {
            note("An export is already running.");
            return;
        }
        new AlertDialog.Builder(this).setTitle(zip ? "Export private trip ZIP?" : "Export private CSV?")
                .setMessage(zip ? "The ZIP is not encrypted. It can contain the bike’s full VIN, other identifiers and your route from phone GPS. Save it somewhere private. GearLink never shares it automatically."
                        : "The CSV can contain the bike’s full VIN and other identifiers. Save it somewhere private. GearLink never shares it automatically.")
                .setNegativeButton("Cancel", null).setPositiveButton("Choose location", (d, w) -> {
                    exportPath = dir.getPath();
                    exportZip = zip;
                    String name = "GearLink-trip-" + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date(TripScreen.startOf(dir)));
                    try {
                        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                .setType(zip ? "application/zip" : "text/csv")
                                .putExtra(Intent.EXTRA_TITLE, name + (zip ? ".zip" : ".csv")), zip ? TRIP_ZIP : TRIP_CSV);
                    } catch (android.content.ActivityNotFoundException e) {
                        exportPath = null;
                        note("No file picker available. The trip is unchanged.");
                    }
                }).show();
    }

    void confirmDelete(File dir) {
        if (session != null && session.trip() != null && session.trip().dir().equals(dir)) {
            note("Stop recording before deleting this trip.");
            return;
        }
        new AlertDialog.Builder(this).setTitle("Delete this trip?")
                .setMessage("This permanently removes its ECU rows, GPS fixes and Bike Info from this phone.")
                .setNegativeButton("Keep", null).setPositiveButton("Delete", (d, w) -> {
                    if (exporting) {
                        note("Wait for the export to finish before deleting.");
                        return;
                    }
                    // Same executor as exports, so a delete never races an export of the same trip.
                    RecorderService.FILES.execute(() -> {
                        String result;
                        try { TripStore.delete(dir); result = "Trip deleted."; }
                        catch (IOException e) { result = "Could not delete the trip. It is unchanged."; }
                        String text = result;
                        ui.post(() -> {
                            if (isDestroyed()) return;
                            if (review != null && review.dir.equals(dir) && !dir.exists()) review = null;
                            notice = text;
                            loadTrips();
                            render(0);
                        });
                    });
                }).show();
    }

    boolean exporting() { return exporting; }

    // ---- rendering ----

    private void changeTab(int next) {
        cancelSweep();
        tab = next;
        review = null;
        render(0);
    }

    private void render() { render(scroll.getScrollY()); }

    boolean reviewShowing(TripScreen screen) { return review == screen && !isDestroyed(); }

    String notice() { return notice; }

    void render(int offset) {
        if (offset < 0) offset = scroll.getScrollY();
        final int target = offset;
        cancelSweep();
        nav.removeAllViews();
        String[] tabs = {"Dashboard", "Capture", "Devices"};
        for (int i = 0; i < tabs.length; i++) {
            final int next = i;
            Button item = control(tabs[i], i == tab, () -> changeTab(next));
            item.setTextSize(13);
            item.setPadding(dp(3), dp(8), dp(3), dp(8));
            item.setSelected(i == tab);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1);
            p.setMargins(dp(2), 0, dp(2), 0);
            nav.addView(item, p);
        }
        infoFrames = -1;
        rpm = speed = battery = captureState = rows = info = sensors = dashboardStatus = tripTime = tripRows = tripGps = null;
        capacity = null;
        exportButton = null;
        dial = null;
        page = column();
        page.setPadding(dp(20), dp(8), dp(20), dp(16));
        scroll.removeAllViews();
        scroll.addView(page);
        if (session == null) label(page, "Starting…", 15, MUTED);
        else if (review != null) review.render(page);
        else if (tab == 0) dashboard();
        else if (tab == 1) capture();
        else devices();
        updateReadings();
        LinearLayout displayedPage = page;
        scroll.post(() -> { if (!isDestroyed() && page == displayedPage) scroll.scrollTo(0, target); });
    }

    private void dashboard() {
        String saved = mostRecent();
        String shown = session.key() != null ? session.key() : saved;
        button(page, (shown == null ? "Select device" : name(shown)) + "  ·  Devices ›", false, () -> changeTab(2));
        dashboardStatus = label(page, session.message(), 14, session.subscribed() ? MINT : MUTED);
        dial = new Dial();
        page.addView(dial, new LinearLayout.LayoutParams(-1, dp(128)));
        rpm = label(page, "—", 52, WHITE);
        rpm.setGravity(Gravity.CENTER);
        rpm.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        TextView caption = label(page, "ENGINE RPM", 13, MUTED);
        caption.setGravity(Gravity.CENTER);
        caption.setLetterSpacing(.12f);
        LinearLayout metrics = panel(page);
        metrics.setOrientation(LinearLayout.HORIZONTAL);
        metrics.setBaselineAligned(false);
        speed = metric(metrics, "SPEED*");
        battery = metric(metrics, "BATTERY*");
        label(page, "* Experimental readings", 13, MUTED);
        boolean linked = session.linked();
        button(page, Dashboard.action(linked, saved != null), true, () -> {
            if (linked) disconnect();
            else if (saved != null) connect(saved);
            else changeTab(2);
        });
        if (session.busy()) label(page, "A trip is recording. Disconnecting ends it.", 14, GOLD);
        if (!linked && access() != Dashboard.Access.READY) recovery(page, access());
        else if (!linked && saved != null && !session.paired(saved)) recovery(page, Dashboard.Access.PAIRING);
    }

    private void disconnect() {
        session.disconnect(session.busy() ? "Disconnected by user" : "Disconnected. Reconnect when ready.");
    }

    private void connect(String key) {
        if (!session.paired(key)) {
            changeTab(2);
            if (access() != Dashboard.Access.READY) recovery(page, access());
            return;
        }
        if (!session.connect(key)) render();
    }

    private void capture() {
        label(page, "Capture", 24, WHITE);
        boolean busy = session.busy(), gps = service.gpsChoice();
        LinearLayout card = panel(page);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(head);
        TextView state = new TextView(this);
        state.setText(session.recording() ? "● Recording" : session.arming() ? "● Preparing…" : "● Ready to record");
        state.setTextColor(MINT);
        state.setTextSize(15);
        head.addView(state, new LinearLayout.LayoutParams(0, -2, 1));
        tripGps = new TextView(this);
        tripGps.setTextColor(MUTED);
        tripGps.setTextSize(13);
        head.addView(tripGps);
        tripTime = label(card, "00:00", 34, WHITE);
        tripTime.setTypeface(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD);
        tripRows = label(card, "", 14, MUTED);
        Switch gpsSwitch = new Switch(this);
        gpsSwitch.setText("Phone GPS");
        gpsSwitch.setTextColor(WHITE);
        gpsSwitch.setTextSize(15);
        gpsSwitch.setMinHeight(dp(48));
        gpsSwitch.setChecked(gps);
        gpsSwitch.setEnabled(!busy);
        gpsSwitch.setOnCheckedChangeListener((v, on) -> {
            service.gpsChoice(on);
            render();
        });
        card.addView(gpsSwitch);
        label(card, busy ? "Recording continues with the screen locked or while you use other apps."
                : gps ? "Saves your route privately on this phone. Android will ask for location access."
                : "Bike only. Your GPS choice is remembered.", 13, MUTED);
        if (busy && !getSystemService(NotificationManager.class).areNotificationsEnabled()) {
            label(card, "Notifications are off, so Android shows no Stop button. Open GearLink and tap Stop recording here to end the trip.", 13, GOLD);
        }
        Button main = button(card, busy ? "Stop recording" : "Start trip", true, this::startOrStop);
        if (busy) main.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30000000), rounded(STOP, 12), null));
        label(page, session.message(), 14, session.recording() ? MINT : MUTED);
        if (notice != null) label(page, notice, 14, GOLD);

        label(page, "Saved trips", 18, WHITE);
        if (trips == null) label(page, "Loading…", 14, MUTED);
        else if (trips.isEmpty()) label(page, "No saved trips yet.", 14, MUTED);
        else for (TripScreen.Saved trip : trips) {
            boolean current = session.trip() != null && session.trip().dir().equals(trip.dir);
            Button row = button(page, trip.title() + "\n" + (current ? "Recording now" : trip.detail()) + (current ? "" : "  ·  Review ›"), false,
                    () -> { if (!current && !trip.active) openTrip(trip); });
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.setEnabled(!current && !trip.active);
        }
        label(page, "Trips stay private on this phone, excluded from backup, until you delete them.", 13, MUTED);

        button(page, showLive ? "Hide live records" : "Live records · Bike Info ›", false, () -> {
            showLive = !showLive;
            render();
        });
        if (!showLive) return;
        LinearLayout live = panel(page);
        captureState = label(live, "", 14, MUTED);
        rows = label(live, "", 21, WHITE);
        capacity = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        capacity.setMax(10000);
        capacity.setProgressTintList(ColorStateList.valueOf(MINT));
        capacity.setContentDescription("Live buffer capacity");
        live.addView(capacity);
        label(live, "Live buffer without a trip. At 10,000 rows, new records replace the oldest. Starting a new connection clears it.", 13, MUTED);
        exportButton = button(page, "Stop & export live CSV", false, this::confirmRolling);
        label(page, "Keep exports private. CSV may include the bike’s VIN.", 13, MUTED);
        button(page, showInfo ? "Hide Bike Info" : "Bike Info", false, () -> {
            showInfo = !showInfo;
            render();
        });
        if (showInfo) {
            label(page, "Experimental · may show VIN and other identifiers.", 13, MUTED);
            info = label(panel(page), "", 14, WHITE);
            info.setTextIsSelectable(true);
        }
        label(page, "Live readings · experimental", 18, WHITE);
        sensors = label(panel(page), "—", 15, WHITE);
    }

    private void devices() {
        label(page, "Devices", 24, WHITE);
        label(page, session.message(), 14, MUTED);
        if (access() != Dashboard.Access.READY) recovery(page, access());
        label(page, "REMEMBERED ON THIS PHONE", 13, MUTED);
        List<String> keys = session.recent.keys();
        if (keys.isEmpty()) label(page, "No remembered devices yet.", 15, MUTED);
        for (String key : keys) deviceCard(key, true);
        label(page, "OTHER ANDROID-PAIRED DEVICES", 13, MUTED);
        List<String> others = new ArrayList<>(session.pairedKeys());
        others.removeAll(keys);
        others.sort(Comparator.comparing(this::name, String.CASE_INSENSITIVE_ORDER));
        if (others.isEmpty()) label(page, "No other paired devices available.", 15, MUTED);
        for (String key : others) deviceCard(key, false);
        label(page, "Forget removes the shortcut, not Android pairing.", 14, MUTED);
    }

    private void deviceCard(String key, boolean saved) {
        LinearLayout card = panel(page);
        label(card, name(key), 18, WHITE);
        boolean active = key.equals(session.key());
        if (active) {
            label(card, session.subscribed() ? "Connected" : "Connecting…", 14, MINT);
            button(card, "Disconnect", false, this::disconnect);
        } else {
            if (session.paired(key)) button(card, saved ? "Reconnect" : "Connect", false, () -> connect(key));
            else if (access() == Dashboard.Access.READY) recovery(card, Dashboard.Access.PAIRING);
            if (saved) button(card, "Forget", false, () -> {
                service.forget(key);
                render();
            });
        }
    }

    private String mostRecent() {
        List<String> keys = session == null ? Collections.<String>emptyList() : session.recent.keys();
        return keys.isEmpty() ? null : keys.get(0);
    }

    private String name(String key) {
        BluetoothDevice bike = service == null ? null : service.paired().get(key);
        String title = bike == null ? "Remembered bike" : "Paired device";
        if (bike != null) try {
            String resolved = bike.getName();
            if (resolved != null && !resolved.trim().isEmpty()) title = resolved;
        } catch (SecurityException ignored) {
            // The access check will show recovery if permission was revoked.
        }
        return title + " · " + key.substring(key.length() - 5);
    }

    private void recovery(LinearLayout parent, Dashboard.Access reason) {
        String text = reason == Dashboard.Access.PERMISSION && permissionDenied
                && !shouldShowRequestPermissionRationale(RecorderService.BLUETOOTH) ? "Open app settings" : reason.action;
        button(parent, text, false, () -> recover(reason));
    }

    static String clock(long ms) {
        long s = Math.max(0, ms) / 1000;
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.US, "%02d:%02d", s / 60, s % 60);
    }

    private void updateReadings() {
        if (session == null) return;
        if (rpm != null) {
            String value = session.reading("RPM");
            set(rpm, value);
            set(speed, session.reading("Speed"));
            set(battery, session.reading("Battery"));
            if (sweep == null) dial.setValue(value.equals("—") ? 0 : Integer.parseInt(value));
            set(dashboardStatus, session.message());
        }
        if (tripTime != null) {
            boolean busy = session.busy();
            set(tripTime, clock(busy ? session.duration() : 0));
            set(tripRows, busy ? String.format(Locale.US, "%,d rows saved", session.saved())
                    : session.lastTrip() != null ? String.format(Locale.US, "Last trip %s · %,d rows saved", clock(session.lastDuration()), session.lastRows())
                    : "No trip recording");
            set(tripGps, busy ? session.gpsLabel() : service.gpsChoice() ? "Phone GPS on" : "Bike only");
        }
        if (captureState != null) {
            set(captureState, session.message() + "\nPackets: " + session.packets() + " · Dropped: " + session.meter.dropped);
            set(rows, String.format(Locale.US, "%,d / 10,000 rows", session.meter.rows.size()));
            capacity.setProgress(session.meter.rows.size());
            exportButton.setEnabled(!session.meter.rows.isEmpty() && exportRows == null && !session.busy());
            exportButton.setAlpha(exportButton.isEnabled() ? 1 : .62f);
            StringBuilder live = new StringBuilder();
            if (session.subscribed()) for (String key : session.meter.live.keySet()) {
                if (live.length() != 0) live.append('\n');
                live.append(key).append(": ").append(session.reading(key));
            }
            set(sensors, live.length() == 0 ? "—" : live.toString());
        }
        if (info != null && infoFrames != session.meter.frames) {
            infoFrames = session.meter.frames;
            set(info, session.meter.info());
        }
    }

    // ---- exports ----

    private void confirmRolling() {
        if (session == null || session.busy() || session.meter.rows.isEmpty() || exportRows != null) return;
        new AlertDialog.Builder(this).setTitle("Export live CSV?")
                .setMessage("This stops the live connection. The CSV may contain the bike’s full VIN and other identifiers. Save it somewhere private.")
                .setNegativeButton("Cancel", null).setPositiveButton("Stop & export", (d, which) -> {
                    exportRows = session.rollingRows();
                    if (exportRows == null) return;
                    session.disconnect("Capture stopped.");
                    try {
                        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("text/csv").putExtra(Intent.EXTRA_TITLE, "GearLink-" + System.currentTimeMillis() + ".csv"), ROLLING);
                    } catch (android.content.ActivityNotFoundException e) {
                        exportRows = null;
                        session.rollingDone();
                        note("No file picker available. Capture is still on this screen.");
                    }
                }).show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        Uri uri = result == RESULT_OK && data != null ? data.getData() : null;
        if (request == ROLLING) rollingResult(uri);
        else if (request == TRIP_CSV || request == TRIP_ZIP) tripResult(uri, request == TRIP_ZIP);
    }

    private void rollingResult(Uri uri) {
        String[] copy = exportRows;
        if (copy == null) return;
        if (uri == null) {
            exportRows = null;
            if (session != null) session.rollingDone();
            note("Export canceled. You can still export this capture.");
            return;
        }
        RecorderService.FILES.execute(() -> {
            String outcome;
            try (Writer out = new BufferedWriter(new OutputStreamWriter(getContentResolver().openOutputStream(uri), StandardCharsets.UTF_8))) {
                out.write(Meter.header);
                for (String row : copy) out.write(row);
                outcome = "Saved " + copy.length + " records.";
            } catch (IOException | RuntimeException e) {
                outcome = "Save failed. Retry export.";
            }
            String text = outcome;
            ui.post(() -> {
                exportRows = null;
                if (session != null) session.rollingDone();
                if (!isDestroyed()) note(text);
            });
        });
    }

    private void tripResult(Uri uri, boolean zip) {
        String path = exportPath;
        exportPath = null;
        if (path == null) return;
        if (uri == null) {
            note("Export canceled. The trip is unchanged.");
            return;
        }
        File dir = new File(path);
        exporting = true;
        render();
        RecorderService.FILES.execute(() -> {
            String outcome;
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IOException("No destination");
                TripStore.export(dir, zip, out);
                outcome = zip ? "Trip ZIP saved." : "Trip CSV saved.";
            } catch (IOException | RuntimeException e) {
                try { DocumentsContract.deleteDocument(getContentResolver(), uri); } catch (Exception ignored) { }
                outcome = "Export failed. The trip is unchanged.";
            }
            String text = outcome;
            ui.post(() -> {
                exporting = false;
                if (!isDestroyed()) note(text);
            });
        });
    }

    // ---- motion ----

    private void playSweep() {
        if (motionPlayed || dial == null) return;
        motionPlayed = true;
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        Dial target = dial;
        sweep = ValueAnimator.ofInt(0, 8000, 0);
        sweep.setDuration(650);
        sweep.addUpdateListener(a -> {
            target.setValue((Integer) a.getAnimatedValue());
            if (a.getAnimatedFraction() >= 1) sweep = null;
        });
        sweep.start();
    }

    private void cancelSweep() {
        if (sweep != null) {
            sweep.cancel();
            sweep = null;
        }
    }

    private final class Dial extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bounds = new RectF();
        private int value;

        Dial() {
            super(Main.this);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setValue(int newValue) {
            if (value == newValue) return;
            value = newValue;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float radius = Math.min(getWidth() * .43f, getHeight() - dp(22));
            float x = getWidth() / 2f, y = getHeight() - dp(8);
            bounds.set(x - radius, y - radius, x + radius, y + radius);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(10));
            for (int i = 0; i < 40; i++) {
                paint.setColor(value * 40f / 8000 > i ? MINT : 0xff314450);
                canvas.drawArc(bounds, 180 + 4.5f * i, 3.4f, false, paint);
            }
            if (value > 0) {
                double angle = Math.PI * (1 + Math.min(value, 8000) / 8000.0);
                float endX = x + (float) Math.cos(angle) * (radius - dp(15));
                float endY = y + (float) Math.sin(angle) * (radius - dp(15));
                paint.setColor(MINT);
                paint.setStrokeWidth(dp(3));
                canvas.drawLine(x, y, endX, endY, paint);
            }
        }
    }

    // ---- view helpers shared with TripScreen ----

    int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    GradientDrawable rounded(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    LinearLayout panel(LinearLayout parent) {
        LinearLayout child = column();
        child.setPadding(dp(16), dp(8), dp(16), dp(8));
        child.setBackground(rounded(PANEL, 16));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(8), 0, dp(8));
        parent.addView(child, params);
        return child;
    }

    private TextView metric(LinearLayout row, String title) {
        LinearLayout box = column();
        row.addView(box, new LinearLayout.LayoutParams(0, -2, 1));
        label(box, title, 13, MUTED);
        return label(box, "—", 21, WHITE);
    }

    TextView label(LinearLayout box, String text, int size, int color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setPadding(0, dp(4), 0, dp(4));
        box.addView(view);
        return view;
    }

    void set(TextView view, String text) {
        if (view != null && !text.contentEquals(view.getText())) view.setText(text);
    }

    Button control(String text, boolean primary, Runnable action) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(text);
        button.setTextSize(15);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setMinWidth(dp(48));
        button.setMinimumWidth(dp(48));
        button.setPadding(dp(12), dp(8), dp(12), dp(8));
        button.setTextColor(primary ? BG : WHITE);
        button.setBackgroundTintList(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(primary ? 0x30000000 : 0x36ffffff),
                rounded(primary ? MINT : BUTTON, 12), null));
        button.setOnClickListener(v -> action.run());
        return button;
    }

    Button button(LinearLayout box, String text, boolean primary, Runnable action) {
        Button button = control(text, primary, action);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(5), 0, dp(5));
        box.addView(button, params);
        return button;
    }
}
