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
        if (n != count) requestLayout();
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

    // 12-05 使用者選「白條＋定位箭頭」：第一頁 (目前位置) 那一條換成小小的定位箭頭；只有一個地點時也顯示這個箭頭。
    // 箭頭先畫成點陣圖 (4.x 的 drawPath 每次都用 CPU 畫)，之後只貼圖、改透明度。
    private android.graphics.Bitmap arrow;
    private final Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG);

    private android.graphics.Bitmap arrow() {
        if (arrow != null) return arrow;
        int sz = Math.max(1, Math.round(Ui.dpf(9)));
        arrow = android.graphics.Bitmap.createBitmap(sz, sz, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(arrow);
        float k = sz / 12f;
        android.graphics.Path a = new android.graphics.Path();
        a.moveTo(10.6f * k, 1.4f * k);
        a.lineTo(1.6f * k, 5.2f * k);
        a.lineTo(5.3f * k, 6.5f * k);
        a.lineTo(6.6f * k, 10.2f * k);
        a.close();
        Paint f = Ui.fill(Ui.WHITE);
        f.setAntiAlias(true);
        c.drawPath(a, f);
        return arrow;
    }

    /** 自己的寬度：每頁一格 (目前那頁長一點)，放在地名旁邊 (12-05 使用者選的位置)。 */
    float want() {
        if (n < 1) return 0;
        return n * Ui.dpf(10) + Ui.dpf(14) + (n - 1) * Ui.dpf(6);
    }

    @Override
    protected void onMeasure(int wms, int hms) {
        setMeasuredDimension((int) Math.ceil(want()), Ui.dp(24));
    }

    @Override
    protected void onDraw(Canvas c) {
        if (n < 1) return;
        float base = Ui.dpf(10), grow = Ui.dpf(14), gap = Ui.dpf(6), th = Ui.dpf(1.5f);
        float total = n * base + grow + (n - 1) * gap;
        float x = (getWidth() - total) / 2f, y = getHeight() / 2f;
        for (int i = 0; i < n; i++) {
            float t = Math.max(0f, 1f - Math.abs(pos - i));   // 1 = 目前這頁
            float w = base + grow * t;
            int a = Math.round(255 * (0.25f + 0.75f * t));
            if (i == 0) {   // 目前位置：定位箭頭，在自己那一格置中
                android.graphics.Bitmap b = arrow();
                bp.setAlpha(a);
                c.drawBitmap(b, Math.round(x + (w - b.getWidth()) / 2f), Math.round(y - b.getHeight() / 2f), bp);
            } else {
                p.setAlpha(a);
                c.drawRect(x, y - th / 2, x + w, y + th / 2, p);
            }
            x += w + gap;
        }
    }
}
