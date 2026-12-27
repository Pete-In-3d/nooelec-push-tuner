/*
 * Realtek RTL2832U SDR Driver (Java port for Android USB Host)
 *
 * Based on Osmocom rtl-sdr librtlsdr.c (GPLv2-or-later):
 * Copyright (C) 2012-2014 Steve Markgraf
 * Copyright (C) 2012 Dimitri Stolnikov
 */
package com.nooelec.pushtuner.driver;

import java.io.IOException;

/**
 * Direct USB RTL2832U driver supporting the Nooelec NESDR SMArt v5 (RTL2832U + R820T2),
 * including automatic HF direct sampling (Q-branch) below 24 MHz and R820T2 quadrature
 * tuning from 24 MHz to 1.75 GHz.
 */
public final class Rtl2832Device implements R82xxTuner.I2cBus {

    public static final long DEF_RTL_XTAL_FREQ = 28_800_000L;
    public static final long HF_DIRECT_THRESHOLD_HZ = 24_000_000L;
    public static final int DEFAULT_SAMPLE_RATE = 960_000;

    private static final int CTRL_TIMEOUT = 300;
    private static final int BULK_TIMEOUT = 500;

    // RTL2832U blocks
    private static final int BLOCK_USBB = 1;
    private static final int BLOCK_SYSB = 2;
    private static final int BLOCK_IICB = 6;

    // USB registers
    private static final int USB_SYSCTL = 0x2000;
    private static final int USB_EPA_CTL = 0x2148;
    private static final int USB_EPA_MAXPKT = 0x2158;

    // System registers
    private static final int DEMOD_CTL = 0x3000;
    private static final int GPO = 0x3001;
    private static final int GPOE = 0x3003;
    private static final int GPD = 0x3004;
    private static final int DEMOD_CTL_1 = 0x300b;

    // Default baseband FIR coefficients (8 signed 8-bit + 8 signed 12-bit)
    private static final int[] FIR_DEFAULT = {
            -54, -36, -41, -40, -32, -14, 14, 53,
            101, 156, 215, 273, 327, 372, 404, 421
    };

    public enum TunerType {
        UNKNOWN("Direct Sampling Only"),
        R820T("R820T / R820T2"),
        R828D("R828D");

        public final String displayName;
        TunerType(String displayName) { this.displayName = displayName; }
    }

    public enum DirectSamplingPolicy {
        AUTO_Q_BELOW_24MHZ,
        FORCE_QUADRATURE,
        FORCE_DIRECT_Q,
        FORCE_DIRECT_I
    }

    private final UsbTransport transport;
    private final Object controlLock = new Object();

    private TunerType tunerType = TunerType.UNKNOWN;
    private R82xxTuner r82xx;
    private long rtlXtal = DEF_RTL_XTAL_FREQ;
    private long tunXtal = DEF_RTL_XTAL_FREQ;
    private int ppmCorrection = 0;
    private int sampleRate = DEFAULT_SAMPLE_RATE;
    private long centerFreqHz = 100_000_000L;
    private int activeDirectSampling = 0; // 0 = off, 1 = I-branch, 2 = Q-branch
    private DirectSamplingPolicy directPolicy = DirectSamplingPolicy.AUTO_Q_BELOW_24MHZ;
    private boolean manualGain = false;
    private int gainTenthDb = 297;
    private boolean closed = false;

    public Rtl2832Device(UsbTransport transport) {
        this.transport = transport;
    }

    public TunerType getTunerType() {
        return tunerType;
    }

    public int getActiveDirectSampling() {
        return activeDirectSampling;
    }

    public int getSampleRate() {
        return sampleRate;
    }

    public long getCenterFreqHz() {
        return centerFreqHz;
    }

