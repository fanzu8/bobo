package com.bobo.desktop;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.font.GlyphVector;
import java.util.Locale;

/** Dual-axis oscilloscope / dBFS trend panel matching the Android ScopeView. */
public final class ScopePanel extends JComponent {

    private static final int H_DIVISIONS = 10;
    private static final int V_DIVISIONS = 4;
    private static final int CYCLES = 3;
    private static final int MAX_TREND_SAMPLES = 1020000;
    private static final double DEFAULT_TREND_RATE_HZ = 11.72;
    private static final double MIN_TREND_SPAN_DB = 10.0;

    private static final int TREND_COLOR = 0xFF4ADE80;
    private static final int CURRENT_COLOR = 0xFF7DD3FC;
    private static final int BASELINE_COLOR = Ui.BASELINE_COLOR;

    private static final double[] RANGES = {
            2.0, 1.5, 1.0, 0.5, 0.2, 0.1, 0.05, 0.02, 0.01, 0.005, 0.002, 0.001,
            0.0005, 0.0002, 0.0001, 0.00005, 0.00002, 0.00001,
            0.000005, 0.000002, 0.000001
    };

    private final Color accent;
    private final float[] trend = new float[MAX_TREND_SAMPLES];
    private int trendHead = 0;
    private int trendCount = 0;
    private double trendWindowSeconds = 30.0;
    private double trendRateHz = DEFAULT_TREND_RATE_HZ;
    private double baselineDb = Double.NaN;
    private double newestDb = Double.NaN;

    private boolean hasSignal = false;
    private double amplitudeFs = 0.0;
    private double rangeFs = 1.0;
    private int frequencyHz = 1024;
    private int waveform = Waveforms.SINE;

    public ScopePanel(int accentArgb) {
        this.accent = Ui.col(accentArgb);
        setOpaque(false);
        setPreferredSize(new Dimension(390, 194));
        setMaximumSize(new Dimension(Integer.MAX_VALUE, 194));
        setAlignmentX(Component.LEFT_ALIGNMENT);
    }

    public void clear() {
        hasSignal = false;
        amplitudeFs = 0.0;
        repaint();
    }

    public void setSignal(double amplitudeFs, int frequencyHz, int waveform) {
        this.hasSignal = true;
        this.amplitudeFs = Math.max(0.0, amplitudeFs);
        this.frequencyHz = Math.max(20, Math.min(20000, frequencyHz));
        this.waveform = Waveforms.clamp(waveform);
        this.rangeFs = chooseRange(this.amplitudeFs);
        repaint();
    }

    public void addLevelDb(double db) {
        float clamped = (float) Math.max(-140.0, Math.min(0.0, db));
        trend[trendHead] = clamped;
        trendHead = (trendHead + 1) % MAX_TREND_SAMPLES;
        if (trendCount < MAX_TREND_SAMPLES) trendCount++;
        newestDb = clamped;
        repaint();
    }

    public void setBaseline(Double db) {
        baselineDb = db == null ? Double.NaN : db;
        repaint();
    }

    public void resetTrend() {
        trendHead = 0;
        trendCount = 0;
        newestDb = Double.NaN;
        repaint();
    }

    public void setTrendWindowSeconds(double seconds) {
        trendWindowSeconds = Math.max(5.0, seconds);
        repaint();
    }

    public void setTrendSampleRateHz(double rate) {
        if (rate > 1.0) trendRateHz = rate;
        repaint();
    }

    public String getLegendText() {
        String legend = Strings.fmt("scope_legend_format", Strings.shapeLabel(waveform), formatWindow(frequencyHz));
        if (hasSignal) {
            legend += " · ±" + formatRange(rangeFs) + " FS";
        }
        return legend;
    }

    public void setLegendState(int frequencyHz, int waveform) {
        this.frequencyHz = Math.max(20, Math.min(20000, frequencyHz));
        this.waveform = Waveforms.clamp(waveform);
        repaint();
    }

