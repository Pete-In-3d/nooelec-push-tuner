package com.nooelec.pushtuner.model;

/**
 * Recommends the best antenna from the Nooelec NESDR SMArt v5 bundle
 * (Magnetic Base + Telescopic Mast, Black UHF Helical Coil Whip, or Short Stubby/Collapsed Mast)
 * and calculates exact resonant quarter-wave and half-wave dipole lengths for any frequency.
 */
public final class AntennaAdvisor {

    public enum AntennaKind {
        HF_LONG_WIRE,
        TELESCOPIC_WHIP,
        SAT_V_DIPOLE_137,
        UHF_HELICAL_COIL,
        SHORT_STUBBY_WHIP
    }

    public static final double TELESCOPIC_MIN_CM = 11.0;
    public static final double TELESCOPIC_MAX_CM = 43.0;

    public static final class Recommendation {
        public final AntennaKind kind;
        public final String antennaName;
        public final String bandSummary;
        public final double idealQuarterWaveCm;
        public final double idealQuarterWaveIn;
        public final double setWhipCm;
        public final double setWhipIn;
        public final double dipoleLegCm;
        public final double dipoleLegIn;
        public final float extensionRatio; // 0.0 (collapsed) to 1.0 (fully extended)
        public final boolean lengthApplicable;
        public final String lengthCallout;
        public final String orientationTip;
        public final String placementTip;

        public Recommendation(AntennaKind kind, String antennaName, String bandSummary,
                              double idealQuarterWaveCm, double setWhipCm,
                              float extensionRatio, boolean lengthApplicable,
                              String lengthCallout, String orientationTip, String placementTip) {
            this.kind = kind;
            this.antennaName = antennaName;
            this.bandSummary = bandSummary;
            this.idealQuarterWaveCm = idealQuarterWaveCm;
            this.idealQuarterWaveIn = idealQuarterWaveCm / 2.54;
            this.setWhipCm = setWhipCm;
            this.setWhipIn = setWhipCm / 2.54;
            this.dipoleLegCm = idealQuarterWaveCm;
            this.dipoleLegIn = idealQuarterWaveCm / 2.54;
            this.extensionRatio = extensionRatio;
            this.lengthApplicable = lengthApplicable;
            this.lengthCallout = lengthCallout;
            this.orientationTip = orientationTip;
            this.placementTip = placementTip;
        }

        public String compactBarText() {
            if (!lengthApplicable) {
                return "📡 " + antennaName + " • " + lengthCallout;
            }
            return String.format("📡 %s • %.1f\" (%.1f cm)", antennaName, setWhipIn, setWhipCm);
        }
    }

    private AntennaAdvisor() {}

