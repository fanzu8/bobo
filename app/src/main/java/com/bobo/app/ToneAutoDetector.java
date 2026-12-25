package com.bobo.app;

import org.apache.commons.math3.stat.descriptive.rank.Median;
import org.jtransforms.fft.DoubleFFT_1D;

import java.util.Arrays;
import java.util.Locale;

/**
 * Automatic detection of the dominant tone frequency and its typical waveform.
 *
 * <p>FFT and spectrum computation are delegated to JTransforms; the noise floor
 * estimate uses Apache Commons Math's Median. On top of the library FFT this
 * class applies a standard peak-picking + harmonic-template classifier:
 * <ul>
 *   <li>fundamental frequency: strongest peak refined by parabolic interpolation
 *       on the log spectrum, with sub-harmonic checks to avoid locking onto a
 *       strong 2nd/3rd/5th harmonic;</li>
 *   <li>waveform: harmonic amplitude ratios 2f..7f relative to the fundamental
 *       are compared with the textbook templates for square (odd 1/3, 1/5, 1/7),
 *       triangle (odd 1/9, 1/25, 1/49), sawtooth (all 1/n: 1/2, 1/3, ..., 1/7)
 *       and sine (no significant harmonics), giving a softmax confidence.</li>
 * </ul>
 * The detector is pure Java and runs on the audio thread; it is fed PCM blocks
 * by {@link ToneReceiver}.
 */
public final class ToneAutoDetector {

    public static final int WAVE_UNKNOWN = -1;
    public static final int WAVE_SINE = Waveforms.SINE;
    public static final int WAVE_TRIANGLE = Waveforms.TRIANGLE;
    public static final int WAVE_SQUARE = Waveforms.SQUARE;
    public static final int WAVE_SAWTOOTH = Waveforms.SAWTOOTH;

    private static final int WINDOW_SIZE = 16384; // ~341 ms at 48 kHz
    private static final int FFT_SIZE = 32768;    // 2x zero padding, ~1.46 Hz bins at 48 kHz
    private static final int HOP_SIZE = 8192;     // a new result every ~171 ms at 48 kHz
    private static final int MAX_PEAKS = 16;
    private static final double MIN_FREQ = 20.0;
    private static final double MAX_FREQ = 20000.0;
    private static final double MIN_SNR_AMPLITUDE = 8.0; // peak / median noise, about 18 dB
    private static final double HARMONIC_FLOOR = 0.015;   // -36.5 dB template floor
    private static final double CLASS_SIGMA_DB = 4.5;     // softmax width over template errors
    private static final double MIN_CLASS_CONFIDENCE = 0.35;

    private static final double[] HANN = new double[WINDOW_SIZE];
    private static final double HANN_SUM;
    private static final int[] HARMONICS = {2, 3, 4, 5, 6, 7};
    private static final double[][] TEMPLATES = {
            // sine, triangle, square, sawtooth: expected ratios for 2f, 3f, 4f, 5f, 6f, 7f
            {HARMONIC_FLOOR, HARMONIC_FLOOR, HARMONIC_FLOOR, HARMONIC_FLOOR, HARMONIC_FLOOR, HARMONIC_FLOOR},
            {HARMONIC_FLOOR, 1.0 / 9.0, HARMONIC_FLOOR, 1.0 / 25.0, HARMONIC_FLOOR, 1.0 / 49.0},
            {HARMONIC_FLOOR, 1.0 / 3.0, HARMONIC_FLOOR, 1.0 / 5.0, HARMONIC_FLOOR, 1.0 / 7.0},
            {1.0 / 2.0, 1.0 / 3.0, 1.0 / 4.0, 1.0 / 5.0, 1.0 / 6.0, 1.0 / 7.0}
    };
    private static final String[] TEMPLATE_NAMES = {"SINE", "TRIANGLE", "SQUARE", "SAWTOOTH"};

    static {
        double sum = 0.0;
        for (int i = 0; i < WINDOW_SIZE; i++) {
            HANN[i] = 0.5 - 0.5 * Math.cos(2.0 * Math.PI * i / (WINDOW_SIZE - 1));
            sum += HANN[i];
        }
        HANN_SUM = sum;
    }

