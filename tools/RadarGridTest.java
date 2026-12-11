package io.github.andyleeas.wx;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Random;

/**
 * 雷達格點解析的電腦端測試 (Grid：氣象署格點文字、時間、底圖檔)。用法見 tools/tls-test.sh。
 * 有第二個參數 (氣象署 O-A0059-001.xml 整份) 時，另外對照 Float.parseFloat 解完整份。
 */
public class RadarGridTest {
    static int fail;

    static void check(boolean ok, String what) {
        if (!ok) { fail++; System.out.println("FAIL " + what); }
    }

    public static void main(String[] a) throws Exception {
        // 1. 固定格式數字
        Random r = new Random(11);
        StringBuilder sb = new StringBuilder();
        float[] want = new float[2000];
        for (int i = 0; i < want.length; i++) {
            int k = r.nextInt(5);
            String s;
            if (k == 0) { s = "-9.990E+02"; want[i] = -1; }
            else if (k == 1) { s = "-9.900E+01"; want[i] = -1; }
            else if (k == 2) { s = String.format(java.util.Locale.US, "-%.3fE+00", r.nextFloat() * 9); want[i] = -1; }
            else {
                float v = r.nextFloat() * 70;
                s = String.format(java.util.Locale.US, "%10.3E", v);
                want[i] = Float.parseFloat(s.trim());
            }
            check(s.length() == 10, "width " + s);
            sb.append(s).append(i + 1 < want.length ? "," : "");
        }
        byte[] d = sb.toString().getBytes("ISO-8859-1");
        check(Grid.looksLike(d), "looksLike");
        check(!Grid.looksLike("<content>-9.990E+02,".getBytes()), "looksLike header");
        for (int i = 0; i < want.length; i++) {
            float g = Grid.cell(d, i * 11);
            if (want[i] < 0) check(g < 0, "neg " + i);
            else check(Math.abs(g - want[i]) <= Math.max(1e-6f, want[i] * 1e-5f), "cell " + i + " " + g + " vs " + want[i]);
        }
        check(Grid.cell(d, d.length - 5) < 0, "past end");
        // 2. 時間
        check(Grid.isoSec("2026-12-11T08:30:00+08:00") == 1796949000L, "iso " + Grid.isoSec("2026-12-11T08:30:00+08:00"));
        check(Grid.isoSec("2026-12-11T00:30:00Z") == 1796949000L, "iso Z");
        // 3. 底圖檔
        byte[] c = Files.readAllBytes(Paths.get("weather/src/main/assets/wx_coast.bin"));
        short[][] lines = Grid.coast(c);
        check(lines != null && lines.length > 150, "coast lines " + (lines == null ? 0 : lines.length));
        int land = 0, pts = 0;
        boolean taipei = false;
        for (short[] l : lines) {
            if (l[0] == 0) land++;
            for (int i = 1; i + 1 < l.length; i += 2) {
                double lon = 116.5 + l[i] * 0.0005, lat = 20.3 + l[i + 1] * 0.0005;
                check(lon >= 116.19 && lon <= 124.31 && lat >= 19.99 && lat <= 28.31, "coast bounds " + lon + "," + lat);
                if (Math.abs(lon - 121.5) < 0.6 && Math.abs(lat - 25.1) < 0.3) taipei = true;
                pts++;
            }
        }
        check(land > 50 && pts > 2000 && taipei, "coast content " + land + " " + pts);
        // 4. 真的格點檔 (選用)
        if (a.length > 0) {
            String x = new String(Files.readAllBytes(Paths.get(a[0])), "ISO-8859-1");
            int s = x.indexOf("<content>") + 9, e = x.indexOf("</content>");
            byte[] g = x.substring(s, e).getBytes("ISO-8859-1");
            check(Grid.looksLike(g), "real looksLike");
            int n = (g.length + 1) / 11, bad = 0;
            for (int i = 0; i < n; i++) {
                float v = Float.parseFloat(x.substring(s + i * 11, s + i * 11 + 10).trim());
                float q = Grid.cell(g, i * 11);
                if (v < 0 ? q >= 0 : Math.abs(q - v) > 1e-4f) bad++;
            }
            check(bad == 0, "real cells bad " + bad + " of " + n);
            System.out.println("real grid cells: " + n);
        }
        System.out.println(fail == 0 ? "RadarGridTest OK" : "RadarGridTest " + fail + " failures");
        if (fail > 0) System.exit(1);
    }
}
