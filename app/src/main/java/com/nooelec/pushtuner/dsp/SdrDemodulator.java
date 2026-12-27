package com.nooelec.pushtuner.dsp;

import com.nooelec.pushtuner.model.DemodMode;

/**
 * Real-time SDR DSP demodulator for RTL2832U 960 kSPS unsigned 8-bit I/Q streams.
 * Produces 48 kHz 16-bit mono PCM audio for WFM, NFM, AM, USB, and LSB modes,
 * along with accurate in-channel signal strength (dBFS) and click-free squelch.
 */
public final class SdrDemodulator {
    public static final int INPUT_SAMPLE_RATE = 960_000;
    public static final int INTERMEDIATE_RATE = 240_000; // Decimate by 4
    public static final int AUDIO_SAMPLE_RATE = 48_000;  // Decimate by 5

    private static final int DECIM1 = 4;
    private static final int DECIM2 = 5;

    // Precomputed unsigned-byte [0..255] -> [-1.0..+1.0] lookup table
    public static final float[] IQ_LUT = new float[256];
    static {
        for (int i = 0; i < 256; i++) {
            IQ_LUT[i] = (i - 127.5f) / 127.5f;
        }
    }

    // Windowed-sinc FIR filters
    private final float[] stage1Fir;     // 960 kSPS -> 240 kSPS (cutoff 95 kHz)
    private final float[] wfmAudioFir;   // 240 kSPS -> 48 kSPS (cutoff 15 kHz)
    private final float[] narrowChanFir; // 240 kSPS -> 48 kSPS (cutoff 9 kHz for NFM/AM/SSB)
    private final float[] ssbWeaverFir;  // 48 kSPS Weaver lowpass (cutoff 1.35 kHz)

    // Stage-1 ring history
    private final float[] s1HistI;
    private final float[] s1HistQ;
    private int s1Pos = 0;
    private int s1Count = 0;

    // Stage-2 ring history (complex for narrow modes, real for WFM audio)
    private final float[] s2HistI;
    private final float[] s2HistQ;
    private final float[] wfmAudioHist;
    private int s2Pos = 0;
    private int s2Count = 0;

    // SSB Weaver history
    private final float[] ssbHistI;
    private final float[] ssbHistQ;
    private int ssbPos = 0;
    private double weaverPhase = 0.0;

    // DC blockers & FM/AM state
    private float dcI = 0f;
    private float dcQ = 0f;
    private float prevI = 1f;
    private float prevQ = 0f;
    private float deemphState = 0f;
    private float amDcEnv = 0f;
    private float audioHpPrevIn = 0f;
    private float audioHpPrevOut = 0f;
    private float audioLpState = 0f;
    private float agcGain = 1.0f;

    public interface WfmBasebandTap {
        void onWfm240kSample(float sample);
    }

    public interface NfmDiscrimTap {
        void onNfm48kRawSample(float sample);
    }

    // Squelch & signal meter state
    private volatile DemodMode mode = DemodMode.WFM;
    private volatile float squelchDb = -65f;
    private volatile float volume = 0.85f;
    private volatile boolean muted = false;
    private volatile float signalDb = -95f;
    private volatile boolean squelchOpen = false;
    private float squelchRamp = 0f;

    private volatile WfmBasebandTap wfmBasebandTap;
    private volatile NfmDiscrimTap nfmDiscrimTap;

    // Reusable work buffer for audio output
    private short[] pcmOut = new short[1024];

    public void setWfmBasebandTap(WfmBasebandTap tap) {
        this.wfmBasebandTap = tap;
    }

    public void setNfmDiscrimTap(NfmDiscrimTap tap) {
        this.nfmDiscrimTap = tap;
    }

    public SdrDemodulator() {
        this.stage1Fir = designLowPassFir(15, 95_000.0, INPUT_SAMPLE_RATE);
        this.wfmAudioFir = designLowPassFir(19, 15_000.0, INTERMEDIATE_RATE);
        this.narrowChanFir = designLowPassFir(23, 9_000.0, INTERMEDIATE_RATE);
        this.ssbWeaverFir = designLowPassFir(23, 1_350.0, AUDIO_SAMPLE_RATE);

        this.s1HistI = new float[stage1Fir.length];
        this.s1HistQ = new float[stage1Fir.length];
        this.s2HistI = new float[narrowChanFir.length];
        this.s2HistQ = new float[narrowChanFir.length];
        this.wfmAudioHist = new float[wfmAudioFir.length];
        this.ssbHistI = new float[ssbWeaverFir.length];
        this.ssbHistQ = new float[ssbWeaverFir.length];
    }

