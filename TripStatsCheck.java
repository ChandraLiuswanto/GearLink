package local.gearlink;

import java.util.*;

public class TripStatsCheck {
    static int n = 0;
    static void ok(boolean c, String m) { n++; if (!c) throw new AssertionError(m); }
    static boolean near(double a, double b, double e) { return Math.abs(a - b) <= e; }
    static boolean nan(double v) { return Double.isNaN(v); }

    /** One sample's inputs with riding defaults; tests change only what they need. */
    static final class S {
        double speed = 40, fuel = 1, throttle = 20, battery = 14.2, temp = 70, intake = 35, ambient = 101.3,
            trim = 0, o2 = 0.5, inj = 2;
        int rpm = 4000, status = 2;
        S speed(double v) { speed = v; return this; }
        S fuel(double v) { fuel = v; return this; }
        S rpm(int v) { rpm = v; return this; }
        S throttle(double v) { throttle = v; return this; }
        S battery(double v) { battery = v; return this; }
        S temp(double v) { temp = v; return this; }
        S intake(double v) { intake = v; return this; }
        S ambient(double v) { ambient = v; return this; }
        S trim(double v) { trim = v; return this; }
        S status(int v) { status = v; return this; }
        S o2(double v) { o2 = v; return this; }
        S inj(double v) { inj = v; return this; }
        void to(TripStats t, long ms) {
            t.sample(ms, speed, fuel, rpm, throttle, battery, temp, intake, ambient, trim, status, o2, inj);
        }
    }
    static S s() { return new S(); }
    static S parked() { return s().speed(0).fuel(0).rpm(0).throttle(0).battery(12.6).temp(30); }
    /** Feeds samples every step ms over [from, to). */
    static void run(TripStats t, S x, long from, long to, long step) { for (long ms = from; ms < to; ms += step) x.to(t, ms); }

