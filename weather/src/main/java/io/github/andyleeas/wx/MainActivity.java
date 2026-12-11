package io.github.andyleeas.wx;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 單一頁面、全自繪、純黑底。沒有動態背景，畫面只在資料變更或雷達播放時重畫。
 * 雷達、一週、資料來源可以收折（狀態會記住）；多行的小灰字預設只顯示一行，點一下展開。
 */
public final class MainActivity extends BaseActivity implements Repo.Listener {
    @Override boolean swipeBack() { return false; }   // 左右是換地點

    private TextView place, status, hourSrc, radarSrc, dailySrc, sources;
    private PageBars dots;
    private BackPull backPull;
    // 下拉重新整理 (DESIGN.md 6.7)
    private ScrollView scroll;
    private PullRefresh pullView;
    private float pull, pullStart;
    private boolean pulling, pullArmed, pullBusy;
    private int pullSyncs;
    private String pullMsg;
    private android.animation.ValueAnimator pullAnim;
    private boolean pullingBack;
    private LinearLayout content;
    private HorizontalScrollView hourScroll;
    private VelocityTracker vt;
    private float sx, sy;
    private boolean downInHourly, switching, dragging, vertical;
    private boolean hourAtLeft, hourAtRight;   // 按下時 24 小時條是否已在最左／最右端
    private final Rect hit = new Rect();
    private HeroView hero;
    private HourlyView hourly;
    private RadarView radar;
    private DailyView daily;
    private Sec secRadar;
    private final Handler h = new Handler();
    private final ExecutorService radarIo = Executors.newSingleThreadExecutor(Repo.lowPrio());
    private long radarAt;              // 上次載入完整雷達影格
    private double radarLat = Double.NaN, radarLon;
    private long castAt;               // 上次只做降雨外推（雷達收起時）
    private double castLat = Double.NaN, castLon;
    private boolean radarLoading;
    private final HashSet<TextView> unfolded = new HashSet<>();

    /**
     * 12-05 夜 換頁 T2 (使用者選「兩頁並排跟手」)：一頁＝一整套畫面 (標題列、hero、24 小時、7 days、雷達、來源)。
     * 共三頁：目前 (cur) 和左右隔壁 (left／right)。隔壁頁在閒著的時候先用先做好的資料 (Repo.peekAt) 填好、排好版，
     * 換頁動畫只是把兩張已經畫好的圖並排移動，**動畫中不換資料、不重排** (原本滑出的瞬間整頁重填，SH930W 一頓)。
     * 上面那些欄位 (place、hero、scroll…) 永遠指向目前那一頁 (`use`)，其他程式照舊用欄位。
     */
    private final class Pg {
        ScrollView scroll;
        LinearLayout content;
        TextView place, status, hourSrc, radarSrc, dailySrc, sources;
        PageBars dots;
        HorizontalScrollView hourScroll;
        HeroView hero;
        HourlyView hourly;
        RadarView radar;
        DailyView daily;
        Sec secRadar;
        ArrayList<Sec> secs;
        /** 這一頁目前填的資料 (隔壁頁用來判斷要不要重填)，null＝還沒填。 */
        Wx wx;
        int index = -2;
    }

    private Pg cur, left, right;
    private ArrayList<Sec> building;
    private boolean armed;

    /** 讓欄位指向這一頁。 */
    private void use(Pg p) {
        cur = p;
        scroll = p.scroll; content = p.content; place = p.place; status = p.status;
        hourSrc = p.hourSrc; radarSrc = p.radarSrc; dailySrc = p.dailySrc; sources = p.sources;
        dots = p.dots; hourScroll = p.hourScroll; hero = p.hero; hourly = p.hourly;
        radar = p.radar; daily = p.daily; secRadar = p.secRadar;
    }

    /** 可收折的段落：標題列（右側 ＋／－）＋ 內容容器（來源小字與本體），收折時整個容器做高度動畫。 */
    private final class Sec {
        final String key;
        final Fold.Sign sign;
        final LinearLayout body;
        View row;   // 標題列 (整段隱藏時用)
        boolean open;
        Runnable onChange;

        Sec(String key, Fold.Sign sign, LinearLayout body, boolean open) {
            this.key = key;
            this.sign = sign;
            this.body = body;
            this.open = open;
            Fold.set(body, open);
        }

        void add(View v) { body.addView(v); }

        void toggle() {
            open = !open;
            Prefs.put("open_" + key, open);
            if (sign != null) sign.set(open, true);
            Fold.animate(body, open);
            if (onChange != null) onChange.run();
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.theme(this);   // EVO 目前固定深色 (保留呼叫，之後加淺色時用)
        left = buildPage();
        right = buildPage();
        Pg main = buildPage();
        use(main);
        rootUp(main);
    }

    /** 建一整頁 (三頁共用同一份程式)。建的時候欄位會被指到這一頁，建完由呼叫的人 `use` 回來。 */
    private Pg buildPage() {
        building = new ArrayList<>();
        ScrollView sv = new ScrollView(this);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.setVerticalScrollBarEnabled(false);
        // 12-02 捲動順暢：邊緣淡出在 4.x 每格都要開離屏圖層，關掉；捲動中記下時間，更新結果等停下來才貼 (見 onWx)
        sv.setVerticalFadingEdgeEnabled(false);
        sv.getViewTreeObserver().addOnScrollChangedListener(new android.view.ViewTreeObserver.OnScrollChangedListener() {
            @Override public void onScrollChanged() { lastScrollAt = android.os.SystemClock.uptimeMillis(); }
        });
        sv.setFillViewport(true);
        final LinearLayout col = new LinearLayout(this);
        content = col;
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, Ui.dp(10), 0, Ui.dp(40));
        sv.addView(col);

