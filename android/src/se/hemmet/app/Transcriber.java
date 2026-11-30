package se.hemmet.app;

import android.content.Context;
import android.content.Intent;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.io.BufferedOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;

/**
 * Turns a recorded call into text with the phone's own speech recognition (Android 13+), by
 * decoding the recording to 16 kHz mono PCM and feeding it to the recognizer as its audio source.
 * Claude cannot listen to audio, so this step happens on the phone; Chefen reads the text after.
 */
final class Transcriber {

    interface Done { void done(String text, String error); }

    static final int RATE = 16000;

    static void run(final Context c, final Uri uri, final Done cb) {
        if (Build.VERSION.SDK_INT < 33) { cb.done(null, "kräver Android 13 eller senare"); return; }
        if (!SpeechRecognizer.isRecognitionAvailable(c)) { cb.done(null, "telefonen har ingen taligenkänning"); return; }

        final ParcelFileDescriptor[] pipe;
        try {
            pipe = ParcelFileDescriptor.createPipe();
        } catch (Exception e) {
            cb.done(null, "kunde inte öppna ljudet");
            return;
        }
        final Handler main = new Handler(Looper.getMainLooper());
        final SpeechRecognizer sr = create(c);
        final StringBuilder out = new StringBuilder();
        final boolean[] finished = {false};

        class Finisher {
            void end(String error) {
                if (finished[0]) return;
                finished[0] = true;
                try { sr.destroy(); } catch (Exception ignored) { }
                try { pipe[0].close(); } catch (Exception ignored) { }
                String text = out.toString().trim();
                if (!text.isEmpty()) cb.done(text, null);
                else cb.done(null, error == null ? "ingen text hittades i inspelningen" : error);
            }
        }
        final Finisher f = new Finisher();

        sr.setRecognitionListener(new RecognitionListener() {
            void add(Bundle b) {
                if (b == null) return;
                ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (r != null && !r.isEmpty() && r.get(0) != null) out.append(r.get(0).trim()).append(". ");
            }
            @Override public void onReadyForSpeech(Bundle b) { }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float v) { }
            @Override public void onBufferReceived(byte[] bytes) { }
            @Override public void onEndOfSpeech() { }
            @Override public void onPartialResults(Bundle b) { }
            @Override public void onEvent(int type, Bundle b) { }
            @Override public void onResults(Bundle b) { add(b); f.end(null); }
            @Override public void onError(int code) { f.end(errorText(code)); }
            // Android 13+ (segmented session); declared here without @Override for the API 23 build.
            public void onSegmentResults(Bundle b) { add(b); }
            public void onEndOfSegmentedSession() { f.end(null); }
        });

        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "sv-SE");
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
        i.putExtra("android.speech.extra.AUDIO_SOURCE", pipe[0]);
        i.putExtra("android.speech.extra.AUDIO_SOURCE_CHANNEL_COUNT", 1);
        i.putExtra("android.speech.extra.AUDIO_SOURCE_ENCODING", 2 /* PCM 16 bit */);
        i.putExtra("android.speech.extra.AUDIO_SOURCE_SAMPLING_RATE", RATE);
        i.putExtra("android.speech.extra.SEGMENTED_SESSION", "android.speech.extra.AUDIO_SOURCE");

        Thread writer = new Thread(new Runnable() {
            @Override public void run() {
                OutputStream os = new BufferedOutputStream(new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]), 65536);
                try {
                    decodeToMono16k(c, uri, os);
                } catch (final Exception e) {
                    main.post(new Runnable() { @Override public void run() { f.end("kunde inte läsa inspelningen"); } });
                } finally {
                    try { os.close(); } catch (Exception ignored) { }
                }
            }
        }, "hemmet-decode");
        writer.start();
        sr.startListening(i);
        // Guard: never let a recognizer hang forever.
        main.postDelayed(new Runnable() { @Override public void run() { f.end("tog för lång tid"); } }, 20 * 60000L);
    }

    /** Prefer the on-device recognizer (it supports audio files); fall back to the default one. */
    static SpeechRecognizer create(Context c) {
        try {
            Object r = SpeechRecognizer.class.getMethod("createOnDeviceSpeechRecognizer", Context.class).invoke(null, c);
            if (r != null && (Boolean) SpeechRecognizer.class.getMethod("isOnDeviceRecognitionAvailable", Context.class).invoke(null, c)) {
                return (SpeechRecognizer) r;
            }
        } catch (Exception ignored) { }
        return SpeechRecognizer.createSpeechRecognizer(c);
    }

    static String errorText(int code) {
        switch (code) {
            case 12: case 13: return "svenska saknas i telefonens taligenkänning (ladda ner svenska under Inställningar → Allmän hantering → Språk)";
            case 7: return "ingen text hittades i inspelningen";
            case 9: return "Hemmet saknar tillstånd att använda taligenkänning";
            case 2: case 4: return "taligenkänningen kräver internet just nu";
            default: return "taligenkänningen gav felkod " + code;
        }
    }

    /** Decodes any audio file to 16-bit mono PCM at 16 kHz (linear resampling, channels averaged). */
    static void decodeToMono16k(Context c, Uri uri, OutputStream os) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(c, uri, null);
        int track = -1;
        MediaFormat fmt = null;
        for (int k = 0; k < ex.getTrackCount(); k++) {
            MediaFormat tf = ex.getTrackFormat(k);
            String mime = tf.getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("audio/")) { track = k; fmt = tf; break; }
        }
        if (track < 0) throw new IllegalStateException("no audio");
        ex.selectTrack(track);
        MediaCodec dec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
        dec.configure(fmt, null, null, 0);
        dec.start();

        int inRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
        int channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        double step = inRate / (double) RATE, t = 0;
        long n = 0;
        int prev = 0;
        byte[] outBuf = new byte[8192];
        int outLen = 0;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean inputDone = false, outputDone = false;
        try {
            while (!outputDone) {
                if (!inputDone) {
                    int ii = dec.dequeueInputBuffer(10000);
                    if (ii >= 0) {
                        ByteBuffer ib = dec.getInputBuffer(ii);
                        int size = ex.readSampleData(ib, 0);
                        if (size < 0) {
                            dec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            dec.queueInputBuffer(ii, 0, size, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int oi = dec.dequeueOutputBuffer(info, 10000);
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = dec.getOutputFormat();
                    inRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    step = inRate / (double) RATE;
                } else if (oi >= 0) {
                    ByteBuffer ob = dec.getOutputBuffer(oi);
                    if (ob != null && info.size > 0) {
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        java.nio.ShortBuffer sb = ob.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                        int frames = sb.remaining() / Math.max(1, channels);
                        for (int fr = 0; fr < frames; fr++) {
                            int sum = 0;
                            for (int ch = 0; ch < channels; ch++) sum += sb.get();
                            int s = sum / Math.max(1, channels);
                            while (t <= n) {
                                double frac = t - (n - 1);
                                int v = (int) Math.round(prev + (s - prev) * frac);
                                outBuf[outLen++] = (byte) (v & 0xff);
                                outBuf[outLen++] = (byte) ((v >> 8) & 0xff);
                                if (outLen >= outBuf.length) { os.write(outBuf, 0, outLen); outLen = 0; }
                                t += step;
                            }
                            prev = s;
                            n++;
                        }
                    }
                    dec.releaseOutputBuffer(oi, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                }
            }
            if (outLen > 0) os.write(outBuf, 0, outLen);
            os.flush();
        } finally {
            try { dec.stop(); } catch (Exception ignored) { }
            dec.release();
            ex.release();
        }
    }

    private Transcriber() { }
}
