package com.nooelec.pushtuner.decoders;

import java.util.Arrays;

/**
 * Real-time HF Weather Fax (WEFAX) decoder (120 LPM, IOC 576: 1500 Hz black, 2300 Hz white).
 * Receives 24/7 USCG/NOAA marine surface weather maps, satellite cloud charts, and wave analyses
 * on HF USB (e.g. Pt. Reyes NMC 4346/8682/12786 kHz, Boston NMF 6340.5/9110 kHz, New Orleans NMG 8503.9 kHz)
 * using the Nooelec NESDR SMArt v5 Q-branch HF direct sampling mode.
 */
public final class WefaxDecoder {

    public interface Listener {
        void onWefaxLine(int[] argbPixels, int width, int height, int currentLine);
    }

    public static final int SAMPLE_RATE = 48_000;
    public static final int WIDTH = 576;
    public static final int HEIGHT = 420;
    public static final int SAMPLES_PER_LINE = 24_000; // 120 LPM = 2 lines/sec = 24,000 samples/line

    private static final double CENTER_HZ = 1900.0;
    private static final double MIX_STEP = 2.0 * Math.PI * CENTER_HZ / SAMPLE_RATE;

    private Listener listener;
    private double mixPhase = 0.0;
    private float i1 = 0f, i2 = 0f, i3 = 0f;
    private float q1 = 0f, q2 = 0f, q3 = 0f;
    private float prevI = 1f, prevQ = 0f;
    private float smoothHz = 1900f;

    private final int[] pixels = new int[WIDTH * HEIGHT];
    private final float[] lineAccum = new float[WIDTH];
    private final int[] lineCounts = new int[WIDTH];
    private int sampleInLine = 0;
    private int currentLine = 0;

    public WefaxDecoder() {
        reset();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void reset() {
        Arrays.fill(pixels, 0xFF0A0F18);
        Arrays.fill(lineAccum, 0f);
        Arrays.fill(lineCounts, 0);
        sampleInLine = 0;
        currentLine = 0;
    }

    /** Manually nudges horizontal chart alignment by +/- percentage of a scanline. */
    public void nudgePhase(int deltaSamples) {
        sampleInLine = (sampleInLine + deltaSamples) % SAMPLES_PER_LINE;
        if (sampleInLine < 0) sampleInLine += SAMPLES_PER_LINE;
    }

    public int[] getPixelsSnapshot() { return pixels.clone(); }
    public int getCurrentLine() { return currentLine; }

    public void processAudioSamples(short[] pcm, int count) {
        for (int i = 0; i < count; i++) {
            processAudioSample(pcm[i] / 32768.0f);
        }
    }

    public void processAudioSample(float sample) {
        float cos = (float) Math.cos(mixPhase);
        float sin = (float) Math.sin(mixPhase);
        mixPhase += MIX_STEP;
        if (mixPhase > 2.0 * Math.PI) mixPhase -= 2.0 * Math.PI;

        float rawI = sample * cos * 2f;
        float rawQ = -sample * sin * 2f;
        i1 += 0.14f * (rawI - i1);
        i2 += 0.14f * (i1 - i2);
        i3 += 0.14f * (i2 - i3);
        q1 += 0.14f * (rawQ - q1);
        q2 += 0.14f * (q1 - q2);
        q3 += 0.14f * (q2 - q3);

        float re = i3 * prevI + q3 * prevQ;
        float im = q3 * prevI - i3 * prevQ;
        prevI = i3;
        prevQ = q3;

        float instHz = (float) (CENTER_HZ + Math.atan2(im, re) * (SAMPLE_RATE / (2.0 * Math.PI)));
        smoothHz += 0.18f * (instHz - smoothHz);

        int px = (sampleInLine * WIDTH) / SAMPLES_PER_LINE;
        if (px >= 0 && px < WIDTH) {
            lineAccum[px] += smoothHz;
            lineCounts[px]++;
        }

        sampleInLine++;
        if (sampleInLine >= SAMPLES_PER_LINE) {
            commitLine();
            sampleInLine = 0;
        }
    }

    private void commitLine() {
        int row = currentLine % HEIGHT;
        int rowOffset = row * WIDTH;
        for (int x = 0; x < WIDTH; x++) {
            float avgHz = lineCounts[x] > 0 ? (lineAccum[x] / lineCounts[x]) : 1500f;
            int lum = SstvDecoder.freqToByte(avgHz);
            // Crisp monochrome weather chart contrast (dark ink on bright paper or inverted radar)
            pixels[rowOffset + x] = 0xFF000000 | (lum << 16) | (lum << 8) | lum;
            lineAccum[x] = 0f;
            lineCounts[x] = 0;
        }
        currentLine++;
        Listener l = listener;
        if (l != null) {
            l.onWefaxLine(pixels, WIDTH, HEIGHT, currentLine);
        }
    }
}
