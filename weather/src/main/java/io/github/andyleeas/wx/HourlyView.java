package io.github.andyleeas.wx;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.text.TextPaint;
import android.view.View;

/**
 * 24 小時：溫度折線／降雨機率（3 小時區間）／預估雨量 mm/h 長條。
 * 機率和雨量分開畫，才看得出「機率高但只是毛毛雨」與「機率不高但一下就是大雨」的差別（標準 2）。
 * 放在 HorizontalScrollView 裡，整條只在資料變更時重畫一次。
 *
 * 12-05 使用者選的 (選樣頁「天氣：其他擠字與截斷」)：
 * - 「Rain chance」「Rain mm/h」小字放在那一排的上面 (原本畫在最左邊 2dp，第一段很短時數字壓在上面)。
 * - 降雨機率的數字太近會打架時上下錯開：數字比較高的那個抬到上一層 (用高度避開，不藏數字)。
 */
final class HourlyView extends View {
    private Wx w;
    private float colW = Ui.dpf(46);
    private final TextPaint pHour = Ui.text(12, Ui.SEC, Ui.regular, Paint.Align.CENTER);
    private final TextPaint pHourNow = Ui.text(12, Ui.WHITE, Ui.medium, Paint.Align.CENTER);
    private final TextPaint pTemp = Ui.text(13, Ui.WHITE, Ui.regular, Paint.Align.CENTER);
    private final TextPaint pPop = Ui.text(12, Ui.SEC, Ui.regular, Paint.Align.CENTER);
    private final TextPaint pPopHi = Ui.text(12, Ui.WHITE, Ui.bold, Paint.Align.CENTER);
    private final TextPaint pMm = Ui.text(10, Ui.SEC, Ui.regular, Paint.Align.CENTER);
    private final TextPaint pRow = Ui.text(10, Ui.TER, Ui.regular, Paint.Align.LEFT);
    private final Paint tempLine = Ui.stroke(Ui.WHITE, 1.5f);
    private final Paint dot = Ui.fill(Ui.WHITE);
    private final Paint dotDim = Ui.fill(Ui.TER);
    private final Paint bracket = Ui.stroke(Ui.FAINT, 1f);
    private final Paint bar = Ui.fill(Ui.WHITE);
    private final Paint midnight = Ui.stroke(Ui.LINE, 1f);
    /** 溫度折線的線段 (x0,y0,x1,y1…)。EVO：4.x 的 drawPath 每次重建都要 CPU 畫成貼圖再上傳，左右捲動時每格都重畫，改用 drawLines。 */
    private final float[] seg = new float[24 * 4];
    private final String[] hourLabel = new String[24], tempLabel = new String[24], mmLabel = new String[24];
    private String[] popLabel = new String[0];
    /** 每一段降雨機率：要不要畫 (括號太短不畫)、數字中心 x、要不要抬到上一層。 */
    private boolean[] popOn = new boolean[0], popUp = new boolean[0];
    private float[] popX = new float[0];
    private boolean anyUp;
    private float tMin, tMax;

    HourlyView(Context c) { super(c); }

    void setWx(Wx w) {
        this.w = w;
        tMin = Float.MAX_VALUE;
        tMax = -Float.MAX_VALUE;
        int n = Math.min(24, w.hT.length);
        for (int i = 0; i < n; i++) {
            long t = w.hT[i];
            int h = Fmt.hour(t);
            hourLabel[i] = i == 0 ? L.t("Now") : (h == 0 ? L.t(Fmt.DOW[Fmt.dow(t)]) : (h < 10 ? "0" + h : String.valueOf(h)));
            float v = w.hTemp[i];
            tempLabel[i] = Float.isNaN(v) ? "" : Math.round(v) + "°";
            if (!Float.isNaN(v)) { tMin = Math.min(tMin, v); tMax = Math.max(tMax, v); }
            float mm = w.hMm[i];
            mmLabel[i] = Float.isNaN(mm) || mm < 0.1f ? "" : Fmt.mm(mm);
        }
        popLabel = new String[w.pV.length];
        for (int i = 0; i < w.pV.length; i++) popLabel[i] = Math.round(w.pV[i]) + "%";
        if (tMin > tMax) { tMin = 0; tMax = 1; }
        requestLayout();
        invalidate();
    }

