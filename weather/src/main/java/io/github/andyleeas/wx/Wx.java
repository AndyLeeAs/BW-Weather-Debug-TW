package io.github.andyleeas.wx;

import java.util.ArrayList;

/**
 * 畫面、小工具、推播共用的「一份」天氣快照。每個數字都帶著它的來源字串，
 * 方便在畫面上直接標示（標準 1：資料源透明）。
 */
final class Wx {
    double lat, lon;
    /** 地點資料夾的名字 (Repo.key)：背景同步途中換了地點時，用來分辨這份資料是哪一頁的。 */
    String key;
    /** 氣象署的鄉鎮名稱 (有的話地名就用它)；Repo.fixPlace 用。 */
    String town;
    boolean locKnown, manual;
    String place, county;
    long syncAt;        // 上次成功同步（UTC 秒）
    String error;       // 上次同步的錯誤摘要

    // ---- 現在
    float temp = Float.NaN, rh = Float.NaN, dew = Float.NaN, feels = Float.NaN;
    float wind = Float.NaN, gust = Float.NaN, rain1h = Float.NaN, rainDay = Float.NaN, windDir = Float.NaN;
    String text = "";
    String nowSrc = "", dewSrc = "", gustSrc = "", rainSrc = "";
    boolean gustObserved;

    // ---- 逐時（現在起 24 小時）
    long[] hT = new long[0];
    float[] hTemp = new float[0], hMm = new float[0];
    float[] hDew = new float[0], hGust = new float[0], hUv = new float[0]; // 詳細頁的 24 小時曲線
    String hDewSrc = "";
    String hTempSrc = "", hMmSrc = "";

    // ---- 降雨機率區間（通常 3 小時一段）
    long[] pS = new long[0], pE = new long[0];
    float[] pV = new float[0];
    String popSrc = "";
    float popNow = Float.NaN;   // 現在所在區間
    float mm3h = Float.NaN;     // 未來 3 小時模式雨量合計

    // ---- 一週
    long[] dT = new long[0];
    float[] dMax = new float[0], dMin = new float[0], dPop = new float[0];
    String[] dText = new String[0];
    String dSrc = "";

    // ---- 空氣與紫外線
    int aqi = -1;
    Air air;                 // 詳細頁：各污染物
    Air airModel;            // 逐時 AQI（模式）
    String aqiSrc = "";
    boolean aqiModel;
    float uv = Float.NaN;
    String uvWhen = "", uvSrc = "";

    // ---- 特報
    final ArrayList<Cwa.Warn> warns = new ArrayList<>();
    boolean warnChecked;

    // ---- 即時降雨（雷達外推）
    Radar.Nowcast nc;

    final ArrayList<String> sources = new ArrayList<>();

    boolean hasData() { return !Float.isNaN(temp) || hT.length > 0; }

    boolean ncValid() { return nc != null && Fmt.nowSec() - nc.base < 40 * 60; }

    /** 雷達外推說不會下，但氣象署 1 小時降水預報說你附近會有 ≥ 1 mm (外推沒抓到就地生成的雨，或沒有上一張算不出移動)。 */
    boolean qpfRain() {
        return ncValid() && !nc.now && nc.startMin <= 0 && !Float.isNaN(nc.qpf) && nc.qpf >= Radar.QPF_RAIN;
    }

    /** 一句話回答「等一下會不會下雨」。 */
    /**
     * 「會不會下雨」分兩行 (12-05 使用者選的：一行放不下，例 No rain within 1 hr · rain 47 km SW 要約 390dp)：
     * 主句 (大字) 和補充 (第二行小字)。小工具、桌面主頁只用主句 (一行放不下補充)。
     */
    String rainMain() {
        if (ncValid()) {
            if (nc.now) return L.p("Raining now", "正在下雨");
            if (nc.startMin > 0) return L.p("Rain in " + nc.startMin + " min", nc.startMin + " 分鐘後下雨");
            if (qpfRain()) return L.p("Rain likely within 1 hr", "1 小時內可能下雨");
            return L.p("No rain within 1 hr", "1 小時內不會下雨");
        }
        if (!Float.isNaN(popNow)) return L.p("Chance of rain ", "降雨機率 ") + Math.round(popNow) + "%";
        return "";
    }

    /** 第二行小字：雨勢 (Heavy…)，或沒雨時離你最近的雨在哪 (Nearest rain 47 km SW)；沒有就是空字串。 */
    String rainSub() {
        if (!ncValid()) return "";
        if (nc.now || nc.startMin > 0) return Fmt.rainTag(nc.mmh);
        if (qpfRain()) return Fmt.rainTag(nc.qpf);
        if (!Float.isNaN(nc.nearKm) && nc.nearKm < 120) {
            String d = Fmt.bearing(nc.nearDir);
            return L.zh() ? "最近的雨在" + (d.length() > 0 ? d + "方 " : " ") + Math.round(nc.nearKm) + " km"
                    : "Nearest rain " + Math.round(nc.nearKm) + " km" + (d.length() > 0 ? " " + d : "");
        }
        return "";
    }

    String rainLineSrc() {
        if (ncValid()) return L.p("Radar ", "雷達 ") + Fmt.hm(nc.base);
        return popSrc;
    }

    String dewLine() {
        if (Float.isNaN(dew)) return L.t("Dew point") + " --";
        String t = Fmt.dewTag(dew);
        return L.t("Dew point") + " " + Math.round(dew) + "°" + (t.length() > 0 ? " " + t : "");
    }

    String gustText() {
        if (Float.isNaN(gust)) return "--";
        return Fmt.one(gust);
    }
}
