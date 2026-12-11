package io.github.andyleeas.wx;

import android.app.Activity;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 所有畫面共用：系統列、共用頁首、右滑返回、換語言後重建。
 *
 * 系統列 (12-10 使用者)：設定頁 Hide status bar／Hide navigation bar。EVO 裡的天氣預設都藏 (同原本)，
 * 單獨版預設都不藏。19+ 用沉浸 sticky (從邊緣滑一下暫時叫出)；4.1～4.3 沒有沉浸模式：狀態列用 FLAG_FULLSCREEN，
 * 導覽列一律常亮 (HIDE_NAVIGATION 在這幾版第一下觸控只會把導覽列叫回來，等於每次都吃掉一次點擊)。
 *
 * 右滑返回 (12-10 使用者：四小格的細項頁都要能右滑返回；設定、地點頁也一起)：主畫面以外的頁面，
 * 手指往右拖 (橫向明顯大於直向) 整頁跟著手指，放開過 1/3 寬或往右甩就關掉，不然彈回。
 * 子頁的視窗是半透明的 (`WxTheme.Sub`)，拖的時候看得到底下的主畫面。長按之後 (地點頁的拖曳)、
 * 從輸入框開始的拖動不算。
 */
abstract class BaseActivity extends Activity {
    // SYSTEM_UI_FLAG_IMMERSIVE_STICKY (0x1000) 是 API 19 的常數，直接寫數值，4.1 編譯時不會被 Lint 擋。
    static final int STICKY = 0x00001000;

    static boolean hideStatus() { return Prefs.bool("hideStatus", !L.standalone()); }

    static boolean hideNav() { return Prefs.bool("hideNav", !L.standalone()); }

    @SuppressWarnings("deprecation")
    void hideBars() {
        boolean hs = hideStatus(), hn = hideNav() && Build.VERSION.SDK_INT >= 19;
        if (hs) getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if (Build.VERSION.SDK_INT < 19) return;
        int f = 0;
        if (hs) f |= View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        if (hn) f |= View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (f != 0) f |= View.SYSTEM_UI_FLAG_LAYOUT_STABLE | STICKY;
        getWindow().getDecorView().setSystemUiVisibility(f);
    }

