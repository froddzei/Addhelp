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
import android.util.Log;

import java.io.BufferedOutputStream;
import java.io.FilterOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;

/**
 * Turns a recorded call into text with the phone's own speech recognition (Android 13+), by
 * decoding the recording to 16 kHz mono PCM and feeding it to the recognizer as its audio source.
 * Claude cannot listen to audio, so this step happens on the phone; Chefen reads the text after.
 * Two recognizers are tried, because the one Android calls "on-device" lacks Swedish on some phones.
 * Nothing leaves the phone unless the person has allowed Google's recognizer online (recOnline).
 */
final class Transcriber {

    /** text, or an error in words. later = worth trying again without anyone doing anything. */
    interface Done { void done(String text, String error, boolean later); }

    static final String TAG = "Hemmet";
    static final int RATE = 16000;
    static final int READ_FAILED = -2, NOT_READING = -3, TOO_LONG = -4;

    static void run(Context c, Uri uri, Done cb) {
        if (Build.VERSION.SDK_INT < 33) { cb.done(null, "kräver Android 13 eller senare", false); return; }
        if (!SpeechRecognizer.isRecognitionAvailable(c)) { cb.done(null, "telefonen har ingen taligenkänning", false); return; }
        new Attempt(c, uri, cb, 0).start();
    }

    /** 0 = the phone's ordinary recognizer, kept offline; 1 = the one Android calls on-device; 2 = the ordinary one, online. */
    static SpeechRecognizer engine(Context c, int n) {
        if (n != 1) return SpeechRecognizer.createSpeechRecognizer(c);
        try {
            if ((Boolean) SpeechRecognizer.class.getMethod("isOnDeviceRecognitionAvailable", Context.class).invoke(null, c)) {
                return (SpeechRecognizer) SpeechRecognizer.class.getMethod("createOnDeviceSpeechRecognizer", Context.class).invoke(null, c);
            }
        } catch (Exception ignored) { }
        return null;
    }

    static final class Attempt implements RecognitionListener {
        final Context c;
        final Uri uri;
        final Done cb;
        final int n;
        final Handler main = new Handler(Looper.getMainLooper());
        final StringBuilder out = new StringBuilder();
        SpeechRecognizer sr;
        ParcelFileDescriptor[] pipe;
        Intent intent;
        boolean finished;
        volatile boolean written;
        volatile long bytes;

        Attempt(Context c, Uri uri, Done cb, int n) { this.c = c; this.uri = uri; this.cb = cb; this.n = n; }

