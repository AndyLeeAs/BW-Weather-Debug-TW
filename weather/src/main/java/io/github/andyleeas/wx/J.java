package io.github.andyleeas.wx;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;
import java.util.Iterator;

/**
 * 寬鬆的 JSON 小工具。政府開放資料偶爾改欄位大小寫或多包一層，
 * 所以這裡用「忽略大小寫的鍵」與「深度搜尋」取值，不寫死完整路徑。
 */
final class J {
    private J() {}

    static Object parse(String s) throws Exception {
        return new JSONTokener(s).nextValue();
    }

    /** 忽略大小寫找出實際的鍵名。 */
    static String key(JSONObject o, String k) {
        if (o == null) return null;
        if (o.has(k)) return k;
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String x = it.next();
            if (x.equalsIgnoreCase(k)) return x;
        }
        return null;
    }

    static Object get(JSONObject o, String k) {
        String kk = key(o, k);
        if (kk == null) return null;
        Object v = o.opt(kk);
        return v == JSONObject.NULL ? null : v;
    }

    /** 深度優先找第一個名為 k 的值。 */
    static Object find(Object n, String k) {
        if (n instanceof JSONObject) {
            JSONObject o = (JSONObject) n;
            Object v = get(o, k);
            if (v != null) return v;
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                Object c = o.opt(it.next());
                if (c instanceof JSONObject || c instanceof JSONArray) {
                    Object r = find(c, k);
                    if (r != null) return r;
                }
            }
        } else if (n instanceof JSONArray) {
            JSONArray a = (JSONArray) n;
            for (int i = 0; i < a.length(); i++) {
                Object r = find(a.opt(i), k);
                if (r != null) return r;
            }
        }
        return null;
    }

    /** 收集所有「含有鍵 k」的物件（找到後不再往下鑽）。 */
    static void collect(Object n, String k, ArrayList<JSONObject> out) {
        if (n instanceof JSONObject) {
            JSONObject o = (JSONObject) n;
            if (key(o, k) != null) { out.add(o); return; }
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                Object c = o.opt(it.next());
                if (c instanceof JSONObject || c instanceof JSONArray) collect(c, k, out);
            }
        } else if (n instanceof JSONArray) {
            JSONArray a = (JSONArray) n;
            for (int i = 0; i < a.length(); i++) collect(a.opt(i), k, out);
        }
    }

    static ArrayList<JSONObject> collect(Object n, String k) {
        ArrayList<JSONObject> out = new ArrayList<>();
        collect(n, k, out);
        return out;
    }

    static String str(Object v) {
        if (v == null || v == JSONObject.NULL) return null;
        if (v instanceof JSONObject || v instanceof JSONArray) return null;
        String s = v.toString().trim();
        return s.length() == 0 ? null : s;
    }

    /** 數字或數字字串 → float；其他（含 "X"、"-"、"T"）→ NaN。 */
    static float num(Object v) {
        if (v instanceof Number) return ((Number) v).floatValue();
        String s = str(v);
        if (s == null) return Float.NaN;
        try {
            return Float.parseFloat(s);
        } catch (NumberFormatException e) {
            return Float.NaN;
        }
    }

    /** 觀測資料常用 -99、-990、-9999 表示缺測，這裡統一轉 NaN。 */
    static float obs(Object v) {
        float f = num(v);
        return f <= -90f ? Float.NaN : f;
    }

    static float findNum(Object n, String k) { return obs(find(n, k)); }

    static String findStr(Object n, String k) { return str(find(n, k)); }

    /** 陣列取第一個物件，物件就原樣回傳。 */
    static JSONObject first(Object v) {
        if (v instanceof JSONObject) return (JSONObject) v;
        if (v instanceof JSONArray) {
            JSONArray a = (JSONArray) v;
            for (int i = 0; i < a.length(); i++) if (a.opt(i) instanceof JSONObject) return a.optJSONObject(i);
        }
        return null;
    }

    static float[] floats(JSONArray a) {
        if (a == null) return new float[0];
        int n = a.length();
        float[] r = new float[n];
        for (int i = 0; i < n; i++) r[i] = a.isNull(i) ? Float.NaN : (float) a.optDouble(i, Double.NaN);
        return r;
    }

    static long[] longs(JSONArray a) {
        if (a == null) return new long[0];
        int n = a.length();
        long[] r = new long[n];
        for (int i = 0; i < n; i++) r[i] = a.optLong(i, 0);
        return r;
    }

    static int[] ints(JSONArray a) {
        if (a == null) return new int[0];
        int n = a.length();
        int[] r = new int[n];
        for (int i = 0; i < n; i++) r[i] = a.isNull(i) ? -1 : a.optInt(i, -1);
        return r;
    }
}
