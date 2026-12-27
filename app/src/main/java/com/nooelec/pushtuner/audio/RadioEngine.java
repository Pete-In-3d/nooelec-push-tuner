package com.nooelec.pushtuner.audio;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Process;

import com.nooelec.pushtuner.driver.Rtl2832Device;
import com.nooelec.pushtuner.driver.SdrSource;
import com.nooelec.pushtuner.dsp.FastFft;
import com.nooelec.pushtuner.dsp.SdrDemodulator;
import com.nooelec.pushtuner.model.DemodMode;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Coordinates the live SDR sample reader thread, DSP demodulator, 512-pt FFT spectrum,
 * Android AudioTrack playback, and push-button Auto-Seek scanning.
 */
public final class RadioEngine {

    public interface TelemetryListener {
        void onTelemetry(float signalDb, boolean squelchOpen, float[] spectrumDb,
                         int activeDirectSampling, boolean seeking, long currentFreqHz);
        void onSourceError(String message);
        void onSourceConnected(String sourceName);
    }

    private static final int USB_CHUNK_BYTES = 16_384; // 8192 IQ pairs (~8.53 ms at 960 kSPS)

    private final SdrDemodulator demodulator = new SdrDemodulator();
    private final FastFft fft = new FastFft(FastFft.DEFAULT_SIZE);
    private final AtomicBoolean running = new AtomicBoolean(false);

    private volatile SdrSource activeSource;
    private volatile TelemetryListener listener;
    private Thread workerThread;

    private volatile long currentFreqHz = 101_100_000L;
    private volatile DemodMode currentMode = DemodMode.WFM;
    private volatile boolean manualGain = false;
    private volatile int gainTenthDb = 297;
    private volatile int ppm = 0;
    private volatile Rtl2832Device.DirectSamplingPolicy directPolicy =
            Rtl2832Device.DirectSamplingPolicy.AUTO_Q_BELOW_24MHZ;
    private volatile boolean biasTee = false;

    // Auto-seek state
    private volatile boolean seeking = false;
    private volatile long seekStepHz = 200_000L;
    private volatile int seekDirection = 1;
    private volatile long seekMinHz = 87_500_000L;
    private volatile long seekMaxHz = 108_000_000L;
    private volatile int seekStepsRemaining = 0;

    public void setListener(TelemetryListener listener) {
        this.listener = listener;
    }

    public boolean isRunning() {
        return running.get();
    }

    public boolean isSeeking() {
        return seeking;
    }

    public long getCurrentFreqHz() {
        return currentFreqHz;
    }

    public DemodMode getCurrentMode() {
        return currentMode;
    }

    public float getSquelchDb() {
        return demodulator.getSquelchDb();
    }

    public boolean isMuted() {
        return demodulator.isMuted();
    }

    public synchronized void start(SdrSource source) {
        stop();
        this.activeSource = source;
        this.running.set(true);

        // Apply current RF configuration immediately
        source.setDirectSamplingPolicy(directPolicy);
        source.setPpmCorrection(ppm);
        source.setGainMode(manualGain);
        if (manualGain) {
            source.setGain(gainTenthDb);
        }
        source.setBiasTee(biasTee);
        source.setCenterFrequency(currentFreqHz);
        fft.resetSmoothing();

        TelemetryListener l = this.listener;
        if (l != null) {
            l.onSourceConnected(source.getSourceName());
        }

        workerThread = new Thread(this::runLoop, "NooelecSdrWorker");
        workerThread.start();
    }

