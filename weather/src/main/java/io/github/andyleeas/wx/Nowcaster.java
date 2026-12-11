package io.github.andyleeas.wx;

/** 背景降雨追蹤：最新一張雷達 (手機裡沒有才抓，約 320 KB)＋上一張 (手機裡有的)＋氣象署 1 小時降水預報 (約 34 KB)，算完存進 Prefs。 */
final class Nowcaster {
    private Nowcaster() {}

    static Radar.Nowcast run(double lat, double lon) throws Exception {
        Radar.Frames f = Radar.load(lat, lon, 2);
        Radar.Nowcast nc = Radar.cast(f);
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
        Prefs.put("ncQpf", nc.qpf);
    }
}