    @Override
    protected void onMeasure(int wms, int hms) {
        int n = w == null ? 24 : Math.min(24, w.hT.length);
        // 欄寬至少容得下「現在」與「-10°」再加左右各 7dp，字型放大時不互相擠到
        colW = Math.max(Ui.dpf(46), Math.max(pHourNow.measureText(L.t("Now")), pTemp.measureText("-10°")) + Ui.dpf(14));
        layoutPop();
        layoutRows();
        setMeasuredDimension((int) (Ui.dpf(20) * 2 + n * colW), (int) Math.ceil(height));
    }

    // 每一排的位置依字高往下累加（間距 4／8／12／16dp），不寫死
    private float yHour, tTop, tBot, popLblBase, popUpBase, popBase, bracketY, mmLblBase, barMax, barBase, height;

    private static float lh(Paint p) { return p.descent() - p.ascent(); }

    private void layoutRows() {
        yHour = Ui.dpf(4);
        tTop = yHour + lh(pHour) + Ui.dpf(12) + lh(pTemp) + Ui.dpf(4);   // 最高點上方還放得下溫度數字
        tBot = tTop + Ui.dpf(32);
        // 「Rain chance」小字 → (有錯開時) 上一層數字 → 數字 → 括號
        float y = tBot + Ui.dpf(4) + Ui.dpf(12);
        popLblBase = y - pRow.ascent();
        y += lh(pRow) + Ui.dpf(4);
        if (anyUp) {
            popUpBase = y - pPopHi.ascent();
            y += lh(pPopHi) + Ui.dpf(2);
        }
        popBase = y - pPop.ascent();
        bracketY = popBase + pPop.descent() + Ui.dpf(4);
        // 「Rain mm/h」小字 → 長條上的數字 → 長條
        y = bracketY + Ui.dpf(12);
        mmLblBase = y - pRow.ascent();
        y += lh(pRow) + Ui.dpf(4);
        barMax = Ui.dpf(40);
        barBase = y + lh(pMm) + Ui.dpf(4) + barMax;
        height = barBase + Ui.dpf(8);
    }

    private float x(int i) { return Ui.dpf(20) + i * colW + colW / 2; }

    /**
     * 降雨機率數字的位置：括號太短 (< 10dp) 不畫；相鄰兩個數字之間不到 4dp 就把數字比較高的抬到上一層
     * (一樣高就抬後面那個)。上一層也撞到前一個抬上去的，就讓這個留在下面、前一個不動 (很少見)。
     */
    private void layoutPop() {
        int m = w == null ? 0 : w.pV.length;
        popOn = new boolean[m];
        popUp = new boolean[m];
        popX = new float[m];
        anyUp = false;
        if (w == null) return;
        int n = Math.min(24, w.hT.length);
        float left = Ui.dpf(20), right = Ui.dpf(20) + n * colW, gap = Ui.dpf(4);
        int prev = -1, prevUp = -1;
        for (int i = 0; i < m; i++) {
            float x0 = Math.max(left, xt(w.pS[i])) + Ui.dpf(3);
            float x1 = Math.min(right, xt(w.pE[i])) - Ui.dpf(3);
            if (x1 - x0 < Ui.dpf(10)) continue;
            popOn[i] = true;
            popX[i] = (x0 + x1) / 2;
            if (prev >= 0 && !popUp[prev]) {
                float a = popX[prev] + half(prev), b = popX[i] - half(i);
                if (b - a < gap) {
                    int up = w.pV[prev] > w.pV[i] ? prev : i;
                    boolean clash = prevUp >= 0 && popX[up] - half(up) - (popX[prevUp] + half(prevUp)) < gap;
                    if (!clash) {
                        popUp[up] = true;
                        prevUp = up;
                        anyUp = true;
                    }
                }
            }
            prev = i;
        }
    }

    private float half(int i) {
        return (w.pV[i] >= 50 ? pPopHi : pPop).measureText(popLabel[i]) / 2;
    }

    /** 時間 → x（欄位左緣為該小時起點）。 */
    private float xt(long t) {
        if (w.hT.length == 0) return 0;
        return Ui.dpf(20) + (t - w.hT[0]) / 3600f * colW;
    }