    /**
     * Initializes the RTL2832U baseband, probes the R820T2 / R828D tuner over I2C,
     * and configures the 960 kSPS sample rate.
     */
    public void initialize() throws IOException {
        synchronized (controlLock) {
            // Dummy write to wake USB block
            writeReg(BLOCK_USBB, USB_SYSCTL, 0x09, 1);

            initBaseband();

            setI2cRepeater(true);
            int regR820t = i2cReadReg(R82xxTuner.R820T_I2C_ADDR, R82xxTuner.CHECK_ADDR);
            if (regR820t == R82xxTuner.CHECK_VAL) {
                tunerType = TunerType.R820T;
                tunXtal = rtlXtal;
                r82xx = new R82xxTuner(this, R82xxTuner.R820T_I2C_ADDR, false, getCorrectedXtal(tunXtal));
            } else {
                int regR828d = i2cReadReg(R82xxTuner.R828D_I2C_ADDR, R82xxTuner.CHECK_ADDR);
                if (regR828d == R82xxTuner.CHECK_VAL) {
                    tunerType = TunerType.R828D;
                    tunXtal = R82xxTuner.R828D_XTAL_FREQ;
                    r82xx = new R82xxTuner(this, R82xxTuner.R828D_I2C_ADDR, true, getCorrectedXtal(tunXtal));
                } else {
                    tunerType = TunerType.UNKNOWN;
                }
            }

            if (r82xx != null) {
                // Disable Zero-IF mode, enable I-ADC input, 3.57 MHz IF, enable spectrum inversion
                demodWriteReg(1, 0xb1, 0x1a, 1);
                demodWriteReg(0, 0x08, 0x4d, 1);
                setIfFreq(R82xxTuner.DEFAULT_IF_FREQ);
                demodWriteReg(1, 0x15, 0x01, 1);

                int rc = r82xx.init();
                setI2cRepeater(false);
                if (rc < 0) {
                    throw new IOException("R820T2/R828D tuner init failed (rc=" + rc + ")");
                }
            } else {
                setI2cRepeater(false);
                applyDirectSampling(2);
            }

            setSampleRate(DEFAULT_SAMPLE_RATE);
            setTunerGainMode(false);
            setRtlAgcMode(true);
            resetBuffer();
        }
    }

    private void initBaseband() {
        // Initialize USB endpoints
        writeReg(BLOCK_USBB, USB_SYSCTL, 0x09, 1);
        writeReg(BLOCK_USBB, USB_EPA_MAXPKT, 0x0002, 2);
        writeReg(BLOCK_USBB, USB_EPA_CTL, 0x1002, 2);

        // Power on demodulator
        writeReg(BLOCK_SYSB, DEMOD_CTL_1, 0x22, 1);
        writeReg(BLOCK_SYSB, DEMOD_CTL, 0xe8, 1);

        // Soft reset demod
        demodWriteReg(1, 0x01, 0x14, 1);
        demodWriteReg(1, 0x01, 0x10, 1);

        // Disable spectrum inversion and adjacent channel rejection
        demodWriteReg(1, 0x15, 0x00, 1);
        demodWriteReg(1, 0x16, 0x0000, 2);

        // Clear DDC shift and IF frequency registers
        for (int i = 0; i < 6; i++) {
            demodWriteReg(1, 0x16 + i, 0x00, 1);
        }

        writeFirCoefficients(FIR_DEFAULT);

        // Enable SDR mode, disable DAGC
        demodWriteReg(0, 0x19, 0x05, 1);

        // Init FSM state-holding registers
        demodWriteReg(1, 0x93, 0xf0, 1);
        demodWriteReg(1, 0x94, 0x0f, 1);

        // Disable AGC and RF/IF AGC loops
        demodWriteReg(1, 0x11, 0x00, 1);
        demodWriteReg(1, 0x04, 0x00, 1);

        // Disable PID filter
        demodWriteReg(0, 0x61, 0x60, 1);

        // Default ADC_I / ADC_Q datapath
        demodWriteReg(0, 0x06, 0x80, 1);

        // Zero-IF, DC cancellation, IQ compensation
        demodWriteReg(1, 0xb1, 0x1b, 1);

        // Disable 4.096 MHz clock output on TP_CK0
        demodWriteReg(0, 0x0d, 0x83, 1);
    }

