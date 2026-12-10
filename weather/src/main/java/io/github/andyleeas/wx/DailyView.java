package io.github.andyleeas.wx;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/**
 * 一週：日期／天氣描述／降雨機率（雨滴＋%）／最低—最高溫度條。
 * 溫度條：灰色軌道＝這一週的最低到最高（兩端標刻度），白色段＝當天的最低到最高，
 * 所以白段越靠右越熱、越長日夜溫差越大；今天那條上的黑點是現在的氣溫。
 *
 * 12-05 使用者選的版本 (選樣頁「BW Weather 7 days 選樣」)：
 * - 標題兩行：上一行 Rain／Lo／Week range／Hi (四個標題同一行)，下一行這一週的最低、最高 (在 Lo、Hi 正下方)。
 *   (12-05 晚改：原本 Lo／Hi 在第二行、整週的數字標在溫度條兩端；12-05 夜 Rain 也移上來。)
 * - 對齊 (12-05 夜，使用者截圖：標題看起來歪)：每天的數字照「看得到的右緣」靠右 (`Ui.inkRight`)；
 *   欄位標題和整週數字**置中在那一欄上** (欄＝那一欄最寬的數字，降雨欄含雨滴)，照筆畫置中 (`Ui.inkMid`)。
 *   原本標題也靠右：短的「Lo」疊在長的「22°」右半邊，中心差 6～8.5dp，看起來往右歪。
 * - 描述太長被「…」切掉的那一列，點一下展開：日期、降雨、溫度條移到第一行，描述獨立一行用整列寬 (可換行)，
 *   那一列往下長；再點收起。一次只開一列，開合 220ms，位置和透明度都連續變化。
 */
final class DailyView extends View {
    private Wx w;
    private float rowH = Ui.dpf(54), headH = Ui.dpf(26);
    private final float P = Ui.dpf(20);
    private final TextPaint pDay = Ui.text(16, Ui.WHITE, Ui.regular, Paint.Align.LEFT);
    private final TextPaint pText = Ui.text(11, Ui.TER, Ui.regular, Paint.Align.LEFT);
    private final TextPaint pPop = Ui.text(13, Ui.SEC, Ui.regular, Paint.Align.RIGHT);
    private final TextPaint pPopHi = Ui.text(13, Ui.WHITE, Ui.bold, Paint.Align.RIGHT);
    private final TextPaint pMin = Ui.text(16, Ui.SEC, Ui.regular, Paint.Align.RIGHT);
    private final TextPaint pMax = Ui.text(16, Ui.WHITE, Ui.regular, Paint.Align.RIGHT);
    private final TextPaint pHeadC = Ui.text(10, Ui.TER, Ui.regular, Paint.Align.CENTER);
    private final Paint track = Ui.fill(Ui.FAINT), seg = Ui.fill(Ui.WHITE);
    private final Paint line = Ui.stroke(Ui.LINE, 1);
    private final Paint drop = Ui.fill(Ui.SEC), dropHi = Ui.fill(Ui.WHITE);
    private final Paint nowFill = Ui.fill(Ui.BLACK), nowRing = Ui.stroke(Ui.WHITE, 1.5f);
    private final Path dropPath = new Path();
    private final RectF r = new RectF();
    private final Paint fPress = Ui.fill(Ui.ink(0x14));
    private final TextPaint pFull = Ui.text(11, Ui.TER, Ui.regular, Paint.Align.LEFT);
    /** 每一列：描述有沒有被截斷、展開時整列寬的排版、展開的程度 (0～1)。 */
    private boolean[] cut = new boolean[0];
    private StaticLayout[] full = new StaticLayout[0];
    private float[] open = new float[0];
    private int target = -1, pressed = -1;
    private android.animation.ValueAnimator anim;
    private float downX, downY;
    private final int slop;
    private String[] day = new String[0], text = new String[0], pop = new String[0], mn = new String[0], mx = new String[0];
    private String sLo = "", sHi = "";
    /** 靠右的字要補的位移 (`Ui.inkRight`)，排版時算好，onDraw 不量字。 */
    private float[] oPop = new float[0], oMn = new float[0], oMx = new float[0];
    /** 欄寬 (那一欄最寬的筆畫，降雨含雨滴) 和標題、整週數字的筆畫中心 (`Ui.inkMid`)。 */
    private float wPop, wMn, wMx, cRain, cLoT, cHiT, cLo, cHi;
    private final TextPaint pHeadL = Ui.text(10, Ui.TER, Ui.regular, Paint.Align.LEFT);
    private float lo, hi;