        // 標題列：地名（點一下換地點）／更新時間（只顯示；重新整理只靠下拉）／設定
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Ui.dp(20), Ui.dp(8), Ui.dp(8), Ui.dp(8));
        final LinearLayout hl = new LinearLayout(this);
        hl.setOrientation(LinearLayout.VERTICAL);
        // 地名與「更換」緊貼在一起；地名太長時截斷，不把「更換」擠到右邊
        final LinearLayout pr = new LinearLayout(this);
        pr.setOrientation(LinearLayout.HORIZONTAL);
        pr.setGravity(Gravity.BOTTOM);
        place = Ui.tv(this, 22, Ui.WHITE, Ui.medium);
        place.setSingleLine(true);
        place.setEllipsize(TextUtils.TruncateAt.END);
        place.setMaxWidth(Ui.screenW / 2 - Ui.dp(70));   // 指示器在畫面正中間，地名最多到它左邊 (paintDots 依指示器寬度再算一次)
        pr.addView(place);
        // 12-05 使用者：Change 改成下箭頭圖示 (14dp 細線、灰)，提示「點這一行換地點」
        View change = new Chevron(this);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(Ui.dp(14), Ui.dp(14));
        clp.gravity = Gravity.CENTER_VERTICAL;
        clp.leftMargin = Ui.dp(6);
        clp.rightMargin = Ui.dp(4);
        pr.addView(change, clp);
        pr.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivityForResult(new Intent(MainActivity.this, PlaceActivity.class), PlaceActivity.REQ);
            }
        });
        hl.addView(pr, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        status = Ui.tv(this, 12, Ui.TER, Ui.regular);
        status.setPadding(0, Ui.dp(8), 0, Ui.dp(4));
        status.setSingleLine(true);
        status.setEllipsize(TextUtils.TruncateAt.END);
        hl.addView(status);
        head.addView(hl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView set = Ui.tv(this, 15, Ui.SEC, Ui.regular);
        set.setText(L.t("Settings"));
        set.setPadding(Ui.dp(14), Ui.dp(12), Ui.dp(14), Ui.dp(12));
        set.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(MainActivity.this, SettingsActivity.class)); }
        });
        head.addView(set);
        // 頁面指示器 (12-05 使用者選的：白條＋定位箭頭，第一頁是定位箭頭；只有一個地點也顯示箭頭)：
        // 和地名同一行、在畫面正中間 (位置固定，不會因地名長短左右跳)。蓋在標題列上面，不吃觸控
        FrameLayout hf = new FrameLayout(this);
        hf.addView(head, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dots = new PageBars(this);
        final PageBars dd = dots;
        hf.addView(dots, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        pr.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                float cy = hl.getTop() + pr.getTop() + pr.getHeight() / 2f;   // 地名那一行的中線 (在 hf 裡；head 在 hf 的最上面)
                dd.setTranslationY(Math.round(cy - dd.getHeight() / 2f));
            }
        });
        col.addView(hf);

        hero = new HeroView(this);
        hero.setOnCell(new HeroView.OnCell() {
            @Override public void onCell(int i) {
                startActivity(new Intent(MainActivity.this, DetailActivity.class).putExtra(DetailActivity.EXTRA, i));
            }
        });
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = Ui.dp(8);   // 指示器搬到地名旁邊以後，更新時間到氣溫中間少了那一排 (24dp)，留 8dp
        col.addView(hero, hlp);

        // 24 小時：不收折，只把三行來源收成一行
        Sec sh = section(col, L.t("24 hours"), null, true);
        hourSrc = srcText(sh);
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hourScroll = hs;
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hs.setHorizontalFadingEdgeEnabled(false);
        hourly = new HourlyView(this);
        hs.addView(hourly);
        sh.add(hs);

        Sec sd = section(col, L.t("7 days"), "daily", true);
        dailySrc = srcText(sd);
        daily = new DailyView(this);
        sd.add(daily);
        // 12-05 使用者：來源小字到 Week range 隔太遠 (來源小字下面 12dp＋4.1 行距多給的 3dp＋標題上面 4dp)
        // → 7 days 往上 6dp。Week range 仍在來源小字下面一行 (使用者：不要排同一行)
        LinearLayout.LayoutParams dlp = (LinearLayout.LayoutParams) daily.getLayoutParams();
        dlp.topMargin = -Ui.dp(6);
        daily.setLayoutParams(dlp);

        // 雷達實用度較低，放在一週下面
        secRadar = section(col, L.t("Radar"), "radar", true);
        radarSrc = srcText(secRadar);
        radar = new RadarView(this);
        secRadar.add(radar);
        if (!showRadar()) {   // 12-10 使用者：設定可以把整格雷達藏起來 (標題列也不要)
            secRadar.row.setVisibility(View.GONE);
            secRadar.body.setVisibility(View.GONE);
        }
        secRadar.onChange = new Runnable() {
            @Override public void run() {
                if (secRadar.open) { if (needRadar()) loadRadar(); else radar.play(); }
                else radar.stop();
            }
        };

        Sec ss = section(col, L.t("Sources"), "sources", false);
        sources = Ui.tv(this, 12, Ui.TER, Ui.regular);
        sources.setLineSpacing(Ui.dp(5), 1f);
        sources.setPadding(Ui.dp(20), Ui.dp(4), Ui.dp(20), 0);
        ss.add(sources);

        Pg p = new Pg();
        p.scroll = sv; p.content = col; p.place = place; p.status = status;
        p.hourSrc = hourSrc; p.radarSrc = radarSrc; p.dailySrc = dailySrc; p.sources = sources;
        p.dots = dots; p.hourScroll = hourScroll; p.hero = hero; p.hourly = hourly;
        p.radar = radar; p.daily = daily; p.secRadar = secRadar; p.secs = building;
        return p;
    }

    private void rootUp(Pg main) {
        // 外層疊一層「<」：在第一頁繼續往右拉時顯示，拉夠放開就返回（回到 Launcher）
        android.widget.FrameLayout root = new android.widget.FrameLayout(this);
        root.setBackgroundColor(Ui.BLACK); // 下拉時內容往下移，露出來的地方也是黑的
        getWindow().setBackgroundDrawable(null);   // 12-02：root 已經畫黑底，視窗背景再畫一次是白費 (4.x 的 GPU 填色很吃力)
        // 隔壁兩頁平常停在畫面外、INVISIBLE (還是會排版，換頁時不用現排)
        for (Pg q : new Pg[]{left, right}) {
            q.scroll.setVisibility(View.INVISIBLE);
            root.addView(q.scroll);
        }
        root.addView(main.scroll);
        pullView = new PullRefresh(this);
        root.addView(pullView, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(120)));
        backPull = new BackPull(this);
        root.addView(backPull, new android.widget.FrameLayout.LayoutParams(Ui.dp(96), ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        // 移除視窗底色，只由最外層畫一次黑底（避免同一塊像素被填兩次）
        getWindow().setBackgroundDrawable(null);

        paintDots();
        Repo.addListener(this);
        if (Repo.current != null) onWx(Repo.current); else Repo.loadCachedAsync();
        Jobs.ensurePeriodic(this);
        askPermissions();
    }

    /** key 為 null 表示不可收折。 */
    private Sec section(LinearLayout col, String title, String key, boolean defOpen) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(20), Ui.dp(26), Ui.dp(20), Ui.dp(6));
        TextView t = Ui.tv(this, 13, Ui.WHITE, Ui.medium);
        t.setText(title);
        Ui.spacing(t, 0.04f);
        row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        boolean open = key == null || Prefs.bool("open_" + key, defOpen);
        Fold.Sign sign = null;
        if (key != null) {
            sign = new Fold.Sign(this, open);
            // 12-05 使用者：有＋／－記號的段落 (7 days、Radar)，標題下面的來源小字比沒記號的 (24 hours) 遠一點
            // → 記號 28dp 高把標題列撐高了 12dp (標題字只有約 16dp)。上下各 -6dp：記號照樣畫在中間，但不撐高標題列
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(Ui.dp(28), Ui.dp(28));
            slp.topMargin = slp.bottomMargin = -Ui.dp(6);
            row.addView(sign, slp);
        }
        col.addView(row);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        col.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final Sec s = new Sec(key, sign, body, open);
        s.row = row;
        if (building != null) building.add(s);
        if (key != null) {
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { s.toggle(); }
            });
        }
        return s;
    }

    /** 段落下方的來源小字：多行時只顯示第一行＋「… 展開」，點一下平滑展開，再點「收合」。 */
    private TextView srcText(Sec sec) {
        final TextView s = Ui.tv(this, 11, Ui.TER, Ui.regular);
        s.setLineSpacing(Ui.dp(3), 1f);
        s.setPadding(Ui.dp(20), 0, Ui.dp(20), Ui.dp(12));
        s.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String full = (String) s.getTag();
                if (full == null || full.indexOf('\n') < 0) return;
                Fold.text(s, new Runnable() {
                    @Override public void run() {
                        if (!unfolded.remove(s)) unfolded.add(s);
                        applyFold(s);
                    }
                });
            }
        });
        sec.add(s);
        return s;
    }

    private void setFold(TextView t, String full) {
        if (full != null && full.equals(t.getTag())) return;   // 12-02：沒變就不重設 (每次更新都會呼叫三次)
        t.setTag(full);
        applyFold(t);
    }

    private void applyFold(TextView t) {
        String full = (String) t.getTag();
        if (full == null) full = "";
        int nl = full.indexOf('\n');
        if (nl < 0) {
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setText(full);
            return;
        }
        boolean open = unfolded.contains(t);
        String body = open ? full : full.substring(0, nl);
        String tail = open ? L.p("   Less", "   收起") : L.p("  … More", "  … 更多");
        SpannableString sp = new SpannableString(body + tail);
        // 「展開／收合」用比小灰字亮一階的顏色，看得出可以點
        sp.setSpan(new ForegroundColorSpan(Ui.SEC), body.length(), sp.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        // 收起時單行、從中間省略，確保「… 展開」永遠看得到
        t.setSingleLine(!open);
        t.setEllipsize(open ? null : TextUtils.TruncateAt.MIDDLE);
        t.setText(sp);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Wx w = Repo.current;
        // 超過 30 分鐘才更新 (EVO 2026-12-01 使用者要減少自動更新；原本 15 分鐘)
        boolean stale = w == null || !w.hasData() || Fmt.nowSec() - Repo.syncAt() > 30 * 60;
        if (stale && !Repo.busy) refresh(false);
        else if (System.currentTimeMillis() - locatedAt > 60 * 1000L) locate(false);   // 資料還新，但人可能換了地方
        if (needRadar()) loadRadar();
    }

    @Override
    protected void onPause() {
        super.onPause();
        radar.stop();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Repo.removeListener(this);
        h.removeCallbacksAndMessages(null);   // 排好的延遲工作 (換頁、套用更新、拉動放棄) 不要在關掉後才跑
        radarIo.shutdownNow();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == PlaceActivity.REQ && res == RESULT_OK) placeChanged();
        paintDots(); // 在地點頁裡可能增刪了常用
    }

    /** 換了地點：先秀該地點的快取，再依新鮮度更新；雷達重抓。 */
    private void placeChanged() {
        radarAt = castAt = 0;
        radarLat = castLat = Double.NaN;
        Repo.loadCachedAsync();
        refresh(false);
        loadRadar();
        paintDots();
    }

    /** 換頁滑進來以後才做的事 (畫面已經填好；動畫中不要再重填畫面、不要連網路，免得卡)。 */
    private void afterTurn() {
        radarAt = castAt = 0;
        radarLat = castLat = Double.NaN;
        refresh(false);
        loadRadar();
        paintDots();
    }

    /** 隔壁兩頁的資料先在背景做好，換頁時直接顯示。 */
    private String prefetchedFor;

    private void prefetchNeighbors(Wx w) {
        if (w.key == null || w.key.equals(prefetchedFor)) { bindSpares(); return; }
        prefetchedFor = w.key;
        int cur = Places.page(Places.favs());
        if (cur < 0) { bindSpares(); return; }
        double[] la = new double[2], lo = new double[2];
        int n = 0;
        for (int d = -1; d <= 1; d += 2) {
            double[] c = coords(cur + d);
            if (c == null) continue;
            la[n] = c[0];
            lo[n] = c[1];
            n++;
        }
        if (n > 0) Repo.prefetch(java.util.Arrays.copyOf(la, n), java.util.Arrays.copyOf(lo, n), new Runnable() {
            @Override public void run() { bindSpares(); }
        });
        else bindSpares();
    }

    /** 第幾頁的座標 (0＝目前位置)，沒有這頁回 null。 */
    private static double[] coords(int page) {
        ArrayList<Places.P> favs = Places.favs();
        if (page < 0 || page > favs.size()) return null;
        if (page == 0) {
            double a = Prefs.dbl("autoLat", Double.NaN), b = Prefs.dbl("autoLon", Double.NaN);
            return Double.isNaN(a) ? null : new double[]{a, b};
        }
        Places.P p = favs.get(page - 1);
        return new double[]{p.lat, p.lon};
    }

    /** 那一頁標題列的地名 (和 Repo.fixPlace 換過去以後的一樣，換完不會跳字)。 */
    private static String nameOf(int page, Wx w) {
        if (w.town != null) return w.town;
        if (page > 0) return Places.favs().get(page - 1).name;
        double la = Prefs.dbl("autoLat", 0), lo = Prefs.dbl("autoLon", 0);
        String n = Geo.km(la, lo, Prefs.dbl("autoNameLat", 0), Prefs.dbl("autoNameLon", 0)) < 2 ? Prefs.str("autoName") : null;
        return n != null ? n : (Prefs.lng("locAt") > 0 ? L.t("Current location") : L.p("臺北市 (no location)", "臺北市 (未定位)"));
    }

    // ------------------------------------------------------------------ 隔壁頁先填好 (換頁 T2)
    private final Runnable bindSparesR = new Runnable() {
        @Override public void run() {
            if (isFinishing()) return;   // 12-12：原本關掉後還每 0.3 秒重排自己，整個畫面留在記憶體、永遠不停
            if (switching || dragging || armed || scrollBusy()) { h.postDelayed(this, 300); return; }
            int here = Places.page(Places.favs());
            // 一次只填一頁 (一頁要排版幾十 ms，不要兩頁疊在同一格)
            for (int d = -1; d <= 1; d += 2) {
                Pg p = d < 0 ? left : right;
                int idx = here < 0 ? -9 : here + d;
                double[] c = here < 0 ? null : coords(idx);
                Wx w = c == null ? null : Repo.peekAt(c[0], c[1]);
                if (w == null) { p.wx = null; p.index = -2; continue; }
                if (p.wx == w && p.index == idx) continue;
                fillSpare(p, w, idx);
                h.postDelayed(this, 120);
                return;
            }
        }
    };

    private void bindSpares() {
        h.removeCallbacks(bindSparesR);
        h.postDelayed(bindSparesR, 250);
    }

    private void fillSpare(Pg p, Wx w, int idx) {
        p.wx = w;
        p.index = idx;
        // 收折狀態跟著目前的設定 (在別頁收合了雷達、一週)
        for (Sec x : p.secs) {
            if (x.key == null) continue;
            boolean want = Prefs.bool("open_" + x.key, x.open);
            if (x.open != want) {
                x.open = want;
                if (x.sign != null) x.sign.set(want, false);
                Fold.set(x.body, want);
            }
        }
        bind(p, w, nameOf(idx, w), false);
        p.radar.setMessage(L.t("Loading…"));
        dotsFor(p, idx);
        p.scroll.scrollTo(0, 0);
        p.hourScroll.scrollTo(0, 0);
    }

    /** 這一頁準備好了沒 (換頁 T2 用；沒好就退回舊的換頁)。 */
    private Pg spare(int dir) {
        Pg p = dir > 0 ? right : left;
        int here = Places.page(Places.favs());
        return here >= 0 && p.wx != null && p.index == here + dir ? p : null;
    }

    /** 手指開始往橫的方向動 (還沒到換頁門檻) 就先把兩邊的隔壁頁放好、建好圖層：動起來的第一格不用現建。 */
    private void arm() {
        if (armed) return;
        armed = true;
        int w = scroll.getWidth();
        layer(true);
        scroll.buildLayer();
        for (int d = -1; d <= 1; d += 2) {
            Pg p = spare(d);
            if (p == null) continue;
            p.scroll.setTranslationX(d * w);
            p.scroll.setVisibility(View.VISIBLE);
            p.scroll.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            p.scroll.buildLayer();
        }
    }

    /** 沒拖起來／換完頁：隔壁頁收回畫面外、放掉圖層。 */
    private void disarm() {
        armed = false;
        for (Pg p : new Pg[]{left, right}) {
            p.scroll.animate().cancel();
            p.scroll.setVisibility(View.INVISIBLE);
            p.scroll.setLayerType(View.LAYER_TYPE_NONE, null);
            p.scroll.setTranslationX(0);
        }
        if (!switching && !dragging) layer(false);
    }

    /**
     * 拖動、換頁動畫時用硬體圖層 (4.x 的透明度動畫不然每格都要開離屏圖層，很卡)。
     * 12-02 修：圖層、平移、透明度都放在 ScrollView (一個螢幕大)，不是裡面整頁長的 content：
     * content 有好幾個螢幕高，超過 4.x 貼圖的最大尺寸，圖層建不起來就整個不畫 → 一拖就全黑直到放開 (使用者回報)。
     */
    private void layer(boolean on) {
        int t = on ? View.LAYER_TYPE_HARDWARE : View.LAYER_TYPE_NONE;
        if (scroll.getLayerType() != t) scroll.setLayerType(t, null);
    }

    // ------------------------------------------------------------------ 左右滑動換地點（跟手）
    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touching = true;
                sx = e.getRawX();
                sy = e.getRawY();
                dragging = vertical = pulling = false;
                // 從 24 小時那條（本身可左右捲）開始的手勢不拿來換頁
                downInHourly = hourScroll.getGlobalVisibleRect(hit) && hit.contains((int) sx, (int) sy);
                // 條已經在最左邊還往右滑 (或在最右邊還往左滑)＝它捲不動了，這時手勢要給換頁／返回用
                hourAtLeft = !hourScroll.canScrollHorizontally(-1);
                hourAtRight = !hourScroll.canScrollHorizontally(1);
                if (vt == null) vt = VelocityTracker.obtain(); else vt.clear();
                vt.addMovement(e);
                break;
            case MotionEvent.ACTION_MOVE: {
                if (vt != null) vt.addMovement(e);
                float dx = e.getRawX() - sx, dy = e.getRawY() - sy;
                int slop = ViewConfiguration.get(this).getScaledTouchSlop();
                // 捲到最上面時往下拉：下拉重新整理
                if (!pulling && !dragging && !vertical && !pullBusy && !switching && scroll.getScrollY() == 0
                        && dy > slop && dy > Math.abs(dx) * 1.5f) {
                    pulling = true;
                    pullStart = e.getRawY();
                    pullMsg = null;
                    if (pullAnim != null) pullAnim.cancel();
                    MotionEvent c = MotionEvent.obtain(e);
                    c.setAction(MotionEvent.ACTION_CANCEL); // 取消已經開始的點擊或捲動
                    super.dispatchTouchEvent(c);
                    c.recycle();
                }
                if (pulling && armed) disarm();
                if (pulling) {
                    setPull(rubber(Math.max(0, e.getRawY() - pullStart)));
                    boolean a = pull >= pullThreshold();
                    if (a && !pullArmed) content.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                    pullArmed = a;
                    paintPull();
                    return true;
                }
                boolean hourFree = !downInHourly || (dx > 0 && hourAtLeft) || (dx < 0 && hourAtRight);
                if (!dragging && !vertical && hourFree && !switching) {
                    if (Math.abs(dy) > slop && Math.abs(dy) > Math.abs(dx)) {
                        vertical = true; // 已經在上下捲，就不換頁
                        if (armed) disarm();
                    } else if (Math.abs(dx) > slop * 1.5f && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        dragging = true;
                        arm();
                        sx += dx > 0 ? slop * 1.5f : -slop * 1.5f; // 從越過門檻那點開始跟手，不會跳一下
                        MotionEvent c = MotionEvent.obtain(e);
                        c.setAction(MotionEvent.ACTION_CANCEL); // 讓 ScrollView、四格等子元件放手
                        super.dispatchTouchEvent(c);
                        c.recycle();
                    } else if (Math.abs(dx) > slop * 0.6f && Math.abs(dx) > Math.abs(dy)) {
                        arm();   // 還沒到門檻、但看起來要橫拖：先放好隔壁頁、建圖層 (12-05 夜)
                    }
                }
                if (dragging) {
                    float d = e.getRawX() - sx;
                    pullingBack = d > 0 && !hasPage(-1);
                    if (pullingBack) {
                        // 最左頁再往右拉：先無阻力空出一格，之後阻力漸增（橡皮筋）；
                        // 拉到一格＋40dp 就「上膛」震一下，箭頭也隨拉動程度亮起
                        float slot = Ui.dpf(56), band = Ui.dpf(64);
                        float raw = d;
                        if (raw > slot) d = slot + band * (1f - 1f / (1f + (raw - slot) / band));
                        boolean was = backPull.armed();
                        backPull.set(raw / (slot + Ui.dpf(40)), d);
                        if (!was && backPull.armed()) content.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                    } else if (!hasPage(d < 0 ? 1 : -1)) d *= 0.3f; // 最右頁：阻尼
                    int w = Math.max(1, scroll.getWidth());
                    Pg sp = pullingBack || d == 0 ? null : spare(d < 0 ? 1 : -1);
                    scroll.setTranslationX(d);
                    if (sp != null) {
                        // T2：隔壁頁已經填好，兩頁並排跟著手指 (不淡出)
                        scroll.setAlpha(1f);
                        sp.scroll.setTranslationX(d + (d < 0 ? w : -w));
                        Pg other = sp == left ? right : left;
                        other.scroll.setTranslationX(other == right ? w : -w);
                    } else {
                        scroll.setAlpha(1f - Math.min(0.6f, Math.abs(d) / w));
                        dots.setPos(Math.max(0, Places.page(Places.favs())) - d / w);
                        left.scroll.setTranslationX(-w);
                        right.scroll.setTranslationX(w);
                    }
                    return true;
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                touching = false;
                if (armed && !dragging && !switching) disarm();   // 先放好隔壁頁了，但沒拖起來
                if (pulling) {
                    pulling = false;
                    if (pullArmed && e.getActionMasked() == MotionEvent.ACTION_UP) {
                        pullArmed = false;
                        pullBusy = true;
                        pullSyncs = Repo.syncs;
                        animPull(Ui.dpf(48), 220);
                        refresh(true);
                        h.removeCallbacks(pullGiveUp);
                        h.postDelayed(pullGiveUp, 25000);
                    } else {
                        pullArmed = false;
                        animPull(0, 260);
                    }
                    return true;
                }
                if (dragging) {
                    dragging = false;
                    float d = scroll.getTranslationX();
                    float v = 0;
                    if (vt != null) { vt.addMovement(e); vt.computeCurrentVelocity(1000); v = vt.getXVelocity(); }
                    int dir = d < 0 ? 1 : -1;
                    boolean fling = Math.abs(v) > Ui.dpf(400) && Math.signum(v) == Math.signum(d);
                    if (e.getActionMasked() == MotionEvent.ACTION_UP && hasPage(dir)
                            && (Math.abs(d) > scroll.getWidth() * 0.25f || fling)) {
                        if (armed && spare(dir) != null) turnSide(dir, v); else turnPage(dir);
                    }
                    else if (pullingBack && backPull.armed() && e.getActionMasked() == MotionEvent.ACTION_UP) {
                        backPull.hide();
                        settle();
                        onBackPressed(); // 等同按下手機的返回鍵
                    } else settle();
                    if (!backPull.armed() || e.getActionMasked() != MotionEvent.ACTION_UP) backPull.hide();
                    pullingBack = false;
                    return true;
                }
                break;
        }
        return super.dispatchTouchEvent(e);
    }

    // ------------------------------------------------------------------ 下拉重新整理
    private float pullThreshold() { return Ui.dpf(64); }

    /** 越拉越緊：最多 96dp。 */
    private float rubber(float d) {
        float m = Ui.dpf(96);
        return m * (1f - (float) Math.exp(-d / Ui.dpf(150)));
    }

    private void setPull(float v) {
        pull = v;
        scroll.setTranslationY(v);
        backPull.setTranslationY(0);
        paintPull();
    }

    private void paintPull() { pullView.set(pull, pullThreshold(), pullArmed, pullBusy, pullMsg); }

    private void animPull(float to, long dur) {
        if (pullAnim != null) pullAnim.cancel();
        pullAnim = android.animation.ValueAnimator.ofFloat(pull, to);
        pullAnim.setDuration(dur);
        pullAnim.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
        pullAnim.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(android.animation.ValueAnimator a) { setPull((Float) a.getAnimatedValue()); }
        });
        pullAnim.start();
    }

    private final Runnable pullGiveUp = new Runnable() {
        @Override public void run() { if (pullBusy) finishPull(Repo.current); }
    };

    /** 更新結束：短暫顯示結果，再收回去。 */
    private void finishPull(Wx w) {
        pullBusy = false;
        h.removeCallbacks(pullGiveUp);
        boolean failed = w == null || w.error != null;
        pullMsg = failed ? L.t("Update failed") : L.t("Up to date");
        if (pull < Ui.dpf(48)) animPull(Ui.dpf(48), 200);
        paintPull();
        h.postDelayed(new Runnable() {
            @Override public void run() {
                if (pullBusy || pulling) return;
                animPull(0, 320);
            }
        }, failed ? 2000 : 700);
    }

    private boolean hasPage(int dir) {
        ArrayList<Places.P> favs = Places.favs();
        int cur = Math.max(0, Places.page(favs));
        int next = cur + dir;
        return !favs.isEmpty() && next >= 0 && next <= favs.size();
    }

    /** 沒換頁：彈回原位。 */
    private void settle() {
        int w = scroll.getWidth();
        if (left.scroll.getVisibility() == View.VISIBLE) left.scroll.animate().translationX(-w).setDuration(200).setInterpolator(Fold.curve()).start();
        if (right.scroll.getVisibility() == View.VISIBLE) right.scroll.animate().translationX(w).setDuration(200).setInterpolator(Fold.curve()).start();
        scroll.animate().translationX(0).alpha(1f).setDuration(200).setInterpolator(Fold.curve())
                .withEndAction(new Runnable() {
                    @Override public void run() { if (!switching && !dragging) disarm(); }
                }).start();
        dots.animateTo(Math.max(0, Places.page(Places.favs())), 200);
    }

    /**
     * 換頁 T2 (12-05 夜，使用者在選樣頁選的「兩頁並排跟手」)：隔壁頁早就填好、建好圖層，
     * 放手後兩頁一起滑到定位，動畫中不換資料。滑定以後才切地點、輪換三頁，被換下來的那頁就是反方向的隔壁頁 (不用重填)。
     */
    private void turnSide(final int dir, float v) {
        final Pg np = spare(dir), op = cur;
        final int here = Places.page(Places.favs());
        final float w = Math.max(1, scroll.getWidth());
        switching = true;
        Pg other = np == left ? right : left;
        other.scroll.setVisibility(View.INVISIBLE);
        float from = scroll.getTranslationX();
        // 剩下的距離越短越快；甩得快也快一點
        float left01 = 1f - Math.min(1f, Math.abs(from) / w);
        long ms = (long) Math.max(140, Math.min(320, 320 * left01 * (Math.abs(v) > Ui.dpf(1200) ? 0.7f : 1f)));
        android.view.animation.Interpolator ip = new android.view.animation.DecelerateInterpolator(1.6f);
        op.scroll.animate().translationX(-dir * w).alpha(1f).setDuration(ms).setInterpolator(ip).start();
        np.scroll.animate().translationX(0).setDuration(ms).setInterpolator(ip).withEndAction(new Runnable() {
            @Override public void run() { landed(dir, here, np, op); }
        }).start();
    }

    private void landed(int dir, int here, Pg np, Pg op) {
        ArrayList<Places.P> favs = Places.favs();
        int next = here + dir;
        if (next == 0) Places.applyAuto(); else Places.apply(favs.get(next - 1));
        Pg stale = np == right ? left : right;   // 反方向的那頁現在離兩頁遠，要重填
        if (dir > 0) { left = op; right = stale; } else { right = op; left = stale; }
        stale.wx = null;
        stale.index = -2;
        op.index = here;   // 剛剛的目前頁＝反方向的隔壁頁，資料不用動
        use(np);
        op.radar.stop();
        op.radar.setFrames(null, new Bitmap[0], new long[0], 0);   // 雷達影格只留目前那頁 (記憶體)
        op.radar.setMessage(L.t("Loading…"));
        op.scroll.scrollTo(0, 0);
        switching = false;
        disarm();
        np.scroll.setAlpha(1f);
        Wx ready = Repo.peek();
        if (ready == null) ready = np.wx;
        Repo.adopt(ready);
        prefetchedFor = null;
        afterTurn();   // 更新、雷達、頁碼
        prefetchNeighbors(ready);   // 新的隔壁頁 (反方向那頁) 在閒著時重填
    }

    /** 換頁時等新地點的快取：onWx 收到就滑進來，最多等 SLIDE_WAIT。 */
    private Runnable slideIn;
    private static final long SLIDE_WAIT = 400;

    /**
     * 換頁：順著手勢滑出，換資料，再從另一邊滑進來。
     * EVO：滑進來的是新地點的快取 (Repo 的快取和網路同步分開，不用等更新)，網路更新在背景做，好了再換上去。
     */
    private void turnPage(final int dir) {
        final ArrayList<Places.P> favs = Places.favs();
        final int next = Math.max(0, Places.page(favs)) + dir;
        final float w = scroll.getWidth();
        switching = true;
        layer(true);
        for (Pg q : new Pg[]{left, right}) q.scroll.setVisibility(View.INVISIBLE);   // 舊的換頁：隔壁頁不出現
        dots.animateTo(next, 420);
        // 2026-12-01 使用者：「滑了全黑才又突然顯示」→ 從手指放開的位置接著滑出一小段就換 (不滑到底、不等)，
        // 新頁用先做好的資料 (Repo.peek) 立刻填好，從另一邊減速滑進來；整段約 0.4 秒、不停頓。
        float from = scroll.getTranslationX();
        float to = -dir * w * 0.42f;
        if (dir > 0 ? from < to : from > to) to = from - dir * w * 0.08f;   // 已經拖很遠：再走一點就好
        long outMs = (long) Math.max(70, Math.min(140, Math.abs(to - from) / Math.max(1f, w) * 420));
        scroll.animate().translationX(to).alpha(0f).setDuration(outMs)
                .setInterpolator(new android.view.animation.AccelerateInterpolator(1.2f))
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        if (next == 0) Places.applyAuto(); else Places.apply(favs.get(next - 1));
                        final Wx ready = Repo.peek();
                        slideIn = new Runnable() {
                            @Override public void run() {
                                if (slideIn != this) return;
                                slideIn = null;
                                h.removeCallbacks(this);
                                scroll.setTranslationX(dir * w * 0.32f);
                                scroll.animate().translationX(0).alpha(1f).setDuration(300)
                                        .setInterpolator(new android.view.animation.DecelerateInterpolator(2f))
                                        .withEndAction(new Runnable() {
                                            @Override public void run() {
                                                switching = false;
                                                disarm();
                                                if (ready != null) {
                                                    Repo.loadCachedAsync();   // 先做好的資料可能是幾分鐘前的：讀一次最新的快取
                                                    afterTurn();
                                                }
                                            }
                                        }).start();
                            }
                        };
                        if (ready != null) {
                            Repo.show(ready);                 // 立刻填好 (onWx 會排 slideIn 到下一格)
                        } else {
                            h.postDelayed(slideIn, SLIDE_WAIT);   // 沒先做好：讀快取，最多等 SLIDE_WAIT
                            placeChanged();
                        }
                    }
                }).start();
    }

    private void paintDots() {
        int cur = Places.page(Places.favs());
        dotsFor(this.cur, switching ? Float.NaN : (cur < 0 ? -1f : cur));   // 換頁動畫中由動畫負責；手動地點但不在常用裡：沒有一條亮起
        bindSpares();   // 常用增刪過：隔壁頁可能換人
    }

    private void dotsFor(Pg p, float pos) {
        ArrayList<Places.P> favs = Places.favs();
        p.dots.setCount(favs.size() + 1);   // 只有目前位置時是一個定位箭頭
        // 指示器在畫面正中間：地名 (左邊 20dp 起) ＋下箭頭 (24dp) 要停在指示器左邊 6dp
        p.place.setMaxWidth(Math.max(Ui.dp(80), Math.round(Ui.screenW / 2f - p.dots.want() / 2f) - Ui.dp(20 + 24 + 6)));
        if (!Float.isNaN(pos)) p.dots.setPos(pos);
        p.dots.setVisibility(View.VISIBLE);
    }

    /** 上次定位的時間 (onResume 1 分鐘內不重複)。 */
    private long locatedAt;

    /**
     * 更新：不等定位 (EVO 2026-12-01 使用者要快一點；原本先等定位，最多 20 秒才開始抓)。
     * 剛好有 2 分鐘內的已知位置就先換上；同時重新定位，換了地方 (2 km) 再更新一次新地點。
     */
    private void refresh(final boolean force) {
        status.setText(L.t("Updating…"));
        if (!Prefs.bool("manual", false) && Locator.hasPermission(this)) {
            android.location.Location r = Locator.recent(this, 2 * 60 * 1000L);
            if (r != null) {
                if (Locator.store(r.getLatitude(), r.getLongitude())) Repo.loadCachedAsync();
                locatedAt = System.currentTimeMillis();
                Locator.registerPassive(this);
            } else {
                locate(force);
            }
        }
        Repo.refreshAsync(force);
        if (force) { radarAt = castAt = 0; loadRadar(); }
    }

    /** 重新定位；換了地方 (2 km) 就換成新地點的快取並更新。 */
    private void locate(final boolean force) {
        if (Prefs.bool("manual", false) || !Locator.hasPermission(this)) return;
        locatedAt = System.currentTimeMillis();
        Locator.request(this, new Locator.Cb() {
            @Override public void onLocation(double lat, double lon) {
                Locator.registerPassive(MainActivity.this);
                if (Prefs.bool("manual", false)) { Locator.store(lat, lon); return; }   // 定位途中換到常用地點
                if (Locator.store(lat, lon)) {
                    radarAt = castAt = 0;
                    radarLat = castLat = Double.NaN;
                    Repo.loadCachedAsync();
                    Repo.refreshAsync(force);
                    loadRadar();
                }
            }
            @Override public void onFail() { }
        });
    }

    // ------------------------------------------------------------------ 雷達
    /** 設定頁 Show radar (預設開)。關掉時整段不顯示，只在背景算「會不會下雨」(那幾句和通知照樣有)。 */
    static boolean showRadar() { return Prefs.bool("showRadar", true); }

    /** 要不要抓完整的雷達動畫：段落展開而且沒被設定藏起來。 */
    private boolean radarFull() { return secRadar.open && showRadar(); }

    /** 位置變了或資料超過 10 分鐘才重抓；雷達收起時只看外推的新鮮度。 */
    private boolean needRadar() {
        double lat = Prefs.dbl("lat", Repo.DEF_LAT), lon = Prefs.dbl("lon", Repo.DEF_LON);
        boolean full = radarFull();
        double la = full ? radarLat : castLat, lo = full ? radarLon : castLon;
        long at = full ? radarAt : castAt;
        boolean moved = Double.isNaN(la) || Geo.km(lat, lon, la, lo) > 2;
        return moved || System.currentTimeMillis() - at > 10 * 60 * 1000L;
    }

    /**
     * 雷達展開：抓近 1 小時 7 張影格並做成灰階圖。
     * 雷達收起：只抓最後 2 張算「會不會下雨」，不解碼底圖、不做點陣圖。
     */
    private void loadRadar() {
        if (radarLoading) return;
        radarLoading = true;
        final boolean full = radarFull();
        final RadarView rv = radar;   // 載入途中換了頁：結果不貼到新的那頁
        final double lat = Prefs.dbl("lat", Repo.DEF_LAT), lon = Prefs.dbl("lon", Repo.DEF_LON);
        if (full) radar.setMessage(L.t("Loading…"));
        if (radarIo.isShutdown()) return;   // 畫面已關：不要丟工作 (會 RejectedExecutionException 當掉)
        radarIo.execute(new Runnable() {
            @Override public void run() {
                Bitmap base = null;
                Bitmap[] fr = null;
                Radar.Frames f = null;
                String err = null;
                try {
                    f = Radar.load(lat, lon, full ? 7 : 2);
                    Nowcaster.save(Radar.cast(f), lat, lon);
                    if (full) {
                        base = Radar.basemap(f);
                        fr = new Bitmap[f.e.length];
                        for (int i = 0; i < fr.length; i++) fr[i] = Radar.alphaBitmap(f.e[i]);
                    }
                } catch (Throwable e) {
                    err = L.t("Couldn't load");
                }
                final Bitmap fb = base;
                final Bitmap[] ff = fr;
                final Radar.Frames fx = f;
                final String fe = err;
                h.post(new Runnable() {
                    @Override public void run() {
                        radarLoading = false;
                        if (isFinishing()) return;
                        if (rv != radar) { if (needRadar()) loadRadar(); return; }
                        if (fe != null || fx == null) {
                            if (full) radar.setMessage(fe == null ? L.t("Couldn't load") : fe);
                            return;
                        }
                        castAt = System.currentTimeMillis();
                        castLat = lat;
                        castLon = lon;
                        if (full) {
                            radarAt = System.currentTimeMillis();
                            radarLat = lat;
                            radarLon = lon;
                            radar.setFrames(fb, ff, fx.t, fx.kmPx);
                        }
                        Repo.loadCachedAsync(); // 讓首屏的「會不會下雨」換成雷達外推結果
                        // 載入期間展開了雷達、或位置剛更新：補抓一次
                        if (needRadar()) loadRadar();
                        else if (full && fx.t.length < 7) backfillRadar(rv, lat, lon);
                    }
                });
            }
        });
    }

    private boolean backfilling;

    /**
     * 手機裡累積的影格不到 1 小時 (剛裝、很久沒開)：Wi-Fi 時從氣象署的歷史格點補畫面那幾排 (一張約 2 MB)，
     * 補好再換一次動畫。行動網路不補，動畫就只有手機裡有的那幾張。
     */
    private void backfillRadar(final RadarView rv, final double lat, final double lon) {
        if (backfilling || !Radar.freeNet()) return;
        backfilling = true;
        if (radarIo.isShutdown()) return;   // 畫面已關：不要丟工作 (會 RejectedExecutionException 當掉)
        radarIo.execute(new Runnable() {
            @Override public void run() {
                Bitmap base = null;
                Bitmap[] fr = null;
                Radar.Frames f = null;
                try {
                    if (Radar.backfill(lat, lon, 7, 2) > 0) {
                        f = Radar.load(lat, lon, 7);
                        base = Radar.basemap(f);
                        fr = new Bitmap[f.e.length];
                        for (int i = 0; i < fr.length; i++) fr[i] = Radar.alphaBitmap(f.e[i]);
                    }
                } catch (Throwable ignored) { }
                final Bitmap fb = base;
                final Bitmap[] ff = fr;
                final Radar.Frames fx = f;
                h.post(new Runnable() {
                    @Override public void run() {
                        backfilling = false;
                        if (isFinishing() || fx == null || rv != radar || !radarFull()) return;
                        if (Geo.km(lat, lon, radarLat, radarLon) > 2) return;
                        radar.setFrames(fb, ff, fx.t, fx.kmPx);
                        radar.play();
                        if (fx.t.length < 7) backfillRadar(rv, lat, lon);   // 還缺：再補下一批
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------ 資料
    private boolean touching;
    private long lastScrollAt;
    private Wx pendingWx;
    private final Runnable applyPending = new Runnable() {
        @Override public void run() {
            Wx w = pendingWx;
            if (w == null) return;
            if (scrollBusy() || switching) { h.postDelayed(this, 150); return; }
            pendingWx = null;
            applyWx(w);
        }
    };

    /** 手指按著、或 0.2 秒內還在捲 (甩動的慣性)。 */
    private boolean scrollBusy() {
        return touching || android.os.SystemClock.uptimeMillis() - lastScrollAt < 200;
    }

    /**
     * 12-02：更新結果貼到畫面會重設好幾個 TextView、整頁重新排版 (很長的一頁，4.1 要幾十 ms)，
     * 在捲動中貼就是一次大掉幀。捲動中先記著，停下來才貼 (只貼最新的一份)。換頁不受影響。
     */
    @Override
    public void onWx(Wx w) {
        if (switching && slideIn == null) {   // T2 換頁動畫中：不重填畫面 (滑定後地點換了，舊地點的結果會被丟掉)
            pendingWx = w;
            h.removeCallbacks(applyPending);
            h.postDelayed(applyPending, 150);
            return;
        }
        if (!switching && slideIn == null && scrollBusy()) {
            pendingWx = w;
            h.removeCallbacks(applyPending);
            h.postDelayed(applyPending, 150);
            return;
        }
        pendingWx = null;
        h.removeCallbacks(applyPending);
        applyWx(w);
    }

    private static void setIfChanged(TextView t, CharSequence s) {
        if (!TextUtils.equals(t.getText(), s)) t.setText(s);   // 一樣的字不重設 (TextView 每次 setText 都會要求重新排版)
    }

    private void applyWx(Wx w) {
        if (!Repo.here(w)) return;   // 換頁前排進來的、上一個地點的資料
        if (slideIn != null) h.post(slideIn);   // 換頁中：新地點的快取到了，滑進來
        if (!switching) prefetchNeighbors(w);
        // 下拉觸發的更新：看到 Repo 真的開始同步、再看到同步結束，才算完成
        if (pullBusy && Repo.syncs > pullSyncs && !Repo.busy) finishPull(w);
        bind(cur, w, w.place, true);
        cur.wx = w;
    }

    /** 把資料填進一頁 (目前那頁，或閒著時先填好的隔壁頁)。 */
    private void bind(Pg p, Wx w, String placeName, boolean main) {
        setIfChanged(p.place, placeName);
        String s;
        if (main && Repo.busy) s = Repo.progress != null ? Repo.progress : L.t("Updating…");   // 例：CWA updated · Open-Meteo…
        else if (w.error != null) s = L.t("Update failed") + (w.syncAt > 0 ? " · " + Fmt.hm(w.syncAt) : "");
        else if (w.syncAt > 0) s = L.p("Updated ", "更新於 ") + Fmt.hm(w.syncAt);
        else s = L.t("Not updated yet");
        setIfChanged(p.status, s);
        p.hero.setWx(w);
        p.hourly.setWx(w);
        p.daily.setWx(w);
        setFold(p.hourSrc, L.p("Temp ", "溫度 ") + w.hTempSrc + L.p("\nChance ", "\n降雨機率 ") + w.popSrc + L.p("\nRain ", "\n雨量 ") + w.hMmSrc);
        setFold(p.radarSrc, L.p("CWA radar · Natural Earth", "氣象署雷達 · Natural Earth"));
        setFold(p.dailySrc, w.dSrc);
        StringBuilder b = new StringBuilder();
        // EVO：更新失敗時把每個來源失敗的原因列在最上面 (4.1 連不上時要靠這個查)
        if (w.error != null) b.append(L.p("Last update failed:\n", "上次更新失敗：\n")).append(w.error).append("\n\n");
        for (String x : w.sources) b.append(x).append('\n');
        setIfChanged(p.sources, b.toString().trim());
    }

    // ------------------------------------------------------------------ 權限
    private void askPermissions() {
        if (Build.VERSION.SDK_INT < 23) {
            Locator.registerPassive(this);
            return;
        }
        ArrayList<String> need = new ArrayList<>();
        if (!Locator.hasPermission(this) && !Prefs.askedLocation()) {
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0
                && !Prefs.bool("askedNotif", false)) {
            need.add("android.permission.POST_NOTIFICATIONS");
            Prefs.put("askedNotif", true);
        }
        if (!need.isEmpty()) {
            Prefs.setAskedLocation();
            requestPermissions(need.toArray(new String[0]), 1);
        } else {
            Locator.registerPassive(this);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        if (Locator.hasPermission(this)) refresh(false);
    }
}
