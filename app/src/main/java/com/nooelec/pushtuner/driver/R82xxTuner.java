/*
 * Rafael Micro R820T / R820T2 / R828D Tuner Driver (Java port for Android)
 *
 * Based on Osmocom rtl-sdr tuner_r82xx.c (GPLv2-or-later):
 * Copyright (C) 2013 Mauro Carvalho Chehab
 * Copyright (C) 2013 Steve Markgraf
 */
package com.nooelec.pushtuner.driver;

import java.util.Arrays;

/**
 * Full register-level driver for Rafael Micro R820T / R820T2 (Nooelec NESDR SMArt v4/v5)
 * and R828D tuners connected via the RTL2832U I2C repeater.
 */
public final class R82xxTuner {

    public static final int R820T_I2C_ADDR = 0x34;
    public static final int R828D_I2C_ADDR = 0x74;
    public static final int R828D_XTAL_FREQ = 16_000_000;

    public static final int CHECK_ADDR = 0x00;
    public static final int CHECK_VAL = 0x69;
    public static final int DEFAULT_IF_FREQ = 3_570_000;

    private static final int REG_SHADOW_START = 5;
    private static final int NUM_REGS = 30;
    private static final int MAX_I2C_MSG_LEN = 8;
    private static final int VER_NUM = 49;

    private static final int FILT_HP_BW1 = 350_000;
    private static final int FILT_HP_BW2 = 380_000;

    /** Standard R82xx discrete gain values in tenths of a dB (0.0 to 49.6 dB). */
    public static final int[] GAIN_STEPS_TENTH_DB = {
            0, 9, 14, 27, 37, 77, 87, 125, 144, 157,
            166, 197, 207, 229, 254, 280, 297, 328,
            338, 364, 372, 386, 402, 421, 434, 439,
            445, 480, 496
    };

    private static final int[] LNA_GAIN_STEPS = {
            0, 9, 13, 40, 38, 13, 31, 22, 26, 31, 26, 14, 19, 5, 35, 13
    };

    private static final int[] MIXER_GAIN_STEPS = {
            0, 5, 10, 10, 19, 9, 10, 25, 17, 10, 8, 16, 13, 6, 3, -8
    };

    private static final int[] IF_LOW_PASS_BW_TABLE = {
            1_700_000, 1_600_000, 1_550_000, 1_450_000, 1_200_000,
            900_000, 700_000, 550_000, 450_000, 350_000
    };

    /* Initial register values starting at register 0x05 (padded to NUM_REGS = 30). */
    private static final byte[] INIT_ARRAY = new byte[]{
            (byte) 0x83, (byte) 0x32, (byte) 0x75,
            (byte) 0xc0, (byte) 0x40, (byte) 0xd6, (byte) 0x6c,
            (byte) 0xf5, (byte) 0x63, (byte) 0x75, (byte) 0x68,
            (byte) 0x6c, (byte) 0x83, (byte) 0x80, (byte) 0x00,
            (byte) 0x0f, (byte) 0x00, (byte) 0xc0, (byte) 0x30,
            (byte) 0x48, (byte) 0xcc, (byte) 0x60, (byte) 0x00,
            (byte) 0x54, (byte) 0xae, (byte) 0x4a, (byte) 0xc0,
            0x00, 0x00, 0x00
    };

    private static final class FreqRange {
        final int freqMhz;
        final int openD;
        final int rfMuxPloy;
        final int tfC;
        final int xtalCap20p;
        final int xtalCap10p;
        final int xtalCap0p;

        FreqRange(int freqMhz, int openD, int rfMuxPloy, int tfC,
                  int xtalCap20p, int xtalCap10p, int xtalCap0p) {
            this.freqMhz = freqMhz;
            this.openD = openD;
            this.rfMuxPloy = rfMuxPloy;
            this.tfC = tfC;
            this.xtalCap20p = xtalCap20p;
            this.xtalCap10p = xtalCap10p;
            this.xtalCap0p = xtalCap0p;
        }
    }

