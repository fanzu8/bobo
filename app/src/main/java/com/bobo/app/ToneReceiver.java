package com.bobo.app;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.NoiseSuppressor;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

import uk.me.berndporr.iirj.Butterworth;

/**
 * Narrow-band receiver built from standard DSP building blocks:
 * <ol>
 *   <li>quadrature (I/Q) lock-in mixing at the selected frequency,</li>
 *   <li>two 4th-order Butterworth low-pass filters from the IIRJ library
 *       ({@code uk.me.berndporr:iirj}), one for I and one for Q,</li>
 *   <li>short power smoothing for a steady readout.</li>
 * </ol>
 * With a 2.5 Hz Butterworth cutoff and 0.4 s power smoothing, the -3 dB passband
 * is about +/-2.5 Hz around the selected frequency (passband is flat to within
 * 0.1 dB up to +/-1.5 Hz, so small clock differences between two phones do not
 * bias the reading). Interference is rejected steeply beyond that: roughly
 * -24 dB at 5 Hz, -48 dB at 10 Hz and -72 dB at 20 Hz offset. The equivalent
 * noise bandwidth, including power smoothing, is roughly 1.1 Hz.
 *
 * <p>Amplitude is reported as the peak amplitude of the detected sine relative to
 * digital full scale (1.0 = 32768). dBFS is RMS-referenced:
 * {@code 20 * log10(amplitude / sqrt(2))}.
 */
public final class ToneReceiver {

    private static final String TAG = "ToneReceiver";
    private static final double TWO_PI = 2.0 * Math.PI;

    /** Butterworth filter order for both baseband channels. */
    public static final int FILTER_ORDER = 4;
    /** -3 dB cutoff of the baseband Butterworth filters (per offset side). */
    public static final double CUTOFF_HZ = 2.5;
    /** Time constant of the power smoothing applied after the filter. */
    public static final double SMOOTHING_TAU_S = 0.4;
    /** Equivalent noise bandwidth of Butterworth(4, 2.5 Hz) + 0.4 s power smoothing (Hz). */
    public static final double EQUIVALENT_BANDWIDTH_HZ = 1.12;
    public static final String BANDWIDTH_LABEL = "≈ 1.1 Hz";
    private static final double FLOOR_AMPLITUDE = 1.4143e-6; // -120 dBFS RMS

    public static final class Config {
        public final int source;
        public final String sourceLabel;
        public final int sampleRate;

        Config(int source, String sourceLabel, int sampleRate) {
            this.source = source;
            this.sourceLabel = sourceLabel;
            this.sampleRate = sampleRate;
        }
    }

    /** Callback for automatic frequency/waveform detection results (invoked on the audio thread). */
    public interface AutoCallback {
        void onAutoResult(ToneAutoDetector.Result result);
    }

    public interface Callback {
        /**
         * @param amplitude peak amplitude of the target-frequency component (1.0 = full-scale peak)
         * @param db        RMS-referenced level: 20*log10(amplitude/sqrt(2))
         * @param phaseRad  phase of the locked component in radians (atan2(Q, I))
         * @param clipping  true if the PCM input approached full scale since the last reading
         */
        void onReading(double amplitude, double db, double phaseRad, boolean clipping);

        void onError(String message);
    }

    private final Context appContext;
    private final Context resContext;
    private final AudioManager audioManager;
    private final Object lock = new Object();

    private volatile boolean running = false;
    private volatile double frequencyHz = 1000.0;
    private volatile AudioRecord record;
    private Thread thread;
    private Config config;
    private Callback callback;
    private volatile boolean autoEnabled = false;
    private volatile AutoCallback autoCallback;
    private volatile double autoPreferredFreq = 0.0;
    private volatile double autoPreferredTolHz = 0.0;
    private long generation = 0;

    public ToneReceiver(Context context) {
        this.resContext = context;
        this.appContext = context.getApplicationContext();
        this.audioManager = (AudioManager) appContext.getSystemService(Context.AUDIO_SERVICE);
    }

