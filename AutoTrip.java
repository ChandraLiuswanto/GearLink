package local.gearlink;

final class AutoTrip {
    static final double DISCARD_KM = 0.5;

    static boolean parse(String text) { return text == null || !text.trim().equals("off"); }
    static String save(boolean on) { return on ? "on\n" : "off\n"; }
    static boolean keep(boolean auto, double distanceKm) { return !auto || distanceKm >= DISCARD_KM; }

    static final class Arm {
        private boolean stopped;
        boolean shouldStart(boolean enabled, boolean recording, boolean telemetry) {
            return enabled && !recording && telemetry && !stopped;
        }
        void manualStop() { stopped = true; }
        void connected() { stopped = false; }
    }
}
