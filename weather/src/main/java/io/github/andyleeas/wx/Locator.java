package io.github.andyleeas.wx;

import android.Manifest;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 低耗電定位（標準 5）：
 * - 平常只用基地台／Wi-Fi（NETWORK_PROVIDER）做單次定位。
 * - EVO 2026-12-01 (使用者在淡水，畫面還是新莊)：前景時網路定位關著、沒有結果或 8 秒內沒回來，
 *   才開一次 GPS (最多 30 秒，拿到就關)；背景同步永遠不開 GPS。
 *   「已知位置」前景只接受 2 分鐘內的 (原本 30 分鐘：搭車半小時，拿到的還是出發地)。
 * - 註冊 PASSIVE_PROVIDER + PendingIntent：借用其他 App 的定位結果，移動超過 2 km 才喚醒同步，
 *   這是 Android 上最接近 iOS「顯著位置變更」的做法，而且不需要 Google Play 服務。
 */
final class Locator {
    interface Cb { void onLocation(double lat, double lon); void onFail(); }

    static final float MOVE_KM = 2f;

    private Locator() {}

    static boolean hasPermission(Context c) {
        if (Build.VERSION.SDK_INT < 23) return true;
        return c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean hasFine(Context c) {
        return Build.VERSION.SDK_INT < 23
                || c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /** 記下位置；移動超過門檻時回傳 true。 */
    static boolean store(double lat, double lon) {
        // 「目前位置」那一頁的座標永遠記著，手動地點時也更新，切回來時馬上能用
        Prefs.put("autoLat", lat);
        Prefs.put("autoLon", lon);
        if (Prefs.bool("manual", false)) return false; // 手動地點：定位結果一律不覆蓋
        double ol = Prefs.dbl("lat", Double.NaN), oo = Prefs.dbl("lon", Double.NaN);
        boolean moved = Double.isNaN(ol) || Geo.km(lat, lon, ol, oo) > MOVE_KM || Prefs.lng("locAt") == 0;
        // EVO：只有真的移動 (2 km) 才換座標。原本 0.3 km 就換，定位飄一下就跨到另一個約 1 km 的快取格子 (Repo.dir)，
        // 那一格沒有快取，所有來源都重抓 (2026-12-01 使用者要減少自動更新)
        if (moved) {
            Prefs.put("lat", lat);
            Prefs.put("lon", lon);
        }
        Prefs.put("locAt", System.currentTimeMillis());
        return moved;
    }

    /** 最近 30 分鐘內任何來源的已知位置（不耗電）。 */
    @SuppressWarnings("MissingPermission")
    static Location recent(Context c, long maxAgeMs) {
        if (!hasPermission(c)) return null;
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return null;
        Location best = null;
        try {
            for (String p : lm.getProviders(false)) {
                if (LocationManager.PASSIVE_PROVIDER.equals(p) && !hasFine(c)) continue;
                if (LocationManager.GPS_PROVIDER.equals(p) && !hasFine(c)) continue;
                Location l = lm.getLastKnownLocation(p); // 讀取別人留下的結果，不會啟動 GPS
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            }
        } catch (Exception ignored) {
        }
        if (best != null && System.currentTimeMillis() - best.getTime() < maxAgeMs) return best;
        return null;
    }

    /** 前景：2 分鐘內的已知位置，沒有就網路定位，不行再 GPS。 */
    static void request(Context c, Cb cb) { request(c, 2 * 60 * 1000L, true, cb); }

    /**
     * 先用 maxAge 內的已知位置；沒有就做一次網路定位。allowGps：網路定位關著、失敗或 8 秒沒回來就改開 GPS
     * (只在前景)。總共最多 30 秒。
     */
    @SuppressWarnings("MissingPermission")
    static void request(final Context c, long maxAge, final boolean allowGps, final Cb cb) {
        if (!hasPermission(c)) { cb.onFail(); return; }
        Location r = recent(c, maxAge);
        if (r != null) { cb.onLocation(r.getLatitude(), r.getLongitude()); return; }
        final LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) { cb.onFail(); return; }
        boolean net = false, gps = false;
        try { net = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER); } catch (Exception ignored) { }
        try { gps = allowGps && hasFine(c) && lm.isProviderEnabled(LocationManager.GPS_PROVIDER); } catch (Exception ignored) { }
        if (!net && !gps) { cb.onFail(); return; }
        final Handler h = new Handler(Looper.getMainLooper());
        final boolean[] done = {false}, gpsOn = {false};
        final LocationListener ll = new LocationListener() {
            @Override public void onLocationChanged(Location l) {
                if (done[0]) return;
                done[0] = true;
                h.removeCallbacksAndMessages(null);
                try { lm.removeUpdates(this); } catch (Exception ignored) { }   // 另一個來源 (GPS) 也一起關掉
                cb.onLocation(l.getLatitude(), l.getLongitude());
            }
            @Override public void onStatusChanged(String p, int s, Bundle b) {}
            @Override public void onProviderEnabled(String p) {}
            @Override public void onProviderDisabled(String p) {}
        };
        final Runnable startGps = new Runnable() {
            @Override public void run() {
                if (done[0] || gpsOn[0]) return;
                gpsOn[0] = true;
                try { lm.requestSingleUpdate(LocationManager.GPS_PROVIDER, ll, Looper.getMainLooper()); } catch (Exception ignored) { }
            }
        };
        boolean netStarted = false;
        if (net) {
            try {
                lm.requestSingleUpdate(LocationManager.NETWORK_PROVIDER, ll, Looper.getMainLooper());
                netStarted = true;
            } catch (Exception ignored) {
            }
        }
        if (gps) {
            if (netStarted) h.postDelayed(startGps, 8000); else startGps.run();
        } else if (!netStarted) {
            cb.onFail();
            return;
        }
        h.postDelayed(new Runnable() {
            @Override public void run() {
                if (done[0]) return;
                done[0] = true;
                h.removeCallbacksAndMessages(null);
                try { lm.removeUpdates(ll); } catch (Exception ignored) { }
                cb.onFail();
            }
        }, gps ? 30000 : 20000);
    }

    /** 背景工作執行緒用：等待前景版 request() 的結果。 */
    static double[] blocking(final Context c, long timeoutMs) {
        final double[] out = {Double.NaN, Double.NaN};
        final CountDownLatch latch = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                request(c, 10 * 60 * 1000L, false, new Cb() {   // 背景：不開 GPS
                    @Override public void onLocation(double lat, double lon) { out[0] = lat; out[1] = lon; latch.countDown(); }
                    @Override public void onFail() { latch.countDown(); }
                });
            }
        });
        try { latch.await(timeoutMs, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) { }
        return Double.isNaN(out[0]) ? null : out;
    }

    /** 被動定位：其他 App 定位時順便通知我們（最快 10 分鐘一次、移動 2 km 以上）。 */
    @SuppressWarnings("MissingPermission")
    static void registerPassive(Context c) {
        if (!hasFine(c)) return;
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return;
        try {
            Intent i = new Intent(c, LocReceiver.class);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? 0x02000000 /* FLAG_MUTABLE */ : 0);
            PendingIntent pi = PendingIntent.getBroadcast(c, 7, i, flags);
            lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 10 * 60 * 1000L, MOVE_KM * 1000f, pi);
        } catch (Exception ignored) {
        }
    }
}
