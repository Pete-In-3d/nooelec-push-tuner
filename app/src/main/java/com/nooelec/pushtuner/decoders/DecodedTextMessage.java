package com.nooelec.pushtuner.decoders;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * A single decoded over-the-air radio text message (RDS, APRS, POCSAG, or Morse CW).
 */
public final class DecodedTextMessage {
    public final long timestampMs;
    public final String protocol; // "RDS", "APRS", "POCSAG", "CW"
    public final String sender;
    public final String body;
    public final long freqHz;

    public DecodedTextMessage(long timestampMs, String protocol, String sender, String body, long freqHz) {
        this.timestampMs = timestampMs;
        this.protocol = protocol;
        this.sender = sender;
        this.body = body;
        this.freqHz = freqHz;
    }

    public String formattedTime() {
        return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(timestampMs));
    }
}
