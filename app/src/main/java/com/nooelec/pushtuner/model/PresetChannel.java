package com.nooelec.pushtuner.model;

/**
 * A single push-button preset channel in a bank.
 */
public final class PresetChannel {
    public final String label;
    public final long freqHz;
    public final DemodMode mode;
    public final long stepHz;

    public PresetChannel(String label, long freqHz, DemodMode mode, long stepHz) {
        this.label = label;
        this.freqHz = freqHz;
        this.mode = mode;
        this.stepHz = stepHz;
    }

    public static String formatFrequency(long freqHz) {
        if (freqHz >= 1_000_000L) {
            long mhz = freqHz / 1_000_000L;
            long remHz = freqHz % 1_000_000L;
            if (remHz % 1000L == 0L) {
                return String.format("%d.%03d", mhz, remHz / 1000L);
            }
            return String.format("%d.%04d", mhz, remHz / 100L);
        } else {
            return String.format("%.1f kHz", freqHz / 1000.0);
        }
    }

    public static String formatFrequencyWithUnit(long freqHz) {
        if (freqHz >= 1_000_000L) {
            return formatFrequency(freqHz) + " MHz";
        }
        return String.format("%.1f kHz", freqHz / 1000.0);
    }

    public static String formatStep(long stepHz) {
        if (stepHz >= 1_000_000L) {
            return (stepHz / 1_000_000L) + " MHz";
        } else if (stepHz % 1000L == 0L) {
            return (stepHz / 1000L) + " kHz";
        } else {
            return String.format("%.2f kHz", stepHz / 1000.0).replaceAll("0+$", "").replaceAll("\\.$", "") + " kHz";
        }
    }
}
