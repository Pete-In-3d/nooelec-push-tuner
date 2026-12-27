package com.nooelec.pushtuner.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.view.View;

/**
 * Live progressive radio picture canvas for SSTV color images, HF WEFAX weather maps,
 * and APT weather satellite strips, with a glowing active scanline indicator and PNG export.
 */
public final class RadioImageView extends View {

    private final Paint bgPaint = new Paint();
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint scanlinePaint = new Paint();
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect dstRect = new Rect();

    private Bitmap bitmap;
    private int currentLine = 0;
    private int imgHeight = 0;
    private String emptyMessage = "Waiting for radio picture signal...\nTune ISS SSTV (145.800) or HF WEFAX (8.682)";

    public RadioImageView(Context context) {
        super(context);
        bgPaint.setColor(0xFF0A0F18);
        scanlinePaint.setColor(UiHelpers.ACCENT_CYAN);
        scanlinePaint.setStrokeWidth(3f);

        hintPaint.setColor(UiHelpers.TEXT_SECONDARY);
        hintPaint.setTextSize(UiHelpers.dp(context, 13f));
        hintPaint.setTextAlign(Paint.Align.CENTER);
        hintPaint.setTypeface(Typeface.DEFAULT_BOLD);
    }

    public void updateFrame(int[] argbPixels, int width, int height, int line) {
        if (width <= 0 || height <= 0 || argbPixels == null) return;
        if (bitmap == null || bitmap.getWidth() != width || bitmap.getHeight() != height) {
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        }
        bitmap.setPixels(argbPixels, 0, width, 0, 0, width, height);
        this.currentLine = line;
        this.imgHeight = height;
        invalidate();
    }

    public void clear(String hint) {
        this.bitmap = null;
        this.currentLine = 0;
        this.imgHeight = 0;
        if (hint != null) this.emptyMessage = hint;
        invalidate();
    }

    public Bitmap exportBitmap() {
        return bitmap != null ? bitmap.copy(Bitmap.Config.ARGB_8888, false) : null;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        canvas.drawRect(0, 0, w, h, bgPaint);

        if (bitmap == null) {
            String[] lines = emptyMessage.split("\n");
            float y = h * 0.5f - (lines.length - 1) * UiHelpers.dp(getContext(), 10f);
            for (String line : lines) {
                canvas.drawText(line, w * 0.5f, y, hintPaint);
                y += UiHelpers.dp(getContext(), 20f);
            }
            return;
        }

        // Fit bitmap preserving aspect ratio inside view
        float aspect = (float) bitmap.getWidth() / (float) bitmap.getHeight();
        int drawW = w;
        int drawH = Math.round(w / aspect);
        if (drawH > h) {
            drawH = h;
            drawW = Math.round(h * aspect);
        }
        int left = (w - drawW) / 2;
        int top = (h - drawH) / 2;
        dstRect.set(left, top, left + drawW, top + drawH);
        canvas.drawBitmap(bitmap, null, dstRect, bmpPaint);

        if (imgHeight > 0 && currentLine > 0) {
            int wrappedLine = currentLine % imgHeight;
            float scanY = top + (wrappedLine / (float) imgHeight) * drawH;
            canvas.drawLine(left, scanY, left + drawW, scanY, scanlinePaint);
        }
    }
}
