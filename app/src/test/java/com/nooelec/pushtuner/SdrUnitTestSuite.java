package com.nooelec.pushtuner;

import com.nooelec.pushtuner.driver.KnownRtlDevices;
import com.nooelec.pushtuner.driver.R82xxTuner;
import com.nooelec.pushtuner.driver.Rtl2832Device;
import com.nooelec.pushtuner.driver.UsbTransport;
import com.nooelec.pushtuner.dsp.FastFft;
import com.nooelec.pushtuner.dsp.SdrDemodulator;
import com.nooelec.pushtuner.model.DemodMode;
import com.nooelec.pushtuner.model.PresetBank;
import com.nooelec.pushtuner.model.PresetChannel;

import java.util.List;

/**
 * Comprehensive JVM unit test suite verifying RTL2832U driver protocol, R820T2 PLL math,
 * automatic HF Q-branch direct sampling, 512-pt FFT, and WFM/NFM/AM/SSB demodulators.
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
        System.out.println("=== Running Nooelec Push Tuner Unit Tests ===");
        testR82xxBitrev();
        testR82xxPllSynthesis();
        testRtl2832ResamplerAndFir();
        testRtl2832HardwareSequenceAndDirectSampling();
        testFastFftToneDetection();
        testWfmDemodulator();
        testNfmDemodulatorAndSquelch();
        testAmDemodulator();
        testSsbDemodulator();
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
        long[] testFreqs = {
                56_000_000L,      // Cal LO
                104_670_000L,     // 101.1 MHz FM + 3.57 MHz IF
                125_070_000L,     // 121.5 MHz Airband + IF
                166_120_000L,     // 162.55 MHz NOAA WX + IF
                466_132_500L,     // 462.5625 MHz GMRS + IF
                1_093_570_000L    // 1090 MHz ADS-B + IF
        };
        for (long loHz : testFreqs) {
            R82xxTuner.PllParams p = R82xxTuner.computePll(loHz, xtal, 2, 2);
            double reconstructedLo = ((p.nint + (p.sdm / 65536.0)) * 2.0 * xtal) / p.mixDiv;
            double errHz = Math.abs(reconstructedLo - loHz);
            assertTrue("R820T2 PLL accuracy @ " + (loHz / 1_000_000.0) + " MHz (err=" + Math.round(errHz) + " Hz)",
                    errHz < 500.0);
            assertTrue("R820T2 PLL nint in valid range @ " + loHz, p.nint >= 13 && p.nint <= 63);
            assertEquals("R820T2 ni/si reconstruction @ " + loHz, p.nint, 4 * p.ni + p.si + 13);
        }
    }

    private static void testRtl2832ResamplerAndFir() {
        long ratio960k = Rtl2832Device.computeResamplerRatio(28_800_000L, 960_000);
        assertEquals("960 kSPS exact zero-error resampler ratio", 0x07800000L, ratio960k);

        int[] fir = {-54, -36, -41, -40, -32, -14, 14, 53, 101, 156, 215, 273, 327, 372, 404, 421};
        byte[] packed = Rtl2832Device.packFirCoefficients(fir);
        assertEquals("FIR packed byte length", 20, packed.length);
        assertEquals("FIR tap 0 signed byte", (byte) -54, packed[0]);
        assertEquals("FIR tap 7 signed byte", (byte) 53, packed[7]);
        // tap 8 = 101 (0x065), tap 9 = 156 (0x09C) -> [0x06, 0x50, 0x9C]
        assertEquals("FIR packed 12-bit byte 8", 0x06, packed[8] & 0xFF);
        assertEquals("FIR packed 12-bit byte 9", 0x50, packed[9] & 0xFF);
        assertEquals("FIR packed 12-bit byte 10", 0x9C, packed[10] & 0xFF);
    }

    private static void testRtl2832HardwareSequenceAndDirectSampling() throws Exception {
        MockRtlTransport mock = new MockRtlTransport();
        Rtl2832Device dev = new Rtl2832Device(mock);
        dev.initialize();

        assertEquals("Probed Nooelec R820T2 tuner", Rtl2832Device.TunerType.R820T.ordinal(), dev.getTunerType().ordinal());
        assertEquals("Exact 960 kSPS sample rate configured", 960_000, dev.getSampleRate());
        assertEquals("Starts in Quadrature mode", 0, dev.getActiveDirectSampling());

        // Tune to VHF FM (101.1 MHz) -> stays in Quadrature R820T2 mode
        dev.setCenterFreq(101_100_000L);
        assertEquals("101.1 MHz uses R820T2 Quadrature", 0, dev.getActiveDirectSampling());

        // Tune to HF WWV (10.0 MHz < 24 MHz) -> auto-switches to Q-branch direct sampling!
        dev.setCenterFreq(10_000_000L);
        assertEquals("10 MHz auto-switches to NESDR v5 Q-branch direct sampling", 2, dev.getActiveDirectSampling());
        assertEquals("ADC Q-swap register 0x06 set to 0x90", 0x90, mock.lastAdcSwapReg);

        // Tune back to NOAA WX (162.55 MHz) -> returns to R820T2 Quadrature!
        dev.setCenterFreq(162_550_000L);
        assertEquals("162.55 MHz returns to R820T2 Quadrature", 0, dev.getActiveDirectSampling());
        assertEquals("ADC Q-swap register 0x06 restored to 0x80", 0x80, mock.lastAdcSwapReg);

        assertTrue("Recognizes Nooelec NESDR SMArt v5 VID:PID 0x0bda:0x2838", KnownRtlDevices.isRtlSdr(0x0bda, 0x2838));
        dev.close();
        assertTrue("Transport cleanly closed", mock.closed);
    }

    private static void testFastFftToneDetection() {
        int n = 512;
        int fs = 960_000;
        double toneHz = 120_000.0; // +120 kHz = +1/8 Fs -> bin 256 + 64 = 320
        byte[] iq = new byte[n * 2];
        for (int i = 0; i < n; i++) {
            double ph = 2.0 * Math.PI * toneHz * i / fs;
            iq[2 * i] = (byte) Math.round(0.7 * Math.cos(ph) * 127.0 + 127.5);
            iq[2 * i + 1] = (byte) Math.round(0.7 * Math.sin(ph) * 127.0 + 127.5);
        }
        FastFft fft = new FastFft(n);
        float[] spec = fft.computeSpectrumDb(iq, 0, iq.length, SdrDemodulator.IQ_LUT);
        int peakBin = FastFft.findPeakBin(spec);
        assertTrue("FFT detects +120 kHz tone at bin 320 (got " + peakBin + ")", Math.abs(peakBin - 320) <= 1);
    }

    private static void testWfmDemodulator() {
        SdrDemodulator demod = new SdrDemodulator();
        demod.setMode(DemodMode.WFM);
        demod.setSquelchDb(-95f);

        int iqPairs = 48_000; // 50 ms at 960 kSPS -> 2400 audio samples at 48 kHz
        byte[] iq = new byte[iqPairs * 2];
        double phase = 0.0;
        double fs = 960_000.0;
        for (int n = 0; n < iqPairs; n++) {
            double mod = Math.sin(2.0 * Math.PI * 1000.0 * n / fs);
            phase += 2.0 * Math.PI * (45_000.0 * mod) / fs;
            iq[2 * n] = (byte) Math.round(0.75 * Math.cos(phase) * 127.0 + 127.5);
            iq[2 * n + 1] = (byte) Math.round(0.75 * Math.sin(phase) * 127.0 + 127.5);
        }

        int count = demod.processIq(iq, iq.length);
        short[] pcm = demod.getPcmBuffer();
        assertEquals("WFM decimation 960k->48k output count", 2400, count);
        double rms = computeRms(pcm, 800, count);
        assertTrue("WFM recovers strong 1 kHz audio (rms=" + Math.round(rms) + ")", rms > 2500.0);
        assertTrue("WFM signal strength meter detects carrier (" + demod.getSignalDb() + " dB)", demod.getSignalDb() > -20f);
    }

    private static void testNfmDemodulatorAndSquelch() {
        SdrDemodulator demod = new SdrDemodulator();
        demod.setMode(DemodMode.NFM);
        demod.setSquelchDb(-45f);

        // 1. Feed pure weak noise -> squelch must stay CLOSED
        int iqPairs = 24_000;
        byte[] noise = new byte[iqPairs * 2];
        for (int i = 0; i < noise.length; i++) {
            noise[i] = (byte) (127 + ((i * 37) % 3) - 1);
        }
        demod.processIq(noise, noise.length);
        assertTrue("NFM squelch stays closed on weak noise (" + demod.getSignalDb() + " dB)", !demod.isSquelchOpen());

        // 2. Feed strong 1 kHz NFM carrier -> squelch opens and audio recovers!
        byte[] iq = new byte[iqPairs * 2];
        double phase = 0.0;
        double fs = 960_000.0;
        for (int n = 0; n < iqPairs; n++) {
            double mod = Math.sin(2.0 * Math.PI * 1000.0 * n / fs);
            phase += 2.0 * Math.PI * (3_000.0 * mod) / fs;
            iq[2 * n] = (byte) Math.round(0.70 * Math.cos(phase) * 127.0 + 127.5);
            iq[2 * n + 1] = (byte) Math.round(0.70 * Math.sin(phase) * 127.0 + 127.5);
        }
        int count = demod.processIq(iq, iq.length);
        count = demod.processIq(iq, iq.length); // second block so squelch ramp fully opens
        double rms = computeRms(demod.getPcmBuffer(), 300, count);
        assertTrue("NFM squelch opens on strong signal", demod.isSquelchOpen());
        assertTrue("NFM recovers 1 kHz voice tone (rms=" + Math.round(rms) + ")", rms > 2000.0);
    }

    private static void testAmDemodulator() {
        SdrDemodulator demod = new SdrDemodulator();
        demod.setMode(DemodMode.AM);
        demod.setSquelchDb(-95f);

        int iqPairs = 48_000;
        byte[] iq = new byte[iqPairs * 2];
        double fs = 960_000.0;
        for (int n = 0; n < iqPairs; n++) {
            double env = 0.45 * (1.0 + 0.65 * Math.sin(2.0 * Math.PI * 1000.0 * n / fs));
            iq[2 * n] = (byte) Math.round(env * 127.0 + 127.5);
            iq[2 * n + 1] = (byte) 128;
        }
        int count = demod.processIq(iq, iq.length);
        double rms = computeRms(demod.getPcmBuffer(), 800, count);
        assertTrue("AM envelope detector recovers 1 kHz tone (rms=" + Math.round(rms) + ")", rms > 1500.0);
    }

    private static void testSsbDemodulator() {
        SdrDemodulator demod = new SdrDemodulator();
        demod.setMode(DemodMode.USB);
        demod.setSquelchDb(-95f);

        int iqPairs = 48_000;
        byte[] iq = new byte[iqPairs * 2];
        double fs = 960_000.0;
        // Single upper sideband tone at +1200 Hz
        for (int n = 0; n < iqPairs; n++) {
            double ph = 2.0 * Math.PI * 1200.0 * n / fs;
            iq[2 * n] = (byte) Math.round(0.45 * Math.cos(ph) * 127.0 + 127.5);
            iq[2 * n + 1] = (byte) Math.round(0.45 * Math.sin(ph) * 127.0 + 127.5);
        }
        int count = demod.processIq(iq, iq.length);
        double rms = computeRms(demod.getPcmBuffer(), 800, count);
        assertTrue("USB Weaver demodulator recovers +1200 Hz tone (rms=" + Math.round(rms) + ")", rms > 1500.0);
    }

    private static void testPresetsAndFormatting() {
        List<PresetBank> banks = PresetBank.createDefaultBanks();
        assertEquals("8 curated radio banks present", 8, banks.size());
        for (PresetBank b : banks) {
            assertEquals("Bank " + b.shortName + " has 12 push buttons", 12, b.channels.size());
        }
        assertTrue("Formats MHz cleanly", "162.550".equals(PresetChannel.formatFrequency(162_550_000L)));
        assertTrue("Formats GMRS 12.5 kHz step cleanly", "462.5625".equals(PresetChannel.formatFrequency(462_562_500L)));
        assertTrue("Formats AM kHz cleanly", "880.0 kHz".equals(PresetChannel.formatFrequencyWithUnit(880_000L)));
    }

    private static double computeRms(short[] pcm, int start, int end) {
        double sum = 0.0;
        int n = Math.max(1, end - start);
        for (int i = start; i < end; i++) {
            double v = pcm[i];
            sum += v * v;
        }
        return Math.sqrt(sum / n);
    }

    /** Mock RTL2832U + R820T2 USB transport simulating I2C probe and PLL lock status. */
    private static final class MockRtlTransport implements UsbTransport {
        int lastAdcSwapReg = 0x80;
        boolean closed = false;

        @Override
        public int controlTransfer(int requestType, int request, int value, int index,
                                   byte[] buffer, int length, int timeoutMs) {
            int block = (index >>> 8) & 0xFF;
            if (requestType == CTRL_IN) {
                if (block == 6 && value == R82xxTuner.R820T_I2C_ADDR) {
                    if (length == 1) {
                        buffer[0] = (byte) R82xxTuner.CHECK_VAL;
                        return 1;
                    }
                    // R820T2 status read (bit-reversed): byte[2] bit 0x40 (rev 0x02) = PLL locked,
                    // byte[4] bits 0x30 = vcoFineTune=2, low nibble = filCalCode=5
                    for (int i = 0; i < length; i++) buffer[i] = 0;
                    if (length > 2) buffer[2] = (byte) R82xxTuner.bitrev(0x40);
                    if (length > 4) buffer[4] = (byte) R82xxTuner.bitrev(0x25);
                    return length;
                }
                for (int i = 0; i < length; i++) buffer[i] = 0;
                return length;
            } else {
                // Capture demod page 0 reg 0x06 (ADC I/Q swap)
                if ((index & 0x0F) == 0 && value == ((0x06 << 8) | 0x20) && length >= 1) {
                    lastAdcSwapReg = buffer[0] & 0xFF;
                }
                return length;
            }
        }

        @Override
        public int bulkTransfer(byte[] buffer, int length, int timeoutMs) {
            return length;
        }

        @Override
        public void close() {
            closed = true;
        }
    }
}
