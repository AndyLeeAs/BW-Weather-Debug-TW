package io.github.andyleeas.wx;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.widget.EditText;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.widget.TextView;

/**
 * 黑白主題：只有白色的不同透明度，沒有任何彩色。強調用「字重」與「反白」而不是顏色。
 * 所有 Paint 在建構時建立，onDraw 內不配置物件。
 */
final class Ui {
    static float dp, sp;
    static int screenW;
    static Typeface thin, light, regular, medium, bold, mono;

    // EVO 只有深色 (BS 的三合一會向桌面問深淺色，EVO 沒有淺色主題)。名稱沿用：WHITE＝前景色、BLACK＝背景色。
    // 保留成 static int 和 theme()，之後 EVO 加淺色時照 BS 的做法接上就好。
    static boolean dark = true;
    static int WHITE = 0xFFFFFFFF;
    static int SEC = 0xA6FFFFFF;
    static int TER = 0x66FFFFFF;
    static int FAINT = 0x33FFFFFF;
    static int LINE = 0x24FFFFFF;
    static int BLACK = 0xFF000000;

    /** 套用主題顏色。要在建立畫面 (和 Paint) 之前呼叫。EVO 目前固定深色。 */
    static void theme(Context c) {
        boolean d = true;
        dark = d;
        int f = d ? 0xFFFFFF : 0x000000;
        WHITE = 0xFF000000 | f;
        SEC = 0xA6000000 | f;
        TER = 0x66000000 | f;
        FAINT = 0x33000000 | f;
        LINE = 0x24000000 | f;
        BLACK = 0xFF000000 | (d ? 0x000000 : 0xFFFFFF);
    }

    /** 前景色 (深色白、淺色黑)，a 是透明度 0..255。 */
    static int ink(int a) { return (a << 24) | (WHITE & 0xFFFFFF); }

    /** 背景色，a 是透明度 0..255。 */
    static int bg(int a) { return (a << 24) | (BLACK & 0xFFFFFF); }

    private Ui() {}

    static void init(Context c) {
        theme(c);
        DisplayMetrics m = c.getResources().getDisplayMetrics();
        dp = m.density;
        sp = m.scaledDensity;
        screenW = m.widthPixels;
        // 字型：Inter (OFL，assets/fonts，只留拉丁字元)，跟 <null> 桌面同一套 (見 DESIGN.md)。
        // 中文 (地名、測站名) 由系統字型自動補上。
        if (thin == null) {
            thin = font(c, "InterDisplay-Thin", "sans-serif-thin", Typeface.NORMAL);
            light = font(c, "Inter-Light", "sans-serif-light", Typeface.NORMAL);
            regular = font(c, "Inter-Regular", "sans-serif", Typeface.NORMAL);
            medium = font(c, "Inter-Medium", "sans-serif-medium", Typeface.NORMAL);
            bold = font(c, "Inter-Bold", "sans-serif", Typeface.BOLD);
            mono = Typeface.MONOSPACE;
        }
    }

    static int dp(float v) { return Math.round(v * dp); }
    static float dpf(float v) { return v * dp; }

    private static Typeface font(Context c, String asset, String fallback, int style) {
        try {
            return Typeface.createFromAsset(c.getAssets(), "wx_fonts/" + asset + ".ttf");
        } catch (Exception e) {
            return Typeface.create(fallback, style);
        }
    }

    /** 數字等寬 (tnum)、0 加斜線 (zero)。⚠ 字型特徵要 API 21，4.1～4.4 沒有 (數字不等寬、0 沒有斜線)。 */
    static final String FEATURES = "tnum, zero";

    /** 套用 tnum／zero (API 21+；舊版不做事)。 */
    static void features(Paint p) {
        if (Build.VERSION.SDK_INT >= 21) p.setFontFeatureSettings(FEATURES);
    }

    /** 字距 (API 21+；舊版不做事)。 */
    static void spacing(TextView t, float em) {
        if (Build.VERSION.SDK_INT >= 21) t.setLetterSpacing(em);
    }

    /**
     * 輸入框的底線：5.0 以上 Material 主題本來就是灰白細線 (colorControlNormal)；
     * 4.1～4.4 的 Holo 是藍綠色，違反「只有黑白」，所以換成自己畫的細線 (有焦點時亮白)。
     */
    static void field(EditText e) {
        if (Build.VERSION.SDK_INT >= 21) return;
        final int pad = dp(8);
        e.setBackgroundDrawable(new Drawable() {
            private final Paint p = new Paint();
            @Override public void draw(Canvas c) {
                boolean focus = false;
                for (int s : getState()) if (s == android.R.attr.state_focused) focus = true;
                p.setColor(focus ? WHITE : TER);
                float h = Math.max(1f, dpf(focus ? 1.5f : 1f));
                c.drawRect(getBounds().left, getBounds().bottom - pad - h, getBounds().right, getBounds().bottom - pad, p);
            }
            @Override public boolean isStateful() { return true; }
            @Override protected boolean onStateChange(int[] s) { invalidateSelf(); return true; }
            @Override public void setAlpha(int a) { }
            @Override public void setColorFilter(ColorFilter cf) { }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
            @Override public boolean getPadding(android.graphics.Rect r) { r.set(0, pad, 0, pad + pad); return true; }
        });
    }

