package io.github.andyleeas.wx;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;

/**
 * 唯讀提供「現在」的天氣快照給其他 App（例如 EVO 桌面的主頁），
 * 讓桌面不用自己定位、不用重複抓網路。
 *
 * content://io.github.andyleeas.weather2.now/now  → 一列；沒有資料時零列。
 * 每次同步完成（Widget.update）會 notifyChange，訂閱的 App 會自動重讀。
 * 數值欄位沒有資料時是 null。hours：未來 12 小時「時間(秒):氣溫」以分號分隔。
 */
public final class WxProvider extends ContentProvider {
    /** authority = App 的 ID + ".now"：單獨版是 io.github.andyleeas.weather2.now，完整版跟著完整版的 ID。 */
    static String auth(Context c) { return c.getPackageName() + ".now"; }
    static Uri uri(Context c) { return Uri.parse("content://" + auth(c) + "/now"); }
    static final String[] COLS = {
            "place", "temp", "text", "feels", "hi", "lo", "dew", "pop",
            "rain", "aqi", "uv", "gust", "sync_at", "warn", "hours", "failed", "stale_min"};

    @Override
    public boolean onCreate() { return true; }

    @Override
    public Cursor query(Uri uri, String[] projection, String sel, String[] args, String sort) {
        MatrixCursor c = new MatrixCursor(COLS, 1);
        Context ctx = getContext();
        if (ctx == null) return c;
        App.ensure(ctx);   // 查詢可能比 Application.onCreate 早到
        Wx w;
        try {
            w = Repo.current != null ? Repo.current : Repo.build();
        } catch (Exception e) {
            return c;
        }
        kick(ctx, w);
        if (w == null || !w.hasData()) return c;

        Float hi = null, lo = null;
        if (w.dMax.length > 0 && !Float.isNaN(w.dMax[0])) hi = w.dMax[0];
        if (w.dMin.length > 0 && !Float.isNaN(w.dMin[0])) lo = w.dMin[0];
        String warn = null;
        if (!w.warns.isEmpty()) warn = w.warns.get(0).title();
        StringBuilder h = new StringBuilder();
        for (int i = 0, n = 0; i < w.hT.length && i < w.hTemp.length && n < 12; i++) {
            if (Float.isNaN(w.hTemp[i])) continue;
            if (h.length() > 0) h.append(';');
            h.append(w.hT[i]).append(':').append(Math.round(w.hTemp[i] * 10f) / 10f);
            n++;
        }
        String rain = w.rainMain();   // 12-05：桌面主頁一行放不下補充 (距離、方向)，只給主句
        c.addRow(new Object[]{
                w.place,
                f(w.temp),
                w.text,
                f(w.feels),
                hi,
                lo,
                f(w.dew),
                f(w.popNow),
                rain.length() > 0 ? rain : null,
                w.aqi >= 0 ? w.aqi : null,
                f(w.uv),
                f(w.gust),
                w.syncAt,
                warn,
                h.toString(),
                w.error != null ? 1 : 0,                 // 12-05 夜：上一次更新失敗 (桌面顯示「太久沒更新」用)
                Prefs.num("staleMin", 120)});           // 天氣設定的 Outdated after (分鐘)
        return c;
    }

    private static boolean kicked;

    /**
     * EVO：桌面一讀天氣就確定背景同步已經排好；完全沒資料時馬上同步一次。
     * 這樣在 4.1 (定位權限安裝時就給了) 不用先打開天氣，主頁就會有天氣。每個行程只做一次。
     */
    private static synchronized void kick(Context c, Wx w) {
        if (kicked) return;
        kicked = true;
        try {
            Jobs.ensurePeriodic(c);
            if (w == null || !w.hasData()) Jobs.syncNow(c);
        } catch (Exception ignored) {
        }
    }

    private static Float f(float v) { return Float.isNaN(v) ? null : v; }

    /** 同步完成後通知訂閱者。 */
    static void changed(Context c) {
        try {
            c.getContentResolver().notifyChange(uri(c), null);
        } catch (Exception ignored) {
        }
    }

    @Override
    public String getType(Uri uri) { return "vnd.android.cursor.item/vnd." + auth(getContext()); }

    @Override
    public Uri insert(Uri uri, ContentValues v) { throw new UnsupportedOperationException(); }

    @Override
    public int delete(Uri uri, String s, String[] a) { return 0; }

    @Override
    public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
