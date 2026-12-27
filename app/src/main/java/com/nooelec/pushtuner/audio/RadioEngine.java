package com.nooelec.pushtuner.audio;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Process;

import com.nooelec.pushtuner.decoders.AprsDecoder;
import com.nooelec.pushtuner.decoders.AptDecoder;
import com.nooelec.pushtuner.decoders.DecodedTextMessage;
import com.nooelec.pushtuner.decoders.LrptConstellationMonitor;
import com.nooelec.pushtuner.decoders.MorseDecoder;
import com.nooelec.pushtuner.decoders.PocsagDecoder;
import com.nooelec.pushtuner.decoders.RdsDecoder;
import com.nooelec.pushtuner.decoders.SstvDecoder;
import com.nooelec.pushtuner.decoders.UtilityMeterDecoder;
import com.nooelec.pushtuner.decoders.WefaxDecoder;
import com.nooelec.pushtuner.driver.Rtl2832Device;
import com.nooelec.pushtuner.driver.SdrSource;
import com.nooelec.pushtuner.dsp.FastFft;
import com.nooelec.pushtuner.dsp.SdrDemodulator;
import com.nooelec.pushtuner.model.DemodMode;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Coordinates the live SDR reader thread, multi-mode audio DSP, 512-pt FFT spectrum,
 * real-time Text decoders (RDS, APRS, POCSAG, CW), Imagery decoders (SSTV, Meteor LRPT, WEFAX, APT),
 * satellite baseband IQ recording, and the 900 MHz Utility Meter ERT SCM broadcast finder.
 */
public final class RadioEngine {

    public enum TextDecoderMode {
        AUTO("AUTO"),
        RDS("FM RDS"),
        APRS("APRS"),
        POCSAG("POCSAG"),
        CW("MORSE CW");

        public final String label;
        TextDecoderMode(String label) { this.label = label; }
    }

    public enum ImageDecoderMode {
        SSTV("SAT SSTV"),
        LRPT("METEOR LRPT"),
        WEFAX("HF WEFAX"),
        WATERFALL("WATERFALL");

        public final String label;
        ImageDecoderMode(String label) { this.label = label; }
    }

    public interface TelemetryListener {
        void onTelemetry(float signalDb, boolean squelchOpen, float[] spectrumDb,
                         int activeDirectSampling, boolean seeking, long currentFreqHz);
        void onSourceError(String message);
        void onSourceConnected(String sourceName);
        void onRdsUpdate(String piHex, String stationName, String radioText, String ptyName);
        void onDecodedText(DecodedTextMessage msg);
        void onImageUpdate(int[] pixels, int width, int height, int currentLine, String modeLabel);
        void onConstellation(float[] iPts, float[] qPts, int count, float snrDb, boolean locked);
        void onMeterReading(UtilityMeterDecoder.MeterReading reading);
    }

    private static final int USB_CHUNK_BYTES = 16_384; // 8192 IQ pairs (~8.53 ms at 960 kSPS)

    private final SdrDemodulator demodulator = new SdrDemodulator();
    private final FastFft fft = new FastFft(FastFft.DEFAULT_SIZE);
    private final RdsDecoder rdsDecoder = new RdsDecoder();
    private final AprsDecoder aprsDecoder = new AprsDecoder();
    private final PocsagDecoder pocsagDecoder = new PocsagDecoder();
    private final MorseDecoder morseDecoder = new MorseDecoder();
    private final SstvDecoder sstvDecoder = new SstvDecoder();
    private final WefaxDecoder wefaxDecoder = new WefaxDecoder();
    private final AptDecoder aptDecoder = new AptDecoder();
    private final LrptConstellationMonitor lrptMonitor = new LrptConstellationMonitor();
    private final UtilityMeterDecoder meterDecoder = new UtilityMeterDecoder();
    private final IqRecorder iqRecorder = new IqRecorder();

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final StringBuilder morseAccum = new StringBuilder();

    private volatile SdrSource activeSource;
    private volatile TelemetryListener listener;
    private Thread workerThread;

    private volatile long currentFreqHz = 101_100_000L;
    private volatile DemodMode currentMode = DemodMode.WFM;
    private volatile TextDecoderMode textMode = TextDecoderMode.AUTO;
    private volatile ImageDecoderMode imageMode = ImageDecoderMode.SSTV;
    private volatile boolean meterScannerActive = false;
    private volatile boolean meterAutoHop = false;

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
    private int seekSettleBlocks = 0;
    private int seekHitStreak = 0;
    private boolean seekSteppedFirst = false;

