package com.nooelec.pushtuner.driver;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Optional RTL-TCP client source (compatible with rtl_tcp servers on PC/Raspberry Pi
 * or Android RTL-SDR driver apps listening on localhost:1234).
 */
public final class RtlTcpSource implements SdrSource {
    private static final int CMD_SET_FREQ = 0x01;
    private static final int CMD_SET_SAMPLE_RATE = 0x02;
    private static final int CMD_SET_GAIN_MODE = 0x03;
    private static final int CMD_SET_GAIN = 0x04;
    private static final int CMD_SET_FREQ_CORR = 0x05;
    private static final int CMD_SET_AGC_MODE = 0x08;
    private static final int CMD_SET_DIRECT_SAMPLING = 0x09;
    private static final int CMD_SET_BIAS_TEE = 0x0e;

    private final String host;
    private final int port;
    private final Socket socket;
    private final DataInputStream in;
    private final OutputStream out;
    private final Object cmdLock = new Object();
    private final int sampleRate = Rtl2832Device.DEFAULT_SAMPLE_RATE;

    private Rtl2832Device.DirectSamplingPolicy directPolicy =
            Rtl2832Device.DirectSamplingPolicy.AUTO_Q_BELOW_24MHZ;
    private int activeDirectSampling = 0;
    private long lastFreqHz = 100_000_000L;
    private volatile boolean closed = false;

    public RtlTcpSource(String host, int port) throws IOException {
        this.host = host;
        this.port = port;
        this.socket = new Socket();
        this.socket.connect(new InetSocketAddress(host, port), 4000);
        this.socket.setSoTimeout(3000);
        this.socket.setTcpNoDelay(true);
        this.in = new DataInputStream(socket.getInputStream());
        this.out = socket.getOutputStream();

        // Read 12-byte RTL0 header (magic "RTL0", tunerType, gainCount)
        byte[] header = new byte[12];
        in.readFully(header);
        if (header[0] != 'R' || header[1] != 'T' || header[2] != 'L' || header[3] != '0') {
            close();
            throw new IOException("Invalid rtl_tcp server header");
        }

        sendCommand(CMD_SET_SAMPLE_RATE, sampleRate);
        sendCommand(CMD_SET_GAIN_MODE, 0);
        sendCommand(CMD_SET_AGC_MODE, 1);
    }

    private void sendCommand(int cmd, int param) {
        synchronized (cmdLock) {
            if (closed) return;
            try {
                byte[] pkt = new byte[]{
                        (byte) cmd,
                        (byte) ((param >>> 24) & 0xFF),
                        (byte) ((param >>> 16) & 0xFF),
                        (byte) ((param >>> 8) & 0xFF),
                        (byte) (param & 0xFF)
                };
                out.write(pkt);
                out.flush();
            } catch (IOException ignored) {
            }
        }
    }

    @Override
    public String getSourceName() {
        return "RTL-TCP (" + host + ":" + port + ")";
    }

    @Override
    public int getSampleRate() {
        return sampleRate;
    }

    @Override
    public void setCenterFrequency(long freqHz) {
        lastFreqHz = freqHz;
        int desiredDirect;
        switch (directPolicy) {
            case FORCE_DIRECT_I: desiredDirect = 1; break;
            case FORCE_DIRECT_Q: desiredDirect = 2; break;
            case FORCE_QUADRATURE: desiredDirect = 0; break;
            default: desiredDirect = (freqHz < Rtl2832Device.HF_DIRECT_THRESHOLD_HZ) ? 2 : 0; break;
        }
        if (desiredDirect != activeDirectSampling) {
            activeDirectSampling = desiredDirect;
            sendCommand(CMD_SET_DIRECT_SAMPLING, activeDirectSampling);
        }
        sendCommand(CMD_SET_FREQ, (int) freqHz);
    }

    @Override
    public void setGainMode(boolean manual) {
        sendCommand(CMD_SET_GAIN_MODE, manual ? 1 : 0);
    }

    @Override
    public void setGain(int tenthDb) {
        sendCommand(CMD_SET_GAIN, tenthDb);
    }

    @Override
    public void setPpmCorrection(int ppm) {
        sendCommand(CMD_SET_FREQ_CORR, ppm);
    }

    @Override
    public void setDirectSamplingPolicy(Rtl2832Device.DirectSamplingPolicy policy) {
        this.directPolicy = policy;
        setCenterFrequency(lastFreqHz);
    }

    @Override
    public void setBiasTee(boolean enabled) {
        sendCommand(CMD_SET_BIAS_TEE, enabled ? 1 : 0);
    }

    @Override
    public int getActiveDirectSampling() {
        return activeDirectSampling;
    }

    @Override
    public int readIq(byte[] buffer, int length) throws IOException {
        if (closed) return -1;
        int total = 0;
        while (total < length) {
            int n = in.read(buffer, total, length - total);
            if (n <= 0) {
                return total > 0 ? total : -1;
            }
            total += n;
        }
        return total;
    }

    @Override
    public void close() {
        closed = true;
        try { socket.close(); } catch (Throwable ignored) {}
    }
}