    @Override
    protected void onDraw(Canvas c) {
        if (w == null) return;
        int n = Math.min(24, w.hT.length);
        if (height == 0) layoutRows();

        // 跨日分隔
        for (int i = 1; i < n; i++) {
            if (Fmt.hour(w.hT[i]) == 0) c.drawLine(x(i) - colW / 2, Ui.dpf(2), x(i) - colW / 2, barBase, midnight);
        }
        for (int i = 0; i < n; i++) {
            c.drawText(hourLabel[i], x(i), Ui.baseline(pHour, yHour), i == 0 ? pHourNow : pHour);
        }

        // 溫度折線 (斷掉的地方不連)
        float span = Math.max(4f, tMax - tMin);
        int k = 0;
        for (int i = 1; i < n; i++) {
            float a = w.hTemp[i - 1], b = w.hTemp[i];
            if (Float.isNaN(a) || Float.isNaN(b)) continue;
            seg[k++] = x(i - 1);
            seg[k++] = tBot - (a - tMin) / span * (tBot - tTop);
            seg[k++] = x(i);
            seg[k++] = tBot - (b - tMin) / span * (tBot - tTop);
        }
        if (k > 0) c.drawLines(seg, 0, k, tempLine);
        for (int i = 0; i < n; i++) {
            float v = w.hTemp[i];
            if (Float.isNaN(v)) continue;
            float y = tBot - (v - tMin) / span * (tBot - tTop);
            c.drawCircle(x(i), y, Ui.dpf(i == 0 ? 3.5f : 2.2f), dot);
            // 12-05：數字預設在點上面；前後的折線穿過它 (一小時變化很大時) 就改放點下面，下面放得下才換
            float hw = pTemp.measureText(tempLabel[i]) / 2f + Ui.dpf(1);
            float up = y - Ui.dpf(6) - pTemp.descent(), dn = y + Ui.dpf(6) - pTemp.ascent();
            float base = up;
            if (Ui.segHits(seg, k, x(i) - hw, up + pTemp.ascent(), x(i) + hw, up + pTemp.descent())
                    && dn + pTemp.descent() <= tBot + Ui.dpf(14)
                    && !Ui.segHits(seg, k, x(i) - hw, dn + pTemp.ascent(), x(i) + hw, dn + pTemp.descent())) base = dn;
            c.drawText(tempLabel[i], x(i), base, pTemp);
        }

        // 降雨機率：每個區間一段括號，數字置中
        float left = Ui.dpf(20), right = Ui.dpf(20) + n * colW;
        for (int i = 0; i < w.pV.length && i < popOn.length; i++) {
            if (!popOn[i]) continue;
            float x0 = Math.max(left, xt(w.pS[i])) + Ui.dpf(3);
            float x1 = Math.min(right, xt(w.pE[i])) - Ui.dpf(3);
            float yb = bracketY;
            c.drawLine(x0, yb, x1, yb, bracket);
            c.drawLine(x0, yb, x0, yb - Ui.dpf(4), bracket);
            c.drawLine(x1, yb, x1, yb - Ui.dpf(4), bracket);
            TextPaint p = w.pV[i] >= 50 ? pPopHi : pPop;
            c.drawText(popLabel[i], popX[i], popUp[i] ? popUpBase : popBase, p);
        }

        // 雨量 mm/h：對數高度，0.1 mm 以下只畫一個點
        double logMax = Math.log1p(20);
        float bw = colW * 0.34f;
        for (int i = 0; i < n; i++) {
            float mm = w.hMm[i];
            if (Float.isNaN(mm) || mm < 0.1f) {
                c.drawCircle(x(i), barBase - Ui.dpf(1.5f), Ui.dpf(1.2f), dotDim);
                continue;
            }
            float h = (float) (Math.min(1.0, Math.log1p(mm) / logMax) * barMax);
            h = Math.max(h, Ui.dpf(3));
            c.drawRect(x(i) - bw / 2, barBase - h, x(i) + bw / 2, barBase, bar);
            c.drawText(mmLabel[i], x(i), barBase - h - Ui.dpf(4) - pMm.descent(), pMm);
        }
        c.drawText(L.t("Rain chance"), Ui.dpf(20), popLblBase, pRow);
        c.drawText(L.t("Rain mm/h"), Ui.dpf(20), mmLblBase, pRow);
    }
}
