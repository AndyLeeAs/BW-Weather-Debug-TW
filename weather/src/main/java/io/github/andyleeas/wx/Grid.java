package io.github.andyleeas.wx;

/**
 * 氣象署格點文字和底圖檔的解析 (純 Java，桌面測試 tools/RadarGridTest 也用)。
 * 格點：每格固定 10 個字元＋逗號，例如 "-9.990E+02"、" 2.350E+01"；-99 是無效值、-999 是雷達範圍外。
 */
final class Grid {
    private Grid() {}

    /** "2026-12-11T08:30:00+08:00" → UTC 秒。 */
    static long isoSec(String s) {
        java.util.Calendar c = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
        c.clear();
        c.set(Integer.parseInt(s.substring(0, 4)), Integer.parseInt(s.substring(5, 7)) - 1, Integer.parseInt(s.substring(8, 10)),
                Integer.parseInt(s.substring(11, 13)), Integer.parseInt(s.substring(14, 16)), 0);
        long off = 0;
        if (s.length() >= 25) {
            int sign = s.charAt(19) == '-' ? -1 : 1;
            off = sign * (Integer.parseInt(s.substring(20, 22)) * 3600L + Integer.parseInt(s.substring(23, 25)) * 60L);
        }
        return c.getTimeInMillis() / 1000 - off;
    }

    /** 第 off 個位元組開始的那一格；無效值回 -1。只認固定格式，不用 Float.parseFloat (2 MB 文字在 4.1 上太慢)。 */
    static float cell(byte[] d, int off) {
        if (off < 0 || off + 10 > d.length) return -1;
        byte s = d[off];
        if (s == '-') return -1;                       // 負值 (含 -99、-999、負的 dBZ) 都當沒有
        int m = (d[off + 1] - '0') * 1000 + (d[off + 3] - '0') * 100 + (d[off + 4] - '0') * 10 + (d[off + 5] - '0');
        int e = (d[off + 8] - '0') * 10 + (d[off + 9] - '0');
        if (d[off + 7] == '-') e = -e;
        float v = m / 1000f;
        while (e > 0) { v *= 10; e--; }
        while (e < 0) { v /= 10; e++; }
        return v;
    }

    /** 拿到的那段是不是格點 (開頭幾格的格式對、每 11 個字元一個逗號)。 */
    static boolean looksLike(byte[] d) {
        if (d.length < 21) return false;
        for (int k = 0; k + 10 < Math.min(d.length, 11 * 40); k += 11) {
            if (d[k + 10] != ',' || d[k + 2] != '.' || d[k + 6] != 'E') return false;
        }
        return true;
    }

    /** wx_coast.bin → 每條線 [種類, x0, y0, x1, y1…] (絕對座標，單位見 Radar.Coast)。 */
    static short[][] coast(byte[] b) {
        if (b.length < 5 || b[0] != 'C' || b[1] != 'S' || b[2] != 'T' || b[3] != '1') return null;
        java.util.ArrayList<short[]> out = new java.util.ArrayList<>();
        int p = 4;
        while (p < b.length) {
            int kind = b[p++];
            if (kind < 0) break;
            int n = ((b[p] & 255) << 8) | (b[p + 1] & 255);
            p += 2;
            short[] l = new short[1 + 2 * n];
            l[0] = (short) kind;
            int x = 0, y = 0;
            for (int i = 0; i < n; i++) {
                x += (short) (((b[p] & 255) << 8) | (b[p + 1] & 255));
                y += (short) (((b[p + 2] & 255) << 8) | (b[p + 3] & 255));
                p += 4;
                l[1 + 2 * i] = (short) x;
                l[2 + 2 * i] = (short) y;
            }
            out.add(l);
        }
        return out.toArray(new short[0][]);
    }
}