    DailyView(Context c) {
        super(c);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        // 雨滴：高 9dp，尖端朝上，原點在底部圓心
        float s = Ui.dpf(1);
        dropPath.moveTo(0, -9 * s);
        dropPath.cubicTo(1.5f * s, -6.5f * s, 3.6f * s, -4.6f * s, 3.6f * s, -2.4f * s);
        dropPath.cubicTo(3.6f * s, -0.4f * s, 2f * s, 1.2f * s, 0, 1.2f * s);
        dropPath.cubicTo(-2f * s, 1.2f * s, -3.6f * s, -0.4f * s, -3.6f * s, -2.4f * s);
        dropPath.cubicTo(-3.6f * s, -4.6f * s, -1.5f * s, -6.5f * s, 0, -9 * s);
        dropPath.close();
    }

    void setWx(Wx w) {
        boolean same = this.w != null && w != null && this.w.dT.length == w.dT.length;
        this.w = w;
        if (!same) {   // 天數變了 (換地點) 才收起；同一地點更新時展開的那列保持展開
            if (anim != null) anim.cancel();
            target = -1;
        }
        layoutText();
        requestLayout();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int nw, int nh, int ow, int oh) {
        if (nw != ow && w != null) layoutText();
    }

    private float barRight() { return (getWidth() > 0 ? getWidth() : Ui.screenW) - P - Ui.dpf(40); }

    private float barW() { return Ui.dpf(92); }

    /** 降雨欄的右緣：12-05 使用者要往左 8dp (原本 48dp)，和最低溫拉開到約 16dp。 */
    private float popRight() { return barRight() - barW() - Ui.dpf(56); }

    private void layoutText() {
        int n = w.dT.length;
        if (open.length != n) open = new float[n];
        if (target >= n) target = -1;
        cut = new boolean[n];
        full = new StaticLayout[n];
        int fullW = Math.max(1, Math.round((getWidth() > 0 ? getWidth() : Ui.screenW) - 2 * P));
        day = new String[n];
        text = new String[n];
        pop = new String[n];
        mn = new String[n];
        mx = new String[n];
        oPop = new float[n];
        oMn = new float[n];
        oMx = new float[n];
        lo = Float.MAX_VALUE;
        hi = -Float.MAX_VALUE;
        // 收起時描述 (灰色小字) 寫到降雨欄左邊為止：留「100%」＋雨滴＋8dp 的空 (照字型量，字放大也不會疊)
        float popW = pPopHi.measureText("100%") + Ui.dpf(7) + Ui.dpf(3.6f) + Ui.dpf(8);
        float textW = popRight() - popW - P;
        for (int i = 0; i < n; i++) {
            day[i] = i == 0 ? L.t("Today") : L.t(Fmt.DOW[Fmt.dow(w.dT[i] + 43200)]);   // 英文 Tomorrow 太長，窄螢幕會壓到降雨機率
            String t = w.dText[i] == null ? "" : w.dText[i];
            text[i] = TextUtils.ellipsize(t, pText, Math.max(0, textW), TextUtils.TruncateAt.END).toString();
            cut[i] = !text[i].equals(t);
            if (cut[i]) full[i] = new StaticLayout(t, pFull, fullW, Layout.Alignment.ALIGN_NORMAL, 1f, Ui.dpf(3), false);
            else {
                open[i] = 0;
                if (target == i) target = -1;
            }
            float p = w.dPop[i];
            pop[i] = Float.isNaN(p) || p < 10 ? "" : Math.round(p) + "%";
            mn[i] = Fmt.deg(w.dMin[i]);
            mx[i] = Fmt.deg(w.dMax[i]);
            oPop[i] = Ui.inkRight(w.dPop[i] >= 50 ? pPopHi : pPop, pop[i]);
            oMn[i] = Ui.inkRight(pMin, mn[i]);
            oMx[i] = Ui.inkRight(pMax, mx[i]);
            if (!Float.isNaN(w.dMin[i])) lo = Math.min(lo, w.dMin[i]);
            if (!Float.isNaN(w.dMax[i])) hi = Math.max(hi, w.dMax[i]);
        }
        if (lo > hi) { lo = 0; hi = 1; }
        // 欄寬：每天的數字靠右，欄的左緣＝最寬那個的左緣。降雨：雨滴左緣到數字右緣 (同 onDraw 的位置)
        float gap = Ui.dpf(7) + Ui.dpf(3.6f);
        wPop = wMn = wMx = 0;
        for (int i = 0; i < n; i++) {
            if (pop[i].length() > 0) {
                TextPaint pp = w.dPop[i] >= 50 ? pPopHi : pPop;
                wPop = Math.max(wPop, pp.measureText(pop[i]) - oPop[i] + gap);
            }
            wMn = Math.max(wMn, Ui.inkWidth(pMin, mn[i]));
            wMx = Math.max(wMx, Ui.inkWidth(pMax, mx[i]));
        }
        if (wPop == 0) wPop = pPop.measureText("20%") - Ui.inkRight(pPop, "20%") + gap;   // 這週都沒雨：照一般寬度
        sLo = Math.round(lo) + "°";
        sHi = Math.round(hi) + "°";
        cRain = Ui.inkMid(pHeadL, L.t("Rain"));
        cLoT = Ui.inkMid(pHeadL, L.t("Lo"));
        cHiT = Ui.inkMid(pHeadL, L.t("Hi"));
        cLo = Ui.inkMid(pHeadL, sLo);
        cHi = Ui.inkMid(pHeadL, sHi);
    }

