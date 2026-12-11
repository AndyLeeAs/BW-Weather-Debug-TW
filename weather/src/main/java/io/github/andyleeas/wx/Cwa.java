package io.github.andyleeas.wx;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;

/**
 * 中央氣象署開放資料（需要授權碼）。
 * - O-A0001-001 自動氣象站（氣溫、濕度、風、陣風）
 * - O-A0002-001 自動雨量站（過去 1 小時雨量）
 * - F-D0047-xxx 鄉鎮預報（逐時溫度／露點、3 小時降雨機率、一週高低溫與紫外線）
 * - W-C0033-001 各縣市目前的天氣警特報
 * 解析一律用 J 的寬鬆取值，欄位多包一層或大小寫改變都不會壞。
 */
final class Cwa {
    static final String BASE = "https://opendata.cwa.gov.tw/api/v1/rest/datastore/";

    private Cwa() {}

    static String url(String id, String key, String extra) {
        try {
            return BASE + id + "?Authorization=" + URLEncoder.encode(key, "UTF-8") + "&format=JSON" + (extra == null ? "" : extra);
        } catch (Exception e) {
            return BASE + id + "?Authorization=" + key + "&format=JSON" + (extra == null ? "" : extra);
        }
    }

    static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    /** 授權碼錯誤時氣象署回 401 或 success=false。 */
    static void check(String json) throws Exception {
        if (json.contains("\"success\":\"false\"") || json.contains("\"success\": \"false\"")) {
            throw new Exception(L.p("CWA request failed (check key)", "氣象署請求失敗 (檢查金鑰)"));
        }
    }

    static String norm(String s) { return s == null ? null : s.replace('台', '臺').trim(); }

    // ------------------------------------------------------------------ 測站
    static final class Station {
        String id, name, county, town;
        double lat, lon;
        float alt = Float.NaN;
        double dist; // 暫存：與使用者距離（km）

        String tsv() {
            return id + "\t" + name + "\t" + lat + "\t" + lon + "\t" + alt + "\t" + (county == null ? "" : county) + "\t" + (town == null ? "" : town);
        }

        static Station fromTsv(String line) {
            String[] a = line.split("\t", -1);
            if (a.length < 7) return null;
            Station s = new Station();
            s.id = a[0];
            s.name = a[1];
            try {
                s.lat = Double.parseDouble(a[2]);
                s.lon = Double.parseDouble(a[3]);
                s.alt = Float.parseFloat(a[4]);
            } catch (Exception e) {
                return null;
            }
            s.county = a[5].length() > 0 ? a[5] : null;
            s.town = a[6].length() > 0 ? a[6] : null;
            return s;
        }
    }

    /** 從測站物件取出 WGS84 座標與基本資料。 */
    static Station station(JSONObject o) {
        Station s = new Station();
        s.id = J.str(J.get(o, "StationId"));
        s.name = J.findStr(o, "StationName");
        if (s.id == null) return null;
        double lat = Double.NaN, lon = Double.NaN;
        Object coords = J.find(o, "Coordinates");
        if (coords instanceof JSONArray) {
            JSONArray a = (JSONArray) coords;
            for (int i = 0; i < a.length(); i++) {
                JSONObject c = a.optJSONObject(i);
                if (c == null) continue;
                String cn = J.str(J.get(c, "CoordinateName"));
                double la = J.num(J.get(c, "StationLatitude")), lo = J.num(J.get(c, "StationLongitude"));
                if (Double.isNaN(la) || Double.isNaN(lo)) continue;
                if (Double.isNaN(lat) || (cn != null && cn.toUpperCase(java.util.Locale.ROOT).contains("WGS84"))) { lat = la; lon = lo; }
            }
        } else if (coords instanceof JSONObject) {
            lat = J.num(J.find(coords, "StationLatitude"));
            lon = J.num(J.find(coords, "StationLongitude"));
        }
        if (Double.isNaN(lat)) {
            lat = J.num(J.find(o, "StationLatitude"));
            lon = J.num(J.find(o, "StationLongitude"));
        }
        if (Double.isNaN(lat) || Double.isNaN(lon)) return null;
        s.lat = lat;
        s.lon = lon;
        s.alt = J.num(J.find(o, "StationAltitude"));
        s.county = norm(J.findStr(o, "CountyName"));
        s.town = norm(J.findStr(o, "TownName"));
        return s;
    }

    static ArrayList<Station> stations(Object root) {
        ArrayList<Station> out = new ArrayList<>();
        for (JSONObject o : J.collect(root, "StationId")) {
            Station s = station(o);
            if (s != null) out.add(s);
        }
        return out;
    }

    static JSONObject stationObj(Object root, String id) {
        for (JSONObject o : J.collect(root, "StationId")) {
            if (id.equals(J.str(J.get(o, "StationId")))) return o;
        }
        return null;
    }