    /** Designs a unity-DC-gain Hamming-windowed sinc low-pass FIR filter. */
    public static float[] designLowPassFir(int numTaps, double cutoffHz, double sampleRate) {
        float[] h = new float[numTaps];
        double fc = cutoffHz / sampleRate;
        int mid = (numTaps - 1) / 2;
        double sum = 0.0;
        for (int i = 0; i < numTaps; i++) {
            int n = i - mid;
            double sinc = (n == 0) ? (2.0 * fc) : (Math.sin(2.0 * Math.PI * fc * n) / (Math.PI * n));
            double win = 0.54 - 0.46 * Math.cos(2.0 * Math.PI * i / (numTaps - 1));
            h[i] = (float) (sinc * win);
            sum += h[i];
        }
        for (int i = 0; i < numTaps; i++) {
            h[i] = (float) (h[i] / sum);
        }
        return h;
    }

    public void setMode(DemodMode newMode) {
        if (newMode != null && this.mode != newMode) {
            this.mode = newMode;
            resetFilterState();
        }
    }

    public DemodMode getMode() {
        return mode;
    }

    public void setSquelchDb(float db) {
        this.squelchDb = db;
    }

    public float getSquelchDb() {
        return squelchDb;
    }

    public void setVolume(float vol) {
        this.volume = Math.max(0f, Math.min(1.5f, vol));
    }

    public void setMuted(boolean muted) {
        this.muted = muted;
    }

    public boolean isMuted() {
        return muted;
    }

    public float getSignalDb() {
        return signalDb;
    }

    public boolean isSquelchOpen() {
        return squelchOpen;
    }

    public void resetSignalMeter() {
        signalDb = -95f;
        squelchOpen = false;
    }

    public void resetFilterState() {
        prevI = 1f;
        prevQ = 0f;
        deemphState = 0f;
        amDcEnv = 0f;
        audioHpPrevIn = 0f;
        audioHpPrevOut = 0f;
        audioLpState = 0f;
        agcGain = 1.0f;
    }

