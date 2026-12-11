package io.github.andyleeas.wx;

import android.annotation.TargetApi;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.os.Build;
import android.os.PersistableBundle;

/**
 * 背景工作排程：
 * - SYNC：每小時一次 (EVO 12-01 改過 2 小時，同一天使用者要改回來)。打開天氣時超過 30 分鐘會再更新。
 * - NOW：移動超過 2 km 或使用者要求時立即同步一次。
 * - CAST：降雨追蹤，只有「這 3 小時降雨機率 ≥ 30%」或「60 km 內已有雨區」時才跑，每 10～20 分鐘 (12-01 改過 20～30，又改回來)。
 *
 * Android 5.0 以上用 JobScheduler (同 BS)：系統會把工作合併到網路已開啟的時段執行。
 * Android 4.1～4.4 沒有 JobScheduler，改用 AlarmManager (見 AlarmSync)，對外的呼叫方式不變。
 */
final class Jobs {
    static final int SYNC = 1, NOW = 2, CAST = 3, CAST2 = 4;
    static final long PERIOD_MS = 60 * 60 * 1000L;

    private Jobs() {}

    static void ensurePeriodic(Context c) {
        if (Build.VERSION.SDK_INT >= 21) L.ensurePeriodic(c); else AlarmSync.ensurePeriodic(c);
    }

    static void syncNow(Context c) {
        if (Build.VERSION.SDK_INT >= 21) L.syncNow(c); else AlarmSync.run(c, NOW);
    }

    static void planNowcast(Context c, Wx w) { planNowcast(c, w, 0); }

    /** 依最新資料決定要不要繼續追蹤降雨。runningId＝正在執行的追蹤工作 (沒有就是 0)。 */
    static void planNowcast(Context c, Wx w, int runningId) {
        if (Build.VERSION.SDK_INT >= 21) L.planNowcast(c, w, runningId);
        else AlarmSync.planNowcast(c, shouldTrack(w), runningId != 0);
    }

    static boolean shouldTrack(Wx w) {
        if (!Prefs.alertRain() || w == null) return false;
        int h = Fmt.hour(Fmt.nowSec());
        if (h < 6 || h >= 23) return false; // 深夜不追蹤、不推播
        if (!Float.isNaN(w.popNow) && w.popNow >= 30) return true;
        if (!Float.isNaN(w.mm3h) && w.mm3h >= 0.5f) return true;
        return w.ncValid() && (w.nc.echoNear || w.nc.now || w.nc.startMin > 0
                || (!Float.isNaN(w.nc.qpf) && w.nc.qpf >= 0.5f));
    }

    /** JobScheduler 版 (Android 5.0+)，內容同 BS。 */
    @TargetApi(21)
    private static final class L {
        private static JobScheduler js(Context c) { return (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE); }

        private static JobInfo.Builder base(Context c, int id) {
            PersistableBundle b = new PersistableBundle();
            b.putInt("kind", id);
            return new JobInfo.Builder(id, new ComponentName(c, SyncService.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setExtras(b);
        }

        static void ensurePeriodic(Context c) {
            JobScheduler s = js(c);
            if (s == null) return;
            for (JobInfo j : s.getAllPendingJobs()) if (j.getId() == SYNC && j.getIntervalMillis() == PERIOD_MS) return;
            try {
                s.schedule(base(c, SYNC).setPeriodic(PERIOD_MS).setPersisted(true).build());
            } catch (Exception ignored) {
            }
        }

        static void syncNow(Context c) {
            JobScheduler s = js(c);
            if (s == null) return;
            try {
                s.schedule(base(c, NOW).setOverrideDeadline(60 * 1000L).build());
            } catch (Exception ignored) {
            }
        }

        /** 追蹤工作輪流用兩個 ID：正在執行的工作若用同一個 ID 重新排程，系統會先把它停掉。 */
        static void planNowcast(Context c, Wx w, int runningId) {
            JobScheduler s = js(c);
            if (s == null) return;
            if (!shouldTrack(w)) {
                if (runningId != CAST) s.cancel(CAST);
                if (runningId != CAST2) s.cancel(CAST2);
                return;
            }
            for (JobInfo j : s.getAllPendingJobs()) {
                int id = j.getId();
                if ((id == CAST || id == CAST2) && id != runningId) return;
            }
            int next = runningId == CAST ? CAST2 : CAST;
            try {
                s.schedule(base(c, next).setMinimumLatency(10 * 60 * 1000L).setOverrideDeadline(20 * 60 * 1000L).build());
            } catch (Exception ignored) {
            }
        }
    }
}
