package io.github.andyleeas.wx;

import java.security.GeneralSecurityException;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-GCM (NIST SP 800-38D)，給 Tls 用。
 *
 * 為什麼自己做：Android 4.1 雖然有 AES，但 GCM 要帶 AAD (額外驗證資料) 的 Cipher.updateAAD、GCMParameterSpec
 * 都是 API 19，TLS 的 GCM 一定要 AAD。所以只用 4.1 就有的 AES/ECB 做區塊加密，計數器模式和 GHASH 自己算。
 * 只支援 12 bytes 的 IV、16 bytes 的 tag (TLS 1.2 用的就是這個)。
 * 純 Java (只用 java.* / javax.*)，可以在電腦上測 (tools/TlsTest.java 會和 JDK 的 AES/GCM 對答案)。
 */
final class Gcm {
    private final Cipher ecb;
    private final long hHi, hLo;
    // GHASH 乘 H 用的 4-bit 查表 (Shoup)：M[i] = i * H，比逐位元快約 8 倍
    private final long[] mHi = new long[16], mLo = new long[16];
    private static final long[] R4 = {
            0x0000L, 0x1C20L, 0x3840L, 0x2460L, 0x7080L, 0x6CA0L, 0x48C0L, 0x54E0L,
            0xE100L, 0xFD20L, 0xD940L, 0xC560L, 0x9180L, 0x8DA0L, 0xA9C0L, 0xB5E0L};

    Gcm(byte[] key) throws GeneralSecurityException {
        ecb = Cipher.getInstance("AES/ECB/NoPadding");
        ecb.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"));
        byte[] h = ecb.doFinal(new byte[16]);
        hHi = be64(h, 0);
        hLo = be64(h, 8);
        // 建表：M[8] = H，M[4] = H·x，M[2] = H·x²，M[1] = H·x³；其他是 XOR 組合
        long vh = hHi, vl = hLo;
        mHi[8] = vh; mLo[8] = vl;
        for (int i = 4; i > 0; i >>= 1) {
            boolean lsb = (vl & 1) != 0;
            vl = (vl >>> 1) | (vh << 63);
            vh >>>= 1;
            if (lsb) vh ^= 0xE100000000000000L;
            mHi[i] = vh; mLo[i] = vl;
        }
        for (int i = 2; i < 16; i <<= 1) {
            for (int j = 1; j < i; j++) {
                mHi[i + j] = mHi[i] ^ mHi[j];
                mLo[i + j] = mLo[i] ^ mLo[j];
            }
        }
    }

    /** 加密：回傳 密文 || tag (16 bytes)。 */
    byte[] seal(byte[] iv, byte[] aad, byte[] in, int off, int len) throws GeneralSecurityException {
        byte[] out = new byte[len + 16];
        ctr(iv, in, off, len, out, 0);
        byte[] tag = tag(iv, aad, out, 0, len);
        System.arraycopy(tag, 0, out, len, 16);
        return out;
    }

    /** 解密並驗證 tag；in[off..off+len) 是 密文 || tag。驗證失敗丟例外。 */
    byte[] open(byte[] iv, byte[] aad, byte[] in, int off, int len) throws GeneralSecurityException {
        if (len < 16) throw new GeneralSecurityException("GCM: too short");
        int n = len - 16;
        byte[] tag = tag(iv, aad, in, off, n);
        int d = 0;
        for (int i = 0; i < 16; i++) d |= tag[i] ^ in[off + n + i];   // 固定時間比較
        if (d != 0) throw new GeneralSecurityException("GCM: bad tag");
        byte[] out = new byte[n];
        ctr(iv, in, off, n, out, 0);
        return out;
    }

    // ---------------------------------------------------------------- 計數器模式

