package com.nooelec.pushtuner.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

import com.nooelec.pushtuner.model.AntennaAdvisor;
import com.nooelec.pushtuner.model.PresetChannel;

/**
 * Custom Canvas technical rendering of the recommended Nooelec NESDR SMArt v5 antenna
 * with live scaled whip extension, helical coil rendering, dimension ruler arrows in inches & cm,
 * and RF ground-plane visualization.
 */
public final class AntennaGuideView extends View {

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint metalPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint metalDarkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint brassPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint baseRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint coilPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wirePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textCyanPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textWhitePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textMutedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textAmberPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final Path path = new Path();

    private long freqHz = 101_100_000L;
    private AntennaAdvisor.Recommendation rec = AntennaAdvisor.recommend(freqHz);

    public AntennaGuideView(Context context) {
        super(context);
        bgPaint.setColor(0xFF0C121D);

        gridPaint.setColor(0xFF172336);
        gridPaint.setStrokeWidth(1.5f);

        metalPaint.setColor(0xFFD8E6F5);
        metalPaint.setStyle(Paint.Style.FILL);

        metalDarkPaint.setColor(0xFF6B7F99);
        metalDarkPaint.setStyle(Paint.Style.STROKE);
        metalDarkPaint.setStrokeWidth(2f);

        brassPaint.setColor(0xFFD9A74A);
        brassPaint.setStyle(Paint.Style.FILL);

        basePaint.setColor(0xFF1E2633);
        basePaint.setStyle(Paint.Style.FILL);

        baseRimPaint.setColor(0xFF44556E);
        baseRimPaint.setStyle(Paint.Style.STROKE);
        baseRimPaint.setStrokeWidth(2.5f);

        coilPaint.setColor(0xFF283446);
        coilPaint.setStyle(Paint.Style.STROKE);
        coilPaint.setStrokeWidth(UiHelpers.dp(context, 4.2f));
        coilPaint.setStrokeCap(Paint.Cap.ROUND);

        wirePaint.setColor(UiHelpers.ACCENT_AMBER);
        wirePaint.setStyle(Paint.Style.STROKE);
        wirePaint.setStrokeWidth(UiHelpers.dp(context, 2.2f));
        wirePaint.setPathEffect(new DashPathEffect(new float[]{12f, 8f}, 0f));

        wavePaint.setColor(0x4400E5FF);
        wavePaint.setStyle(Paint.Style.STROKE);
        wavePaint.setStrokeWidth(UiHelpers.dp(context, 2f));

        dimPaint.setColor(UiHelpers.ACCENT_CYAN);
        dimPaint.setStyle(Paint.Style.STROKE);
        dimPaint.setStrokeWidth(UiHelpers.dp(context, 1.8f));

        textCyanPaint.setColor(UiHelpers.ACCENT_CYAN);
        textCyanPaint.setTypeface(Typeface.MONOSPACE);
        textCyanPaint.setFakeBoldText(true);
        textCyanPaint.setTextSize(UiHelpers.dp(context, 14f));

        textWhitePaint.setColor(UiHelpers.TEXT_PRIMARY);
        textWhitePaint.setTypeface(Typeface.DEFAULT_BOLD);
        textWhitePaint.setTextSize(UiHelpers.dp(context, 13f));

        textAmberPaint.setColor(UiHelpers.ACCENT_AMBER);
        textAmberPaint.setTypeface(Typeface.DEFAULT_BOLD);
        textAmberPaint.setTextSize(UiHelpers.dp(context, 12f));

        textMutedPaint.setColor(UiHelpers.TEXT_SECONDARY);
        textMutedPaint.setTextSize(UiHelpers.dp(context, 11f));
    }

    public void setFrequency(long freqHz) {
        this.freqHz = freqHz;
        this.rec = AntennaAdvisor.recommend(freqHz);
        invalidate();
    }

