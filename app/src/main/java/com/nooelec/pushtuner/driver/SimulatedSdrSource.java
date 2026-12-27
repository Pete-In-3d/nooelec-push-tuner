package com.nooelec.pushtuner.driver;

import com.nooelec.pushtuner.decoders.AprsDecoder;
import com.nooelec.pushtuner.decoders.RdsDecoder;
import com.nooelec.pushtuner.decoders.UtilityMeterDecoder;

import java.util.Random;

/**
 * Built-in RF Demo / Simulator I/Q generator that synthesizes authentic RF waveforms for:
 *  - Broadcast FM + real 57 kHz IEC 62106 RDS subcarrier (101.1 MHz)
 *  - Bell 202 1200-baud AX.25 APRS packets (144.390 MHz)
 *  - Martin M1 SSTV color test picture (145.800 MHz ISS SSTV)
 *  - HF WEFAX 120 LPM weather chart (8.682 MHz USB)
 *  - 900 MHz Itron ERT SCM Utility Meter OOK/Manchester broadcasts (912.6 MHz)
 *  - NOAA Weather, Airband AM, and WWV time ticks
 */
public final class SimulatedSdrSource implements SdrSource {
    private static final int SAMPLE_RATE = Rtl2832Device.DEFAULT_SAMPLE_RATE;

    private volatile long centerFreqHz = 101_100_000L;
    private volatile boolean closed = false;
    private double carrierPhase = 0.0;
    private double audioPhase = 0.0;
    private double rdsCarrierPhase = 0.0;
    private long sampleCounter = 0L;
    private final Random rng = new Random(1337);

    // Prebuilt RDS bitstream (Station "NOOELEC " + RadioText)
    private final int[] rdsBits;
    // Prebuilt APRS AX.25 NRZI tone stream
    private final boolean[] aprsToneMarks;
    // Prebuilt 3 simulated ERT SCM Utility Meter OOK packets (your Electric, your Gas, neighbor Water)
    private final boolean[][] meterPackets;
    private final float[] meterAmps = {0.72f, 0.34f, 0.14f};

    public SimulatedSdrSource() {
        this.rdsBits = buildDemoRdsBits();
        this.aprsToneMarks = buildDemoAprsMarks();
        this.meterPackets = new boolean[][]{
                UtilityMeterDecoder.encodeScmPacketBits(48_219_304L, 7, 14_829L, 0, 0), // Strong close Electric
                UtilityMeterDecoder.encodeScmPacketBits(19_405_112L, 9,  3_412L, 0, 0), // Medium close Gas
                UtilityMeterDecoder.encodeScmPacketBits(61_882_049L, 3, 28_910L, 0, 0)  // Weaker neighbor Water
        };
    }

    private static int[] buildDemoRdsBits() {
        String ps = "NOOELEC ";
        String rt = "Nooelec NESDR v5 Push Tuner - Live RDS Demo!                    ";
        int pi = 0x5A3C;
        int pty = 15; // Classical / Demo
        // 4 Group 0A (PS) + 16 Group 2A (RT) = 20 groups * 104 bits = 2080 bits
        int[] bits = new int[20 * 104];
        int p = 0;
        for (int seg = 0; seg < 4; seg++) {
            int b = (0 << 12) | (pty << 5) | seg;
            int d = ((ps.charAt(seg * 2) & 0xFF) << 8) | (ps.charAt(seg * 2 + 1) & 0xFF);
            p = writeRdsGroup(bits, p, pi, b, 0xE000, d);
        }
        for (int seg = 0; seg < 16; seg++) {
            int b = (2 << 12) | (pty << 5) | seg;
            int c = ((rt.charAt(seg * 4) & 0xFF) << 8) | (rt.charAt(seg * 4 + 1) & 0xFF);
            int d = ((rt.charAt(seg * 4 + 2) & 0xFF) << 8) | (rt.charAt(seg * 4 + 3) & 0xFF);
            p = writeRdsGroup(bits, p, pi, b, c, d);
        }
        // IEC 62106 differential pre-encoding: out[i] = out[i-1] ^ in[i]
        int prev = 0;
        for (int i = 0; i < bits.length; i++) {
            prev ^= bits[i];
            bits[i] = prev;
        }
        return bits;
    }

