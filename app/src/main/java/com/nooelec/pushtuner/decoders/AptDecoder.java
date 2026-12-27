package com.nooelec.pushtuner.decoders;

import java.util.Arrays;

/**
 * Automatic Picture Transmission (APT) 2400 Hz AM subcarrier image decoder (2 lines/sec).
 * Extracts live envelope brightness across 24,000 audio samples per scanline into a 520px-wide strip.
 */
public final class AptDecoder {

    public interface Listener {
        void onAptLine(int[] argbPixels, int width, int height, int currentLine);
    }

    public static final int SAMPLE_RATE = 48_000;
    public static final int WIDTH = 520;
    public static final int HEIGHT = 400;
    public static final int SAMPLES_PER_LINE = 24_000; // 2 lines/sec
    private static final double SUBCARRIER_STEP = 2.0 * Math.PI * 2400.0 / SAMPLE_RATE;

    private Listener listener;
    private double phase = 0.0;
    private float filtI = 0f, filtQ = 0f;
    private float peakEnv = 0.1f;

    private final int[] pixels = new int[WIDTH * HEIGHT];
    private final float[] lineAccum = new float[WIDTH];
    private final int[] lineCounts = new int[WIDTH];
    private int sampleInLine = 0;
    private int currentLine = 0;

    public AptDecoder() {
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
        peakEnv = 0.1f;
    }

    public int[] getPixelsSnapshot() { return pixels.clone(); }
    public int getCurrentLine() { return currentLine; }

    public void processAudioSamples(short[] pcm, int count) {
        for (int i = 0; i < count; i++) {
            float s = pcm[i] / 32768.0f;
            float c = (float) Math.cos(phase);
            float si = (float) Math.sin(phase);
            phase += SUBCARRIER_STEP;
            if (phase > 2.0 * Math.PI) phase -= 2.0 * Math.PI;

            filtI += 0.18f * (s * c * 2f - filtI);
            filtQ += 0.18f * (-s * si * 2f - filtQ);
            float env = (float) Math.hypot(filtI, filtQ);
            if (env > peakEnv) peakEnv = 0.9f * peakEnv + 0.1f * env;
            else peakEnv = Math.max(0.05f, peakEnv * 0.99995f);

            int px = (sampleInLine * WIDTH) / SAMPLES_PER_LINE;
            if (px >= 0 && px < WIDTH) {
                lineAccum[px] += env;
                lineCounts[px]++;
            }
            sampleInLine++;
            if (sampleInLine >= SAMPLES_PER_LINE) {
                commitLine();
                sampleInLine = 0;
            }
        }
    }

    private void commitLine() {
        int row = currentLine % HEIGHT;
        int rowOffset = row * WIDTH;
        float invPeak = 255f / Math.max(0.05f, peakEnv);
        for (int x = 0; x < WIDTH; x++) {
            float avg = lineCounts[x] > 0 ? (lineAccum[x] / lineCounts[x]) : 0f;
            int lum = Math.max(0, Math.min(255, Math.round(avg * invPeak)));
            pixels[rowOffset + x] = 0xFF000000 | (lum << 16) | (lum << 8) | lum;
            lineAccum[x] = 0f;
            lineCounts[x] = 0;
        }
        currentLine++;
        Listener l = listener;
        if (l != null) {
            l.onAptLine(pixels, WIDTH, HEIGHT, currentLine);
        }
    }
}
