package com.nooelec.pushtuner.decoders;

import java.util.HashMap;
import java.util.Map;

/**
 * Adaptive Morse Code (CW) audio decoder using Goertzel tone-envelope detection
 * over 48 kHz mono audio (works on HF CW beacons, aviation VOR/NDB IDs, and ham CW).
 */
public final class MorseDecoder {

    public interface Listener {
        void onMorseText(String appendedText);
    }

    private static final int BLOCK_SAMPLES = 240; // 5 ms at 48 kHz
    private static final double TARGET_TONE_HZ = 700.0;
    private static final Map<String, String> MORSE_TABLE = new HashMap<>();

    static {
        MORSE_TABLE.put(".-", "A");   MORSE_TABLE.put("-...", "B"); MORSE_TABLE.put("-.-.", "C");
        MORSE_TABLE.put("-..", "D");  MORSE_TABLE.put(".", "E");    MORSE_TABLE.put("..-.", "F");
        MORSE_TABLE.put("--.", "G");  MORSE_TABLE.put("....", "H"); MORSE_TABLE.put("..", "I");
        MORSE_TABLE.put(".---", "J"); MORSE_TABLE.put("-.-", "K");  MORSE_TABLE.put(".-..", "L");
        MORSE_TABLE.put("--", "M");   MORSE_TABLE.put("-.", "N");   MORSE_TABLE.put("---", "O");
        MORSE_TABLE.put(".--.", "P"); MORSE_TABLE.put("--.-", "Q"); MORSE_TABLE.put(".-.", "R");
        MORSE_TABLE.put("...", "S");  MORSE_TABLE.put("-", "T");    MORSE_TABLE.put("..-", "U");
        MORSE_TABLE.put("...-", "V"); MORSE_TABLE.put(".--", "W");  MORSE_TABLE.put("-..-", "X");
        MORSE_TABLE.put("-.--", "Y"); MORSE_TABLE.put("--..", "Z");
        MORSE_TABLE.put("-----", "0"); MORSE_TABLE.put(".----", "1"); MORSE_TABLE.put("..---", "2");
        MORSE_TABLE.put("...--", "3"); MORSE_TABLE.put("....-", "4"); MORSE_TABLE.put(".....", "5");
        MORSE_TABLE.put("-....", "6"); MORSE_TABLE.put("--...", "7"); MORSE_TABLE.put("---..", "8");
        MORSE_TABLE.put("----.", "9");
        MORSE_TABLE.put("-..-.", "/"); MORSE_TABLE.put("..--..", "?"); MORSE_TABLE.put(".-.-.-", ".");
    }

    private final float goertzelCoeff;
    private Listener listener;

    private float s1 = 0f, s2 = 0f;
    private int blockIdx = 0;

    private float peakEnv = 0.05f;
    private float noiseFloor = 0.01f;
    private boolean keyDown = false;
    private int stateBlocks = 0;
    private float ditBlocks = 14f; // ~70 ms (~17 WPM) initial estimate
    private boolean spaceEmitted = true;

    private final StringBuilder symbolBuf = new StringBuilder();
    private final StringBuilder lineBuf = new StringBuilder();

    public MorseDecoder() {
        double omega = 2.0 * Math.PI * TARGET_TONE_HZ / 48_000.0;
        this.goertzelCoeff = (float) (2.0 * Math.cos(omega));
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void reset() {
        s1 = 0f;
        s2 = 0f;
        blockIdx = 0;
        peakEnv = 0.05f;
        noiseFloor = 0.01f;
        keyDown = false;
        stateBlocks = 0;
        ditBlocks = 14f;
        spaceEmitted = true;
        symbolBuf.setLength(0);
        lineBuf.setLength(0);
    }

    public void processAudioSamples(short[] pcm, int count) {
        for (int i = 0; i < count; i++) {
            float x = pcm[i] / 32768.0f;
            float s0 = x + goertzelCoeff * s1 - s2;
            s2 = s1;
            s1 = s0;
            blockIdx++;
            if (blockIdx >= BLOCK_SAMPLES) {
                float power = (s1 * s1 + s2 * s2 - goertzelCoeff * s1 * s2) / (BLOCK_SAMPLES * BLOCK_SAMPLES);
                float env = (float) Math.sqrt(Math.max(0f, power));
                s1 = 0f;
                s2 = 0f;
                blockIdx = 0;
                processEnvelope5ms(env);
            }
        }
    }

    private void processEnvelope5ms(float env) {
        if (env > peakEnv) peakEnv = 0.7f * peakEnv + 0.3f * env;
        else peakEnv = Math.max(0.02f, peakEnv * 0.996f);

        if (env < noiseFloor) noiseFloor = 0.8f * noiseFloor + 0.2f * env;
        else noiseFloor = noiseFloor * 0.998f + 0.002f * env;

        float threshold = noiseFloor + (peakEnv - noiseFloor) * 0.45f;
        boolean nowDown = (peakEnv > noiseFloor * 3.0f) && (env > threshold);

        if (nowDown == keyDown) {
            stateBlocks++;
            if (!keyDown && symbolBuf.length() > 0 && stateBlocks >= Math.round(ditBlocks * 2.4f)) {
                flushSymbol();
            }
            if (!keyDown && !spaceEmitted && stateBlocks >= Math.round(ditBlocks * 6.0f)) {
                appendDecoded(" ");
                spaceEmitted = true;
            }
            return;
        }

        // State transition
        if (keyDown && stateBlocks >= 3) {
            // Key released: classify dit vs dah
            if (stateBlocks < ditBlocks * 2.0f) {
                symbolBuf.append('.');
                ditBlocks = 0.8f * ditBlocks + 0.2f * stateBlocks;
            } else {
                symbolBuf.append('-');
                ditBlocks = 0.85f * ditBlocks + 0.15f * (stateBlocks / 3.0f);
            }
            ditBlocks = Math.max(6f, Math.min(36f, ditBlocks));
            spaceEmitted = false;
        }
        keyDown = nowDown;
        stateBlocks = 1;
    }

    private void flushSymbol() {
        String code = symbolBuf.toString();
        symbolBuf.setLength(0);
        String ch = MORSE_TABLE.get(code);
        if (ch != null) {
            appendDecoded(ch);
        }
    }

    private void appendDecoded(String s) {
        lineBuf.append(s);
        if (lineBuf.length() >= 1) {
            Listener l = listener;
            if (l != null) {
                l.onMorseText(s);
            }
        }
    }
}
