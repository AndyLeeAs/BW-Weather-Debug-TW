package io.github.andyleeas.wx;

import android.app.Activity;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 所有畫面共用：隱藏狀態列與導覽列（沉浸式 sticky，Android 4.4 以上）。
 * 從螢幕邊緣滑一下會暫時叫出系統列，幾秒後自動再隱藏；回到 App 或重新取得焦點時重新套用。
 * 4.1～4.3 沒有沉浸模式：狀態列由主題 (windowFullscreen) 藏，導覽列保持常亮 (同 EVO 桌面)，
 * 因為 HIDE_NAVIGATION 在這幾版第一下觸控只會把導覽列叫回來，等於每次都吃掉一次點擊。
 */
abstract class BaseActivity extends Activity {
    // SYSTEM_UI_FLAG_IMMERSIVE_STICKY (0x1000) 是 API 19 的常數，直接寫數值，4.1 編譯時不會被 Lint 擋。
    static final int IMMERSIVE = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_FULLSCREEN
            | 0x00001000;

    @SuppressWarnings("deprecation")
    void hideBars() {
        if (Build.VERSION.SDK_INT >= 19) getWindow().getDecorView().setSystemUiVisibility(IMMERSIVE);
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

    @Override
    protected void onResume() {
        super.onResume();
        hideBars();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideBars();
    }
}
