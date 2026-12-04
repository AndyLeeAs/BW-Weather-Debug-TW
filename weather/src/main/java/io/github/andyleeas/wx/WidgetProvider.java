package io.github.andyleeas.wx;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.os.Bundle;

public final class WidgetProvider extends AppWidgetProvider {
    @Override
    public void onUpdate(final Context c, final AppWidgetManager m, final int[] ids) {
        Prefs.init(c);
        Jobs.ensurePeriodic(c);
        render(c, m, ids);
    }

    /** 使用者拖拉改變大小：換成適合的版型（Android 11 以前靠這個回呼）。 */
    @Override
    public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle o) {
        Prefs.init(c);
        render(c, m, new int[]{id});
    }

    private void render(final Context c, final AppWidgetManager m, final int[] ids) {
        final PendingResult pr = goAsync();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Wx w = Repo.current != null ? Repo.current : Repo.build();
                    for (int id : ids) m.updateAppWidget(id, Widget.forId(c, m, id, w));
                    if (!w.hasData()) Jobs.syncNow(c);
                } catch (Exception ignored) {
                }
                pr.finish();
            }
        }).start();
    }
}
