package com.nooelec.pushtuner.decoders;

import java.nio.charset.StandardCharsets;

/**
 * Real-time Bell 202 1200-baud AFSK + NRZI + HDLC + AX.25 / APRS packet radio decoder.
 * Operates on 48 kHz mono audio (exact 40 samples per bit) to decode 144.390 MHz APRS,
 * 145.825 MHz ISS packet radio, weather beacons, and text messages.
 */
public final class AprsDecoder {

    public interface Listener {
        void onAprsPacket(String source, String dest, String path, String info);
    }

    public static final int SAMPLE_RATE = 48_000;
    public static final int SAMPLES_PER_BIT = 40; // 48,000 / 1200 = 40 exact
    private static final double MARK_HZ = 1200.0;
    private static final double SPACE_HZ = 2200.0;

    private final float[] corrMarkCos = new float[SAMPLES_PER_BIT];
    private final float[] corrMarkSin = new float[SAMPLES_PER_BIT];
    private final float[] corrSpaceCos = new float[SAMPLES_PER_BIT];
    private final float[] corrSpaceSin = new float[SAMPLES_PER_BIT];
    private final float[] ring = new float[SAMPLES_PER_BIT];
    private int ringPos = 0;

    private Listener listener;

    // Bit clock PLL (phase in [0, SAMPLES_PER_BIT))
    private float lastSymbolVal = 0f;
    private float pllPhase = 0f;
    private int prevToneBit = 0;

    // HDLC deframer
    private int hdlcShift = 0;
    private boolean inFrame = false;
    private int onesCount = 0;
    private int currentByte = 0;
    private int bitPos = 0;
    private final byte[] frameBuf = new byte[512];
    private int frameLen = 0;

