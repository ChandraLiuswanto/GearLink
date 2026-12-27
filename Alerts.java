package local.gearlink;

import java.util.*;

final class Alerts {
    enum Kind { HIGH_VOLTAGE, NOT_CHARGING, FI_CODE }
    static final class State { Kind kind; String message; String code; }
    static final long HOLD = 10000;
    Kind reg; // active regulator alert
    Kind cand; long candSince = -1; // pending raise
    long okSince = -1; // pending clear
    String fiActive; int prevCount = -1;
    static final long MAX_GAP = 2000; // a longer gap between samples restarts the hold timers
    long lastMs = -1;

    List<String> feed(long ms, double battery, int rpm, String fiCode, int fiCount, boolean fresh) {
        List<String> ev = new ArrayList<>();
        if (!fresh) { cand = null; okSince = -1; lastMs = -1; return ev; }
        if (lastMs < 0 || ms - lastMs > MAX_GAP || ms < lastMs) { cand = null; okSince = -1; }
        lastMs = ms;
        if (battery > 0) {
            Kind now = battery > 15.0 ? Kind.HIGH_VOLTAGE : (battery < 13.0 && rpm >= 3000 ? Kind.NOT_CHARGING : null);
            if (now != null) {
                okSince = -1;
                if (reg == now) { cand = null; }
                else {
                    if (cand != now) { cand = now; candSince = ms; }
                    if (ms - candSince >= HOLD) {
                        if (reg != null) ev.add("regulator_clear");
                        reg = now; cand = null;
                        ev.add(now == Kind.HIGH_VOLTAGE ? "regulator_high" : "regulator_low");
                    }
                }
            } else {
                cand = null;
                if (reg != null) {
                    if (okSince < 0) okSince = ms;
                    if (ms - okSince >= HOLD) { reg = null; okSince = -1; ev.add("regulator_clear"); }
                }
            }
        }
        boolean rose = prevCount >= 0 && fiCount > prevCount;
        if (fiCode != null) {
            if (fiCode.equals("0000")) { fiActive = null; if (rose) ev.add("fi_code"); }
            else if (fiActive == null || !fiActive.equals(fiCode) || rose) { fiActive = fiCode; ev.add("fi_code"); }
        }
        if (fiCount >= 0) prevCount = fiCount;
        return ev;
    }
    List<State> active() {
        List<State> out = new ArrayList<>();
        if (reg != null) {
            State s = new State(); s.kind = reg;
            s.message = reg == Kind.HIGH_VOLTAGE ? "Charging voltage high" : "Battery not charging";
            out.add(s);
        }
        if (fiActive != null) {
            State s = new State(); s.kind = Kind.FI_CODE; s.code = fiActive; s.message = "FI code " + fiActive;
            out.add(s);
        }
        return out;
    }
}
