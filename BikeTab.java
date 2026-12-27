package local.gearlink;

import android.view.View;
import android.widget.LinearLayout;

import java.util.List;

/**
 * Bike tab: the garage. v0.7 Task 1 stub that shows the v0.6 Devices and Data content on MAIN and a titled
 * placeholder with Back on each sub-screen; Task 8 replaces it with the designed screens.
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
        MAIN("Bike"), CONNECTION("Manage connection"), CALIBRATION("Throttle calibration"), BATTERY("Battery"),
        ENGINE("Engine"), DATA("Live data"), INFO("Bike info");
        final String title;
        Screen(String title) { this.title = title; }
    }

    private final Host host;
    private final DevicesTab devices;
    private final DataTab data;
    private Screen shown;

    BikeTab(Host host) {
        this.host = host;
        devices = new DevicesTab(new DevicesTab.Host() {
            @Override public Components ui() { return host.ui(); }
            @Override public Session session() { return host.session(); }
            @Override public String name(String key) { return host.name(key); }
            @Override public void connect(String key) { host.connect(key); }
            @Override public void disconnect() { host.disconnect(); }
            @Override public void confirmForget(String key) { host.confirmForget(key); }
            @Override public Dashboard.Access access() { return host.access(); }
            @Override public void recover(Dashboard.Access reason) { host.recover(reason); }
            @Override public String lastConnected(String key) { return host.lastConnected(key); }
            @Override public void rerender() { host.rerender(); }
            @Override public void editLogin(String key) { host.editLogin(key); }
        });
        data = new DataTab(new DataTab.Host() {
            @Override public Components ui() { return host.ui(); }
            @Override public Session session() { return host.session(); }
            @Override public void confirmRolling() { host.confirmRolling(); }
            @Override public boolean exporting() { return host.exporting(); }
            @Override public void rerender() { host.rerender(); }
        });
    }

    void render(LinearLayout page, Screen screen) {
        Components ui = host.ui();
        shown = screen == null ? Screen.MAIN : screen;
        if (host.session() == null) {
            ui.text(page, "Starting…", 16, Palette.MUTED);
            return;
        }
        if (shown == Screen.MAIN) {
            devices.render(page);
            data.render(page);
            return;
        }
        View back = ui.iconButton(null, Components.ICON_BACK, "Back to Bike", Components.Kind.NEUTRAL,
                () -> host.openBike(Screen.MAIN));
        ui.header(page, shown.title, back);
        switch (shown) {
            case CONNECTION: devices.render(page); break;
            case DATA: case INFO: data.render(page); break;
            default: ui.text(page, "Coming in this version.", 14, Palette.MUTED);
        }
    }

    void refresh() {
        if (shown == Screen.MAIN || shown == Screen.DATA || shown == Screen.INFO) data.refresh();
        devices.refresh();
    }

    /** Wizard cancels first (Task 8); sub-screens return to MAIN through Main. */
    boolean back() {
        return false;
    }
}
