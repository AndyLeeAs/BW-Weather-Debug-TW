package io.github.andyleeas.wx;

import java.util.HashMap;

/**
 * 介面語言 (12-10 使用者要繁體中文介面)。
 *
 * - 偏好 `lang`：`zh` 繁體中文、`en` 英文。沒設過時：單獨版天氣 (套件不是 EVO 桌面) 預設中文，EVO 桌面裡的天氣預設英文
 *   (EVO 桌面的介面規則是全英文，主頁天氣區也透過 WxProvider 拿這裡的字)。
 * - `t(en)`：沒有歧義的短詞查表；`p(en, zh)`：同一個英文在不同地方意思不同 (Moderate＝和風／中量／普通)、
 *   或句子裡有數字時，在呼叫的地方直接給兩種寫法。
 * - 氣象署原本就是中文：中文介面時 `En` 不翻，直接顯示原文。
 * - 換語言：設定頁存檔後 `set()`，`Repo.langChanged()` 用快取重組畫面，各頁 onResume 發現語言變了就 recreate。
 */
final class L {
    private L() {}

    private static volatile int zh = -1;   // -1 還沒讀

    static boolean standalone() {
        return App.ctx != null && !"io.github.andyleeas.evo".equals(App.ctx.getPackageName());
    }

    static boolean zh() {
        int v = zh;
        if (v < 0) {
            String s = Prefs.str("lang");
            v = (s == null ? standalone() : "zh".equals(s)) ? 1 : 0;
            zh = v;
        }
        return v == 1;
    }

    static void set(boolean chinese) {
        Prefs.put("lang", chinese ? "zh" : "en");
        zh = chinese ? 1 : 0;
    }

    static String p(String en, String zhText) { return zh() ? zhText : en; }

    static String t(String en) {
        if (en == null || !zh()) return en;
        String z = M.get(en);
        return z != null ? z : en;
    }

    private static final HashMap<String, String> M = new HashMap<>();

    private static void m(String en, String z) { M.put(en, z); }

    static {
        // 主畫面
        m("Settings", "設定");
        m("24 hours", "24 小時");
        m("7 days", "7 天");
        m("Radar", "雷達");
        m("Sources", "資料來源");
        m("Current location", "目前位置");
        m("Loading…", "載入中…");
        m("Update failed", "更新失敗");
        m("Up to date", "已是最新");
        m("Updating…", "更新中…");
        m("Couldn't load", "無法載入");
        m("Not updated yet", "尚未更新");
        m("Now", "現在");
        m("Today", "今天");
        m("tomorrow", "明天");
        m("Dew point", "露點");
        m("Gust", "陣風");
        m("AQI", "空品");
        m("UV", "紫外線");
        m("Rain", "降雨");
        m("Lo", "低溫");
        m("Hi", "高溫");
        m("Week range", "本週範圍");
        m("Rain chance", "降雨機率");
        m("Rain mm/h", "雨量 mm/h");
        m("latest", "最新");
        m("No data", "沒有資料");
        // 星期、方位
        m("Sun", "週日"); m("Mon", "週一"); m("Tue", "週二"); m("Wed", "週三");
        m("Thu", "週四"); m("Fri", "週五"); m("Sat", "週六");
        String[] d16 = {"N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW"};
        String[] z16 = {"北", "北北東", "東北", "東北東", "東", "東南東", "東南", "南南東", "南", "南南西", "西南", "西南西", "西", "西北西", "西北", "北北西"};
        for (int i = 0; i < 16; i++) m(d16[i], z16[i]);
        // 細項頁
        m("Wind gust", "陣風");
        m("Air quality", "空氣品質");
        m("UV index", "紫外線指數");
        m("Temperature", "氣溫");
        m("Humidity", "濕度");
        m("Feels like", "體感溫度");
        m("Direction", "風向");
        m("Average wind", "平均風");
        m("Main pollutant", "主要污染物");
        m("Scale", "分級");
        m("Ozone O₃", "臭氧 O₃");
        m("Nitrogen dioxide NO₂", "二氧化氮 NO₂");
        m("Sulfur dioxide SO₂", "二氧化硫 SO₂");
        m("Carbon monoxide CO", "一氧化碳 CO");
        m("Model forecast · US AQI", "模式預報 · 美國 AQI");
        m("Open-Meteo model", "Open-Meteo 模式");
        // 地點頁
        m("Places", "地點");
        m("Search places", "搜尋地點");
        m("Search", "搜尋");
        m("Drag here to delete", "拖到這裡刪除");
        m("Release to delete", "放開就刪除");
        m("Recent", "最近");
        m("Favorites", "常用");
        m("Long-press a place and drag it here", "長按地點拖到這裡");
        m("Searching…", "搜尋中…");
        m("Nothing found", "找不到");
    }
}
