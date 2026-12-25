package com.bobo.desktop;

import com.bobo.app.ToneAutoDetector;
import uk.me.berndporr.iirj.Butterworth;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.LineUnavailableException;
import javax.sound.sampled.SourceDataLine;
import javax.sound.sampled.TargetDataLine;

/**
 * macOS/Java Sound implementation of the bobo transmitter and lock-in receiver.
 * The DSP constants match the Android version (48 kHz, 4th-order Butterworth
 * 2.5 Hz, 0.4 s power smoothing, 11.72 Hz reading publication, shared FFT
 * automatic frequency/waveform detector).
 */
public final class AudioEngine {

    public static final int SAMPLE_RATE = 48000;
    private static final double TWO_PI = 2.0 * Math.PI;
    private static final double FLOOR_AMPLITUDE = 1.4143e-6;
    private static final double CUTOFF_HZ = 2.5;
    private static final double SMOOTHING_TAU_S = 0.4;
    private static final int FILTER_ORDER = 4;
    private static final int TABLE_SIZE = 1024;
    private static final int SIN_LUT_SIZE = 4096;
    private static final int SIN_LUT_MASK = SIN_LUT_SIZE - 1;
    private static final float[] SIN_LUT = new float[SIN_LUT_SIZE];

    static {
        for (int i = 0; i < SIN_LUT_SIZE; i++) {
            SIN_LUT[i] = (float) Math.sin(TWO_PI * i / SIN_LUT_SIZE);
        }
    }

    public interface TxListener {
        void onError(String message);
    }

    public interface RxListener {
        void onReading(double amplitude, double db, double phaseRad, boolean clipping);

        void onAuto(ToneAutoDetector.Result result);

        void onError(String message);
    }

