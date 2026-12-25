package local.gearlink;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.*;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Review of one saved trip. Reads stream on the host's file executor into bounded time buckets. */
final class TripScreen {
    interface Host {
        Components ui();
        Executor files();
        void closeTrip();
        void confirmTripExport(File dir, boolean zip);
        void confirmDelete(File dir);
        boolean exporting();
        String notice();
        void rerender();
        boolean showing(TripScreen screen);
    }

    static final int BUCKETS = 240, PAGE = 20, RECENT = 12;
    private static final long FRESH_MS = 2000;

    final File dir;
    private final Host host;
    private final Components ui;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Data data;
    private String error;
    private long cursor = -1;
    private boolean calibrated, showStartup, showLatest;
    private int eventPage, cursorGen, eventGen;
    private List<String[]> events;
    private String[] exact;
    private final List<Chart> charts = new ArrayList<>();
    private TextView cursorView, cursorTime;
    private SeekBar seek;

    TripScreen(Host host, File dir) {
        this.host = host;
        this.ui = host.ui();
        this.dir = dir;
        host.files().execute(() -> {
            Data loaded = null;
            String failure = null;
            try { loaded = load(dir); } catch (IOException | RuntimeException e) { failure = "Could not read this trip."; }
            Data d = loaded;
            String f = failure;
            handler.post(() -> {
                data = d;
                error = f;
                if (d != null) {
                    cursor = d.duration / 2;
                    loadEvents(0);
                    scheduleCursor();
                }
                rerender();
            });
        });
    }

    private void rerender() { if (host.showing(this)) host.rerender(); }

    // ---- views ----