    // 902-928 MHz ISM hopping channels (~900 kHz steps cover full band at 960 kSPS)
    private static final long[] METER_HOP_FREQS = {
            910_800_000L, 911_700_000L, 912_600_000L, 913_500_000L, 914_400_000L,
            915_300_000L, 916_200_000L, 917_100_000L, 918_000_000L, 918_900_000L,
            919_800_000L, 920_700_000L, 921_600_000L
    };
    private int meterHopIdx = 2;
    private long lastImageEmitMs = 0L;

    public RadioEngine() {
        wireDecoders();
    }

    private void wireDecoders() {
        rdsDecoder.setListener((piHex, ps, rt, pty) -> {
            TelemetryListener l = listener;
            if (l != null) {
                l.onRdsUpdate(piHex, ps, rt, pty);
                String body = rt.isEmpty() ? (ps + (pty.isEmpty() ? "" : " [" + pty + "]")) : rt;
                if (!body.trim().isEmpty()) {
                    l.onDecodedText(new DecodedTextMessage(
                            System.currentTimeMillis(), "RDS",
                            ps.isEmpty() ? ("PI:" + piHex) : ps, body, currentFreqHz));
                }
            }
        });

        aprsDecoder.setListener((src, dest, path, info) -> {
            TelemetryListener l = listener;
            if (l != null) {
                String sender = src + " → " + dest + (path.isEmpty() ? "" : " (" + path + ")");
                l.onDecodedText(new DecodedTextMessage(
                        System.currentTimeMillis(), "APRS", sender, info, currentFreqHz));
            }
        });

        pocsagDecoder.setListener((baud, addr, func, text) -> {
            TelemetryListener l = listener;
            if (l != null) {
                l.onDecodedText(new DecodedTextMessage(
                        System.currentTimeMillis(), "POCSAG",
                        "RIC " + addr + " (" + baud + "b)", text, currentFreqHz));
            }
        });

        morseDecoder.setListener(ch -> {
            synchronized (morseAccum) {
                morseAccum.append(ch);
                if (morseAccum.length() >= 18 || (ch.equals(" ") && morseAccum.length() >= 5)) {
                    String msg = morseAccum.toString().trim();
                    morseAccum.setLength(0);
                    TelemetryListener l = listener;
                    if (l != null && !msg.isEmpty()) {
                        l.onDecodedText(new DecodedTextMessage(
                                System.currentTimeMillis(), "CW", "MORSE", msg, currentFreqHz));
                    }
                }
            }
        });

        sstvDecoder.setListener((pixels, w, h, line, modeName) -> emitImageThrottled(pixels, w, h, line, "SSTV • " + modeName));
        wefaxDecoder.setListener((pixels, w, h, line) -> emitImageThrottled(pixels, w, h, line, "HF WEFAX 120 LPM"));
        aptDecoder.setListener((pixels, w, h, line) -> emitImageThrottled(pixels, w, h, line, "WX APT 2400Hz"));

        lrptMonitor.setListener((iPts, qPts, count, snrDb, locked) -> {
            long now = System.currentTimeMillis();
            if (now - lastImageEmitMs >= 80L) {
                lastImageEmitMs = now;
                TelemetryListener l = listener;
                if (l != null) {
                    l.onConstellation(iPts, qPts, count, snrDb, locked);
                }
            }
        });

        meterDecoder.setListener(reading -> {
            TelemetryListener l = listener;
            if (l != null) {
                l.onMeterReading(reading);
            }
        });

        // Connect baseband DSP taps directly to RDS and POCSAG decoders
        demodulator.setWfmBasebandTap(sample -> {
            if (textMode == TextDecoderMode.AUTO || textMode == TextDecoderMode.RDS) {
                rdsDecoder.processBasebandSample(sample);
            }
        });

        demodulator.setNfmDiscrimTap(sample -> {
            if (textMode == TextDecoderMode.POCSAG || textMode == TextDecoderMode.AUTO) {
                pocsagDecoder.processDiscrimSample(sample);
            }
        });
    }

    public void setLrptSymbolRate(double symRate) {
        lrptMonitor.setSymbolRate(symRate);
    }

    public boolean isRecordingIq() {
        return iqRecorder.isRecording();
    }

    public String startIqRecording(Context ctx) throws IOException {
        return iqRecorder.start(ctx, currentFreqHz, Rtl2832Device.DEFAULT_SAMPLE_RATE);
    }

    public String stopIqRecording() {
        return iqRecorder.stop();
    }

    public long getRecordedBytes() {
        return iqRecorder.getBytesWritten();
    }

    public long getRecordedSeconds() {
        return iqRecorder.getElapsedSeconds();
    }