    public static final class Result {
        /** Refined fundamental frequency in Hz, or 0 when no tone was found. */
        public final double frequencyHz;
        /** {@link #WAVE_SINE}, {@link #WAVE_TRIANGLE}, {@link #WAVE_SQUARE}, {@link #WAVE_SAWTOOTH} or {@link #WAVE_UNKNOWN}. */
        public final int waveform;
        /** 0..1 classification confidence. */
        public final double confidence;
        /** Fundamental peak amplitude divided by median spectral noise, in dB. */
        public final double snrDb;
        public final double ratio2;
        public final double ratio3;
        public final double ratio4;
        public final double ratio5;
        public final double ratio6;
        public final double ratio7;
        /** True when at least one harmonic (2f..7f) lies inside the measured band. */
        public final boolean harmonicsMeasured;

        Result(double frequencyHz, int waveform, double confidence, double snrDb,
               double ratio2, double ratio3, double ratio4, double ratio5, double ratio6,
               double ratio7, boolean harmonicsMeasured) {
            this.frequencyHz = frequencyHz;
            this.waveform = waveform;
            this.confidence = confidence;
            this.snrDb = snrDb;
            this.ratio2 = ratio2;
            this.ratio3 = ratio3;
            this.ratio4 = ratio4;
            this.ratio5 = ratio5;
            this.ratio6 = ratio6;
            this.ratio7 = ratio7;
            this.harmonicsMeasured = harmonicsMeasured;
        }

        @Override
        public String toString() {
            return String.format(Locale.US,
                    "Result{f=%.2fHz, wave=%s, conf=%.2f, snr=%.1fdB, r2=%.3f, r3=%.3f, r4=%.3f, r5=%.3f, r6=%.3f, r7=%.3f, harm=%s}",
                    frequencyHz, waveform == WAVE_UNKNOWN ? "UNKNOWN" : TEMPLATE_NAMES[waveform],
                    confidence, snrDb, ratio2, ratio3, ratio4, ratio5, ratio6, ratio7,
                    harmonicsMeasured);
        }
    }

    private final int sampleRate;
    private final int maxBin;
    private final int minBin;
    private final int noiseStartBin;
    private final int noiseEndBin;
    private final double binHz;
    private final double[] ring = new double[WINDOW_SIZE];
    private final double[] fftBuffer = new double[2 * FFT_SIZE];
    private final double[] magnitudes = new double[FFT_SIZE / 2 + 1];
    private final double[] noiseArea = new double[FFT_SIZE / 2 + 1];
    private final DoubleFFT_1D fft;

    private int ringPos = 0;
    private long totalSamples = 0;
    private int samplesSinceAnalysis = 0;
    private double preferredFreq = 0.0;
    private double preferredToleranceHz = 0.0;

    public ToneAutoDetector(int sampleRate) {
        this.sampleRate = sampleRate;
        this.binHz = (double) sampleRate / FFT_SIZE;
        this.minBin = Math.max(2, (int) Math.ceil(MIN_FREQ / binHz));
        this.maxBin = Math.min(FFT_SIZE / 2 - 2,
                (int) Math.floor(Math.min(MAX_FREQ, 0.48 * sampleRate) / binHz));
        this.noiseStartBin = Math.max(minBin, (int) Math.ceil(100.0 / binHz));
        this.noiseEndBin = maxBin;
        this.fft = new DoubleFFT_1D(FFT_SIZE);
    }

    public void reset() {
        ringPos = 0;
        totalSamples = 0;
        samplesSinceAnalysis = 0;
    }

    /**
     * Optional LOOP-mode hint: when freqHz > 0, peak picking is restricted to the
     * strongest local peak within toleranceHz of that frequency, so ambient hum
     * cannot hijack the automatic detection away from the transmitted tone.
     * Pass 0 to return to unrestricted global peak picking (RX auto mode).
     */
    public void setPreferredFrequency(double freqHz, double toleranceHz) {
        this.preferredFreq = freqHz > 0.0 ? freqHz : 0.0;
        this.preferredToleranceHz = Math.max(0.0, toleranceHz);
    }

    /**
     * Feeds PCM samples (16-bit full scale) and returns a detection result when a
     * new analysis window is ready, otherwise null.
     */
    public Result addSamples(short[] pcm, int length) {
        if (length <= 0) {
            return null;
        }
        for (int i = 0; i < length; i++) {
            ring[ringPos] = pcm[i] / 32768.0;
            ringPos++;
            if (ringPos == WINDOW_SIZE) {
                ringPos = 0;
            }
        }
        totalSamples += length;
        samplesSinceAnalysis += length;
        if (totalSamples < WINDOW_SIZE || samplesSinceAnalysis < HOP_SIZE) {
            return null;
        }
        samplesSinceAnalysis = 0;
        return analyze();
    }

