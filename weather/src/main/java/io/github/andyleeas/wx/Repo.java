package io.github.andyleeas.wx;

import android.location.Address;
import android.location.Geocoder;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 資料倉庫：網路 → 原始回應存檔 → 組成 Wx。
 * - 每個來源各自有新鮮度，沒過期不重抓（省流量、省電）。
 * - 有氣象署授權碼：氣象署測站／鄉鎮預報／特報為主，Open-Meteo 只補 mm 與海拔。
 * - 沒有授權碼：全部改用 Open-Meteo（畫面標示「模式」）。
 * 前景與背景共用 sync()，用 synchronized 序列化。
 *
 * EVO (2026-12-01，4.1 的效率和左右換頁)：
 *  - 網路同步 (io) 和組畫面資料 (view) 分兩條執行緒：換頁時新地點的快取不用排在正在跑的網路同步後面
 *    (原本要等上一個地點更新完才顯示，畫面像凍結)。
 *  - 每次同步固定在開始時的那個地點 (pin)：同步途中換了頁，資料也不會寫進另一個地點的資料夾；
 *    同步完如果已經不是那個地點，不把它的結果貼到畫面上。
 *  - 氣象署選的測站／鄉鎮、上次的錯誤記在每個地點自己的資料夾 (sel 檔)，不再是全域偏好：
 *    原本換頁時鄉鎮對不上，預報被當成「換了鄉鎮」刪掉重抓，畫面也先退回模式資料。
 *  - 解析過的檔案依修改時間留在記憶體 (parsed)：沒變的檔案不再重新解析 JSON。
 */
final class Repo {
    interface Listener { void onWx(Wx w); }

    static final double DEF_LAT = 25.0375, DEF_LON = 121.5637; // 未取得位置時：臺北市政府

    private static final ExecutorService io = Executors.newSingleThreadExecutor(lowPrio());
    /** 只讀快取、組 Wx (不連網路)，不用等 io 上的網路同步。 */
    private static final ExecutorService view = Executors.newSingleThreadExecutor();
    /** 同步時和氣象署同時抓 Open-Meteo、空品 (2026-12-01 使用者要更新快一點)。 */
    private static final ExecutorService side = Executors.newFixedThreadPool(3, lowPrio());   // 12-02：Open-Meteo、模式空品、環境部各一條，同時抓

    /**
     * 12-02：網路同步的執行緒用背景優先權。原本和畫面執行緒一樣高，4.1 的 CPU 慢，
     * 自己做的 TLS 握手 (橢圓曲線)、GCM 解密、JSON 解析一起跑時搶走畫面的時間，更新中上下滑明顯掉幀 (使用者回報)。
     */
    static java.util.concurrent.ThreadFactory lowPrio() {
        return new java.util.concurrent.ThreadFactory() {
            @Override public Thread newThread(final Runnable r) {
                return new Thread(new Runnable() {
                    @Override public void run() {
                        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                        r.run();
                    }
                }, "wx-net");
            }
        };
    }

    /** 同步進行到哪 (畫面上「Updating…」的位置顯示)，沒有在同步時是 null。 */
    static volatile String progress;
    /** 同步中固定的地點資料夾 (只對做同步的那條執行緒有效)。 */
    private static final ThreadLocal<File> pin = new ThreadLocal<>();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final ArrayList<Listener> listeners = new ArrayList<>();
    static volatile Wx current;
    static volatile boolean busy;
    /** 前景同步完成的次數：下拉重新整理用來判斷「這一次」更新結束了沒。 */
    static volatile int syncs;

    private Repo() {}

    static void addListener(Listener l) { if (!listeners.contains(l)) listeners.add(l); }
    static void removeListener(Listener l) { listeners.remove(l); }

    /** 前景：先給快取，再背景同步。 */
    static void refreshAsync(final boolean force) {
        busy = true;
        io.execute(new Runnable() {
            @Override public void run() {
                Wx w = sync(force);
                busy = false;
                syncs++;
                if (!here(w)) {   // 同步途中換了地點：這份結果不是現在這頁的
                    post(build());
                    return;
                }
                post(w);
                Widget.update(App.ctx, w);
                Jobs.planNowcast(App.ctx, w);
            }
        });
    }

    /** 設定頁換了語言：畫面上的字 (來源、描述) 是組 Wx 時就決定的，丟掉各地點留著的舊 Wx，用快取重組一份。 */
    static void langChanged() {
        synchronized (peeks) { peeks.clear(); }
        loadCachedAsync();
    }

    static void loadCachedAsync() {
        view.execute(new Runnable() {
            @Override public void run() { post(build()); }
        });
    }

    /** 這份資料是不是目前地點的 (key 是地點資料夾的名字)。 */
    static boolean here(Wx w) { return w != null && (w.key == null || w.key.equals(key())); }

    // ================================================================== 換頁用：各地點最近一份 Wx

