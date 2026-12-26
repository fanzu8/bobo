package com.bobo.desktop;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ChangeListener;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/** Small Swing helpers and shared palette matching the Android UI. */
public final class Ui {

    public static final int BG_TOP = 0xFF0C1521;
    public static final int BG_BOTTOM = 0xFF070C13;
    public static final int SURFACE = 0xFF111B29;
    public static final int SURFACE_2 = 0xFF1A283A;
    public static final int SURFACE_3 = 0xFF24364C;
    public static final int STROKE = 0xFF213149;

    public static final int TEXT = 0xFFF2F6FB;
    public static final int MUTED = 0xFF93A3B8;
    public static final int DIM = 0xFF63758C;

    public static final int TX = 0xFF2DD4BF;
    public static final int TX_DARK = 0xFF042A27;
    public static final int TX_SOFT = 0xFF103B3A;
    public static final int TX_PRESSED = 0xFF25B8A6;

    public static final int RX = 0xFFFFB454;
    public static final int RX_DARK = 0xFF2B1B02;
    public static final int RX_SOFT = 0xFF3C2D12;
    public static final int RX_PRESSED = 0xFFE89F3E;

    public static final int DANGER = 0xFFFF6B6B;
    public static final int DANGER_SOFT = 0xFF3A1D24;
    public static final int GOOD = 0xFF4ADE80;
    public static final int GOOD_SOFT = 0xFF123222;
    public static final int STOP_BG = 0xFF2A1C21;
    public static final int STOP_PRESSED = 0xFF3A242C;
    public static final int STOP_TEXT = 0xFFFF8A8A;
    public static final int BASELINE_COLOR = 0xFF94A3B8;
    public static final int DELTA_COLOR = 0xFFFF4D4F;
    public static final int CURRENT_COLOR = 0xFF7DD3FC;

    private static final String FAMILY = pickFamily();

    private Ui() {
    }

    private static String pickFamily() {
        String[] candidates = {"PingFang SC", "Hiragino Sans GB", "Helvetica Neue", "Dialog"};
        String[] available = GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames();
        for (String c : candidates) {
            for (String a : available) {
                if (a.equalsIgnoreCase(c)) return c;
            }
        }
        return "Dialog";
    }

    public static Color col(int argb) {
        return new Color(argb, true);
    }

    public static Color alpha(int argb, int alpha) {
        return new Color((argb & 0xFFFFFF) | ((alpha & 0xFF) << 24), true);
    }

    public static Font font(float size, boolean bold) {
        return new Font(FAMILY, bold ? Font.BOLD : Font.PLAIN, Math.max(9, Math.round(size)));
    }

    public static JLabel label(String text, float size, int color, boolean bold) {
        JLabel l = new JLabel(text);
        l.setFont(font(size, bold));
        l.setForeground(col(color));
        l.setAlignmentX(Component.LEFT_ALIGNMENT);
        return l;
    }

    public static WrapText wrapped(String text, float size, int color, int width) {
        WrapText t = new WrapText(text, font(size, false), col(color), width);
        t.setAlignmentX(Component.LEFT_ALIGNMENT);
        return t;
    }

    /** JTextArea that reports a wrapped height for the available width inside BoxLayout. */
    public static final class WrapText extends JTextArea {
        private final int fallbackWidth;

        WrapText(String text, Font font, Color color, int fallbackWidth) {
            super(text);
            this.fallbackWidth = fallbackWidth;
            setEditable(false);
            setFocusable(false);
            setOpaque(false);
            setLineWrap(true);
            setWrapStyleWord(true);
            setFont(font);
            setForeground(color);
            setBorder(null);
            setMargin(new Insets(0, 0, 0, 0));
            setSize(fallbackWidth, Short.MAX_VALUE);
        }

        @Override
        public Dimension getPreferredSize() {
            int w = getWidth() > 0 ? getWidth() : fallbackWidth;
            setSize(w, Short.MAX_VALUE);
            Dimension d = super.getPreferredSize();
            return new Dimension(w, d.height);
        }
    }

    public static final class RoundedPanel extends JPanel {
        private Color bg;
        private Color border;
        private Color bg2;
        private int radius;

        public RoundedPanel(LayoutManager layout, int bgArgb, int borderArgb, int radius) {
            super(layout);
            this.bg = col(bgArgb);
            this.border = borderArgb == 0 ? null : col(borderArgb);
            this.radius = radius;
            setOpaque(false);
        }

