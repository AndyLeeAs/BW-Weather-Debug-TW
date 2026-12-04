package io.github.andyleeas.wx;

import org.json.JSONObject;

import java.net.URLEncoder;

/** 空氣品質：有環境部金鑰就用最近的國家空品測站，否則用 Open-Meteo（CAMS 模式，US AQI）。 */
final class Air {
    int aqi = -1;
    String site, pollutant;
    double dist;
    long time;
    boolean model;
    float pm25 = Float.NaN, pm10 = Float.NaN, o3 = Float.NaN, no2 = Float.NaN, so2 = Float.NaN, co = Float.NaN;
    long[] hT = new long[0];   // 逐時（只有模式有）
    int[] hAqi = new int[0];

    Air() {}

    /** 單位：環境部的氣體是 ppb／ppm，模式全部是 µg/m³。 */
    String unitGas() { return model ? "µg/m³" : "ppb"; }
    String unitCo() { return model ? "µg/m³" : "ppm"; }

    static String moenvUrl(String key) {
        String k;
        try { k = URLEncoder.encode(key, "UTF-8"); } catch (Exception e) { k = key; }
        return "https://data.moenv.gov.tw/api/v2/aqx_p_432?api_key=" + k + "&limit=1000&format=JSON";
    }

    /** 從全部測站中挑距離最近、而且 AQI 有值的一站（30 km 內）。 */
    static Air nearest(Object root, double lat, double lon) {
        Air best = null;
        for (JSONObject o : J.collect(root, "sitename")) {
            float la = J.num(J.get(o, "latitude")), lo = J.num(J.get(o, "longitude"));
            float a = J.num(J.get(o, "aqi"));
            if (Float.isNaN(la) || Float.isNaN(lo) || Float.isNaN(a) || a < 0) continue;
            double d = Geo.km(lat, lon, la, lo);
            if (d > 30) continue;
            if (best == null || d < best.dist) {
                best = new Air();
                best.aqi = Math.round(a);
                best.site = J.str(J.get(o, "sitename"));
                best.dist = d;
                best.time = Fmt.iso(J.str(J.get(o, "publishtime")));
                best.pollutant = En.pollutant(J.str(J.get(o, "pollutant")));
                best.pm25 = J.num(J.get(o, "pm2.5"));
                best.pm10 = J.num(J.get(o, "pm10"));
                best.o3 = J.num(J.get(o, "o3"));
                best.no2 = J.num(J.get(o, "no2"));
                best.so2 = J.num(J.get(o, "so2"));
                best.co = J.num(J.get(o, "co"));
            }
        }
        return best;
    }
}