        void start() {
            sr = engine(c, n);
            if (sr == null) { end(12); return; }
            try { pipe = ParcelFileDescriptor.createPipe(); } catch (Exception e) { end(READ_FAILED); return; }
            sr.setRecognitionListener(this);
            intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "sv-SE");
            intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
            intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, c.getPackageName());
            if (n < 2) intent.putExtra("android.speech.extra.PREFER_OFFLINE", true); // calls stay on the phone
            intent.putExtra("android.speech.extra.AUDIO_SOURCE", pipe[0]);
            intent.putExtra("android.speech.extra.AUDIO_SOURCE_CHANNEL_COUNT", 1);
            intent.putExtra("android.speech.extra.AUDIO_SOURCE_ENCODING", 2 /* PCM 16 bit */);
            intent.putExtra("android.speech.extra.AUDIO_SOURCE_SAMPLING_RATE", RATE);
            intent.putExtra("android.speech.extra.SEGMENTED_SESSION", "android.speech.extra.AUDIO_SOURCE");
            Log.i(TAG, "transcribe start engine=" + n);
            logSupport(sr, intent, n);
            new Thread(new Runnable() { @Override public void run() { write(); } }, "hemmet-decode").start();
            try { sr.startListening(intent); } catch (Exception e) { end(READ_FAILED); return; }
            // A recognizer that ignores the file would listen to the room instead. Stop it.
            main.postDelayed(new Runnable() { @Override public void run() { if (!written && bytes < 100000 && out.length() == 0) end(NOT_READING); } }, 12000);
            main.postDelayed(new Runnable() { @Override public void run() { end(TOO_LONG); } }, 20 * 60000L);
        }

        void write() {
            OutputStream os = null;
            try {
                os = new BufferedOutputStream(new FilterOutputStream(new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
                    @Override public void write(byte[] b, int off, int len) throws java.io.IOException { out.write(b, off, len); bytes += len; }
                }, 8192);
                decodeToMono16k(c, uri, os);
                written = true;
            } catch (final Exception e) {
                Log.i(TAG, "transcribe write stopped after " + bytes + " bytes: " + e.getClass().getSimpleName());
                if (bytes == 0) main.post(new Runnable() { @Override public void run() { end(READ_FAILED); } });
            } finally {
                if (os != null) try { os.close(); } catch (Exception ignored) { }
            }
        }

        void end(final int code) {
            if (finished) return;
            finished = true;
            main.removeCallbacksAndMessages(null);
            Log.i(TAG, "transcribe end engine=" + n + " code=" + code + " bytes=" + bytes + " chars=" + out.length());
            final String text = out.toString().trim();
            boolean noSwedish = code == 12 || code == 13;
            if (noSwedish && sr != null) {
                try { SpeechRecognizer.class.getMethod("triggerModelDownload", Intent.class).invoke(sr, intent); } catch (Exception ignored) { }
            }
            final SpeechRecognizer old = sr;
            main.postDelayed(new Runnable() { @Override public void run() {
                if (old != null) try { old.destroy(); } catch (Exception ignored) { }
                if (pipe != null) try { pipe[0].close(); } catch (Exception ignored) { }
            } }, noSwedish ? 2500 : 0);
            if (!text.isEmpty()) { cb.done(text, null, false); return; }
            boolean online = Store.sources(c).optBoolean("recOnline", false);
            if (n < (online ? 2 : 1) && (noSwedish || code == NOT_READING)) { new Attempt(c, uri, cb, n + 1).start(); return; }
            cb.done(null, errorText(code) + (noSwedish && !online ? ". Du kan också tillåta Googles taligenkänning på nätet under kugghjulet" : ""), code == 1 || code == 2 || code == 3 || code == 4 || code == 5 || code == 8 || code == 9 || code == 10 || code == 11);
        }

        void add(Bundle b) {
            if (b == null) return;
            ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (r != null && !r.isEmpty() && r.get(0) != null && !r.get(0).trim().isEmpty()) out.append(r.get(0).trim()).append(". ");
        }
        @Override public void onReadyForSpeech(Bundle b) { }
        @Override public void onBeginningOfSpeech() { }
        @Override public void onRmsChanged(float v) { }
        @Override public void onBufferReceived(byte[] bytes) { }
        @Override public void onEndOfSpeech() { }
        @Override public void onPartialResults(Bundle b) { }
        @Override public void onEvent(int type, Bundle b) { }
        @Override public void onResults(Bundle b) { if (!finished) { add(b); end(0); } }
        @Override public void onError(int code) { end(code); }
        // Android 13+ (segmented session); declared here without @Override for the API 23 build.
        public void onSegmentResults(Bundle b) { if (!finished) add(b); }
        public void onEndOfSegmentedSession() { end(0); }
    }

    /** Only for the log: does this recognizer know Swedish, and is it downloaded? */
    static void logSupport(SpeechRecognizer sr, Intent i, final int n) {
        try {
            Class<?> cbc = Class.forName("android.speech.RecognitionSupportCallback");
            Object cb = java.lang.reflect.Proxy.newProxyInstance(cbc.getClassLoader(), new Class<?>[]{cbc}, new java.lang.reflect.InvocationHandler() {
                @Override public Object invoke(Object proxy, java.lang.reflect.Method m, Object[] a) {
                    if ("onSupportResult".equals(m.getName()) && a != null && a.length > 0) {
                        StringBuilder sb = new StringBuilder();
                        for (String g : new String[]{"getInstalledOnDeviceLanguages", "getPendingOnDeviceLanguages", "getSupportedOnDeviceLanguages", "getOnlineLanguages"}) {
                            try { sb.append(g).append('=').append(String.valueOf(a[0].getClass().getMethod(g).invoke(a[0])).contains("sv")).append(' '); } catch (Exception ignored) { }
                        }
                        Log.i(TAG, "support engine=" + n + " sv: " + sb);
                    } else if ("onError".equals(m.getName())) Log.i(TAG, "support engine=" + n + " error " + (a == null ? "" : a[0]));
                    else if ("hashCode".equals(m.getName())) return System.identityHashCode(proxy);
                    else if ("equals".equals(m.getName())) return a != null && proxy == a[0];
                    else if ("toString".equals(m.getName())) return "support";
                    return null;
                }
            });
            java.util.concurrent.Executor ex = new java.util.concurrent.Executor() { @Override public void execute(Runnable r) { r.run(); } };
            SpeechRecognizer.class.getMethod("checkRecognitionSupport", Intent.class, java.util.concurrent.Executor.class, cbc).invoke(sr, i, ex, cb);
        } catch (Exception ignored) { }
    }

    static String errorText(int code) {
        switch (code) {
            case 12: case 13: return "svenska saknas i telefonens taligenkänning. Hemmet har bett telefonen hämta den, så prova igen om några minuter";
            case 0: case 6: case 7: return "ingen text hittades i inspelningen";
            case 9: return "Hemmet saknar tillstånd att använda taligenkänning";
            case 2: case 4: return "taligenkänningen kräver internet just nu";
            case READ_FAILED: return "kunde inte läsa inspelningen";
            case NOT_READING: return "telefonens taligenkänning kan inte läsa ljudfiler";
            case TOO_LONG: return "tog för lång tid";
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
