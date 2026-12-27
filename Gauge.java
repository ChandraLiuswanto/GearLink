package local.gearlink;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

/** Ride instruments drawn without animators: each set() draws on the next frame. */
final class Gauge {
    private Gauge() {}

    /**
     * Segmented RPM arc (0–8000, one segment per 100 rpm) around a large Speed readout, on the mockup's
     * 376 × 310 grid. Segments at or above the redline are coral; lit segments use the accent.
     */
    static final class Dial extends View {
        private static final float W = 376, H = 310, CX = 188, CY = 181, OUTER = 171, LABEL_R = 123;
        private final Paint seg = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG),
                speed = new Paint(Paint.ANTI_ALIAS_FLAG), unit = new Paint(Paint.ANTI_ALIAS_FLAG),
                rpmPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private String speedText = Derived.MISSING, rpmText = Derived.MISSING;
        private int rpm = -1, redline = DashConfig.REDLINE_DEFAULT;

        Dial(Components ui) {
            super(ui.activity());
            seg.setStyle(Paint.Style.STROKE);
            seg.setStrokeCap(Paint.Cap.ROUND);
            seg.setStrokeWidth(4.8f);
            label.setTextAlign(Paint.Align.CENTER);
            label.setTextSize(16);
            label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            speed.setTextAlign(Paint.Align.CENTER);
            speed.setColor(Palette.TEXT);
            speed.setTypeface(Typeface.DEFAULT_BOLD);
            speed.setFontFeatureSettings("tnum");
            speed.setTextSize(150);
            unit.setColor(Palette.MUTED);
            unit.setTextSize(16);
            rpmPaint.setColor(Palette.ACCENT);
            rpmPaint.setTypeface(Typeface.DEFAULT_BOLD);
            rpmPaint.setFontFeatureSettings("tnum");
            rpmPaint.setTextSize(32);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            setContentDescription(RideModel.dialDescription(speedText, rpmText));
        }

        /** {@code rpm} is -1 without a fresh reading. */
        void set(String speedText, String rpmText, int rpm, int redline) {
            String s = speedText == null ? Derived.MISSING : speedText, r = rpmText == null ? Derived.MISSING : rpmText;
            if (s.equals(this.speedText) && r.equals(this.rpmText) && rpm == this.rpm && redline == this.redline) return;
            this.speedText = s;
            this.rpmText = r;
            this.rpm = rpm;
            this.redline = redline;
            setContentDescription(RideModel.dialDescription(s, r));
            invalidate();
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int w = MeasureSpec.getSize(widthSpec);
            if (MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED) w = Math.round(W * getResources().getDisplayMetrics().density);
            setMeasuredDimension(w, resolveSize(Math.round(w * H / W), heightSpec));
        }

        @Override protected void onDraw(Canvas c) {
            float s = Math.min(getWidth() / W, getHeight() / H);
            if (s <= 0) return;
            c.save();
            c.translate((getWidth() - W * s) / 2, (getHeight() - H * s) / 2);
            c.scale(s, s);
            int n = RideModel.SEGMENTS;
            for (int i = 0; i < n; i++) {
                double angle = Math.toRadians(-120 + i * 240.0 / (n - 1));
                float sin = (float) Math.sin(angle), cos = (float) Math.cos(angle);
                float len = i % 10 == 0 ? 25 : 17;
                seg.setColor(RideModel.segmentColor(i, n, rpm, redline));
                c.drawLine(CX + OUTER * sin, CY - OUTER * cos, CX + (OUTER - len) * sin, CY - (OUTER - len) * cos, seg);
                if (i % 10 == 0) {
                    int k = i / 10;
                    label.setColor(RideModel.redTick(k, redline) ? Palette.CORAL : Palette.MUTED);
                    float lx = CX + LABEL_R * sin, ly = CY - LABEL_R * cos - (label.ascent() + label.descent()) / 2;
                    c.drawText(Integer.toString(k), lx, ly, label);
                }
            }
            boolean none = Derived.MISSING.equals(speedText);
            speed.setTextSize(none ? 90 : 150);
            float sw = speed.measureText(speedText);
            if (sw > 230) speed.setTextSize(speed.getTextSize() * 230 / sw); // three digits stay inside the arc
            c.drawText(speedText, CX, none ? 180 : 200, speed);
            unit.setTextAlign(Paint.Align.CENTER);
            c.drawText("km/h", CX, 234, unit);
            float rw = rpmPaint.measureText(rpmText), gap = 8, uw = unit.measureText("RPM");
            float x = CX - (rw + gap + uw) / 2;
            rpmPaint.setTextAlign(Paint.Align.LEFT);
            c.drawText(rpmText, x, 280, rpmPaint);
            unit.setTextAlign(Paint.Align.LEFT);
            c.drawText("RPM", x + rw + gap, 280, unit);
            c.restore();
        }
    }

    /** 60 s history line with a soft fill, one point a second; decorative and never announced. */
    static final class Spark extends View {
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), area = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path(), fill = new Path();
        private final int color;
        private final Components ui;
        private RideModel.Ring ring;
        private int shaderHeight = -1;

        Spark(Components ui, int color) {
            super(ui.activity());
            this.ui = ui;
            this.color = color;
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(ui.dp(1.5f));
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setColor(color);
            area.setStyle(Paint.Style.FILL);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void set(RideModel.Ring ring) {
            this.ring = ring;
            invalidate();
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            setMeasuredDimension(MeasureSpec.getSize(widthSpec), resolveSize(ui.dp(28), heightSpec));
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (ring == null || ring.size() < 2 || w <= 0 || h <= 0) return;
            if (shaderHeight != h) {
                area.setShader(new LinearGradient(0, 0, 0, h, Components.alpha(color, 0x47), Components.alpha(color, 0),
                        Shader.TileMode.CLAMP));
                shaderHeight = h;
            }
            double[] mm = ring.range();
            if (Double.isNaN(mm[0])) return;
            double lo = mm[0], hi = mm[1];
            if (hi - lo < 1e-9) { lo -= 1; hi += 1; }
            float pad = line.getStrokeWidth(), step = w / (float) (ring.capacity() - 1);
            float x0 = w - (ring.size() - 1) * step;
            path.reset();
            fill.reset();
            boolean open = false;
            float startX = 0, lastX = 0;
            for (int i = 0; i < ring.size(); i++) {
                double v = ring.get(i);
                float x = x0 + i * step;
                if (Double.isNaN(v) || Double.isInfinite(v)) {
                    if (open) { fill.lineTo(lastX, h); fill.lineTo(startX, h); fill.close(); }
                    open = false;
                    continue;
                }
                float y = (float) (h - pad - (v - lo) / (hi - lo) * (h - 2 * pad));
                if (!open) {
                    path.moveTo(x, y);
                    fill.moveTo(x, y);
                    startX = x;
                    open = true;
                } else {
                    path.lineTo(x, y);
                    fill.lineTo(x, y);
                }
                lastX = x;
            }
            if (open) { fill.lineTo(lastX, h); fill.lineTo(startX, h); fill.close(); }
            c.drawPath(fill, area);
            c.drawPath(path, line);
        }
    }
}
