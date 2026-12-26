package local.gearlink;

import java.util.*;

public class BikeLoginCheck {
    static int n;
    static void ok(boolean b, String m) { if (!b) throw new AssertionError(m); n++; }
    static void eq(Object a, Object b) { if (!Objects.equals(a, b)) throw new AssertionError(a + " != " + b); n++; }
    static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02X ", x & 0xFF));
        return s.toString().trim();
    }
    static final String U = "0A1B2C3D4E5F60", QR = "BF46943017502EA56C8012D3", NM = "YCCU_" + U;
    static void good(String in, String name, String unit, String key) {
        BikeLogin.Parsed p = BikeLogin.parse(in, name);
        ok(p.credentials != null, "parse " + in + " " + p.error);
        eq(p.credentials.unitId, unit); eq(p.credentials.passkey, key); eq(p.error, null);
    }
    static void bad(String in, String name, String err) {
        BikeLogin.Parsed p = BikeLogin.parse(in, name);
        eq(p.credentials, null); eq(p.error, err);
    }
    public static void main(String[] x) {
        long t0 = System.nanoTime();
        good(QR, NM, U, "123456");
        good(QR.toLowerCase(), NM, U, "123456");
        good("  " + QR + "\n", NM, U, "123456");
        good(QR, null, U, "123456");
        bad(QR.substring(1), NM, BikeLogin.ERR_FORMAT);
        bad("ZZZZZZZZZZZZZZZZZZZZZZZZ", NM, BikeLogin.ERR_FORMAT);
        bad("GGGGGGGGGGGGGGGGGGGGGGGG", NM, BikeLogin.ERR_FORMAT);
        good("CCUID:0A1B2C3D4E5F60;PASSKEY:aB3x9Q;VIN:MH3XX0000XX000000", null, U, "aB3x9Q");
        good("ccuid:0A1B2C3D4E5F60;passkey:aB3x9Q", null, U, "aB3x9Q");
        good("PASSKEY:aB3x9Q;CCUID:0A1B2C3D4E5F60", null, U, "aB3x9Q");
        good("0A1B2C3D4E5F60,aB3x9Q", null, U, "aB3x9Q");
        good("0a1b2c3d4e5f60; aB3x9Q", null, U, "aB3x9Q");
        good("0A1B2C3D4E5F60 aB3x9Q", null, U, "aB3x9Q");
        good("0A1B2C3D4E5F60 ,  aB3x9Q", null, U, "aB3x9Q");
        good("654321", NM, U, "654321");
        good("654321", "YSCCU_0a1b2c3d4e5f60", U, "654321");
        bad("654321", "My bike", BikeLogin.ERR_NO_UNIT);
        bad("654321", null, BikeLogin.ERR_NO_UNIT);
        bad("12345", NM, BikeLogin.ERR_FORMAT);
        bad("", NM, BikeLogin.ERR_FORMAT);
        bad(null, NM, BikeLogin.ERR_FORMAT);
        bad(QR, "YCCU_FFFFFFFFFFFFF1", BikeLogin.ERR_OTHER_BIKE);
        bad("CCUID:0A1B2C3D4E5F60;PASSKEY:aB3x9Q", "YCCU_FFFFFFFFFFFFF1", BikeLogin.ERR_OTHER_BIKE);
        good(QR, "My bike", U, "123456");
        ok(BikeLogin.code(QR) != null, "code qr");
        eq(BikeLogin.code("654321"), null);
        eq(BikeLogin.code("https://example.com"), null);
        eq(BikeLogin.unitFromName("YCCU_0a1b2c3d4e5f60"), U);
        eq(BikeLogin.unitFromName("YCCU_0A1B"), null);
        eq(BikeLogin.unitFromName("XYCCU_" + U), null);
        eq(BikeLogin.shortUnit(U), "YCCU_0A1B\u2026F60");
        String phone = "0123456789abcdef0123456789abcdef";
        byte[] lf = BikeLogin.loginFrame(new BikeLogin.Credentials(U, "123456"), phone);
        eq(lf.length, 60);
        eq(hex(lf), "AA 01 7F 00 35 30 41 31 42 32 43 33 44 34 45 35 46 36 30 31 32 33 34 35 36 30 31 32 33 34 35 36 37 38 39 61 62 63 64 65 66 30 31 32 33 34 35 36 37 38 39 61 62 63 64 65 66 01 00 7D");
        int sum = 0; for (byte b : lf) sum += b & 0xFF;
        eq(sum & 0xFF, 0);
        TimeZone jk = TimeZone.getTimeZone("Asia/Jakarta");
        Calendar c = Calendar.getInstance(jk);
        c.clear(); c.set(2026, Calendar.DECEMBER, 26, 15, 1, 2);
        long ms = c.getTimeInMillis();
        eq(hex(BikeLogin.heartbeatA(ms, jk, 85, 5)), "A6 01 05 8A 08 07 EA 0C 1A 0F 01 02 AA 05 EA");
        eq(BikeLogin.heartbeatA(ms, jk, -1, 5)[12], (byte) 0);
        eq(BikeLogin.heartbeatA(ms, jk, 100, 5)[12], (byte) 0xC8);
        eq(BikeLogin.heartbeatA(ms, jk, 150, 5)[12], (byte) 0xC8);
        eq(BikeLogin.heartbeatA(ms, jk, 85, 261)[13], (byte) 5);
        eq(hex(BikeLogin.heartbeatB(5)), "A6 01 05 8B 02 00 00 05 C2");
        eq(hex(BikeLogin.frame(0x5A, 0x7F01, new byte[]{1}, 0)), "5A 01 7F 01 01 01 00 23");
        BikeLogin.Store s = BikeLogin.Store.parse(Arrays.asList("00:11:22:33:44:55,0A1B2C3D4E5F60,123456", "garbage",
            "66:77:88:99:AA:BB,XYZ,123456", "bad-mac,0A1B2C3D4E5F60,123456", ""),
            m -> m.matches("([0-9A-F]{2}:){5}[0-9A-F]{2}"));
        eq(s.lines().size(), 1);
        BikeLogin.Store s2 = BikeLogin.Store.parse(s.lines(), m -> true);
        eq(s2.lines(), s.lines());
        eq(s2.get("00:11:22:33:44:55"), new BikeLogin.Credentials(U, "123456"));
        s.put("00:11:22:33:44:55", new BikeLogin.Credentials("FFFFFFFFFFFFF1", "654321"));
        eq(s.lines().size(), 1);
        eq(s.get("00:11:22:33:44:55").passkey, "654321");
        ok(s.remove("00:11:22:33:44:55"), "rm"); ok(!s.remove("00:11:22:33:44:55"), "rm2");
        eq(BikeLogin.Store.parse(Arrays.asList("00:11:22:33:44:55,0A1B2C3D4E5F60,123456\r"), m -> true).lines().size(), 1);
        eq(BikeLogin.phoneId(Arrays.asList(phone), new Random(1)), phone);
        String id = BikeLogin.phoneId(new ArrayList<String>(), new Random(1));
        ok(id.matches("[0-9a-f]{32}"), "id");
        eq(BikeLogin.phoneId(Arrays.asList(id), new Random(2)), id);
        ok(BikeLogin.phoneId(Arrays.asList("XYZ"), new Random(3)).matches("[0-9a-f]{32}"), "id2");
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - t0) / 1e9);
    }
}