    /**
     * 選觀測站：距離加上「高度差懲罰」。超過 120 m 的高度差，每 40 m 視同遠 1 km，
     * 避免把山頂測站當成平地的實況。
     */
    static Station pick(ArrayList<Station> list, double lat, double lon, float elev, double maxKm, boolean useAlt) {
        Station best = null;
        double bestScore = 1e9;
        for (Station s : list) {
            double d = Geo.km(lat, lon, s.lat, s.lon);
            if (d > maxKm) continue;
            double score = d;
            if (useAlt && !Float.isNaN(elev) && !Float.isNaN(s.alt)) {
                double diff = Math.abs(s.alt - elev);
                if (diff > 120) score += (diff - 120) / 40.0;
            }
            if (score < bestScore) { bestScore = score; best = s; s.dist = d; }
        }
        return best;
    }

    // ------------------------------------------------------------------ 觀測值
    static final class Obs {
        String id, name;
        long time;
        float temp = Float.NaN, rh = Float.NaN, wind = Float.NaN, gust = Float.NaN, dayRain = Float.NaN, dir = Float.NaN;
        float rain1h = Float.NaN;
    }

    static Obs obs(JSONObject o) {
        Obs r = new Obs();
        r.id = J.str(J.get(o, "StationId"));
        r.name = J.findStr(o, "StationName");
        Object ot = J.find(o, "ObsTime");
        r.time = Fmt.iso(J.str(ot instanceof JSONObject ? J.find(ot, "DateTime") : ot));
        if (r.time == 0) r.time = Fmt.iso(J.findStr(o, "DateTime"));
        Object we = J.get(o, "WeatherElement");
        if (we == null) we = o;
        r.temp = J.findNum(we, "AirTemperature");
        r.rh = J.findNum(we, "RelativeHumidity");
        if (!Float.isNaN(r.rh) && r.rh <= 1.0f && r.rh > 0) r.rh *= 100f; // 舊格式是 0–1
        if (!Float.isNaN(r.rh) && (r.rh < 0 || r.rh > 100)) r.rh = Float.NaN;
        r.wind = J.findNum(we, "WindSpeed");
        r.dir = J.findNum(we, "WindDirection");
        if (!Float.isNaN(r.dir) && (r.dir < 0 || r.dir > 360)) r.dir = Float.NaN; // 990 = 風向不定
        r.gust = J.findNum(we, "PeakGustSpeed");
        Object now = J.find(we, "Now");
        if (now != null) r.dayRain = J.findNum(now, "Precipitation");
        // 雨量站
        Object re = J.get(o, "RainfallElement");
        if (re != null) {
            Object p1 = J.find(re, "Past1hr");
            if (p1 != null) r.rain1h = p1 instanceof JSONObject ? J.findNum(p1, "Precipitation") : J.obs(p1);
            Object n = J.find(re, "Now");
            if (n != null) r.dayRain = n instanceof JSONObject ? J.findNum(n, "Precipitation") : J.obs(n);
        }
        if (!Float.isNaN(r.dayRain) && r.dayRain < 0) r.dayRain = Float.NaN;
        if (!Float.isNaN(r.rain1h) && r.rain1h < 0) r.rain1h = Float.NaN;
        return r;
    }

    // ------------------------------------------------------------------ 鄉鎮預報
    /** 鄉鎮預報資料集編號：{未來 3 天, 未來 1 週}。 */
    static String[] forecastIds(String county) {
        String[][] t = {
                {"宜蘭縣", "001", "003"}, {"桃園市", "005", "007"}, {"新竹縣", "009", "011"}, {"苗栗縣", "013", "015"},
                {"彰化縣", "017", "019"}, {"南投縣", "021", "023"}, {"雲林縣", "025", "027"}, {"嘉義縣", "029", "031"},
                {"屏東縣", "033", "035"}, {"臺東縣", "037", "039"}, {"花蓮縣", "041", "043"}, {"澎湖縣", "045", "047"},
                {"基隆市", "049", "051"}, {"新竹市", "053", "055"}, {"嘉義市", "057", "059"}, {"臺北市", "061", "063"},
                {"高雄市", "065", "067"}, {"新北市", "069", "071"}, {"臺中市", "073", "075"}, {"臺南市", "077", "079"},
                {"連江縣", "081", "083"}, {"金門縣", "085", "087"}};
        String c = norm(county);
        if (c != null) for (String[] r : t) if (r[0].equals(c)) return new String[]{"F-D0047-" + r[1], "F-D0047-" + r[2]};
        return new String[]{"F-D0047-089", "F-D0047-091"}; // 全臺
    }

    static final class Pt {
        long s, e;
        float v;
        String text;
    }

    /** 某鄉鎮的預報：鍵是 ElementValue 內的欄位名（Temperature、DewPoint、ProbabilityOfPrecipitation…）。 */
    static final class Fc {
        String town;
        final HashMap<String, ArrayList<Pt>> m = new HashMap<>();

        ArrayList<Pt> get(String k) {
            ArrayList<Pt> l = m.get(k.toLowerCase(java.util.Locale.ROOT));
            return l == null ? new ArrayList<Pt>() : l;
        }

        boolean isEmpty() { return m.isEmpty(); }

