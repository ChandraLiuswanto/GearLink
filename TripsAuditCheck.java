package local.gearlink;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

/** Static design-rule audit over TripsTab.java (split from UiAuditCheck in v0.7; owned by the Trips lane). */
public class TripsAuditCheck {
    private static int n;

    public static void main(String[] args) throws IOException {
        long start = System.nanoTime();
        assert new File("TripsTab.java").isFile() : "run from the source directory";

        String tab = read("TripsTab.java").replaceAll("\\s+", " ");
        String review = read("TripScreen.java");
        assert tab.contains("(busy || auto) && !host.notificationsAllowed()")
                && tab.contains("ui.banner(page, \"Notifications are off") : "notification banner covers manual and auto trips";
        n++;
        assert tab.contains("TripText.week(summaries,") && tab.contains("TripText.records(summaries, bike)")
                : "weekly distance uses all summaries; records use the current bike";
        n++;
        assert review.contains("setContentDescription(\"Chart reading\")") && review.contains("setContentDescription(\"Time cursor\")")
                : "reading selector and cursor have accessible labels";
        n++;
        assert tab.contains("ui.toggle(settings, \"Phone GPS\"") && tab.contains("host.gpsChoice(), !busy,")
                && tab.contains("Fixed while recording") : "Trip settings Phone GPS is fixed while recording, as on Ride";
        n++;
        assert !review.contains("Palette.MINT") && !review.contains("not encrypted") : "lime palette and export warning only on export";
        n++;

        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }

    private static String read(String path) throws IOException {
        return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
    }
}
