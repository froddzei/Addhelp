package se.hemmet.app;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import org.json.JSONObject;

import java.util.ArrayList;

/**
 * Keeps listening until the person says they are done. The phone's recognizer ends a session after a
 * short silence, so a new one is started each time until stop() is called. The page polls take().
 */
final class Dictation {
    static final int MAX_FAILS = 6;

    private final Context c;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private SpeechRecognizer sr;
    private boolean on;
    private int fails;
    private final StringBuilder text = new StringBuilder();
    private String partial = "", error = "";

    Dictation(Context c) { this.c = c; }

    /** Call on the main thread. */
    void start() {
        synchronized (this) {
            if (on) return;
            on = true;
            fails = 0;
            partial = "";
            error = "";
        }
        if (!SpeechRecognizer.isRecognitionAvailable(c)) { fail("Telefonen har ingen taligenkänning. Använd mikrofonen på tangentbordet."); return; }
        ui.removeCallbacksAndMessages(null);
        listen();
    }

    /** Call on the main thread. The last words still arrive after this. */
    void stop() {
        synchronized (this) { on = false; }
        ui.removeCallbacksAndMessages(null);
        if (sr != null) {
            try { sr.stopListening(); } catch (Exception ignored) { }
            ui.postDelayed(new Runnable() { @Override public void run() { release(); } }, 2500);
        }
    }

    /** Call on the main thread. Lets go of the microphone at once, so another app can use it. */
    void cancel() {
        synchronized (this) { on = false; }
        ui.removeCallbacksAndMessages(null);
        if (sr != null) try { sr.cancel(); } catch (Exception ignored) { }
        release();
    }

    /** {"on":true,"text":"finished words since last time","partial":"…","error":""} */
    synchronized String take() {
        try {
            JSONObject o = new JSONObject();
            o.put("on", on);
            o.put("text", text.toString().trim());
            o.put("partial", partial);
            o.put("error", error);
            text.setLength(0);
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    private synchronized boolean isOn() { return on; }

    private void fail(String msg) {
        synchronized (this) { on = false; error = msg; partial = ""; }
        release();
    }

    private void release() {
        if (sr == null) return;
        try { sr.destroy(); } catch (Exception ignored) { }
        sr = null;
    }

    private void again(long delay) {
        ui.postDelayed(new Runnable() { @Override public void run() { if (isOn()) listen(); } }, delay);
    }

    private void listen() {
        release();
        sr = SpeechRecognizer.createSpeechRecognizer(c);
        final SpeechRecognizer mine = sr;
        sr.setRecognitionListener(new RecognitionListener() {
            void add(Bundle b) {
                if (b == null) return;
                ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (r == null || r.isEmpty() || r.get(0) == null || r.get(0).trim().isEmpty()) return;
                synchronized (Dictation.this) {
                    if (text.length() > 0) text.append(". ");
                    text.append(r.get(0).trim());
                    partial = "";
                    fails = 0;
                }
            }
            void next(long delay) { if (mine == sr && isOn()) again(delay); }
            @Override public void onReadyForSpeech(Bundle b) { }
            @Override public void onBeginningOfSpeech() { }
            @Override public void onRmsChanged(float v) { }
            @Override public void onBufferReceived(byte[] bytes) { }
            @Override public void onEndOfSpeech() { }
            @Override public void onEvent(int type, Bundle b) { }
            @Override public void onPartialResults(Bundle b) {
                ArrayList<String> r = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (r != null && !r.isEmpty() && r.get(0) != null) synchronized (Dictation.this) { partial = r.get(0); }
            }
            @Override public void onResults(Bundle b) { add(b); next(80); }
            // Android 13+ (segmented session); declared here without @Override for the API 23 build.
            public void onSegmentResults(Bundle b) { add(b); }
            public void onEndOfSegmentedSession() { next(80); }
            @Override public void onError(int code) {
                if (mine != sr) return;
                // Silence is not an error here: the person is thinking.
                if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) { next(80); return; }
                if (code == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) { fail("Hemmet får inte använda mikrofonen. Slå på det under Inställningar, Appar, Hemmet."); return; }
                if (code == 12 || code == 13) { fail("Svenska saknas i telefonens taligenkänning. Använd mikrofonen på tangentbordet."); return; }
                int n;
                synchronized (Dictation.this) { n = ++fails; }
                if (n >= MAX_FAILS) fail("Taligenkänningen svarar inte just nu. Det du har sagt finns kvar.");
                else next(400L * n);
            }
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "sv-SE");
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, c.getPackageName());
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 10000);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 10000);
        if (Build.VERSION.SDK_INT >= 33) {
            i.putExtra("android.speech.extra.SEGMENTED_SESSION", RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS);
        }
        try {
            sr.startListening(i);
        } catch (Exception e) {
            fail("Mikrofonen gick inte att starta.");
        }
    }
}
