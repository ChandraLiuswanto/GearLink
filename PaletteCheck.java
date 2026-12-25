package local.gearlink;

import java.util.Locale;

public class PaletteCheck {
    private static int n;

    public static void main(String[] args) {
        long start = System.nanoTime();
        int[][] pairs = {
            {Palette.TEXT, Palette.BG}, {Palette.MUTED, Palette.BG}, {Palette.MUTED, Palette.SURFACE},
            {Palette.MUTED, Palette.SURFACE_2}, {Palette.MINT, Palette.BG}, {Palette.MINT, Palette.SURFACE},
            {Palette.GOLD, Palette.SURFACE}, {Palette.CORAL, Palette.BG}, {Palette.ON_MINT, Palette.MINT},
            {Palette.ON_CORAL, Palette.CORAL},
        };
        for (int[] p : pairs) {
            double c = Palette.contrast(p[0], p[1]);
            assert c >= 4.5 : String.format(Locale.ROOT, "%08x on %08x = %.2f", p[0], p[1], c);
            assert Math.abs(c - Palette.contrast(p[1], p[0])) < 1e-12 : "contrast not symmetric";
            n++;
        }
        assert Math.abs(Palette.contrast(Palette.BG, Palette.BG) - 1.0) < 1e-9;
        n++;
        assert Math.abs(Palette.contrast(0xffffffff, 0xff000000) - 21.0) < 1e-9;
        n++;
        System.out.printf(Locale.ROOT, "%d passed in %.3fs%n", n, (System.nanoTime() - start) / 1e9);
    }
}
