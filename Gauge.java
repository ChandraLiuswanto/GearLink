package local.gearlink;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;

/** Live gauge without animators: each {@link #set} draws on the next frame. */
final class Gauge extends View {
    static final int HALO = 0, BAR = 1, LINE = 2, RING = 3;
    private static final int SEGMENTS = 32;

    private final Components ui;
    private final int kind;
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint captionPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private double fraction;
    private String value = "—", caption = "";
    private String[] ticks = new String[0];

    Gauge(Components ui, int kind) {
        super(ui.activity());
        this.ui = ui;
        this.kind = kind;
        boolean arc = kind == HALO || kind == RING;
        float stroke = ui.dp(kind == HALO ? 12 : kind == RING ? 9 : 4);
        for (Paint p : new Paint[] { track, fill }) {
            p.setStyle(arc ? Paint.Style.STROKE : Paint.Style.FILL);
            p.setStrokeWidth(stroke);
            p.setStrokeCap(Paint.Cap.ROUND);
        }
        track.setColor(Palette.LINE);
        fill.setColor(Palette.MINT);
        if (kind != LINE) fill.setShadowLayer(ui.dp(5), 0, 0, Components.alpha(Palette.MINT, 0x99));
        valuePaint.setColor(Palette.TEXT);
        valuePaint.setTextAlign(Paint.Align.CENTER);
        valuePaint.setTypeface(Typeface.DEFAULT_BOLD);
        valuePaint.setFontFeatureSettings("tnum");
        valuePaint.setTextSize(sp(kind == HALO ? 56 : 30));
        captionPaint.setColor(Palette.MUTED);
        captionPaint.setTextAlign(Paint.Align.CENTER);
        captionPaint.setLetterSpacing(0.14f);
        captionPaint.setTextSize(sp(12));
        tickPaint.setColor(Palette.MUTED);
        tickPaint.setTextSize(sp(12));
        tickPaint.setFontFeatureSettings("tnum");
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    private float sp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, getResources().getDisplayMetrics());
    }

    void set(double fraction, String value, String caption) {
        if (Double.isNaN(fraction)) fraction = 0;
        fraction = Math.max(0, Math.min(1, fraction));
        String v = value == null ? "—" : value, c = caption == null ? "" : caption;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setContentDescription(c + " " + v);
        if (fraction == this.fraction && v.equals(this.value) && c.equals(this.caption)) return;
        this.fraction = fraction;
        this.value = v;
        this.caption = c;
        invalidate();
    }

    void ticks(String[] labels) {
        ticks = labels == null ? new String[0] : labels.clone();
        requestLayout();
        invalidate();
    }

    private float tickHeight() {
        return ticks.length == 0 ? 0 : ui.dp(6) + tickPaint.getFontSpacing();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int w = MeasureSpec.getSize(widthSpec);
        if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED) w = ui.dp(kind == HALO ? 260 : 160);
        int want;
        if (kind == HALO || kind == RING) {
            int max = ui.dp(kind == HALO ? 280 : 170);
            want = Math.min(w, max);
        } else {
            want = Math.round(ui.dp(kind == BAR ? 28 : 12) + tickHeight());
        }
        setMeasuredDimension(w, resolveSize(want + getPaddingTop() + getPaddingBottom(), heightSpec));
    }

    @Override protected void onDraw(Canvas c) {
        int left = getPaddingLeft(), top = getPaddingTop();
        int w = getWidth() - left - getPaddingRight(), h = getHeight() - top - getPaddingBottom();
        if (w <= 0 || h <= 0) return;
        if (kind == HALO || kind == RING) drawArc(c, left, top, w, h);
        else if (kind == BAR) drawBar(c, left, top, w);
        else drawLine(c, left, top, w);
    }

    private void drawArc(Canvas c, int left, int top, int w, int h) {
        float half = track.getStrokeWidth() / 2 + ui.dp(6);
        float size = Math.min(w, h) - 2 * half;
        float cx = left + w / 2f, cy = top + h / 2f;
        rect.set(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2);
        c.drawArc(rect, 135, 270, false, track);
        if (fraction > 0) c.drawArc(rect, 135, (float) (270 * fraction), false, fill);
        Paint.FontMetrics fm = valuePaint.getFontMetrics();
        float valueBase = cy - (fm.ascent + fm.descent) / 2;
        c.drawText(value, cx, valueBase, valuePaint);
        c.drawText(caption.toUpperCase(java.util.Locale.ROOT), cx, valueBase + fm.descent + captionPaint.getFontSpacing(),
                captionPaint);
    }

    private void drawBar(Canvas c, int left, int top, int w) {
        float gap = ui.dp(3), barH = ui.dp(22);
        float seg = (w - gap * (SEGMENTS - 1)) / SEGMENTS;
        int filled = (int) Math.round(fraction * SEGMENTS);
        float y = top + ui.dp(3);
        float r = ui.dp(1.5f);
        for (int i = 0; i < SEGMENTS; i++) {
            float x = left + i * (seg + gap);
            rect.set(x, y, x + seg, y + barH);
            c.drawRoundRect(rect, r, r, i < filled ? fill : track);
        }
        drawTicks(c, left, w, y + barH, false);
    }

    private void drawLine(Canvas c, int left, int top, int w) {
        float th = ui.dp(4), y = top + ui.dp(4);
        rect.set(left, y, left + w, y + th);
        c.drawRoundRect(rect, th / 2, th / 2, track);
        if (fraction > 0) {
            rect.set(left, y, left + (float) (w * fraction), y + th);
            c.drawRoundRect(rect, th / 2, th / 2, fill);
        }
        drawTicks(c, left, w, y + th, true);
    }

    private void drawTicks(Canvas c, int left, int w, float below, boolean endsOnly) {
        int n = ticks.length;
        if (n == 0) return;
        float base = below + ui.dp(6) - tickPaint.ascent();
        for (int i = 0; i < n; i++) {
            if (endsOnly && i != 0 && i != n - 1) continue;
            String t = ticks[i] == null ? "" : ticks[i];
            float x;
            if (n == 1 || i == 0) { tickPaint.setTextAlign(Paint.Align.LEFT); x = left; }
            else if (i == n - 1) { tickPaint.setTextAlign(Paint.Align.RIGHT); x = left + w; }
            else { tickPaint.setTextAlign(Paint.Align.CENTER); x = left + w * i / (float) (n - 1); }
            c.drawText(t, x, base, tickPaint);
        }
    }
}
