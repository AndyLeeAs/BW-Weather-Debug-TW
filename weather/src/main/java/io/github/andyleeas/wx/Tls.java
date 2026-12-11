package io.github.andyleeas.wx;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.SecureRandomSpi;
import java.security.Signature;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.zip.GZIPInputStream;

import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.X509TrustManager;

/**
 * 極簡 TLS 1.2 用戶端＋HTTP GET，給 Android 4.1～4.4 連「只接受 AES-GCM」的網站用 (氣象署、環境部、Open-Meteo、Nominatim)。
 *
 * 為什麼要自己做：4.1 的系統 TLS 雖然能開 TLS 1.2，但加密套件只有 CBC，沒有 GCM (4.4W/API 20 才有)。
 * 現在很多網站 (Mozilla「intermediate」設定) 只接受 GCM／ChaCha20，4.1 送出的每個套件都被拒絕
 * (sslv3 alert handshake failure)。零依賴的前提下沒有別的辦法，只好用 4.1 就有的原料自己組：
 *   ECDHE (KeyPairGenerator/KeyAgreement "EC"/"ECDH"，API 11+)、RSA／ECDSA 簽章驗證、HMAC-SHA256/384，
 *   AES-GCM 由 Gcm 自己算 (4.1 的 Cipher 沒有 AAD)。
 *
 * 只做必要的：
 *   - 套件：ECDHE_{ECDSA,RSA}_WITH_AES_{128_GCM_SHA256,256_GCM_SHA384}；曲線 secp256r1／secp384r1。
 *   - 不續用工作階段、不重新協商、不送用戶端憑證、沒有 ALPN (就是 HTTP/1.1)。
 *   - 同一個主機的連線保留 10 秒給下一個 GET 用 (HTTP keep-alive，2026-12-01)：4.1 的 EC 運算是純 Java，
 *     一次握手要零點幾秒，氣象署一次同步要打 4～6 次。拿到舊連線卻已經被對方關掉 (還沒收到任何資料) 就重連一次。
 * 安全性一項都不省：
 *   - 憑證鏈交給同一個 X509TrustManager (系統＋extra_roots.pem，和 HttpsURLConnection 一樣)；
 *   - 主機名稱自己比對 SAN (dNSName，萬用字元只比最左邊一層)；
 *   - ServerKeyExchange 的簽章用伺服器憑證的公鑰驗證；
 *   - 雙方 Finished 都驗證，GCM tag 固定時間比較，任何不對都丟例外、不回傳資料。
 *   - 亂數直接讀 /dev/urandom (4.1～4.3 的 SecureRandom 有種子不足的已知問題)。
 * 純 Java (只用 java.* / javax.*)：tools/TlsTest.java 在電腦上和 JDK 的 TLS 伺服器對測，CI 每次都跑。
 */
final class Tls {
    private Tls() {}

    private static final int ECDHE_ECDSA_AES128 = 0xC02B, ECDHE_RSA_AES128 = 0xC02F,
            ECDHE_ECDSA_AES256 = 0xC02C, ECDHE_RSA_AES256 = 0xC030;
    private static final int[] SUITES = {ECDHE_ECDSA_AES128, ECDHE_RSA_AES128, ECDHE_ECDSA_AES256, ECDHE_RSA_AES256};
    private static final int SECP256R1 = 23, SECP384R1 = 24;
    // signature_algorithms：只放 4.1 驗得了的 (沒有 RSA-PSS)
    private static final int[] SIG_ALGS = {0x0403, 0x0401, 0x0503, 0x0501, 0x0601, 0x0603, 0x0201, 0x0203};

    static int connectTimeout = 10000, readTimeout = 20000;

    /** 抓一個網址 (https)。非 200 丟 IOException("HTTP nnn")，和 Net.fetch 一樣；會跟著最多 3 次 https 轉址。 */
    static byte[] get(String url, X509TrustManager tm, String ua) throws IOException {
        return get(url, tm, ua, null);
    }