    private static final FreqRange[] FREQ_RANGES = new FreqRange[]{
            new FreqRange(0,   0x08, 0x02, 0xdf, 0x02, 0x01, 0x00),
            new FreqRange(50,  0x08, 0x02, 0xbe, 0x02, 0x01, 0x00),
            new FreqRange(55,  0x08, 0x02, 0x8b, 0x02, 0x01, 0x00),
            new FreqRange(60,  0x08, 0x02, 0x7b, 0x02, 0x01, 0x00),
            new FreqRange(65,  0x08, 0x02, 0x69, 0x02, 0x01, 0x00),
            new FreqRange(70,  0x08, 0x02, 0x58, 0x02, 0x01, 0x00),
            new FreqRange(75,  0x00, 0x02, 0x44, 0x02, 0x01, 0x00),
            new FreqRange(80,  0x00, 0x02, 0x44, 0x02, 0x01, 0x00),
            new FreqRange(90,  0x00, 0x02, 0x34, 0x01, 0x01, 0x00),
            new FreqRange(100, 0x00, 0x02, 0x34, 0x01, 0x01, 0x00),
            new FreqRange(110, 0x00, 0x02, 0x24, 0x01, 0x01, 0x00),
            new FreqRange(120, 0x00, 0x02, 0x24, 0x01, 0x01, 0x00),
            new FreqRange(140, 0x00, 0x02, 0x14, 0x01, 0x01, 0x00),
            new FreqRange(180, 0x00, 0x02, 0x13, 0x00, 0x00, 0x00),
            new FreqRange(220, 0x00, 0x02, 0x13, 0x00, 0x00, 0x00),
            new FreqRange(250, 0x00, 0x02, 0x11, 0x00, 0x00, 0x00),
            new FreqRange(280, 0x00, 0x02, 0x00, 0x00, 0x00, 0x00),
            new FreqRange(310, 0x00, 0x41, 0x00, 0x00, 0x00, 0x00),
            new FreqRange(450, 0x00, 0x41, 0x00, 0x00, 0x00, 0x00),
            new FreqRange(588, 0x00, 0x40, 0x00, 0x00, 0x00, 0x00),
            new FreqRange(650, 0x00, 0x40, 0x00, 0x00, 0x00, 0x00)
    };

    private static final int[] BITREV_LUT = {
            0x0, 0x8, 0x4, 0xc, 0x2, 0xa, 0x6, 0xe,
            0x1, 0x9, 0x5, 0xd, 0x3, 0xb, 0x7, 0xf
    };

    public interface I2cBus {
        int i2cWrite(int addr, byte[] data, int len);
        int i2cRead(int addr, byte[] data, int len);
    }

    /** Result of PLL parameter synthesis (exposed package-privately for unit tests). */
    public static final class PllParams {
        public final int mixDiv;
        public final int divNum;
        public final int nint;
        public final int sdm;
        public final int ni;
        public final int si;

        public PllParams(int mixDiv, int divNum, int nint, int sdm, int ni, int si) {
            this.mixDiv = mixDiv;
            this.divNum = divNum;
            this.nint = nint;
            this.sdm = sdm;
            this.ni = ni;
            this.si = si;
        }
    }

    private final I2cBus bus;
    private final int i2cAddr;
    private final boolean isR828d;
    private long xtalFreq;

    private final byte[] regs = new byte[NUM_REGS];
    private final byte[] i2cBuf = new byte[NUM_REGS + 1];

    private int intFreq = DEFAULT_IF_FREQ;
    private int filCalCode = 0;
    private int input = 0;
    private boolean hasLock = false;
    private boolean initDone = false;

    public R82xxTuner(I2cBus bus, int i2cAddr, boolean isR828d, long xtalFreq) {
        this.bus = bus;
        this.i2cAddr = i2cAddr;
        this.isR828d = isR828d;
        this.xtalFreq = xtalFreq;
    }

    public void setXtalFreq(long xtalFreq) {
        this.xtalFreq = xtalFreq;
    }

    public int getIfFreq() {
        return intFreq;
    }

    public boolean hasPllLock() {
        return hasLock;
    }

    public static int bitrev(int b) {
        int u = b & 0xFF;
        return (BITREV_LUT[u & 0x0F] << 4) | BITREV_LUT[u >>> 4];
    }

    private static int maskReg8(int reg, int val, int mask) {
        return ((reg & ~mask) | (val & mask)) & 0xFF;
    }

