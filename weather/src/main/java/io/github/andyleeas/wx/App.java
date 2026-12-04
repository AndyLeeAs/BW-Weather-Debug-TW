package io.github.andyleeas.wx;

import android.app.Application;
import android.content.Context;

public final class App extends Application {
    static Context ctx;

    @Override
    public void onCreate() {
        super.onCreate();
        ensure(this);
    }

    /** 完整版 (BS-test) 沒有用這個 Application，由 SuiteApp 在 :wx 行程呼叫。 */
    public static void init(Application a) { ensure(a); }

    /** 初始化只做一次；WxProvider 的查詢可能比 onCreate 先到，所以兩邊都呼叫。 */
    static synchronized void ensure(Context c) {
        if (ctx != null) return;
        Context a = c.getApplicationContext();
        Ui.init(a);
        Prefs.init(a);
        Net.init(a);
        ctx = a;
    }
}