        /** 時間點序列的線性內插；超出範圍回 NaN。 */
        float interp(String k, long t) {
            ArrayList<Pt> l = get(k);
            Pt prev = null;
            for (Pt p : l) {
                if (Float.isNaN(p.v)) continue;
                if (p.e > p.s && t >= p.s && t < p.e) return p.v; // 區間型
                if (p.s == t) return p.v;
                if (p.s > t) {
                    if (prev == null) return Float.NaN;
                    if (p.s - prev.s > 4 * 3600) return Float.NaN;
                    float f = (t - prev.s) / (float) (p.s - prev.s);
                    return prev.v + (p.v - prev.v) * f;
                }
                prev = p;
            }
            return Float.NaN;
        }

        /** 包含 t 的區間（降雨機率、天氣現象）。 */
        Pt block(String k, long t) {
            for (Pt p : get(k)) if (t >= p.s && t < (p.e > p.s ? p.e : p.s + 3600)) return p;
            return null;
        }
    }

    static Fc forecast(Object root, String town) {
        Fc fc = new Fc();
        JSONObject loc = null;
        String t = norm(town);
        for (JSONObject o : J.collect(root, "WeatherElement")) {
            String name = norm(J.str(J.get(o, "LocationName")));
            if (loc == null) loc = o;
            if (t != null && t.equals(name)) { loc = o; break; }
        }
        if (loc == null) return fc;
        fc.town = J.str(J.get(loc, "LocationName"));
        Object we = J.get(loc, "WeatherElement");
        if (!(we instanceof JSONArray)) return fc;
        JSONArray ws = (JSONArray) we;
        for (int i = 0; i < ws.length(); i++) {
            JSONObject el = ws.optJSONObject(i);
            if (el == null) continue;
            Object times = J.get(el, "Time");
            if (!(times instanceof JSONArray)) continue;
            JSONArray ta = (JSONArray) times;
            for (int k = 0; k < ta.length(); k++) {
                JSONObject tm = ta.optJSONObject(k);
                if (tm == null) continue;
                long s = Fmt.iso(J.str(J.get(tm, "DataTime")));
                long e = 0;
                if (s == 0) {
                    s = Fmt.iso(J.str(J.get(tm, "StartTime")));
                    e = Fmt.iso(J.str(J.get(tm, "EndTime")));
                }
                if (s == 0) continue;
                Object ev = J.get(tm, "ElementValue");
                ArrayList<JSONObject> vals = new ArrayList<>();
                if (ev instanceof JSONArray) {
                    JSONArray va = (JSONArray) ev;
                    for (int j = 0; j < va.length(); j++) if (va.optJSONObject(j) != null) vals.add(va.optJSONObject(j));
                } else if (ev instanceof JSONObject) vals.add((JSONObject) ev);
                for (JSONObject v : vals) {
                    Iterator<String> it = v.keys();
                    while (it.hasNext()) {
                        String key = it.next();
                        Pt p = new Pt();
                        p.s = s;
                        p.e = e;
                        p.text = J.str(v.opt(key));
                        p.v = J.num(v.opt(key));
                        if (!Float.isNaN(p.v) && p.v <= -90) p.v = Float.NaN;
                        String lk = key.toLowerCase(java.util.Locale.ROOT);
                        ArrayList<Pt> l = fc.m.get(lk);
                        if (l == null) { l = new ArrayList<>(); fc.m.put(lk, l); }
                        l.add(p);
                    }
                }
            }
        }
        Comparator<Pt> byStart = new Comparator<Pt>() {
            @Override public int compare(Pt a, Pt b) { return a.s < b.s ? -1 : (a.s == b.s ? 0 : 1); }
        };
        for (ArrayList<Pt> l : fc.m.values()) Collections.sort(l, byStart);
        return fc;
    }

    // ------------------------------------------------------------------ 特報
    static final class Warn {
        String phen, sig;
        long start, end;

        String title() { return En.warn(phen, sig); }
        /** 警報 (白底黑字)；特報、資訊是白框。 */
        boolean warning() { return sig != null && sig.contains("警報"); }

        String key() { return phen + (sig == null ? "" : sig) + "@" + start; }   // 用原文，翻譯改了也不會重複通知
    }

    static ArrayList<Warn> warnings(Object root, String county) {
        ArrayList<Warn> out = new ArrayList<>();
        String c = norm(county);
        if (c == null) return out;
        for (JSONObject loc : J.collect(root, "locationName")) {
            String name = norm(J.str(J.get(loc, "locationName")));
            if (name == null || !name.equals(c)) continue;
            for (JSONObject h : J.collect(loc, "phenomena")) {
                Warn w = new Warn();
                w.phen = J.str(J.get(h, "phenomena"));
                w.sig = J.str(J.get(h, "significance"));
                if (w.phen == null) continue;
                // validTime 通常和 info 同層，往上找不到時就在整個地區物件裡找
                out.add(w);
            }
            // 有效時間：依序配對
            ArrayList<JSONObject> vt = J.collect(loc, "startTime");
            for (int i = 0; i < out.size() && i < vt.size(); i++) {
                out.get(i).start = Fmt.iso(J.str(J.get(vt.get(i), "startTime")));
                out.get(i).end = Fmt.iso(J.str(J.get(vt.get(i), "endTime")));
            }
        }
        return out;
    }
}
