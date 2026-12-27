package com.nooelec.pushtuner.decoders;

import com.nooelec.pushtuner.dsp.SdrDemodulator;

/**
 * Real-time Meteor-M2-3 / Meteor-M2-4 LRPT (137.900 / 137.100 MHz, 72 kSym/s QPSK/OQPSK)
 * Costas Carrier Recovery & Constellation Monitor.
 *
 * Tracks the QPSK constellation in real time so you can physically orient your antenna
 * for maximum signal lock during a Meteor weather satellite pass while recording clean
 * baseband I/Q for full-resolution imagery decoding (e.g. SatDump).
 */
public final class LrptConstellationMonitor {

    public interface Listener {
        void onConstellation(float[] iPoints, float[] qPoints, int count, float evmSnrDb, boolean locked);
    }

    public static final int SAMPLE_RATE = 960_000;
    public static final double SYMBOL_RATE_72K = 72_000.0;
    private static final int POINTS_PER_FRAME = 160;

    private final float[] ptsI = new float[POINTS_PER_FRAME];
    private final float[] ptsQ = new float[POINTS_PER_FRAME];
    private int ptIdx = 0;

    // 4th-order QPSK Costas loop + RRC-like matched smoothing
    private double carrierPhase = 0.0;
    private double carrierFreq = 0.0;
    private double symClock = 0.0;
    private double samplesPerSym = SAMPLE_RATE / SYMBOL_RATE_72K; // 13.333...
    private float dcI = 0f, dcQ = 0f;
    private float mfI = 0f, mfQ = 0f;
    private float agc = 2.0f;
    private float evmAccum = 0f;
    private int evmCount = 0;

    private Listener listener;

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setSymbolRate(double symRate) {
        this.samplesPerSym = SAMPLE_RATE / symRate;
        reset();
    }

    public void reset() {
        carrierPhase = 0.0;
        carrierFreq = 0.0;
        symClock = 0.0;
        mfI = 0f;
        mfQ = 0f;
        agc = 2.0f;
        ptIdx = 0;
        evmAccum = 0f;
        evmCount = 0;
    }

    public void processIq(byte[] iqBytes, int byteLength) {
        int pairs = byteLength / 2;
        for (int n = 0; n < pairs; n++) {
            float rawI = SdrDemodulator.IQ_LUT[iqBytes[2 * n] & 0xFF];
            float rawQ = SdrDemodulator.IQ_LUT[iqBytes[2 * n + 1] & 0xFF];
            dcI += 0.001f * (rawI - dcI);
            dcQ += 0.001f * (rawQ - dcQ);
            float ci = rawI - dcI;
            float cq = rawQ - dcQ;

            // Rotate by Costas NCO
            float cos = (float) Math.cos(carrierPhase);
            float sin = (float) Math.sin(carrierPhase);
            float rotI = ci * cos + cq * sin;
            float rotQ = cq * cos - ci * sin;

            // Matched smoothing (~40 kHz baseband per arm for 72k QPSK)
            mfI += 0.24f * (rotI - mfI);
            mfQ += 0.24f * (rotQ - mfQ);

            carrierPhase += carrierFreq;
            if (carrierPhase > Math.PI) carrierPhase -= 2.0 * Math.PI;
            if (carrierPhase < -Math.PI) carrierPhase += 2.0 * Math.PI;

            symClock += 1.0;
            if (symClock >= samplesPerSym) {
                symClock -= samplesPerSym;

                // Soft AGC normalize constellation radius toward ~0.707 on each axis
                float mag = (float) Math.hypot(mfI, mfQ);
                if (mag > 0.002f) {
                    agc += 0.05f * ((1.0f / mag) - agc);
                    agc = Math.max(0.5f, Math.min(25f, agc));
                }
                float si = mfI * agc;
                float sq = mfQ * agc;

                // QPSK Costas phase detector: sign(I)*Q - sign(Q)*I
                float sgnI = (si >= 0f) ? 1f : -1f;
                float sgnQ = (sq >= 0f) ? 1f : -1f;
                float err = sgnI * sq - sgnQ * si;
                if (err > 1.5f) err = 1.5f;
                if (err < -1.5f) err = -1.5f;

                carrierPhase += 0.045 * err;
                carrierFreq += 0.00025 * err;
                // Keep frequency pull-in within +/- 15 kHz Doppler window
                double maxFreq = 2.0 * Math.PI * 15_000.0 / SAMPLE_RATE;
                if (carrierFreq > maxFreq) carrierFreq = maxFreq;
                if (carrierFreq < -maxFreq) carrierFreq = -maxFreq;

                // Error Vector Magnitude relative to ideal (+/-0.707, +/-0.707) QPSK points
                float dI = si - sgnI * 0.7071f;
                float dQ = sq - sgnQ * 0.7071f;
                evmAccum += (dI * dI + dQ * dQ);
                evmCount++;

                ptsI[ptIdx] = si;
                ptsQ[ptIdx] = sq;
                ptIdx++;
                if (ptIdx >= POINTS_PER_FRAME) {
                    float meanEvm2 = evmAccum / Math.max(1, evmCount);
                    float snrDb = (float) (-10.0 * Math.log10(meanEvm2 + 1e-4));
                    boolean locked = snrDb >= 5.5f;
                    Listener l = listener;
                    if (l != null) {
                        l.onConstellation(ptsI.clone(), ptsQ.clone(), POINTS_PER_FRAME, snrDb, locked);
                    }
                    ptIdx = 0;
                    evmAccum = 0f;
                    evmCount = 0;
                }
            }
        }
    }
}