    public boolean isRunning() {
        return running;
    }

    public Config getConfig() {
        return config;
    }

    public double getFrequencyHz() {
        return frequencyHz;
    }

    /** Enables/disables the automatic frequency + waveform detector on the audio thread. */
    public void setAutoDetection(boolean enabled, AutoCallback cb) {
        autoEnabled = enabled;
        autoCallback = enabled ? cb : null;
    }

    /** LOOP mode: restrict auto-detection peak search around the transmit frequency. */
    public void setAutoPreferredFrequency(double freqHz, double toleranceHz) {
        autoPreferredFreq = freqHz > 0.0 ? freqHz : 0.0;
        autoPreferredTolHz = Math.max(0.0, toleranceHz);
    }

    /**
     * Opens the microphone and starts analysing. Returns null on success, or a
     * human-readable error.
     */
    public String start(int frequencyHz, Callback cb) {
        stop();
        this.frequencyHz = clampInt(frequencyHz, 20, 20000);
        this.callback = cb;
        this.config = null;

        boolean supportsUnprocessed = false;
        if (audioManager != null) {
            try {
                supportsUnprocessed = "true".equals(
                        audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED));
            } catch (Exception ignored) {
            }
        }
        int[] sources = supportsUnprocessed
                ? new int[]{MediaRecorder.AudioSource.UNPROCESSED,
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC}
                : new int[]{MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC};
        int[] rates = {48000, 44100};

        AudioRecord chosen = null;
        Config chosenConfig = null;
        String lastError = null;

