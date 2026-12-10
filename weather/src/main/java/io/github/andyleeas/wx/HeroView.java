package io.github.andyleeas.wx;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;

/**
 * 首屏：特報（反白）→ 大字氣溫 → 「會不會下雨」一句話 → 四格體感指標（露點／陣風／AQI／UV）。
 * 所有字串在 setWx() 或尺寸改變時排好版，onDraw 只畫，不配置物件。
 */
final class HeroView extends View {
    interface OnCell { void onCell(int i); }

    private Wx w;
    private OnCell onCell;
    private float gridTop = -1;   // 四格的頂端（onDraw 記下，點擊判斷用）
    private int pressed = -1;
    private final Paint fPress = Ui.fill(Ui.ink(0x14));
    private final TextPaint pChev = Ui.text(14, Ui.TER, Ui.light, Paint.Align.RIGHT);

    private final TextPaint pTemp = Ui.text(92, Ui.WHITE, Ui.thin, Paint.Align.LEFT);
    private final TextPaint pCond = Ui.text(18, Ui.WHITE, Ui.medium, Paint.Align.LEFT);
    private final TextPaint pSub = Ui.text(14, Ui.SEC, Ui.regular, Paint.Align.LEFT);
    private final TextPaint pSrc = Ui.text(11, Ui.TER, Ui.regular, Paint.Align.LEFT);
    private final TextPaint pRain = Ui.text(21, Ui.WHITE, Ui.regular, Paint.Align.LEFT);
    private final TextPaint pLabel = Ui.text(12, Ui.SEC, Ui.regular, Paint.Align.LEFT);
    private final TextPaint pVal = Ui.text(34, Ui.WHITE, Ui.light, Paint.Align.LEFT);
    private final TextPaint pUnit = Ui.text(13, Ui.SEC, Ui.regular, Paint.Align.LEFT);
    private final TextPaint pTag = Ui.text(12, Ui.SEC, Ui.medium, Paint.Align.LEFT);
    private final TextPaint pTagInv = Ui.text(12, Ui.BLACK, Ui.medium, Paint.Align.LEFT);
    private final TextPaint pWarn = Ui.text(14, Ui.BLACK, Ui.medium, Paint.Align.LEFT);
    /** 特報白條第二行 (截止時間)：黑字 60%。12-05 使用者選「白條固定兩行：名稱一行、截止時間小字一行」。 */
    private final TextPaint pWarnSub = Ui.text(11, 0x99000000 | (Ui.BLACK & 0xFFFFFF), Ui.regular, Paint.Align.LEFT);
    private final Paint fWhite = Ui.fill(Ui.WHITE);
    /** 12-05 夜 和 EVO 主頁統一：警報 (warning) 白底黑字，其他特報 (advisory／info) 白框白字。 */
    private final Paint sWhite = Ui.stroke(Ui.WHITE, 1);
    private final boolean[] warnFill = new boolean[2], oldWarnFill = new boolean[2];
    private final Paint line = Ui.stroke(Ui.LINE, 1);
    private final RectF r = new RectF();

    // 排好的字
    private String sTemp = "--°", sCond = "", sFeels = "", sToday = "", sNowSrc = "";
    private String sRain = "", sRain2 = "", sRainSrc = "", sPast = "", sPastSrc = "";
    private final String[] warn = new String[2], warnSub = new String[2];
    private final String[] cLabel = new String[4], cVal = new String[4], cUnit = new String[4], cTag = new String[4], cSrc = new String[4];
    private final boolean[] cHot = new boolean[4];

    private final float P = Ui.dpf(20);

    // 12-05 使用者選「點一下展開 (同 7 days)」：大字旁邊的天氣描述被「…」切掉時，點那一欄展開成多行，下面的體感、今日往下移
    private String sCondFull;
    private StaticLayout condLayout;   // 展開時的排版 (沒被切掉是 null)
    private boolean condOpen, condPressed;
    private float condT, sideH;
    private android.animation.ValueAnimator condAnim;
    private float downX, downY;

    HeroView(Context c) {
        super(c);
    }

    void setOnCell(OnCell l) { onCell = l; }

