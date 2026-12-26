package local.gearlink;

import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.util.EnumMap;
import java.util.Map;

/** Decodes one camera Y plane to QR text. Pure Java; safe to call off the main thread. */
final class QrDecode {
    private QrDecode() {}
    private static final Map<DecodeHintType, Object> HINTS = new EnumMap<>(DecodeHintType.class);
    static { HINTS.put(DecodeHintType.TRY_HARDER, Boolean.TRUE); }

    static String decode(byte[] y, int width, int height, int rowStride) {
        if (y == null || width <= 0 || height <= 0 || rowStride < width || y.length < rowStride * (height - 1) + width) return null;
        byte[] full = y.length >= rowStride * height ? y : java.util.Arrays.copyOf(y, rowStride * height);
        try {
            LuminanceSource source = new PlanarYUVLuminanceSource(full, rowStride, height, 0, 0, width, height, false);
            return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(source)), HINTS).getText();
        } catch (ReaderException | RuntimeException e) {
            return null;
        }
    }
}
