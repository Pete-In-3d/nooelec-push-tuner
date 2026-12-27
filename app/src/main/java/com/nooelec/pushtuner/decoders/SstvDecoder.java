package com.nooelec.pushtuner.decoders;

import java.util.Arrays;

/**
 * Real-time Slow-Scan Television (SSTV) color image decoder supporting:
 *  - Robot 36 (VIS 8, 320x240 YCbCr)
 *  - Martin M1 (VIS 44, 320x256 RGB)
 *  - Scottie S1 (VIS 60, 320x256 RGB)
 *  - PD120 (VIS 95, 320x248 downscaled from 640x496 — International Space Station 145.800 MHz!)
 *
 * Uses a quadrature complex mixer at 1900 Hz + polar frequency discriminator on 48 kHz audio
 * to measure instantaneous tone frequency (1200 Hz sync, 1500 Hz black, 2300 Hz white).
 */
public final class SstvDecoder {

    public enum Mode {
        ROBOT_36("Robot 36 (ISS UHF)", 8, 320, 240, 150.0),
        MARTIN_M1("Martin M1", 44, 320, 256, 446.446),
        SCOTTIE_S1("Scottie S1", 60, 320, 256, 428.22),
        PD50("PD50 (IO-86 Sat)", 93, 320, 256, 388.16),
        PD120("PD120 (ISS VHF)", 95, 320, 248, 508.48),
        PD180("PD180 (ISS VHF)", 96, 320, 248, 754.24);

        public final String displayName;
        public final int visCode;
        public final int width;
        public final int height;
        public final double lineDurationMs;

        Mode(String displayName, int visCode, int width, int height, double lineDurationMs) {
            this.displayName = displayName;
            this.visCode = visCode;
            this.width = width;
            this.height = height;
            this.lineDurationMs = lineDurationMs;
        }

        public static Mode fromVis(int vis7) {
            for (Mode m : values()) {
                if (m.visCode == vis7) return m;
            }
            return null;
        }
    }

    public interface Listener {
        void onSstvLine(int[] argbPixels, int width, int height, int currentLine, String modeName);
    }

    public static final int SAMPLE_RATE = 48_000;
    private static final double CENTER_HZ = 1900.0;
    private static final double MIX_STEP = 2.0 * Math.PI * CENTER_HZ / SAMPLE_RATE;
    private static final int VIS_BIT_SAMPLES = (int) Math.round(0.030 * SAMPLE_RATE); // 30 ms = 1440 samples

    private Listener listener;
    private Mode activeMode = Mode.MARTIN_M1;
    private boolean autoVis = true;

    // Instantaneous frequency tracker (complex mix @ 1900 Hz + 3-stage LPF + polar discriminator)
    private double mixPhase = 0.0;
    private float i1 = 0f, i2 = 0f, i3 = 0f;
    private float q1 = 0f, q2 = 0f, q3 = 0f;
    private float prevI = 1f, prevQ = 0f;
    private float smoothHz = 1900f;

    // VIS header detector state machine
    private enum VisState { IDLE, LEADER1, BREAK, LEADER2, START_BIT, DATA_BITS }
    private VisState visState = VisState.IDLE;
    private int visCounter = 0;
    private int visGrace = 0;
    private int visBitIdx = 0;
    private int visAccum = 0;
    private float visFreqSum = 0f;

    // Line-by-line scanline buffer & sync detector
    private boolean receiving = false;
    private int currentLine = 0;
    private int lineSamplePos = 0;
    private int syncLowSamples = 0;
    private float[] lineFreqBuf = new float[26_000];
    private int[] pixels = new int[320 * 256];
    private int width = 320;
    private int height = 256;

    // Robot 36 chroma carry across even/odd lines
    private final int[] r36CrLine = new int[320];
    private final int[] r36CbLine = new int[320];

