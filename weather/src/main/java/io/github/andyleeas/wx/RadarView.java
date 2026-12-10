package io.github.andyleeas.wx;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;

/**
 * 近 1 小時雷達回波（灰階）。回波強度直接對應亮度：越白雨越大。
 * 影格是 256×256 的 ALPHA_8 點陣圖（每張 64 KB），用白色畫筆套上去；
 * 影格之間交叉淡化，只在播放時以 postInvalidateOnAnimation 跑滿螢幕刷新率，播完就停。
 */
final class RadarView extends View {
    private Bitmap base;
    private Bitmap[] frames = new Bitmap[0];
    private long[] times = new long[0];
    private double kmPx = 1.1;
    private String msg = L.t("Loading…");

    private boolean playing;
    private long startMs;
    private static final long FRAME_MS = 520, FADE_MS = 260, HOLD_MS = 1600;

    private final Paint pBase = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint pEcho = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = Ui.stroke(Ui.ink(0x40), 1f);
    private final Paint meOut = Ui.fill(Ui.BLACK), meIn = Ui.fill(Ui.WHITE);
    private final Paint frame = Ui.stroke(Ui.LINE, 1f);
    private final Paint swatch = Ui.fill(Ui.WHITE);
    private final TextPaint pTime = Ui.text(13, Ui.WHITE, Ui.medium, Paint.Align.LEFT);
    private final TextPaint pSmall = Ui.text(10, Ui.SEC, Ui.regular, Paint.Align.LEFT);
    private final TextPaint pMsg = Ui.text(13, Ui.SEC, Ui.regular, Paint.Align.CENTER);
    private final RectF dst = new RectF(), sw = new RectF();
    private final String[] timeLabel = new String[8];
    private static final String[] LEGEND = {"Lt", "Mod", "Hvy", "Ext"};
    private static final String[] LEGEND_ZH = {"小", "中", "大", "豪"};
    private static final int[] LEGEND_DBZ = {20, 32, 42, 52};

    /**
     * 20／60 km 虛線圈的線段。EVO：原本 drawCircle＋DashPathEffect，4.x 每次都用 CPU 把整個大圓畫成貼圖，
     * 雷達播放時每格重畫 (很慢)；改成尺寸變了才算一次的短線段，用 drawLines 畫。
     */
    private float[] dashes = new float[0];
    private int dashN;
    private float dashKey = -1;

    RadarView(Context c) {
        super(c);
        pEcho.setColor(Ui.WHITE);
    }

    /** 兩個圈的虛線 (3dp 線、4dp 空)，每段用一條弦。 */
    private void dashRings(float cx, float cy, float r20, float r60) {
        float key = cx * 31 + cy * 17 + r20 * 7 + r60;
        if (key == dashKey) return;
        dashKey = key;
        float on = Ui.dpf(3), period = Ui.dpf(7);
        int need = 0;
        float[] rs = {r20, r60};
        for (float r : rs) need += (int) (2 * Math.PI * r / period) + 1;
        if (dashes.length < need * 4) dashes = new float[need * 4];
        int k = 0;
        for (float r : rs) {
            if (r <= 0) continue;
            int cnt = (int) (2 * Math.PI * r / period);
            double step = 2 * Math.PI / Math.max(1, cnt), len = on / r;
            for (int i = 0; i < cnt; i++) {
                double a0 = i * step, a1 = a0 + len;
                dashes[k++] = cx + (float) (Math.cos(a0) * r);
                dashes[k++] = cy + (float) (Math.sin(a0) * r);
                dashes[k++] = cx + (float) (Math.cos(a1) * r);
                dashes[k++] = cy + (float) (Math.sin(a1) * r);
            }
        }
        dashN = k;
    }

    void setMessage(String m) {
        msg = m;
        invalidate();
    }

    /** 換新影格；舊的點陣圖立即回收（1 GB 機器上記憶體要省著用）。 */
    void setFrames(Bitmap base, Bitmap[] frames, long[] times, double kmPx) {
        Bitmap ob = this.base;
        Bitmap[] of = this.frames;
        this.base = base;
        this.frames = frames;
        this.times = times;
        this.kmPx = kmPx;
        for (int i = 0; i < times.length && i < timeLabel.length; i++) timeLabel[i] = Fmt.hm(times[i]);
        msg = null;
        if (ob != null && ob != base) ob.recycle();
        for (Bitmap b : of) if (b != null) { boolean reused = false; for (Bitmap n : frames) if (n == b) reused = true; if (!reused) b.recycle(); }
        play();
    }

