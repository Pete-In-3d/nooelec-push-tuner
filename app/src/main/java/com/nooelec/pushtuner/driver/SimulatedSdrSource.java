package com.nooelec.pushtuner.driver;

import java.util.Random;

/**
 * Built-in RF Demo / Simulator I/Q generator so the user can test push-button tuning,
 * preset banks, spectrum peaks, squelch, and auto-seek before plugging in the Nooelec dongle.
 */
public final class SimulatedSdrSource implements SdrSource {
    private static final int SAMPLE_RATE = Rtl2832Device.DEFAULT_SAMPLE_RATE;

    private static final class VirtualStation {
        final long freqHz;
        final int type; // 0=WFM chord, 1=NFM weather tone, 2=AM beacon, 3=WWV ticks
        final float amplitude;
        final float modHz;

        VirtualStation(long freqHz, int type, float amplitude, float modHz) {
            this.freqHz = freqHz;
            this.type = type;
            this.amplitude = amplitude;
            this.modHz = modHz;
        }
    }

    private static final VirtualStation[] STATIONS = {
            new VirtualStation(88_500_000L,  0, 0.55f, 440f),
            new VirtualStation(91_500_000L,  0, 0.62f, 523.25f),
            new VirtualStation(95_500_000L,  0, 0.68f, 392f),
            new VirtualStation(98_700_000L,  0, 0.65f, 493.88f),
            new VirtualStation(101_100_000L, 0, 0.72f, 440f),
            new VirtualStation(104_300_000L, 0, 0.60f, 587.33f),
            new VirtualStation(106_700_000L, 0, 0.58f, 329.63f),
            new VirtualStation(162_400_000L, 1, 0.62f, 1050f),
            new VirtualStation(162_550_000L, 1, 0.70f, 880f),
            new VirtualStation(121_500_000L, 2, 0.60f, 1000f),
            new VirtualStation(122_800_000L, 2, 0.52f, 700f),
            new VirtualStation(146_520_000L, 1, 0.64f, 660f),
            new VirtualStation(156_800_000L, 1, 0.62f, 784f),
            new VirtualStation(462_562_500L, 1, 0.66f, 600f),
            new VirtualStation(10_000_000L,  3, 0.65f, 1000f),
            new VirtualStation(27_185_000L,  2, 0.55f, 520f)
    };

    private volatile long centerFreqHz = 101_100_000L;
    private volatile boolean closed = false;
    private double carrierPhase = 0.0;
    private double audioPhase = 0.0;
    private long sampleCounter = 0L;
    private final Random rng = new Random(1337);

    @Override
    public String getSourceName() {
        return "Demo RF Simulator (Plug in NESDR v5 for Live RF)";
    }

    @Override
    public int getSampleRate() {
        return SAMPLE_RATE;
    }

    @Override
    public void setCenterFrequency(long freqHz) {
        this.centerFreqHz = freqHz;
    }

    @Override
    public void setGainMode(boolean manual) {}

    @Override
    public void setGain(int tenthDb) {}

    @Override
    public void setPpmCorrection(int ppm) {}

    @Override
    public void setDirectSamplingPolicy(Rtl2832Device.DirectSamplingPolicy policy) {}

    @Override
    public void setBiasTee(boolean enabled) {}

    @Override
    public int getActiveDirectSampling() {
        return centerFreqHz < Rtl2832Device.HF_DIRECT_THRESHOLD_HZ ? 2 : 0;
    }

    @Override
    public int readIq(byte[] buffer, int length) {
        if (closed) return -1;
        long cf = centerFreqHz;
        int pairs = length / 2;

        // Pace close to real-time (~8.5 ms per 8192 pairs at 960 kSPS)
        long sleepMs = Math.max(1L, (pairs * 1000L) / SAMPLE_RATE);
        try {
            Thread.sleep(sleepMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }

        VirtualStation active = null;
        long offsetHz = 0L;
        for (VirtualStation st : STATIONS) {
            long diff = st.freqHz - cf;
            if (Math.abs(diff) <= SAMPLE_RATE / 2L) {
                active = st;
                offsetHz = diff;
                break;
            }
        }

        double twoPiOverFs = 2.0 * Math.PI / SAMPLE_RATE;
        double offsetStep = twoPiOverFs * offsetHz;
        float noiseAmp = 0.045f;

        for (int n = 0; n < pairs; n++) {
            float iVal = (rng.nextFloat() * 2f - 1f) * noiseAmp;
            float qVal = (rng.nextFloat() * 2f - 1f) * noiseAmp;

            if (active != null) {
                double tSec = (sampleCounter + n) / (double) SAMPLE_RATE;
                double audio;
                if (active.type == 0) {
                    // Warm 3-note arpeggio shimmer for WFM demo
                    int note = ((int) (tSec * 2.0)) % 3;
                    double mult = (note == 0) ? 1.0 : (note == 1 ? 1.25 : 1.5);
                    audioPhase += twoPiOverFs * (active.modHz * mult);
                    audio = 0.65 * Math.sin(audioPhase);
                    double devHz = 45_000.0;
                    carrierPhase += offsetStep + twoPiOverFs * devHz * audio;
                    iVal += (float) (active.amplitude * Math.cos(carrierPhase));
                    qVal += (float) (active.amplitude * Math.sin(carrierPhase));
                } else if (active.type == 1) {
                    // NFM tone with gentle cadence
                    double env = (Math.sin(2.0 * Math.PI * 0.5 * tSec) > -0.2) ? 1.0 : 0.15;
                    audioPhase += twoPiOverFs * active.modHz;
                    audio = env * Math.sin(audioPhase);
                    double devHz = 3_500.0;
                    carrierPhase += offsetStep + twoPiOverFs * devHz * audio;
                    iVal += (float) (active.amplitude * Math.cos(carrierPhase));
                    qVal += (float) (active.amplitude * Math.sin(carrierPhase));
                } else if (active.type == 2) {
                    // AM aviation beacon
                    double env = ((tSec % 1.2) < 0.35) ? 0.7 : 0.0;
                    audioPhase += twoPiOverFs * active.modHz;
                    double am = active.amplitude * (0.55 + 0.45 * env * Math.sin(audioPhase));
                    carrierPhase += offsetStep;
                    iVal += (float) (am * Math.cos(carrierPhase));
                    qVal += (float) (am * Math.sin(carrierPhase));
                } else {
                    // WWV 1-second 1000 Hz tick pulse
                    double frac = tSec - Math.floor(tSec);
                    double env = (frac < 0.05) ? 0.85 : 0.0;
                    audioPhase += twoPiOverFs * 1000.0;
                    double am = active.amplitude * (0.55 + 0.45 * env * Math.sin(audioPhase));
                    carrierPhase += offsetStep;
                    iVal += (float) (am * Math.cos(carrierPhase));
                    qVal += (float) (am * Math.sin(carrierPhase));
                }
            }

            if (carrierPhase > 1e6 || carrierPhase < -1e6) {
                carrierPhase %= (2.0 * Math.PI);
            }
            if (audioPhase > 1e6) {
                audioPhase %= (2.0 * Math.PI);
            }

            int ib = Math.max(0, Math.min(255, Math.round(iVal * 127f + 127.5f)));
            int qb = Math.max(0, Math.min(255, Math.round(qVal * 127f + 127.5f)));
            buffer[2 * n] = (byte) ib;
            buffer[2 * n + 1] = (byte) qb;
        }

        sampleCounter += pairs;
        return pairs * 2;
    }

    @Override
    public void close() {
        closed = true;
    }
}
