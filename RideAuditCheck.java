package local.gearlink;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

/** Static design-rule audit over RideTab.java (split from UiAuditCheck in v0.7; owned by the Ride lane). */
public class RideAuditCheck {
    private static int n;
    private static final String NOTE = "Readings other than RPM are decoded experimentally and may be inaccurate.";

    public static void main(String[] args) throws IOException {
        long start = System.nanoTime();
        assert new File("RideTab.java").isFile() : "run from the source directory";
        String ride = read("RideTab.java");

        // 1. The plain experimental note on Ride.
        assert ride.contains(NOTE) : "Ride note";
        n++;

        // 2. Ride caches the bike name and guards value text.
        assert ride.contains("RideModel.NameCache") && ride.contains("RideModel.changed(") : "ride cache";
        n++;

        // 3. Ride shows the bike login banner.
        assert ride.contains("Session.NEEDS_LOGIN") && ride.contains("\"Add login\"") : "Ride login banner";
        n++;

        // 4. v0.7 Ride: the dial, sparklines, state text, alerts, offline next step and Edit dashboard.
        for (String want : new String[]{"new Gauge.Dial(", "new Gauge.Spark(", "RideModel.state(", "s.alerts.active()",
                "RideModel.alertColor(", "Dashboard.next(", "\"Manage bike\"", "\"Edit dashboard\"", "RideModel.tripLabel(",
                "RideModel.gpsLabel(", "host.canStart()", "DashConfig.REDLINE_STEP", "BikeTab.Screen.CONNECTION",
                "\"Move \" + label + \" up\"", "\"Remove \" + label"}) {
            assert ride.contains(want) : "Ride lacks " + want;
        }
        assert !ride.contains("Customize") && !ride.contains("DashConfig.Style") : "Ride keeps v0.6 customize styles";
        n++;

        // 4b. Edit dashboard stays reachable offline, so tiles and the redline can change with no bike.
        int off = ride.indexOf("private void offline(");
        int offEnd = ride.indexOf("// ---- bottom bar", off);
        assert off > 0 && offEnd > off : "offline card";
        String card = ride.substring(off, offEnd);
        assert card.contains("\"Edit dashboard\"") && card.contains("editing(true)") && card.contains("ui.groupRow(")
                : "offline Ride lacks an Edit dashboard row";
        n++;

        // 5. The sparkline is decorative; the dial announces speed and RPM; no animators in the gauges.
        String gauge = read("Gauge.java");
        int spark = gauge.indexOf("class Spark");
        assert spark > 0 && gauge.indexOf("IMPORTANT_FOR_ACCESSIBILITY_NO", spark) > spark : "Spark announced";
        assert gauge.contains("RideModel.dialDescription(") && gauge.contains("RideModel.segmentColor(") : "Dial";
        assert !gauge.contains("Animator") : "Gauge animates";
        n++;

        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }

    private static String read(String path) throws IOException {
        return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
    }
}