    /** 從 inc32(J0) 開始 (J0 = IV || 0x00000001)，一次算一批計數器區塊，減少 JNI 呼叫。 */
    private void ctr(byte[] iv, byte[] in, int off, int len, byte[] out, int outOff) throws GeneralSecurityException {
        final int batch = 256;   // 一次 4 KB
        byte[] blocks = new byte[Math.min(batch, (len + 15) / 16) * 16];
        int ctr = 2;
        int done = 0;
        while (done < len) {
            int nb = Math.min(batch, (len - done + 15) / 16);
            for (int b = 0; b < nb; b++) {
                int p = b * 16;
                System.arraycopy(iv, 0, blocks, p, 12);
                int c = ctr + b;
                blocks[p + 12] = (byte) (c >>> 24);
                blocks[p + 13] = (byte) (c >>> 16);
                blocks[p + 14] = (byte) (c >>> 8);
                blocks[p + 15] = (byte) c;
            }
            byte[] ks = ecb.doFinal(blocks, 0, nb * 16);
            int m = Math.min(nb * 16, len - done);
            for (int i = 0; i < m; i++) out[outOff + done + i] = (byte) (in[off + done + i] ^ ks[i]);
            done += m;
            ctr += nb;
        }
    }

    // ---------------------------------------------------------------- GHASH

    private byte[] tag(byte[] iv, byte[] aad, byte[] c, int off, int len) throws GeneralSecurityException {
        long[] x = new long[2];
        absorb(x, aad, 0, aad.length);
        absorb(x, c, off, len);
        x[0] ^= (long) aad.length * 8;
        x[1] ^= (long) len * 8;
        mul(x);
        byte[] j0 = new byte[16];
        System.arraycopy(iv, 0, j0, 0, 12);
        j0[15] = 1;
        byte[] e = ecb.doFinal(j0);
        byte[] t = new byte[16];
        put64(t, 0, x[0] ^ be64(e, 0));
        put64(t, 8, x[1] ^ be64(e, 8));
        return t;
    }

    /** X = (X ⊕ 區塊) · H，最後不足 16 bytes 的補 0。 */
    private void absorb(long[] x, byte[] a, int off, int len) {
        int i = 0;
        for (; i + 16 <= len; i += 16) {
            x[0] ^= be64(a, off + i);
            x[1] ^= be64(a, off + i + 8);
            mul(x);
        }
        if (i < len) {
            byte[] last = new byte[16];
            System.arraycopy(a, off + i, last, 0, len - i);
            x[0] ^= be64(last, 0);
            x[1] ^= be64(last, 8);
            mul(x);
        }
    }

    /** x = x · H (GF(2^128)，GCM 的位元順序)，4-bit 查表。 */
    private void mul(long[] x) {
        long zh = 0, zl = 0;
        long a = x[0], b = x[1];
        // 從最後一個 nibble 往前 (位元順序：bit 0 是最高位)
        for (int i = 31; i >= 0; i--) {
            int nib = (int) ((i >= 16 ? (b >>> ((31 - i) * 4)) : (a >>> ((15 - i) * 4))) & 0xF);
            if (i != 31) {
                // Z = Z · x^4
                int rem = (int) (zl & 0xF);
                zl = (zl >>> 4) | (zh << 60);
                zh = (zh >>> 4) ^ (R4[rem] << 48);
            }
            zh ^= mHi[nib];
            zl ^= mLo[nib];
        }
        x[0] = zh;
        x[1] = zl;
    }

    static long be64(byte[] b, int o) {
        return ((long) (b[o] & 0xFF) << 56) | ((long) (b[o + 1] & 0xFF) << 48) | ((long) (b[o + 2] & 0xFF) << 40)
                | ((long) (b[o + 3] & 0xFF) << 32) | ((long) (b[o + 4] & 0xFF) << 24) | ((long) (b[o + 5] & 0xFF) << 16)
                | ((long) (b[o + 6] & 0xFF) << 8) | (b[o + 7] & 0xFF);
    }

    static void put64(byte[] b, int o, long v) {
        for (int i = 7; i >= 0; i--) {
            b[o + i] = (byte) v;
            v >>>= 8;
        }
    }
}
