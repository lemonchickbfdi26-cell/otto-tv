package ru.lemon.otto;

import android.content.Context;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.Locale;

/** Голос Отто: системный синтез речи с повышенным тоном. */
final class Speaker {
    interface Listener { void onSpeech(String id, String state); }

    private TextToSpeech tts;
    private final Listener listener;
    private boolean ready = false, russian = false;

    Speaker(Context c, Listener l) {
        listener = l;
        tts = new TextToSpeech(c.getApplicationContext(), status -> {
            if (status != TextToSpeech.SUCCESS) return;
            int r = tts.setLanguage(new Locale("ru", "RU"));
            russian = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
            ready = true;
        });
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { listener.onSpeech(id, "start"); }
            @Override public void onDone(String id) { listener.onSpeech(id, "done"); }
            @Override public void onError(String id) { listener.onSpeech(id, "error"); }
            @Override public void onStop(String id, boolean interrupted) { listener.onSpeech(id, "done"); }
        });
    }

    boolean ready() { return ready; }
    boolean russian() { return russian; }

    boolean speak(String id, String text, float pitch, float rate) {
        if (!ready) return false;
        tts.setPitch(pitch);
        tts.setSpeechRate(rate);
        Bundle b = new Bundle();
        return tts.speak(text, TextToSpeech.QUEUE_FLUSH, b, id) == TextToSpeech.SUCCESS;
    }

    void stop() { try { tts.stop(); } catch (Exception ignored) { } }

    void shutdown() { try { tts.shutdown(); } catch (Exception ignored) { } }
}
