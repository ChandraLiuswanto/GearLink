package local.gearlink;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

final class AnalysisCheck {
    public static void main(String[] args) {
        long start = System.nanoTime();
        Runnable[] cases = {
            AnalysisCheck::calibration,
            AnalysisCheck::liveFields,
            AnalysisCheck::malformedSamples,
            AnalysisCheck::distanceWithStops,
            AnalysisCheck::zeroDropout,
            AnalysisCheck::counterReset,
            AnalysisCheck::equalCounters,
            AnalysisCheck::sameMillisecondCounters,
            AnalysisCheck::unsignedCounter,
            AnalysisCheck::insufficientDistance,
            AnalysisCheck::gpsFixes,
            AnalysisCheck::gpsAvailability,
            AnalysisCheck::rpmTransitions,
            AnalysisCheck::tickGap,
            AnalysisCheck::packetGap,
            AnalysisCheck::initialSilence,
            AnalysisCheck::gapBeforeGpsEdge,
            AnalysisCheck::missingRpm,
            AnalysisCheck::sparseRpm,
            AnalysisCheck::gapBoundary
        };
        for (Runnable test : cases) test.run();
        System.out.printf(Locale.ROOT,"%d passed in %.3fs%n",cases.length,(System.nanoTime()-start)/1e9);
    }

    private static void calibration() {
        assert TripAnalysis.calibrated(0) == 0;
        assert TripAnalysis.calibrated(177) == 100;
        assert TripAnalysis.calibrated(255) == 100;
        assert TripAnalysis.calibrated(150) == 15000.0 / 177;
    }

    private static byte[] live(int rpm, int speed, int voltage, int throttle) {
        byte[] data = new byte[33];
        data[0] = (byte) (rpm >>> 8);
        data[1] = (byte) rpm;
        data[2] = (byte) speed;
        data[6] = (byte) voltage;
        data[8] = (byte) throttle;
        return data;
    }

    private static void liveFields() {
        double[] sample = TripAnalysis.sample(live(15000, 255, 192, 177));
        assert sample.length == 5;
        assert sample[0] == 15000;
        assert sample[1] == 255;
        assert sample[2] == 177 * 125.0 / 256;
        assert sample[3] == 192 * 18.75 / 256;
        assert sample[4] == 100;
        for (double value : TripAnalysis.sample(live(0, 0, 0, 0))) assert value == 0;
    }

    private static void malformedSamples() {
        for (double value : TripAnalysis.sample(new byte[32])) assert Double.isNaN(value);
        for (double value : TripAnalysis.sample(null)) assert Double.isNaN(value);
        double[] sample = TripAnalysis.sample(live(15001, 20, 192, 32));
        assert Double.isNaN(sample[0]);
        assert sample[1] == 20 && sample[3] == 192 * 18.75 / 256;
    }

    private static void counter(TripAnalysis analysis, long ms, long tenths) {
        analysis.ecu(ms, 0x0048, new byte[] {(byte) (tenths >>> 24), (byte) (tenths >>> 16),
            (byte) (tenths >>> 8), (byte) tenths});
    }

    private static void distanceWithStops() {
        TripAnalysis analysis = new TripAnalysis();
        counter(analysis, 100, 30);
        analysis.ecu(200, 1, live(1200, 20, 192, 40));
        analysis.ecu(300, 1, live(0, 0, 192, 0));
        counter(analysis, 1000, 40);
        assert analysis.distanceKm() == 1;
        assert analysis.averageKmh(3_600_000) == 1;
        assert Double.isNaN(analysis.averageKmh(0));
        assert Double.isNaN(analysis.averageKmh(-1));
        assert !analysis.dropout();
    }

    private static void zeroDropout() {
        TripAnalysis analysis = new TripAnalysis();
        counter(analysis, 0, 0);
        counter(analysis, 1, 315);
        counter(analysis, 2, 0);
        assert analysis.dropout();
        assert Double.isNaN(analysis.distanceKm());
        counter(analysis, 3, 317);
        counter(analysis, 4, 0);
        assert analysis.distanceKm() == 0.2;
    }