    public AntennaAdvisor.Recommendation getRecommendation() {
        return rec;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        // Blueprint background
        canvas.drawRoundRect(0, 0, w, h, UiHelpers.dp(getContext(), 14), UiHelpers.dp(getContext(), 14), bgPaint);

        // Subtle engineering grid
        int step = UiHelpers.dp(getContext(), 22);
        for (int x = step; x < w; x += step) canvas.drawLine(x, 0, x, h, gridPaint);
        for (int y = step; y < h; y += step) canvas.drawLine(0, y, w, y, gridPaint);

        float cx = w * 0.36f;
        float baseY = h * 0.84f;
        float maxMastPx = h * 0.64f;
        float minMastPx = h * 0.20f;
        float mastHeight = minMastPx + (maxMastPx - minMastPx) * rec.extensionRatio;
        float topY = baseY - mastHeight;

        // Subtle metallic ground plane ellipse beneath magnetic base
        Paint gpPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        gpPaint.setShader(new LinearGradient(cx - w * 0.24f, baseY, cx + w * 0.24f, baseY,
                0x0000E5FF, 0x3300E5FF, Shader.TileMode.MIRROR));
        oval.set(cx - w * 0.24f, baseY - UiHelpers.dp(getContext(), 8),
                cx + w * 0.24f, baseY + UiHelpers.dp(getContext(), 16));
        canvas.drawOval(oval, gpPaint);

        // Coax cable exiting magnetic base toward NESDR dongle
        Paint coaxPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        coaxPaint.setColor(0xFF334155);
        coaxPaint.setStyle(Paint.Style.STROKE);
        coaxPaint.setStrokeWidth(UiHelpers.dp(getContext(), 4f));
        path.reset();
        path.moveTo(cx + UiHelpers.dp(getContext(), 24), baseY + UiHelpers.dp(getContext(), 2));
        path.quadTo(cx + UiHelpers.dp(getContext(), 58), baseY + UiHelpers.dp(getContext(), 16),
                cx + UiHelpers.dp(getContext(), 76), h - UiHelpers.dp(getContext(), 8));
        canvas.drawPath(path, coaxPaint);

        // Circular Nooelec Magnetic Base
        float baseRx = UiHelpers.dp(getContext(), 32);
        float baseRy = UiHelpers.dp(getContext(), 10);
        oval.set(cx - baseRx, baseY - baseRy, cx + baseRx, baseY + baseRy);
        canvas.drawOval(oval, basePaint);
        canvas.drawOval(oval, baseRimPaint);

        // Brass SMA Male/Female Mount Pedestal
        float smaW = UiHelpers.dp(getContext(), 7);
        float smaH = UiHelpers.dp(getContext(), 14);
        canvas.drawRect(cx - smaW, baseY - smaH - UiHelpers.dp(getContext(), 3),
                cx + smaW, baseY - UiHelpers.dp(getContext(), 2), brassPaint);
        float mountTopY = baseY - smaH - UiHelpers.dp(getContext(), 3);

        // RF Wavefront Arcs radiating around antenna tip
        for (int ring = 1; ring <= 3; ring++) {
            float rad = UiHelpers.dp(getContext(), 14 * ring);
            oval.set(cx - rad, topY - rad * 0.5f, cx + rad, topY + rad * 1.1f);
            canvas.drawArc(oval, -145, 45, false, wavePaint);
            canvas.drawArc(oval, -80, 45, false, wavePaint);
        }

        // Draw the specific recommended antenna geometry
        if (rec.kind == AntennaAdvisor.AntennaKind.SAT_V_DIPOLE_137) {
            drawSatVDipoleAntenna(canvas, cx, mountTopY, w);
        } else if (rec.kind == AntennaAdvisor.AntennaKind.UHF_HELICAL_COIL) {
            drawHelicalCoilAntenna(canvas, cx, mountTopY, topY);
        } else if (rec.kind == AntennaAdvisor.AntennaKind.SHORT_STUBBY_WHIP) {
            drawShortStubbyAntenna(canvas, cx, mountTopY, topY);
        } else {
            drawTelescopicAntenna(canvas, cx, mountTopY, topY);
            if (rec.kind == AntennaAdvisor.AntennaKind.HF_LONG_WIRE) {
                // Draw dashed clip-on long wire leading off to upper right
                path.reset();
                path.moveTo(cx, topY + UiHelpers.dp(getContext(), 8));
                path.quadTo(cx + w * 0.16f, topY - UiHelpers.dp(getContext(), 14),
                        w - UiHelpers.dp(getContext(), 16), topY + UiHelpers.dp(getContext(), 18));
                canvas.drawPath(path, wirePaint);
                canvas.drawText("+ OPTIONAL 5-10m WIRE", cx + UiHelpers.dp(getContext(), 24),
                        Math.max(UiHelpers.dp(getContext(), 18), topY - UiHelpers.dp(getContext(), 6)), textAmberPaint);
            }
        }

        // Dimension ruler arrow to the right of the whip
        float dimX = cx + UiHelpers.dp(getContext(), 44);
        canvas.drawLine(dimX, topY, dimX, mountTopY, dimPaint);
        float tick = UiHelpers.dp(getContext(), 6);
        canvas.drawLine(dimX - tick, topY, dimX + tick, topY, dimPaint);
        canvas.drawLine(dimX - tick, mountTopY, dimX + tick, mountTopY, dimPaint);
        // Arrowheads
        canvas.drawLine(dimX, topY, dimX - tick * 0.7f, topY + tick, dimPaint);
        canvas.drawLine(dimX, topY, dimX + tick * 0.7f, topY + tick, dimPaint);
        canvas.drawLine(dimX, mountTopY, dimX - tick * 0.7f, mountTopY - tick, dimPaint);
        canvas.drawLine(dimX, mountTopY, dimX + tick * 0.7f, mountTopY - tick, dimPaint);

        // Right-side engineering specs callout block
        float infoX = dimX + UiHelpers.dp(getContext(), 14);
        float midY = (topY + mountTopY) * 0.5f;
        float lineH = UiHelpers.dp(getContext(), 17);

        canvas.drawText(PresetChannel.formatFrequencyWithUnit(freqHz), infoX, UiHelpers.dp(getContext(), 24), textCyanPaint);
        canvas.drawText(rec.antennaName, infoX, UiHelpers.dp(getContext(), 42), textWhitePaint);

        if (rec.kind == AntennaAdvisor.AntennaKind.UHF_HELICAL_COIL) {
            canvas.drawText("PRE-TUNED COIL", infoX, midY - lineH * 0.4f, textAmberPaint);
            canvas.drawText(String.format("λ/4: %.1f\" (%.1f cm)", rec.idealQuarterWaveIn, rec.idealQuarterWaveCm),
                    infoX, midY + lineH * 0.7f, textCyanPaint);
        } else {
            canvas.drawText(String.format("%.1f inches", rec.setWhipIn), infoX, midY - lineH * 0.4f, textCyanPaint);
            canvas.drawText(String.format("(%.1f cm)", rec.setWhipCm), infoX, midY + lineH * 0.65f, textWhitePaint);
            if (Math.abs(rec.idealQuarterWaveCm - rec.setWhipCm) > 2.0) {
                String idealTxt = rec.idealQuarterWaveCm >= 100.0
                        ? String.format("Ideal λ/4: %.2f m", rec.idealQuarterWaveCm / 100.0)
                        : String.format("Ideal λ/4: %.1f\" (%.0f cm)", rec.idealQuarterWaveIn, rec.idealQuarterWaveCm);
                canvas.drawText(idealTxt, infoX, midY + lineH * 1.75f, textAmberPaint);
            }
        }

        // Magnetic base label
        canvas.drawText("NOOELEC MAG BASE", cx - UiHelpers.dp(getContext(), 44), h - UiHelpers.dp(getContext(), 6), textMutedPaint);
    }

