package com.nooelec.pushtuner;

import com.nooelec.pushtuner.decoders.AprsDecoder;
import com.nooelec.pushtuner.decoders.PocsagDecoder;
import com.nooelec.pushtuner.decoders.RdsDecoder;
import com.nooelec.pushtuner.decoders.SstvDecoder;
import com.nooelec.pushtuner.decoders.UtilityMeterDecoder;
import com.nooelec.pushtuner.decoders.WefaxDecoder;
import com.nooelec.pushtuner.driver.KnownRtlDevices;
import com.nooelec.pushtuner.driver.R82xxTuner;
import com.nooelec.pushtuner.driver.Rtl2832Device;
import com.nooelec.pushtuner.driver.UsbTransport;
import com.nooelec.pushtuner.dsp.FastFft;
import com.nooelec.pushtuner.dsp.SdrDemodulator;
import com.nooelec.pushtuner.model.AntennaAdvisor;
import com.nooelec.pushtuner.model.DemodMode;
import com.nooelec.pushtuner.model.PresetBank;
import com.nooelec.pushtuner.model.PresetChannel;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Comprehensive JVM end-to-end test suite verifying:
 *  - RTL2832U + R820T2 PLL & automatic HF Q-branch direct sampling
 *  - 512-pt FFT & WFM/NFM/AM/USB audio demodulators
 *  - FM RDS, Bell 202 APRS/AX.25, POCSAG 2-FSK text decoders
 *  - SSTV Martin M1 (VIS + RGB) & HF WEFAX imagery decoders
 *  - 900 MHz Itron ERT SCM Utility Meter OOK/Manchester/BCH decoder
 *  - Nooelec v5 Antenna Advisor length calculations
 */
public final class SdrUnitTestSuite {

    private static int passed = 0;

    private static void assertTrue(String name, boolean cond) {
        if (!cond) {
            throw new AssertionError("FAILED: " + name);
        }
        passed++;
        System.out.println("  [PASS] " + name);
    }

    private static void assertEquals(String name, long expected, long actual) {
        if (expected != actual) {
            throw new AssertionError("FAILED: " + name + " expected=" + expected + " actual=" + actual);
        }
        passed++;
        System.out.println("  [PASS] " + name);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== Running Nooelec Push Tuner v2.0 Full Test Suite ===");
        testR82xxBitrev();
        testR82xxPllSynthesis();
        testRtl2832ResamplerAndFir();
        testRtl2832HardwareSequenceAndDirectSampling();
        testFastFftToneDetection();
        testWfmDemodulator();
        testNfmDemodulatorAndSquelch();
        testAmDemodulator();
        testSsbDemodulator();
        testRdsTextDecoder();
        testAprsAfskPacketDecoder();
        testPocsagPagerDecoder();
        testSstvColorImageDecoder();
        testWefaxWeatherChartDecoder();
        testUtilityMeterErtScmDecoder();
        testAntennaAdvisorCalculations();
        testPresetsAndFormatting();
        System.out.println("=== ALL " + passed + " TESTS PASSED ===");
    }

    private static void testR82xxBitrev() {
        assertEquals("bitrev(0x00)", 0x00, R82xxTuner.bitrev(0x00));
        assertEquals("bitrev(0x69)", 0x96, R82xxTuner.bitrev(0x69));
        assertEquals("bitrev(0x80)", 0x01, R82xxTuner.bitrev(0x80));
        assertEquals("bitrev(0xB4)", 0x2D, R82xxTuner.bitrev(0xB4));
    }

    private static void testR82xxPllSynthesis() {
        long xtal = 28_800_000L;
        long[] testFreqs = {56_000_000L, 104_670_000L, 125_070_000L, 166_120_000L, 466_132_500L, 916_170_000L};
        for (long loHz : testFreqs) {
            R82xxTuner.PllParams p = R82xxTuner.computePll(loHz, xtal, 2, 2);
            double reconstructedLo = ((p.nint + (p.sdm / 65536.0)) * 2.0 * xtal) / p.mixDiv;
            double errHz = Math.abs(reconstructedLo - loHz);
            assertTrue("R820T2 PLL accuracy @ " + (loHz / 1_000_000.0) + " MHz (err=" + Math.round(errHz) + " Hz)",
                    errHz < 500.0);
        }
    }

