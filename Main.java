package local.gearlink;

import android.app.Activity;
import android.app.Dialog;
import android.app.NotificationManager;
import android.bluetooth.BluetoothDevice;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.Executor;

/** The shell: lifecycle, bottom navigation, permissions, sheets, exports and every tab's Host. */
public class Main extends Activity implements RideTab.Host, TripsTab.Host, TripScreen.Host, DataTab.Host, DevicesTab.Host {
    private static final String NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS";
    private static final int ROLLING = 5, TRIP_CSV = 11, TRIP_ZIP = 12, PERMISSIONS = 1, START_PERMISSIONS = 2, CAMERA_PERMISSION = 3;
    private static final String CAMERA = "android.permission.CAMERA";
    private static final String CAMERA_OFF = "Camera access is off. Paste the QR text instead.";
    private static final int[] ICONS = { Components.ICON_RIDE, Components.ICON_TRIPS, Components.ICON_DATA, Components.ICON_DEVICES };

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Dialog> dialogs = new ArrayList<>();
    private Components components;
    private RecorderService service;
    private Session session;
    private boolean resumed, permissionDenied, exporting, exportZip, restoreCustomize;
    /** Set by each onStart; the first service bind after it auto-connects once. */
    private boolean autoConnectDue;
    private UiState.Tab tab = UiState.Tab.RIDE;
    private String notice, exportPath, reviewPath, tripsStamp;
    private Session.PendingStart pendingStart = new Session.PendingStart();
    private List<TripScreen.Saved> trips;
    private TripScreen review;
    private RideTab rideTab;
    private TripsTab tripsTab;
    private DataTab dataTab;
    private DevicesTab devicesTab;
    private LinearLayout page, nav, root;
    private ScrollView scroll;
    private String[] exportRows;
    private Object backCallback;
    private boolean backRegistered;
    // Bike login sheet (v0.6)
    private String loginKey;
    private Dialog loginDialog;
    private EditText loginField;
    private TextView loginStatus;
    private Button loginSettings;
    private Scanner scanner;
    private boolean scanDue;
    private final Runnable changed = this::onSessionChanged;