    /**
     * Pure PLL calculation matching osmocom librtlsdr r82xx_set_pll.
     */
    public static PllParams computePll(long loFreqHz, long pllRefHz, int vcoFineTune, int vcoPowerRef) {
        long freqKhz = (loFreqHz + 500L) / 1000L;
        long vcoMin = 1_770_000L;
        long vcoMax = vcoMin * 2L;

        int mixDiv = 2;
        int divNum = 0;
        while (mixDiv <= 64) {
            long prod = freqKhz * mixDiv;
            if (prod >= vcoMin && prod < vcoMax) {
                int divBuf = mixDiv;
                while (divBuf > 2) {
                    divBuf >>= 1;
                    divNum++;
                }
                break;
            }
            mixDiv <<= 1;
        }
        if (mixDiv > 64) {
            mixDiv = 64;
            divNum = 5;
        }

        if (vcoFineTune > vcoPowerRef) {
            divNum = Math.max(0, divNum - 1);
        } else if (vcoFineTune < vcoPowerRef) {
            divNum = Math.min(7, divNum + 1);
        }

        long vcoFreq = loFreqHz * (long) mixDiv;
        long vcoDiv = (pllRefHz + 65536L * vcoFreq) / (2L * pllRefHz);
        int nint = (int) (vcoDiv / 65536L);
        int sdm = (int) (vcoDiv % 65536L);

        int ni = (nint - 13) / 4;
        int si = nint - 4 * ni - 13;
        return new PllParams(mixDiv, divNum, nint, sdm, ni, si);
    }

    private void shadowStore(int reg, byte[] val, int offset, int len) {
        int r = reg - REG_SHADOW_START;
        if (r < 0) {
            len += r;
            offset -= r;
            r = 0;
        }
        if (len <= 0) return;
        if (len > NUM_REGS - r) {
            len = NUM_REGS - r;
        }
        System.arraycopy(val, offset, regs, r, len);
    }

    private boolean shadowEqual(int reg, byte[] val, int offset, int len) {
        int r = reg - REG_SHADOW_START;
        if (r < 0 || len < 0 || len > NUM_REGS - r) {
            return false;
        }
        for (int i = 0; i < len; i++) {
            if (regs[r + i] != val[offset + i]) {
                return false;
            }
        }
        return true;
    }

    private int write(int reg, byte[] val, int len) {
        if (shadowEqual(reg, val, 0, len)) {
            return 0;
        }
        shadowStore(reg, val, 0, len);

        int pos = 0;
        int rem = len;
        int curReg = reg;
        while (rem > 0) {
            int size = Math.min(rem, MAX_I2C_MSG_LEN - 1);
            i2cBuf[0] = (byte) curReg;
            System.arraycopy(val, pos, i2cBuf, 1, size);
            int rc = bus.i2cWrite(i2cAddr, i2cBuf, size + 1);
            if (rc != size + 1) {
                return rc < 0 ? rc : -1;
            }
            curReg += size;
            rem -= size;
            pos += size;
        }
        return 0;
    }

    private int writeReg(int reg, int val) {
        byte[] b = new byte[]{(byte) (val & 0xFF)};
        return write(reg, b, 1);
    }

    private int readCacheReg(int reg) {
        int idx = reg - REG_SHADOW_START;
        if (idx >= 0 && idx < NUM_REGS) {
            return regs[idx] & 0xFF;
        }
        return -1;
    }

    private int writeRegMask(int reg, int val, int bitMask) {
        int rc = readCacheReg(reg);
        if (rc < 0) return rc;
        int next = maskReg8(rc, val, bitMask);
        return writeReg(reg, next);
    }

    private int read(int reg, byte[] out, int len) {
        i2cBuf[0] = (byte) (reg & 0xFF);
        int rc = bus.i2cWrite(i2cAddr, i2cBuf, 1);
        if (rc != 1) {
            return rc < 0 ? rc : -1;
        }
        byte[] raw = new byte[len];
        rc = bus.i2cRead(i2cAddr, raw, len);
        if (rc != len) {
            return rc < 0 ? rc : -1;
        }
        for (int i = 0; i < len; i++) {
            out[i] = (byte) bitrev(raw[i]);
        }
        return 0;
    }

    public int init() {
        Arrays.fill(regs, (byte) 0);
        int rc = write(0x05, INIT_ARRAY, INIT_ARRAY.length);
        if (rc < 0) return rc;

        rc = setTvStandard();
        if (rc < 0) return rc;

        rc = sysfreqSel(0);
        if (rc < 0) return rc;

        initDone = true;
        return 0;
    }