    /** range 不是 null 時帶 "Range: bytes=…" (不要 gzip)，回 206 也算成功 (雷達格點只抓需要的列)。 */
    static byte[] get(String url, X509TrustManager tm, String ua, String range) throws IOException {
        for (int hop = 0; hop < 4; hop++) {
            URL u = new URL(url);
            if (!"https".equals(u.getProtocol())) throw new IOException("Tls: not https");
            String host = u.getHost();
            int port = u.getPort() < 0 ? 443 : u.getPort();
            String path = u.getFile().length() == 0 ? "/" : u.getFile();
            byte[] req = ("GET " + path + " HTTP/1.1\r\nHost: " + host + (port == 443 ? "" : ":" + port)
                    + "\r\nUser-Agent: " + ua + "\r\nAccept: */*\r\n"
                    + (range == null ? "Accept-Encoding: gzip\r\n" : "Range: " + range + "\r\nAccept-Encoding: identity\r\n") + "\r\n").getBytes("ISO-8859-1");
            String key = host + ":" + port + "#" + System.identityHashCode(tm);
            Live x = take(key);
            boolean reused = x != null, kept = false;
            if (x == null) x = open(host, port, tm, key);
            try {
                Http r;
                try {
                    x.c.gotData = false;   // 寫入就失敗 (對方已關線) 也算還沒收到資料
                    x.c.write(req);
                    r = x.c.readResponse();
                } catch (IOException e) {
                    // 留著的連線已經被對方關掉 (閒置逾時)：還沒收到這次的任何資料才重連，GET 重送是安全的
                    if (!reused || x.c.gotData) throw e;
                    x.close();
                    x = open(host, port, tm, key);
                    x.c.write(req);
                    r = x.c.readResponse();
                }
                if (r.keep) {
                    keep(x);
                    kept = true;
                }
                if (r.code >= 300 && r.code < 400 && r.location != null && hop < 3) {
                    url = new URL(u, r.location).toString();
                    continue;
                }
                if (r.code != 200 && !(range != null && r.code == 206)) throw new IOException("HTTP " + r.code);
                return r.body;
            } finally {
                if (!kept) x.close();
            }
        }
        throw new IOException("Tls: too many redirects");
    }

    // ==================================================================== 留著的連線 (keep-alive)

    private static final long IDLE_MS = 10000;
    private static final ArrayList<Live> idle = new ArrayList<>();

    /** 一條握手完成的連線。 */
    private static final class Live {
        final Socket s;
        final Conn c;
        final String key;
        long at;
        Live(Socket s, Conn c, String key) { this.s = s; this.c = c; this.key = key; }
        void close() { try { s.close(); } catch (IOException ignored) { } }
    }

    private static Live open(String host, int port, X509TrustManager tm, String key) throws IOException {
        Socket s = new Socket();
        try {
            s.connect(new InetSocketAddress(host, port), connectTimeout);
            s.setSoTimeout(readTimeout);
            Conn c = new Conn(s.getInputStream(), s.getOutputStream(), host, tm);
            c.handshake();
            return new Live(s, c, key);
        } catch (IOException e) {
            try { s.close(); } catch (IOException ignored) { }
            throw e;
        }
    }

    /** 拿走一條同主機、同信任清單、還沒閒置太久的連線 (順便關掉過期的)。 */
    private static Live take(String key) {
        long now = System.currentTimeMillis();
        Live hit = null;
        synchronized (idle) {
            for (int i = idle.size() - 1; i >= 0; i--) {
                Live x = idle.get(i);
                if (now - x.at > IDLE_MS) {
                    idle.remove(i);
                    x.close();
                } else if (hit == null && x.key.equals(key)) {
                    idle.remove(i);
                    hit = x;
                }
            }
        }
        return hit;
    }

    private static void keep(Live x) {
        x.at = System.currentTimeMillis();
        synchronized (idle) {
            idle.add(x);
            while (idle.size() > 4) idle.remove(0).close();
        }
    }

    // ==================================================================== 連線

    private static final class Conn {
        private final DataInputStream in;
        private final OutputStream out;
        private final String host;
        private final X509TrustManager tm;
        private final SecureRandom rnd = Urandom.get();
        private final ByteArrayOutputStream transcript = new ByteArrayOutputStream(8192);
        private byte[] hs = new byte[0];   // 還沒處理的 handshake 位元組
        private int hsPos;

        private int suite;
        private String hashAlg, macAlg;
        private int keyLen;
        private byte[] clientRandom = new byte[32], serverRandom, master;
        private Gcm wGcm, rGcm;
        private byte[] wIv, rIv;
        private long wSeq, rSeq;
        private boolean rEnc, first = true;

        Conn(InputStream i, OutputStream o, String host, X509TrustManager tm) {
            in = new DataInputStream(i);
            out = o;
            this.host = host;
            this.tm = tm;
        }

        // ------------------------------------------------------------ 握手

        void handshake() throws IOException {
            try {
                doHandshake();
            } catch (GeneralSecurityException e) {   // 含憑證不受信任 (CertificateException)
                throw new IOException("Tls: " + e, e);
            }
        }

