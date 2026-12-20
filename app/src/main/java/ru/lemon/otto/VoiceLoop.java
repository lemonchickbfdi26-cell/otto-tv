package ru.lemon.otto;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;

/**
 * Постоянно слушает микрофон через распознавание Google.
 * Пока Отто говорит — пауза, чтобы он не слышал сам себя.
 * Писк распознавателя глушится, пока идёт прослушка.
 */
final class VoiceLoop implements RecognitionListener {
    interface Listener {
        void onHeard(String text, boolean fin);
        void onState(String state);
    }

    private static VoiceLoop inst;

    static VoiceLoop get(Context c) {
        if (inst == null) inst = new VoiceLoop(c.getApplicationContext());
        return inst;
    }

    private Context ctx;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final AudioManager am;
    private SpeechRecognizer sr;
    private Listener listener;
    private boolean enabled = false, paused = false, running = false, muted = false, muteMusic = true;
    private int errors = 0;

    private VoiceLoop(Context c) {
        ctx = c;
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
    }

    void setListener(Listener l) { listener = l; }

    boolean available() { return SpeechRecognizer.isRecognitionAvailable(ctx); }

    /** Глушить ли общий звук во время прослушки (в фоне — нет, чтобы не глушить YouTube). */
    void setMuteMusic(boolean m) {
        h.post(() -> { if (muted) unmute(); muteMusic = m; if (running) mute(); });
    }

    void setEnabled(boolean on) {
        h.post(() -> {
            enabled = on;
            if (on) kick(0); else stopNow();
            state(on ? "on" : "off");
        });
    }

    boolean isEnabled() { return enabled; }

    void setPaused(boolean p) {
        h.post(() -> {
            paused = p;
            if (p) stopNow(); else kick(250);
        });
    }

    /** Только с главного потока: мгновенная пауза перед тем, как Отто заговорит. */
    void pauseNow() {
        paused = true;
        stopNow();
    }

    private void kick(long delay) {
        h.removeCallbacks(startTask);
        h.postDelayed(startTask, delay);
    }

    private final Runnable startTask = () -> {
        if (!enabled || paused || running) return;
        try {
            if (sr == null) {
                sr = SpeechRecognizer.createSpeechRecognizer(ctx);
                sr.setRecognitionListener(this);
            }
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU");
            i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.getPackageName());
            mute();
            running = true;
            sr.startListening(i);
            state("listening");
        } catch (Exception e) {
            running = false;
            destroyRecognizer();
            kick(2000);
        }
    };

    private void stopNow() {
        h.removeCallbacks(startTask);
        running = false;
        try { if (sr != null) sr.cancel(); } catch (Exception ignored) { }
        unmute();
    }

    void shutdown() {
        h.post(() -> { enabled = false; stopNow(); destroyRecognizer(); });
    }

    private void destroyRecognizer() {
        try { if (sr != null) sr.destroy(); } catch (Exception ignored) { }
        sr = null;
    }

    private void vol(int stream, int dir) {
        try { am.adjustStreamVolume(stream, dir, 0); } catch (Exception ignored) { }
    }

    private void mute() {
        if (muted || am == null) return;
        if (muteMusic) vol(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE);
        vol(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_MUTE);
        vol(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE);
        muted = true;
    }

    void unmute() {
        if (!muted || am == null) return;
        vol(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE);
        vol(AudioManager.STREAM_SYSTEM, AudioManager.ADJUST_UNMUTE);
        vol(AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_UNMUTE);
        muted = false;
    }

    private void state(String s) { if (listener != null) listener.onState(s); }

    private static String best(Bundle b) {
        if (b == null) return "";
        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return r == null || r.isEmpty() || r.get(0) == null ? "" : r.get(0);
    }

    @Override public void onReadyForSpeech(Bundle params) { errors = 0; }
    @Override public void onBeginningOfSpeech() { state("hearing"); }
    @Override public void onRmsChanged(float rmsdB) { }
    @Override public void onBufferReceived(byte[] buffer) { }
    @Override public void onEndOfSpeech() { }
    @Override public void onEvent(int eventType, Bundle params) { }

    @Override public void onPartialResults(Bundle b) {
        String t = best(b);
        if (!t.isEmpty() && listener != null) listener.onHeard(t, false);
    }

    @Override public void onResults(Bundle b) {
        running = false;
        String t = best(b);
        if (!t.isEmpty() && listener != null) listener.onHeard(t, true);
        kick(150);
    }

    @Override public void onError(int error) {
        running = false;
        long wait;
        switch (error) {
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT: wait = 150; break;
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY: wait = 800; destroyRecognizer(); break;
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                // в фоне новые Android не дают слушать — не сдаёмся, пробуем реже
                state("noperm"); wait = 5000; destroyRecognizer(); break;
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
            case SpeechRecognizer.ERROR_SERVER: wait = 3000; state("nonet"); break;
            default: wait = 600; destroyRecognizer();
        }
        if (++errors > 20) { wait = 5000; errors = 0; }
        kick(wait);
    }
}
