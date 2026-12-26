package local.gearlink;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.util.Arrays;
import java.util.Locale;

public final class QrDecodeCheck {
    static int n;
    static void eq(Object a, Object b, String m) { if (!java.util.Objects.equals(a, b)) throw new AssertionError(m + ": " + a); n++; }

    static byte[] paint(BitMatrix m, boolean rotate, int w, int h, int stride, int len) {
        byte[] y = new byte[stride * h];
        Arrays.fill(y, (byte) 200);
        for (int r = 0; r < m.getHeight(); r++)
            for (int c = 0; c < m.getWidth(); c++) {
                boolean dark = rotate ? m.get(r, m.getWidth() - 1 - c) : m.get(c, r);
                y[(10 + r) * stride + 20 + c] = (byte) (dark ? 20 : 200);
            }
        return len == y.length ? y : Arrays.copyOf(y, len);
    }

    public static void main(String[] a) throws Exception {
        long t = System.nanoTime();
        String text = "BF46943017502EA56C8012D3";
        BitMatrix m = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 200, 200);
        int w = 240, h = 220, s = 256;
        eq(QrDecode.decode(paint(m, false, w, h, s, s * h), w, h, s), text, "plain");
        eq(QrDecode.decode(paint(m, true, w, h, s, s * h), w, h, s), text, "rotated");
        byte[] blank = new byte[s * h];
        Arrays.fill(blank, (byte) 200);
        eq(QrDecode.decode(blank, w, h, s), null, "blank");
        eq(QrDecode.decode(new byte[s * (h - 1) + w - 1], w, h, s), null, "short");
        eq(QrDecode.decode(paint(m, false, w, h, s, s * (h - 1) + w), w, h, s), text, "padded");
        eq(QrDecode.decode(null, w, h, s), null, "null");
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - t) / 1e9);
    }
}
