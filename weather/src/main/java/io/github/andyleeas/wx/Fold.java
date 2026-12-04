package io.github.andyleeas.wx;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.ViewGroup;
import android.os.Build;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

import java.util.WeakHashMap;

/**
 * 收折動畫：高度展開／收起＋淡入淡出（240 ms、Material 標準曲線）。
 * 只在動畫期間逐格改高度，結束後恢復 WRAP_CONTENT，平常不佔任何資源。
 */
final class Fold {
    static final long MS = 240;
    private static final WeakHashMap<View, ValueAnimator> running = new WeakHashMap<>();

    private Fold() {}

    /** Material 標準曲線 cubic-bezier(0.4, 0, 0.2, 1)。PathInterpolator 要 API 21，4.x 用 Bezier 算同一條。 */
    static Interpolator curve() {
        if (Build.VERSION.SDK_INT >= 21) return new PathInterpolator(0.4f, 0f, 0.2f, 1f);
        return new Bezier(0.4f, 0f, 0.2f, 1f);
    }

    /** 三次貝茲曲線 (起點 0,0、終點 1,1)：先建 64 段查表，內插。 */
    static final class Bezier implements Interpolator {
        private static final int N = 64;
        private final float[] xs = new float[N + 1], ys = new float[N + 1];

        Bezier(float x1, float y1, float x2, float y2) {
            for (int i = 0; i <= N; i++) {
                float t = i / (float) N, u = 1 - t;
                xs[i] = 3 * u * u * t * x1 + 3 * u * t * t * x2 + t * t * t;
                ys[i] = 3 * u * u * t * y1 + 3 * u * t * t * y2 + t * t * t;
            }
        }

        @Override
        public float getInterpolation(float x) {
            if (x <= 0) return 0;
            if (x >= 1) return 1;
            int lo = 0, hi = N;
            while (hi - lo > 1) {
                int m = (lo + hi) >>> 1;
                if (xs[m] < x) lo = m; else hi = m;
            }
            float d = xs[hi] - xs[lo];
            float f = d <= 0 ? 0 : (x - xs[lo]) / d;
            return ys[lo] + (ys[hi] - ys[lo]) * f;
        }
    }

    /** 不做動畫，直接設定狀態（初始化用）。 */
    static void set(View v, boolean open) {
        cancel(v);
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp != null) { lp.height = ViewGroup.LayoutParams.WRAP_CONTENT; v.setLayoutParams(lp); }
        v.setAlpha(1f);
        v.setVisibility(open ? View.VISIBLE : View.GONE);
    }

    static void animate(final View v, final boolean open) {
        int from = v.getVisibility() == View.VISIBLE ? v.getHeight() : 0;
        cancel(v);
        final ViewGroup.LayoutParams lp = v.getLayoutParams();
        int to = 0;
        if (open) {
            v.setVisibility(View.VISIBLE);
            to = measure(v);
        }
        if (lp == null || from == to) { set(v, open); return; }
        lp.height = from;
        v.setLayoutParams(lp);
        final float a0 = open ? 0f : 1f, a1 = open ? 1f : 0f;
        ValueAnimator an = ValueAnimator.ofInt(from, to);
        an.setDuration(MS);
        an.setInterpolator(curve());
        an.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator x) {
                lp.height = (Integer) x.getAnimatedValue();
                v.setAlpha(a0 + (a1 - a0) * x.getAnimatedFraction());
                v.requestLayout();
            }
        });
        an.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(Animator x) { cancelled = true; }
            @Override public void onAnimationEnd(Animator x) {
                running.remove(v);
                if (!cancelled) set(v, open);
            }
        });
        running.put(v, an);
        an.start();
    }

    /** 文字內容改變時（例如小灰字展開），讓高度平滑過渡。 */
    static void text(final View v, Runnable change) {
        int from = v.getHeight();
        cancel(v);
        change.run();
        if (from == 0 || v.getVisibility() != View.VISIBLE) return;
        int to = measure(v);
        final ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp == null || from == to) return;
        lp.height = from;
        v.setLayoutParams(lp);
        ValueAnimator an = ValueAnimator.ofInt(from, to);
        an.setDuration(180);
        an.setInterpolator(curve());
        an.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator x) {
                lp.height = (Integer) x.getAnimatedValue();
                v.requestLayout();
            }
        });
        an.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator x) {
                running.remove(v);
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                v.setLayoutParams(lp);
            }
        });
        running.put(v, an);
        an.start();
    }

    private static void cancel(View v) {
        ValueAnimator a = running.remove(v);
        if (a != null) a.cancel();
    }

    private static int measure(View v) {
        int w = v.getWidth();
        if (w == 0 && v.getParent() instanceof View) {
            View p = (View) v.getParent();
            w = p.getWidth() - p.getPaddingLeft() - p.getPaddingRight();
        }
        if (w <= 0) w = Ui.screenW;
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        return v.getMeasuredHeight();
    }

    /** ＋／－ 記號：直線隨展開縮短、整個轉半圈，和區塊動畫同步。 */
    static final class Sign extends View {
        private float p; // 0 = ＋（收起），1 = －（展開）
        private final Paint s = Ui.stroke(Ui.SEC, 1.5f);
        private ValueAnimator an;

        Sign(Context c, boolean open) {
            super(c);
            p = open ? 1f : 0f;
        }

        void set(boolean open, boolean animate) {
            if (an != null) an.cancel();
            float to = open ? 1f : 0f;
            if (!animate) { p = to; invalidate(); return; }
            an = ValueAnimator.ofFloat(p, to);
            an.setDuration(MS);
            an.setInterpolator(curve());
            an.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator x) {
                    p = (Float) x.getAnimatedValue();
                    invalidate();
                }
            });
            an.start();
        }

        @Override
        protected void onDraw(Canvas c) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = Ui.dpf(6);
            c.save();
            c.rotate(p * 180f, cx, cy);
            c.drawLine(cx - r, cy, cx + r, cy, s);
            float v = r * (1f - p);
            if (v > 0.5f) c.drawLine(cx, cy - v, cx, cy + v, s);
            c.restore();
        }
    }
}
