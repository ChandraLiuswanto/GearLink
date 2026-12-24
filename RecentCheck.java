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
        System.out.println(n + " passed in " + String.format(Locale.ROOT, "%.3fs", (System.nanoTime() - t0) / 1e9));
    }
}
