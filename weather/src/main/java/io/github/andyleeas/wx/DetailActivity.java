package io.github.andyleeas.wx;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Bundle;
import android.text.TextPaint;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 四宮格的詳細頁：大數字 → 24 小時曲線（含門檻虛線）→ 細項 → 分級表（目前落在哪一級反白）。
 */
public final class DetailActivity extends BaseActivity {
    static final int DEW = 0, GUST = 1, AQI = 2, UV = 3;
    static final String EXTRA = "kind";

    private LinearLayout col;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.theme(this);   // EVO 目前固定深色 (保留呼叫，之後加淺色時用)
        int kind = getIntent().getIntExtra(EXTRA, DEW);
        Wx w = Repo.current != null ? Repo.current : Repo.build();

        ScrollView sv = new ScrollView(this);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.setVerticalScrollBarEnabled(false);
        sv.setBackgroundColor(Ui.BLACK);
        col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, Ui.dp(4), 0, Ui.dp(40));
        sv.addView(col);
        setContentView(sv);
        getWindow().setBackgroundDrawable(null);

        switch (kind) {
            case GUST: gust(w); break;
            case AQI: aqi(w); break;
            case UV: uv(w); break;
            default: dew(w); break;
        }
    }

    // ------------------------------------------------------------------ 各頁
    private void dew(Wx w) {
        header("Dew point");
        hero(Float.isNaN(w.dew) ? "--" : Math.round(w.dew) + "°", Fmt.dewTag(w.dew), !Float.isNaN(w.dew) && w.dew >= 20, w.dewSrc);
        chart(w.hT, w.hDew, 20f, "Muggy", "°", w.hDewSrc);
        rows();
        row("Temperature", Fmt.deg(w.temp));
        row("Humidity", Float.isNaN(w.rh) ? "--" : Math.round(w.rh) + "%");
        row("Feels like", Fmt.deg(w.feels));
        scale(new String[]{"≤ 9°", "10–15°", "16–19°", "20–23°", "24–25°", "≥ 26°"},
                new String[]{"Dry", "Pleasant", "Comfortable", "Muggy", "Very muggy", "Oppressive"},
                Float.isNaN(w.dew) ? -1 : (w.dew >= 26 ? 5 : w.dew >= 24 ? 4 : w.dew >= 20 ? 3 : w.dew >= 16 ? 2 : w.dew >= 10 ? 1 : 0));
    }

    private void gust(Wx w) {
        header("Wind gust");
        int bf = Float.isNaN(w.gust) ? -1 : Fmt.beaufort(w.gust);
        hero(Float.isNaN(w.gust) ? "--" : Fmt.one(w.gust) + " m/s", bf < 0 ? "" : "Force " + bf, bf >= 6, w.gustSrc);
        chart(w.hT, w.hGust, 10.8f, "Force 6", "", "Open-Meteo model");
        rows();
        row("Average wind", Float.isNaN(w.wind) ? "--" : Fmt.one(w.wind) + " m/s · Force " + Fmt.beaufort(w.wind));
        row("Direction", Fmt.dir(w.windDir));
        scale(new String[]{"≤ F3 · < 5.5", "F4 · 5.5–7.9", "F5 · 8.0–10.7", "F6 · 10.8–13.8", "F7 · 13.9–17.1", "≥ F8 · ≥ 17.2"},
                new String[]{"Light", "Moderate", "Fresh", "Strong · hard to cycle", "Near gale", "Gale"},
                bf < 0 ? -1 : Math.max(0, Math.min(5, bf - 3)));
    }

    private void aqi(Wx w) {
        header("Air quality");
        String src = w.aqiSrc;
        if (w.air != null && w.air.time > 0) src += " · " + Fmt.hm(w.air.time);
        hero(w.aqi < 0 ? "--" : String.valueOf(w.aqi), Fmt.aqiTag(w.aqi), w.aqi > 100, src);
        float[] h = new float[w.hT.length];
        Air m = w.airModel;
        for (int i = 0; i < h.length; i++) {
            h[i] = Float.NaN;
            if (m == null) continue;
            for (int k = 0; k < m.hT.length; k++) {
                if (m.hT[k] == w.hT[i]) { if (k < m.hAqi.length && m.hAqi[k] >= 0) h[i] = m.hAqi[k]; break; }
            }
        }
        chart(w.hT, h, 100f, "100", "", "Model forecast · US AQI");
        rows();
        Air a = w.air;
        if (a != null) {
            if (a.pollutant != null && a.pollutant.length() > 0) row("Main pollutant", a.pollutant);
            gas("PM2.5", a.pm25, "µg/m³");
            gas("PM10", a.pm10, "µg/m³");
            gas("Ozone O₃", a.o3, a.unitGas());
            gas("Nitrogen dioxide NO₂", a.no2, a.unitGas());
            gas("Sulfur dioxide SO₂", a.so2, a.unitGas());
            gas("Carbon monoxide CO", a.co, a.unitCo());
        }
        int lv = w.aqi < 0 ? -1 : w.aqi <= 50 ? 0 : w.aqi <= 100 ? 1 : w.aqi <= 150 ? 2 : w.aqi <= 200 ? 3 : w.aqi <= 300 ? 4 : 5;
        scale(new String[]{"0–50", "51–100", "101–150", "151–200", "201–300", "301–500"},
                new String[]{"Good", "Moderate", "Unhealthy for sensitive groups", "Unhealthy", "Very unhealthy", "Hazardous"}, lv);
    }

    private void uv(Wx w) {
        header("UV index");
        hero(Float.isNaN(w.uv) ? "--" : String.valueOf(Math.round(w.uv)), Fmt.uvTag(w.uv), !Float.isNaN(w.uv) && w.uv >= 8,
                (w.uvWhen.length() > 0 ? w.uvWhen + " · " : "") + w.uvSrc);
        chart(w.hT, w.hUv, 8f, "Very high", "", "Open-Meteo model");
        rows();
        float now = w.hUv.length > 0 ? w.hUv[0] : Float.NaN;
        row("Now", Float.isNaN(now) ? "--" : Fmt.one(now));
        float u = w.uv;
        scale(new String[]{"0–2", "3–5", "6–7", "8–10", "≥ 11"},
                new String[]{"Low", "Moderate", "High", "Very high", "Extreme"},
                Float.isNaN(u) ? -1 : (u >= 11 ? 4 : u >= 8 ? 3 : u >= 6 ? 2 : u >= 3 ? 1 : 0));
    }

    // ------------------------------------------------------------------ 元件
    private void header(String title) { col.addView(pageHeader(title)); }

    private void hero(String value, String tag, boolean hot, String src) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.BOTTOM);
        r.setPadding(Ui.dp(20), Ui.dp(8), Ui.dp(20), 0);
        TextView v = Ui.tv(this, 64, Ui.WHITE, Ui.thin);
        v.setText(value);
        r.addView(v);
        if (tag != null && tag.length() > 0) {
            TextView t = Ui.tv(this, 15, hot ? Ui.BLACK : Ui.SEC, Ui.medium);
            t.setText(tag);
            if (hot) {
                t.setBackgroundColor(Ui.WHITE);
                t.setPadding(Ui.dp(8), Ui.dp(3), Ui.dp(8), Ui.dp(3));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = Ui.dp(12);
            lp.bottomMargin = Ui.dp(14);
            r.addView(t, lp);
        }
        col.addView(r);
        TextView s = Ui.tv(this, 11, Ui.TER, Ui.regular);
        s.setText(src);
        s.setPadding(Ui.dp(20), Ui.dp(4), Ui.dp(20), 0);
        col.addView(s);
    }

    private void label(String s) {
        TextView t = Ui.tv(this, 13, Ui.WHITE, Ui.medium);
        t.setText(s);
        Ui.spacing(t, 0.04f);
        t.setPadding(Ui.dp(20), Ui.dp(30), Ui.dp(20), Ui.dp(8));
        col.addView(t);
    }

    private void chart(long[] t, float[] v, float thr, String thrLabel, String unit, String src) {
        label("24 hours");
        col.addView(new Chart(this, t, v, thr, thrLabel, unit));
        TextView s = Ui.tv(this, 11, Ui.TER, Ui.regular);
        s.setText(src);
        s.setPadding(Ui.dp(20), Ui.dp(6), Ui.dp(20), 0);
        col.addView(s);
    }

    private void rows() { col.addView(spacer(Ui.dp(22))); }

    private View spacer(int h) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, h));
        return v;
    }

    private void row(String k, String val) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setPadding(Ui.dp(20), Ui.dp(12), Ui.dp(20), Ui.dp(12));
        TextView a = Ui.tv(this, 15, Ui.SEC, Ui.regular);
        a.setText(k);
        r.addView(a, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView b = Ui.tv(this, 15, Ui.WHITE, Ui.regular);
        b.setText(val);
        r.addView(b);
        col.addView(r);
        col.addView(line());
    }

    private void gas(String k, float v, String unit) {
        if (Float.isNaN(v)) return;
        row(k, Fmt.one(v) + " " + unit);
    }

    private View line() {
        View v = new View(this);
        v.setBackgroundColor(Ui.LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(0.5f)));
        lp.leftMargin = lp.rightMargin = Ui.dp(20);
        v.setLayoutParams(lp);
        return v;
    }

    /** 分級表：目前所在的那一級整列反白。 */
    private void scale(String[] range, String[] name, int cur) {
        label("Scale");
        for (int i = 0; i < range.length; i++) {
            boolean on = i == cur;
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setPadding(Ui.dp(12), Ui.dp(9), Ui.dp(12), Ui.dp(9));
            if (on) r.setBackgroundColor(Ui.WHITE);
            TextView a = Ui.tv(this, 14, on ? Ui.BLACK : Ui.SEC, on ? Ui.medium : Ui.regular);
            a.setText(range[i]);
            r.addView(a, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            TextView b = Ui.tv(this, 14, on ? Ui.BLACK : Ui.WHITE, on ? Ui.medium : Ui.regular);
            b.setText(name[i]);
            r.addView(b);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = lp.rightMargin = Ui.dp(8);
            col.addView(r, lp);
        }
    }

    // ------------------------------------------------------------------ 曲線
    /** 24 小時折線：現在、最高、最低三個點標數值，門檻畫成虛線。 */
    private static final class Chart extends View {
        private final long[] t;
        private final float[] v;
        private final float thr;
        private final String thrLabel, unit;
        private final Paint ln = Ui.stroke(Ui.WHITE, 1.5f);
        private final Paint dash = Ui.stroke(Ui.ink(0x66), 1f);
        private final Paint dot = Ui.fill(Ui.WHITE), hole = Ui.fill(Ui.BLACK);
        private final TextPaint pVal = Ui.text(12, Ui.WHITE, Ui.medium, Paint.Align.CENTER);
        private final TextPaint pAxis = Ui.text(11, Ui.TER, Ui.regular, Paint.Align.CENTER);
        private final TextPaint pThr = Ui.text(10, Ui.SEC, Ui.regular, Paint.Align.LEFT);   // 12-05 使用者：門檻字一律放左邊 (放右上會和最高點的數字疊在一起)
        /** 折線、門檻虛線的線段 (EVO：4.x 的 drawPath／DashPathEffect 走 CPU，改 drawLines)。 */
        private float[] seg = new float[0], dashSeg = new float[0];
        private int dashN = -1, dashW;
        private final int[] mark = new int[3];
        private float lo, hi;
        private int iMax = -1, iMin = -1;

        Chart(Context c, long[] t, float[] v, float thr, String thrLabel, String unit) {
            super(c);
            this.t = t;
            this.v = v;
            this.thr = thr;
            this.thrLabel = thrLabel;
            this.unit = unit;
            lo = Float.MAX_VALUE;
            hi = -Float.MAX_VALUE;
            for (int i = 0; i < v.length; i++) {
                if (Float.isNaN(v[i])) continue;
                if (v[i] < lo) { lo = v[i]; iMin = i; }
                if (v[i] > hi) { hi = v[i]; iMax = i; }
            }
            if (iMax < 0) { lo = 0; hi = 1; }
            // 門檻在資料範圍附近才納入刻度，太遠就不畫（避免曲線被壓扁）
            if (!Float.isNaN(thr) && thr <= hi + (hi - lo + 1) * 1.5f) { lo = Math.min(lo, thr); hi = Math.max(hi, thr); }
            float pad = Math.max(0.5f, (hi - lo) * 0.12f);
            lo -= pad;
            hi += pad;
        }

        private boolean showThr() { return !Float.isNaN(thr) && thr >= lo && thr <= hi; }

        @Override
        protected void onMeasure(int wms, int hms) {
            setMeasuredDimension(MeasureSpec.getSize(wms), Ui.dp(150));
        }

        private float x(int i) {
            float l = Ui.dpf(28), r = getWidth() - Ui.dpf(28);
            return v.length <= 1 ? l : l + (r - l) * i / (v.length - 1f);
        }

        private float y(float val) {
            float top = Ui.dpf(22), bot = getHeight() - Ui.dpf(26);
            return bot - (val - lo) / (hi - lo) * (bot - top);
        }

        private String fmt(float val) {
            return (Math.abs(val) >= 10 || unit.equals("°") ? String.valueOf(Math.round(val)) : Fmt.one(val)) + unit;
        }

        @Override
        protected void onDraw(Canvas c) {
            if (iMax < 0) {
                c.drawText("No data", getWidth() / 2f, getHeight() / 2f, pAxis);
                return;
            }
            if (showThr()) {
                float ty = y(thr);
                // 虛線 3dp／3dp，寬度變了才重算
                if (dashW != getWidth()) {
                    dashW = getWidth();
                    float x0 = Ui.dpf(20), x1 = getWidth() - Ui.dpf(20), on = Ui.dpf(3);
                    int cnt = Math.max(0, (int) ((x1 - x0) / (2 * on)) + 1);
                    dashSeg = new float[cnt * 4];
                    int k = 0;
                    for (int i = 0; i < cnt; i++) {
                        float a = x0 + i * 2 * on;
                        dashSeg[k++] = a;
                        dashSeg[k++] = 0;
                        dashSeg[k++] = Math.min(x1, a + on);
                        dashSeg[k++] = 0;
                    }
                    dashN = k;
                }
                c.save();
                c.translate(0, ty);
                if (dashN > 0) c.drawLines(dashSeg, 0, dashN, dash);
                c.restore();
                // 左邊第一個點 (現在) 的數字剛好在門檻線附近時，門檻字改放線的下面，不要疊在一起
                float base = ty - Ui.dpf(4);
                if (v.length > 0 && !Float.isNaN(v[0])) {
                    float nb = y(v[0]) - Ui.dpf(8), nw = pVal.measureText(fmt(v[0])) / 2f;
                    boolean xHit = x(0) - nw < Ui.dpf(20) + pThr.measureText(thrLabel) + Ui.dpf(4);
                    boolean yHit = Math.abs(nb - base) < (pVal.descent() - pVal.ascent());
                    if (xHit && yHit) base = ty + Ui.dpf(4) - pThr.ascent();
                }
                c.drawText(thrLabel, Ui.dpf(20), base, pThr);
            }
            if (seg.length < v.length * 4) seg = new float[v.length * 4];
            int sn = 0;
            for (int i = 1; i < v.length; i++) {
                if (Float.isNaN(v[i - 1]) || Float.isNaN(v[i])) continue;
                seg[sn++] = x(i - 1);
                seg[sn++] = y(v[i - 1]);
                seg[sn++] = x(i);
                seg[sn++] = y(v[i]);
            }
            if (sn > 0) c.drawLines(seg, 0, sn, ln);
            mark[0] = 0;
            mark[1] = iMax;
            mark[2] = iMin;
            for (int k = 0; k < mark.length; k++) {
                int i = mark[k];
                if (i < 0 || i >= v.length || Float.isNaN(v[i])) continue;
                if (k > 0 && i == 0) continue;
                if (k == 2 && i == iMax) continue;
                float px = x(i), py = y(v[i]);
                c.drawCircle(px, py, Ui.dpf(3.5f), dot);
                if (i == 0) c.drawCircle(px, py, Ui.dpf(1.5f), hole);
                boolean below = k == 2 && i != 0;
                c.drawText(fmt(v[i]), px, below ? py + Ui.dpf(16) : py - Ui.dpf(8), pVal);
            }
            float by = getHeight() - Ui.dpf(6);
            for (int i = 0; i < t.length && i < v.length; i += 3) {
                int h = Fmt.hour(t[i]);
                c.drawText(i == 0 ? "Now" : (h < 10 ? "0" + h : String.valueOf(h)), x(i), by, pAxis);
            }
        }
    }
}