    void play() {
        if (frames.length == 0) return;
        playing = true;
        startMs = SystemClock.uptimeMillis();
        postInvalidateOnAnimation();
    }

    void stop() {
        playing = false;
        invalidate();
    }

    @Override
    protected void onMeasure(int wms, int hms) {
        int w = MeasureSpec.getSize(wms);
        setMeasuredDimension(w, w - (int) Ui.dpf(40));
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_UP) { play(); performClick(); }
        return true;
    }

    @Override
    public boolean performClick() { return super.performClick(); }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        playing = false;
    }

    @Override
    protected void onDraw(Canvas c) {
        float P = Ui.dpf(20);
        float S = getHeight();
        float left = P, top = 0, side = Math.min(getWidth() - 2 * P, S);
        dst.set(left, top, left + side, top + side);
        c.save();
        c.clipRect(dst);
        if (base != null) c.drawBitmap(base, null, dst, pBase);
        int n = frames.length;
        int idx = n - 1;
        float fade = 0;
        if (n > 0) {
            if (playing) {
                long t = SystemClock.uptimeMillis() - startMs;
                long total = (n - 1) * FRAME_MS + HOLD_MS;
                if (t >= total) {
                    playing = false;
                } else if (t < (n - 1) * FRAME_MS) {
                    idx = (int) (t / FRAME_MS);
                    long in = t - idx * FRAME_MS;
                    if (in > FRAME_MS - FADE_MS) fade = (in - (FRAME_MS - FADE_MS)) / (float) FADE_MS;
                }
            }
            pEcho.setAlpha(255);
            if (fade > 0 && idx + 1 < n) {
                pEcho.setAlpha((int) (255 * (1 - fade)));
                c.drawBitmap(frames[idx], null, dst, pEcho);
                pEcho.setAlpha((int) (255 * fade));
                c.drawBitmap(frames[idx + 1], null, dst, pEcho);
            } else {
                c.drawBitmap(frames[idx], null, dst, pEcho);
            }
        }
        // 20 km、60 km 距離圈與自己的位置
        float cx = dst.centerX(), cy = dst.centerY();
        float scale = side / Radar.N;
        float r20 = (float) (20 / kmPx) * scale, r60 = (float) (60 / kmPx) * scale;
        dashRings(cx, cy, r20, r60);
        if (dashN > 0) c.drawLines(dashes, 0, dashN, ring);
        c.drawText("20 km", cx + r20 * 0.72f + Ui.dpf(4), cy - r20 * 0.72f, pSmall);
        c.drawText("60 km", cx + r60 * 0.72f + Ui.dpf(4), cy - r60 * 0.72f, pSmall);
        c.drawCircle(cx, cy, Ui.dpf(6), meOut);
        c.drawCircle(cx, cy, Ui.dpf(4), meIn);
        c.restore();
        c.drawRect(dst, frame);

        if (msg != null) {
            c.drawText(msg, cx, cy + Ui.dpf(28), pMsg);
        } else if (n > 0) {
            String tl = idx < timeLabel.length ? timeLabel[idx] : "";
            c.drawText(tl, left + Ui.dpf(10), dst.bottom - Ui.dpf(12), pTime);
            if (idx == n - 1) c.drawText(L.t("latest"), left + Ui.dpf(10) + pTime.measureText(tl) + Ui.dpf(6), dst.bottom - Ui.dpf(12), pSmall);
            // 灰階圖例
            float x = dst.right - Ui.dpf(10) - 4 * Ui.dpf(26);
            float y = dst.bottom - Ui.dpf(24);
            for (int i = 0; i < 4; i++) {
                int a = (int) (70 + (LEGEND_DBZ[i] - 15) * 185 / 40f);
                swatch.setAlpha(Math.min(255, a));
                sw.set(x, y, x + Ui.dpf(10), y + Ui.dpf(10));
                c.drawRect(sw, swatch);
                c.drawText(L.zh() ? LEGEND_ZH[i] : LEGEND[i], x + Ui.dpf(13), y + Ui.dpf(9), pSmall);
                x += Ui.dpf(26);
            }
        }
        if (playing) postInvalidateOnAnimation();
    }
}
