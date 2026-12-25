package com.bobo.app;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.util.Log;

/**
 * Continuous phase-coherent signal generator on the media stream.
 *
 * Supports sine, triangle, square and sawtooth waves. Triangle, square and
 * sawtooth are built by band-limited additive synthesis (harmonics below
 * 0.45 * sample rate; odd only for triangle/square, all harmonics for sawtooth)
 * with peak normalisation, so they do not fold audible aliases back into the
 * band. At high frequencies fewer harmonics fit below Nyquist and the waveforms
 * naturally converge to a sine.
 *
 * The oscillator runs on its own thread, writing small float chunks to an
 * AudioTrack. Gain changes are smoothed over ~12 ms, and stopping fades out
 * over ~20 ms to avoid clicks. Frequency changes are phase-continuous.
 */
public final class ToneTransmitter {

    private static final String TAG = "ToneTransmitter";
    private static final double TWO_PI = 2.0 * Math.PI;
    private static final int TABLE_SIZE = 1024;
    private static final int SIN_LUT_SIZE = 4096;
    private static final int SIN_LUT_MASK = SIN_LUT_SIZE - 1;
    private static final float[] SIN_LUT = new float[SIN_LUT_SIZE];

    static {
        for (int i = 0; i < SIN_LUT_SIZE; i++) {
            SIN_LUT[i] = (float) Math.sin(TWO_PI * i / SIN_LUT_SIZE);
        }
    }

    public interface Listener {
        void onError(String message);

        void onInterrupted(String message);
    }

    private final Context appContext;
    private final Context resContext;
    private final AudioManager audioManager;
    private final Object lock = new Object();

    private volatile boolean running = false;
    private volatile int frequencyHz = 1000;
    private volatile float amplitude = 0.5f;
    private volatile int waveform = Waveforms.SINE;

    private int sampleRate = 48000;
    private Thread thread;
    private volatile AudioTrack track;
    private AudioFocusRequest focusRequest;
    private Listener listener;
    private long generation = 0;

    public ToneTransmitter(Context context) {
        this.resContext = context;
        this.appContext = context.getApplicationContext();
        this.audioManager = (AudioManager) appContext.getSystemService(Context.AUDIO_SERVICE);
    }

    public boolean isRunning() {
        return running;
    }

    public int getSampleRate() {
        return sampleRate;
    }

    /**
     * Starts transmitting. Returns null on success, or a human-readable error.
     */
    public String start(int frequencyHz, int amplitudePercent, int waveform, Listener l) {
        stop();

        synchronized (lock) {
            this.frequencyHz = clampInt(frequencyHz, 20, 20000);
            this.amplitude = clampInt(amplitudePercent, 0, 100) / 100f;
            this.waveform = Waveforms.clamp(waveform);
        }
        this.listener = l;

        int chosenRate = 0;
        int minBuffer = 0;
        for (int rate : new int[]{48000, 44100}) {
            int min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_FLOAT);
            if (min > 0) {
                chosenRate = rate;
                minBuffer = min;
                break;
            }
        }
        if (chosenRate == 0) {
            return resContext.getString(R.string.tx_err_unsupported);
        }

