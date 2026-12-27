package com.nooelec.pushtuner.decoders;

import java.util.Arrays;

/**
 * IEC 62106 / RBDS FM Radio Data System (57 kHz BPSK, 1187.5 bps) decoder.
 * Operates on the 240 kSPS WFM baseband output prior to the 15 kHz audio filter.
 * Extracts Station Name (PS), RadioText (RT song/artist/info), Program Type (PTY),
 * and US Callsign / PI code.
 */
public final class RdsDecoder {

    public interface Listener {
        void onRdsUpdate(String piHex, String stationName, String radioText, String ptyName);
    }

    private static final double BASEBAND_RATE = 240_000.0;
    private static final double CARRIER_HZ = 57_000.0;
    private static final double BIT_RATE = 1187.5;
    private static final int DECIM = 12; // 240,000 / 12 = 20,000 Hz
    private static final double SYM_RATE = BASEBAND_RATE / DECIM; // 20,000 Hz
    private static final double SAMPLES_PER_BIT = SYM_RATE / BIT_RATE; // 16.842105...

    // IEC 62106 syndrome values for blocks A, B, C, C', D (generator 0x5B9)
    private static final int POLY = 0x5B9;
    private static final int OFFSET_A  = 0x0FC;
    private static final int OFFSET_B  = 0x198;
    private static final int OFFSET_C  = 0x168;
    private static final int OFFSET_CP = 0x350;
    private static final int OFFSET_D  = 0x1B4;

    // Direct remainder block26 mod G(x) equals the IEC 62106 offset word itself
    private static final int SYNDROME_A  = OFFSET_A;
    private static final int SYNDROME_B  = OFFSET_B;
    private static final int SYNDROME_C  = OFFSET_C;
    private static final int SYNDROME_CP = OFFSET_CP;
    private static final int SYNDROME_D  = OFFSET_D;

    private static final String[] RBDS_PTY = {
            "", "News", "Information", "Sports", "Talk", "Rock", "Classic Rock", "Adult Hits",
            "Soft Rock", "Top 40", "Country", "Oldies", "Soft", "Nostalgia", "Jazz", "Classical",
            "R&B", "Soft R&B", "Language", "Religious Music", "Religious Talk", "Personality",
            "Public", "College", "Spanish Talk", "Spanish Music", "Hip Hop", "", "",
            "Weather", "Emergency Test", "ALERT!"
    };

    private Listener listener;

    // 57 kHz Costas loop state
    private double carrierPhase = 0.0;
    private double carrierFreqStep = 2.0 * Math.PI * CARRIER_HZ / BASEBAND_RATE;
    private float lpfI = 0f;
    private float lpfQ = 0f;
    private int decimCount = 0;

    // Biphase clock recovery & matched filter at 20 kHz
    private final float[] symRing = new float[24];
    private int symPos = 0;
    private double bitClock = 0.0;
    private int prevDiffBit = 0;

    // Block framing & sync state
    private int shiftReg = 0;
    private boolean synced = false;
    private int expectedBlock = 0; // 0=A, 1=B, 2=C, 3=D
    private int bitsSinceBlock = 0;
    private int badBlockCount = 0;
    private final int[] groupWords = new int[4];

    // Decoded station metadata
    private int piCode = 0;
    private int ptyCode = 0;
    private final char[] psChars = new char[8];
    private final char[] rtChars = new char[64];
    private int lastRtAbFlag = -1;
    private String lastEmittedSignature = "";

