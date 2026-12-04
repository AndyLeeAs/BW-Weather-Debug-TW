package io.github.andyleeas.wx;

/** 背景降雨追蹤：只抓最後 2 張雷達（約 8 張小圖磚），算完把結果存進 Prefs。 */
final class Nowcaster {
    private Nowcaster() {}

    static Radar.Nowcast run(double lat, double lon) throws Exception {
        Radar.Frames f = Radar.load(lat, lon, 2);
        Radar.Nowcast nc = Radar.nowcast(f);
        save(nc, lat, lon);
        return nc;
    }

    static void save(Radar.Nowcast nc, double lat, double lon) {
        Prefs.put("ncLat", lat);
        Prefs.put("ncLon", lon);
        Prefs.put("ncBase", nc.base);
        Prefs.put("ncNow", nc.now);
        Prefs.put("ncStart", nc.startMin);
        Prefs.put("ncMmh", nc.mmh);
        Prefs.put("ncNear", nc.nearKm);
        Prefs.put("ncDir", nc.nearDir);
        Prefs.put("ncEcho", nc.echoNear);
    }
}