        AudioAttributes attributes = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
        AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(chosenRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build();
        int bufferBytes = Math.max(minBuffer * 2, (int) (chosenRate * 4L * 60L / 1000L));

        AudioTrack t;
        try {
            t = new AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(bufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
        } catch (Exception e) {
            Log.w(TAG, "AudioTrack build failed", e);
            return resContext.getString(R.string.tx_err_create_format, String.valueOf(e.getMessage()));
        }
        if (t.getState() != AudioTrack.STATE_INITIALIZED) {
            t.release();
            return resContext.getString(R.string.tx_err_init);
        }

        if (!requestFocus(attributes)) {
            t.release();
            return resContext.getString(R.string.tx_err_focus);
        }

        try {
            t.play();
        } catch (Exception e) {
            Log.w(TAG, "AudioTrack play failed", e);
            abandonFocus();
            t.release();
            return resContext.getString(R.string.tx_err_play_format, String.valueOf(e.getMessage()));
        }

        sampleRate = chosenRate;
        track = t;
        running = true;
        final long gen = ++generation;
        final AudioTrack localTrack = t;
        final int localRate = chosenRate;
        thread = new Thread(() -> loop(localTrack, localRate, gen), "tone-tx");
        thread.start();
        return null;
    }

    public void setFrequency(int hz) {
        synchronized (lock) {
            frequencyHz = clampInt(hz, 20, 20000);
        }
    }

    public void setAmplitude(int percent) {
        synchronized (lock) {
            amplitude = clampInt(percent, 0, 100) / 100f;
        }
    }

    public void setWaveform(int waveform) {
        synchronized (lock) {
            this.waveform = Waveforms.clamp(waveform);
        }
    }

    public void stop() {
        running = false;
        generation++;
        Thread t = thread;
        thread = null;
        if (t != null) {
            t.interrupt();
            try {
                t.join(600);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (t.isAlive()) {
                AudioTrack tr = track;
                if (tr != null) {
                    try {
                        tr.pause();
                        tr.flush();
                    } catch (Exception ignored) {
                    }
                }
                try {
                    t.join(300);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        abandonFocus();
    }

    private void loop(AudioTrack t, int sr, long gen) {
        final int chunkFrames = Math.max(240, sr / 100); // 10 ms
        final float[] buf = new float[Math.max(chunkFrames, 1024)];
        final float rampStep = 1f / (0.012f * sr); // 12 ms full-scale gain ramp
        final float[] waveTable = new float[TABLE_SIZE + 1];
        int tableWave = -1;
        int tableFreq = -1;

        double phase = 0.0;
        float currentGain = 0f;
        String error = null;

        try {
            while (running && gen == generation) {
                int freq;
                int wave;
                float targetGain;
                synchronized (lock) {
                    freq = frequencyHz;
                    targetGain = amplitude;
                    wave = waveform;
                }
                if (wave != Waveforms.SINE && (wave != tableWave || freq != tableFreq)) {
                    buildWaveTable(wave, freq, sr, waveTable);
                    tableWave = wave;
                    tableFreq = freq;
                }
                double phaseInc = TWO_PI * freq / sr;
                for (int i = 0; i < chunkFrames; i++) {
                    if (currentGain < targetGain) {
                        currentGain = Math.min(targetGain, currentGain + rampStep);
                    } else if (currentGain > targetGain) {
                        currentGain = Math.max(targetGain, currentGain - rampStep);
                    }
                    buf[i] = (float) (oscillate(wave, phase, waveTable) * currentGain);
                    phase += phaseInc;
                    if (phase >= TWO_PI) {
                        phase -= TWO_PI;
                    }
                }
                int written = t.write(buf, 0, chunkFrames, AudioTrack.WRITE_BLOCKING);
                if (written < 0) {
                    error = resContext.getString(R.string.tx_err_write_format, written);
                    break;
                }
            }

            if (error == null && currentGain > 0f) {
                // Short fade-out so stopping never produces a click.
                int fadeFrames = Math.min(sr / 50, buf.length); // 20 ms
                int freq;
                int wave;
                synchronized (lock) {
                    freq = frequencyHz;
                    wave = waveform;
                }
                if (wave != Waveforms.SINE && (wave != tableWave || freq != tableFreq)) {
                    buildWaveTable(wave, freq, sr, waveTable);
                    tableWave = wave;
                    tableFreq = freq;
                }
                double phaseInc = TWO_PI * freq / sr;
                float step = currentGain / fadeFrames;
                for (int i = 0; i < fadeFrames; i++) {
                    buf[i] = (float) (oscillate(wave, phase, waveTable) * currentGain);
                    phase += phaseInc;
                    if (phase >= TWO_PI) {
                        phase -= TWO_PI;
                    }
                    currentGain = Math.max(0f, currentGain - step);
                }
                t.write(buf, 0, fadeFrames, AudioTrack.WRITE_BLOCKING);
            }
            try {
                t.stop();
            } catch (Exception ignored) {
            }
        } catch (Throwable e) {
            if (gen == generation) {
                error = resContext.getString(R.string.tx_err_loop_format, String.valueOf(e.getMessage()));
            }
            Log.w(TAG, "TX loop error", e);
        } finally {
            if (gen == generation) {
                running = false;
            }
            try {
                t.release();
            } catch (Exception ignored) {
            }
            if (track == t) {
                track = null;
            }
            if (error != null && gen == generation) {
                Listener l = listener;
                if (l != null) {
                    l.onError(error);
                }
            }
        }
    }

    /** Evaluates the current waveform at a phase in [0, 2*PI). */
    private static double oscillate(int wave, double phase, float[] table) {
        if (wave == Waveforms.SINE) {
            return Math.sin(phase);
        }
        double pos = phase * (TABLE_SIZE / TWO_PI);
        int idx = (int) pos;
        if (idx < 0) {
            idx = 0;
        } else if (idx >= TABLE_SIZE) {
            idx = TABLE_SIZE - 1;
        }
        double frac = pos - idx;
        double a = table[idx];
        double b = table[idx + 1];
        return a + (b - a) * frac;
    }

    /**
     * Band-limited additive synthesis of a triangle, square or sawtooth wave,
     * normalised to unit peak. Harmonics are limited to 0.45 * sample rate;
     * triangle/square use odd harmonics only, sawtooth uses all harmonics 1/n.
     */
    private static void buildWaveTable(int wave, int freq, int sr, float[] table) {
        final int n = TABLE_SIZE;
        int rawMaxHarmonic = (int) Math.floor(0.45 * sr / Math.max(1, freq));
        rawMaxHarmonic = Math.max(1, rawMaxHarmonic);
        boolean saw = wave == Waveforms.SAWTOOTH;
        double peak = 0.0;
        if (saw) {
            int maxHarmonic = Math.min(rawMaxHarmonic, 127);
            for (int j = 0; j < n; j++) {
                double sum = 0.0;
                for (int h = 1; h <= maxHarmonic; h++) {
                    int idx = (j * h * (SIN_LUT_SIZE / TABLE_SIZE)) & SIN_LUT_MASK;
                    double s = SIN_LUT[idx];
                    // Rising sawtooth: (2/pi) * sum_{h=1..N} (-1)^(h+1) sin(h*theta)/h
                    sum += ((h & 1) == 1 ? 1.0 : -1.0) * s / h;
                }
                table[j] = (float) sum;
                peak = Math.max(peak, Math.abs(sum));
            }
        } else {
            int nyquistHarmonic = rawMaxHarmonic;
            if ((nyquistHarmonic & 1) == 0) {
                nyquistHarmonic--;
            }
            nyquistHarmonic = Math.max(1, nyquistHarmonic);
            boolean square = wave == Waveforms.SQUARE;
            int maxHarmonic = square ? Math.min(nyquistHarmonic, 127) : Math.min(nyquistHarmonic, 47);
            for (int j = 0; j < n; j++) {
                double sum = 0.0;
                int k = 0;
                for (int h = 1; h <= maxHarmonic; h += 2, k++) {
                    int idx = (j * h * (SIN_LUT_SIZE / TABLE_SIZE)) & SIN_LUT_MASK;
                    double s = SIN_LUT[idx];
                    if (square) {
                        sum += s / h;
                    } else {
                        sum += ((k & 1) == 0 ? 1.0 : -1.0) * s / ((double) h * h);
                    }
                }
                table[j] = (float) sum;
                peak = Math.max(peak, Math.abs(sum));
            }
        }
        if (peak > 0.0) {
            float inv = (float) (1.0 / peak);
            for (int j = 0; j < n; j++) {
                table[j] *= inv;
            }
        }
        table[n] = table[0];
    }

    private boolean requestFocus(AudioAttributes attributes) {
        if (audioManager == null) {
            return true;
        }
        abandonFocus();
        AudioFocusRequest request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attributes)
                .setAcceptsDelayedFocusGain(false)
                .setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(this::onFocusChange)
                .build();
        int result;
        try {
            result = audioManager.requestAudioFocus(request);
        } catch (Exception e) {
            Log.w(TAG, "requestAudioFocus failed", e);
            return false;
        }
        if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            try {
                audioManager.abandonAudioFocusRequest(request);
            } catch (Exception ignored) {
            }
            return false;
        }
        focusRequest = request;
        return true;
    }

    private void onFocusChange(int change) {
        if (change == AudioManager.AUDIOFOCUS_LOSS
                || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            if (!running) {
                return;
            }
            running = false; // oscillator thread fades out and releases the track
            Listener l = listener;
            if (l != null) {
                l.onInterrupted(resContext.getString(R.string.tx_err_interrupted));
            }
        }
    }

    private void abandonFocus() {
        AudioFocusRequest req = focusRequest;
        focusRequest = null;
        if (req != null && audioManager != null) {
            try {
                audioManager.abandonAudioFocusRequest(req);
            } catch (Exception ignored) {
            }
        }
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