        private void doHandshake() throws IOException, GeneralSecurityException {
            rnd.nextBytes(clientRandom);
            sendHandshake(1, clientHello());

            // ServerHello
            byte[] m = nextHandshake(2);
            Reader r = new Reader(m);
            if (r.u16() != 0x0303) throw new IOException("Tls: server is not TLS 1.2");
            serverRandom = r.bytes(32);
            r.bytes(r.u8());                          // session id
            suite = r.u16();
            boolean ok = false;
            for (int x : SUITES) ok |= x == suite;
            if (!ok) throw new IOException("Tls: unexpected cipher suite " + Integer.toHexString(suite));
            if (r.u8() != 0) throw new IOException("Tls: compression");
            boolean aes256 = suite == ECDHE_ECDSA_AES256 || suite == ECDHE_RSA_AES256;
            boolean ecdsa = suite == ECDHE_ECDSA_AES128 || suite == ECDHE_ECDSA_AES256;
            hashAlg = aes256 ? "SHA-384" : "SHA-256";
            macAlg = aes256 ? "HmacSHA384" : "HmacSHA256";
            keyLen = aes256 ? 32 : 16;

            // Certificate
            m = nextHandshake(11);
            r = new Reader(m);
            int total = r.u24();
            Reader cr = new Reader(r.bytes(total));
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            ArrayList<X509Certificate> chain = new ArrayList<>();
            while (cr.left() > 0) {
                byte[] der = cr.bytes(cr.u24());
                chain.add((X509Certificate) cf.generateCertificate(new ByteArrayInputStream(der)));
            }
            if (chain.isEmpty()) throw new IOException("Tls: no certificate");
            X509Certificate[] certs = chain.toArray(new X509Certificate[0]);
            tm.checkServerTrusted(certs, ecdsa ? "ECDHE_ECDSA" : "ECDHE_RSA");
            checkHost(certs[0], host);

            // ServerKeyExchange
            m = nextHandshake(12);
            r = new Reader(m);
            int start = r.pos;
            if (r.u8() != 3) throw new IOException("Tls: not a named curve");
            int curve = r.u16();
            byte[] point = r.bytes(r.u8());
            int paramsLen = r.pos - start;
            int sigAlg = r.u16();
            byte[] sig = r.bytes(r.u16());
            verifyKeyExchange(certs[0].getPublicKey(), ecdsa, sigAlg, sig, m, start, paramsLen);

            // ServerHelloDone (CertificateRequest 不支援)
            nextHandshake(14);

            // 我們的 ECDHE 金鑰、共同秘密
            String curveName = curve == SECP256R1 ? "secp256r1" : curve == SECP384R1 ? "secp384r1" : null;
            if (curveName == null) throw new IOException("Tls: unsupported curve " + curve);
            int fieldLen = curve == SECP256R1 ? 32 : 48;
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
            kpg.initialize(new ECGenParameterSpec(curveName), rnd);
            KeyPair kp = kpg.generateKeyPair();
            ECParameterSpec params = ((ECPublicKey) kp.getPublic()).getParams();
            if (point.length != 1 + 2 * fieldLen || point[0] != 4) throw new IOException("Tls: bad EC point");
            byte[] px = new byte[fieldLen], py = new byte[fieldLen];
            System.arraycopy(point, 1, px, 0, fieldLen);
            System.arraycopy(point, 1 + fieldLen, py, 0, fieldLen);
            PublicKey serverPub = KeyFactory.getInstance("EC").generatePublic(
                    new ECPublicKeySpec(new ECPoint(new BigInteger(1, px), new BigInteger(1, py)), params));
            KeyAgreement ka = KeyAgreement.getInstance("ECDH");
            ka.init(kp.getPrivate());
            ka.doPhase(serverPub, true);
            byte[] pre = leftPad(ka.generateSecret(), fieldLen);

            ECPoint w = ((ECPublicKey) kp.getPublic()).getW();
            byte[] mine = new byte[1 + 2 * fieldLen];
            mine[0] = 4;
            System.arraycopy(leftPad(unsigned(w.getAffineX()), fieldLen), 0, mine, 1, fieldLen);
            System.arraycopy(leftPad(unsigned(w.getAffineY()), fieldLen), 0, mine, 1 + fieldLen, fieldLen);
            byte[] cke = new byte[1 + mine.length];
            cke[0] = (byte) mine.length;
            System.arraycopy(mine, 0, cke, 1, mine.length);
            sendHandshake(16, cke);

            // 金鑰
            master = prf(pre, "master secret", concat(clientRandom, serverRandom), 48);
            byte[] kb = prf(master, "key expansion", concat(serverRandom, clientRandom), 2 * keyLen + 8);
            wGcm = new Gcm(slice(kb, 0, keyLen));
            rGcm = new Gcm(slice(kb, keyLen, keyLen));
            wIv = slice(kb, 2 * keyLen, 4);
            rIv = slice(kb, 2 * keyLen + 4, 4);

            // ChangeCipherSpec + Finished
            writeRecord(20, new byte[]{1});
            byte[] fin = prf(master, "client finished", hash(), 12);
            byte[] finMsg = handshakeMsg(20, fin);
            transcript.write(finMsg);
            writeRecord(22, finMsg);   // 已加密
            out.flush();

            byte[] expect = prf(master, "server finished", hash(), 12);
            m = nextHandshake(20);    // nextHandshake 遇到伺服器的 ChangeCipherSpec 會開始解密
            if (!rEnc) throw new IOException("Tls: Finished before ChangeCipherSpec");
            if (!MessageDigest.isEqual(m, expect)) throw new IOException("Tls: bad server Finished");
        }

