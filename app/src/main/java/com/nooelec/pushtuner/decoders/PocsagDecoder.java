package com.nooelec.pushtuner.decoders;

/**
 * Real-time POCSAG 2-FSK pager text decoder (supports 512, 1200, and 2400 baud simultaneously).
 * Operates on unfiltered 48 kHz NFM discriminator samples, validates BCH(31,21) + even parity,
 * and decodes 7-bit ASCII alphanumeric and 4-bit BCD numeric pager messages.
 */
public final class PocsagDecoder {

    public interface Listener {
        void onPocsagMessage(int baud, int address, int function, String text);
    }

    public static final int FRAME_SYNC = 0x7CD215D8;
    public static final int IDLE_CODEWORD = 0x7A89C197;
    private static final int BCH_POLY = 0x769;
    private static final char[] NUMERIC_CHARS = {
            '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', ' ', 'U', ' ', '-', ')', '('
    };

    private final BaudChannel ch1200 = new BaudChannel(1200);
    private final BaudChannel ch512 = new BaudChannel(512);
    private final BaudChannel ch2400 = new BaudChannel(2400);
    private Listener listener;

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void reset() {
        ch1200.reset();
        ch512.reset();
        ch2400.reset();
    }

    /** Feeds raw (DC-coupled) 48 kHz NFM discriminator samples into all POCSAG baud decoders. */
    public void processDiscrimSample(float sample) {
        ch1200.processSample(sample);
        ch512.processSample(sample);
        ch2400.processSample(sample);
    }

    private final class BaudChannel {
        final int baud;
        final double samplesPerBit;

        float dcEst = 0f;
        float prevVal = 0f;
        double clock = 0.0;

        int shift = 0;
        boolean synced = false;
        boolean inverted = false;
        int bitCount = 0;
        int wordIndex = 0; // 0..15 in a batch

        boolean inMsg = false;
        int msgAddress = 0;
        int msgFunc = 0;
        int charAccum = 0;
        int charBits = 0;
        final StringBuilder alphaBuf = new StringBuilder();
        final StringBuilder numBuf = new StringBuilder();

        BaudChannel(int baud) {
            this.baud = baud;
            this.samplesPerBit = 48_000.0 / baud;
        }

        void reset() {
            dcEst = 0f;
            prevVal = 0f;
            clock = 0.0;
            shift = 0;
            synced = false;
            inverted = false;
            bitCount = 0;
            wordIndex = 0;
            inMsg = false;
            alphaBuf.setLength(0);
            numBuf.setLength(0);
            charAccum = 0;
            charBits = 0;
        }

        void processSample(float raw) {
            dcEst += 0.001f * (raw - dcEst);
            float v = raw - dcEst;

            if ((v >= 0f && prevVal < 0f) || (v < 0f && prevVal >= 0f)) {
                double mid = samplesPerBit * 0.5;
                if (clock < mid) clock += (mid - clock) * 0.25;
                else clock -= (clock - mid) * 0.25;
            }
            prevVal = v;

            clock += 1.0;
            if (clock >= samplesPerBit) {
                clock -= samplesPerBit;
                int bit = (v >= 0f) ? 1 : 0;
                feedBit(bit);
            }
        }

        void feedBit(int rawBit) {
            shift = (shift << 1) | (rawBit & 1);

            if (!synced) {
                if (Integer.bitCount(shift ^ FRAME_SYNC) <= 1) {
                    synced = true;
                    inverted = false;
                    bitCount = 0;
                    wordIndex = 0;
                } else if (Integer.bitCount((~shift) ^ FRAME_SYNC) <= 1) {
                    synced = true;
                    inverted = true;
                    bitCount = 0;
                    wordIndex = 0;
                }
                return;
            }

            bitCount++;
            if (bitCount < 32) return;
            bitCount = 0;

            int cw = inverted ? ~shift : shift;

            // After 16 codewords in a batch, next word MUST be Frame Sync
            if (wordIndex == 16) {
                if (Integer.bitCount(cw ^ FRAME_SYNC) <= 2) {
                    wordIndex = 0;
                    return;
                } else {
                    flushMessage();
                    synced = false;
                    return;
                }
            }

            int frameIdx = wordIndex / 2;
            wordIndex++;

            if (cw == IDLE_CODEWORD) {
                flushMessage();
                return;
            }

            if (!isValidBchCodeword(cw)) {
                return;
            }

            if ((cw & 0x80000000) == 0) {
                // Address codeword
                flushMessage();
                msgAddress = (((cw >>> 13) & 0x3FFFF) << 3) | (frameIdx & 0x07);
                msgFunc = (cw >>> 11) & 0x03;
                inMsg = true;
                charAccum = 0;
                charBits = 0;
                alphaBuf.setLength(0);
                numBuf.setLength(0);
            } else if (inMsg) {
                // Message codeword: 20 payload bits in bits 30..11
                int payload = (cw >>> 11) & 0xFFFFF;
                // Numeric 4-bit BCD
                for (int n = 4; n >= 0; n--) {
                    int nib = (payload >>> (n * 4)) & 0x0F;
                    int rev = ((nib & 1) << 3) | ((nib & 2) << 1) | ((nib & 4) >>> 1) | ((nib & 8) >>> 3);
                    numBuf.append(NUMERIC_CHARS[rev]);
                }
                // Alphanumeric 7-bit LSB-first ASCII
                for (int b = 19; b >= 0; b--) {
                    int bit = (payload >>> b) & 1;
                    charAccum |= (bit << charBits);
                    charBits++;
                    if (charBits == 7) {
                        if (charAccum >= 32 && charAccum <= 126) {
                            alphaBuf.append((char) charAccum);
                        } else if (charAccum == 10 || charAccum == 13) {
                            alphaBuf.append(' ');
                        }
                        charAccum = 0;
                        charBits = 0;
                    }
                }
            }
        }

        void flushMessage() {
            if (!inMsg) return;
            inMsg = false;
            String text = (msgFunc == 0) ? numBuf.toString().trim() : alphaBuf.toString().trim();
            if (text.isEmpty()) {
                text = alphaBuf.toString().trim();
            }
            if (text.length() >= 2) {
                Listener l = listener;
                if (l != null) {
                    l.onPocsagMessage(baud, msgAddress, msgFunc, text);
                }
            }
            alphaBuf.setLength(0);
            numBuf.setLength(0);
        }
    }

    public static boolean isValidBchCodeword(int cw) {
        // Check overall even parity
        if ((Integer.bitCount(cw) & 1) != 0) return false;
        int reg = cw >>> 1;
        for (int i = 30; i >= 10; i--) {
            if (((reg >>> i) & 1) != 0) {
                reg ^= (BCH_POLY << (i - 10));
            }
        }
        return (reg & 0x3FF) == 0;
    }

    /** Encodes 21 data bits (bits 31..11) with BCH(31,21) + even parity for simulator/unit tests. */
    public static int encodeBchCodeword(int top21Bits) {
        int shifted = (top21Bits & 0x1FFFFF) << 10;
        int rem = shifted;
        for (int i = 30; i >= 10; i--) {
            if (((rem >>> i) & 1) != 0) {
                rem ^= (BCH_POLY << (i - 10));
            }
        }
        int cw31 = shifted | (rem & 0x3FF);
        int parity = Integer.bitCount(cw31) & 1;
        return (cw31 << 1) | parity;
    }
}