    private static void testRtl2832ResamplerAndFir() {
        assertEquals("960 kSPS exact zero-error resampler ratio", 0x07800000L,
                Rtl2832Device.computeResamplerRatio(28_800_000L, 960_000));
        int[] fir = {-54, -36, -41, -40, -32, -14, 14, 53, 101, 156, 215, 273, 327, 372, 404, 421};
        byte[] packed = Rtl2832Device.packFirCoefficients(fir);
        assertEquals("FIR packed byte length", 20, packed.length);
        assertEquals("FIR packed 12-bit byte 8", 0x06, packed[8] & 0xFF);
        assertEquals("FIR packed 12-bit byte 9", 0x50, packed[9] & 0xFF);
    }

    private static void testRtl2832HardwareSequenceAndDirectSampling() throws Exception {
        MockRtlTransport mock = new MockRtlTransport();
        Rtl2832Device dev = new Rtl2832Device(mock);
        dev.initialize();
        assertEquals("Probed Nooelec R820T2 tuner", Rtl2832Device.TunerType.R820T.ordinal(), dev.getTunerType().ordinal());
        assertEquals("Exact 960 kSPS sample rate", 960_000, dev.getSampleRate());

        dev.setCenterFreq(10_000_000L);
        assertEquals("10 MHz auto-switches to NESDR v5 Q-branch direct sampling", 2, dev.getActiveDirectSampling());
        assertEquals("ADC Q-swap register 0x06 set to 0x90", 0x90, mock.lastAdcSwapReg);

        dev.setCenterFreq(912_600_000L);
        assertEquals("912.6 MHz utility meter band uses R820T2 Quadrature", 0, dev.getActiveDirectSampling());
        assertTrue("Recognizes Nooelec NESDR SMArt v5 VID:PID", KnownRtlDevices.isRtlSdr(0x0bda, 0x2838));
        dev.close();
    }

    private static void testFastFftToneDetection() {
        int n = 512;
        byte[] iq = new byte[n * 2];
        for (int i = 0; i < n; i++) {
            double ph = 2.0 * Math.PI * 120_000.0 * i / 960_000.0;
            iq[2 * i] = (byte) Math.round(0.7 * Math.cos(ph) * 127.0 + 127.5);
            iq[2 * i + 1] = (byte) Math.round(0.7 * Math.sin(ph) * 127.0 + 127.5);
        }
        float[] spec = new FastFft(n).computeSpectrumDb(iq, 0, iq.length, SdrDemodulator.IQ_LUT);
        assertTrue("FFT detects +120 kHz tone at bin 320", Math.abs(FastFft.findPeakBin(spec) - 320) <= 1);

        // Auto-Seek static rejection: loud wideband static must report low SNR (< 8 dB)
        float[] staticSpec = new float[n];
        java.util.Random rng = new java.util.Random(42);
        for (int i = 0; i < n; i++) staticSpec[i] = -38f + (rng.nextFloat() * 4f - 2f);
        float staticSnr = FastFft.computeCenterSnrDb(staticSpec, 28);
        assertTrue("Seek SNR rejects loud static (snr=" + staticSnr + " dB < 8 dB)", staticSnr < 8.0f);

        // Real carrier centered in passband must report strong SNR (> 18 dB)
        for (int i = 250; i <= 262; i++) staticSpec[i] = -14f;
        float carrierSnr = FastFft.computeCenterSnrDb(staticSpec, 28);
        assertTrue("Seek SNR locks onto real carrier (snr=" + carrierSnr + " dB > 18 dB)", carrierSnr > 18.0f);
    }

    private static void testWfmDemodulator() {
        SdrDemodulator demod = new SdrDemodulator();
        demod.setMode(DemodMode.WFM);
        demod.setSquelchDb(-95f);
        byte[] iq = new byte[48_000 * 2];
        double phase = 0.0;
        for (int n = 0; n < 48_000; n++) {
            phase += 2.0 * Math.PI * (45_000.0 * Math.sin(2.0 * Math.PI * 1000.0 * n / 960_000.0)) / 960_000.0;
            iq[2 * n] = (byte) Math.round(0.75 * Math.cos(phase) * 127.0 + 127.5);
            iq[2 * n + 1] = (byte) Math.round(0.75 * Math.sin(phase) * 127.0 + 127.5);
        }
        int count = demod.processIq(iq, iq.length);
        assertTrue("WFM recovers strong 1 kHz audio", computeRms(demod.getPcmBuffer(), 800, count) > 2500.0);
    }