    /** Packs the 16 symmetric FIR taps (8x int8 + 8x int12) into 20 bytes per librtlsdr. */
    public static byte[] packFirCoefficients(int[] fir) {
        byte[] out = new byte[20];
        for (int i = 0; i < 8; i++) {
            out[i] = (byte) fir[i];
        }
        for (int i = 0; i < 8; i += 2) {
            int val0 = fir[8 + i];
            int val1 = fir[8 + i + 1];
            int idx = 8 + (i * 3) / 2;
            out[idx] = (byte) (val0 >> 4);
            out[idx + 1] = (byte) (((val0 << 4) & 0xF0) | ((val1 >> 8) & 0x0F));
            out[idx + 2] = (byte) (val1 & 0xFF);
        }
        return out;
    }

    private void writeFirCoefficients(int[] fir) {
        byte[] packed = packFirCoefficients(fir);
        for (int i = 0; i < packed.length; i++) {
            demodWriteReg(1, 0x1c + i, packed[i] & 0xFF, 1);
        }
    }

    public static long computeResamplerRatio(long rtlXtalHz, int targetSampleRate) {
        long ratio = (long) ((rtlXtalHz * (double) (1L << 22)) / targetSampleRate);
        return ratio & 0x0ffffffcL;
    }

    public static int computeIfFreqReg(long freqHz, long correctedRtlXtalHz) {
        return (int) (-(((double) freqHz * (double) (1L << 22)) / (double) correctedRtlXtalHz));
    }

    public void setSampleRate(int targetRate) {
        synchronized (controlLock) {
            if (targetRate <= 225_000 || targetRate > 3_200_000
                    || (targetRate > 300_000 && targetRate <= 900_000)) {
                throw new IllegalArgumentException("Unsupported RTL2832U sample rate: " + targetRate);
            }

            long rsampRatio = computeResamplerRatio(rtlXtal, targetRate);
            long realRatio = rsampRatio | ((rsampRatio & 0x08000000L) << 1);
            double realRate = (rtlXtal * (double) (1L << 22)) / (double) realRatio;
            this.sampleRate = (int) Math.round(realRate);

            if (r82xx != null && activeDirectSampling == 0) {
                setI2cRepeater(true);
                int newIf = r82xx.setBandwidth(this.sampleRate);
                setI2cRepeater(false);
                if (newIf > 0) {
                    setIfFreq(newIf);
                }
            }

            demodWriteReg(1, 0x9f, (int) ((rsampRatio >>> 16) & 0xFFFF), 2);
            demodWriteReg(1, 0xa1, (int) (rsampRatio & 0xFFFF), 2);

            setSampleFreqCorrection(ppmCorrection);

            // Soft reset demod
            demodWriteReg(1, 0x01, 0x14, 1);
            demodWriteReg(1, 0x01, 0x10, 1);
        }
    }

    public void setDirectSamplingPolicy(DirectSamplingPolicy policy) {
        synchronized (controlLock) {
            this.directPolicy = policy;
            setCenterFreq(this.centerFreqHz);
        }
    }

    public void setCenterFreq(long freqHz) {
        synchronized (controlLock) {
            long clamped = Math.max(100_000L, Math.min(1_750_000_000L, freqHz));
            this.centerFreqHz = clamped;

            int desiredDirect;
            switch (directPolicy) {
                case FORCE_DIRECT_I:
                    desiredDirect = 1;
                    break;
                case FORCE_DIRECT_Q:
                    desiredDirect = 2;
                    break;
                case FORCE_QUADRATURE:
                    desiredDirect = (r82xx == null) ? 2 : 0;
                    break;
                case AUTO_Q_BELOW_24MHZ:
                default:
                    desiredDirect = (r82xx == null || clamped < HF_DIRECT_THRESHOLD_HZ) ? 2 : 0;
                    break;
            }

            if (desiredDirect != activeDirectSampling) {
                applyDirectSampling(desiredDirect);
            }

            if (activeDirectSampling != 0) {
                setIfFreq(clamped);
            } else if (r82xx != null) {
                setI2cRepeater(true);
                r82xx.setFreq(clamped);
                setI2cRepeater(false);
            }
        }
    }