    private static float lh(Paint p) { return p.descent() - p.ascent(); }

    /** 列高依字高：上下各 12dp ＋ 日期 ＋ 4dp ＋ 天氣描述，最少 54dp。標題兩行：欄位名稱、4dp、整週數字，下面 8dp。 */
    private void layoutRows() {
        rowH = Math.max(Ui.dpf(54), Ui.dpf(24) + lh(pDay) + Ui.dpf(4) + lh(pText));
        headH = 2 * lh(pHeadC) + Ui.dpf(4) + Ui.dpf(12);
    }

    /** 展開時的列高：上 12、日期、4、整列寬的描述 (可能好幾行)、下 12。 */
    private float openH(int i) {
        if (i >= full.length || full[i] == null) return rowH;
        return Math.max(rowH, Ui.dpf(24) + lh(pDay) + Ui.dpf(4) + full[i].getHeight());
    }

    private float rowH(int i) {
        float t = i < open.length ? open[i] : 0;
        return t <= 0 ? rowH : rowH + (openH(i) - rowH) * t;
    }

    private float totalH() {
        float h = headH + Ui.dpf(2);
        int n = w == null ? 7 : w.dT.length;
        for (int i = 0; i < n; i++) h += w == null ? rowH : rowH(i);
        return h;
    }