    void render(LinearLayout page) {
        charts.clear();
        cursorView = null;
        cursorTime = null;
        seek = null;
        TextView back = ui.text(null, "‹ Trips", 16, Palette.MINT);
        back.setGravity(Gravity.CENTER_VERTICAL);
        back.setPadding(0, 0, ui.dp(16), 0);
        ui.tap(back, "Back to trips", host::closeTrip);
        page.addView(back, new LinearLayout.LayoutParams(-2, -2));
        ui.heading(page, new SimpleDateFormat("d MMM yyyy HH:mm", Locale.getDefault()).format(new Date(startOf(dir))));
        String notice = host.notice();
        if (notice != null) ui.text(page, notice, 14, Palette.GOLD);
        if (data == null) {
            ui.text(page, error != null ? error : "Reading saved trip…", 15, Palette.MUTED);
            if (error != null) ui.button(page, "Delete trip", Components.Kind.DESTRUCTIVE, () -> host.confirmDelete(dir));
            return;
        }
        Data d = data;

        LinearLayout tiles = ui.row();
        tiles.setGravity(Gravity.TOP);
        page.addView(tiles, new LinearLayout.LayoutParams(-1, -2));
        tile(tiles, "Time", UiState.clock(d.duration), null, true);
        tile(tiles, "ECU dist.", TripText.distance(d.distance), null, true);
        tile(tiles, "Avg", TripText.average(d.average), "km/h incl. stops", false);
        if (Double.isNaN(d.distance)) {
            ui.text(page, "ECU distance unavailable: it needs two valid odometer readings that never decrease.", 13, Palette.MUTED);
        }
        if (d.dropout) ui.text(page, "The odometer reported zero at least once. Those readings were ignored.", 13, Palette.GOLD);
        ui.number(page, String.format(Locale.US, "%,d ECU rows · %,d phone fixes · %s", d.rows, d.fixes, d.gps ? "Phone GPS on" : "Bike only"),
                13, Palette.MUTED).setTypeface(android.graphics.Typeface.DEFAULT);
        String state = TripText.state(false, d.complete, d.reason);
        String stateLine = d.reason == null || d.reason.isEmpty() || d.reason.equalsIgnoreCase(state) ? state : state + " · " + d.reason;
        ui.text(page, stateLine, 13, d.complete && !"Interrupted".equals(state) ? Palette.MUTED : Palette.GOLD);

        LinearLayout graphs = ui.card(page, true);
        ui.caption(graphs, "Cursor");
        cursorTime = ui.number(graphs, UiState.clock(cursor), 28, Palette.TEXT);
        chart(graphs, "RPM", "rpm", d.rpm, null, 0, Math.max(1000, max(d.rpm, null)));
        chart(graphs, "Speed", "km/h", d.speed, d.gps ? d.gpsSpeed : null, 0, Math.max(10, max(d.speed, d.gps ? d.gpsSpeed : null)));
        chart(graphs, calibrated ? "Throttle · Ultima estimate (experimental)" : "Throttle · original scale", "%",
                calibrated ? d.calibrated : d.throttle, null, 0, 100);
        double lo = min(d.battery), hi = max(d.battery, null);
        if (Double.isNaN(lo)) { lo = 10; hi = 15; }
        chart(graphs, "Battery", "V", d.battery, null, Math.floor(lo) - .5, Math.ceil(hi) + .5);
        seek = new SeekBar(ui.activity());
        seek.setMax(1000);
        seek.setContentDescription("Time cursor");
        seek.setProgressTintList(ColorStateList.valueOf(Palette.MINT));
        seek.setThumbTintList(ColorStateList.valueOf(Palette.MINT));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(Palette.LINE));
        seek.setProgress((int) (1000 * cursor / Math.max(1, d.duration)));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) { if (user) moveCursor(p * d.duration / 1000); }
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { }
        });
        graphs.addView(seek, new LinearLayout.LayoutParams(-1, ui.dp(48)));
        cursorView = ui.text(graphs, "", 14, Palette.TEXT);
        cursorView.setFontFeatureSettings("tnum");
        cursorView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        showCursor();
        if (d.gps) ui.text(graphs, "ECU speed is the solid mint line and phone GPS speed the dashed gold line.", 13, Palette.MUTED);
        ui.text(graphs, "Breaks in a line mark gaps of 2 s or more.", 13, Palette.MUTED);
        LinearLayout segments = ui.row();
        segments.setPadding(0, ui.dp(8), 0, 0);
        graphs.addView(segments, new LinearLayout.LayoutParams(-1, -2));
        segment(segments, "Original scale", !calibrated, false);
        segment(segments, "Ultima estimate (experimental)", calibrated, true);
        ui.text(graphs, "Estimate = 100 × raw byte ÷ 177, limited to 0–100 %. Raw 177 was seen at full grip; values in between are unverified. "
                + "Exports keep the raw bytes and the original 125 × byte ÷ 256 scale.", 12, Palette.MUTED);

        section(page, "Events");
        ui.text(page, "Observed readings only. GearLink doesn’t diagnose stalls, stop/start or faults.", 13, Palette.MUTED);
        if (events == null) ui.text(page, "Loading…", 14, Palette.MUTED);
        else if (events.isEmpty()) ui.text(page, "No events.", 14, Palette.MUTED);
        else {
            LinearLayout list = ui.list(page);
            long lost = -1;
            for (String[] e : events) {
                if ("bt_lost".equals(e[1])) lost = parse(e[0]);
                eventRow(list, e, lost);
            }
        }
        int pages = (int) ((d.events + PAGE - 1) / PAGE);
        if (pages > 1) {
            LinearLayout pager = ui.row();
            page.addView(pager, new LinearLayout.LayoutParams(-1, -2));
            Button earlier = ui.button(null, "‹ Earlier", Components.Kind.NEUTRAL, () -> loadEvents(eventPage - 1));
            Button later = ui.button(null, "Later ›", Components.Kind.NEUTRAL, () -> loadEvents(eventPage + 1));
            enable(earlier, eventPage > 0);
            enable(later, eventPage < pages - 1);
            pager.addView(earlier, new LinearLayout.LayoutParams(0, -2, 1));
            TextView where = ui.number(null, String.format(Locale.US, "%d / %d", eventPage + 1, pages), 14, Palette.MUTED);
            where.setGravity(Gravity.CENTER);
            where.setPadding(ui.dp(12), 0, ui.dp(12), 0);
            pager.addView(where, new LinearLayout.LayoutParams(-2, -2));
            pager.addView(later, new LinearLayout.LayoutParams(0, -2, 1));
        }

        section(page, "Bike Info");
        ui.text(page, "May show the VIN and other identifiers.", 13, Palette.MUTED);
        LinearLayout startup = ui.collapsible(page, "Bike Info at start", showStartup, () -> { showStartup = !showStartup; host.rerender(); });
        if (startup != null) selectable(ui.card(startup, false), d.startup == null ? "No startup records were saved." : d.startup);
        LinearLayout latest = ui.collapsible(page, "Latest Bike Info and raw records", showLatest, () -> { showLatest = !showLatest; host.rerender(); });
        if (latest != null) {
            selectable(ui.card(latest, false), d.latest == null ? "No latest snapshot (the trip was interrupted)." : d.latest);
            StringBuilder raw = new StringBuilder("Latest raw records\n");
            for (String line : d.recent) raw.append(line);
            selectable(ui.card(latest, false), raw.toString().trim());
        }

        section(page, "Export");
        ui.text(page, "CSV can contain the VIN. The ZIP is not encrypted and can also reveal your route.", 13, Palette.MUTED);
        LinearLayout actions = ui.row();
        page.addView(actions, new LinearLayout.LayoutParams(-1, -2));
        Button csv = ui.button(null, "ECU CSV", Components.Kind.NEUTRAL, () -> host.confirmTripExport(dir, false));
        Button zip = ui.button(null, "Trip ZIP", Components.Kind.NEUTRAL, () -> host.confirmTripExport(dir, true));
        boolean exporting = host.exporting();
        enable(csv, !exporting);
        enable(zip, !exporting);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, -2, 1);
        half.setMargins(0, 0, ui.dp(Components.GAP_DP), 0);
        actions.addView(csv, half);
        actions.addView(zip, new LinearLayout.LayoutParams(0, -2, 1));
        Button delete = ui.button(page, "Delete trip", Components.Kind.DESTRUCTIVE, () -> host.confirmDelete(dir));
        enable(delete, !exporting);
    }

    private void tile(LinearLayout tiles, String label, String value, String unit, boolean gap) {
        LinearLayout t = ui.card(null, false);
        ui.caption(t, label);
        TextView v = ui.number(t, value, 22, Palette.TEXT);
        v.setMaxLines(1);
        if (unit != null) ui.text(t, unit, 12, Palette.MUTED);
        t.setContentDescription(label + " " + value + (unit == null ? "" : " " + unit));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        if (gap) lp.rightMargin = ui.dp(Components.GAP_DP);
        lp.bottomMargin = ui.dp(Components.GAP_DP + 4);
        tiles.addView(t, lp);
    }

    private void segment(LinearLayout row, String label, boolean selected, boolean estimate) {
        Button b = ui.button(null, label, selected ? Components.Kind.OUTLINE : Components.Kind.NEUTRAL, () -> {
            if (calibrated == estimate) return;
            calibrated = estimate;
            host.rerender();
        });
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
        b.setSelected(selected);
        b.setContentDescription("Throttle: " + label + (selected ? ", selected" : ""));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        if (!estimate) lp.rightMargin = ui.dp(Components.GAP_DP);
        row.addView(b, lp);
    }

    private void section(LinearLayout page, String title) {
        TextView t = ui.text(page, title, 18, Palette.TEXT);
        t.setAccessibilityHeading(true);
        t.setPadding(0, ui.dp(12), 0, ui.dp(4));
    }

    private void eventRow(LinearLayout list, String[] e, long lostMs) {
        long ms = parse(e[0]);
        String full = TripText.event(e, lostMs);
        String time = UiState.clock(ms);
        String rest = full.startsWith(time + " · ") ? full.substring(time.length() + 3) : full;
        LinearLayout r = ui.row();
        r.setMinimumHeight(ui.dp(Components.ROW_DP));
        r.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10));
        TextView t = ui.number(null, time, 15, Palette.MINT);
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.rightMargin = ui.dp(14);
        r.addView(t, tlp);
        TextView name = ui.text(null, rest, 15, Palette.TEXT);
        name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        r.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        ui.tap(r, full + ". Moves the time cursor.", () -> moveCursor(ms));
        list.addView(r, new LinearLayout.LayoutParams(-1, -2));
    }

    private static void enable(Button b, boolean on) {
        b.setEnabled(on);
        b.setAlpha(on ? 1f : .5f);
    }

    private static void set(TextView view, String text) {
        if (view != null && !text.contentEquals(view.getText())) view.setText(text);
    }

    private void selectable(LinearLayout box, String text) {
        TextView view = ui.text(box, text, 13, Palette.TEXT);
        view.setTextIsSelectable(true);
    }

    private void chart(LinearLayout box, String title, String unit, Series main, Series extra, double lo, double hi) {
        TextView label = ui.text(box, title + " · " + unit, 13, Palette.MUTED);
        label.setPadding(0, ui.dp(8), 0, ui.dp(2));
        Chart chart = new Chart(main, extra, lo, hi);
        chart.setContentDescription(String.format(Locale.US, "%s chart in %s. Lowest %s, highest %s. Use the time cursor for exact values.",
                title, unit, value(min(main), 1), value(max(main, null), 1)));
        box.addView(chart, new LinearLayout.LayoutParams(-1, ui.dp(64)));
        charts.add(chart);
    }

    private void moveCursor(long ms) {
        if (data == null) return;
        cursor = Math.max(0, Math.min(data.duration, ms));
        if (seek != null) seek.setProgress((int) (1000 * cursor / Math.max(1, data.duration)));
        for (Chart c : charts) c.invalidate();
        exact = null;
        showCursor();
        scheduleCursor();
    }

    private final Runnable rescan = this::rescan;

    private void scheduleCursor() {
        handler.removeCallbacks(rescan);
        handler.postDelayed(rescan, 150);
    }

    /** Exact values at the cursor by a bounded rescan that stops at the cursor time. */
    private void rescan() {
        final int gen = ++cursorGen;
        final long t = cursor;
        final boolean gps = data != null && data.gps;
        host.files().execute(() -> {
            String[] values;
            try { values = at(dir, t, gps); } catch (IOException | RuntimeException e) { values = new String[]{"Could not read values at the cursor."}; }
            String[] v = values;
            handler.post(() -> {
                if (gen != cursorGen) return;
                exact = v;
                showCursor();
            });
        });
    }

    private void showCursor() {
        if (cursorView == null || data == null) return;
        set(cursorTime, UiState.clock(cursor));
        StringBuilder text = new StringBuilder("Cursor ").append(UiState.clock(cursor));
        if (exact == null) text.append("\nReading values…");
        else {
            for (int i = 0; i < exact.length; i++) {
                if (i == 3 && !calibrated) continue;
                text.append('\n').append(exact[i]);
            }
        }
        set(cursorView, text.toString());
    }

    private void loadEvents(int page) {
        if (page < 0) return;
        final int gen = ++eventGen;
        host.files().execute(() -> {
            List<String[]> found = new ArrayList<>();
            try { found = events(dir, page * (long) PAGE, PAGE); } catch (IOException | RuntimeException ignored) { }
            List<String[]> f = found;
            handler.post(() -> {
                if (gen != eventGen) return;
                eventPage = page;
                events = f;
                rerender();
            });
        });
    }

    // ---- reading (FILES thread, bounded memory) ----

    static final class Series {
        final double[] min = new double[BUCKETS], max = new double[BUCKETS], last = new double[BUCKETS];
        final boolean[] broken = new boolean[BUCKETS];
        private long prev = -1;
        private boolean missing;

        Series() {
            Arrays.fill(min, Double.NaN);
            Arrays.fill(max, Double.NaN);
            Arrays.fill(last, Double.NaN);
        }

        void add(int b, long ms, double v) {
            if (Double.isNaN(v)) { missing = true; return; }
            if (missing || TripAnalysis.gap(prev, ms)) broken[b] = true;
            missing = false;
            prev = ms;
            if (Double.isNaN(min[b]) || v < min[b]) min[b] = v;
            if (Double.isNaN(max[b]) || v > max[b]) max[b] = v;
            last[b] = v;
        }
    }

    static final class Data {
        long duration, rows, fixes, events;
        boolean gps, complete, dropout;
        String reason, startup, latest;
        double distance, average;
        final Series rpm = new Series(), speed = new Series(), throttle = new Series(), calibrated = new Series(),
                battery = new Series(), gpsSpeed = new Series();
        final ArrayDeque<String> recent = new ArrayDeque<>();
    }

    private static final class Stop extends RuntimeException {
        Stop() { super(null, null, false, false); }
    }

    static Data load(File dir) throws IOException {
        Data d = new Data();
        String meta = TripStore.metadata(dir);
        d.duration = Math.max(0, num(meta, "duration_ms"));
        d.rows = num(meta, "rows");
        d.gps = "true".equals(token(meta, "gps"));
        d.complete = "true".equals(token(meta, "complete"));
        d.reason = string(meta, "reason");
        if (d.reason == null) d.reason = "No stop reason";
        d.fixes = num(meta, "\"gps\"\\s*:\\s*(\\d+)\\s*,\\s*\"events\"", 1);
        d.events = num(meta, "\"events\"\\s*:\\s*(\\d+)", 1);
        TripAnalysis analysis = new TripAnalysis();
        long span = Math.max(1, d.duration + 1);
        TripStore.read(dir, "ecu", (ms, line) -> {
            int c1 = line.indexOf(','), c2 = line.indexOf(',', c1 + 1), c3 = line.indexOf(',', c2 + 1);
            if (c1 < 0 || c2 < 0 || c3 < 0) return;
            int id;
            byte[] bytes;
            try {
                id = Integer.parseInt(line.substring(c1 + 3, c2), 16);
                bytes = hex(line, c2 + 3, c3);
            } catch (RuntimeException e) {
                return;
            }
            analysis.ecu(ms, id, bytes);
            if (id == 1) {
                double[] s = TripAnalysis.sample(bytes);
                int b = bucket(ms, span);
                d.rpm.add(b, ms, s[0]);
                d.speed.add(b, ms, s[1]);
                d.throttle.add(b, ms, s[2]);
                d.battery.add(b, ms, s[3]);
                d.calibrated.add(b, ms, s[4]);
            }
            if (d.recent.size() == RECENT) d.recent.removeFirst();
            d.recent.addLast(line);
        });
        TripStore.read(dir, "gps", (ms, line) -> {
            String[] p = line.trim().split(",", -1);
            double v = p.length > 5 && !p[5].isEmpty() ? Double.parseDouble(p[5]) : Double.NaN;
            d.gpsSpeed.add(bucket(ms, span), ms, v);
        });
        d.distance = analysis.distanceKm();
        d.average = analysis.averageKmh(d.duration);
        d.dropout = analysis.dropout();
        String bike = TripStore.bike(dir);
        d.startup = string(bike, "startup");
        d.latest = string(bike, "latest");
        return d;
    }

    static int bucket(long ms, long span) { return (int) Math.max(0, Math.min(BUCKETS - 1, ms * BUCKETS / span)); }

    static String[] at(File dir, long t, boolean gps) throws IOException {
        final long[] ecuMs = {-1}, fixMs = {-1}, wall = {0};
        final byte[][] last = {null};
        final String[] fixSpeed = {null};
        try {
            TripStore.read(dir, "ecu", (ms, line) -> {
                if (ms > t) throw new Stop();
                if (!line.contains(",0x1,")) return;
                int c1 = line.indexOf(','), c2 = line.indexOf(',', c1 + 1), c3 = line.indexOf(',', c2 + 1);
                try {
                    last[0] = hex(line, c2 + 3, c3);
                    wall[0] = Long.parseLong(line.substring(0, c1));
                    ecuMs[0] = ms;
                } catch (RuntimeException ignored) { }
            });
        } catch (Stop ignored) { }
        if (gps) try {
            TripStore.read(dir, "gps", (ms, line) -> {
                if (ms > t) throw new Stop();
                String[] p = line.trim().split(",", -1);
                fixMs[0] = ms;
                fixSpeed[0] = p.length > 5 ? p[5] : "";
            });
        } catch (Stop ignored) { }
        boolean fresh = ecuMs[0] >= 0 && t - ecuMs[0] < FRESH_MS;
        double[] s = fresh ? TripAnalysis.sample(last[0]) : new double[]{Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN};
        boolean fixFresh = fixMs[0] >= 0 && t - fixMs[0] < FRESH_MS;
        String phone = !gps ? "Phone GPS speed: — (GPS off)"
                : fixFresh && fixSpeed[0] != null && !fixSpeed[0].isEmpty() ? "Phone GPS speed: " + fixSpeed[0] + " km/h" : "Phone GPS speed: —";
        String when = fresh ? new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(wall[0])) + " phone time" : "no fresh ECU record";
        return new String[]{
                "RPM: " + value(s[0], 0) + " rpm · " + when,
                "ECU speed: " + value(s[1], 0) + " km/h · " + phone,
                "Throttle (original): " + value(s[2], 1) + " %",
                "Throttle (Ultima estimate, experimental): " + value(s[4], 1) + " %",
                "Battery: " + value(s[3], 2) + " V"};
    }

    static List<String[]> events(File dir, long skip, int limit) throws IOException {
        List<String[]> out = new ArrayList<>();
        final long[] seen = {0};
        try {
            TripStore.read(dir, "events", (ms, line) -> {
                if (seen[0]++ < skip) return;
                if (out.size() >= limit) throw new Stop();
                out.add(line.trim().split(",", -1));
            });
        } catch (Stop ignored) { }
        return out;
    }

    private static byte[] hex(String line, int from, int to) {
        byte[] b = new byte[(to - from) / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(line.substring(from + 2 * i, from + 2 * i + 2), 16);
        return b;
    }

    static String value(double v, int decimals) {
        return Double.isNaN(v) ? "—" : String.format(Locale.US, "%." + decimals + "f", v);
    }

    private static double max(Series a, Series b) {
        double m = Double.NaN;
        for (Series s : new Series[]{a, b}) if (s != null) for (double v : s.max) if (!Double.isNaN(v) && (Double.isNaN(m) || v > m)) m = v;
        return m;
    }

    private static double min(Series s) {
        double m = Double.NaN;
        for (double v : s.min) if (!Double.isNaN(v) && (Double.isNaN(m) || v < m)) m = v;
        return m;
    }

    // ---- small JSON readers for our own metadata ----

    static long parse(String s) {
        try { return Long.parseLong(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    static String token(String json, String key) {
        Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*([^,}\"]+|\"(?:[^\"\\\\]|\\\\.)*\")").matcher(json);
        return m.find() ? m.group(1).trim() : null;
    }

    static long num(String json, String key) {
        String t = token(json, key);
        return t == null ? 0 : parse(t);
    }

    static long num(String json, String regex, int group) {
        Matcher m = Pattern.compile(regex).matcher(json);
        return m.find() ? parse(m.group(group)) : 0;
    }

    static String string(String json, String key) {
        String t = token(json, key);
        if (t == null || !t.startsWith("\"")) return null;
        StringBuilder out = new StringBuilder();
        for (int i = 1; i < t.length() - 1; i++) {
            char c = t.charAt(i);
            if (c != '\\') { out.append(c); continue; }
            char n = t.charAt(++i);
            switch (n) {
                case 'n': out.append('\n'); break;
                case 'r': out.append('\r'); break;
                case 't': out.append('\t'); break;
                case 'u': out.append((char) Integer.parseInt(t.substring(i + 1, i + 5), 16)); i += 4; break;
                default: out.append(n);
            }
        }
        return out.toString();
    }

    static long startOf(File dir) {
        String name = dir.getName();
        int dash = name.indexOf('-', 5);
        return parse(dash < 0 ? name.substring(5) : name.substring(5, dash));
    }

    /** One row in the saved-trips list. */
    static final class Saved {
        final File dir;
        final boolean active;
        long duration, rows;
        boolean gps, complete;
        String reason;

        Saved(File dir, boolean active) {
            this.dir = dir;
            this.active = active;
        }

        static List<Saved> list(File root) {
            List<Saved> out = new ArrayList<>();
            for (File dir : TripStore.list(root)) {
                boolean active = new File(dir, "active").exists();
                Saved s = new Saved(dir, active);
                if (!active) try {
                    String meta = TripStore.metadata(dir);
                    s.duration = num(meta, "duration_ms");
                    s.rows = num(meta, "rows");
                    s.gps = "true".equals(token(meta, "gps"));
                    s.complete = "true".equals(token(meta, "complete"));
                    s.reason = string(meta, "reason");
                } catch (IOException e) {
                    s.reason = "Unreadable";
                }
                out.add(s);
            }
            return out;
        }

        String title() {
            return new SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(new Date(startOf(dir)));
        }

        String detail() {
            return TripText.detail(duration, rows, gps, active, complete, reason);
        }
    }

    // ---- chart ----

    private final class Chart extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final DashPathEffect dash;
        private final Series main, extra;
        private final double lo, hi;

        Chart(Series main, Series extra, double lo, double hi) {
            super(ui.activity());
            dash = new DashPathEffect(new float[] { ui.dp(6), ui.dp(4) }, 0);
            paint.setStrokeCap(Paint.Cap.ROUND);
            this.main = main;
            this.extra = extra;
            this.lo = lo;
            this.hi = hi <= lo ? lo + 1 : hi;
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            paint.setStrokeWidth(ui.dp(2));
            draw(canvas, main, Palette.MINT);
            if (extra != null) dashed(canvas, extra, Palette.GOLD);
            if (data != null) {
                float x = getWidth() * (float) cursor / Math.max(1, data.duration);
                paint.setColor(Palette.TEXT);
                paint.setStrokeWidth(ui.dp(1));
                canvas.drawLine(x, 0, x, getHeight(), paint);
            }
        }

        private void draw(Canvas canvas, Series s, int color) {
            paint.setColor(color);
            float w = getWidth(), h = getHeight();
            for (int b = 0; b < BUCKETS; b++) {
                if (Double.isNaN(s.last[b])) continue;
                float x = (b + .5f) * w / BUCKETS;
                canvas.drawLine(x, y(s.min[b], h), x, y(s.max[b], h), paint);
                // Only adjacent buckets connect, so empty buckets and gaps stay visible as breaks.
                if (b > 0 && !s.broken[b] && !Double.isNaN(s.last[b - 1])) {
                    float px = (b - .5f) * w / BUCKETS;
                    canvas.drawLine(px, y(s.last[b - 1], h), x, y(s.last[b], h), paint);
                }
            }
        }

        /** Overlay series as a dashed line through bucket values; gaps and empty buckets stay unbridged. */
        private void dashed(Canvas canvas, Series s, int color) {
            paint.setColor(color);
            float w = getWidth(), h = getHeight();
            path.reset();
            boolean open = false;
            for (int b = 0; b < BUCKETS; b++) {
                if (Double.isNaN(s.last[b])) { open = false; continue; }
                float x = (b + .5f) * w / BUCKETS, y = y(s.last[b], h);
                if (!open || s.broken[b]) {
                    path.moveTo(x, y);
                    path.lineTo(x + .01f, y);
                } else path.lineTo(x, y);
                open = true;
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setPathEffect(dash);
            canvas.drawPath(path, paint);
            paint.setPathEffect(null);
            paint.setStyle(Paint.Style.FILL);
        }

        private float y(double v, float h) {
            double f = (Math.max(lo, Math.min(hi, v)) - lo) / (hi - lo);
            return (float) (h - ui.dp(3) - f * (h - ui.dp(6)));
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (data == null) return false;
            getParent().requestDisallowInterceptTouchEvent(true);
            moveCursor((long) (data.duration * Math.max(0, Math.min(1, e.getX() / Math.max(1, getWidth())))));
            if (e.getAction() == MotionEvent.ACTION_UP) performClick();
            return true;
        }

        @Override public boolean performClick() { return super.performClick(); }
    }
}