    private static void counterReset() {
        TripAnalysis analysis = new TripAnalysis();
        counter(analysis, 0, 315);
        counter(analysis, 1, 320);
        counter(analysis, 2, 319);
        counter(analysis, 3, 322);
        assert Double.isNaN(analysis.distanceKm());
        assert Double.isNaN(analysis.averageKmh(10_000));
    }

    private static void equalCounters() {
        TripAnalysis analysis = new TripAnalysis();
        counter(analysis, 0, 315);
        counter(analysis, 10_000, 315);
        assert analysis.distanceKm() == 0;
        assert analysis.averageKmh(10_000) == 0;
    }

    private static void sameMillisecondCounters() {
        TripAnalysis analysis = new TripAnalysis();
        // Multiple ECU records may share a receipt timestamp; their row order still matters.
        counter(analysis, 100, 315);
        counter(analysis, 100, 317);
        assert analysis.distanceKm() == 0.2;
        counter(analysis, 100, 316);
        counter(analysis, 101, 318);
        assert Double.isNaN(analysis.distanceKm());
    }

    private static void unsignedCounter() {
        TripAnalysis analysis = new TripAnalysis();
        counter(analysis, 0, 0x7fff_ffffL);
        counter(analysis, 1, 0xffff_ffffL);
        assert analysis.distanceKm() == 0x8000_0000L / 10.0;
    }

    private static void insufficientDistance() {
        TripAnalysis analysis = new TripAnalysis();
        assert Double.isNaN(analysis.distanceKm());
        counter(analysis, 0, 315);
        analysis.ecu(1, 0xff67, new byte[] {0, 0, 1, 80});
        analysis.ecu(2, 0x0048, new byte[] {1, 1, 1});
        assert Double.isNaN(analysis.distanceKm());
        assert Double.isNaN(analysis.averageKmh(100));
        assert !analysis.dropout();
    }

    private static void gpsFixes() {
        TripAnalysis analysis = new TripAnalysis();
        assert !analysis.fix(-1, 1, 2, 8, null);
        assert !analysis.fix(1000, Double.NaN, 2, 8, null);
        assert !analysis.fix(1000, 91, 2, 8, null);
        assert !analysis.fix(1000, 1, -181, 8, null);
        assert !analysis.fix(1000, 1, Double.POSITIVE_INFINITY, 8, null);
        assert !analysis.fix(1000, 1, 2, -0.1, null);
        assert !analysis.fix(1000, 1, 2, Double.NaN, null);
        assert !analysis.fix(1000, 1, 2, 8, Double.POSITIVE_INFINITY);
        assert !analysis.fix(1000, 1, 2, 8, -2.0);
        assert analysis.fix(0, 1, 2, 8, null);
        assert analysis.fix(1000, 1, 2, 8, null);
        assert !analysis.fix(1000, 3, 4, 8, 5.0);
        assert !analysis.fix(999, 1, 2, 8, 5.0);
        assert analysis.fix(1001, 1, 2, 8, 0.0);
        assert analysis.fix(1002, -90, 180, 0, 1.5);
    }

    private static List<String> events(TripAnalysis analysis) {
        List<String> emitted = new ArrayList<>();
        analysis.events = (ms, line) -> {
            assert line.startsWith(ms + ",");
            emitted.add(line);
        };
        return emitted;
    }

    private static void gpsAvailability() {
        TripAnalysis analysis = new TripAnalysis();
        List<String> emitted = events(analysis);
        analysis.gpsAvailable(-1, true);
        analysis.gpsAvailable(0, false);
        analysis.gpsAvailable(1000, false);
        analysis.gpsAvailable(1500, true);
        analysis.gpsAvailable(1400, false);
        analysis.ecu(1750, 0xfffe, new byte[] {1});
        analysis.gpsAvailable(2000, true);
        analysis.gpsAvailable(2500, false);
        assert emitted.equals(Arrays.asList("0,gps_unavailable,,\n", "1500,gps_available,,\n",
            "2500,gps_unavailable,,\n")) : emitted;
    }

