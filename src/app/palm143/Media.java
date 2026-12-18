package app.palm143;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.Surface;
import android.view.WindowManager;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Internal-audio capture, microphone capture and screen recording with
 * fixed-length segment queues.
 *
 * <p>One MediaProjection consent is reused for every capture/record session
 * until it is released ({@code audio.release}) or the system stops it, at
 * which point the next request asks for consent again through
 * {@link ConsentActivity}. The projection object itself is what gets reused:
 * on Android 14+ a consent intent can mint a projection only once, while the
 * resulting object can back repeated playback-capture configs and (one at a
 * time) virtual displays.
 *
 * <p>Segment files live in {@code context.getFilesDir()/segments} and are
 * deleted as soon as the caller takes them via {@code *.next}.
 *
 * <p>Call {@link #init(Context)} once (any context; the application context
 * is kept) before {@link #handle(String, JSONObject)}, or use the overload
 * that takes a context. One-shot captures and the consent wait block the
 * calling thread, so dispatch from a worker thread.
 */
public final class Media {

    private Media() {
    }

    // ------------------------------------------------------------------ setup

    private static volatile Context appContext;
    private static final AtomicBoolean staleCleaned = new AtomicBoolean(false);

    public static void init(Context context) {
        if (context == null) {
            return;
        }
        appContext = context.getApplicationContext();
        if (staleCleaned.compareAndSet(false, true)) {
            // Segment queues are in-memory; files left by a dead process can
            // never be handed out again, so do not let them accumulate.
            File dir = segmentsDir();
            File[] files = dir == null ? null : dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    String n = f.getName();
                    if (n.startsWith("audio-") || n.startsWith("screen-")) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }
            }
        }
    }

    private static File segmentsDir() {
        Context ctx = appContext;
        if (ctx == null) {
            return null;
        }
        File dir = new File(ctx.getFilesDir(), "segments");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    // --------------------------------------------------------------- dispatch

    public static JSONObject handle(Context context, String tool, JSONObject args) {
        init(context);
        return handle(tool, args);
    }

    public static JSONObject handle(String tool, JSONObject args) {
        if (args == null) {
            args = new JSONObject();
        }
        try {
            if (appContext == null) {
                return error("Media.init(context) not called yet");
            }
            switch (tool == null ? "" : tool) {
                case "audio.capture":
                    return captureOnce(args, false);
                case "audio.mic":
                    return captureOnce(args, true);
                case "audio.start":
                    return audioStart(args);
                case "audio.next":
                    return nextSegment(audioQueue, AUDIO_QUEUE_LOCK, "wav_base64");
                case "audio.stop":
                    return audioStop();
                case "audio.status":
                    return audioStatus();
                case "audio.release":
                case "screen.release":
                    return releaseProjection();
                case "screen.start":
                    return screenStart(args);
                case "screen.next":
                    return nextSegment(screenQueue, SCREEN_QUEUE_LOCK, "mp4_base64");
                case "screen.stop":
                    return screenStop();
                case "screen.status":
                    return screenStatus();
                default:
                    return error("unknown media tool: " + tool);
            }
        } catch (Exception e) {
            return error(tool + " failed: " + e);
        }
    }

    private static JSONObject error(String message) {
        JSONObject out = new JSONObject();
        try {
            out.put("ok", false);
            out.put("error", message);
        } catch (Exception ignored) {
        }
        return out;
    }

    private static JSONObject ok() throws Exception {
        JSONObject out = new JSONObject();
        out.put("ok", true);
        return out;
    }

    private static boolean hasRecordAudio() {
        Context ctx = appContext;
        return ctx != null
                && ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    private static JSONObject noPermission() {
        return error("RECORD_AUDIO permission not granted");
    }

    // ------------------------------------------------- projection consent reuse

    private static final Object CONSENT_LOCK = new Object();
    private static volatile MediaProjection projection;
    private static volatile int consentResultCode;
    private static volatile Intent consentData;
    private static volatile boolean projectionLost;
    private static volatile String lastConsentError;

    /** Called by ConsentActivity when the user grants consent. */
    static void onConsentResult(int resultCode, Intent data, Context context) {
        init(context);
        MediaProjectionManager manager = (MediaProjectionManager)
                appContext.getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        if (manager == null) {
            onConsentDenied("MediaProjectionManager unavailable");
            return;
        }
        MediaProjection created;
        try {
            created = manager.getMediaProjection(resultCode, data);
        } catch (Exception e) {
            // Token already spent or otherwise invalid: forget it so the
            // next request runs a fresh consent round.
            consentResultCode = 0;
            consentData = null;
            projection = null;
            lastConsentError = "getMediaProjection failed: " + e.getMessage();
            return;
        }
        if (created == null) {
            onConsentDenied("getMediaProjection returned null");
            return;
        }
        MediaProjection old = projection;
        consentResultCode = resultCode;
        consentData = data;
        projectionLost = false;
        lastConsentError = null;
        projection = created;
        // Required before createVirtualDisplay on Android 14+.
        created.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                if (projection == created) {
                    projection = null;
                    consentData = null;
                    consentResultCode = 0;
                    projectionLost = true;
                    // Sessions backed by this projection are dead; wind
                    // them down off the callback thread.
                    new Thread(() -> {
                        audioStopInternal();
                        screenStopInternal();
                    }, "palm-media-projection-lost").start();
                }
            }
        }, new Handler(Looper.getMainLooper()));
        if (old != null && old != created) {
            try {
                old.stop();
            } catch (Exception ignored) {
            }
        }
    }

    static void onConsentDenied(String reason) {
        lastConsentError = reason;
    }

    /**
     * Return a live projection, running one consent round if none is held.
     * Returns null and sets {@link #lastConsentError} on denial/timeout.
     */
    private static MediaProjection ensureProjection() {
        MediaProjection current = projection;
        if (current != null && !projectionLost) {
            return current;
        }
        synchronized (CONSENT_LOCK) {
            current = projection;
            if (current != null && !projectionLost) {
                return current;
            }
            projection = null;
            projectionLost = false;
            lastConsentError = null;
            java.util.concurrent.CountDownLatch latch = ConsentActivity.arm();
            Intent intent = new Intent(appContext, ConsentActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            try {
                appContext.startActivity(intent);
            } catch (Exception e) {
                lastConsentError = "cannot launch consent activity: " + e.getMessage();
                return null;
            }
            boolean done;
            try {
                done = latch.await(90, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                lastConsentError = "interrupted waiting for consent";
                return null;
            }
            if (!done) {
                lastConsentError = "timed out waiting for screen capture consent";
                return null;
            }
            current = projection;
            if (current == null && lastConsentError == null) {
                lastConsentError = "screen capture consent denied";
            }
            return current;
        }
    }

    /** Forget a projection that turned out to be dead, forcing re-consent. */
    private static void invalidateProjection(MediaProjection dead) {
        if (projection == dead) {
            projection = null;
            consentData = null;
            consentResultCode = 0;
            projectionLost = true;
        }
        if (dead != null) {
            try {
                dead.stop();
            } catch (Exception ignored) {
            }
        }
    }

    private static JSONObject releaseProjection() throws Exception {
        audioStopInternal();
        screenStopInternal();
        MediaProjection current = projection;
        projection = null;
        consentData = null;
        consentResultCode = 0;
        projectionLost = false;
        if (current != null) {
            try {
                current.stop();
            } catch (Exception ignored) {
            }
        }
        JSONObject out = ok();
        out.put("released", current != null);
        return out;
    }

    // ------------------------------------------------------------ WAV helpers

    private static final int SAMPLE_RATE = 16000;
    private static final int BYTES_PER_FRAME = 2; // mono PCM16
    /** Peak amplitude at or below this counts as silence. */
    private static final int SILENT_PEAK = 8;

    private static byte[] wavHeader(long dataBytes) {
        ByteBuffer b = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        b.put(new byte[]{'R', 'I', 'F', 'F'});
        b.putInt((int) (36 + dataBytes));
        b.put(new byte[]{'W', 'A', 'V', 'E'});
        b.put(new byte[]{'f', 'm', 't', ' '});
        b.putInt(16);                       // fmt chunk size
        b.putShort((short) 1);              // PCM
        b.putShort((short) 1);              // mono
        b.putInt(SAMPLE_RATE);
        b.putInt(SAMPLE_RATE * BYTES_PER_FRAME);
        b.putShort((short) BYTES_PER_FRAME);
        b.putShort((short) 16);             // bits per sample
        b.put(new byte[]{'d', 'a', 't', 'a'});
        b.putInt((int) dataBytes);
        return b.array();
    }

    private static int peakOf(byte[] pcm, int length) {
        int peak = 0;
        for (int i = 0; i + 1 < length; i += 2) {
            int sample = (pcm[i] & 0xFF) | (pcm[i + 1] << 8);
            int abs = sample < 0 ? -sample : sample;
            if (abs > peak) {
                peak = abs;
            }
        }
        return peak;
    }

    private static AudioFormat pcmFormat() {
        return new AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build();
    }

    private static int recordBufferBytes() {
        int min = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        return Math.max(min, SAMPLE_RATE * BYTES_PER_FRAME); // at least 1s
    }

    /** Playback-capture record, or null if it cannot be initialised. */
    private static AudioRecord newPlaybackRecord(MediaProjection proj) {
        if (Build.VERSION.SDK_INT < 29 || proj == null) {
            return null;
        }
        try {
            AudioPlaybackCaptureConfiguration config =
                    new AudioPlaybackCaptureConfiguration.Builder(proj)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                            .build();
            AudioRecord record = new AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(config)
                    .setAudioFormat(pcmFormat())
                    .setBufferSizeInBytes(recordBufferBytes())
                    .build();
            if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                record.release();
                return null;
            }
            return record;
        } catch (Exception e) {
            return null;
        }
    }

    private static AudioRecord newMicRecord() {
        try {
            AudioRecord record = new AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(pcmFormat())
                    .setBufferSizeInBytes(recordBufferBytes())
                    .build();
            if (record.getState() != AudioRecord.STATE_INITIALIZED) {
                record.release();
                return null;
            }
            return record;
        } catch (Exception e) {
            return null;
        }
    }

    // -------------------------------------------------------- one-shot capture

    private static final AtomicBoolean oneShotBusy = new AtomicBoolean(false);

    private static JSONObject captureOnce(JSONObject args, boolean mic) throws Exception {
        if (!hasRecordAudio()) {
            return noPermission();
        }
        double seconds = args.optDouble("seconds", 5);
        if (seconds <= 0) {
            return error("seconds must be > 0");
        }
        seconds = Math.min(seconds, 30);
        if (!mic && audioRunning) {
            return error("background audio recording is running; use audio.next");
        }
        if (!oneShotBusy.compareAndSet(false, true)) {
            return error("another one-shot audio capture is running");
        }
        try {
            AudioRecord record = null;
            if (mic) {
                record = newMicRecord();
                if (record == null) {
                    return error("microphone could not be initialised");
                }
            } else {
                if (Build.VERSION.SDK_INT < 29) {
                    return error("audio playback capture needs Android 10+");
                }
                // One retry with fresh consent if the reused projection
                // turned out to be dead.
                for (int attempt = 0; attempt < 2 && record == null; attempt++) {
                    MediaProjection proj = ensureProjection();
                    if (proj == null) {
                        return error(lastConsentError);
                    }
                    record = newPlaybackRecord(proj);
                    if (record == null) {
                        invalidateProjection(proj);
                    }
                }
                if (record == null) {
                    return error("audio playback capture could not be initialised");
                }
            }
            try {
                return recordToWav(record, seconds);
            } finally {
                try {
                    record.stop();
                } catch (Exception ignored) {
                }
                record.release();
            }
        } finally {
            oneShotBusy.set(false);
        }
    }

    private static JSONObject recordToWav(AudioRecord record, double seconds)
            throws Exception {
        long targetFrames = Math.round(seconds * SAMPLE_RATE);
        ByteArrayOutputStream pcm = new ByteArrayOutputStream(
                (int) Math.min(targetFrames * BYTES_PER_FRAME, 1 << 20));
        byte[] chunk = new byte[SAMPLE_RATE / 10 * BYTES_PER_FRAME]; // 100ms
        int peak = 0;
        long frames = 0;
        long deadline = System.currentTimeMillis()
                + (long) (seconds * 1000) + 5000;
        record.startRecording();
        if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
            return error("AudioRecord failed to start");
        }
        while (frames < targetFrames && System.currentTimeMillis() < deadline) {
            int want = (int) Math.min(chunk.length,
                    (targetFrames - frames) * BYTES_PER_FRAME);
            int read = record.read(chunk, 0, want);
            if (read < 0) {
                return error("AudioRecord read failed: " + read);
            }
            if (read == 0) {
                continue;
            }
            pcm.write(chunk, 0, read);
            peak = Math.max(peak, peakOf(chunk, read));
            frames += read / BYTES_PER_FRAME;
        }
        if (frames == 0) {
            return error("no audio frames captured");
        }
        byte[] pcmBytes = pcm.toByteArray();
        ByteArrayOutputStream wav = new ByteArrayOutputStream(pcmBytes.length + 44);
        wav.write(wavHeader(pcmBytes.length));
        wav.write(pcmBytes);
        JSONObject out = ok();
        out.put("wav_base64", Base64.encodeToString(wav.toByteArray(), Base64.NO_WRAP));
        out.put("seconds", frames / (double) SAMPLE_RATE);
        out.put("silent", peak <= SILENT_PEAK);
        out.put("peak", peak);
        out.put("sample_rate", SAMPLE_RATE);
        out.put("bytes", wav.size());
        return out;
    }

    // ----------------------------------------------------------- segment queue

    private static final class Segment {
        final File file;
        final long index;

        Segment(File file, long index) {
            this.file = file;
            this.index = index;
        }
    }

    private static final int AUDIO_QUEUE_MAX = 20;
    private static final int SCREEN_QUEUE_MAX = 12;
    private static final Object AUDIO_QUEUE_LOCK = new Object();
    private static final Object SCREEN_QUEUE_LOCK = new Object();
    private static final ArrayDeque<Segment> audioQueue = new ArrayDeque<>();
    private static final ArrayDeque<Segment> screenQueue = new ArrayDeque<>();
    private static long audioDropped;
    private static long screenDropped;

    /** Enqueue, deleting the oldest files when the queue is over capacity. */
    private static void enqueue(ArrayDeque<Segment> queue, Object lock,
                                Segment segment, int max, boolean audio) {
        synchronized (lock) {
            queue.addLast(segment);
            while (queue.size() > max) {
                Segment old = queue.pollFirst();
                if (old != null) {
                    //noinspection ResultOfMethodCallIgnored
                    old.file.delete();
                    if (audio) {
                        audioDropped++;
                    } else {
                        screenDropped++;
                    }
                }
            }
        }
    }

    private static int queued(ArrayDeque<Segment> queue, Object lock) {
        synchronized (lock) {
            return queue.size();
        }
    }

    private static JSONObject nextSegment(ArrayDeque<Segment> queue, Object lock,
                                          String base64Key) throws Exception {
        Segment segment;
        synchronized (lock) {
            segment = queue.pollFirst();
        }
        if (segment == null) {
            JSONObject out = ok();
            out.put("empty", true);
            out.put("queued", 0);
            return out;
        }
        try {
            byte[] bytes = readAll(segment.file);
            JSONObject out = ok();
            out.put(base64Key, Base64.encodeToString(bytes, Base64.NO_WRAP));
            out.put("segment", segment.index);
            out.put("bytes", bytes.length);
            out.put("queued", queued(queue, lock));
            return out;
        } finally {
            // Taken segments are deleted whether or not encoding worked.
            //noinspection ResultOfMethodCallIgnored
            segment.file.delete();
        }
    }

    private static byte[] readAll(File file) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream(
                (int) Math.max(8192, file.length()));
        byte[] buf = new byte[64 * 1024];
        try (FileInputStream in = new FileInputStream(file)) {
            int read;
            while ((read = in.read(buf)) > 0) {
                out.write(buf, 0, read);
            }
        }
        return out.toByteArray();
    }

    private static File segmentFile(String prefix, long index, String ext) {
        return new File(segmentsDir(),
                prefix + "-" + index + "-" + System.currentTimeMillis() + ext);
    }

    // ------------------------------------------------- background audio capture

    private static final Object AUDIO_SESSION_LOCK = new Object();
    private static volatile boolean audioRunning;
    private static volatile boolean audioStopRequested;
    private static Thread audioThread;
    private static volatile int audioSegmentSeconds;
    private static volatile long audioStartedAt;
    private static volatile long audioProduced;
    private static volatile String audioLastError;
    private static long audioNextIndex = 1;
    private static volatile AudioRecord audioSessionRecord;

    private static JSONObject audioStart(JSONObject args) throws Exception {
        if (!hasRecordAudio()) {
            return noPermission();
        }
        if (Build.VERSION.SDK_INT < 29) {
            return error("audio playback capture needs Android 10+");
        }
        int segmentSeconds = clamp(args.optInt("segment_seconds", 10), 1, 120);
        synchronized (AUDIO_SESSION_LOCK) {
            if (audioRunning) {
                JSONObject out = ok();
                out.put("already_running", true);
                out.put("segment_seconds", audioSegmentSeconds);
                out.put("queued", queued(audioQueue, AUDIO_QUEUE_LOCK));
                return out;
            }
            if (oneShotBusy.get()) {
                return error("one-shot audio capture is running");
            }
            AudioRecord record = null;
            for (int attempt = 0; attempt < 2 && record == null; attempt++) {
                MediaProjection proj = ensureProjection();
                if (proj == null) {
                    return error(lastConsentError);
                }
                record = newPlaybackRecord(proj);
                if (record == null) {
                    invalidateProjection(proj);
                }
            }
            if (record == null) {
                return error("audio playback capture could not be initialised");
            }
            audioSegmentSeconds = segmentSeconds;
            audioStopRequested = false;
            audioLastError = null;
            audioStartedAt = System.currentTimeMillis();
            audioRunning = true;
            audioSessionRecord = record;
            final AudioRecord sessionRecord = record;
            audioThread = new Thread(
                    () -> runAudioSession(sessionRecord, segmentSeconds),
                    "palm-audio-capture");
            audioThread.start();
            JSONObject out = ok();
            out.put("running", true);
            out.put("segment_seconds", segmentSeconds);
            out.put("queued", queued(audioQueue, AUDIO_QUEUE_LOCK));
            return out;
        }
    }

    private static void runAudioSession(AudioRecord record, int segmentSeconds) {
        long segmentFrames = (long) segmentSeconds * SAMPLE_RATE;
        byte[] chunk = new byte[SAMPLE_RATE / 10 * BYTES_PER_FRAME]; // 100ms
        RandomAccessFile out = null;
        File file = null;
        long index = 0;
        long framesInSegment = 0;
        try {
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IllegalStateException("AudioRecord failed to start");
            }
            while (!audioStopRequested) {
                if (out == null) {
                    index = audioNextIndex++;
                    file = segmentFile("audio", index, ".wav");
                    out = new RandomAccessFile(file, "rw");
                    out.write(wavHeader(0)); // patched when the segment closes
                    framesInSegment = 0;
                }
                int read = record.read(chunk, 0, chunk.length);
                if (read < 0) {
                    if (audioStopRequested) {
                        break; // stop() unblocked the read
                    }
                    throw new IllegalStateException("AudioRecord read failed: " + read);
                }
                if (read == 0) {
                    continue;
                }
                out.write(chunk, 0, read);
                framesInSegment += read / BYTES_PER_FRAME;
                if (framesInSegment >= segmentFrames) {
                    closeAudioSegment(out, file, index, framesInSegment);
                    out = null;
                    file = null;
                }
            }
        } catch (Exception e) {
            audioLastError = String.valueOf(e.getMessage());
        } finally {
            try {
                record.stop();
            } catch (Exception ignored) {
            }
            record.release();
            if (out != null) {
                // Tail segment: whatever was captured since the last cut.
                closeAudioSegment(out, file, index, framesInSegment);
            }
            audioSessionRecord = null;
            audioRunning = false;
        }
    }

    private static void closeAudioSegment(RandomAccessFile out, File file,
                                          long index, long frames) {
        try {
            if (frames > 0) {
                out.seek(0);
                out.write(wavHeader(frames * BYTES_PER_FRAME));
            }
            out.close();
        } catch (Exception ignored) {
        }
        if (frames > 0 && file != null && file.length() > 44) {
            audioProduced++;
            enqueue(audioQueue, AUDIO_QUEUE_LOCK,
                    new Segment(file, index), AUDIO_QUEUE_MAX, true);
        } else if (file != null) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    /** Stop the session and wait for the tail segment to be queued. */
    private static void audioStopInternal() {
        Thread thread;
        synchronized (AUDIO_SESSION_LOCK) {
            if (!audioRunning) {
                return;
            }
            audioStopRequested = true;
            thread = audioThread;
        }
        // Unblock a read() that is waiting on silent playback capture so
        // the tail segment is queued promptly.
        AudioRecord record = audioSessionRecord;
        if (record != null) {
            try {
                record.stop();
            } catch (Exception ignored) {
            }
        }
        joinQuietly(thread, 5000);
    }

    private static JSONObject audioStop() throws Exception {
        boolean wasRunning = audioRunning;
        audioStopInternal();
        JSONObject out = ok();
        out.put("was_running", wasRunning);
        out.put("queued", queued(audioQueue, AUDIO_QUEUE_LOCK));
        out.put("segments_produced", audioProduced);
        if (audioLastError != null) {
            out.put("last_error", audioLastError);
        }
        return out;
    }

    private static JSONObject audioStatus() throws Exception {
        JSONObject out = ok();
        out.put("running", audioRunning);
        out.put("queued", queued(audioQueue, AUDIO_QUEUE_LOCK));
        out.put("segment_seconds", audioSegmentSeconds);
        out.put("segments_produced", audioProduced);
        out.put("segments_dropped", audioDropped);
        out.put("projection_ready", projection != null && !projectionLost);
        out.put("record_audio_granted", hasRecordAudio());
        if (audioRunning) {
            out.put("started_at", audioStartedAt);
        }
        if (audioLastError != null) {
            out.put("last_error", audioLastError);
        }
        return out;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static void joinQuietly(Thread thread, long millis) {
        if (thread == null || thread == Thread.currentThread()) {
            return;
        }
        try {
            thread.join(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------ background screen

    private static final Object SCREEN_SESSION_LOCK = new Object();
    private static volatile boolean screenRunning;
    private static volatile boolean screenStopRequested;
    private static Thread screenThread;
    private static volatile int screenSegmentSeconds;
    private static volatile int screenWidth;
    private static volatile int screenHeight;
    private static volatile int screenBitrate;
    private static volatile long screenStartedAt;
    private static volatile long screenProduced;
    private static volatile long screenFrames;
    private static volatile int screenRestarts;
    private static volatile String screenLastError;
    private static long screenNextIndex = 1;

    /** One encoder + virtual display pair feeding it. */
    private static final class ScreenSource {
        MediaCodec codec;
        Surface surface;
        VirtualDisplay display;
    }

    private static JSONObject screenStart(JSONObject args) throws Exception {
        int segmentSeconds = clamp(args.optInt("segment_seconds", 10), 1, 120);
        int maxDim = clamp(args.optInt("max_dim", 960), 240, 2560);
        int requestedBitrate = args.optInt("bitrate", 0);
        synchronized (SCREEN_SESSION_LOCK) {
            if (screenRunning) {
                JSONObject out = ok();
                out.put("already_running", true);
                out.put("segment_seconds", screenSegmentSeconds);
                out.put("width", screenWidth);
                out.put("height", screenHeight);
                out.put("queued", queued(screenQueue, SCREEN_QUEUE_LOCK));
                return out;
            }
            int[] size = captureSize(maxDim);
            int width = size[0];
            int height = size[1];
            int dpi = size[2];
            int bitrate = requestedBitrate > 0
                    ? clamp(requestedBitrate, 200_000, 20_000_000)
                    : clamp((int) ((long) width * height * 30 * 0.12),
                            800_000, 6_000_000);

            // Create the encoder/display up front so a dead reused
            // projection can be re-consented and retried once, and so
            // failures surface in this call instead of only in status.
            ScreenSource source = null;
            String failure = null;
            for (int attempt = 0; attempt < 2 && source == null; attempt++) {
                MediaProjection proj = ensureProjection();
                if (proj == null) {
                    return error(lastConsentError);
                }
                try {
                    source = newScreenSource(proj, width, height, dpi,
                            bitrate, segmentSeconds);
                } catch (Exception e) {
                    failure = String.valueOf(e.getMessage());
                    invalidateProjection(proj);
                }
            }
            if (source == null) {
                return error("screen capture could not start: " + failure);
            }

            screenSegmentSeconds = segmentSeconds;
            screenWidth = width;
            screenHeight = height;
            screenBitrate = bitrate;
            screenStopRequested = false;
            screenLastError = null;
            screenFrames = 0;
            screenRestarts = 0;
            screenStartedAt = System.currentTimeMillis();
            screenRunning = true;
            final ScreenSource sessionSource = source;
            screenThread = new Thread(
                    () -> runScreenSession(sessionSource, width, height, dpi,
                            bitrate, segmentSeconds),
                    "palm-screen-capture");
            screenThread.start();
            JSONObject out = ok();
            out.put("running", true);
            out.put("segment_seconds", segmentSeconds);
            out.put("width", width);
            out.put("height", height);
            out.put("bitrate", bitrate);
            out.put("queued", queued(screenQueue, SCREEN_QUEUE_LOCK));
            return out;
        }
    }

    /** Display size scaled so the long side is at most maxDim, even dims. */
    private static int[] captureSize(int maxDim) {
        int width;
        int height;
        int dpi;
        WindowManager wm = (WindowManager)
                appContext.getSystemService(Context.WINDOW_SERVICE);
        DisplayMetrics metrics = appContext.getResources().getDisplayMetrics();
        dpi = metrics.densityDpi;
        if (wm != null && Build.VERSION.SDK_INT >= 30) {
            Rect bounds = wm.getCurrentWindowMetrics().getBounds();
            width = bounds.width();
            height = bounds.height();
        } else {
            width = metrics.widthPixels;
            height = metrics.heightPixels;
        }
        if (width <= 0 || height <= 0) {
            width = 720;
            height = 1280;
        }
        int longest = Math.max(width, height);
        if (longest > maxDim) {
            double scale = maxDim / (double) longest;
            width = (int) Math.round(width * scale);
            height = (int) Math.round(height * scale);
        }
        width = Math.max(2, width & ~1);
        height = Math.max(2, height & ~1);
        return new int[]{width, height, dpi};
    }

    private static ScreenSource newScreenSource(MediaProjection proj, int width,
                                                int height, int dpi, int bitrate,
                                                int segmentSeconds) throws Exception {
        MediaFormat format = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, segmentSeconds);
        // Static screens must still produce frames so segments can be cut
        // on schedule: repeat the previous frame after 100ms of no input.
        format.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L);
        if (Build.VERSION.SDK_INT >= 29) {
            format.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
        }
        ScreenSource source = new ScreenSource();
        try {
            source.codec = MediaCodec.createEncoderByType(
                    MediaFormat.MIMETYPE_VIDEO_AVC);
            source.codec.configure(format, null, null,
                    MediaCodec.CONFIGURE_FLAG_ENCODE);
            source.surface = source.codec.createInputSurface();
            source.codec.start();
            source.display = proj.createVirtualDisplay("palm-screen",
                    width, height, dpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    source.surface, null, null);
            if (source.display == null) {
                throw new IllegalStateException("createVirtualDisplay returned null");
            }
            return source;
        } catch (Exception e) {
            releaseScreenSource(source);
            throw e;
        }
    }

    private static void releaseScreenSource(ScreenSource source) {
        if (source == null) {
            return;
        }
        if (source.display != null) {
            try {
                source.display.release();
            } catch (Exception ignored) {
            }
            source.display = null;
        }
        if (source.codec != null) {
            try {
                source.codec.stop();
            } catch (Exception ignored) {
            }
            try {
                source.codec.release();
            } catch (Exception ignored) {
            }
            source.codec = null;
        }
        if (source.surface != null) {
            try {
                source.surface.release();
            } catch (Exception ignored) {
            }
            source.surface = null;
        }
    }

    /**
     * Encoder loop. One encoder/display pair serves the whole session;
     * segments are cut by rotating the muxer at a keyframe. At each
     * segment boundary a sync frame is requested, and because the encoder
     * repeats the previous frame when the screen is static, that keyframe
     * arrives even with nothing moving. Wall-clock fallback: if no keyframe
     * shows up within 2.5s of the boundary, the encoder/display pair is
     * rebuilt to force a cut.
     */
    private static void runScreenSession(ScreenSource source, int width,
                                         int height, int dpi, int bitrate,
                                         int segmentSeconds) {
        long segmentMillis = segmentSeconds * 1000L;
        MediaFormat outputFormat = null;
        MediaMuxer muxer = null;
        int track = -1;
        File file = null;
        long index = 0;
        long segmentStartedAt = 0;
        long samplesInSegment = 0;
        long ptsBase = -1;
        long lastPts = -1;
        boolean cutPending = false;
        long cutDeadline = 0;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

        try {
            while (!screenStopRequested) {
                if (projectionLost || projection == null) {
                    throw new IllegalStateException("media projection lost");
                }
                int outIndex = source.codec.dequeueOutputBuffer(info, 50_000);
                if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    outputFormat = source.codec.getOutputFormat();
                    if (muxer == null) {
                        index = screenNextIndex++;
                        file = segmentFile("screen", index, ".mp4");
                        muxer = new MediaMuxer(file.getAbsolutePath(),
                                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                        track = muxer.addTrack(outputFormat);
                        muxer.start();
                        segmentStartedAt = System.currentTimeMillis();
                        samplesInSegment = 0;
                        ptsBase = -1;
                        lastPts = -1;
                    }
                } else if (outIndex >= 0) {
                    ByteBuffer buffer = source.codec.getOutputBuffer(outIndex);
                    boolean config = (info.flags
                            & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                    boolean keyFrame = (info.flags
                            & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
                    if (!config && info.size > 0 && buffer != null
                            && muxer != null && outputFormat != null) {
                        if (cutPending && keyFrame && samplesInSegment > 0) {
                            closeScreenSegment(muxer, file, index,
                                    samplesInSegment);
                            muxer = null;
                            index = screenNextIndex++;
                            file = segmentFile("screen", index, ".mp4");
                            muxer = new MediaMuxer(file.getAbsolutePath(),
                                    MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                            track = muxer.addTrack(outputFormat);
                            muxer.start();
                            segmentStartedAt = System.currentTimeMillis();
                            samplesInSegment = 0;
                            ptsBase = -1;
                            lastPts = -1;
                            cutPending = false;
                        }
                        if (ptsBase < 0) {
                            ptsBase = info.presentationTimeUs;
                        }
                        long pts = Math.max(0, info.presentationTimeUs - ptsBase);
                        if (samplesInSegment > 0 && pts <= lastPts) {
                            pts = lastPts + 33_333;
                        }
                        buffer.position(info.offset);
                        buffer.limit(info.offset + info.size);
                        info.presentationTimeUs = pts;
                        muxer.writeSampleData(track, buffer, info);
                        lastPts = pts;
                        samplesInSegment++;
                        screenFrames++;
                    }
                    source.codec.releaseOutputBuffer(outIndex, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        break;
                    }
                }

                long now = System.currentTimeMillis();
                if (muxer != null && !cutPending && segmentStartedAt > 0
                        && now - segmentStartedAt >= segmentMillis) {
                    cutPending = true;
                    cutDeadline = now + 2500;
                    Bundle params = new Bundle();
                    params.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                    try {
                        source.codec.setParameters(params);
                    } catch (Exception ignored) {
                    }
                } else if (cutPending && now > cutDeadline) {
                    // Wall-clock fallback: no keyframe arrived (encoder not
                    // repeating frames), so force the cut by rebuilding the
                    // encoder/display pair; the fresh encoder starts on a
                    // keyframe.
                    if (muxer != null) {
                        closeScreenSegment(muxer, file, index, samplesInSegment);
                        muxer = null;
                        file = null;
                        samplesInSegment = 0;
                    }
                    releaseScreenSource(source);
                    MediaProjection proj = projection;
                    if (proj == null || projectionLost) {
                        throw new IllegalStateException("media projection lost");
                    }
                    source = newScreenSource(proj, width, height, dpi,
                            bitrate, segmentSeconds);
                    outputFormat = null;
                    segmentStartedAt = 0;
                    cutPending = false;
                    screenRestarts++;
                } else if (screenFrames == 0
                        && now - screenStartedAt > 15_000 && screenRestarts == 0) {
                    // Nothing at all from the encoder: one rebuild attempt,
                    // then give up loudly instead of queueing empty files.
                    releaseScreenSource(source);
                    MediaProjection proj = projection;
                    if (proj == null || projectionLost) {
                        throw new IllegalStateException("media projection lost");
                    }
                    source = newScreenSource(proj, width, height, dpi,
                            bitrate, segmentSeconds);
                    outputFormat = null;
                    screenRestarts++;
                    screenStartedAt = now;
                } else if (screenFrames == 0
                        && now - screenStartedAt > 15_000) {
                    throw new IllegalStateException(
                            "encoder produced no frames");
                }
            }
        } catch (Exception e) {
            screenLastError = String.valueOf(e.getMessage());
        } finally {
            // Drain whatever the encoder still holds into the tail segment.
            if (source != null && source.codec != null && muxer != null) {
                try {
                    if (source.display != null) {
                        source.display.release();
                        source.display = null;
                    }
                    source.codec.signalEndOfInputStream();
                    long drainDeadline = System.currentTimeMillis() + 1500;
                    while (System.currentTimeMillis() < drainDeadline) {
                        int outIndex = source.codec
                                .dequeueOutputBuffer(info, 100_000);
                        if (outIndex < 0) {
                            continue;
                        }
                        ByteBuffer buffer = source.codec.getOutputBuffer(outIndex);
                        boolean config = (info.flags
                                & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                        if (!config && info.size > 0 && buffer != null) {
                            if (ptsBase < 0) {
                                ptsBase = info.presentationTimeUs;
                            }
                            long pts = Math.max(0,
                                    info.presentationTimeUs - ptsBase);
                            if (samplesInSegment > 0 && pts <= lastPts) {
                                pts = lastPts + 33_333;
                            }
                            buffer.position(info.offset);
                            buffer.limit(info.offset + info.size);
                            info.presentationTimeUs = pts;
                            muxer.writeSampleData(track, buffer, info);
                            lastPts = pts;
                            samplesInSegment++;
                            screenFrames++;
                        }
                        source.codec.releaseOutputBuffer(outIndex, false);
                        if ((info.flags
                                & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            break;
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            if (muxer != null) {
                closeScreenSegment(muxer, file, index, samplesInSegment);
            } else if (file != null) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
            releaseScreenSource(source);
            screenRunning = false;
        }
    }

    private static void closeScreenSegment(MediaMuxer muxer, File file,
                                           long index, long samples) {
        boolean stopped = false;
        try {
            if (samples > 0) {
                muxer.stop();
                stopped = true;
            }
        } catch (Exception ignored) {
        }
        try {
            muxer.release();
        } catch (Exception ignored) {
        }
        if (stopped && file != null && file.length() > 0) {
            screenProduced++;
            enqueue(screenQueue, SCREEN_QUEUE_LOCK,
                    new Segment(file, index), SCREEN_QUEUE_MAX, false);
        } else if (file != null) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private static void screenStopInternal() {
        Thread thread;
        synchronized (SCREEN_SESSION_LOCK) {
            if (!screenRunning) {
                return;
            }
            screenStopRequested = true;
            thread = screenThread;
        }
        joinQuietly(thread, 6000);
    }

    private static JSONObject screenStop() throws Exception {
        boolean wasRunning = screenRunning;
        screenStopInternal();
        JSONObject out = ok();
        out.put("was_running", wasRunning);
        out.put("queued", queued(screenQueue, SCREEN_QUEUE_LOCK));
        out.put("segments_produced", screenProduced);
        if (screenLastError != null) {
            out.put("last_error", screenLastError);
        }
        return out;
    }

    private static JSONObject screenStatus() throws Exception {
        JSONObject out = ok();
        out.put("running", screenRunning);
        out.put("queued", queued(screenQueue, SCREEN_QUEUE_LOCK));
        out.put("segment_seconds", screenSegmentSeconds);
        out.put("width", screenWidth);
        out.put("height", screenHeight);
        out.put("bitrate", screenBitrate);
        out.put("frames", screenFrames);
        out.put("segments_produced", screenProduced);
        out.put("segments_dropped", screenDropped);
        out.put("encoder_restarts", screenRestarts);
        out.put("projection_ready", projection != null && !projectionLost);
        if (screenRunning) {
            out.put("started_at", screenStartedAt);
        }
        if (screenLastError != null) {
            out.put("last_error", screenLastError);
        }
        return out;
    }
}
