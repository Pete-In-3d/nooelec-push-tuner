package com.nooelec.pushtuner.model;

/**
 * Supported radio demodulation modes for Nooelec NESDR SMArt v5 (100 kHz - 1.75 GHz).
 */
public enum DemodMode {
    WFM("WFM", "Wide FM (Broadcast)", 200_000L),
    NFM("NFM", "Narrow FM (WX / Ham / GMRS / Marine)", 12_500L),
    AM("AM", "AM (Airband / Broadcast / CB)", 25_000L),
    USB("USB", "Upper Sideband (HF)", 1_000L),
    LSB("LSB", "Lower Sideband (HF)", 1_000L);

    public final String shortLabel;
    public final String description;
    public final long defaultStepHz;

    DemodMode(String shortLabel, String description, long defaultStepHz) {
        this.shortLabel = shortLabel;
        this.description = description;
        this.defaultStepHz = defaultStepHz;
    }

    public DemodMode next() {
        DemodMode[] all = values();
        return all[(ordinal() + 1) % all.length];
    }

    public static DemodMode fromName(String name) {
        if (name == null) return WFM;
        for (DemodMode m : values()) {
            if (m.name().equalsIgnoreCase(name)) return m;
        }
        return WFM;
    }
}
