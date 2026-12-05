package io.github.andyleeas.wx;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 設定：左上返回、兩個金鑰、三個推播開關（黑白滑動開關＋一行說明）、儲存。所有詳細解釋集中在最下面可收折的「說明」，
 * 其餘畫面一律不放說明文字。
 */
public final class SettingsActivity extends BaseActivity {
    private EditText cwa, moenv;
    private final boolean[] on = new boolean[3];
    private final BwSwitch[] toggles = new BwSwitch[3];
    private static final String[] TOGGLE_KEYS = {"aRain", "aTemp", "aWarn"};
    private static final String[] TOGGLE_TEXT = {"Rain soon", "Big temperature change", "Official alerts"};
    private static final String[] TOGGLE_SUB = {"Rain expected within 30–60 min", "Tomorrow 8°C colder or warmer", "New alert issued for your county"};

    private static final String HELP =
            "CWA API key\n"
            + "Sign up at opendata.cwa.gov.tw and copy the key from your member page (free). With a key, current readings come "
            + "from the nearest CWA station (mountain stations with a big height difference are skipped), forecasts use the township "
            + "forecast, and you get official alerts. Without a key everything comes from the Open-Meteo global model, "
            + "and sources on screen say \"model\".\n\n"
            + "MOENV API key\n"
            + "Apply at data.moenv.gov.tw. With a key, AQI comes from the nearest national air quality station; without it, "
            + "from the Open-Meteo CAMS model (US AQI).\n\n"
            + "Notifications\n"
            + "Only when something happens. No daily routine notifications.\n"
            + "· Rain soon: radar extrapolation says rain will start at your location within 30–60 min. Radar is only checked "
            + "every 10 min between 06–23, and only when the chance of rain for these 3 hours is ≥ 30% or rain is within 60 km; "
            + "no repeat within 90 min. Afternoon storms often form on the spot, so some can be missed.\n"
            + "· Big temperature change: tomorrow's high is ≥ 8°C lower than today's, tomorrow morning's low is ≥ 6°C lower, "
            + "or tomorrow is ≥ 8°C warmer. At most once a day, 07–21.\n"
            + "· Official alerts: a new CWA alert for your county. Each alert only once (needs a CWA key).\n\n"
            + "Screen\n"
            + "· Chance of rain is the CWA 3-hour period; mm/h is the Open-Meteo model estimate (CWA has no hourly amount "
            + "for a single point). Looking at both tells drizzle from downpour.\n"
            + "· Highlighted: dew point ≥ 20°C (muggy), gust ≥ force 6, AQI > 100, UV ≥ 8.\n"
            + "· Tap any of the four tiles (dew point, gust, AQI, UV) for a 24-hour chart, details and the scale.\n"
            + "· 7 days: % next to the drop is the chance of rain; the gray bar is this week's low to high, the white part is "
            + "that day's low to high, and the dot on today's bar is the current temperature.\n"
            + "· \"No rain within 1 hr · rain 59 km SW\": the nearest place on radar where it is raining (≥ 20 dBZ), and its direction.\n"
            + "· Whiter radar means heavier rain. Dashed circles are 20 km and 60 km. Tap the map to replay.\n"
            + "· Tap the place name to change places, tap the update time to refresh.\n\n"
            + "Battery\n"
            + "Location uses cell / Wi-Fi and passive location only, never GPS, and only refreshes after moving 2 km. "
            + "Background sync runs once an hour. With the radar section closed, only the last 2 frames are fetched for rain extrapolation.\n\n"
            + "Data\n"
            + "© Central Weather Administration   © Ministry of Environment   © Open-Meteo   © RainViewer   Maps and place names © OpenStreetMap © CARTO";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.theme(this);   // EVO 目前固定深色 (保留呼叫，之後加淺色時用)
        ScrollView sv = new ScrollView(this);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.setBackgroundColor(Ui.BLACK);
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(0, Ui.dp(4), 0, Ui.dp(40));
        sv.addView(outer);
        outer.addView(pageHeader("Settings"));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(20), 0, Ui.dp(20), 0);
        outer.addView(col);

        label(col, "CWA API key");
        cwa = field(col, Prefs.cwaKey(), "");
        label(col, "MOENV API key (optional)");
        moenv = field(col, Prefs.moenvKey(), "");

        label(col, "Notifications");
        for (int i = 0; i < 3; i++) {
            on[i] = Prefs.bool(TOGGLE_KEYS[i], true);
            final int k = i;
            if (i > 0) col.addView(divider());
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, Ui.dp(14), 0, Ui.dp(14));
            LinearLayout tc = new LinearLayout(this);
            tc.setOrientation(LinearLayout.VERTICAL);
            final TextView name = Ui.tv(this, 16, Ui.WHITE, Ui.regular);
            name.setText(TOGGLE_TEXT[i]);
            tc.addView(name);
            TextView sub = Ui.tv(this, 12, Ui.TER, Ui.regular);
            sub.setText(TOGGLE_SUB[i]);
            sub.setPadding(0, Ui.dp(5), 0, 0);
            tc.addView(sub);
            r.addView(tc, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            final BwSwitch sw = new BwSwitch(this, on[i]);
            toggles[i] = sw;
            r.addView(sw);
            name.setTextColor(on[i] ? Ui.WHITE : Ui.SEC);
            r.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    on[k] = !on[k];
                    sw.set(on[k], true);
                    name.setTextColor(on[k] ? Ui.WHITE : Ui.SEC);
                }
            });
            col.addView(r);
        }

        // 12-05 夜 使用者：主頁 (EVO 桌面) 天氣超過多久沒更新就顯示三角形，門檻可以調。點一下換下一個，馬上生效
        // 只有 EVO 桌面 (天氣和桌面同一個 App) 才有這一項；單獨版天氣 (BW Weather 等) 沒有主頁天氣區
        if ("io.github.andyleeas.evo".equals(getPackageName())) {
            label(col, "Home screen");
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, Ui.dp(14), 0, Ui.dp(14));
            LinearLayout tc = new LinearLayout(this);
            tc.setOrientation(LinearLayout.VERTICAL);
            TextView name = Ui.tv(this, 16, Ui.WHITE, Ui.regular);
            name.setText("Outdated after");
            tc.addView(name);
            TextView sub = Ui.tv(this, 12, Ui.TER, Ui.regular);
            sub.setText("Show a warning sign on the home screen weather when it hasn't updated for this long");
            sub.setPadding(0, Ui.dp(5), Ui.dp(12), 0);
            tc.addView(sub);
            r.addView(tc, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            final TextView val = Ui.tv(this, 16, Ui.SEC, Ui.regular);
            val.setText(staleText(Prefs.num("staleMin", 120)));
            r.addView(val);
            r.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int cur = Prefs.num("staleMin", 120), next = STALE[0];
                    for (int i = 0; i < STALE.length; i++) if (STALE[i] == cur) next = STALE[(i + 1) % STALE.length];
                    Prefs.put("staleMin", next);
                    val.setText(staleText(next));
                    try { getContentResolver().notifyChange(WxProvider.uri(SettingsActivity.this), null); } catch (Exception ignored) { }
                }
            });
            col.addView(r);
        }

        TextView save = Ui.tv(this, 16, Ui.BLACK, Ui.medium);
        save.setText("Save");
        save.setGravity(Gravity.CENTER);
        save.setBackgroundColor(Ui.WHITE);
        save.setPadding(0, Ui.dp(14), 0, Ui.dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Ui.dp(24);
        col.addView(save, lp);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { save(); }
        });

        // 說明：預設收起
        LinearLayout hr = new LinearLayout(this);
        hr.setOrientation(LinearLayout.HORIZONTAL);
        hr.setGravity(Gravity.CENTER_VERTICAL);
        hr.setPadding(0, Ui.dp(32), 0, Ui.dp(8));
        TextView ht = Ui.tv(this, 13, Ui.SEC, Ui.medium);
        ht.setText("About");
        hr.addView(ht, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final Fold.Sign sign = new Fold.Sign(this, false);
        hr.addView(sign, new LinearLayout.LayoutParams(Ui.dp(28), Ui.dp(28)));
        col.addView(hr);
        final TextView help = Ui.tv(this, 12, Ui.TER, Ui.regular);
        help.setLineSpacing(Ui.dp(4), 1f);
        help.setText(HELP);
        col.addView(help, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Fold.set(help, false);
        hr.setOnClickListener(new View.OnClickListener() {
            boolean open;
            @Override public void onClick(View v) {
                open = !open;
                sign.set(open, true);
                Fold.animate(help, open);
            }
        });
        // EVO：連線測試 (4.1 連不上時查原因用)。結果可以長按選取複製。
        final TextView test = Ui.tv(this, 13, Ui.SEC, Ui.medium);
        test.setText("Connection test  ›");
        test.setPadding(0, Ui.dp(28), 0, Ui.dp(8));
        col.addView(test);
        final TextView out = Ui.tv(this, 11, Ui.SEC, Ui.mono);
        out.setLineSpacing(Ui.dp(3), 1f);
        out.setTextIsSelectable(true);
        col.addView(out, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        test.setOnClickListener(new View.OnClickListener() {
            boolean busy;
            @Override public void onClick(View v) {
                if (busy) return;
                busy = true;
                out.setText("Testing… (up to a minute)");
                new Thread(new Runnable() {
                    @Override public void run() {
                        final String r = Diag.run();
                        out.post(new Runnable() {
                            @Override public void run() { out.setText(r); busy = false; }
                        });
                    }
                }, "wx-diag").start();
            }
        });
        setContentView(sv);
    }

    private static final int[] STALE = {60, 90, 120, 180, 360};

    private static String staleText(int min) {
        return min % 60 == 0 ? (min / 60) + " h" : (min / 60) + " h " + (min % 60) + " min";
    }

    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(Ui.LINE);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(0.5f))));
        return v;
    }

    private void label(LinearLayout col, String s) {
        TextView t = Ui.tv(this, 13, Ui.SEC, Ui.medium);
        t.setText(s);
        t.setPadding(0, Ui.dp(28), 0, Ui.dp(4));
        col.addView(t);
    }

    private EditText field(LinearLayout col, String v, String hint) {
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setTextColor(Ui.WHITE);
        e.setHintTextColor(Ui.TER);
        e.setTypeface(Ui.mono);
        e.setTextSize(14);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        e.setHint(hint);
        e.setText(v);
        Ui.field(e);
        col.addView(e);
        return e;
    }

    private void save() {
        String k1 = cwa.getText().toString().trim(), k2 = moenv.getText().toString().trim();
        boolean cwaChanged = !k1.equals(Prefs.cwaKey()), moenvChanged = !k2.equals(Prefs.moenvKey());
        Prefs.put("cwaKey", k1);
        Prefs.put("moenvKey", k2);
        for (int i = 0; i < 3; i++) Prefs.put(TOGGLE_KEYS[i], on[i]);
        if (cwaChanged) Repo.clearCwa();
        if (moenvChanged) Repo.clearMoenv();
        Repo.refreshAsync(cwaChanged || moenvChanged);
        finish();
    }
}
