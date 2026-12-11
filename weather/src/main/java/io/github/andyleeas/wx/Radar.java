package io.github.andyleeas.wx;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.TimeZone;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * 雷達回波：中央氣象署 (12-11 起，取代 RainViewer＋CARTO)。
 *
 * 資料 (都在氣象署開放資料的公開 S3，不用金鑰，每 10 分鐘一張)：
 * - 最新一張：O-A0058-006「雷達整合回波圖 (臺灣鄰近地區) 透明底圖」PNG，3600×3600、約 320 KB，
 *   範圍 118～124E、20.5～26.5N。其實是 0.01° 一格 (6 像素一格，格子中心在 6 的倍數)，顏色是 0～65 dBZ 每 1 dBZ 一色。
 *   O-A0058-006.json (約 1 KB) 寫這張是幾點的。
 * - 過去的：history/Observation/yyyyMMddHHmmcompref_mosaic.xml (約 2 週，0.0125° 格點 921×881，每格固定 11 個字元)，
 *   一整份 9 MB 太大，用 Range 只抓畫面那幾排 (約 2 MB)。只在畫面開著雷達、而且是不計量網路 (Wi-Fi) 時補 (backfill)。
 * - 未來 1 小時降水：F-B0046-001 (0.0125° 格點 441×561)，用 Range 只抓你附近 7 排 (約 34 KB)。
 *
 * 抓到的每一張都轉成 600×600 的 dBZ (byte：dBZ + 32，0 = 無回波) 壓縮存在 files/radar/，動畫就是這些累積起來的。
 * 畫面和外推用的是以使用者為中心、每格 KM 公里的 N×N 方塊 (Frames.e)，和原本 RainViewer 版本同樣的格式。
 * 格點座標是 TWD67 (氣象署寫的)；使用者和底圖是 WGS84，相差約 800 m，換算見 lat67／lon67。
 */
final class Radar {
    static final int N = 256;
    static final double KM = 1.1;                     // 畫面方塊每格公里數 (約等於原本 RainViewer zoom 7)

    // 存檔的 600×600 格子：第 r 列、第 c 欄的中心在 26.5 - 0.01r N、118 + 0.01c E (TWD67)
    static final int G = 600;
    private static final double G_LON0 = 118.0, G_LAT0 = 26.5, G_STEP = 0.01;

    private static final String S3 = "https://cwaopendata.s3.ap-northeast-1.amazonaws.com/";

    static final class Frames {
        long[] t;
        byte[][] e;
        double lat, lon, kmPx = KM;
    }

    static final class Nowcast {
        long base;            // 最新雷達時間（UTC 秒）
        boolean now;          // 現在頭上就有雨
        int startMin = -1;    // 幾分鐘後開始下雨（10..60），-1 = 一小時內無雨
        float mmh = Float.NaN;
        float nearKm = Float.NaN; // 最近的降雨回波距離
        float nearDir = Float.NaN; // 最近的降雨回波在哪個方位（度，北 = 0，順時針）
        boolean echoNear;     // 60 km 內有降雨回波（用來決定背景是否繼續追蹤）
        float qpf = Float.NaN;    // 氣象署未來 1 小時降水預報 (mm，你附近 4 km 內最大)
    }

    /** 氣象署 1 小時降水預報到多少 mm 算「可能會下雨」。 */
    static final float QPF_RAIN = 1f;

    private static final HashMap<String, byte[]> crops = new HashMap<>();
    private static long checkedAt;          // 上次問最新一張是幾點 (ms)
    private static final String TAG = "wx";

    private Radar() {}

    // ================================================================== 座標
    /** WGS84 → TWD67 (台灣一帶：TWD97 ≈ TWD67 往東 828 m、往南 207 m)。 */
    static double lat67(double lat) { return lat + 0.00187; }
    static double lon67(double lon) { return lon - 0.00814; }

    private static double kmLon(double lat) { return 111.32 * Math.cos(Math.toRadians(lat)); }

