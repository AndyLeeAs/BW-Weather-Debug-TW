package io.github.andyleeas.wx;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

/**
 * 一週：日期／天氣描述／降雨機率（雨滴＋%）／最低—最高溫度條。
 * 溫度條：灰色軌道＝這一週的最低到最高（兩端標刻度），白色段＝當天的最低到最高，
 * 所以白段越靠右越熱、越長日夜溫差越大；今天那條上的黑點是現在的氣溫。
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
    private final TextPaint pHeadR = Ui.text(10, Ui.TER, Ui.regular, Paint.Align.RIGHT);
    private final TextPaint pHeadL = Ui.text(10, Ui.TER, Ui.regular, Paint.Align.LEFT);
    private final TextPaint pHeadC = Ui.text(10, Ui.TER, Ui.regular, Paint.Align.CENTER);
    private final Paint track = Ui.fill(Ui.FAINT), seg = Ui.fill(Ui.WHITE);
    private final Paint line = Ui.stroke(Ui.LINE, 1);
    private final Paint drop = Ui.fill(Ui.SEC), dropHi = Ui.fill(Ui.WHITE);
    private final Paint nowFill = Ui.fill(Ui.BLACK), nowRing = Ui.stroke(Ui.WHITE, 1.5f);
    private final Path dropPath = new Path();
    private final RectF r = new RectF();
    private String[] day = new String[0], text = new String[0], pop = new String[0], mn = new String[0], mx = new String[0];
    private String sLo = "", sHi = "";
    private float lo, hi;

    DailyView(Context c) {
        super(c);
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
        this.w = w;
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

    private float popRight() { return barRight() - barW() - Ui.dpf(48); }

    private void layoutText() {
        int n = w.dT.length;
        day = new String[n];
        text = new String[n];
        pop = new String[n];
        mn = new String[n];
        mx = new String[n];
        lo = Float.MAX_VALUE;
        hi = -Float.MAX_VALUE;
        float textW = popRight() - Ui.dpf(52) - P;
        for (int i = 0; i < n; i++) {
            day[i] = i == 0 ? "Today" : Fmt.DOW[Fmt.dow(w.dT[i] + 43200)];   // 英文 Tomorrow 太長，窄螢幕會壓到降雨機率
            text[i] = TextUtils.ellipsize(w.dText[i], pText, Math.max(0, textW), TextUtils.TruncateAt.END).toString();
            float p = w.dPop[i];
            pop[i] = Float.isNaN(p) || p < 10 ? "" : Math.round(p) + "%";
            mn[i] = Fmt.deg(w.dMin[i]);
            mx[i] = Fmt.deg(w.dMax[i]);
            if (!Float.isNaN(w.dMin[i])) lo = Math.min(lo, w.dMin[i]);
            if (!Float.isNaN(w.dMax[i])) hi = Math.max(hi, w.dMax[i]);
        }
        if (lo > hi) { lo = 0; hi = 1; }
        sLo = Math.round(lo) + "°";
        sHi = Math.round(hi) + "°";
    }

    private static float lh(Paint p) { return p.descent() - p.ascent(); }

    /** 列高依字高：上下各 12dp ＋ 日期 ＋ 4dp ＋ 天氣描述，最少 54dp。 */
    private void layoutRows() {
        rowH = Math.max(Ui.dpf(54), Ui.dpf(24) + lh(pDay) + Ui.dpf(4) + lh(pText));
        headH = lh(pHeadC) + Ui.dpf(12);
    }

    /** 讓一行字的視覺中心落在 mid。 */
    private static float centerBase(Paint p, float mid) { return mid - (p.ascent() + p.descent()) / 2; }

    @Override
    protected void onMeasure(int wms, int hms) {
        layoutRows();
        int n = w == null ? 7 : w.dT.length;
        setMeasuredDimension(MeasureSpec.getSize(wms), (int) (headH + n * rowH + Ui.dpf(2)));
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

        // 欄位標題：降雨／低／整週刻度／高
        float hy = headH - Ui.dpf(8) - pHeadC.descent();
        c.drawText("Rain", popR, hy, pHeadR);
        c.drawText("Lo", bl - Ui.dpf(10), hy, pHeadR);
        c.drawText(sLo, bl, hy, pHeadL);
        c.drawText("Week range", (bl + br) / 2, hy, pHeadC);
        c.drawText(sHi, br, hy, pHeadR);
        c.drawText("Hi", W - P, hy, pHeadR);

        for (int i = 0; i < day.length; i++) {
            float y = headH + i * rowH;
            c.drawLine(P, y, W - P, y, line);
            float mid = y + rowH / 2;
            // 日期＋天氣描述當成一組，在列中垂直置中
            float blockTop = mid - (lh(pDay) + Ui.dpf(4) + lh(pText)) / 2;
            c.drawText(day[i], P, Ui.baseline(pDay, blockTop), pDay);
            c.drawText(text[i], P, Ui.baseline(pText, blockTop + lh(pDay) + Ui.dpf(4)), pText);
            if (pop[i].length() > 0) {
                boolean heavy = w.dPop[i] >= 50;
                TextPaint pp = heavy ? pPopHi : pPop;
                c.drawText(pop[i], popR, centerBase(pp, mid), pp);
                float dx = popR - pp.measureText(pop[i]) - Ui.dpf(7);
                c.save();
                c.translate(dx, mid + Ui.dpf(3.9f)); // 雨滴高 10.2dp，原點在底部 → 往下 3.9 讓它置中
                c.drawPath(dropPath, heavy ? dropHi : drop);
                c.restore();
            }
            c.drawText(mn[i], bl - Ui.dpf(10), centerBase(pMin, mid), pMin);
            c.drawText(mx[i], W - P, centerBase(pMax, mid), pMax);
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
        }
    }
}
