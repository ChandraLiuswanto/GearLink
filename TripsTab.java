package local.gearlink;

import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;
import java.util.Locale;

/** Trips tab: start and stop a recording, then pick a saved trip to review. */
final class TripsTab {
    interface Host {
        Components ui();
        Session session();
        boolean gpsChoice();
        void gpsChoice(boolean on);
        boolean notificationsAllowed();
        /** The bike is connected and subscribed. */
        boolean canStart();
        void startOrStop();
        /** Null while loading. */
        List<TripScreen.Saved> trips();
        void openTrip(TripScreen.Saved trip);
        String notice();
        void rerender();
        /** Persists to "auto-trips". */
        boolean autoTrips();
        void autoTrips(boolean on);
        /** Null while loading; same order as trips(); an entry is null for old trips without a summary. */
        List<TripStats.Summary> summaries();
    }

    private final Host host;
    private TextView timer, rows, gpsState;
    private boolean renderedBusy, renderedArming, renderedReconnecting;

    TripsTab(Host host) {
        this.host = host;
    }

    void render(LinearLayout page) {
        Components ui = host.ui();
        Session session = host.session();
        timer = rows = gpsState = null;
        ui.heading(page, "Trips");
        if (session == null) return;
        boolean busy = session.busy();
        renderedBusy = busy;
        renderedArming = session.arming();
        renderedReconnecting = session.reconnecting();

        LinearLayout card = ui.card(page, true);
        if (!busy) {
            ui.caption(card, "New trip");
            timer = ui.number(card, "00:00", 52, Palette.MUTED);
            boolean gps = host.gpsChoice();
            ui.toggle(card, "Phone GPS", gps ? "Saves your route privately on this phone. Android will ask for location access."
                    : "Bike only. Your GPS choice is remembered.", gps, true, on -> {
                        host.gpsChoice(on);
                        host.rerender();
                    });
            boolean can = host.canStart();
            Button start = ui.button(card, "Start trip", Components.Kind.PRIMARY, host::startOrStop);
            enable(start, can);
            if (!can) ui.text(card, "Connect to the bike first.", 14, Palette.GOLD);
            ui.text(card, "Start while parked. Recording continues until you tap Stop or the bike disconnects.", 13, Palette.MUTED);
        } else {
            LinearLayout head = ui.row();
            card.addView(head, new LinearLayout.LayoutParams(-1, -2));
            if (session.arming()) ui.chip(head, "Preparing…", Palette.CORAL, false);
            else ui.chip(head, "Recording", Palette.CORAL, true);
            View space = new View(ui.activity());
            head.addView(space, new LinearLayout.LayoutParams(0, 1, 1));
            gpsState = ui.text(null, session.gpsLabel(), 14, Palette.MUTED);
            head.addView(gpsState, new LinearLayout.LayoutParams(-2, -2));
            timer = ui.number(card, UiState.clock(session.duration()), 52, Palette.TEXT);
            if (session.reconnecting()) ui.text(card, "Reconnecting…", 14, Palette.GOLD);
            rows = ui.number(card, rowsText(session.saved()), 15, Palette.MUTED);
            LinearLayout lock = ui.row();
            lock.setPadding(0, ui.dp(8), 0, ui.dp(4));
            View icon = new View(ui.activity());
            icon.setBackground(ui.icon(Components.ICON_LOCK, Palette.MUTED));
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20));
            ilp.rightMargin = ui.dp(10);
            lock.addView(icon, ilp);
            TextView keep = ui.text(null, "Keeps recording with the screen locked or in other apps.", 14, Palette.MUTED);
            lock.addView(keep, new LinearLayout.LayoutParams(0, -2, 1));
            card.addView(lock, new LinearLayout.LayoutParams(-1, -2));
            if (!host.notificationsAllowed()) {
                ui.banner(card, "Notifications are off, so Android shows no Stop button. Open GearLink and tap Stop recording here to end the trip.", null, null);
            }
            ui.button(card, "Stop recording", Components.Kind.RECORD, host::startOrStop);
        }
        String message = session.message();
        if (message != null && !message.isEmpty()) ui.text(page, message, 14, session.recording() ? Palette.ACCENT : Palette.MUTED);
        String notice = host.notice();
        if (notice != null) ui.text(page, notice, 14, Palette.GOLD);

        ui.caption(page, "Saved trips");
        List<TripScreen.Saved> trips = host.trips();
        if (trips == null) ui.text(page, "Loading…", 14, Palette.MUTED);
        else if (trips.isEmpty()) ui.text(page, "No saved trips yet.", 14, Palette.MUTED);
        else {
            LinearLayout list = ui.list(page);
            TripStore current = session.trip();
            for (TripScreen.Saved trip : trips) {
                boolean now = trip.active || current != null && current.dir().equals(trip.dir);
                String detail = now ? "Recording now" : trip.detail();
                LinearLayout row = ui.listRow(list, Components.ICON_TRIPS, trip.title(), detail, !now,
                        now ? null : () -> host.openTrip(trip));
                String state = now ? "Recording" : TripText.state(false, trip.complete, trip.reason);
                int color = now ? Palette.CORAL : "Complete".equals(state) ? Palette.MUTED : Palette.GOLD;
                colourSubtitle(row, color);
            }
        }
        ui.text(page, "Trips stay private on this phone and are excluded from backup.", 13, Palette.MUTED);
    }

    /** Closes the records screen; false when there is nothing to close (none yet in Task 1). */
    boolean back() {
        return false;
    }

    /** Timer, rows saved and GPS state; rebuilds the page when recording starts or stops. */
    void refresh() {
        Session session = host.session();
        if (session == null) return;
        if (session.busy() != renderedBusy || session.arming() != renderedArming || session.reconnecting() != renderedReconnecting) {
            host.rerender();
            return;
        }
        boolean busy = session.busy();
        set(timer, UiState.clock(busy ? session.duration() : 0));
        if (busy) {
            set(rows, rowsText(session.saved()));
            set(gpsState, session.gpsLabel());
        }
    }

    private static String rowsText(long saved) {
        return String.format(Locale.US, "%,d rows saved", saved);
    }

    private static void set(TextView view, String text) {
        if (view != null && !text.contentEquals(view.getText())) view.setText(text);
    }

    private static void enable(Button b, boolean on) {
        b.setEnabled(on); // Components greys disabled buttons
    }

    /** The subtitle already carries the state word; the colour only repeats it. */
    private static void colourSubtitle(LinearLayout row, int color) {
        for (int i = 0; i < row.getChildCount(); i++) {
            View child = row.getChildAt(i);
            if (child instanceof LinearLayout) {
                LinearLayout texts = (LinearLayout) child;
                if (texts.getChildCount() > 1 && texts.getChildAt(1) instanceof TextView) {
                    ((TextView) texts.getChildAt(1)).setTextColor(color);
                }
                return;
            }
        }
    }
}