    private static void rpmTransitions() {
        TripAnalysis analysis = new TripAnalysis();
        List<String> emitted = events(analysis);
        analysis.ecu(0, 1, live(1200, 10, 128, 0));
        analysis.ecu(50, 1, live(900, 3, 128, 0));
        analysis.ecu(100, 1, live(0, 0, 128, 0));
        analysis.ecu(150, 1, live(0, 0, 128, 0));
        analysis.ecu(200, 1, live(1000, 6, 192, 0));
        assert emitted.equals(Arrays.asList("100,rpm_zero,0,9.375\n", "200,rpm_positive,6,14.0625\n")) : emitted;
    }

    private static void tickGap() {
        TripAnalysis analysis = new TripAnalysis();
        List<String> emitted = events(analysis);
        analysis.ecu(10, 1, live(1200, 0, 128, 0));
        analysis.tick(2009);
        assert emitted.isEmpty();
        analysis.tick(2010);
        analysis.tick(3000);
        analysis.ecu(3010, 1, live(0, 0, 128, 0));
        analysis.tick(5010);
        assert emitted.equals(Arrays.asList("2010,signal_gap,,\n", "5010,signal_gap,,\n")) : emitted;
    }

    private static void packetGap() {
        TripAnalysis analysis = new TripAnalysis();
        List<String> emitted = events(analysis);
        analysis.ecu(0, 1, live(1200, 0, 128, 0));
        analysis.ecu(2000, 1, live(0, 0, 128, 0));
        analysis.ecu(3999, 1, live(1200, 0, 128, 0));
        assert emitted.equals(Arrays.asList("2000,signal_gap,,\n", "3999,rpm_positive,0,9.375\n")) : emitted;
    }

    private static void initialSilence() {
        TripAnalysis analysis = new TripAnalysis();
        List<String> emitted = events(analysis);
        analysis.tick(1999);
        assert emitted.isEmpty();
        analysis.tick(2000);
        analysis.ecu(4000, 1, live(0, 0, 128, 0));
        assert emitted.equals(Arrays.asList("2000,signal_gap,,\n")) : emitted;
    }

    private static void gapBeforeGpsEdge() {
        TripAnalysis analysis = new TripAnalysis();
        List<String> emitted = events(analysis);
        analysis.ecu(0, 1, live(1200, 0, 128, 0));
        analysis.gpsAvailable(1000, true);
        analysis.gpsAvailable(2100, false);
        analysis.tick(2200);
        assert emitted.equals(Arrays.asList("1000,gps_available,,\n", "2000,signal_gap,,\n",
            "2100,gps_unavailable,,\n")) : emitted;
    }

    private static void missingRpm() {
        TripAnalysis analysis = new TripAnalysis();
        List<String> emitted = events(analysis);
        analysis.ecu(0, 1, live(1200, 0, 128, 0));
        analysis.ecu(100, 1, live(15001, 0, 128, 0));
        analysis.ecu(200, 1, live(0, 0, 128, 0));
        analysis.ecu(300, 1, new byte[32]);
        analysis.ecu(400, 1, live(1200, 0, 128, 0));
        assert emitted.isEmpty() : emitted;
    }

    private static void sparseRpm() {
        TripAnalysis analysis = new TripAnalysis();
        List<String> emitted = events(analysis);
        analysis.ecu(0, 1, live(1200, 0, 128, 0));
        counter(analysis, 1000, 315);
        analysis.ecu(1500, 0xfffe, new byte[] {1});
        analysis.ecu(2000, 1, live(0, 0, 128, 0));
        assert emitted.isEmpty() : emitted;
    }

    private static void gapBoundary() {
        assert !TripAnalysis.gap(-1, 2000);
        assert !TripAnalysis.gap(10, 9);
        assert !TripAnalysis.gap(10, 2009);
        assert TripAnalysis.gap(10, 2010);
        assert TripAnalysis.gap(Long.MAX_VALUE - 2000, Long.MAX_VALUE);
    }
}
