package local.gearlink;

import android.view.Gravity;
import android.view.View;
import android.view.ViewParent;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** Recording controls, recent trips and per-bike records. */
final class TripsTab {
    interface Host {
        Components ui();
        Session session();
        boolean gpsChoice();
        void gpsChoice(boolean on);
        boolean notificationsAllowed();
        boolean canStart();
        void startOrStop();
        List<TripScreen.Saved> trips();
        void openTrip(TripScreen.Saved trip);
        String notice();
        void rerender();
        boolean autoTrips();
        void autoTrips(boolean on);
        /** Null while loading; same order as trips(), with null entries for old trips. */
        List<TripStats.Summary> summaries();
    }

    private enum Screen { TRIPS, RECORDS, SETTINGS }
    private final Host host;
    private Screen screen = Screen.TRIPS;
    private ScrollView scroll;
    private TextView timer, rows, gpsState;
    private boolean renderedBusy, renderedArming, renderedReconnecting;

    TripsTab(Host host) { this.host = host; }

    void render(LinearLayout page) {
        Components ui = host.ui();
        Session session = host.session();
        timer = rows = gpsState = null;
        ViewParent parent = page.getParent();
        scroll = parent instanceof ScrollView ? (ScrollView) parent : null;
        if (session == null) {
            ui.header(page, "Trips", null);
            return;
        }
        boolean busy = renderedBusy = session.busy();
        renderedArming = session.arming();
        renderedReconnecting = session.reconnecting();
        boolean auto = host.autoTrips();
        List<TripScreen.Saved> trips = host.trips();
        List<TripStats.Summary> summaries = host.summaries();
        switch (screen) {
            case RECORDS:
                subhead(ui, page, "Ride records", this::back);
                renderRecords(page, trips, summaries, session.preferred());
                break;
            case SETTINGS:
                subhead(ui, page, "Trip settings", this::back);
                break;
            default:
                ui.header(page, "Trips", ui.iconButton(null, Components.ICON_TUNE, "Trip settings", Components.Kind.NEUTRAL,
                        () -> navigate(Screen.SETTINGS)));
        }
        if ((busy || auto) && !host.notificationsAllowed()) {
            ui.banner(page, "Notifications are off, so Android shows no Stop button. Open GearLink and tap Stop recording here to end the trip.", null, null);
        }
        if (screen == Screen.RECORDS) return;
        if (screen == Screen.SETTINGS) {
            LinearLayout settings = ui.card(page, false);
            ui.toggle(settings, "Auto trips", "Starts a trip when the bike connects and sends readings.", auto, true, host::autoTrips);
            String gpsNote = busy ? "Fixed while recording. Applies to your next trip."
                    : host.gpsChoice() ? "Records your route. Android may ask for location access."
                    : "Bike only. Your choice is remembered.";
            ui.toggle(settings, "Phone GPS", gpsNote, host.gpsChoice(), !busy, on -> {
                        host.gpsChoice(on);
                        host.rerender();
                    });
            return;
        }
        if (busy) {
            LinearLayout card = ui.card(page, true);
            LinearLayout head = ui.row();
            card.addView(head, new LinearLayout.LayoutParams(-1, -2));
            ui.chip(head, session.arming() ? "Preparing…" : "Recording", Palette.CORAL, !session.arming());
            View space = new View(ui.activity());
            head.addView(space, new LinearLayout.LayoutParams(0, 1, 1));
            gpsState = ui.text(null, session.gpsLabel(), 14, Palette.MUTED);
            head.addView(gpsState, new LinearLayout.LayoutParams(-2, -2));
            timer = ui.number(card, UiState.clock(session.duration()), 38, Palette.TEXT);
            if (session.reconnecting()) ui.text(card, "Reconnecting…", 14, Palette.GOLD);
            rows = ui.number(card, rowsText(session.saved()), 15, Palette.MUTED);
            ui.text(card, "Keeps recording with the screen locked or in other apps.", 13, Palette.MUTED);
            ui.button(card, "Stop recording", Components.Kind.RECORD, host::startOrStop);
        }
        String message = session.message();
        if (message != null && !message.isEmpty()) ui.text(page, message, 14, session.recording() ? Palette.ACCENT : Palette.MUTED);
        String notice = host.notice();
        if (notice != null) ui.text(page, notice, 14, Palette.GOLD);

        long now = System.currentTimeMillis();
        TimeZone zone = TimeZone.getDefault();
        weekCard(page, summaries, now, zone);
        ui.listRow(ui.group(page, null), Components.ICON_TRIPS, "Ride records", "Personal bests", true,
                () -> navigate(Screen.RECORDS));
        LinearLayout list = ui.group(page, "Recent trips");
        if (trips == null) ui.groupRow(list, -1, "Loading…", null, null);
        else if (trips.isEmpty()) ui.groupRow(list, -1, "No saved trips yet.", null, null);
        else {
            TripStore current = session.trip();
            for (int i = 0; i < trips.size(); i++) {
                TripScreen.Saved trip = trips.get(i);
                TripStats.Summary s = summaries != null && i < summaries.size() ? summaries.get(i) : null;
                boolean active = trip.active || current != null && current.dir().equals(trip.dir);
                tripRow(list, trip, s, active, now, zone);
            }
        }
    }

