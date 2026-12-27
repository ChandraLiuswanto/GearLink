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

        // 5. No EXP pills; since v0.7 the experimental note lives only in Edit dashboard (spec 12e), not on Bike.
        for (String f : production) {
            String s = read(f);
            assert !s.contains("\"EXP\"") && !s.contains("\"exp\"") : f + " has an EXP literal";
        }
        assert !read("BikeTab.java").contains(NOTE) : "Bike repeats the experimental note";
        n++;

        // 6. Main relies on the pending-start notice.
        String main = read("Main.java");
        assert main.contains("takeNotice()") : "takeNotice";
        assert !main.contains("\"Start was interrupted") : "own interrupted text";
        n++;

        // 7. Splash animation duration is set.
        assert read("res/values/themes.xml").contains("windowSplashScreenAnimationDuration") : "splash duration";
        n++;

        // 8 and 9 moved: the Trips notification banner to TripsAuditCheck, the Ride name cache to RideAuditCheck.

        // 10. v0.7: DevicesTab and DataTab are gone; Bike's connection buttons come from Dashboard.deviceActions in a buttonRow.
        assert !new File("DevicesTab.java").exists() && !new File("DataTab.java").exists() : "old tabs still present";
        for (String f : production) {
            String s = read(f);
            assert !s.contains("DevicesTab") && !s.contains("DataTab") : f + " references DevicesTab or DataTab";
        }
        String bike = read("BikeTab.java");
        assert bike.contains("Dashboard.deviceActions(") && bike.contains("ui.buttonRow(") : "device actions";
        n++;

        // 11. Bike shows the bike login state, and every v0.6.1 Bike action stays reachable.
        for (String want : new String[]{"\"Not set · needed if the bike sends no data\"", "\"Saved · \"", "BikeLogin.shortUnit(",
                "Session.NEEDS_LOGIN", "\"Add login\"", "host.confirmForget(", "host.disconnect()", "host.editLogin(",
                "host.recover(", "host.confirmRolling()", "\"Received records\"", "s.meter.bikeInfo()", "s.meter.records()",
                "\"Reset calibration\"", "\"Ready · Hold steady\"", "\"Skip idle reading\"", "ThrottleCal.Steady"}) {
            assert bike.contains(want) : "Bike lacks " + want;
        }
        n++;

        // 15. Pure Bike helpers.
        bikeText();
        wizard();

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

    private static void eq(Object want, Object got) {
        if (want == null ? got != null : !want.equals(got)) throw new AssertionError("want " + want + " got " + got);
        n++;
    }

    private static HealthLog.Entry entry(long utc, double crank, double trim) {
        HealthLog.Entry e = new HealthLog.Entry();
        e.utc = utc; e.restV = Double.NaN; e.crankV = crank; e.chargingV = Double.NaN; e.longTrim = trim; e.idleStd = Double.NaN;
        return e;
    }

    private static void bikeText() {
        double nan = Double.NaN;
        eq("Standard", BikeTab.Text.calStatus(null));
        eq("Calibrated", BikeTab.Text.calStatus(new ThrottleCal(0.64, 4.10, nan)));
        eq("12.6 V", BikeTab.Text.volts(12.62));
        eq("—", BikeTab.Text.volts(nan));
        eq("—", BikeTab.Text.volts(0));
        eq("0.64 V", BikeTab.Text.volts2(0.6433));
        eq("—", BikeTab.Text.volts2(nan));
        eq("10.2 V", BikeTab.Text.start(10.2));
        eq("9.4 V · Weak battery", BikeTab.Text.start(9.4));
        eq("—", BikeTab.Text.start(nan));
        eq("−1.6 %", BikeTab.Text.trim(-1.6));
        eq("+1.0 %", BikeTab.Text.trim(1.0));
        eq("+11.2 % · Check fuel mixture", BikeTab.Text.trim(11.2));
        eq("−10.5 % · Check fuel mixture", BikeTab.Text.trim(-10.5));
        eq("+10.0 %", BikeTab.Text.trim(10.0));
        eq("—", BikeTab.Text.trim(nan));
        eq("±38 rpm", BikeTab.Text.idle(38.2));
        eq("—", BikeTab.Text.idle(nan));
        eq("Peak 62 °C · 45 s above 50 °C", BikeTab.Text.heat(62, 45));
        eq("Peak 71 °C · 3 min above 50 °C", BikeTab.Text.heat(71.4, 190));
        eq("—", BikeTab.Text.heat(nan, 0));
        eq("12.0 switches/min", BikeTab.Text.o2(12));
        eq("—", BikeTab.Text.o2(nan));
        eq("1.14 · Estimate", BikeTab.Text.flow(1.1429));
        eq("—", BikeTab.Text.flow(nan));
        // Connect button label for the device card.
        eq("Pair in Android", BikeTab.Text.connectLabel(Dashboard.Access.READY, false, false));
        eq("Allow nearby devices", BikeTab.Text.connectLabel(Dashboard.Access.PERMISSION, true, true));
        eq("Turn on Bluetooth", BikeTab.Text.connectLabel(Dashboard.Access.BLUETOOTH, true, true));
        eq("Pair in Android", BikeTab.Text.connectLabel(Dashboard.Access.READY, true, false));
        eq("Connect", BikeTab.Text.connectLabel(Dashboard.Access.READY, true, true));
        // Dates in lists.
        java.util.TimeZone z = java.util.TimeZone.getTimeZone("Asia/Jakarta");
        java.util.Calendar c = java.util.Calendar.getInstance(z, Locale.US);
        c.clear(); c.set(2026, java.util.Calendar.DECEMBER, 28, 9, 41, 0);
        long now = c.getTimeInMillis();
        c.set(2026, java.util.Calendar.DECEMBER, 28, 8, 12, 0);
        eq("Today · 08:12", BikeTab.Text.day(c.getTimeInMillis(), now, z));
        c.set(2026, java.util.Calendar.DECEMBER, 27, 17, 48, 0);
        eq("Yesterday · 17:48", BikeTab.Text.day(c.getTimeInMillis(), now, z));
        c.set(2026, java.util.Calendar.DECEMBER, 22, 16, 21, 0); // six days back, a Tuesday
        eq("Tue · 16:21", BikeTab.Text.day(c.getTimeInMillis(), now, z));
        c.set(2026, java.util.Calendar.DECEMBER, 21, 16, 21, 0); // a week back would repeat today's weekday
        eq("21 Dec · 16:21", BikeTab.Text.day(c.getTimeInMillis(), now, z));
        c.set(2026, java.util.Calendar.NOVEMBER, 3, 7, 5, 0);
        eq("3 Nov · 07:05", BikeTab.Text.day(c.getTimeInMillis(), now, z));
        // Live value first, else the newest logged value.
        List<HealthLog.Entry> log = Arrays.asList(entry(3, nan, nan), entry(2, 10.3, -1.6), entry(1, 9.4, 11.2));
        eq(10.3, BikeTab.Text.latest(nan, log, e -> e.crankV));
        eq(10.8, BikeTab.Text.latest(10.8, log, e -> e.crankV));
        eq(true, Double.isNaN(BikeTab.Text.latest(nan, java.util.Collections.<HealthLog.Entry>emptyList(), e -> e.crankV)));
        // Chart series run oldest to newest, capped at the newest max entries.
        eq("[9.4, 10.3, NaN]", Arrays.toString(BikeTab.Text.series(log, 50, e -> e.crankV)));
        eq("[10.3, NaN]", Arrays.toString(BikeTab.Text.series(log, 2, e -> e.crankV)));
    }

    private static void wizard() {
        double nan = Double.NaN;
        // Criterion 2: nothing saves before Ready, nor until steady for 2 s.
        BikeTab.Wizard w = new BikeTab.Wizard();
        eq(0, w.step);
        for (long t = 0; t <= 3000; t += 250) w.feed(t, 0.64, 0);
        eq(0, w.step);
        eq(true, Double.isNaN(w.closed));
        w.ready();
        w.feed(4000, 0.64, 0);
        eq(0, w.step);
        w.feed(5000, 0.65, 0);
        eq(0, w.step);
        eq(true, w.progress(5000) > 0.4f && w.progress(5000) < 0.6f);
        w.feed(6000, 0.64, 0);
        eq(1, w.step);
        eq(0.643, Math.round(w.closed * 1000) / 1000.0);
        eq(false, w.armed);
        // Engine started during step 2: progress resets with a prompt.
        w.ready();
        w.feed(7000, 4.10, 0);
        w.feed(8000, 4.10, 1500);
        eq("Turn the engine off. Keep the key on.", w.prompt);
        eq(0f, w.progress(8000));
        // Stale readings reset progress and wait.
        w.feed(8250, 4.10, 0);
        w.feed(9000, nan, nan);
        eq("Waiting for fresh readings from the bike", w.prompt);
        eq(0f, w.progress(9000));
        // Criterion 3: span under 1.0 V fails with the retry message.
        w.feed(10000, 1.50, 0);
        w.feed(12000, 1.50, 0);
        eq(1, w.step);
        eq("Twist further and try again", w.error);
        eq(false, w.armed);
        w.ready();
        eq(null, w.error);
        w.feed(13000, 4.10, 0);
        w.feed(15000, 4.10, 0);
        eq(2, w.step);
        eq(4.10, w.full);
        // Step 3 needs the engine running.
        w.ready();
        w.feed(16000, 0.66, 0);
        eq("Start the engine and let it idle", w.prompt);
        w.feed(17000, 0.66, 1600);
        eq(null, w.prompt);
        w.feed(19000, 0.66, 1600);
        eq(true, w.done);
        ThrottleCal cal = w.result();
        eq(0.66, cal.idle);
        eq(4.10, cal.full);
        // Skipping step 3 keeps NaN idle, so step 1 is used for both.
        BikeTab.Wizard s = new BikeTab.Wizard();
        s.ready(); s.feed(0, 0.64, 0); s.feed(2000, 0.64, 0);
        eq(null, s.result());
        s.skip(); // only at step 3
        eq(false, s.done);
        s.ready(); s.feed(3000, 4.10, 0); s.feed(5000, 4.10, 0);
        s.skip();
        eq(true, s.done);
        eq(true, Double.isNaN(s.result().idle));
        // Out-of-range volts are rejected as a sensor fault, including the idle value.
        BikeTab.Wizard f = new BikeTab.Wizard();
        f.ready(); f.feed(0, 0.1, 0); f.feed(2000, 0.1, 0);
        eq("Sensor reading out of range", f.error);
        eq(0, f.step);
        BikeTab.Wizard g = new BikeTab.Wizard();
        g.ready(); g.feed(0, 0.64, 0); g.feed(2000, 0.64, 0);
        g.ready(); g.feed(3000, 4.10, 0); g.feed(5000, 4.10, 0);
        g.ready(); g.feed(6000, 4.95, 1500); g.feed(8000, 4.95, 1500);
        eq("Sensor reading out of range", g.error);
        eq(false, g.done);
    }

    private static String read(String path) throws IOException {
        return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
    }
}
