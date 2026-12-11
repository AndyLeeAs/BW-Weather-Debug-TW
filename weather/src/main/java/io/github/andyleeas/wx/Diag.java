package io.github.andyleeas.wx;

import android.os.Build;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.Arrays;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * EVO：連線測試 (設定頁 → Connection test)。在 4.1 上查「為什麼連不上」用。
 *
 * HttpsURLConnection 在 4.x 握手失敗時會自動改用 SSLv3 重試，畫面上看到的是「重試」的錯誤，
 * 真正的原因被蓋掉了。這裡直接開 SSLSocket 握手，每個網站試兩種設定：
 *   A：EVO 現在用的 (TLS 1.1／1.2＋系統支援的加密套件全開)
 *   B：TLS 1.1／1.2，加密套件用系統預設 (ClientHello 比較短；某些 F5 負載平衡器遇到 256～511 bytes 的 ClientHello 會斷線)
 *   C：自己做的 TLS (Tls：ECDHE＋AES-GCM，4.1 系統 TLS 沒有 GCM 時用)
 * 輸出成功時的協定＋加密套件、或完整的錯誤訊息，再加上手機支援哪些協定和加密套件。
 * 要在工作執行緒呼叫 (會連網，每個最多 10 秒)。
 */
final class Diag {
    private Diag() {}

    static final String[] HOSTS = {
            "opendata.cwa.gov.tw", "api.open-meteo.com", "air-quality-api.open-meteo.com",
            "data.moenv.gov.tw", "nominatim.openstreetmap.org", "cwaopendata.s3.ap-northeast-1.amazonaws.com"};

    static String run() {
        StringBuilder b = new StringBuilder();
        b.append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(") ")
                .append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        SSLContext ctx = Net.ctx;
        if (ctx == null) {
            b.append("No SSL context (Net.init failed)\n");
            try {
                ctx = SSLContext.getInstance("TLS");
                ctx.init(null, null, null);
            } catch (Exception e) {
                return b.append(Net.why(e)).toString();
            }
        } else {
            b.append("SSL context: ").append(ctx.getProtocol()).append('\n');
        }
        SSLSocketFactory f = ctx.getSocketFactory();
        try {
            SSLSocket s = (SSLSocket) f.createSocket();
            String[] sup = s.getSupportedCipherSuites(), def = s.getEnabledCipherSuites();
            int gcm = 0, ecdhe = 0;
            for (String c : sup) {
                if (c.contains("GCM")) gcm++;
                if (c.contains("ECDHE")) ecdhe++;
            }
            b.append("Protocols: ").append(Arrays.toString(s.getSupportedProtocols()))
                    .append("\nDefault on: ").append(Arrays.toString(s.getEnabledProtocols()))
                    .append("\nCiphers: ").append(sup.length).append(" supported (").append(gcm).append(" GCM, ")
                    .append(ecdhe).append(" ECDHE), ").append(def.length).append(" on by default\n");
            s.close();
        } catch (Exception e) {
            b.append("Socket: ").append(Net.why(e)).append('\n');
        }
        for (String h : HOSTS) {
            b.append('\n').append(h).append('\n');
            b.append("  A ").append(shake(f, h, true)).append('\n');
            b.append("  B ").append(shake(f, h, false)).append('\n');
            b.append("  C ").append(own(h)).append('\n');
        }
        return b.toString().trim();
    }

    /** C：自己做的 TLS (Tls，ECDHE＋AES-GCM)。抓首頁；只要握手和憑證過了，HTTP 狀態碼是什麼都算通。 */
    private static String own(String host) {
        long t0 = System.currentTimeMillis();
        try {
            // S3 的根目錄是整個 bucket 的檔案清單 (幾百 KB)，改抓 1 KB 的雷達時間檔
            String path = host.endsWith("amazonaws.com") ? "/Observation/O-A0058-006.json" : "/";
            byte[] r = Tls.get("https://" + host + path, Net.trustMgr, Net.UA);
            return "OK own TLS · HTTP 200 · " + r.length + " bytes · " + (System.currentTimeMillis() - t0) + " ms";
        } catch (Throwable e) {
            String m = String.valueOf(e.getMessage());
            if (m.startsWith("HTTP ")) return "OK own TLS · " + m + " · " + (System.currentTimeMillis() - t0) + " ms";
            StringBuilder s = new StringBuilder("FAIL ");
            Throwable x = e;
            for (int i = 0; x != null && i < 3; i++, x = x.getCause() == x ? null : x.getCause()) {
                if (i > 0) s.append(" ← ");
                s.append(x.getClass().getSimpleName());
                if (x.getMessage() != null) s.append(": ").append(x.getMessage());
            }
            return s.toString();
        }
    }

    private static String shake(SSLSocketFactory f, String host, boolean allCiphers) {
        Socket raw = null;
        SSLSocket s = null;
        long t0 = System.currentTimeMillis();
        try {
            raw = new Socket();
            raw.connect(new InetSocketAddress(host, 443), 10000);
            raw.setSoTimeout(10000);
            s = (SSLSocket) f.createSocket(raw, host, 443, true);
            if (allCiphers) {
                Net.Tls12.on(s);
            } else {
                java.util.ArrayList<String> p = new java.util.ArrayList<>();
                for (String x : s.getSupportedProtocols()) if (x.equals("TLSv1.2") || x.equals("TLSv1.1") || x.equals("TLSv1")) p.add(x);
                s.setEnabledProtocols(p.toArray(new String[0]));
            }
            // SNI：4.x 的 OpenSSLSocketImpl 有 setHostname，但不在公開 API 裡
            try { s.getClass().getMethod("setHostname", String.class).invoke(s, host); } catch (Exception ignored) { }
            s.startHandshake();
            SSLSession ss = s.getSession();
            String r = "OK " + ss.getProtocol() + " " + ss.getCipherSuite();
            try {
                java.security.cert.Certificate[] cs = ss.getPeerCertificates();
                if (cs.length > 0 && cs[0] instanceof java.security.cert.X509Certificate) {
                    r += " · " + ((java.security.cert.X509Certificate) cs[0]).getPublicKey().getAlgorithm() + " cert";
                }
            } catch (Exception ignored) {
            }
            return r + " · " + (System.currentTimeMillis() - t0) + " ms";
        } catch (Throwable e) {
            StringBuilder m = new StringBuilder("FAIL ");
            Throwable x = e;
            for (int i = 0; x != null && i < 4; i++, x = x.getCause() == x ? null : x.getCause()) {
                if (i > 0) m.append(" ← ");
                m.append(x.getClass().getSimpleName());
                if (x.getMessage() != null) m.append(": ").append(x.getMessage());
            }
            return m.toString();
        } finally {
            try { if (s != null) s.close(); else if (raw != null) raw.close(); } catch (Exception ignored) { }
        }
    }
}