        outer:
        for (int source : sources) {
            for (int rate : rates) {
                AudioRecord r = null;
                try {
                    int minBuffer = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT);
                    if (minBuffer <= 0) {
                        lastError = resContext.getString(R.string.rx_err_rate_format, rate);
                        continue;
                    }
                    int bufferBytes = Math.max(minBuffer * 2, rate * 2 * 120 / 1000);
                    AudioFormat format = new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build();
                    r = new AudioRecord.Builder()
                            .setAudioSource(source)
                            .setAudioFormat(format)
                            .setBufferSizeInBytes(bufferBytes)
                            .build();
                    if (r.getState() != AudioRecord.STATE_INITIALIZED) {
                        lastError = resContext.getString(R.string.rx_err_record_init);
                        r.release();
                        continue;
                    }
                    r.startRecording();
                    if (r.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                        lastError = resContext.getString(R.string.rx_err_record_state);
                        r.release();
                        continue;
                    }
                    chosen = r;
                    chosenConfig = new Config(source, sourceLabel(source), rate);
                    Log.i(TAG, "AudioRecord started: source=" + chosenConfig.sourceLabel
                            + " rate=" + rate + " session=" + r.getAudioSessionId());
                    break outer;
                } catch (Exception e) {
                    lastError = e.getClass().getSimpleName()
                            + (e.getMessage() != null ? ": " + e.getMessage() : "");
                    Log.w(TAG, "AudioRecord attempt failed (source=" + source + ", rate=" + rate + ")", e);
                    if (r != null) {
                        try {
                            r.release();
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
        }

        if (chosen == null) {
            Log.w(TAG, "No usable microphone configuration: " + lastError);
            return lastError != null
                    ? resContext.getString(R.string.rx_err_start_failed_format, lastError)
                    : resContext.getString(R.string.rx_err_start_failed);
        }

        final AudioEffect[] localEffects = disableProcessing(chosen, chosenConfig.source);
        record = chosen;
        config = chosenConfig;
        running = true;
        final long gen = ++generation;
        final AudioRecord localRecord = chosen;
        final Config localConfig = chosenConfig;
        callback = cb;
        thread = new Thread(() -> loop(localRecord, localConfig, localEffects, cb, gen), "tone-rx");
        thread.start();
        return null;
    }

    public void setFrequency(int hz) {
        setFrequencyHz(hz);
    }

    /** Retunes the lock-in with fractional-hertz precision (used by automatic detection). */
    public void setFrequencyHz(double hz) {
        synchronized (lock) {
            frequencyHz = Math.max(20.0, Math.min(20000.0, hz));
        }
    }

    public void stop() {
        running = false;
        generation++;
        callback = null;
        autoEnabled = false;
        autoCallback = null;
        Thread t = thread;
        thread = null;
        if (t != null) {
            t.interrupt();
            try {
                t.join(400);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (t.isAlive()) {
                AudioRecord r = record;
                if (r != null) {
                    try {
                        r.stop(); // unblocks a pending read()
                    } catch (Exception ignored) {
                    }
                }
                try {
                    t.join(350);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private void loop(AudioRecord rec, Config cfg, AudioEffect[] effects, Callback cb, long gen) {
        final int sr = cfg.sampleRate;
        final int blockFrames = 1024; // ~21 ms at 48 kHz
        final short[] pcm = new short[blockFrames];
        // Publish at ~12 Hz; keep the interval an exact multiple of the read block.
        final int blocksPerPublish = Math.max(1, Math.round((sr / 12f) / blockFrames));
        final int publishInterval = blocksPerPublish * blockFrames;
        final double smoothingAlpha = 1.0 - Math.exp(-(publishInterval / (double) sr) / SMOOTHING_TAU_S);
        final double sqrt2 = Math.sqrt(2.0);

        double currentFreq = -1.0;
        ToneAutoDetector autoDetector = null;
        double phase = 0.0;
        double dPhase = 0.0;
        Butterworth lowPassI = null;
        Butterworth lowPassQ = null;
        double filteredI = 0.0;
        double filteredQ = 0.0;
        double smoothedPower = 0.0;
        int sincePublish = 0;
        boolean clipped = false;
        String error = null;

        try {
            while (running && gen == generation) {
                int n = rec.read(pcm, 0, blockFrames, AudioRecord.READ_BLOCKING);
                if (n < 0) {
                    error = resContext.getString(R.string.rx_err_read_format, n);
                    break;
                }
                if (n == 0) {
                    continue;
                }

                double freq = frequencyHz;
                if (freq != currentFreq) {
                    // Retune: new local oscillator phase and fresh IIRJ Butterworth filters.
                    currentFreq = freq;
                    phase = 0.0;
                    dPhase = TWO_PI * freq / sr;
                    lowPassI = new Butterworth();
                    lowPassI.lowPass(FILTER_ORDER, sr, CUTOFF_HZ);
                    lowPassQ = new Butterworth();
                    lowPassQ.lowPass(FILTER_ORDER, sr, CUTOFF_HZ);
                    filteredI = 0.0;
                    filteredQ = 0.0;
                    smoothedPower = 0.0;
                    sincePublish = 0;
                    clipped = false;
                }

                for (int k = 0; k < n; k++) {
                    short sample = pcm[k];
                    if (sample >= 32600 || sample <= -32600) {
                        clipped = true;
                    }
                    double x = sample / 32768.0;
                    double s = Math.sin(phase);
                    double c = Math.cos(phase);

                    // Quadrature lock-in mixing, then IIRJ 4th-order Butterworth baseband filters.
                    filteredI = lowPassI.filter(x * s);
                    filteredQ = lowPassQ.filter(x * c);

                    phase += dPhase;
                    if (phase >= TWO_PI) {
                        phase -= TWO_PI;
                    }
                }

                sincePublish += n;
                if (sincePublish >= publishInterval) {
                    sincePublish = 0;
                    // Smooth power (not amplitude) so the readout is steady while the
                    // steady-state amplitude 2 * sqrt(power) stays exact.
                    double power = filteredI * filteredI + filteredQ * filteredQ;
                    smoothedPower += smoothingAlpha * (power - smoothedPower);
                    double amp = 2.0 * Math.sqrt(Math.max(0.0, smoothedPower));
                    double db = 20.0 * Math.log10(Math.max(amp, FLOOR_AMPLITUDE) / sqrt2);
                    if (db < -120.0) {
                        db = -120.0;
                    }
                    double phaseRad = Math.atan2(filteredQ, filteredI);
                    if (running && gen == generation) {
                        cb.onReading(amp, db, phaseRad, clipped);
                    }
                    clipped = false;
                }

                // Optional automatic frequency + waveform analysis (JTransforms FFT).
                if (autoEnabled) {
                    if (autoDetector == null) {
                        autoDetector = new ToneAutoDetector(sr);
                    }
                    autoDetector.setPreferredFrequency(autoPreferredFreq, autoPreferredTolHz);
                    ToneAutoDetector.Result autoResult = autoDetector.addSamples(pcm, n);
                    if (autoResult != null) {
                        AutoCallback acb = autoCallback;
                        if (running && gen == generation && acb != null) {
                            acb.onAutoResult(autoResult);
                        }
                    }
                } else if (autoDetector != null) {
                    autoDetector = null;
                }
            }
        } catch (Throwable e) {
            if (gen == generation) {
                error = resContext.getString(R.string.rx_err_loop_format, String.valueOf(e.getMessage()));
            }
            Log.w(TAG, "RX loop error", e);
        } finally {
            if (gen == generation) {
                running = false;
                autoEnabled = false;
                autoCallback = null;
            }
            for (AudioEffect fx : effects) {
                try {
                    fx.release();
                } catch (Exception ignored) {
                }
            }
            try {
                rec.stop();
            } catch (Exception ignored) {
            }
            try {
                rec.release();
            } catch (Exception ignored) {
            }
            if (record == rec) {
                record = null;
            }
            if (error != null && gen == generation && cb != null) {
                cb.onError(error);
            }
        }
    }

    /**
     * For processed sources, explicitly turn off AGC / noise suppression / echo
     * cancellation when the device exposes those effects. UNPROCESSED bypasses
     * them by design.
     */
    private static AudioEffect[] disableProcessing(AudioRecord rec, int source) {
        if (source == MediaRecorder.AudioSource.UNPROCESSED) {
            return new AudioEffect[0];
        }
        List<AudioEffect> list = new ArrayList<>();
        int session = rec.getAudioSessionId();
        try {
            AutomaticGainControl agc = AutomaticGainControl.create(session);
            if (agc != null) {
                try {
                    agc.setEnabled(false);
                } catch (Exception ignored) {
                }
                list.add(agc);
            }
        } catch (Exception e) {
            Log.w(TAG, "AGC unavailable", e);
        }
        try {
            NoiseSuppressor ns = NoiseSuppressor.create(session);
            if (ns != null) {
                try {
                    ns.setEnabled(false);
                } catch (Exception ignored) {
                }
                list.add(ns);
            }
        } catch (Exception e) {
            Log.w(TAG, "NoiseSuppressor unavailable", e);
        }
        try {
            AcousticEchoCanceler aec = AcousticEchoCanceler.create(session);
            if (aec != null) {
                try {
                    aec.setEnabled(false);
                } catch (Exception ignored) {
                }
                list.add(aec);
            }
        } catch (Exception e) {
            Log.w(TAG, "AEC unavailable", e);
        }
        return list.toArray(new AudioEffect[0]);
    }

    private String sourceLabel(int source) {
        switch (source) {
            case MediaRecorder.AudioSource.UNPROCESSED:
                return resContext.getString(R.string.source_unprocessed);
            case MediaRecorder.AudioSource.VOICE_RECOGNITION:
                return resContext.getString(R.string.source_voice_recognition);
            case MediaRecorder.AudioSource.MIC:
                return resContext.getString(R.string.source_mic);
            default:
                return "source " + source;
        }
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