    /** 共用頁首：左上角返回箭頭＋標題。 */
    View pageHeader(String title) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(6), Ui.dp(8), Ui.dp(20), Ui.dp(8));
        TextView back = Ui.tv(this, 30, Ui.WHITE, Ui.light);
        back.setText("‹");
        back.setGravity(Gravity.CENTER);
        back.setPadding(0, 0, 0, Ui.dp(3));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        r.addView(back, new LinearLayout.LayoutParams(Ui.dp(44), Ui.dp(44)));
        TextView t = Ui.tv(this, 22, Ui.WHITE, Ui.medium);
        t.setText(title);
        r.addView(t);
        return r;
    }

    private String createdSig;

    /** 改了就要整頁重建的設定：語言、雷達要不要顯示。 */
    private static String uiSig() { return (L.zh() ? "zh" : "en") + "|" + Prefs.bool("showRadar", true); }

    @Override
    protected void onCreate(android.os.Bundle b) {
        super.onCreate(b);
        createdSig = uiSig();
        hideBars();   // 在畫面出來之前就定好，不會先閃一下狀態列
    }

    /**
     * 子頁的視窗一定要是半透明的 (12-10 使用者回報：右滑返回快速拖時畫面殘影，要極慢才正常)。
     * 原因：細項頁自己 setBackgroundDrawable(null)，系統把「沒有背景」當成不透明視窗 (PixelFormat.OPAQUE)，
     * 不透明的視窗每格不會先清掉，內容平移後露出來的那條保留上一格的畫面 → 拖越快殘影越寬
     * (慢慢拖時露出來的是頁面左邊的黑邊，看起來正常)。這裡在子頁建好畫面後，一律換回透明背景＋半透明格式。
     */
    @Override
    protected void onPostCreate(android.os.Bundle b) {
        super.onPostCreate(b);
        if (swipeBack()) {
            getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));   // 全透明，不會真的畫
            getWindow().setFormat(android.graphics.PixelFormat.TRANSLUCENT);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideBars();
        if (!uiSig().equals(createdSig)) {   // 設定頁換了語言、雷達開關：整頁重建
            createdSig = uiSig();
            recreate();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideBars();
    }

    // ------------------------------------------------------------------ 右滑返回

    /** 主畫面自己有左右換頁，不用這個。 */
    boolean swipeBack() { return true; }

    private float sx, sy;
    private long downAt;
    private boolean decided, dragging, closing;
    private VelocityTracker vt;

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (!swipeBack() || closing) return closing || super.dispatchTouchEvent(e);
        View page = findViewById(android.R.id.content);
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            sx = e.getRawX();
            sy = e.getRawY();
            downAt = e.getEventTime();
            dragging = false;
            decided = editableAt(page, e.getRawX(), e.getRawY());   // 從輸入框開始：留給選字
            if (vt != null) vt.recycle();
            vt = VelocityTracker.obtain();
        }
        if (vt != null) {
            MotionEvent r = MotionEvent.obtain(e);
            r.setLocation(e.getRawX(), e.getRawY());   // 頁面跟著手指動，速度要用螢幕座標
            vt.addMovement(r);
            r.recycle();
        }
        if (a == MotionEvent.ACTION_MOVE && !decided) {
            float dx = e.getRawX() - sx, dy = e.getRawY() - sy;
            int slop = ViewConfiguration.get(this).getScaledTouchSlop();
            if (e.getEventTime() - downAt > ViewConfiguration.getLongPressTimeout()) {
                decided = true;   // 長按之後的拖動 (地點頁拖到常用) 不算
            } else if (Math.abs(dx) > slop || Math.abs(dy) > slop) {
                decided = true;
                if (dx > slop && dx > Math.abs(dy) * 2) {
                    dragging = true;
                    sx = e.getRawX();   // 從這裡開始跟手，不會突然跳一段
                    MotionEvent c = MotionEvent.obtain(e);
                    c.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(c);   // 底下的捲動、按鈕放掉這一下
                    c.recycle();
                    page.setLayerType(View.LAYER_TYPE_HARDWARE, null);
                }
            }
        }
        if (dragging) {
            float x = Math.max(0f, e.getRawX() - sx);
            if (a == MotionEvent.ACTION_MOVE) {
                page.setTranslationX(x);
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                dragging = false;
                float v = 0;
                if (vt != null) { vt.computeCurrentVelocity(1000); v = vt.getXVelocity(); }
                int w = page.getWidth();
                boolean go = a == MotionEvent.ACTION_UP && (x > w / 3f || v > Ui.dp(800)) && v > -Ui.dp(300);
                if (go) {
                    closing = true;
                    long ms = (long) Math.max(120, Math.min(260, 260 * (w - x) / Math.max(1f, w)));
                    page.animate().translationX(w).setDuration(ms).setInterpolator(new DecelerateInterpolator())
                            .withEndAction(new Runnable() {
                                @Override public void run() {
                                    finish();
                                    overridePendingTransition(0, 0);
                                }
                            });
                } else {
                    final View pg = page;
                    page.animate().translationX(0).setDuration(200).setInterpolator(new DecelerateInterpolator())
                            .withEndAction(new Runnable() {
                                @Override public void run() { pg.setLayerType(View.LAYER_TYPE_NONE, null); }
                            });
                }
            }
            return true;
        }
        return super.dispatchTouchEvent(e);
    }

    /** 螢幕座標 (x, y) 是不是落在看得到的輸入框上。 */
    private static boolean editableAt(View v, float x, float y) {
        if (v == null || v.getVisibility() != View.VISIBLE) return false;
        int[] p = new int[2];
        v.getLocationOnScreen(p);
        if (x < p[0] || y < p[1] || x >= p[0] + v.getWidth() || y >= p[1] + v.getHeight()) return false;
        if (v instanceof EditText) return true;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = g.getChildCount() - 1; i >= 0; i--) if (editableAt(g.getChildAt(i), x, y)) return true;
        }
        return false;
    }
}
