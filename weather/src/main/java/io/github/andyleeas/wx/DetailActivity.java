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

        switch (kind) {
            case GUST: gust(w); break;
            case AQI: aqi(w); break;
            case UV: uv(w); break;
            default: dew(w); break;
        }
    }

    // ------------------------------------------------------------------ 各頁
    private void dew(Wx w) {
        header(L.t("Dew point"));
        hero(Float.isNaN(w.dew) ? "--" : Math.round(w.dew) + "°", Fmt.dewTag(w.dew), !Float.isNaN(w.dew) && w.dew >= 20, w.dewSrc);
        chart(w.hT, w.hDew, 20f, L.p("Muggy", "悶熱"), "°", w.hDewSrc);
        rows();
        row(L.t("Temperature"), Fmt.deg(w.temp));
        row(L.t("Humidity"), Float.isNaN(w.rh) ? "--" : Math.round(w.rh) + "%");
        row(L.t("Feels like"), Fmt.deg(w.feels));
        scale(new String[]{"≤ 9°", "10–15°", "16–19°", "20–23°", "24–25°", "≥ 26°"},
                L.zh() ? new String[]{"乾燥", "舒爽", "舒適", "悶熱", "很悶熱", "極度悶熱"} : new String[]{"Dry", "Pleasant", "Comfortable", "Muggy", "Very muggy", "Oppressive"},
                Float.isNaN(w.dew) ? -1 : (w.dew >= 26 ? 5 : w.dew >= 24 ? 4 : w.dew >= 20 ? 3 : w.dew >= 16 ? 2 : w.dew >= 10 ? 1 : 0));
    }

    private void gust(Wx w) {
        header(L.t("Wind gust"));
        int bf = Float.isNaN(w.gust) ? -1 : Fmt.beaufort(w.gust);
        hero(Float.isNaN(w.gust) ? "--" : Fmt.one(w.gust) + " m/s", bf < 0 ? "" : L.p("Force " + bf, bf + " 級"), bf >= 6, w.gustSrc);
        chart(w.hT, w.hGust, 10.8f, L.p("Force 6", "6 級"), "", L.t("Open-Meteo model"));
        rows();
        row(L.t("Average wind"), Float.isNaN(w.wind) ? "--" : Fmt.one(w.wind) + L.p(" m/s · Force " + Fmt.beaufort(w.wind), " m/s · " + Fmt.beaufort(w.wind) + " 級"));
        row(L.t("Direction"), Fmt.dir(w.windDir));
        scale(new String[]{"≤ F3 · < 5.5", "F4 · 5.5–7.9", "F5 · 8.0–10.7", "F6 · 10.8–13.8", "F7 · 13.9–17.1", "≥ F8 · ≥ 17.2"},
                L.zh() ? new String[]{"微風", "和風", "清勁風", "強風 · 騎車吃力", "疾風", "大風"} : new String[]{"Light", "Moderate", "Fresh", "Strong · hard to cycle", "Near gale", "Gale"},
                bf < 0 ? -1 : Math.max(0, Math.min(5, bf - 3)));
    }

    private void aqi(Wx w) {
        header(L.t("Air quality"));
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
        chart(w.hT, h, 100f, "100", "", L.t("Model forecast · US AQI"));
        rows();
        Air a = w.air;
        if (a != null) {
            if (a.pollutant != null && a.pollutant.length() > 0) row(L.t("Main pollutant"), a.pollutant);
            gas("PM2.5", a.pm25, "µg/m³");
            gas("PM10", a.pm10, "µg/m³");
            gas(L.t("Ozone O₃"), a.o3, a.unitGas());
            gas(L.t("Nitrogen dioxide NO₂"), a.no2, a.unitGas());
            gas(L.t("Sulfur dioxide SO₂"), a.so2, a.unitGas());
            gas(L.t("Carbon monoxide CO"), a.co, a.unitCo());
        }
        int lv = w.aqi < 0 ? -1 : w.aqi <= 50 ? 0 : w.aqi <= 100 ? 1 : w.aqi <= 150 ? 2 : w.aqi <= 200 ? 3 : w.aqi <= 300 ? 4 : 5;
        scale(new String[]{"0–50", "51–100", "101–150", "151–200", "201–300", "301–500"},
                L.zh() ? new String[]{"良好", "普通", "對敏感族群不健康", "對所有族群不健康", "非常不健康", "危害"} : new String[]{"Good", "Moderate", "Unhealthy for sensitive groups", "Unhealthy", "Very unhealthy", "Hazardous"}, lv);
    }

    private void uv(Wx w) {
        header(L.t("UV index"));
        hero(Float.isNaN(w.uv) ? "--" : String.valueOf(Math.round(w.uv)), Fmt.uvTag(w.uv), !Float.isNaN(w.uv) && w.uv >= 8,
                (w.uvWhen.length() > 0 ? w.uvWhen + " · " : "") + w.uvSrc);
        chart(w.hT, w.hUv, 8f, L.p("Very high", "過量"), "", L.t("Open-Meteo model"));
        rows();
        float now = w.hUv.length > 0 ? w.hUv[0] : Float.NaN;
        row(L.t("Now"), Float.isNaN(now) ? "--" : Fmt.one(now));
        float u = w.uv;
        scale(new String[]{"0–2", "3–5", "6–7", "8–10", "≥ 11"},
                L.zh() ? new String[]{"低量", "中量", "高量", "過量", "危險"} : new String[]{"Low", "Moderate", "High", "Very high", "Extreme"},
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
        label(L.t("24 hours"));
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
        label(L.t("Scale"));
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
        private final boolean[] markOn = new boolean[3];
        private final float[] markB = new float[3], markR = new float[12];
        private final TextPaint pThrC = Ui.text(10, Ui.SEC, Ui.regular, Paint.Align.CENTER);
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
                c.drawText(L.t("No data"), getWidth() / 2f, getHeight() / 2f, pAxis);
                return;
            }
            // 折線先算好：小字 (門檻、數值) 放的位置要閃開它
            if (seg.length < v.length * 4) seg = new float[v.length * 4];
            int sn = 0;
            for (int i = 1; i < v.length; i++) {
                if (Float.isNaN(v[i - 1]) || Float.isNaN(v[i])) continue;
                seg[sn++] = x(i - 1);
                seg[sn++] = y(v[i - 1]);
                seg[sn++] = x(i);
                seg[sn++] = y(v[i]);
            }
            // 三個點 (現在、最高、最低) 的數字：預設現在、最高在點上面，最低在點下面；被折線壓到就換到另一邊 (另一邊也壓到才維持)
            mark[0] = 0;
            mark[1] = iMax;
            mark[2] = iMin;
            int nm = 0;
            float th = pVal.descent() - pVal.ascent();
            for (int k = 0; k < mark.length; k++) {
                int i = mark[k];
                markOn[k] = !(i < 0 || i >= v.length || Float.isNaN(v[i]) || (k > 0 && i == 0) || (k == 2 && i == iMax));
                if (!markOn[k]) continue;
                float px = x(i), py = y(v[i]), hw = pVal.measureText(fmt(v[i])) / 2f + Ui.dpf(2);
                float upB = py - Ui.dpf(8), dnB = py + Ui.dpf(16);
                boolean below = k == 2 && i != 0;
                float b0 = below ? dnB : upB, b1 = below ? upB : dnB;
                if (Ui.segHits(seg, sn, px - hw, b0 + pVal.ascent(), px + hw, b0 + pVal.descent())
                        && !Ui.segHits(seg, sn, px - hw, b1 + pVal.ascent(), px + hw, b1 + pVal.descent())) b0 = b1;
                markB[k] = b0;
                markR[nm * 4] = px - hw;
                markR[nm * 4 + 1] = b0 + pVal.ascent();
                markR[nm * 4 + 2] = px + hw;
                markR[nm * 4 + 3] = b0 + pVal.descent();
                nm++;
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
                // 門檻字 (12-05 使用者：放左邊；被折線或數字壓到時自動閃開)：依序試 左上、左下、右上、右下，
                // 第一個不碰到折線、點、數字的位置就用；都會碰到就用碰到最少的 (左上優先)
                float tw = pThr.measureText(thrLabel), pad = Ui.dpf(2);
                float bestX = Ui.dpf(20), bestB = ty - Ui.dpf(4);
                int bestHits = Integer.MAX_VALUE;
                for (int cnd = 0; cnd < 4; cnd++) {
                    float lx = cnd < 2 ? Ui.dpf(20) : getWidth() - Ui.dpf(20) - tw;
                    float lb = cnd % 2 == 0 ? ty - Ui.dpf(4) : ty + Ui.dpf(4) - pThr.ascent();
                    float l = lx - pad, tp = lb + pThr.ascent() - pad, r = lx + tw + pad, bt = lb + pThr.descent() + pad;
                    int hits = Ui.segHits(seg, sn, l, tp, r, bt) ? 2 : 0;
                    for (int m = 0; m < nm; m++) {
                        if (markR[m * 4] < r && markR[m * 4 + 2] > l && markR[m * 4 + 1] < bt && markR[m * 4 + 3] > tp) hits++;
                    }
                    if (hits < bestHits) {
                        bestHits = hits;
                        bestX = lx;
                        bestB = lb;
                        if (hits == 0) break;
                    }
                }
                c.drawText(thrLabel, bestX + tw / 2f, bestB, pThrC);
            }
            if (sn > 0) c.drawLines(seg, 0, sn, ln);
            for (int k = 0; k < mark.length; k++) {
                if (!markOn[k]) continue;
                int i = mark[k];
                float px = x(i), py = y(v[i]);
                c.drawCircle(px, py, Ui.dpf(3.5f), dot);
                if (i == 0) c.drawCircle(px, py, Ui.dpf(1.5f), hole);
                c.drawText(fmt(v[i]), px, markB[k], pVal);
            }
            float by = getHeight() - Ui.dpf(6);
            for (int i = 0; i < t.length && i < v.length; i += 3) {
                int h = Fmt.hour(t[i]);
                c.drawText(i == 0 ? L.t("Now") : (h < 10 ? "0" + h : String.valueOf(h)), x(i), by, pAxis);
            }
        }
    }
}