    private static void testNfmDemodulatorAndSquelch() {
        SdrDemodulator demod = new SdrDemodulator();
        demod.setMode(DemodMode.NFM);
        demod.setSquelchDb(-45f);
        byte[] noise = new byte[24_000 * 2];
        for (int i = 0; i < noise.length; i++) noise[i] = (byte) (127 + ((i * 37) % 3) - 1);
        demod.processIq(noise, noise.length);
        assertTrue("NFM squelch stays closed on noise", !demod.isSquelchOpen());

        byte[] iq = new byte[24_000 * 2];
        double phase = 0.0;
        for (int n = 0; n < 24_000; n++) {
            phase += 2.0 * Math.PI * (3_000.0 * Math.sin(2.0 * Math.PI * 1000.0 * n / 960_000.0)) / 960_000.0;
            iq[2 * n] = (byte) Math.round(0.70 * Math.cos(phase) * 127.0 + 127.5);
            iq[2 * n + 1] = (byte) Math.round(0.70 * Math.sin(phase) * 127.0 + 127.5);
        }
        int count = demod.processIq(iq, iq.length);
        assertTrue("NFM squelch opens on strong signal", demod.isSquelchOpen());
        assertTrue("NFM recovers voice tone", computeRms(demod.getPcmBuffer(), 300, count) > 2000.0);
    }

    private static void testAmDemodulator() {
        SdrDemodulator demod = new SdrDemodulator();
        demod.setMode(DemodMode.AM);
        demod.setSquelchDb(-95f);
        byte[] iq = new byte[48_000 * 2];
        for (int n = 0; n < 48_000; n++) {
            double env = 0.45 * (1.0 + 0.65 * Math.sin(2.0 * Math.PI * 1000.0 * n / 960_000.0));
            iq[2 * n] = (byte) Math.round(env * 127.0 + 127.5);
            iq[2 * n + 1] = (byte) 128;
        }
        int count = demod.processIq(iq, iq.length);
        assertTrue("AM recovers 1 kHz audio", computeRms(demod.getPcmBuffer(), 800, count) > 1500.0);
    }

    private static void testSsbDemodulator() {
        SdrDemodulator demod = new SdrDemodulator();
        demod.setMode(DemodMode.USB);
        demod.setSquelchDb(-95f);
        byte[] iq = new byte[48_000 * 2];
        for (int n = 0; n < 48_000; n++) {
            double ph = 2.0 * Math.PI * 1200.0 * n / 960_000.0;
            iq[2 * n] = (byte) Math.round(0.45 * Math.cos(ph) * 127.0 + 127.5);
            iq[2 * n + 1] = (byte) Math.round(0.45 * Math.sin(ph) * 127.0 + 127.5);
        }
        int count = demod.processIq(iq, iq.length);
        assertTrue("USB Weaver recovers +1200 Hz tone", computeRms(demod.getPcmBuffer(), 800, count) > 1500.0);
    }

    private static void testRdsTextDecoder() {
        RdsDecoder rds = new RdsDecoder();
        String ps = "NOOELEC ";
        String rt = "S25 ULTRA SDR   ";
        int pi = 0x5A3C;
        int pty = 15;
        // Feed 4 Group 0A (PS) + 4 Group 2A (RT)
        for (int seg = 0; seg < 4; seg++) {
            int b = (0 << 12) | (pty << 5) | seg;
            int d = ((ps.charAt(seg * 2) & 0xFF) << 8) | (ps.charAt(seg * 2 + 1) & 0xFF);
            feedRdsGroup(rds, pi, b, 0xE000, d);
        }
        for (int seg = 0; seg < 4; seg++) {
            int b = (2 << 12) | (pty << 5) | seg;
            int c = ((rt.charAt(seg * 4) & 0xFF) << 8) | (rt.charAt(seg * 4 + 1) & 0xFF);
            int d = ((rt.charAt(seg * 4 + 2) & 0xFF) << 8) | (rt.charAt(seg * 4 + 3) & 0xFF);
            feedRdsGroup(rds, pi, b, c, d);
        }
        assertTrue("FM RDS decodes station name NOOELEC (got: " + rds.getStationName() + ")",
                "NOOELEC".equals(rds.getStationName()));
        assertTrue("FM RDS decodes RadioText (got: " + rds.getRadioText() + ")",
                rds.getRadioText().contains("S25 ULTRA SDR"));
        assertTrue("FM RDS decodes PI 5A3C", "5A3C".equals(rds.getPiHex()));
    }

