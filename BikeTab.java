package local.gearlink;

import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.function.ToDoubleFunction;

/**
 * Bike tab, the garage: device card with Health and Tools groups, and the Manage connection, Throttle
 * calibration (with its wizard), Battery, Engine health, Live data and Bike info screens.
 */
final class BikeTab {
    /** Fixed by v0.7 Task 1; Main implements it. */
    interface Host {
        Components ui();
        Session session();
        String name(String key);
        void connect(String key);
        void disconnect();
        void confirmForget(String key);
        Dashboard.Access access();
        void recover(Dashboard.Access reason);
        String lastConnected(String key);
        void editLogin(String key);
        void confirmRolling();
        boolean exporting();
        void rerender();
        ThrottleCal calibration(String key);
        /** Null resets to uncalibrated. */
        void calibration(String key, ThrottleCal cal);
        /** Newest first. */
        List<HealthLog.Entry> health(String key);
        /** Shows another Bike screen; Main keeps it across rerenders and maps Back to MAIN. */
        void openBike(Screen screen);
    }

    enum Screen {
        MAIN("Bike"), CONNECTION("Connection"), CALIBRATION("Throttle calibration"), BATTERY("Battery"),
        ENGINE("Engine health"), DATA("Live data"), INFO("Bike info");
        final String title;
        Screen(String title) { this.title = title; }
    }

    // ---- pure text helpers (checked in UiAuditCheck) ----

    static final class Text {
        private Text() {}

        static String calStatus(ThrottleCal cal) { return cal == null ? "Standard" : "Calibrated"; }

        static String volts(double v) {
            return Double.isNaN(v) || v <= 0 ? "—" : String.format(Locale.US, "%.1f V", v);
        }

        /** Calibration volts, two decimals like the TPS reading. */
        static String volts2(double v) {
            return Double.isNaN(v) ? "—" : String.format(Locale.US, "%.2f V", v);
        }

        /** One engine start's lowest voltage, flagged below 9.6 V. */
        static String start(double crankV) {
            if (Double.isNaN(crankV) || crankV <= 0) return "—";
            String v = String.format(Locale.US, "%.1f V", crankV);
            return TripStats.weak(crankV) ? v + " · Weak battery" : v;
        }

        /** Long fuel trim with a true minus sign, flagged beyond ±10 %. */
        static String trim(double t) {
            if (Double.isNaN(t)) return "—";
            String v = String.format(Locale.US, "%+.1f %%", t).replace('-', '\u2212');
            return HealthLog.mixtureFlag(t) ? v + " · Check fuel mixture" : v;
        }

        static String idle(double std) {
            return Double.isNaN(std) ? "—" : String.format(Locale.US, "±%.0f rpm", std);
        }

        static String heat(double peakC, double hotS) {
            if (Double.isNaN(peakC)) return "—";
            double s = Double.isNaN(hotS) ? 0 : hotS;
            String time = s < 60 ? String.format(Locale.US, "%.0f s", s) : String.format(Locale.US, "%.0f min", Math.floor(s / 60));
            return String.format(Locale.US, "Peak %.0f °C · %s above 50 °C", peakC, time);
        }

        static String o2(double perMin) {
            return Double.isNaN(perMin) ? "—" : String.format(Locale.US, "%.1f switches/min", perMin);
        }

        static String flow(double ratio) {
            return Double.isNaN(ratio) || Double.isInfinite(ratio) ? "—" : String.format(Locale.US, "%.2f · Estimate", ratio);
        }

        /** The device card's next step when the bike is not connected. */
        static String connectLabel(Dashboard.Access access, boolean remembered, boolean paired) {
            if (!remembered) return "Pair in Android";
            if (access == Dashboard.Access.PERMISSION) return "Allow nearby devices";
            if (access == Dashboard.Access.BLUETOOTH) return "Turn on Bluetooth";
            return paired ? "Connect" : "Pair in Android";
        }

        /** "Today · 08:12", "Yesterday · 17:48", "Mon · 16:21" within a week, else "3 Nov · 07:05". */
        static String day(long utc, long now, TimeZone zone) {
            Calendar then = Calendar.getInstance(zone, Locale.US);
            then.setTimeInMillis(utc);
            Calendar today = Calendar.getInstance(zone, Locale.US);
            today.setTimeInMillis(now);
            today.set(Calendar.HOUR_OF_DAY, 0); today.set(Calendar.MINUTE, 0);
            today.set(Calendar.SECOND, 0); today.set(Calendar.MILLISECOND, 0);
            long midnight = today.getTimeInMillis();
            String prefix;
            if (utc >= midnight) prefix = "Today";
            else {
                today.add(Calendar.DAY_OF_YEAR, -1);
                if (utc >= today.getTimeInMillis()) prefix = "Yesterday";
                else {
                    today.add(Calendar.DAY_OF_YEAR, -5);
                    prefix = format(utc >= today.getTimeInMillis() ? "EEE" : "d MMM", utc, zone);
                }
            }
            return prefix + " · " + format("HH:mm", utc, zone);
        }

        private static String format(String pattern, long utc, TimeZone zone) {
            SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
            f.setTimeZone(zone);
            return f.format(new Date(utc));
        }

        /** The live trip value when known, else the newest logged one. */
        static double latest(double live, List<HealthLog.Entry> newestFirst, ToDoubleFunction<HealthLog.Entry> field) {
            if (!Double.isNaN(live)) return live;
            if (newestFirst != null) for (HealthLog.Entry e : newestFirst) {
                double v = field.applyAsDouble(e);
                if (!Double.isNaN(v)) return v;
            }
            return Double.NaN;
        }

        /** Oldest to newest over the newest {@code max} entries, NaN kept for gaps. */
        static double[] series(List<HealthLog.Entry> newestFirst, int max, ToDoubleFunction<HealthLog.Entry> field) {
            int n = newestFirst == null ? 0 : Math.min(max, newestFirst.size());
            double[] out = new double[n];
            for (int i = 0; i < n; i++) out[n - 1 - i] = field.applyAsDouble(newestFirst.get(i));
            return out;
        }
    }

    // ---- calibration wizard state (pure, checked in UiAuditCheck) ----

    /** Three steady-hold steps: closed and full with the engine off, then idle-closed with it running (skippable). */
    static final class Wizard {
        static final String STALE = "Waiting for fresh readings from the bike", ENGINE_OFF = "Turn the engine off. Keep the key on.",
                ENGINE_ON = "Start the engine and let it idle";
        int step;
        double closed = Double.NaN, full = Double.NaN, idle = Double.NaN;
        boolean armed, done;
        /** Validation failure of the last hold; cleared by ready(). */
        String error;
        /** Why the step is waiting (stale data or wrong engine state); null when ready. */
        String prompt = STALE;
        private final ThrottleCal.Steady steady = new ThrottleCal.Steady();

