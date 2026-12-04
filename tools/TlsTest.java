package io.github.andyleeas.wx;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.zip.GZIPOutputStream;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * 天氣模組自己做的 TLS (Tls、Gcm) 的電腦端測試，不需要 Android。CI 每次都跑 (tools/tls-test.sh)。
 *  1. Gcm 和 JDK 的 AES/GCM 對答案 (各種長度、AAD、128/256 位元金鑰)，改一個位元要被拒絕。
 *  2. 用 JDK 開一個「只接受 ECDHE＋AES-GCM」的 TLS 1.2 伺服器 (模仿氣象署那種設定)，
 *     Tls.get 要能抓到 Content-Length／chunked／gzip／讀到關線為止／轉址的回應，同主機重複使用連線、連線被對方關掉時重連；
 *  3. 憑證不受信任、主機名稱不對、HTTP 404 都要失敗。
 * 用法：java ... TlsTest <keystore.p12> <密碼> <憑證名稱> <另一張 (wrong.test) 的 keystore>
 */
public final class TlsTest {
    static int fails;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "  OK   " : "  FAIL ") + what);
        if (!ok) fails++;
    }

    public static void main(String[] a) throws Exception {
        String ks = a[0], pw = a[1], wrongKs = a[3];
        System.out.println("== GCM (對 JDK AES/GCM)");
        gcm();

        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = new FileInputStream(ks)) { store.load(in, pw.toCharArray()); }
        X509TrustManager tm = trust(store);
        KeyStore w = KeyStore.getInstance("PKCS12");
        try (InputStream in = new FileInputStream(wrongKs)) { w.load(in, pw.toCharArray()); }
        X509TrustManager other = trust(w);   // 只信任另一張憑證＝伺服器的憑證不受信任

        String[] suites = {"TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256", "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256",
                "TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384", "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384"};
        for (String suite : suites) {
            Server srv = new Server(store, pw, suite);
            if (!srv.ok) { System.out.println("== " + suite + "：這把金鑰不能用，略過"); continue; }
            System.out.println("== " + suite + " (" + System.getProperty("jdk.tls.namedGroups", "default groups") + ")");
            String base = "https://localhost:" + srv.port;
            byte[] big = new byte[300_000];
            new SecureRandom().nextBytes(big);
            for (int i = 0; i < big.length; i++) big[i] = (byte) ('a' + (big[i] & 15));
            srv.body = big;
            try {
                check(Arrays.equals(Tls.get(base + "/cl", tm, "test"), big), "Content-Length 300 KB");
                check(Arrays.equals(Tls.get(base + "/chunked", tm, "test"), big), "chunked");
                check(Arrays.equals(Tls.get(base + "/gzip", tm, "test"), big), "gzip");
                check(Arrays.equals(Tls.get(base + "/close", tm, "test"), big), "讀到關線為止");
                check(Arrays.equals(Tls.get(base + "/redirect", tm, "test"), big), "轉址");
                check(srv.lastHost.equals("localhost:" + srv.port), "Host 標頭");
                // keep-alive：連續三次同一主機只握手一次
                int c0 = srv.conns.get();
                for (int i = 0; i < 3; i++) Tls.get(base + "/cl", tm, "test");
                check(srv.conns.get() - c0 <= 1, "同主機的連線重複使用 (三次請求 " + (srv.conns.get() - c0) + " 條連線)");
                // 對方回完就關線 (沒說 Connection: close)：下一次拿到失效的連線要自己重連
                Tls.get(base + "/bye", tm, "test");
                check(Arrays.equals(Tls.get(base + "/cl", tm, "test"), big), "連線被對方關掉後重連");
                check(Arrays.equals(Tls.get(base + "/chunked", tm, "test"), big), "重複使用的連線上 chunked");
            } catch (Exception e) {
                e.printStackTrace(System.out);
                check(false, "抓取 " + e);
            }
            expectFail(() -> Tls.get(base + "/404", tm, "test"), "HTTP 404", "HTTP 404");
            expectFail(() -> Tls.get(base + "/cl", other, "test"), "不受信任的憑證", "CertPath");
            srv.close();
        }
        {
            Server srv = new Server(w, pw, null);
            srv.body = "x".getBytes();
            expectFail(() -> Tls.get("https://localhost:" + srv.port + "/cl", trust(w), "test"), "主機名稱不對", "not for");
            srv.close();
        }
        System.out.println("== 主機名稱比對");
        check(Tls.matches("*.example.com", "a.example.com"), "*.example.com 對 a.example.com");
        check(!Tls.matches("*.example.com", "a.b.example.com"), "*.example.com 不對 a.b.example.com");
        check(!Tls.matches("*.example.com", "example.com"), "*.example.com 不對 example.com");
        check(!Tls.matches("*.com", "example.com"), "*.com 不接受");
        check(Tls.matches("opendata.cwa.gov.tw", "opendata.cwa.gov.tw"), "完全相同");

        System.out.println(fails == 0 ? "全部通過" : fails + " 項失敗");
        System.exit(fails == 0 ? 0 : 1);
    }

    interface Call { Object run() throws Exception; }

    static void expectFail(Call c, String what, String msg) {
        try {
            c.run();
            check(false, what + "：應該失敗卻成功");
        } catch (Exception e) {
            boolean ok = String.valueOf(e.getMessage()).contains(msg);
            check(ok, what + "：" + e.getMessage());
        }
    }

    static X509TrustManager trust(KeyStore store) throws Exception {
        KeyStore t = KeyStore.getInstance("PKCS12");
        t.load(null, null);
        java.util.Enumeration<String> e = store.aliases();
        while (e.hasMoreElements()) {
            String al = e.nextElement();
            if (store.getCertificate(al) != null) t.setCertificateEntry(al, store.getCertificate(al));
        }
        TrustManagerFactory f = TrustManagerFactory.getInstance("PKIX");
        f.init(t);
        for (TrustManager x : f.getTrustManagers()) if (x instanceof X509TrustManager) return (X509TrustManager) x;
        throw new IllegalStateException();
    }

    static void gcm() throws Exception {
        SecureRandom r = new SecureRandom();
        int[] lens = {0, 1, 15, 16, 17, 31, 32, 33, 100, 4095, 4096, 4097, 20000, 70001};
        int n = 0;
        boolean all = true;
        for (int kl : new int[]{16, 32}) {
            for (int len : lens) {
                for (int al : new int[]{0, 13, 40}) {
                    byte[] key = new byte[kl], iv = new byte[12], aad = new byte[al], pt = new byte[len + 3];
                    r.nextBytes(key); r.nextBytes(iv); r.nextBytes(aad); r.nextBytes(pt);
                    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                    c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
                    c.updateAAD(aad);
                    byte[] want = c.doFinal(pt, 3, len);
                    Gcm g = new Gcm(key);
                    byte[] got = g.seal(iv, aad, pt, 3, len);
                    boolean ok = Arrays.equals(want, got);
                    byte[] back = g.open(iv, aad, got, 0, got.length);
                    ok &= Arrays.equals(back, Arrays.copyOfRange(pt, 3, 3 + len));
                    got[r.nextInt(got.length)] ^= (byte) (1 << r.nextInt(8));
                    try { g.open(iv, aad, got, 0, got.length); ok = false; } catch (java.security.GeneralSecurityException expected) { }
                    all &= ok;
                    n++;
                }
            }
        }
        check(all, n + " 組加解密和 JDK 一致、竄改會被拒絕");
    }

    /** 只開 TLS 1.2、只接受指定 GCM 套件的 HTTP 伺服器。 */
    static final class Server extends Thread {
        final SSLServerSocket ss;
        final int port;
        volatile byte[] body;
        volatile String lastHost = "";
        final java.util.concurrent.atomic.AtomicInteger conns = new java.util.concurrent.atomic.AtomicInteger();
        boolean ok = true;

        Server(KeyStore store, String pw, String suite) throws Exception {
            KeyManagerFactory k = KeyManagerFactory.getInstance("SunX509");
            k.init(store, pw.toCharArray());
            SSLContext c = SSLContext.getInstance("TLSv1.2");
            c.init(k.getKeyManagers(), null, null);
            ss = (SSLServerSocket) c.getServerSocketFactory().createServerSocket(0);
            ss.setEnabledProtocols(new String[]{"TLSv1.2"});
            if (suite != null) {
                // 只有和金鑰型別相符的套件才能用 (RSA 金鑰不能用 ECDSA 套件)
                String alg = store.getCertificate(store.aliases().nextElement()).getPublicKey().getAlgorithm();
                ok = suite.contains("_RSA_") == alg.equals("RSA");
                ss.setEnabledCipherSuites(new String[]{suite});
            }
            port = ss.getLocalPort();
            setDaemon(true);
            start();
        }

        void close() { try { ss.close(); } catch (Exception ignored) { } }

        @Override public void run() {
            while (true) {
                final SSLSocket s;
                try {
                    s = (SSLSocket) ss.accept();
                } catch (Exception e) {
                    if (ss.isClosed()) return;
                    continue;
                }
                conns.incrementAndGet();
                Thread t = new Thread(() -> serve(s));
                t.setDaemon(true);
                t.start();
            }
        }

        /** 一條連線上可以有好幾個請求 (keep-alive)，直到對方關線、/close、/bye。 */
        void serve(SSLSocket s) {
            try (SSLSocket so = s) {
                InputStream in = so.getInputStream();
                OutputStream o = so.getOutputStream();
                while (true) {
                    ByteArrayOutputStream req = new ByteArrayOutputStream();
                    int ch;
                    while ((ch = in.read()) >= 0) {
                        req.write(ch);
                        byte[] q = req.toByteArray();
                        int L = q.length;
                        if (L >= 4 && q[L - 4] == '\r' && q[L - 3] == '\n' && q[L - 2] == '\r' && q[L - 1] == '\n') break;
                    }
                    if (ch < 0) return;
                    String rq = req.toString("ISO-8859-1");
                    int clen = 0;
                    for (String line : rq.split("\r\n")) {
                        if (line.startsWith("Host: ")) lastHost = line.substring(6);
                        if (line.toLowerCase().startsWith("content-length:")) clen = Integer.parseInt(line.substring(15).trim());
                    }
                    byte[] got = new byte[clen];
                    for (int off = 0; off < clen; ) {
                        int k = in.read(got, off, clen - off);
                        if (k < 0) return;
                        off += k;
                    }
                    String path = rq.split(" ")[1];
                    byte[] b = body;
                    boolean end = false;
                    switch (path) {
                        case "/cl":
                            o.write(("HTTP/1.1 200 OK\r\nContent-Length: " + b.length + "\r\n\r\n").getBytes());
                            o.write(b);
                            break;
                        case "/echo": {   // 回傳收到的本文的長度和檢查碼
                            int sum = 0;
                            for (byte x : got) sum = sum * 31 + x;
                            byte[] e = (got.length + ":" + sum).getBytes();
                            o.write(("HTTP/1.1 200 OK\r\nContent-Length: " + e.length + "\r\n\r\n").getBytes());
                            o.write(e);
                            break;
                        }
                        case "/bye":
                            o.write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok".getBytes());
                            end = true;
                            break;
                        case "/chunked": {
                            o.write("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n".getBytes());
                            for (int i = 0; i < b.length; i += 7777) {
                                int k = Math.min(7777, b.length - i);
                                o.write((Integer.toHexString(k) + "\r\n").getBytes());
                                o.write(b, i, k);
                                o.write("\r\n".getBytes());
                            }
                            o.write("0\r\n\r\n".getBytes());
                            break;
                        }
                        case "/gzip": {
                            ByteArrayOutputStream z = new ByteArrayOutputStream();
                            try (GZIPOutputStream g = new GZIPOutputStream(z)) { g.write(b); }
                            o.write(("HTTP/1.1 200 OK\r\nContent-Encoding: gzip\r\nContent-Length: " + z.size() + "\r\n\r\n").getBytes());
                            z.writeTo(o);
                            break;
                        }
                        case "/close":
                            o.write("HTTP/1.1 200 OK\r\n\r\n".getBytes());
                            o.write(b);
                            end = true;
                            break;
                        case "/redirect":
                            o.write("HTTP/1.1 302 Found\r\nLocation: /cl\r\nContent-Length: 0\r\n\r\n".getBytes());
                            break;
                        default:
                            o.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n".getBytes());
                    }
                    o.flush();
                    if (end) return;
                }
            } catch (Exception ignored) {
            }
        }
    }
}