    private static void feedRdsGroup(RdsDecoder rds, int a, int b, int c, int d) {
        int[] blocks = {
                RdsDecoder.encodeBlock(a, 0), RdsDecoder.encodeBlock(b, 1),
                RdsDecoder.encodeBlock(c, 2), RdsDecoder.encodeBlock(d, 3)
        };
        for (int blk : blocks) {
            for (int i = 25; i >= 0; i--) {
                rds.feedBit((blk >>> i) & 1);
            }
        }
    }

    private static void testAprsAfskPacketDecoder() {
        AprsDecoder aprs = new AprsDecoder();
        AtomicReference<String> gotSrc = new AtomicReference<>("");
        AtomicReference<String> gotInfo = new AtomicReference<>("");
        aprs.setListener((src, dest, path, info) -> {
            gotSrc.set(src);
            gotInfo.set(info);
        });

        byte[] frame = AprsDecoder.buildAx25UiFrame("W1AW-9", "APRS", "WIDE1-1", "!3746.50N/12225.10W>Hello SDR");
        // Modulate real 48 kHz Bell 202 AFSK (1200 Hz / 2200 Hz) with NRZI & HDLC bit stuffing
        boolean[] bits = new boolean[4096];
        int nBits = 0;
        for (int f = 0; f < 10; f++) {
            for (int b = 0; b < 8; b++) bits[nBits++] = ((0x7E >>> b) & 1) != 0;
        }
        int ones = 0;
        for (byte by : frame) {
            for (int b = 0; b < 8; b++) {
                boolean bit = (((by & 0xFF) >>> b) & 1) != 0;
                bits[nBits++] = bit;
                if (bit) {
                    if (++ones == 5) { bits[nBits++] = false; ones = 0; }
                } else ones = 0;
            }
        }
        for (int f = 0; f < 4; f++) {
            for (int b = 0; b < 8; b++) bits[nBits++] = ((0x7E >>> b) & 1) != 0;
        }

        double phase = 0.0;
        boolean curMark = true;
        for (int i = 0; i < nBits; i++) {
            if (!bits[i]) curMark = !curMark;
            double hz = curMark ? 1200.0 : 2200.0;
            for (int s = 0; s < 40; s++) {
                phase += 2.0 * Math.PI * hz / 48_000.0;
                aprs.processAudioSample((float) Math.sin(phase));
            }
        }
        assertTrue("APRS AFSK decodes callsign W1AW-9 (got: " + gotSrc.get() + ")", "W1AW-9".equals(gotSrc.get()));
        assertTrue("APRS AFSK decodes info payload (got: " + gotInfo.get() + ")",
                gotInfo.get().contains("Hello SDR"));
    }

    private static void testPocsagPagerDecoder() {
        PocsagDecoder pocsag = new PocsagDecoder();
        AtomicReference<Integer> gotAddr = new AtomicReference<>(0);
        AtomicReference<String> gotText = new AtomicReference<>("");
        pocsag.setListener((baud, addr, func, text) -> {
            gotAddr.set(addr);
            gotText.set(text);
        });

        // Build 1200-baud POCSAG batch: Sync + Frame 0 Addr (RIC 12344, func 3 alpha) + 2 msg codewords ("HELLO") + Idle
        int ric = 12344; // divisible by 8 -> frame 0
        int addrTop21 = ((ric >>> 3) << 2) | 3; // bit 20 = 0 (address), 18-bit addr, 2-bit func=3
        int addrCw = PocsagDecoder.encodeBchCodeword(addrTop21);
        assertTrue("POCSAG BCH codeword validates", PocsagDecoder.isValidBchCodeword(addrCw));

        // Pack 7-bit LSB-first ASCII "HELLO" (35 bits across 2 message codewords = 40 payload bits)
        String msg = "HELLO";
        int[] bits40 = new int[40];
        int bp = 0;
        for (int c = 0; c < msg.length(); c++) {
            int ch = msg.charAt(c) & 0x7F;
            for (int b = 0; b < 7; b++) bits40[bp++] = (ch >>> b) & 1;
        }
        int p1 = 0, p2 = 0;
        for (int i = 0; i < 20; i++) p1 = (p1 << 1) | bits40[i];
        for (int i = 20; i < 40; i++) p2 = (p2 << 1) | bits40[i];
        int msgCw1 = PocsagDecoder.encodeBchCodeword((1 << 20) | p1);
        int msgCw2 = PocsagDecoder.encodeBchCodeword((1 << 20) | p2);

        int[] stream = {
                0xAAAAAAAA, 0xAAAAAAAA,
                PocsagDecoder.FRAME_SYNC,
                addrCw, msgCw1, msgCw2, PocsagDecoder.IDLE_CODEWORD
        };
        for (int cw : stream) {
            for (int b = 31; b >= 0; b--) {
                float level = (((cw >>> b) & 1) != 0) ? 0.8f : -0.8f;
                for (int s = 0; s < 40; s++) pocsag.processDiscrimSample(level);
            }
        }
        assertEquals("POCSAG decodes RIC address 12344", 12344, gotAddr.get());
        assertTrue("POCSAG decodes alphanumeric text HELLO (got: " + gotText.get() + ")",
                gotText.get().startsWith("HELLO"));
    }