    private int rowAt(float y) {
        if (w == null || y < headH) return -1;
        float top = headH;
        for (int i = 0; i < day.length; i++) {
            float h = rowH(i);
            if (y < top + h) return i;
            top += h;
        }
        return -1;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                int i = rowAt(e.getY());
                if (i < 0 || !cut[i]) return false;   // 描述沒被切掉的列不用展開
                downX = e.getX();
                downY = e.getY();
                pressed = i;
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (pressed >= 0 && (Math.abs(e.getX() - downX) > slop || Math.abs(e.getY() - downY) > slop)) {
                    pressed = -1;
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP: {
                int i = pressed;
                pressed = -1;
                invalidate();
                if (i >= 0 && rowAt(e.getY()) == i) {
                    playSoundEffect(android.view.SoundEffectConstants.CLICK);
                    toggle(i);
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                pressed = -1;
                invalidate();
                return true;
        }
        return super.onTouchEvent(e);
    }

    /** 點一列：展開那一列 (別列開著就同時收起)，再點同一列收起。 */
    private void toggle(int i) {
        target = target == i ? -1 : i;
        if (anim != null) anim.cancel();
        final float[] from = open.clone();
        anim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(220);
        anim.setInterpolator(Fold.curve());
        anim.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator a) {
                float k = (Float) a.getAnimatedValue();
                for (int j = 0; j < open.length && j < from.length; j++) {
                    float to = j == target ? 1f : 0f;
                    open[j] = from[j] + (to - from[j]) * k;
                }
                requestLayout();
                invalidate();
            }
        });
        anim.start();
    }

    /** 讓一行字的視覺中心落在 mid。 */
    private static float centerBase(Paint p, float mid) { return mid - (p.ascent() + p.descent()) / 2; }

    @Override
    protected void onMeasure(int wms, int hms) {
        layoutRows();
        setMeasuredDimension(MeasureSpec.getSize(wms), (int) Math.ceil(totalH()));
    }

    private float bx(float t, float bl, float br) {
        return bl + Ui.clamp((t - lo) / Math.max(1f, hi - lo), 0, 1) * (br - bl);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (w == null) return;
        int W = getWidth();
        float br = barRight(), bl = br - barW();
        float popR = popRight();

        // 欄位標題兩行 (12-05 夜)：上一行 Rain／Lo／Week range／Hi 同一行；下一行這一週的最低、最高。
        // 每天的數字靠右 (最低欄右緣 bl-10、最高欄 W-P、降雨 popR)；標題和整週數字置中在那一欄 (欄＝最寬的數字)
        float minR = bl - Ui.dpf(10), maxR = W - P;
        float xPop = popR - wPop / 2, xMn = minR - wMn / 2, xMx = maxR - wMx / 2;
        float hy = headH - Ui.dpf(8) - pHeadC.descent(), hy1 = hy - lh(pHeadC) - Ui.dpf(4);
        c.drawText(L.t("Rain"), xPop - cRain, hy1, pHeadL);
        c.drawText(L.t("Lo"), xMn - cLoT, hy1, pHeadL);
        c.drawText(L.t("Week range"), (bl + br) / 2, hy1, pHeadC);
        c.drawText(L.t("Hi"), xMx - cHiT, hy1, pHeadL);
        c.drawText(sLo, xMn - cLo, hy, pHeadL);
        c.drawText(sHi, xMx - cHi, hy, pHeadL);

        float y = headH;
        for (int i = 0; i < day.length; i++) {
            float h = rowH(i), t = i < open.length ? open[i] : 0;
            if (pressed == i) c.drawRect(0, y, W, y + h, fPress);
            c.drawLine(P, y, W - P, y, line);
            // 收起：日期＋天氣描述當成一組，在列中垂直置中，數字對列的中線。
            // 展開：日期貼上緣 12dp，數字對日期那一行，描述在下面用整列寬。兩種位置依 t 連續變化
            float midC = y + rowH / 2;
            float topC = midC - (lh(pDay) + Ui.dpf(4) + lh(pText)) / 2;
            float topO = y + Ui.dpf(12);
            float blockTop = topC + (topO - topC) * t;
            float mid = midC + (topO + lh(pDay) / 2 - midC) * t;
            c.drawText(day[i], P, Ui.baseline(pDay, blockTop), pDay);
            float ty = blockTop + lh(pDay) + Ui.dpf(4);
            if (t < 1f) {
                if (t > 0f) pText.setAlpha(Math.round(Color.alpha(Ui.TER) * (1f - t)));
                c.drawText(text[i], P, Ui.baseline(pText, ty), pText);
                pText.setColor(Ui.TER);
            }
            if (t > 0f && i < full.length && full[i] != null) {
                pFull.setAlpha(Math.round(Color.alpha(Ui.TER) * t));
                c.save();
                c.clipRect(0, y, W, y + h);   // 展開途中描述還沒長完的部分不要畫到下一列
                c.translate(P, ty);
                full[i].draw(c);
                c.restore();
                pFull.setColor(Ui.TER);
            }
            if (pop[i].length() > 0) {
                boolean heavy = w.dPop[i] >= 50;
                TextPaint pp = heavy ? pPopHi : pPop;
                float px = popR + oPop[i];
                c.drawText(pop[i], px, centerBase(pp, mid), pp);
                float dx = px - pp.measureText(pop[i]) - Ui.dpf(7);
                c.save();
                c.translate(dx, mid + Ui.dpf(3.9f)); // 雨滴高 10.2dp，原點在底部 → 往下 3.9 讓它置中
                c.drawPath(dropPath, heavy ? dropHi : drop);
                c.restore();
            }
            c.drawText(mn[i], minR + oMn[i], centerBase(pMin, mid), pMin);
            c.drawText(mx[i], maxR + oMx[i], centerBase(pMax, mid), pMax);
            float bh = Ui.dpf(4);
            r.set(bl, mid - bh / 2, br, mid + bh / 2);
            c.drawRoundRect(r, bh / 2, bh / 2, track);
            if (!Float.isNaN(w.dMin[i]) && !Float.isNaN(w.dMax[i])) {
                float a = bx(w.dMin[i], bl, br), b = bx(w.dMax[i], bl, br);
                r.set(a, mid - bh / 2, Math.max(b, a + bh), mid + bh / 2);
                c.drawRoundRect(r, bh / 2, bh / 2, seg);
            }
            if (i == 0 && !Float.isNaN(w.temp)) {
                float nx = bx(w.temp, bl, br);
                c.drawCircle(nx, mid, Ui.dpf(4), nowFill);
                c.drawCircle(nx, mid, Ui.dpf(4), nowRing);
            }
            y += h;
        }
    }
}