    // ================================================================== 載入
    /** 最新的 want 張 (10 分鐘一張，缺的就跳過)，以 (lat, lon) 為中心。手機裡一張都沒有又抓不到才丟例外。 */
    static synchronized Frames load(double lat, double lon, int want) throws Exception {
        Exception err = null;
        try {
            latest();
        } catch (Exception e) {
            err = e;
            Log.w(TAG, "radar latest: " + e);
        }
        long[] have = stored();
        if (have.length == 0) throw err != null ? err : new Exception("No radar frames");
        long newest = have[have.length - 1];
        // 往回找多遠：要幾張就幾個 10 分鐘，但至少 30 分鐘 (背景追蹤 10～20 分鐘一次，只要 2 張時上一張常是 20 分鐘前的)
        long span = Math.max((want - 1) * 600L, 1800L) + 120;
        int[] need = rowsFor(lat);
        ArrayList<Long> pick = new ArrayList<>();
        ArrayList<byte[]> got = new ArrayList<>();
        HashSet<String> keep = new HashSet<>();
        for (int i = have.length - 1; i >= 0 && pick.size() < want; i--) {
            if (newest - have[i] > span) break;
            String key = have[i] + "/" + Math.round(lat * 200) + "/" + Math.round(lon * 200);
            byte[] e = crops.get(key);
            if (e == null) {
                int[] rows = new int[2];
                byte[] g = read(have[i], rows);
                // Wi-Fi 補的影格只有當時那個地點附近幾排：蓋不住這個地點的畫面就不用 (不然會被當成「沒下雨」)
                if (rows[0] > need[0] || rows[1] < need[1]) continue;
                e = crop(g, lat, lon);
            }
            keep.add(key);
            crops.put(key, e);
            pick.add(0, have[i]);
            got.add(0, e);
        }
        crops.keySet().retainAll(keep);
        Frames f = new Frames();
        f.lat = lat;
        f.lon = lon;
        f.t = new long[pick.size()];
        f.e = got.toArray(new byte[0][]);
        for (int i = 0; i < f.t.length; i++) f.t[i] = pick.get(i);
        return f;
    }

    /** 外推＋氣象署 1 小時降水預報 (預報抓不到就只有外推)。 */
    static Nowcast cast(Frames f) {
        Nowcast nc = nowcast(f);
        try {
            nc.qpf = qpf(f.lat, f.lon);
        } catch (Exception e) {
            Log.w(TAG, "qpf: " + e);
        }
        return nc;
    }

    /** 問最新一張是幾點，手機裡還沒有就抓 PNG。2 分鐘內問過就不再問。 */
    private static void latest() throws Exception {
        long now = System.currentTimeMillis();
        long[] have = stored();
        if (have.length > 0 && now - checkedAt < 120000) return;
        // 新的一張大約在整 10 分過後 7 分鐘出現：最新的那張還不到 17 分鐘就不用問
        if (have.length > 0 && now / 1000 - have[have.length - 1] < 16 * 60) return;
        long t = pngTime();
        checkedAt = now;
        if (have.length > 0 && Arrays.binarySearch(have, t) >= 0) return;
        for (int attempt = 0; attempt < 2; attempt++) {
            byte[] png = Net.bytes(S3 + "Observation/O-A0058-006.png");
            // 問時間和抓圖之間剛好換了新的一張 (約每 10 分鐘一次)：時間會標錯，再問一次對得上才存
            long t2 = pngTime();
            if (t2 != t) { t = t2; continue; }
            write(t, decodePng(png), 0, G - 1);
            prune();
            return;
        }
        throw new Exception("Radar kept changing");
    }

    /** O-A0058-006.json (約 1 KB) 寫的那張雷達圖是幾點 (UTC 秒)。 */
    private static long pngTime() throws Exception {
        String js = Net.get(S3 + "Observation/O-A0058-006.json");
        int k = js.indexOf("\"DateTime\"");
        if (k < 0) throw new Exception("No radar time");
        int q = js.indexOf('"', js.indexOf(':', k) + 1);
        return Grid.isoSec(js.substring(q + 1, js.indexOf('"', q + 1)));
    }

