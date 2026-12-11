package io.github.andyleeas.wx;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;

/**
 * 離線地名 (12-10 使用者：地名做在 App 裡，預設不上網查)。
 *
 * 資料就是氣象署的測站清單 (實況測站 st_obs、雨量站 st_rain，同步時本來就會抓、存在 App 裡)：
 * 每個測站都有縣市和鄉鎮。全台約上千站，幾乎每個鄉鎮都有。
 * - 目前位置的名字＝最近的測站所在的鄉鎮 (15 km 內)。鄉鎮邊界上可能差一個鄉鎮。
 * - 搜尋＝比對鄉鎮名、縣市名、測站名，鄉鎮的座標用它所有測站的平均。
 * 沒有氣象署金鑰時沒有測站清單，這裡全部回空的；設定頁「上網查地名」打開才會用 Android Geocoder／Nominatim／Open-Meteo。
 */
final class Towns {
    private Towns() {}

    private static ArrayList<Cwa.Station> cache;
    private static long cacheAt;

    static synchronized ArrayList<Cwa.Station> stations() {
        if (cache != null && System.currentTimeMillis() - cacheAt < 10 * 60 * 1000L) return cache;
        ArrayList<Cwa.Station> all = new ArrayList<>();
        all.addAll(Repo.readStations("st_obs.tsv"));
        all.addAll(Repo.readStations("st_rain.tsv"));
        ArrayList<Cwa.Station> ok = new ArrayList<>(all.size());
        for (Cwa.Station s : all) if (s.town != null && Geo.inTaiwan(s.lat, s.lon)) ok.add(s);
        cache = ok;
        cacheAt = System.currentTimeMillis();
        return ok;
    }

    static boolean ready() { return !stations().isEmpty(); }

    /** 這個座標在哪個鄉鎮 (例：淡水區)；找不到回 null。 */
    static String nameAt(double lat, double lon) {
        Cwa.Station best = null;
        double bd = 15;
        for (Cwa.Station s : stations()) {
            double d = Geo.km(lat, lon, s.lat, s.lon);
            if (d < bd) { bd = d; best = s; }
        }
        return best == null ? null : best.town;
    }

    private static String norm(String s) {
        return s == null ? "" : s.replace('台', '臺').replace(" ", "").replace("　", "");
    }

    /** 搜尋鄉鎮／縣市／測站名。結果最多 15 筆，鄉鎮在前、測站在後。 */
    static ArrayList<Places.P> search(String query) {
        final String q = norm(query);
        ArrayList<Places.P> out = new ArrayList<>();
        if (q.length() == 0) return out;
        // 鄉鎮：縣市＋鄉鎮 當鍵，座標平均
        LinkedHashMap<String, double[]> towns = new LinkedHashMap<>();
        for (Cwa.Station s : stations()) {
            String c = norm(s.county), t = norm(s.town), full = c + t;
            // 打「淡水」「新北市」「新北市淡水區」都要找到；整段地址裡含鄉鎮名時，縣市也要對得上 (東區、北區各縣市都有)
            boolean hit = t.contains(q) || full.contains(q) || q.contains(t) && (q.contains(c) || q.equals(t));
            if (!hit) continue;
            String key = c + "\t" + t;
            double[] a = towns.get(key);
            if (a == null) towns.put(key, a = new double[3]);
            a[0] += s.lat; a[1] += s.lon; a[2]++;
        }
        ArrayList<Places.P> tp = new ArrayList<>();
        for (java.util.Map.Entry<String, double[]> e : towns.entrySet()) {
            String[] k = e.getKey().split("\t");
            double[] a = e.getValue();
            Places.P p = new Places.P();
            p.name = k[1];
            p.sub = k[0];
            p.lat = a[0] / a[2];
            p.lon = a[1] / a[2];
            tp.add(p);
        }
        // 開頭就對上的排前面 (打「新」先出新莊、新店…)
        Collections.sort(tp, new Comparator<Places.P>() {
            @Override public int compare(Places.P x, Places.P y) {
                int a = norm(x.name).startsWith(q) ? 0 : 1, b = norm(y.name).startsWith(q) ? 0 : 1;
                return a - b;
            }
        });
        out.addAll(tp);
        // 測站名 (山區、景點附近：鞍部、玉山、陽明山…)
        for (Cwa.Station s : stations()) {
            if (out.size() >= 15) break;
            if (s.name == null || !norm(s.name).contains(q)) continue;
            Places.P p = new Places.P();
            p.name = s.name;
            p.sub = (s.county == null ? "" : s.county) + s.town;
            p.lat = s.lat;
            p.lon = s.lon;
            boolean dup = false;
            for (Places.P x : out) if (x.same(p)) dup = true;
            if (!dup) out.add(p);
        }
        while (out.size() > 15) out.remove(out.size() - 1);
        return out;
    }

    /** 設定頁「上網查地名」(預設關)：Android Geocoder、Nominatim、Open-Meteo 地名搜尋都要它打開才用。 */
    static boolean online() { return Prefs.bool("netGeo", false); }
}
