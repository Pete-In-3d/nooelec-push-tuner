package com.nooelec.pushtuner.driver;

import java.io.IOException;

/**
 * Unified RF I/Q sample source interface implemented by Direct USB OTG,
 * RTL-TCP network streams, and the built-in Demo RF simulator.
 */
public interface SdrSource {
    String getSourceName();
    int getSampleRate();
    void setCenterFrequency(long freqHz);
    void setGainMode(boolean manual);
    void setGain(int tenthDb);
    void setPpmCorrection(int ppm);
    void setDirectSamplingPolicy(Rtl2832Device.DirectSamplingPolicy policy);
    void setBiasTee(boolean enabled);
    int getActiveDirectSampling();

    /**
     * Reads unsigned 8-bit interleaved I/Q bytes (I0, Q0, I1, Q1, ...).
     * Returns number of bytes read, or <= 0 on EOF/error.
     */
    int readIq(byte[] buffer, int length) throws IOException;

    void close();
}