    private static void testSstvColorImageDecoder() {
        SstvDecoder sstv = new SstvDecoder();
        sstv.setManualMode(SstvDecoder.Mode.ROBOT_36, true); // Start in Robot36; let VIS auto-switch to Martin M1!

        // Synthesize VIS header for Martin M1 (VIS code 44 = 0b0101100, parity = 1)
        double phase = 0.0;
        phase = emitTone(sstv, phase, 1900.0, 300.0); // Leader 1
        phase = emitTone(sstv, phase, 1200.0, 10.0);  // Break
        phase = emitTone(sstv, phase, 1900.0, 300.0); // Leader 2
        phase = emitTone(sstv, phase, 1200.0, 30.0);  // Start bit
        int vis = 44; // Martin M1
        int ones = Integer.bitCount(vis);
        int vis8 = vis | ((ones & 1) << 7);
        for (int b = 0; b < 8; b++) {
            double bitHz = (((vis8 >>> b) & 1) != 0) ? 1100.0 : 1300.0;
            phase = emitTone(sstv, phase, bitHz, 30.0);
        }
        phase = emitTone(sstv, phase, 1200.0, 30.0); // Stop bit

        assertEquals("SSTV VIS auto-detected Martin M1", SstvDecoder.Mode.MARTIN_M1.ordinal(), sstv.getActiveMode().ordinal());

        // Emit 2 Martin M1 scanlines: bright green (2300 Hz), dark blue (1500 Hz), bright red (2300 Hz)
        for (int line = 0; line < 2; line++) {
            phase = emitTone(sstv, phase, 1200.0, 4.862);
            phase = emitTone(sstv, phase, 1500.0, 0.572);
            phase = emitTone(sstv, phase, 2300.0, 146.432); // Green = 255
            phase = emitTone(sstv, phase, 1500.0, 0.572);
            phase = emitTone(sstv, phase, 1500.0, 146.432); // Blue = 0
            phase = emitTone(sstv, phase, 1500.0, 0.572);
            phase = emitTone(sstv, phase, 2300.0, 146.432); // Red = 255
            phase = emitTone(sstv, phase, 1500.0, 0.572);
        }
        assertTrue("SSTV rendered scanline (" + sstv.getCurrentLine() + ")", sstv.getCurrentLine() >= 1);
        int centerPx = sstv.getPixelsSnapshot()[160];
        int r = (centerPx >>> 16) & 0xFF;
        int g = (centerPx >>> 8) & 0xFF;
        int b = centerPx & 0xFF;
        assertTrue("SSTV decoded bright yellow (R=" + r + ",G=" + g + ",B=" + b + ")", r > 200 && g > 200 && b < 60);
    }

    private static double emitTone(SstvDecoder sstv, double phase, double hz, double ms) {
        int samples = (int) Math.round(ms * 48.0);
        for (int i = 0; i < samples; i++) {
            phase += 2.0 * Math.PI * hz / 48_000.0;
            sstv.processAudioSample((float) Math.sin(phase));
        }
        return phase;
    }

