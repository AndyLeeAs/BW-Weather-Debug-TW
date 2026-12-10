package io.github.andyleeas.wx;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Build;
import android.os.Bundle;
import android.text.TextPaint;
import android.util.SizeF;
import android.view.View;
import android.widget.RemoteViews;

import java.util.HashMap;

/**
 * 主畫面小工具（Android 5 已移除鎖定畫面小工具）。依實際大小換版型：
 * - 小　2×1：氣溫｜露點＋會不會下雨
 * - 方　2×2：氣溫、地名、天氣、露點、會不會下雨
 * - 寬　4×1：氣溫｜地名·時間／會不會下雨／露點·陣風·AQI·UV
 * - 大　4×2：地名·時間／氣溫＋天氣｜2×2 數值（露點、陣風、AQI、紫外線）／會不會下雨；約 4×3 以上再加 12 小時曲線
 * 所有版型四周 16dp，區塊之間用等權重的空白平均分配剩餘高度，避免某一邊空一大塊。
 * Android 12 以上交給系統依尺寸挑版型；舊版依 launcher 回報的尺寸挑。
 * 不設定定時更新，只在同步完成後推一次。
 */
final class Widget {
    static final int SMALL = 0, SQUARE = 1, WIDE = 2, LARGE = 3;
    private static final int WHITE = 0xFFFFFFFF, SEC = 0xA6FFFFFF, BLACK = 0xFF000000;

    private Widget() {}

