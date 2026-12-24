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
}
