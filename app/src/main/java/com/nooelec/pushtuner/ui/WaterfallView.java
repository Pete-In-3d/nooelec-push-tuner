package com.nooelec.pushtuner.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;

/**
 * Live scrolling RF Waterfall Spectrogram image view (time vs frequency)
 * with ironbow/cyan thermal palette, touch-to-tune, and PNG bitmap export.
 */
public final class WaterfallView extends View {

    private static final int WF_WIDTH = 256;
    private static final int WF_HEIGHT = 180;
    private static final float MIN_DB = -98f;
    private static final float MAX_DB = -15f;

    private final Bitmap bitmap = Bitmap.createBitmap(WF_WIDTH, WF_HEIGHT, Bitmap.Config.ARGB_8888);
    private final int[] pixels = new int[WF_WIDTH * WF_HEIGHT];
    private final int[] palette = new int[256];
    private final Paint paint = new Paint();
    private final Paint centerPaint = new Paint();
    private final Rect srcRect = new Rect(0, 0, WF_WIDTH, WF_HEIGHT);
    private final Rect dstRect = new Rect();

    private SpectrumView.OnFrequencyOffsetSelected offsetListener;
    private int sampleRateHz = 960_000;

    public WaterfallView(Context context) {
        super(context);
        buildPalette();
        for (int i = 0; i < pixels.length; i++) pixels[i] = 0xFF090D14;
        bitmap.setPixels(pixels, 0, WF_WIDTH, 0, 0, WF_WIDTH, WF_HEIGHT);

        centerPaint.setColor(0x8800E5FF);
        centerPaint.setStrokeWidth(2.5f);
    }

    private void buildPalette() {
        for (int i = 0; i < 256; i++) {
            float t = i / 255f;
            int r, g, b;
            if (t < 0.25f) {
                float u = t / 0.25f;
                r = (int) (9 + u * 8);
                g = (int) (13 + u * 35);
                b = (int) (20 + u * 110);
            } else if (t < 0.55f) {
                float u = (t - 0.25f) / 0.30f;
                r = (int) (17 * (1 - u));
                g = (int) (48 + u * 180);
                b = (int) (130 + u * 125);
            } else if (t < 0.80f) {
                float u = (t - 0.55f) / 0.25f;
                r = (int) (u * 255);
                g = (int) (228 - u * 48);
                b = (int) (255 * (1 - u));
            } else {
                float u = (t - 0.80f) / 0.20f;
                r = 255;
                g = (int) (180 + u * 75);
                b = (int) (u * 240);
            }
            palette[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
    }

    public void setOnFrequencyOffsetSelected(SpectrumView.OnFrequencyOffsetSelected listener) {
        this.offsetListener = listener;
    }

    public void pushSpectrumRow(float[] binsDb, int sampleRateHz) {
        if (binsDb == null || binsDb.length < 2) return;
        this.sampleRateHz = sampleRateHz;

        // Scroll existing rows down by 1
        System.arraycopy(pixels, 0, pixels, WF_WIDTH, WF_WIDTH * (WF_HEIGHT - 1));

        for (int x = 0; x < WF_WIDTH; x++) {
            int srcIdx = (x * binsDb.length) / WF_WIDTH;
            float norm = (binsDb[srcIdx] - MIN_DB) / (MAX_DB - MIN_DB);
            int idx = Math.max(0, Math.min(255, Math.round(norm * 255f)));
            pixels[x] = palette[idx];
        }
        bitmap.setPixels(pixels, 0, WF_WIDTH, 0, 0, WF_WIDTH, WF_HEIGHT);
        invalidate();
    }

    public void clear() {
        for (int i = 0; i < pixels.length; i++) pixels[i] = 0xFF090D14;
        bitmap.setPixels(pixels, 0, WF_WIDTH, 0, 0, WF_WIDTH, WF_HEIGHT);
        invalidate();
    }

    public Bitmap exportBitmap() {
        return bitmap.copy(Bitmap.Config.ARGB_8888, false);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        dstRect.set(0, 0, w, h);
        canvas.drawBitmap(bitmap, srcRect, dstRect, paint);
        canvas.drawLine(w * 0.5f, 0, w * 0.5f, h, centerPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_UP && getWidth() > 0 && offsetListener != null) {
            float norm = (event.getX() / getWidth()) - 0.5f;
            offsetListener.onOffsetSelected(Math.round(norm * sampleRateHz));
            return true;
        }
        return true;
    }
}
