package io.github.andyleeas.wx;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * 極簡 HTTP。重點：Android 5.x 系統憑證庫沒有 ISRG Root X1（Let's Encrypt）等新根憑證，
 * 2024 年後很多 API 在舊手機會 SSL 失敗。這裡把 res/raw/extra_roots.pem 的根憑證
 * 「加進」系統信任清單（系統先驗，失敗才用內建的），不會降低安全性。
 *
 * EVO (4.1) 另外：Android 4.1～4.4 支援 TLS 1.1／1.2 但預設沒開 (只開 1.0)，
 * 現在的 API 幾乎都要 TLS 1.2，所以 4.x 用 Tls12 把每個連線的 TLS 1.1／1.2 打開。5.0 以上不需要、不包。
 */
final class Net {
    private static SSLSocketFactory ssl;
    static X509TrustManager trustMgr;       // 系統＋extra_roots.pem；Tls (自己做的 TLS) 也用這個
    static SSLContext ctx;   // 連線測試 (Diag) 用
    static final String TAG = "wx";
    static final String UA = "BWWeather/0.3 (Android 4.1+; github.com/AndyLeeAs/BW-Weather-Debug-TW)";

    private Net() {}

    static void init(Context c) {
        // 1. 信任清單：系統的＋extra_roots.pem。一張憑證讀不了 (舊版的解析器不認某些 EC 憑證) 只跳過那一張，
        //    整個讀不了就只用系統的。BS 原本是任何一步出錯就整個退回系統預設 (ssl = null)，
        //    在 4.x 那等於連 TLS 1.2 都沒開，幾乎每個網站都連不上，所以 EVO 把兩件事拆開。
        X509TrustManager tm = null;
        try {
            tm = trust(c);
        } catch (Throwable e) {
            Log.w(TAG, "extra roots: " + e);
        }
        if (tm == null) {
            try { tm = x509(null); } catch (Throwable e) { Log.w(TAG, "system trust: " + e); }
        }
        trustMgr = tm;
        // 2. TLS 版本：4.x 一定要包 Tls12。
        boolean old = Build.VERSION.SDK_INT < 20;
        TrustManager[] tms = tm == null ? null : new TrustManager[]{tm};
        for (String proto : old ? new String[]{"TLSv1.2", "TLS"} : new String[]{"TLS"}) {
            try {
                SSLContext x = SSLContext.getInstance(proto);
                x.init(null, tms, null);
                ssl = old ? new Tls12(x.getSocketFactory(), true) : x.getSocketFactory();
                ctx = x;
                return;
            } catch (Throwable e) {
                Log.w(TAG, "SSLContext " + proto + ": " + e);
            }
        }
        ssl = null; // 退回系統預設
    }