    private void emitImageThrottled(int[] pixels, int w, int h, int line, String label) {
        long now = System.currentTimeMillis();
        if (now - lastImageEmitMs >= 160L || line == 1 || line >= h) {
            lastImageEmitMs = now;
            TelemetryListener l = listener;
            if (l != null) {
                l.onImageUpdate(pixels.clone(), w, h, line, label);
            }
        }
    }

    public void setListener(TelemetryListener listener) { this.listener = listener; }
    public boolean isRunning() { return running.get(); }
    public boolean isSeeking() { return seeking; }
    public long getCurrentFreqHz() { return currentFreqHz; }
    public DemodMode getCurrentMode() { return currentMode; }
    public float getSquelchDb() { return demodulator.getSquelchDb(); }
    public boolean isMuted() { return demodulator.isMuted(); }
    public TextDecoderMode getTextMode() { return textMode; }
    public ImageDecoderMode getImageMode() { return imageMode; }
    public boolean isMeterAutoHop() { return meterAutoHop; }

    public void setTextDecoderMode(TextDecoderMode mode) {
        this.textMode = mode;
        rdsDecoder.reset();
        aprsDecoder.reset();
        pocsagDecoder.reset();
        morseDecoder.reset();
    }

    public void setImageDecoderMode(ImageDecoderMode mode) {
        this.imageMode = mode;
    }

    public void setSstvManualMode(SstvDecoder.Mode sstvMode, boolean autoVis) {
        sstvDecoder.setManualMode(sstvMode, autoVis);
    }

    public void resetActiveImage() {
        sstvDecoder.reset();
        wefaxDecoder.reset();
        aptDecoder.reset();
    }

    public void nudgeWefaxPhase(int deltaSamples) {
        wefaxDecoder.nudgePhase(deltaSamples);
    }

    public void setMeterScannerActive(boolean active, boolean autoHop) {
        this.meterScannerActive = active;
        this.meterAutoHop = autoHop;
        if (!active) {
            this.meterAutoHop = false;
        }
    }

