package local.gearlink;

import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Ride tab: speed and RPM dial, pinned readings with sparklines, offline card, and the Edit dashboard screen. */
final class RideTab {
    /** Fixed by v0.7 Task 1; Main implements it. */
    interface Host {
        Components ui();
        Session session();
        DashConfig dash();
        /** Persists to "dashboard". */
        void dash(DashConfig next);
        /** The bike is connected and subscribed. */
        boolean canStart();
        void startOrStop();
        boolean gpsChoice();
        void gpsChoice(boolean on);
        Dashboard.Access access();
        void recover(Dashboard.Access reason);
        /** Connects to {@code key}; null means the most recent remembered bike, or opens Bike → Manage connection. */
        void connect(String key);
        void open(UiState.Tab tab);
        void openBike(BikeTab.Screen screen);
        void rerender();
        String notice();
        /** Display name for a device key, as on the Bike tab. */
        String name(String key);
    }

    static final String NOTE = "Readings other than RPM are decoded experimentally and may be inaccurate.";
    static final int SPARK_POINTS = 60;

    private final Host host;
    private Dialog picker;
    private final List<Runnable> updaters = new ArrayList<>();
    private boolean editing;
    private String shape;
    private final RideModel.NameCache names = new RideModel.NameCache();
    /** 60 s histories for pinned tiles; kept across rerenders. */
    private final Map<String, RideModel.Ring> sparks = new HashMap<>();

    RideTab(Host host) {
        this.host = host;
    }

    boolean editing() { return editing; }

    void editing(boolean on) {
        if (editing == on) return;
        editing = on;
        host.rerender();
    }

    /** Back leaves Edit dashboard first. */
    boolean back() {
        if (!editing) return false;
        editing(false);
        return true;
    }

    void dismiss() { if (picker != null && picker.isShowing()) picker.dismiss(); picker = null; }

    // ---- live state ----

    private String reading(String key) {
        Session s = host.session();
        if (s == null) return Derived.MISSING;
        String r = s.reading(key);
        return r == null ? Derived.MISSING : r;
    }

    /** Decoder reading, or the derived value for derived tile keys. */
    private String tileReading(String key) {
        Session s = host.session();
        if (s == null) return Derived.MISSING;
        String d = RideModel.derived(key, this::reading, s.window(), s.stats());
        return d != null ? d : reading(key);
    }

    private String state() {
        Session s = host.session();
        if (s == null) return "Offline";
        return RideModel.state(s.linked(), s.subscribed(), s.reconnecting(), s.busy(), s.autoTrip());
    }

    private boolean stale() {
        Session s = host.session();
        return s != null && s.subscribed() && !s.reconnecting() && !s.loggingIn() && reading("RPM").equals(Derived.MISSING);
    }

    /** Bike name through the cache, so value refreshes make no binder call for an unchanged key. */
    private String bikeName() {
        String key = bikeKey();
        return key == null ? null : names.get(key, host::name);
    }

    /** Current, preferred, else most recent remembered bike. */
    private String bikeKey() {
        Session s = host.session();
        if (s == null) return null;
        if (s.key() != null) return s.key();
        if (s.preferred() != null) return s.preferred();
        List<String> recent = s.recent.keys();
        return recent.isEmpty() ? null : recent.get(0);
    }

    private boolean hasSaved() {
        Session s = host.session();
        return s != null && !s.recent.keys().isEmpty();
    }

    private String alertsKey() {
        Session s = host.session();
        StringBuilder b = new StringBuilder();
        if (s != null) for (Alerts.State a : s.alerts.active()) b.append(a.message).append(';');
        return b.toString();
    }

    /** Everything that changes the page structure rather than a value; a change triggers a rerender. */
    private String shape() {
        Session s = host.session();
        if (s == null) return "none";
        return editing + "|" + state() + "|" + s.busy() + "|" + s.arming() + "|" + stale() + "|" + host.access() + "|"
                + hasSaved() + "|" + bikeName() + "|" + s.loggingIn() + "|" + s.needsLogin() + "|" + host.canStart()
                + "|" + host.gpsChoice() + "|" + host.notice() + "|" + alertsKey();
    }

    void refresh() {
        if (host.session() == null) return;
        if (shape != null && !shape.equals(shape())) {
            host.rerender();
            return;
        }
        sample();
        for (Runnable r : updaters) r.run();
    }

