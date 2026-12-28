package local.gearlink;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Locale;

/** Source checks for the Android glue that the JVM cannot run: service, shell and README wiring. */
public class WiringCheck {
    private static int n;

    public static void main(String[] args) throws IOException {
        long start = System.nanoTime();
        String main = read("Main.java"), service = read("RecorderService.java"), readme = read("README.md");

        // 1. Keep-screen-on flag and auto-connect on open.
        check(main.contains("FLAG_KEEP_SCREEN_ON"), "Main sets FLAG_KEEP_SCREEN_ON");
        check(main.contains("autoConnect()"), "Main calls autoConnect()");

        // 2. Leaving the screen hides instead of a manual Disconnect.
        String onStop = body(main, "void onStop()");
        check(onStop.contains("hide()") && !onStop.contains("disconnect("), "onStop hides, never disconnects");

        // 3. Background connect and the timestamped history format.
        check(service.contains("connectGatt(RecorderService.this, background,"), "connectGatt passes background");
        check(service.contains("Recent.parse("), "history read with Recent.parse");

        // 4. Reconnecting notification text.
        check(service.contains("Reconnecting to the bike…"), "notification says Reconnecting to the bike…");

        // 5. The Visible Start Javadoc documents beginTrip (#16).
        String[] lines = service.split("\n", -1);
        int at = -1;
        for (int i = 0; i < lines.length; i++) if (lines[i].contains("/** Visible Start only")) { at = i; break; }
        check(at >= 0, "Visible Start Javadoc present");
        int next = at;
        while (next < lines.length && !lines[next].contains("*/")) next++;
        next++;
        check(next < lines.length && lines[next].contains("String beginTrip("), "Javadoc sits above beginTrip");

        // 6. README describes v0.5.1 behaviour with the exact button text.
        check(readme.contains("Reconnecting"), "README mentions Reconnecting");
        check(readme.contains("5 minutes"), "README mentions 5 minutes");
        check(readme.contains("screen stays on"), "README mentions screen stays on");
        check(readme.contains("Edit dashboard") && !readme.contains("Customize dashboard"), "README uses Edit dashboard");

        // 7. Start is offered whenever a preferred bike exists (#14).
        check(body(main, "boolean canStart()").contains("preferred()"), "canStart uses preferred()");

        // 8-10. v0.6 login wiring.
        for (String t : new String[]{"UUID.fromString(\"6e400002-b5a3-f393-e0a9-e50e24dcca9e\")", "requestMtu(", "onMtuChanged", "onCharacteristicWrite",
                "session.mtu(", "session.written(", "WRITE_TYPE_DEFAULT", "ACTION_BATTERY_CHANGED", "postDelayed(r, ms)"})
            check(service.contains(t), "service contains " + t);
        check(!service.contains("The only Bluetooth write GearLink makes"), "old write comment gone");
        for (String t : new String[]{"\"bike-logins\"", "\"phone-id\"", "BikeLogin.Store.parse(", "BikeLogin.phoneId(", "session.logins(", "SecureRandom"})
            check(service.contains(t), "service contains " + t);
        for (String t : new String[]{"Bike login", "Scan QR code", "stored only on this phone", "once a second", "Camera"})
            check(readme.contains(t), "README contains " + t);
        check(!readme.contains("only Bluetooth write enables notifications"), "README old write claim gone");
        // v0.7 README: a feature section and device checks that match auto-trip behaviour.
        for (String t : new String[]{"## What's new in v0.7", "Auto trips", "on by default", "0.5 km", "5 minutes", "Stop trip",
                "Throttle calibration", "Ready · Hold steady", "Ride records", "redline", "est.",
                "connecting starts a trip", "Disconnect ends it"})
            check(readme.contains(t), "README contains " + t);
        check(!readme.contains("riding starts a trip and stopping ends it"), "README old auto-trip check gone");
        check(!readme.contains("even when it is not connected; GearLink connects first")
                && !readme.contains("prepares storage first, then connects"), "README old Start-while-disconnected text gone");

        // 11. v0.7: private settings files, loaded at service start and on bike change; Forget removes them.
        for (String t : new String[]{"\"throttle-cal\"", "\"auto-trips\"", "HealthLog.fileName(", "ThrottleCal.parseAll(", "ThrottleCal.saveAll(",
                "AutoTrip.parse(", "AutoTrip.save(", "HealthLog.parse(", "HealthLog.save(", "HealthLog.add("})
            check(service.contains(t), "service contains " + t);
        String create = body(service, "void onCreate()");
        check(create.contains("session.autoTrips(") && create.contains("session.calibrations("), "onCreate loads auto trips and calibrations");
        check(create.indexOf("session.autoTrips(") > create.indexOf("session = new Session("), "settings applied after Session exists");
        String setCal = body(service, "void calibration(String key, ThrottleCal cal)");
        check(setCal.contains("session.calibration(") && setCal.contains("session.key()") && setCal.contains("cals.remove("), "calibration setter saves, resets and updates the current bike");
        check(body(service, "ThrottleCal calibration(String key)").contains("cals.get("), "calibration getter");
        String setAuto = body(service, "void autoTrips(boolean on)");
        check(setAuto.contains("session.autoTrips(on)") && setAuto.contains("autoFile"), "auto trips setter saves and applies");
        check(body(service, "List<HealthLog.Entry> health(String key)").contains("IO.execute(") && body(service, "List<HealthLog.Entry> health(String key)").contains("readHealth("), "health getter reads on IO");
        check(body(service, "private void addHealth(String key, HealthLog.Entry entry)").contains("IO.execute(") && service.contains("HealthLog.parse("), "health append reads and writes on IO");
        check(read("Main.java").contains("out.putString(\"tripsScreen\"") && read("Main.java").contains("tripsTab.restore("), "Trips sub-screen survives recreation");
        String forget = body(service, "void forget(String key)");
        check(forget.contains("session.forget(key)") && forget.contains("cals.remove(key)") && forget.contains("healthFile(key)")
                && forget.contains(".delete()"), "forget removes calibration and battery trend");
        check(body(service, "public boolean promote()").contains("foreground(gpsChoice)")
                && body(service, "private boolean foreground(boolean gps)").contains("startForeground("), "auto trip promotes to the foreground");
        check(body(service, "public void health(String key, HealthLog.Entry entry)").contains("addHealth("), "health line appended");
        check(service.contains("getNoBackupFilesDir(), HealthLog.fileName("), "health files outside backup");

        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        n++;
    }

    private static String read(String name) throws IOException {
        return new String(Files.readAllBytes(Paths.get(name)), StandardCharsets.UTF_8);
    }

    /** The brace-balanced body of the first method whose signature contains {@code sig}, or "". */
    private static String body(String src, String sig) {
        int at = src.indexOf(sig);
        if (at < 0) return "";
        int open = src.indexOf('{', at);
        if (open < 0) return "";
        int depth = 0;
        for (int i = open; i < src.length(); i++) {
            char c = src.charAt(i);
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return src.substring(open, i + 1);
        }
        return "";
    }
}