        /** The user tapped Ready · Hold steady. */
        void ready() {
            if (done) return;
            armed = true;
            error = null;
            steady.reset();
        }

        /** One reading; NaN means stale. Returns true when the step advanced, finished or failed. */
        boolean feed(long elapsedMs, double tps, double rpm) {
            if (done) return false;
            if (Double.isNaN(tps) || Double.isNaN(rpm)) {
                steady.reset();
                prompt = STALE;
                return false;
            }
            boolean engineOk = step < 2 ? rpm == 0 : rpm > 0;
            if (!engineOk) {
                steady.reset();
                prompt = step < 2 ? ENGINE_OFF : ENGINE_ON;
                return false;
            }
            prompt = null;
            if (!armed) return false;
            double v = steady.feed(elapsedMs, tps, true);
            if (Double.isNaN(v)) return false;
            armed = false;
            String failure = step == 1 ? ThrottleCal.validate(closed, v) : ThrottleCal.validateIdle(v);
            if (failure != null) {
                error = failure;
                return true;
            }
            if (step == 0) closed = v;
            else if (step == 1) full = v;
            else { idle = v; done = true; }
            if (!done) step++;
            return true;
        }

        /** Step 3 only: engine-running uses the step-1 value. */
        void skip() {
            if (step != 2 || done) return;
            idle = Double.NaN;
            armed = false;
            done = true;
        }

        ThrottleCal result() { return done ? new ThrottleCal(closed, full, idle) : null; }

        float progress(long elapsedMs) { return armed ? steady.progress(elapsedMs) : 0f; }
    }

    private static final String[] STEP_TITLES = {"Close the throttle", "Twist fully and hold", "Close the throttle"};
    private static final int CAPACITY = 10000;

    private final Host host;
    private final List<Runnable> updaters = new ArrayList<>();
    private Screen shown = Screen.MAIN;
    private String shape;
    private Wizard wizard;
    private String wizardKey, calNotice, successName;
    private boolean success, rawOpen;
    private Dialog dialog;
    private TripStats.Summary lastSummary;
    private String summaryStamp;