    /**
     * Demodulates a block of interleaved unsigned 8-bit I/Q samples at 960 kSPS
     * into 48 kHz 16-bit PCM audio.
     *
     * @return number of valid samples written into the returned PCM buffer (use {@link #getPcmBuffer()}).
     */
    public int processIq(byte[] iqBytes, int byteLength) {
        int iqPairs = byteLength / 2;
        int maxAudio = (iqPairs / (DECIM1 * DECIM2)) + 8;
        if (pcmOut.length < maxAudio) {
            pcmOut = new short[maxAudio];
        }

        DemodMode curMode = this.mode;
        int outCount = 0;

        // 75 us US FM de-emphasis at 240 kSPS: alpha = 1 / (1 + 240000 * 75e-6) = 1/19
        final float deemphAlpha = 1.0f / 19.0f;
        final float wfmGain = (float) (INTERMEDIATE_RATE / (2.0 * Math.PI * 75_000.0));
        final float nfmGain = (float) (AUDIO_SAMPLE_RATE / (2.0 * Math.PI * 5_000.0));
        final double weaverStep = 2.0 * Math.PI * 1_500.0 / AUDIO_SAMPLE_RATE;

        final int s1Len = stage1Fir.length;
        final int wfmLen = wfmAudioFir.length;
        final int narLen = narrowChanFir.length;
        final int ssbLen = ssbWeaverFir.length;

        double chanPowerAccum = 0.0;
        int chanPowerCount = 0;

        for (int n = 0; n < iqPairs; n++) {
            float rawI = IQ_LUT[iqBytes[2 * n] & 0xFF];
            float rawQ = IQ_LUT[iqBytes[2 * n + 1] & 0xFF];

            // Slow DC offset tracker (eliminates RTL2832U center DC spike)
            dcI += 0.0002f * (rawI - dcI);
            dcQ += 0.0002f * (rawQ - dcQ);
            float ci = rawI - dcI;
            float cq = rawQ - dcQ;

            s1HistI[s1Pos] = ci;
            s1HistQ[s1Pos] = cq;
            s1Pos = (s1Pos + 1) % s1Len;

            s1Count++;
            if (s1Count < DECIM1) {
                continue;
            }
            s1Count = 0;

            // Stage-1 FIR decimate-by-4 -> 240 kSPS
            float decI = 0f;
            float decQ = 0f;
            int idx = s1Pos;
            for (int k = 0; k < s1Len; k++) {
                float coeff = stage1Fir[k];
                decI += s1HistI[idx] * coeff;
                decQ += s1HistQ[idx] * coeff;
                idx++;
                if (idx == s1Len) idx = 0;
            }

            if (curMode == DemodMode.WFM) {
                chanPowerAccum += (decI * decI + decQ * decQ);
                chanPowerCount++;

                // Polar FM discriminator at 240 kSPS
                float re = decI * prevI + decQ * prevQ;
                float im = decQ * prevI - decI * prevQ;
                prevI = decI;
                prevQ = decQ;

                float phaseDiff = (float) Math.atan2(im, re);
                float audio240 = phaseDiff * wfmGain;

                WfmBasebandTap wTap = this.wfmBasebandTap;
                if (wTap != null) {
                    wTap.onWfm240kSample(audio240);
                }

                // 75 us US broadcast FM de-emphasis
                deemphState += deemphAlpha * (audio240 - deemphState);

                wfmAudioHist[s2Pos % wfmLen] = deemphState;
                s2Pos = (s2Pos + 1) % wfmLen;
                s2Count++;
                if (s2Count < DECIM2) {
                    continue;
                }
                s2Count = 0;

                if (chanPowerCount >= 320) {
                    updateSignalAndSquelch(chanPowerAccum / chanPowerCount);
                    chanPowerAccum = 0.0;
                    chanPowerCount = 0;
                }

                // Decimate audio 240 kSPS -> 48 kSPS with 15 kHz LPF
                float audio48 = 0f;
                int aIdx = s2Pos;
                for (int k = 0; k < wfmLen; k++) {
                    audio48 += wfmAudioHist[aIdx] * wfmAudioFir[k];
                    aIdx++;
                    if (aIdx == wfmLen) aIdx = 0;
                }

                pcmOut[outCount++] = finalizeAudioSample(audio48 * 0.9f);
            } else {
                // Narrowband modes: decimate 240 kSPS -> 48 kSPS with tight channel FIR
                s2HistI[s2Pos % narLen] = decI;
                s2HistQ[s2Pos % narLen] = decQ;
                s2Pos = (s2Pos + 1) % narLen;
                s2Count++;
                if (s2Count < DECIM2) {
                    continue;
                }
                s2Count = 0;

                float chI = 0f;
                float chQ = 0f;
                int cIdx = s2Pos;
                for (int k = 0; k < narLen; k++) {
                    float coeff = narrowChanFir[k];
                    chI += s2HistI[cIdx] * coeff;
                    chQ += s2HistQ[cIdx] * coeff;
                    cIdx++;
                    if (cIdx == narLen) cIdx = 0;
                }

                chanPowerAccum += (chI * chI + chQ * chQ);
                chanPowerCount++;
                if (chanPowerCount >= 64) {
                    updateSignalAndSquelch(chanPowerAccum / chanPowerCount);
                    chanPowerAccum = 0.0;
                    chanPowerCount = 0;
                }

                float sample = 0f;
                if (curMode == DemodMode.NFM) {
                    float re = chI * prevI + chQ * prevQ;
                    float im = chQ * prevI - chI * prevQ;
                    prevI = chI;
                    prevQ = chQ;

                    float rawAudio = (float) Math.atan2(im, re) * nfmGain;
                    NfmDiscrimTap nTap = this.nfmDiscrimTap;
                    if (nTap != null) {
                        nTap.onNfm48kRawSample(rawAudio);
                    }
                    // 250 Hz high-pass (blocks CTCSS hum) + 3.4 kHz low-pass voice filter
                    float hp = 0.968f * (audioHpPrevOut + rawAudio - audioHpPrevIn);
                    audioHpPrevIn = rawAudio;
                    audioHpPrevOut = hp;
                    audioLpState += 0.36f * (hp - audioLpState);
                    sample = audioLpState * 0.85f;
                } else if (curMode == DemodMode.AM) {
                    float env = (float) Math.hypot(chI, chQ);
                    amDcEnv += 0.002f * (env - amDcEnv);
                    float ac = env - amDcEnv;

                    // Soft AGC so weak airband / AM stations are clearly audible
                    float target = 0.35f;
                    float err = Math.abs(ac) * agcGain;
                    if (err > target) {
                        agcGain *= 0.992f;
                    } else {
                        agcGain = Math.min(25f, agcGain * 1.0004f);
                    }
                    float scaled = ac * agcGain;
                    audioLpState += 0.42f * (scaled - audioLpState);
                    sample = audioLpState;
                } else {
                    // Weaver SSB (USB shifts -1.5 kHz, filters +/-1.35 kHz, shifts +1.5 kHz; LSB reversed)
                    float cosW = (float) Math.cos(weaverPhase);
                    float sinW = (float) Math.sin(weaverPhase);
                    weaverPhase += weaverStep;
                    if (weaverPhase > 2.0 * Math.PI) weaverPhase -= 2.0 * Math.PI;

                    float shiftSin = (curMode == DemodMode.USB) ? -sinW : sinW;
                    float mI = chI * cosW - chQ * shiftSin;
                    float mQ = chI * shiftSin + chQ * cosW;

                    ssbHistI[ssbPos] = mI;
                    ssbHistQ[ssbPos] = mQ;
                    ssbPos = (ssbPos + 1) % ssbLen;

                    float fI = 0f;
                    float fQ = 0f;
                    int sIdx = ssbPos;
                    for (int k = 0; k < ssbLen; k++) {
                        float coeff = ssbWeaverFir[k];
                        fI += ssbHistI[sIdx] * coeff;
                        fQ += ssbHistQ[sIdx] * coeff;
                        sIdx++;
                        if (sIdx == ssbLen) sIdx = 0;
                    }

                    // Mix back up to audible 300-2850 Hz
                    float upSin = (curMode == DemodMode.USB) ? sinW : -sinW;
                    float ssbAudio = fI * cosW - fQ * upSin;

                    float err = Math.abs(ssbAudio) * agcGain;
                    if (err > 0.35f) {
                        agcGain *= 0.990f;
                    } else {
                        agcGain = Math.min(40f, agcGain * 1.0006f);
                    }
                    sample = ssbAudio * agcGain;
                }

                pcmOut[outCount++] = finalizeAudioSample(sample);
            }
        }

        if (chanPowerCount > 0) {
            updateSignalAndSquelch(chanPowerAccum / chanPowerCount);
        }

        return outCount;
    }

    private void updateSignalAndSquelch(double avgPower) {
        float instantDb = (float) (10.0 * Math.log10(avgPower + 1e-12));
        if (instantDb < -110f) instantDb = -110f;
        if (instantDb > 0f) instantDb = 0f;
        signalDb = 0.65f * signalDb + 0.35f * instantDb;

        // Hysteresis: opens at squelchDb, closes 2.5 dB below to prevent chatter
        if (squelchOpen) {
            if (signalDb < squelchDb - 2.5f) {
                squelchOpen = false;
            }
        } else {
            if (signalDb >= squelchDb) {
                squelchOpen = true;
            }
        }
    }

    private short finalizeAudioSample(float sample) {
        float targetGate = (!muted && (squelchOpen || squelchDb <= -98f)) ? 1.0f : 0.0f;
        squelchRamp += (targetGate - squelchRamp) * 0.015f;

        float out = sample * volume * squelchRamp;
        // Soft limiter prevents digital harshness on strong peaks
        out = (float) Math.tanh(out);
        int pcm = Math.round(out * 32760f);
        if (pcm > 32767) pcm = 32767;
        if (pcm < -32768) pcm = -32768;
        return (short) pcm;
    }

    public short[] getPcmBuffer() {
        return pcmOut;
    }
}