    public SstvDecoder() {
        Arrays.fill(pixels, 0xFF0A0F18);
        Arrays.fill(r36CrLine, 128);
        Arrays.fill(r36CbLine, 128);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setManualMode(Mode mode, boolean autoVisDetect) {
        this.activeMode = mode;
        this.autoVis = autoVisDetect;
        startNewImage(mode, false);
    }

    public Mode getActiveMode() {
        return activeMode;
    }

    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public int getCurrentLine() { return currentLine; }
    public int[] getPixelsSnapshot() { return pixels.clone(); }

    public void reset() {
        startNewImage(activeMode, false);
    }

    private void startNewImage(Mode mode, boolean activeReceive) {
        this.activeMode = mode;
        this.width = mode.width;
        this.height = mode.height;
        this.pixels = new int[width * height];
        Arrays.fill(pixels, 0xFF0A0F18);
        Arrays.fill(r36CrLine, 128);
        Arrays.fill(r36CbLine, 128);
        this.currentLine = 0;
        this.lineSamplePos = 0;
        this.syncLowSamples = 0;
        this.receiving = activeReceive;
        this.visState = VisState.IDLE;
        this.visCounter = 0;
    }

    public void processAudioSamples(short[] pcm, int count) {
        for (int i = 0; i < count; i++) {
            processAudioSample(pcm[i] / 32768.0f);
        }
    }

    public void processAudioSample(float sample) {
        // Complex baseband shift by -1900 Hz -> SSTV tones (1100..2300 Hz) become -800..+400 Hz
        float cos = (float) Math.cos(mixPhase);
        float sin = (float) Math.sin(mixPhase);
        mixPhase += MIX_STEP;
        if (mixPhase > 2.0 * Math.PI) mixPhase -= 2.0 * Math.PI;

        float rawI = sample * cos * 2f;
        float rawQ = -sample * sin * 2f;
        // 3-stage cascaded LPF (~1 kHz passband, >40 dB rejection of 3.0-3.8 kHz image)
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

        if (autoVis) {
            trackVisHeader(smoothHz);
        }

        // Horizontal sync pulse detection (1200 Hz +/- 140 Hz for >= 4 ms)
        boolean isSyncTone = smoothHz > 1050f && smoothHz < 1340f;
        if (isSyncTone) {
            syncLowSamples++;
        } else {
            int minSyncSamples = (activeMode == Mode.MARTIN_M1 || activeMode == Mode.SCOTTIE_S1) ? 180 : 300;
            int lineTargetSamples = (int) Math.round(activeMode.lineDurationMs * SAMPLE_RATE / 1000.0);
            if (syncLowSamples >= minSyncSamples && syncLowSamples < 1400) {
                // Valid horizontal sync pulse end!
                if (!receiving) {
                    receiving = true;
                    lineSamplePos = 0;
                } else if (lineSamplePos >= lineTargetSamples * 0.72) {
                    renderScanline(lineFreqBuf, lineSamplePos);
                    lineSamplePos = 0;
                }
            }
            syncLowSamples = 0;
        }

        if (receiving) {
            if (lineSamplePos < lineFreqBuf.length) {
                lineFreqBuf[lineSamplePos++] = smoothHz;
            }
            int expectedSamples = (int) Math.round(activeMode.lineDurationMs * SAMPLE_RATE / 1000.0);
            if (lineSamplePos >= expectedSamples) {
                renderScanline(lineFreqBuf, lineSamplePos);
                lineSamplePos = 0;
            }
        }
    }

    private void trackVisHeader(float hz) {
        switch (visState) {
            case IDLE:
                if (hz > 1780f && hz < 2020f) {
                    visCounter++;
                    if (visCounter >= 4800) { // >= 100 ms of 1900 Hz leader
                        visState = VisState.LEADER1;
                        visGrace = 0;
                    }
                } else {
                    visCounter = 0;
                }
                break;
            case LEADER1:
                if (hz > 1080f && hz < 1320f) {
                    visState = VisState.BREAK;
                    visCounter = 1;
                    visGrace = 0;
                } else if (hz > 1780f && hz < 2020f) {
                    visGrace = 0;
                } else if (++visGrace > 220) {
                    visState = VisState.IDLE;
                    visCounter = 0;
                }
                break;
            case BREAK:
                if (hz > 1080f && hz < 1320f) {
                    visCounter++;
                    visGrace = 0;
                } else if (visCounter >= 200 && hz > 1780f && hz < 2020f) { // >= 4 ms break -> leader 2
                    visState = VisState.LEADER2;
                    visCounter = 1;
                    visGrace = 0;
                } else if (++visGrace > 220) {
                    visState = VisState.IDLE;
                    visCounter = 0;
                }
                break;
            case LEADER2:
                if (hz > 1780f && hz < 2020f) {
                    visCounter++;
                    visGrace = 0;
                } else if (visCounter >= 4800 && hz > 1080f && hz < 1320f) { // start bit (1200 Hz)
                    visState = VisState.START_BIT;
                    visCounter = 1;
                    visGrace = 0;
                } else if (++visGrace > 220) {
                    visState = VisState.IDLE;
                    visCounter = 0;
                }
                break;
            case START_BIT:
                visCounter++;
                if (visCounter >= VIS_BIT_SAMPLES) {
                    visState = VisState.DATA_BITS;
                    visCounter = 0;
                    visBitIdx = 0;
                    visAccum = 0;
                    visFreqSum = 0f;
                }
                break;
            case DATA_BITS:
                // Sample middle 60% of each 30 ms bit
                if (visCounter >= VIS_BIT_SAMPLES / 5 && visCounter < (VIS_BIT_SAMPLES * 4) / 5) {
                    visFreqSum += hz;
                }
                visCounter++;
                if (visCounter >= VIS_BIT_SAMPLES) {
                    float avgHz = visFreqSum / ((VIS_BIT_SAMPLES * 3f) / 5f);
                    // VIS: 1100 Hz = bit 1, 1300 Hz = bit 0
                    int bit = (avgHz < 1200f) ? 1 : 0;
                    if (visBitIdx < 7) {
                        visAccum |= (bit << visBitIdx);
                    }
                    visBitIdx++;
                    visCounter = 0;
                    visFreqSum = 0f;
                    if (visBitIdx >= 8) { // 7 data bits + 1 parity bit
                        Mode detected = Mode.fromVis(visAccum & 0x7F);
                        if (detected != null) {
                            startNewImage(detected, true);
                        } else {
                            visState = VisState.IDLE;
                        }
                    }
                }
                break;
        }
    }

    private void renderScanline(float[] freqs, int len) {
        if (currentLine >= height) {
            currentLine = 0;
        }

        int rowOffset = currentLine * width;
        if (activeMode == Mode.MARTIN_M1 || activeMode == Mode.SCOTTIE_S1) {
            // Martin M1: [sync 4.86ms] [sep 0.57ms] [G 146.43ms] [sep] [B 146.43ms] [sep] [R 146.43ms]
            // Scottie S1 uses same channel scan durations (G, B, sync, R)
            double totalMs = activeMode.lineDurationMs - 5.0;
            double gStart = 0.6 / totalMs;
            double gSpan = 146.43 / totalMs;
            double bStart = (0.6 + 146.43 + 0.57) / totalMs;
            double rStart = (0.6 + 2 * (146.43 + 0.57)) / totalMs;

            for (int x = 0; x < width; x++) {
                double frac = x / (double) width;
                int g = freqToByte(sampleAt(freqs, len, gStart + frac * gSpan));
                int b = freqToByte(sampleAt(freqs, len, bStart + frac * gSpan));
                int r = freqToByte(sampleAt(freqs, len, rStart + frac * gSpan));
                pixels[rowOffset + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
            currentLine++;
        } else if (activeMode == Mode.ROBOT_36) {
            // Robot 36 (150ms line): [sync 9ms][porch 3ms][Y 88ms][sep 4.5ms][porch 1.5ms][Cr or Cb 44ms]
            double activeMs = 141.0;
            double yStart = 3.0 / activeMs;
            double ySpan = 88.0 / activeMs;
            double cStart = 97.0 / activeMs;
            double cSpan = 44.0 / activeMs;
            boolean evenLine = (currentLine & 1) == 0;

            for (int x = 0; x < width; x++) {
                double frac = x / (double) width;
                int y = freqToByte(sampleAt(freqs, len, yStart + frac * ySpan));
                int c = freqToByte(sampleAt(freqs, len, cStart + frac * cSpan));
                if (evenLine) r36CrLine[x] = c;
                else r36CbLine[x] = c;
                pixels[rowOffset + x] = ycbcrToArgb(y, r36CbLine[x], r36CrLine[x]);
            }
            currentLine++;
        } else {
            // PD family (PD50 / PD120 / PD180): [sync 20ms][porch 2.08ms][Y0][Cr][Cb][Y1] (4 equal segments)
            double activeMs = Math.max(100.0, activeMode.lineDurationMs - 20.0);
            double porchFrac = 2.08 / activeMs;
            double seg = (1.0 - porchFrac) / 4.0;
            double y0Start = porchFrac;
            double crStart = y0Start + seg;
            double cbStart = crStart + seg;
            double y1Start = cbStart + seg;

            int row0 = currentLine * width;
            int row1 = Math.min(height - 1, currentLine + 1) * width;
            for (int x = 0; x < width; x++) {
                double frac = x / (double) width;
                int y0 = freqToByte(sampleAt(freqs, len, y0Start + frac * seg));
                int cr = freqToByte(sampleAt(freqs, len, crStart + frac * seg));
                int cb = freqToByte(sampleAt(freqs, len, cbStart + frac * seg));
                int y1 = freqToByte(sampleAt(freqs, len, y1Start + frac * seg));
                pixels[row0 + x] = ycbcrToArgb(y0, cb, cr);
                pixels[row1 + x] = ycbcrToArgb(y1, cb, cr);
            }
            currentLine = Math.min(height, currentLine + 2);
        }

        Listener l = listener;
        if (l != null) {
            l.onSstvLine(pixels, width, height, currentLine, activeMode.displayName);
        }
    }

    private static float sampleAt(float[] buf, int len, double normPos) {
        int idx = (int) Math.round(normPos * (len - 1));
        if (idx < 0) idx = 0;
        if (idx >= len) idx = len - 1;
        return buf[idx];
    }

    public static int freqToByte(float hz) {
        int v = Math.round(((hz - 1500f) / 800f) * 255f);
        if (v < 0) return 0;
        if (v > 255) return 255;
        return v;
    }

    private static int ycbcrToArgb(int y, int cb, int cr) {
        int r = clampByte((int) Math.round(y + 1.402 * (cr - 128)));
        int g = clampByte((int) Math.round(y - 0.344136 * (cb - 128) - 0.714136 * (cr - 128)));
        int b = clampByte((int) Math.round(y + 1.772 * (cb - 128)));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private static int clampByte(int v) {
        return v < 0 ? 0 : (Math.min(255, v));
    }
}