    private int setMux(long freqHz) {
        long freqMhz = freqHz / 1_000_000L;
        int i = 0;
        for (; i < FREQ_RANGES.length - 1; i++) {
            if (freqMhz < FREQ_RANGES[i + 1].freqMhz) {
                break;
            }
        }
        FreqRange range = FREQ_RANGES[i];

        int rc = writeRegMask(0x17, range.openD, 0x08);
        if (rc < 0) return rc;

        rc = writeRegMask(0x1a, range.rfMuxPloy, 0xc3);
        if (rc < 0) return rc;

        rc = writeReg(0x1b, range.tfC);
        if (rc < 0) return rc;

        // XTAL_HIGH_CAP_0P (default in librtlsdr) -> xtalCap0p | 0x00
        int val = range.xtalCap0p;
        rc = writeRegMask(0x10, val, 0x0b);
        if (rc < 0) return rc;

        rc = writeRegMask(0x08, 0x00, 0x3f);
        if (rc < 0) return rc;

        return writeRegMask(0x09, 0x00, 0x3f);
    }

    private int setPll(long freqHz) {
        int rc = writeRegMask(0x1a, 0x00, 0x0c); // pll autotune = 128kHz
        if (rc < 0) return rc;

        byte[] pllRegs = new byte[7];
        System.arraycopy(regs, 0x10 - REG_SHADOW_START, pllRegs, 0, 7);

        pllRegs[0] = (byte) maskReg8(pllRegs[0] & 0xFF, 0x00, 0x10); // refdiv2 = 0
        pllRegs[2] = (byte) maskReg8(pllRegs[2] & 0xFF, 0x80, 0xe0); // VCO current = 100

        byte[] data = new byte[5];
        rc = read(0x00, data, data.length);
        if (rc < 0) return rc;

        int vcoPowerRef = isR828d ? 1 : 2;
        int vcoFineTune = ((data[4] & 0xFF) & 0x30) >>> 4;

        PllParams p = computePll(freqHz, xtalFreq, vcoFineTune, vcoPowerRef);
        if (p.nint > ((128 / vcoPowerRef) - 1) || p.nint < 13) {
            hasLock = false;
            return -1;
        }

        pllRegs[0] = (byte) maskReg8(pllRegs[0] & 0xFF, p.divNum << 5, 0xe0);
        pllRegs[4] = (byte) ((p.ni + (p.si << 6)) & 0xFF);
        pllRegs[2] = (byte) maskReg8(pllRegs[2] & 0xFF, p.sdm == 0 ? 0x08 : 0x00, 0x08);
        pllRegs[5] = (byte) (p.sdm & 0xFF);
        pllRegs[6] = (byte) ((p.sdm >>> 8) & 0xFF);

        rc = write(0x10, pllRegs, 7);
        if (rc < 0) return rc;

        for (int attempt = 0; attempt < 2; attempt++) {
            rc = read(0x00, data, 3);
            if (rc < 0) return rc;
            if (((data[2] & 0xFF) & 0x40) != 0) {
                break;
            }
            if (attempt == 0) {
                rc = writeRegMask(0x12, 0x60, 0xe0); // Increase VCO current
                if (rc < 0) return rc;
            }
        }

        if (((data[2] & 0xFF) & 0x40) == 0) {
            hasLock = false;
            return 0;
        }

        hasLock = true;
        return writeRegMask(0x1a, 0x08, 0x08); // pll autotune = 8kHz
    }

    private int sysfreqSel(long freqHz) {
        int mixerTop, lnaTop, cpCur, divBufCur;
        if (freqHz == 506_000_000L || freqHz == 666_000_000L || freqHz == 818_000_000L) {
            mixerTop = 0x14;
            lnaTop = 0xe5;
            cpCur = 0x28;
            divBufCur = 0x20;
        } else {
            mixerTop = 0x24;
            lnaTop = 0xe5;
            cpCur = 0x38;
            divBufCur = 0x30;
        }
        int lnaVthL = 0x53;
        int mixerVthL = 0x75;
        int airCable1In = 0x00;
        int cable2In = 0x00;
        int lnaDischarge = 14;
        int filterCur = 0x40;

        int rc = writeRegMask(0x1d, lnaTop, 0xc7);
        if (rc < 0) return rc;
        rc = writeRegMask(0x1c, mixerTop, 0xf8);
        if (rc < 0) return rc;
        rc = writeReg(0x0d, lnaVthL);
        if (rc < 0) return rc;
        rc = writeReg(0x0e, mixerVthL);
        if (rc < 0) return rc;

        input = airCable1In;
        rc = writeRegMask(0x05, airCable1In, 0x60);
        if (rc < 0) return rc;
        rc = writeRegMask(0x06, cable2In, 0x08);
        if (rc < 0) return rc;
        rc = writeRegMask(0x11, cpCur, 0x38);
        if (rc < 0) return rc;
        rc = writeRegMask(0x17, divBufCur, 0x30);
        if (rc < 0) return rc;
        rc = writeRegMask(0x0a, filterCur, 0x60);
        if (rc < 0) return rc;

        // Digital TV / SDR LNA setup
        rc = writeRegMask(0x1d, 0x00, 0x38);
        if (rc < 0) return rc;
        rc = writeRegMask(0x1c, 0x00, 0x04);
        if (rc < 0) return rc;
        rc = writeRegMask(0x06, 0x00, 0x40);
        if (rc < 0) return rc;
        rc = writeRegMask(0x1a, 0x30, 0x30);
        if (rc < 0) return rc;
        rc = writeRegMask(0x1d, 0x18, 0x38);
        if (rc < 0) return rc;
        rc = writeRegMask(0x1c, mixerTop, 0x04);
        if (rc < 0) return rc;
        rc = writeRegMask(0x1e, lnaDischarge, 0x1f);
        if (rc < 0) return rc;
        return writeRegMask(0x1a, 0x20, 0x30);
    }

