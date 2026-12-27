package com.nooelec.pushtuner.model;

import java.util.ArrayList;
import java.util.List;

/**
 * Named bank of 12 push-button preset channels across Voice, Imagery, Text, and Utility Meter bands.
 */
public final class PresetBank {
    public final String id;
    public final String shortName;
    public final String fullName;
    public final DemodMode defaultMode;
    public final long defaultStepHz;
    public final long minFreqHz;
    public final long maxFreqHz;
    public final List<PresetChannel> channels;

    public PresetBank(String id, String shortName, String fullName,
                      DemodMode defaultMode, long defaultStepHz,
                      long minFreqHz, long maxFreqHz,
                      List<PresetChannel> channels) {
        this.id = id;
        this.shortName = shortName;
        this.fullName = fullName;
        this.defaultMode = defaultMode;
        this.defaultStepHz = defaultStepHz;
        this.minFreqHz = minFreqHz;
        this.maxFreqHz = maxFreqHz;
        this.channels = new ArrayList<>(channels);
    }

    public static List<PresetBank> createDefaultBanks() {
        List<PresetBank> banks = new ArrayList<>();

        // 1. Favorites
        List<PresetChannel> favs = new ArrayList<>();
        favs.add(new PresetChannel("NOAA WX 7",   162_550_000L, DemodMode.NFM, 25_000L));
        favs.add(new PresetChannel("FM 101.1 RDS",101_100_000L, DemodMode.WFM, 200_000L));
        favs.add(new PresetChannel("ISS SSTV UHF",437_550_000L, DemodMode.NFM, 2_500L));
        favs.add(new PresetChannel("METEOR 137.9",137_900_000L, DemodMode.NFM, 5_000L));
        favs.add(new PresetChannel("APRS TEXT",   144_390_000L, DemodMode.NFM, 5_000L));
        favs.add(new PresetChannel("WEFAX 8.68",    8_682_000L, DemodMode.USB, 1_000L));
        favs.add(new PresetChannel("METERS 912",  912_600_000L, DemodMode.AM,  100_000L));
        favs.add(new PresetChannel("AIR GUARD",   121_500_000L, DemodMode.AM,  25_000L));
        favs.add(new PresetChannel("2M CALL",     146_520_000L, DemodMode.NFM, 5_000L));
        favs.add(new PresetChannel("MARINE 16",   156_800_000L, DemodMode.NFM, 25_000L));
        favs.add(new PresetChannel("GMRS CH 1",   462_562_500L, DemodMode.NFM, 12_500L));
        favs.add(new PresetChannel("WWV 10 MHz",   10_000_000L, DemodMode.AM,  5_000L));
        banks.add(new PresetBank("favs", "FAVS", "Favorites (Hold Any Button to Save)",
                DemodMode.WFM, 200_000L, 100_000L, 1_750_000_000L, favs));

        // 2. Active 2026 Imaging & Data Satellites (ISS, Meteor-M2-3/M2-4, CubeSats)
        List<PresetChannel> sats = new ArrayList<>();
        sats.add(new PresetChannel("ISS SSTV UHF",437_550_000L, DemodMode.NFM, 2_500L));
        sats.add(new PresetChannel("ISS SSTV VHF",145_800_000L, DemodMode.NFM, 2_500L));
        sats.add(new PresetChannel("ISS APRS TXT",145_825_000L, DemodMode.NFM, 2_500L));
        sats.add(new PresetChannel("ISS VOICE",   437_800_000L, DemodMode.NFM, 2_500L));
        sats.add(new PresetChannel("METEOR 137.9",137_900_000L, DemodMode.NFM, 5_000L));
        sats.add(new PresetChannel("METEOR 137.1",137_100_000L, DemodMode.NFM, 5_000L));
        sats.add(new PresetChannel("RS-38S SSTV", 437_825_000L, DemodMode.NFM, 2_500L));
        sats.add(new PresetChannel("RS18S SSTV",  437_350_000L, DemodMode.NFM, 2_500L));
        sats.add(new PresetChannel("RS27S SSTV",  436_125_000L, DemodMode.NFM, 2_500L));
        sats.add(new PresetChannel("JAMX01 SSTV", 435_175_000L, DemodMode.NFM, 2_500L));
        sats.add(new PresetChannel("IO-86 PD50",  435_880_000L, DemodMode.NFM, 2_500L));
        sats.add(new PresetChannel("APT LEGACY",  137_620_000L, DemodMode.NFM, 5_000L));
        banks.add(new PresetBank("sats", "SATS", "2026 Active Imaging & Data Satellites",
                DemodMode.NFM, 2_500L, 137_000_000L, 438_500_000L, sats));

        // 3. Imagery (SSTV + HF WEFAX + Meteor LRPT)
        List<PresetChannel> img = new ArrayList<>();
        img.add(new PresetChannel("ISS SSTV UHF", 437_550_000L, DemodMode.NFM, 2_500L));
        img.add(new PresetChannel("ISS SSTV VHF", 145_800_000L, DemodMode.NFM, 2_500L));
        img.add(new PresetChannel("METEOR 137.9", 137_900_000L, DemodMode.NFM, 5_000L));
        img.add(new PresetChannel("METEOR 137.1", 137_100_000L, DemodMode.NFM, 5_000L));
        img.add(new PresetChannel("20M SSTV",      14_230_000L, DemodMode.USB, 1_000L));
        img.add(new PresetChannel("40M SSTV",       7_171_000L, DemodMode.LSB, 1_000L));
        img.add(new PresetChannel("NMC FAX 4M",     4_346_000L, DemodMode.USB, 1_000L));
        img.add(new PresetChannel("NMC FAX 8M",     8_682_000L, DemodMode.USB, 1_000L));
        img.add(new PresetChannel("NMC FAX 12M",   12_786_000L, DemodMode.USB, 1_000L));
        img.add(new PresetChannel("NMC FAX 17M",   17_151_200L, DemodMode.USB, 1_000L));
        img.add(new PresetChannel("NMF FAX 6M",     6_340_500L, DemodMode.USB, 1_000L));
        img.add(new PresetChannel("NMF FAX 9M",     9_110_000L, DemodMode.USB, 1_000L));
        banks.add(new PresetBank("image", "IMAGERY", "Satellite Photos, SSTV & HF Weather Fax",
                DemodMode.NFM, 2_500L, 4_000_000L, 438_500_000L, img));

        // 3. Text & Data (APRS, RDS, POCSAG, CW)
        List<PresetChannel> txt = new ArrayList<>();
        txt.add(new PresetChannel("APRS US",      144_390_000L, DemodMode.NFM, 5_000L));
        txt.add(new PresetChannel("ISS PACKET",   145_825_000L, DemodMode.NFM, 5_000L));
        txt.add(new PresetChannel("FM 101.1 RDS", 101_100_000L, DemodMode.WFM, 200_000L));
        txt.add(new PresetChannel("FM 95.5 RDS",   95_500_000L, DemodMode.WFM, 200_000L));
        txt.add(new PresetChannel("POCSAG 152.48",152_480_000L, DemodMode.NFM, 12_500L));
        txt.add(new PresetChannel("POCSAG 152.84",152_840_000L, DemodMode.NFM, 12_500L));
        txt.add(new PresetChannel("POCSAG 158.70",158_700_000L, DemodMode.NFM, 12_500L));
        txt.add(new PresetChannel("POCSAG 454.02",454_025_000L, DemodMode.NFM, 12_500L));
        txt.add(new PresetChannel("POCSAG 929.61",929_612_500L, DemodMode.NFM, 12_500L));
        txt.add(new PresetChannel("POCSAG 931.93",931_937_500L, DemodMode.NFM, 12_500L));
        txt.add(new PresetChannel("40M CW",         7_030_000L, DemodMode.USB, 1_000L));
        txt.add(new PresetChannel("20M CW BCN",    14_100_000L, DemodMode.USB, 1_000L));
        banks.add(new PresetBank("text", "TEXT", "APRS Packet, FM RDS, POCSAG & Morse CW",
                DemodMode.NFM, 5_000L, 7_000_000L, 932_000_000L, txt));

        // 4. Utility Meters (902-928 MHz ISM ERT SCM)
        List<PresetChannel> meters = new ArrayList<>();
        meters.add(new PresetChannel("ISM 911.0",  911_000_000L, DemodMode.AM, 100_000L));
        meters.add(new PresetChannel("ISM 912.0",  912_000_000L, DemodMode.AM, 100_000L));
        meters.add(new PresetChannel("ERT 912.6",  912_600_000L, DemodMode.AM, 100_000L));
        meters.add(new PresetChannel("ISM 913.5",  913_500_000L, DemodMode.AM, 100_000L));
        meters.add(new PresetChannel("ISM 914.4",  914_400_000L, DemodMode.AM, 100_000L));
        meters.add(new PresetChannel("ISM 915.0",  915_000_000L, DemodMode.AM, 100_000L));
        meters.add(new PresetChannel("ISM 915.5",  915_500_000L, DemodMode.AM, 100_000L));
        meters.add(new PresetChannel("ISM 916.5",  916_500_000L, DemodMode.AM, 100_000L));
        meters.add(new PresetChannel("ISM 917.5",  917_500_000L, DemodMode.AM, 100_000L));
        meters.add(new PresetChannel("ISM 918.5",  918_500_000L, DemodMode.AM, 100_000L));
        meters.add(new PresetChannel("ISM 919.5",  919_500_000L, DemodMode.AM, 100_000L));
        meters.add(new PresetChannel("ISM 921.0",  921_000_000L, DemodMode.AM, 100_000L));
        banks.add(new PresetBank("meters", "METERS", "900 MHz Electric, Gas & Water Meters",
                DemodMode.AM, 100_000L, 902_000_000L, 928_000_000L, meters));

        // 5. Broadcast FM (US 88-108 MHz WFM)
        List<PresetChannel> fm = new ArrayList<>();
        fm.add(new PresetChannel("FM 88.5",   88_500_000L, DemodMode.WFM, 200_000L));
        fm.add(new PresetChannel("FM 90.1",   90_100_000L, DemodMode.WFM, 200_000L));
        fm.add(new PresetChannel("FM 91.5",   91_500_000L, DemodMode.WFM, 200_000L));
        fm.add(new PresetChannel("FM 93.3",   93_300_000L, DemodMode.WFM, 200_000L));
        fm.add(new PresetChannel("FM 95.5",   95_500_000L, DemodMode.WFM, 200_000L));
        fm.add(new PresetChannel("FM 97.1",   97_100_000L, DemodMode.WFM, 200_000L));
        fm.add(new PresetChannel("FM 98.7",   98_700_000L, DemodMode.WFM, 200_000L));
        fm.add(new PresetChannel("FM 100.3", 100_300_000L, DemodMode.WFM, 200_000L));
        fm.add(new PresetChannel("FM 101.1", 101_100_000L, DemodMode.WFM, 200_000L));
        fm.add(new PresetChannel("FM 102.7", 102_700_000L, DemodMode.WFM, 200_000L));
        fm.add(new PresetChannel("FM 104.3", 104_300_000L, DemodMode.WFM, 200_000L));
        fm.add(new PresetChannel("FM 106.7", 106_700_000L, DemodMode.WFM, 200_000L));
        banks.add(new PresetBank("fm", "FM", "Broadcast FM + Live RDS Text",
                DemodMode.WFM, 200_000L, 87_500_000L, 108_000_000L, fm));

        // 6. NOAA Weather Radio + MURS
        List<PresetChannel> wx = new ArrayList<>();
        wx.add(new PresetChannel("WX 1",     162_400_000L, DemodMode.NFM, 25_000L));
        wx.add(new PresetChannel("WX 2",     162_425_000L, DemodMode.NFM, 25_000L));
        wx.add(new PresetChannel("WX 3",     162_450_000L, DemodMode.NFM, 25_000L));
        wx.add(new PresetChannel("WX 4",     162_475_000L, DemodMode.NFM, 25_000L));
        wx.add(new PresetChannel("WX 5",     162_500_000L, DemodMode.NFM, 25_000L));
        wx.add(new PresetChannel("WX 6",     162_525_000L, DemodMode.NFM, 25_000L));
        wx.add(new PresetChannel("WX 7",     162_550_000L, DemodMode.NFM, 25_000L));
        wx.add(new PresetChannel("MURS 1",   151_820_000L, DemodMode.NFM, 12_500L));
        wx.add(new PresetChannel("MURS 2",   151_880_000L, DemodMode.NFM, 12_500L));
        wx.add(new PresetChannel("MURS 3",   151_940_000L, DemodMode.NFM, 12_500L));
        wx.add(new PresetChannel("MURS 4",   154_570_000L, DemodMode.NFM, 12_500L));
        wx.add(new PresetChannel("MURS 5",   154_600_000L, DemodMode.NFM, 12_500L));
        banks.add(new PresetBank("wx", "NOAA WX", "NOAA Weather & MURS",
                DemodMode.NFM, 25_000L, 150_000_000L, 165_000_000L, wx));

        // 7. Aviation / Airband
        List<PresetChannel> air = new ArrayList<>();
        air.add(new PresetChannel("GUARD EMERG", 121_500_000L, DemodMode.AM, 25_000L));
        air.add(new PresetChannel("GROUND",      121_900_000L, DemodMode.AM, 25_000L));
        air.add(new PresetChannel("UNICOM 1",    122_700_000L, DemodMode.AM, 25_000L));
        air.add(new PresetChannel("UNICOM 2",    122_800_000L, DemodMode.AM, 25_000L));
        air.add(new PresetChannel("MULTICOM",    122_900_000L, DemodMode.AM, 25_000L));
        air.add(new PresetChannel("CTAF",        122_950_000L, DemodMode.AM, 25_000L));
        air.add(new PresetChannel("HELO A/A",    123_025_000L, DemodMode.AM, 25_000L));
        air.add(new PresetChannel("AIR-TO-AIR",  123_450_000L, DemodMode.AM, 25_000L));
        air.add(new PresetChannel("FSS",         122_200_000L, DemodMode.AM, 25_000L));
        air.add(new PresetChannel("TOWER 1",     118_300_000L, DemodMode.AM, 25_000L));
        air.add(new PresetChannel("APPROACH",    124_500_000L, DemodMode.AM, 25_000L));
        air.add(new PresetChannel("ATIS",        128_000_000L, DemodMode.AM, 25_000L));
        banks.add(new PresetBank("air", "AIR", "Aviation Airband (118–137 MHz AM)",
                DemodMode.AM, 25_000L, 118_000_000L, 137_000_000L, air));

        // 8. GMRS / FRS
        List<PresetChannel> gmrs = new ArrayList<>();
        gmrs.add(new PresetChannel("CH 1",   462_562_500L, DemodMode.NFM, 12_500L));
        gmrs.add(new PresetChannel("CH 2",   462_587_500L, DemodMode.NFM, 12_500L));
        gmrs.add(new PresetChannel("CH 3",   462_612_500L, DemodMode.NFM, 12_500L));
        gmrs.add(new PresetChannel("CH 4",   462_637_500L, DemodMode.NFM, 12_500L));
        gmrs.add(new PresetChannel("CH 5",   462_662_500L, DemodMode.NFM, 12_500L));
        gmrs.add(new PresetChannel("CH 6",   462_687_500L, DemodMode.NFM, 12_500L));
        gmrs.add(new PresetChannel("CH 7",   462_712_500L, DemodMode.NFM, 12_500L));
        gmrs.add(new PresetChannel("CH 15",  462_550_000L, DemodMode.NFM, 12_500L));
        gmrs.add(new PresetChannel("CH 16",  462_575_000L, DemodMode.NFM, 12_500L));
        gmrs.add(new PresetChannel("CH 19",  462_650_000L, DemodMode.NFM, 12_500L));
        gmrs.add(new PresetChannel("CH 20",  462_675_000L, DemodMode.NFM, 12_500L));
        gmrs.add(new PresetChannel("CH 22",  462_725_000L, DemodMode.NFM, 12_500L));
        banks.add(new PresetBank("gmrs", "GMRS", "GMRS / FRS Walkie-Talkie",
                DemodMode.NFM, 12_500L, 462_500_000L, 467_800_000L, gmrs));

        // 9. Amateur Radio
        List<PresetChannel> ham = new ArrayList<>();
        ham.add(new PresetChannel("2M CALL",    146_520_000L, DemodMode.NFM, 5_000L));
        ham.add(new PresetChannel("2M SIMPLEX", 146_550_000L, DemodMode.NFM, 5_000L));
        ham.add(new PresetChannel("2M SIMP 2",  146_580_000L, DemodMode.NFM, 5_000L));
        ham.add(new PresetChannel("APRS US",    144_390_000L, DemodMode.NFM, 5_000L));
        ham.add(new PresetChannel("ISS VOICE",  145_800_000L, DemodMode.NFM, 5_000L));
        ham.add(new PresetChannel("2M RPTR",    146_940_000L, DemodMode.NFM, 5_000L));
        ham.add(new PresetChannel("70CM CALL",  446_000_000L, DemodMode.NFM, 12_500L));
        ham.add(new PresetChannel("70CM SIMP",  446_025_000L, DemodMode.NFM, 12_500L));
        ham.add(new PresetChannel("70CM SIMP2", 446_050_000L, DemodMode.NFM, 12_500L));
        ham.add(new PresetChannel("70CM RPTR",  444_500_000L, DemodMode.NFM, 12_500L));
        ham.add(new PresetChannel("6M CALL",     52_525_000L, DemodMode.NFM, 10_000L));
        ham.add(new PresetChannel("1.25M CALL", 223_500_000L, DemodMode.NFM, 20_000L));
        banks.add(new PresetBank("ham", "HAM", "Amateur Radio (2m / 70cm / 6m)",
                DemodMode.NFM, 5_000L, 50_000_000L, 450_000_000L, ham));

        // 10. Marine VHF
        List<PresetChannel> mar = new ArrayList<>();
        mar.add(new PresetChannel("CH 16 DIST", 156_800_000L, DemodMode.NFM, 25_000L));
        mar.add(new PresetChannel("CH 09 CALL", 156_450_000L, DemodMode.NFM, 25_000L));
        mar.add(new PresetChannel("CH 06 SAFE", 156_300_000L, DemodMode.NFM, 25_000L));
        mar.add(new PresetChannel("CH 13 BRDG", 156_650_000L, DemodMode.NFM, 25_000L));
        mar.add(new PresetChannel("CH 22A USCG",157_100_000L, DemodMode.NFM, 25_000L));
        mar.add(new PresetChannel("CH 68 NONC", 156_425_000L, DemodMode.NFM, 25_000L));
        mar.add(new PresetChannel("CH 69 NONC", 156_475_000L, DemodMode.NFM, 25_000L));
        mar.add(new PresetChannel("CH 71 NONC", 156_575_000L, DemodMode.NFM, 25_000L));
        mar.add(new PresetChannel("CH 72 SHIP", 156_625_000L, DemodMode.NFM, 25_000L));
        mar.add(new PresetChannel("CH 12 PORT", 156_600_000L, DemodMode.NFM, 25_000L));
        mar.add(new PresetChannel("CH 14 PORT", 156_700_000L, DemodMode.NFM, 25_000L));
        mar.add(new PresetChannel("AIS 1",      161_975_000L, DemodMode.NFM, 25_000L));
        banks.add(new PresetBank("marine", "MARINE", "Marine VHF (156–162 MHz)",
                DemodMode.NFM, 25_000L, 156_000_000L, 162_550_000L, mar));

        // 11. HF / Shortwave / CB / AM
        List<PresetChannel> hf = new ArrayList<>();
        hf.add(new PresetChannel("WWV 5 MHz",    5_000_000L, DemodMode.AM,  5_000L));
        hf.add(new PresetChannel("WWV 10 MHz",  10_000_000L, DemodMode.AM,  5_000L));
        hf.add(new PresetChannel("WWV 15 MHz",  15_000_000L, DemodMode.AM,  5_000L));
        hf.add(new PresetChannel("CHU 7.85",     7_850_000L, DemodMode.USB, 1_000L));
        hf.add(new PresetChannel("AM 880 kHz",     880_000L, DemodMode.AM, 10_000L));
        hf.add(new PresetChannel("AM 1010 kHz",  1_010_000L, DemodMode.AM, 10_000L));
        hf.add(new PresetChannel("40M LSB",      7_200_000L, DemodMode.LSB, 1_000L));
        hf.add(new PresetChannel("20M USB",     14_300_000L, DemodMode.USB, 1_000L));
        hf.add(new PresetChannel("10M CALL",    28_400_000L, DemodMode.USB, 1_000L));
        hf.add(new PresetChannel("CB CH 9",     27_065_000L, DemodMode.AM, 10_000L));
        hf.add(new PresetChannel("CB CH 19",    27_185_000L, DemodMode.AM, 10_000L));
        hf.add(new PresetChannel("CB CH 6",     27_025_000L, DemodMode.AM, 10_000L));
        banks.add(new PresetBank("hf", "HF/CB", "HF Direct-Sample, AM & CB",
                DemodMode.AM, 5_000L, 100_000L, 30_000_000L, hf));

        return banks;
    }
}
