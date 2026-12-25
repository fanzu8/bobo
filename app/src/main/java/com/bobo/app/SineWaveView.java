package com.bobo.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;
import android.view.View;

/**
 * Small illustrative oscilloscope for the transmit mode. The cycle count hints at
 * the selected frequency, and the wave scrolls while the tone is playing.
 */
public class SineWaveView extends View {

    private final Paint axisPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path wavePath = new Path();

    private final int accent;
    private final int dim;
    private final float density;
    private final Context context;

    private int frequencyHz = 1000;
    private float amplitude01 = 0.5f;
    private int waveform = Waveforms.SINE;
    private boolean running = false;
    private long runningSinceMs = 0;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running || !isAttachedToWindow()) {
                return;
            }
            invalidate();
            postOnAnimation(this);
        }
    };

    public SineWaveView(Context context, int accent) {
        super(context);
        this.context = context;
        this.accent = accent;
        this.dim = Ui.DIM;
        this.density = context.getResources().getDisplayMetrics().density;

        axisPaint.setStyle(Paint.Style.STROKE);
        axisPaint.setStrokeWidth(dp(1));
        axisPaint.setColor(0xFF223247);

        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeCap(Paint.Cap.ROUND);
        glowPaint.setStrokeJoin(Paint.Join.ROUND);
        glowPaint.setStrokeWidth(dp(7));
        glowPaint.setColor(Ui.withAlpha(accent, 38));

        wavePaint.setStyle(Paint.Style.STROKE);
        wavePaint.setStrokeCap(Paint.Cap.ROUND);
        wavePaint.setStrokeJoin(Paint.Join.ROUND);
        wavePaint.setStrokeWidth(dp(2.2f));
        wavePaint.setColor(accent);

        labelPaint.setTextSize(Ui.sp(context, 11));
        labelPaint.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));

        dotPaint.setStyle(Paint.Style.FILL);
    }

    private float dp(float v) {
        return v * density;
    }

    public void setState(int frequencyHz, float amplitude01, boolean running, int waveform) {
        boolean wasRunning = this.running;
        this.frequencyHz = Math.max(20, Math.min(20000, frequencyHz));
        this.amplitude01 = Math.max(0f, Math.min(1f, amplitude01));
        this.waveform = Waveforms.clamp(waveform);
        this.running = running;
        if (running && !wasRunning) {
            runningSinceMs = SystemClock.uptimeMillis();
            removeCallbacks(tick);
            if (isAttachedToWindow()) {
                postOnAnimation(tick);
            }
        } else if (!running && wasRunning) {
            removeCallbacks(tick);
        }
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (running) {
            runningSinceMs = SystemClock.uptimeMillis();
            removeCallbacks(tick);
            postOnAnimation(tick);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        float labelY = dp(12);
        float dotX = dp(6);
        dotPaint.setColor(running ? accent : dim);
        canvas.drawCircle(dotX, labelY - dp(4), dp(3), dotPaint);
        labelPaint.setColor(running ? accent : dim);
        String label = context.getString(
                running ? R.string.tx_preview_running_format : R.string.tx_preview_idle_format,
                frequencyHz, Waveforms.label(context, waveform));
        canvas.drawText(label, dp(15), labelY, labelPaint);

        float left = dp(2);
        float right = w - dp(2);
        float top = dp(24);
        float bottom = h - dp(3);
        float mid = (top + bottom) / 2f;
        float halfHeight = (bottom - top) / 2f * 0.86f;

        canvas.drawLine(left, mid, right, mid, axisPaint);

        float logPos = (float) (Math.log((double) frequencyHz / 20.0) / Math.log(1000.0));
        int cycles = Math.round(2f + 4f * Math.max(0f, Math.min(1f, logPos))); // 2..6 cycles across the view
        float phase = 0f;
        if (running) {
            double seconds = (SystemClock.uptimeMillis() - runningSinceMs) / 1000.0;
            phase = (float) ((seconds * 2.0 * Math.PI / 3.0) % (2.0 * Math.PI));
        }
        float amp = halfHeight * amplitude01;

        wavePath.reset();
        boolean sharp = waveform == Waveforms.SQUARE || waveform == Waveforms.SAWTOOTH;
        int steps = Math.max(96, (int) ((right - left) / dp(sharp ? 0.8f : 1.5f)));
        float phaseCycles = phase / (float) (2.0 * Math.PI);
        for (int i = 0; i <= steps; i++) {
            float t = i / (float) steps;
            float x = left + (right - left) * t;
            float value = Waveforms.shape(cycles * t - phaseCycles, waveform);
            float y = mid - amp * value;
            if (i == 0) {
                wavePath.moveTo(x, y);
            } else {
                wavePath.lineTo(x, y);
            }
        }
        canvas.drawPath(wavePath, glowPaint);
        canvas.drawPath(wavePath, wavePaint);
    }
}