        private byte[] clientHello() throws IOException {
            ByteArrayOutputStream b = new ByteArrayOutputStream(256);
            u16(b, 0x0303);
            b.write(clientRandom);
            b.write(0);                                   // session id
            u16(b, SUITES.length * 2);
            for (int s : SUITES) u16(b, s);
            b.write(1);
            b.write(0);                                   // 不壓縮
            ByteArrayOutputStream e = new ByteArrayOutputStream(128);
            byte[] hn = host.getBytes("US-ASCII");
            if (!isIp(host)) {                            // server_name (SNI)
                u16(e, 0);
                u16(e, hn.length + 5);
                u16(e, hn.length + 3);
                e.write(0);
                u16(e, hn.length);
                e.write(hn);
            }
            u16(e, 10);                                   // supported_groups
            u16(e, 6);
            u16(e, 4);
            u16(e, SECP256R1);
            u16(e, SECP384R1);
            u16(e, 11);                                   // ec_point_formats：uncompressed
            u16(e, 2);
            e.write(1);
            e.write(0);
            u16(e, 13);                                   // signature_algorithms
            u16(e, SIG_ALGS.length * 2 + 2);
            u16(e, SIG_ALGS.length * 2);
            for (int a : SIG_ALGS) u16(e, a);
            u16(e, 0xFF01);                               // renegotiation_info (空的：第一次握手)
            u16(e, 1);
            e.write(0);
            u16(b, e.size());
            e.writeTo(b);
            return b.toByteArray();
        }

        private void verifyKeyExchange(PublicKey key, boolean ecdsa, int sigAlg, byte[] sig, byte[] m, int off, int len)
                throws IOException, GeneralSecurityException {
            String h;
            switch (sigAlg >>> 8) {
                case 2: h = "SHA1"; break;
                case 4: h = "SHA256"; break;
                case 5: h = "SHA384"; break;
                case 6: h = "SHA512"; break;
                default: throw new IOException("Tls: signature hash " + Integer.toHexString(sigAlg));
            }
            int kind = sigAlg & 0xFF;
            if (ecdsa ? kind != 3 : kind != 1) throw new IOException("Tls: signature type " + Integer.toHexString(sigAlg));
            Signature v = Signature.getInstance(h + "with" + (ecdsa ? "ECDSA" : "RSA"));
            v.initVerify(key);
            v.update(clientRandom);
            v.update(serverRandom);
            v.update(m, off, len);
            if (!v.verify(sig)) throw new IOException("Tls: bad ServerKeyExchange signature");
        }

        // ------------------------------------------------------------ handshake 訊息

        private void sendHandshake(int type, byte[] body) throws IOException {
            byte[] msg = handshakeMsg(type, body);
            transcript.write(msg);
            writeRecord(22, msg);
            out.flush();
        }

        private static byte[] handshakeMsg(int type, byte[] body) {
            byte[] m = new byte[4 + body.length];
            m[0] = (byte) type;
            m[1] = (byte) (body.length >>> 16);
            m[2] = (byte) (body.length >>> 8);
            m[3] = (byte) body.length;
            System.arraycopy(body, 0, m, 4, body.length);
            return m;
        }

        /** 下一個 handshake 訊息，型別一定要是 want。一筆紀錄可能有好幾個訊息、一個訊息也可能拆在好幾筆紀錄。 */
        private byte[] nextHandshake(int want) throws IOException {
            while (true) {
                if (hs.length - hsPos >= 4) {
                    int len = ((hs[hsPos + 1] & 0xFF) << 16) | ((hs[hsPos + 2] & 0xFF) << 8) | (hs[hsPos + 3] & 0xFF);
                    if (len > 1 << 20) throw new IOException("Tls: handshake message too long");
                    if (hs.length - hsPos >= 4 + len) {
                        int type = hs[hsPos] & 0xFF;
                        if (type == 0 && !rEnc) { hsPos += 4; continue; }          // HelloRequest：略過
                        if (type != want) throw new IOException("Tls: expected handshake " + want + ", got " + type);
                        transcript.write(hs, hsPos, 4 + len);
                        byte[] body = slice(hs, hsPos + 4, len);
                        hsPos += 4 + len;
                        return body;
                    }
                }
                Record rec = readRecord();
                if (rec.type == 20) {
                    if (rec.data.length != 1 || rec.data[0] != 1 || hs.length != hsPos) throw new IOException("Tls: bad ChangeCipherSpec");
                    rEnc = true;
                    rSeq = 0;
                    continue;
                }
                if (rec.type != 22) throw new IOException("Tls: unexpected record " + rec.type + " during handshake");
                byte[] n = new byte[hs.length - hsPos + rec.data.length];
                System.arraycopy(hs, hsPos, n, 0, hs.length - hsPos);
                System.arraycopy(rec.data, 0, n, hs.length - hsPos, rec.data.length);
                hs = n;
                hsPos = 0;
            }
        }

