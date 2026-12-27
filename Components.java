package local.gearlink;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.util.Locale;
import java.util.function.Consumer;

/** Shared Night shift view builders (lime on charcoal). Every colour comes from {@link Palette}. */
final class Components {
    static final int TOUCH_DP = 48, ROW_DP = 60, GAP_DP = 8, CARD_RADIUS_DP = 20;

    enum Kind { PRIMARY, OUTLINE, NEUTRAL, DESTRUCTIVE, RECORD }

    static final int ICON_RIDE = 0, ICON_TRIPS = 1, ICON_DATA = 2, ICON_DEVICES = 3, ICON_CHEVRON = 4, ICON_WARN = 5,
            ICON_GPS = 6, ICON_FILE = 7, ICON_LOCK = 8, ICON_EDIT = 9, ICON_BIKE = 10, ICON_BACK = 11,
            ICON_BATTERY = 12, ICON_ENGINE = 13, ICON_INFO = 14, ICON_TUNE = 15;
    /** Tag on rows from {@link #buttonRow}: buttons added there share the width equally. */
    private static final Object BUTTON_ROW = new Object();

    private final Activity activity;

    Components(Activity activity) {
        this.activity = activity;
    }

    Activity activity() {
        return activity;
    }

    int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                activity.getResources().getDisplayMetrics()));
    }

    boolean motion() {
        return ValueAnimator.areAnimatorsEnabled();
    }

    static int alpha(int color, int a) {
        return (color & 0x00ffffff) | (a << 24);
    }

    // ---- layout ----

    LinearLayout column() {
        LinearLayout l = new LinearLayout(activity);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout row() {
        LinearLayout l = new LinearLayout(activity);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private LinearLayout.LayoutParams fill() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private <T extends View> T add(LinearLayout parent, T view, LinearLayout.LayoutParams lp) {
        if (parent != null) parent.addView(view, lp);
        return view;
    }

    GradientDrawable shape(int fill, int radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    private RippleDrawable ripple(int on, Drawable content, Drawable mask) {
        return new RippleDrawable(ColorStateList.valueOf(alpha(on, 0x33)), content, mask);
    }

    /** A rounded surface card. {@code hud} is ignored since v0.7 (the corner brackets were removed). */
    LinearLayout card(LinearLayout parent, boolean hud) {
        LinearLayout card = column();
        card.setBackground(shape(Palette.SURFACE, CARD_RADIUS_DP, 0));
        int p = dp(16);
        card.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = fill();
        lp.bottomMargin = dp(GAP_DP + 4);
        return add(parent, card, lp);
    }

    // ---- text ----

    TextView text(LinearLayout parent, String s, int sp, int color) {
        TextView t = new TextView(activity);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, Math.max(12, sp));
        t.setTextColor(color);
        return add(parent, t, fill());
    }

    TextView caption(LinearLayout parent, String s) {
        TextView t = text(parent, s == null ? "" : s.toUpperCase(Locale.ROOT), 12, Palette.MUTED);
        t.setLetterSpacing(0.14f);
        return t;
    }

    TextView number(LinearLayout parent, String s, int sp, int color) {
        TextView t = text(parent, s, sp, color);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setFontFeatureSettings("tnum");
        return t;
    }

    TextView heading(LinearLayout parent, String s) {
        TextView t = text(parent, s, 22, Palette.TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setAccessibilityHeading(true);
        return t;
    }

    // ---- controls ----

    /**
     * A button sized by its parent: full width in a column, its own width in a plain row (so several fit,
     * gearlink-v03-bap), and an equal share in a row from {@link #buttonRow}. Disabled buttons turn grey.
     */
    Button button(LinearLayout parent, String label, Kind kind, Runnable action) {
        Button b = new Button(activity);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setStateListAnimator(null);
        int fill, text, stroke;
        switch (kind) {
            case PRIMARY: fill = Palette.ACCENT; text = Palette.ON_ACCENT; stroke = 0; break;
            case OUTLINE: fill = Palette.SURFACE; text = Palette.ACCENT; stroke = Palette.ACCENT; break;
            case DESTRUCTIVE: fill = Palette.SURFACE; text = Palette.CORAL; stroke = Palette.CORAL; break;
            case RECORD: fill = Palette.CORAL; text = Palette.ON_CORAL; stroke = 0; break;
            default: fill = Palette.SURFACE_2; text = Palette.TEXT; stroke = 0; break;
        }
        int[][] states = { { -android.R.attr.state_enabled }, {} };
        b.setTextColor(new ColorStateList(states, new int[] { Palette.ON_DISABLED, text }));
        StateListDrawable bg = new StateListDrawable();
        bg.addState(states[0], shape(Palette.DISABLED, 16, 0));
        bg.addState(states[1], shape(fill, 16, stroke));
        b.setBackground(ripple(text, bg, null));
        b.setMinHeight(dp(TOUCH_DP));
        b.setMinimumHeight(dp(TOUCH_DP));
        b.setMinimumWidth(dp(TOUCH_DP));
        b.setPadding(dp(18), dp(12), dp(18), dp(12));
        if (action != null) b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp;
        if (parent != null && parent.getTag() == BUTTON_ROW) {
            lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            if (parent.getChildCount() > 0) lp.leftMargin = dp(GAP_DP);
        } else if (parent != null && parent.getOrientation() == LinearLayout.HORIZONTAL) {
            lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (parent.getChildCount() > 0) lp.leftMargin = dp(GAP_DP);
        } else {
            lp = fill();
        }
        lp.topMargin = dp(GAP_DP / 2f);
        lp.bottomMargin = dp(GAP_DP / 2f);
        return add(parent, b, lp);
    }

    /** A horizontal row whose buttons share the width equally. */
    LinearLayout buttonRow(LinearLayout parent) {
        LinearLayout r = row();
        r.setTag(BUTTON_ROW);
        return add(parent, r, fill());
    }

    /** A 48 dp square button showing one icon; the label is spoken, never shown. */
    View iconButton(LinearLayout parent, int icon, String accessibilityLabel, Kind kind, Runnable action) {
        int fill, color;
        switch (kind) {
            case PRIMARY: fill = Palette.ACCENT; color = Palette.ON_ACCENT; break;
            case RECORD: fill = Palette.CORAL; color = Palette.ON_CORAL; break;
            case OUTLINE: fill = Palette.ACCENT_DIM; color = Palette.ACCENT; break;
            case DESTRUCTIVE: fill = Palette.SURFACE; color = Palette.CORAL; break;
            default: fill = Palette.SURFACE; color = Palette.TEXT; break;
        }
        View v = new View(activity);
        v.setBackground(new android.graphics.drawable.LayerDrawable(new Drawable[] {
                shape(fill, 16, 0), new android.graphics.drawable.InsetDrawable(icon(icon, color), dp(12)) }));
        tap(v, accessibilityLabel, action);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(TOUCH_DP), dp(TOUCH_DP));
        if (parent != null && parent.getOrientation() == LinearLayout.HORIZONTAL && parent.getChildCount() > 0) lp.leftMargin = dp(GAP_DP);
        return add(parent, v, lp);
    }

    /** Screen title row: large title, and an optional trailing icon action (pass null for none). */
    LinearLayout header(LinearLayout parent, String title, View iconAction) {
        LinearLayout r = row();
        r.setMinimumHeight(dp(TOUCH_DP));
        TextView t = text(null, title, 28, Palette.TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setAccessibilityHeading(true);
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (iconAction != null) {
            if (iconAction.getParent() instanceof ViewGroup) ((ViewGroup) iconAction.getParent()).removeView(iconAction);
            r.addView(iconAction, new LinearLayout.LayoutParams(dp(TOUCH_DP), dp(TOUCH_DP)));
        }
        LinearLayout.LayoutParams lp = fill();
        lp.bottomMargin = dp(GAP_DP + 4);
        return add(parent, r, lp);
    }

    /** A labelled, rounded list container; fill it with {@link #groupRow}. Pass a null label for none. */
    LinearLayout group(LinearLayout parent, String label) {
        if (label != null) {
            TextView cap = caption(parent, label);
            cap.setTextColor(Palette.ACCENT);
            cap.setPadding(dp(4), dp(8), 0, dp(8));
        }
        LinearLayout list = column();
        list.setBackground(shape(Palette.SURFACE, CARD_RADIUS_DP, 0));
        list.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        GradientDrawable divider = new GradientDrawable();
        divider.setColor(Palette.LINE);
        divider.setSize(1, dp(1));
        list.setDividerDrawable(divider);
        list.setDividerPadding(dp(16));
        list.setClipToOutline(true);
        LinearLayout.LayoutParams lp = fill();
        lp.bottomMargin = dp(GAP_DP + 4);
        return add(parent, list, lp);
    }

    /** One row in a group: icon (or -1), title, trailing value (or null) and a chevron when tappable. */
    LinearLayout groupRow(LinearLayout group, int icon, String title, String value, Runnable action) {
        LinearLayout r = row();
        r.setMinimumHeight(dp(ROW_DP));
        r.setPadding(dp(16), dp(8), dp(12), dp(8));
        if (icon >= 0) {
            View iv = new View(activity);
            iv.setBackground(icon(icon, Palette.ACCENT));
            iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(22), dp(22));
            ilp.rightMargin = dp(14);
            r.addView(iv, ilp);
        }
        TextView t = text(null, title, 16, Palette.TEXT);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        r.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (value != null && !value.isEmpty()) {
            TextView v = text(null, value, 15, Palette.MUTED);
            v.setFontFeatureSettings("tnum");
            v.setMaxLines(1);
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vlp.leftMargin = dp(GAP_DP);
            r.addView(v, vlp);
        }
        if (action != null) {
            View cv = new View(activity);
            cv.setBackground(icon(ICON_CHEVRON, Palette.MUTED));
            cv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(18), dp(18));
            clp.leftMargin = dp(6);
            r.addView(cv, clp);
            tap(r, value == null || value.isEmpty() ? title : title + ", " + value, action);
        }
        return add(group, r, fill());
    }

    /** A horizontal action bar pinned to the bottom of {@code root} (above the nav); hidden until filled. */
    LinearLayout bottomBar(FrameLayout root) {
        LinearLayout bar = row();
        bar.setBackgroundColor(Palette.BG);
        int p = dp(20); // same side padding as the page
        bar.setPadding(p, dp(10), p, dp(12));
        bar.setClickable(true); // taps on the bar never reach the page underneath
        bar.setVisibility(View.GONE);
        root.addView(bar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        return bar;
    }

    /** The mockup's scooter illustration, decorative and hidden from accessibility. */
    View scooter(LinearLayout parent, int heightDp) {
        View v = new ScooterView();
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp));
        lp.bottomMargin = dp(GAP_DP);
        return add(parent, v, lp);
    }

    /** Vector scooter on the mockup's 330 × 160 grid, scaled to fit and centred. */
    private final class ScooterView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG);

        ScooterView() {
            super(activity);
            fill.setStyle(Paint.Style.FILL);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
        }

        private void shape(Canvas c, Path p, int fillColor, int strokeColor, float width) {
            if (fillColor != 0) { fill.setColor(fillColor); c.drawPath(p, fill); }
            if (strokeColor != 0) { stroke.setColor(strokeColor); stroke.setStrokeWidth(width); c.drawPath(p, stroke); }
        }

        private Path poly(float... xy) {
            Path p = new Path();
            p.moveTo(xy[0], xy[1]);
            for (int i = 2; i < xy.length; i += 2) p.lineTo(xy[i], xy[i + 1]);
            p.close();
            return p;
        }

        @Override protected void onDraw(Canvas c) {
            float s = Math.min(getWidth() / 330f, getHeight() / 160f);
            if (s <= 0) return;
            c.save();
            c.translate((getWidth() - 330 * s) / 2f, (getHeight() - 160 * s) / 2f);
            c.scale(s, s);
            Path ground = new Path();
            ground.moveTo(10, 145); ground.lineTo(320, 145);
            ground.moveTo(45, 151); ground.lineTo(165, 151);
            shape(c, ground, 0, Palette.ART_LINE, 1);
            for (float x : new float[] { 77, 253 }) {
                Path tyre = new Path();
                tyre.addCircle(x, 113, 31, Path.Direction.CW);
                shape(c, tyre, Palette.ART_TYRE, Palette.ART_RIM, 3);
                Path rim = new Path();
                rim.addCircle(x, 113, 20, Path.Direction.CW);
                shape(c, rim, Palette.ART_TYRE, Palette.ART_SPOKE, 3);
                Path hub = new Path();
                hub.addCircle(x, 113, 8, Path.Direction.CW);
                shape(c, hub, Palette.ART_HUB, Palette.ART_RIM, 3);
            }
            shape(c, poly(35, 55, 120, 67, 149, 95, 197, 95, 223, 46, 236, 50, 253, 113, 248, 114, 226, 67, 212, 107,
                    194, 114, 123, 114, 93, 93, 48, 81), Palette.ART_FRAME, Palette.ART_FRAME_EDGE, 1);
            Path seat = new Path();
            seat.moveTo(43, 45); seat.quadTo(39, 42, 45, 40); seat.lineTo(106, 47); seat.quadTo(123, 57, 153, 55);
            seat.lineTo(161, 63); seat.lineTo(130, 77); seat.lineTo(49, 59); seat.close();
            shape(c, seat, Palette.ART_SEAT, Palette.ART_FRAME_EDGE, 1);
            Path body = poly(24, 48, 110, 60, 157, 65, 142, 80, 114, 87, 74, 73, 41, 67);
            body.addPath(poly(195, 35, 232, 29, 249, 50, 230, 54, 221, 88, 202, 107, 129, 107, 114, 87, 134, 81, 152, 97,
                    191, 97, 208, 63));
            shape(c, body, Palette.ACCENT, 0, 0);
            Path shade = poly(41, 60, 119, 72, 140, 70, 114, 87);
            shade.addPath(poly(206, 96, 220, 54, 218, 83));
            shape(c, shade, Palette.ART_ACCENT_SHADE, 0, 0);
            Path floor = new Path();
            floor.moveTo(67, 94); floor.lineTo(121, 88); floor.lineTo(143, 114); floor.lineTo(69, 123);
            floor.quadTo(48, 111, 67, 94); floor.close();
            shape(c, floor, Palette.ART_FLOOR, Palette.ART_FRAME_EDGE, 1);
            Path bars = new Path();
            bars.moveTo(210, 32); bars.lineTo(201, 14); bars.lineTo(186, 11);
            bars.moveTo(213, 32); bars.lineTo(181, 35);
            shape(c, bars, 0, Palette.ART_SPOKE, 4);
            Path grip = new Path();
            grip.moveTo(178, 8); grip.lineTo(189, 12);
            shape(c, grip, 0, Palette.MUTED, 2);
            shape(c, poly(224, 35, 233, 34, 244, 47, 233, 46), Palette.TEXT, 0, 0);
            shape(c, poly(29, 53, 50, 57, 38, 63), Palette.CORAL, 0, 0);
            Path fender = new Path();
            fender.moveTo(217, 92); fender.quadTo(248, 58, 287, 91); fender.lineTo(265, 86); fender.lineTo(240, 87); fender.close();
            shape(c, fender, Palette.ACCENT, 0, 0);
            Path stand = new Path();
            stand.moveTo(75, 108); stand.lineTo(119, 108);
            shape(c, stand, 0, Palette.MUTED, 3);
            c.restore();
        }
    }

    EditText field(LinearLayout parent, String hint) {
        EditText e = new EditText(activity);
        e.setHint(hint);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        e.setTypeface(Typeface.DEFAULT); // the visible-password variation switches to monospace
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        e.setTextColor(Palette.TEXT);
        e.setHintTextColor(Palette.MUTED);
        e.setBackground(shape(Palette.SURFACE_2, 12, Palette.LINE));
        int p = dp(14);
        e.setPadding(p, p, p, p);
        e.setMinimumHeight(dp(TOUCH_DP));
        LinearLayout.LayoutParams lp = fill();
        lp.topMargin = dp(GAP_DP);
        return add(parent, e, lp);
    }

    <T extends View> T tap(T view, String description, Runnable action) {
        if (description == null || description.isEmpty())
            throw new IllegalArgumentException("tap target needs a content description");
        view.setContentDescription(description);
        view.setMinimumHeight(dp(TOUCH_DP));
        view.setMinimumWidth(dp(TOUCH_DP));
        view.setClickable(true);
        view.setFocusable(true);
        view.setOnClickListener(v -> { if (action != null) action.run(); });
        view.setForeground(ripple(Palette.TEXT, null, new ColorDrawable(Palette.TEXT)));
        return view;
    }

    LinearLayout list(LinearLayout parent) {
        LinearLayout list = column();
        list.setBackground(shape(Palette.SURFACE, CARD_RADIUS_DP, Palette.LINE));
        list.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        GradientDrawable divider = new GradientDrawable();
        divider.setColor(Palette.LINE);
        divider.setSize(1, dp(1));
        list.setDividerDrawable(divider);
        list.setDividerPadding(dp(14));
        list.setClipToOutline(true);
        LinearLayout.LayoutParams lp = fill();
        lp.bottomMargin = dp(GAP_DP + 4);
        return add(parent, list, lp);
    }

    LinearLayout listRow(LinearLayout list, int icon, String title, String subtitle, boolean chevron, Runnable action) {
        LinearLayout r = row();
        r.setMinimumHeight(dp(ROW_DP));
        r.setPadding(dp(14), dp(10), dp(10), dp(10));
        if (icon >= 0) {
            View iv = new View(activity);
            iv.setBackground(icon(icon, Palette.ACCENT));
            iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(24), dp(24));
            ilp.rightMargin = dp(14);
            r.addView(iv, ilp);
        }
        LinearLayout texts = column();
        TextView t = text(texts, title, 16, Palette.TEXT);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = text(texts, subtitle, 13, Palette.MUTED);
            s.setMaxLines(2);
            s.setEllipsize(TextUtils.TruncateAt.END);
        }
        r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (chevron) {
            View cv = new View(activity);
            cv.setBackground(icon(ICON_CHEVRON, Palette.MUTED));
            cv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            r.addView(cv, new LinearLayout.LayoutParams(dp(20), dp(20)));
        }
        if (action != null) {
            String desc = subtitle == null || subtitle.isEmpty() ? title : title + ", " + subtitle;
            tap(r, desc, action);
        }
        return add(list, r, fill());
    }

    TextView chip(LinearLayout parent, String label, int color, boolean blinking) {
        TextView t = new TextView(activity);
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(color);
        dot.setSize(dp(8), dp(8));
        t.setCompoundDrawablesRelativeWithIntrinsicBounds(dot, null, null, null);
        t.setCompoundDrawablePadding(dp(8));
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setBackground(shape(alpha(color, 0x1f), 999, alpha(color, 0x66)));
        t.setPadding(dp(12), dp(6), dp(12), dp(6));
        if (blinking && motion()) {
            ObjectAnimator blink = ObjectAnimator.ofInt(dot, "alpha", 255, 60);
            blink.setDuration(800);
            blink.setRepeatMode(ValueAnimator.REVERSE);
            blink.setRepeatCount(ValueAnimator.INFINITE);
            t.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View v) { blink.start(); }
                @Override public void onViewDetachedFromWindow(View v) { blink.cancel(); }
            });
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        return add(parent, t, lp);
    }

    Switch toggle(LinearLayout parent, String title, String subtitle, boolean on, boolean enabled, Consumer<Boolean> change) {
        LinearLayout r = row();
        r.setMinimumHeight(dp(ROW_DP));
        r.setPadding(0, dp(6), 0, dp(6));
        LinearLayout texts = column();
        text(texts, title, 16, enabled ? Palette.TEXT : Palette.MUTED);
        if (subtitle != null && !subtitle.isEmpty()) text(texts, subtitle, 13, Palette.MUTED);
        r.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Switch s = new Switch(activity);
        s.setChecked(on);
        s.setEnabled(enabled);
        s.setContentDescription(title);
        s.setMinimumHeight(dp(TOUCH_DP));
        s.setMinimumWidth(dp(TOUCH_DP));
        int[][] states = { { android.R.attr.state_checked }, {} };
        s.setThumbTintList(new ColorStateList(states, new int[] { Palette.ACCENT, Palette.MUTED }));
        s.setTrackTintList(new ColorStateList(states, new int[] { Palette.ACCENT_DIM, Palette.LINE }));
        if (change != null) s.setOnCheckedChangeListener((b, checked) -> change.accept(checked));
        r.addView(s, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (enabled) r.setOnClickListener(v -> s.toggle());
        add(parent, r, fill());
        return s;
    }

    LinearLayout collapsible(LinearLayout parent, String title, boolean open, Runnable toggle) {
        LinearLayout header = row();
        header.setMinimumHeight(dp(TOUCH_DP));
        TextView t = text(null, title, 16, Palette.TEXT);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        header.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        View chev = new View(activity);
        chev.setBackground(icon(ICON_CHEVRON, Palette.MUTED));
        chev.setRotation(open ? 270 : 90);
        chev.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(chev, new LinearLayout.LayoutParams(dp(20), dp(20)));
        tap(header, title + (open ? ", expanded" : ", collapsed"), toggle);
        add(parent, header, fill());
        if (!open) return null;
        LinearLayout content = column();
        content.setPadding(0, dp(4), 0, dp(GAP_DP));
        return add(parent, content, fill());
    }

    LinearLayout banner(LinearLayout parent, String message, String action, Runnable onAction) {
        LinearLayout b = row();
        b.setBackground(shape(alpha(Palette.GOLD, 0x1a), 14, alpha(Palette.GOLD, 0x80)));
        b.setPadding(dp(12), dp(10), dp(8), dp(10));
        b.setMinimumHeight(dp(TOUCH_DP));
        View iv = new View(activity);
        iv.setBackground(icon(ICON_WARN, Palette.GOLD));
        iv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(22), dp(22));
        ilp.rightMargin = dp(10);
        b.addView(iv, ilp);
        TextView m = text(null, message, 14, Palette.GOLD);
        b.addView(m, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (action != null && onAction != null) {
            TextView a = text(null, action, 14, Palette.GOLD);
            a.setTypeface(Typeface.DEFAULT_BOLD);
            a.setGravity(Gravity.CENTER);
            a.setPadding(dp(10), 0, dp(10), 0);
            tap(a, action, onAction);
            b.addView(a, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        LinearLayout.LayoutParams lp = fill();
        lp.bottomMargin = dp(GAP_DP + 4);
        return add(parent, b, lp);
    }

    // ---- overlays ----

    Dialog sheet(View content) {
        Dialog d = new Dialog(activity);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        FrameLayout frame = new FrameLayout(activity);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Palette.SURFACE);
        float r = dp(22);
        bg.setCornerRadii(new float[] { r, r, r, r, 0, 0, 0, 0 });
        bg.setStroke(dp(1), Palette.LINE);
        frame.setBackground(bg);
        frame.setPadding(dp(18), dp(14), dp(18), dp(22));
        LinearLayout box = column();
        View handle = new View(activity);
        handle.setBackground(shape(Palette.LINE, 999, 0));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(36), dp(4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(12);
        box.addView(handle, hlp);
        if (content.getParent() instanceof ViewGroup) ((ViewGroup) content.getParent()).removeView(content);
        box.addView(content, fill());
        frame.addView(box);
        d.setContentView(frame);
        d.setCanceledOnTouchOutside(true);
        d.setCancelable(true);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.6f);
            if (motion()) w.setWindowAnimations(android.R.style.Animation_InputMethod);
            else w.setWindowAnimations(0);
        }
        return d;
    }

    Dialog confirm(String title, String body, String confirmLabel, Kind confirmKind, Runnable onConfirm) {
        LinearLayout box = column();
        heading(box, title);
        if (body != null && !body.isEmpty()) {
            TextView b = text(box, body, 15, Palette.MUTED);
            b.setPadding(0, dp(8), 0, dp(16));
        }
        Dialog[] ref = new Dialog[1];
        button(box, confirmLabel, confirmKind, () -> {
            ref[0].dismiss();
            if (onConfirm != null) onConfirm.run();
        });
        button(box, "Cancel", Kind.NEUTRAL, () -> ref[0].dismiss());
        ref[0] = sheet(box);
        return ref[0];
    }

    void toast(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
    }

    // ---- icons ----

    Drawable icon(int which, int color) {
        return new IconDrawable(which, color);
    }

    /** Line icons on a 24-unit grid, 2 dp stroke, scaled to bounds. */
    private final class IconDrawable extends Drawable {
        private final int which;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        IconDrawable(int which, int color) {
            this.which = which;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(color);
        }

        @Override public int getIntrinsicWidth() { return dp(24); }
        @Override public int getIntrinsicHeight() { return dp(24); }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float s = Math.min(b.width(), b.height()) / 24f;
            c.save();
            c.translate(b.left + (b.width() - 24 * s) / 2f, b.top + (b.height() - 24 * s) / 2f);
            c.scale(s, s);
            paint.setStrokeWidth(dp(2) / s);
            Path p = new Path();
            switch (which) {
                case ICON_RIDE: // speedometer
                    p.addArc(new android.graphics.RectF(3, 5, 21, 23), 160, 220);
                    p.moveTo(12, 14); p.lineTo(16.5f, 9.5f);
                    break;
                case ICON_TRIPS: // route: two pins joined
                    p.addCircle(6, 18, 2.5f, Path.Direction.CW);
                    p.addCircle(18, 6, 2.5f, Path.Direction.CW);
                    p.moveTo(8.5f, 18); p.lineTo(14, 18); p.cubicTo(19, 18, 19, 12, 14, 12);
                    p.lineTo(10, 12); p.cubicTo(5, 12, 5, 6, 10, 6); p.lineTo(15.5f, 6);
                    break;
                case ICON_DATA: // bars
                    p.moveTo(5, 20); p.lineTo(5, 13);
                    p.moveTo(10, 20); p.lineTo(10, 8);
                    p.moveTo(15, 20); p.lineTo(15, 11);
                    p.moveTo(20, 20); p.lineTo(20, 4);
                    break;
                case ICON_DEVICES: // bluetooth rune
                    p.moveTo(7, 7); p.lineTo(17, 16); p.lineTo(12, 21); p.lineTo(12, 3); p.lineTo(17, 8); p.lineTo(7, 17);
                    break;
                case ICON_CHEVRON:
                    p.moveTo(9, 5); p.lineTo(16, 12); p.lineTo(9, 19);
                    break;
                case ICON_WARN:
                    p.moveTo(12, 3); p.lineTo(22, 20); p.lineTo(2, 20); p.close();
                    p.moveTo(12, 9); p.lineTo(12, 14);
                    p.moveTo(12, 17); p.lineTo(12, 17.2f);
                    break;
                case ICON_GPS: // map pin
                    p.moveTo(12, 22); p.cubicTo(5, 14, 5, 12, 5, 10);
                    p.cubicTo(5, 6, 8, 3, 12, 3); p.cubicTo(16, 3, 19, 6, 19, 10);
                    p.cubicTo(19, 12, 19, 14, 12, 22); p.close();
                    p.addCircle(12, 10, 2.5f, Path.Direction.CW);
                    break;
                case ICON_FILE:
                    p.moveTo(6, 3); p.lineTo(14, 3); p.lineTo(19, 8); p.lineTo(19, 21); p.lineTo(6, 21); p.close();
                    p.moveTo(14, 3); p.lineTo(14, 8); p.lineTo(19, 8);
                    break;
                case ICON_LOCK:
                    p.addRoundRect(new android.graphics.RectF(5, 11, 19, 21), 2, 2, Path.Direction.CW);
                    p.moveTo(8, 11); p.lineTo(8, 7.5f); p.cubicTo(8, 2.5f, 16, 2.5f, 16, 7.5f); p.lineTo(16, 11);
                    break;
                case ICON_EDIT: // pencil
                    p.moveTo(4, 20); p.lineTo(5, 15); p.lineTo(15.5f, 4.5f); p.lineTo(19.5f, 8.5f);
                    p.lineTo(9, 19); p.close();
                    p.moveTo(13, 7); p.lineTo(17, 11);
                    break;
                case ICON_BIKE: // scooter outline
                    p.addCircle(6, 17, 3, Path.Direction.CW);
                    p.addCircle(18, 17, 3, Path.Direction.CW);
                    p.moveTo(9, 17); p.lineTo(15, 17); p.lineTo(17, 7); p.lineTo(14, 6);
                    p.moveTo(3, 12); p.lineTo(11, 12); p.lineTo(12, 17);
                    break;
                case ICON_BACK:
                    p.moveTo(15, 5); p.lineTo(8, 12); p.lineTo(15, 19);
                    break;
                case ICON_BATTERY:
                    p.addRoundRect(new android.graphics.RectF(3, 7, 19, 18), 2, 2, Path.Direction.CW);
                    p.moveTo(21, 11); p.lineTo(21, 14);
                    p.moveTo(11, 9); p.lineTo(9, 13); p.lineTo(13, 12); p.lineTo(11, 16);
                    break;
                case ICON_ENGINE: // gauge needle on a half dial
                    p.addArc(new android.graphics.RectF(3, 6, 21, 24), 180, 180);
                    p.moveTo(12, 15); p.lineTo(16, 10);
                    p.moveTo(3, 15); p.lineTo(21, 15);
                    break;
                case ICON_INFO:
                    p.addCircle(12, 12, 9, Path.Direction.CW);
                    p.moveTo(12, 11); p.lineTo(12, 17);
                    p.moveTo(12, 7.5f); p.lineTo(12, 7.7f);
                    break;
                case ICON_TUNE: // two sliders
                    p.moveTo(4, 8); p.lineTo(20, 8);
                    p.moveTo(4, 16); p.lineTo(20, 16);
                    p.addCircle(9, 8, 2.5f, Path.Direction.CW);
                    p.addCircle(15, 16, 2.5f, Path.Direction.CW);
                    break;
                default:
                    p.addCircle(12, 12, 8, Path.Direction.CW);
            }
            c.drawPath(p, paint);
            c.restore();
        }

        @Override public void setAlpha(int a) { paint.setAlpha(a); invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter f) { paint.setColorFilter(f); invalidateSelf(); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    View navItem(int icon, String label, boolean selected, Runnable action) {
        LinearLayout item = column();
        item.setGravity(Gravity.CENTER);
        item.setMinimumHeight(dp(52));
        item.setPadding(0, dp(6), 0, dp(6));
        int color = selected ? Palette.ACCENT : Palette.MUTED;
        View pill = new View(activity);
        Drawable glyph = icon(icon, color);
        if (selected) {
            GradientDrawable bg = shape(Palette.ACCENT_DIM, 999, 0);
            pill.setBackground(new android.graphics.drawable.LayerDrawable(new Drawable[] { bg, glyph }));
            ((android.graphics.drawable.LayerDrawable) pill.getBackground()).setLayerInset(1, dp(18), dp(4), dp(18), dp(4));
        } else {
            pill.setBackground(new android.graphics.drawable.InsetDrawable(glyph, dp(18), dp(4), dp(18), dp(4)));
        }
        pill.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        item.addView(pill, new LinearLayout.LayoutParams(dp(60), dp(32)));
        TextView t = new TextView(activity);
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setTextColor(selected ? Palette.ACCENT : Palette.MUTED);
        t.setGravity(Gravity.CENTER);
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(2);
        item.addView(t, tlp);
        tap(item, label, action);
        item.setSelected(selected);
        return item;
    }
}
