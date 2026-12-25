package com.bobo.desktop;

/** Waveform types and ideal shapes (values match the Android app and shared detector). */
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

    public static float shape(float cycles, int waveform) {
        float u = cycles - (float) Math.floor(cycles);
        switch (clamp(waveform)) {
            case TRIANGLE:
                if (u < 0.25f) return 4f * u;
                if (u < 0.75f) return 2f - 4f * u;
                return 4f * u - 4f;
            case SQUARE:
                return u < 0.5f ? 1f : -1f;
            case SAWTOOTH:
                return u < 0.5f ? 2f * u : 2f * u - 2f;
            case SINE:
            default:
                return (float) Math.sin(2.0 * Math.PI * u);
        }
    }
}
