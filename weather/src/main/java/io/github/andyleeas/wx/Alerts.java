package io.github.andyleeas.wx;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.HashSet;

/**
 * 事件驅動的克制推播（標準 4）。只有三種：
 * 1. 10–60 分鐘內所在位置將開始下雨（雷達外推），或氣象署 1 小時降水預報附近 ≥ 1 mm；90 分鐘內不重複。
 * 2. 24 小時劇烈溫差：明天最高溫比今天低 ≥ 8°C、明晨最低溫比今晨低 ≥ 6°C，或明天回暖 ≥ 8°C。
 *    依據：國健署把單日 6–8°C 的降溫稱為「驟降」並發布保暖提醒。一天最多一則，只在 07–21 時發。
 * 3. 氣象署對所在縣市發布的新特報（同一則只通知一次）。
 * 沒有每日例行通知。
 */
final class Alerts {
    static final int ID_RAIN = 1, ID_TEMP = 2, ID_WARN = 10;
    static final float DROP_MAX = 8f, DROP_MIN = 6f, RISE_MAX = 8f;
    private static final String CH = "events";

    private Alerts() {}

    static void all(Context c, Wx w) {
        rain(c, w);
        temp(c, w);
        warn(c, w);
    }

    static void rain(Context c, Wx w) {
        if (!Prefs.alertRain() || !w.ncValid()) return;
        Radar.Nowcast nc = w.nc;
        int h = Fmt.hour(Fmt.nowSec());
        if (h < 6 || h >= 23) return;
        boolean byQpf = w.qpfRain();   // 外推沒說，但氣象署 1 小時降水預報說會下
        if (nc.now || (!byQpf && (nc.startMin < 10 || nc.startMin > 60))) return;
        long now = System.currentTimeMillis();
        if (now - Prefs.lng("nRain") < 90 * 60 * 1000L) return;
        Prefs.put("nRain", now);
        float mm = byQpf ? nc.qpf : nc.mmh;
        String tag = Fmt.rainTag(mm);
        String title = byQpf ? L.p("Rain likely within 1 hr", "1 小時內可能下雨")
                : L.p("Rain in " + nc.startMin + " min", nc.startMin + " 分鐘後下雨");
        String body = byQpf ? (tag.length() > 0 ? tag + " · " : "") + L.p("about " + Fmt.one(mm) + " mm in the next hour", "未來 1 小時約 " + Fmt.one(mm) + " mm")
                : (tag.length() > 0 ? tag + L.p(" · about ", " · 約 ") + Fmt.one(nc.mmh) + " mm/h" : L.p("Radar ", "雷達 ") + Fmt.hm(nc.base));
        show(c, ID_RAIN, title, body);
    }

    static void temp(Context c, Wx w) {
        if (!Prefs.alertTemp() || w.dMax.length < 2) return;
        long now = Fmt.nowSec();
        int h = Fmt.hour(now);
        if (h < 7 || h >= 21) return;
        long today = Fmt.epochDay(now);
        if (Prefs.lng("nTempDay") == today) return;
        float mx0 = w.dMax[0], mx1 = w.dMax[1], mn0 = w.dMin[0], mn1 = w.dMin[1];
        String title = null, body = null;
        if (!Float.isNaN(mx0) && !Float.isNaN(mx1) && mx0 - mx1 >= DROP_MAX) {
            title = L.p("Tomorrow " + Math.round(mx0 - mx1) + "°C colder", "明天降溫 " + Math.round(mx0 - mx1) + "°C");
            body = L.p("High ", "高溫 ") + Fmt.deg(mx0) + " → " + Fmt.deg(mx1);
        } else if (!Float.isNaN(mn0) && !Float.isNaN(mn1) && mn0 - mn1 >= DROP_MIN) {
            title = L.p("Tomorrow morning " + Math.round(mn0 - mn1) + "°C colder", "明天早上降溫 " + Math.round(mn0 - mn1) + "°C");
            body = L.p("Low ", "低溫 ") + Fmt.deg(mn0) + " → " + Fmt.deg(mn1);
        } else if (!Float.isNaN(mx0) && !Float.isNaN(mx1) && mx1 - mx0 >= RISE_MAX) {
            title = L.p("Tomorrow " + Math.round(mx1 - mx0) + "°C warmer", "明天升溫 " + Math.round(mx1 - mx0) + "°C");
            body = L.p("High ", "高溫 ") + Fmt.deg(mx0) + " → " + Fmt.deg(mx1);
        }
        if (title == null) return;
        Prefs.put("nTempDay", today);
        show(c, ID_TEMP, title, body);
    }

    static void warn(Context c, Wx w) {
        if (!w.warnChecked) return;
        String old = Prefs.str("nWarn");
        HashSet<String> seen = new HashSet<>();
        if (old != null) for (String s : old.split("\n")) if (s.length() > 0) seen.add(s);
        StringBuilder keep = new StringBuilder();
        int n = 0;
        for (Cwa.Warn x : w.warns) {
            String k = x.key();
            keep.append(k).append('\n');
            if (seen.contains(k) || !Prefs.alertWarn()) continue;
            String body = (w.county == null ? "" : w.county) + (x.end > 0 ? (w.county == null ? "" : " · ") + L.p("until ", "至 ") + Fmt.md(x.end) + " " + Fmt.hm(x.end) : "");
            show(c, ID_WARN + (n++), x.title(), body);
        }
        // 只保留目前仍有效的，之後同類特報再發布時會再通知
        Prefs.put("nWarn", keep.toString());
    }

    private static void show(Context c, int id, String title, String body) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            if (nm.getNotificationChannel(CH) == null) {
                nm.createNotificationChannel(new NotificationChannel(CH, L.p("Weather events", "天氣事件"), NotificationManager.IMPORTANCE_DEFAULT));
            }
            b = new Notification.Builder(c, CH);
        } else {
            b = new Notification.Builder(c);
            b.setPriority(Notification.PRIORITY_DEFAULT);
        }
        Intent i = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        b.setSmallIcon(R.drawable.wx_ic_stat)
                .setContentTitle(title)
                .setContentText(body)
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c, id, i, flags));
        if (Build.VERSION.SDK_INT >= 21) {
            b.setColor(0xFF000000)
                    .setCategory(Notification.CATEGORY_EVENT)
                    .setVisibility(Notification.VISIBILITY_PUBLIC);
        }
        // 4.1 的通知是小字一行；內文長 (特報) 時用 BigTextStyle (API 16) 才看得完整
        b.setStyle(new Notification.BigTextStyle().bigText(body));
        try { nm.notify(id, b.build()); } catch (Exception ignored) { }
    }
}