    private int setTvStandard() {
        int ifKhz = 3570;
        long filtCalLo = 56_000_000L;
        int filtGain = 0x10;
        int imgR = 0x00;
        int filtQ = 0x10;
        int hpCor = 0x6b;
        int extEnable = 0x60;
        int loopThrough = 0x01;
        int ltAtt = 0x00;
        int fltExtWidest = 0x00;
        int polyfilCur = 0x60;

        System.arraycopy(INIT_ARRAY, 0, regs, 0, INIT_ARRAY.length);

        int rc = writeRegMask(0x0c, 0x00, 0x0f);
        if (rc < 0) return rc;
        rc = writeRegMask(0x13, VER_NUM, 0x3f);
        if (rc < 0) return rc;
        rc = writeRegMask(0x1d, 0x00, 0x38);
        if (rc < 0) return rc;

        intFreq = ifKhz * 1000;

        byte[] data = new byte[5];
        for (int i = 0; i < 2; i++) {
            rc = writeRegMask(0x0b, hpCor, 0x60);
            if (rc < 0) return rc;
            rc = writeRegMask(0x0f, 0x04, 0x04);
            if (rc < 0) return rc;
            rc = writeRegMask(0x10, 0x00, 0x03);
            if (rc < 0) return rc;

            rc = setPll(filtCalLo);
            if (rc < 0 || !hasLock) return rc;

            rc = writeRegMask(0x0b, 0x10, 0x10); // Start calibration trigger
            if (rc < 0) return rc;
            rc = writeRegMask(0x0b, 0x00, 0x10); // Stop trigger
            if (rc < 0) return rc;
            rc = writeRegMask(0x0f, 0x00, 0x04); // Cal clk off
            if (rc < 0) return rc;

            rc = read(0x00, data, data.length);
            if (rc < 0) return rc;

            filCalCode = (data[4] & 0xFF) & 0x0f;
            if (filCalCode != 0 && filCalCode != 0x0f) {
                break;
            }
        }
        if (filCalCode == 0x0f) {
            filCalCode = 0;
        }

        rc = writeRegMask(0x0a, filtQ | filCalCode, 0x1f);
        if (rc < 0) return rc;
        rc = writeRegMask(0x0b, hpCor, 0xef);
        if (rc < 0) return rc;
        rc = writeRegMask(0x07, imgR, 0x80);
        if (rc < 0) return rc;
        rc = writeRegMask(0x06, filtGain, 0x30);
        if (rc < 0) return rc;
        rc = writeRegMask(0x1e, extEnable, 0x60);
        if (rc < 0) return rc;
        rc = writeRegMask(0x05, loopThrough, 0x80);
        if (rc < 0) return rc;
        rc = writeRegMask(0x1f, ltAtt, 0x80);
        if (rc < 0) return rc;
        rc = writeRegMask(0x0f, fltExtWidest, 0x80);
        if (rc < 0) return rc;
        return writeRegMask(0x19, polyfilCur, 0x60);
    }

    public int setFreq(long freqHz) {
        long loFreq = freqHz + (long) intFreq;
        int rc = setMux(loFreq);
        if (rc < 0) return rc;

        rc = setPll(loFreq);
        if (rc < 0) return rc;

        if (isR828d) {
            int airCable1In = (freqHz > 345_000_000L) ? 0x00 : 0x60;
            if (airCable1In != input) {
                input = airCable1In;
                rc = writeRegMask(0x05, airCable1In, 0x60);
            }
        }
        return rc;
    }