    /** 系統信任清單＋extra_roots.pem (系統先驗，失敗才用內建的)。 */
    private static X509TrustManager trust(Context c) throws Exception {
        final X509TrustManager sys = x509(null);
        KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
        ks.load(null, null);
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        String pem;
        InputStream in = c.getResources().openRawResource(R.raw.extra_roots);
        try {
            pem = new String(readAll(in), "US-ASCII");
        } finally {
            in.close();
        }
        int ok = 0, bad = 0, from = 0;
        String b = "-----BEGIN CERTIFICATE-----", e = "-----END CERTIFICATE-----";
        while (true) {
            int s = pem.indexOf(b, from);
            if (s < 0) break;
            int t = pem.indexOf(e, s);
            if (t < 0) break;
            from = t + e.length();
            try {
                Certificate cert = cf.generateCertificate(new ByteArrayInputStream(pem.substring(s, from).getBytes("US-ASCII")));
                ks.setCertificateEntry("extra" + (ok++), cert);
            } catch (Throwable x) {
                bad++;
                Log.w(TAG, "skip root #" + (ok + bad) + ": " + x);
            }
        }
        Log.i(TAG, "extra roots: " + ok + " loaded, " + bad + " skipped");
        if (ok == 0) return sys;
        final X509TrustManager extra = x509(ks);
        return new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                sys.checkClientTrusted(chain, authType);
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                try {
                    sys.checkServerTrusted(chain, authType);
                } catch (CertificateException x) {
                    extra.checkServerTrusted(chain, authType);
                }
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                X509Certificate[] a = sys.getAcceptedIssuers(), b2 = extra.getAcceptedIssuers();
                X509Certificate[] r = new X509Certificate[a.length + b2.length];
                System.arraycopy(a, 0, r, 0, a.length);
                System.arraycopy(b2, 0, r, a.length, b2.length);
                return r;
            }
        };
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(16 * 1024);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static X509TrustManager x509(KeyStore ks) throws Exception {
        TrustManagerFactory f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        f.init(ks);
        for (TrustManager t : f.getTrustManagers()) if (t instanceof X509TrustManager) return (X509TrustManager) t;
        throw new IllegalStateException("no X509TrustManager");
    }

    static HttpURLConnection open(String url) throws IOException { return open(url, ssl); }

    private static HttpURLConnection open(String url, SSLSocketFactory f) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if (f != null && c instanceof HttpsURLConnection) ((HttpsURLConnection) c).setSSLSocketFactory(f);
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        c.setRequestProperty("User-Agent", UA);
        c.setUseCaches(false);
        return c; // 不手動設 Accept-Encoding：系統會自動 gzip 並自動解壓
    }

    /**
     * 4.x 的最後一招 (系統 TLS 和自己做的 Tls 都失敗時)：下面這些網站「不需要金鑰、資料公開、也接受 http」，改走 http。
     * 會帶金鑰的 (氣象署、環境部) 和 Nominatim 不在名單裡，永遠只走 https。
     * 同一個網站 https 失敗過一次，這個行程之後就直接走 http，不要每次都等握手失敗。5.0 以上不會用到。
     */
    private static final String[] PLAIN_OK = {
            "api.open-meteo.com", "air-quality-api.open-meteo.com", "geocoding-api.open-meteo.com",
            "cwaopendata.s3.ap-northeast-1.amazonaws.com"};
    private static final java.util.HashSet<String> plainHosts = new java.util.HashSet<>();

    private static String plainHost(String url) {
        if (Build.VERSION.SDK_INT >= 20 || !url.startsWith("https://")) return null;
        int e = url.indexOf('/', 8);
        String h = e < 0 ? url.substring(8) : url.substring(8, e);
        for (String p : PLAIN_OK) if (p.startsWith(".") ? h.endsWith(p) : h.equals(p)) return h;
        return null;
    }

    /**
     * 4.x：系統 TLS 連不上 (伺服器只接受 AES-GCM)、改用自己做的 Tls 才連得上的網站。之後直接用 Tls，不用每次先失敗一次。
     * 2026-11-30 在 4.1.1 (SH930W) 實測：系統 TLS 0 個 GCM 套件，氣象署、Open-Meteo、環境部、Nominatim 都握手失敗。
     */
    private static final java.util.HashSet<String> tlsHosts = new java.util.HashSet<>();
    private static boolean tlsLoaded;

    /**
     * 12-02：記在偏好檔 (原本只在記憶體)。天氣的行程常被系統收掉，重開後每個網站都要先讓系統 TLS 失敗一次
     * (4.x 的 HttpsURLConnection 還會再用 SSLv3 重試一次) 才換成自己的 Tls，更新因此慢好幾秒 (使用者回報更新好慢)。
     */
    private static void loadTlsHosts() {
        if (tlsLoaded) return;
        tlsLoaded = true;
        String v = Prefs.str("tlsHosts");
        if (v != null) for (String h : v.split(",")) if (h.length() > 0) tlsHosts.add(h);
    }

    private static void addTlsHost(String h) {
        StringBuilder b = new StringBuilder();
        synchronized (tlsHosts) {
            if (!tlsHosts.add(h)) return;
            for (String x : tlsHosts) b.append(x).append(',');
        }
        Prefs.put("tlsHosts", b.toString());
    }

    /**
     * 4.x 的順序：系統 TLS → 自己做的 Tls (加密，憑證和主機名稱都驗) → 只有 PLAIN_OK 名單才改走 http。
     * 5.0 以上只有系統 TLS，和 BS 一樣。
     */
    static byte[] bytes(String url) throws IOException { return bytes(url, null); }

    /** 只抓第 a～b 個位元組 (含)。伺服器不認 Range 回整份時自己切。 */
    static byte[] range(String url, long a, long b) throws IOException {
        byte[] d = bytes(url, "bytes=" + a + "-" + b);
        if (d.length > b - a + 1 && d.length > b) d = java.util.Arrays.copyOfRange(d, (int) a, (int) b + 1);
        return d;
    }

    private static byte[] bytes(String url, String range) throws IOException {
        boolean old = Build.VERSION.SDK_INT < 20 && url.startsWith("https://");
        if (!old) return fetch(url, ssl, range);
        String h = plainHost(url), hostName = host(url);
        boolean viaTls, plain;
        synchronized (tlsHosts) { loadTlsHosts(); viaTls = tlsHosts.contains(hostName); }
        synchronized (plainHosts) { plain = h != null && plainHosts.contains(h); }
        if (viaTls) {
            try {
                return Tls.get(url, trustMgr, UA, range);
            } catch (IOException e) {
                if (isHttp(e) || h == null) throw e;
                Log.w(TAG, hostName + " (own TLS): " + e);
                return fetch("http://" + url.substring(8), null, range);
            }
        }
        if (plain) return fetch("http://" + url.substring(8), null, range);
        IOException first;
        try {
            return fetch(url, ssl, range);
        } catch (IOException e) {
            if (isHttp(e)) throw e;   // HTTP 錯誤碼不是 TLS 的問題
            Log.w(TAG, hostName + ": " + e);
            first = e;
        }
        if (trustMgr != null) {
            try {
                byte[] r = Tls.get(url, trustMgr, UA, range);
                addTlsHost(hostName);
                Log.i(TAG, hostName + ": OK with own TLS (AES-GCM)");
                return r;
            } catch (IOException e) {
                if (isHttp(e)) throw e;
                Log.w(TAG, hostName + " (own TLS): " + e);
                first = e;
            }
        }
        if (h == null) throw first;
        synchronized (plainHosts) { plainHosts.add(h); }
        Log.w(TAG, h + ": https failed on Android " + Build.VERSION.RELEASE + ", using http");
        return fetch("http://" + url.substring(8), null, range);
    }

    private static boolean isHttp(IOException e) {
        String m = e.getMessage();
        return m != null && m.startsWith("HTTP ");
    }

    private static String host(String url) {
        int s = url.indexOf("://") + 3, e = url.indexOf('/', s);
        return e < 0 ? url.substring(s) : url.substring(s, e);
    }

    /** 給畫面看的簡短錯誤原因 (例如 SSLHandshakeException: ...)，不含網址和金鑰。 */
    static String why(Throwable e) {
        Throwable r = e;
        while (r.getCause() != null && r.getCause() != r) r = r.getCause();
        String m = r.getMessage();
        String s = r.getClass().getSimpleName() + (m == null ? "" : ": " + m);
        int k = s.indexOf("http");
        if (k > 0) s = s.substring(0, k).trim();   // 訊息裡帶網址 (可能有金鑰) 就切掉
        return s.length() > 240 ? s.substring(0, 240) + "…" : s;
    }

    private static byte[] fetch(String url, SSLSocketFactory f, String range) throws IOException {
        HttpURLConnection c = open(url, f);
        if (range != null) {
            c.setRequestProperty("Range", range);
            c.setRequestProperty("Accept-Encoding", "identity");
        }
        try {
            int code = c.getResponseCode();
            if (code != 200 && !(range != null && code == 206)) throw new IOException("HTTP " + code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream(16 * 1024);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            return out.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    static String get(String url) throws IOException {
        return new String(bytes(url), "UTF-8");
    }

    /** 4.1～4.4：每個新 socket 都把 TLS 1.1／1.2 打開 (系統有支援才開)。其他照原本的 factory。 */
    static final class Tls12 extends SSLSocketFactory {
        private final SSLSocketFactory f;

        private final boolean all;

        /** all＝加密套件全開；false＝只開 TLS 1.1／1.2，加密套件用系統預設。 */
        Tls12(SSLSocketFactory f, boolean all) { this.f = f; this.all = f != null && all; }

        static Socket on(Socket s) { return on(s, true); }

        private Socket apply(Socket s) { return on(s, all); }

        static Socket on(Socket s, boolean all) {
            if (s instanceof SSLSocket) {
                SSLSocket x = (SSLSocket) s;
                java.util.ArrayList<String> want = new java.util.ArrayList<>();
                for (String p : x.getSupportedProtocols()) {
                    if ("TLSv1.2".equals(p) || "TLSv1.1".equals(p) || "TLSv1".equals(p)) want.add(p);
                }
                if (!want.isEmpty()) x.setEnabledProtocols(want.toArray(new String[0]));
                // 加密套件：系統支援的都打開 (去掉不安全的)，ECDHE 和 GCM 排前面。
                // 4.x 預設只開一部分；多開一些，碰到只接受特定套件的網站時多一點機會。
                if (all) try {
                    java.util.ArrayList<String> a = new java.util.ArrayList<>(), b = new java.util.ArrayList<>();
                    for (String cs : x.getSupportedCipherSuites()) {
                        if (cs.contains("_NULL_") || cs.contains("_anon_") || cs.contains("EXPORT") || cs.contains("_RC4_")
                                || cs.contains("_DES_") || cs.contains("DES40") || cs.contains("_MD5") || cs.contains("_PSK_")) continue;
                        if (cs.contains("ECDHE") || cs.contains("GCM")) a.add(cs); else b.add(cs);
                    }
                    a.addAll(b);
                    if (!a.isEmpty()) x.setEnabledCipherSuites(a.toArray(new String[0]));
                } catch (Exception ignored) {
                }
            }
            return s;
        }

        @Override public String[] getDefaultCipherSuites() { return f.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return f.getSupportedCipherSuites(); }
        @Override public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException { return apply(f.createSocket(s, host, port, autoClose)); }
        @Override public Socket createSocket(String host, int port) throws IOException { return apply(f.createSocket(host, port)); }
        @Override public Socket createSocket(String host, int port, InetAddress local, int localPort) throws IOException { return apply(f.createSocket(host, port, local, localPort)); }
        @Override public Socket createSocket(InetAddress host, int port) throws IOException { return apply(f.createSocket(host, port)); }
        @Override public Socket createSocket(InetAddress a, int port, InetAddress local, int localPort) throws IOException { return apply(f.createSocket(a, port, local, localPort)); }
        @Override public Socket createSocket() throws IOException { return apply(f.createSocket()); }
    }
}
