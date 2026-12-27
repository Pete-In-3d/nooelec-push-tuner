package com.nooelec.pushtuner.audio;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Records raw unsigned-8-bit RTL-SDR baseband I/Q (.raw) files into Downloads/NooelecTuner/
 * using Android Scoped Storage (no runtime permissions required on Android 10-15).
 *
 * Recorded files use standard SatDump / SDR# naming (<prefix>_<freqHz>Hz_<rate>sps_<ts>.raw)
 * so you can capture a 137.9/137.1 MHz Meteor-M2-3/M2-4 weather satellite pass outdoors on
 * your S25 Ultra and decode full-resolution color satellite imagery directly in SatDump.
 */
public final class IqRecorder {
    private final Object lock = new Object();
    private OutputStream out;
    private ContentResolver resolver;
    private Uri activeUri;
    private String activeFilename;
    private long bytesWritten = 0L;
    private long startMs = 0L;

    public boolean isRecording() {
        synchronized (lock) {
            return out != null;
        }
    }

    public String getActiveFilename() {
        return activeFilename;
    }

    public long getBytesWritten() {
        return bytesWritten;
    }

    public long getElapsedSeconds() {
        return startMs > 0L ? (System.currentTimeMillis() - startMs) / 1000L : 0L;
    }

    public String start(Context ctx, long freqHz, int sampleRate) throws IOException {
        synchronized (lock) {
            stop();
            String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            String filename = String.format(Locale.US, "sat_%dHz_%dsps_%s.raw", freqHz, sampleRate, ts);

            ContentResolver cr = ctx.getContentResolver();
            Uri uri;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, filename);
                cv.put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream");
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/NooelecTuner");
                cv.put(MediaStore.Downloads.IS_PENDING, 1);
                uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            } else {
                throw new IOException("Requires Android 10+");
            }
            if (uri == null) {
                throw new IOException("Could not create recording file in Downloads/NooelecTuner");
            }
            OutputStream rawOut = cr.openOutputStream(uri);
            if (rawOut == null) {
                cr.delete(uri, null, null);
                throw new IOException("Could not open output stream for IQ recording");
            }

            this.resolver = cr;
            this.activeUri = uri;
            this.activeFilename = filename;
            this.out = new BufferedOutputStream(rawOut, 65_536);
            this.bytesWritten = 0L;
            this.startMs = System.currentTimeMillis();
            return filename;
        }
    }

    public void writeChunk(byte[] iqBytes, int length) {
        synchronized (lock) {
            if (out == null || length <= 0) return;
            try {
                out.write(iqBytes, 0, length);
                bytesWritten += length;
            } catch (IOException e) {
                stop();
            }
        }
    }

    public String stop() {
        synchronized (lock) {
            String finishedName = activeFilename;
            if (out != null) {
                try { out.flush(); } catch (Throwable ignored) {}
                try { out.close(); } catch (Throwable ignored) {}
                out = null;
            }
            if (resolver != null && activeUri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.Downloads.IS_PENDING, 0);
                    resolver.update(activeUri, done, null, null);
                } catch (Throwable ignored) {}
            }
            resolver = null;
            activeUri = null;
            activeFilename = null;
            startMs = 0L;
            return finishedName;
        }
    }
}
