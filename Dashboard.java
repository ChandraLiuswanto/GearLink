package local.gearlink;

final class Dashboard {
    private Dashboard() {}

    enum Access {
        PERMISSION("Allow nearby devices"), BLUETOOTH("Bluetooth settings"),
        PAIRING("Pair in Android"), READY("");

        final String action;
        Access(String action) { this.action = action; }
    }

    static String action(boolean connected, boolean saved) {
        return connected ? "Disconnect" : (saved ? "Reconnect" : "Choose device");
    }

    /** Ride's one next step for the access state (the offline card's main button). */
    static String next(Access a) {
        if (a == Access.PERMISSION) return "Allow nearby devices";
        if (a == Access.BLUETOOTH) return "Turn on Bluetooth";
        if (a == Access.PAIRING) return "Pair in Android";
        return "Connect";
    }

    static java.util.List<String> deviceActions(boolean active, boolean paired) {
        if (active) return java.util.Arrays.asList("Disconnect");
        return paired ? java.util.Arrays.asList("Reconnect", "Forget") : java.util.Arrays.asList("Pair in Android", "Forget");
    }

    static boolean current(Object active, Object callback) {
        return active != null && active == callback;
    }

    static boolean subscription(Object active, Object callback, Object pending, Object written) {
        return current(active, callback) && current(pending, written);
    }

    static Access access(boolean permission, boolean enabled, boolean paired) {
        if (!permission) return Access.PERMISSION;
        if (!enabled) return Access.BLUETOOTH;
        return paired ? Access.READY : Access.PAIRING;
    }

    static String reading(boolean connected, String field) {
        if (!connected || field == null) return "—";
        int separator = field.indexOf(": ");
        return separator < 0 ? field : field.substring(separator + 2);
    }

    static final class Devices {
        final String current;
        final java.util.List<String> remembered, others;
        Devices(String current, java.util.List<String> remembered, java.util.List<String> others) {
            this.current = current; this.remembered = remembered; this.others = others;
        }
    }

    static Devices devices(String active, java.util.List<String> recent, java.util.Collection<String> paired) {
        java.util.List<String> r = recent == null ? new java.util.ArrayList<String>() : new java.util.ArrayList<String>(recent);
        String current = active != null ? active : (r.isEmpty() ? null : r.get(0));
        java.util.List<String> remembered = new java.util.ArrayList<String>(r);
        if (current != null) remembered.removeIf(k -> k.equals(current));
        java.util.TreeSet<String> o = new java.util.TreeSet<String>();
        if (paired != null) o.addAll(paired);
        o.removeAll(r);
        if (current != null) o.remove(current);
        return new Devices(current, remembered, new java.util.ArrayList<String>(o));
    }
}
