package io.github.andyleeas.wx;

import android.content.Context;

/**
 * 背景同步一次要做的事。原本寫在 SyncService (JobService) 裡，EVO 把它抽出來，
 * 讓 5.0 以上的 JobScheduler (SyncService) 和 4.x 的 AlarmManager (AlarmSync) 共用。
 * 在工作執行緒呼叫，會阻塞 (網路、定位最多 25 秒)。
 */
final class Sync {
    private Sync() {}

    static void run(Context c, int kind) {
        App.ensure(c);
        try {
            if (kind == Jobs.CAST || kind == Jobs.CAST2) {
                Wx w = Repo.current != null ? Repo.current : Repo.build();
                try { Nowcaster.run(w.lat, w.lon); } catch (Exception ignored) { } // 失敗就沿用上次結果
                w = Repo.build();
                Repo.post(w);
                Widget.update(c, w);
                Alerts.rain(c, w);
                Jobs.planNowcast(c, w, kind);
            } else {
                double[] loc = Prefs.bool("manual", false) ? null : Locator.blocking(c, 25000);
                if (loc != null) Locator.store(loc[0], loc[1]);
                Wx w = Repo.sync(kind == Jobs.NOW);
                if (Jobs.shouldTrack(w)) {
                    try { Nowcaster.run(w.lat, w.lon); w = Repo.build(); } catch (Exception ignored) { }
                }
                Repo.post(w);
                Widget.update(c, w);
                Alerts.all(c, w);
                Jobs.planNowcast(c, w);
            }
        } catch (Throwable ignored) {
        }
    }
}
