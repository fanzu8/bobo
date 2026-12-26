package com.bobo.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;

import java.util.Locale;

/**
 * Oscilloscope-style display shared by the receiver and loopback modes.
 *
 * <p>Two series share one plot area and are colour-coded:
 * <ul>
 *   <li>left axis (waveform colour): the recovered 3-cycle sine / triangle /
 *       square at the locked frequency, with automatic vertical ranging in
 *       full-scale units;</li>
 *   <li>right axis (trend colour): the rolling dBFS level trend over the
 *       selected time window (15 s ... 24 h), automatically scaled from the
 *       visible samples and the optional baseline (drawn as a dashed line in
 *       a third colour).</li>
 * </ul>
 */
public class ScopeView extends View {

    private static final int H_DIVISIONS = 10;
    private static final int V_DIVISIONS = 4;
    private static final int CYCLES = 3;
    private static final float AXIS_GUTTER_DP = 38f;
    private static final int MAX_TREND_SAMPLES = 1020000; // > 24 h at ~11.7 readings/s (~4 MB)
    private static final double DEFAULT_TREND_RATE_HZ = 11.72;
    private static final double MIN_TREND_SPAN_DB = 10.0;
    private static final int TREND_COLOR = 0xFF4ADE80;
    private static final int CURRENT_COLOR = 0xFF7DD3FC;   // real-time dashed line
    private static final int BASELINE_COLOR = Ui.BASELINE_COLOR;  // muted gray-blue baseline dashed line

    private static final double[] RANGES = {
            2.0, 1.5, 1.0, 0.5, 0.2, 0.1, 0.05, 0.02, 0.01, 0.005, 0.002, 0.001,
            0.0005, 0.0002, 0.0001, 0.00005, 0.00002, 0.00001,
            0.000005, 0.000002, 0.000001
    };

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint axisPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rightLegendPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint leftAxisPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rightAxisPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trendPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trendDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trendHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emptyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint baselinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint currentLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint baselineLabelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nowLabelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint nowLabelHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path wavePath = new Path();
    private final Path trendPath = new Path();

    private final Context context;
    private final float density;
    private final int accent;

    // Waveform (left axis)
    private boolean hasSignal = false;
    private double amplitudeFs = 0.0;
    private double rangeFs = 1.0;
    private int frequencyHz = 1000;
    private int waveform = Waveforms.SINE;

    // Level / attenuation trend (right axis)
    private final float[] trend = new float[MAX_TREND_SAMPLES];
    private int trendHead = 0;
    private int trendCount = 0;
    private double trendWindowSeconds = 30.0;
    private double trendRateHz = DEFAULT_TREND_RATE_HZ;
    private double baselineDb = Double.NaN;

