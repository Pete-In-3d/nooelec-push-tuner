package com.nooelec.pushtuner.decoders;

import com.nooelec.pushtuner.dsp.SdrDemodulator;

/**
 * Real-time 900 MHz ISM Band Utility Meter Broadcast Decoder (Itron ERT SCM Protocol).
 *
 * Decodes unencrypted Electric, Gas, and Water smart-meter broadcasts in 902-928 MHz:
 *  - Modulation: OOK (On-Off Keying), Manchester encoded at 32,768 chips/sec (16,384 bps)
 *  - Packet: 96 bits = 21-bit Sync Preamble (0x1F2A60) + 59-bit payload + 16-bit BCH CRC (0x16F63)
 *  - Extracts: 26-bit Meter Endpoint ID (matches label on your physical meter), Commodity Type
 *    (Electric / Gas / Water), 24-bit Consumption Reading, Tamper flags, and RSSI signal strength
 *    so you can easily spot your own meter right outside your home!
 */
public final class UtilityMeterDecoder {

    public enum Commodity {
        ELECTRIC("ELECTRIC", "kWh", 0xFFFFB300),
        GAS("GAS", "CCF", 0xFFFF7043),
        WATER("WATER", "gal", 0xFF00E5FF),
        OTHER("METER", "units", 0xFF90A4AE);

        public final String label;
        public final String unit;
        public final int color;

        Commodity(String label, String unit, int color) {
            this.label = label;
            this.unit = unit;
            this.color = color;
        }

        public static Commodity fromTypeCode(int type) {
            switch (type) {
                case 4: case 5: case 7: case 8:
                    return ELECTRIC;
                case 2: case 9: case 12:
                    return GAS;
                case 3: case 11: case 13:
                    return WATER;
                default:
                    return OTHER;
            }
        }
    }

    public static final class MeterReading {
        public final long meterId;
        public final int typeCode;
        public final Commodity commodity;
        public final long consumption;
        public final int physicalTamper;
        public final int encoderTamper;
        public final float rssiDb;
        public final long freqHz;
        public final long timestampMs;

        public MeterReading(long meterId, int typeCode, long consumption,
                            int physicalTamper, int encoderTamper,
                            float rssiDb, long freqHz, long timestampMs) {
            this.meterId = meterId;
            this.typeCode = typeCode;
            this.commodity = Commodity.fromTypeCode(typeCode);
            this.consumption = consumption;
            this.physicalTamper = physicalTamper;
            this.encoderTamper = encoderTamper;
            this.rssiDb = rssiDb;
            this.freqHz = freqHz;
            this.timestampMs = timestampMs;
        }
    }

    public interface Listener {
        void onMeterPacket(MeterReading reading);
    }

    public static final int SAMPLE_RATE = 960_000;
    public static final double CHIP_RATE = 32_768.0;
    public static final double SAMPLES_PER_CHIP = SAMPLE_RATE / CHIP_RATE; // 29.296875
    public static final int SCM_PREAMBLE = 0x1F2A60; // 21 bits: 11111 00101 01001 10000 0
    public static final int SCM_CRC_POLY = 0x16F63;  // 17-bit BCH generator polynomial

    // Ring buffer of 192 Manchester chip magnitudes (96 data bits = 192 chips)
    private static final int TOTAL_CHIPS = 192;
    private final float[] chipRing = new float[TOTAL_CHIPS];
    private int chipPos = 0;
    private int chipsFilled = 0;

    private double chipPhase = 0.0;
    private float chipAccum = 0f;
    private int chipSamples = 0;
    private float dcI = 0f, dcQ = 0f;

    private Listener listener;

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void reset() {
        chipPos = 0;
        chipsFilled = 0;
        chipPhase = 0.0;
        chipAccum = 0f;
        chipSamples = 0;
    }

    /**
     * Scans raw 960 kSPS unsigned 8-bit I/Q bytes directly for 900 MHz ERT SCM OOK packets.
     */
    public void processIq(byte[] iqBytes, int byteLength, long centerFreqHz) {
        int pairs = byteLength / 2;
        for (int n = 0; n < pairs; n++) {
            float rawI = SdrDemodulator.IQ_LUT[iqBytes[2 * n] & 0xFF];
            float rawQ = SdrDemodulator.IQ_LUT[iqBytes[2 * n + 1] & 0xFF];

            dcI += 0.001f * (rawI - dcI);
            dcQ += 0.001f * (rawQ - dcQ);
            float ci = rawI - dcI;
            float cq = rawQ - dcQ;

            // Fast OOK magnitude envelope
            float mag = (float) Math.sqrt(ci * ci + cq * cq);
            chipAccum += mag;
            chipSamples++;
            chipPhase += 1.0;

            if (chipPhase >= SAMPLES_PER_CHIP) {
                chipPhase -= SAMPLES_PER_CHIP;
                float chipLevel = chipAccum / Math.max(1, chipSamples);
                chipAccum = 0f;
                chipSamples = 0;

                chipRing[chipPos] = chipLevel;
                chipPos = (chipPos + 1) % TOTAL_CHIPS;
                if (chipsFilled < TOTAL_CHIPS) {
                    chipsFilled++;
                } else {
                    tryDecodeWindow(centerFreqHz);
                }
            }
        }
    }

