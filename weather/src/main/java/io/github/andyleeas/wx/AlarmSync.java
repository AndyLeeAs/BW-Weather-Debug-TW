package io.github.andyleeas.wx;

import android.app.AlarmManager;
import android.app.IntentService;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;

/**
 * Android 4.1～4.4 的背景同步 (沒有 JobScheduler)。JobScheduler 幫我們做的三件事在這裡自己做：
 *
 *  1. 定時：AlarmManager。每小時用 setInexactRepeating (系統會和別的 App 的鬧鐘合併，省電)；
 *     降雨追蹤是 10～20 分鐘後的單次鬧鐘 (4.4 用 setWindow，4.1～4.3 用 set)。
 *     (12-01 一度改成 2 小時、20～30 分鐘，同一天使用者要改回來。)
 *  2. 醒著做完：鬧鐘只保證 onReceive 期間 CPU 醒著，所以這裡拿 PARTIAL_WAKE_LOCK (最多 2 分鐘)，
 *     交給 Worker (IntentService，一次一件、做完自己結束) 做完才放。
 *  3. 等網路：沒網路就記下「欠一次」(pendKind)，打開 NetReceiver (平常是關著的，不會每次換網路都被叫醒)，
 *     網路回來再補做。
 *  4. 重開機保留：鬧鐘重開機就沒了 (JobScheduler 的 setPersisted)，所以聽 BOOT_COMPLETED 重新排。
 *
 * 全部元件都在 :wx 行程 (manifest)。Android 5.0 以上不會用到這個類別。
 */
public final class AlarmSync extends BroadcastReceiver {
    static final String ACT = "io.github.andyleeas.wx.SYNC";
    private static final String EXTRA_KIND = "kind";
    private static final long WAKE_MAX = 2 * 60 * 1000L;
    private static PowerManager.WakeLock lock;
    private static int holders;

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(a) || "android.intent.action.MY_PACKAGE_REPLACED".equals(a)) {
            App.ensure(c);
            Prefs.put("castAt", 0L);       // 重開機鬧鐘都沒了
            ensurePeriodic(c);
            run(c, Jobs.SYNC);             // 開機後先同步一次 (沒網路就等網路)
            return;
        }
        run(c, i.getIntExtra(EXTRA_KIND, Jobs.SYNC));
    }

    /** 拿著 CPU 鎖把工作交給 Worker。可以從任何地方呼叫 (鬧鐘、syncNow、網路回來)。 */
    static void run(Context c, int kind) {
        acquire(c);
        try {
            c.startService(new Intent(c, Worker.class).putExtra(EXTRA_KIND, kind));
        } catch (Exception e) {
            release();
        }
    }

    private static PendingIntent pi(Context c, int kind, int flags) {
        Intent i = new Intent(c, AlarmSync.class).setAction(ACT).putExtra(EXTRA_KIND, kind);
        // 12+ 沒寫 IMMUTABLE／MUTABLE 就當掉 (平常只有 4.x 走這裡，5.0+ 也可能來清掉舊排程)
        if (android.os.Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(c, kind, i, flags);
    }

    private static AlarmManager am(Context c) { return (AlarmManager) c.getSystemService(Context.ALARM_SERVICE); }

    /** 每小時一次 (已經用同樣間隔排過就不動；間隔不同 (例如 12-01 那版的 2 小時) 會換掉)。 */
    static void ensurePeriodic(Context c) {
        boolean same = Prefs.lng("periodMs") == Jobs.PERIOD_MS;
        if (same && pi(c, Jobs.SYNC, PendingIntent.FLAG_NO_CREATE) != null) return;
        AlarmManager m = am(c);
        if (m == null) return;
        PendingIntent p = pi(c, Jobs.SYNC, PendingIntent.FLAG_UPDATE_CURRENT);
        m.cancel(p);
        m.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + Jobs.PERIOD_MS,
                Jobs.PERIOD_MS, p);
        Prefs.put("periodMs", Jobs.PERIOD_MS);
    }

    /**
     * 降雨追蹤：要追就排 10～20 分鐘後一次；不追就取消。
     * fromCast＝這次是追蹤工作自己在排下一次 (一定要重排)；否則已經排了就不動，免得一直往後延。
     */
    static void planNowcast(Context c, boolean track, boolean fromCast) {
        AlarmManager m = am(c);
        if (m == null) return;
        long now = System.currentTimeMillis();
        if (!track) {
            m.cancel(pi(c, Jobs.CAST, PendingIntent.FLAG_UPDATE_CURRENT));
            Prefs.put("castAt", 0L);
            return;
        }
        if (!fromCast && Prefs.lng("castAt") > now) return;
        long at = now + 10 * 60 * 1000L;
        PendingIntent p = pi(c, Jobs.CAST, PendingIntent.FLAG_UPDATE_CURRENT);
        if (Build.VERSION.SDK_INT >= 19) m.setWindow(AlarmManager.RTC_WAKEUP, at, 10 * 60 * 1000L, p);
        else m.set(AlarmManager.RTC_WAKEUP, at, p);
        Prefs.put("castAt", at + 10 * 60 * 1000L);
    }

    // ---------------------------------------------------------------- CPU 鎖 (同一個行程裡共用)

    private static synchronized void acquire(Context c) {
        if (lock == null) {
            PowerManager pm = (PowerManager) c.getApplicationContext().getSystemService(Context.POWER_SERVICE);
            if (pm == null) return;
            lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wx:sync");
            lock.setReferenceCounted(false);
        }
        holders++;
        lock.acquire(WAKE_MAX);   // 最多 2 分鐘，萬一卡住也會自己放掉
    }

    private static synchronized void release() {
        if (holders > 0) holders--;
        if (holders == 0 && lock != null && lock.isHeld()) {
            try { lock.release(); } catch (Exception ignored) { }
        }
    }

    static boolean online(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo n = cm == null ? null : cm.getActiveNetworkInfo();
            return n != null && n.isConnected();
        } catch (Exception e) {
            return true;   // 讀不到就當作有網路，讓同步自己失敗
        }
    }

    /** 打開／關掉「網路回來時叫我」。 */
    static void watchNet(Context c, boolean on) {
        try {
            c.getPackageManager().setComponentEnabledSetting(new ComponentName(c, NetReceiver.class),
                    on ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
        } catch (Exception ignored) {
        }
    }

    /** 一次做一件，做完自己結束。 */
    public static final class Worker extends IntentService {
        public Worker() { super("wx-sync"); }

        @Override
        protected void onHandleIntent(Intent i) {
            try {
                if (i == null) return;
                App.ensure(this);
                int kind = i.getIntExtra(EXTRA_KIND, Jobs.SYNC);
                if (!online(this)) {
                    // 欠一次：NOW 優先於其他 (使用者要的)；網路回來時補做
                    int old = Prefs.num("pendKind", 0);
                    if (old != Jobs.NOW) Prefs.put("pendKind", kind);
                    watchNet(this, true);
                    return;
                }
                Sync.run(this, kind);
            } finally {
                release();
            }
        }
    }

    /** 平常關著；有欠的同步時才打開，網路一回來就補做並把自己關掉。 */
    public static final class NetReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent i) {
            if (!online(c)) return;
            App.ensure(c);
            int kind = Prefs.num("pendKind", 0);
            Prefs.put("pendKind", 0);
            watchNet(c, false);
            if (kind != 0) run(c, kind);
        }
    }
}