    private static double chooseRange(double amplitude) {
        double needed = Math.max(amplitude, 1e-8) / 0.78;
        for (int i = RANGES.length - 1; i >= 0; i--) {
            if (needed <= RANGES[i]) return RANGES[i];
        }
        return RANGES[0];
    }

    private static String formatRange(double r) {
        String s = String.format(Locale.US, "%.6f", r).replaceAll("0+$", "");
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static String formatWindow(double frequencyHz) {
        double windowMs = CYCLES * 1000.0 / Math.max(1.0, frequencyHz);
        if (windowMs >= 1.0) {
            return String.format(Locale.US, "%.2f ms", windowMs);
        }
        return String.format(Locale.US, "%.0f µs", windowMs * 1000.0);
    }

    private static String trimZeros(String s) {
        if (s.indexOf('.') >= 0) {
            s = s.replaceAll("0+$", "");
            if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static String formatAxisValue(double v) {
        double a = Math.abs(v);
        if (a < 1e-12) return "0";
        String magnitude;
        if (a >= 1.0) magnitude = trimZeros(String.format(Locale.US, "%.2f", a));
        else if (a >= 0.001) magnitude = trimZeros(String.format(Locale.US, "%.4f", a));
        else if (a >= 1e-5) magnitude = trimZeros(String.format(Locale.US, "%.7f", a));
        else magnitude = String.format(Locale.US, "%.1e", a).replace("e-0", "e-");
        return (v > 0 ? "+" : "−") + magnitude;
    }

    private static String formatDbLabel(double v) {
        return String.format(Locale.US, "%.1f", v).replace('-', '−');
    }

    private static String formatDbTick(double v, double step) {
        if (Math.abs(v) < 1e-9) return "0";
        String s = step < 1.0 ? String.format(Locale.US, "%.1f", v) : String.format(Locale.US, "%.0f", v);
        return s.replace('-', '−');
    }

    private static double niceStep(double raw) {
        if (raw <= 0) return 1.0;
        double mag = Math.pow(10, Math.floor(Math.log10(raw)));
        double norm = raw / mag;
        double step;
        if (norm <= 1.0) step = 1.0;
        else if (norm <= 2.0) step = 2.0;
        else if (norm <= 5.0) step = 5.0;
        else step = 10.0;
        return step * mag;
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        int w = getWidth();
        int h = getHeight();
        int left = 46;
        int right = w - 50;
        int top = 16;
        int bottom = h - 22;
        int pw = Math.max(10, right - left);
        int ph = Math.max(10, bottom - top);
        int cx = (left + right) / 2;
        int midY = (top + bottom) / 2;

        // Grid
        g2.setStroke(new BasicStroke(1f));
        g2.setColor(Ui.col(0xFF1C2B3E));
        for (int i = 0; i <= H_DIVISIONS; i++) {
            int x = left + pw * i / H_DIVISIONS;
            g2.drawLine(x, top, x, bottom);
        }
        for (int i = 0; i <= V_DIVISIONS; i++) {
            int y = top + ph * i / V_DIVISIONS;
            g2.drawLine(left, y, right, y);
        }
        g2.setColor(Ui.col(0xFF2E435C));
        g2.setStroke(new BasicStroke(1.3f));
        g2.drawRect(left, top, pw, ph);

        // Left axis labels (waveform FS)
        g2.setFont(Ui.font(9.5f, false));
        g2.setColor(Ui.alpha(accent.getRGB(), 225));
        FontMetrics fm = g2.getFontMetrics();
        g2.drawString(formatAxisValue(rangeFs), left - 5 - fm.stringWidth(formatAxisValue(rangeFs)), top + fm.getAscent());
        String zero = "0";
        g2.drawString(zero, left - 5 - fm.stringWidth(zero), midY + fm.getAscent() / 2 - 1);
        String neg = formatAxisValue(-rangeFs);
        g2.drawString(neg, left - 5 - fm.stringWidth(neg), bottom);

        // Waveform trace
        if (hasSignal) {
            double amp = Math.min(1.0, amplitudeFs / Math.max(rangeFs, 1e-12));
            Path2D.Double path = new Path2D.Double();
            int steps = Math.max(240, pw * 2);
            for (int i = 0; i <= steps; i++) {
                double t = i / (double) steps;
                float v = Waveforms.shape((float) (CYCLES * t), waveform);
                double x = left + pw * t;
                double y = midY - v * amp * (ph / 2.0) * 0.92;
                if (i == 0) path.moveTo(x, y);
                else path.lineTo(x, y);
            }
            g2.setStroke(new BasicStroke(6.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.setColor(Ui.alpha(accent.getRGB(), 50));
            g2.draw(path);
            g2.setStroke(new BasicStroke(2.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.setColor(accent);
            g2.draw(path);
        } else {
            g2.setFont(Ui.font(12, false));
            g2.setColor(Ui.col(Ui.DIM));
            String empty = Strings.get("scope_empty");
            FontMetrics efm = g2.getFontMetrics();
            g2.drawString(empty, cx - efm.stringWidth(empty) / 2, midY + efm.getAscent() / 2);
        }

        // Right trend axis range. Samples fill the plot from the right edge leftwards
        // according to the selected window, matching the Android ScopeView.
        int windowSamples = Math.max(2, (int) Math.round(trendWindowSeconds * trendRateHz));
        int visible = Math.min(trendCount, windowSamples);
        double minDb = Double.POSITIVE_INFINITY;
        double maxDb = Double.NEGATIVE_INFINITY;
        if (visible > 0) {
            for (int i = 0; i < visible; i++) {
                int idx = (trendHead - visible + i + MAX_TREND_SAMPLES) % MAX_TREND_SAMPLES;
                double v = trend[idx];
                if (v < minDb) minDb = v;
                if (v > maxDb) maxDb = v;
            }
            if (!Double.isNaN(baselineDb)) {
                minDb = Math.min(minDb, baselineDb);
                maxDb = Math.max(maxDb, baselineDb);
            }
            if (!Double.isNaN(newestDb)) {
                minDb = Math.min(minDb, newestDb);
                maxDb = Math.max(maxDb, newestDb);
            }
        } else {
            minDb = -80;
            maxDb = -20;
        }
        double span = Math.max(MIN_TREND_SPAN_DB, maxDb - minDb);
        double pad = Math.max(1.0, span * 0.08);
        double topDb = Math.min(0.0, maxDb + pad);
        double bottomDb = Math.max(-140.0, minDb - pad);
        if (topDb - bottomDb < MIN_TREND_SPAN_DB) {
            topDb = Math.min(0.0, bottomDb + MIN_TREND_SPAN_DB);
        }
        double dbSpan = Math.max(1e-6, topDb - bottomDb);

        g2.setFont(Ui.font(9.5f, false));
        g2.setColor(Ui.alpha(TREND_COLOR, 225));
        fm = g2.getFontMetrics();
        double step = niceStep(dbSpan / 4.0);
        int lastLabelY = Integer.MIN_VALUE;
        for (int i = 0; i <= 4; i++) {
            double v = bottomDb + dbSpan * i / 4.0;
            String label = formatDbTick(v, step);
            int y = (int) Math.round(bottom - ph * (v - bottomDb) / dbSpan) + fm.getAscent() / 2 - 1;
            if (Math.abs(y - lastLabelY) >= fm.getHeight() - 1 && y <= h - 2) {
                g2.drawString(label, right + 5, y);
                lastLabelY = y;
            }
        }

        // Trend line: newest sample on the right edge, older samples fill right-to-left
        // proportionally to the selected window.
        if (visible > 0) {
            double stepX = pw / (double) (windowSamples - 1);
            int stride = Math.max(1, (int) Math.ceil(visible / Math.max(80.0, pw)));
            Path2D.Double tp = new Path2D.Double();
            boolean started = false;
            int lastDrawnJ = -1;
            for (int j = 0; j < visible; j += stride) {
                int idx = (trendHead - visible + j + MAX_TREND_SAMPLES) % MAX_TREND_SAMPLES;
                double v = trend[idx];
                double x = right - (visible - 1 - j) * stepX;
                double y = bottom - ph * (v - bottomDb) / dbSpan;
                y = Math.max(top, Math.min(bottom, y));
                if (!started) {
                    tp.moveTo(x, y);
                    started = true;
                } else {
                    tp.lineTo(x, y);
                }
                lastDrawnJ = j;
            }
            int newestIdx = (trendHead - 1 + MAX_TREND_SAMPLES) % MAX_TREND_SAMPLES;
            double newestY = bottom - ph * (trend[newestIdx] - bottomDb) / dbSpan;
            newestY = Math.max(top, Math.min(bottom, newestY));
            if (!started) {
                tp.moveTo(right, newestY);
            } else if (lastDrawnJ != visible - 1) {
                tp.lineTo(right, newestY);
            }
            if (visible >= 2) {
                g2.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.setColor(Ui.col(TREND_COLOR));
                g2.draw(tp);
            }
            g2.setColor(Ui.alpha(TREND_COLOR, 60));
            g2.fillOval(right - 7, (int) Math.round(newestY) - 7, 14, 14);
            g2.setColor(Ui.col(TREND_COLOR));
            g2.fillOval(right - 4, (int) Math.round(newestY) - 4, 8, 8);
        }

        // Realtime horizontal dashed line and baseline dashed line
        if (!Double.isNaN(newestDb)) {
            double cyDb = Math.max(bottomDb, Math.min(topDb, newestDb));
            int y = (int) Math.round(bottom - ph * (cyDb - bottomDb) / dbSpan);
            g2.setColor(Ui.col(CURRENT_COLOR));
            g2.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER,
                    10f, new float[]{5f, 4f}, 0f));
            g2.drawLine(left, y, right, y);

            if (!Double.isNaN(baselineDb)) {
                double byDb = Math.max(bottomDb, Math.min(topDb, baselineDb));
                int by = (int) Math.round(bottom - ph * (byDb - bottomDb) / dbSpan);
                g2.setColor(Ui.alpha(BASELINE_COLOR, 200));
                g2.setStroke(new BasicStroke(0.9f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER,
                        10f, new float[]{4f, 4f}, 0f));
                g2.drawLine(left, by, right, by);
                g2.setFont(Ui.font(9.5f, true));
                g2.setColor(Ui.alpha(BASELINE_COLOR, 225));
                String bl = Strings.fmt("chart_baseline_format", formatDbLabel(baselineDb));
                g2.drawString(bl, left + 4, Math.max(top + 11, by - 5));

                double delta = newestDb - baselineDb;
                String dl = Strings.fmt("delta_format", String.format(Locale.US, "%.1f", Math.abs(delta)));
                Font deltaFont = Ui.font(15f, true);
                g2.setFont(deltaFont);
                FontMetrics dfm = g2.getFontMetrics();
                int dy = y + 19 <= bottom ? y + 19 : Math.max(top + 15, y - 7);
                float dx = right - 2 - dfm.stringWidth(dl);
                // Dark outline behind the red delta label so it stays readable over curves.
                GlyphVector gv = deltaFont.createGlyphVector(g2.getFontRenderContext(), dl);
                java.awt.Shape outline = gv.getOutline(dx, dy);
                g2.setColor(Ui.alpha(0xFF0C1521, 230));
                g2.setStroke(new BasicStroke(3.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.draw(outline);
                g2.setColor(Ui.col(Ui.DELTA_COLOR));
                g2.fill(outline);
            }
        }

        // Top-right trend legend
        g2.setFont(Ui.font(10.5f, true));
        g2.setColor(Ui.alpha(TREND_COLOR, 240));
        String tl = Strings.get("scope_trend_legend");
        FontMetrics tfm = g2.getFontMetrics();
        g2.drawString(tl, right - tfm.stringWidth(tl), 12);
        g2.dispose();
    }
}