    private void applyDirectSampling(int mode) {
        if (mode != 0) {
            if (r82xx != null) {
                setI2cRepeater(true);
                r82xx.standby();
                setI2cRepeater(false);
            }
            // Disable Zero-IF, disable spectrum inversion, enable I-ADC, select I(0x80) or Q(0x90)
            demodWriteReg(1, 0xb1, 0x1a, 1);
            demodWriteReg(1, 0x15, 0x00, 1);
            demodWriteReg(0, 0x08, 0x4d, 1);
            demodWriteReg(0, 0x06, (mode > 1) ? 0x90 : 0x80, 1);
            activeDirectSampling = mode;
        } else {
            if (r82xx != null) {
                setI2cRepeater(true);
                r82xx.init();
                int bwIf = r82xx.setBandwidth(sampleRate);
                r82xx.setGain(manualGain, gainTenthDb);
                setI2cRepeater(false);
                setIfFreq(bwIf > 0 ? bwIf : R82xxTuner.DEFAULT_IF_FREQ);
                demodWriteReg(1, 0x15, 0x01, 1);
            }
            demodWriteReg(0, 0x06, 0x80, 1);
            activeDirectSampling = 0;
        }
    }

    public void setTunerGainMode(boolean manual) {
        synchronized (controlLock) {
            this.manualGain = manual;
            if (r82xx != null && activeDirectSampling == 0) {
                setI2cRepeater(true);
                r82xx.setGain(manual, gainTenthDb);
                setI2cRepeater(false);
            }
        }
    }

    public void setTunerGain(int tenthDb) {
        synchronized (controlLock) {
            this.gainTenthDb = tenthDb;
            if (r82xx != null && activeDirectSampling == 0 && manualGain) {
                setI2cRepeater(true);
                r82xx.setGain(true, tenthDb);
                setI2cRepeater(false);
            }
        }
    }

    public void setRtlAgcMode(boolean enabled) {
        synchronized (controlLock) {
            demodWriteReg(0, 0x19, enabled ? 0x25 : 0x05, 1);
        }
    }

    public void setFreqCorrection(int ppm) {
        synchronized (controlLock) {
            this.ppmCorrection = ppm;
            setSampleFreqCorrection(ppm);
            if (r82xx != null) {
                r82xx.setXtalFreq(getCorrectedXtal(tunXtal));
            }
            setCenterFreq(centerFreqHz);
        }
    }

    public void setBiasTee(boolean enabled) {
        synchronized (controlLock) {
            setGpioOutput(0);
            setGpioBit(0, enabled);
        }
    }

    public void resetBuffer() {
        synchronized (controlLock) {
            writeReg(BLOCK_USBB, USB_EPA_CTL, 0x1002, 2);
            writeReg(BLOCK_USBB, USB_EPA_CTL, 0x0000, 2);
        }
    }

    public int readSamples(byte[] buffer, int length) {
        if (closed) return -1;
        return transport.bulkTransfer(buffer, length, BULK_TIMEOUT);
    }

    public void close() {
        synchronized (controlLock) {
            if (closed) return;
            closed = true;
            try {
                if (r82xx != null) {
                    setI2cRepeater(true);
                    r82xx.standby();
                    setI2cRepeater(false);
                }
                writeReg(BLOCK_SYSB, DEMOD_CTL, 0x20, 1);
            } catch (Throwable ignored) {
            }
            transport.close();
        }
    }

    private long getCorrectedXtal(long baseHz) {
        return Math.round(baseHz * (1.0 + ppmCorrection / 1_000_000.0));
    }

    private void setIfFreq(long freqHz) {
        long corrRtlXtal = getCorrectedXtal(rtlXtal);
        int ifFreq = computeIfFreqReg(freqHz, corrRtlXtal);
        demodWriteReg(1, 0x19, (ifFreq >> 16) & 0x3f, 1);
        demodWriteReg(1, 0x1a, (ifFreq >> 8) & 0xff, 1);
        demodWriteReg(1, 0x1b, ifFreq & 0xff, 1);
    }