    private final Runnable refresh = new Runnable() {
        public void run() {
            if (!resumed) return;
            refreshTab();
            ui.postDelayed(this, 250);
        }
    };

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((RecorderService.Local) binder).service();
            session = service.session;
            service.listen(changed);
            service.updateAccess();
            if (rideTab == null) {
                rideTab = new RideTab(Main.this);
                tripsTab = new TripsTab(Main.this);
                dataTab = new DataTab(Main.this);
                devicesTab = new DevicesTab(Main.this);
            }
            if (reviewPath != null && review == null && new File(reviewPath).isDirectory()) review = new TripScreen(Main.this, new File(reviewPath));
            reviewPath = null;
            if (restoreCustomize && review == null && tab == UiState.Tab.RIDE) rideTab.customizing(true);
            restoreCustomize = false;
            loadTrips();
            render();
            startPending();
            if (autoConnectDue && session != null) {
                autoConnectDue = false;
                session.autoConnect();
            }
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            service = null;
            session = null;
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        components = new Components(this);
        if (state != null) {
            tab = UiState.Tab.restore(state.getInt("tab5", 0));
            restoreCustomize = state.getBoolean("customize");
            notice = state.getString("notice");
            exportPath = state.getString("exportPath");
            exportZip = state.getBoolean("exportZip");
            reviewPath = state.getString("reviewPath");
            pendingStart = Session.PendingStart.restore(state.getString("pendingStart"));
        }
        getWindow().getDecorView().setBackgroundColor(Palette.BG);
        getWindow().setStatusBarColor(Palette.BG);
        getWindow().setNavigationBarColor(Palette.NAV);
        // The window flag only applies while GearLink is visible; no wake lock.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = components.column();
        root.setBackgroundColor(Palette.BG);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            root.setPadding(safe.left, safe.top, safe.right, 0);
            nav.setPadding(components.dp(8), components.dp(4), components.dp(8), components.dp(4) + safe.bottom);
            return WindowInsets.CONSUMED;
        });
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        nav = components.row();
        nav.setBackgroundColor(Palette.NAV);
        nav.setPadding(components.dp(8), components.dp(4), components.dp(8), components.dp(4));
        root.addView(nav, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 33) backCallback = (OnBackInvokedCallback) this::handleBack;
        render();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab5", tab.ordinal());
        out.putBoolean("customize", rideTab != null ? rideTab.customizing() : restoreCustomize);
        out.putString("notice", notice);
        out.putString("exportPath", exportPath);
        out.putBoolean("exportZip", exportZip);
        out.putString("reviewPath", review != null ? review.dir.getPath() : reviewPath);
        out.putString("pendingStart", pendingStart.save());
    }

    @Override protected void onStart() {
        super.onStart();
        autoConnectDue = true;
        bindService(new Intent(this, RecorderService.class), connection, Context.BIND_AUTO_CREATE);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (service != null) service.updateAccess();
        startPending();
        String n = pendingStart.takeNotice();
        if (n != null) notice = n;
        render();
        ui.removeCallbacks(refresh);
        ui.postDelayed(refresh, 250);
        if (scanDue && loginDialog != null && loginDialog.isShowing()) {
            scanDue = false;
            openScanner();
        }
    }

    @Override protected void onPause() {
        resumed = false;
        // The camera closes whenever GearLink leaves the foreground.
        if (scanner != null) {
            scanner.cancel();
            scanner = null;
        }
        ui.removeCallbacks(refresh);
        super.onPause();
    }

    @Override protected void onStop() {
        // Without a trip the service is only bound, so it disconnects when hidden; auto-connect stays allowed.
        autoConnectDue = false;
        if (service != null) service.unlisten(changed);
        if (session != null && !session.busy()) session.hide();
        unbindService(connection);
        service = null;
        session = null;
        super.onStop();
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        for (Dialog d : dialogs) if (d.isShowing()) d.dismiss();
        dialogs.clear();
        if (rideTab != null) rideTab.dismiss();
        setBackCallback(false);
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

    private void show(Dialog d) {
        dialogs.removeIf(x -> !x.isShowing());
        dialogs.add(d);
        d.show();
    }

    // ---- back ----

    private boolean handleBack() {
        if (review != null) {
            closeTrip();
            return true;
        }
        return tab == UiState.Tab.RIDE && rideTab != null && rideTab.back();
    }

    private boolean wantsBack() {
        return review != null || (tab == UiState.Tab.RIDE && rideTab != null && rideTab.customizing());
    }

    private void setBackCallback(boolean on) {
        if (Build.VERSION.SDK_INT < 33 || backCallback == null || on == backRegistered) return;
        OnBackInvokedDispatcher d = getOnBackInvokedDispatcher();
        if (on) d.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, (OnBackInvokedCallback) backCallback);
        else d.unregisterOnBackInvokedCallback((OnBackInvokedCallback) backCallback);
        backRegistered = on;
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (!handleBack()) super.onBackPressed();
    }

    // ---- access ----

    @Override public Dashboard.Access access() { return session == null ? Dashboard.Access.READY : session.access(); }

    @Override public void recover(Dashboard.Access reason) {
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
            // An interrupted prompt leaves its notice in pendingStart, read by onResume through takeNotice().
            pendingStart.result(grants.length == 0, SystemClock.elapsedRealtime());
            startPending();
        } else if (request == CAMERA_PERMISSION) {
            // No resumed guard: the result can arrive while paused, so the scan waits for onResume.
            if (grants.length == 0) return;
            if (grants[0] == PackageManager.PERMISSION_GRANTED) {
                scanDue = true;
                if (resumed && loginDialog != null && loginDialog.isShowing()) {
                    scanDue = false;
                    openScanner();
                }
            } else {
                loginMessage(CAMERA_OFF, Palette.CORAL);
                if (loginSettings != null && !shouldShowRequestPermissionRationale(CAMERA)) loginSettings.setVisibility(View.VISIBLE);
            }
        }
    }

    private boolean granted(String permission) { return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED; }

    // ---- shared host ----

    @Override public Components ui() { return components; }
    @Override public Session session() { return session; }
    @Override public String notice() { return notice; }
    @Override public boolean exporting() { return exporting || exportRows != null; }
    @Override public void rerender() { render(); }
    @Override public Executor files() { return RecorderService.FILES; }

    @Override public void open(UiState.Tab next) {
        if (rideTab != null && rideTab.customizing()) rideTab.customizing(false);
        tab = next;
        review = null;
        render(0);
    }

    // ---- ride and devices ----

    @Override public String bikeName() {
        if (session == null) return null;
        String key = session.preferred() != null ? session.preferred() : mostRecent();
        return key == null ? null : name(key);
    }

    @Override public boolean hasSaved() { return mostRecent() != null; }

    @Override public DashConfig dash() { return service == null ? DashConfig.defaults() : service.dash(); }

    @Override public void dash(DashConfig config) {
        if (service != null) service.dash(config);
        render();
    }

    @Override public void connect() {
        String saved = mostRecent();
        if (saved == null || session == null || !session.paired(saved)) open(UiState.Tab.DEVICES);
        else connect(saved);
    }

    @Override public void connect(String key) {
        if (session == null) return;
        if (!session.paired(key)) {
            recover(access() != Dashboard.Access.READY ? access() : Dashboard.Access.PAIRING);
            return;
        }
        if (!session.connect(key)) render();
    }

    @Override public void disconnect() {
        if (session == null) return;
        if (!session.busy()) {
            session.disconnect("Disconnected. Reconnect when ready.");
            return;
        }
        show(components.confirm("Disconnect and end the trip?",
                "The recording stops and is saved with the reason “Disconnected by user”.", "Disconnect",
                Components.Kind.DESTRUCTIVE, () -> {
                    if (session != null) session.disconnect("Disconnected by user");
                }));
    }

    @Override public void confirmForget(String key) {
        show(components.confirm("Forget " + name(key) + "?", "Forget removes the shortcut, not Android pairing.", "Forget",
                Components.Kind.DESTRUCTIVE, () -> {
                    if (service == null) return;
                    service.forget(key);
                    render();
                }));
    }

    @Override public String lastConnected(String key) {
        if (session == null) return null;
        return UiState.lastConnected(session.recent.when(key), System.currentTimeMillis(), TimeZone.getDefault(),
                Locale.getDefault(), android.text.format.DateFormat.is24HourFormat(this));
    }

    private String mostRecent() {
        List<String> keys = session == null ? Collections.<String>emptyList() : session.recent.keys();
        return keys.isEmpty() ? null : keys.get(0);
    }

    // ---- bike login ----

    @Override public void editLogin() {
        if (session == null) return;
        String key = session.key() != null ? session.key() : mostRecent();
        if (key != null) editLogin(key);
    }

    @Override public void editLogin(String key) {
        if (key == null) return;
        if (loginDialog != null && loginDialog.isShowing()) loginDialog.dismiss();
        LinearLayout box = components.column();
        components.heading(box, "Bike login");
        loginField = components.field(box, "QR text or passkey");
        loginStatus = components.text(box, "", 14, Palette.MUTED);
        loginStatus.setPadding(0, components.dp(6), 0, 0);
        LinearLayout actions = components.row();
        Button scan = components.button(null, "Scan QR code", Components.Kind.OUTLINE, this::scan);
        Button save = components.button(null, "Save", Components.Kind.PRIMARY, this::saveLogin);
        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        left.rightMargin = components.dp(8);
        actions.addView(scan, left);
        actions.addView(save, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = components.dp(8);
        box.addView(actions, alp);
        loginSettings = components.button(box, "Open settings", Components.Kind.NEUTRAL, () ->
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null))));
        loginSettings.setVisibility(View.GONE);
        TextView privacy = components.text(box, "Stored only on this phone. GearLink sends it to this bike each time it connects.", 13, Palette.MUTED);
        privacy.setPadding(0, components.dp(8), 0, 0);
        loginKey = key;
        loginDialog = components.sheet(box);
        show(loginDialog);
    }

    private void loginMessage(String text, int color) {
        if (loginStatus == null) return;
        loginStatus.setText(text);
        loginStatus.setTextColor(color);
    }

    /** The raw Bluetooth name, for matching the unit ID; null when unknown. */
    private String bluetoothName(String key) {
        BluetoothDevice bike = service == null || key == null ? null : service.paired().get(key);
        if (bike == null) return null;
        try {
            return bike.getName();
        } catch (SecurityException e) {
            return null;
        }
    }

    private void saveLogin() {
        if (loginField == null) return;
        BikeLogin.Parsed p = BikeLogin.parse(loginField.getText().toString(), bluetoothName(loginKey));
        if (p.error != null) {
            loginMessage(p.error, Palette.CORAL);
            return;
        }
        if (session != null && session.saveLogin(loginKey, p.credentials)) {
            if (loginDialog != null) loginDialog.dismiss();
            render();
        } else {
            loginMessage(Session.LOGIN_SAVE_FAILED, Palette.CORAL);
        }
    }

    private void fillScanned(String text) {
        if (loginField == null) return;
        loginField.setText(text);
        String name = bluetoothName(loginKey);
        BikeLogin.Parsed p = BikeLogin.parse(text, name);
        if (p.error != null) {
            loginMessage(p.error, Palette.CORAL);
        } else if (BikeLogin.unitFromName(name) != null) {
            loginMessage("Unit " + BikeLogin.shortUnit(p.credentials.unitId) + " · matches this bike", Palette.MINT);
        } else {
            loginMessage("Unit " + BikeLogin.shortUnit(p.credentials.unitId), Palette.MUTED);
        }
    }

    private void scan() {
        if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            loginMessage(Scanner.UNAVAILABLE, Palette.CORAL);
        } else if (granted(CAMERA)) {
            openScanner();
        } else {
            requestPermissions(new String[]{"android.permission.CAMERA"}, CAMERA_PERMISSION);
        }
    }

    private void openScanner() {
        if (scanner != null) scanner.cancel();
        scanner = new Scanner(this, components, new Scanner.Result() {
            @Override public void code(String text) { fillScanned(text); }
            @Override public void failed(String message) { loginMessage(message, Palette.CORAL); }
        });
        // Scanner.show() already shows its dialog; only track it here for onDestroy.
        Dialog d = scanner.show();
        dialogs.removeIf(x -> !x.isShowing());
        if (d != null) dialogs.add(d);
    }

    @Override public String name(String key) {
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

    // ---- trips ----

    @Override public boolean gpsChoice() { return service != null && service.gpsChoice(); }
    @Override public void gpsChoice(boolean on) { if (service != null) service.gpsChoice(on); }
    @Override public boolean notificationsAllowed() { return getSystemService(NotificationManager.class).areNotificationsEnabled(); }
    @Override public boolean canStart() { return session != null && session.preferred() != null; }
    @Override public List<TripScreen.Saved> trips() { return trips; }

    @Override public void startOrStop() {
        if (session == null || service == null) return;
        if (session.busy()) {
            session.stopTrip(session.tripGeneration(), "Stopped by user");
            return;
        }
        String key = session.preferred();
        if (key == null || !session.paired(key)) {
            notice = "Choose a paired bike before starting a trip.";
            open(UiState.Tab.DEVICES);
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
            pendingStart.request(key, SystemClock.elapsedRealtime());
            requestPermissions(ask.toArray(new String[0]), START_PERMISSIONS);
        }
    }

    private void startPending() {
        String key = pendingStart.take(resumed, service != null, SystemClock.elapsedRealtime());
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
                if (review == null && tab == UiState.Tab.TRIPS) render();
            });
        });
    }

    @Override public void openTrip(TripScreen.Saved trip) {
        review = new TripScreen(this, trip.dir);
        tab = UiState.Tab.TRIPS;
        render(0);
    }

    @Override public void closeTrip() {
        review = null;
        render(0);
    }

    @Override public boolean showing(TripScreen screen) { return review == screen && !isDestroyed(); }

    @Override public void confirmTripExport(File dir, boolean zip) {
        if (exporting) {
            note("An export is already running.");
            return;
        }
        show(components.confirm(zip ? "Export private trip ZIP?" : "Export private CSV?",
                zip ? "The ZIP is not encrypted. It can contain the bike’s full VIN, other identifiers and your route from phone GPS. Save it somewhere private. GearLink never shares it automatically."
                        : "The CSV can contain the bike’s full VIN and other identifiers. Save it somewhere private. GearLink never shares it automatically.",
                "Choose location", Components.Kind.PRIMARY, () -> {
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
                }));
    }

    @Override public void confirmDelete(File dir) {
        if (session != null && session.trip() != null && session.trip().dir().equals(dir)) {
            note("Stop recording before deleting this trip.");
            return;
        }
        show(components.confirm("Delete this trip?", "This permanently removes its ECU rows, GPS fixes and Bike Info from this phone.",
                "Delete", Components.Kind.DESTRUCTIVE, () -> {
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
                }));
    }

    // ---- rendering ----

    private void render() { render(-1); }

    private void refreshTab() {
        if (session == null || review != null || rideTab == null) return;
        switch (tab) {
            case RIDE: rideTab.refresh(); break;
            case TRIPS: tripsTab.refresh(); break;
            case DATA: dataTab.refresh(); break;
            default: devicesTab.refresh();
        }
    }

    private void render(int offset) {
        if (scroll == null) return;
        final int target = offset < 0 ? scroll.getScrollY() : offset;
        nav.removeAllViews();
        UiState.Tab selected = review != null ? UiState.Tab.TRIPS : tab;
        for (UiState.Tab t : UiState.Tab.values()) {
            final UiState.Tab next = t;
            nav.addView(components.navItem(ICONS[t.ordinal()], t.label, t == selected, () -> open(next)),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        page = components.column();
        int pad = components.dp(20);
        page.setPadding(pad, components.dp(16), pad, pad);
        scroll.removeAllViews();
        scroll.addView(page);
        if (session == null || rideTab == null) {
            android.widget.TextView t = components.text(page, "Starting…", 16, Palette.MUTED);
            t.setGravity(Gravity.CENTER);
        } else if (review != null) review.render(page);
        else switch (tab) {
            case RIDE: rideTab.render(page); break;
            case TRIPS: tripsTab.render(page); break;
            case DATA: dataTab.render(page); break;
            default: devicesTab.render(page);
        }
        setBackCallback(wantsBack());
        LinearLayout displayedPage = page;
        scroll.post(() -> { if (!isDestroyed() && page == displayedPage) scroll.scrollTo(0, target); });
    }

    // ---- exports ----

    @Override public void confirmRolling() {
        if (session == null || session.busy() || session.meter.rows.isEmpty() || exportRows != null) return;
        show(components.confirm("Export live CSV?",
                "This stops the live connection. The CSV may contain the bike’s full VIN and other identifiers. Save it somewhere private.",
                "Stop & export", Components.Kind.PRIMARY, () -> {
                    if (session == null || exportRows != null) return;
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
                }));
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
}
