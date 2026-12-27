package com.nooelec.pushtuner.dsp;

/**
 * In-place radix-2 Cooley-Tukey FFT with Hann windowing and DC-centered output
 * for real-time RF spectrum visualization and peak detection.
 */
public final class FastFft {
    public static final int DEFAULT_SIZE = 512;

    private final int n;
    private final int logN;
    private final float[] cosTable;
    private final float[] sinTable;
    private final float[] window;
    private final int[] bitRev;
    private final float[] re;
    private final float[] im;
    private final float[] smoothedDb;
    private boolean hasPrev = false;

    public FastFft(int size) {
        if (size <= 0 || (size & (size - 1)) != 0) {
            throw new IllegalArgumentException("FFT size must be a power of 2");
        }
        this.n = size;
        this.logN = Integer.numberOfTrailingZeros(size);
        this.cosTable = new float[size / 2];
        this.sinTable = new float[size / 2];
        this.window = new float[size];
        this.bitRev = new int[size];
        this.re = new float[size];
        this.im = new float[size];
        this.smoothedDb = new float[size];

        for (int i = 0; i < size / 2; i++) {
            double angle = -2.0 * Math.PI * i / size;
            cosTable[i] = (float) Math.cos(angle);
            sinTable[i] = (float) Math.sin(angle);
        }
        for (int i = 0; i < size; i++) {
            window[i] = (float) (0.5 * (1.0 - Math.cos(2.0 * Math.PI * i / (size - 1))));
            bitRev[i] = reverseBits(i, logN);
            smoothedDb[i] = -95f;
        }
    }

    private static int reverseBits(int x, int bits) {
        int r = 0;
        for (int i = 0; i < bits; i++) {
            r = (r << 1) | (x & 1);
            x >>>= 1;
        }
        return r;
    }

    public int getSize() {
        return n;
    }

    public void resetSmoothing() {
        hasPrev = false;
    }

    /**
     * Computes DC-centered power spectrum in dBFS from interleaved unsigned 8-bit I/Q bytes.
     * Bin 0 = -Fs/2, Bin N/2 = 0 Hz (center tuned frequency), Bin N-1 = +Fs/2.
     */
    public float[] computeSpectrumDb(byte[] iqBytes, int byteOffset, int byteLength, float[] iqLut) {
        if (byteLength < n * 2) {
            return smoothedDb.clone();
        }

        // Remove block DC mean for clean center display
        float meanI = 0f;
        float meanQ = 0f;
        for (int i = 0; i < n; i++) {
            int p = byteOffset + i * 2;
            meanI += iqLut[iqBytes[p] & 0xFF];
            meanQ += iqLut[iqBytes[p + 1] & 0xFF];
        }
        meanI /= n;
        meanQ /= n;

        for (int i = 0; i < n; i++) {
            int p = byteOffset + i * 2;
            float w = window[i];
            int dst = bitRev[i];
            re[dst] = (iqLut[iqBytes[p] & 0xFF] - meanI) * w;
            im[dst] = (iqLut[iqBytes[p + 1] & 0xFF] - meanQ) * w;
        }

        transform(re, im);

        int half = n / 2;
        float invN2 = 4.0f / ((float) n * (float) n); // Compensates Hann window coherent gain (0.5)
        for (int i = 0; i < n; i++) {
            int src = (i + half) & (n - 1); // FFT-shift: negative freqs first, DC at N/2
            float mag2 = (re[src] * re[src] + im[src] * im[src]) * invN2;
            float db = (float) (10.0 * Math.log10(mag2 + 1e-12));
            if (db < -110f) db = -110f;
            if (db > 0f) db = 0f;

            if (!hasPrev) {
                smoothedDb[i] = db;
            } else {
                smoothedDb[i] = 0.72f * smoothedDb[i] + 0.28f * db;
            }
        }
        hasPrev = true;
        return smoothedDb.clone();
    }

    /** In-place complex radix-2 FFT (input must already be bit-reversed). */
    public void transform(float[] real, float[] imag) {
        for (int size = 2; size <= n; size <<= 1) {
            int halfSize = size >>> 1;
            int tableStep = n / size;
            for (int i = 0; i < n; i += size) {
                int k = 0;
                for (int j = i; j < i + halfSize; j++) {
                    int m = j + halfSize;
                    float cos = cosTable[k];
                    float sin = sinTable[k];
                    float tRe = real[m] * cos - imag[m] * sin;
                    float tIm = real[m] * sin + imag[m] * cos;
                    real[m] = real[j] - tRe;
                    imag[m] = imag[j] - tIm;
                    real[j] += tRe;
                    imag[j] += tIm;
                    k += tableStep;
                }
            }
        }
    }

    /** Finds the peak bin index in a DC-centered spectrum array. */
    public static int findPeakBin(float[] spectrumDb) {
        int bestIdx = spectrumDb.length / 2;
        float bestVal = -999f;
        for (int i = 0; i < spectrumDb.length; i++) {
            if (spectrumDb[i] > bestVal) {
                bestVal = spectrumDb[i];
                bestIdx = i;
            }
        }
        return bestIdx;
    }

    /**
     * Measures how far the tuned center channel sticks above the local RF noise floor (dB).
     * Pure static/noise has SNR ~1-4 dB regardless of AGC gain; real radio carriers have +10 to +40 dB.
     *
     * @param spectrumDb    DC-centered FFT bins (center = length/2)
     * @param halfChanBins  Number of FFT bins on each side of DC belonging to the tuned channel
     */
    public static float computeCenterSnrDb(float[] spectrumDb, int halfChanBins) {
        if (spectrumDb == null || spectrumDb.length < 16) return 0f;
        int len = spectrumDb.length;
        int center = len / 2;
        int lo = Math.max(0, center - halfChanBins);
        int hi = Math.min(len - 1, center + halfChanBins);

        // Estimate noise floor using median of bins outside the tuned channel (ignore edge rolloff)
        int margin = len / 16;
        float[] outer = new float[len];
        int outerCount = 0;
        for (int i = margin; i < len - margin; i++) {
            if (i < lo - 4 || i > hi + 4) {
                outer[outerCount++] = spectrumDb[i];
            }
        }
        if (outerCount < 8) return 0f;
        java.util.Arrays.sort(outer, 0, outerCount);
        float noiseFloorDb = outer[outerCount / 2];

        // Compute top-3 average inside tuned channel (rejects single-bin DC spur)
        float max1 = -120f, max2 = -120f, max3 = -120f;
        for (int i = lo; i <= hi; i++) {
            // Skip exact center DC bin when narrowband to avoid RTL-SDR DC spike false locks
            if (halfChanBins >= 3 && i == center) continue;
            float v = spectrumDb[i];
            if (v > max1) { max3 = max2; max2 = max1; max1 = v; }
            else if (v > max2) { max3 = max2; max2 = v; }
            else if (v > max3) { max3 = v; }
        }
        float channelPeakDb = (max1 + max2 + max3) / 3.0f;
        return Math.max(0f, channelPeakDb - noiseFloorDb);
    }
}
