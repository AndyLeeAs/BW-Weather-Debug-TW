package io.github.andyleeas.wx;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/**
 * 地名旁邊的下箭頭 (12-05 使用者在選樣頁選的，取代 Change 字樣)：14dp、線寬 1.2dp、圓線頭、灰色 (TER)。
 * 4.x 的 drawPath／圓線頭每次都用 CPU 畫，所以第一次畫成點陣圖，之後只貼圖。不吃觸控 (整行 pr 可以點)。
 */
final class Chevron extends View {
    private Bitmap bmp;
    private final Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG);

    Chevron(Context c) { super(c); }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        bmp = null;
    }

    private Bitmap bmp() {
        int w = getWidth(), h = getHeight();
        if (bmp != null || w <= 0 || h <= 0) return bmp;
        bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        float k = w / 14f;
        Paint p = Ui.stroke(Ui.TER, 1.2f);
        p.setAntiAlias(true);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        Path a = new Path();
        a.moveTo(3.5f * k, 5.5f * k);
        a.lineTo(7f * k, 9f * k);
        a.lineTo(10.5f * k, 5.5f * k);
        c.drawPath(a, p);
        return bmp;
    }

    @Override
    protected void onDraw(Canvas c) {
        Bitmap b = bmp();
        if (b != null) c.drawBitmap(b, 0, 0, bp);
    }
}