        public RoundedPanel(LayoutManager layout, int bgArgb, int borderArgb, int radius, int bg2Argb) {
            this(layout, bgArgb, borderArgb, radius);
            this.bg2 = col(bg2Argb);
        }

        public void setBg(int argb) {
            this.bg = col(argb);
            this.bg2 = null;
            repaint();
        }

        public void setBorderColor(int argb) {
            this.border = argb == 0 ? null : col(argb);
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            float r = radius * 2f;
            if (bg2 != null) {
                g2.setPaint(new GradientPaint(0, 0, bg, getWidth(), 0, bg2));
            } else {
                g2.setColor(bg);
            }
            g2.fill(new RoundRectangle2D.Float(0, 0, getWidth() - 0.5f, getHeight() - 0.5f, r, r));
            if (border != null) {
                g2.setStroke(new BasicStroke(1f));
                g2.setColor(border);
                g2.draw(new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 1.5f, getHeight() - 1.5f, r, r));
            }
            g2.dispose();
            super.paintComponent(g);
        }
    }

    public static final class PillLabel extends JLabel {
        private Color bg;
        private Color border;
        private int radius;

        public PillLabel(String text, float size, int fgArgb, boolean bold, int bgArgb, int radius) {
            super(text);
            this.bg = col(bgArgb);
            this.radius = radius;
            setFont(font(size, bold));
            setForeground(col(fgArgb));
            setBorder(new EmptyBorder(5, 10, 5, 10));
            setOpaque(false);
            setAlignmentX(Component.LEFT_ALIGNMENT);
        }

        public void setPill(int fgArgb, int bgArgb) {
            setForeground(col(fgArgb));
            this.bg = col(bgArgb);
            repaint();
        }

        public void setPillBorder(int borderArgb) {
            this.border = col(borderArgb);
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(bg);
            float r = radius * 2f;
            g2.fill(new RoundRectangle2D.Float(0, 0, getWidth() - 0.5f, getHeight() - 0.5f, r, r));
            if (border != null) {
                g2.setColor(border);
                g2.setStroke(new BasicStroke(1f));
                g2.draw(new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 1.5f, getHeight() - 1.5f, r, r));
            }
            g2.dispose();
            super.paintComponent(g);
        }
    }

    public static final class RoundedButton extends JButton {
        private Color bg;
        private Color bgPress;
        private Color bg2;
        private Color bg2Press;
        private Color border;
        private int radius;

        public RoundedButton(String text) {
            super(text);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setRolloverEnabled(true);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setBorder(new EmptyBorder(6, 12, 6, 12));
            setFont(font(13, true));
            setForeground(col(TEXT));
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    repaint();
                }
            });
        }

        public void setSolid(int bgArgb, int pressArgb, int fgArgb, int radius) {
            setSolid(bgArgb, pressArgb, fgArgb, 0, radius);
        }

        public void setSolid(int bgArgb, int pressArgb, int fgArgb, int borderArgb, int radius) {
            this.bg = col(bgArgb);
            this.bgPress = col(pressArgb);
            this.bg2 = null;
            this.bg2Press = null;
            this.border = borderArgb == 0 ? null : col(borderArgb);
            this.radius = radius;
            setForeground(col(fgArgb));
            repaint();
        }

        public void setGradient(int startArgb, int endArgb, int pressStartArgb, int pressEndArgb,
                                int fgArgb, int radius) {
            this.bg = col(startArgb);
            this.bg2 = col(endArgb);
            this.bgPress = col(pressStartArgb);
            this.bg2Press = col(pressEndArgb);
            this.border = null;
            this.radius = radius;
            setForeground(col(fgArgb));
            repaint();
        }

        public void setPlain() {
            this.bg = null;
            this.bg2 = null;
            this.border = null;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            boolean pressed = getModel().isArmed() && getModel().isPressed();
            if (bg != null) {
                g2.setPaint(new GradientPaint(0, 0, pressed ? bgPress : bg,
                        getWidth(), 0, bg2 != null ? (pressed ? bg2Press : bg2) : (pressed ? bgPress : bg)));
                float r = Math.max(1, radius) * 2f;
                g2.fill(new RoundRectangle2D.Float(0, 0, getWidth() - 0.5f, getHeight() - 0.5f, r, r));
                if (border != null) {
                    g2.setColor(border);
                    g2.setStroke(new BasicStroke(1f));
                    g2.draw(new RoundRectangle2D.Float(0.5f, 0.5f, getWidth() - 1.5f, getHeight() - 1.5f, r, r));
                }
            }
            g2.setFont(getFont());
            g2.setColor(getForeground());
            FontMetrics fm = g2.getFontMetrics();
            String text = getText();
            int tw = fm.stringWidth(text);
            int tx = (getWidth() - tw) / 2;
            int ty = (getHeight() - fm.getHeight()) / 2 + fm.getAscent();
            g2.drawString(text, tx, ty);
            g2.dispose();
        }
    }

    /** Compact dropdown field: small muted title and bold coloured value with a ▾ arrow. */
    public static final class DropdownField extends JComponent {
        private String title;
        private String value = "";
        private Color valueColor = col(TEXT);
        private Color accent;
        private boolean compact;
        private boolean hover;
        private Runnable onClick;
        private int fixedWidth = 180;

        public DropdownField(String title, int accentArgb) {
            this.title = title;
            this.accent = col(accentArgb);
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setFocusable(true);
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (onClick != null) onClick.run();
                }

                @Override
                public void mouseEntered(MouseEvent e) {
                    hover = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hover = false;
                    repaint();
                }
            });
        }

        public void setTitle(String title) {
            this.title = title;
            repaint();
        }

        public void setValue(String value) {
            this.value = value;
            repaint();
        }

        public String getValue() {
            return value;
        }

        public void setValueColor(int argb) {
            this.valueColor = col(argb);
            repaint();
        }

        public void setAccent(int argb) {
            this.accent = col(argb);
            repaint();
        }

        public void setCompact(boolean compact) {
            this.compact = compact;
            revalidate();
            repaint();
        }

        public void setOnClick(Runnable r) {
            this.onClick = r;
        }

        @Override
        public Dimension getPreferredSize() {
            return new Dimension(fixedWidth, compact ? 46 : 58);
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            if (hover) {
                g2.setColor(col(SURFACE_2));
                g2.fill(new RoundRectangle2D.Float(0, 0, w - 1, h - 1, 16, 16));
            }
            if (compact) {
                g2.setFont(font(10.5f, false));
                g2.setColor(col(MUTED));
                FontMetrics fm1 = g2.getFontMetrics();
                g2.drawString(title, 4, fm1.getAscent() + 3);
                g2.setFont(font(14.5f, true));
                g2.setColor(valueColor);
                FontMetrics fm2 = g2.getFontMetrics();
                int base = h - 9;
                g2.drawString(fit(value, fm2, w - 28), 4, base);
                g2.setFont(font(12, true));
                g2.setColor(accent);
                g2.drawString("▾", w - 16, base);
            } else {
                g2.setFont(font(10.5f, false));
                g2.setColor(col(MUTED));
                FontMetrics fm1 = g2.getFontMetrics();
                g2.drawString(title, 2, fm1.getAscent() + 2);
                g2.setFont(font(16, true));
                g2.setColor(valueColor);
                FontMetrics fm2 = g2.getFontMetrics();
                int base = h - 12;
                g2.drawString(fit(value, fm2, w - 26), 2, base);
                g2.setFont(font(13, true));
                g2.setColor(accent);
                g2.drawString("▾", w - 16, base);
            }
            g2.setColor(col(hover ? SURFACE_3 : STROKE));
            g2.fillRect(2, h - 2, w - 4, 1);
            g2.dispose();
        }

        private static String fit(String s, FontMetrics fm, int maxWidth) {
            if (fm.stringWidth(s) <= maxWidth) return s;
            String out = s;
            while (out.length() > 1 && fm.stringWidth(out + "…") > maxWidth) {
                out = out.substring(0, out.length() - 1);
            }
            return out + "…";
        }
    }

    /** Horizontal slider 0..100 with the Android look. */
    public static final class Slider extends JComponent {
        private int value;
        private Color accent;
        private IntConsumer onChange;
        private boolean dragging;

        public Slider(int accentArgb) {
            this.accent = col(accentArgb);
            setOpaque(false);
            setPreferredSize(new Dimension(300, 34));
            setMaximumSize(new Dimension(Integer.MAX_VALUE, 34));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            MouseAdapter ma = new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    dragging = true;
                    setFromX(e.getX());
                }

                @Override
                public void mouseDragged(MouseEvent e) {
                    if (dragging) setFromX(e.getX());
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    dragging = false;
                }
            };
            addMouseListener(ma);
            addMouseMotionListener(ma);
        }

        public void setAccent(int argb) {
            this.accent = col(argb);
            repaint();
        }

        public void setOnChange(IntConsumer cb) {
            this.onChange = cb;
        }

        public int getValue() {
            return value;
        }

        public void setValue(int v) {
            this.value = Math.max(0, Math.min(100, v));
            repaint();
        }

        private void setFromX(int x) {
            int pad = 12;
            double f = (x - pad) / (double) Math.max(1, getWidth() - pad * 2);
            int v = (int) Math.round(Math.max(0, Math.min(1, f)) * 100.0);
            if (v != value) {
                value = v;
                repaint();
                if (onChange != null) onChange.accept(v);
            }
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth();
            int cy = getHeight() / 2;
            int pad = 12;
            int trackW = w - pad * 2;
            g2.setColor(col(0xFF26364D));
            g2.fill(new RoundRectangle2D.Float(pad, cy - 3, trackW, 6, 6, 6));
            int fillW = (int) Math.round(trackW * value / 100.0);
            g2.setColor(accent);
            g2.fill(new RoundRectangle2D.Float(pad, cy - 3, fillW, 6, 6, 6));
            int tx = pad + fillW;
            g2.setColor(col(0xFF0D1725));
            g2.fillOval(tx - 11, cy - 11, 22, 22);
            g2.setColor(accent);
            g2.fillOval(tx - 9, cy - 9, 18, 18);
            g2.dispose();
        }
    }

    /** Non-focusable toast window shown near the bottom edge of the owner. */
    public static void toast(Window owner, String text, long millis) {
        try {
            JWindow win = new JWindow(owner);
            win.setFocusableWindowState(false);
            win.setBackground(new Color(0, 0, 0, 0));
            RoundedPanel p = new RoundedPanel(new BorderLayout(), 0xF024364C, 0xFF3B526E, 18);
            p.setBorder(new EmptyBorder(9, 16, 9, 16));
            JLabel l = label(text, 12.5f, TEXT, true);
            p.add(l, BorderLayout.CENTER);
            win.setContentPane(p);
            win.pack();
            Point loc = owner.getLocationOnScreen();
            int x = loc.x + (owner.getWidth() - win.getWidth()) / 2;
            int y = loc.y + owner.getHeight() - win.getHeight() - 96;
            win.setLocation(Math.max(0, x), Math.max(0, y));
            win.setVisible(true);
            Timer t = new Timer((int) Math.max(200, millis), e -> win.dispose());
            t.setRepeats(false);
            t.start();
        } catch (Exception ignored) {
            // Toast is non-essential; never let it crash the app.
        }
    }

    /** Dark modal choice list with radio indicators. Returns via callback on the EDT. */
    public static void choice(JFrame parent, String title, String[] items, int checked,
                              String checkIcon, IntConsumer onPick) {
        JDialog d = new JDialog(parent, true);
        d.setUndecorated(true);
        RoundedPanel panel = new RoundedPanel(new BorderLayout(), 0xFF182636, 0xFF3A4E68, 20);
        panel.setBorder(new EmptyBorder(16, 14, 12, 14));
        JLabel titleLabel = label(title, 16, TEXT, true);
        titleLabel.setBorder(new EmptyBorder(0, 8, 8, 8));
        panel.add(titleLabel, BorderLayout.NORTH);
        JPanel list = new JPanel();
        list.setOpaque(false);
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        JScrollPane sp = new JScrollPane(list);
        sp.setOpaque(false);
        sp.getViewport().setOpaque(false);
        sp.setBorder(null);
        sp.getVerticalScrollBar().setUnitIncrement(20);
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            boolean sel = (i == checked);
            RoundedButton b = new RoundedButton((sel ? "◉  " : "○  ") + items[i]);
            b.setFont(font(14.5f, sel));
            b.setHorizontalAlignment(SwingConstants.LEFT);
            b.setSolid(sel ? 0xFF1D3348 : 0xFF182636, 0xFF233B54, sel ? TEXT : 0xFFC7D3E2, 10);
            b.setBorder(new EmptyBorder(11, 10, 11, 10));
            b.setAlignmentX(Component.LEFT_ALIGNMENT);
            b.setMaximumSize(new Dimension(Integer.MAX_VALUE, 50));
            b.addActionListener(e -> {
                d.dispose();
                if (onPick != null) onPick.accept(idx);
            });
            list.add(b);
            list.add(Box.createVerticalStrut(5));
        }
        panel.add(sp, BorderLayout.CENTER);
        RoundedButton cancel = new RoundedButton(Strings.get("cancel"));
        cancel.setFont(font(12.5f, true));
        cancel.setSolid(0xFF182636, 0xFF233B54, Ui.CURRENT_COLOR, 10);
        cancel.setBorder(new EmptyBorder(7, 12, 7, 12));
        cancel.addActionListener(e -> d.dispose());
        JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 4));
        bottom.setOpaque(false);
        bottom.add(cancel);
        panel.add(bottom, BorderLayout.SOUTH);
        d.setContentPane(panel);
        int h = Math.min(720, 120 + items.length * 56);
        d.setSize(354, Math.max(180, h));
        d.setLocationRelativeTo(parent);
        d.setBackground(new Color(0, 0, 0, 0));
        d.setVisible(true);
    }

    /** Dark input dialog. Returns trimmed text or null when cancelled. */
    public static String input(JFrame parent, String title, String initial, String hint,
                               java.util.function.Function<String, String> validator) {
        final String[] result = {null};
        JDialog d = new JDialog(parent, true);
        d.setUndecorated(true);
        RoundedPanel panel = new RoundedPanel(new BorderLayout(), 0xFF182636, 0xFF3A4E68, 20);
        panel.setBorder(new EmptyBorder(16, 16, 14, 16));
        JLabel tl = label(title, 15, TEXT, true);
        panel.add(tl, BorderLayout.NORTH);
        JPanel center = new JPanel();
        center.setOpaque(false);
        center.setLayout(new BoxLayout(center, BoxLayout.Y_AXIS));
        JTextField field = new JTextField(initial);
        field.setFont(font(18, true));
        field.setForeground(col(TEXT));
        field.setCaretColor(col(TEXT));
        field.setBackground(col(0xFF0E1826));
        field.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(col(0xFF3A4E68), 1, true),
                new EmptyBorder(8, 10, 8, 10)));
        field.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
        field.setAlignmentX(Component.LEFT_ALIGNMENT);
        center.add(Box.createVerticalStrut(12));
        center.add(field);
        JLabel hintLabel = label(hint, 11, MUTED, false);
        hintLabel.setBorder(new EmptyBorder(6, 2, 0, 2));
        center.add(hintLabel);
        panel.add(center, BorderLayout.CENTER);
        JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        bottom.setOpaque(false);
        RoundedButton cancel = new RoundedButton(Strings.get("cancel"));
        cancel.setFont(font(12.5f, true));
        cancel.setSolid(0xFF182636, 0xFF233B54, Ui.MUTED, 10);
        RoundedButton ok = new RoundedButton(Strings.get("ok"));
        ok.setFont(font(12.5f, true));
        ok.setSolid(0xFF38BDF8, 0xFF0EA5E9, 0xFF052A3A, 10);
        cancel.addActionListener(e -> d.dispose());
        ok.addActionListener(e -> {
            String text = field.getText().trim();
            String err = validator == null ? null : validator.apply(text);
            if (err != null) {
                toast(parent, err, 1800);
                return;
            }
            result[0] = text;
            d.dispose();
        });
        field.addActionListener(e -> ok.doClick());
        bottom.add(cancel);
        bottom.add(ok);
        JPanel south = new JPanel(new BorderLayout());
        south.setOpaque(false);
        south.setBorder(new EmptyBorder(14, 0, 0, 0));
        south.add(bottom, BorderLayout.EAST);
        panel.add(south, BorderLayout.SOUTH);
        d.setContentPane(panel);
        d.setSize(370, 200);
        d.setLocationRelativeTo(parent);
        d.setBackground(new Color(0, 0, 0, 0));
        d.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowOpened(java.awt.event.WindowEvent e) {
                field.requestFocusInWindow();
                field.selectAll();
            }
        });
        d.setVisible(true);
        return result[0];
    }

    public static void addVertical(JPanel parent, JComponent c, int top) {
        if (top > 0) parent.add(Box.createVerticalStrut(top));
        c.setAlignmentX(Component.LEFT_ALIGNMENT);
        parent.add(c);
    }

    public static void fillWidth(JComponent c) {
        c.setAlignmentX(Component.LEFT_ALIGNMENT);
        Dimension max = c.getMaximumSize();
        int h = c.getPreferredSize().height;
        c.setMaximumSize(new Dimension(Integer.MAX_VALUE, max != null && max.height > 0 && max.height < Short.MAX_VALUE ? max.height : h));
    }
}
