package local.gearlink;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** Remembered bikes, most recent first, each with the wall-clock time of its last subscription when known. */
public class Recent {
    private final List<String> keys = new ArrayList<String>();
    private final Map<String, Long> when = new HashMap<String, Long>();

    public Recent(List<String> keys) {
        for (String k : keys) if (k != null && !this.keys.contains(k)) this.keys.add(k);
    }

    public List<String> keys() { return new ArrayList<String>(keys); }

    public void subscription(String key, boolean success) {
        if (!success || key == null) return;
        keys.remove(key);
        keys.add(0, key);
    }

    /** As {@link #subscription(String, boolean)}, and remembers {@code wallMs} as the last connection. */
    public void subscription(String key, boolean success, long wallMs) {
        if (!success || key == null) return;
        subscription(key, true);
        when.put(key, wallMs);
    }

    /** Wall-clock ms of the last successful subscription, or -1 when unknown. */
    public long when(String key) {
        Long t = when.get(key);
        return t == null ? -1 : t;
    }

    public void forget(String key) {
        keys.remove(key);
        when.remove(key);
    }

    /** File lines, most recent first: "KEY" or "KEY,wallMs". */
    public List<String> lines() {
        List<String> out = new ArrayList<String>();
        for (String k : keys) {
            Long t = when.get(k);
            out.add(t == null ? k : k + "," + t);
        }
        return out;
    }

    /**
     * Reads v0.5 (key only) and v0.5.1 (key,ms) lines. Keys failing {@code valid} are dropped; a bad
     * time keeps the key without a time; the first of duplicate keys wins.
     */
    public static Recent parse(List<String> lines, Predicate<String> valid) {
        Recent r = new Recent(new ArrayList<String>());
        if (lines == null) return r;
        for (String line : lines) {
            if (line == null) continue;
            int comma = line.indexOf(',');
            String key = comma < 0 ? line : line.substring(0, comma);
            if (key.isEmpty() || !valid.test(key) || r.keys.contains(key)) continue;
            r.keys.add(key);
            if (comma < 0) continue;
            try {
                long t = Long.parseLong(line.substring(comma + 1));
                if (t >= 0) r.when.put(key, t);
            } catch (NumberFormatException ignored) {
                // Keep the key without a time.
            }
        }
        return r;
    }
}
