package com.bobo.desktop;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Path2D;

/** Small animated 3-cycle preview of the transmit waveform. */
public final class WavePreview extends JComponent {
    private final Color accent;
    private int waveform = Waveforms.SINE;
    private double phase = 0.0;

    public WavePreview(int accentArgb) {
        this.accent = Ui.col(accentArgb);
        setOpaque(false);
        setPreferredSize(new Dimension(360, 108));
        setMaximumSize(new Dimension(Integer.MAX_VALUE, 108));
        setAlignmentX(Component.LEFT_ALIGNMENT);
    }

    public void setWaveform(int w) {
        this.waveform = Waveforms.clamp(w);
        repaint();
    }

    public void advance() {
        phase += 0.045;
        if (phase > 1000) phase -= 1000;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int w = getWidth();
        int h = getHeight();
        int pad = 10;
        // Subtle grid
        g2.setColor(Ui.col(0xFF1C2B3E));
        g2.setStroke(new BasicStroke(1f));
        for (int i = 0; i <= 6; i++) {
            int x = pad + (w - 2 * pad) * i / 6;
            g2.drawLine(x, pad, x, h - pad);
        }
        g2.drawLine(pad, h / 2, w - pad, h / 2);
        // Waveform: 3 cycles
        Path2D.Double path = new Path2D.Double();
        int steps = Math.max(300, w * 2);
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            float cycles = (float) (3.0 * t) + (float) phase;
            float v = Waveforms.shape(cycles, waveform);
            double x = pad + (w - 2 * pad) * t;
            double y = h / 2.0 - v * (h / 2.0 - pad) * 0.78;
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        g2.setStroke(new BasicStroke(7f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.setColor(Ui.alpha(accent.getRGB() & 0xFFFFFF | 0xFF000000, 45));
        g2.draw(path);
        g2.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2.setColor(accent);
        g2.draw(path);
        g2.dispose();
    }
}