    public static void main(String[] a) {
        long start = System.nanoTime();

        // Empty trip.
        TripStats e = new TripStats();
        ok(e.fuelL() == 0 && e.distanceKm() == 0 && nan(e.tripEconomy()) && nan(e.coastShare()) && nan(e.idleShare())
            && nan(e.best060s()) && nan(e.restV()) && nan(e.minCrankV()) && e.crankDips().isEmpty()
            && nan(e.altitudeM()) && nan(e.fuelFlowCheck()) && nan(e.o2PerMin()), "empty");

        // Distance and fuel integrate; criterion 8: a 10 s gap adds nothing.
        TripStats t = new TripStats();
        run(t, s(), 0, 3601, 100);                         // 40 km/h · 1 L/h for 3.6 s
        double d0 = t.distanceKm(), f0 = t.fuelL();
        ok(near(d0, 40.0 * 3.6 / 3600, 1e-9), "distance " + d0);
        ok(near(f0, 1.0 * 3.6 / 3600, 1e-9), "fuel " + f0);
        s().to(t, 13600);                                  // 10 s gap
        ok(t.distanceKm() == d0 && t.fuelL() == f0, "gap adds nothing");
        s().to(t, 13700);
        ok(near(t.distanceKm(), d0 + 40.0 * 0.1 / 3600, 1e-12), "integrates after gap");
        s().to(t, 15700);                                  // exactly 2000 ms is not a gap
        ok(near(t.distanceKm(), d0 + 40.0 * 2.1 / 3600, 1e-12), "2000 ms integrates");
        double d1 = t.distanceKm();
        s().to(t, 15700); s().to(t, 15000);                // duplicate / older ignored
        ok(t.distanceKm() == d1, "non-monotonic ignored");
        ok(near(t.tripEconomy(), 40.0, 1e-9), "trip economy");
        ok(near(t.co2Kg(), t.fuelL() * 2.31, 1e-12), "co2 kg");

        // Zero distance: trip economy and coasting share NaN; idle share.
        TripStats z = new TripStats();
        run(z, s().speed(0).fuel(0.3).rpm(1500), 0, 10001, 100);
        ok(z.distanceKm() == 0 && nan(z.tripEconomy()) && nan(z.coastShare()), "zero distance");
        ok(near(z.idleShare(), 1.0, 1e-9), "all idle");
        run(z, s(), 10100, 20001, 100);
        ok(near(z.idleShare(), 0.5, 0.011), "half idle " + z.idleShare());

        // Coasting: share of distance with fuel 0 and speed > 5; hard throttle share of time.
        TripStats c = new TripStats();
        run(c, s(), 0, 10000, 100);
        run(c, s().fuel(0), 10000, 20000, 100);
        s().fuel(0).to(c, 20000);
        ok(near(c.coastShare(), 0.5, 0.011), "coast half " + c.coastShare());
        ok(nan(c.tripEconomy()) == false, "coast economy finite");
        TripStats h = new TripStats();
        for (int i = 0; i <= 100; i++) s().throttle(i < 10 ? i * 10 : 100).to(h, i * 100); // 100 %/s for 1 s, then steady
        ok(near(h.hardShare(), 0.1, 1e-9), "hard share " + h.hardShare());
        ok(h.maxThrottle() == 100, "max throttle");
        TripStats soft = new TripStats();
        for (int i = 0; i <= 100; i++) s().throttle(i * 0.4).to(soft, i * 100);           // 4 %/s
        ok(soft.hardShare() == 0, "no hard");

        // Criterion 9e: best 0–60 of 8.0 s; a stale gap in the run discards it.
        TripStats z6 = new TripStats();
        run(z6, s().speed(0), 0, 1001, 100);
        for (int i = 1; i <= 80; i++) s().speed(i * 0.75).to(z6, 1000 + i * 100);    // 60 at 9000 ms
        ok(near(z6.best060s(), 8.0, 1e-9), "0-60 8.0 s " + z6.best060s());
        run(z6, s().speed(0), 10000, 11001, 100);
        for (int i = 1; i <= 100; i++) s().speed(i * 0.6).to(z6, 11000 + i * 100);   // 10 s run
        ok(near(z6.best060s(), 8.0, 1e-9), "best kept");
        TripStats g6 = new TripStats();
        run(g6, s().speed(0), 0, 1001, 100);
        for (int i = 1; i <= 40; i++) s().speed(i * 0.75).to(g6, 1000 + i * 100);
        for (int i = 41; i <= 80; i++) s().speed(i * 0.75).to(g6, 1000 + i * 100 + 3000); // gap of 3.1 s
        ok(nan(g6.best060s()), "gap discards 0-60");
        ok(g6.maxSpeed() == 60 && g6.maxRpm() == 4000, "max speed rpm");

        // Criterion 9b and altitude: p0 = first fresh ambient; missing ambient → NaN.
        TripStats al = new TripStats();
        s().ambient(101.3).to(al, 0);
        ok(near(al.altitudeM(), 0, 1e-9), "altitude start 0");
        s().ambient(100.1).to(al, 100);
        ok(near(al.altitudeM(), 100.4, 1.0), "altitude +100 " + al.altitudeM());
        s().ambient(101.5).to(al, 200);
        ok(al.altitudeM() < 0 && near(al.altMax(), 100.4, 1.0) && al.altMin() < 0, "alt range");
        TripStats na = new TripStats();
        s().ambient(Double.NaN).to(na, 0);
        s().ambient(101.3).to(na, 100);
        s().ambient(100.1).to(na, 200);
        ok(nan(na.altitudeM()) && nan(na.altMin()) && nan(na.altMax()), "missing ambient at start");
        TripStats n0 = new TripStats();
        s().ambient(0).to(n0, 0); s().ambient(100.1).to(n0, 100);
        ok(nan(n0.altitudeM()), "ambient 0 at start");

        // Warm-up time; NaN if trip started warm.
        TripStats wu = new TripStats();
        for (int i = 0; i <= 300; i++) s().temp(30 + i * 0.1).to(wu, i * 1000);   // 60 at 300 s
        ok(near(wu.warmAfterS(), 300, 1e-9) || near(wu.warmAfterS(), 301, 1e-9), "warm after " + wu.warmAfterS());
        TripStats ws = new TripStats();
        run(ws, s().temp(65), 0, 1000, 100);
        ok(nan(ws.warmAfterS()), "started warm");
        TripStats wc = new TripStats();
        run(wc, s().temp(30), 0, 1000, 100);
        ok(nan(wc.warmAfterS()), "never warm");

        // Live accel and smoothness come from the trip's window.
        TripStats ac = new TripStats();
        for (int i = 0; i <= 10; i++) s().speed(i * 2).to(ac, i * 100);
        ok(near(ac.accel(), 20, 1e-9) && near(ac.smoothness(), 100, 1e-9), "trip accel/smoothness");

        // Criterion 9g: resting voltage after 3 s steady at rpm 0, not after the engine has run.
        TripStats rv = new TripStats();
        run(rv, parked().battery(12.60), 0, 2000, 100);
        run(rv, parked().battery(12.64), 2000, 2900, 100);
        ok(nan(rv.restV()), "under 3 s");
        run(rv, parked().battery(12.62), 2900, 3100, 100);
        ok(near(rv.restV(), 12.6, 0.05), "rest after 3 s " + rv.restV());
        double r0 = rv.restV();
        run(rv, parked().battery(12.2), 3100, 8000, 100);
        ok(rv.restV() == r0, "recorded once");
        // Once per connection: a trip started after the engine ran on this link gets no rest V; a reconnect allows one.
        TripStats perLink = new TripStats();
        perLink.connected(true);
        run(perLink, parked().battery(12.6), 0, 4000, 100);
        ok(nan(perLink.restV()), "no rest V after the engine ran on this connection");
        perLink.connected(false);
        run(perLink, parked().battery(12.5), 4000, 8000, 100);
        ok(near(perLink.restV(), 12.5, 1e-9), "rest V on the next connection " + perLink.restV());
        TripStats rode = new TripStats();
        run(rode, s().speed(0).rpm(1500).battery(14.0), 0, 1000, 100);
        run(rode, parked().battery(12.6), 1000, 5000, 100);
        ok(nan(rode.restV()), "engine ran in trip");
        rode.connected(false);
        run(rode, parked().battery(12.4), 5000, 9000, 100);
        ok(near(rode.restV(), 12.4, 1e-9), "reconnect after a ride allows rest V");
        perLink.connected(false);
        run(perLink, parked().battery(12.0), 8000, 12000, 100);
        ok(near(perLink.restV(), 12.5, 1e-9), "recorded once per trip");
        TripStats jump = new TripStats();
        run(jump, parked().battery(12.6), 0, 2000, 100);
        run(jump, parked().battery(12.7), 2000, 4500, 100);              // jump resets the steady run
        ok(nan(jump.restV()), "jump resets");
        run(jump, parked().battery(12.7), 4500, 5100, 100);
        ok(near(jump.restV(), 12.7, 1e-9), "steady after jump");
        TripStats ran = new TripStats();
        run(ran, parked(), 0, 1000, 100);
        run(ran, s().rpm(1500).speed(0), 1000, 2000, 100);
        run(ran, parked(), 2000, 8000, 100);
        ok(nan(ran.restV()), "not after engine ran");
        TripStats zb = new TripStats();
        run(zb, parked().battery(12.6), 0, 1500, 100);
        parked().battery(0).to(zb, 1500);                                // 0.00 V ignored
        run(zb, parked().battery(12.6), 1600, 3100, 100);
        ok(near(zb.restV(), 12.6, 1e-9), "battery 0 ignored for rest");

        // Criterion 9h: crank dip 9.4 V flagged, 10.2 V not; battery 0 ignored; stale window not recorded.
        TripStats cr = new TripStats();
        run(cr, parked(), 0, 5000, 100);
        parked().battery(9.4).to(cr, 5000);                              // dip before rpm leaves 0
        parked().battery(0).to(cr, 5100);                                // 0.00 V ignored
        run(cr, s().speed(0).rpm(1500).battery(11.8), 5200, 8300, 100);
        run(cr, s().speed(0).rpm(1500).battery(14.2), 8300, 9000, 100);
        ok(cr.crankDips().size() == 1 && near(cr.crankDips().get(0), 9.4, 1e-9), "dip 9.4 " + cr.crankDips());
        ok(TripStats.weak(cr.crankDips().get(0)) && !TripStats.weak(10.2), "weak flag");
        ok(near(cr.minCrankV(), 9.4, 1e-9), "min crank");
        run(cr, parked(), 9000, 15000, 100);                             // second start dips to 10.2
        run(cr, s().speed(0).rpm(1500).battery(10.2), 15000, 15300, 100);
        run(cr, s().speed(0).rpm(1500).battery(14.0), 15300, 19000, 100);
        ok(cr.crankDips().size() == 2 && near(cr.crankDips().get(1), 10.2, 1e-9) && !TripStats.weak(10.2), "dip 10.2");
        ok(near(cr.minCrankV(), 9.4, 1e-9), "min of dips");
        TripStats late = new TripStats();
        run(late, parked(), 0, 5000, 100);
        run(late, s().speed(0).rpm(1500).battery(14.0), 5000, 8100, 100);
        run(late, s().speed(0).rpm(1500).battery(9.0), 8100, 8200, 100); // after 3 s window
        run(late, s().speed(0).rpm(1500).battery(14.0), 8200, 9000, 100);
        ok(late.crankDips().size() == 1 && near(late.crankDips().get(0), 12.6, 1e-9), "window ends 3 s after " + late.crankDips());
        TripStats stale = new TripStats();
        run(stale, parked(), 0, 2000, 100);
        run(stale, parked(), 4500, 5000, 100);                           // gap just before the start
        run(stale, s().speed(0).rpm(1500).battery(9.0), 5000, 9000, 100);
        ok(stale.crankDips().isEmpty(), "stale window not recorded");
        TripStats midGap = new TripStats();
        run(midGap, parked(), 0, 5000, 100);
        run(midGap, s().speed(0).rpm(1500).battery(10), 5000, 6000, 100);
        run(midGap, s().speed(0).rpm(1500).battery(14), 8500, 10000, 100);
        ok(midGap.crankDips().isEmpty(), "gap inside window not recorded");
        TripStats already = new TripStats();
        run(already, s().speed(0).rpm(1500).battery(10), 0, 4000, 100);
        ok(already.crankDips().isEmpty(), "engine already running: no dip");

        // Charging voltage: mean battery with rpm ≥ 3000, battery 0 ignored.
        TripStats cv = new TripStats();
        run(cv, s().rpm(2999).battery(13.0), 0, 1000, 100);
        ok(nan(cv.chargingV()), "never 3000");
        run(cv, s().rpm(3000).battery(14.0), 1000, 2000, 100);
        run(cv, s().rpm(5000).battery(14.4), 2000, 3000, 100);
        s().rpm(5000).battery(0).to(cv, 3000);
        ok(near(cv.chargingV(), 14.2, 1e-9), "charging mean " + cv.chargingV());

        // Criterion 9l: long trim warm in closed loop.
        TripStats lt = new TripStats();
        run(lt, s().trim(-2), 0, 5000, 100);
        run(lt, s().trim(15).temp(50), 5000, 6000, 100);                 // cold excluded
        run(lt, s().trim(15).status(1), 6000, 7000, 100);                // open loop excluded
        ok(near(lt.longTrimWarm(), -2.0, 1e-9), "long trim -2 " + lt.longTrimWarm());
        ok(!TripStats.trimFlag(-2.0) && TripStats.trimFlag(11) && TripStats.trimFlag(-11) && !TripStats.trimFlag(10), "trim flag");
        TripStats ltc = new TripStats();
        run(ltc, s().temp(40), 0, 1000, 100);
        ok(nan(ltc.longTrimWarm()), "no warm samples");
        TripStats olp = new TripStats();
        run(olp, s().status(1), 0, 1000, 100);
        ok(nan(olp.longTrimWarm()) && nan(olp.o2PerMin()), "no closed loop");

        // Criterion 9m: idle stability NaN under 30 s, std otherwise.
        TripStats id = new TripStats();
        S idle = s().speed(0).throttle(0).fuel(0.2).temp(70);
        for (int i = 0; i < 290; i++) idle.rpm(i % 2 == 0 ? 1400 : 1500).to(id, i * 100);
        ok(nan(id.idleStdRpm()), "under 30 s");
        for (int i = 290; i <= 400; i++) idle.rpm(i % 2 == 0 ? 1400 : 1500).to(id, i * 100);
        ok(near(id.idleStdRpm(), 50, 0.5), "idle std " + id.idleStdRpm());
        TripStats idc = new TripStats();
        for (int i = 0; i <= 400; i++) s().speed(0).throttle(0).temp(50).rpm(1400 + (i % 2) * 100).to(idc, i * 100);
        ok(nan(idc.idleStdRpm()), "cold idle excluded");

        // Criterion 9n: heat soak.
        TripStats hs = new TripStats();
        run(hs, s().speed(0).rpm(1500).intake(55), 0, 5000, 100);       // stopped, hot 5 s
        run(hs, s().intake(40), 5000, 10000, 100);                      // moving
        s().intake(40).to(hs, 10000);
        ok(hs.peakIntakeC() == 55, "peak intake");
        ok(near(hs.hotIntakeS(), 5.0, 1e-9), "hot seconds " + hs.hotIntakeS());
        ok(near(hs.intakeStoppedC(), 55, 1e-9) && near(hs.intakeMovingC(), 40, 1e-9), "stopped vs moving");

        // Criterion 9o: O₂ crossings per minute, closed loop only.
        TripStats o = new TripStats();
        for (int i = 0; i <= 600; i++) s().o2(i % 10 < 5 ? 0.2 : 0.7).to(o, i * 100);   // 60 s, cross every 0.5 s
        ok(near(o.o2PerMin(), 120, 1e-9), "o2 per min " + o.o2PerMin());
        for (int i = 601; i <= 1200; i++) s().status(1).o2(i % 2 == 0 ? 0.2 : 0.7).to(o, i * 100);
        ok(near(o.o2PerMin(), 120, 1e-9), "open loop not counted " + o.o2PerMin());

        // Fuel-flow check.
        TripStats ff = new TripStats();
        run(ff, s().inj(2).rpm(3000).fuel(1.5), 0, 1000, 100);
        ok(near(ff.fuelFlowCheck(), 2.0 * 3000 / 2 / 1.5, 1e-9), "fuel-flow check");
        TripStats ff0 = new TripStats();
        run(ff0, s().fuel(0), 0, 1000, 100);
        ok(nan(ff0.fuelFlowCheck()), "fuel-flow check fuel 0");

        // Summary save/parse round trip, including NaN fields.
        TripStats.Summary sm = cr.summary(1766800000000L, true, 19000);
        ok(sm.startUtc == 1766800000000L && sm.auto && near(sm.minutes, 19000 / 60000.0, 1e-12), "summary basics");
        ok(sm.km == 0 && nan(sm.best060) && nan(sm.kmL) && near(sm.minCrankV, 9.4, 1e-9), "summary values");
        TripStats.Summary p = TripStats.Summary.parse(sm.save());
        ok(p != null && p.save().equals(sm.save()), "round trip");
        ok(p.startUtc == sm.startUtc && p.auto && nan(p.best060) && p.crankDips.equals(sm.crankDips)
            && p.crankDips.size() == 2 && Double.doubleToLongBits(p.km) == Double.doubleToLongBits(sm.km), "parsed fields");
        ok(p.bike == null && !sm.save().contains("bike="), "no bike means unknown");
        sm.bike = "AA:BB:CC:DD:EE:FF";
        TripStats.Summary pb = TripStats.Summary.parse(sm.save());
        ok(sm.save().contains("bike=AA:BB:CC:DD:EE:FF\n") && pb != null && "AA:BB:CC:DD:EE:FF".equals(pb.bike)
            && pb.save().equals(sm.save()), "bike round trip");
        TripStats.Summary es = new TripStats().summary(5L, false, 0);
        TripStats.Summary ep = TripStats.Summary.parse(es.save());
        ok(ep != null && !ep.auto && ep.startUtc == 5 && nan(ep.kmL) && nan(ep.restV) && nan(ep.coastShare)
            && ep.crankDips.isEmpty() && ep.save().equals(es.save()), "NaN round trip");
        ok(TripStats.Summary.parse(null) == null && TripStats.Summary.parse("") == null
            && TripStats.Summary.parse("garbage\n\u0000") == null, "bad text");
        TripStats.Summary bad = TripStats.Summary.parse("start=7\nkm=oops\nnope=1\n");
        ok(bad != null && bad.startUtc == 7 && nan(bad.km) && nan(bad.maxRpm), "bad values NaN");

        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }
}
