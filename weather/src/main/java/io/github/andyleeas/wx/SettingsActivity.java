package io.github.andyleeas.wx;

import android.app.Activity;
import android.os.Build;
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
    private static String[] toggleText() {
        return L.zh() ? new String[]{"快要下雨", "氣溫大變化", "官方特報"}
                : new String[]{"Rain soon", "Big temperature change", "Official alerts"};
    }

    private static String[] toggleSub() {
        return L.zh() ? new String[]{"預計 30–60 分鐘內下雨", "明天降溫或升溫 8°C", "你所在的縣市發布新特報"}
                : new String[]{"Rain expected within 30–60 min", "Tomorrow 8°C colder or warmer", "New alert issued for your county"};
    }

    // 語言、系統列：存檔時才寫入 (同推播開關)
    private boolean zhSel, hsSel, hnSel, radarSel, netSel;

    private static final String HELP_EN =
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
            + "· Rain soon: radar extrapolation says rain will start at your location within 30–60 min, or the CWA 1-hour rain "
            + "forecast says at least 1 mm near you. Radar is only checked "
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
            + "· \"Rain likely within 1 hr\": radar extrapolation sees nothing coming, but the CWA 1-hour rain forecast has at least 1 mm within 4 km of you.\n"
            + "· Whiter radar means heavier rain. Dashed circles are 20 km and 60 km. Tap the map to replay. "
            + "The animation is made of the radar images the app has already downloaded (one every 10 min). "
            + "On Wi-Fi, missing frames of the last hour are filled in from CWA archives (about 2 MB each); on mobile data they are not.\n"
            + "· Tap the place name to change places, tap the update time to refresh.\n\n"
            + "Battery\n"
            + "Location uses cell / Wi-Fi and passive location only, never GPS, and only refreshes after moving 2 km. "
            + "Background sync runs once an hour. A new radar image is about 320 KB and is only downloaded once per 10 minutes; the rain forecast near you is about 35 KB.\n\n"
            + "Data\n"
            + "© Central Weather Administration   © Ministry of Environment   © Open-Meteo   Radar © CWA   Coastline Natural Earth   Place names (online lookup) © OpenStreetMap";

    private static final String HELP_ZH =
            "氣象署 API 金鑰\n"
            + "到 opendata.cwa.gov.tw 註冊，在會員頁複製金鑰 (免費)。有金鑰時，現在的數值來自最近的氣象署測站 (高度差太大的山區測站會跳過)，"
            + "預報用鄉鎮預報，也收得到官方特報。沒有金鑰時全部來自 Open-Meteo 全球模式，畫面上的來源會寫「模式」。\n\n"
            + "環境部 API 金鑰\n"
            + "到 data.moenv.gov.tw 申請。有金鑰時，空品來自最近的國家空品測站；沒有時來自 Open-Meteo CAMS 模式 (美國 AQI)。\n\n"
            + "通知\n"
            + "只在有事時通知，沒有每天的例行通知。\n"
            + "· 快要下雨：雷達外推預計 30–60 分鐘內你這裡會開始下雨，或氣象署 1 小時降水預報說你附近至少 1 mm。雷達只在 06–23 點每 10 分鐘看一次，"
            + "而且要這 3 小時降雨機率 ≥ 30% 或 60 km 內有雨才看；90 分鐘內不重複。午後雷陣雨常是就地生成，可能漏掉。\n"
            + "· 氣溫大變化：明天高溫比今天低 ≥ 8°C、明天早上低溫低 ≥ 6°C，或明天高 ≥ 8°C。一天最多一次，07–21 點。\n"
            + "· 官方特報：你所在縣市有新的氣象署特報。每則只通知一次 (要氣象署金鑰)。\n\n"
            + "畫面\n"
            + "· 降雨機率是氣象署的 3 小時時段；mm/h 是 Open-Meteo 模式估計 (氣象署沒有單點的逐時雨量)。兩個一起看分得出毛毛雨和大雨。\n"
            + "· 會標亮：露點 ≥ 20°C (悶熱)、陣風 ≥ 6 級、空品 > 100、紫外線 ≥ 8。\n"
            + "· 點四小格 (露點、陣風、空品、紫外線) 看 24 小時圖、細項和分級；細項頁往右滑返回。\n"
            + "· 7 天：雨滴旁的 % 是降雨機率；灰條是這週的最低到最高，白色那段是那天的低溫到高溫，今天那條上的點是現在的氣溫。\n"
            + "· 「1 小時內不會下雨 · 最近的雨在西南方 59 km」：雷達上離你最近、正在下雨 (≥ 20 dBZ) 的地方和方向。\n"
            + "· 「1 小時內可能下雨」：雷達外推沒看到雨過來，但氣象署 1 小時降水預報說你 4 km 內至少 1 mm。\n"
            + "· 雷達越白雨越大。虛線圓是 20 km 和 60 km。點地圖重播。"
            + "動畫是 App 已經下載過的雷達圖 (10 分鐘一張) 接起來的；連 Wi-Fi 時會從氣象署的歷史資料補齊過去 1 小時缺的 (一張約 2 MB)，行動網路不補。\n"
            + "· 點地名換地點，點更新時間重新整理。\n\n"
            + "電力\n"
            + "定位只用基地台／Wi-Fi 和被動定位，平常不開 GPS，移動 2 km 才更新。背景同步一小時一次。新的雷達圖一張約 320 KB，10 分鐘最多抓一次；你附近的降水預報約 35 KB。\n\n"
            + "資料\n"
            + "© 中央氣象署   © 環境部   © Open-Meteo   雷達 © 中央氣象署   海岸線 Natural Earth   地名 (上網查時) © OpenStreetMap";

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
        outer.addView(pageHeader(L.t("Settings")));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(20), 0, Ui.dp(20), 0);
        outer.addView(col);

        label(col, L.p("CWA API key", "氣象署 API 金鑰"));
        cwa = field(col, Prefs.cwaKey(), "");
        label(col, L.p("MOENV API key (optional)", "環境部 API 金鑰 (可不填)"));
        moenv = field(col, Prefs.moenvKey(), "");

        label(col, L.p("Notifications", "通知"));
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
            name.setText(toggleText()[i]);
            tc.addView(name);
            TextView sub = Ui.tv(this, 12, Ui.TER, Ui.regular);
            sub.setText(toggleSub()[i]);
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
            label(col, L.p("Home screen", "主畫面"));
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, Ui.dp(14), 0, Ui.dp(14));
            LinearLayout tc = new LinearLayout(this);
            tc.setOrientation(LinearLayout.VERTICAL);
            TextView name = Ui.tv(this, 16, Ui.WHITE, Ui.regular);
            name.setText(L.p("Outdated after", "多久算過時"));
            tc.addView(name);
            TextView sub = Ui.tv(this, 12, Ui.TER, Ui.regular);
            sub.setText(L.p("Show a warning sign on the home screen weather when it hasn't updated for this long", "主畫面的天氣超過這麼久沒更新就顯示警告符號"));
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

        // 12-10 使用者：語言 (單獨版預設中文)、系統列 (單獨版預設不藏)
        label(col, L.p("Display", "顯示"));
        zhSel = L.zh();
        hsSel = hideStatus();
        hnSel = hideNav();
        radarSel = Prefs.bool("showRadar", true);
        netSel = Towns.online();
        final TextView langV = valueRow(col, L.p("Language", "語言"), null);
        langV.setText(zhSel ? "繁體中文" : "English");
        ((View) langV.getParent()).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                zhSel = !zhSel;
                langV.setText(zhSel ? "繁體中文" : "English");
            }
        });
        col.addView(divider());
        switchRow(col, L.p("Hide status bar", "隱藏狀態列"), 0);
        if (Build.VERSION.SDK_INT >= 19) {   // 4.1～4.3 沒有沉浸模式，導覽列藏不了
            col.addView(divider());
            switchRow(col, L.p("Hide navigation bar", "隱藏導覽列"), 1);
        }
        col.addView(divider());
        switchRow(col, L.p("Show radar", "顯示雷達"), 2);
        col.addView(divider());
        switchRow(col, L.p("Online place search", "上網查地名"), 3);
        TextView netSub = Ui.tv(this, 12, Ui.TER, Ui.regular);
        netSub.setText(L.p("Off: place names come from the CWA station list in the app. On: also ask OpenStreetMap / Google for landmarks and addresses.",
                "關：地名用 App 裡的氣象署測站清單，不上網。開：找不到時再問 OpenStreetMap／Google，可以搜地標、地址。"));
        netSub.setPadding(0, 0, 0, Ui.dp(10));
        col.addView(netSub);

        TextView save = Ui.tv(this, 16, Ui.BLACK, Ui.medium);
        save.setText(L.p("Save", "儲存"));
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
        ht.setText(L.p("About", "說明"));
        hr.addView(ht, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final Fold.Sign sign = new Fold.Sign(this, false);
        hr.addView(sign, new LinearLayout.LayoutParams(Ui.dp(28), Ui.dp(28)));
        col.addView(hr);
        final TextView help = Ui.tv(this, 12, Ui.TER, Ui.regular);
        help.setLineSpacing(Ui.dp(4), 1f);
        help.setText(L.zh() ? HELP_ZH : HELP_EN);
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
        test.setText(L.p("Connection test  ›", "連線測試  ›"));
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
                out.setText(L.p("Testing… (up to a minute)", "測試中… (最多一分鐘)"));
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
        return min % 60 == 0 ? (min / 60) + L.p(" h", " 小時") : (min / 60) + L.p(" h ", " 小時 ") + (min % 60) + L.p(" min", " 分");
    }

    /** 左邊名稱、右邊灰色的值；點整列由呼叫的地方處理 (回傳值的 TextView，它的 parent 是整列)。 */
    private TextView valueRow(LinearLayout col, String title, String sub) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.dp(14), 0, Ui.dp(14));
        TextView name = Ui.tv(this, 16, Ui.WHITE, Ui.regular);
        name.setText(title);
        r.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView val = Ui.tv(this, 16, Ui.SEC, Ui.regular);
        r.addView(val);
        col.addView(r);
        return val;
    }

    /** 黑白開關列 (0＝狀態列、1＝導覽列、2＝雷達、3＝上網查地名)。 */
    private void switchRow(LinearLayout col, String title, final int which) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.dp(14), 0, Ui.dp(14));
        final TextView name = Ui.tv(this, 16, Ui.WHITE, Ui.regular);
        name.setText(title);
        r.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        boolean on = which == 0 ? hsSel : which == 1 ? hnSel : which == 2 ? radarSel : netSel;
        final BwSwitch sw = new BwSwitch(this, on);
        r.addView(sw);
        name.setTextColor(on ? Ui.WHITE : Ui.SEC);
        r.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean n;
                if (which == 0) n = hsSel = !hsSel;
                else if (which == 1) n = hnSel = !hnSel;
                else if (which == 2) n = radarSel = !radarSel;
                else n = netSel = !netSel;
                sw.set(n, true);
                name.setTextColor(n ? Ui.WHITE : Ui.SEC);
            }
        });
        col.addView(r);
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
        Prefs.put("hideStatus", hsSel);
        Prefs.put("hideNav", hnSel);
        Prefs.put("showRadar", radarSel);
        Prefs.put("netGeo", netSel);
        if (zhSel != L.zh()) {
            L.set(zhSel);
            Repo.langChanged();   // 主畫面 onResume 發現語言變了會整頁重建
        }
        if (cwaChanged) Repo.clearCwa();
        if (moenvChanged) Repo.clearMoenv();
        Repo.refreshAsync(cwaChanged || moenvChanged);
        finish();
    }
}