    private void drawTelescopicAntenna(Canvas canvas, float cx, float bottomY, float topY) {
        int sections = 4;
        float totalH = bottomY - topY;
        float secH = totalH / sections;
        for (int i = 0; i < sections; i++) {
            float y1 = bottomY - i * secH;
            float y0 = y1 - secH;
            float halfW = UiHelpers.dp(getContext(), 4.2f - i * 0.85f);
            canvas.drawRect(cx - halfW, y0, cx + halfW, y1, metalPaint);
            canvas.drawRect(cx - halfW, y0, cx + halfW, y1, metalDarkPaint);
        }
        // Stainless tip ball
        canvas.drawCircle(cx, topY, UiHelpers.dp(getContext(), 4.2f), metalPaint);
        canvas.drawCircle(cx, topY, UiHelpers.dp(getContext(), 4.2f), metalDarkPaint);
    }

    private void drawHelicalCoilAntenna(Canvas canvas, float cx, float bottomY, float topY) {
        float totalH = bottomY - topY;
        float coilBottom = bottomY - totalH * 0.25f;
        float coilTop = bottomY - totalH * 0.58f;
        // Lower & upper black fiberglass rod
        Paint rod = new Paint(Paint.ANTI_ALIAS_FLAG);
        rod.setColor(0xFF334155);
        rod.setStrokeWidth(UiHelpers.dp(getContext(), 4.5f));
        rod.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawLine(cx, bottomY, cx, coilBottom, rod);
        canvas.drawLine(cx, coilTop, cx, topY, rod);

        // 6 helical coil loops in center (matches the coiled black antenna in user's photo!)
        Paint coilHighlight = new Paint(Paint.ANTI_ALIAS_FLAG);
        coilHighlight.setColor(0xFF94A3B8);
        coilHighlight.setStyle(Paint.Style.STROKE);
        coilHighlight.setStrokeWidth(UiHelpers.dp(getContext(), 3.2f));
        int turns = 6;
        float turnH = (coilBottom - coilTop) / turns;
        float rx = UiHelpers.dp(getContext(), 11f);
        for (int i = 0; i < turns; i++) {
            float ty = coilBottom - i * turnH;
            oval.set(cx - rx, ty - turnH, cx + rx, ty);
            canvas.drawOval(oval, coilHighlight);
        }
        canvas.drawCircle(cx, topY, UiHelpers.dp(getContext(), 4f), rod);
    }

