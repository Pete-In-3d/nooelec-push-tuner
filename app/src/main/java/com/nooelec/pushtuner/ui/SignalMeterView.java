package com.nooelec.pushtuner.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * Segmented LED-style S-Meter bar with live squelch threshold marker.
 */
public final class SignalMeterView extends View {
    private static final int SEGMENTS = 24;
    private static final float MIN_DB = -98f;
    private static final float MAX_DB = -15f;

    private final Paint segPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private float signalDb = -95f;
    private float squelchDb = -65f;

    public SignalMeterView(Context context) {
        super(context);
        markerPaint.setColor(UiHelpers.ACCENT_AMBER);
        markerPaint.setStrokeWidth(UiHelpers.dp(context, 2.5f));
    }

    public void setLevels(float signalDb, float squelchDb) {
        this.signalDb = signalDb;
        this.squelchDb = squelchDb;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float gap = UiHelpers.dp(getContext(), 2.5f);
        float segW = (w - gap * (SEGMENTS - 1)) / SEGMENTS;
        float normSig = Math.max(0f, Math.min(1f, (signalDb - MIN_DB) / (MAX_DB - MIN_DB)));
        int litCount = Math.round(normSig * SEGMENTS);

        float radius = UiHelpers.dp(getContext(), 2f);
        float top = UiHelpers.dp(getContext(), 2f);
        float bottom = h - UiHelpers.dp(getContext(), 2f);

        for (int i = 0; i < SEGMENTS; i++) {
            float left = i * (segW + gap);
            rect.set(left, top, left + segW, bottom);

            if (i < litCount) {
                if (i < 13) {
                    segPaint.setColor(UiHelpers.ACCENT_CYAN);
                } else if (i < 19) {
                    segPaint.setColor(UiHelpers.ACCENT_GREEN);
                } else {
                    segPaint.setColor(UiHelpers.ACCENT_AMBER);
                }
            } else {
                segPaint.setColor(0xFF1D293B);
            }
            canvas.drawRoundRect(rect, radius, radius, segPaint);
        }

        if (squelchDb > -98f) {
            float normSq = Math.max(0f, Math.min(1f, (squelchDb - MIN_DB) / (MAX_DB - MIN_DB)));
            float x = normSq * w;
            canvas.drawLine(x, 0, x, h, markerPaint);
        }
    }
}
