package local.gearlink;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Y-Connect bike login: code parsing, frame bytes and the private storage format. Pure Java. */
final class BikeLogin {
    private BikeLogin() {}
    static final int[] ORDER = {7,14,20,0,12,17,6,22,2,13,10,1,16,19,8,21,23,5,15,3,9,18,4,11};
    static final String ERR_FORMAT = "Enter the QR text or the 6-character passkey.";
    static final String ERR_OTHER_BIKE = "This QR code belongs to another bike.";
    static final String ERR_NO_UNIT = "This bike's Bluetooth name has no unit ID. Scan the QR code instead.";
    private static final Pattern PLAIN = Pattern.compile("[0-9A-F]{14}[0-9]{6}[0-9]{4}");
    private static final Pattern NAME = Pattern.compile("(?i)(?:YCCU|YSCCU)_([0-9A-F]{14})");
    private static final Pattern UNIT_LABEL = Pattern.compile("(?i)(?:^|[;,\\s])CCUID\\s*[:=]\\s*([0-9A-F]{14})(?=$|[;,\\s])");
    private static final Pattern KEY_LABEL = Pattern.compile("(?i)(?:^|[;,\\s])PASSKEY\\s*[:=]\\s*([A-Z0-9]{6})(?=$|[;,\\s])");
    private static final Pattern PAIR = Pattern.compile("([0-9A-Fa-f]{14})\\s*[,;\\s]\\s*([A-Za-z0-9]{6})");
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9]{6}");
    private static final Pattern STORE_LINE = Pattern.compile("([^,]+),([0-9A-F]{14}),([A-Za-z0-9]{6})");
    private static final Pattern PHONE = Pattern.compile("[0-9a-f]{32}");

    static final class Credentials {
        final String unitId, passkey;
        Credentials(String unitId, String passkey) { this.unitId = unitId; this.passkey = passkey; }
        @Override public boolean equals(Object o) {
            if (!(o instanceof Credentials)) return false;
            Credentials c = (Credentials) o;
            return unitId.equals(c.unitId) && passkey.equals(c.passkey);
        }
        @Override public int hashCode() { return Objects.hash(unitId, passkey); }
        @Override public String toString() { return "Credentials(" + shortUnit(unitId) + ")"; }
    }

    static final class Parsed {
        final Credentials credentials; final String error;
        Parsed(Credentials c, String e) { credentials = c; error = e; }
    }

    static String shortUnit(String unitId) {
        return "YCCU_" + unitId.substring(0, 4) + "\u2026" + unitId.substring(11);
    }

    static String unitFromName(String name) {
        if (name == null) return null;
        Matcher m = NAME.matcher(name.trim());
        return m.matches() ? m.group(1).toUpperCase(Locale.ROOT) : null;
    }

    static Credentials code(String text) {
        String s = text == null ? "" : text.trim();
        if (s.length() == 24) {
            String up = s.toUpperCase(Locale.ROOT);
            char[] p = new char[24];
            for (int i = 0; i < 24; i++) p[i] = up.charAt(ORDER[i]);
            String plain = new String(p);
            if (PLAIN.matcher(plain).matches())
                return new Credentials(plain.substring(0, 14), plain.substring(14, 20));
        }
        Matcher u = UNIT_LABEL.matcher(s), k = KEY_LABEL.matcher(s);
        if (u.find() && k.find())
            return new Credentials(u.group(1).toUpperCase(Locale.ROOT), s.substring(k.start(1), k.end(1)));
        Matcher m = PAIR.matcher(s);
        if (m.matches()) return new Credentials(m.group(1).toUpperCase(Locale.ROOT), m.group(2));
        return null;
    }

    static Parsed parse(String input, String bikeName) {
        String s = input == null ? "" : input.trim();
        String nameUnit = unitFromName(bikeName);
        Credentials c = code(s);
        if (c != null) {
            if (nameUnit != null && !nameUnit.equals(c.unitId)) return new Parsed(null, ERR_OTHER_BIKE);
            return new Parsed(c, null);
        }
        if (KEY.matcher(s).matches()) {
            if (nameUnit == null) return new Parsed(null, ERR_NO_UNIT);
            return new Parsed(new Credentials(nameUnit, s), null);
        }
        return new Parsed(null, ERR_FORMAT);
    }

    static byte[] frame(int type, int id, byte[] data, int counter) {
        byte[] out = new byte[data.length + 7];
        out[0] = (byte) type; out[1] = 1; out[2] = (byte) (id >> 8); out[3] = (byte) id;
        out[4] = (byte) data.length;
        System.arraycopy(data, 0, out, 5, data.length);
        out[5 + data.length] = (byte) counter;
        int sum = 0;
        for (int i = 0; i < out.length - 1; i++) sum += out[i] & 0xFF;
        out[out.length - 1] = (byte) ((256 - (sum & 0xFF)) & 0xFF);
        return out;
    }

    static byte[] loginFrame(Credentials c, String phoneId) {
        byte[] t = (c.unitId + c.passkey + phoneId).getBytes(StandardCharsets.US_ASCII);
        byte[] d = Arrays.copyOf(t, t.length + 1);
        d[t.length] = 1;
        return frame(0xAA, 0x7F00, d, 0);
    }

    static byte[] heartbeatA(long wallMs, TimeZone zone, int batteryPercent, int counter) {
        Calendar c = Calendar.getInstance(zone);
        c.setTimeInMillis(wallMs);
        int y = c.get(Calendar.YEAR);
        int b = batteryPercent < 0 ? 0 : Math.min(100, batteryPercent) * 2;
        byte[] d = {(byte) (y >> 8), (byte) y, (byte) (c.get(Calendar.MONTH) + 1),
            (byte) c.get(Calendar.DAY_OF_MONTH), (byte) c.get(Calendar.HOUR_OF_DAY),
            (byte) c.get(Calendar.MINUTE), (byte) c.get(Calendar.SECOND), (byte) b};
        return frame(0xA6, 0x058A, d, counter);
    }

    static byte[] heartbeatB(int counter) {
        return frame(0xA6, 0x058B, new byte[]{0, 0}, counter);
    }

    static String phoneId(List<String> lines, Random random) {
        if (lines != null && !lines.isEmpty()) {
            String f = lines.get(0).trim();
            if (PHONE.matcher(f).matches()) return f;
        }
        byte[] b = new byte[16];
        random.nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format(Locale.ROOT, "%02x", x & 0xFF));
        return sb.toString();
    }

    static final class Store {
        private final LinkedHashMap<String, Credentials> map = new LinkedHashMap<String, Credentials>();
        static Store parse(List<String> lines, Predicate<String> validMac) {
            Store s = new Store();
            for (String l : lines) {
                Matcher m = STORE_LINE.matcher(l.trim());
                if (m.matches() && validMac.test(m.group(1)))
                    s.map.put(m.group(1), new Credentials(m.group(2), m.group(3)));
            }
            return s;
        }
        Credentials get(String mac) { return map.get(mac); }
        void put(String mac, Credentials c) { map.put(mac, c); }
        boolean remove(String mac) { return map.remove(mac) != null; }
        List<String> lines() {
            List<String> out = new ArrayList<String>();
            for (Map.Entry<String, Credentials> e : map.entrySet())
                out.add(e.getKey() + "," + e.getValue().unitId + "," + e.getValue().passkey);
            return out;
        }
    }
}
