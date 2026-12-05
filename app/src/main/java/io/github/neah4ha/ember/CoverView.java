package io.github.neah4ha.ember;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Path;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.AttributeSet;
import android.view.View;

/** 2:3 book cover with rounded corners; draws a generated cover when the book has none. */
public class CoverView extends View {
    private static final int[] PALETTE = {0xFF5C6BC0, 0xFF26A69A, 0xFFEF6C00, 0xFF8D6E63, 0xFF7E57C2, 0xFF42A5F5, 0xFFD81B60, 0xFF558B2F};
    private Bitmap bitmap;
    private String title = "", author = "";
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF rect = new RectF();
    private final Rect src = new Rect();

    public CoverView(Context c, AttributeSet a) {
        super(c, a);
    }

    public void set(Bitmap b, String title, String author) {
        bitmap = b;
        this.title = title == null ? "" : title;
        this.author = author == null ? "" : author;
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        setMeasuredDimension(width, width * 3 / 2);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        float r = getResources().getDisplayMetrics().density * 6;
        rect.set(0, 0, w, h);
        clip.reset();
        clip.addRoundRect(rect, r, r, Path.Direction.CW);
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        c.save();
        c.clipPath(clip);
        if (bitmap != null && !bitmap.isRecycled()) {
            // centre-crop
            float bw = bitmap.getWidth(), bh = bitmap.getHeight();
            float scale = Math.max(w / bw, h / bh);
            int sw = Math.round(w / scale), sh = Math.round(h / scale);
            int sx = (int) ((bw - sw) / 2), sy = (int) ((bh - sh) / 2);
            src.set(sx, sy, sx + sw, sy + sh);
            c.drawBitmap(bitmap, src, rect, paint);
        } else {
            paint.setColor(PALETTE[Math.abs(title.hashCode()) % PALETTE.length]);
            c.drawRect(rect, paint);
            float d = getResources().getDisplayMetrics().density;
            int pad = Math.round(10 * d);
            text.setColor(0xFFFFFFFF);
            text.setTextSize(15 * d);
            text.setFakeBoldText(true);
            StaticLayout t = new StaticLayout(title, text, w - 2 * pad, Layout.Alignment.ALIGN_NORMAL, 1.1f, 0, false);
            c.save();
            c.translate(pad, pad * 1.5f);
            c.clipRect(0, 0, w - 2 * pad, h * 0.65f);
            t.draw(c);
            c.restore();
            text.setTextSize(11 * d);
            text.setFakeBoldText(false);
            StaticLayout a = new StaticLayout(author, text, w - 2 * pad, Layout.Alignment.ALIGN_NORMAL, 1f, 0, false);
            c.save();
            c.translate(pad, h - pad - a.getHeight());
            a.draw(c);
            c.restore();
        }
        c.restore();
    }
}