    private static void testWefaxWeatherChartDecoder() {
        WefaxDecoder wefax = new WefaxDecoder();
        double phase = 0.0;
        // 1 scanline = 24,000 samples: first half black (1500 Hz), second half white (2300 Hz)
        for (int i = 0; i < WefaxDecoder.SAMPLES_PER_LINE; i++) {
            double hz = (i < WefaxDecoder.SAMPLES_PER_LINE / 2) ? 1500.0 : 2300.0;
            phase += 2.0 * Math.PI * hz / 48_000.0;
            wefax.processAudioSample((float) Math.sin(phase));
        }
        assertEquals("WEFAX committed 1 chart line", 1, wefax.getCurrentLine());
        int[] px = wefax.getPixelsSnapshot();
        int leftLum = px[100] & 0xFF;
        int rightLum = px[450] & 0xFF;
        assertTrue("WEFAX decodes black left (" + leftLum + ") and white right (" + rightLum + ")",
                leftLum < 45 && rightLum > 210);
    }

    private static void testUtilityMeterErtScmDecoder() {
        UtilityMeterDecoder decoder = new UtilityMeterDecoder();
        AtomicReference<UtilityMeterDecoder.MeterReading> got = new AtomicReference<>();
        decoder.setListener(got::set);

        boolean[] pkt = UtilityMeterDecoder.encodeScmPacketBits(48_219_304L, 7, 14_829L, 0, 0);
        // Synthesize raw 960 kSPS OOK Manchester I/Q burst (20 quiet chips + 192 data chips + 20 quiet chips)
        int totalChips = 232;
        int totalPairs = (int) Math.ceil(totalChips * UtilityMeterDecoder.SAMPLES_PER_CHIP);
        byte[] iq = new byte[totalPairs * 2];
        double carrier = 0.0;
        for (int n = 0; n < totalPairs; n++) {
            int chipIdx = (int) (n / UtilityMeterDecoder.SAMPLES_PER_CHIP);
            float amp = 0.02f;
            if (chipIdx >= 20 && chipIdx < 20 + 192) {
                int mc = chipIdx - 20;
                boolean bit = pkt[mc / 2];
                boolean high = (mc % 2 == 0) ? bit : !bit;
                if (high) amp = 0.72f;
            }
            carrier += 2.0 * Math.PI * 50_000.0 / 960_000.0;
            iq[2 * n] = (byte) Math.round(amp * Math.cos(carrier) * 127.0 + 127.5);
            iq[2 * n + 1] = (byte) Math.round(amp * Math.sin(carrier) * 127.0 + 127.5);
        }

        decoder.processIq(iq, iq.length, 912_600_000L);
        assertTrue("UtilityMeterDecoder decoded ERT SCM RF packet", got.get() != null);
        assertEquals("Utility meter ID matches 48219304", 48_219_304L, got.get().meterId);
        assertEquals("Utility meter reading matches 14829 kWh", 14_829L, got.get().consumption);
        assertEquals("Utility meter commodity is ELECTRIC",
                UtilityMeterDecoder.Commodity.ELECTRIC.ordinal(), got.get().commodity.ordinal());
    }

