package io.github.andyleeas.wx;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.location.LocationManager;

/** 被動定位結果：移動超過 2 km 才排一次同步，其餘直接忽略。 */
public final class LocReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        Location l = i.getParcelableExtra(LocationManager.KEY_LOCATION_CHANGED);
        if (l == null) return;
        Prefs.init(c);
        if (Locator.store(l.getLatitude(), l.getLongitude())) Jobs.syncNow(c);
    }
}