    public RdsDecoder() {
        reset();
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void reset() {
        carrierPhase = 0.0;
        carrierFreqStep = 2.0 * Math.PI * CARRIER_HZ / BASEBAND_RATE;
        lpfI = 0f;
        lpfQ = 0f;
        decimCount = 0;
        Arrays.fill(symRing, 0f);
        symPos = 0;
        bitClock = 0.0;
        prevDiffBit = 0;
        shiftReg = 0;
        synced = false;
        expectedBlock = 0;
        bitsSinceBlock = 0;
        badBlockCount = 0;
        piCode = 0;
        ptyCode = 0;
        Arrays.fill(psChars, ' ');
        Arrays.fill(rtChars, ' ');
        lastRtAbFlag = -1;
        lastEmittedSignature = "";
    }

    /** Processes a single 240 kSPS WFM discriminator sample. */
    public void processBasebandSample(float sample) {
        float cos = (float) Math.cos(carrierPhase);
        float sin = (float) Math.sin(carrierPhase);
        carrierPhase += carrierFreqStep;
        if (carrierPhase > 2.0 * Math.PI) carrierPhase -= 2.0 * Math.PI;

        // Mix 57 kHz to DC + single-pole LPF (~2.4 kHz at 240 kSPS -> alpha ~ 0.06)
        float mixI = sample * cos * 2.0f;
        float mixQ = -sample * sin * 2.0f;
        lpfI += 0.062f * (mixI - lpfI);
        lpfQ += 0.062f * (mixQ - lpfQ);

        // Costas phase error update (BPSK: sign(I) * Q)
        float err = (lpfI >= 0f ? lpfQ : -lpfQ);
        // Clamp error to keep loop stable on noise
        if (err > 0.5f) err = 0.5f;
        if (err < -0.5f) err = -0.5f;
        carrierPhase += 0.012 * err;
        carrierFreqStep += 0.000015 * err;
        // Constrain carrier NCO within +/- 150 Hz of 57 kHz
        double minStep = 2.0 * Math.PI * (CARRIER_HZ - 150.0) / BASEBAND_RATE;
        double maxStep = 2.0 * Math.PI * (CARRIER_HZ + 150.0) / BASEBAND_RATE;
        if (carrierFreqStep < minStep) carrierFreqStep = minStep;
        if (carrierFreqStep > maxStep) carrierFreqStep = maxStep;

        decimCount++;
        if (decimCount < DECIM) {
            return;
        }
        decimCount = 0;

        process20kSymbolSample(lpfI);
    }

    private void process20kSymbolSample(float s) {
        symRing[symPos] = s;
        symPos = (symPos + 1) % symRing.length;

        bitClock += 1.0;
        if (bitClock >= SAMPLES_PER_BIT) {
            bitClock -= SAMPLES_PER_BIT;

            // Manchester / Biphase matched filter over ~16.84 samples:
            // First half (older 8 samples) minus second half (newest 8 samples)
            float firstHalf = 0f;
            float secondHalf = 0f;
            int len = symRing.length;
            for (int k = 0; k < 8; k++) {
                secondHalf += symRing[(symPos - 1 - k + len) % len];
                firstHalf += symRing[(symPos - 9 - k + len) % len];
            }
            float biphase = firstHalf - secondHalf;

            // Early-late timing adjustment using adjacent Manchester correlation
            float early = symRing[(symPos - 10 + len) % len] - symRing[(symPos - 2 + len) % len];
            float late = symRing[(symPos - 8 + len) % len] - symRing[(symPos - 1 + len) % len];
            float timingErr = (biphase >= 0f) ? (late - early) : (early - late);
            if (timingErr > 0.25f) timingErr = 0.25f;
            if (timingErr < -0.25f) timingErr = -0.25f;
            bitClock += 0.15 * timingErr;

            int rawBit = (biphase >= 0f) ? 1 : 0;
            int decodedBit = rawBit ^ prevDiffBit;
            prevDiffBit = rawBit;

            feedBit(decodedBit);
        }
    }

    /** Public hook for feeding raw decoded bits directly (also used in unit tests). */
    public void feedBit(int bit) {
        shiftReg = ((shiftReg << 1) | (bit & 1)) & 0x03FFFFFF; // 26-bit shift register

        if (!synced) {
            int syn = computeSyndrome(shiftReg);
            if (syn == SYNDROME_A) {
                synced = true;
                groupWords[0] = (shiftReg >>> 10) & 0xFFFF;
                expectedBlock = 1;
                bitsSinceBlock = 0;
                badBlockCount = 0;
            }
            return;
        }

        bitsSinceBlock++;
        if (bitsSinceBlock < 26) {
            return;
        }
        bitsSinceBlock = 0;

        int syn = computeSyndrome(shiftReg);
        boolean ok = false;
        if (expectedBlock == 0 && syn == SYNDROME_A) ok = true;
        else if (expectedBlock == 1 && syn == SYNDROME_B) ok = true;
        else if (expectedBlock == 2 && (syn == SYNDROME_C || syn == SYNDROME_CP)) ok = true;
        else if (expectedBlock == 3 && syn == SYNDROME_D) ok = true;

        if (ok) {
            groupWords[expectedBlock] = (shiftReg >>> 10) & 0xFFFF;
            badBlockCount = 0;
            if (expectedBlock == 3) {
                decodeGroup(groupWords[0], groupWords[1], groupWords[2], groupWords[3]);
                expectedBlock = 0;
            } else {
                expectedBlock++;
            }
        } else {
            badBlockCount++;
            expectedBlock = (expectedBlock + 1) & 3;
            if (badBlockCount >= 8) {
                synced = false;
                badBlockCount = 0;
            }
        }
    }

    private void decodeGroup(int a, int b, int c, int d) {
        piCode = a;
        int groupType = (b >>> 12) & 0x0F;
        boolean versionB = ((b >>> 11) & 1) == 1;
        ptyCode = (b >>> 5) & 0x1F;

        if (groupType == 0) {
            // Group 0A/0B: 8-char Program Service (Station Name)
            int seg = b & 0x03;
            char ch1 = sanitizeChar((d >>> 8) & 0xFF);
            char ch2 = sanitizeChar(d & 0xFF);
            psChars[seg * 2] = ch1;
            psChars[seg * 2 + 1] = ch2;
        } else if (groupType == 2) {
            // Group 2A/2B: RadioText (64 or 32 chars)
            int abFlag = (b >>> 4) & 1;
            if (lastRtAbFlag != -1 && abFlag != lastRtAbFlag) {
                Arrays.fill(rtChars, ' ');
            }
            lastRtAbFlag = abFlag;
            int seg = b & 0x0F;
            if (!versionB) {
                int idx = seg * 4;
                if (idx + 3 < rtChars.length) {
                    rtChars[idx]     = sanitizeChar((c >>> 8) & 0xFF);
                    rtChars[idx + 1] = sanitizeChar(c & 0xFF);
                    rtChars[idx + 2] = sanitizeChar((d >>> 8) & 0xFF);
                    rtChars[idx + 3] = sanitizeChar(d & 0xFF);
                }
            } else {
                int idx = seg * 2;
                if (idx + 1 < rtChars.length) {
                    rtChars[idx]     = sanitizeChar((d >>> 8) & 0xFF);
                    rtChars[idx + 1] = sanitizeChar(d & 0xFF);
                }
            }
        }

        String ps = new String(psChars).trim();
        String rt = new String(rtChars).replace('\r', ' ').trim();
        String pty = (ptyCode >= 0 && ptyCode < RBDS_PTY.length) ? RBDS_PTY[ptyCode] : "";
        String piHex = String.format("%04X", piCode);

        String sig = piHex + "|" + ps + "|" + rt + "|" + pty;
        if (!sig.equals(lastEmittedSignature) && (!ps.isEmpty() || !rt.isEmpty())) {
            lastEmittedSignature = sig;
            Listener l = listener;
            if (l != null) {
                l.onRdsUpdate(piHex, ps, rt, pty);
            }
        }
    }

    private static char sanitizeChar(int b) {
        if (b == 0x0D) return '\r';
        if (b >= 32 && b <= 126) return (char) b;
        return ' ';
    }

    /** IEC 62106 10-bit CRC syndrome computation over a 26-bit RDS block. */
    public static int computeSyndrome(int block26) {
        int reg = 0;
        for (int i = 25; i >= 0; i--) {
            int bit = (block26 >>> i) & 1;
            int msb = (reg >>> 9) & 1;
            reg = ((reg << 1) | bit) & 0x3FF;
            if (msb != 0) {
                reg ^= (POLY & 0x3FF);
            }
        }
        return reg;
    }

    /** Encodes a 16-bit data word into a valid 26-bit RDS block with IEC 62106 checkword + offset. */
    public static int encodeBlock(int data16, int blockIndex) {
        int offset;
        switch (blockIndex) {
            case 0: offset = OFFSET_A; break;
            case 1: offset = OFFSET_B; break;
            case 2: offset = OFFSET_C; break;
            default: offset = OFFSET_D; break;
        }
        int reg = 0;
        for (int i = 15; i >= 0; i--) {
            int bit = (data16 >>> i) & 1;
            int fb = ((reg >>> 9) & 1) ^ bit;
            reg = (reg << 1) & 0x3FF;
            if (fb != 0) {
                reg ^= (POLY & 0x3FF);
            }
        }
        int checkword = (reg ^ offset) & 0x3FF;
        return ((data16 & 0xFFFF) << 10) | checkword;
    }

    public String getStationName() { return new String(psChars).trim(); }
    public String getRadioText() { return new String(rtChars).replace('\r', ' ').trim(); }
    public String getPtyName() { return (ptyCode >= 0 && ptyCode < RBDS_PTY.length) ? RBDS_PTY[ptyCode] : ""; }
    public String getPiHex() { return piCode == 0 ? "" : String.format("%04X", piCode); }
}