    public ScopeView(Context context, int accent) {
        super(context);
        this.context = context;
        this.accent = accent;
        this.density = context.getResources().getDisplayMetrics().density;

        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(dp(1));
        gridPaint.setColor(0xFF1C2B3E);

        axisPaint.setStyle(Paint.Style.STROKE);
        axisPaint.setStrokeWidth(dp(1.2f));
        axisPaint.setColor(0xFF2E435C);

        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeCap(Paint.Cap.ROUND);
        glowPaint.setStrokeJoin(Paint.Join.ROUND);
        glowPaint.setStrokeWidth(dp(6.5f));
        glowPaint.setColor(Ui.withAlpha(accent, 52));

        wavePaint.setStyle(Paint.Style.STROKE);
        wavePaint.setStrokeCap(Paint.Cap.ROUND);
        wavePaint.setStrokeJoin(Paint.Join.ROUND);
        wavePaint.setStrokeWidth(dp(2.4f));
        wavePaint.setColor(accent);

        rightLegendPaint.setTextSize(Ui.sp(context, 10.5f));
        rightLegendPaint.setColor(Ui.withAlpha(TREND_COLOR, 240));
        rightLegendPaint.setTextAlign(Paint.Align.RIGHT);
        rightLegendPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        leftAxisPaint.setTextSize(Ui.sp(context, 9.5f));
        leftAxisPaint.setColor(Ui.withAlpha(accent, 225));
        leftAxisPaint.setTextAlign(Paint.Align.RIGHT);
        leftAxisPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));

        rightAxisPaint.setTextSize(Ui.sp(context, 9.5f));
        rightAxisPaint.setColor(Ui.withAlpha(TREND_COLOR, 225));
        rightAxisPaint.setTextAlign(Paint.Align.LEFT);
        rightAxisPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));

        trendPaint.setStyle(Paint.Style.STROKE);
        trendPaint.setStrokeWidth(dp(1.8f));
        trendPaint.setStrokeCap(Paint.Cap.ROUND);
        trendPaint.setStrokeJoin(Paint.Join.ROUND);
        trendPaint.setColor(TREND_COLOR);

        trendDotPaint.setStyle(Paint.Style.FILL);
        trendDotPaint.setColor(TREND_COLOR);

        trendHaloPaint.setStyle(Paint.Style.FILL);
        trendHaloPaint.setColor(Ui.withAlpha(TREND_COLOR, 60));

        emptyPaint.setTextSize(Ui.sp(context, 12));
        emptyPaint.setColor(Ui.DIM);
        emptyPaint.setTextAlign(Paint.Align.CENTER);

        // Baseline: lighter colour + thinner stroke than the real-time level line.
        baselinePaint.setStyle(Paint.Style.STROKE);
        baselinePaint.setStrokeWidth(dp(0.9f));
        // Slightly transparent baseline (about 22 % see-through), thinner than the real-time line.
        baselinePaint.setColor(Ui.withAlpha(BASELINE_COLOR, 200));
        baselinePaint.setPathEffect(new DashPathEffect(new float[]{dp(4), dp(4)}, 0));

        currentLinePaint.setStyle(Paint.Style.STROKE);
        currentLinePaint.setStrokeWidth(dp(1.4f));
        currentLinePaint.setColor(CURRENT_COLOR);
        currentLinePaint.setPathEffect(new DashPathEffect(new float[]{dp(5), dp(4)}, 0));

        baselineLabelPaint.setTextSize(Ui.sp(context, 9.5f));
        baselineLabelPaint.setColor(Ui.withAlpha(BASELINE_COLOR, 225));
        baselineLabelPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));

        // Real-time delta label on the right of the plot: larger, red, with a dark halo.
        nowLabelPaint.setTextSize(Ui.sp(context, 15f));
        nowLabelPaint.setColor(Ui.DELTA_COLOR);
        nowLabelPaint.setTextAlign(Paint.Align.RIGHT);
        nowLabelPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        nowLabelHaloPaint.set(nowLabelPaint);
        nowLabelHaloPaint.setStyle(Paint.Style.STROKE);
        nowLabelHaloPaint.setStrokeWidth(dp(3.2f));
        nowLabelHaloPaint.setStrokeJoin(Paint.Join.ROUND);
        nowLabelHaloPaint.setColor(0xE60C1521);
    }

    private float dp(float v) {
        return v * density;
    }

    /** Clears the waveform trace (idle state); the level trend history is kept. */
    public void clear() {
        hasSignal = false;
        amplitudeFs = 0.0;
        invalidate();
    }

    /**
     * Updates the recovered waveform amplitude (peak, full-scale = 1.0), locked
     * frequency and detected waveform shape (sine / triangle / square).
     */
    public void setSignal(double amplitudeFs, int frequencyHz, int waveform) {
        this.hasSignal = true;
        this.amplitudeFs = Math.max(0.0, amplitudeFs);
        this.frequencyHz = Math.max(20, Math.min(20000, frequencyHz));
        this.waveform = Waveforms.clamp(waveform);
        this.rangeFs = chooseRange(this.amplitudeFs);
        invalidate();
    }

    /** Appends one dBFS level reading to the trend (right axis). */
    public void addLevelDb(double db) {
        trend[trendHead] = (float) Math.max(-140.0, Math.min(0.0, db));
        trendHead = (trendHead + 1) % MAX_TREND_SAMPLES;
        if (trendCount < MAX_TREND_SAMPLES) {
            trendCount++;
        }
        invalidate();
    }

    /** Pass null to clear the baseline shown on the right axis. */
    public void setBaseline(Double db) {
        baselineDb = db == null ? Double.NaN : db;
        invalidate();
    }

    private static String formatDbLabel(double v) {
        String s = String.format(Locale.US, "%.1f", v);
        return s.replace('-', '−');
    }

    private static String formatAbsValue(double value) {
        return String.format(Locale.US, "%.1f", Math.abs(value));
    }

    /** Clears the level trend samples. */
    public void resetTrend() {
        trendHead = 0;
        trendCount = 0;
        invalidate();
    }

    /** Selected visible time window for the trend (15 s ... 24 h). */
    public void setTrendWindowSeconds(double seconds) {
        trendWindowSeconds = Math.max(5.0, seconds);
        invalidate();
    }

    /** Actual publish rate of the receiver; used to map samples onto the time axis. */
    public void setTrendSampleRateHz(double rate) {
        if (rate > 1.0) {
            trendRateHz = rate;
        }
        invalidate();
    }

    /** Legend text moved below the plot: waveform shape, 3-cycle window and FS range. */
    public String getLegendText() {
        String legend = context.getString(R.string.scope_legend_format,
                shapeLabel(waveform), formatWindow(frequencyHz));
        if (hasSignal) {
            legend += " · ±" + formatRange(rangeFs) + " FS";
        }
        return legend;
    }

    /** Updates the legend state while idle (no waveform drawn yet). */
    public void setLegendState(int frequencyHz, int waveform) {
        this.frequencyHz = Math.max(20, Math.min(20000, frequencyHz));
        this.waveform = Waveforms.clamp(waveform);
        invalidate();
    }

    private static double chooseRange(double amplitude) {
        double needed = Math.max(amplitude, 1e-8) / 0.78;
        // Pick the smallest range that still fits the measured peak (with ~22 % headroom).
        for (int i = RANGES.length - 1; i >= 0; i--) {
            if (needed <= RANGES[i]) {
                return RANGES[i];
            }
        }
        return RANGES[0];
    }

    private static String formatRange(double r) {
        String s = String.format(Locale.US, "%.6f", r);
        s = s.replaceAll("0+$", "");
        if (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private String shapeLabel(int waveform) {
        switch (Waveforms.clamp(waveform)) {
            case Waveforms.TRIANGLE:
                return context.getString(R.string.scope_rec_triangle);
            case Waveforms.SQUARE:
                return context.getString(R.string.scope_rec_square);
            case Waveforms.SAWTOOTH:
                return context.getString(R.string.scope_rec_sawtooth);
            case Waveforms.SINE:
            default:
                return context.getString(R.string.scope_rec_sine);
        }
    }

    private static String formatWindow(double frequencyHz) {
        double windowMs = CYCLES * 1000.0 / frequencyHz;
        if (windowMs >= 1.0) {
            return String.format(Locale.US, "%.2f ms", windowMs);
        }
        return String.format(Locale.US, "%.0f µs", windowMs * 1000.0);
    }

    private static String trimZeros(String s) {
        if (s.indexOf('.') >= 0) {
            s = s.replaceAll("0+$", "");
            if (s.endsWith(".")) {
                s = s.substring(0, s.length() - 1);
            }
        }
        return s;
    }

    /** Signed left-axis tick label in full-scale units, e.g. +0.00025 / −0.0005. */
    private static String formatAxisValue(double v) {
        double a = Math.abs(v);
        if (a < 1e-12) {
            return "0";
        }
        String magnitude;
        if (a >= 1.0) {
            magnitude = trimZeros(String.format(Locale.US, "%.2f", a));
        } else if (a >= 0.001) {
            magnitude = trimZeros(String.format(Locale.US, "%.4f", a));
        } else if (a >= 1e-5) {
            magnitude = trimZeros(String.format(Locale.US, "%.7f", a));
        } else {
            magnitude = String.format(Locale.US, "%.1e", a).replace("e-0", "e-");
        }
        return (v > 0 ? "+" : "−") + magnitude;
    }

    private static String formatDbTick(double v, double step) {
        if (Math.abs(v) < 1e-9) {
            return "0";
        }
        String s = step < 1.0
                ? String.format(Locale.US, "%.1f", v)
                : String.format(Locale.US, "%.0f", v);
        return s.replace('-', '−');
    }

    private static double niceStep(double raw) {
        final double[] steps = {0.5, 1, 2, 3, 4, 5, 6, 8, 10, 15, 20, 25, 30, 40, 50, 100};
        for (double s : steps) {
            if (raw <= s) {
                return s;
            }
        }
        return 100.0;
    }

    private float yForDb(double db, float plotTop, float plotH, double topDb, double bottomDb) {
        double t = (topDb - db) / Math.max(1e-9, topDb - bottomDb);
        return plotTop + (float) (plotH * Math.max(0.0, Math.min(1.0, t)));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        // Top-right legend for the trend axis only; the waveform/period/range text is
        // shown below the plot together with the stability readout (see getLegendText()).
        float legendY = dp(12);
        canvas.drawText(context.getString(R.string.scope_trend_legend),
                w - dp(2), legendY, rightLegendPaint);

        float gutter = dp(AXIS_GUTTER_DP);
        float plotLeft = gutter;
        float plotRight = w - gutter;
        float plotTop = dp(24);
        float plotBottom = h - dp(9);
        float plotW = plotRight - plotLeft;
        float plotH = plotBottom - plotTop;
        if (plotW <= 0 || plotH <= 0) {
            return;
        }

        // Graticule
        for (int i = 0; i <= H_DIVISIONS; i++) {
            float x = plotLeft + plotW * i / H_DIVISIONS;
            canvas.drawLine(x, plotTop, x, plotBottom, i == H_DIVISIONS / 2 ? axisPaint : gridPaint);
        }
        for (int j = 0; j <= V_DIVISIONS; j++) {
            float y = plotTop + plotH * j / V_DIVISIONS;
            canvas.drawLine(plotLeft, y, plotRight, y, j == V_DIVISIONS / 2 ? axisPaint : gridPaint);
        }

        float midY = plotTop + plotH / 2f;

        // ----- Right axis: dBFS level / attenuation trend, auto-ranged on the visible window -----
        int windowSamples = Math.max(2, (int) Math.round(trendWindowSeconds * trendRateHz));
        int visible = Math.min(trendCount, windowSamples);
        if (visible > 0) {
            int startIdx = (trendHead - visible + MAX_TREND_SAMPLES * 2) % MAX_TREND_SAMPLES;
            double minDb = Double.MAX_VALUE;
            double maxDb = -Double.MAX_VALUE;
            // For very long windows (up to 24 h) subsample the auto-range scan so per-frame cost stays low.
            int rangeStride = Math.max(1, visible / 8192);
            for (int j = 0; j < visible; j += rangeStride) {
                double v = trend[(startIdx + j) % MAX_TREND_SAMPLES];
                if (v < minDb) {
                    minDb = v;
                }
                if (v > maxDb) {
                    maxDb = v;
                }
            }
            double newestValue = trend[(trendHead - 1 + MAX_TREND_SAMPLES) % MAX_TREND_SAMPLES];
            if (newestValue < minDb) {
                minDb = newestValue;
            }
            if (newestValue > maxDb) {
                maxDb = newestValue;
            }
            if (!Double.isNaN(baselineDb)) {
                double b = Math.max(-140.0, Math.min(0.0, baselineDb));
                if (b < minDb) {
                    minDb = b;
                }
                if (b > maxDb) {
                    maxDb = b;
                }
            }
            // Guarantee a minimum span so the auto range does not jump for tiny fluctuations.
            double span = maxDb - minDb;
            if (span < MIN_TREND_SPAN_DB) {
                double center = 0.5 * (maxDb + minDb);
                minDb = center - MIN_TREND_SPAN_DB / 2.0;
                maxDb = center + MIN_TREND_SPAN_DB / 2.0;
                span = MIN_TREND_SPAN_DB;
            }
            double pad = Math.max(0.5, span * 0.06);
            double step = niceStep((span + 2.0 * pad) / V_DIVISIONS);
            double bottomDb = Math.floor((minDb - pad) / step) * step;
            double topDb = bottomDb + step * V_DIVISIONS;

            // Real-time level: vertical-axis dashed line in the baseline colour at the newest
            // sample, labelled with the current value + Δ vs baseline.
            int newestIdxForLine = (trendHead - 1 + MAX_TREND_SAMPLES) % MAX_TREND_SAMPLES;
            double newestDb = trend[newestIdxForLine];
            float newestLineY = yForDb(newestDb, plotTop, plotH, topDb, bottomDb);

            // Baseline dashed line (same third colour, distinct from trend and waveform)
            if (!Double.isNaN(baselineDb)) {
                double clamped = Math.max(bottomDb, Math.min(topDb, baselineDb));
                float by = yForDb(clamped, plotTop, plotH, topDb, bottomDb);
                canvas.drawLine(plotLeft, by, plotRight, by, baselinePaint);
            }
            canvas.drawLine(plotLeft, newestLineY, plotRight, newestLineY, currentLinePaint);

            // Labels: baseline text at top-left ABOVE its line; real-time text at bottom-right
            // BELOW its line, with the real-time value placed to the right of the delta.
            if (!Double.isNaN(baselineDb)) {
                double clamped = Math.max(bottomDb, Math.min(topDb, baselineDb));
                float by = yForDb(clamped, plotTop, plotH, topDb, bottomDb);
                canvas.drawText(context.getString(R.string.chart_baseline_format, formatDbLabel(baselineDb)),
                        plotLeft + dp(4), by - dp(5), baselineLabelPaint);
            }
            if (!Double.isNaN(baselineDb)) {
                double delta = newestDb - baselineDb;
                String deltaLabel = context.getString(R.string.delta_format, formatAbsValue(delta));
                float nowLabelY = newestLineY + dp(17);
                if (nowLabelY > getHeight() - dp(3)) {
                    nowLabelY = newestLineY - dp(7);
                }
                canvas.drawText(deltaLabel, plotRight - dp(4), nowLabelY, nowLabelHaloPaint);
                canvas.drawText(deltaLabel, plotRight - dp(4), nowLabelY, nowLabelPaint);
            }

            // Trend curve: newest sample on the right edge, older samples fill right-to-left
            // proportionally to the selected window.
            double stepX = plotW / (double) (windowSamples - 1);
            int stride = Math.max(1, (int) Math.ceil(visible / Math.max(80.0, plotW)));
            trendPath.reset();
            boolean started = false;
            int lastDrawnJ = -1;
            for (int j = 0; j < visible; j += stride) {
                int idx = (startIdx + j) % MAX_TREND_SAMPLES;
                float x = plotRight - (float) ((visible - 1 - j) * stepX);
                float y = yForDb(trend[idx], plotTop, plotH, topDb, bottomDb);
                if (!started) {
                    trendPath.moveTo(x, y);
                    started = true;
                } else {
                    trendPath.lineTo(x, y);
                }
                lastDrawnJ = j;
            }
            int newestIdx = (trendHead - 1 + MAX_TREND_SAMPLES) % MAX_TREND_SAMPLES;
            float newestX = plotRight;
            float newestY = yForDb(trend[newestIdx], plotTop, plotH, topDb, bottomDb);
            if (!started) {
                trendPath.moveTo(newestX, newestY);
            } else if (lastDrawnJ != visible - 1) {
                trendPath.lineTo(newestX, newestY);
            }
            if (visible >= 2) {
                canvas.drawPath(trendPath, trendPaint);
            }
            canvas.drawCircle(newestX, newestY, dp(5), trendHaloPaint);
            canvas.drawCircle(newestX, newestY, dp(2.4f), trendDotPaint);

            // Right-axis tick labels (dBFS), same 5 vertical divisions as the left axis.
            float labelOffset = dp(3.2f);
            for (int j = 0; j <= V_DIVISIONS; j++) {
                float y = plotTop + plotH * j / V_DIVISIONS;
                double value = topDb - (topDb - bottomDb) * j / V_DIVISIONS;
                canvas.drawText(formatDbTick(value, step), plotRight + dp(3), y + labelOffset, rightAxisPaint);
            }
        }

        // ----- Left axis + recovered waveform -----
        if (hasSignal) {
            float labelOffset = dp(3.2f);
            for (int j = 0; j <= V_DIVISIONS; j++) {
                float y = plotTop + plotH * j / V_DIVISIONS;
                double value = rangeFs * (1.0 - 2.0 * j / V_DIVISIONS);
                canvas.drawText(formatAxisValue(value), plotLeft - dp(3), y + labelOffset, leftAxisPaint);
            }

            float halfH = plotH / 2f;
            float peak = (float) (halfH * Math.max(0.0, Math.min(1.0, amplitudeFs / rangeFs)));
            wavePath.reset();
            int steps = 300;
            for (int i = 0; i <= steps; i++) {
                float t = i / (float) steps;
                float x = plotLeft + plotW * t;
                float value = Waveforms.shape(CYCLES * t, waveform);
                float y = midY - peak * value;
                if (i == 0) {
                    wavePath.moveTo(x, y);
                } else {
                    wavePath.lineTo(x, y);
                }
            }
            canvas.drawPath(wavePath, glowPaint);
            canvas.drawPath(wavePath, wavePaint);
        } else if (visible == 0) {
            canvas.drawText(context.getString(R.string.scope_empty), (plotLeft + plotRight) / 2f,
                    midY + dp(4), emptyPaint);
        }
    }
}
