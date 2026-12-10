package io.github.andyleeas.wx;

/**
 * 時間與數字格式。範圍只做台灣，時區固定 UTC+8（台灣沒有夏令時間），
 * 全部用整數運算，不建立 Calendar 物件。
 */
final class Fmt {
    static final int OFF = 8 * 3600;
    static final String[] DOW = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};

    private Fmt() {}

    static long nowSec() { return System.currentTimeMillis() / 1000L; }

    static long floorDiv(long a, long b) {
        long q = a / b;
        if ((a % b != 0) && ((a ^ b) < 0)) q--;
        return q;
    }

    static long epochDay(long t) { return floorDiv(t + OFF, 86400); }

    /** 台灣當地午夜（UTC 秒）。 */
    static long dayStart(long t) { return epochDay(t) * 86400 - OFF; }

    static int hour(long t) { return (int) (((t + OFF) % 86400 + 86400) % 86400 / 3600); }

    static int minute(long t) { return (int) (((t + OFF) % 3600 + 3600) % 3600 / 60); }

    static String hm(long t) {
        int h = hour(t), m = minute(t);
        return (h < 10 ? "0" : "") + h + ":" + (m < 10 ? "0" : "") + m;
    }

    static int dow(long t) { return (int) (((epochDay(t) + 4) % 7 + 7) % 7); }

    static String md(long t) {
        int[] a = ymd(epochDay(t));
        return a[1] + "/" + a[2];
    }

    /** epochDay → {年, 月, 日}（Howard Hinnant 演算法）。 */
    static int[] ymd(long epochDay) {
        long z = epochDay + 719468;
        long era = (z >= 0 ? z : z - 146096) / 146097;
        long doe = z - era * 146097;
        long yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
        long y = yoe + era * 400;
        long doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        long mp = (5 * doy + 2) / 153;
        long d = doy - (153 * mp + 2) / 5 + 1;
        long m = mp < 10 ? mp + 3 : mp - 9;
        return new int[]{(int) (m <= 2 ? y + 1 : y), (int) m, (int) d};
    }

    static long daysFromCivil(int y, int m, int d) {
        y -= m <= 2 ? 1 : 0;
        long era = (y >= 0 ? y : y - 399) / 400;
        long yoe = y - era * 400;
        long doy = (153L * (m + (m > 2 ? -3 : 9)) + 2) / 5 + d - 1;
        long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return era * 146097 + doe - 719468;
    }

    /**
     * 解析 "2025-11-23T18:00:00+08:00"、"2025-11-23 18:00:00"、"2025/11/23 18:00:00" 等格式 → UTC 秒。
     * 沒寫時區時視為台灣時間。失敗回傳 0。
     */
    static long iso(String s) {
        if (s == null) return 0;
        s = s.trim();
        if (s.length() < 16) return 0;
        try {
            int y = Integer.parseInt(s.substring(0, 4));
            int mo = Integer.parseInt(s.substring(5, 7));
            int d = Integer.parseInt(s.substring(8, 10));
            int h = Integer.parseInt(s.substring(11, 13));
            int mi = Integer.parseInt(s.substring(14, 16));
            int sec = 0;
            int p = 16;
            if (s.length() >= 19 && s.charAt(16) == ':') {
                sec = Integer.parseInt(s.substring(17, 19));
                p = 19;
            }
            while (p < s.length() && (s.charAt(p) == '.' || Character.isDigit(s.charAt(p)))) p++; // 小數秒
            int off = OFF;
            if (p < s.length()) {
                char c = s.charAt(p);
                if (c == 'Z' || c == 'z') off = 0;
                else if ((c == '+' || c == '-') && s.length() >= p + 3) {
                    int oh = Integer.parseInt(s.substring(p + 1, p + 3));
                    int om = 0;
                    int q = p + 3;
                    if (q < s.length() && s.charAt(q) == ':') q++;
                    if (q + 2 <= s.length()) om = Integer.parseInt(s.substring(q, q + 2));
                    off = (oh * 3600 + om * 60) * (c == '-' ? -1 : 1);
                }
            }
            return daysFromCivil(y, mo, d) * 86400 + h * 3600 + mi * 60 + sec - off;
        } catch (Exception e) {
            return 0;
        }
    }

    static String deg(float c) {
        if (Float.isNaN(c)) return "--";
        return Math.round(c) + "°";
    }

    static String one(float v) {
        if (Float.isNaN(v)) return "--";
        float r = Math.round(v * 10f) / 10f;
        if (r == (int) r) return String.valueOf((int) r);
        return String.valueOf(r);
    }

    static String mm(float mm) {
        if (Float.isNaN(mm)) return "--";
        if (mm < 10) return one(mm);
        return String.valueOf(Math.round(mm));
    }

    /** 蒲福風級（m/s）。 */
    static int beaufort(float ms) {
        final float[] th = {0.3f, 1.6f, 3.4f, 5.5f, 8.0f, 10.8f, 13.9f, 17.2f, 20.8f, 24.5f, 28.5f, 32.7f};
        int b = 0;
        while (b < th.length && ms >= th[b]) b++;
        return b;
    }

    private static final String[] DIR16 = {"N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE",
            "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW"};

    /** 風向（風吹來的方向）。 */
    static String dir(float deg) {
        if (Float.isNaN(deg)) return "--";
        return L.t(DIR16[Math.round(((deg % 360f) + 360f) % 360f / 22.5f) % 16]);
    }

    private static final String[] DIR8 = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    /** 方位（8 方位）：「西南」。 */
    static String bearing(float deg) {
        if (Float.isNaN(deg)) return "";
        return L.t(DIR8[Math.round(((deg % 360f) + 360f) % 360f / 45f) % 8]);
    }

    /** 露點的體感分級。20°C 以上明顯悶熱。 */
    static String dewTag(float dew) {
        if (Float.isNaN(dew)) return "";
        if (dew >= 26) return L.p("Oppressive", "極度悶熱");
        if (dew >= 24) return L.p("Very muggy", "很悶熱");
        if (dew >= 20) return L.p("Muggy", "悶熱");
        if (dew >= 16) return L.p("Comfortable", "舒適");
        if (dew >= 10) return L.p("Pleasant", "舒爽");
        return L.p("Dry", "乾燥");
    }

    /** 環境部 AQI 分級。 */
    static String aqiTag(int aqi) {
        if (aqi < 0) return "";
        if (aqi <= 50) return L.p("Good", "良好");
        if (aqi <= 100) return L.p("Moderate", "普通");
        if (aqi <= 150) return L.p("Sensitive", "敏感族群");
        if (aqi <= 200) return L.p("Unhealthy", "不健康");
        if (aqi <= 300) return L.p("Very unhealthy", "非常不健康");
        return L.p("Hazardous", "危害");
    }

    /** 氣象署紫外線分級。 */
    static String uvTag(float uv) {
        if (Float.isNaN(uv)) return "";
        if (uv < 3) return L.p("Low", "低量");
        if (uv < 6) return L.p("Moderate", "中量");
        if (uv < 8) return L.p("High", "高量");
        if (uv < 11) return L.p("Very high", "過量");
        return L.p("Extreme", "危險");
    }

    /** Magnus 公式由氣溫與相對濕度算露點。 */
    static float dewPoint(float t, float rh) {
        if (Float.isNaN(t) || Float.isNaN(rh) || rh <= 0) return Float.NaN;
        double a = 17.62, b = 243.12;
        double g = Math.log(rh / 100.0) + a * t / (b + t);
        return (float) (b * g / (a - g));
    }

    /** Marshall–Palmer：Z = 200 R^1.6 → 雨量 mm/h。 */
    static float rainRate(float dbz) {
        if (Float.isNaN(dbz)) return Float.NaN;
        return (float) Math.pow(Math.pow(10, dbz / 10.0) / 200.0, 1 / 1.6);
    }

    /** 氣象署對時雨量的口語分級。 */
    static String rainTag(float mmh) {
        if (Float.isNaN(mmh) || mmh < 0.1f) return "";
        if (mmh < 2.5f) return L.p("Light", "小雨");
        if (mmh < 10f) return L.p("Moderate", "中雨");
        if (mmh < 40f) return L.p("Heavy", "大雨");
        return L.p("Torrential", "豪雨");
    }

    static String ago(long t) {
        long d = nowSec() - t;
        if (d < 90) return L.p("Just now", "剛剛");
        if (d < 3600) return (d / 60) + L.p(" min ago", " 分鐘前");
        if (d < 86400) return (d / 3600) + L.p(" hr ago", " 小時前");
        return md(t);
    }
}
