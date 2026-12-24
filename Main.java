package local.gearlink;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.*;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.AtomicFile;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class Main extends Activity {
    private static final int BG = 0xff0b1117, PANEL = 0xff141f29, BUTTON = 0xff192630,
            MINT = 0xff64f5cf, WHITE = 0xfff4f8fa, MUTED = 0xffadc1cf;
    private static final String PERMISSION = "android.permission.BLUETOOTH_CONNECT";
    private static final UUID SERVICE = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e"),
            NOTIFY = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e"),
            CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Meter meter = new Meter();
    private final Map<String, BluetoothDevice> paired = new LinkedHashMap<>();
    private AtomicFile history;
    private Recent recent;
    private BluetoothAdapter adapter;
    private BluetoothGatt link;
    private BluetoothGattDescriptor pending;
    private String activeKey;
    private String message = "Select an Android-paired bike. Test only while parked.";
    private boolean subscribed, resumed, motionPlayed, showInfo, permissionDenied;
    private int packets, tab, infoFrames;
    private long nextAccessCheck;
    private Dashboard.Access access;
    private LinearLayout page, nav, root;
    private ScrollView scroll;
    private TextView rpm, speed, battery, captureState, rows, info, sensors, dashboardStatus;
    private ProgressBar capacity;
    private Button exportButton;
    private Dial dial;
    private ValueAnimator sweep;
    private String[] exportRows;
    private final Runnable timeout = () -> stop("Connection timed out. Check ignition and retry.");
    private final Runnable refresh = new Runnable() {
        public void run() {
            if (!resumed) return;
            long now = android.os.SystemClock.uptimeMillis();
            if (now >= nextAccessCheck) {
                nextAccessCheck = now + 1000;
                updateAccess();
            }
            updateReadings();
            ui.postDelayed(this, 250);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        history = new AtomicFile(new File(getNoBackupFilesDir(), "recent-devices"));
        recent = loadRecent();
        adapter = getSystemService(BluetoothManager.class).getAdapter();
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
        access = readPaired(paired);
        render();
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        nextAccessCheck = 0;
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
        if (link != null) stop("Disconnected. Reconnect when ready.");
        super.onStop();
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        cancelSweep();
        closeLink();
        super.onDestroy();
    }

    private Recent loadRecent() {
        List<String> keys = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(history.openRead(), StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null; ) {
                if (BluetoothAdapter.checkBluetoothAddress(line)) keys.add(line);
            }
        } catch (FileNotFoundException ignored) {
            // First run has no remembered devices.
        } catch (IOException e) {
            message = "Could not read remembered devices.";
        }
        return new Recent(keys);
    }

    private void saveRecent() {
        FileOutputStream out = null;
        try {
            out = history.startWrite();
            for (String key : recent.keys()) out.write((key + "\n").getBytes(StandardCharsets.UTF_8));
            history.finishWrite(out);
        } catch (IOException e) {
            if (out != null) history.failWrite(out);
            message = "Could not save remembered devices. Try again.";
        }
    }

    private Dashboard.Access readPaired(Map<String, BluetoothDevice> result) {
        if (checkSelfPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED)
            return Dashboard.access(false, false, false);
        try {
            if (adapter == null || !adapter.isEnabled()) return Dashboard.access(true, false, false);
            for (BluetoothDevice bike : adapter.getBondedDevices()) result.put(bike.getAddress(), bike);
            return Dashboard.access(true, true, !result.isEmpty());
        } catch (SecurityException e) {
            result.clear();
            return Dashboard.Access.PERMISSION;
        }
    }

    private void updateAccess() {
        Map<String, BluetoothDevice> current = new LinkedHashMap<>();
        Dashboard.Access next = readPaired(current);
        boolean changed = next != access || !paired.keySet().equals(current.keySet());
        access = next;
        paired.clear();
        paired.putAll(current);
        if (link != null && !paired.containsKey(activeKey)) {
            stop(access == Dashboard.Access.PERMISSION ? "Nearby devices permission required."
                    : access == Dashboard.Access.BLUETOOTH ? "Bluetooth is off."
                    : "This bike is no longer paired. Pair it in Android to reconnect.");
        } else if (changed) {
            render();
        }
    }

    private void recover(Dashboard.Access reason) {
        if (reason == Dashboard.Access.PERMISSION) {
            if (!permissionDenied || shouldShowRequestPermissionRationale(PERMISSION)) {
                requestPermissions(new String[]{PERMISSION}, 1);
            } else {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.fromParts("package", getPackageName(), null)));
            }
        } else {
            startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request != 1) return;
        permissionDenied = grants.length > 0 && grants[0] != PackageManager.PERMISSION_GRANTED;
        message = permissionDenied ? "Allow Nearby devices in Android to connect." : "Choose an Android-paired bike.";
        updateAccess();
        render();
    }

    private void changeTab(int next) {
        cancelSweep();
        tab = next;
        render(0);
    }

    private void render() { render(scroll.getScrollY()); }

    private void render(int offset) {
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
        rpm = speed = battery = captureState = rows = info = sensors = dashboardStatus = null;
        capacity = null;
        exportButton = null;
        dial = null;
        page = column();
        page.setPadding(dp(20), dp(8), dp(20), dp(16));
        scroll.removeAllViews();
        scroll.addView(page);
        if (tab == 0) dashboard();
        else if (tab == 1) capture();
        else devices();
        updateReadings();
        LinearLayout displayedPage = page;
        scroll.post(() -> { if (!isDestroyed() && page == displayedPage) scroll.scrollTo(0, offset); });
    }

    private void dashboard() {
        String saved = mostRecent();
        String shown = activeKey != null ? activeKey : saved;
        button(page, (shown == null ? "Select device" : name(shown)) + "  ·  Devices ›", false, () -> changeTab(2));
        dashboardStatus = label(page, message, 14, subscribed ? MINT : MUTED);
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
        button(page, Dashboard.action(link != null, saved != null), true, () -> {
            if (link != null) stop("Disconnected. Reconnect when ready.");
            else if (saved != null) connect(saved);
            else changeTab(2);
        });
        if (link == null && access != Dashboard.Access.READY) recovery(page, access);
        else if (link == null && saved != null && !paired.containsKey(saved)) recovery(page, Dashboard.Access.PAIRING);
    }

    private void capture() {
        label(page, "Sensor capture", 24, WHITE);
        LinearLayout card = panel(page);
        captureState = label(card, "", 14, MUTED);
        rows = label(card, "", 21, WHITE);
        capacity = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        capacity.setMax(10000);
        capacity.setProgressTintList(ColorStateList.valueOf(MINT));
        capacity.setContentDescription("Capture buffer capacity");
        card.addView(capacity);
        label(card, "At 10,000 rows, new records replace the oldest. Starting a new connection clears this capture.", 14, MUTED);
        exportButton = button(page, "Stop & export CSV", true, this::confirmExport);
        label(page, "Keep exports private. CSV may include the bike’s VIN.", 14, MUTED);
        button(page, showInfo ? "Hide Bike Info" : "Bike Info", false, () -> {
            showInfo = !showInfo;
            render();
        });
        if (showInfo) {
            label(page, "Experimental · may show VIN and other identifiers.", 14, MUTED);
            info = label(panel(page), "", 14, WHITE);
            info.setTextIsSelectable(true);
        }
        label(page, "Live readings · experimental", 18, WHITE);
        sensors = label(panel(page), "—", 15, WHITE);
    }

    private void devices() {
        label(page, "Devices", 24, WHITE);
        label(page, message, 14, MUTED);
        if (access != Dashboard.Access.READY) recovery(page, access);
        label(page, "REMEMBERED ON THIS PHONE", 13, MUTED);
        List<String> keys = recent.keys();
        if (keys.isEmpty()) label(page, "No remembered devices yet.", 15, MUTED);
        for (String key : keys) deviceCard(key, true);
        label(page, "OTHER ANDROID-PAIRED DEVICES", 13, MUTED);
        List<String> others = new ArrayList<>(paired.keySet());
        others.removeAll(keys);
        others.sort(Comparator.comparing(this::name, String.CASE_INSENSITIVE_ORDER));
        if (others.isEmpty()) label(page, "No other paired devices available.", 15, MUTED);
        for (String key : others) deviceCard(key, false);
        label(page, "Forget removes the shortcut, not Android pairing.", 14, MUTED);
    }

    private void deviceCard(String key, boolean saved) {
        LinearLayout card = panel(page);
        label(card, name(key), 18, WHITE);
        boolean active = key.equals(activeKey);
        if (active) {
            label(card, subscribed ? "Connected" : "Connecting…", 14, MINT);
            button(card, "Disconnect", false, () -> stop("Disconnected. Reconnect when ready."));
        } else {
            if (paired.containsKey(key)) button(card, saved ? "Reconnect" : "Connect", false, () -> connect(key));
            else if (access == Dashboard.Access.READY) recovery(card, Dashboard.Access.PAIRING);
            if (saved) button(card, "Forget", false, () -> {
                recent.forget(key);
                saveRecent();
                render();
            });
        }
    }

    private String mostRecent() {
        List<String> keys = recent.keys();
        return keys.isEmpty() ? null : keys.get(0);
    }

    private String name(String key) {
        BluetoothDevice bike = paired.get(key);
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
                && !shouldShowRequestPermissionRationale(PERMISSION) ? "Open app settings" : reason.action;
        button(parent, text, false, () -> recover(reason));
    }

    private void updateReadings() {
        long now = System.currentTimeMillis();
        if (rpm != null) {
            String value = reading("RPM", now);
            set(rpm, value);
            set(speed, reading("Speed", now));
            set(battery, reading("Battery", now));
            if (sweep == null) dial.setValue(value.equals("—") ? 0 : Integer.parseInt(value));
            set(dashboardStatus, message);
        }
        if (captureState != null) {
            set(captureState, message + "\nPackets: " + packets + " · Dropped: " + meter.dropped);
            set(rows, String.format(Locale.US, "%,d / 10,000 rows", meter.rows.size()));
            capacity.setProgress(meter.rows.size());
            exportButton.setEnabled(!meter.rows.isEmpty() && exportRows == null);
            exportButton.setAlpha(exportButton.isEnabled() ? 1 : .62f);
            if (sensors != null) {
                StringBuilder live = new StringBuilder();
                if (subscribed) for (String key : meter.live.keySet()) {
                    if (live.length() != 0) live.append('\n');
                    live.append(key).append(": ").append(reading(key, now));
                }
                set(sensors, live.length() == 0 ? "—" : live.toString());
            }
        }
        if (info != null && infoFrames != meter.frames) {
            infoFrames = meter.frames;
            set(info, meter.info());
        }
    }

    private String reading(String key, long now) {
        return Dashboard.reading(subscribed, meter.fresh(key, now));
    }

    private void confirmExport() {
        if (meter.rows.isEmpty() || exportRows != null) return;
        new AlertDialog.Builder(this).setTitle("Export private CSV?")
                .setMessage("This stops capture. The CSV may contain the bike’s full VIN and other identifiers. Save it somewhere private.")
                .setNegativeButton("Cancel", null).setPositiveButton("Stop & export", (d, which) -> {
                    exportRows = meter.rows.toArray(new String[0]);
                    stop("Capture stopped.");
                    try {
                        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("text/csv").putExtra(Intent.EXTRA_TITLE, "GearLink-" + System.currentTimeMillis() + ".csv"), 5);
                    } catch (android.content.ActivityNotFoundException e) {
                        exportRows = null;
                        message = "No file picker available. Capture is still on this screen.";
                        render();
                    }
                }).show();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != 5 || exportRows == null) return;
        if (result != RESULT_OK || data == null || data.getData() == null) {
            exportRows = null;
            message = "Export canceled. You can still export this capture.";
            render();
            return;
        }
        String[] copy = exportRows;
        new Thread(() -> {
            String outcome;
            try (Writer out = new BufferedWriter(new OutputStreamWriter(
                    getContentResolver().openOutputStream(data.getData()), StandardCharsets.UTF_8))) {
                out.write(Meter.header);
                for (String row : copy) out.write(row);
                outcome = "Saved " + copy.length + " records.";
            } catch (IOException | RuntimeException e) {
                outcome = "Save failed. Retry export.";
            }
            String resultMessage = outcome;
            ui.post(() -> {
                if (isDestroyed()) return;
                exportRows = null;
                message = resultMessage;
                render();
            });
        }, "GearLink CSV").start();
    }

    private void closeLink() {
        BluetoothGatt old = link;
        link = null;
        activeKey = null;
        pending = null;
        subscribed = false;
        ui.removeCallbacks(timeout);
        meter.clearLive();
        if (old != null) try { old.close(); } catch (SecurityException ignored) {}
    }

    private void stop(String reason) {
        closeLink();
        message = reason;
        render();
    }

    private void connect(String key) {
        updateAccess();
        BluetoothDevice bike = paired.get(key);
        if (bike == null) {
            changeTab(2);
            recover(access == Dashboard.Access.READY ? Dashboard.Access.PAIRING : access);
            return;
        }
        if (key.equals(activeKey)) return;
        closeLink();
        meter.rows.clear();
        meter.dropped = 0;
        packets = 0;
        message = "Connecting…";
        activeKey = key;
        try {
            link = bike.connectGatt(this, false, events, BluetoothDevice.TRANSPORT_LE);
        } catch (SecurityException e) {
            updateAccess();
            stop("Nearby devices permission required.");
            return;
        }
        if (link == null) stop("Connection unavailable. Check ignition and retry.");
        else {
            ui.postDelayed(timeout, 20000);
            render();
        }
    }

    private final BluetoothGattCallback events = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int code, int state) {
            ui.post(() -> {
                if (!Dashboard.current(link, g)) return;
                if (code != BluetoothGatt.GATT_SUCCESS || state == BluetoothProfile.STATE_DISCONNECTED) {
                    stop("Disconnected · GATT " + code);
                } else if (state == BluetoothProfile.STATE_CONNECTED) try {
                    if (!g.discoverServices()) stop("Cannot read services. Retry connection.");
                } catch (SecurityException e) {
                    updateAccess();
                    if (link == g) stop("Nearby devices permission required.");
                }
            });
        }

        @Override public void onServicesDiscovered(BluetoothGatt g, int code) {
            ui.post(() -> {
                if (!Dashboard.current(link, g) || pending != null || subscribed) return;
                BluetoothGattService service = g.getService(SERVICE);
                BluetoothGattCharacteristic characteristic = service == null ? null : service.getCharacteristic(NOTIFY);
                BluetoothGattDescriptor cccd = characteristic == null ? null : characteristic.getDescriptor(CCCD);
                if (code != BluetoothGatt.GATT_SUCCESS || cccd == null) {
                    stop("Expected telemetry service not found · GATT " + code);
                    return;
                }
                try {
                    pending = cccd;
                    if (!g.setCharacteristicNotification(characteristic, true) || !enableNotifications(g, cccd))
                        stop("Cannot subscribe. Retry connection.");
                } catch (SecurityException e) {
                    updateAccess();
                    if (link == g) stop("Nearby devices permission required.");
                }
            });
        }

        @Override public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor descriptor, int code) {
            ui.post(() -> {
                if (!Dashboard.subscription(link, g, pending, descriptor)) return;
                if (code != BluetoothGatt.GATT_SUCCESS) {
                    stop("Subscription failed · GATT " + code);
                    return;
                }
                pending = null;
                ui.removeCallbacks(timeout);
                subscribed = true;
                message = "Connected · waiting for data";
                recent.subscription(activeKey, true);
                saveRecent();
                render();
            });
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            byte[] value = c.getValue();
            if (value != null) onCharacteristicChanged(g, c, value);
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] value) {
            if (!NOTIFY.equals(c.getUuid()) || c.getService() == null || !SERVICE.equals(c.getService().getUuid())) return;
            byte[] bytes = value.clone();
            ui.post(() -> {
                if (!Dashboard.current(link, g) || !subscribed) return;
                meter.feed(bytes);
                packets++;
                if (packets == 1) message = "Connected · receiving telemetry";
            });
        }
    };

    @SuppressWarnings("deprecation")
    private boolean enableNotifications(BluetoothGatt g, BluetoothGattDescriptor cccd) {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            return g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS;
        }
        return cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) && g.writeDescriptor(cccd);
    }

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

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private LinearLayout panel(LinearLayout parent) {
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

    private TextView label(LinearLayout box, String text, int size, int color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setPadding(0, dp(4), 0, dp(4));
        box.addView(view);
        return view;
    }

    private void set(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }

    private Button control(String text, boolean primary, Runnable action) {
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

    private Button button(LinearLayout box, String text, boolean primary, Runnable action) {
        Button button = control(text, primary, action);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(5), 0, dp(5));
        box.addView(button, params);
        return button;
    }
}