    static TextPaint text(float sizeSp, int color, Typeface tf, Paint.Align align) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        features(p);
        p.setTextSize(sizeSp * sp);
        p.setColor(color);
        p.setTypeface(tf);
        p.setTextAlign(align);
        return p;
    }

    static Paint fill(int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setStyle(Paint.Style.FILL);
        return p;
    }

    static Paint stroke(int color, float widthDp) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(widthDp * dp);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        return p;
    }

    static TextView tv(Context c, float sizeSp, int color, Typeface tf) {
        TextView t = new TextView(c);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        t.setTextColor(color);
        t.setTypeface(tf);
        if (Build.VERSION.SDK_INT >= 21) t.setFontFeatureSettings(FEATURES);
        t.setIncludeFontPadding(false);
        return t;
    }

    /** 讓文字頂端對齊 top 的基線。 */
    static float baseline(Paint p, float top) { return top - p.ascent(); }

    private static final android.graphics.Rect inkR = new android.graphics.Rect();

    /**
     * 靠右對齊時要補的位移：Align.RIGHT 對齊的是字的「前進寬度」，最後一個字右邊還有一段空白 (右側距)，
     * 而且這段空白跟著字級變大。10sp 的標題和 16sp 的數字靠同一個 x 對齊，看得到的右緣會差 0.5～1dp。
     * 畫在 x + inkRight(...) 就是讓「看得到的筆畫」右緣落在 x。12-05 7 days 標題和數字對不齊時加的。
     * 會配置物件 (getTextBounds)，要在排版時先算好，不要在 onDraw 裡叫。
     */
    static float inkRight(Paint p, String s) {
        if (s == null || s.length() == 0) return 0;
        p.getTextBounds(s, 0, s.length(), inkR);
        return p.measureText(s) - inkR.right;
    }

    /** 筆畫的寬度 (不含左右空白)。排版時用，會配置物件。 */
    static float inkWidth(Paint p, String s) {
        if (s == null || s.length() == 0) return 0;
        p.getTextBounds(s, 0, s.length(), inkR);
        return inkR.width();
    }

    /**
     * 靠左畫時，筆畫中心離原點多遠。畫在 cx - inkMid(...) (Align.LEFT) 就是讓看得到的字置中在 cx。
     * 12-05 7 days 欄位標題置中在欄上用的；排版時算好，不要在 onDraw 裡叫。
     */
    static float inkMid(Paint p, String s) {
        if (s == null || s.length() == 0) return 0;
        p.getTextBounds(s, 0, s.length(), inkR);
        return (inkR.left + inkR.right) / 2f;
    }

    /**
     * drawLines 格式的線段 (x0,y0,x1,y1…，前 n 個數) 有沒有穿過長方形 (l,t,r,b)。
     * 12-05：圖上的小字 (門檻、數值) 放之前先問這裡，會被線壓到就換位置。Liang–Barsky 裁切，不配置物件。
     */
    static boolean segHits(float[] s, int n, float l, float t, float r, float b) {
        for (int k = 0; k + 3 < n; k += 4) {
            float x0 = s[k], y0 = s[k + 1], x1 = s[k + 2], y1 = s[k + 3];
            if (Math.max(x0, x1) < l || Math.min(x0, x1) > r || Math.max(y0, y1) < t || Math.min(y0, y1) > b) continue;
            float dx = x1 - x0, dy = y1 - y0, u0 = 0, u1 = 1;
            boolean out = false;
            for (int e = 0; e < 4 && !out; e++) {
                float p = e == 0 ? -dx : e == 1 ? dx : e == 2 ? -dy : dy;
                float q = e == 0 ? x0 - l : e == 1 ? r - x0 : e == 2 ? y0 - t : b - y0;
                if (p == 0) {
                    if (q < 0) out = true;
                } else {
                    float u = q / p;
                    if (p < 0) { if (u > u1) out = true; else if (u > u0) u0 = u; }
                    else { if (u < u0) out = true; else if (u < u1) u1 = u; }
                }
            }
            if (!out) return true;
        }
        return false;
    }

    static float clamp(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }
}