    public synchronized void start(SdrSource source) {
        stop();
        this.activeSource = source;
        this.running.set(true);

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
        meterAutoHop = false;
        iqRecorder.stop();
        running.set(false);
        SdrSource src = activeSource;
        activeSource = null;
        if (src != null) {
            try { src.close(); } catch (Throwable ignored) {}
        }
        if (workerThread != null) {
            workerThread.interrupt();
            try {
                workerThread.join(450);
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
        rdsDecoder.reset();
        SdrSource src = activeSource;
        if (src != null) {
            new Thread(() -> {
                try { src.setCenterFrequency(clamped); } catch (Throwable ignored) {}
            }, "SdrTuneCmd").start();
        }
    }

    public void setMode(DemodMode mode) {
        this.currentMode = mode;
        demodulator.setMode(mode);
    }

    public void setSquelchDb(float db) { demodulator.setSquelchDb(db); }
    public void setMuted(boolean muted) { demodulator.setMuted(muted); }
    public void setVolume(float vol) { demodulator.setVolume(vol); }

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
                    if (manualGain) src.setGain(gainTenthDb);
                    src.setBiasTee(biasTee);
                } catch (Throwable ignored) {}
            }, "SdrRfConfig").start();
        }
    }

    public void startSeek(int direction, long stepHz, long minHz, long maxHz) {
        this.meterAutoHop = false;
        this.seekDirection = direction >= 0 ? 1 : -1;
        this.seekStepHz = Math.max(1_000L, stepHz);
        this.seekMinHz = minHz;
        this.seekMaxHz = maxHz;
        this.seekStepsRemaining = 160;
        this.seekSettleBlocks = 0;
        this.seekHitStreak = 0;
        this.seekSteppedFirst = false;
        this.seeking = true;
    }

    public void stopSeek() {
        this.seeking = false;
    }

    private void runLoop() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        } catch (Throwable ignored) {}

        AudioTrack audioTrack = createAudioTrack();
        byte[] iqBuf = new byte[USB_CHUNK_BYTES];
        long lastTelemetryMs = 0L;
        long lastMeterHopMs = 0L;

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

                // 0. Satellite Raw Baseband I/Q Recording (for SatDump Meteor LRPT passes)
                if (iqRecorder.isRecording()) {
                    iqRecorder.writeChunk(iqBuf, nRead);
                }

                // 1. Utility Meter ERT SCM OOK & Meteor-M LRPT QPSK Monitor on raw 960 kSPS I/Q
                long cf = currentFreqHz;
                if (meterScannerActive || (cf >= 900_000_000L && cf <= 930_000_000L)) {
                    meterDecoder.processIq(iqBuf, nRead, cf);
                }
                if (imageMode == ImageDecoderMode.LRPT && !seeking) {
                    lrptMonitor.processIq(iqBuf, nRead);
                }

                // 2. Audio DSP demodulation (960 kSPS -> 48 kHz PCM; also drives RDS & POCSAG baseband taps)
                int audioSamples = demodulator.processIq(iqBuf, nRead);
                short[] pcm = demodulator.getPcmBuffer();

                if (audioTrack != null && audioSamples > 0 && !seeking && !meterAutoHop && imageMode != ImageDecoderMode.LRPT) {
                    audioTrack.write(pcm, 0, audioSamples);
                }

                // 3. Audio-rate Text Decoders (APRS Bell 202 & Morse CW)
                if (audioSamples > 0 && !seeking && !meterAutoHop) {
                    TextDecoderMode tm = this.textMode;
                    if (tm == TextDecoderMode.APRS || (tm == TextDecoderMode.AUTO && currentMode == DemodMode.NFM)) {
                        aprsDecoder.processAudioSamples(pcm, audioSamples);
                    }
                    if (tm == TextDecoderMode.CW) {
                        morseDecoder.processAudioSamples(pcm, audioSamples);
                    }

                    // 4. Audio-rate Imagery Decoders (SSTV, HF WEFAX)
                    ImageDecoderMode im = this.imageMode;
                    if (im == ImageDecoderMode.SSTV) {
                        sstvDecoder.processAudioSamples(pcm, audioSamples);
                    } else if (im == ImageDecoderMode.WEFAX) {
                        wefaxDecoder.processAudioSamples(pcm, audioSamples);
                    }
                }

                long now = System.currentTimeMillis();

                // 5. Utility Meter Auto-Hopper across 902-928 MHz ISM band (dwells 1.4s per 900 kHz slice)
                if (meterAutoHop && (now - lastMeterHopMs) >= 1400L) {
                    lastMeterHopMs = now;
                    meterHopIdx = (meterHopIdx + 1) % METER_HOP_FREQS.length;
                    long nextMeterFreq = METER_HOP_FREQS[meterHopIdx];
                    currentFreqHz = nextMeterFreq;
                    src.setCenterFrequency(nextMeterFreq);
                    fft.resetSmoothing();
                }

                // 6. Auto-Seek state machine with FFT Noise-Floor SNR rejection (prevents stopping on static!)
                if (seeking) {
                    if (!seekSteppedFirst) {
                        // Immediately step off the current station before testing signals
                        seekSteppedFirst = true;
                        advanceSeekFrequency(src);
                    } else {
                        seekSettleBlocks++;
                        // Discard first 4 USB buffers (~34 ms) after retune so PLL + USB FIFO flush cleanly
                        if (seekSettleBlocks >= 5) {
                            float[] seekSpec = fft.computeSpectrumDb(iqBuf, 0, nRead, SdrDemodulator.IQ_LUT);
                            int halfChanBins = (currentMode == DemodMode.WFM) ? 28 : 5;
                            float snrDb = FastFft.computeCenterSnrDb(seekSpec, halfChanBins);
                            float sigDb = demodulator.getSignalDb();
                            float minSnrDb = (currentMode == DemodMode.WFM) ? 10.5f : 11.5f;
                            float squelchFloor = (demodulator.getSquelchDb() <= -98f)
                                    ? -80f : (demodulator.getSquelchDb() + 3.0f);

                            boolean strongRealSignal = (snrDb >= minSnrDb) && (sigDb >= squelchFloor);
                            if (strongRealSignal) {
                                seekHitStreak++;
                                if (seekHitStreak >= 3) {
                                    // Confirmed real carrier across 3 consecutive settled blocks (~25 ms)!
                                    seeking = false;
                                }
                            } else if (seekSettleBlocks >= 9) {
                                // Empty static -> move immediately to next channel
                                if (seekStepsRemaining <= 0) {
                                    seeking = false;
                                } else {
                                    advanceSeekFrequency(src);
                                }
                            }
                        }
                    }
                }

                // 7. Live Spectrum & S-Meter Telemetry (~25 fps)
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
                                seeking || meterAutoHop,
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
                } catch (Throwable ignored) {}
            }
        }
    }

    private void advanceSeekFrequency(SdrSource src) {
        seekStepsRemaining--;
        seekSettleBlocks = 0;
        seekHitStreak = 0;
        long nextFreq = currentFreqHz + (seekDirection * seekStepHz);
        if (nextFreq > seekMaxHz) nextFreq = seekMinHz;
        if (nextFreq < seekMinHz) nextFreq = seekMaxHz;
        currentFreqHz = nextFreq;
        demodulator.resetSignalMeter();
        fft.resetSmoothing();
        src.setCenterFrequency(nextFreq);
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
