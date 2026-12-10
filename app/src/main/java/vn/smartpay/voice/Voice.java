package vn.smartpay.voice;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.speech.tts.TextToSpeech;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

public final class Voice {
    private static final String VOLUME = "speech_volume";
    private static final String RATE = "speech_rate";
    private static final String VOICE_ID = "speech_voice";
    private static final int INITIALIZATION_TIMEOUT_MS = 10_000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Handler SPEECH = startSpeechWorker();
    private static final List<Consumer<Status>> pending = new ArrayList<>();

    private static TextToSpeech engine;
    private static String engineName;
    private static Runnable initializationTimeout;

    private Voice() {}

    public static final class Option {
        public final String id;
        public final String label;
        private final android.speech.tts.Voice voice;

        private Option(android.speech.tts.Voice voice, int number) {
            this.voice = voice;
            this.id = voice.getName();
            this.label = "Giọng tiếng Việt " + number;
        }
    }

    public static final class Status {
        public final boolean ready;
        public final List<Option> voices;

        private Status(boolean ready, List<Option> voices) {
            this.ready = ready;
            this.voices = Collections.unmodifiableList(voices);
        }
    }

    static void say(Context context, long amount) {
        if (amount <= 0) return;
        Context app = context.getApplicationContext();
        withEngine(app, status -> {
            if (preferences(app).getBoolean("enabled", true)) speak(app, amount, status);
        });
    }

    static void preview(Context context, long amount, Consumer<Status> callback) {
        Context app = context.getApplicationContext();
        withEngine(app, status -> {
            boolean accepted = amount > 0 && speak(app, amount, status);
            MAIN.post(() -> callback.accept(new Status(accepted, status.voices)));
        });
    }

    static void inspect(Context context, Consumer<Status> callback) {
        withEngine(context.getApplicationContext(), status -> MAIN.post(() -> callback.accept(status)));
    }

    static float volume(Context context) {
        return preferences(context).getFloat(VOLUME, 1f);
    }

    static void setVolume(Context context, float volume) {
        preferences(context).edit().putFloat(VOLUME, clamp(volume, 0f, 1f)).apply();
    }

    static float rate(Context context) {
        return preferences(context).getFloat(RATE, 1f);
    }

    static void setRate(Context context, float rate) {
        preferences(context).edit().putFloat(RATE, clamp(rate, 0.5f, 2f)).apply();
    }

    static String voiceId(Context context) {
        return preferences(context).getString(VOICE_ID, "");
    }

    static void setVoiceId(Context context, String voiceId) {
        preferences(context).edit().putString(VOICE_ID, voiceId).apply();
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("data", Context.MODE_PRIVATE);
    }

    private static float clamp(float value, float min, float max) {
        return Float.isFinite(value) ? Math.max(min, Math.min(max, value)) : 1f;
    }

    private static Handler startSpeechWorker() {
        HandlerThread worker = new HandlerThread("SmartPaySpeech");
        worker.start();
        return new Handler(worker.getLooper());
    }

    private static void withEngine(Context app, Consumer<Status> operation) {
        SPEECH.post(() -> {
            if (initializationTimeout != null) {
                pending.add(operation);
                return;
            }
            if (engine != null && Objects.equals(engineName, engine.getDefaultEngine())) {
                Status status = voiceStatus();
                if (status != null) {
                    operation.accept(status);
                    return;
                }
            }
            if (engine != null) engine.shutdown();
            pending.add(operation);
            initialize(app);
        });
    }

    private static void initialize(Context app) {
        // The callback can arrive during the constructor when no TTS engine is installed.
        Runnable timeout = new Runnable() {
            @Override
            public void run() {
                onInitialized(this, TextToSpeech.ERROR);
            }
        };
        initializationTimeout = timeout;
        SPEECH.postDelayed(timeout, INITIALIZATION_TIMEOUT_MS);
        engine = new TextToSpeech(app, status -> SPEECH.post(() -> onInitialized(timeout, status)));
    }

    private static void onInitialized(Runnable timeout, int result) {
        if (initializationTimeout != timeout) return;
        SPEECH.removeCallbacks(timeout);
        initializationTimeout = null;

        Status status = null;
        if (result == TextToSpeech.SUCCESS) {
            engineName = engine.getDefaultEngine();
            engine.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            status = voiceStatus();
        }
        if (status == null) {
            engine.shutdown();
            engine = null;
            status = new Status(false, Collections.emptyList());
        }

        for (Consumer<Status> operation : pending) operation.accept(status);
        pending.clear();
    }

    private static Status voiceStatus() {
        Set<android.speech.tts.Voice> installed = engine.getVoices();
        // Android returns null when the engine connection is lost and an empty set when it has no voices.
        if (installed == null) return null;

        List<android.speech.tts.Voice> vietnamese = new ArrayList<>();
        for (android.speech.tts.Voice voice : installed) {
            if (isOfflineVietnamese(voice)) vietnamese.add(voice);
        }
        vietnamese.sort(Comparator.comparing(android.speech.tts.Voice::getName));
        List<Option> options = new ArrayList<>();
        for (android.speech.tts.Voice voice : vietnamese) {
            options.add(new Option(voice, options.size() + 1));
        }
        return new Status(!options.isEmpty(), options);
    }

    private static boolean isOfflineVietnamese(android.speech.tts.Voice voice) {
        String language = voice.getLocale().getLanguage();
        Set<String> features = voice.getFeatures();
        return ("vi".equals(language) || "vie".equals(language))
                && !voice.isNetworkConnectionRequired()
                && (features == null || !features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED));
    }

    private static boolean speak(Context app, long amount, Status status) {
        if (!status.ready) return false;
        android.speech.tts.Voice chosen = chooseVoice(app, status.voices);
        if (engine.setVoice(chosen) != TextToSpeech.SUCCESS) return false;
        if (engine.setSpeechRate(rate(app)) != TextToSpeech.SUCCESS) return false;

        Bundle params = new Bundle();
        params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume(app));
        String message = "Bạn vừa nhận được " + VietnameseAmount.words(amount) + " đồng.";
        return engine.speak(message, TextToSpeech.QUEUE_ADD, params, UUID.randomUUID().toString())
                == TextToSpeech.SUCCESS;
    }

    private static android.speech.tts.Voice chooseVoice(Context app, List<Option> options) {
        String selected = voiceId(app);
        android.speech.tts.Voice fallback = options.get(0).voice;
        for (Option option : options) {
            if (option.id.equals(selected)) return option.voice;
            if (option.voice.getQuality() > fallback.getQuality()) fallback = option.voice;
        }
        return fallback;
    }
}
