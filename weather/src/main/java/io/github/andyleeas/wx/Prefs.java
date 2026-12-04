package io.github.andyleeas.wx;

import android.content.Context;
import android.content.SharedPreferences;

final class Prefs {
    static SharedPreferences sp;

    private Prefs() {}

    static void init(Context c) {
        if (sp == null) sp = c.getSharedPreferences("wx2", Context.MODE_PRIVATE);
    }

    // ---- 金鑰（沒填就退回不需金鑰的來源）
    static String cwaKey() { return sp.getString("cwaKey", "").trim(); }
    static String moenvKey() { return sp.getString("moenvKey", "").trim(); }
    static boolean hasCwa() { return cwaKey().length() > 0; }

    // ---- 推播開關
    static boolean alertRain() { return sp.getBoolean("aRain", true); }
    static boolean alertTemp() { return sp.getBoolean("aTemp", true); }
    static boolean alertWarn() { return sp.getBoolean("aWarn", true); }

    static boolean askedLocation() { return sp.getBoolean("askedLoc", false); }
    static void setAskedLocation() { sp.edit().putBoolean("askedLoc", true).apply(); }

    static String str(String k) { return sp.getString(k, null); }
    static void put(String k, String v) { sp.edit().putString(k, v).apply(); }
    static long lng(String k) { return sp.getLong(k, 0); }
    static void put(String k, long v) { sp.edit().putLong(k, v).apply(); }
    static float flt(String k) { return sp.getFloat(k, Float.NaN); }
    static void put(String k, float v) { sp.edit().putFloat(k, v).apply(); }
    static int num(String k, int def) { return sp.getInt(k, def); }
    static void put(String k, int v) { sp.edit().putInt(k, v).apply(); }
    static boolean bool(String k, boolean def) { return sp.getBoolean(k, def); }
    static void put(String k, boolean v) { sp.edit().putBoolean(k, v).apply(); }

    /** 上次同步用的位置（double 存成 long bits 以免精度損失）。 */
    static double dbl(String k, double def) {
        return sp.contains(k) ? Double.longBitsToDouble(sp.getLong(k, 0)) : def;
    }

    static void put(String k, double v) { sp.edit().putLong(k, Double.doubleToRawLongBits(v)).apply(); }
}
