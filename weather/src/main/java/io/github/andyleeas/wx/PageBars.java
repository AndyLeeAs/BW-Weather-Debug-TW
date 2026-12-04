package io.github.andyleeas.wx;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/**
 * 地點頁碼（和 Start 桌面同一種）：每頁一條短細線，目前那條變長變亮；
 * 拖曳時跟著手指連續移動，放開後平滑滑到定位。
 */
final class PageBars extends View {
    private int n;
    private float pos;
    private ValueAnimator an;
    private final Paint p = Ui.fill(Ui.WHITE);

    PageBars(Context c) { super(c); }

    void setCount(int count) {
        n = count;
        invalidate();
    }

    int count() { return n; }

    void setPos(float f) {
        if (an != null) an.cancel();
        pos = f;
        invalidate();
    }

    void animateTo(float f, long ms) {
        if (an != null) an.cancel();
        an = ValueAnimator.ofFloat(pos, f);
        an.setDuration(ms);
        an.setInterpolator(Fold.curve());
        an.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                pos = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        an.start();
    }

    @Override
    protected void onMeasure(int wms, int hms) {
        setMeasuredDimension(MeasureSpec.getSize(wms), Ui.dp(24));
    }

    @Override
    protected void onDraw(Canvas c) {
        if (n < 2) return;
        float base = Ui.dpf(10), grow = Ui.dpf(14), gap = Ui.dpf(6), th = Ui.dpf(1.5f);
        float total = n * base + grow + (n - 1) * gap;
        float x = (getWidth() - total) / 2f, y = getHeight() / 2f;
        for (int i = 0; i < n; i++) {
            float t = Math.max(0f, 1f - Math.abs(pos - i));   // 1 = 目前這頁
            float w = base + grow * t;
            p.setAlpha(Math.round(255 * (0.25f + 0.75f * t)));
            c.drawRect(x, y - th / 2, x + w, y + th / 2, p);
            x += w + gap;
        }
    }
}
