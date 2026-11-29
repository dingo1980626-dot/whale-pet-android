package com.dsh.whalepet;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;

/** 画当前帧；换动作时做一次短交叉淡入，避免姿势突变。 */
public final class PetView extends View {
    private static final long FADE_MS = 150L;

    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Rect rect = new Rect();
    private Bitmap frame;
    private Bitmap previous;
    private long fadeStart;

    public PetView(Context context) {
        super(context);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
    }

    public void setFrame(Bitmap bitmap, boolean fade) {
        if (bitmap == frame) return;
        if (fade && frame != null && !frame.isRecycled()) {
            previous = frame;
            fadeStart = SystemClock.uptimeMillis();
        } else {
            previous = null;
        }
        frame = bitmap;
        invalidate();
    }

    public void setFrame(Bitmap bitmap) {
        setFrame(bitmap, false);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        Bitmap current = frame;
        if (current == null || current.isRecycled()) return;
        rect.set(0, 0, getWidth(), getHeight());

        Bitmap fading = previous;
        if (fading != null && !fading.isRecycled()) {
            float k = (SystemClock.uptimeMillis() - fadeStart) / (float) FADE_MS;
            if (k >= 1f) {
                previous = null;
            } else {
                paint.setAlpha((int) (255 * (1f - k)));
                canvas.drawBitmap(fading, null, rect, paint);
                paint.setAlpha((int) (255 * k));
                canvas.drawBitmap(current, null, rect, paint);
                paint.setAlpha(255);
                postInvalidateOnAnimation();
                return;
            }
        }
        paint.setAlpha(255);
        canvas.drawBitmap(current, null, rect, paint);
    }
}