    /**
     * Configures the R820T2 IF filter bandwidth and returns the new IF frequency in Hz.
     */
    public int setBandwidth(int bwHz) {
        int reg0a;
        int reg0b;

        if (bwHz > 7_000_000) {
            reg0a = 0x10;
            reg0b = 0x0b;
            intFreq = 4_570_000;
        } else if (bwHz > 6_000_000) {
            reg0a = 0x10;
            reg0b = 0x2a;
            intFreq = 4_570_000;
        } else if (bwHz > IF_LOW_PASS_BW_TABLE[0] + FILT_HP_BW1 + FILT_HP_BW2) {
            reg0a = 0x10;
            reg0b = 0x6b;
            intFreq = 3_570_000;
        } else {
            int bw = bwHz;
            int realBw = 0;
            reg0a = 0x00;
            reg0b = 0x80;
            intFreq = 2_300_000;

            if (bw > IF_LOW_PASS_BW_TABLE[0] + FILT_HP_BW1) {
                bw -= FILT_HP_BW2;
                intFreq += FILT_HP_BW2;
                realBw += FILT_HP_BW2;
            } else {
                reg0b |= 0x20;
            }

            if (bw > IF_LOW_PASS_BW_TABLE[0]) {
                bw -= FILT_HP_BW1;
                intFreq += FILT_HP_BW1;
                realBw += FILT_HP_BW1;
            } else {
                reg0b |= 0x40;
            }

            int i = 0;
            for (; i < IF_LOW_PASS_BW_TABLE.length; i++) {
                if (bw > IF_LOW_PASS_BW_TABLE[i]) {
                    break;
                }
            }
            if (i > 0) {
                i--;
            }
            reg0b |= (15 - i);
            realBw += IF_LOW_PASS_BW_TABLE[i];
            intFreq -= realBw / 2;
        }

        int rc = writeRegMask(0x0a, reg0a, 0x10);
        if (rc < 0) return rc;
        rc = writeRegMask(0x0b, reg0b, 0xef);
        if (rc < 0) return rc;

        return intFreq;
    }

    public int setGain(boolean manual, int gainTenthDb) {
        int rc;
        if (manual) {
            int totalGain = 0;
            int mixIndex = 0;
            int lnaIndex = 0;

            rc = writeRegMask(0x05, 0x10, 0x10); // LNA auto off
            if (rc < 0) return rc;
            rc = writeRegMask(0x07, 0x00, 0x10); // Mixer auto off
            if (rc < 0) return rc;

            byte[] data = new byte[4];
            rc = read(0x00, data, data.length);
            if (rc < 0) return rc;

            rc = writeRegMask(0x0c, 0x08, 0x9f); // Fixed VGA gain (16.3 dB)
            if (rc < 0) return rc;

            for (int i = 0; i < 15; i++) {
                if (totalGain >= gainTenthDb) break;
                totalGain += LNA_GAIN_STEPS[++lnaIndex];
                if (totalGain >= gainTenthDb) break;
                totalGain += MIXER_GAIN_STEPS[++mixIndex];
            }

            rc = writeRegMask(0x05, lnaIndex, 0x0f);
            if (rc < 0) return rc;
            return writeRegMask(0x07, mixIndex, 0x0f);
        } else {
            rc = writeRegMask(0x05, 0x00, 0x10); // LNA auto on
            if (rc < 0) return rc;
            rc = writeRegMask(0x07, 0x10, 0x10); // Mixer auto on
            if (rc < 0) return rc;
            return writeRegMask(0x0c, 0x0b, 0x9f); // Fixed VGA gain (26.5 dB)
        }
    }

    public int standby() {
        if (!initDone) return 0;
        int rc = writeReg(0x06, 0xb1);
        if (rc < 0) return rc;
        rc = writeReg(0x05, 0xa0);
        if (rc < 0) return rc;
        rc = writeReg(0x07, 0x3a);
        if (rc < 0) return rc;
        rc = writeReg(0x08, 0x40);
        if (rc < 0) return rc;
        rc = writeReg(0x09, 0xc0);
        if (rc < 0) return rc;
        rc = writeReg(0x0a, 0x36);
        if (rc < 0) return rc;
        rc = writeReg(0x0c, 0x35);
        if (rc < 0) return rc;
        rc = writeReg(0x0f, 0x68);
        if (rc < 0) return rc;
        rc = writeReg(0x11, 0x03);
        if (rc < 0) return rc;
        rc = writeReg(0x17, 0xf4);
        if (rc < 0) return rc;
        return writeReg(0x19, 0x0c);
    }
}
