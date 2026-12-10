package io.github.andyleeas.wx;

import org.json.JSONObject;

import java.util.Locale;

/**
 * Open-Meteo（免金鑰）。角色：
 * 1. 沒有氣象署授權碼時的全部資料來源；
 * 2. 有授權碼時只補「逐時雨量 mm」與海拔——氣象署沒有單點逐時定量降水預報。
 * 畫面上一律標示「模式」。
 */
final class Meteo {
    float elev = Float.NaN;
    float cTemp = Float.NaN, cRh = Float.NaN, cFeels = Float.NaN, cPrecip = Float.NaN, cWind = Float.NaN, cGust = Float.NaN, cDir = Float.NaN;
    int cCode = -1;
    long[] hT = new long[0];
    float[] hTemp, hDew, hPop, hMm, hGust, hUv;
    int[] hCode;
    long[] dT = new long[0];
    float[] dMax, dMin, dPop, dUv;
    int[] dCode;

    static String url(double lat, double lon) {
        return String.format(Locale.US, "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                + "&current=temperature_2m,relative_humidity_2m,apparent_temperature,precipitation,weather_code,"
                + "wind_speed_10m,wind_gusts_10m,wind_direction_10m"
                + "&hourly=temperature_2m,dew_point_2m,precipitation_probability,precipitation,weather_code,wind_gusts_10m,uv_index"
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,uv_index_max"
                + "&wind_speed_unit=ms&timezone=Asia%%2FTaipei&timeformat=unixtime&forecast_days=7", lat, lon);
    }

    static String airUrl(double lat, double lon) {
        return String.format(Locale.US, "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=%.4f&longitude=%.4f"
                + "&current=us_aqi,pm2_5,pm10,ozone,nitrogen_dioxide,sulphur_dioxide,carbon_monoxide"
                + "&hourly=us_aqi&forecast_days=2&timezone=Asia%%2FTaipei&timeformat=unixtime", lat, lon);
    }

    static Meteo parse(String json) throws Exception {
        JSONObject r = new JSONObject(json);
        Meteo m = new Meteo();
        m.elev = (float) r.optDouble("elevation", Double.NaN);
        JSONObject c = r.optJSONObject("current");
        if (c != null) {
            m.cTemp = f(c, "temperature_2m");
            m.cRh = f(c, "relative_humidity_2m");
            m.cFeels = f(c, "apparent_temperature");
            m.cPrecip = f(c, "precipitation");
            m.cCode = c.optInt("weather_code", -1);
            m.cWind = f(c, "wind_speed_10m");
            m.cGust = f(c, "wind_gusts_10m");
            m.cDir = f(c, "wind_direction_10m");
        }
        JSONObject h = r.getJSONObject("hourly");
        m.hT = J.longs(h.optJSONArray("time"));
        m.hTemp = J.floats(h.optJSONArray("temperature_2m"));
        m.hDew = J.floats(h.optJSONArray("dew_point_2m"));
        m.hPop = J.floats(h.optJSONArray("precipitation_probability"));
        m.hMm = J.floats(h.optJSONArray("precipitation"));
        m.hCode = J.ints(h.optJSONArray("weather_code"));
        m.hGust = J.floats(h.optJSONArray("wind_gusts_10m"));
        m.hUv = J.floats(h.optJSONArray("uv_index"));
        JSONObject d = r.getJSONObject("daily");
        m.dT = J.longs(d.optJSONArray("time"));
        m.dMax = J.floats(d.optJSONArray("temperature_2m_max"));
        m.dMin = J.floats(d.optJSONArray("temperature_2m_min"));
        m.dPop = J.floats(d.optJSONArray("precipitation_probability_max"));
        m.dUv = J.floats(d.optJSONArray("uv_index_max"));
        m.dCode = J.ints(d.optJSONArray("weather_code"));
        return m;
    }

    /** 某整點的索引，沒有就 -1。 */
    int hourIdx(long t) {
        if (hT.length == 0) return -1;
        long i = (t - hT[0]) / 3600;
        if (i < 0 || i >= hT.length || hT[(int) i] != t) {
            for (int k = 0; k < hT.length; k++) if (hT[k] == t) return k;
            return -1;
        }
        return (int) i;
    }

    int dayIdx(long dayStart) {
        for (int i = 0; i < dT.length; i++) if (Math.abs(dT[i] - dayStart) < 3600) return i;
        return -1;
    }

    static float at(float[] a, int i) { return a == null || i < 0 || i >= a.length ? Float.NaN : a[i]; }

    static int at(int[] a, int i) { return a == null || i < 0 || i >= a.length ? -1 : a[i]; }

    /** Open-Meteo 空品（CAMS 模式）：現在的 US AQI 與各污染物（全部 µg/m³）＋逐時 AQI。 */
    static Air parseAir(String json) throws Exception {
        JSONObject r = new JSONObject(json);
        JSONObject c = r.getJSONObject("current");
        Air a = new Air();
        a.model = true;
        a.aqi = c.isNull("us_aqi") ? -1 : c.optInt("us_aqi", -1);
        a.pm25 = f(c, "pm2_5");
        a.pm10 = f(c, "pm10");
        a.o3 = f(c, "ozone");
        a.no2 = f(c, "nitrogen_dioxide");
        a.so2 = f(c, "sulphur_dioxide");
        a.co = f(c, "carbon_monoxide");
        a.time = c.optLong("time", 0);
        JSONObject h = r.optJSONObject("hourly");
        if (h != null) {
            a.hT = J.longs(h.optJSONArray("time"));
            a.hAqi = J.ints(h.optJSONArray("us_aqi"));
        }
        return a;
    }

    private static float f(JSONObject o, String k) {
        if (o.isNull(k)) return Float.NaN;
        return (float) o.optDouble(k, Double.NaN);
    }

    /** WMO 天氣代碼 → 中文。 */
    static String wmo(int code) {
        switch (code) {
            case 0: return L.p("Clear", "晴");
            case 1: return L.p("Mostly clear", "大致晴朗");
            case 2: return L.p("Cloudy", "多雲");
            case 3: return L.p("Overcast", "陰");
            case 45: case 48: return L.p("Fog", "霧");
            case 51: case 53: case 55: return L.p("Drizzle", "毛毛雨");
            case 56: case 57: return L.p("Freezing drizzle", "凍毛毛雨");
            case 61: return L.p("Light rain", "小雨");
            case 63: return L.p("Rain", "雨");
            case 65: return L.p("Heavy rain", "大雨");
            case 66: case 67: return L.p("Freezing rain", "凍雨");
            case 71: case 73: case 75: case 77: return L.p("Snow", "雪");
            case 80: return L.p("Brief showers", "短暫陣雨");
            case 81: return L.p("Showers", "陣雨");
            case 82: return L.p("Heavy showers", "強陣雨");
            case 85: case 86: return L.p("Snow showers", "陣雪");
            case 95: return L.p("Thunderstorm", "雷雨");
            case 96: case 99: return L.p("Thunderstorm with hail", "雷雨伴隨冰雹");
            default: return "";
        }
    }
}
