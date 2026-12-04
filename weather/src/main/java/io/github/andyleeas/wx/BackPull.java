package io.github.andyleeas.wx;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/**
 * 在第一頁繼續往右拉時，左側空出來的地方出現一個被拉長的「<」。
 * p：0 = 看不到，1 = 拉夠了（放開就返回）；超過 1 會再多拉長一點但不再變。
 */
final class BackPull extends View {
    private float p, gap;
    private ValueAnimator an;
    private final Paint s = Ui.stroke(Ui.WHITE, 2f);
    private final Path path = new Path();

    BackPull(Context c) {
        super(c);
        setWillNotDraw(false);
    }

    /** v：拉動程度（1 = 放開就返回）；gapPx：畫面左邊空出來的寬度，箭頭只畫在這裡面，不碰到字。 */
    void set(float v, float gapPx) {
        if (an != null) an.cancel();
        p = v;
        gap = gapPx;
        invalidate();
    }

    boolean armed() { return p >= 1f; }

    void hide() {
        if (an != null) an.cancel();
        final float g0 = gap;
        an = ValueAnimator.ofFloat(p, 0f);
        an.setDuration(180);
        an.setInterpolator(Fold.curve());
        an.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                p = (Float) a.getAnimatedValue();
                gap = g0 * (1f - a.getAnimatedFraction());
                invalidate();
            }
        });
        an.start();
    }

    @Override
    protected void onDraw(Canvas c) {
        float margin = Ui.dpf(8);
        float room = gap - 2 * margin;            // 空白區內可用寬度
        if (p <= 0.01f || room < Ui.dpf(4)) return;
        float q = Math.min(p, 1f);
        float cy = getHeight() / 2f;
        float w = Math.min(room, Ui.dpf(6) + Ui.dpf(30) * q);   // 被拉長的寬度，永遠塞得進空白
        float half = Ui.dpf(15) - Ui.dpf(5) * q;                  // 越拉越扁
        float tip = margin + (room - w) / 2f;                     // 在空白區裡置中
        boolean on = p >= 1f;
        s.setStrokeWidth(Ui.dpf(on ? 2.5f : 2f));
        s.setAlpha(on ? 255 : Math.round(255 * q * 0.85f));      // 隨拉動程度亮起
        path.reset();
        path.moveTo(tip + w, cy - half);
        path.lineTo(tip, cy);
        path.lineTo(tip + w, cy + half);
        c.drawPath(path, s);
    }
}
