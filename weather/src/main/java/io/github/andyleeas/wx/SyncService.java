package io.github.andyleeas.wx;

import android.annotation.TargetApi;
import android.app.job.JobParameters;
import android.app.job.JobService;

/** 背景同步 (Android 5.0 以上，JobScheduler)。只在工作執行緒做事，做完立刻 jobFinished，不常駐。4.x 走 AlarmSync。 */
@TargetApi(21)
public final class SyncService extends JobService {
    @Override
    public boolean onStartJob(final JobParameters p) {
        final int kind = p.getExtras().getInt("kind", Jobs.SYNC);
        new Thread(new Runnable() {
            @Override public void run() {
                Sync.run(SyncService.this, kind);
                jobFinished(p, false);
            }
        }, "wx-sync").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) {
        return true; // 被系統中斷就之後再跑
    }
}
