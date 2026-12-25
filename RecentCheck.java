package local.gearlink;

import java.util.*;

public class RecentCheck {
    static int n;
    static void eq(Object a, Object b) { if (!a.equals(b)) throw new AssertionError(a + " != " + b); n++; }
    public static void main(String[] x) {
        long t0 = System.nanoTime();
        Recent r = new Recent(new ArrayList<String>());
        r.subscription("A", false);
        eq(r.keys(), Arrays.asList());
        r.subscription("A", true);
        r.subscription("B", true);
        r.subscription("A", true);
        eq(r.keys(), Arrays.asList("A", "B"));
        r.keys().add("Z");
        eq(r.keys(), Arrays.asList("A", "B"));
        r.forget("A");
        eq(r.keys(), Arrays.asList("B"));
        List<String> in = new ArrayList<String>(Arrays.asList("A", "B", "A"));
        Recent d = new Recent(in);
        in.clear();
        eq(d.keys(), Arrays.asList("A", "B"));
        // Last-connected timestamps.
        Recent w = new Recent(new ArrayList<String>());
        eq(w.when("A"), -1L);
        w.subscription("A", true, 1000);
        eq(w.when("A"), 1000L);
        w.subscription("B", true, 2000);
        eq(w.lines(), Arrays.asList("B,2000", "A,1000"));
        w.subscription("X", false, 3000);
        eq(w.when("X"), -1L);
        eq(w.keys(), Arrays.asList("B", "A"));
        // The old two-argument form keeps the previous time and moves the key first.
        w.subscription("A", true);
        eq(w.keys(), Arrays.asList("A", "B"));
        eq(w.when("A"), 1000L);
        eq(w.lines(), Arrays.asList("A,1000", "B,2000"));
        w.forget("A");
        eq(w.when("A"), -1L);
        eq(w.lines(), Arrays.asList("B,2000"));
        // Keys without a time are written bare.
        eq(new Recent(Arrays.asList("K")).lines(), Arrays.asList("K"));
        // Parsing v0.5 (keys only) and v0.5.1 lines; invalid keys dropped, bad times kept as unknown.
        Recent p = Recent.parse(Arrays.asList("A", "B,5", "C,x", "bad", "A,9"), s -> !s.equals("bad"));
        eq(p.keys(), Arrays.asList("A", "B", "C"));
        eq(p.when("A"), -1L);
        eq(p.when("B"), 5L);
        eq(p.when("C"), -1L);
        eq(p.lines(), Arrays.asList("A", "B,5", "C"));
        Recent v5 = Recent.parse(Arrays.asList("AA:BB:CC:00:00:01", "AA:BB:CC:00:00:02"), s -> true);
        eq(v5.keys(), Arrays.asList("AA:BB:CC:00:00:01", "AA:BB:CC:00:00:02"));
        eq(v5.when("AA:BB:CC:00:00:02"), -1L);
        Recent junk = Recent.parse(Arrays.asList("", ",5", "D,-3", "E, 7"), s -> !s.isEmpty());
        eq(junk.keys(), Arrays.asList("D", "E"));
        eq(junk.when("D"), -1L);
        eq(junk.when("E"), -1L);
        System.out.println(n + " passed in " + String.format(Locale.ROOT, "%.3fs", (System.nanoTime() - t0) / 1e9));
    }
}