    BikeTab(Host host) {
        this.host = host;
        Activity a = host.ui().activity();
        // Dialogs opened here close with the activity, so rotation never leaks a window.
        a.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityDestroyed(Activity activity) {
                if (activity == a && dialog != null && dialog.isShowing()) dialog.dismiss();
                if (activity == a) activity.unregisterActivityLifecycleCallbacks(this);
            }
            @Override public void onActivityCreated(Activity activity, Bundle state) { }
            @Override public void onActivityStarted(Activity activity) { }
            @Override public void onActivityResumed(Activity activity) { }
            @Override public void onActivityPaused(Activity activity) { }
            @Override public void onActivityStopped(Activity activity) { }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle out) { }
        });
    }

    // ---- tab-side methods Main calls ----

    void render(LinearLayout page, Screen screen) {
        updaters.clear();
        Components ui = host.ui();
        Screen next = screen == null ? Screen.MAIN : screen;
        if (next != shown) {
            rawOpen = false;
            calNotice = null;
            if (next != Screen.CALIBRATION) { wizard = null; success = false; }
        }
        shown = next;
        Session s = host.session();
        if (s == null) {
            ui.text(page, "Starting…", 16, Palette.MUTED);
            shape = null;
            return;
        }
        switch (shown) {
            case CONNECTION: connection(page, s); break;
            case CALIBRATION:
                if (wizard != null) wizard(page, s);
                else if (success) success(page);
                else calibration(page, s);
                break;
            case BATTERY: battery(page, s); break;
            case ENGINE: engine(page, s); break;
            case DATA: if (rawOpen) raw(page, s); else data(page, s); break;
            case INFO: info(page, s); break;
            default: main(page, s);
        }
        shape = shape(s);
        for (Runnable r : updaters) r.run();
    }

    /** Live values every 250 ms; rebuilds the page when its structure changes. */
    void refresh() {
        Session s = host.session();
        if (s == null) return;
        if (wizard != null && shown == Screen.CALIBRATION && tickWizard(s)) return;
        if (shape != null && !shape.equals(shape(s))) {
            host.rerender();
            return;
        }
        for (Runnable r : updaters) r.run();
    }

    /** Wizard → cancel; success or raw records → their parent. False lets Main return to MAIN. */
    boolean back() {
        if (shown == Screen.CALIBRATION && wizard != null) {
            wizard = null;
            host.rerender();
            return true;
        }
        if (shown == Screen.CALIBRATION && success) {
            success = false;
            host.rerender();
            return true;
        }
        if (shown == Screen.DATA && rawOpen) {
            rawOpen = false;
            host.rerender();
            return true;
        }
        return false;
    }

    // ---- state ----

    private String currentKey(Session s) {
        return Dashboard.devices(s.key(), s.recent.keys(), s.pairedKeys()).current;
    }

    private boolean active(Session s, String key) {
        return key != null && key.equals(s.key()) && (s.linked() || s.reconnecting());
    }

    private String status(Session s, String key) {
        if (!active(s, key)) return "Disconnected";
        return UiState.status(s.linked(), s.subscribed(), !"—".equals(s.reading("RPM")), s.reconnecting(), s.loggingIn());
    }

    private static int statusColor(String status) {
        if ("Live".equals(status)) return Palette.ACCENT;
        if (status.startsWith("No data") || status.startsWith("Reconnecting") || status.startsWith("Logging in")) return Palette.GOLD;
        return Palette.MUTED;
    }

    /** Ready to calibrate: connected with fresh TPS and RPM. */
    private boolean canCalibrate(Session s) {
        return s.linked() && s.subscribed() && !"—".equals(s.reading("TPS")) && !"—".equals(s.reading("RPM"));
    }

    private String shape(Session s) {
        String key = currentKey(s);
        StringBuilder b = new StringBuilder();
        b.append(shown).append('|').append(rawOpen).append('|').append(key).append('|').append(status(s, key)).append('|')
                .append(host.access()).append('|').append(s.needsLogin()).append('|').append(s.busy()).append('|')
                .append(host.exporting()).append('|').append(s.login(key) != null).append('|')
                .append(Text.calStatus(host.calibration(key))).append('|').append(host.health(key).size()).append('|')
                .append(s.lastTrip()).append('|').append(lastSummary != null).append('|');
        for (Alerts.State a : s.alerts.active()) b.append(a.message).append(',');
        if (shown == Screen.CALIBRATION) b.append('|').append(canCalibrate(s)).append('|').append(wizard == null ? -1 : wizard.step);
        if (shown == Screen.DATA) b.append('|').append(s.meter.live.size()).append('|').append(s.meter.rows.isEmpty());
        if (shown == Screen.MAIN || shown == Screen.CONNECTION) b.append('|').append(s.recent.keys()).append(s.pairedKeys());
        return b.toString();
    }

    private double reading(Session s, String field) { return UiState.number(s.reading(field)); }

    // ---- shared pieces ----

    /** Back arrow and title, as in the mockup's sub-screens. */
    private void subHeader(LinearLayout page, String title, Runnable back) {
        Components ui = host.ui();
        LinearLayout r = ui.row();
        r.setMinimumHeight(ui.dp(Components.TOUCH_DP));
        ui.iconButton(r, Components.ICON_BACK, "Back", Components.Kind.NEUTRAL, back);
        TextView t = ui.text(null, title, 26, Palette.TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setAccessibilityHeading(true);
        t.setPadding(ui.dp(12), 0, 0, 0);
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout.LayoutParams lp = full();
        lp.bottomMargin = ui.dp(Components.GAP_DP + 4);
        page.addView(r, lp);
    }

    private void toMain() { host.openBike(Screen.MAIN); }

    /** A non-tappable name/value line in a group; returns the value view for live updates. */
    private TextView line(LinearLayout group, String name, String value, int color) {
        Components ui = host.ui();
        LinearLayout r = ui.row();
        r.setMinimumHeight(ui.dp(Components.TOUCH_DP + 4));
        r.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8));
        TextView n = ui.text(null, name, 15, Palette.MUTED);
        r.addView(n, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView v = ui.text(null, value, 15, color);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setFontFeatureSettings("tnum");
        v.setGravity(Gravity.END);
        LinearLayout.LayoutParams vlp = wrap();
        vlp.leftMargin = ui.dp(Components.GAP_DP);
        r.addView(v, vlp);
        r.setFocusable(true);
        r.setContentDescription(name + ", " + value);
        group.addView(r, full());
        return v;
    }

    private void setLine(TextView v, String name, String value) {
        if (v == null || value.contentEquals(v.getText())) return;
        v.setText(value);
        ((View) v.getParent()).setContentDescription(name + ", " + value);
    }

    private TextView caption(LinearLayout parent, String s, int color) {
        TextView t = host.ui().caption(parent, s);
        t.setTextColor(color);
        return t;
    }

    private void alerts(LinearLayout page, Session s, boolean battery, boolean engine) {
        Components ui = host.ui();
        for (Alerts.State a : s.alerts.active()) {
            boolean fi = a.kind == Alerts.Kind.FI_CODE;
            if (fi ? !engine : !battery) continue;
            String msg = fi ? "FI code " + a.code + " · Check engine" : a.message;
            if (shown == Screen.MAIN) ui.banner(page, msg, "View", () -> host.openBike(fi ? Screen.ENGINE : Screen.BATTERY));
            else ui.banner(page, msg, null, null);
        }
    }

    private void accessBanner(LinearLayout page) {
        Dashboard.Access access = host.access();
        if (access == null || access == Dashboard.Access.READY) return;
        String text = access == Dashboard.Access.PERMISSION ? "GearLink needs the Nearby devices permission to reach the bike."
                : access == Dashboard.Access.BLUETOOTH ? "Bluetooth is off. Turn it on to connect to the bike."
                : "The bike is not paired. Pair it in Android Bluetooth settings first.";
        host.ui().banner(page, text, access.action, () -> host.recover(access));
    }

    private void loginBanner(LinearLayout page, Session s) {
        String key = s.key();
        if (s.needsLogin() && key != null) host.ui().banner(page, Session.NEEDS_LOGIN, "Add login", () -> host.editLogin(key));
    }

    /** The offline next step for {@code key}, or connect. */
    private Runnable connectAction(String label, String key) {
        switch (label) {
            case "Allow nearby devices": return () -> host.recover(Dashboard.Access.PERMISSION);
            case "Turn on Bluetooth": return () -> host.recover(Dashboard.Access.BLUETOOTH);
            case "Pair in Android": return () -> host.recover(Dashboard.Access.PAIRING);
            default: return () -> host.connect(key);
        }
    }

    // ---- MAIN ----

    private void main(LinearLayout page, Session s) {
        Components ui = host.ui();
        ui.header(page, "Bike", ui.iconButton(null, Components.ICON_DEVICES, "Connection settings", Components.Kind.NEUTRAL,
                () -> host.openBike(Screen.CONNECTION)));
        alerts(page, s, true, true);
        loginBanner(page, s);
        accessBanner(page);
        Dashboard.Devices d = Dashboard.devices(s.key(), s.recent.keys(), s.pairedKeys());
        String key = d.current;

        LinearLayout card = ui.card(page, false);
        TextView name = ui.text(card, key == null ? "No bike paired" : host.name(key), 22, Palette.TEXT);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setAccessibilityHeading(true);
        String st = key == null ? "Pair your bike in Android to get started." : status(s, key);
        LinearLayout chipRow = ui.row();
        chipRow.setPadding(0, ui.dp(6), 0, 0);
        if (key == null) ui.text(chipRow, st, 14, Palette.MUTED);
        else ui.chip(chipRow, st, statusColor(st), false);
        card.addView(chipRow, full());
        ui.scooter(card, 150);
        if (key == null) {
            ui.button(card, "Pair in Android", Components.Kind.PRIMARY, () -> host.recover(Dashboard.Access.PAIRING));
        } else if (active(s, key)) {
            ui.button(card, "Manage connection", Components.Kind.NEUTRAL, () -> host.openBike(Screen.CONNECTION));
        } else {
            String label = Text.connectLabel(host.access(), true, s.paired(key));
            ui.button(card, label, Components.Kind.NEUTRAL, connectAction(label, key));
        }

        LinearLayout health = ui.group(page, "Health");
        LinearLayout batteryRow = ui.groupRow(health, Components.ICON_BATTERY, "Battery", liveVolts(s), () -> host.openBike(Screen.BATTERY));
        TextView batteryValue = valueOf(batteryRow);
        updaters.add(() -> {
            String v = liveVolts(s);
            if (batteryValue != null && !v.contentEquals(batteryValue.getText())) {
                batteryValue.setText(v);
                batteryRow.setContentDescription("Battery, " + v);
            }
        });
        String fi = null;
        for (Alerts.State a : s.alerts.active()) if (a.kind == Alerts.Kind.FI_CODE) fi = "FI " + a.code;
        ui.groupRow(health, Components.ICON_ENGINE, "Engine", fi != null ? fi : "View health", () -> host.openBike(Screen.ENGINE));

        LinearLayout tools = ui.group(page, "Tools");
        ui.groupRow(tools, Components.ICON_TUNE, "Throttle calibration", Text.calStatus(host.calibration(key)),
                () -> host.openBike(Screen.CALIBRATION));
        ui.groupRow(tools, Components.ICON_DATA, "Live data", "Buffer and export", () -> host.openBike(Screen.DATA));
        ui.groupRow(tools, Components.ICON_INFO, "Bike info", null, () -> host.openBike(Screen.INFO));

        others(page, d, true);
    }

    private String liveVolts(Session s) {
        String r = s.reading("Battery");
        return "—".equals(r) ? "—" : Text.volts(UiState.number(r));
    }

    /** The trailing value text of a groupRow (icon, title, value), or null. */
    private static TextView valueOf(LinearLayout row) {
        return row.getChildCount() > 2 && row.getChildAt(2) instanceof TextView ? (TextView) row.getChildAt(2) : null;
    }

    /** Remembered and other paired devices, each with Connect (and Forget when remembered). */
    private void others(LinearLayout page, Dashboard.Devices d, boolean explainEmpty) {
        Components ui = host.ui();
        if (d.remembered.isEmpty() && d.others.isEmpty()) {
            if (explainEmpty) ui.text(page, "GearLink never scans for devices. Pair a bike in Android Bluetooth settings to see it here.", 14, Palette.MUTED);
            return;
        }
        LinearLayout group = ui.group(page, "Other paired devices");
        List<String> keys = new ArrayList<>(d.remembered);
        keys.addAll(d.others);
        for (String key : keys) {
            boolean remembered = d.remembered.contains(key);
            LinearLayout row = ui.row();
            row.setMinimumHeight(ui.dp(Components.ROW_DP));
            row.setPadding(ui.dp(16), ui.dp(6), ui.dp(10), ui.dp(6));
            LinearLayout texts = ui.column();
            ui.text(texts, host.name(key), 16, Palette.TEXT);
            String last = host.lastConnected(key);
            if (last != null) ui.text(texts, last, 13, Palette.MUTED);
            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            Button c = ui.button(row, "Connect", Components.Kind.OUTLINE, () -> host.connect(key));
            c.setContentDescription("Connect to " + host.name(key));
            if (remembered) {
                Button f = ui.button(row, "Forget", Components.Kind.DESTRUCTIVE, () -> host.confirmForget(key));
                f.setContentDescription("Forget " + host.name(key));
            }
            group.addView(row, full());
        }
    }

    // ---- CONNECTION ----

    private void connection(LinearLayout page, Session s) {
        Components ui = host.ui();
        subHeader(page, Screen.CONNECTION.title, this::toMain);
        accessBanner(page);
        loginBanner(page, s);
        Dashboard.Devices d = Dashboard.devices(s.key(), s.recent.keys(), s.pairedKeys());
        String key = d.current;
        if (key != null) {
            boolean active = active(s, key);
            LinearLayout card = ui.card(page, false);
            TextView name = ui.text(card, host.name(key), 22, Palette.TEXT);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            String last = host.lastConnected(key);
            if (last != null) ui.text(card, last, 14, Palette.MUTED);
            String st = status(s, key);
            LinearLayout chipRow = ui.row();
            chipRow.setPadding(0, ui.dp(6), 0, ui.dp(6));
            ui.chip(chipRow, st, statusColor(st), false);
            card.addView(chipRow, full());
            LinearLayout buttons = ui.buttonRow(card);
            for (String action : Dashboard.deviceActions(active, s.paired(key))) {
                switch (action) {
                    case "Disconnect": ui.button(buttons, action, Components.Kind.NEUTRAL, () -> host.disconnect()); break;
                    case "Reconnect": {
                        String label = Text.connectLabel(host.access(), true, true);
                        ui.button(buttons, label, Components.Kind.PRIMARY, connectAction(label, key));
                        break;
                    }
                    case "Pair in Android": ui.button(buttons, action, Components.Kind.PRIMARY, () -> host.recover(Dashboard.Access.PAIRING)); break;
                    default: break; // Forget sits apart below, behind its confirmation
                }
            }
            ui.button(buttons, "Calibrate", Components.Kind.NEUTRAL, () -> host.openBike(Screen.CALIBRATION));
            if (active && s.busy()) ui.text(card, "A trip is recording. Disconnecting ends it.", 13, Palette.GOLD);

            LinearLayout login = ui.group(page, null);
            BikeLogin.Credentials c = s.login(key);
            String loginText = c == null ? "Not set · needed if the bike sends no data" : "Saved · " + BikeLogin.shortUnit(c.unitId);
            LinearLayout loginRow = ui.listRow(login, Components.ICON_LOCK, "Bike login", loginText, true, () -> host.editLogin(key));
            loginRow.setContentDescription((c == null ? "Add bike login, " : "Change bike login, ") + loginText);
        }
        LinearLayout pair = ui.group(page, null);
        ui.groupRow(pair, Components.ICON_DEVICES, "Pair in Android", null, () -> host.recover(Dashboard.Access.PAIRING));
        if (key != null) {
            boolean active = active(s, key);
            Button forget = ui.button(page, "Forget bike", Components.Kind.DESTRUCTIVE, () -> host.confirmForget(key));
            forget.setEnabled(!active);
            if (active) ui.text(page, "Disconnect before forgetting this bike.", 13, Palette.MUTED);
        }
        others(page, d, false);
        ui.text(page, "Forget removes the saved login, calibration and battery history, not Android pairing. GearLink never scans for devices.",
                13, Palette.MUTED);
    }

    // ---- CALIBRATION ----

    private String calKey(Session s) {
        return s.linked() && s.key() != null ? s.key() : currentKey(s);
    }

    private void calibration(LinearLayout page, Session s) {
        Components ui = host.ui();
        subHeader(page, Screen.CALIBRATION.title, this::toMain);
        String key = calKey(s);
        ThrottleCal cal = host.calibration(key);
        LinearLayout card = ui.card(page, false);
        caption(card, Text.calStatus(cal), Palette.ACCENT);
        TextView h = ui.text(card, "Throttle position", 20, Palette.TEXT);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setPadding(0, ui.dp(6), 0, ui.dp(4));
        ui.text(card, "Park the bike first. You’ll need the key on and engine off for the first two readings.", 14, Palette.MUTED);
        boolean can = canCalibrate(s);
        Button begin = ui.button(card, cal != null ? "Recalibrate" : "Begin calibration", Components.Kind.PRIMARY, () -> {
            Session now = host.session();
            if (now == null || !canCalibrate(now)) return;
            wizard = new Wizard();
            wizardKey = now.key();
            calNotice = null;
            host.rerender();
        });
        begin.setEnabled(can);
        if (!can) ui.text(card, s.linked() ? "Waiting for readings from the bike." : "Connect the bike to calibrate.", 13, Palette.GOLD);
        if (calNotice != null) ui.text(page, calNotice, 14, Palette.GOLD);
        if (cal != null) {
            LinearLayout values = ui.group(page, null);
            line(values, "Closed", Text.volts2(cal.closed), Palette.TEXT);
            line(values, "Full twist", Text.volts2(cal.full), Palette.TEXT);
            line(values, "Idle", Double.isNaN(cal.idle) ? "Skipped" : Text.volts2(cal.idle), Palette.TEXT);
            ui.button(page, "Reset calibration", Components.Kind.DESTRUCTIVE, () -> {
                if (dialog != null && dialog.isShowing()) dialog.dismiss();
                dialog = ui.confirm("Reset calibration?", "Throttle readings will use the standard range.", "Reset",
                        Components.Kind.DESTRUCTIVE, () -> host.calibration(key, null));
                dialog.show();
            });
        } else if (!s.linked()) {
            ui.button(page, "Connect bike", Components.Kind.NEUTRAL, () -> host.openBike(Screen.CONNECTION));
        }
        ui.text(page, "Only the Throttle reading changes. Recorded TPS volts and raw data stay unchanged.", 13, Palette.MUTED);
    }

    private void wizard(LinearLayout page, Session s) {
        Components ui = host.ui();
        Wizard w = wizard;
        subHeader(page, "Calibration", () -> { wizard = null; host.rerender(); });
        caption(page, "Step " + (w.step + 1) + " of 3", Palette.ACCENT);
        LinearLayout bars = ui.row();
        bars.setPadding(0, ui.dp(10), 0, ui.dp(24));
        for (int i = 0; i < 3; i++) {
            Bar seg = new Bar(ui);
            seg.fraction = i <= w.step ? 1f : 0f;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(6), 1);
            if (i > 0) lp.leftMargin = ui.dp(8);
            bars.addView(seg, lp);
        }
        bars.setContentDescription("Step " + (w.step + 1) + " of 3");
        page.addView(bars, full());
        TextView title = ui.text(page, STEP_TITLES[w.step], 22, Palette.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setAccessibilityHeading(true);
        TextView sub = ui.text(page, w.step < 2 ? "Key on · Engine off" : "Engine idling · Optional", 14, Palette.MUTED);
        sub.setPadding(0, ui.dp(4), 0, ui.dp(12));

        LinearLayout card = ui.card(page, false);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(ui.dp(16), ui.dp(32), ui.dp(16), ui.dp(24));
        TextView cap = caption(card, "Live TPS", Palette.ACCENT);
        cap.setGravity(Gravity.CENTER);
        TextView tps = ui.number(card, "—", 52, Palette.TEXT);
        tps.setGravity(Gravity.CENTER);
        Bar progress = new Bar(ui);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(8));
        plp.topMargin = ui.dp(16);
        plp.bottomMargin = ui.dp(10);
        card.addView(progress, plp);
        TextView hint = ui.text(card, "", 14, Palette.MUTED);
        hint.setGravity(Gravity.CENTER);

        Button ready = ui.button(page, "Ready · Hold steady", Components.Kind.PRIMARY, () -> {
            if (wizard != null) wizard.ready();
            refresh();
        });
        if (w.step == 2) ui.button(page, "Skip idle reading", Components.Kind.NEUTRAL, () -> {
            if (wizard == null) return;
            wizard.skip();
            finishWizard();
        });
        ui.button(page, "Cancel", Components.Kind.NEUTRAL, () -> { wizard = null; host.rerender(); });

        updaters.add(() -> {
            Session now = host.session();
            if (now == null || wizard != w) return;
            String r = now.reading("TPS");
            String v = "—".equals(r) ? "—" : String.format(Locale.US, "%.2f V", UiState.number(r));
            if (!v.contentEquals(tps.getText())) {
                tps.setText(v);
                tps.setContentDescription("Live TPS, " + v);
            }
            long t = SystemClock.elapsedRealtime();
            float f = w.progress(t);
            if (progress.fraction != f) { progress.fraction = f; progress.invalidate(); }
            String text;
            int color;
            if (w.error != null) { text = w.error; color = Palette.CORAL; }
            else if (w.prompt != null) { text = w.prompt; color = Palette.GOLD; }
            else if (w.armed) { text = String.format(Locale.US, "Steady · %.1f / 2.0 s", f * 2); color = Palette.TEXT; }
            else { text = "Hold steady for 2 seconds to save"; color = Palette.MUTED; }
            if (!text.contentEquals(hint.getText())) hint.setText(text);
            hint.setTextColor(color);
            boolean on = !w.armed && w.prompt == null;
            if (ready.isEnabled() != on) ready.setEnabled(on);
        });
    }

    /** Feeds the wizard; true when it rebuilt the page. */
    private boolean tickWizard(Session s) {
        if (!s.linked() || wizardKey == null || !wizardKey.equals(s.key())) {
            wizard = null;
            calNotice = "Bike disconnected. Calibration not saved.";
            host.rerender();
            return true;
        }
        if (!wizard.feed(SystemClock.elapsedRealtime(), reading(s, "TPS"), reading(s, "RPM"))) return false;
        if (wizard.done) finishWizard();
        else host.rerender();
        return true;
    }

    private void finishWizard() {
        ThrottleCal cal = wizard == null ? null : wizard.result();
        if (cal == null) return;
        String key = wizardKey;
        wizard = null;
        success = true;
        successName = host.name(key);
        host.calibration(key, cal); // Main rerenders
    }

    private void success(LinearLayout page) {
        Components ui = host.ui();
        subHeader(page, "Calibration", () -> { success = false; host.rerender(); });
        TextView check = ui.text(page, "✓", 72, Palette.ACCENT);
        check.setGravity(Gravity.CENTER);
        check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        check.setPadding(0, ui.dp(48), 0, ui.dp(8));
        TextView h = ui.text(page, "Throttle calibrated", 22, Palette.TEXT);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setGravity(Gravity.CENTER);
        h.setAccessibilityHeading(true);
        TextView t = ui.text(page, "Your new readings are saved for " + (successName == null ? "this bike" : successName) + ".", 15, Palette.MUTED);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, ui.dp(8), 0, ui.dp(20));
        ui.button(page, "Done", Components.Kind.PRIMARY, () -> { success = false; host.rerender(); });
    }

    // ---- BATTERY ----

    private void battery(LinearLayout page, Session s) {
        Components ui = host.ui();
        subHeader(page, Screen.BATTERY.title, this::toMain);
        alerts(page, s, true, false);
        String key = currentKey(s);
        List<HealthLog.Entry> log = host.health(key);
        TripStats stats = s.stats();

        LinearLayout hero = ui.card(page, false);
        TextView state = caption(hero, batteryState(s), Palette.ACCENT);
        LinearLayout big = ui.row();
        big.setGravity(Gravity.BOTTOM);
        TextView value = ui.number(null, "—", 40, Palette.TEXT);
        big.addView(value, wrap());
        TextView unit = ui.text(null, " V", 18, Palette.MUTED);
        unit.setPadding(0, 0, 0, ui.dp(6));
        big.addView(unit, wrap());
        hero.addView(big, full());
        LinearLayout trio = ui.row();
        trio.setPadding(0, ui.dp(12), 0, 0);
        double rest = Text.latest(stats == null ? Double.NaN : stats.restV(), log, e -> e.restV);
        double crank = Text.latest(stats == null ? Double.NaN : stats.minCrankV(), log, e -> e.crankV);
        double charge = Text.latest(stats == null ? Double.NaN : stats.chargingV(), log, e -> e.chargingV);
        trioCell(trio, "Resting", Text.volts(rest), Gravity.START);
        trioCell(trio, "Cranking", Text.volts(crank), Gravity.CENTER_HORIZONTAL);
        trioCell(trio, "Charging", Text.volts(charge), Gravity.END);
        hero.addView(trio, full());
        updaters.add(() -> {
            Session now = host.session();
            if (now == null) return;
            String r = now.reading("Battery");
            String v = "—".equals(r) ? "—" : String.format(Locale.US, "%.1f", UiState.number(r));
            if (!v.contentEquals(value.getText())) {
                value.setText(v);
                big.setContentDescription("Battery, " + ("—".equals(v) ? "no reading" : v + " volts"));
            }
            String st = batteryState(now).toUpperCase(Locale.ROOT);
            if (!st.contentEquals(state.getText())) state.setText(st);
        });

        LinearLayout chart = ui.card(page, false);
        TextView ch = ui.text(chart, "Cranking dip", 17, Palette.TEXT);
        ch.setTypeface(Typeface.DEFAULT_BOLD);
        double[] dips = Text.series(log, HealthLog.KEEP, e -> e.crankV);
        if (count(dips) == 0) {
            ui.text(chart, "No starts recorded yet. Each trip saves the lowest voltage while the engine starts.", 14, Palette.MUTED);
        } else {
            ui.text(chart, "Last " + dips.length + (dips.length == 1 ? " trip" : " trips") + " · Lowest voltage per start", 13, Palette.MUTED);
            plot(chart, dips, 9.0, 11.5, new double[] {TripStats.WEAK_V}, Palette.GOLD,
                    "Cranking dip chart, newest " + Text.start(Text.latest(Double.NaN, log, e -> e.crankV)));
            axis(chart, dips.length == 1 ? "Last trip" : dips.length + " trips ago", "Today");
        }

        List<String[]> starts = new ArrayList<>();
        long now = System.currentTimeMillis();
        if (stats != null) for (double dip : stats.crankDips()) starts.add(new String[] {"This trip", Text.start(dip)});
        for (HealthLog.Entry e : log) {
            if (starts.size() >= 6) break;
            if (!Double.isNaN(e.crankV)) starts.add(new String[] {Text.day(e.utc, now, TimeZone.getDefault()), Text.start(e.crankV)});
        }
        if (!starts.isEmpty()) {
            LinearLayout list = ui.group(page, "Recent starts");
            for (String[] r : starts) line(list, r[0], r[1], r[1].contains("Weak") ? Palette.CORAL : Palette.TEXT);
        }
        ui.text(page, "Weak below 9.6 V. With the engine running, watch for readings below 13 V or above 15 V. These are general 12 V battery rules of thumb, not Yamaha figures.",
                14, Palette.MUTED);
    }

    private String batteryState(Session s) {
        Derived.Snap snap = new Derived.Snap();
        snap.battery = reading(s, "Battery");
        snap.rpm = reading(s, "RPM");
        snap.fresh = !Double.isNaN(snap.battery) && !Double.isNaN(snap.rpm);
        if (!snap.fresh) return "No reading";
        String c = Derived.charging(snap);
        return c == null ? "Engine off" : c;
    }

    private void trioCell(LinearLayout trio, String label, String value, int gravity) {
        Components ui = host.ui();
        LinearLayout cell = ui.column();
        cell.setGravity(gravity);
        TextView v = ui.text(cell, value, 17, Palette.TEXT);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setGravity(gravity);
        TextView l = ui.text(cell, label, 13, Palette.MUTED);
        l.setGravity(gravity);
        cell.setFocusable(true);
        cell.setContentDescription(label + ", " + value);
        trio.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
    }

    private static int count(double[] values) {
        int n = 0;
        for (double v : values) if (!Double.isNaN(v)) n++;
        return n;
    }

    // ---- ENGINE ----

    private void engine(LinearLayout page, Session s) {
        Components ui = host.ui();
        subHeader(page, Screen.ENGINE.title, this::toMain);
        alerts(page, s, false, true);
        String key = currentKey(s);
        loadSummary(s, key);
        List<HealthLog.Entry> log = host.health(key);
        TripStats stats = s.stats();
        TripStats.Summary last = lastSummary;

        LinearLayout lines = ui.group(page, null);
        TextView count = line(lines, "FI count", fiText(s, "FI count"), Palette.TEXT);
        TextView code = line(lines, "FI code", fiText(s, "FI code"), Palette.TEXT);
        updaters.add(() -> {
            Session now = host.session();
            if (now == null) return;
            setLine(count, "FI count", fiText(now, "FI count"));
            setLine(code, "FI code", fiText(now, "FI code"));
        });
        double idle = Text.latest(stats == null ? Double.NaN : stats.idleStdRpm(), log, e -> e.idleStd);
        line(lines, "Idle stability", Text.idle(idle), Palette.TEXT);
        double peak = stats != null ? stats.peakIntakeC() : last == null ? Double.NaN : last.peakIntakeC;
        double hot = stats != null ? stats.hotIntakeS() : last == null ? Double.NaN : last.hotIntakeS;
        line(lines, stats != null ? "Heat soak, this trip" : "Heat soak, last trip", Text.heat(peak, hot), Palette.TEXT);

        double[] trims = Text.series(log, 12, e -> e.longTrim);
        LinearLayout chart = ui.card(page, false);
        TextView ch = ui.text(chart, "Long fuel trim", 17, Palette.TEXT);
        ch.setTypeface(Typeface.DEFAULT_BOLD);
        if (count(trims) == 0) {
            ui.text(chart, "No warm closed-loop trips yet. Each trip saves its average Long trim.", 14, Palette.MUTED);
        } else {
            ui.text(chart, "Last " + trims.length + (trims.length == 1 ? " trip" : " trips") + " · Flagged beyond ±10 %", 13, Palette.MUTED);
            plot(chart, trims, -15, 15, new double[] {-TripStats.TRIM_FLAG, TripStats.TRIM_FLAG}, Palette.ACCENT, "Long fuel trim chart");
        }
        List<String[]> recent = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (HealthLog.Entry e : log) {
            if (recent.size() >= 5) break;
            if (!Double.isNaN(e.longTrim)) recent.add(new String[] {Text.day(e.utc, now, TimeZone.getDefault()), Text.trim(e.longTrim)});
        }
        if (!recent.isEmpty()) {
            LinearLayout list = ui.group(page, "Long trim by trip");
            for (String[] r : recent) line(list, r[0], r[1], r[1].contains("Check") ? Palette.CORAL : Palette.TEXT);
        }

        double[] idles = Text.series(log, 12, e -> e.idleStd);
        if (count(idles) > 0) {
            LinearLayout ic = ui.card(page, false);
            TextView it = ui.text(ic, "Idle stability", 17, Palette.TEXT);
            it.setTypeface(Typeface.DEFAULT_BOLD);
            ui.text(ic, "Last " + idles.length + (idles.length == 1 ? " trip" : " trips") + " · RPM spread at warm idle, lower is steadier", 13, Palette.MUTED);
            double max = 50;
            for (double v : idles) if (!Double.isNaN(v)) max = Math.max(max, v * 1.2);
            plot(ic, idles, 0, max, new double[0], Palette.ACCENT, "Idle stability chart, latest " + Text.idle(idle));
        }
        research(page, stats, last);
        ui.text(page, "FI codes are shown raw; GearLink has no verified code list.", 13, Palette.MUTED);
    }

    private static String fiText(Session s, String field) {
        String r = s.reading(field);
        return r == null ? "—" : r;
    }

    private void research(LinearLayout page, TripStats stats, TripStats.Summary last) {
        LinearLayout g = host.ui().group(page, "Research");
        double o2 = stats != null ? stats.o2PerMin() : last == null ? Double.NaN : last.o2PerMin;
        double flow = stats != null ? stats.fuelFlowCheck() : last == null ? Double.NaN : last.fuelFlowCheck;
        line(g, "O₂ sensor activity", Text.o2(o2), Palette.TEXT);
        line(g, "Fuel-flow check", Text.flow(flow), Palette.TEXT);
        host.ui().text(page, (stats != null ? "This trip so far. " : "Last trip. ")
                + "Research only: compare between trips on this phone; neither is a calibrated value.", 13, Palette.MUTED);
    }

    /** Loads the newest stored trip summary for {@code key} off the main thread, once per finished trip. */
    private void loadSummary(Session s, String key) {
        String stamp = key + "|" + s.lastTrip();
        if (stamp.equals(summaryStamp)) return;
        summaryStamp = stamp;
        lastSummary = null;
        Activity a = host.ui().activity();
        File root = new File(a.getNoBackupFilesDir(), "trips");
        RecorderService.IO.execute(() -> {
            TripStats.Summary found = null;
            for (File dir : TripStore.list(root)) {
                TripStats.Summary sum = TripStats.Summary.parse(TripStore.summaryOf(dir));
                if (sum != null && (key == null || key.equals(sum.bike))) { found = sum; break; }
            }
            TripStats.Summary result = found;
            a.runOnUiThread(() -> {
                if (a.isDestroyed() || !stamp.equals(summaryStamp)) return;
                lastSummary = result;
                if (result != null && (shown == Screen.ENGINE || shown == Screen.INFO)) host.rerender();
            });
        });
    }

    // ---- DATA ----

    private void data(LinearLayout page, Session s) {
        Components ui = host.ui();
        subHeader(page, Screen.DATA.title, this::toMain);
        LinearLayout card = ui.card(page, false);
        caption(card, "Live buffer", Palette.ACCENT);
        LinearLayout big = ui.row();
        big.setGravity(Gravity.BOTTOM);
        TextView rows = ui.number(null, "0", 26, Palette.TEXT);
        big.addView(rows, wrap());
        TextView of = ui.text(null, " / 10,000 rows", 14, Palette.MUTED);
        of.setPadding(0, 0, 0, ui.dp(4));
        big.addView(of, wrap());
        big.setPadding(0, ui.dp(6), 0, ui.dp(10));
        card.addView(big, full());
        Bar bar = new Bar(ui);
        card.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(6)));
        TextView packets = ui.text(card, "", 14, Palette.MUTED);
        packets.setPadding(0, ui.dp(10), 0, ui.dp(4));
        Button export = ui.button(card, "Export live CSV", Components.Kind.NEUTRAL, () -> host.confirmRolling());
        if (s.busy()) ui.text(card, "Stop the trip to export live data.", 13, Palette.MUTED);

        LinearLayout links = ui.group(page, null);
        ui.groupRow(links, Components.ICON_INFO, "Bike info", null, () -> host.openBike(Screen.INFO));
        ui.groupRow(links, Components.ICON_FILE, "Received records", null, () -> { rawOpen = true; host.rerender(); });

        List<String> keys = new ArrayList<>();
        List<TextView> values = new ArrayList<>();
        Map<String, String> live = s.meter.live;
        if (!live.isEmpty()) {
            LinearLayout all = ui.group(page, "All readings");
            for (String k : new ArrayList<>(live.keySet())) {
                keys.add(k);
                values.add(line(all, k, "—", Palette.TEXT));
            }
        } else {
            ui.text(page, "Readings appear here once the bike sends data.", 14, Palette.MUTED);
        }
        updaters.add(() -> {
            Session now = host.session();
            if (now == null) return;
            long t = SystemClock.elapsedRealtime();
            for (int i = 0; i < keys.size(); i++) {
                String k = keys.get(i);
                String field = Dashboard.reading(true, now.meter.fresh(k, t));
                String text = UiState.value(k, field);
                if (!"—".equals(text)) {
                    int sp = field.indexOf(' ');
                    if (sp >= 0) text += field.substring(sp);
                }
                setLine(values.get(i), k, text);
            }
            int n = now.meter.rows.size();
            String count = String.format(Locale.US, "%,d", n);
            if (!count.contentEquals(rows.getText())) {
                rows.setText(count);
                big.setContentDescription("Live buffer, " + count + " of 10,000 rows");
            }
            float f = n / (float) CAPACITY;
            if (bar.fraction != f) { bar.fraction = f; bar.invalidate(); }
            String p = String.format(Locale.US, "%,d packets · %,d dropped. Oldest rows are replaced when full.", now.packets(), now.meter.dropped);
            if (!p.contentEquals(packets.getText())) packets.setText(p);
            boolean on = n > 0 && !host.exporting() && !now.busy();
            if (export.isEnabled() != on) export.setEnabled(on);
        });
    }

    private void raw(LinearLayout page, Session s) {
        Components ui = host.ui();
        subHeader(page, "Received records", () -> { rawOpen = false; host.rerender(); });
        caption(page, "Experimental decode, latest values per record", Palette.MUTED).setPadding(0, 0, 0, ui.dp(8));
        LinearLayout card = ui.card(page, false);
        TextView t = ui.text(card, "", 13, Palette.TEXT);
        t.setTextIsSelectable(true);
        t.setTypeface(Typeface.MONOSPACE);
        int[] frames = {-1};
        updaters.add(() -> {
            Session now = host.session();
            if (now == null || frames[0] == now.meter.frames) return;
            frames[0] = now.meter.frames;
            String text = now.meter.records();
            t.setText(text.isEmpty() ? "No records received yet." : text);
        });
        t.setText(s.meter.records().isEmpty() ? "No records received yet." : s.meter.records());
    }

    // ---- INFO ----

    private void info(LinearLayout page, Session s) {
        Components ui = host.ui();
        subHeader(page, Screen.INFO.title, this::toMain);
        String key = currentKey(s);
        loadSummary(s, key);
        LinearLayout card = ui.group(page, "Last connection");
        card.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14));
        TextView t = ui.text(card, s.meter.bikeInfo(), 13, Palette.TEXT);
        t.setTextIsSelectable(true);
        t.setTypeface(Typeface.MONOSPACE);
        int[] frames = {s.meter.frames};
        updaters.add(() -> {
            Session now = host.session();
            if (now == null || frames[0] == now.meter.frames) return;
            frames[0] = now.meter.frames;
            t.setText(now.meter.bikeInfo());
        });

        List<HealthLog.Entry> log = host.health(key);
        if (!log.isEmpty()) {
            LinearLayout trend = ui.group(page, "Battery and fuel trim by trip");
            long now = System.currentTimeMillis();
            int shown = 0;
            for (HealthLog.Entry e : log) {
                if (shown++ >= 10) break;
                String v = "Rest " + Text.volts(e.restV) + " · Start " + Text.volts(e.crankV) + " · Trim " + Text.trim(e.longTrim).replace(" · Check fuel mixture", " !");
                boolean flag = HealthLog.weak(e.crankV) || HealthLog.mixtureFlag(e.longTrim);
                line(trend, Text.day(e.utc, now, TimeZone.getDefault()), v, flag ? Palette.CORAL : Palette.TEXT);
            }
        }
        research(page, s.stats(), lastSummary);
    }

    // ---- small views ----

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams full() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void axis(LinearLayout parent, String left, String right) {
        Components ui = host.ui();
        LinearLayout r = ui.row();
        TextView l = ui.text(null, left, 13, Palette.MUTED);
        r.addView(l, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        r.addView(ui.text(null, right, 13, Palette.MUTED), wrap());
        r.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        parent.addView(r, full());
    }

    private void plot(LinearLayout parent, double[] values, double min, double max, double[] marks, int color, String description) {
        Components ui = host.ui();
        Plot p = new Plot(ui, values, min, max, marks, color);
        p.setContentDescription(description);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(120));
        lp.topMargin = ui.dp(12);
        lp.bottomMargin = ui.dp(6);
        parent.addView(p, lp);
    }

    /** A rounded track with an accent fill; decorative (the text next to it carries the value). */
    private static final class Bar extends View {
        float fraction;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Bar(Components ui) {
            super(ui.activity());
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas c) {
            float h = getHeight(), w = getWidth();
            paint.setColor(Palette.LINE);
            r.set(0, 0, w, h);
            c.drawRoundRect(r, h / 2, h / 2, paint);
            float f = Math.max(0, Math.min(1, fraction));
            if (f <= 0) return;
            paint.setColor(Palette.ACCENT);
            r.set(0, 0, Math.max(h, w * f), h);
            c.drawRoundRect(r, h / 2, h / 2, paint);
        }
    }

    /** Line chart of one value per trip, oldest left; dashed lines mark thresholds; NaN leaves a gap. */
    private static final class Plot extends View {
        private final double[] values, marks;
        private final double min, max;
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
                dash = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG);

        Plot(Components ui, double[] values, double min, double max, double[] marks, int color) {
            super(ui.activity());
            this.values = values; this.min = min; this.max = max; this.marks = marks;
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(ui.dp(2));
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setColor(color);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(Components.alpha(color, 0x26));
            dash.setStyle(Paint.Style.STROKE);
            dash.setStrokeWidth(ui.dp(1));
            dash.setColor(Components.alpha(Palette.MUTED, 0x80));
            dash.setPathEffect(new DashPathEffect(new float[] {ui.dp(4), ui.dp(4)}, 0));
            dot.setColor(color);
            setFocusable(true);
        }

        private float y(double v, float h) {
            double f = (Math.max(min, Math.min(max, v)) - min) / (max - min);
            return (float) (h - f * h);
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            for (double m : marks) c.drawLine(0, y(m, h), w, y(m, h), dash);
            int n = values.length;
            float step = n > 1 ? w / (n - 1) : 0;
            Path p = new Path(), area = new Path();
            boolean open = false;
            float startX = 0, lastX = 0;
            for (int i = 0; i < n; i++) {
                double v = values[i];
                float x = n > 1 ? i * step : w / 2, yy;
                if (Double.isNaN(v)) {
                    if (open) { area.lineTo(lastX, h); area.lineTo(startX, h); area.close(); }
                    open = false;
                    continue;
                }
                yy = y(v, h);
                if (!open) { p.moveTo(x, yy); area.moveTo(x, yy); startX = x; open = true; }
                else { p.lineTo(x, yy); area.lineTo(x, yy); }
                lastX = x;
                if (n == 1 || i > 0 && Double.isNaN(values[i - 1]) && (i == n - 1 || Double.isNaN(values[i + 1]))) {
                    c.drawCircle(x, yy, line.getStrokeWidth() * 1.5f, dot);
                }
            }
            if (open) { area.lineTo(lastX, h); area.lineTo(startX, h); area.close(); }
            c.drawPath(area, fill);
            c.drawPath(p, line);
        }
    }

}
