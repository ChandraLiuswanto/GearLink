package local.gearlink;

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
            AnalysisCheck::unsignedCounter,
            AnalysisCheck::insufficientDistance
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
}
