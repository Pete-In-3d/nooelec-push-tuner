package com.nooelec.pushtuner.driver;

import java.io.IOException;

/**
 * Direct USB OTG SdrSource wrapping Rtl2832Device.
 */
public final class Rtl2832Source implements SdrSource {
    private final Rtl2832Device device;
    private final String label;

    public Rtl2832Source(Rtl2832Device device, String label) {
        this.device = device;
        this.label = label;
    }

    @Override
    public String getSourceName() {
        return label + " [" + device.getTunerType().displayName + "]";
    }

    @Override
    public int getSampleRate() {
        return device.getSampleRate();
    }

    @Override
    public void setCenterFrequency(long freqHz) {
        device.setCenterFreq(freqHz);
    }

    @Override
    public void setGainMode(boolean manual) {
        device.setTunerGainMode(manual);
    }

    @Override
    public void setGain(int tenthDb) {
        device.setTunerGain(tenthDb);
    }

    @Override
    public void setPpmCorrection(int ppm) {
        device.setFreqCorrection(ppm);
    }

    @Override
    public void setDirectSamplingPolicy(Rtl2832Device.DirectSamplingPolicy policy) {
        device.setDirectSamplingPolicy(policy);
    }

    @Override
    public void setBiasTee(boolean enabled) {
        device.setBiasTee(enabled);
    }

    @Override
    public int getActiveDirectSampling() {
        return device.getActiveDirectSampling();
    }

    @Override
    public int readIq(byte[] buffer, int length) throws IOException {
        int n = device.readSamples(buffer, length);
        if (n < 0) {
            throw new IOException("USB bulk transfer failed (" + n + ")");
        }
        return n;
    }

    @Override
    public void close() {
        device.close();
    }
}