    static void update(Context c, Wx w) {
        if (w == null) return;
        WxProvider.changed(c);   // Start 桌面等訂閱者重讀
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            int[] ids = m.getAppWidgetIds(new ComponentName(c, WidgetProvider.class));
            if (ids == null) return;
            for (int id : ids) m.updateAppWidget(id, forId(c, m, id, w));
        } catch (Exception ignored) {
        }
    }

    /** 依某個小工具目前的大小產生畫面。 */
    static RemoteViews forId(Context c, AppWidgetManager m, int id, Wx w) {
        if (Build.VERSION.SDK_INT >= 31) {
            HashMap<SizeF, RemoteViews> map = new HashMap<>();
            map.put(new SizeF(110, 40), views(c, w, SMALL, 110, 40));
            map.put(new SizeF(110, 100), views(c, w, SQUARE, 110, 110));
            map.put(new SizeF(200, 40), views(c, w, WIDE, 250, 60));
            map.put(new SizeF(200, 100), views(c, w, LARGE, 250, 110));
            map.put(new SizeF(200, 140), views(c, w, LARGE, 280, 150));
            map.put(new SizeF(200, 215), views(c, w, LARGE, 300, 250));
            map.put(new SizeF(200, 320), views(c, w, LARGE, 300, 360));
            return new RemoteViews(map);
        }
        int wd = 250, ht = 110;
        try {
            Bundle o = m.getAppWidgetOptions(id);
            // 直向時寬度看 MIN_WIDTH、高度看 MAX_HEIGHT（launcher 的慣例）
            int a = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0);
            int b = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0);
            if (a > 0) wd = a;
            if (b > 0) ht = b;
        } catch (Exception ignored) {
        }
        int kind = wd < 200 ? (ht < 100 ? SMALL : SQUARE) : (ht < 100 ? WIDE : LARGE);
        return views(c, w, kind, wd, ht);
    }

    static RemoteViews views(Context c, Wx w, int kind, int wdp, int hdp) {
        int layout = kind == SMALL ? R.layout.widget_small : kind == SQUARE ? R.layout.widget_square
                : kind == WIDE ? R.layout.widget_wide : R.layout.widget_large;
        RemoteViews v = new RemoteViews(c.getPackageName(), layout);
        v.setTextViewText(R.id.w_temp, Fmt.deg(w.temp));

        // 露點＋悶熱標籤（≥ 20°C 反白）
        String dewTag = Fmt.dewTag(w.dew);
        boolean hot = !Float.isNaN(w.dew) && w.dew >= 20;
        if (kind == LARGE) v.setTextViewText(R.id.w_v1, Float.isNaN(w.dew) ? "--" : Math.round(w.dew) + "°");
        else v.setTextViewText(R.id.w_dew, Float.isNaN(w.dew) ? L.p("Dew --", "露點 --") : L.p("Dew ", "露點 ") + Math.round(w.dew) + "°");
        tag(v, dewTag, hot);

        String rain = w.rainMain();   // 12-05：小工具一行放不下補充，只放主句
        if (rain.length() == 0) rain = w.text;
        v.setTextViewText(R.id.w_rain, rain);

        String time = w.syncAt > 0 ? Fmt.hm(w.syncAt) : "--:--";
        String hilo = w.dMax.length > 0 && !Float.isNaN(w.dMax[0]) ? Fmt.deg(w.dMin[0]) + " / " + Fmt.deg(w.dMax[0]) : "";
        switch (kind) {
            case SQUARE:
                v.setTextViewText(R.id.w_place, w.place);
                v.setTextViewText(R.id.w_time, time);
                v.setTextViewText(R.id.w_cond, join(w.text, hilo));
                break;
            case WIDE: {
                v.setTextViewText(R.id.w_place, w.place + " · " + time + (w.warns.isEmpty() ? "" : " · " + w.warns.get(0).title()));
                StringBuilder b = new StringBuilder();
                if (!Float.isNaN(w.gust)) b.append(L.p("Gust ", "陣風 ")).append(Fmt.one(w.gust));
                if (w.aqi >= 0) b.append(b.length() > 0 ? " · " : "").append(L.p("AQI ", "空品 ")).append(w.aqi);
                if (!Float.isNaN(w.uv)) b.append(b.length() > 0 ? " · " : "").append(L.p("UV ", "紫外線 ")).append(Math.round(w.uv));
                v.setTextViewText(R.id.w_mid, b.toString());
                break;
            }
            case LARGE: {
                v.setTextViewText(R.id.w_place, w.place);
                v.setTextViewText(R.id.w_time, time);
                v.setTextViewText(R.id.w_cond, join(w.text, hilo));
                v.setTextViewText(R.id.w_v2, Float.isNaN(w.gust) ? "--" : Fmt.one(w.gust));
                v.setTextViewText(R.id.w_v3, w.aqi < 0 ? "--" : String.valueOf(w.aqi));
                v.setTextViewText(R.id.w_v4, Float.isNaN(w.uv) ? "--" : String.valueOf(Math.round(w.uv)));
                int warnH = 0;
                if (!w.warns.isEmpty()) {
                    Cwa.Warn x = w.warns.get(0);
                    v.setTextViewText(R.id.w_warn, x.title() + (x.end > 0 ? L.p("  until ", "  至 ") + Fmt.hm(x.end) : ""));
                    v.setViewVisibility(R.id.w_warn, View.VISIBLE);
                    warnH = 26;
                } else {
                    v.setViewVisibility(R.id.w_warn, View.GONE);
                }
                // 很矮的 4×2（< 120dp）收掉四格；約 4×3 以上（≥ 215dp）才放 12 小時曲線
                v.setViewVisibility(R.id.w_metrics, hdp >= 120 ? View.VISIBLE : View.GONE);
                // 很高（約 4×4）時字級與曲線一起放大，不讓內容縮在上半部
                boolean tall = hdp >= 300;
                v.setTextViewTextSize(R.id.w_temp, android.util.TypedValue.COMPLEX_UNIT_SP, tall ? 64 : 48);
                v.setTextViewTextSize(R.id.w_rain, android.util.TypedValue.COMPLEX_UNIT_SP, tall ? 15 : 13);
                int chartH = Math.min(hdp - 190 - warnH - (tall ? 24 : 0), tall ? 150 : 110);
                Bitmap bmp = hdp >= 215 && chartH >= 40 ? chart(w, wdp - 32, chartH) : null;
                if (bmp != null) {
                    v.setImageViewBitmap(R.id.w_chart, bmp);
                    v.setInt(R.id.w_chart, "setColorFilter", WHITE);
                    v.setViewVisibility(R.id.w_chart, View.VISIBLE);
                    v.setViewVisibility(R.id.w_sp3, View.VISIBLE);
                } else {
                    v.setViewVisibility(R.id.w_chart, View.GONE);
                    v.setViewVisibility(R.id.w_sp3, View.GONE);
                }
                break;
            }
            default:
                break;
        }
        Intent i = new Intent(c, MainActivity.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        v.setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(c, 0, i, flags));
        return v;
    }

    private static String join(String a, String b) {
        if (a == null || a.length() == 0) return b;
        if (b == null || b.length() == 0) return a;
        return a + " · " + b;
    }

    /** 反白或灰字的小標籤。 */
    private static void tag(RemoteViews v, String text, boolean hot) {
        v.setTextViewText(R.id.w_tag, text);
        v.setInt(R.id.w_tag, "setBackgroundResource", hot ? R.drawable.widget_pill : 0);
        v.setTextColor(R.id.w_tag, hot ? BLACK : SEC);
        v.setViewVisibility(R.id.w_tag, text.length() == 0 ? View.GONE : View.VISIBLE);
    }

    /**
     * 12 小時曲線：溫度折線（每 3 小時標數字）＋雨量長條＋時刻。
     * 畫成 ALPHA_8 點陣圖（只有透明度，每像素 1 byte），再由 ImageView 的濾色上成白色——
     * 跨行程傳給桌面的資料量是一般彩色圖的 1/4。
     */
    static Bitmap chart(Wx w, int wdp, int hdp) {
        int n = Math.min(13, w.hT.length);
        if (n < 2 || wdp <= 0) return null;
        float d = Ui.dp;
        int W = Math.round(wdp * d), H = Math.round(hdp * d);
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ALPHA_8);
        Canvas c = new Canvas(b);
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(1.5f * d);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setAlpha(255);
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint dim = new Paint(Paint.ANTI_ALIAS_FLAG);
        dim.setAlpha(90);
        TextPaint tv = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        tv.setTextSize(11 * Ui.sp);
        if (Ui.regular != null) tv.setTypeface(Ui.regular);
        Ui.features(tv);
        tv.setTextAlign(Paint.Align.CENTER);
        tv.setAlpha(230);
        TextPaint th = new TextPaint(tv);
        th.setTextSize(10 * Ui.sp);
        th.setAlpha(110);

        float labelH = 12 * d;              // 底部時刻
        float barMax = Math.min(16 * d, H * 0.25f);
        float barBase = H - labelH - 2 * d;
        float tTop = 14 * d, tBot = barBase - barMax - 6 * d;
        if (tBot - tTop < 8 * d) tBot = tTop + 8 * d;

        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            float t = w.hTemp[i];
            if (Float.isNaN(t)) continue;
            lo = Math.min(lo, t);
            hi = Math.max(hi, t);
        }
        if (lo > hi) { lo = 0; hi = 1; }
        float span = Math.max(3f, hi - lo);
        float pad = 8 * d, step = (W - 2 * pad) / (n - 1f);

        Path p = new Path();
        boolean started = false;
        for (int i = 0; i < n; i++) {
            float t = w.hTemp[i];
            if (Float.isNaN(t)) { started = false; continue; }
            float x = pad + i * step, y = tBot - (t - lo) / span * (tBot - tTop);
            if (!started) { p.moveTo(x, y); started = true; } else p.lineTo(x, y);
        }
        c.drawPath(p, line);
        double logMax = Math.log1p(20);
        float bw = Math.min(step * 0.4f, 6 * d);
        for (int i = 0; i < n; i++) {
            float x = pad + i * step;
            float t = w.hTemp[i];
            if (!Float.isNaN(t) && (i % 3 == 0)) {
                float y = tBot - (t - lo) / span * (tBot - tTop);
                c.drawCircle(x, y, (i == 0 ? 3f : 2f) * d, dot);
                c.drawText(Math.round(t) + "°", x, y - 5 * d, tv);
            }
            float mm = i < w.hMm.length ? w.hMm[i] : Float.NaN;
            if (Float.isNaN(mm) || mm < 0.1f) {
                c.drawCircle(x, barBase - 1 * d, 1f * d, dim);
            } else {
                float h = (float) (Math.min(1.0, Math.log1p(mm) / logMax) * barMax);
                c.drawRect(x - bw / 2, barBase - Math.max(h, 2 * d), x + bw / 2, barBase, bar);
            }
            if (i % 3 == 0) {
                int hr = Fmt.hour(w.hT[i]);
                c.drawText(i == 0 ? L.t("Now") : (hr < 10 ? "0" + hr : String.valueOf(hr)), x, H - 2 * d, th);
            }
        }
        return b;
    }
}
