package local.gearlink;

import android.app.Dialog;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Ride tab: live dashboard, plus in-place Edit dashboard mode. */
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

    private final Host host;
    private Dialog picker;
    private final List<Runnable> updaters = new ArrayList<>();
    private boolean editing;
    private String shape;
    private final RideModel.NameCache names = new RideModel.NameCache();

    RideTab(Host host) {
        this.host = host;
    }

    boolean editing() { return editing; }

    void editing(boolean on) {
        if (editing == on) return;
        editing = on;
        host.rerender();
    }

    boolean back() {
        if (!editing) return false;
        editing(false);
        return true;
    }

    // ---- live state ----

    private String reading(String key) {
        Session s = host.session();
        if (s == null) return "—";
        String r = s.reading(key);
        return r == null ? "—" : r;
    }

    private String status() {
        Session s = host.session();
        if (s == null) return UiState.status(false, false, false);
        return UiState.status(s.linked(), s.subscribed(), !reading("RPM").equals("—"), s.reconnecting(), s.loggingIn());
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

    /** Everything that changes the page structure rather than a value; a change triggers a rerender. */
    private String shape() {
        Session s = host.session();
        if (s == null) return "none";
        boolean stale = s.subscribed() && reading("RPM").equals("—");
        return editing + "|" + status() + "|" + s.busy() + "|" + stale + "|" + host.access() + "|"
                + hasSaved() + "|" + bikeName() + "|" + s.loggingIn() + "|" + s.needsLogin() + "|" + host.canStart()
                + "|" + host.gpsChoice() + "|" + host.notice();
    }

    void refresh() {
        if (host.session() == null) return;
        if (shape != null && !shape.equals(shape())) {
            host.rerender();
            return;
        }
        for (Runnable r : updaters) r.run();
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
        DashConfig c = host.dash();
        if (editing) {
            editBar(page);
            styles(page, c);
            TextView hint = ui.text(page, "Tap any outlined part to change it.", 13, Palette.MUTED);
            hint.setPadding(0, 0, 0, ui.dp(8));
        } else {
            deviceBar(page);
            if (s.busy()) recordingBar(page);
            if (s.subscribed() && !s.reconnecting() && !s.loggingIn() && reading("RPM").equals("—"))
                ui.banner(page, "No data from the bike for 2 seconds. Readings show — until packets return.", null, null);
            if (s.needsLogin()) ui.banner(page, Session.NEEDS_LOGIN, "Add login", () -> host.openBike(BikeTab.Screen.CONNECTION));
            Dashboard.Access a = host.access();
            if (a != null && a != Dashboard.Access.READY) ui.banner(page, recoveryText(a), a.action, () -> host.recover(a));
            customizeButton(page);
        }
        gauges(page, c);
        tiles(page, c);
        TextView note = ui.text(page, NOTE, 13, Palette.MUTED);
        note.setPadding(0, ui.dp(4), 0, ui.dp(12));
        if (!editing) {
            action(page, s);
            tripBar(bar, s);
        }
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

    private static int statusColor(String status) {
        if ("Live".equals(status)) return Palette.ACCENT;
        if (status.startsWith("No data") || status.startsWith("Reconnecting")
                || status.startsWith("Logging in")) return Palette.GOLD;
        return Palette.MUTED;
    }

    private void deviceBar(LinearLayout page) {
        Components ui = host.ui();
        LinearLayout bar = ui.row();
        bar.setBackground(ui.shape(Palette.SURFACE, 16, Palette.LINE));
        bar.setPadding(ui.dp(14), ui.dp(8), ui.dp(8), ui.dp(8));
        String name = bikeName();
        String label = name == null ? "No bike" : name;
        TextView t = ui.text(null, label, 16, Palette.TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        bar.addView(t, weight());
        String st = status();
        TextView chip = ui.chip(null, st, statusColor(st), false);
        bar.addView(chip, wrap());
        View chev = new View(ui.activity());
        chev.setBackground(ui.icon(Components.ICON_CHEVRON, Palette.MUTED));
        chev.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20));
        clp.leftMargin = ui.dp(6);
        bar.addView(chev, clp);
        ui.tap(bar, label + ", " + st + ". Open Bike", () -> host.open(UiState.Tab.BIKE));
        LinearLayout.LayoutParams lp = full();
        lp.bottomMargin = ui.dp(Components.GAP_DP + 4);
        page.addView(bar, lp);
    }

    private void recordingBar(LinearLayout page) {
        Components ui = host.ui();
        LinearLayout bar = ui.row();
        bar.setBackground(ui.shape(Palette.SURFACE, 16, Components.alpha(Palette.CORAL, 0x66)));
        bar.setPadding(ui.dp(10), ui.dp(8), ui.dp(14), ui.dp(8));
        TextView chip = ui.chip(null, "Recording trip", Palette.CORAL, true);
        bar.addView(chip, wrap());
        bar.addView(new View(ui.activity()), weight());
        TextView time = ui.number(null, "", 15, Palette.TEXT);
        bar.addView(time, wrap());
        ui.tap(bar, "Recording trip. Open Trips", () -> host.open(UiState.Tab.TRIPS));
        updaters.add(() -> {
            Session s = host.session();
            String clock = UiState.clock(s == null ? 0 : s.duration());
            if (RideModel.changed(time.getText(), clock)) time.setText(clock);
            bar.setContentDescription("Recording trip, " + clock + ". Open Trips");
        });
        LinearLayout.LayoutParams lp = full();
        lp.bottomMargin = ui.dp(Components.GAP_DP + 4);
        page.addView(bar, lp);
    }

    private void customizeButton(LinearLayout page) {
        Components ui = host.ui();
        LinearLayout r = ui.row();
        r.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        TextView b = ui.text(null, "Customize", 14, Palette.ACCENT);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        Drawable pen = ui.icon(Components.ICON_EDIT, Palette.ACCENT);
        pen.setBounds(0, 0, ui.dp(18), ui.dp(18));
        b.setCompoundDrawablesRelative(pen, null, null, null);
        b.setCompoundDrawablePadding(ui.dp(6));
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setPadding(ui.dp(10), 0, ui.dp(10), 0);
        ui.tap(b, "Customize dashboard", () -> editing(true));
        r.addView(b, wrap());
        page.addView(r, full());
    }

    private void editBar(LinearLayout page) {
        Components ui = host.ui();
        LinearLayout bar = ui.row();
        bar.setBackground(ui.shape(Palette.ACCENT_DIM, 16, Components.alpha(Palette.ACCENT, 0x66)));
        bar.setPadding(ui.dp(14), ui.dp(6), ui.dp(8), ui.dp(6));
        TextView t = ui.text(null, "Customize dashboard", 16, Palette.TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setAccessibilityHeading(true);
        bar.addView(t, weight());
        Button reset = ui.button(null, "Reset", Components.Kind.NEUTRAL, () -> {
            host.dash(DashConfig.defaults());
            ui.toast("Dashboard reset to default");
            host.rerender();
        });
        LinearLayout.LayoutParams rlp = wrap();
        rlp.rightMargin = ui.dp(Components.GAP_DP);
        bar.addView(reset, rlp);
        Button done = ui.button(null, "Done", Components.Kind.PRIMARY, () -> editing(false));
        bar.addView(done, wrap());
        LinearLayout.LayoutParams lp = full();
        lp.bottomMargin = ui.dp(Components.GAP_DP + 4);
        page.addView(bar, lp);
    }

    private void styles(LinearLayout page, DashConfig c) {
        Components ui = host.ui();
        ui.caption(page, "Style");
        LinearLayout r = ui.row();
        r.setPadding(0, ui.dp(8), 0, ui.dp(8));
        DashConfig.Style[] all = DashConfig.Style.values();
        for (int i = 0; i < all.length; i++) {
            DashConfig.Style st = all[i];
            boolean sel = st == c.style;
            int color = sel ? Palette.ACCENT : Palette.MUTED;
            LinearLayout item = ui.column();
            item.setGravity(Gravity.CENTER);
            item.setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8));
            item.setBackground(ui.shape(sel ? Palette.ACCENT_DIM : Palette.SURFACE, 14, sel ? Palette.ACCENT : Palette.LINE));
            Thumb th = new Thumb(ui, st, color);
            th.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(th, new LinearLayout.LayoutParams(ui.dp(40), ui.dp(28)));
            TextView t = ui.text(null, st.label, 13, sel ? Palette.TEXT : Palette.MUTED);
            t.setGravity(Gravity.CENTER);
            t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams tlp = wrap();
            tlp.topMargin = ui.dp(4);
            item.addView(t, tlp);
            item.setSelected(sel);
            ui.tap(item, st.label + " style" + (sel ? ", selected" : ""), () -> {
                host.dash(host.dash().style(st));
                host.rerender();
            });
            LinearLayout.LayoutParams lp = weight();
            if (i > 0) lp.leftMargin = ui.dp(Components.GAP_DP);
            r.addView(item, lp);
        }
        page.addView(r, full());
    }

    // ---- gauges ----

    private static String unitLabel(DashConfig.Reading r) {
        return r.unit.isEmpty() ? r.label : r.label + " · " + r.unit;
    }

    private double fraction(DashConfig.Reading r) {
        return UiState.fraction(UiState.number(reading(r.key)), r.min, r.max);
    }

    private void bindGauge(Gauge g, DashConfig.Reading r) {
        updaters.add(() -> g.set(fraction(r), UiState.value(r.key, reading(r.key)), unitLabel(r)));
    }

    private TextView bindValue(TextView t, String key) {
        updaters.add(() -> {
            String next = UiState.value(key, reading(key));
            if (RideModel.changed(t.getText(), next)) t.setText(next);
        });
        return t;
    }

    private void gauges(LinearLayout page, DashConfig c) {
        DashConfig.Reading m = DashConfig.gauge(c.main), sec = DashConfig.gauge(c.second);
        if (m == null) m = DashConfig.gauge("RPM");
        if (sec == null) sec = DashConfig.gauge("Speed");
        Components ui = host.ui();
        if (c.style == DashConfig.Style.TWIN) {
            LinearLayout r = ui.row();
            r.setGravity(Gravity.TOP);
            LinearLayout left = ui.column(), right = ui.column();
            ring(left, m);
            ring(right, sec);
            if (editing) {
                LinearLayout.LayoutParams l1 = weight();
                l1.rightMargin = ui.dp(6);
                r.addView(outlined(left, c, false, m), l1);
                LinearLayout.LayoutParams l2 = weight();
                l2.leftMargin = ui.dp(6);
                r.addView(outlined(right, c, true, sec), l2);
                LinearLayout.LayoutParams lp = full();
                lp.bottomMargin = ui.dp(Components.GAP_DP + 4);
                page.addView(r, lp);
            } else {
                LinearLayout card = ui.card(page, true);
                r.addView(left, weight());
                r.addView(right, weight());
                card.addView(r, full());
            }
            return;
        }
        LinearLayout mainPart = ui.column();
        switch (c.style) {
            case HALO: {
                LinearLayout card = ui.card(mainPart, true);
                Gauge g = new Gauge(ui, Gauge.HALO);
                card.addView(g, full());
                bindGauge(g, m);
                break;
            }
            case FOCUS: {
                mainPart.setPadding(0, ui.dp(16), 0, ui.dp(8));
                ui.caption(mainPart, unitLabel(m));
                TextView big = ui.number(mainPart, "—", 96, Palette.TEXT);
                big.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
                big.setIncludeFontPadding(false);
                bindValue(big, m.key);
                Gauge g = new Gauge(ui, Gauge.LINE);
                g.ticks(RideModel.ticks(m));
                mainPart.addView(g, full());
                bindGauge(g, m);
                break;
            }
            default: horizon(mainPart, m, sec); break;
        }
        LinearLayout secPart = null;
        if (c.style != DashConfig.Style.HORIZON || editing) {
            secPart = ui.column();
            secondCard(secPart, sec);
        }
        if (editing) {
            LinearLayout.LayoutParams lp = full();
            lp.topMargin = ui.dp(6);
            lp.bottomMargin = ui.dp(Components.GAP_DP + 8);
            page.addView(outlined(mainPart, c, false, m), lp);
            LinearLayout.LayoutParams lp2 = full();
            lp2.topMargin = ui.dp(6);
            lp2.bottomMargin = ui.dp(Components.GAP_DP + 8);
            page.addView(outlined(secPart, c, true, sec), lp2);
        } else {
            page.addView(mainPart, full());
            if (secPart != null) page.addView(secPart, full());
        }
    }

    private void ring(LinearLayout parent, DashConfig.Reading r) {
        Gauge g = new Gauge(host.ui(), Gauge.RING);
        parent.addView(g, full());
        bindGauge(g, r);
    }

    private void horizon(LinearLayout parent, DashConfig.Reading m, DashConfig.Reading sec) {
        Components ui = host.ui();
        LinearLayout card = ui.card(parent, true);
        ui.caption(card, RideModel.scaleLabel(m));
        Gauge g = new Gauge(ui, Gauge.BAR);
        g.ticks(RideModel.ticks(m));
        LinearLayout.LayoutParams glp = full();
        glp.topMargin = ui.dp(10);
        card.addView(g, glp);
        bindGauge(g, m);
        LinearLayout r = ui.row();
        r.setGravity(Gravity.BOTTOM);
        LinearLayout left = ui.column();
        TextView big = ui.number(left, "—", 60, Palette.TEXT);
        big.setIncludeFontPadding(false);
        bindValue(big, m.key);
        ui.caption(left, unitLabel(m));
        r.addView(left, weight());
        if (!editing) {
            LinearLayout right = ui.column();
            right.setGravity(Gravity.END);
            TextView two = ui.number(right, "—", 40, Palette.TEXT);
            two.setGravity(Gravity.END);
            two.setIncludeFontPadding(false);
            bindValue(two, sec.key);
            TextView cap = ui.caption(right, unitLabel(sec));
            cap.setGravity(Gravity.END);
            r.addView(right, weight());
        }
        LinearLayout.LayoutParams rlp = full();
        rlp.topMargin = ui.dp(10);
        card.addView(r, rlp);
    }

    private void secondCard(LinearLayout parent, DashConfig.Reading r) {
        Components ui = host.ui();
        LinearLayout card = ui.card(parent, false);
        ui.caption(card, r.label);
        LinearLayout v = ui.row();
        v.setGravity(Gravity.BOTTOM);
        TextView n = ui.number(null, "—", 36, Palette.TEXT);
        bindValue(n, r.key);
        v.addView(n, wrap());
        if (!r.unit.isEmpty()) {
            TextView u = ui.text(null, " " + r.unit, 15, Palette.MUTED);
            v.addView(u, wrap());
        }
        card.addView(v, full());
    }

    // ---- customize outlines ----

    private GradientDrawable dashed(int color) {
        Components ui = host.ui();
        GradientDrawable g = new GradientDrawable();
        g.setColor(0);
        g.setCornerRadius(ui.dp(Components.CARD_RADIUS_DP + 2));
        g.setStroke(ui.dp(1), color, ui.dp(6), ui.dp(4));
        return g;
    }

    private View outlined(LinearLayout content, DashConfig c, boolean second, DashConfig.Reading r) {
        Components ui = host.ui();
        String slot = RideModel.slot(c.style, second);
        LinearLayout box = ui.column();
        box.setBackground(dashed(Components.alpha(Palette.ACCENT, 0xBF)));
        box.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), 0);
        TextView tag = ui.text(null, slot + " · " + r.label + " ▾", 13, Palette.ACCENT);
        tag.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tag.setBackground(ui.shape(Palette.ACCENT_DIM, 999, Components.alpha(Palette.ACCENT, 0x66)));
        tag.setPadding(ui.dp(10), ui.dp(4), ui.dp(10), ui.dp(4));
        tag.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams tlp = wrap();
        tlp.bottomMargin = ui.dp(6);
        box.addView(tag, tlp);
        box.addView(content, full());
        ui.tap(box, RideModel.description(slot, r.label), () -> gaugePicker(slot, second));
        return box;
    }

    // ---- tiles ----

    private void tiles(LinearLayout page, DashConfig c) {
        Components ui = host.ui();
        if (c.tiles.isEmpty() && !editing) return;
        TextView head = ui.caption(page, "Readings");
        head.setPadding(0, ui.dp(4), 0, ui.dp(8));
        List<View> cells = new ArrayList<>();
        for (int i = 0; i < c.tiles.size(); i++) {
            DashConfig.Reading r = DashConfig.tile(c.tiles.get(i));
            if (r != null) cells.add(tile(r, i));
        }
        if (editing && !c.full()) cells.add(addTile());
        int gap = ui.dp(editing ? 14 : 10);
        for (int i = 0; i < cells.size(); i += 2) {
            LinearLayout r = ui.row();
            r.setGravity(Gravity.TOP);
            r.setBaselineAligned(false);
            LinearLayout.LayoutParams a = weight();
            a.rightMargin = gap / 2;
            r.addView(cells.get(i), a);
            LinearLayout.LayoutParams b = weight();
            b.leftMargin = gap / 2;
            r.addView(i + 1 < cells.size() ? cells.get(i + 1) : new View(ui.activity()), b);
            LinearLayout.LayoutParams lp = full();
            lp.bottomMargin = gap;
            page.addView(r, lp);
        }
    }

    private View tile(DashConfig.Reading r, int index) {
        Components ui = host.ui();
        LinearLayout card = ui.column();
        card.setBackground(ui.shape(Palette.SURFACE, Components.CARD_RADIUS_DP, Palette.LINE));
        card.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
        ui.caption(card, r.label);
        LinearLayout v = ui.row();
        v.setGravity(Gravity.BOTTOM);
        TextView n = ui.number(null, "—", 22, Palette.TEXT);
        bindValue(n, r.key);
        v.addView(n, wrap());
        if (!r.unit.isEmpty()) v.addView(ui.text(null, " " + r.unit, 13, Palette.MUTED), wrap());
        card.addView(v, full());
        if ("Throttle".equals(r.key)) {
            Gauge bar = new Gauge(ui, Gauge.LINE);
            LinearLayout.LayoutParams blp = full();
            blp.topMargin = ui.dp(4);
            card.addView(bar, blp);
            updaters.add(() -> bar.set(UiState.fraction(UiState.number(reading(r.key)), 0, 100),
                    UiState.value(r.key, reading(r.key)) + " " + r.unit, r.label));
        }
        if (!editing) return card;

        FrameLayout box = new FrameLayout(ui.activity());
        box.setBackground(dashed(Components.alpha(Palette.ACCENT, 0xBF)));
        int p = ui.dp(3);
        box.setPadding(p, p, p, p);
        box.addView(card, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ui.tap(card, RideModel.description("Tile", r.label), () -> tilePicker(index));
        TextView x = new TextView(ui.activity());
        x.setText("×");
        x.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18);
        x.setTextColor(Palette.CORAL);
        x.setGravity(Gravity.CENTER);
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(Palette.SURFACE_2);
        dot.setStroke(ui.dp(1), Components.alpha(Palette.CORAL, 0x80));
        x.setBackground(new InsetDrawable(dot, ui.dp(2))); // 44 dp visual in a 48 dp hit area
        ui.tap(x, "Remove " + r.label, () -> {
            host.dash(host.dash().remove(index));
            host.rerender();
        });
        FrameLayout.LayoutParams xlp = new FrameLayout.LayoutParams(ui.dp(Components.TOUCH_DP), ui.dp(Components.TOUCH_DP),
                Gravity.TOP | Gravity.END);
        box.addView(x, xlp);
        return box;
    }

    private View addTile() {
        Components ui = host.ui();
        TextView t = ui.text(null, "+ Add reading", 15, Palette.ACCENT);
        t.setGravity(Gravity.CENTER);
        t.setBackground(dashed(Palette.LINE));
        t.setMinHeight(ui.dp(76));
        ui.tap(t, "Add reading", () -> tilePicker(-1));
        return t;
    }

    // ---- pickers ----

    private interface Choice { DashConfig apply(DashConfig c, String key); }

    private void gaugePicker(String slot, boolean second) {
        DashConfig c = host.dash();
        String title = RideModel.pickerTitle(c.style, slot, 0);
        String cur = second ? c.second : c.main;
        picker(title, DashConfig.GAUGES, cur, null, -2,
                (d, key) -> second ? d.second(key) : d.main(key));
    }

    private void tilePicker(int index) {
        DashConfig c = host.dash();
        String title = RideModel.pickerTitle(c.style, null, index);
        String cur = index >= 0 && index < c.tiles.size() ? c.tiles.get(index) : null;
        picker(title, DashConfig.TILES, cur, c, index,
                (d, key) -> index < 0 ? d.add(key) : d.replace(index, key));
    }

    /** {@code tiles} is null for gauge pickers; {@code index} is -1 to add, -2 for a gauge slot. */
    private void picker(String title, List<DashConfig.Reading> options, String cur, DashConfig tiles, int index, Choice choice) {
        Components ui = host.ui();
        LinearLayout box = ui.column();
        ui.heading(box, title);
        TextView fine = ui.text(box, "Live values shown so you can see what each one looks like.", 13, Palette.MUTED);
        fine.setPadding(0, ui.dp(4), 0, ui.dp(8));
        Dialog[] ref = new Dialog[1];
        LinearLayout list = ui.column();
        list.setBackground(ui.shape(Palette.SURFACE, Components.CARD_RADIUS_DP, Palette.LINE));
        for (DashConfig.Reading r : options) {
            boolean ok = tiles == null || RideModel.selectable(tiles, index, r.key);
            boolean sel = Objects.equals(cur, r.key);
            String live = UiState.value(r.key, reading(r.key)) + (r.unit.isEmpty() ? "" : " " + r.unit);
            LinearLayout row = ui.row();
            row.setPadding(ui.dp(14), ui.dp(6), ui.dp(10), ui.dp(6));
            row.setMinimumHeight(ui.dp(56));
            TextView name = ui.text(null, ok ? r.label : r.label + " · already shown", 15, ok ? Palette.TEXT : Palette.MUTED);
            row.addView(name, weight());
            TextView val = ui.number(null, live, 14, Palette.MUTED);
            val.setTypeface(Typeface.DEFAULT);
            row.addView(val, wrap());
            TextView check = ui.text(null, sel ? "✓" : "", 16, Palette.ACCENT);
            check.setTypeface(Typeface.DEFAULT_BOLD);
            check.setGravity(Gravity.CENTER);
            row.addView(check, new LinearLayout.LayoutParams(ui.dp(28), ViewGroup.LayoutParams.WRAP_CONTENT));
            if (ok) {
                ui.tap(row, r.label + ", " + live + (sel ? ", selected" : ""), () -> {
                    ref[0].dismiss();
                    host.dash(choice.apply(host.dash(), r.key));
                    host.rerender();
                });
                row.setSelected(sel);
            } else {
                row.setAlpha(0.6f);
                row.setEnabled(false);
                row.setContentDescription(r.label + ", already shown, unavailable");
            }
            list.addView(row, full());
        }
        ScrollView scroll = new ScrollView(ui.activity());
        scroll.addView(list);
        int height = Math.min(ui.dp(56) * options.size() + ui.dp(4), ui.dp(400));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height);
        slp.bottomMargin = ui.dp(Components.GAP_DP);
        box.addView(scroll, slp);
        if (tiles != null && index >= 0) {
            LinearLayout moves = ui.row();
            Button earlier = ui.button(null, "Move earlier", Components.Kind.NEUTRAL, () -> {
                ref[0].dismiss();
                host.dash(host.dash().move(index, -1));
                host.rerender();
            });
            Button later = ui.button(null, "Move later", Components.Kind.NEUTRAL, () -> {
                ref[0].dismiss();
                host.dash(host.dash().move(index, 1));
                host.rerender();
            });
            if (index == 0) earlier.setEnabled(false);
            if (index >= tiles.tiles.size() - 1) later.setEnabled(false);
            LinearLayout.LayoutParams e = weight();
            e.rightMargin = ui.dp(Components.GAP_DP / 2);
            moves.addView(earlier, e);
            LinearLayout.LayoutParams l = weight();
            l.leftMargin = ui.dp(Components.GAP_DP / 2);
            moves.addView(later, l);
            box.addView(moves, full());
            ui.button(box, "Remove tile", Components.Kind.DESTRUCTIVE, () -> {
                ref[0].dismiss();
                host.dash(host.dash().remove(index));
                host.rerender();
            });
        }
        ui.button(box, "Cancel", Components.Kind.NEUTRAL, () -> ref[0].dismiss());
        ref[0] = picker = ui.sheet(box);
        ref[0].show();
    }

    void dismiss() { if (picker != null && picker.isShowing()) picker.dismiss(); picker = null; }

    // ---- bottom action ----

    /** Connect when offline; disconnecting lives in Bike → Manage connection. */
    private void action(LinearLayout page, Session s) {
        Components ui = host.ui();
        if (s.linked() || s.reconnecting()) {
            ui.button(page, "Manage connection", Components.Kind.NEUTRAL, () -> host.openBike(BikeTab.Screen.CONNECTION));
        } else {
            String name = bikeName();
            String label = !hasSaved() ? "Choose device" : name == null ? "Connect" : "Connect to " + name;
            ui.button(page, label, Components.Kind.PRIMARY, () -> host.connect(null));
        }
        String notice = host.notice();
        if (notice != null) ui.text(page, notice, 14, Palette.GOLD);
    }

    /** Main's bottom bar: Start trip or Stop recording, plus the phone GPS choice. */
    private void tripBar(LinearLayout bar, Session s) {
        if (bar == null) return;
        Components ui = host.ui();
        LinearLayout row = ui.buttonRow(null);
        Button main;
        if (s.busy()) {
            main = ui.button(row, s.arming() ? "Preparing…" : "Stop recording", Components.Kind.RECORD, host::startOrStop);
        } else {
            main = ui.button(row, "Start trip", Components.Kind.PRIMARY, host::startOrStop);
            main.setEnabled(host.canStart());
        }
        bar.addView(row, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        boolean gps = host.gpsChoice();
        View g = ui.iconButton(bar, Components.ICON_GPS, gps ? "Phone GPS, on" : "Phone GPS, off",
                gps ? Components.Kind.OUTLINE : Components.Kind.NEUTRAL, () -> {
                    host.gpsChoice(!host.gpsChoice());
                    host.rerender();
                });
        g.setEnabled(!s.busy());
        if (s.busy()) g.setContentDescription((gps ? "Phone GPS, on" : "Phone GPS, off") + ", fixed while recording");
    }

    // ---- style thumbnails ----

    /** Small Canvas icon for a dashboard style, drawn on a 40 × 28 grid. */
    private static final class Thumb extends View {
        private final DashConfig.Style style;
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Thumb(Components ui, DashConfig.Style style, int color) {
            super(ui.activity());
            this.style = style;
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setColor(color);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(color);
        }

        @Override protected void onDraw(Canvas c) {
            float s = Math.min(getWidth() / 40f, getHeight() / 28f);
            c.save();
            c.translate((getWidth() - 40 * s) / 2, (getHeight() - 28 * s) / 2);
            c.scale(s, s);
            stroke.setStrokeWidth(3);
            switch (style) {
                case HALO:
                    r.set(8, 12, 32, 36);
                    c.drawArc(r, 180, 180, false, stroke);
                    break;
                case HORIZON:
                    for (int i = 0; i < 8; i++) {
                        fill.setAlpha(i < 5 ? 255 : 77);
                        r.set(2 + i * 4.6f, 8, 5 + i * 4.6f, 18);
                        c.drawRoundRect(r, 1, 1, fill);
                    }
                    fill.setAlpha(255);
                    r.set(2, 21, 22, 25);
                    c.drawRoundRect(r, 1, 1, fill);
                    break;
                case FOCUS:
                    fill.setAlpha(230);
                    r.set(4, 6, 26, 15);
                    c.drawRoundRect(r, 1, 1, fill);
                    fill.setAlpha(90);
                    r.set(4, 20, 36, 22);
                    c.drawRoundRect(r, 1, 1, fill);
                    fill.setAlpha(255);
                    r.set(4, 20, 22, 22);
                    c.drawRoundRect(r, 1, 1, fill);
                    break;
                default:
                    r.set(4, 15, 18, 29);
                    c.drawArc(r, 180, 180, false, stroke);
                    r.set(22, 15, 36, 29);
                    c.drawArc(r, 180, 180, false, stroke);
                    break;
            }
            c.restore();
        }
    }
}
