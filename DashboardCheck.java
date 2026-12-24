package local.gearlink;

import java.util.Locale;

public class DashboardCheck {
    public static void main(String[] args) {
        long start = System.nanoTime();
        Runnable[] checks = { DashboardCheck::actions, DashboardCheck::callbacks,
                DashboardCheck::recovery, DashboardCheck::readings };
        for (Runnable check : checks) check.run();
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", checks.length, (System.nanoTime() - start) / 1e9);
    }

    private static void actions() {
        assert Dashboard.action(false, false).equals("Choose device");
        assert Dashboard.action(false, true).equals("Reconnect");
        assert Dashboard.action(true, false).equals("Disconnect");
        assert Dashboard.action(true, true).equals("Disconnect");
    }

    private static void callbacks() {
        Object active = new Object();
        Object pending = new Object();
        assert Dashboard.current(active, active);
        assert !Dashboard.current(active, new Object());
        assert !Dashboard.current(null, active);
        assert !Dashboard.current(null, null);
        assert Dashboard.subscription(active, active, pending, pending);
        assert !Dashboard.subscription(active, new Object(), pending, pending);
        assert !Dashboard.subscription(active, active, pending, new Object());
        assert !Dashboard.subscription(active, active, null, pending);
    }

    private static void recovery() {
        assert Dashboard.access(false, false, false) == Dashboard.Access.PERMISSION;
        assert Dashboard.access(true, false, false) == Dashboard.Access.BLUETOOTH;
        assert Dashboard.access(true, true, false) == Dashboard.Access.PAIRING;
        assert Dashboard.access(true, true, true) == Dashboard.Access.READY;
        assert Dashboard.Access.PERMISSION.action.equals("Allow nearby devices");
        assert Dashboard.Access.PAIRING.action.equals("Pair in Android");
    }

    private static void readings() {
        assert Dashboard.reading(true, "RPM: 0").equals("0");
        assert Dashboard.reading(true, "RPM: 12400").equals("12400");
        assert Dashboard.reading(true, "Speed: 0 km/h").equals("0 km/h");
        assert Dashboard.reading(true, "Battery: 0.00 V").equals("0.00 V");
        assert Dashboard.reading(true, "—").equals("—");
        assert Dashboard.reading(false, "RPM: 0").equals("—");
    }
}
