package local.gearlink;

/** The single source of GearLink colours. Pure: no android imports. */
final class Palette {
    /** Night shift (v0.7): charcoal surfaces with a lime accent, from the v07-night-shift mockup CSS. */
    static final int BG = 0xff0c0f12, SURFACE = 0xff191d21, SURFACE_2 = 0xff252b30, LINE = 0xff30353a,
            ACCENT = 0xffd3fd60, ACCENT_DIM = 0xff303b24, ON_ACCENT = 0xff161c09, TEXT = 0xfff6f7f3, MUTED = 0xffafb6bd,
            GOLD = 0xffffda8b, CORAL = 0xffff9282, ON_CORAL = 0xff2d1511, NAV = 0xff121619,
            DISABLED = 0xff24282c, ON_DISABLED = 0xff91969a;
    /** Scooter illustration greys, from the mockup's scooter() SVG. */
    static final int ART_LINE = 0xff4b555a, ART_TYRE = 0xff0c1012, ART_RIM = 0xff4c5659, ART_SPOKE = 0xff828d92,
            ART_HUB = 0xff383e43, ART_FRAME = 0xff555e65, ART_FRAME_EDGE = 0xff909a9e, ART_SEAT = 0xff252b2f,
            ART_ACCENT_SHADE = 0xff839d39, ART_FLOOR = 0xff343b3e;
    /** @deprecated v0.6 names kept so untouched files compile; use ACCENT, ACCENT_DIM and ON_ACCENT. */
    @Deprecated static final int MINT = ACCENT, MINT_DIM = ACCENT_DIM, ON_MINT = ON_ACCENT;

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