        private byte[] hash() throws GeneralSecurityException {
            return MessageDigest.getInstance(hashAlg).digest(transcript.toByteArray());
        }

        // ------------------------------------------------------------ 紀錄層

        private static final class Record {
            final int type;
            final byte[] data;
            Record(int t, byte[] d) { type = t; data = d; }
        }

        private void writeRecord(int type, byte[] data) throws IOException {
            for (int off = 0; off < data.length || (off == 0 && data.length == 0); off += 16384) {
                int n = Math.min(16384, data.length - off);
                byte[] body;
                if (wGcm != null && type != 20) {
                    byte[] explicit = new byte[8];
                    Gcm.put64(explicit, 0, wSeq);
                    byte[] nonce = concat(wIv, explicit);
                    byte[] aad = aad(wSeq, type, n);
                    wSeq++;
                    byte[] ct;
                    try {
                        ct = wGcm.seal(nonce, aad, data, off, n);
                    } catch (GeneralSecurityException e) {
                        throw new IOException("Tls: " + e, e);
                    }
                    body = concat(explicit, ct);
                } else {
                    body = slice(data, off, n);
                }
                // 紀錄層版本：ClientHello 用 3,1 (相容舊伺服器的慣例)，之後 3,3
                byte[] h = {(byte) type, 3, (byte) (first ? 1 : 3), (byte) (body.length >>> 8), (byte) body.length};
                first = false;
                out.write(h);
                out.write(body);
                if (data.length == 0) break;
            }
        }

        private Record readRecord() throws IOException {
            int type = in.read();
            if (type < 0) throw new EOFException("Tls: connection closed");
            int major = in.readUnsignedByte();
            in.readUnsignedByte();
            int len = in.readUnsignedShort();
            if (major != 3 || len > 16384 + 2048) throw new IOException("Tls: bad record header");
            byte[] data = new byte[len];
            in.readFully(data);
            if (rEnc) {
                if (len < 8 + 16) throw new IOException("Tls: short record");
                byte[] nonce = concat(rIv, slice(data, 0, 8));
                byte[] aad = aad(rSeq, type, len - 8 - 16);
                rSeq++;
                try {
                    data = rGcm.open(nonce, aad, data, 8, len - 8);
                } catch (GeneralSecurityException e) {
                    throw new IOException("Tls: " + e.getMessage());
                }
            }
            if (type == 21) {
                if (data.length >= 2 && data[1] == 0) throw new EOFException("Tls: close_notify");
                throw new IOException("Tls: alert " + (data.length >= 2 ? (data[1] & 0xFF) : -1));
            }
            return new Record(type, data);
        }

        private static byte[] aad(long seq, int type, int len) {
            byte[] a = new byte[13];
            Gcm.put64(a, 0, seq);
            a[8] = (byte) type;
            a[9] = 3;
            a[10] = 3;
            a[11] = (byte) (len >>> 8);
            a[12] = (byte) len;
            return a;
        }

        // ------------------------------------------------------------ 應用資料 (HTTP)

        /** 送應用資料：一筆紀錄最多 16 KB (TLS 的上限)，太長就切開 (2026-12-01：記事多了以後上傳會被伺服器拒絕)。 */
        void write(byte[] data) throws IOException {
            final int max = 16384;
            if (data.length <= max) {
                writeRecord(23, data);
            } else {
                for (int i = 0; i < data.length; i += max) {
                    int n = Math.min(max, data.length - i);
                    byte[] part = new byte[n];
                    System.arraycopy(data, i, part, 0, n);
                    writeRecord(23, part);
                }
            }
            out.flush();
        }

        /** 這次回應有沒有收到任何資料 (留著的連線失效時，沒收到才可以重送)。 */
        boolean gotData;

        /**
         * 讀一個 HTTP 回應。2026-12-01：原本每收到一筆紀錄 (16 KB) 就把整個緩衝複製一次、從頭解析一次，
         * 1 MB 的測站清單要搬幾十 MB，在 4.1 上又慢又一直 GC；改成標頭只解析一次、本文只往後掃 (Http.Scan)。
         */
        Http readResponse() throws IOException {
            gotData = false;
            Http.Scan sc = new Http.Scan();
            while (true) {
                Record rec;
                try {
                    rec = readRecord();
                } catch (EOFException e) {
                    // 對方關線：Content-Length／chunked 已經收齊的話前面就回傳了，這裡只剩「讀到關線為止」的情況
                    if (gotData) {
                        Http r = sc.finish(true);
                        if (r != null) return r;
                    }
                    throw gotData ? new IOException("Tls: response cut short") : e;
                }
                if (rec.type == 22) continue;   // 例如 HelloRequest／NewSessionTicket：略過
                if (rec.type != 23) throw new IOException("Tls: unexpected record " + rec.type);
                gotData = true;
                if (sc.add(rec.data)) return sc.finish(false);
            }
        }