    private void tryDecodeWindow(long centerFreqHz) {
        // Compute adaptive Manchester decision on the first 21 bits (42 chips)
        int preamble = 0;
        float highSum = 0f;
        float lowSum = 0f;
        for (int bit = 0; bit < 21; bit++) {
            float c0 = chipRing[(chipPos + bit * 2) % TOTAL_CHIPS];
            float c1 = chipRing[(chipPos + bit * 2 + 1) % TOTAL_CHIPS];
            int val;
            if (c0 > c1) {
                val = 1; // Manchester '1' = HIGH -> LOW
                highSum += c0;
                lowSum += c1;
            } else {
                val = 0; // Manchester '0' = LOW -> HIGH
                highSum += c1;
                lowSum += c0;
            }
            preamble = (preamble << 1) | val;
        }

        if (preamble != SCM_PREAMBLE) {
            return;
        }
        // Require clean OOK contrast to reject random noise triggers
        float avgHigh = highSum / 21f;
        float avgLow = lowSum / 21f;
        if (avgHigh < 0.03f || avgHigh < avgLow * 1.35f) {
            return;
        }

        // Decode remaining 75 bits (bits 21..95)
        byte[] packetBytes = new byte[12]; // 96 bits MSB-first
        for (int bit = 0; bit < 96; bit++) {
            float c0 = chipRing[(chipPos + bit * 2) % TOTAL_CHIPS];
            float c1 = chipRing[(chipPos + bit * 2 + 1) % TOTAL_CHIPS];
            int val = (c0 > c1) ? 1 : 0;
            if (val == 1) {
                packetBytes[bit >>> 3] |= (byte) (0x80 >>> (bit & 7));
            }
        }

        // Verify 16-bit BCH CRC over bits 16..95 (bytes 2..11 = 80 bits: 5 sync+59 payload+16 crc)
        // Standard SCM CRC is computed over the 59 payload bits (bits 21..79)
        long payload59 = extractBits(packetBytes, 21, 59);
        int rxCrc = (int) extractBits(packetBytes, 80, 16);
        int calcCrc = computeScmCrc(payload59);
        if (calcCrc != rxCrc) {
            return;
        }

        // Parse ERT SCM payload fields (bits 21..79):
        // [21..22] physTamper (2)
        // [23..24] idMsb (2)
        // [25]     reserved (1)
        // [26..29] commodityType (4)
        // [30..31] encTamper (2)
        // [32..55] consumption (24)
        // [56..79] idLsb (24)
        int physTamper = (int) extractBits(packetBytes, 21, 2);
        long idMsb = extractBits(packetBytes, 23, 2);
        int typeCode = (int) extractBits(packetBytes, 26, 4);
        int encTamper = (int) extractBits(packetBytes, 30, 2);
        long consumption = extractBits(packetBytes, 32, 24);
        long idLsb = extractBits(packetBytes, 56, 24);
        long meterId = (idMsb << 24) | idLsb;

        float rssiDb = (float) (20.0 * Math.log10(avgHigh + 1e-6));
        Listener l = listener;
        if (l != null) {
            l.onMeterPacket(new MeterReading(
                    meterId, typeCode, consumption, physTamper, encTamper,
                    rssiDb, centerFreqHz, System.currentTimeMillis()));
        }
    }

    private static long extractBits(byte[] data, int startBit, int count) {
        long val = 0L;
        for (int i = 0; i < count; i++) {
            int bitPos = startBit + i;
            int b = (data[bitPos >>> 3] >>> (7 - (bitPos & 7))) & 1;
            val = (val << 1) | b;
        }
        return val;
    }

    /** Computes the 16-bit Itron ERT SCM BCH CRC (poly 0x16F63) over the 59-bit payload. */
    public static int computeScmCrc(long payload59) {
        int crc = 0;
        for (int i = 58; i >= 0; i--) {
            int bit = (int) ((payload59 >>> i) & 1L);
            int fb = ((crc >>> 15) & 1) ^ bit;
            crc = (crc << 1) & 0xFFFF;
            if (fb != 0) {
                crc ^= (SCM_CRC_POLY & 0xFFFF);
            }
        }
        return crc & 0xFFFF;
    }

    /** Encodes a valid 96-bit ERT SCM packet (for demo simulation & unit tests). */
    public static boolean[] encodeScmPacketBits(long meterId, int typeCode, long consumption,
                                                int physTamper, int encTamper) {
        long idMsb = (meterId >>> 24) & 0x03L;
        long idLsb = meterId & 0xFFFFFFL;
        long payload59 = ((physTamper & 0x03L) << 57)
                | (idMsb << 55)
                | ((typeCode & 0x0FL) << 50)
                | ((encTamper & 0x03L) << 48)
                | ((consumption & 0xFFFFFFL) << 24)
                | idLsb;
        int crc = computeScmCrc(payload59);

        boolean[] bits = new boolean[96];
        for (int i = 0; i < 21; i++) {
            bits[i] = ((SCM_PREAMBLE >>> (20 - i)) & 1) != 0;
        }
        for (int i = 0; i < 59; i++) {
            bits[21 + i] = ((payload59 >>> (58 - i)) & 1L) != 0;
        }
        for (int i = 0; i < 16; i++) {
            bits[80 + i] = ((crc >>> (15 - i)) & 1) != 0;
        }
        return bits;
    }
}
