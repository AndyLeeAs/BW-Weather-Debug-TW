package io.github.andyleeas.wx;

import java.util.ArrayList;
import java.util.Locale;

/**
 * 地點清單：「最近」（選過就記，最多 6 個）與「常用」（使用者拖進來的，最多 8 個）。
 * 主畫面左右滑動的頁面順序：目前位置 → 常用 1 → 常用 2 …
 */
final class Places {
    static final String RECENT = "recentPlaces", FAV = "favPlaces";
    static final int MAX_RECENT = 6, MAX_FAV = 8;

    static final class P {
        String name, sub;
        double lat, lon;

        boolean same(P o) { return o != null && name.equals(o.name) && Geo.km(lat, lon, o.lat, o.lon) < 1; }
    }

    private Places() {}

    static ArrayList<P> load(String key) {
        ArrayList<P> out = new ArrayList<>();
        String s = Prefs.str(key);
        if (s == null) return out;
        for (String line : s.split("\n")) {
            String[] a = line.split("\t");
            if (a.length < 4) continue;
            try {
                P p = new P();
                p.name = a[0];
                p.sub = a[1].length() > 0 ? a[1] : null;
                p.lat = Double.parseDouble(a[2]);
                p.lon = Double.parseDouble(a[3]);
                out.add(p);
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    static void save(String key, ArrayList<P> l, int max) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < l.size() && i < max; i++) {
            P x = l.get(i);
            b.append(x.name.replace('\t', ' ')).append('\t').append(x.sub == null ? "" : x.sub.replace('\t', ' '))
                    .append('\t').append(String.format(Locale.US, "%.5f", x.lat))
                    .append('\t').append(String.format(Locale.US, "%.5f", x.lon)).append('\n');
        }
        Prefs.put(key, b.toString());
    }

    static ArrayList<P> recents() { return load(RECENT); }

    static ArrayList<P> favs() { return load(FAV); }

    static void remember(P p) {
        ArrayList<P> l = recents();
        for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).same(p)) l.remove(i);
        l.add(0, p);
        save(RECENT, l, MAX_RECENT);
    }

    /** 加進常用（已在就不重複）；回傳是否有加。 */
    static boolean addFav(P p) {
        ArrayList<P> l = favs();
        for (P x : l) if (x.same(p)) return false;
        if (l.size() >= MAX_FAV) return false;
        l.add(p);
        save(FAV, l, MAX_FAV);
        return true;
    }

    /** 常用換成新的順序 (排序後)。 */
    static void saveFavs(ArrayList<P> l) { save(FAV, l, MAX_FAV); }

    static void remove(String key, P p) {
        ArrayList<P> l = load(key);
        for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).same(p)) l.remove(i);
        save(key, l, key.equals(FAV) ? MAX_FAV : MAX_RECENT);
    }

    // ------------------------------------------------------------------ 切換
    /** 切到某個手動地點。 */
    static void apply(P p) {
        Prefs.put("manual", true);
        Prefs.put("lat", p.lat);
        Prefs.put("lon", p.lon);
        Prefs.put("locAt", System.currentTimeMillis());
        Prefs.put("geoName", p.name);
        Prefs.put("geoLat", p.lat);
        Prefs.put("geoLon", p.lon);
    }

    /** 切回目前位置：先用上次自動定位的結果顯示，之後定位再更新。 */
    static void applyAuto() {
        Prefs.put("manual", false);
        double la = Prefs.dbl("autoLat", Double.NaN), lo = Prefs.dbl("autoLon", Double.NaN);
        if (!Double.isNaN(la)) {
            Prefs.put("lat", la);
            Prefs.put("lon", lo);
            // 名字要是這個座標查到的 (EVO：原本不管多遠都沿用，換了地方還顯示舊地名)
            String n = Geo.km(la, lo, Prefs.dbl("autoNameLat", 0), Prefs.dbl("autoNameLon", 0)) < 2 ? Prefs.str("autoName") : null;
            Prefs.put("geoName", n);
            Prefs.put("geoLat", la);
            Prefs.put("geoLon", lo);
        } else {
            Prefs.put("geoName", null);
        }
    }

    /** 主畫面目前在第幾頁：0 = 目前位置，1.. = 常用；手動但不在常用裡 = -1。 */
    static int page(ArrayList<P> favs) {
        if (!Prefs.bool("manual", false)) return 0;
        P cur = new P();
        cur.name = Prefs.str("geoName") == null ? "" : Prefs.str("geoName");
        cur.lat = Prefs.dbl("lat", 0);
        cur.lon = Prefs.dbl("lon", 0);
        for (int i = 0; i < favs.size(); i++) {
            P f = favs.get(i);
            if (Geo.km(f.lat, f.lon, cur.lat, cur.lon) < 1) return i + 1;
        }
        return -1;
    }
}