    /**
     * Computes exact quarter-wave length (with 0.95 velocity factor for thin steel whips)
     * and recommends the optimal Nooelec NESDR SMArt v5 antenna setup for {@code freqHz}.
     */
    public static Recommendation recommend(long freqHz) {
        double freqMhz = Math.max(0.1, freqHz / 1_000_000.0);
        // Quarter-wave monopole length in cm: (29979.2458 / (4 * f_MHz)) * 0.95
        double quarterWaveCm = (29979.2458 / (4.0 * freqMhz)) * 0.95;

        if (freqHz < 24_000_000L) {
            // HF Direct Sampling Q-branch (100 kHz - 24 MHz): AM, Shortwave, WEFAX, WWV
            double idealM = quarterWaveCm / 100.0;
            String callout = String.format("Full 17\" (43 cm) + 5–10 m wire (λ/4 = %.1f m)", idealM);
            return new Recommendation(
                    AntennaKind.HF_LONG_WIRE,
                    "Telescopic (Full) + Clip Wire",
                    "HF Direct-Sampling Band (Q-Branch < 24 MHz)",
                    quarterWaveCm,
                    TELESCOPIC_MAX_CM,
                    1.0f,
                    true,
                    callout,
                    "Extend telescopic whip 100% + clip a 15–30 ft wire near a window or outdoors",
                    "NESDR SMArt v5 automatically enables Q-Branch Direct Sampling here. Keep away from phone chargers/LED lamps for cleanest HF WEFAX & Shortwave."
            );
        }

        if (freqHz >= 137_000_000L && freqHz <= 138_000_000L) {
            // 137 MHz Weather Satellite Band (Meteor-M2-3 & Meteor-M2-4 LRPT: 137.9 / 137.1 MHz)
            String callout = String.format("Telescopic Full 16.9\" (43 cm) HORIZONTAL  [Ideal 120° V-Dipole: 20.4\" / %.1f cm per leg]",
                    quarterWaveCm);
            return new Recommendation(
                    AntennaKind.SAT_V_DIPOLE_137,
                    "137 MHz Sat: Horizontal Whip / V-Dipole",
                    "Meteor-M2-3 / M2-4 Weather Satellite Band (LRPT)",
                    quarterWaveCm,
                    TELESCOPIC_MAX_CM,
                    1.0f,
                    true,
                    callout,
                    "Hold telescopic whip HORIZONTAL (flat) pointing East-West — NEVER straight up (vertical whips have a blind spot directly overhead!)",
                    "NOAA-15/18/19 were retired in 2025; Meteor-M2-3 & M2-4 on 137.9 / 137.1 MHz are the active daily Earth weather satellites! Step outdoors with clear sky. A simple 120° V-Dipole (two 20.4\" legs facing North) gives crisp full-pass imagery."
            );
        }

        if (freqHz < 320_000_000L) {
            // VHF / Low-UHF: CB (27 MHz), FM (88-108), Airband (118-137), ISS/2m (144-148), Marine (156), NOAA WX (162)
            double setCm = Math.max(TELESCOPIC_MIN_CM, Math.min(TELESCOPIC_MAX_CM, quarterWaveCm));
            float ratio = (float) ((setCm - TELESCOPIC_MIN_CM) / (TELESCOPIC_MAX_CM - TELESCOPIC_MIN_CM));
            String callout;
            if (quarterWaveCm > TELESCOPIC_MAX_CM + 1.5) {
                callout = String.format("Extend Full: 16.9\" (43 cm)  [Ideal λ/4: %.1f\" / %.0f cm]",
                        quarterWaveCm / 2.54, quarterWaveCm);
            } else {
                callout = String.format("Set Length: %.1f\" (%.1f cm)", setCm / 2.54, setCm);
            }

            String orient = "Vertical (straight up)";
            String place = "Stick the Nooelec magnetic base onto a metal baking sheet, window frame, or car roof to form a ground plane (+6 dB gain).";
            if (freqHz >= 144_000_000L && freqHz <= 146_000_000L) {
                orient = "Tilt 45° perpendicular to satellite track for ISS 145.800 SSTV / 145.825 APRS";
                place = "Step outdoors with clear sky view during an overhead ISS pass (>20° elevation).";
            } else if (freqHz >= 118_000_000L && freqHz <= 137_000_000L) {
                place = "Near an upper-floor window or outdoors gives crisp line-of-sight to aircraft 50+ miles away.";
            }

            return new Recommendation(
                    AntennaKind.TELESCOPIC_WHIP,
                    "Telescopic Mast (Mag Base)",
                    "VHF / Broadcast / Aviation / Space Band",
                    quarterWaveCm,
                    setCm,
                    Math.max(0.05f, Math.min(1f, ratio)),
                    true,
                    callout,
                    orient,
                    place
            );
        }

        if (freqHz < 650_000_000L) {
            // UHF 320-650 MHz: ISS UHF SSTV (437.550!), CubeSats (435-438), 70cm Ham (446), GMRS/FRS (462)
            boolean isUhfSat = (freqHz >= 435_000_000L && freqHz <= 438_500_000L);
            String callout = String.format("Use Black Helical Coil  (or Telescopic at %.1f\" / %.1f cm)",
                    quarterWaveCm / 2.54, quarterWaveCm);
            String band = isUhfSat
                    ? "ISS UHF SSTV (437.550 Robot 36) & Amateur CubeSat Band"
                    : "UHF Band (433 ISM / 70cm Ham / GMRS / FRS)";
            String orient = isUhfSat
                    ? "Tilt the Black Helical Coil 45° perpendicular to the satellite's sky arc (avoid pointing tip directly at satellite!)"
                    : "Vertical (straight up) on the Nooelec magnetic SMA base";
            String place = isUhfSat
                    ? "Your Nooelec v5 Black Helical Coil is naturally resonant right at ~435–438 MHz! Step outdoors for an ISS pass and nudge Doppler +5k → 0 → -5k as it flies overhead."
                    : "The coiled black mast in your Nooelec v5 bundle is pre-tuned for UHF (~433–470 MHz). Place the magnetic base on a metal surface for best range.";
            return new Recommendation(
                    AntennaKind.UHF_HELICAL_COIL,
                    "Black Helical Coil UHF Mast",
                    band,
                    quarterWaveCm,
                    quarterWaveCm,
                    0.45f,
                    false,
                    callout,
                    orient,
                    place
            );
        }

        // 650 MHz - 1.75 GHz: 900 MHz Utility Meters (902-928 MHz), 929 POCSAG, 1090 ADS-B
        double setCm = quarterWaveCm;
        String callout = String.format("Short Stubby or Collapsed Whip: %.1f\" (%.1f cm)",
                setCm / 2.54, setCm);
        String place = "At 900–1090 MHz wavelengths are tiny! Keep the whip short — over-extending actually weakens 900 MHz reception.";
        if (freqHz >= 900_000_000L && freqHz <= 930_000_000L) {
            place = "For YOUR utility meter: use the short stubby (or fully collapsed whip ~3.1\" / 7.8 cm) near the exterior wall closest to your electric/gas/water meter. Your own meter will show the strongest RSSI!";
        }
        return new Recommendation(
                AntennaKind.SHORT_STUBBY_WHIP,
                "Short UHF Whip (Collapsed)",
                "900 MHz Utility Meters / 1090 MHz ADS-B Band",
                quarterWaveCm,
                setCm,
                0.15f,
                true,
                callout,
                "Vertical (straight up), keep coax cable uncoiled",
                place
        );
    }
}
