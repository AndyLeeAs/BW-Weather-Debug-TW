package io.github.andyleeas.wx;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.SparseIntArray;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.HashSet;

/**
 * 雷達回波：RainViewer（免金鑰，過去 2 小時、每 10 分鐘一張，zoom 最大 7）。
 * 只抓「以使用者為中心 256×256 px」的範圍（約 280 km 見方，最多 4 張圖磚／影格），
 * 再把 Universal Blue 色階反查回 dBZ，存成 byte（dBZ + 32，0 = 無回波）。
 * 同一份 dBZ 陣列同時用在畫面（灰階）與「30–60 分鐘降雨」外推。
 */
final class Radar {
    static final int Z = 7, N = 256;

    static final class Frames {
        long[] t;
        byte[][] e;
        int ox, oy;
        double lat, lon, kmPx;
    }

    static final class Nowcast {
        long base;            // 最新雷達時間（UTC 秒）
        boolean now;          // 現在頭上就有雨
        int startMin = -1;    // 幾分鐘後開始下雨（10..60），-1 = 一小時內無雨
        float mmh = Float.NaN;
        float nearKm = Float.NaN; // 最近的降雨回波距離
        float nearDir = Float.NaN; // 最近的降雨回波在哪個方位（度，北 = 0，順時針）
        boolean echoNear;     // 60 km 內有降雨回波（用來決定背景是否繼續追蹤）
    }

    private static final HashMap<String, byte[]> cache = new HashMap<>();

    private Radar() {}

    /** 像素 → 圖磚編號（向下取整）。 */
    private static int fd(int px) { return (int) Fmt.floorDiv(px, 256); }

    // ------------------------------------------------------------------ 下載
    static synchronized Frames load(double lat, double lon, int want) throws Exception {
        JSONObject r = new JSONObject(Net.get("https://api.rainviewer.com/public/weather-maps.json"));
        String host = r.optString("host", "https://tilecache.rainviewer.com");
        JSONArray past = r.getJSONObject("radar").getJSONArray("past");
        int n = Math.min(want, past.length());
        if (n == 0) throw new Exception("No radar frames");
        int s = past.length() - n;
        Frames f = new Frames();
        f.lat = lat;
        f.lon = lon;
        f.kmPx = Geo.kmPerPx(lat, Z);
        f.ox = (int) Math.round(Geo.lonToX(lon, Z) * 256) - N / 2;
        f.oy = (int) Math.round(Geo.latToY(lat, Z) * 256) - N / 2;
        f.t = new long[n];
        f.e = new byte[n][];
        HashSet<String> keep = new HashSet<>();
        for (int i = 0; i < n; i++) {
            JSONObject p = past.getJSONObject(s + i);
            f.t[i] = p.getLong("time");
            String key = f.t[i] + "/" + f.ox + "/" + f.oy;
            keep.add(key);
            byte[] e = cache.get(key);
            if (e == null) {
                e = new byte[N * N];
                String path = p.getString("path");
                for (int ty = fd(f.oy); ty <= fd(f.oy + N - 1); ty++) {
                    for (int tx = fd(f.ox); tx <= fd(f.ox + N - 1); tx++) {
                        String url = host + path + "/256/" + Z + "/" + tx + "/" + ty + "/2/0_0.png";
                        blit(Net.bytes(url), e, tx, ty, f.ox, f.oy);
                    }
                }
                cache.put(key, e);
            }
            f.e[i] = e;
        }
        cache.keySet().retainAll(keep);
        return f;
    }

