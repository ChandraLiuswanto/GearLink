package local.gearlink;

import java.util.ArrayList;
import java.util.List;

public class Recent {
    private final List<String> keys = new ArrayList<String>();

    public Recent(List<String> keys) {
        for (String k : keys) if (k != null && !this.keys.contains(k)) this.keys.add(k);
    }

    public List<String> keys() { return new ArrayList<String>(keys); }

    public void subscription(String key, boolean success) {
        if (!success || key == null) return;
        keys.remove(key);
        keys.add(0, key);
    }

    public void forget(String key) { keys.remove(key); }
}