        // ------------------------------------------------------------ PRF (RFC 5246 5)

        private byte[] prf(byte[] secret, String label, byte[] seed, int n) throws GeneralSecurityException {
            byte[] s;
            try {
                s = concat(label.getBytes("US-ASCII"), seed);
            } catch (java.io.UnsupportedEncodingException e) {
                throw new GeneralSecurityException(e);
            }
            Mac mac = Mac.getInstance(macAlg);
            mac.init(new SecretKeySpec(secret, macAlg));
            byte[] outB = new byte[n];
            byte[] a = s;
            int pos = 0;
            while (pos < n) {
                a = mac.doFinal(a);
                mac.update(a);
                byte[] p = mac.doFinal(s);
                int k = Math.min(p.length, n - pos);
                System.arraycopy(p, 0, outB, pos, k);
                pos += k;
            }
            return outB;
        }
    }

    // ==================================================================== 主機名稱

    /** 比對憑證的 dNSName (沒有 SAN 才看 CN)。萬用字元只能是最左邊一整層，而且不比對 IP。 */
    static void checkHost(X509Certificate c, String host) throws IOException {
        String h = host.toLowerCase(Locale.US);
        if (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        ArrayList<String> names = new ArrayList<>();
        try {
            Collection<List<?>> san = c.getSubjectAlternativeNames();
            if (san != null) {
                for (List<?> e : san) {
                    if (e.size() >= 2 && e.get(0) instanceof Integer && (Integer) e.get(0) == 2 && e.get(1) instanceof String) {
                        names.add(((String) e.get(1)).toLowerCase(Locale.US));
                    }
                }
            }
        } catch (CertificateException ignored) {
        }
        if (names.isEmpty()) {
            String dn = c.getSubjectX500Principal().getName();
            for (String part : dn.split(",")) {
                part = part.trim();
                if (part.regionMatches(true, 0, "CN=", 0, 3)) names.add(part.substring(3).toLowerCase(Locale.US));
            }
        }
        for (String n : names) if (matches(n, h)) return;
        throw new IOException("Tls: certificate is not for " + host);
    }

    static boolean matches(String pattern, String host) {
        if (pattern.endsWith(".")) pattern = pattern.substring(0, pattern.length() - 1);
        if (!pattern.startsWith("*.")) return pattern.equals(host);
        if (isIp(host)) return false;
        String suffix = pattern.substring(1);                 // ".example.com"
        if (suffix.indexOf('.', 1) < 0) return false;          // 不接受 *.com
        if (!host.endsWith(suffix)) return false;
        String first = host.substring(0, host.length() - suffix.length());
        return first.length() > 0 && first.indexOf('.') < 0;
    }

    private static boolean isIp(String h) {
        return h.indexOf(':') >= 0 || h.matches("[0-9.]+");
    }

    // ==================================================================== HTTP 回應

    static final class Http {
        int code;
        String location;
        /** ETag 標頭 (記事同步用 If-None-Match，雲端沒變就回 304、不用傳內容)。 */
        String etag;
        byte[] body;
        /** 連線可以留給下一個請求 (HTTP/1.1、有長度或 chunked、對方沒說 Connection: close)。 */
        boolean keep;

        /**
         * 一邊收一邊看回應收齊了沒，不重複複製、不重複解析：標頭只解析一次；
         * Content-Length 只比長度；chunked 只往後跳過已經收齊的區塊。收齊後交給 parse() 解析一次。
         */
        static final class Scan {
            private byte[] b = new byte[64 * 1024];
            private int n, he = -1, chunkAt = -1;
            private long clen = -1;
            private boolean chunked, done, bodyless;

            /** 收到一段資料；回應收齊了回傳 true。 */
            boolean add(byte[] d) throws IOException {
                if (n + d.length > 32 * 1024 * 1024) throw new IOException("Tls: response too large");
                if (n + d.length > b.length) {
                    byte[] nb = new byte[Math.max(b.length * 2, n + d.length)];
                    System.arraycopy(b, 0, nb, 0, n);
                    b = nb;
                }
                int from = Math.max(0, n - 3);
                System.arraycopy(d, 0, b, n, d.length);
                n += d.length;
                if (he < 0) {
                    for (int i = from; i + 3 < n; i++) {
                        if (b[i] == '\r' && b[i + 1] == '\n' && b[i + 2] == '\r' && b[i + 3] == '\n') { he = i; break; }
                    }
                    if (he < 0) return false;
                    head();
                }
                if (done) return true;
                if (chunked) return chunks();
                if (clen >= 0) return n - (he + 4) >= clen;
                return bodyless;
            }

            private void head() throws IOException {
                String[] lines = new String(b, 0, he, "ISO-8859-1").split("\r\n");
                String[] st = lines[0].split(" ");
                int c = -1;
                if (st.length >= 2) try { c = Integer.parseInt(st[1]); } catch (NumberFormatException ignored) { }
                for (int i = 1; i < lines.length; i++) {
                    int k = lines[i].indexOf(':');
                    if (k <= 0) continue;
                    String name = lines[i].substring(0, k).trim().toLowerCase(Locale.US), v = lines[i].substring(k + 1).trim();
                    if (name.equals("content-length")) {
                        try { clen = Long.parseLong(v); } catch (NumberFormatException ignored) { }
                    } else if (name.equals("transfer-encoding")) chunked = v.toLowerCase(Locale.US).contains("chunked");
                }
                bodyless = c == 204 || c == 304 || (c >= 100 && c < 200);
                chunkAt = he + 4;
                if (c < 0) done = true;   // 狀態列不對：交給 parse() 丟例外
            }

            /** 從上次停下的區塊往後跳；最後的 0 長度區塊和結尾的空行都到了才算收齊 (和 dechunk 同一個判斷)。 */
            private boolean chunks() throws IOException {
                while (true) {
                    int le = -1;
                    for (int i = chunkAt; i + 1 < n; i++) if (b[i] == '\r' && b[i + 1] == '\n') { le = i; break; }
                    if (le < 0) return false;
                    String sz = new String(b, chunkAt, le - chunkAt, "ISO-8859-1");
                    int semi = sz.indexOf(';');
                    if (semi >= 0) sz = sz.substring(0, semi);
                    int k;
                    try { k = Integer.parseInt(sz.trim(), 16); } catch (NumberFormatException e) { throw new IOException("Tls: bad chunk"); }
                    int p = le + 2;
                    if (k == 0) {
                        for (int i = p; i + 1 < n; i++) if (b[i] == '\r' && b[i + 1] == '\n') return true;
                        return false;
                    }
                    if (n < p + k + 2) return false;
                    chunkAt = p + k + 2;
                }
            }

            /** 收齊 (或對方關線) 後解析一次；還不完整回傳 null。 */
            Http finish(boolean closed) throws IOException {
                byte[] all = b.length == n ? b : java.util.Arrays.copyOf(b, n);
                Http r = new Http();
                return r.parse(all, closed) ? r : null;
            }
        }

        /** 收齊了就填好欄位回傳 true。closed＝對方已關線 (沒有長度的回應讀到關線為止)。 */
        boolean parse(byte[] b, boolean closed) throws IOException {
            int he = indexOf(b, "\r\n\r\n".getBytes("ISO-8859-1"), 0);
            if (he < 0) {
                if (closed) throw new IOException("Tls: no HTTP header");
                return false;
            }
            String[] lines = new String(b, 0, he, "ISO-8859-1").split("\r\n");
            String[] st = lines[0].split(" ");
            if (st.length < 2 || !st[0].startsWith("HTTP/")) throw new IOException("Tls: bad status line");
            int c;
            try { c = Integer.parseInt(st[1]); } catch (NumberFormatException e) { throw new IOException("Tls: bad status"); }
            long clen = -1;
            boolean chunked = false, gzip = false, close = !st[0].equals("HTTP/1.1");
            String loc = null;
            for (int i = 1; i < lines.length; i++) {
                int k = lines[i].indexOf(':');
                if (k <= 0) continue;
                String name = lines[i].substring(0, k).trim().toLowerCase(Locale.US), v = lines[i].substring(k + 1).trim();
                if (name.equals("content-length")) {
                    try { clen = Long.parseLong(v); } catch (NumberFormatException ignored) { }
                } else if (name.equals("transfer-encoding")) chunked = v.toLowerCase(Locale.US).contains("chunked");
                else if (name.equals("content-encoding")) gzip = v.toLowerCase(Locale.US).contains("gzip");
                else if (name.equals("location")) loc = v;
                else if (name.equals("etag")) etag = v;
                else if (name.equals("connection") && v.toLowerCase(Locale.US).contains("close")) close = true;
            }
            boolean framed = true;
            int bs = he + 4;
            byte[] raw;
            if (chunked) {
                raw = dechunk(b, bs);
                if (raw == null) {
                    if (closed) throw new IOException("Tls: chunked body cut short");
                    return false;
                }
            } else if (clen >= 0) {
                if (b.length - bs < clen) {
                    if (closed) throw new IOException("Tls: body cut short");
                    return false;
                }
                raw = slice(b, bs, (int) clen);
            } else if (c == 204 || c == 304 || (c >= 100 && c < 200)) {
                raw = new byte[0];
            } else {
                if (!closed) return false;
                raw = slice(b, bs, b.length - bs);
                framed = false;
            }
            if (gzip && raw.length > 0) raw = gunzip(raw);
            code = c;
            location = loc;
            body = raw;
            keep = framed && !close && !closed;
            return true;
        }

        /** 完整收到最後的 0 長度區塊才回傳內容，否則 null。 */
        private static byte[] dechunk(byte[] b, int p) throws IOException {
            ByteArrayOutputStream o = new ByteArrayOutputStream(b.length);
            while (true) {
                int le = indexOf(b, new byte[]{'\r', '\n'}, p);
                if (le < 0) return null;
                String sz = new String(b, p, le - p, "ISO-8859-1");
                int semi = sz.indexOf(';');
                if (semi >= 0) sz = sz.substring(0, semi);
                int n;
                try { n = Integer.parseInt(sz.trim(), 16); } catch (NumberFormatException e) { throw new IOException("Tls: bad chunk"); }
                p = le + 2;
                if (n == 0) {
                    // 結尾 (可能有 trailer)：等到空行
                    return indexOf(b, new byte[]{'\r', '\n'}, p) < 0 ? null : o.toByteArray();
                }
                if (b.length < p + n + 2) return null;
                o.write(b, p, n);
                p += n + 2;
            }
        }

        private static byte[] gunzip(byte[] raw) throws IOException {
            GZIPInputStream g = new GZIPInputStream(new ByteArrayInputStream(raw));
            ByteArrayOutputStream o = new ByteArrayOutputStream(raw.length * 4);
            byte[] t = new byte[8192];
            int n;
            while ((n = g.read(t)) > 0) o.write(t, 0, n);
            g.close();
            return o.toByteArray();
        }
    }

    // ==================================================================== 小工具

    private static final class Reader {
        final byte[] b;
        int pos;
        Reader(byte[] b) { this.b = b; }
        int left() { return b.length - pos; }
        private void need(int n) throws IOException { if (n < 0 || pos + n > b.length) throw new IOException("Tls: truncated message"); }
        int u8() throws IOException { need(1); return b[pos++] & 0xFF; }
        int u16() throws IOException { need(2); int v = ((b[pos] & 0xFF) << 8) | (b[pos + 1] & 0xFF); pos += 2; return v; }
        int u24() throws IOException { need(3); int v = ((b[pos] & 0xFF) << 16) | ((b[pos + 1] & 0xFF) << 8) | (b[pos + 2] & 0xFF); pos += 3; return v; }
        byte[] bytes(int n) throws IOException { need(n); byte[] r = slice(b, pos, n); pos += n; return r; }
    }

    private static void u16(ByteArrayOutputStream o, int v) {
        o.write(v >>> 8);
        o.write(v);
    }

    static byte[] slice(byte[] b, int off, int n) {
        byte[] r = new byte[n];
        System.arraycopy(b, off, r, 0, n);
        return r;
    }

    static byte[] concat(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    private static byte[] unsigned(BigInteger v) {
        byte[] b = v.toByteArray();
        if (b.length > 1 && b[0] == 0) return slice(b, 1, b.length - 1);
        return b;
    }

    private static byte[] leftPad(byte[] b, int n) {
        if (b.length == n) return b;
        if (b.length > n) {   // 前面多出來的只能是 0
            for (int i = 0; i < b.length - n; i++) if (b[i] != 0) throw new IllegalStateException("too long");
            return slice(b, b.length - n, n);
        }
        byte[] r = new byte[n];
        System.arraycopy(b, 0, r, n - b.length, b.length);
        return r;
    }

    private static int indexOf(byte[] b, byte[] pat, int from) {
        outer:
        for (int i = Math.max(0, from); i <= b.length - pat.length; i++) {
            for (int j = 0; j < pat.length; j++) if (b[i + j] != pat[j]) continue outer;
            return i;
        }
        return -1;
    }

    // ==================================================================== 亂數

    /**
     * 直接讀 /dev/urandom 的 SecureRandom (同 Google 給 4.1～4.3 的 PRNGFixes 做法)。
     * 讀不到 (例如電腦上的 Windows) 才用系統預設的。
     */
    static final class Urandom extends SecureRandom {
        private static SecureRandom inst;

        static synchronized SecureRandom get() {
            if (inst == null) {
                if (new java.io.File("/dev/urandom").canRead()) inst = new Urandom();
                else inst = new SecureRandom();
            }
            return inst;
        }

        private Urandom() { super(new Spi(), null); }

        private static final class Spi extends SecureRandomSpi {
            private static final long serialVersionUID = 1L;

            @Override protected void engineSetSeed(byte[] seed) { }

            @Override protected synchronized void engineNextBytes(byte[] bytes) {
                FileInputStream f = null;
                try {
                    f = new FileInputStream("/dev/urandom");
                    new DataInputStream(f).readFully(bytes);
                } catch (IOException e) {
                    throw new SecurityException("/dev/urandom: " + e);
                } finally {
                    if (f != null) try { f.close(); } catch (IOException ignored) { }
                }
            }

            @Override protected byte[] engineGenerateSeed(int n) {
                byte[] b = new byte[n];
                engineNextBytes(b);
                return b;
            }
        }
    }
}