    private final AudioFormat format = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);

    // ---- TX state ----
    private volatile boolean txRunning;
    private volatile int txFrequency = 1024;
    private volatile int txAmplitudePct = 50;
    private volatile int txWaveform = Waveforms.SINE;
    private volatile long txGen = 0;
    private volatile SourceDataLine txLine;
    private volatile Thread txThread;
    private volatile TxListener txListener;

    // ---- RX state ----
    private volatile boolean rxRunning;
    private volatile double rxFrequency = 1024.0;
    private volatile boolean rxAutoEnabled;
    private volatile double rxAutoPreferred = 0.0;
    private volatile double rxAutoTol = 0.0;
    private volatile long rxGen = 0;
    private volatile TargetDataLine rxLine;
    private volatile Thread rxThread;
    private volatile RxListener rxListener;

    public boolean isTxRunning() {
        return txRunning;
    }

    public boolean isRxRunning() {
        return rxRunning;
    }

    public int getSampleRate() {
        return SAMPLE_RATE;
    }

    public synchronized String startTx(int frequencyHz, int amplitudePercent, int waveform, TxListener listener) {
        stopTx();
        txFrequency = clampInt(frequencyHz, 20, 20000);
        txAmplitudePct = clampInt(amplitudePercent, 0, 100);
        txWaveform = Waveforms.clamp(waveform);
        txListener = listener;
        final long gen = ++txGen;
        try {
            DataLine.Info info = new DataLine.Info(SourceDataLine.class, format);
            if (!AudioSystem.isLineSupported(info)) {
                return "No supported 48 kHz audio output line";
            }
            SourceDataLine line = (SourceDataLine) AudioSystem.getLine(info);
            line.open(format, 8192);
            line.start();
            txLine = line;
            txRunning = true;
            Thread th = new Thread(() -> txLoop(line, gen), "bobo-tx");
            th.setDaemon(true);
            txThread = th;
            th.start();
            return null;
        } catch (Exception e) {
            txRunning = false;
            return shortError(e);
        }
    }

    public void setTxFrequency(int hz) {
        txFrequency = clampInt(hz, 20, 20000);
    }

    public void setTxAmplitude(int percent) {
        txAmplitudePct = clampInt(percent, 0, 100);
    }

    public void setTxWaveform(int waveform) {
        txWaveform = Waveforms.clamp(waveform);
    }

    public synchronized void stopTx() {
        txRunning = false;
        Thread th = txThread;
        SourceDataLine line = txLine;
        if (th != null && th.isAlive()) {
            th.interrupt();
            try {
                th.join(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (th != null && th.isAlive() && line != null) {
            try {
                line.stop();
                line.flush();
                line.close();
            } catch (Exception ignored) {
            }
            try {
                th.join(300);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        txThread = null;
        txLine = null;
        txRunning = false;
    }

    private void txLoop(SourceDataLine line, long gen) {
        final int chunkFrames = SAMPLE_RATE / 100; // 10 ms
        final byte[] out = new byte[chunkFrames * 2];
        final float rampStep = 1f / (0.012f * SAMPLE_RATE);
        final float[] table = new float[TABLE_SIZE + 1];
        int tableWave = -1;
        int tableFreq = -1;
        double phase = 0.0;
        float currentGain = 0f;
        String error = null;
        try {
            while (txRunning && gen == txGen) {
                int freq = txFrequency;
                int wave = txWaveform;
                float targetGain = txAmplitudePct / 100f;
                if (wave != Waveforms.SINE && (wave != tableWave || freq != tableFreq)) {
                    buildWaveTable(wave, freq, SAMPLE_RATE, table);
                    tableWave = wave;
                    tableFreq = freq;
                }
                double phaseInc = TWO_PI * freq / SAMPLE_RATE;
                for (int i = 0; i < chunkFrames; i++) {
                    if (currentGain < targetGain) {
                        currentGain = Math.min(targetGain, currentGain + rampStep);
                    } else if (currentGain > targetGain) {
                        currentGain = Math.max(targetGain, currentGain - rampStep);
                    }
                    float v = (float) (oscillate(wave, phase, table) * currentGain);
                    short s = (short) Math.max(-32768, Math.min(32767, Math.round(v * 32767f)));
                    out[2 * i] = (byte) (s & 0xFF);
                    out[2 * i + 1] = (byte) ((s >> 8) & 0xFF);
                    phase += phaseInc;
                    if (phase >= TWO_PI) phase -= TWO_PI;
                }
                line.write(out, 0, out.length);
            }
            if (error == null && currentGain > 0f) {
                // Short fade-out to avoid clicks on stop.
                int fadeFrames = Math.min(SAMPLE_RATE / 50, 960); // 20 ms
                int freq = txFrequency;
                int wave = txWaveform;
                if (wave != Waveforms.SINE && (wave != tableWave || freq != tableFreq)) {
                    buildWaveTable(wave, freq, SAMPLE_RATE, table);
                }
                double phaseInc = TWO_PI * freq / SAMPLE_RATE;
                float step = currentGain / fadeFrames;
                byte[] fade = new byte[fadeFrames * 2];
                for (int i = 0; i < fadeFrames; i++) {
                    float v = (float) (oscillate(wave, phase, table) * currentGain);
                    short s = (short) Math.max(-32768, Math.min(32767, Math.round(v * 32767f)));
                    fade[2 * i] = (byte) (s & 0xFF);
                    fade[2 * i + 1] = (byte) ((s >> 8) & 0xFF);
                    phase += phaseInc;
                    if (phase >= TWO_PI) phase -= TWO_PI;
                    currentGain = Math.max(0f, currentGain - step);
                }
                line.write(fade, 0, fade.length);
            }
            try {
                line.drain();
            } catch (Exception ignored) {
            }
        } catch (Throwable e) {
            if (txRunning && gen == txGen) {
                error = shortError(e);
            }
        } finally {
            try {
                line.stop();
                line.flush();
                line.close();
            } catch (Exception ignored) {
            }
            if (gen == txGen) {
                txRunning = false;
                txLine = null;
            }
            if (error != null && gen == txGen) {
                TxListener l = txListener;
                if (l != null) l.onError(error);
            }
        }
    }

    private static double oscillate(int wave, double phase, float[] table) {
        if (wave == Waveforms.SINE) {
            return Math.sin(phase);
        }
        double pos = phase * (TABLE_SIZE / TWO_PI);
        int idx = (int) pos;
        if (idx < 0) idx = 0;
        else if (idx >= TABLE_SIZE) idx = TABLE_SIZE - 1;
        double frac = pos - idx;
        double a = table[idx];
        double b = table[idx + 1];
        return a + (b - a) * frac;
    }

    private static void buildWaveTable(int wave, int freq, int sr, float[] table) {
        final int n = TABLE_SIZE;
        int rawMaxHarmonic = Math.max(1, (int) Math.floor(0.45 * sr / Math.max(1, freq)));
        boolean saw = wave == Waveforms.SAWTOOTH;
        double peak = 0.0;
        if (saw) {
            int maxHarmonic = Math.min(rawMaxHarmonic, 127);
            for (int j = 0; j < n; j++) {
                double sum = 0.0;
                for (int h = 1; h <= maxHarmonic; h++) {
                    int idx = (j * h * (SIN_LUT_SIZE / TABLE_SIZE)) & SIN_LUT_MASK;
                    double s = SIN_LUT[idx];
                    sum += ((h & 1) == 1 ? 1.0 : -1.0) * s / h;
                }
                table[j] = (float) sum;
                peak = Math.max(peak, Math.abs(sum));
            }
        } else {
            int nyquistHarmonic = rawMaxHarmonic;
            if ((nyquistHarmonic & 1) == 0) nyquistHarmonic--;
            nyquistHarmonic = Math.max(1, nyquistHarmonic);
            boolean square = wave == Waveforms.SQUARE;
            int maxHarmonic = square ? Math.min(nyquistHarmonic, 127) : Math.min(nyquistHarmonic, 47);
            for (int j = 0; j < n; j++) {
                double sum = 0.0;
                int k = 0;
                for (int h = 1; h <= maxHarmonic; h += 2, k++) {
                    int idx = (j * h * (SIN_LUT_SIZE / TABLE_SIZE)) & SIN_LUT_MASK;
                    double s = SIN_LUT[idx];
                    if (square) sum += s / h;
                    else sum += ((k & 1) == 0 ? 1.0 : -1.0) * s / ((double) h * h);
                }
                table[j] = (float) sum;
                peak = Math.max(peak, Math.abs(sum));
            }
        }
        if (peak > 0.0) {
            float inv = (float) (1.0 / peak);
            for (int j = 0; j < n; j++) table[j] *= inv;
        }
        table[n] = table[0];
    }

    // ---------------------------------------------------------------------------------------------
    // Receiver
    // ---------------------------------------------------------------------------------------------

    public synchronized String startRx(double frequencyHz, RxListener listener) {
        stopRx();
        rxFrequency = Math.max(20.0, Math.min(20000.0, frequencyHz));
        rxListener = listener;
        final long gen = ++rxGen;
        try {
            DataLine.Info info = new DataLine.Info(TargetDataLine.class, format);
            if (!AudioSystem.isLineSupported(info)) {
                return "No supported 48 kHz microphone input line";
            }
            TargetDataLine line = (TargetDataLine) AudioSystem.getLine(info);
            line.open(format, SAMPLE_RATE * 2 * 120 / 1000);
            line.start();
            rxLine = line;
            rxRunning = true;
            Thread th = new Thread(() -> rxLoop(line, gen), "bobo-rx");
            th.setDaemon(true);
            rxThread = th;
            th.start();
            return null;
        } catch (Exception e) {
            rxRunning = false;
            return shortError(e);
        }
    }

    public void setRxFrequency(double hz) {
        rxFrequency = Math.max(20.0, Math.min(20000.0, hz));
    }

    public void setRxAuto(boolean enabled, double preferredFreq, double toleranceHz) {
        rxAutoEnabled = enabled;
        rxAutoPreferred = preferredFreq;
        rxAutoTol = toleranceHz;
    }

    public synchronized void stopRx() {
        rxRunning = false;
        TargetDataLine line = rxLine;
        if (line != null) {
            try {
                line.stop();
                line.flush();
                line.close();
            } catch (Exception ignored) {
            }
        }
        Thread th = rxThread;
        if (th != null && th.isAlive()) {
            th.interrupt();
            try {
                th.join(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        rxThread = null;
        rxLine = null;
        rxListener = null;
        rxRunning = false;
    }

    private void rxLoop(TargetDataLine line, long gen) {
        final int sr = SAMPLE_RATE;
        final int blockFrames = 1024;
        final byte[] in = new byte[blockFrames * 2];
        final short[] pcm = new short[blockFrames];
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
            while (rxRunning && gen == rxGen) {
                int n = line.read(in, 0, in.length);
                if (n < 0) {
                    if (rxRunning && gen == rxGen) error = "Microphone read failed (" + n + ")";
                    break;
                }
                if (n == 0) continue;
                int frames = n / 2;
                for (int i = 0; i < frames; i++) {
                    pcm[i] = (short) ((in[2 * i] & 0xFF) | (in[2 * i + 1] << 8));
                }
                double freq = rxFrequency;
                if (freq != currentFreq) {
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
                for (int k = 0; k < frames; k++) {
                    short sample = pcm[k];
                    if (sample >= 32600 || sample <= -32600) clipped = true;
                    double x = sample / 32768.0;
                    double s = Math.sin(phase);
                    double c = Math.cos(phase);
                    filteredI = lowPassI.filter(x * s);
                    filteredQ = lowPassQ.filter(x * c);
                    phase += dPhase;
                    if (phase >= TWO_PI) phase -= TWO_PI;
                }
                sincePublish += frames;
                if (sincePublish >= publishInterval) {
                    sincePublish = 0;
                    double power = filteredI * filteredI + filteredQ * filteredQ;
                    smoothedPower += smoothingAlpha * (power - smoothedPower);
                    double amp = 2.0 * Math.sqrt(Math.max(0.0, smoothedPower));
                    double db = 20.0 * Math.log10(Math.max(amp, FLOOR_AMPLITUDE) / sqrt2);
                    if (db < -120.0) db = -120.0;
                    double phaseRad = Math.atan2(filteredQ, filteredI);
                    RxListener l = rxListener;
                    if (rxRunning && gen == rxGen && l != null) {
                        l.onReading(amp, db, phaseRad, clipped);
                    }
                    clipped = false;
                }
                if (rxAutoEnabled) {
                    if (autoDetector == null) autoDetector = new ToneAutoDetector(sr);
                    autoDetector.setPreferredFrequency(rxAutoPreferred, rxAutoTol);
                    ToneAutoDetector.Result r = autoDetector.addSamples(pcm, frames);
                    if (r != null) {
                        RxListener l = rxListener;
                        if (rxRunning && gen == rxGen && l != null) l.onAuto(r);
                    }
                } else if (autoDetector != null) {
                    autoDetector = null;
                }
            }
        } catch (Throwable e) {
            if (rxRunning && gen == rxGen) error = shortError(e);
        } finally {
            try {
                line.stop();
                line.flush();
                line.close();
            } catch (Exception ignored) {
            }
            if (gen == rxGen) {
                rxRunning = false;
                rxLine = null;
            }
            if (error != null && gen == rxGen) {
                RxListener l = rxListener;
                if (l != null) l.onError(error);
            }
        }
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static String shortError(Throwable e) {
        String msg = e.getMessage();
        String name = e.getClass().getSimpleName();
        if (msg == null || msg.isBlank()) return name;
        return name + ": " + msg;
    }
}
