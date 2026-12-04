package io.github.andyleeas.wx;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * 黑白滑動開關：開＝白色軌道＋黑色圓鈕在右；關＝細框軌道＋灰色圓鈕在左。切換時圓鈕滑動 180 ms。
 */
final class BwSwitch extends View {
    private float p;                 // 0 = 關，1 = 開
    private boolean on;
    private ValueAnimator an;
    private final Paint trackOn = Ui.fill(Ui.WHITE);
    private final Paint trackOff = Ui.stroke(Ui.ink(0x59), 1.5f);
    private final Paint knobOn = Ui.fill(Ui.BLACK), knobOff = Ui.fill(Ui.SEC);
    private final RectF r = new RectF();

    BwSwitch(Context c, boolean on) {
        super(c);
        this.on = on;
        p = on ? 1f : 0f;
    }

    boolean isOn() { return on; }

    void set(boolean v, boolean animate) {
        on = v;
        if (an != null) an.cancel();
        float to = v ? 1f : 0f;
        if (!animate) { p = to; invalidate(); return; }
        an = ValueAnimator.ofFloat(p, to);
        an.setDuration(180);
        an.setInterpolator(Fold.curve());
        an.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator x) {
                p = (Float) x.getAnimatedValue();
                invalidate();
            }
        });
        an.start();
    }

    @Override
    protected void onMeasure(int wms, int hms) {
        setMeasuredDimension(Ui.dp(46), Ui.dp(28));
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float th = Ui.dpf(24), tw = Ui.dpf(44);
        float left = (w - tw) / 2, top = (h - th) / 2;
        r.set(left + Ui.dpf(0.75f), top + Ui.dpf(0.75f), left + tw - Ui.dpf(0.75f), top + th - Ui.dpf(0.75f));
        // 軌道：關的細框淡出、開的白底淡入
        trackOff.setAlpha((int) (0x59 * (1 - p)));
        trackOn.setAlpha((int) (255 * p));
        c.drawRoundRect(r, th / 2, th / 2, trackOff);
        c.drawRoundRect(r, th / 2, th / 2, trackOn);
        float kr = Ui.dpf(8);
        float kx = left + th / 2 + (tw - th) * p, ky = top + th / 2;
        knobOff.setAlpha((int) (0xA6 * (1 - p)));
        knobOn.setAlpha((int) (255 * p));
        c.drawCircle(kx, ky, kr, knobOff);
        c.drawCircle(kx, ky, kr, knobOn);
    }
}