    private Result analyze() {
        // Copy the newest WINDOW_SIZE samples in chronological order and apply a Hann window.
        Arrays.fill(fftBuffer, 0.0);
        int idx = ringPos; // oldest sample in the full ring is the next write position
        for (int i = 0; i < WINDOW_SIZE; i++) {
            fftBuffer[2 * i] = ring[idx] * HANN[i];
            idx++;
            if (idx == WINDOW_SIZE) {
                idx = 0;
            }
        }
        fft.complexForward(fftBuffer);

        // Peak amplitude spectrum (full-scale = 1.0), corrected for window coherent gain.
        final double scale = 2.0 / HANN_SUM;
        for (int k = minBin; k <= maxBin; k++) {
            double re = fftBuffer[2 * k];
            double im = fftBuffer[2 * k + 1];
            magnitudes[k] = Math.hypot(re, im) * scale;
        }

        // Robust noise floor: median of the magnitude spectrum from 100 Hz to 20 kHz.
        int noiseCount = 0;
        for (int k = noiseStartBin; k <= noiseEndBin; k++) {
            noiseArea[noiseCount++] = magnitudes[k];
        }
        double noiseFloor = noiseCount > 0
                ? new Median().evaluate(Arrays.copyOf(noiseArea, noiseCount))
                : 1e-12;
        noiseFloor = Math.max(noiseFloor, 1e-12);

        // Collect the strongest local maxima.
        int[] peakIndex = new int[MAX_PEAKS];
        double[] peakAmp = new double[MAX_PEAKS];
        int peakCount = 0;
        for (int k = minBin; k <= maxBin; k++) {
            double a = magnitudes[k];
            if (a < noiseFloor * 1.5 || a < magnitudes[k - 1] || a <= magnitudes[k + 1]) {
                continue;
            }
            int pos = peakCount;
            if (pos < MAX_PEAKS) {
                peakCount++;
            } else if (a <= peakAmp[MAX_PEAKS - 1]) {
                continue;
            } else {
                pos = MAX_PEAKS - 1;
            }
            while (pos > 0 && peakAmp[pos - 1] < a) {
                peakAmp[pos] = peakAmp[pos - 1];
                peakIndex[pos] = peakIndex[pos - 1];
                pos--;
            }
            peakAmp[pos] = a;
            peakIndex[pos] = k;
        }

        if (peakCount == 0) {
            return emptyResult(0.0, 1.0);
        }

        int topPos = 0;
        if (preferredFreq > 0.0) {
            // LOOP mode: pick the strongest peak close to the transmit frequency.
            int best = -1;
            double bestAmp = -1.0;
            for (int p = 0; p < peakCount; p++) {
                double f = peakIndex[p] * binHz;
                if (Math.abs(f - preferredFreq) <= preferredToleranceHz && peakAmp[p] > bestAmp) {
                    bestAmp = peakAmp[p];
                    best = p;
                }
            }
            if (best < 0) {
                return emptyResult(0.0, 1.0);
            }
            topPos = best;
        } else {
            // Strongest peak; if it is a strong harmonic, step down to a real sub-harmonic peak.
            for (int iter = 0; iter < 3; iter++) {
                boolean descended = false;
                int topIdx = peakIndex[topPos];
                double topAmp = peakAmp[topPos];
                double topFreq = topIdx * binHz;
                for (int divisor = 2; divisor <= 6 && !descended; divisor++) {
                    double candidate = topFreq / divisor;
                    if (candidate < MIN_FREQ) {
                        continue;
                    }
                    double tolerance = Math.max(2.5 * binHz, 0.006 * candidate);
                    int best = -1;
                    double bestDist = tolerance;
                    for (int p = 0; p < peakCount; p++) {
                        if (p == topPos) {
                            continue;
                        }
                        double f = peakIndex[p] * binHz;
                        double dist = Math.abs(f - candidate);
                        if (dist < bestDist
                                && peakAmp[p] >= noiseFloor * 4.0
                                && peakAmp[p] >= 0.06 * topAmp) {
                            best = p;
                            bestDist = dist;
                        }
                    }
                    if (best >= 0) {
                        topPos = best;
                        descended = true;
                    }
                }
                if (!descended) {
                    break;
                }
            }
        }

        int topIdx = peakIndex[topPos];
        double topAmp = peakAmp[topPos];
        double snr = topAmp / noiseFloor;
        double snrDb = 20.0 * Math.log10(Math.max(snr, 1e-6));
        if (topAmp < noiseFloor * MIN_SNR_AMPLITUDE) {
            return emptyResult(snrDb, topAmp / noiseFloor);
        }

        // Parabolic interpolation on the log spectrum around the fundamental peak.
        double delta = 0.0;
        if (topIdx > minBin && topIdx < maxBin) {
            double a = magnitudes[topIdx - 1];
            double b = magnitudes[topIdx];
            double c = magnitudes[topIdx + 1];
            if (a > 0.0 && b > 0.0 && c > 0.0) {
                double la = Math.log(a);
                double lb = Math.log(b);
                double lc = Math.log(c);
                double denom = la - 2.0 * lb + lc;
                if (denom < -1e-12) {
                    delta = 0.5 * (la - lc) / denom;
                    delta = Math.max(-1.0, Math.min(1.0, delta));
                }
            }
        }
        double f0 = (topIdx + delta) * binHz;
        f0 = Math.max(MIN_FREQ, Math.min(MAX_FREQ, f0));

        // Measure harmonics 2f..7f and classify against harmonic templates.
        double[] ratios = new double[HARMONICS.length];
        Arrays.fill(ratios, HARMONIC_FLOOR);
        boolean[] available = new boolean[HARMONICS.length];
        int availableCount = 0;
        final double harmonicLimit = 0.45 * sampleRate;
        for (int h = 0; h < HARMONICS.length; h++) {
            double fh = f0 * HARMONICS[h];
            if (fh > harmonicLimit) {
                continue;
            }
            available[h] = true;
            availableCount++;
            int center = (int) Math.round(fh / binHz);
            int lo = Math.max(topIdx + 2, center - 2);
            int hi = Math.min(maxBin, center + 2);
            double harmonicAmp = 0.0;
            for (int k = lo; k <= hi; k++) {
                harmonicAmp = Math.max(harmonicAmp, magnitudes[k]);
            }
            if (harmonicAmp >= noiseFloor * 2.5) {
                ratios[h] = Math.max(HARMONIC_FLOOR, harmonicAmp / topAmp);
            }
        }

        if (availableCount == 0) {
            // Fundamental is above ~10.8 kHz: no 2f..7f harmonic fits under 21.6 kHz.
            return new Result(f0, WAVE_UNKNOWN, 0.0, snrDb,
                    ratios[0], ratios[1], ratios[2], ratios[3], ratios[4], ratios[5], false);
        }

        int classes = TEMPLATES.length;
        double[] errors = new double[classes];
        for (int t = 0; t < classes; t++) {
            double sum = 0.0;
            for (int h = 0; h < HARMONICS.length; h++) {
                if (!available[h]) {
                    continue;
                }
                double target = Math.max(TEMPLATES[t][h], HARMONIC_FLOOR);
                double e = 20.0 * Math.log10(ratios[h] / target);
                sum += e * e;
            }
            errors[t] = Math.sqrt(sum / availableCount);
        }
        double[] weights = new double[classes];
        double weightSum = 0.0;
        for (int t = 0; t < classes; t++) {
            weights[t] = Math.exp(-(errors[t] * errors[t]) / (2.0 * CLASS_SIGMA_DB * CLASS_SIGMA_DB));
            weightSum += weights[t];
        }
        int best = 0;
        for (int t = 1; t < classes; t++) {
            if (errors[t] < errors[best]) {
                best = t;
            }
        }
        double probability = weights[best] / Math.max(weightSum, 1e-12);
        double quality = Math.max(0.25, Math.min(1.0, (snrDb - 12.0) / 18.0));
        double confidence = probability * quality;
        int waveform = confidence >= MIN_CLASS_CONFIDENCE ? best : WAVE_UNKNOWN;

        return new Result(f0, waveform, confidence, snrDb,
                ratios[0], ratios[1], ratios[2], ratios[3], ratios[4], ratios[5], true);
    }

    private Result emptyResult(double snrDb, double ignored) {
        return new Result(0.0, WAVE_UNKNOWN, 0.0, snrDb,
                0.0, 0.0, 0.0, 0.0, 0.0, 0.0, false);
    }
}