    // ================================================================== PNG → 600×600 dBZ
    /**
     * 解 PNG：4.1 的記憶體放不下 3600×3600 ARGB (52 MB)，用 BitmapRegionDecoder 分 8 條、每條縮一半 (1800×225)，
     * 只讀每格中心那一點 (縮一半後是 3 的倍數)。透明底圖只有全透明和不透明兩種，4.x 沒有 inPremultiplied 也不影響。
     * 分條解碼失敗就整張縮 4 倍解 (900×900，中心點會差半個像素，邊界上偶爾錯一格)。
     */
    private static byte[] decodePng(byte[] png) throws Exception {
        byte[] g = new byte[G * G];
        BitmapRegionDecoder rd = null;
        try {
            rd = BitmapRegionDecoder.newInstance(png, 0, png.length, false);
        } catch (Throwable ignored) { }
        if (rd != null) {
            try {
                int full = rd.getWidth();
                int bands = 8, bh = full / bands;           // 450 像素 = 75 格
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = 2;
                o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                int[] row = new int[full / 2];
                Rect r = new Rect();
                for (int b = 0; b < bands; b++) {
                    r.set(0, b * bh, full, (b + 1) * bh);
                    Bitmap bm = rd.decodeRegion(r, o);
                    if (bm == null) throw new Exception("band " + b);
                    int w = bm.getWidth(), h = bm.getHeight();
                    for (int gr = (b * bh + 5) / 6; gr * 6 < (b + 1) * bh && gr < G; gr++) {
                        int y = (gr * 6 - b * bh) / 2;
                        if (y >= h) continue;
                        bm.getPixels(row, 0, w, 0, y, w, 1);
                        for (int gc = 0; gc < G; gc++) {
                            int x = gc * 3;
                            if (x < w) g[gr * G + gc] = (byte) lut(row[x]);
                        }
                    }
                    bm.recycle();
                }
                return g;
            } catch (Throwable e) {
                Log.w(TAG, "radar region decode: " + e);
                Arrays.fill(g, (byte) 0);
            } finally {
                rd.recycle();
            }
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = 4;
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bm = BitmapFactory.decodeByteArray(png, 0, png.length, o);
        if (bm == null) throw new Exception("Radar image unreadable");
        int w = bm.getWidth(), h = bm.getHeight();
        int[] row = new int[w];
        for (int gr = 0; gr < G; gr++) {
            int y = Math.min(h - 1, (gr * 6 * h + 1800) / 3600);
            bm.getPixels(row, 0, w, 0, y, w, 1);
            for (int gc = 0; gc < G; gc++) g[gr * G + gc] = (byte) lut(row[Math.min(w - 1, (gc * 6 * w + 1800) / 3600)]);
        }
        bm.recycle();
        return g;
    }

    /** 氣象署雷達色階 (0～65 dBZ，每 1 dBZ 一色，RGB)。用 12-11 同一時間的 PNG 和格點對出來的。 */
    private static final int[] PAL = {
            0x00FFFF, 0x00ECFF, 0x00DAFF, 0x00C8FF, 0x00B6FF, 0x00A3FF, 0x0091FF, 0x007FFF, 0x006DFF, 0x005BFF,
            0x0048FF, 0x0036FF, 0x0024FF, 0x0012FF, 0x0000FF, 0x00FF00, 0x00F400, 0x00E900, 0x00DE00, 0x00D300,
            0x00C800, 0x00BE00, 0x00B400, 0x00AA00, 0x00A000, 0x009600, 0x33AB00, 0x66C000, 0x99D500, 0xCCEA00,
            0xFFFF00, 0xFFF400, 0xFFE900, 0xFFDE00, 0xFFD300, 0xFFC800, 0xFFB800, 0xFFA800, 0xFF9800, 0xFF8800,
            0xFF7800, 0xFF6000, 0xFF4800, 0xFF3000, 0xFF1800, 0xFF0000, 0xF40000, 0xE90000, 0xDE0000, 0xD30000,
            0xC80000, 0xBE0000, 0xB40000, 0xAA0000, 0xA00000, 0x960000, 0xAB0033, 0xC00066, 0xD50099, 0xEA00CC,
            0xFF00FF, 0xEA00FF, 0xD500FF, 0xC000FF, 0xAB00FF, 0x9600FF};
    private static final android.util.SparseIntArray memo = new android.util.SparseIntArray();

    /** ARGB → dBZ + 32 (0 = 透明／不是色階裡的顏色)。 */
    static int lut(int c) {
        if ((c >>> 24) < 128) return 0;
        int rgb = c & 0xFFFFFF;
        synchronized (memo) {
            int i = memo.indexOfKey(rgb);
            if (i >= 0) return memo.valueAt(i);
        }
        int r = rgb >> 16, gg = (rgb >> 8) & 255, b = rgb & 255;
        int best = -1;
        long bestD = 40 * 40 * 3;   // 離色階太遠 (地圖底色之類) 就不算回波
        for (int k = 0; k < PAL.length; k++) {
            int u = PAL[k];
            long dr = r - (u >> 16), dg = gg - ((u >> 8) & 255), db = b - (u & 255);
            long d = dr * dr + dg * dg + db * db;
            if (d < bestD) { bestD = d; best = k; }
        }
        int v = best < 0 ? 0 : best + 32;
        synchronized (memo) { if (memo.size() < 4096) memo.put(rgb, v); }
        return v;
    }

    static float dbz(byte e) {
        int v = e & 255;
        return v == 0 ? Float.NaN : v - 32;
    }

    // ================================================================== 存檔
    private static File dir() {
        File d = new File(App.ctx.getFilesDir(), "radar");
        d.mkdirs();
        return d;
    }

    /** 手機裡有的影格時間 (由舊到新)。 */
    static long[] stored() {
        String[] names = dir().list();
        if (names == null) return new long[0];
        long[] t = new long[names.length];
        int n = 0;
        for (String s : names) {
            if (!s.endsWith(".f")) continue;
            try { t[n++] = Long.parseLong(s.substring(0, s.length() - 2)); } catch (NumberFormatException ignored) { }
        }
        t = Arrays.copyOf(t, n);
        Arrays.sort(t);
        return t;
    }

    /** 600×600 的 r0..r1 列 (其他列當沒有資料) 壓縮存檔。 */
    private static void write(long t, byte[] g, int r0, int r1) throws Exception {
        Deflater d = new Deflater(Deflater.BEST_SPEED);
        d.setInput(g, r0 * G, (r1 - r0 + 1) * G);
        d.finish();
        ByteArrayOutputStream bo = new ByteArrayOutputStream(64 * 1024);
        byte[] buf = new byte[16384];
        while (!d.finished()) bo.write(buf, 0, d.deflate(buf));
        d.end();
        File tmp = new File(dir(), t + ".tmp");
        FileOutputStream o = new FileOutputStream(tmp);
        o.write(new byte[]{'R', 'F', '1', 0, (byte) (r0 >> 8), (byte) r0, (byte) (r1 >> 8), (byte) r1});
        o.write(bo.toByteArray());
        o.close();
        if (!tmp.renameTo(new File(dir(), t + ".f"))) throw new Exception("radar save");
    }

    /** rows[0..1] 填這張有資料的列 (PNG 是全部，Wi-Fi 補的只有當時畫面那幾排)。 */
    private static byte[] read(long t, int[] rows) throws Exception {
        File f = new File(dir(), t + ".f");
        InputStream in = new FileInputStream(f);
        byte[] raw;
        try {
            raw = new byte[(int) f.length()];
            int p = 0, n;
            while (p < raw.length && (n = in.read(raw, p, raw.length - p)) > 0) p += n;
        } finally {
            in.close();
        }
        if (raw.length < 8 || raw[0] != 'R' || raw[1] != 'F' || raw[2] != '1') throw new Exception("radar file");
        int r0 = ((raw[4] & 255) << 8) | (raw[5] & 255), r1 = ((raw[6] & 255) << 8) | (raw[7] & 255);
        rows[0] = r0;
        rows[1] = r1;
        byte[] g = new byte[G * G];
        Inflater inf = new Inflater();
        inf.setInput(raw, 8, raw.length - 8);
        inf.inflate(g, r0 * G, (r1 - r0 + 1) * G);
        inf.end();
        return g;
    }

    /** 只讀檔頭：這張有資料的列；讀不了回 null。 */
    private static int[] rowsOf(long t) {
        try {
            FileInputStream in = new FileInputStream(new File(dir(), t + ".f"));
            byte[] h = new byte[8];
            int n = in.read(h);
            in.close();
            if (n < 8 || h[0] != 'R') return null;
            return new int[]{((h[4] & 255) << 8) | (h[5] & 255), ((h[6] & 255) << 8) | (h[7] & 255)};
        } catch (Exception e) {
            return null;
        }
    }

    /** 只留 3 小時內的。 */
    private static void prune() {
        long[] t = stored();
        if (t.length == 0) return;
        long newest = t[t.length - 1];
        for (long x : t) if (newest - x > 3 * 3600) new File(dir(), x + ".f").delete();
        // RainViewer 時代的底圖快取 (CARTO)
        File old = new File(App.ctx.getCacheDir(), "base");
        String[] l = old.list();
        if (l != null) { for (String s : l) new File(old, s).delete(); old.delete(); }
    }

    /** 畫面 (N×N、每格 KM) 用到 600×600 的哪幾列 (已夾在 0..G-1)。 */
    static int[] rowsFor(double lat) {
        double la = lat67(lat), half = N / 2.0 * KM / 111.2;
        int r0 = (int) Math.floor((G_LAT0 - (la + half)) / G_STEP), r1 = (int) Math.ceil((G_LAT0 - (la - half)) / G_STEP);
        return new int[]{Math.max(0, r0), Math.min(G - 1, r1)};
    }

    /** 600×600 → 以使用者為中心的 N×N (每格 KM 公里)，最近點取樣。 */
    private static byte[] crop(byte[] g, double lat, double lon) {
        byte[] e = new byte[N * N];
        double la = lat67(lat), lo = lon67(lon), kx = kmLon(lat);
        int[] col = new int[N];
        for (int x = 0; x < N; x++) {
            double ln = lo + (x + 0.5 - N / 2.0) * KM / kx;
            col[x] = (int) Math.round((ln - G_LON0) / G_STEP);
        }
        for (int y = 0; y < N; y++) {
            double lt = la + (N / 2.0 - y - 0.5) * KM / 111.2;
            int r = (int) Math.round((G_LAT0 - lt) / G_STEP);
            if (r < 0 || r >= G) continue;
            for (int x = 0; x < N; x++) {
                int c = col[x];
                if (c >= 0 && c < G) e[y * N + x] = g[r * G + c];
            }
        }
        return e;
    }

    // ================================================================== 氣象署格點 (Range 只抓需要的列)
    /** 格點 XML 的 <content> 從第幾個位元組開始 (同一種檔案都一樣)。 */
    private static final HashMap<String, Integer> contentAt = new HashMap<>();

    private static int contentOffset(String url, String kind) throws Exception {
        Integer at;
        synchronized (contentAt) { at = contentAt.get(kind); }
        if (at != null) return at;
        String head = new String(Net.range(url, 0, 4095), "UTF-8");
        int k = head.indexOf("<content>");
        if (k < 0) throw new Exception("grid header");
        int off = head.substring(0, k + 9).getBytes("UTF-8").length;
        synchronized (contentAt) { contentAt.put(kind, off); }
        return off;
    }

    /** 抓格點第 j0..j1 列 (每列 nx 格，每格 11 個字元)。回傳的位元組第一格就是 (j0, 0)。 */
    private static byte[] gridRows(String url, String kind, int nx, int j0, int j1) throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            int off = contentOffset(url, kind);
            long a = off + (long) j0 * nx * 11, b = off + (long) (j1 + 1) * nx * 11 - 2;
            byte[] d = Net.range(url, a, b);
            if (d.length == b - a + 1 && Grid.looksLike(d)) return d;
            synchronized (contentAt) { contentAt.remove(kind); }   // 表頭變了：重找位置再試一次
        }
        throw new Exception("grid format");
    }

    /** 氣象署未來 1 小時降水預報：你附近 ±3 格 (約 4 km) 內最大的 mm。 */
    static float qpf(double lat, double lon) throws Exception {
        final int nx = 441, ny = 561;
        int j = (int) Math.round((lat67(lat) - 20) / 0.0125), i = (int) Math.round((lon67(lon) - 118) / 0.0125);
        if (j < 3 || j >= ny - 3 || i < 3 || i >= nx - 3) return Float.NaN;
        String url = S3 + "Forecast/F-B0046-001.xml";
        byte[] d = gridRows(url, "qpf", nx, j - 3, j + 3);
        float m = 0;   // 沒雨的格子是 -99
        for (int r = 0; r < 7; r++) {
            for (int c = i - 3; c <= i + 3; c++) {
                float v = Grid.cell(d, (r * nx + c) * 11);
                if (v > m) m = v;
            }
        }
        return m;
    }

    /**
     * 補過去 1 小時缺的影格 (畫面開著雷達、Wi-Fi 時才呼叫)：從 history 的格點 XML 抓畫面那幾排 (約 2 MB／張)。
     * 一次最多補 maxNew 張，由新到舊。回傳補了幾張。
     */
    static int backfill(double lat, double lon, int want, int maxNew) {
        long[] have = stored();
        if (have.length == 0) return 0;
        long newest = have[have.length - 1];
        double la = lat67(lat), half = N / 2.0 * KM / 111.2 + 0.03;
        final int nx = 921;
        int j0 = Math.max(199, (int) Math.floor((la - half - 18) / 0.0125));   // 199～681：剛好蓋住 600×600 的範圍
        int j1 = Math.min(681, (int) Math.ceil((la + half - 18) / 0.0125));
        if (j0 > j1) return 0;
        // 這些格點列能填 600×600 的哪幾列
        int r0 = Math.max(0, (int) Math.ceil((G_LAT0 - (18 + j1 * 0.0125)) / G_STEP));
        int r1 = Math.min(G - 1, (int) Math.floor((G_LAT0 - (18 + j0 * 0.0125)) / G_STEP));
        if (r0 > r1) return 0;
        int done = 0;
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("yyyyMMddHHmm", java.util.Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("GMT+08:00"));
        for (int k = 1; k < want && done < maxNew; k++) {
            long t = newest - k * 600L;
            if (Arrays.binarySearch(have, t) >= 0) {
                int[] has = rowsOf(t);   // 之前在別的地點補的只有那附近幾排：蓋得住這裡才跳過
                if (has != null && has[0] <= r0 && has[1] >= r1) continue;
            }
            String url = S3 + "history/Observation/" + fmt.format(new java.util.Date(t * 1000)) + "compref_mosaic.xml";
            try {
                byte[] d = gridRows(url, "mosaic", nx, j0, j1);
                byte[] g = new byte[G * G];
                for (int r = r0; r <= r1; r++) {
                    int j = (int) Math.round((G_LAT0 - r * G_STEP - 18) / 0.0125);
                    if (j < j0 || j > j1) continue;
                    for (int c = 0; c < G; c++) {
                        int i = (int) Math.round((G_LON0 + c * G_STEP - 115) / 0.0125);
                        float v = Grid.cell(d, ((j - j0) * nx + i) * 11);
                        if (v >= 0) g[r * G + c] = (byte) (Math.min(65, Math.round(v)) + 32);
                    }
                }
                write(t, g, r0, r1);
                done++;
            } catch (Exception e) {
                Log.w(TAG, "radar backfill " + t + ": " + e);
                break;
            }
        }
        return done;
    }

    /** 不計量的網路 (Wi-Fi)：才補歷史影格。 */
    static boolean freeNet() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) App.ctx.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            android.net.NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected() && !cm.isActiveNetworkMetered();
        } catch (Throwable e) {
            return false;
        }
    }

    // ================================================================== 外推
    static final int RAIN_E = 20 + 32;   // 20 dBZ ≈ 0.6 mm/h，視為「會下雨」
    static final int ECHO_E = 15 + 32;

    /**
     * 用最後兩張影格做區塊比對求移動向量，再把最新影格往前推 10..60 分鐘，
     * 看使用者周圍（半徑隨時間放大）會不會出現 ≥ 20 dBZ 的回波。兩張差超過 30 分鐘就不算移動 (當作不動)。
     */
    static Nowcast nowcast(Frames f) {
        Nowcast nc = new Nowcast();
        int n = f.e.length;
        if (n == 0) return nc;
        byte[] B = f.e[n - 1];
        nc.base = f.t[n - 1];
        float vx = 0, vy = 0;
        if (n >= 2 && f.t[n - 1] > f.t[n - 2] && f.t[n - 1] - f.t[n - 2] <= 1800) {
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

    // ================================================================== 畫面用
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

    /**
     * 底圖：App 裡的海岸線和縣市界線 (assets/wx_coast.bin，Natural Earth 10m，公有領域；`weather/tools/make_coast.py` 產生)，
     * 不再抓網路圖片。畫成和螢幕差不多寬的 RGB_565 (原本 256 放大會糊)。
     */
    private static Bitmap baseCache;
    private static String baseKey;

    static synchronized Bitmap basemap(Frames f) {
        int S = Math.max(N, Math.min(720, App.ctx.getResources().getDisplayMetrics().widthPixels));
        String key = S + "/" + Math.round(f.lat * 1000) + "/" + Math.round(f.lon * 1000);
        if (baseCache != null && !baseCache.isRecycled() && key.equals(baseKey)) return baseCache;
        Bitmap out = drawBase(f, S);
        baseCache = out;
        baseKey = key;
        return out;
    }

    private static Bitmap drawBase(Frames f, int S) {
        Bitmap out = Bitmap.createBitmap(S, S, Bitmap.Config.RGB_565);
        Canvas c = new Canvas(out);
        c.drawColor(0xFF000000);
        short[][] lines = Coast.get();
        if (lines == null) return out;
        double sc = S / (double) N / KM, kx = kmLon(f.lat) * sc, ky = 111.2 * sc;
        float cx = S / 2f, cy = S / 2f;
        Path land = new Path();
        land.setFillType(Path.FillType.EVEN_ODD);
        Path coast = new Path(), county = new Path();
        for (short[] l : lines) {
            boolean isLand = l[0] == 0;
            Path p = isLand ? land : county;
            int n = (l.length - 1) / 2;
            for (int i = 0; i < n; i++) {
                float x = (float) (cx + (Coast.lon(l[1 + 2 * i]) - f.lon) * kx);
                float y = (float) (cy - (Coast.lat(l[2 + 2 * i]) - f.lat) * ky);
                if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
                if (isLand) { if (i == 0) coast.moveTo(x, y); else coast.lineTo(x, y); }
            }
            if (isLand) { p.close(); coast.close(); }
        }
        Paint pf = new Paint(Paint.ANTI_ALIAS_FLAG);
        pf.setStyle(Paint.Style.FILL);
        pf.setColor(0xFF161616);
        c.drawPath(land, pf);
        Paint ps = new Paint(Paint.ANTI_ALIAS_FLAG);
        ps.setStyle(Paint.Style.STROKE);
        ps.setStrokeWidth(Math.max(1f, S / 480f));
        ps.setColor(0xFF2A2A2A);
        c.drawPath(county, ps);
        ps.setColor(0xFF4A4A4A);
        c.drawPath(coast, ps);
        return out;
    }

    /** assets/wx_coast.bin：每條線 [種類 (0 陸地輪廓、1 縣市界線), lon0, lat0, lon1, lat1…]，單位 0.0005° 從 116.5E／20.3N 起算 (有號，可以是負的)。 */
    static final class Coast {
        private static short[][] cache;

        static double lon(short v) { return 116.5 + v * 0.0005; }   // 有號：裁切範圍外留了 0.3° 緩衝，會是負的
        static double lat(short v) { return 20.3 + v * 0.0005; }

        static synchronized short[][] get() {
            if (cache != null) return cache;
            try {
                InputStream in = App.ctx.getAssets().open("wx_coast.bin");
                ByteArrayOutputStream bo = new ByteArrayOutputStream(16384);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                in.close();
                cache = Grid.coast(bo.toByteArray());
            } catch (Exception e) {
                Log.w(TAG, "coast: " + e);
            }
            return cache;
        }
    }
}