    /** One sparkline point a second for each pinned tile. */
    private void sample() {
        if (editing) return;
        long now = SystemClock.elapsedRealtime();
        for (String key : host.dash().pinned()) ring(key).sample(now, RideModel.number(tileReading(key)));
    }

    private RideModel.Ring ring(String key) {
        RideModel.Ring r = sparks.get(key);
        if (r == null) sparks.put(key, r = new RideModel.Ring(SPARK_POINTS));
        return r;
    }

    // ---- render ----

    /** {@code bar} is Main's bottom action bar above the nav; Ride fills it with Start/Stop and GPS. */
    void render(LinearLayout page, LinearLayout bar) {
        updaters.clear();
        names.clear();
        Components ui = host.ui();
        Session s = host.session();
        if (s == null) {
            ui.text(page, "Starting…", 16, Palette.MUTED);
            shape = null;
            return;
        }
        if (editing) {
            editScreen(page, bar);
            shape = shape();
            return;
        }
        String st = state();
        topRow(page, st);
        alerts(page, s);
        if (s.needsLogin()) ui.banner(page, Session.NEEDS_LOGIN, "Add login", () -> host.openBike(BikeTab.Screen.CONNECTION));
        if (RideModel.live(st)) {
            if (stale()) ui.banner(page, "No data from the bike for 2 seconds. Readings show — until packets return.", null, null);
            Dashboard.Access a = host.access();
            if (a != null && a != Dashboard.Access.READY) ui.banner(page, recoveryText(a), a.action, () -> host.recover(a));
            notice(page);
            dial(page);
            readings(page, host.dash());
        } else {
            notice(page);
            offline(page, st);
        }
        if (s.linked() || s.reconnecting() || s.busy()) tripBar(bar, s);
        sample();
        shape = shape();
        for (Runnable r : updaters) r.run();
    }

    private static String recoveryText(Dashboard.Access a) {
        switch (a) {
            case PERMISSION: return "GearLink needs the Nearby devices permission to reach the bike.";
            case BLUETOOTH: return "Bluetooth is off. Turn it on to connect to the bike.";
            case PAIRING: return "The bike is not paired. Pair it in Android Bluetooth settings first.";
            default: return "";
        }
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
    }

    private LinearLayout.LayoutParams full() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void notice(LinearLayout page) {
        String notice = host.notice();
        if (notice == null) return;
        TextView t = host.ui().text(page, notice, 14, Palette.GOLD);
        t.setPadding(0, 0, 0, host.ui().dp(Components.GAP_DP));
    }

    // ---- top row ----

