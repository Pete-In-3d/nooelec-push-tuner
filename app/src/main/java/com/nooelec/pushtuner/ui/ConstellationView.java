package com.nooelec.pushtuner.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

/**
 * Live 72k/80k QPSK Constellation scope for Meteor-M2-3 / Meteor-M2-4 LRPT weather satellites
 * on 137.900 / 137.100 MHz so you can aim your antenna for crisp 4-cluster lock while recording IQ.
 */
public final class ConstellationView extends View {

    private final Paint bgPaint = new Paint();
    private final Paint axisPaint = new Paint();
    private final Paint targetPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private float[] ptsI = new float[0];
    private float[] ptsQ = new float[0];
    private int count = 0;
    private float snrDb = 0f;
    private boolean locked = false;

    public ConstellationView(Context context) {
        super(context);
        bgPaint.setColor(0xFF0A0F18);
        axisPaint.setColor(0xFF1F2E44);
        axisPaint.setStrokeWidth(2f);

        targetPaint.setColor(0x44FFB300);
        targetPaint.setStyle(Paint.Style.STROKE);
        targetPaint.setStrokeWidth(2f);

        dotPaint.setColor(UiHelpers.ACCENT_CYAN);
        dotPaint.setStyle(Paint.Style.FILL);

        textPaint.setColor(UiHelpers.ACCENT_AMBER);
        textPaint.setTextSize(UiHelpers.dp(context, 13f));
        textPaint.setTypeface(Typeface.MONOSPACE);
        textPaint.setFakeBoldText(true);

        subTextPaint.setColor(UiHelpers.TEXT_SECONDARY);
        subTextPaint.setTextSize(UiHelpers.dp(context, 10.5f));
    }

    public void update(float[] iPts, float[] qPts, int n, float evmSnrDb, boolean isLocked) {
        this.ptsI = iPts;
        this.ptsQ = qPts;
        this.count = n;
        this.snrDb = evmSnrDb;
        this.locked = isLocked;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        canvas.drawRect(0, 0, w, h, bgPaint);

        float cx = w * 0.5f;
        float cy = h * 0.52f;
        float scale = Math.min(w, h) * 0.34f;

        // Axes + ideal QPSK quadrant circles
        canvas.drawLine(0, cy, w, cy, axisPaint);
        canvas.drawLine(cx, 0, cx, h, axisPaint);
        float qOff = scale * 0.7071f;
        float targetR = UiHelpers.dp(getContext(), 14f);
        canvas.drawCircle(cx + qOff, cy - qOff, targetR, targetPaint);
        canvas.drawCircle(cx - qOff, cy - qOff, targetR, targetPaint);
        canvas.drawCircle(cx + qOff, cy + qOff, targetR, targetPaint);
        canvas.drawCircle(cx - qOff, cy + qOff, targetR, targetPaint);

        dotPaint.setColor(locked ? UiHelpers.ACCENT_GREEN : UiHelpers.ACCENT_CYAN);
        float r = UiHelpers.dp(getContext(), 2.2f);
        for (int i = 0; i < count; i++) {
            float x = cx + ptsI[i] * scale;
            float y = cy - ptsQ[i] * scale;
            canvas.drawCircle(x, y, r, dotPaint);
        }

        float pad = UiHelpers.dp(getContext(), 10f);
        textPaint.setColor(locked ? UiHelpers.ACCENT_GREEN : UiHelpers.ACCENT_AMBER);
        canvas.drawText(String.format("METEOR LRPT QPSK  •  %s  (SNR %.1f dB)",
                locked ? "LOCKED" : "SEARCHING", snrDb), pad, UiHelpers.dp(getContext(), 20f), textPaint);
        canvas.drawText("Aim for 4 tight dots • Tap ⏺ REC SAT IQ to save baseband for SatDump",
                pad, h - pad, subTextPaint);
    }
}
