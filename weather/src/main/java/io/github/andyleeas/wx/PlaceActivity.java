package io.github.andyleeas.wx;

import android.content.ClipData;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.text.InputType;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Locale;

import io.github.andyleeas.wx.Places.P;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 選地點：目前位置／搜尋台灣地名（OSM Nominatim，失敗再用 Open-Meteo）／最近／常用。
 * 長按任何地點可以拖曳：拖到「常用」加入常用；常用裡的地點上下拖曳可以排序 (其他列即時讓位)；
 * 拖動時上方搜尋列變成刪除區，拖過去放開就刪掉。
 * 選了手動地點之後，背景與被動定位都不會再覆蓋它，直到切回「目前位置」。
 */
public final class PlaceActivity extends BaseActivity {
    static final int REQ = 11;

    private EditText q;
    private LinearLayout results, recent, fav, searchRow;
    private TextView hint, recentLabel, favLabel, trash, favEmpty;
    private LinearLayout outerBox;

    /** 拖曳中的項目與它的來源清單（Places.RECENT / Places.FAV / null = 搜尋結果）。 */
    private static final class Drag {
        final P p;
        final String from;
        Drag(P p, String from) { this.p = p; this.from = from; }
    }
    private final Handler h = new Handler();
    /** 常用排序中：被拖的那一列 (留在清單裡當空位，透明)；放開或刪除時清掉。 */
    private View sortRow;
    private boolean sortDeleted;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private int seq;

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
        sv.setFillViewport(true); // 讓「常用」以下一直到螢幕底都能放
        sv.addView(outer);
        outerBox = outer;
        // 拖曳放下：落點在「常用」標題以下（含下方空白）就加入常用；刪除區自己另外處理
        outer.setOnDragListener(new View.OnDragListener() {
            @Override public boolean onDrag(View v, DragEvent e) { return onPageDrag(e); }
        });
        outer.addView(pageHeader(L.t("Places")));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(20), 0, Ui.dp(20), 0);
        outer.addView(col);

        boolean manual = Prefs.bool("manual", false);
        TextView auto = row(col, (manual ? "　　" : "●　") + L.t("Current location"), null, !manual);
        auto.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Places.applyAuto();
                setResult(RESULT_OK);
                finish();
            }
        });

        LinearLayout sr = new LinearLayout(this);
        sr.setOrientation(LinearLayout.HORIZONTAL);
        sr.setGravity(Gravity.CENTER_VERTICAL);
        sr.setPadding(0, Ui.dp(24), 0, 0);
        q = new EditText(this);
        q.setSingleLine(true);
        q.setTextColor(Ui.WHITE);
        q.setHintTextColor(Ui.TER);
        q.setTextSize(16);
        q.setTypeface(Ui.regular);
        q.setHint(L.t("Search places"));
        Ui.field(q);
        q.setInputType(InputType.TYPE_CLASS_TEXT);
        q.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        q.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int id, KeyEvent e) {
                if (id == EditorInfo.IME_ACTION_SEARCH || (e != null && e.getKeyCode() == KeyEvent.KEYCODE_ENTER)) { search(); return true; }
                return false;
            }
        });
        sr.addView(q, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView go = Ui.tv(this, 15, Ui.BLACK, Ui.medium);
        go.setText(L.t("Search"));
        go.setBackgroundColor(Ui.WHITE);
        go.setPadding(Ui.dp(16), Ui.dp(10), Ui.dp(16), Ui.dp(10));
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { search(); }
        });
        sr.addView(go);
        searchRow = sr;
        FrameLayout sf = new FrameLayout(this);
        sf.addView(sr);
        trash = Ui.tv(this, 15, Ui.WHITE, Ui.medium);
        trash.setText(L.t("Drag here to delete"));
        trash.setGravity(Gravity.CENTER);
        trash.setVisibility(View.GONE);
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(52));
        tl.topMargin = Ui.dp(24);
        sf.addView(trash, tl);
        trashStyle(false);
        trash.setOnDragListener(new View.OnDragListener() {
            @Override public boolean onDrag(View v, DragEvent e) { return onTrashDrag(e); }
        });
        col.addView(sf);

        hint = Ui.tv(this, 12, Ui.TER, Ui.regular);
        hint.setPadding(0, Ui.dp(8), 0, 0);
        col.addView(hint);
        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        col.addView(results);

        recentLabel = label(col, L.t("Recent"));
        recent = new LinearLayout(this);
        recent.setOrientation(LinearLayout.VERTICAL);
        col.addView(recent);

        favLabel = label(col, L.t("Favorites"));
        fav = new LinearLayout(this);
        fav.setOrientation(LinearLayout.VERTICAL);
        col.addView(fav);
        favEmpty = Ui.tv(this, 13, Ui.TER, Ui.regular);
        favEmpty.setText(L.t("Long-press a place and drag it here"));
        favEmpty.setGravity(Gravity.CENTER);
        GradientDrawable eg = new GradientDrawable();   // 虛線框：常用是空的時候的放置提示
        eg.setCornerRadius(Ui.dp(6));
        eg.setStroke(Math.max(1, Ui.dp(1)), Ui.FAINT, Ui.dp(4), Ui.dp(4));
        favEmpty.setBackground(eg);
        rebuild();
        // 之後的增刪都用動畫：新項目展開＋淡入，刪除的項目收合＋淡出，其他項目平滑移位
        animate(recent);
        animate(fav);
        animate(col);

        setContentView(sv);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        io.shutdownNow();
    }

    private TextView row(LinearLayout col, String main, String sub, boolean on) {
        TextView t = Ui.tv(this, 16, on ? Ui.WHITE : Ui.SEC, Ui.regular);
        if (sub == null || sub.length() == 0) {
            t.setText(main);
        } else {
            // 第二行（縣市）只用來分辨同名地點：小一號、灰色
            android.text.SpannableString sp = new android.text.SpannableString(main + "\n" + sub);
            sp.setSpan(new android.text.style.RelativeSizeSpan(0.75f), main.length(), sp.length(), 0);
            sp.setSpan(new android.text.style.ForegroundColorSpan(Ui.TER), main.length(), sp.length(), 0);
            t.setText(sp);
        }
        t.setLineSpacing(Ui.dp(4), 1f);
        t.setPadding(0, Ui.dp(14), 0, Ui.dp(14));
        col.addView(t);
        return t;
    }

    private TextView label(LinearLayout col, String s) {
        TextView l = Ui.tv(this, 13, Ui.SEC, Ui.medium);
        l.setText(s);
        l.setPadding(0, Ui.dp(28), 0, Ui.dp(4));
        col.addView(l);
        return l;
    }

    private void addPlace(LinearLayout into, final P p, boolean on, final String from) {
        final TextView t = row(into, (on ? "●　" : "　　") + p.name, p.sub == null ? null : "　　" + p.sub, true);
        t.setTag(p);
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { choose(p); }
        });
        t.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                startDragCompat(t, new Drag(p, from));
                return true;
            }
        });
    }

    @SuppressWarnings("deprecation")
    private void startDragCompat(View v, Drag d) {
        ClipData data = ClipData.newPlainText("place", d.p.name);
        View.DragShadowBuilder sh = new View.DragShadowBuilder(v);
        boolean ok = android.os.Build.VERSION.SDK_INT >= 24 ? v.startDragAndDrop(data, sh, d, 0) : v.startDrag(data, sh, d, 0);
        if (ok) {
            showTrash(true);
            if (Places.FAV.equals(d.from)) {
                // 常用排序：原本那列留著當空位 (影子跟著手指)，其他列依手指位置讓位
                sortRow = v;
                sortDeleted = false;
                fav.setLayoutTransition(null);   // 讓位用自己的位移動畫，避免 LayoutTransition 把移動當成刪除＋新增
                v.animate().alpha(0f).setDuration(120).start();
            }
        }
    }

    /** 重畫「最近」與「常用」兩個清單（目前選中的地點前面有 ●）。 */
    private void rebuild() {
        boolean manual = Prefs.bool("manual", false);
        String cur = manual ? Prefs.str("geoName") : null;
        recent.removeAllViews();
        ArrayList<P> rs = Places.recents();
        for (P p : rs) addPlace(recent, p, cur != null && cur.equals(p.name), Places.RECENT);
        recentLabel.setVisibility(rs.isEmpty() ? View.GONE : View.VISIBLE);
        fav.removeAllViews();
        ArrayList<P> fs = Places.favs();
        for (P p : fs) addPlace(fav, p, cur != null && cur.equals(p.name), Places.FAV);
        if (fs.isEmpty()) {
            fav.addView(favEmpty, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(56)));
        }
    }

    // ------------------------------------------------------------------ 動畫
    /** 清單增刪的過渡：出現＝由上方 8dp 滑入＋淡入，消失＝縮小一點＋淡出，其餘項目平滑移位。 */
    private void animate(ViewGroup g) {
        android.animation.LayoutTransition t = new android.animation.LayoutTransition();
        android.animation.ObjectAnimator in = android.animation.ObjectAnimator.ofPropertyValuesHolder((Object) null,
                android.animation.PropertyValuesHolder.ofFloat("alpha", 0f, 1f),
                android.animation.PropertyValuesHolder.ofFloat("translationY", -Ui.dpf(8), 0f));
        android.animation.ObjectAnimator out = android.animation.ObjectAnimator.ofPropertyValuesHolder((Object) null,
                android.animation.PropertyValuesHolder.ofFloat("alpha", 1f, 0f),
                android.animation.PropertyValuesHolder.ofFloat("scaleX", 1f, 0.96f),
                android.animation.PropertyValuesHolder.ofFloat("scaleY", 1f, 0.96f));
        t.setAnimator(android.animation.LayoutTransition.APPEARING, in);
        t.setAnimator(android.animation.LayoutTransition.DISAPPEARING, out);
        t.setDuration(220);
        t.setInterpolator(android.animation.LayoutTransition.APPEARING, Fold.curve());
        t.setInterpolator(android.animation.LayoutTransition.DISAPPEARING, Fold.curve());
        t.setInterpolator(android.animation.LayoutTransition.CHANGE_APPEARING, Fold.curve());
        t.setInterpolator(android.animation.LayoutTransition.CHANGE_DISAPPEARING, Fold.curve());
        t.setStartDelay(android.animation.LayoutTransition.APPEARING, 60);
        t.setStartDelay(android.animation.LayoutTransition.CHANGE_DISAPPEARING, 60);
        t.enableTransitionType(android.animation.LayoutTransition.CHANGING);
        g.setLayoutTransition(t);
    }

    /** 刪掉清單裡的某一列（不重建整個清單）；清空時補上提示或藏起標題。 */
    private void removeRow(LinearLayout box, P p) {
        for (int i = box.getChildCount() - 1; i >= 0; i--) {
            View v = box.getChildAt(i);
            if (v.getTag() instanceof P && ((P) v.getTag()).same(p)) box.removeView(v);
        }
        boolean empty = true;
        for (int i = 0; i < box.getChildCount(); i++) if (box.getChildAt(i).getTag() instanceof P) empty = false;
        if (box == fav && empty && favEmpty.getParent() == null) {
            fav.addView(favEmpty, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(56)));
        }
        if (box == recent && empty) recentLabel.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------------ 拖曳
    private void showTrash(boolean on) {
        trash.setVisibility(on ? View.VISIBLE : View.GONE);
        searchRow.setVisibility(on ? View.INVISIBLE : View.VISIBLE);
        trashStyle(false);
    }

    /** 刪除區：平常是細框，拖到上面時整塊反白。 */
    private void trashStyle(boolean hover) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(Ui.dp(6));
        if (hover) g.setColor(Ui.WHITE); else g.setStroke(Math.max(1, Ui.dp(1)), Ui.SEC);
        trash.setBackground(g);
        trash.setTextColor(hover ? Ui.BLACK : Ui.WHITE);
        trash.setText(hover ? L.t("Release to delete") : L.t("Drag here to delete"));
    }

    private boolean onTrashDrag(DragEvent e) {
        switch (e.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED: return true;
            case DragEvent.ACTION_DRAG_ENTERED: trashStyle(true); return true;
            case DragEvent.ACTION_DRAG_EXITED: trashStyle(false); return true;
            case DragEvent.ACTION_DROP: {
                Object o = e.getLocalState();
                if (o instanceof Drag && ((Drag) o).from != null) {
                    Drag d = (Drag) o;
                    Places.remove(d.from, d.p);
                    if (Places.FAV.equals(d.from)) { sortDeleted = true; endSort(); }
                    removeRow(Places.FAV.equals(d.from) ? fav : recent, d.p);
                }
                return true;
            }
            case DragEvent.ACTION_DRAG_ENDED: showTrash(false); endSort(); return true;
        }
        return true;
    }

    /** 排序結束：空位那列淡回來，依畫面上的順序存檔，恢復增刪動畫。 */
    private void endSort() {
        if (sortRow == null) return;
        View v = sortRow;
        sortRow = null;
        if (!sortDeleted) {
            v.animate().alpha(1f).setDuration(160).start();
            ArrayList<P> order = new ArrayList<>();
            for (int i = 0; i < fav.getChildCount(); i++) {
                Object t = fav.getChildAt(i).getTag();
                if (t instanceof P) order.add((P) t);
            }
            Places.saveFavs(order);
        }
        animate(fav);
    }

    /** 手指在常用區上下移動：算出應該插在第幾列，把空位移過去，其他列用位移動畫滑到新位置。 */
    private void sortMove(float y) {
        int n = fav.getChildCount();
        if (n < 2) return;
        float base = topIn(fav, outerBox);
        int from = fav.indexOfChild(sortRow), to = 0;
        for (int i = 0; i < n; i++) {
            View c = fav.getChildAt(i);
            if (c == sortRow) continue;
            if (y > base + c.getTop() + c.getHeight() / 2f) to++;
        }
        if (to == from || from < 0) return;
        final int[] old = new int[n];
        final View[] kids = new View[n];
        for (int i = 0; i < n; i++) { kids[i] = fav.getChildAt(i); old[i] = kids[i].getTop() + Math.round(kids[i].getTranslationY()); }
        fav.removeViewAt(from);
        fav.addView(sortRow, to);
        fav.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                fav.getViewTreeObserver().removeOnPreDrawListener(this);
                for (int i = 0; i < kids.length; i++) {
                    View c = kids[i];
                    if (c == sortRow) continue;
                    float d = old[i] - c.getTop();
                    if (Math.abs(d) < 0.5f) continue;
                    c.setTranslationY(d);
                    c.animate().translationY(0f).setDuration(200).setInterpolator(Fold.curve()).start();
                }
                return true;
            }
        });
    }

    private boolean onPageDrag(DragEvent e) {
        if (e.getAction() == DragEvent.ACTION_DRAG_STARTED) return true;
        if (e.getAction() == DragEvent.ACTION_DRAG_LOCATION) {
            if (sortRow != null && e.getY() >= topIn(favLabel, outerBox)) sortMove(e.getY());
            return true;
        }
        if (e.getAction() != DragEvent.ACTION_DROP) return true;
        Object o = e.getLocalState();
        if (!(o instanceof Drag) || Places.FAV.equals(((Drag) o).from)) return true;
        if (e.getY() >= topIn(favLabel, outerBox) && Places.addFav(((Drag) o).p)) {
            fav.removeView(favEmpty);
            boolean manual = Prefs.bool("manual", false);
            String cur = manual ? Prefs.str("geoName") : null;
            P p = ((Drag) o).p;
            addPlace(fav, p, cur != null && cur.equals(p.name), Places.FAV);
        }
        return true;
    }

    /** v 的上緣在 ancestor 座標系裡的位置。 */
    private static float topIn(View v, View ancestor) {
        float y = 0;
        View c = v;
        while (c != null && c != ancestor) {
            y += c.getTop();
            c = c.getParent() instanceof View ? (View) c.getParent() : null;
        }
        return y;
    }

    private void choose(P p) {
        Places.apply(p);
        Places.remember(p);
        setResult(RESULT_OK);
        finish();
    }

    // ------------------------------------------------------------------ 搜尋
    private void search() {
        final String s = q.getText().toString().trim();
        if (s.length() == 0) return;
        InputMethodManager im = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(q.getWindowToken(), 0);
        hint.setText(L.t("Searching…"));
        results.removeAllViews();
        final int my = ++seq;
        io.execute(new Runnable() {
            @Override public void run() {
                // 12-10：先找離線的鄉鎮／測站 (Towns)，找不到而且設定開了「上網查地名」才問 Nominatim／Open-Meteo
                ArrayList<P> out = Towns.search(s);
                if (out.isEmpty() && Towns.online()) out = nominatim(s);
                if (out.isEmpty() && Towns.online()) out = openMeteo(s);
                final ArrayList<P> f = out;
                final String none = !out.isEmpty() ? "" : Towns.online() ? L.t("Nothing found")
                        : !Towns.ready() ? L.p("Place search needs a CWA API key, or turn on Online place search in Settings",
                                "地點搜尋要有氣象署金鑰，或在設定打開「上網查地名」")
                        : L.p("Nothing found. Turn on Online place search in Settings to search landmarks",
                                "找不到。要搜尋地標可以在設定打開「上網查地名」");
                h.post(new Runnable() {
                    @Override public void run() {
                        if (my != seq || isFinishing()) return;
                        results.removeAllViews();
                        hint.setText(none);
                        for (P p : f) addPlace(results, p, false, null);
                    }
                });
            }
        });
    }

    private static ArrayList<P> nominatim(String s) {
        ArrayList<P> out = new ArrayList<>();
        try {
            String url = "https://nominatim.openstreetmap.org/search?format=jsonv2&countrycodes=tw&accept-language=zh-TW&limit=10&q="
                    + URLEncoder.encode(s, "UTF-8");
            JSONArray a = new JSONArray(Net.get(url));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                P p = new P();
                p.lat = o.optDouble("lat", Double.NaN);
                p.lon = o.optDouble("lon", Double.NaN);
                if (Double.isNaN(p.lat) || Double.isNaN(p.lon) || !Geo.inTaiwan(p.lat, p.lon)) continue;
                String dn = o.optString("display_name", "");
                p.name = o.optString("name", "");
                if (p.name.length() == 0) p.name = dn.split(",")[0].trim();
                p.sub = shorten(dn, p.name);
                boolean dup = false;
                for (P x : out) if (x.name.equals(p.name) && Geo.km(x.lat, x.lon, p.lat, p.lon) < 1) dup = true;
                if (!dup) out.add(p);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static ArrayList<P> openMeteo(String s) {
        ArrayList<P> out = new ArrayList<>();
        try {
            String url = "https://geocoding-api.open-meteo.com/v1/search?count=10&language=zh&format=json&countryCode=TW&name="
                    + URLEncoder.encode(s, "UTF-8");
            JSONArray a = new JSONObject(Net.get(url)).optJSONArray("results");
            if (a == null) return out;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                P p = new P();
                p.name = o.optString("name");
                p.lat = o.optDouble("latitude");
                p.lon = o.optDouble("longitude");
                p.sub = o.optString("admin1", "");
                if (Geo.inTaiwan(p.lat, p.lon)) out.add(p);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** "信義區, 臺北市, 110, 臺灣" → "臺北市"（去掉名稱本身、郵遞區號與國名）。 */
    private static String shorten(String dn, String name) {
        StringBuilder b = new StringBuilder();
        for (String part : dn.split(",")) {
            String x = part.trim();
            if (x.length() == 0 || x.equals(name) || x.equals("臺灣") || x.equals("台灣") || x.matches("\\d+")) continue;
            if (b.length() > 0) b.append(", ");
            b.append(x);
        }
        return b.toString();
    }

}
