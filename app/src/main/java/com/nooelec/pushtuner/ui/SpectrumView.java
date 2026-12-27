package com.nooelec.pushtuner.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

/**
 * Compact 60fps RF mini-spectrum display with touch-to-tune peak jumping
 * and a visual squelch threshold indicator.
 */
public final class SpectrumView extends View {

    public interface OnFrequencyOffsetSelected {
        void onOffsetSelected(long deltaHz);
    }

    private static final float MIN_DB = -100f;
    private static final float MAX_DB = -10f;

    private final Paint bgPaint = new Paint();
    private final Paint gridPaint = new Paint();
    private final Paint centerLinePaint = new Paint();
    private final Paint squelchPaint = new Paint();
    private final Paint tracePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tracePath = new Path();
    private final Path fillPath = new Path();

    private float[] spectrumDb = new float[0];
    private float squelchDb = -65f;
    private int sampleRateHz = 960_000;
    private OnFrequencyOffsetSelected offsetListener;

    public SpectrumView(Context context) {
        super(context);
        bgPaint.setColor(0xFF0C121D);

        gridPaint.setColor(0xFF1D2A3D);
        gridPaint.setStrokeWidth(1.5f);

        centerLinePaint.setColor(0x8800E5FF);
        centerLinePaint.setStrokeWidth(2.5f);

        squelchPaint.setColor(0xAAFFB300);
        squelchPaint.setStrokeWidth(2f);
        squelchPaint.setPathEffect(new DashPathEffect(new float[]{10f, 8f}, 0f));

        tracePaint.setColor(UiHelpers.ACCENT_CYAN);
        tracePaint.setStyle(Paint.Style.STROKE);
        tracePaint.setStrokeWidth(3f);

        fillPaint.setStyle(Paint.Style.FILL);

        labelPaint.setColor(UiHelpers.TEXT_MUTED);
        labelPaint.setTextSize(UiHelpers.dp(context, 9.5f));
    }

    public void setOnFrequencyOffsetSelected(OnFrequencyOffsetSelected listener) {
        this.offsetListener = listener;
    }

    public void updateSpectrum(float[] binsDb, float squelchDb, int sampleRateHz) {
        this.spectrumDb = binsDb;
        this.squelchDb = squelchDb;
        this.sampleRateHz = sampleRateHz;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        fillPaint.setShader(new LinearGradient(
                0, 0, 0, Math.max(1, h),
                0x6600E5FF, 0x0500E5FF, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        canvas.drawRect(0, 0, w, h, bgPaint);

        // Horizontal grid lines
        for (int i = 1; i <= 3; i++) {
            float gy = h * (i / 4f);
            canvas.drawLine(0, gy, w, gy, gridPaint);
        }
        // Vertical quarter lines
        for (int i = 1; i <= 3; i++) {
            float gx = w * (i / 4f);
            canvas.drawLine(gx, 0, gx, h, gridPaint);
        }

        // Spectrum trace
        float[] bins = this.spectrumDb;
        if (bins != null && bins.length >= 2) {
            tracePath.reset();
            fillPath.reset();
            float stepX = (float) w / (bins.length - 1);
            for (int i = 0; i < bins.length; i++) {
                float x = i * stepX;
                float y = dbToY(bins[i], h);
                if (i == 0) {
                    tracePath.moveTo(x, y);
                    fillPath.moveTo(x, h);
                    fillPath.lineTo(x, y);
                } else {
                    tracePath.lineTo(x, y);
                    fillPath.lineTo(x, y);
                }
            }
            fillPath.lineTo(w, h);
            fillPath.close();
            canvas.drawPath(fillPath, fillPaint);
            canvas.drawPath(tracePath, tracePaint);
        }

        // Squelch threshold dashed line
        if (squelchDb > -98f) {
            float sqY = dbToY(squelchDb, h);
            canvas.drawLine(0, sqY, w, sqY, squelchPaint);
        }

        // Center tuning indicator
        float cx = w * 0.5f;
        canvas.drawLine(cx, 0, cx, h, centerLinePaint);

        // Span labels
        int halfKhz = sampleRateHz / 2000;
        float pad = UiHelpers.dp(getContext(), 6);
        float textY = h - pad;
        canvas.drawText("-" + halfKhz + "k", pad, textY, labelPaint);
        String rightLabel = "+" + halfKhz + "k";
        canvas.drawText(rightLabel, w - labelPaint.measureText(rightLabel) - pad, textY, labelPaint);
        String tapHint = "TAP PEAK TO TUNE";
        canvas.drawText(tapHint, (w - labelPaint.measureText(tapHint)) * 0.5f, pad + UiHelpers.dp(getContext(), 8), labelPaint);
    }

    private float dbToY(float db, int h) {
        float norm = (db - MIN_DB) / (MAX_DB - MIN_DB);
        norm = Math.max(0.02f, Math.min(0.98f, norm));
        return h * (1f - norm);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_UP) {
            int w = getWidth();
            if (w > 0 && offsetListener != null) {
                float norm = (event.getX() / w) - 0.5f; // -0.5 .. +0.5
                long deltaHz = Math.round(norm * sampleRateHz);
                offsetListener.onOffsetSelected(deltaHz);
            }
            return true;
        }
        return true;
    }
}