    /** 地點資料夾名字 → {Wx, 做好的時間}。換頁時直接拿來顯示，不用等讀檔 (2026-12-01 換頁要流暢)。 */
    private static final java.util.LinkedHashMap<String, Object[]> peeks =
            new java.util.LinkedHashMap<String, Object[]>(8, 0.75f, true) {
                @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Object[]> e) { return size() > 6; }
            };

    private static void remember(Wx w) {
        if (w == null || w.key == null) return;
        synchronized (peeks) { peeks.put(w.key, new Object[]{w, System.currentTimeMillis()}); }
    }

    /** 目前地點 10 分鐘內做好的 Wx (地名換成現在的)；沒有回傳 null。 */
    static Wx peek() {
        Object[] e;
        synchronized (peeks) { e = peeks.get(key()); }
        if (e == null || System.currentTimeMillis() - (Long) e[1] > 10 * 60 * 1000L) return null;
        Wx w = (Wx) e[0];
        fixPlace(w);
        return w;
    }

    /** 先在背景把隔壁頁的 Wx 做好 (讀快取，不連網路)；做好後 done 在主執行緒跑 (可為 null)。 */
    static void prefetch(final double[] lat, final double[] lon, final Runnable done) {
        view.execute(new Runnable() {
            @Override public void run() {
                for (int i = 0; i < lat.length; i++) {
                    Object[] e;
                    synchronized (peeks) { e = peeks.get(key(lat[i], lon[i])); }
                    if (e != null && System.currentTimeMillis() - (Long) e[1] < 5 * 60 * 1000L) continue;
                    remember(build(lat[i], lon[i]));
                }
                if (done != null) main.post(done);
            }
        });
    }

    /** 某個座標先做好的 Wx (10 分鐘內)，沒有回 null。12-05 夜：隔壁頁先填好用 (換頁 T2)。不改動 Wx。 */
    static Wx peekAt(double lat, double lon) {
        Object[] e;
        synchronized (peeks) { e = peeks.get(key(lat, lon)); }
        if (e == null || System.currentTimeMillis() - (Long) e[1] > 10 * 60 * 1000L) return null;
        return (Wx) e[0];
    }

    /** 換頁 T2：新頁已經填好畫面，只把它當成目前的資料，不通知 (不重填畫面)。 */
    static void adopt(Wx w) {
        if (here(w)) current = w;
    }

    /** 在主執行緒直接顯示 (換頁時用，不經過 Handler，畫面先填好再滑進來)。 */
    static void show(Wx w) {
        if (!here(w)) return;
        current = w;
        for (Listener l : new ArrayList<>(listeners)) l.onWx(w);
    }

    /** 地名跟著現在的設定 (手動地點的名字、目前位置查到的名字)。 */
    static void fixPlace(Wx w) {
        w.locKnown = Prefs.lng("locAt") > 0;
        w.manual = Prefs.bool("manual", false);
        String geo = Prefs.str("geoName");
        w.place = w.town != null ? w.town : (!w.locKnown ? L.p("臺北市 (no location)", "臺北市 (未定位)") : (geo != null ? geo : L.t("Current location")));
    }

    static void post(final Wx w) {
        if (!here(w)) return;   // 別的地點的結果 (背景同步途中換了頁)
        remember(w);
        current = w;
        main.post(new Runnable() {
            @Override public void run() {
                for (int i = listeners.size() - 1; i >= 0; i--) listeners.get(i).onWx(w);
            }
        });
    }

    // ================================================================== 同步
    static synchronized Wx sync(boolean force) {
        double lat = Prefs.dbl("lat", DEF_LAT), lon = Prefs.dbl("lon", DEF_LON);
        pin.set(dirOf(lat, lon));
        try {
            return syncPinned(force, lat, lon);
        } finally {
            pin.remove();
        }
    }

    private static Wx syncPinned(boolean force, double lat, double lon) {
        StringBuilder err = new StringBuilder();
        // 12-02：記下每一段花多少時間，Sources 區最下面顯示 (使用者回報更新慢，要看得出是哪一段)
        final long tStart = android.os.SystemClock.elapsedRealtime();
        long cwaMs = 0;

        // 1. Open-Meteo、空品：12-02 改成三個網站各一條執行緒同時抓 (原本排隊，4.1 每個都要自己握手，加起來 10 秒)
        //    空品不需要海拔，一開始就丟出去；Open-Meteo 已經有這個地點的海拔 (舊的 om.json 也行) 才和氣象署同時抓
        Meteo old = (Meteo) parsed("om.json", "", new Parser() {
            @Override public Object parse(String s) throws Exception { return Meteo.parse(s); }
        });
        float elev = old == null ? Float.NaN : old.elev;
        final long[] ms = new long[3];   // Open-Meteo、模式空品、環境部
        java.util.ArrayList<Future<?>> par = new java.util.ArrayList<>();
        final String mk = Prefs.moenvKey();
        if (mk.length() > 0 && (force || stale("moenv.json", 60)))
            par.add(fetch(err, ms, 2, "moenv.json", Air.moenvUrl(mk), "MOENV"));
        if (force || stale("omair.json", 60))
            par.add(fetch(err, ms, 1, "omair.json", Meteo.airUrl(lat, lon), "air quality"));
        boolean omFresh = !(force || stale("om.json", 60));
        if (!omFresh && !Float.isNaN(elev)) {
            par.add(fetch(err, ms, 0, "om.json", Meteo.url(lat, lon), "Open-Meteo"));
        } else if (!omFresh) {
            long t = android.os.SystemClock.elapsedRealtime();
            try { save("om.json", Net.get(Meteo.url(lat, lon))); } catch (Exception e) { note(err, "Open-Meteo", e); }
            ms[0] = android.os.SystemClock.elapsedRealtime() - t;
            try { elev = Meteo.parse(read("om.json")).elev; } catch (Exception ignored) { }
        }
        if (Prefs.lng("locAt") > 0) syncName(lat, lon);

        // 2. 氣象署
        String key = Prefs.cwaKey();
        boolean cwa = key.length() > 0 && Geo.inTaiwan(lat, lon);
        if (cwa) {
            long t = android.os.SystemClock.elapsedRealtime();
            try {
                syncCwa(key, lat, lon, elev, force);
            } catch (Exception e) {
                note(err, "CWA" + (e.getMessage() != null && e.getMessage().contains("401") ? " (bad key)" : ""), e);
            }
            cwaMs = android.os.SystemClock.elapsedRealtime() - t;
        }

        // 3. 等並行的那幾個。氣象署好了、另外的還沒好：先把氣象署的結果貼到畫面上 (12-02 使用者要的)
        if (!allDone(par)) {
            progress = cwa ? L.p("CWA updated · Open-Meteo…", "氣象署已更新 · Open-Meteo…") : "Open-Meteo…";
            if (cwa && !listeners.isEmpty()) post(build(lat, lon));
        }
        for (Future<?> f : par) {
            try { f.get(); } catch (Exception e) { note(err, "Open-Meteo", e); }
        }
        progress = null;

        long total = android.os.SystemClock.elapsedRealtime() - tStart;
        StringBuilder took = new StringBuilder(String.format(Locale.US, "%.1f s (", total / 1000f));
        if (cwa) took.append(String.format(Locale.US, "CWA %.1f, ", cwaMs / 1000f));
        took.append(String.format(Locale.US, "Open-Meteo %.1f, air %.1f", ms[0] / 1000f, ms[1] / 1000f));
        if (ms[2] > 0) took.append(String.format(Locale.US, ", MOENV %.1f", ms[2] / 1000f));
        selPut("took", took.append(')').toString());
        if (err.length() == 0) save("synced", "");
        selPut("err", err.length() == 0 ? null : err.toString());
        Wx w = build(lat, lon);
        if (here(w)) current = w;
        return w;
    }

    /** 在 side 執行緒抓一個檔案 (固定在目前地點的資料夾)，花的時間記在 ms[slot]。 */
    private static Future<?> fetch(final StringBuilder err, final long[] ms, final int slot,
                                   final String file, final String url, final String what) {
        final File where = pin.get();
        return side.submit(new Runnable() {
            @Override public void run() {
                pin.set(where);
                long t = android.os.SystemClock.elapsedRealtime();
                try { save(file, Net.get(url)); } catch (Exception e) { note(err, what, e); }
                finally { pin.remove(); }
                ms[slot] = android.os.SystemClock.elapsedRealtime() - t;
            }
        });
    }

    private static boolean allDone(java.util.List<Future<?>> l) {
        for (Future<?> f : l) if (!f.isDone()) return false;
        return true;
    }

    /**
     * 地名（沒有氣象署鄉鎮名稱時顯示），移動 2 km 以上才重查。
     * 12-10 起先用離線的 `Towns` (氣象署測站清單的鄉鎮)；設定頁「上網查地名」打開 (預設關) 才再試系統 Geocoder → OSM Nominatim。
     */
    private static void syncName(double lat, double lon) {
        if (Prefs.str("geoName") != null && Geo.km(lat, lon, Prefs.dbl("geoLat", 0), Prefs.dbl("geoLon", 0)) < 2) return;
        String name = Towns.nameAt(lat, lon);
        if (name == null && Towns.online()) try {
            if (Geocoder.isPresent()) {
                List<Address> l = new Geocoder(App.ctx, Locale.TRADITIONAL_CHINESE).getFromLocation(lat, lon, 1);
                if (l != null && !l.isEmpty()) {
                    Address a = l.get(0);
                    name = a.getSubLocality() != null ? a.getSubLocality()
                            : a.getLocality() != null ? a.getLocality() : a.getSubAdminArea();
                }
            }
        } catch (Exception ignored) {
        }
        if (name == null && Towns.online()) {
            try {
                String url = String.format(Locale.US, "https://nominatim.openstreetmap.org/reverse?format=jsonv2"
                        + "&lat=%.4f&lon=%.4f&zoom=14&accept-language=zh-TW", lat, lon);
                JSONObject a = new JSONObject(Net.get(url)).optJSONObject("address");
                if (a != null) {
                    String[] ks = {"city_district", "suburb", "town", "village", "city", "county"};
                    for (String k : ks) if (a.has(k)) { name = a.optString(k); break; }
                }
            } catch (Exception ignored) {
            }
        }
        if (name != null && name.length() > 0) {
            // EVO：同步途中換了頁，名字不要寫到別的地點上
            if (key(lat, lon).equals(key()) && !Prefs.bool("manual", false)) {
                Prefs.put("geoName", name);
                Prefs.put("geoLat", lat);
                Prefs.put("geoLon", lon);
            }
            // 切回「目前位置」時先用這個名字 (記下是哪個座標的)
            if (Geo.km(lat, lon, Prefs.dbl("autoLat", 999), Prefs.dbl("autoLon", 999)) < 2) {
                Prefs.put("autoName", name);
                Prefs.put("autoNameLat", lat);
                Prefs.put("autoNameLon", lon);
            }
        }
    }

    /** 記下哪個來源失敗、為什麼 (EVO：多記原因，畫面 Sources 區會顯示，方便在 4.1 上查連不上的原因)。 */
    private static void note(StringBuilder b, String s, Exception e) {
        synchronized (b) {   // 並行的兩條執行緒都會寫
            if (b.length() > 0) b.append('\n');
            b.append(s).append(" · ").append(Net.why(e));
        }
    }

    private static void syncCwa(String key, double lat, double lon, float elev, boolean force) throws Exception {
        Object obsRoot = null, rainRoot = null;
        boolean reselect = sel("obsId") == null
                || Geo.km(lat, lon, selD("selLat"), selD("selLon")) > 2.0;

        // 測站清單：一週更新一次（測站很少變動），順便就是當下的觀測值
        if (stale("st_obs.tsv", 7 * 24 * 60)) {
            String js = Net.get(Cwa.url("O-A0001-001", key, null));
            Cwa.check(js);
            obsRoot = J.parse(js);
            writeStations("st_obs.tsv", Cwa.stations(obsRoot));
            reselect = true;
        }
        if (stale("st_rain.tsv", 7 * 24 * 60)) {
            try {
                String js = Net.get(Cwa.url("O-A0002-001", key, null));
                Cwa.check(js);
                rainRoot = J.parse(js);
                writeStations("st_rain.tsv", Cwa.stations(rainRoot));
                reselect = true;
            } catch (Exception ignored) {
            }
        }

        if (reselect) {
            ArrayList<Cwa.Station> st = readStations("st_obs.tsv");
            Cwa.Station o = Cwa.pick(st, lat, lon, elev, 25, true);     // 實況：考慮高度差
            Cwa.Station t = Cwa.pick(st, lat, lon, elev, 30, false);    // 所在鄉鎮：純距離
            Cwa.Station r = Cwa.pick(readStations("st_rain.tsv"), lat, lon, elev, 15, true);
            if (o != null) {
                selPut("obsId", o.id);
                selPut("obsName", o.name);
                selPut("obsDist", String.valueOf((float) o.dist));
            }
            if (t != null) {
                String oldTown = sel("town");
                if (oldTown == null || !oldTown.equals(t.town)) {
                    new File(dir(), "f3.json").delete(); // 換了鄉鎮，預報要重抓
                    new File(dir(), "fw.json").delete();
                }
                selPut("county", t.county);
                selPut("town", t.town);
            }
            if (r != null) {
                selPut("rainId", r.id);
                selPut("rainName", r.name);
                selPut("rainDist", String.valueOf((float) r.dist));
            } else {
                selPut("rainId", null);
            }
            selPut("selLat", String.valueOf(lat));
            selPut("selLon", String.valueOf(lon));
        }

        // 以下各步驟互不影響：一個失敗，其他照常更新
        Exception first = null;

        String obsId = sel("obsId"), rainId = sel("rainId");
        if (obsId != null && (force || reselect || stale("obs.json", 30))) {
            try {
                JSONObject o = obsRoot != null ? Cwa.stationObj(obsRoot, obsId) : null;
                if (o == null) {
                    String js = Net.get(Cwa.url("O-A0001-001", key, "&StationId=" + Cwa.enc(obsId)));
                    Cwa.check(js);
                    o = Cwa.stationObj(J.parse(js), obsId);
                }
                if (o != null) save("obs.json", o.toString());
            } catch (Exception e) {
                first = e;
            }
        }
        if (rainId != null && (force || reselect || stale("rain.json", 30))) {
            try {
                JSONObject o = rainRoot != null ? Cwa.stationObj(rainRoot, rainId) : null;
                if (o == null) {
                    String js = Net.get(Cwa.url("O-A0002-001", key, "&StationId=" + Cwa.enc(rainId)));
                    o = Cwa.stationObj(J.parse(js), rainId);
                }
                if (o != null) save("rain.json", o.toString());
            } catch (Exception ignored) {
            }
        }

        String county = sel("county"), town = sel("town");
        if (town != null) {
            String[] ids = Cwa.forecastIds(county);
            // 鄉鎮預報一天只發 4 次，2 小時檢查一次就夠
            try {
                if (force || stale("f3.json", 120)) {
                    String js = Net.get(Cwa.url(ids[0], key, "&LocationName=" + Cwa.enc(town)));
                    Cwa.check(js);
                    save("f3.json", js);
                }
                if (force || stale("fw.json", 180)) {
                    String js = Net.get(Cwa.url(ids[1], key, "&LocationName=" + Cwa.enc(town)));
                    Cwa.check(js);
                    save("fw.json", js);
                }
            } catch (Exception e) {
                if (first == null) first = e;
            }
        }
        if (force || stale("warn.json", 30)) {
            try {
                String js = Net.get(Cwa.url("W-C0033-001", key, null));
                Cwa.check(js);
                save("warn.json", js);
            } catch (Exception e) {
                if (first == null) first = e;
            }
        }
        if (first != null) throw first;
    }

    /** 換授權碼或清掉授權碼時，舊的氣象署快取一起丟掉。 */
    static void clearCwa() {
        String[] f = {"st_obs.tsv", "st_rain.tsv", "obs.json", "rain.json", "f3.json", "fw.json", "warn.json"};
        for (String s : f) fileOf(s).delete();
        File[] places = baseDir().listFiles();
        if (places != null) for (File d : places) if (d.isDirectory()) {
            for (String s : f) new File(d, s).delete();
            new File(d, "sel").delete();
        }
        synchronized (sels) { sels.clear(); }
    }

    static void clearMoenv() { fileOf("moenv.json").delete(); }

    // ================================================================== 組裝
    static Wx build() { return build(Prefs.dbl("lat", DEF_LAT), Prefs.dbl("lon", DEF_LON)); }

    /** 組某個地點的畫面資料 (沒有在同步時，固定讀那個地點的資料夾)。 */
    static Wx build(double lat, double lon) {
        File own = pin.get();
        if (own == null) pin.set(dirOf(lat, lon));
        try {
            return buildPinned(lat, lon);
        } finally {
            if (own == null) pin.remove();
        }
    }

    private static Wx buildPinned(double lat, double lon) {
        Wx w = new Wx();
        w.lat = lat;
        w.lon = lon;
        w.key = dir().getName();
        w.locKnown = Prefs.lng("locAt") > 0;
        w.manual = Prefs.bool("manual", false);
        w.syncAt = syncAt();
        w.error = sel("err");
        long now = Fmt.nowSec();
        long hour0 = now / 3600 * 3600;

        final String town = sel("town");
        w.county = sel("county");
        final String county = w.county;
        Meteo m = (Meteo) parsed("om.json", "", new Parser() {
            @Override public Object parse(String s) throws Exception { return Meteo.parse(s); }
        });

        boolean cwa = Prefs.hasCwa();
        Cwa.Obs obs = null, rain = null;
        Cwa.Fc f3 = null, fw = null;
        if (cwa) {
            Parser obsP = new Parser() {
                @Override public Object parse(String s) throws Exception { return Cwa.obs(new JSONObject(s)); }
            };
            Parser fcP = new Parser() {
                @Override public Object parse(String s) throws Exception { return Cwa.forecast(J.parse(s), town); }
            };
            obs = (Cwa.Obs) parsed("obs.json", "", obsP);
            rain = (Cwa.Obs) parsed("rain.json", "", obsP);
            f3 = (Cwa.Fc) parsed("f3.json", town, fcP);
            fw = (Cwa.Fc) parsed("fw.json", town, fcP);
            @SuppressWarnings("unchecked")
            ArrayList<Cwa.Warn> ws = (ArrayList<Cwa.Warn>) parsed("warn.json", county, new Parser() {
                @Override public Object parse(String s) throws Exception { return Cwa.warnings(J.parse(s), county); }
            });
            if (ws != null) {
                w.warns.addAll(ws);
                w.warnChecked = true;
            }
            if (f3 != null && f3.isEmpty()) f3 = null;
            if (fw != null && fw.isEmpty()) fw = null;
        }
        // 過期的特報不顯示
        for (int i = w.warns.size() - 1; i >= 0; i--) {
            Cwa.Warn x = w.warns.get(i);
            if (x.end > 0 && x.end < now) w.warns.remove(i);
        }
        w.town = town != null && cwa ? town : null;
        fixPlace(w);

        boolean obsLive = obs != null && obs.time > 0 && now - obs.time < 3 * 3600 && !Float.isNaN(obs.temp);
        int mi = m == null ? -1 : m.hourIdx(hour0);

        // ---- 現在
        if (obsLive) {
            w.temp = obs.temp;
            w.rh = obs.rh;
            w.wind = obs.wind;
            w.windDir = obs.dir;
            String st = stationLabel(obs.name, selF("obsDist"));
            w.nowSrc = L.p("CWA ", "氣象署 ") + st + " · " + Fmt.hm(obs.time);
            w.dew = Fmt.dewPoint(obs.temp, obs.rh);
            if (!Float.isNaN(w.dew)) w.dewSrc = shortName(obs.name) + " observed";
            if (!Float.isNaN(obs.gust)) {
                w.gust = obs.gust;
                w.gustObserved = true;
                w.gustSrc = shortName(obs.name) + " observed";
            }
        } else if (m != null) {
            w.temp = m.cTemp;
            w.rh = m.cRh;
            w.wind = m.cWind;
            w.windDir = m.cDir;
            w.nowSrc = L.t("Open-Meteo model");
        }
        if (Float.isNaN(w.dew) && f3 != null) {
            w.dew = f3.interp("DewPoint", now);
            if (!Float.isNaN(w.dew)) w.dewSrc = L.p("CWA forecast", "氣象署預報");
        }
        if (Float.isNaN(w.dew) && m != null) {
            w.dew = Meteo.at(m.hDew, mi);
            w.dewSrc = L.p("Model", "模式");
        }
        if (Float.isNaN(w.gust) && m != null) {
            w.gust = m.cGust;
            w.gustSrc = L.p("Model", "模式");
        }
        if (f3 != null) {
            w.feels = f3.interp("ApparentTemperature", now);
            Cwa.Pt p = f3.block("Weather", now);
            if (p != null && p.text != null) w.text = En.wx(p.text);
        }
        if (Float.isNaN(w.feels) && m != null) w.feels = m.cFeels;
        if (w.text.length() == 0 && m != null) w.text = Meteo.wmo(m.cCode);

        // 過去 1 小時雨量：雨量站實測 → 模式
        if (rain != null && rain.time > 0 && now - rain.time < 3 * 3600 && !Float.isNaN(rain.rain1h)) {
            w.rain1h = rain.rain1h;
            w.rainDay = rain.dayRain;
            w.rainSrc = L.p("CWA ", "氣象署 ") + stationLabel(rain.name, selF("rainDist"));
        } else if (obsLive && !Float.isNaN(obs.dayRain)) {
            w.rainDay = obs.dayRain;
            w.rainSrc = L.p("CWA ", "氣象署 ") + stationLabel(obs.name, selF("obsDist"));
        } else if (m != null && mi > 0) {
            w.rain1h = Meteo.at(m.hMm, mi - 1);
            w.rainSrc = L.p("Model", "模式");
        }

        // ---- 逐時 24 小時
        int H = 24;
        w.hT = new long[H];
        w.hTemp = new float[H];
        w.hMm = new float[H];
        boolean cwaT = false;
        for (int i = 0; i < H; i++) {
            long t = hour0 + i * 3600L;
            w.hT[i] = t;
            float v = f3 != null ? f3.interp("Temperature", t) : Float.NaN;
            if (!Float.isNaN(v)) cwaT = true;
            if (Float.isNaN(v) && m != null) v = Meteo.at(m.hTemp, m.hourIdx(t));
            w.hTemp[i] = v;
            w.hMm[i] = m == null ? Float.NaN : Meteo.at(m.hMm, m.hourIdx(t));
        }
        if (obsLive) w.hTemp[0] = obs.temp;
        w.hDew = new float[H];
        w.hGust = new float[H];
        w.hUv = new float[H];
        boolean cwaD = false;
        for (int i = 0; i < H; i++) {
            long t = w.hT[i];
            int k = m == null ? -1 : m.hourIdx(t);
            float d = f3 != null ? f3.interp("DewPoint", t) : Float.NaN;
            if (!Float.isNaN(d)) cwaD = true; else if (m != null) d = Meteo.at(m.hDew, k);
            w.hDew[i] = d;
            w.hGust[i] = m == null ? Float.NaN : Meteo.at(m.hGust, k);
            w.hUv[i] = m == null ? Float.NaN : Meteo.at(m.hUv, k);
        }
        if (!Float.isNaN(w.dew)) w.hDew[0] = w.dew;
        w.hDewSrc = cwaD ? L.p("CWA township forecast", "氣象署鄉鎮預報") : L.t("Open-Meteo model");
        w.hTempSrc = cwaT ? L.p("CWA township forecast", "氣象署鄉鎮預報") : L.t("Open-Meteo model");
        w.hMmSrc = L.t("Open-Meteo model");

        // ---- 降雨機率（區間）
        ArrayList<long[]> blocks = new ArrayList<>();
        ArrayList<Float> bv = new ArrayList<>();
        long end = hour0 + H * 3600L;
        if (f3 != null) {
            for (Cwa.Pt p : f3.get("ProbabilityOfPrecipitation")) {
                if (Float.isNaN(p.v) || p.e <= p.s) continue;
                if (p.e <= hour0 || p.s >= end) continue;
                blocks.add(new long[]{p.s, p.e});
                bv.add(p.v);
            }
        }
        if (!blocks.isEmpty()) {
            w.popSrc = L.p("CWA township forecast", "氣象署鄉鎮預報");
        } else if (m != null) {
            long s = hour0 - (Fmt.hour(hour0) % 3) * 3600L;
            for (; s < end; s += 3 * 3600L) {
                float mx = Float.NaN;
                for (int k = 0; k < 3; k++) {
                    float p = Meteo.at(m.hPop, m.hourIdx(s + k * 3600L));
                    if (!Float.isNaN(p) && (Float.isNaN(mx) || p > mx)) mx = p;
                }
                if (Float.isNaN(mx)) continue;
                blocks.add(new long[]{s, s + 3 * 3600L});
                bv.add(mx);
            }
            w.popSrc = L.t("Open-Meteo model");
        }
        w.pS = new long[blocks.size()];
        w.pE = new long[blocks.size()];
        w.pV = new float[blocks.size()];
        for (int i = 0; i < blocks.size(); i++) {
            w.pS[i] = blocks.get(i)[0];
            w.pE[i] = blocks.get(i)[1];
            w.pV[i] = bv.get(i);
            if (now >= w.pS[i] && now < w.pE[i]) w.popNow = w.pV[i];
        }
        float s3 = 0;
        boolean any = false;
        for (int i = 0; i < 3 && i < H; i++) if (!Float.isNaN(w.hMm[i])) { s3 += w.hMm[i]; any = true; }
        if (any) w.mm3h = s3;

        // ---- 一週
        buildDaily(w, m, f3, fw, obsLive ? obs.temp : Float.NaN, now);

        // ---- 紫外線：白天看今天最高，傍晚之後看明天
        int day = Fmt.hour(now) >= 17 ? 1 : 0;
        w.uvWhen = day == 0 ? "" : L.t("tomorrow");
        long ds = Fmt.dayStart(now) + day * 86400L;
        if (fw != null) {
            float mx = Float.NaN;
            for (Cwa.Pt p : fw.get("UVIndex")) {
                if (p.s >= ds && p.s < ds + 86400 && !Float.isNaN(p.v) && (Float.isNaN(mx) || p.v > mx)) mx = p.v;
            }
            if (!Float.isNaN(mx)) { w.uv = mx; w.uvSrc = L.p("CWA forecast · max", "氣象署預報 · 最高"); }
        }
        if (Float.isNaN(w.uv) && m != null) {
            w.uv = Meteo.at(m.dUv, m.dayIdx(ds));
            w.uvSrc = L.p("Model · max", "模式 · 最高");
        }

        // ---- 空氣品質
        if (Prefs.moenvKey().length() > 0 && fresh("moenv.json", 180)) {
            try {
                Air a = Air.nearest(J.parse(read("moenv.json")), w.lat, w.lon);   // 每個地點最近的站不同，不放進 parsed
                if (a != null) {
                    w.aqi = a.aqi;
                    w.air = a;
                    w.aqiSrc = L.p("MOENV " + a.site + " station", "環境部 " + a.site + "測站");
                }
            } catch (Exception ignored) { }
        }
        w.airModel = (Air) parsed("omair.json", "", new Parser() {
            @Override public Object parse(String s) throws Exception { return Meteo.parseAir(s); }
        });
        if (w.aqi < 0 && w.airModel != null) {
            w.aqi = w.airModel.aqi;
            w.air = w.airModel;
            w.aqiModel = true;
            w.aqiSrc = L.p("Model · US AQI", "模式 · 美國 AQI");
        }

        // ---- 雷達外推（由 Nowcast 寫入）
        long nb = Prefs.lng("ncBase");
        // 外推結果只屬於算它的那個地點；換地點後在新雷達算好前不顯示
        boolean ncHere = Geo.km(w.lat, w.lon, Prefs.dbl("ncLat", 0), Prefs.dbl("ncLon", 0)) < 3;
        if (nb > 0 && ncHere) {
            Radar.Nowcast nc = new Radar.Nowcast();
            nc.base = nb;
            nc.now = Prefs.bool("ncNow", false);
            nc.startMin = Prefs.num("ncStart", -1);
            nc.mmh = Prefs.flt("ncMmh");
            nc.nearKm = Prefs.flt("ncNear");
            nc.nearDir = Prefs.flt("ncDir");
            nc.echoNear = Prefs.bool("ncEcho", false);
            nc.qpf = Prefs.flt("ncQpf");
            w.nc = nc;
        }

        // ---- 來源一覽（詳細說明在設定的「說明」）
        w.sources.add(L.p("Now   ", "現在   ") + w.nowSrc);
        if (w.rainSrc.length() > 0) w.sources.add(L.p("Rain   ", "雨量   ") + w.rainSrc);
        w.sources.add(L.p("Temp   ", "溫度   ") + w.hTempSrc + (cwaT && town != null ? " · " + town : ""));
        w.sources.add(L.p("Chance   ", "降雨機率   ") + w.popSrc);
        w.sources.add("mm/h   " + w.hMmSrc);
        w.sources.add(L.p("Week   ", "一週   ") + w.dSrc);
        w.sources.add(L.p("Radar   ", "雷達   ") + L.p("CWA", "中央氣象署"));
        if (w.aqiSrc.length() > 0) w.sources.add(L.p("AQI   ", "空品   ") + w.aqiSrc);
        if (w.uvSrc.length() > 0) w.sources.add(L.p("UV   ", "紫外線   ") + w.uvSrc);
        if (w.warnChecked) w.sources.add(L.p("Alerts   CWA", "特報   氣象署"));
        String took = sel("took");
        if (took != null) w.sources.add(L.p("Last update took   ", "上次更新花了   ") + took);
        return w;
    }

    private static void buildDaily(Wx w, Meteo m, Cwa.Fc f3, Cwa.Fc fw, float obsT, long now) {
        int D = 7;
        w.dT = new long[D];
        w.dMax = new float[D];
        w.dMin = new float[D];
        w.dPop = new float[D];
        w.dText = new String[D];
        long d0 = Fmt.dayStart(now);
        boolean usedCwa = false;
        for (int d = 0; d < D; d++) {
            long ds = d0 + d * 86400L, de = ds + 86400L;
            w.dT[d] = ds;
            float mx = Float.NaN, mn = Float.NaN, pop = Float.NaN;
            String text = null;
            if (fw != null) {
                for (Cwa.Pt p : fw.get("MaxTemperature")) if (p.s >= ds && p.s < de) mx = max(mx, p.v);
                // 夜間區間（18 時到隔天 6 時）的最低溫發生在隔天清晨，歸到隔天
                for (Cwa.Pt p : fw.get("MinTemperature")) {
                    long k = p.s + 12 * 3600L;
                    if (k >= ds && k < de) mn = min(mn, p.v);
                }
                for (Cwa.Pt p : fw.get("ProbabilityOfPrecipitation")) if (p.e > now && p.s < de && p.e > ds) pop = max(pop, p.v);
                for (Cwa.Pt p : fw.get("Weather")) {
                    if (p.s >= ds && p.s < de && p.text != null) {
                        if (text == null || Fmt.hour(p.s) == 6) text = p.text; // 優先白天時段
                    }
                }
            }
            if (f3 != null) {
                for (Cwa.Pt p : f3.get("Temperature")) {
                    if (p.s >= ds && p.s < de && p.s >= now - 3600) { mx = max(mx, p.v); mn = min(mn, p.v); }
                }
                for (Cwa.Pt p : f3.get("ProbabilityOfPrecipitation")) if (p.e > now && p.s < de && p.e > ds) pop = max(pop, p.v);
                if (text == null) {
                    Cwa.Pt p = f3.block("Weather", Math.max(now, ds + 12 * 3600L));
                    if (p != null) text = p.text;
                }
            }
            if (d == 0 && !Float.isNaN(obsT)) { mx = max(mx, obsT); mn = min(mn, obsT); }
            if (!Float.isNaN(mx) || !Float.isNaN(mn)) usedCwa = true;
            int mi = m == null ? -1 : m.dayIdx(ds);
            if (d == 0 && m != null) {
                // 今天已過去的時段預報裡沒有，用模式的全日高低溫補上
                mx = max(mx, Meteo.at(m.dMax, mi));
                mn = min(mn, Meteo.at(m.dMin, mi));
            }
            if (m != null) {
                if (Float.isNaN(mx)) mx = Meteo.at(m.dMax, mi);
                if (Float.isNaN(mn)) mn = Meteo.at(m.dMin, mi);
                if (Float.isNaN(pop)) pop = Meteo.at(m.dPop, mi);
                if (text == null) text = Meteo.wmo(Meteo.at(m.dCode, mi));
            }
            w.dMax[d] = mx;
            w.dMin[d] = mn;
            w.dPop[d] = pop;
            w.dText[d] = text == null ? "" : En.wx(text);
        }
        w.dSrc = usedCwa ? L.p("CWA weekly forecast", "氣象署一週預報") : L.t("Open-Meteo model");
    }

    private static float max(float a, float b) { return Float.isNaN(a) ? b : (Float.isNaN(b) ? a : Math.max(a, b)); }

    private static float min(float a, float b) { return Float.isNaN(a) ? b : (Float.isNaN(b) ? a : Math.min(a, b)); }

    private static String stationLabel(String name, float dist) {
        String n = shortName(name);
        if (!Float.isNaN(dist)) n += " " + Fmt.one(Math.round(dist * 10) / 10f) + " km";
        return n;
    }

    private static String shortName(String name) { return name == null ? L.p("Station", "測站") : name + L.p(" station", "測站"); }

    // ================================================================== 檔案
    static File baseDir() {
        File d = new File(App.ctx.getFilesDir(), "d");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /**
     * 每個地點（約 1 km 格）各自一個快取資料夾：在常用地點之間左右滑動時，
     * 先秀那個地點上次的資料，過期才重抓；也不會把 A 地的快取當成 B 地的。
     */
    static File dir() {
        File p = pin.get();
        return p != null ? p : dirOf(Prefs.dbl("lat", DEF_LAT), Prefs.dbl("lon", DEF_LON));
    }

    static File dirOf(double lat, double lon) {
        File d = new File(baseDir(), key(lat, lon));
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static String key(double lat, double lon) { return String.format(Locale.US, "p_%.2f_%.2f", lat, lon); }

    /** 目前地點的資料夾名字。 */
    static String key() { return key(Prefs.dbl("lat", DEF_LAT), Prefs.dbl("lon", DEF_LON)); }

    // ================================================================== 每個地點自己的選擇 (sel 檔)

    /** 資料夾路徑 → 內容 (key=value)。 */
    private static final java.util.HashMap<String, java.util.Properties> sels = new java.util.HashMap<>();

    private static java.util.Properties selOf(File d) {
        String k = d.getPath();
        synchronized (sels) {
            java.util.Properties p = sels.get(k);
            if (p != null) return p;
            p = new java.util.Properties();
            try {
                FileInputStream in = new FileInputStream(new File(d, "sel"));
                try { p.load(in); } finally { in.close(); }
            } catch (Exception ignored) {
            }
            sels.put(k, p);
            return p;
        }
    }

    static String sel(String k) {
        java.util.Properties p = selOf(dir());
        synchronized (sels) { return p.getProperty(k); }
    }

    private static double selD(String k) {
        try { return Double.parseDouble(sel(k)); } catch (Exception e) { return 0; }
    }

    private static float selF(String k) {
        try { return Float.parseFloat(sel(k)); } catch (Exception e) { return Float.NaN; }
    }

    private static void selPut(String k, String v) {
        File d = dir();
        java.util.Properties p = selOf(d);
        synchronized (sels) {
            if (v == null) p.remove(k); else p.setProperty(k, v);
            try {
                File tmp = new File(d, "sel.tmp");
                FileOutputStream o = new FileOutputStream(tmp);
                try { p.store(o, null); } finally { o.close(); }
                tmp.renameTo(new File(d, "sel"));
            } catch (Exception ignored) {
            }
        }
    }

    // ================================================================== 解析過的檔案 (記憶體)

    interface Parser { Object parse(String s) throws Exception; }

    /** 路徑＋額外條件 (鄉鎮、縣市) → {修改時間和大小, 結果}。最多留 24 份 (4.1 的記憶體要省)。 */
    private static final java.util.LinkedHashMap<String, Object[]> parsedCache =
            new java.util.LinkedHashMap<String, Object[]>(32, 0.75f, true) {
                @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, Object[]> e) { return size() > 24; }
            };

    /** 讀檔並解析；檔案沒變就直接用上次的結果。讀不到、解析失敗回傳 null。結果只能讀，不要改。 */
    private static Object parsed(String name, String extra, Parser p) {
        File f = fileOf(name);
        long mt = f.lastModified();
        if (mt == 0) return null;
        mt = mt * 31 + f.length();   // 4.x 的修改時間只到秒：同一秒內寫兩次也要看得出來
        String k = f.getPath() + "|" + extra;
        synchronized (parsedCache) {
            Object[] c = parsedCache.get(k);
            if (c != null && (Long) c[0] == mt) return c[1];
        }
        Object o;
        try {
            o = p.parse(read(name));
        } catch (Exception e) {
            o = null;
        }
        synchronized (parsedCache) { parsedCache.put(k, new Object[]{mt, o}); }
        return o;
    }

    /** 全台共用、與地點無關的檔案（測站清單、全國空品、全國特報）放在上層。 */
    private static File fileOf(String name) {
        boolean global = name.startsWith("st_") || name.startsWith("moenv") || name.startsWith("warn");
        return new File(global ? baseDir() : dir(), name);
    }

    /** 這個地點上次成功同步的時間（UTC 秒）。 */
    static long syncAt() {
        File f = new File(dir(), "synced");
        return f.exists() ? f.lastModified() / 1000 : 0;
    }

    static boolean stale(String name, int minutes) {
        File f = fileOf(name);
        return !f.exists() || System.currentTimeMillis() - f.lastModified() > minutes * 60000L;
    }

    static boolean fresh(String name, int minutes) { return !stale(name, minutes); }

    static void save(String name, String s) {
        try {
            File dst = fileOf(name);
            File tmp = new File(dst.getParentFile(), name + ".tmp");
            FileOutputStream o = new FileOutputStream(tmp);
            o.write(s.getBytes("UTF-8"));
            o.close();
            tmp.renameTo(dst);
        } catch (Exception ignored) {
        }
    }

    static String read(String name) throws Exception {
        File f = fileOf(name);
        FileInputStream in = new FileInputStream(f);
        byte[] b = new byte[(int) f.length()];
        int off = 0, n;
        while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
        in.close();
        return new String(b, 0, off, "UTF-8");
    }

    /** 就算解析不到測站也寫檔：避免每小時重抓一次 1 MB 的全測站資料。 */
    private static void writeStations(String name, ArrayList<Cwa.Station> list) {
        StringBuilder b = new StringBuilder(list.size() * 48);
        for (Cwa.Station s : list) b.append(s.tsv()).append('\n');
        save(name, b.toString());
    }

    static ArrayList<Cwa.Station> readStations(String name) {
        ArrayList<Cwa.Station> out = new ArrayList<>();
        try {
            for (String line : read(name).split("\n")) {
                Cwa.Station s = Cwa.Station.fromTsv(line);
                if (s != null) out.add(s);
            }
        } catch (Exception ignored) {
        }
        return out;
    }
}