    private void drawShortStubbyAntenna(Canvas canvas, float cx, float bottomY, float topY) {
        Paint stubPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        stubPaint.setColor(0xFF2B3A50);
        stubPaint.setStyle(Paint.Style.FILL);
        float halfW = UiHelpers.dp(getContext(), 5.5f);
        oval.set(cx - halfW, topY, cx + halfW, bottomY);
        canvas.drawRoundRect(oval, halfW, halfW, stubPaint);
        canvas.drawRoundRect(oval, halfW, halfW, dimPaint);
    }

    private void drawSatVDipoleAntenna(Canvas canvas, float cx, float mountTopY, int w) {
        // Horizontal 120-degree V-Dipole / Horizontal Whip mounted above mast for overhead sky reception
        float apexY = mountTopY - UiHelpers.dp(getContext(), 48);
        Paint mastPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        mastPaint.setColor(0xFF475569);
        mastPaint.setStrokeWidth(UiHelpers.dp(getContext(), 5f));
        canvas.drawLine(cx, mountTopY, cx, apexY, mastPaint);

        // Two 120-degree V-dipole legs angled 60 deg from center (horizontal plane toward sky)
        float legLen = Math.min(w * 0.25f, UiHelpers.dp(getContext(), 86));
        float dx = (float) (legLen * Math.sin(Math.toRadians(60)));
        float dy = (float) (legLen * Math.cos(Math.toRadians(60)));
        Paint legPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        legPaint.setColor(0xFFD8E6F5);
        legPaint.setStrokeWidth(UiHelpers.dp(getContext(), 4.2f));
        legPaint.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawLine(cx, apexY, cx - dx, apexY - dy, legPaint);
        canvas.drawLine(cx, apexY, cx + dx, apexY - dy, legPaint);

        // Angle arc showing 120 deg
        oval.set(cx - UiHelpers.dp(getContext(), 22), apexY - UiHelpers.dp(getContext(), 22),
                cx + UiHelpers.dp(getContext(), 22), apexY + UiHelpers.dp(getContext(), 22));
        canvas.drawArc(oval, -150, 120, false, dimPaint);
        canvas.drawText("120° SKY", cx - UiHelpers.dp(getContext(), 24), apexY - UiHelpers.dp(getContext(), 26), textAmberPaint);
        canvas.drawCircle(cx, apexY, UiHelpers.dp(getContext(), 5f), brassPaint);
    }
}
