package local.gearlink;

import android.view.ViewGroup;
import android.widget.LinearLayout;

import java.util.List;

/** Devices tab: current bike, remembered and other paired devices. */
final class DevicesTab {
    interface Host {
        Components ui(); Session session();
        String name(String key);
        void connect(String key); void disconnect(); void confirmForget(String key);
        Dashboard.Access access(); void recover(Dashboard.Access reason);
        String lastConnected(String key);
        void rerender();
    }

    private final Host host;

    DevicesTab(Host host) { this.host = host; }

    void render(LinearLayout page) {
        Components ui = host.ui();
        Session s = host.session();
        ui.heading(page, "Devices");
        ui.text(page, s.message(), 14, Palette.MUTED);
        final Dashboard.Access access = host.access();
        if (access != Dashboard.Access.READY) {
            ui.banner(page, "Bluetooth access needed to connect.", access.action, () -> host.recover(access));
        }
        Dashboard.Devices d = Dashboard.devices(s.key(), s.recent.keys(), s.pairedKeys());

        if (d.current != null) {
            final String key = d.current;
            boolean active = (s.linked() || s.reconnecting()) && key.equals(s.key());
            LinearLayout card = ui.card(page, true);
            ui.text(card, host.name(key), 18, Palette.TEXT);
            String last = host.lastConnected(key);
            if (last != null) ui.text(card, last, 14, Palette.MUTED);
            boolean reconnecting = active && s.reconnecting();
            String status = active ? UiState.status(s.linked(), s.subscribed(), !"—".equals(s.reading("RPM")), reconnecting) : "Disconnected";
            ui.chip(card, status, reconnecting ? Palette.GOLD : active && s.subscribed() ? Palette.MINT : Palette.MUTED, false);
            LinearLayout buttons = ui.row();
            for (String action : Dashboard.deviceActions(active, s.paired(key))) {
                switch (action) {
                    case "Disconnect": ui.button(buttons, action, Components.Kind.OUTLINE, host::disconnect); break;
                    case "Reconnect": ui.button(buttons, action, Components.Kind.PRIMARY, () -> host.connect(key)); break;
                    case "Pair in Android": ui.button(buttons, action, Components.Kind.PRIMARY, () -> host.recover(Dashboard.Access.PAIRING)); break;
                    default: ui.button(buttons, action, Components.Kind.DESTRUCTIVE, () -> host.confirmForget(key)); break;
                }
            }
            card.addView(buttons, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            ui.text(page, "No remembered bike yet. Pair it in Android Bluetooth settings, then connect below.", 14, Palette.MUTED);
        }

        if (!d.remembered.isEmpty()) {
            ui.caption(page, "Remembered");
            group(page, d.remembered, true);
        }
        ui.caption(page, "Other paired devices");
        if (d.others.isEmpty()) ui.text(page, "No other paired devices available.", 14, Palette.MUTED);
        else group(page, d.others, false);
        ui.text(page, "Forget removes the shortcut, not Android pairing. GearLink never scans for devices.", 14, Palette.MUTED);
    }

    private void group(LinearLayout page, List<String> keys, boolean forget) {
        Components ui = host.ui();
        LinearLayout list = ui.list(page);
        for (final String key : keys) {
            LinearLayout row = ui.row();
            row.setMinimumHeight(ui.dp(60));
            row.setPadding(ui.dp(14), ui.dp(6), ui.dp(8), ui.dp(6));
            LinearLayout texts = ui.column();
            ui.text(texts, host.name(key), 16, Palette.TEXT);
            String last = host.lastConnected(key);
            if (last != null) ui.caption(texts, last);
            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            ui.button(row, "Connect", Components.Kind.OUTLINE, () -> host.connect(key));
            if (forget) ui.button(row, "Forget", Components.Kind.DESTRUCTIVE, () -> host.confirmForget(key));
            list.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    void refresh() {}
}