    private static int writeRdsGroup(int[] out, int pos, int a, int b, int c, int d) {
        int[] blocks = {
                RdsDecoder.encodeBlock(a, 0),
                RdsDecoder.encodeBlock(b, 1),
                RdsDecoder.encodeBlock(c, 2),
                RdsDecoder.encodeBlock(d, 3)
        };
        for (int blk : blocks) {
            for (int i = 25; i >= 0; i--) {
                out[pos++] = (blk >>> i) & 1;
            }
        }
        return pos;
    }

    private static boolean[] buildDemoAprsMarks() {
        byte[] frame = AprsDecoder.buildAx25UiFrame(
                "N0ELC-9", "APRS", "WIDE1-1",
                "!3746.50N/12225.10W>Nooelec NESDR v5 S25 Ultra Mobile SDR");
        // 16 preamble flags (0x7E) + stuffed frame bits + 4 post flags
        boolean[] rawBits = new boolean[4096];
        int n = 0;
        for (int f = 0; f < 16; f++) {
            int flag = 0x7E;
            for (int b = 0; b < 8; b++) rawBits[n++] = ((flag >>> b) & 1) != 0;
        }
        int ones = 0;
        for (byte by : frame) {
            for (int b = 0; b < 8; b++) {
                boolean bit = (((by & 0xFF) >>> b) & 1) != 0;
                rawBits[n++] = bit;
                if (bit) {
                    ones++;
                    if (ones == 5) {
                        rawBits[n++] = false; // HDLC bit stuffing
                        ones = 0;
                    }
                } else {
                    ones = 0;
                }
            }
        }
        for (int f = 0; f < 4; f++) {
            int flag = 0x7E;
            for (int b = 0; b < 8; b++) rawBits[n++] = ((flag >>> b) & 1) != 0;
        }
        // NRZI encode: bit 0 toggles tone, bit 1 keeps tone
        boolean[] marks = new boolean[n];
        boolean curMark = true;
        for (int i = 0; i < n; i++) {
            if (!rawBits[i]) curMark = !curMark;
            marks[i] = curMark;
        }
        return marks;
    }

    @Override public String getSourceName() { return "Demo RF Simulator (Plug in NESDR v5 for Live RF)"; }
    @Override public int getSampleRate() { return SAMPLE_RATE; }
    @Override public void setCenterFrequency(long freqHz) { this.centerFreqHz = freqHz; }
    @Override public void setGainMode(boolean manual) {}
    @Override public void setGain(int tenthDb) {}
    @Override public void setPpmCorrection(int ppm) {}
    @Override public void setDirectSamplingPolicy(Rtl2832Device.DirectSamplingPolicy policy) {}
    @Override public void setBiasTee(boolean enabled) {}
    @Override public int getActiveDirectSampling() { return centerFreqHz < Rtl2832Device.HF_DIRECT_THRESHOLD_HZ ? 2 : 0; }