    private void topRow(LinearLayout page, String st) {
        Components ui = host.ui();
        LinearLayout row = ui.row();
        LinearLayout chip = ui.row();
        chip.setBackground(ui.shape(Palette.SURFACE, 999, 0));
        chip.setPadding(ui.dp(14), ui.dp(8), ui.dp(10), ui.dp(8));
        View bt = new View(ui.activity());
        bt.setBackground(ui.icon(Components.ICON_DEVICES, RideModel.live(st) ? Palette.ACCENT : Palette.TEXT));
        bt.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18));
        blp.rightMargin = ui.dp(8);
        chip.addView(bt, blp);
        String name = bikeName();
        String label = name == null ? "Add bike" : name;
        TextView t = ui.text(null, label, 16, Palette.TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        chip.addView(t, wrap());
        View chev = new View(ui.activity());
        chev.setBackground(ui.icon(Components.ICON_CHEVRON, Palette.MUTED));
        chev.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ui.dp(16), ui.dp(16));
        clp.leftMargin = ui.dp(6);
        chip.addView(chev, clp);
        ui.tap(chip, label + ", " + st + ". Manage connection", () -> host.openBike(BikeTab.Screen.CONNECTION));
        LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        chlp.rightMargin = ui.dp(Components.GAP_DP);
        LinearLayout holder = ui.row();
        holder.addView(chip, wrap());
        row.addView(holder, chlp);
        int color = RideModel.stateColor(st);
        TextView dot = ui.text(null, st, 14, color);
        dot.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
        d.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        d.setColor(color);
        d.setSize(ui.dp(8), ui.dp(8));
        dot.setCompoundDrawablesRelativeWithIntrinsicBounds(d, null, null, null);
        dot.setCompoundDrawablePadding(ui.dp(8));
        dot.setGravity(Gravity.CENTER_VERTICAL);
        dot.setContentDescription("Status " + st);
        row.addView(dot, wrap());
        LinearLayout.LayoutParams lp = full();
        lp.bottomMargin = ui.dp(Components.GAP_DP + 4);
        page.addView(row, lp);
    }

    // ---- banners ----

    /** Regulator alerts in gold, FI codes in coral; the wording comes from {@link Alerts}. */
    private void alerts(LinearLayout page, Session s) {
        Components ui = host.ui();
        for (Alerts.State a : s.alerts.active()) {
            int color = RideModel.alertColor(a.kind);
            boolean fi = a.kind == Alerts.Kind.FI_CODE;
            LinearLayout b = ui.row();
            b.setBackground(ui.shape(Components.alpha(color, 0x1a), 14, Components.alpha(color, 0x80)));
            b.setPadding(ui.dp(12), ui.dp(10), ui.dp(10), ui.dp(10));
            View iv = new View(ui.activity());
            iv.setBackground(ui.icon(Components.ICON_WARN, color));
            iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ui.dp(22), ui.dp(22));
            ilp.rightMargin = ui.dp(10);
            b.addView(iv, ilp);
            TextView m = ui.text(null, a.message, 15, color);
            m.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            b.addView(m, weight());
            View chev = new View(ui.activity());
            chev.setBackground(ui.icon(Components.ICON_CHEVRON, color));
            chev.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            b.addView(chev, new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)));
            ui.tap(b, a.message + ". Open " + (fi ? "Engine" : "Battery"),
                    () -> host.openBike(fi ? BikeTab.Screen.ENGINE : BikeTab.Screen.BATTERY));
            LinearLayout.LayoutParams lp = full();
            lp.bottomMargin = ui.dp(Components.GAP_DP + 4);
            page.addView(b, lp);
        }
    }

    // ---- dial ----

    private void dial(LinearLayout page) {
        Components ui = host.ui();
        Gauge.Dial dial = new Gauge.Dial(ui);
        LinearLayout.LayoutParams lp = full();
        lp.bottomMargin = ui.dp(Components.GAP_DP * 2);
        page.addView(dial, lp);
        updaters.add(() -> {
            String rpm = reading("RPM");
            double n = RideModel.number(rpm);
            dial.set(UiState.value("Speed", reading("Speed")), UiState.value("RPM", rpm),
                    Double.isNaN(n) ? -1 : (int) Math.round(n), host.dash().redline);
        });
    }

    // ---- readings ----

    private void readings(LinearLayout page, DashConfig c) {
        Components ui = host.ui();
        LinearLayout head = ui.row();
        TextView h = ui.text(null, "Live readings", 18, Palette.TEXT);
        h.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        h.setAccessibilityHeading(true);
        head.addView(h, weight());
        TextView edit = ui.text(null, "Edit", 16, Palette.ACCENT);
        edit.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        Drawable tune = ui.icon(Components.ICON_TUNE, Palette.ACCENT);
        tune.setBounds(0, 0, ui.dp(20), ui.dp(20));
        edit.setCompoundDrawablesRelative(tune, null, null, null);
        edit.setCompoundDrawablePadding(ui.dp(8));
        edit.setGravity(Gravity.CENTER_VERTICAL);
        edit.setPadding(ui.dp(8), 0, ui.dp(4), 0);
        ui.tap(edit, "Edit dashboard", () -> editing(true));
        head.addView(edit, wrap());
        LinearLayout.LayoutParams hlp = full();
        hlp.bottomMargin = ui.dp(Components.GAP_DP);
        page.addView(head, hlp);

        List<String> pinned = c.pinned();
        int gap = ui.dp(10);
        for (int i = 0; i < pinned.size(); i += 2) {
            LinearLayout r = ui.row();
            r.setGravity(Gravity.TOP);
            r.setBaselineAligned(false);
            LinearLayout.LayoutParams a = weight();
            a.rightMargin = gap / 2;
            r.addView(pinnedTile(pinned.get(i)), a);
            LinearLayout.LayoutParams b = weight();
            b.leftMargin = gap / 2;
            r.addView(i + 1 < pinned.size() ? pinnedTile(pinned.get(i + 1)) : new View(ui.activity()), b);
            LinearLayout.LayoutParams lp = full();
            lp.bottomMargin = gap;
            page.addView(r, lp);
        }
        if (c.tiles.size() > pinned.size()) {
            LinearLayout group = ui.group(page, "More readings");
            for (String key : c.tiles.subList(pinned.size(), c.tiles.size())) listRow(group, key);
        }
    }

    private View pinnedTile(String key) {
        Components ui = host.ui();
        DashConfig.Reading r = DashConfig.tile(key);
        String label = r == null ? key : r.label, unit = r == null ? "" : r.unit;
        LinearLayout card = ui.column();
        card.setBackground(ui.shape(Palette.SURFACE, Components.CARD_RADIUS_DP, 0));
        card.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(10));
        card.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        card.setFocusable(true);
        TextView cap = ui.caption(card, label);
        cap.setMaxLines(2); // "Trip economy · est." wraps at large font instead of hiding the est. cue
        cap.setEllipsize(android.text.TextUtils.TruncateAt.END);
        cap.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout v = ui.row();
        v.setGravity(Gravity.BOTTOM);
        TextView n = ui.number(null, Derived.MISSING, 28, Palette.TEXT);
        n.setSingleLine(true);
        n.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        // Values shrink to fit rather than clip at the largest font size; the unit keeps its width.
        n.setAutoSizeTextTypeUniformWithConfiguration(12, 28, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        n.setGravity(Gravity.BOTTOM);
        v.addView(n, new LinearLayout.LayoutParams(0, ui.dp(44), 1));
        if (!unit.isEmpty()) {
            TextView u = ui.text(null, " " + unit, 14, Palette.MUTED);
            u.setSingleLine(true);
            u.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            v.addView(u, wrap());
        }
        LinearLayout.LayoutParams vlp = full();
        vlp.topMargin = ui.dp(4);
        card.addView(v, vlp);
        Gauge.Spark spark = new Gauge.Spark(ui, Palette.ACCENT);
        spark.set(ring(key));
        LinearLayout.LayoutParams slp = full();
        slp.topMargin = ui.dp(6);
        card.addView(spark, slp);
        updaters.add(() -> {
            String value = RideModel.value(tileReading(key), unit);
            if (RideModel.changed(n.getText(), value)) n.setText(value);
            card.setContentDescription(RideModel.tileDescription(key, label, value, unit));
            spark.invalidate();
        });
        return card;
    }

    private void listRow(LinearLayout group, String key) {
        Components ui = host.ui();
        DashConfig.Reading r = DashConfig.tile(key);
        String label = r == null ? key : r.label, unit = r == null ? "" : r.unit;
        LinearLayout row = ui.row();
        row.setMinimumHeight(ui.dp(Components.TOUCH_DP + 4));
        row.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(8));
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        row.setFocusable(true);
        TextView t = ui.text(null, label, 16, Palette.TEXT);
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(t, weight());
        TextView v = ui.number(null, Derived.MISSING, 16, Palette.TEXT);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(v, wrap());
        updaters.add(() -> {
            String value = RideModel.value(tileReading(key), unit);
            String shown = Derived.MISSING.equals(value) || unit.isEmpty() ? value : value + " " + unit;
            if (RideModel.changed(v.getText(), shown)) v.setText(shown);
            row.setContentDescription(RideModel.tileDescription(key, label, value, unit));
        });
        group.addView(row, full());
    }

    // ---- offline card ----

    private void offline(LinearLayout page, String st) {
        Components ui = host.ui();
        LinearLayout box = ui.column();
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(0, ui.dp(40), 0, ui.dp(16));
        ui.scooter(box, 150);
        Dashboard.Access a = host.access();
        boolean saved = hasSaved();
        TextView title = ui.text(box, RideModel.offlineTitle(a, saved, st), 22, Palette.TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setGravity(Gravity.CENTER);
        title.setAccessibilityHeading(true);
        TextView body = ui.text(box, RideModel.offlineBody(a, saved ? bikeName() : null, st), 15, Palette.MUTED);
        body.setGravity(Gravity.CENTER);
        body.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(16));
        if (RideModel.offerAction(a, st)) {
            ui.button(box, Dashboard.next(a), Components.Kind.PRIMARY, () -> {
                if (a != null && a != Dashboard.Access.READY) host.recover(a);
                else host.connect(null);
            });
        }
        if (saved) {
            TextView manage = ui.text(box, "Manage bike", 16, Palette.ACCENT);
            manage.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            manage.setGravity(Gravity.CENTER);
            ui.tap(manage, "Manage bike", () -> host.open(UiState.Tab.BIKE));
        }
        page.addView(box, full());
        // Tiles and the redline stay editable with no bike, as in v0.6.1.
        DashConfig c = host.dash();
        LinearLayout dash = ui.group(page, "Dashboard");
        ui.groupRow(dash, Components.ICON_TUNE, "Edit dashboard",
                RideModel.dashSummary(c.tiles.size(), c.redline), () -> editing(true));
    }

    // ---- bottom bar ----

    /** Main's bottom bar: Start trip or Stop trip with the trip clock, plus the phone GPS choice. */
    private void tripBar(LinearLayout bar, Session s) {
        if (bar == null) return;
        Components ui = host.ui();
        boolean busy = s.busy();
        Button main = ui.button(null, RideModel.tripLabel(busy, s.arming(), s.duration()),
                busy ? Components.Kind.RECORD : Components.Kind.PRIMARY, host::startOrStop);
        if (!busy) main.setEnabled(host.canStart());
        main.setMinHeight(ui.dp(56));
        main.setMinimumHeight(ui.dp(56));
        bar.addView(main, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (busy && !s.arming()) updaters.add(() -> {
            Session now = host.session();
            String label = RideModel.tripLabel(true, false, now == null ? 0 : now.duration());
            if (RideModel.changed(main.getText(), label)) main.setText(label);
        });
        boolean gps = host.gpsChoice();
        Button g = ui.button(null, RideModel.gpsLabel(gps), gps ? Components.Kind.OUTLINE : Components.Kind.NEUTRAL, () -> {
            host.gpsChoice(!host.gpsChoice());
            host.rerender();
        });
        Drawable pin = ui.icon(Components.ICON_GPS, busy ? Palette.ON_DISABLED : gps ? Palette.ACCENT : Palette.TEXT);
        pin.setBounds(0, 0, ui.dp(20), ui.dp(20));
        g.setCompoundDrawablesRelative(pin, null, null, null);
        g.setCompoundDrawablePadding(ui.dp(8));
        g.setMinHeight(ui.dp(56));
        g.setMinimumHeight(ui.dp(56));
        g.setSelected(gps);
        g.setEnabled(!busy);
        g.setContentDescription((gps ? "Phone GPS, on" : "Phone GPS, off") + (busy ? ", fixed while recording" : ""));
        LinearLayout.LayoutParams glp = wrap();
        glp.leftMargin = ui.dp(Components.GAP_DP + 2);
        bar.addView(g, glp);
    }

    // ---- Edit dashboard ----

    private void editScreen(LinearLayout page, LinearLayout bar) {
        Components ui = host.ui();
        DashConfig c = host.dash();
        LinearLayout head = ui.row();
        head.setMinimumHeight(ui.dp(Components.TOUCH_DP));
        ui.iconButton(head, Components.ICON_BACK, "Back", Components.Kind.NEUTRAL, () -> editing(false));
        TextView title = ui.text(null, "Edit dashboard", 24, Palette.TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setAccessibilityHeading(true);
        LinearLayout.LayoutParams tlp = weight();
        tlp.leftMargin = ui.dp(12);
        head.addView(title, tlp);
        LinearLayout.LayoutParams hlp = full();
        hlp.bottomMargin = ui.dp(Components.GAP_DP);
        page.addView(head, hlp);

        TextView intro = ui.text(page, "Choose dashboard readings and use the arrows to reorder them. The first "
                + DashConfig.PINNED + " are pinned with a 60-second graph.", 15, Palette.MUTED);
        intro.setPadding(0, 0, 0, ui.dp(6));
        TextView note = ui.text(page, NOTE, 14, Palette.GOLD);
        note.setPadding(0, 0, 0, ui.dp(8));

        LinearLayout on = ui.group(page, "On dashboard");
        if (c.tiles.isEmpty()) {
            TextView none = ui.text(on, "No readings. Add one below.", 15, Palette.MUTED);
            none.setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(16));
        }
        for (int i = 0; i < c.tiles.size(); i++) editRow(on, c, i);

        LinearLayout red = ui.group(page, "Redline");
        redlineRow(red, c);

        LinearLayout avail = ui.group(page, c.full() ? "Available · dashboard full" : "Available");
        for (DashConfig.Reading r : DashConfig.TILES) {
            if (c.shown(r.key)) continue;
            addRow(avail, r, !c.full());
        }

        ui.button(page, "Reset to default", Components.Kind.NEUTRAL, () -> {
            host.dash(DashConfig.defaults());
            ui.toast("Dashboard reset to default");
            host.rerender();
        });
        if (bar != null) {
            Button done = ui.button(null, "Done", Components.Kind.PRIMARY, () -> editing(false));
            bar.addView(done, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
    }

    private void editRow(LinearLayout group, DashConfig c, int i) {
        Components ui = host.ui();
        String key = c.tiles.get(i);
        DashConfig.Reading r = DashConfig.tile(key);
        String label = r == null ? key : r.label;
        LinearLayout row = ui.row();
        row.setMinimumHeight(ui.dp(Components.ROW_DP));
        row.setPadding(ui.dp(16), ui.dp(4), ui.dp(4), ui.dp(4));
        LinearLayout text = ui.column();
        text.addView(ui.text(null, label, 16, Palette.TEXT), full());
        if (i < DashConfig.PINNED) text.addView(ui.text(null, "Pinned", 13, Palette.ACCENT), full());
        row.addView(text, weight());
        small(row, "↑", "Move " + label + " up", i > 0, () -> change(host.dash().move(i, -1)));
        small(row, "↓", "Move " + label + " down", i < c.tiles.size() - 1, () -> change(host.dash().move(i, 1)));
        small(row, "✕", "Remove " + label, true, () -> change(host.dash().remove(i)));
        group.addView(row, full());
    }

    private void redlineRow(LinearLayout group, DashConfig c) {
        Components ui = host.ui();
        LinearLayout row = ui.row();
        row.setMinimumHeight(ui.dp(Components.ROW_DP));
        row.setPadding(ui.dp(16), ui.dp(4), ui.dp(4), ui.dp(4));
        LinearLayout text = ui.column();
        text.addView(ui.text(null, "Caution from", 16, Palette.TEXT), full());
        TextView value = ui.number(null, RideModel.redlineText(c.redline), 15, Palette.CORAL);
        text.addView(value, full());
        text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        text.setFocusable(true);
        text.setContentDescription("Redline, " + RideModel.redlineText(c.redline));
        row.addView(text, weight());
        small(row, "−", "Lower redline", c.redline > DashConfig.REDLINE_MIN,
                () -> change(host.dash().redline(host.dash().redline - DashConfig.REDLINE_STEP)));
        small(row, "+", "Raise redline", c.redline < DashConfig.REDLINE_MAX,
                () -> change(host.dash().redline(host.dash().redline + DashConfig.REDLINE_STEP)));
        group.addView(row, full());
    }

    private void addRow(LinearLayout group, DashConfig.Reading r, boolean enabled) {
        Components ui = host.ui();
        LinearLayout row = ui.row();
        row.setMinimumHeight(ui.dp(Components.ROW_DP));
        row.setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(6));
        LinearLayout text = ui.column();
        text.addView(ui.text(null, r.label, 16, enabled ? Palette.TEXT : Palette.ON_DISABLED), full());
        String live = RideModel.value(tileReading(r.key), r.unit);
        String shown = Derived.MISSING.equals(live) || r.unit.isEmpty() ? live : live + " " + r.unit;
        text.addView(ui.text(null, shown, 13, Palette.MUTED), full());
        row.addView(text, weight());
        TextView plus = ui.text(null, "+", 22, enabled ? Palette.ACCENT : Palette.ON_DISABLED);
        plus.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(plus, wrap());
        if (enabled) {
            ui.tap(row, "Add " + RideModel.tileDescription(r.key, r.label, live, r.unit), () -> {
                change(host.dash().add(r.key));
                ui.toast("Added to dashboard");
            });
        } else {
            row.setContentDescription(r.label + ", dashboard full");
        }
        group.addView(row, full());
    }

    private void change(DashConfig next) {
        host.dash(next);
        host.rerender();
    }

    /** A 48 dp text button for edit rows; disabled ones turn grey and stay announced. */
    private void small(LinearLayout row, String glyph, String label, boolean enabled, Runnable action) {
        Components ui = host.ui();
        TextView b = ui.text(null, glyph, 20, enabled ? Palette.TEXT : Palette.LINE);
        b.setGravity(Gravity.CENTER);
        ui.tap(b, label, action);
        b.setEnabled(enabled);
        if (!enabled) b.setContentDescription(label + ", unavailable");
        row.addView(b, new LinearLayout.LayoutParams(ui.dp(Components.TOUCH_DP), ui.dp(Components.TOUCH_DP)));
    }
}
