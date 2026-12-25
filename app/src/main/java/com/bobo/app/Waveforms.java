package com.bobo.app;

import android.content.Context;

/** Transmit waveform types and ideal shapes used by the preview. */
public final class Waveforms {

    public static final int SINE = 0;
    public static final int TRIANGLE = 1;
    public static final int SQUARE = 2;
    public static final int SAWTOOTH = 3;

    private Waveforms() {
    }

    public static int clamp(int waveform) {
        return Math.max(SINE, Math.min(SAWTOOTH, waveform));
    }

    public static String label(Context context, int waveform) {
        int res;
        switch (clamp(waveform)) {
            case TRIANGLE:
                res = R.string.wave_triangle;
                break;
            case SQUARE:
                res = R.string.wave_square;
                break;
            case SAWTOOTH:
                res = R.string.wave_sawtooth;
                break;
            case SINE:
            default:
                res = R.string.wave_sine;
                break;
        }
        return context.getString(res);
    }

    /** Longer menu label (e.g. 三角波 / Triangle wave). */
    public static String fullLabel(Context context, int waveform) {
        int res;
        switch (clamp(waveform)) {
            case TRIANGLE:
                res = R.string.wave_triangle_full;
                break;
            case SQUARE:
                res = R.string.wave_square_full;
                break;
            case SAWTOOTH:
                res = R.string.wave_sawtooth_full;
                break;
            case SINE:
            default:
                res = R.string.wave_sine_full;
                break;
        }
        return context.getString(res);
    }

    /**
     * Ideal periodic shape for the on-screen preview. Phase is in cycles and may
     * be any real number; all waveforms start from zero (triangle/sine/sawtooth)
     * or a positive level (square).
     */
    public static float shape(float cycles, int waveform) {
        float u = cycles - (float) Math.floor(cycles);
        switch (clamp(waveform)) {
            case TRIANGLE:
                if (u < 0.25f) {
                    return 4f * u;
                }
                if (u < 0.75f) {
                    return 2f - 4f * u;
                }
                return 4f * u - 4f;
            case SQUARE:
                return u < 0.5f ? 1f : -1f;
            case SAWTOOTH:
                // Rising ramp 0 -> +1, jump to -1, then -1 -> 0.
                return u < 0.5f ? 2f * u : 2f * u - 2f;
            case SINE:
            default:
                return (float) Math.sin(2.0 * Math.PI * u);
        }
    }
}