    public AprsDecoder() {
        for (int i = 0; i < SAMPLES_PER_BIT; i++) {
            double am = 2.0 * Math.PI * MARK_HZ * i / SAMPLE_RATE;
            double as = 2.0 * Math.PI * SPACE_HZ * i / SAMPLE_RATE;
            corrMarkCos[i] = (float) Math.cos(am);
            corrMarkSin[i] = (float) Math.sin(am);
            corrSpaceCos[i] = (float) Math.cos(as);
            corrSpaceSin[i] = (float) Math.sin(as);
        }
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void reset() {
        ringPos = 0;
        lastSymbolVal = 0f;
        pllPhase = 0f;
        prevToneBit = 0;
        hdlcShift = 0;
        inFrame = false;
        onesCount = 0;
        currentByte = 0;
        bitPos = 0;
        frameLen = 0;
    }

    public void processAudioSamples(short[] pcm, int count) {
        for (int i = 0; i < count; i++) {
            processAudioSample(pcm[i] / 32768.0f);
        }
    }

    public void processAudioSample(float sample) {
        ring[ringPos] = sample;
        ringPos = (ringPos + 1) % SAMPLES_PER_BIT;

        // Non-coherent matched filter correlation at 1200 Hz (mark) vs 2200 Hz (space)
        float mCos = 0f, mSin = 0f, sCos = 0f, sSin = 0f;
        int idx = ringPos;
        for (int k = 0; k < SAMPLES_PER_BIT; k++) {
            float v = ring[idx];
            mCos += v * corrMarkCos[k];
            mSin += v * corrMarkSin[k];
            sCos += v * corrSpaceCos[k];
            sSin += v * corrSpaceSin[k];
            idx++;
            if (idx == SAMPLES_PER_BIT) idx = 0;
        }
        float markE = mCos * mCos + mSin * mSin;
        float spaceE = sCos * sCos + sSin * sSin;
        float sym = markE - spaceE;

        // Zero-crossing bit clock PLL
        if ((sym >= 0f && lastSymbolVal < 0f) || (sym < 0f && lastSymbolVal >= 0f)) {
            float center = SAMPLES_PER_BIT * 0.5f;
            if (pllPhase < center) {
                pllPhase += (center - pllPhase) * 0.22f;
            } else {
                pllPhase -= (pllPhase - center) * 0.22f;
            }
        }
        lastSymbolVal = sym;

        pllPhase += 1.0f;
        if (pllPhase >= SAMPLES_PER_BIT) {
            pllPhase -= SAMPLES_PER_BIT;
            int toneBit = (sym >= 0f) ? 1 : 0;
            // NRZI: no transition = 1, transition = 0
            int dataBit = (toneBit == prevToneBit) ? 1 : 0;
            prevToneBit = toneBit;
            feedHdlcBit(dataBit);
        }
    }

    private void feedHdlcBit(int bit) {
        hdlcShift = ((hdlcShift << 1) | (bit & 1)) & 0xFF;

        // HDLC flag 0x7E (01111110)
        if (hdlcShift == 0x7E) {
            if (inFrame && frameLen >= 18) {
                handleCompleteFrame(frameBuf, frameLen);
            }
            inFrame = true;
            frameLen = 0;
            currentByte = 0;
            bitPos = 0;
            onesCount = 0;
            return;
        }

        // Abort sequence (7+ consecutive 1s)
        if ((hdlcShift & 0x7F) == 0x7F) {
            inFrame = false;
            frameLen = 0;
            onesCount = 0;
            return;
        }

        if (!inFrame) {
            return;
        }

        // HDLC bit unstuffing: skip a 0 immediately following five 1s
        if (onesCount == 5) {
            onesCount = 0;
            if (bit == 0) {
                return;
            }
        }

        if (bit == 1) {
            onesCount++;
        } else {
            onesCount = 0;
        }

        // AX.25 transmits LSB first
        currentByte |= (bit << bitPos);
        bitPos++;
        if (bitPos == 8) {
            if (frameLen < frameBuf.length) {
                frameBuf[frameLen++] = (byte) currentByte;
            } else {
                inFrame = false;
                frameLen = 0;
            }
            currentByte = 0;
            bitPos = 0;
        }
    }

    private void handleCompleteFrame(byte[] data, int len) {
        int calcFcs = computeAx25Fcs(data, len - 2);
        int rxFcs = (data[len - 2] & 0xFF) | ((data[len - 1] & 0xFF) << 8);
        if (calcFcs != rxFcs) {
            return;
        }

        // Parse AX.25 address fields (7 bytes each: Dest, Src, optional Digipeaters)
        if (len < 18) return;
        String dest = decodeCallsign(data, 0);
        String src = decodeCallsign(data, 7);

        StringBuilder pathSb = new StringBuilder();
        int offset = 14;
        boolean lastAddr = (data[13] & 0x01) != 0;
        int digiCount = 0;
        while (!lastAddr && offset + 7 <= len - 2 && digiCount < 8) {
            if (pathSb.length() > 0) pathSb.append(",");
            pathSb.append(decodeCallsign(data, offset));
            lastAddr = (data[offset + 6] & 0x01) != 0;
            offset += 7;
            digiCount++;
        }

        // Skip Control (0x03) and PID (0xF0)
        if (offset + 2 > len - 2) return;
        int infoStart = offset + 2;
        int infoLen = (len - 2) - infoStart;
        if (infoLen <= 0) return;

        String info = new String(data, infoStart, infoLen, StandardCharsets.ISO_8859_1)
                .replaceAll("[\\x00-\\x1F\\x7F]", " ")
                .trim();

        Listener l = listener;
        if (l != null && !info.isEmpty()) {
            l.onAprsPacket(src, dest, pathSb.toString(), info);
        }
    }

    private static String decodeCallsign(byte[] data, int offset) {
        StringBuilder sb = new StringBuilder(9);
        for (int i = 0; i < 6; i++) {
            char c = (char) ((data[offset + i] & 0xFF) >>> 1);
            if (c > ' ') sb.append(c);
        }
        int ssid = ((data[offset + 6] & 0xFF) >>> 1) & 0x0F;
        if (ssid > 0) {
            sb.append('-').append(ssid);
        }
        return sb.toString();
    }

    /** Standard AX.25 CRC-16-CCITT (reflected poly 0x8408, init 0xFFFF, final XOR 0xFFFF). */
    public static int computeAx25Fcs(byte[] data, int len) {
        int crc = 0xFFFF;
        for (int i = 0; i < len; i++) {
            int b = data[i] & 0xFF;
            for (int bit = 0; bit < 8; bit++) {
                int xor = (crc ^ b) & 1;
                crc >>>= 1;
                if (xor != 0) {
                    crc ^= 0x8408;
                }
                b >>>= 1;
            }
        }
        return (~crc) & 0xFFFF;
    }

    /** Builds a valid AX.25 UI frame (with FCS) for demo simulation and unit tests. */
    public static byte[] buildAx25UiFrame(String src, String dest, String path, String info) {
        byte[] infoBytes = info.getBytes(StandardCharsets.ISO_8859_1);
        boolean hasPath = path != null && !path.isEmpty();
        int addrBytes = hasPath ? 21 : 14;
        byte[] frame = new byte[addrBytes + 2 + infoBytes.length + 2];

        encodeCallsign(dest, frame, 0, false);
        encodeCallsign(src, frame, 7, !hasPath);
        if (hasPath) {
            encodeCallsign(path, frame, 14, true);
        }
        frame[addrBytes] = 0x03;     // UI frame
        frame[addrBytes + 1] = (byte) 0xF0; // No layer 3
        System.arraycopy(infoBytes, 0, frame, addrBytes + 2, infoBytes.length);

        int fcs = computeAx25Fcs(frame, frame.length - 2);
        frame[frame.length - 2] = (byte) (fcs & 0xFF);
        frame[frame.length - 1] = (byte) ((fcs >>> 8) & 0xFF);
        return frame;
    }

    private static void encodeCallsign(String callSsid, byte[] out, int offset, boolean isLast) {
        String call = callSsid;
        int ssid = 0;
        int dash = callSsid.indexOf('-');
        if (dash >= 0) {
            call = callSsid.substring(0, dash);
            try { ssid = Integer.parseInt(callSsid.substring(dash + 1)); } catch (Exception ignored) {}
        }
        for (int i = 0; i < 6; i++) {
            char c = (i < call.length()) ? Character.toUpperCase(call.charAt(i)) : ' ';
            out[offset + i] = (byte) ((c & 0x7F) << 1);
        }
        out[offset + 6] = (byte) (0x60 | ((ssid & 0x0F) << 1) | (isLast ? 1 : 0));
    }
}
