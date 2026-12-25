package local.gearlink;

import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Data tab: live readings, live buffer, export and experimental records. */
final class DataTab {
    interface Host { Components ui(); Session session(); void confirmRolling(); boolean exporting(); void rerender(); }

    private static final int CAPACITY = 10000;
    private final Host host;
    private boolean bikeOpen, recordsOpen;
    private final List<String> keys = new ArrayList<String>();
    private final List<TextView> values = new ArrayList<TextView>();
    private TextView rowsText, packetsText, bikeText;
    private ProgressBar bar;
    private int bikeFrames = -1;

    DataTab(Host host) { this.host = host; }

    void render(LinearLayout page) {
        Components ui = host.ui();
        Session s = host.session();
        keys.clear();
        values.clear();
        bikeFrames = -1;
        bikeText = null;
        ui.heading(page, "Data");
        ui.text(page, "Readings other than RPM are decoded experimentally and may be inaccurate.", 14, Palette.MUTED);

        LinearLayout list = ui.list(page);
        for (Map.Entry<String, String> e : new ArrayList<Map.Entry<String, String>>(s.meter.live.entrySet())) {
            LinearLayout row = ui.row();
            row.setMinimumHeight(ui.dp(48));
            row.setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8));
            TextView k = ui.text(null, e.getKey(), 16, Palette.TEXT);
            row.addView(k, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView v = ui.number(null, "—", 16, Palette.TEXT);
            row.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            list.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            keys.add(e.getKey());
            values.add(v);
        }

        LinearLayout card = ui.card(page, false);
        ui.caption(card, "Live buffer");
        rowsText = ui.number(card, "", 22, Palette.TEXT);
        ui.text(card, "of 10,000 rows", 14, Palette.MUTED);
        bar = new ProgressBar(ui.activity(), null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(CAPACITY);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Palette.MINT));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Palette.LINE));
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        card.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(8)));
        packetsText = ui.text(card, "", 14, Palette.MUTED);

        Runnable export = host::confirmRolling;
        ui.button(page, "Export live CSV", Components.Kind.NEUTRAL, export);
        exportButton = (android.widget.Button) page.getChildAt(page.getChildCount() - 1);
        ui.text(page, "Keep exports private. CSV may include the bike’s VIN.", 14, Palette.MUTED);

        LinearLayout bike = ui.collapsible(page, "Bike Info", bikeOpen, () -> { bikeOpen = !bikeOpen; host.rerender(); });
        if (bike != null) {
            ui.text(bike, "Shows the VIN. Keep screenshots and exports private.", 14, Palette.GOLD);
            bikeText = ui.text(bike, s.meter.bikeInfo(), 14, Palette.TEXT);
            bikeText.setTextIsSelectable(true);
            bikeText.setTypeface(Typeface.MONOSPACE);
            bikeFrames = s.meter.frames;
        }
        LinearLayout rec = ui.collapsible(page, "Received records", recordsOpen, () -> { recordsOpen = !recordsOpen; host.rerender(); });
        if (rec != null) {
            TextView t = ui.text(rec, s.meter.records(), 14, Palette.TEXT);
            t.setTextIsSelectable(true);
            t.setTypeface(Typeface.MONOSPACE);
        }
        refresh();
    }

    private android.widget.Button exportButton;

    void refresh() {
        Session s = host.session();
        if (s == null || rowsText == null) return;
        if (s.meter.live.size() != keys.size()) { host.rerender(); return; }
        long now = SystemClock.elapsedRealtime();
        for (int i = 0; i < keys.size(); i++) {
            String key = keys.get(i);
            String reading = s.meter.fresh(key, now);
            String field = Dashboard.reading(true, reading);
            String text = UiState.value(key, field);
            if (!text.equals("—")) {
                int sp = field.indexOf(' ');
                if (sp >= 0) text += field.substring(sp);
            }
            if (!values.get(i).getText().toString().equals(text)) values.get(i).setText(text);
        }
        int rows = s.meter.rows.size();
        rowsText.setText(String.format(Locale.US, "%,d", rows));
        bar.setProgress(rows);
        packetsText.setText("Packets " + s.packets() + " · Dropped " + s.meter.dropped
                + ". Oldest rows are replaced when full.");
        if (exportButton != null) exportButton.setEnabled(rows > 0 && !host.exporting() && !s.busy());
        if (exportButton != null) exportButton.setAlpha(exportButton.isEnabled() ? 1f : .5f);
        if (bikeText != null && bikeFrames != s.meter.frames) {
            bikeFrames = s.meter.frames;
            bikeText.setText(s.meter.bikeInfo());
        }
    }
}
