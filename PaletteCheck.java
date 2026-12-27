package local.gearlink;

import java.util.Locale;

public class PaletteCheck {
    private static int n;

    public static void main(String[] args) {
        long start = System.nanoTime();
        // Night shift values, taken from docs/superpowers/specs/assets/v07-night-shift/mock.html CSS.
        int[][] fixed = {
            {Palette.BG, 0xff0c0f12}, {Palette.SURFACE, 0xff191d21}, {Palette.SURFACE_2, 0xff252b30},
            {Palette.LINE, 0xff30353a}, {Palette.ACCENT, 0xffd3fd60}, {Palette.ACCENT_DIM, 0xff303b24},
            {Palette.ON_ACCENT, 0xff161c09}, {Palette.TEXT, 0xfff6f7f3}, {Palette.MUTED, 0xffafb6bd},
            {Palette.GOLD, 0xffffda8b}, {Palette.CORAL, 0xffff9282}, {Palette.ON_CORAL, 0xff2d1511},
            {Palette.NAV, 0xff121619}, {Palette.DISABLED, 0xff24282c}, {Palette.ON_DISABLED, 0xff91969a},
            {Palette.MINT, Palette.ACCENT}, {Palette.MINT_DIM, Palette.ACCENT_DIM}, {Palette.ON_MINT, Palette.ON_ACCENT},
        };
        for (int[] f : fixed) {
            assert f[0] == f[1] : String.format(Locale.ROOT, "want %08x got %08x", f[1], f[0]);
            n++;
        }
        int[][] strong = {{Palette.TEXT, Palette.BG}, {Palette.ACCENT, Palette.BG}, {Palette.ON_ACCENT, Palette.ACCENT}};
        for (int[] p : strong) {
            double c = Palette.contrast(p[0], p[1]);
            assert c >= 7 : String.format(Locale.ROOT, "%08x on %08x = %.2f", p[0], p[1], c);
            n++;
        }
        int[][] pairs = {
            {Palette.TEXT, Palette.BG}, {Palette.MUTED, Palette.BG}, {Palette.MUTED, Palette.SURFACE},
            {Palette.MUTED, Palette.SURFACE_2}, {Palette.ACCENT, Palette.BG}, {Palette.ACCENT, Palette.SURFACE},
            {Palette.GOLD, Palette.SURFACE}, {Palette.CORAL, Palette.BG}, {Palette.ON_ACCENT, Palette.ACCENT}, {Palette.ON_DISABLED, Palette.DISABLED}, {Palette.MUTED, Palette.NAV},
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