    private void weekCard(LinearLayout page, List<TripStats.Summary> summaries, long now, TimeZone zone) {
        Components ui = host.ui();
        LinearLayout card = ui.card(page, true);
        ui.caption(card, "Past 7 days").setTextColor(Palette.ACCENT);
        if (summaries == null) {
            ui.text(card, "Loading…", 14, Palette.MUTED);
            return;
        }
        double[] totals = TripText.week(summaries, now, zone);
        double sum = 0, max = 0;
        for (double km : totals) { sum += km; max = Math.max(max, km); }
        ui.number(card, TripText.weekDistance(sum), 32, Palette.TEXT);
        LinearLayout bars = ui.row();
        bars.setGravity(Gravity.BOTTOM);
        bars.setPadding(0, ui.dp(12), 0, 0);
        card.addView(bars, new LinearLayout.LayoutParams(-1, -2));
        Calendar day = Calendar.getInstance(zone);
        day.setTimeInMillis(now);
        day.add(Calendar.DATE, -6);
        SimpleDateFormat shortDay = new SimpleDateFormat("EEE", Locale.getDefault());
        SimpleDateFormat longDay = new SimpleDateFormat("EEEE d MMMM", Locale.getDefault());
        shortDay.setTimeZone(zone);
        longDay.setTimeZone(zone);
        for (int i = 0; i < totals.length; i++, day.add(Calendar.DATE, 1)) {
            LinearLayout col = ui.column();
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i < totals.length - 1) lp.rightMargin = ui.dp(8);
            bars.addView(col, lp);
            View bar = new View(ui.activity());
            int height = max > 0 ? Math.max(4, (int) Math.round(72 * totals[i] / max)) : 4;
            bar.setBackground(ui.shape(i == 6 ? Palette.ACCENT : Palette.MUTED, 6, 0));
            if (i != 6) bar.setAlpha(.48f);
            col.addView(bar, new LinearLayout.LayoutParams(-1, ui.dp(height)));
            TextView label = ui.text(col, shortDay.format(day.getTime()).substring(0, 1), 12, Palette.MUTED);
            label.setGravity(Gravity.CENTER);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            col.setContentDescription(longDay.format(day.getTime()) + ", " + TripText.weekDistance(totals[i]));
            col.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        }
    }

    private void tripRow(LinearLayout list, TripScreen.Saved trip, TripStats.Summary s, boolean active, long now, TimeZone zone) {
        Components ui = host.ui();
        String title = TripText.title(TripScreen.startOf(trip.dir), now, zone);
        String detail = active ? "Recording now" : TripText.duration(trip.duration) + " · "
                + TripText.units(s == null ? Double.NaN : s.kmL, 1, " km/L");
        if (!active && !trip.complete) detail += " · " + TripText.state(false, false, trip.reason);
        String distance = TripText.distance(s == null ? Double.NaN : s.km);
        boolean auto = s != null && s.auto;
        LinearLayout row = ui.row();
        row.setPadding(ui.dp(14), ui.dp(10), ui.dp(10), ui.dp(10));
        row.setMinimumHeight(ui.dp(Components.ROW_DP));
        LinearLayout labels = ui.column();
        ui.text(labels, title, 16, Palette.TEXT);
        ui.text(labels, detail, 13, active ? Palette.CORAL : Palette.MUTED);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        if (!active) {
            LinearLayout stats = ui.column();
            stats.setGravity(Gravity.END);
            ui.number(stats, distance, 16, Palette.TEXT);
            if (auto) ui.chip(stats, "Auto", Palette.ACCENT, false);
            row.addView(stats, new LinearLayout.LayoutParams(-2, -2));
            View chevron = new View(ui.activity());
            chevron.setBackground(ui.icon(Components.ICON_CHEVRON, Palette.MUTED));
            chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams arrow = new LinearLayout.LayoutParams(ui.dp(18), ui.dp(18));
            arrow.leftMargin = ui.dp(6);
            row.addView(chevron, arrow);
            ui.tap(row, title + ", " + detail + ", Distance " + distance + (auto ? ", Auto" : ""), () -> host.openTrip(trip));
            labels.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            stats.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        }
        list.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void renderRecords(LinearLayout page, List<TripScreen.Saved> trips, List<TripStats.Summary> summaries, String bike) {
        Components ui = host.ui();
        LinearLayout list = ui.group(page, null);
        if (trips == null || summaries == null) {
            ui.groupRow(list, -1, "Loading…", null, null);
            return;
        }
        List<Records.Best> best = TripText.records(summaries, bike);
        if (best.isEmpty()) ui.groupRow(list, -1, bike == null ? "Choose a paired bike to see its records." : "No records for this bike yet.", null, null);
        for (Records.Best b : best) {
            for (int i = 0; i < trips.size() && i < summaries.size(); i++) {
                TripStats.Summary s = summaries.get(i);
                TripScreen.Saved trip = trips.get(i);
                if (s == null || s.startUtc != b.tripUtc || !bike.equals(s.bike) || trip.active) continue;
                String label = "Best km/L".equals(b.label) ? "Best economy"
                        : "Best 0–60".equals(b.label) ? "Best 0–60 km/h" : b.label;
                ui.groupRow(list, -1, label, TripText.recordValue(b), () -> host.openTrip(trip));
                break;
            }
        }
    }

    static void subhead(Components ui, LinearLayout page, String title, Runnable back) {
        LinearLayout row = ui.row();
        ui.iconButton(row, Components.ICON_BACK, "Back to Trips", Components.Kind.NEUTRAL, back);
        TextView heading = ui.text(null, title, 28, Palette.TEXT);
        heading.setAccessibilityHeading(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.leftMargin = ui.dp(12);
        row.addView(heading, lp);
        LinearLayout.LayoutParams header = new LinearLayout.LayoutParams(-1, -2);
        header.bottomMargin = ui.dp(Components.GAP_DP);
        page.addView(row, header);
    }

    private void navigate(Screen next) {
        screen = next;
        if (scroll != null) scroll.scrollTo(0, 0);
        host.rerender();
    }

    /** Sub-screen name for instance state; restore(name) ignores unknown names. */
    String screenName() { return screen.name(); }

    void restore(String name) {
        if (name == null) return;
        try { screen = Screen.valueOf(name); } catch (IllegalArgumentException ignored) { }
    }

    boolean back() {
        if (screen == Screen.TRIPS) return false;
        navigate(Screen.TRIPS);
        return true;
    }

    void refresh() {
        Session session = host.session();
        if (session == null) return;
        if (session.busy() != renderedBusy || session.arming() != renderedArming || session.reconnecting() != renderedReconnecting) {
            host.rerender();
            return;
        }
        if (session.busy()) {
            set(timer, UiState.clock(session.duration()));
            set(rows, rowsText(session.saved()));
            set(gpsState, session.gpsLabel());
        }
    }

    private static String rowsText(long saved) { return String.format(Locale.US, "%,d rows saved", saved); }

    private static void set(TextView view, String text) {
        if (view != null && !text.contentEquals(view.getText())) view.setText(text);
    }
}