    @Override
    public int readIq(byte[] buffer, int length) {
        if (closed) return -1;
        long cf = centerFreqHz;
        int pairs = length / 2;

        long sleepMs = Math.max(1L, (pairs * 1000L) / SAMPLE_RATE);
        try {
            Thread.sleep(sleepMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return -1;
        }

        double twoPiOverFs = 2.0 * Math.PI / SAMPLE_RATE;
        float noiseAmp = 0.04f;

        boolean isWfmRds = Math.abs(cf - 101_100_000L) < 100_000L || Math.abs(cf - 95_500_000L) < 100_000L;
        boolean isAprs = Math.abs(cf - 144_390_000L) < 20_000L || Math.abs(cf - 145_825_000L) < 20_000L;
        boolean isSstv = Math.abs(cf - 145_800_000L) < 20_000L || Math.abs(cf - 437_550_000L) < 20_000L
                || Math.abs(cf - 145_500_000L) < 20_000L;
        boolean isLrpt = Math.abs(cf - 137_900_000L) < 30_000L || Math.abs(cf - 137_100_000L) < 30_000L;
        boolean isWefax = Math.abs(cf - 8_682_000L) < 15_000L || Math.abs(cf - 9_110_000L) < 15_000L;
        boolean isMeters = (cf >= 910_000_000L && cf <= 922_000_000L);
        boolean isNoaa = Math.abs(cf - 162_550_000L) < 20_000L || Math.abs(cf - 162_400_000L) < 20_000L;
        boolean isAir = Math.abs(cf - 121_500_000L) < 20_000L || Math.abs(cf - 122_800_000L) < 20_000L;
        boolean isWwv = Math.abs(cf - 10_000_000L) < 10_000L;

        for (int n = 0; n < pairs; n++) {
            long globalSample = sampleCounter + n;
            double tSec = globalSample / (double) SAMPLE_RATE;
            float iVal = (rng.nextFloat() * 2f - 1f) * noiseAmp;
            float qVal = (rng.nextFloat() * 2f - 1f) * noiseAmp;

            if (isLrpt) {
                // Authentic 72 kSym/s QPSK weather satellite downlink for Constellation Lock demo
                long symIdx = (long) (tSec * 72_000.0);
                int qpsk = (int) ((symIdx * 1103515245L + 12345L) >>> 16) & 3;
                float si = ((qpsk & 1) == 0) ? 0.50f : -0.50f;
                float sq = ((qpsk & 2) == 0) ? 0.50f : -0.50f;
                carrierPhase += twoPiOverFs * 1200.0; // slight +1.2 kHz satellite Doppler offset
                float c = (float) Math.cos(carrierPhase);
                float s = (float) Math.sin(carrierPhase);
                iVal += si * c - sq * s;
                qVal += si * s + sq * c;
            } else if (isWfmRds) {
                // Warm musical chord + real 57 kHz BPSK RDS subcarrier
                int note = ((int) (tSec * 2.0)) % 3;
                double mult = (note == 0) ? 1.0 : (note == 1 ? 1.25 : 1.5);
                audioPhase += twoPiOverFs * (440.0 * mult);
                double monoAudio = 0.45 * Math.sin(audioPhase);

                double rdsBitPos = tSec * 1187.5;
                int bitIdx = ((int) rdsBitPos) % rdsBits.length;
                double frac = rdsBitPos - Math.floor(rdsBitPos);
                // Biphase Manchester symbol for differential bit
                int dataBit = rdsBits[bitIdx];
                double manch = (frac < 0.5) ? (dataBit == 1 ? 1.0 : -1.0) : (dataBit == 1 ? -1.0 : 1.0);
                rdsCarrierPhase += twoPiOverFs * 57_000.0;
                double rdsSub = 0.14 * manch * Math.cos(rdsCarrierPhase);

                double devHz = 60_000.0 * (monoAudio + rdsSub);
                carrierPhase += twoPiOverFs * devHz;
                iVal += (float) (0.72 * Math.cos(carrierPhase));
                qVal += (float) (0.72 * Math.sin(carrierPhase));
            } else if (isAprs) {
                // Burst a valid Bell 202 AX.25 APRS packet every 2.0 seconds
                double cycleSec = tSec % 2.0;
                int bitIdx = (int) (cycleSec * 1200.0);
                if (bitIdx < aprsToneMarks.length) {
                    double toneHz = aprsToneMarks[bitIdx] ? 1200.0 : 2200.0;
                    audioPhase += twoPiOverFs * toneHz;
                    double devHz = 3_200.0 * Math.sin(audioPhase);
                    carrierPhase += twoPiOverFs * devHz;
                    iVal += (float) (0.68 * Math.cos(carrierPhase));
                    qVal += (float) (0.68 * Math.sin(carrierPhase));
                }
            } else if (isSstv) {
                // Synthesize real Martin M1 SSTV color bars + horizon test image
                double lineSec = 0.446446;
                int lineIdx = ((int) (tSec / lineSec)) % 256;
                double inLineMs = (tSec % lineSec) * 1000.0;
                double toneHz;
                if (inLineMs < 4.862) {
                    toneHz = 1200.0; // Horizontal sync pulse
                } else {
                    double xMs = inLineMs - 5.434;
                    int chan = (int) (xMs / 147.0); // 0=Green, 1=Blue, 2=Red
                    double xFrac = (xMs % 147.0) / 146.432;
                    if (xFrac < 0.0) xFrac = 0.0;
                    if (xFrac > 1.0) xFrac = 1.0;
                    // Paint sky gradient + cyan/amber earth horizon + color bars at top
                    double r, g, b;
                    if (lineIdx < 48) {
                        int bar = (int) (xFrac * 6.0);
                        r = (bar == 0 || bar == 2 || bar == 4) ? 0.95 : 0.12;
                        g = (bar == 0 || bar == 1 || bar == 3) ? 0.92 : 0.15;
                        b = (bar == 0 || bar == 1 || bar == 5) ? 0.96 : 0.15;
                    } else if (lineIdx < 165) {
                        // Deep space sky with glowing Earth arc
                        double dx = xFrac - 0.5;
                        double dy = (lineIdx - 180.0) / 120.0;
                        double dist = Math.sqrt(dx * dx + dy * dy);
                        if (dist < 0.48) {
                            r = 0.12; g = 0.62; b = 0.95;
                        } else if (dist < 0.53) {
                            r = 0.25; g = 0.92; b = 1.0; // atmosphere limb glow
                        } else {
                            r = 0.05; g = 0.08; b = 0.16;
                        }
                    } else {
                        // Amber/green radar grid floor
                        boolean grid = ((lineIdx % 16) < 2) || (((int) (xFrac * 160)) % 16 < 2);
                        r = grid ? 0.95 : 0.08;
                        g = grid ? 0.72 : 0.28;
                        b = grid ? 0.15 : 0.42;
                    }
                    double val = (chan == 0) ? g : (chan == 1 ? b : r);
                    toneHz = 1500.0 + val * 800.0;
                }
                audioPhase += twoPiOverFs * toneHz;
                carrierPhase += twoPiOverFs * (3_000.0 * Math.sin(audioPhase));
                iVal += (float) (0.72 * Math.cos(carrierPhase));
                qVal += (float) (0.72 * Math.sin(carrierPhase));
            } else if (isWefax) {
                // Real 120 LPM HF WEFAX chart (USB single-sideband tone at 1500..2300 Hz)
                double linePos = (tSec * 2.0) % 1.0;
                int lineIdx = ((int) (tSec * 2.0)) % 420;
                // Draw crisp isobar contours & latitude/longitude grid
                boolean border = (linePos < 0.03 || linePos > 0.97);
                boolean grid = ((lineIdx % 30) < 2) || (((int) (linePos * 576)) % 48 < 3);
                double wave = 0.5 + 0.22 * Math.sin(lineIdx * 0.06) + 0.12 * Math.cos(lineIdx * 0.13);
                boolean isobar = Math.abs(linePos - wave) < 0.015 || Math.abs(linePos - (wave - 0.16)) < 0.012;
                double lum = border ? 0.0 : ((grid || isobar) ? 0.12 : 0.92);
                double toneHz = 1500.0 + lum * 800.0;
                audioPhase += twoPiOverFs * toneHz;
                iVal += (float) (0.65 * Math.cos(audioPhase));
                qVal += (float) (0.65 * Math.sin(audioPhase));
            } else if (isMeters) {
                // Emit 3 authentic 32,768 chip/s OOK Manchester ERT SCM utility meter packets every 1.2s
                int slot = ((int) (tSec / 0.4)) % 3;
                double inSlotSec = tSec % 0.4;
                int chipIdx = (int) (inSlotSec * UtilityMeterDecoder.CHIP_RATE);
                if (chipIdx >= 20 && chipIdx < 20 + 192) {
                    int mChip = chipIdx - 20;
                    boolean bit = meterPackets[slot][mChip / 2];
                    boolean high = (mChip % 2 == 0) ? bit : !bit; // Manchester: 1=HL, 0=LH
                    if (high) {
                        carrierPhase += twoPiOverFs * 45_000.0;
                        float amp = meterAmps[slot];
                        iVal += (float) (amp * Math.cos(carrierPhase));
                        qVal += (float) (amp * Math.sin(carrierPhase));
                    }
                }
            } else if (isNoaa) {
                double env = (Math.sin(2.0 * Math.PI * 0.5 * tSec) > -0.2) ? 1.0 : 0.15;
                audioPhase += twoPiOverFs * 880.0;
                carrierPhase += twoPiOverFs * (3_500.0 * env * Math.sin(audioPhase));
                iVal += (float) (0.70 * Math.cos(carrierPhase));
                qVal += (float) (0.70 * Math.sin(carrierPhase));
            } else if (isAir) {
                double env = ((tSec % 1.2) < 0.35) ? 0.7 : 0.0;
                audioPhase += twoPiOverFs * 1000.0;
                double am = 0.60 * (0.55 + 0.45 * env * Math.sin(audioPhase));
                iVal += (float) am;
            } else if (isWwv) {
                double frac = tSec - Math.floor(tSec);
                double env = (frac < 0.05) ? 0.85 : 0.0;
                audioPhase += twoPiOverFs * 1000.0;
                double am = 0.65 * (0.55 + 0.45 * env * Math.sin(audioPhase));
                iVal += (float) am;
            }

            if (carrierPhase > 1e6 || carrierPhase < -1e6) carrierPhase %= (2.0 * Math.PI);
            if (audioPhase > 1e6) audioPhase %= (2.0 * Math.PI);
            if (rdsCarrierPhase > 1e6) rdsCarrierPhase %= (2.0 * Math.PI);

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
