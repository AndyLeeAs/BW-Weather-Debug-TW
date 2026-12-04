package io.github.andyleeas.wx;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.text.TextPaint;
import android.view.View;

/**
 * 下拉重新整理的提示 (照 DESIGN.md 6.7，和 Launcher 記事頁同一套)：
 * 內容整塊往下移，露出來的空間中間放 12sp TER 提示字，下面一條 48dp 細線——
 * 拉的時候從中間往兩邊長；更新中變成一小段在軌道上來回滑動；結果停留一下再收回。
 */
final class PullRefresh extends View {
    private float pull, threshold;
    private boolean armed, busy;
    private String msg;
    private long sweep0;
    private final Paint line = Ui.stroke(Ui.WHITE, 1.5f);
    private final Paint track = Ui.stroke(Ui.FAINT, 1.5f);
    private final TextPaint text = Ui.text(12, Ui.TER, Ui.regular, Paint.Align.CENTER);

    PullRefresh(Context c) {
        super(c);
        setWillNotDraw(false);
    }

    void set(float pull, float threshold, boolean armed, boolean busy, String msg) {
        if (busy && !this.busy) sweep0 = SystemClock.uptimeMillis();
        this.pull = pull;
        this.threshold = threshold;
        this.armed = armed;
        this.busy = busy;
        this.msg = msg;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (pull <= 0.5f) return;
        float a = Math.min(1f, pull / Ui.dpf(40));
        float cx = getWidth() / 2f;
        float ty = pull / 2f - Ui.dpf(6), ly = ty + Ui.dpf(14);
        String m = msg != null ? msg : busy ? "Updating" : armed ? "Release to update" : "Pull to update";
        text.setAlpha(Math.round(0x66 * a));
        c.drawText(m, cx, ty - (text.ascent() + text.descent()) / 2, text);
        if (msg != null) return;
        float half = Ui.dpf(24);
        track.setAlpha(Math.round(0x33 * a));
        c.drawLine(cx - half, ly, cx + half, ly, track);
        line.setAlpha(Math.round(255 * a));
        if (busy) {
            // 一小段在軌道上來回滑動
            float ph = ((SystemClock.uptimeMillis() - sweep0) % 1200) / 1200f;
            float s = (float) (0.5 - 0.5 * Math.cos(ph * 2 * Math.PI));
            float seg = Ui.dpf(14), x0 = cx - half + (2 * half - seg) * s;
            c.drawLine(x0, ly, x0 + seg, ly, line);
            postInvalidateOnAnimation();
        } else {
            float p = threshold > 0 ? Math.min(1f, pull / threshold) : 0;
            c.drawLine(cx - half * p, ly, cx + half * p, ly, line);
        }
    }
}