    private int cellAt(float x, float y) {
        float top = gridTop + shift;
        if (gridTop < 0 || y < top || y > top + 2 * cellH()) return -1;
        int row = (int) ((y - top) / cellH());
        int c = x < getWidth() / 2f ? 0 : 1;
        return row * 2 + c;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                int i = cellAt(e.getX(), e.getY());
                if (i < 0 && inCond(e.getX(), e.getY())) {
                    condPressed = true;
                    downX = e.getX();
                    downY = e.getY();
                    invalidate();
                    return true;
                }
                if (i < 0) return false;
                pressed = i;
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (condPressed) {
                    condPressed = false;
                    invalidate();
                    playSoundEffect(android.view.SoundEffectConstants.CLICK);
                    toggleCond();
                    return true;
                }
                int i = cellAt(e.getX(), e.getY());
                boolean hit = i == pressed && i >= 0;
                pressed = -1;
                invalidate();
                if (hit && onCell != null) { playSoundEffect(android.view.SoundEffectConstants.CLICK); onCell.onCell(i); }
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (condPressed && (Math.abs(e.getX() - downX) > Ui.dpf(8) || Math.abs(e.getY() - downY) > Ui.dpf(8))) {
                    condPressed = false;
                    invalidate();
                }
                if (pressed >= 0 && cellAt(e.getX(), e.getY()) != pressed) { pressed = -1; invalidate(); }
                return true;
            case MotionEvent.ACTION_CANCEL:
                condPressed = false;
                pressed = -1;
                invalidate();
                return true;
        }
        return super.onTouchEvent(e);
    }

    /** 描述那一欄 (天氣、體感、今日；上下左右多 8dp)，只有描述被切掉時才能點。 */
    private boolean inCond(float x, float y) {
        if (condLayout == null) return false;
        float top = sideY + shift;
        return x >= sideX - Ui.dpf(8) && y >= top - Ui.dpf(8) && y <= top + sideH + Ui.dpf(8);
    }

    private float condH() {
        float c = lh(pCond);
        return condLayout == null || condT <= 0 ? c : c + (condLayout.getHeight() - c) * condT;
    }

    private void toggleCond() {
        condOpen = !condOpen;
        if (condAnim != null) condAnim.cancel();
        condAnim = android.animation.ValueAnimator.ofFloat(condT, condOpen ? 1f : 0f);
        condAnim.setDuration(220);
        condAnim.setInterpolator(Fold.curve());
        condAnim.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator a) {
                condT = (Float) a.getAnimatedValue();
                requestLayout();
                invalidate();
            }
        });
        condAnim.start();
    }

    // 特報白條的過渡：白條數量改變時，舊的淡出、新的淡入，下面的內容平滑上下移，不會一下跳開
    private final String[] oldWarn = new String[2], oldWarnSub = new String[2];
    private float warnT = 1f, shift;
    private android.animation.ValueAnimator warnAnim;

    private static int count(String[] a) {
        int n = 0;
        for (String s : a) if (s != null) n++;
        return n;
    }

    /**
     * 特報區佔用的高度：白條之間 8dp、下方 24dp（不要離氣溫太近）。
     * 12-05 使用者：有特報時上面空太多 → 拿掉白條上方原本多留的 8dp (那是頁碼還自己佔一排時，為了和頁碼拉開)；
     * 頁碼搬到地名那一行以後，更新時間到白條和到氣溫的距離一樣 (都是 hero 上邊的 8dp＋4dp)。
     */
    private float warnArea(int n) {
        return n == 0 ? 0 : n * warnH() + (n - 1) * Ui.dpf(8) + Ui.dpf(24) - Ui.dpf(4);
    }

    void setWx(Wx w) {
        this.w = w;
        String o0 = warn[0], o1 = warn[1], u0 = warnSub[0], u1 = warnSub[1];
        boolean f0 = warnFill[0], f1 = warnFill[1];
        String oc = sCondFull;
        int oldN = count(warn);
        layoutText();
        if (!eq(oc, sCondFull)) { if (condAnim != null) condAnim.cancel(); condOpen = false; condT = 0; }   // 描述換了就收起
        boolean changed = !eq(o0, warn[0]) || !eq(o1, warn[1]) || !eq(u0, warnSub[0]) || !eq(u1, warnSub[1]);
        if (changed && getHeight() > 0 && isShown()) {
            oldWarn[0] = o0;
            oldWarn[1] = o1;
            oldWarnSub[0] = u0;
            oldWarnSub[1] = u1;
            oldWarnFill[0] = f0;
            oldWarnFill[1] = f1;
            final float from = warnArea(oldN) - warnArea(count(warn));
            if (warnAnim != null) warnAnim.cancel();
            warnAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
            warnAnim.setDuration(260);
            warnAnim.setInterpolator(Fold.curve());
            warnAnim.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(android.animation.ValueAnimator a) {
                    warnT = (Float) a.getAnimatedValue();
                    shift = (1f - warnT) * from;
                    requestLayout();
                    invalidate();
                }
            });
            warnT = 0f;
            shift = from;
            warnAnim.start();
        }
        lastW = -1; // 字串換了，下次畫之前重算版面
        requestLayout();
        invalidate();
    }

    @Override
    protected void onSizeChanged(int nw, int nh, int ow, int oh) {
        if (nw != ow) layoutText();
    }

    private String fit(String s, TextPaint p, float avail) {
        if (s == null || avail <= 0) return "";
        return TextUtils.ellipsize(s, p, avail, TextUtils.TruncateAt.END).toString();
    }

    private void layoutText() {
        int W = getWidth() > 0 ? getWidth() : Ui.screenW;
        float inner = W - 2 * P;
        warn[0] = warn[1] = null;
        warnSub[0] = warnSub[1] = null;
        if (w == null) return;
        for (int i = 0; i < 2 && i < w.warns.size(); i++) {
            Cwa.Warn x = w.warns.get(i);
            String t = x.title();
            warnFill[i] = x.warning();
            warn[i] = fit(t, pWarn, inner - Ui.dpf(24));
            warnSub[i] = x.end > 0 ? fit(L.p("Until ", "至 ") + (Fmt.epochDay(x.end) == Fmt.epochDay(Fmt.nowSec()) ? "" : Fmt.md(x.end) + " ") + Fmt.hm(x.end), pWarnSub, inner - Ui.dpf(24)) : "";
        }
        sTemp = Fmt.deg(w.temp);
        float tempW = pTemp.measureText(sTemp);
        float side = inner - tempW - Ui.dpf(16);
        if (side < Ui.dpf(96)) side = inner; // 太窄：這一欄會改放到大字下面（見 compute）
        sCond = fit(w.text, pCond, side);
        sCondFull = w.text;
        condLayout = w.text != null && !sCond.equals(w.text)
                ? new StaticLayout(w.text, pCond, Math.max(1, (int) side), Layout.Alignment.ALIGN_NORMAL, 1f, 0f, false) : null;
        if (condLayout == null) { condOpen = false; condT = 0; }
        sFeels = Float.isNaN(w.feels) ? "" : fit(L.p("Feels ", "體感 ") + Fmt.deg(w.feels), pSub, side);
        sToday = w.dMax.length > 0 ? fit(L.p("Today ", "今天 ") + Fmt.deg(w.dMin[0]) + " / " + Fmt.deg(w.dMax[0]), pSub, side) : "";
        sNowSrc = fit(w.nowSrc, pSrc, inner);

        sRain = fit(w.rainMain(), pRain, inner);
        sRain2 = fit(w.rainSub(), pSub, inner);   // 12-05：補充放第二行小字
        sRainSrc = fit(w.rainLineSrc(), pSrc, inner);
        StringBuilder past = new StringBuilder();
        if (!Float.isNaN(w.rain1h)) past.append(L.p("1 hr ", "1 小時 ")).append(Fmt.mm(w.rain1h)).append(" mm");
        if (!Float.isNaN(w.rainDay)) past.append(past.length() > 0 ? " · " : "").append(L.p("Today ", "今日 ")).append(Fmt.mm(w.rainDay)).append(" mm");
        sPast = fit(past.toString(), pSub, inner);
        sPastSrc = past.length() > 0 ? fit(w.rainSrc, pSrc, inner) : "";

        float cw = inner / 2 - Ui.dpf(12);
        // 露點
        cLabel[0] = L.t("Dew point");
        cVal[0] = Float.isNaN(w.dew) ? "--" : Math.round(w.dew) + "°";
        cUnit[0] = "";
        cTag[0] = Fmt.dewTag(w.dew);
        cHot[0] = !Float.isNaN(w.dew) && w.dew >= 20;
        cSrc[0] = fit(w.dewSrc, pSrc, cw);
        // 陣風
        cLabel[1] = L.t("Gust");
        cVal[1] = w.gustText();
        cUnit[1] = Float.isNaN(w.gust) ? "" : "m/s";
        int bf = Float.isNaN(w.gust) ? -1 : Fmt.beaufort(w.gust);
        cTag[1] = bf < 0 ? "" : L.p("F" + bf, bf + " 級");
        cHot[1] = bf >= 6; // 6 級以上騎車明顯受影響
        cSrc[1] = fit(w.gustSrc, pSrc, cw);
        // AQI
        cLabel[2] = L.t("AQI");
        cVal[2] = w.aqi < 0 ? "--" : String.valueOf(w.aqi);
        cUnit[2] = "";
        cTag[2] = Fmt.aqiTag(w.aqi);
        cHot[2] = w.aqi > 100;
        cSrc[2] = fit(w.aqiSrc, pSrc, cw);
        // 紫外線
        cLabel[3] = w.uvWhen.length() > 0 ? L.t("UV") + " · " + w.uvWhen : L.t("UV");
        cVal[3] = Float.isNaN(w.uv) ? "--" : String.valueOf(Math.round(w.uv));
        cUnit[3] = "";
        cTag[3] = Fmt.uvTag(w.uv);
        cHot[3] = !Float.isNaN(w.uv) && w.uv >= 8;
        cSrc[3] = fit(w.uvSrc, pSrc, cw);
        for (int i = 0; i < 4; i++) {
            float vw = pVal.measureText(cVal[i]) + (cUnit[i].length() > 0 ? pUnit.measureText(cUnit[i]) + Ui.dpf(4) : 0);
            cTag[i] = fit(cTag[i], pTag, cw - vw - Ui.dpf(20));
        }
    }

    // ================================================================== 版面（依字高計算，不寫死）
    // 間距只用 4／8／12／16／24dp；每一行的位置 = 上一行底部 + 間距，字型變大也不會疊字。
    private final android.graphics.Rect tb = new android.graphics.Rect();
    private float yWarn, yRow, tempBase, yNowSrc, yRain, yRain2, yRainSrc, yPast, yPastSrc, cellH;
    private float sideX, sideY;      // 天氣／體感／今日 那一欄的起點
    private boolean sideBelow;       // 太窄時改放到大字下面
    private int lastW = -1;

    private static float lh(Paint p) { return p.descent() - p.ascent(); }

    /** 阿拉伯數字的實際高度（大寫高），讓旁邊的字對齊數字頂端而不是字型框。 */
    private float capH(Paint p) {
        p.getTextBounds("0", 0, 1, tb);
        return tb.height();
    }

    /** 白條固定兩行：上下各 9dp、名稱、2dp、截止時間 (沒有截止時間也一樣高，名稱上下置中)。 */
    private float warnH() { return lh(pWarn) + Ui.dpf(2) + lh(pWarnSub) + Ui.dpf(18); }

    private float compute(int W) {
        float inner = W - 2 * P;
        float y = Ui.dpf(4);
        yWarn = 0;   // 12-05 使用者 (SH930W)：白條還是偏下 → 貼著這一塊的頂端 (少了上面 4dp；warnArea 扣回 4dp，白條到氣溫仍是 24dp)
        y += warnArea(count(warn));

        // 大字氣溫：以數字頂端為列的頂端
        yRow = y;
        float cap = capH(pTemp);
        tempBase = y + cap;
        float tempW = pTemp.measureText(sTemp);
        float side = Math.max(pCond.measureText(sCond),
                Math.max(pSub.measureText(sFeels), pSub.measureText(sToday)));
        float colH = condH();
        if (sFeels.length() > 0) colH += Ui.dpf(8) + lh(pSub);
        if (sToday.length() > 0) colH += Ui.dpf(4) + lh(pSub);
        sideBelow = tempW + Ui.dpf(16) + Math.min(side, Ui.dpf(96)) > inner;
        if (sideBelow) {
            sideX = P;
            sideY = tempBase + Ui.dpf(12);
            y = sideY + colH;
        } else {
            sideX = P + tempW + Ui.dpf(16);
            sideY = y;
            y = Math.max(tempBase, y + colH);
        }
        sideH = colH;
        y += Ui.dpf(12);
        yNowSrc = y;
        y += lh(pSrc);

        // 會不會下雨
        y += Ui.dpf(24);
        yRain = y;
        y += lh(pRain) + Ui.dpf(4);
        if (sRain2.length() > 0) {
            yRain2 = y;
            y += lh(pSub) + Ui.dpf(4);
        }
        yRainSrc = y;
        y += lh(pSrc);
        if (sPast.length() > 0) {
            y += Ui.dpf(12);
            yPast = y;
            y += lh(pSub) + Ui.dpf(4);
            yPastSrc = y;
            y += lh(pSrc);
        }

        // 四格：上 16、標籤、8、數字、12、來源、16
        y += Ui.dpf(24);
        gridTop = y;
        cellH = Ui.dpf(16) + lh(pLabel) + Ui.dpf(8) + capH(pVal) + Ui.dpf(12) + lh(pSrc) + Ui.dpf(16);
        y += 2 * cellH;
        return y;
    }

    private float cellH() { return cellH > 0 ? cellH : Ui.dpf(104); }

    private static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }

    private void drawWarns(Canvas c, String[] list, String[] sub, boolean[] fill, float alpha, int W) {
        if (alpha <= 0.01f) return;
        int a = Math.round(255 * alpha);
        fWhite.setAlpha(a);
        sWhite.setAlpha(a);
        float y = yWarn, h = warnH();
        for (int i = 0; i < list.length; i++) {
            String s = list[i];
            if (s == null) continue;
            // 警報白底黑字；特報白框白字 (同 EVO 主頁)
            int ink = fill[i] ? Ui.BLACK : Ui.WHITE;
            pWarn.setColor(ink);
            pWarn.setAlpha(a);
            pWarnSub.setColor(ink);
            pWarnSub.setAlpha(Math.round(0x99 * alpha));
            if (fill[i]) {
                r.set(P, y, W - P, y + h);
                c.drawRoundRect(r, Ui.dpf(4), Ui.dpf(4), fWhite);
            } else {
                float hw = Ui.dpf(0.5f);
                r.set(P + hw, y + hw, W - P - hw, y + h - hw);
                c.drawRoundRect(r, Ui.dpf(4), Ui.dpf(4), sWhite);
            }
            String u = sub[i];
            if (u == null || u.length() == 0) {
                c.drawText(s, P + Ui.dpf(12), y + h / 2 - (pWarn.ascent() + pWarn.descent()) / 2, pWarn);
            } else {
                float top = y + Ui.dpf(9);
                c.drawText(s, P + Ui.dpf(12), Ui.baseline(pWarn, top), pWarn);
                c.drawText(u, P + Ui.dpf(12), Ui.baseline(pWarnSub, top + lh(pWarn) + Ui.dpf(2)), pWarnSub);
            }
            y += h + Ui.dpf(8);
        }
        fWhite.setAlpha(255);
        sWhite.setAlpha(255);
        pWarn.setColor(Ui.BLACK);
        pWarnSub.setColor(0x99000000);
    }

    @Override
    protected void onMeasure(int wms, int hms) {
        int W = MeasureSpec.getSize(wms);
        if (W > 0 && W != lastW) { lastW = W; }
        setMeasuredDimension(W, (int) Math.ceil(compute(W > 0 ? W : Ui.screenW) + shift));
    }

    @Override
    protected void onDraw(Canvas c) {
        int W = getWidth();
        if (W != lastW) { lastW = W; compute(W); }
        if (warnT < 1f) drawWarns(c, oldWarn, oldWarnSub, oldWarnFill, 1f - warnT, W);
        drawWarns(c, warn, warnSub, warnFill, warnT, W);
        c.save();
        c.translate(0, shift); // 過渡中：下面整塊跟著特報區高度慢慢移動

        // 大字氣溫（細體左邊自帶約 4dp 字距，往左推讓視覺邊緣對齊 20dp）
        c.drawText(sTemp, P - Ui.dpf(4), tempBase, pTemp);
        float ty = sideY;
        if (condPressed) c.drawRect(sideX - Ui.dpf(8), ty - Ui.dpf(8), W, ty + sideH + Ui.dpf(8), fPress);
        if (condT < 1f || condLayout == null) {
            if (condT > 0f) pCond.setAlpha(Math.round(255 * (1f - condT)));
            c.drawText(sCond, sideX, Ui.baseline(pCond, ty), pCond);
            pCond.setAlpha(255);
        }
        if (condT > 0f && condLayout != null) {
            pCond.setAlpha(Math.round(255 * condT));
            c.save();
            c.clipRect(sideX - Ui.dpf(4), ty, W, ty + condH());   // 展開途中還沒長完的部分不要壓到體感那一行
            c.translate(sideX, ty);
            condLayout.draw(c);
            c.restore();
            pCond.setAlpha(255);
        }
        ty += condH();
        if (sFeels.length() > 0) { ty += Ui.dpf(8); c.drawText(sFeels, sideX, Ui.baseline(pSub, ty), pSub); ty += lh(pSub); }
        if (sToday.length() > 0) { ty += Ui.dpf(4); c.drawText(sToday, sideX, Ui.baseline(pSub, ty), pSub); }
        c.drawText(sNowSrc, P, Ui.baseline(pSrc, yNowSrc), pSrc);

        c.drawText(sRain, P, Ui.baseline(pRain, yRain), pRain);
        if (sRain2.length() > 0) c.drawText(sRain2, P, Ui.baseline(pSub, yRain2), pSub);
        c.drawText(sRainSrc, P, Ui.baseline(pSrc, yRainSrc), pSrc);
        if (sPast.length() > 0) {
            c.drawText(sPast, P, Ui.baseline(pSub, yPast), pSub);
            c.drawText(sPastSrc, P, Ui.baseline(pSrc, yPastSrc), pSrc);
        }

        // 四格（可點進詳細頁）
        float ch = cellH(), mid = W / 2f;
        float y = gridTop;
        if (pressed >= 0) {
            float px = (pressed % 2 == 0) ? 0 : mid, py = y + (pressed / 2) * ch;
            c.drawRect(px, py, (pressed % 2 == 0) ? mid : W, py + ch, fPress);
        }
        c.drawLine(P, y, W - P, y, line);
        c.drawLine(P, y + ch, W - P, y + ch, line);
        c.drawLine(P, y + 2 * ch, W - P, y + 2 * ch, line);
        c.drawLine(mid, y + Ui.dpf(12), mid, y + 2 * ch - Ui.dpf(12), line);
        float capV = capH(pVal);
        for (int i = 0; i < 4; i++) {
            if (cLabel[i] == null) continue;
            float cx = (i % 2 == 0) ? P : mid + Ui.dpf(16);
            float top = y + (i / 2) * ch + Ui.dpf(16);
            c.drawText(cLabel[i], cx, Ui.baseline(pLabel, top), pLabel);
            float right = (i % 2 == 0) ? mid - Ui.dpf(12) : W - P;
            c.drawText("›", right, Ui.baseline(pLabel, top), pChev);
            float vb = top + lh(pLabel) + Ui.dpf(8) + capV;          // 數字基線
            float vMid = vb - capV / 2;                                // 數字的垂直中心
            c.drawText(cVal[i], cx, vb, pVal);
            float x = cx + pVal.measureText(cVal[i]) + Ui.dpf(4);
            if (cUnit[i].length() > 0) {
                c.drawText(cUnit[i], x, vb, pUnit);
                x += pUnit.measureText(cUnit[i]) + Ui.dpf(4);
            }
            if (cTag[i].length() > 0) {
                x += Ui.dpf(4);
                if (cHot[i]) {
                    // 需要注意的狀態：反白標籤（黑白介面裡唯一的強調手段），和數字垂直置中
                    float tw = pTagInv.measureText(cTag[i]);
                    float th = lh(pTagInv) + Ui.dpf(4);
                    r.set(x, vMid - th / 2, x + tw + Ui.dpf(12), vMid + th / 2);
                    c.drawRoundRect(r, Ui.dpf(3), Ui.dpf(3), fWhite);
                    c.drawText(cTag[i], x + Ui.dpf(6), vMid - (pTagInv.ascent() + pTagInv.descent()) / 2, pTagInv);
                } else {
                    c.drawText(cTag[i], x, vMid - (pTag.ascent() + pTag.descent()) / 2, pTag);
                }
            }
            c.drawText(cSrc[i], cx, Ui.baseline(pSrc, vb + Ui.dpf(12)), pSrc);
        }
        c.restore();
    }
}
