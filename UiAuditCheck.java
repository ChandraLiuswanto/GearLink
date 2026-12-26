package local.gearlink;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Static design-rule audit over the production sources in the working directory. */
public class UiAuditCheck {
    private static int n;
    private static final String NOTE = "Readings other than RPM are decoded experimentally and may be inaccurate.";

    public static void main(String[] args) throws IOException {
        long start = System.nanoTime();
        List<String> production = new ArrayList<>();
        String[] names = new File(".").list();
        if (names != null) for (String name : names) {
            if (name.endsWith(".java") && !name.endsWith("Check.java")) production.add(name);
        }
        assert production.contains("Main.java") && production.contains("Components.java") : "run from the source directory";

        // 1. Raw controls and click listeners only in Components (SeekBar also in TripScreen).
        for (String f : production) {
            String s = read(f);
            if (f.equals("Components.java")) continue;
            assert !s.contains("new Button(") : f + " creates a Button";
            assert !s.contains("new Switch(") : f + " creates a Switch";
            assert !s.contains(".setOnClickListener(") : f + " sets a click listener";
            if (!f.equals("TripScreen.java")) assert !s.contains("new SeekBar(") : f + " creates a SeekBar";
        }
        n++;

        // 2. The touch-target rule lives in Components.
        String comp = read("Components.java");
        assert comp.contains("TOUCH_DP = 48") : "TOUCH_DP";
        assert comp.contains("setMinimumHeight(dp(TOUCH_DP))") : "min height";
        assert comp.contains("throw new IllegalArgumentException") : "touch guard";
        n++;

        // 3. No 8-digit ARGB colour literal outside Palette.
        Pattern argb = Pattern.compile("0x[fF]{2}[0-9a-fA-F]{6}\\b");
        for (String f : production) {
            if (f.equals("Palette.java")) continue;
            assert !argb.matcher(read(f)).find() : f + " has a raw colour literal";
        }
        assert !argb.matcher("case 0xff67:").find() : "record ids must not match";
        assert argb.matcher("int c = 0xff64f5cf;").find() : "colours must match";
        n++;

        // 4. No sweep remnants and no eased gauge animation.
        for (String f : Arrays.asList("Main.java", "RideTab.java", "Gauge.java")) {
            assert !read(f).toLowerCase(Locale.ROOT).contains("sweep") : f + " mentions sweep";
        }
        String gauge = read("Gauge.java");
        assert !gauge.contains("ValueAnimator.of") && !gauge.contains("ObjectAnimator") : "Gauge animates";
        n++;

        // 5. No EXP pills; the plain experimental note on Ride and Data.
        for (String f : production) {
            String s = read(f);
            assert !s.contains("\"EXP\"") && !s.contains("\"exp\"") : f + " has an EXP literal";
        }
        assert read("RideTab.java").contains(NOTE) : "Ride note";
        assert read("DataTab.java").contains(NOTE) : "Data note";
        n++;

        // 6. Main relies on the pending-start notice.
        String main = read("Main.java");
        assert main.contains("takeNotice()") : "takeNotice";
        assert !main.contains("\"Start was interrupted") : "own interrupted text";
        n++;

        // 7. Splash animation duration is set.
        assert read("res/values/themes.xml").contains("windowSplashScreenAnimationDuration") : "splash duration";
        n++;

        // 8. Notification-denied note uses the banner component.
        assert read("TripsTab.java").replaceAll("\\s+", " ").contains("ui.banner(card, \"Notifications are off, so Android shows no Stop button. Open GearLink and tap Stop recording here to end the trip.\"")
                : "notification banner";
        n++;

        // 9. Ride caches the bike name and guards value text.
        String ride = read("RideTab.java");
        assert ride.contains("RideModel.NameCache") && ride.contains("RideModel.changed(") : "ride cache";
        n++;

        // 10. Devices buttons come from Dashboard.deviceActions.
        assert read("DevicesTab.java").contains("Dashboard.deviceActions(") : "device actions";
        n++;

        // 11. Devices and Ride show the bike login state.
        String devices = read("DevicesTab.java");
        for (String want : new String[]{"\"Not set · needed if the bike sends no data\"", "\"Saved · \"", "BikeLogin.shortUnit(", "Session.NEEDS_LOGIN", "\"Add login\""}) {
            assert devices.contains(want) : "Devices lacks " + want;
        }
        assert ride.contains("Session.NEEDS_LOGIN") && ride.contains("\"Add login\"") : "Ride login banner";
        n++;

        // 12. Main has the Bike login sheet; BikeLogin has the spec errors.
        for (String want : new String[]{"\"Bike login\"", "\"QR text or passkey\"", "\"Scan QR code\"",
                "\"Stored only on this phone. GearLink sends it to this bike each time it connects.\"", "\" · matches this bike\"",
                "\"Camera access is off. Paste the QR text instead.\"", "\"Open settings\"", "BikeLogin.parse(", "Scanner.UNAVAILABLE",
                "android.permission.CAMERA"}) {
            assert main.contains(want) : "Main lacks " + want;
        }
        String login = read("BikeLogin.java");
        assert login.contains("\"Enter the QR text or the 6-character passkey.\"") : "ERR_FORMAT";
        assert login.contains("\"This QR code belongs to another bike.\"") : "ERR_OTHER_BIKE";
        assert login.contains("\"This bike's Bluetooth name has no unit ID. Scan the QR code instead.\"") : "ERR_NO_UNIT";
        n++;

        // 13. Text fields come from Components.field with a 48 dp height.
        int field = comp.indexOf("EditText field(");
        assert field >= 0 : "Components.field";
        int next = comp.indexOf("\n    }", field);
        assert next > field && comp.substring(field, next).contains("setMinimumHeight(dp(TOUCH_DP))") : "field min height";
        for (String f : production) {
            if (!f.equals("Components.java")) assert !read(f).contains("new EditText(") : f + " creates an EditText";
        }
        n++;

        // 14. Scanner hint, Cancel, autofocus, YUV frames and the shared decoder.
        String scanner = read("Scanner.java");
        for (String want : new String[]{"\"Point at the QR code on the Y-Connect module\"", "\"Cancel\"", "CONTROL_AF_MODE_CONTINUOUS_PICTURE", "YUV_420_888", "QrDecode.decode("}) {
            assert scanner.contains(want) : "Scanner lacks " + want;
        }
        n++;

        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }

    private static String read(String path) throws IOException {
        return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
    }
}
