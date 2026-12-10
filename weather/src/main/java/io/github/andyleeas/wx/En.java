package io.github.andyleeas.wx;

/**
 * 把氣象署回來的中文 (天氣描述、特報、污染物) 翻成英文介面用的短句。
 *
 * 天氣描述用「最長字詞優先」逐段比對：「多雲時陰短暫雨」→ Cloudy / overcast, brief rain。
 * 只要有一個字對不上就原樣回傳中文，寧可顯示原文也不要翻出奇怪的句子。
 * 地名、測站名是專有名詞，不翻。
 */
final class En {
    private En() {}

    // 長的放前面 (最長字詞優先)。值為 null 的是只當連接用、不輸出的字。
    private static final String[][] WX = {
            {"短暫陣雨或雷雨", "brief showers or thunderstorms"},
            {"午後短暫雷陣雨", "afternoon thunderstorms"},
            {"午後雷陣雨", "afternoon thunderstorms"},
            {"陣雨或雷雨", "showers or thunderstorms"},
            {"短暫雷陣雨", "brief thunderstorms"},
            {"短暫陣雨", "brief showers"},
            {"局部短暫雨", "local brief rain"},
            {"局部陣雨", "local showers"},
            {"局部雨", "local rain"},
            {"短暫雨", "brief rain"},
            {"雷陣雨", "thunderstorms"},
            {"超大豪雨", "extremely torrential rain"},
            {"大豪雨", "very torrential rain"},
            {"豪雨", "torrential rain"},
            {"大雨", "heavy rain"},
            {"小雨", "light rain"},
            {"雨或雪", "rain or snow"},
            {"陣雨", "showers"},
            {"雷雨", "thunderstorms"},
            {"有雨", "rain"},
            {"有霧", "fog"},
            {"濃霧", "dense fog"},
            {"多雲", "cloudy"},
            {"晴天", "sunny"},
            {"晴", "sunny"},
            {"陰天", "overcast"},
            {"陰", "overcast"},
            {"雨", "rain"},
            {"雪", "snow"},
            {"霧", "fog"},
            {"霾", "haze"},
            {"午後", "afternoon"},
            {"短暫", "brief"},
            {"局部", "local"},
            {"偶", "occasional"},
    };

    private static final String MOD = "|occasional|local|afternoon|brief|";

    /** 「時」「或」「及」是連接詞；其他相鄰的詞用逗號隔開。 */
    static String wx(String zh) {
        if (L.zh()) return zh;   // 中文介面：氣象署原文
        if (zh == null || zh.length() == 0) return zh;
        StringBuilder out = new StringBuilder();
        String sep = "";
        int i = 0, n = zh.length();
        while (i < n) {
            char ch = zh.charAt(i);
            if (ch == '時') { sep = " / "; i++; continue; }
            if (ch == '或') { sep = " or "; i++; continue; }
            if (ch == '及' || ch == '並') { sep = " and "; i++; continue; }
            if (ch == '有' && i + 1 < n && !zh.startsWith("有雨", i) && !zh.startsWith("有霧", i)) { i++; continue; }
            if (ch == ' ' || ch == '，' || ch == '、' || ch == ',') { if (sep.length() == 0) sep = ", "; i++; continue; }
            String hit = null;
            int len = 0;
            for (String[] e : WX) {
                if (zh.startsWith(e[0], i)) { hit = e[1]; len = e[0].length(); break; }
            }
            if (hit == null) return zh;   // 不認得：原樣顯示
            if (out.length() > 0) out.append(sep.length() > 0 ? sep : ", ");
            out.append(hit);
            // 「偶」「局部」「午後」「短暫」是修飾詞，跟下一個詞之間只空一格：occasional showers
            sep = MOD.contains("|" + hit + "|") ? " " : "";
            i += len;
        }
        if (out.length() == 0) return zh;
        out.setCharAt(0, Character.toUpperCase(out.charAt(0)));
        return out.toString();
    }

    private static final String[][] WARN = {
            {"超大豪雨", "Extremely torrential rain"},
            {"大豪雨", "Very torrential rain"},
            {"豪雨", "Torrential rain"},
            {"大雨", "Heavy rain"},
            {"陸上強風", "Strong wind"},
            {"強風", "Strong wind"},
            {"濃霧", "Dense fog"},
            {"低溫", "Low temperature"},
            {"高溫", "High temperature"},
            {"颱風", "Typhoon"},
            {"雷雨", "Thunderstorm"},
            {"長浪", "High waves"},
            {"乾燥", "Dry weather"},
    };

    /** 特報：大雨＋特報 → Heavy rain advisory。 */
    static String warn(String phen, String sig) {
        String p = phen == null ? "" : phen;
        String s = sig == null ? "" : sig;
        if (L.zh()) return p + s;   // 中文介面：大雨特報
        String en = null;
        for (String[] e : WARN) {
            if (p.contains(e[0])) { en = e[1]; break; }
        }
        if (en == null) return p + s;
        if (s.contains("警報")) return en + " warning";
        if (s.contains("特報")) return en + " advisory";
        if (s.contains("資訊")) return en + " info";
        return s.length() == 0 ? en + " advisory" : en + " " + s;
    }

    /** 環境部的主要污染物名稱。 */
    static String pollutant(String zh) {
        if (zh == null) return null;
        if (L.zh()) return zh;
        if (zh.contains("細懸浮微粒")) return "PM2.5";
        if (zh.contains("懸浮微粒")) return "PM10";
        if (zh.contains("臭氧")) return zh.contains("八小時") ? "O₃ (8 hr)" : "O₃";
        if (zh.contains("二氧化氮")) return "NO₂";
        if (zh.contains("二氧化硫")) return "SO₂";
        if (zh.contains("一氧化碳")) return "CO";
        return zh;
    }
}
