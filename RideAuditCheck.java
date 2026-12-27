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

        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }

    private static String read(String path) throws IOException {
        return new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
    }
}
