package local.gearlink;

import java.util.*;

public class DashboardCheck {
    public static void main(String[] args) {
        long start = System.nanoTime();
        Runnable[] checks = { DashboardCheck::actions, DashboardCheck::callbacks,
                DashboardCheck::recovery, DashboardCheck::readings, DashboardCheck::devices, DashboardCheck::deviceActions,
                DashboardCheck::nextAction };
        for (Runnable check : checks) check.run();
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", checks.length, (System.nanoTime() - start) / 1e9);
    }

    private static void deviceActions() {
        assert Dashboard.deviceActions(true, true).equals(Arrays.asList("Disconnect"));
        assert Dashboard.deviceActions(true, false).equals(Arrays.asList("Disconnect"));
        assert Dashboard.deviceActions(false, true).equals(Arrays.asList("Reconnect", "Forget"));
        assert Dashboard.deviceActions(false, false).equals(Arrays.asList("Pair in Android", "Forget"));
    }

    /** Ride's offline card offers one next step for the access state. */
    private static void nextAction() {
        assert Dashboard.next(Dashboard.Access.PERMISSION).equals("Allow nearby devices");
        assert Dashboard.next(Dashboard.Access.BLUETOOTH).equals("Turn on Bluetooth");
        assert Dashboard.next(Dashboard.Access.PAIRING).equals("Pair in Android");
        assert Dashboard.next(Dashboard.Access.READY).equals("Connect");
        assert Dashboard.next(null).equals("Connect");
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

    private static void devices() {
        List<String> recent = new ArrayList<>(Arrays.asList("b", "a"));
        List<String> paired = new ArrayList<>(Arrays.asList("z", "a", "c", "m"));
        Dashboard.Devices d = Dashboard.devices("m", recent, paired);
        assert d.current.equals("m") && d.remembered.equals(Arrays.asList("b", "a"));
        assert d.others.equals(Arrays.asList("c", "z"));
        d = Dashboard.devices(null, recent, paired);
        assert d.current.equals("b") && d.remembered.equals(Arrays.asList("a"));
        assert d.others.equals(Arrays.asList("c", "m", "z"));
        d = Dashboard.devices(null, null, null);
        assert d.current == null && d.remembered.isEmpty() && d.others.isEmpty();
        assert recent.equals(Arrays.asList("b", "a")) && paired.size() == 4 && paired.get(0).equals("z");
    }
}