    private static void testAntennaAdvisorCalculations() {
        AntennaAdvisor.Recommendation hf = AntennaAdvisor.recommend(8_682_000L);
        assertEquals("HF recommends long wire + full telescopic",
                AntennaAdvisor.AntennaKind.HF_LONG_WIRE.ordinal(), hf.kind.ordinal());

        AntennaAdvisor.Recommendation meteor = AntennaAdvisor.recommend(137_900_000L);
        assertEquals("137.9 MHz Meteor LRPT recommends Horizontal/V-Dipole Sat Antenna",
                AntennaAdvisor.AntennaKind.SAT_V_DIPOLE_137.ordinal(), meteor.kind.ordinal());

        AntennaAdvisor.Recommendation wx = AntennaAdvisor.recommend(162_550_000L);
        assertEquals("NOAA WX recommends Telescopic Whip",
                AntennaAdvisor.AntennaKind.TELESCOPIC_WHIP.ordinal(), wx.kind.ordinal());
        assertTrue("NOAA WX length ~43 cm (got " + wx.setWhipCm + ")", wx.setWhipCm >= 41.0 && wx.setWhipCm <= 44.0);

        AntennaAdvisor.Recommendation issUhf = AntennaAdvisor.recommend(437_550_000L);
        assertEquals("ISS UHF 437.550 recommends Black Helical Coil UHF Whip",
                AntennaAdvisor.AntennaKind.UHF_HELICAL_COIL.ordinal(), issUhf.kind.ordinal());

        AntennaAdvisor.Recommendation meter = AntennaAdvisor.recommend(912_600_000L);
        assertEquals("912.6 MHz Utility Meter recommends Short Whip",
                AntennaAdvisor.AntennaKind.SHORT_STUBBY_WHIP.ordinal(), meter.kind.ordinal());
        assertTrue("912.6 MHz quarter-wave length ~7.8 cm (got " + meter.setWhipCm + ")",
                meter.setWhipCm >= 7.3 && meter.setWhipCm <= 8.3);

        // Verify Meteor-M2-3/M2-4 72k QPSK Costas constellation locks onto synthetic satellite signal
        com.nooelec.pushtuner.decoders.LrptConstellationMonitor lrpt =
                new com.nooelec.pushtuner.decoders.LrptConstellationMonitor();
        final boolean[] lockedFlag = {false};
        final float[] bestSnr = {0f};
        lrpt.setListener((iPts, qPts, count, snrDb, locked) -> {
            if (snrDb > bestSnr[0]) bestSnr[0] = snrDb;
            if (locked) lockedFlag[0] = true;
        });
        int pairs = 48_000;
        byte[] iq = new byte[pairs * 2];
        double ph = 0.0;
        for (int n = 0; n < pairs; n++) {
            long sym = (long) ((n / 960_000.0) * 72_000.0);
            int qpsk = (int) ((sym * 1103515245L + 12345L) >>> 16) & 3;
            float si = ((qpsk & 1) == 0) ? 0.55f : -0.55f;
            float sq = ((qpsk & 2) == 0) ? 0.55f : -0.55f;
            ph += 2.0 * Math.PI * 600.0 / 960_000.0;
            float c = (float) Math.cos(ph), s = (float) Math.sin(ph);
            iq[2 * n] = (byte) Math.round((si * c - sq * s) * 127f + 127.5f);
            iq[2 * n + 1] = (byte) Math.round((si * s + sq * c) * 127f + 127.5f);
        }
        lrpt.processIq(iq, iq.length);
        assertTrue("Meteor LRPT QPSK Costas loop locks (bestSnr=" + bestSnr[0] + " dB)", lockedFlag[0]);
    }

    private static void testPresetsAndFormatting() {
        List<PresetBank> banks = PresetBank.createDefaultBanks();
        assertEquals("12 curated radio banks present (incl. SATS, IMAGERY, TEXT, METERS)", 12, banks.size());
        for (PresetBank b : banks) {
            assertEquals("Bank " + b.shortName + " has 12 push buttons", 12, b.channels.size());
        }
        assertTrue("Formats MHz cleanly", "162.550".equals(PresetChannel.formatFrequency(162_550_000L)));
        assertTrue("Formats GMRS cleanly", "462.5625".equals(PresetChannel.formatFrequency(462_562_500L)));
    }

    private static double computeRms(short[] pcm, int start, int end) {
        double sum = 0.0;
        int n = Math.max(1, end - start);
        for (int i = start; i < end; i++) sum += (double) pcm[i] * pcm[i];
        return Math.sqrt(sum / n);
    }

    private static final class MockRtlTransport implements UsbTransport {
        int lastAdcSwapReg = 0x80;
        @Override
        public int controlTransfer(int requestType, int request, int value, int index,
                                   byte[] buffer, int length, int timeoutMs) {
            int block = (index >>> 8) & 0xFF;
            if (requestType == CTRL_IN) {
                if (block == 6 && value == R82xxTuner.R820T_I2C_ADDR) {
                    if (length == 1) { buffer[0] = (byte) R82xxTuner.CHECK_VAL; return 1; }
                    for (int i = 0; i < length; i++) buffer[i] = 0;
                    if (length > 2) buffer[2] = (byte) R82xxTuner.bitrev(0x40);
                    if (length > 4) buffer[4] = (byte) R82xxTuner.bitrev(0x25);
                    return length;
                }
                for (int i = 0; i < length; i++) buffer[i] = 0;
                return length;
            } else {
                if ((index & 0x0F) == 0 && value == ((0x06 << 8) | 0x20) && length >= 1) {
                    lastAdcSwapReg = buffer[0] & 0xFF;
                }
                return length;
            }
        }
        @Override public int bulkTransfer(byte[] buffer, int length, int timeoutMs) { return length; }
        @Override public void close() {}
    }
}