    public synchronized void stop() {
        seeking = false;
        running.set(false);
        SdrSource src = activeSource;
        activeSource = null;
        if (src != null) {
            try { src.close(); } catch (Throwable ignored) {}
        }
        if (workerThread != null) {
            workerThread.interrupt();
            try {
                workerThread.join(600);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            workerThread = null;
        }
    }

    public void tune(long freqHz) {
        long clamped = Math.max(100_000L, Math.min(1_750_000_000L, freqHz));
        this.currentFreqHz = clamped;
        this.seeking = false;
        fft.resetSmoothing();
        SdrSource src = activeSource;
        if (src != null) {
            new Thread(() -> {
                try {
                    src.setCenterFrequency(clamped);
                } catch (Throwable ignored) {
                }
            }, "SdrTuneCmd").start();
        }
    }

    public void setMode(DemodMode mode) {
        this.currentMode = mode;
        demodulator.setMode(mode);
    }

    public void setSquelchDb(float db) {
        demodulator.setSquelchDb(db);
    }

    public void setMuted(boolean muted) {
        demodulator.setMuted(muted);
    }

    public void setVolume(float vol) {
        demodulator.setVolume(vol);
    }

    public void applyRfSettings(boolean manualGain, int gainTenthDb, int ppm,
                                Rtl2832Device.DirectSamplingPolicy policy, boolean biasTee) {
        this.manualGain = manualGain;
        this.gainTenthDb = gainTenthDb;
        this.ppm = ppm;
        this.directPolicy = policy;
        this.biasTee = biasTee;

        SdrSource src = activeSource;
        if (src != null) {
            new Thread(() -> {
                try {
                    src.setDirectSamplingPolicy(policy);
                    src.setPpmCorrection(ppm);
                    src.setGainMode(manualGain);
                    if (manualGain) {
                        src.setGain(gainTenthDb);
                    }
                    src.setBiasTee(biasTee);
                } catch (Throwable ignored) {
                }
            }, "SdrRfConfig").start();
        }
    }

    /** Starts stepping automatically up or down until a signal breaks squelch. */
    public void startSeek(int direction, long stepHz, long minHz, long maxHz) {
        this.seekDirection = direction >= 0 ? 1 : -1;
        this.seekStepHz = Math.max(1_000L, stepHz);
        this.seekMinHz = minHz;
        this.seekMaxHz = maxHz;
        this.seekStepsRemaining = 120;
        this.seeking = true;
    }

    public void stopSeek() {
        this.seeking = false;
    }

    private void runLoop() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        } catch (Throwable ignored) {
        }

        AudioTrack audioTrack = createAudioTrack();
        byte[] iqBuf = new byte[USB_CHUNK_BYTES];
        long lastTelemetryMs = 0L;
        long lastSeekStepMs = 0L;

        try {
            if (audioTrack != null) {
                audioTrack.play();
            }

            while (running.get()) {
                SdrSource src = activeSource;
                if (src == null) break;

                int nRead = src.readIq(iqBuf, iqBuf.length);
                if (nRead <= 0) {
                    if (running.get()) {
                        TelemetryListener l = listener;
                        if (l != null) {
                            l.onSourceError("RF stream ended (dongle unplugged or connection closed)");
                        }
                    }
                    break;
                }

                int audioSamples = demodulator.processIq(iqBuf, nRead);
                if (audioTrack != null && audioSamples > 0 && !seeking) {
                    audioTrack.write(demodulator.getPcmBuffer(), 0, audioSamples);
                }

                long now = System.currentTimeMillis();

                // Auto-seek state machine (dwells ~95 ms per channel so signal meter settles)
                if (seeking && (now - lastSeekStepMs) >= 95L) {
                    lastSeekStepMs = now;
                    float sigDb = demodulator.getSignalDb();
                    float threshold = Math.max(-75f, demodulator.getSquelchDb() + 3f);

                    if (seekStepsRemaining < 120 && sigDb >= threshold) {
                        seeking = false;
                    } else if (seekStepsRemaining <= 0) {
                        seeking = false;
                    } else {
                        seekStepsRemaining--;
                        long nextFreq = currentFreqHz + (seekDirection * seekStepHz);
                        if (nextFreq > seekMaxHz) nextFreq = seekMinHz;
                        if (nextFreq < seekMinHz) nextFreq = seekMaxHz;
                        currentFreqHz = nextFreq;
                        src.setCenterFrequency(nextFreq);
                        fft.resetSmoothing();
                    }
                }

                // Publish live spectrum + S-meter telemetry at ~25 fps
                if ((now - lastTelemetryMs) >= 40L) {
                    lastTelemetryMs = now;
                    float[] spectrum = fft.computeSpectrumDb(iqBuf, 0, nRead, SdrDemodulator.IQ_LUT);
                    TelemetryListener l = listener;
                    if (l != null) {
                        l.onTelemetry(
                                demodulator.getSignalDb(),
                                demodulator.isSquelchOpen(),
                                spectrum,
                                src.getActiveDirectSampling(),
                                seeking,
                                currentFreqHz
                        );
                    }
                }
            }
        } catch (Throwable t) {
            if (running.get()) {
                TelemetryListener l = listener;
                if (l != null) {
                    l.onSourceError("SDR error: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
                }
            }
        } finally {
            if (audioTrack != null) {
                try {
                    audioTrack.pause();
                    audioTrack.flush();
                    audioTrack.release();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static AudioTrack createAudioTrack() {
        try {
            int minBuf = AudioTrack.getMinBufferSize(
                    SdrDemodulator.AUDIO_SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            int bufBytes = Math.max(minBuf * 2, 8192);
            return new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SdrDemodulator.AUDIO_SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                    .setBufferSizeInBytes(bufBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
        } catch (Throwable t) {
            return null;
        }
    }
}
