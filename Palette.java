package local.gearlink;

/** The single source of GearLink colours. Pure: no android imports. */
final class Palette {
    static final int BG = 0xff0b1117, SURFACE = 0xff121c25, SURFACE_2 = 0xff1a2631, LINE = 0xff22313d,
            MINT = 0xff64f5cf, MINT_DIM = 0xff0b3a31, ON_MINT = 0xff06201a, TEXT = 0xfff4f8fa, MUTED = 0xffadc1cf,
            GOLD = 0xffffd889, CORAL = 0xffffaba4, ON_CORAL = 0xff2a0a07, NAV = 0xff0d151c;

    private Palette() {}

    /** WCAG 2 contrast ratio between two opaque colours, 1.0 to 21.0. */
    static double contrast(int a, int b) {
        double la = luminance(a), lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static double luminance(int c) {
        return 0.2126 * channel((c >> 16) & 0xff) + 0.7152 * channel((c >> 8) & 0xff) + 0.0722 * channel(c & 0xff);
    }

    private static double channel(int v) {
        double s = v / 255.0;
        return s <= 0.04045 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }
}