    private void setSampleFreqCorrection(int ppm) {
        int offs = (int) (ppm * (-1.0) * (1L << 24) / 1_000_000.0);
        demodWriteReg(1, 0x3f, offs & 0xff, 1);
        demodWriteReg(1, 0x3e, (offs >> 8) & 0x3f, 1);
    }

    private void setI2cRepeater(boolean on) {
        demodWriteReg(1, 0x01, on ? 0x18 : 0x10, 1);
    }

    private void setGpioOutput(int gpio) {
        int mask = 1 << gpio;
        int r = readReg(BLOCK_SYSB, GPD, 1);
        writeReg(BLOCK_SYSB, GPD, r & ~mask, 1);
        r = readReg(BLOCK_SYSB, GPOE, 1);
        writeReg(BLOCK_SYSB, GPOE, r | mask, 1);
    }

    private void setGpioBit(int gpio, boolean val) {
        int mask = 1 << gpio;
        int r = readReg(BLOCK_SYSB, GPO, 1);
        r = val ? (r | mask) : (r & ~mask);
        writeReg(BLOCK_SYSB, GPO, r, 1);
    }

    // ---- Low-level RTL2832U USB register helpers ----

    private int readArray(int block, int addr, byte[] data, int len) {
        int index = (block << 8);
        return transport.controlTransfer(UsbTransport.CTRL_IN, 0, addr, index, data, len, CTRL_TIMEOUT);
    }

    private int writeArray(int block, int addr, byte[] data, int len) {
        int index = (block << 8) | 0x10;
        return transport.controlTransfer(UsbTransport.CTRL_OUT, 0, addr, index, data, len, CTRL_TIMEOUT);
    }

    private int readReg(int block, int addr, int len) {
        byte[] data = new byte[2];
        int index = (block << 8);
        transport.controlTransfer(UsbTransport.CTRL_IN, 0, addr, index, data, len, CTRL_TIMEOUT);
        return ((data[1] & 0xFF) << 8) | (data[0] & 0xFF);
    }

    private int writeReg(int block, int addr, int val, int len) {
        byte[] data = new byte[2];
        int index = (block << 8) | 0x10;
        if (len == 1) {
            data[0] = (byte) (val & 0xFF);
        } else {
            data[0] = (byte) ((val >>> 8) & 0xFF);
        }
        data[1] = (byte) (val & 0xFF);
        return transport.controlTransfer(UsbTransport.CTRL_OUT, 0, addr, index, data, len, CTRL_TIMEOUT);
    }

    private int demodReadReg(int page, int addr, int len) {
        byte[] data = new byte[2];
        int wValue = ((addr & 0xFF) << 8) | 0x20;
        transport.controlTransfer(UsbTransport.CTRL_IN, 0, wValue, page, data, len, CTRL_TIMEOUT);
        return ((data[1] & 0xFF) << 8) | (data[0] & 0xFF);
    }

    private int demodWriteReg(int page, int addr, int val, int len) {
        byte[] data = new byte[2];
        int index = 0x10 | page;
        int wValue = ((addr & 0xFF) << 8) | 0x20;
        if (len == 1) {
            data[0] = (byte) (val & 0xFF);
        } else {
            data[0] = (byte) ((val >>> 8) & 0xFF);
        }
        data[1] = (byte) (val & 0xFF);
        int r = transport.controlTransfer(UsbTransport.CTRL_OUT, 0, wValue, index, data, len, CTRL_TIMEOUT);
        demodReadReg(0x0a, 0x01, 1);
        return (r == len) ? 0 : -1;
    }

    private int i2cReadReg(int i2cAddr, int reg) {
        byte[] w = new byte[]{(byte) (reg & 0xFF)};
        byte[] r = new byte[1];
        writeArray(BLOCK_IICB, i2cAddr, w, 1);
        int rc = readArray(BLOCK_IICB, i2cAddr, r, 1);
        return rc == 1 ? (r[0] & 0xFF) : -1;
    }

    @Override
    public int i2cWrite(int addr, byte[] data, int len) {
        return writeArray(BLOCK_IICB, addr, data, len);
    }

    @Override
    public int i2cRead(int addr, byte[] data, int len) {
        return readArray(BLOCK_IICB, addr, data, len);
    }
}