    private static void blit(byte[] png, byte[] dst, int tx, int ty, int ox, int oy) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        // 保留原始 RGB，才能精確反查色階。inPremultiplied 要 API 19；4.1～4.3 解出來是預先相乘的，
        // getPixels 會換回非預乘，但半透明的弱回波 (< 約 15 dBZ) 會有一點誤差，判斷下雨 (≥ 20 dBZ) 不受影響。
        if (android.os.Build.VERSION.SDK_INT >= 19) o.inPremultiplied = false;
        Bitmap b = BitmapFactory.decodeByteArray(png, 0, png.length, o);
        if (b == null) return;
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        b.recycle();
        int last = 0, lastV = 0;
        for (int y = 0; y < h; y++) {
            int ry = ty * 256 + y * 256 / h - oy;
            if (ry < 0 || ry >= N) continue;
            for (int x = 0; x < w; x++) {
                int rx = tx * 256 + x * 256 / w - ox;
                if (rx < 0 || rx >= N) continue;
                int c = px[y * w + x];
                if ((c >>> 24) == 0) continue;
                if (c != last) { last = c; lastV = lut(c); }
                dst[ry * N + rx] = (byte) lastV;
            }
        }
    }

    // ------------------------------------------------------------------ 色階反查
    /** RainViewer Universal Blue，dBZ -10..65（RGBA 已轉成 ARGB）。 */
    private static final int[] UB = {
            0x14636159, 0x19666359, 0x1e69665c, 0x246c685d, 0x296f6b5f, 0x2e726e61, 0x34757062, 0x39787364,
            0x3e7c7565, 0x447f7867, 0x49827b69, 0x4e857d6a, 0x5488806c, 0x598b826d, 0x5e8e856f, 0x64928871,
            0x6e9e9375, 0x78aa9e79, 0x82b6a97e, 0x8cc2b482, 0x96cec087, 0xa0d2c48b, 0xaad6c88f, 0xb4dacc93,
            0xbeded097, 0xff88ddee, 0xff6cd1eb, 0xff51c5e8, 0xff36bae5, 0xff1baee2, 0xff00a3e0, 0xff009ad5,
            0xff0091ca, 0xff0088bf, 0xff007fb4, 0xff0077aa, 0xff0070a3, 0xff00699c, 0xff006295, 0xff005b8e,
            0xff005588, 0xff005180, 0xff004e78, 0xff004a70, 0xff004768, 0xffffee00, 0xffffe000, 0xffffd200,
            0xffffc500, 0xffffb700, 0xffffaa00, 0xffff9f00, 0xffff9500, 0xffff8b00, 0xffff8100, 0xffff4400,
            0xfff23600, 0xffe62800, 0xffd91b00, 0xffcd0d00, 0xffc10000, 0xffa80000, 0xff8f0000, 0xff760000,
            0xff5d0000, 0xffffaaff, 0xffff9fff, 0xffff95ff, 0xffff8bff, 0xffff81ff, 0xffff77ff, 0xffff6cff,
            0xffff62ff, 0xffff58ff, 0xffff4eff, 0xffffffff};
    private static final int UB_MIN = -10;
    private static final SparseIntArray memo = new SparseIntArray();

    /** ARGB → dBZ + 32（找最接近的色階）。 */
    static synchronized int lut(int c) {
        int i = memo.indexOfKey(c);
        if (i >= 0) return memo.valueAt(i);
        int a = c >>> 24, r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        int best = 0;
        long bestD = Long.MAX_VALUE;
        for (int k = 0; k < UB.length; k++) {
            int u = UB[k];
            long da = a - (u >>> 24), dr = r - ((u >> 16) & 255), dg = g - ((u >> 8) & 255), db = b - (u & 255);
            long d = da * da * 2 + dr * dr + dg * dg + db * db;
            if (d < bestD) { bestD = d; best = k; }
        }
        int v = best + UB_MIN + 32;
        if (memo.size() < 4096) memo.put(c, v);
        return v;
    }

    static float dbz(byte e) {
        int v = e & 255;
        return v == 0 ? Float.NaN : v - 32;
    }

    // ------------------------------------------------------------------ 外推
    static final int RAIN_E = 20 + 32;   // 20 dBZ ≈ 0.6 mm/h，視為「會下雨」
    static final int ECHO_E = 15 + 32;

    /**
     * 用最後兩張影格做區塊比對求移動向量，再把最新影格往前推 10..60 分鐘，
     * 看使用者周圍（半徑隨時間放大）會不會出現 ≥ 20 dBZ 的回波。
     */
    static Nowcast nowcast(Frames f) {
        Nowcast nc = new Nowcast();
        int n = f.e.length;
        if (n == 0) return nc;
        byte[] B = f.e[n - 1];
        nc.base = f.t[n - 1];
        float vx = 0, vy = 0;
        if (n >= 2 && f.t[n - 1] > f.t[n - 2]) {
            byte[] A = f.e[n - 2];
            float steps = (f.t[n - 1] - f.t[n - 2]) / 600f;
            int[] v = motion(A, B);
            if (v != null && steps > 0) { vx = v[0] / steps; vy = v[1] / steps; }
        }
        int c = N / 2;
        // 最近雨區
        double near = 1e9;
        int nx = c, ny = c;
        for (int y = 0; y < N; y += 2) {
            for (int x = 0; x < N; x += 2) {
                if ((B[y * N + x] & 255) >= RAIN_E) {
                    double d = Math.hypot(x - c, y - c);
                    if (d < near) { near = d; nx = x; ny = y; }
                }
            }
        }
        if (near < 1e8) {
            nc.nearKm = (float) (near * f.kmPx);
            // 圖上 x 向東、y 向南
            nc.nearDir = (float) ((Math.toDegrees(Math.atan2(nx - c, -(ny - c))) + 360) % 360);
            nc.echoNear = nc.nearKm <= 60;
        }
        for (int L = 0; L <= 60; L += 10) {
            float sx = c - vx * L / 10f, sy = c - vy * L / 10f;
            float rad = 2.5f + L / 15f; // 外推越久越不確定，搜尋半徑越大
            int m = maxIn(B, sx, sy, rad);
            if (m >= RAIN_E) {
                float d = m - 32;
                nc.mmh = Fmt.rainRate(d);
                if (L == 0) nc.now = true;
                else nc.startMin = L;
                break;
            }
        }
        return nc;
    }

    private static int maxIn(byte[] e, float cx, float cy, float r) {
        int m = 0;
        int x0 = (int) Math.floor(cx - r), x1 = (int) Math.ceil(cx + r);
        int y0 = (int) Math.floor(cy - r), y1 = (int) Math.ceil(cy + r);
        float r2 = r * r;
        for (int y = Math.max(0, y0); y <= Math.min(N - 1, y1); y++) {
            for (int x = Math.max(0, x0); x <= Math.min(N - 1, x1); x++) {
                float dx = x - cx, dy = y - cy;
                if (dx * dx + dy * dy > r2) continue;
                int v = e[y * N + x] & 255;
                if (v > m) m = v;
            }
        }
        return m;
    }

    /** 區塊比對：中央 160×160（隔點取樣），位移 ±10 px（約 ±11 km／10 分鐘）。 */
    private static int[] motion(byte[] A, byte[] B) {
        final int R = 10, lo = 48, hi = 208;
        int echo = 0;
        for (int y = lo; y < hi; y += 2) for (int x = lo; x < hi; x += 2) if ((A[y * N + x] & 255) >= ECHO_E) echo++;
        if (echo < 40) return null; // 回波太少，向量不可靠
        double best = Double.MAX_VALUE;
        int bx = 0, by = 0;
        for (int dy = -R; dy <= R; dy++) {
            for (int dx = -R; dx <= R; dx++) {
                long cost = 0;
                int cnt = 0;
                for (int y = lo; y < hi; y += 2) {
                    int yb = y + dy;
                    for (int x = lo; x < hi; x += 2) {
                        int a = A[y * N + x] & 255, b = B[yb * N + x + dx] & 255;
                        if (a < ECHO_E && b < ECHO_E) continue;
                        cost += Math.abs(a - b);
                        cnt++;
                    }
                }
                if (cnt < 30) continue;
                double s = (double) cost / cnt + 0.15 * (Math.abs(dx) + Math.abs(dy)); // 偏好小位移
                if (s < best) { best = s; bx = dx; by = dy; }
            }
        }
        return new int[]{bx, by};
    }

    // ------------------------------------------------------------------ 畫面用
    /** dBZ → 灰階 alpha（ALPHA_8），15 dBZ 以下（雲、雜訊）不畫。 */
    static Bitmap alphaBitmap(byte[] e) {
        byte[] a = new byte[N * N];
        for (int i = 0; i < a.length; i++) {
            int v = e[i] & 255;
            if (v < ECHO_E) continue;
            float d = v - 32;
            int al = (int) (70 + (d - 15) * 185 / 40f);
            a[i] = (byte) Math.max(0, Math.min(255, al));
        }
        Bitmap b = Bitmap.createBitmap(N, N, Bitmap.Config.ALPHA_8);
        b.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(a));
        return b;
    }

    /** 灰階底圖：CARTO dark_nolabels（© OpenStreetMap © CARTO），磁碟快取 30 天。 */
    static Bitmap basemap(Frames f) {
        Bitmap out = Bitmap.createBitmap(N, N, Bitmap.Config.RGB_565);
        Canvas c = new Canvas(out);
        c.drawColor(0xFF000000);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        ColorMatrix cm = new ColorMatrix();
        cm.setSaturation(0);
        p.setColorFilter(new ColorMatrixColorFilter(cm));
        Rect dst = new Rect();
        for (int ty = fd(f.oy); ty <= fd(f.oy + N - 1); ty++) {
            for (int tx = fd(f.ox); tx <= fd(f.ox + N - 1); tx++) {
                Bitmap t = baseTile(tx, ty);
                if (t == null) continue;
                int l = tx * 256 - f.ox, tp = ty * 256 - f.oy;
                dst.set(l, tp, l + 256, tp + 256);
                c.drawBitmap(t, null, dst, p);
                t.recycle();
            }
        }
        return out;
    }

    private static Bitmap baseTile(int x, int y) {
        try {
            File dir = new File(App.ctx.getCacheDir(), "base");
            File f = new File(dir, Z + "_" + x + "_" + y + ".png");
            if (!f.exists() || System.currentTimeMillis() - f.lastModified() > 30L * 86400000L) {
                byte[] d = Net.bytes("https://" + "abcd".charAt((x + y) & 3) + ".basemaps.cartocdn.com/dark_nolabels/" + Z + "/" + x + "/" + y + ".png");
                dir.mkdirs();
                FileOutputStream o = new FileOutputStream(f);
                o.write(d);
                o.close();
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        } catch (Exception e) {
            return null;
        }
    }
}
