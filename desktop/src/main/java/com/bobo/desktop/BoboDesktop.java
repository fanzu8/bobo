package com.bobo.desktop;

import com.bobo.app.ToneAutoDetector;
import org.apache.commons.math3.stat.descriptive.rank.Median;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.IntConsumer;

/**
 * bobo for macOS (Apple Silicon): acoustic signal generator + oscilloscope
 * + lock-in receiver + loopback, with the same behaviour and defaults as the
 * Android app. Audio uses Java Sound (48 kHz mono 16-bit); DSP/filtering and
 * automatic detection use IIRJ, JTransforms and Commons Math.
 */
public final class BoboDesktop extends JFrame {

    private static final String KEY_FREQ = "frequency_hz";
    private static final String KEY_AMP = "amplitude_pct";
    private static final String KEY_LOOP_AMP = "loop_amplitude_pct";
    private static final String KEY_WAVEFORM = "waveform";
    private static final String KEY_MODE = "mode";
    private static final String KEY_RX_AUTO_FREQ = "rx_auto_freq";
    private static final String KEY_RX_WAVE_MODE = "rx_wave_mode";
    private static final String KEY_RX_WAVE_MANUAL = "rx_wave_manual";
    private static final String KEY_TREND_WINDOW = "trend_window_index";

    private static final int MIN_FREQ = 20;
    private static final int MAX_FREQ = 20000;
    private static final int DEFAULT_FREQ = 1024;
    private static final int[] FREQ_PRESETS = {100, 250, 500, 1000, 2000, 4000, 8000, 12000, 16000};
    private static final int MAX_AMP = 100;
    private static final int DEFAULT_TX_AMP = 50;
    private static final int DEFAULT_LOOP_AMP = 30;

    private static final int STAB_WINDOW = 16;
    private static final double STAB_AMP_RANGE_DB = 1.2;
    private static final double STAB_PHASE_RESID_DEG = 5.0;

    private static final int AUTO_LOST_FRAMES = 4;
    private static final int AUTO_RELOCK_FRAMES = 2;
    private static final double AUTO_RELOCK_MIN_HZ = 2.0;
    private static final double AUTO_RELOCK_REL = 0.003;
    private static final double AUTO_LOCK_MIN_SNR_DB = 24.0;

    private static final int MODE_TX = 0;
    private static final int MODE_RX = 1;
    private static final int MODE_LOOP = 2;

    private static final int RX_IDLE = 0;
    private static final int RX_SETTLING = 1;
    private static final int RX_UNSTABLE = 2;
    private static final int RX_LOCKED = 3;
    private static final int RX_ERROR = 4;

    private static final int RX_WAVE_AUTO = 0;
    private static final int RX_WAVE_PRESET = 1;
    private static final int RX_WAVE_CUSTOM = 2;

    private static final String[] WINDOW_KEYS = {
            "window_15s", "window_30s", "window_1m", "window_2m", "window_5m", "window_10m",
            "window_30m", "window_1h", "window_2h", "window_4h", "window_6h", "window_8h",
            "window_12h", "window_24h"
    };
    private static final double[] TREND_WINDOW_SECONDS = {
            15, 30, 60, 120, 300, 600, 1800, 3600, 7200, 14400, 21600, 28800, 43200, 86400
    };
    private static final int DEFAULT_TREND_WINDOW_INDEX = 1;

    private final AudioEngine engine = new AudioEngine();

    // Persisted / logical state
    private int mode = MODE_TX;
    private int frequencyHz = DEFAULT_FREQ;
    private int amplitudePct = DEFAULT_TX_AMP;
    private int loopAmpPct = DEFAULT_LOOP_AMP;
    private int waveform = Waveforms.SINE;
    private boolean autoDetect = true;
    private int rxWaveMode = RX_WAVE_AUTO;
    private int rxManualWave = Waveforms.SINE;
    private int trendWindowIndex = DEFAULT_TREND_WINDOW_INDEX;

    private boolean txRunning = false;
    private boolean rxRunning = false;
    private boolean actionBusy = false;

    // RX runtime state
    private long rxSession = 0;
    private int rxStatusState = RX_IDLE;
    private boolean rxHasReading = false;
    private boolean rxStable = false;
    private final double[] stabAmp = new double[STAB_WINDOW];
    private final double[] stabPhase = new double[STAB_WINDOW];
    private final double[] stabDb = new double[STAB_WINDOW];
    private int stabPos = 0;
    private int stabCount = 0;
    private double stabAmpRangeDb = 0.0;
    private double stabPhaseResidDeg = 0.0;
    private long rxLastClipMs = 0;
    private double rxLastAmp = 0.0;
    private double rxLastDb = 0.0;

    // Automatic detection
    private boolean autoLocked = false;
    private double autoLockedFreq = 0.0;
    private boolean autoTonePresent = false;
    private int autoLostCount = 0;
    private int autoDifferentCount = 0;
    private double autoCandidateFreq = 0.0;
    private int autoWaveform = ToneAutoDetector.WAVE_UNKNOWN;
    private double autoWaveConfidence = 0.0;
    private boolean autoHarmonicsMeasured = false;
    private final int[] autoVotes = new int[3];
    private final double[] autoVoteConfidence = new double[3];
    private int autoVotePos = 0;
    private int autoVoteCount = 0;

    // Manual-frequency RX waveform classification
    private int manualWaveform = ToneAutoDetector.WAVE_UNKNOWN;
    private double manualWaveConfidence = 0.0;
    private boolean manualHarmonicsMeasured = false;
    private int manualLostCount = 0;
    private final int[] manualVotes = new int[3];
    private final double[] manualVoteConfidence = new double[3];
    private int manualVotePos = 0;
    private int manualVoteCount = 0;

    // Baseline
    private Double baselineDb = null;
    private boolean baselineAuto = false;
    private boolean autoBaselineSuppressed = false;

    // UI
    private JPanel rootPanel;
    private JPanel centerPanel;
    private JScrollPane scrollPane;
    private JPanel txPanel;
    private JPanel rxPanel;
    private Ui.RoundedButton tabTx;
    private Ui.RoundedButton tabRx;
    private Ui.RoundedButton tabLoop;
    private Ui.RoundedButton actionButton;
    private Ui.PillLabel languageButton;

    // TX UI
    private Ui.DropdownField txWaveField;
    private Ui.DropdownField txFreqField;
    private WavePreview txPreview;
    private JLabel txAmpValue;
    private Ui.Slider txAmpSlider;

    // RX / LOOP UI
    private Ui.RoundedPanel scopeCard;
    private Ui.RoundedPanel loopCard;
    private JPanel selectorRow;
    private JLabel scopeTitle;
    private Ui.RoundedButton windowButton;
    private Ui.PillLabel statusChip;
    private ScopePanel scope;
    private JLabel freqValue;
    private JLabel ampValue;
    private JLabel confValue;
    private JLabel dbValue;
    private JLabel deltaValue;
    private JLabel legendLabel;
    private JLabel stabilityLabel;
    private JLabel baselineInfo;
    private Ui.RoundedButton manualBaselineButton;
    private Ui.RoundedButton clearBaselineButton;
    private Ui.RoundedButton baselineButton;
    private Ui.PillLabel clipWarn;
    private Ui.DropdownField sharedWaveField;
    private Ui.DropdownField sharedFreqField;
    private JLabel sourceInfo;
    private Ui.WrapText hintText;
    private JLabel loopAmpValue;
    private Ui.Slider loopAmpSlider;
    private Timer previewTimer;
    private Timer clipTimer;

    public static void main(String[] args) {
        System.setProperty("apple.awt.application.name", "bobo");
        System.setProperty("apple.awt.application.appearance", "NSAppearanceNameDarkAqua");
        System.setProperty("apple.laf.useScreenMenuBar", "true");
        SwingUtilities.invokeLater(() -> {
            BoboDesktop app = new BoboDesktop();
            app.setVisible(true);
        });
    }

    public BoboDesktop() {
        super("bobo");
        loadPrefs();
        setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                shutdown();
            }
        });
        previewTimer = new Timer(40, e -> {
            if (txRunning && txPreview != null) txPreview.advance();
        });
        previewTimer.start();
        buildUi();
        setSize(520, 930);
        setMinimumSize(new Dimension(470, 680));
        setLocationRelativeTo(null);
        updateAll();
    }

    private void loadPrefs() {
        frequencyHz = clampInt(DesktopPrefs.getInt(KEY_FREQ, DEFAULT_FREQ), MIN_FREQ, MAX_FREQ);
        amplitudePct = clampInt(DesktopPrefs.getInt(KEY_AMP, DEFAULT_TX_AMP), 0, MAX_AMP);
        loopAmpPct = clampInt(DesktopPrefs.getInt(KEY_LOOP_AMP, DEFAULT_LOOP_AMP), 0, MAX_AMP);
        waveform = Waveforms.clamp(DesktopPrefs.getInt(KEY_WAVEFORM, Waveforms.SINE));
        autoDetect = DesktopPrefs.getBoolean(KEY_RX_AUTO_FREQ, true);
        rxWaveMode = clampInt(DesktopPrefs.getInt(KEY_RX_WAVE_MODE, RX_WAVE_AUTO), RX_WAVE_AUTO, RX_WAVE_CUSTOM);
        rxManualWave = Waveforms.clamp(DesktopPrefs.getInt(KEY_RX_WAVE_MANUAL, Waveforms.SINE));
        trendWindowIndex = clampInt(DesktopPrefs.getInt(KEY_TREND_WINDOW, DEFAULT_TREND_WINDOW_INDEX), 0, TREND_WINDOW_SECONDS.length - 1);
        mode = clampInt(DesktopPrefs.getInt(KEY_MODE, MODE_TX), MODE_TX, MODE_LOOP);
    }

    private void saveMode() {
        DesktopPrefs.putInt(KEY_MODE, mode);
    }

    // ---------------------------------------------------------------------------------------------
    // UI construction
    // ---------------------------------------------------------------------------------------------

    private void buildUi() {
        getContentPane().removeAll();
        getContentPane().setBackground(Ui.col(Ui.BG_TOP));
        setTitle(Strings.get("header_title"));

        rootPanel = new JPanel();
        rootPanel.setLayout(new BoxLayout(rootPanel, BoxLayout.Y_AXIS));
        rootPanel.setBackground(Ui.col(Ui.BG_TOP));
        rootPanel.setBorder(new EmptyBorder(16, 18, 12, 18));

        addHeader();
        addTabs();

        centerPanel = new JPanel();
        centerPanel.setLayout(new BoxLayout(centerPanel, BoxLayout.Y_AXIS));
        centerPanel.setOpaque(false);
        centerPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
        buildTxPanel();
        buildRxPanel();
        rootPanel.add(centerPanel);

        scrollPane = new JScrollPane(rootPanel);
        scrollPane.setBorder(null);
        scrollPane.setOpaque(false);
        scrollPane.getViewport().setOpaque(false);
        scrollPane.getVerticalScrollBar().setUnitIncrement(22);
        scrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);

        actionButton = new Ui.RoundedButton("");
        actionButton.setFont(Ui.font(16, true));
        actionButton.setPreferredSize(new Dimension(300, 50));
        actionButton.setMaximumSize(new Dimension(Integer.MAX_VALUE, 50));
        actionButton.setBorder(new EmptyBorder(10, 16, 10, 16));
        actionButton.addActionListener(e -> onActionClick());
        JPanel actionWrap = new JPanel(new BorderLayout());
        actionWrap.setBackground(Ui.col(Ui.BG_BOTTOM));
        actionWrap.setBorder(new EmptyBorder(10, 18, 12, 18));
        actionWrap.add(actionButton, BorderLayout.CENTER);

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(scrollPane, BorderLayout.CENTER);
        getContentPane().add(actionWrap, BorderLayout.SOUTH);
        revalidate();
        repaint();
    }

    private void addHeader() {
        JPanel topRow = new JPanel(new BorderLayout());
        topRow.setOpaque(false);
        topRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        topRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 44));
        JLabel title = Ui.label(Strings.get("header_title"), 25, Ui.TEXT, true);
        topRow.add(title, BorderLayout.WEST);

        // Cross-display language button: Chinese page -> "EN ▾", English page -> "中文 ▾".
        String shortLabel = Strings.get(Strings.isZh() ? "lang_short_en" : "lang_short_zh");
        languageButton = new Ui.PillLabel(Strings.fmt("lang_button_format", shortLabel), 12, Ui.TEXT, true, Ui.SURFACE_2, 100);
        languageButton.setPillBorder(Ui.STROKE);
        languageButton.setBorder(new EmptyBorder(7, 12, 7, 12));
        languageButton.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        languageButton.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                showLanguageMenu();
            }
        });
        topRow.add(languageButton, BorderLayout.EAST);
        rootPanel.add(topRow);
        rootPanel.add(Box.createVerticalStrut(2));

        JLabel subtitle = Ui.label(Strings.get("header_subtitle"), 12.5f, Ui.MUTED, false);
        rootPanel.add(subtitle);
        rootPanel.add(Box.createVerticalStrut(14));
    }

    private void addTabs() {
        JPanel tabs = new JPanel(new GridLayout(1, 3, 8, 0));
        tabs.setOpaque(false);
        tabs.setAlignmentX(Component.LEFT_ALIGNMENT);
        tabs.setMaximumSize(new Dimension(Integer.MAX_VALUE, 42));
        tabTx = new Ui.RoundedButton(Strings.get("tab_tx"));
        tabRx = new Ui.RoundedButton(Strings.get("tab_rx"));
        tabLoop = new Ui.RoundedButton(Strings.get("tab_loop"));
        for (Ui.RoundedButton b : new Ui.RoundedButton[]{tabTx, tabRx, tabLoop}) {
            b.setFont(Ui.font(13, true));
            b.setBorder(new EmptyBorder(8, 6, 8, 6));
        }
        tabTx.addActionListener(e -> switchMode(MODE_TX));
        tabRx.addActionListener(e -> switchMode(MODE_RX));
        tabLoop.addActionListener(e -> switchMode(MODE_LOOP));
        tabs.add(tabTx);
        tabs.add(tabRx);
        tabs.add(tabLoop);
        rootPanel.add(tabs);
        rootPanel.add(Box.createVerticalStrut(12));
    }

    private Ui.RoundedPanel card() {
        Ui.RoundedPanel c = new Ui.RoundedPanel(null, Ui.SURFACE, Ui.STROKE, 20);
        c.setLayout(new BoxLayout(c, BoxLayout.Y_AXIS));
        c.setBorder(new EmptyBorder(14, 16, 14, 16));
        c.setAlignmentX(Component.LEFT_ALIGNMENT);
        return c;
    }

    private JPanel rowPanel() {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setLayout(new BoxLayout(p, BoxLayout.X_AXIS));
        p.setAlignmentX(Component.LEFT_ALIGNMENT);
        return p;
    }

    private void addCardChild(JComponent card, JComponent child, int top) {
        if (top > 0) card.add(Box.createVerticalStrut(top));
        child.setAlignmentX(Component.LEFT_ALIGNMENT);
        card.add(child);
    }

    private void buildTxPanel() {
        txPanel = new JPanel();
        txPanel.setLayout(new BoxLayout(txPanel, BoxLayout.Y_AXIS));
        txPanel.setOpaque(false);
        txPanel.setAlignmentX(Component.LEFT_ALIGNMENT);

        Ui.RoundedPanel ctrl = card();
        JPanel fields = new JPanel(new GridLayout(1, 2, 10, 0));
        fields.setOpaque(false);
        fields.setAlignmentX(Component.LEFT_ALIGNMENT);
        txWaveField = new Ui.DropdownField(Strings.get("label_waveform"), Ui.TX);
        txWaveField.setOnClick(this::showTxWaveformMenu);
        txFreqField = new Ui.DropdownField(Strings.get("label_frequency"), Ui.TX);
        txFreqField.setOnClick(this::showTxFrequencyMenu);
        fields.add(txWaveField);
        fields.add(txFreqField);
        fields.setMaximumSize(new Dimension(Integer.MAX_VALUE, 60));
        addCardChild(ctrl, fields, 0);
        JLabel tip = Ui.label(Strings.get("tx_freq_tip"), 11, Ui.MUTED, false);
        addCardChild(ctrl, tip, 8);
        txPreview = new WavePreview(Ui.TX);
        txPreview.setWaveform(waveform);
        addCardChild(ctrl, txPreview, 8);
        addCardChild(txPanel, ctrl, 0);

        Ui.RoundedPanel amp = card();
        JPanel ampHead = rowPanel();
        JLabel prefix = Ui.label(Strings.get("amp_prefix_tx"), 13, Ui.MUTED, true);
        txAmpValue = Ui.label(amplitudePct + "%", 18, Ui.TX, true);
        ampHead.add(prefix);
        ampHead.add(Box.createHorizontalGlue());
        ampHead.add(txAmpValue);
        ampHead.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28));
        addCardChild(amp, ampHead, 0);
        txAmpSlider = new Ui.Slider(Ui.TX);
        txAmpSlider.setValue(amplitudePct);
        txAmpSlider.setOnChange(this::setTxAmplitude);
        addCardChild(amp, txAmpSlider, 6);
        addCardChild(txPanel, amp, 12);

        Ui.WrapText hint = Ui.wrapped(Strings.get("hint_tx"), 12, Ui.MUTED, 400);
        hint.setMaximumSize(new Dimension(Integer.MAX_VALUE, hint.getPreferredSize().height));
        txPanel.add(Box.createVerticalStrut(12));
        txPanel.add(hint);
        txPanel.add(Box.createVerticalStrut(6));
    }

    private void buildRxPanel() {
        rxPanel = new JPanel();
        rxPanel.setLayout(new BoxLayout(rxPanel, BoxLayout.Y_AXIS));
        rxPanel.setOpaque(false);
        rxPanel.setAlignmentX(Component.LEFT_ALIGNMENT);

        scopeCard = new Ui.RoundedPanel(null, Ui.SURFACE, Ui.STROKE, 20);
        scopeCard.setLayout(new BoxLayout(scopeCard, BoxLayout.Y_AXIS));
        scopeCard.setBorder(new EmptyBorder(12, 10, 12, 10));
        scopeCard.setAlignmentX(Component.LEFT_ALIGNMENT);

        JPanel scopeHeader = new JPanel(new BorderLayout());
        scopeHeader.setOpaque(false);
        scopeHeader.setAlignmentX(Component.LEFT_ALIGNMENT);
        scopeHeader.setMaximumSize(new Dimension(Integer.MAX_VALUE, 34));
        JPanel leftHeader = new JPanel();
        leftHeader.setOpaque(false);
        leftHeader.setLayout(new BoxLayout(leftHeader, BoxLayout.X_AXIS));
        scopeTitle = Ui.label(Strings.get("scope_title_rx"), 13, Ui.MUTED, true);
        windowButton = new Ui.RoundedButton("");
        windowButton.setFont(Ui.font(11, true));
        windowButton.setBorder(new EmptyBorder(4, 9, 4, 9));
        windowButton.setSolid(Ui.SURFACE_2, Ui.SURFACE_3, Ui.TEXT, Ui.STROKE, 100);
        windowButton.addActionListener(e -> showTrendWindowMenu());
        leftHeader.add(scopeTitle);
        leftHeader.add(Box.createHorizontalStrut(8));
        leftHeader.add(windowButton);
        leftHeader.add(Box.createHorizontalGlue());
        scopeHeader.add(leftHeader, BorderLayout.CENTER);
        statusChip = new Ui.PillLabel(Strings.get("status_idle"), 11, Ui.MUTED, true, Ui.SURFACE_2, 100);
        scopeHeader.add(statusChip, BorderLayout.EAST);
        addCardChild(scopeCard, scopeHeader, 0);

        scope = new ScopePanel(Ui.RX);
        scope.setTrendWindowSeconds(TREND_WINDOW_SECONDS[trendWindowIndex]);
        addCardChild(scopeCard, scope, 4);

        // Readout row: 频率 / 幅值 / 置信度 / 电平 + Δ
        JPanel readoutRow = new JPanel(new GridBagLayout());
        readoutRow.setOpaque(false);
        readoutRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        readoutRow.setBorder(new EmptyBorder(4, 8, 0, 2));
        freqValue = addReadout(readoutRow, Strings.get("readout_freq"), Ui.TEXT, 1.04, 0);
        ampValue = addReadout(readoutRow, Strings.get("readout_amp"), Ui.RX, 1.47, 6);
        confValue = addReadout(readoutRow, Strings.get("readout_conf"), Ui.TEXT, 1.04, 6);
        dbValue = addReadout(readoutRow, Strings.get("readout_db"), Ui.GOOD, 1.40, 6);
        JPanel dbCol = (JPanel) dbValue.getParent();
        deltaValue = Ui.label("", 18, Ui.CURRENT_COLOR, true);
        deltaValue.setVisible(false);
        deltaValue.setAlignmentX(Component.LEFT_ALIGNMENT);
        dbCol.add(Box.createVerticalStrut(1));
        dbCol.add(deltaValue);
        addCardChild(scopeCard, readoutRow, 0);

        legendLabel = Ui.label("", 11, Ui.MUTED, false);
        legendLabel.setBorder(new EmptyBorder(8, 8, 0, 8));
        addCardChild(scopeCard, legendLabel, 0);

        stabilityLabel = Ui.label(Strings.get("stability_waiting"), 11, Ui.DIM, false);
        stabilityLabel.setBorder(new EmptyBorder(6, 8, 0, 8));
        addCardChild(scopeCard, stabilityLabel, 0);

        // Baseline row
        JPanel baselineRow = new JPanel(new BorderLayout(6, 0));
        baselineRow.setOpaque(false);
        baselineRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        baselineRow.setBorder(new EmptyBorder(8, 8, 0, 8));
        baselineInfo = Ui.label(Strings.get("baseline_info_none"), 11, Ui.DIM, false);
        baselineRow.add(baselineInfo, BorderLayout.CENTER);
        JPanel bBtns = new JPanel();
        bBtns.setOpaque(false);
        bBtns.setLayout(new BoxLayout(bBtns, BoxLayout.X_AXIS));
        manualBaselineButton = smallButton(Strings.get("baseline_manual_input"), Ui.CURRENT_COLOR);
        manualBaselineButton.setSolid(0xFF142A3E, 0xFF1E3B56, Ui.CURRENT_COLOR, Ui.CURRENT_COLOR, 8);
        manualBaselineButton.addActionListener(e -> showManualBaselineDialog());
        clearBaselineButton = smallButton(Strings.get("clear"), Ui.MUTED);
        clearBaselineButton.setSolid(Ui.SURFACE_2, Ui.SURFACE_3, Ui.MUTED, Ui.STROKE, 8);
        clearBaselineButton.setVisible(false);
        clearBaselineButton.addActionListener(e -> clearBaseline());
        baselineButton = smallButton(Strings.get("baseline_record"), 0xFF052A3A);
        baselineButton.setSolid(0xFF38BDF8, 0xFF0EA5E9, 0xFF052A3A, 8);
        baselineButton.addActionListener(e -> captureBaseline());
        bBtns.add(manualBaselineButton);
        bBtns.add(Box.createHorizontalStrut(6));
        bBtns.add(clearBaselineButton);
        bBtns.add(Box.createHorizontalStrut(6));
        bBtns.add(baselineButton);
        baselineRow.add(bBtns, BorderLayout.EAST);
        addCardChild(scopeCard, baselineRow, 0);

        clipWarn = new Ui.PillLabel(Strings.get("clip_warning"), 11, 0xFFFFD6D6, true, Ui.DANGER_SOFT, 100);
        clipWarn.setVisible(false);
        addCardChild(scopeCard, clipWarn, 8);

        // Selector row
        selectorRow = new JPanel(new GridLayout(1, 2, 10, 0));
        selectorRow.setOpaque(false);
        selectorRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        selectorRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 60));
        sharedWaveField = new Ui.DropdownField(Strings.get("label_waveform"), Ui.TX);
        sharedWaveField.setOnClick(this::showSharedWaveformMenu);
        sharedFreqField = new Ui.DropdownField(Strings.get("label_detected_frequency"), Ui.RX);
        sharedFreqField.setOnClick(this::showSharedFrequencyMenu);
        selectorRow.add(sharedWaveField);
        selectorRow.add(sharedFreqField);

        // Loop output amplitude card
        loopCard = new Ui.RoundedPanel(null, Ui.SURFACE, Ui.STROKE, 20);
        loopCard.setLayout(new BoxLayout(loopCard, BoxLayout.Y_AXIS));
        loopCard.setBorder(new EmptyBorder(10, 16, 10, 16));
        loopCard.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel loopHead = rowPanel();
        JLabel loopPrefix = Ui.label(Strings.get("amp_prefix_loop"), 13, Ui.MUTED, true);
        loopAmpValue = Ui.label(loopAmpPct + "%", 18, Ui.TX, true);
        loopHead.add(loopPrefix);
        loopHead.add(Box.createHorizontalGlue());
        loopHead.add(loopAmpValue);
        loopHead.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
        addCardChild(loopCard, loopHead, 0);
        loopAmpSlider = new Ui.Slider(Ui.TX);
        loopAmpSlider.setValue(loopAmpPct);
        loopAmpSlider.setOnChange(this::setLoopAmplitude);
        addCardChild(loopCard, loopAmpSlider, 2);

        sourceInfo = Ui.label(Strings.get("source_none"), 11, Ui.DIM, false);
        sourceInfo.setBorder(new EmptyBorder(10, 4, 0, 4));
        hintText = Ui.wrapped(Strings.get("hint_rx"), 12, Ui.MUTED, 400);
        hintText.setBorder(new EmptyBorder(6, 4, 8, 4));
    }

    private JLabel addReadout(JPanel row, String label, int color, double weight, int leftInset) {
        JPanel col = new JPanel();
        col.setOpaque(false);
        col.setLayout(new BoxLayout(col, BoxLayout.Y_AXIS));
        JLabel l = Ui.label(label, 9.5f, Ui.DIM, false);
        JLabel v = Ui.label("--", 18, color, true);
        col.add(l);
        col.add(Box.createVerticalStrut(1));
        col.add(v);
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = 0;
        c.gridx = row.getComponentCount();
        c.weightx = weight;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.insets = new Insets(0, leftInset, 0, 0);
        row.add(col, c);
        return v;
    }

    private Ui.RoundedButton smallButton(String text, int fg) {
        Ui.RoundedButton b = new Ui.RoundedButton(text);
        b.setFont(Ui.font(11, true));
        b.setBorder(new EmptyBorder(5, 10, 5, 10));
        b.setForeground(Ui.col(fg));
        return b;
    }

    private void layoutForMode() {
        centerPanel.removeAll();
        if (mode == MODE_TX) {
            centerPanel.add(txPanel);
        } else {
            rxPanel.removeAll();
            boolean loop = mode == MODE_LOOP;
            sharedWaveField.setCompact(loop);
            sharedFreqField.setCompact(loop);
            sharedWaveField.setValue(waveformLabelForShared());
            sharedWaveField.setAccent(Ui.TX);
            sharedFreqField.setTitle(Strings.get(loop ? "label_frequency" : "label_detected_frequency"));
            sharedFreqField.setAccent(loop ? Ui.TX : Ui.RX);
            scopeTitle.setText(Strings.get("scope_title_rx"));
            hintText.setText(Strings.get(loop ? "hint_loop" : "hint_rx"));
            hintText.setSize(400, Short.MAX_VALUE);
            hintText.setMaximumSize(new Dimension(Integer.MAX_VALUE, hintText.getPreferredSize().height));
            if (loop) {
                rxPanel.add(selectorRow);
                rxPanel.add(Box.createVerticalStrut(8));
                rxPanel.add(loopCard);
                rxPanel.add(Box.createVerticalStrut(10));
                rxPanel.add(scopeCard);
                rxPanel.add(Box.createVerticalStrut(10));
                rxPanel.add(sourceInfo);
                rxPanel.add(hintText);
            } else {
                rxPanel.add(scopeCard);
                rxPanel.add(Box.createVerticalStrut(12));
                rxPanel.add(selectorRow);
                rxPanel.add(sourceInfo);
                rxPanel.add(hintText);
            }
            centerPanel.add(rxPanel);
        }
        centerPanel.revalidate();
        centerPanel.repaint();
        if (rootPanel != null) {
            rootPanel.revalidate();
            rootPanel.repaint();
        }
    }

    // ---------------------------------------------------------------------------------------------
    // State updates
    // ---------------------------------------------------------------------------------------------

    private void updateAll() {
        updateTabs();
        styleLanguageButton();
        layoutForMode();
        updateWaveformUi();
        updateFrequencyFields();
        updateTxAmplitudeUi();
        updateLoopAmplitudeUi();
        updateStabilityText();
        updateBaselineUi();
        updateConfidenceUi();
        if (mode != MODE_TX) {
            updateSourceInfo();
            updateAutoUi();
            updateScopeLegendText();
            updateActionButton();
        } else {
            updateActionButton();
        }
        updateWindowButton();
    }

    private void styleLanguageButton() {
        if (languageButton == null) return;
        String shortLabel = Strings.get(Strings.isZh() ? "lang_short_en" : "lang_short_zh");
        languageButton.setText(Strings.fmt("lang_button_format", shortLabel));
    }

    private void updateTabs() {
        styleTab(tabTx, mode == MODE_TX, Ui.TX, Ui.TX_DARK);
        styleTab(tabRx, mode == MODE_RX, Ui.RX, Ui.RX_DARK);
        if (mode == MODE_LOOP) {
            tabLoop.setGradient(Ui.TX, Ui.RX, Ui.TX_PRESSED, Ui.RX_PRESSED, 0xFF06231F, 12);
        } else {
            tabLoop.setPlain();
            tabLoop.setForeground(Ui.col(Ui.MUTED));
        }
        tabLoop.setFont(Ui.font(13, true));
    }

    private void styleTab(Ui.RoundedButton tab, boolean selected, int accent, int darkText) {
        if (selected) {
            tab.setSolid(accent, accent == Ui.TX ? Ui.TX_PRESSED : Ui.RX_PRESSED, darkText, 12);
        } else {
            tab.setPlain();
            tab.setForeground(Ui.col(Ui.MUTED));
        }
        tab.setFont(Ui.font(13, true));
        tab.repaint();
    }

    private void updateActionButton() {
        if (actionButton == null) return;
        actionButton.setEnabled(true);
        if (actionBusy) {
            actionButton.setEnabled(false);
            actionButton.setText(Strings.isZh() ? "停止中…" : "Stopping…");
            actionButton.setSolid(Ui.STOP_BG, Ui.STOP_PRESSED, Ui.STOP_TEXT, 0xFF4B2A33, 16);
            actionButton.repaint();
            return;
        }
        if (mode == MODE_TX) {
            if (txRunning) styleStopAction(Strings.get("tx_stop"));
            else {
                actionButton.setText(Strings.get("tx_start"));
                actionButton.setSolid(Ui.TX, Ui.TX_PRESSED, Ui.TX_DARK, 16);
            }
        } else if (mode == MODE_RX) {
            if (rxRunning) styleStopAction(Strings.get("rx_stop"));
            else {
                actionButton.setText(Strings.get("rx_start"));
                actionButton.setSolid(Ui.RX, Ui.RX_PRESSED, Ui.RX_DARK, 16);
            }
        } else {
            if (txRunning || rxRunning) styleStopAction(Strings.get("loop_stop"));
            else {
                actionButton.setText(Strings.get("loop_start"));
                actionButton.setGradient(Ui.TX, Ui.RX, Ui.TX_PRESSED, Ui.RX_PRESSED, 0xFF06231F, 16);
            }
        }
        actionButton.repaint();
    }

    private void styleStopAction(String text) {
        actionButton.setText(text);
        actionButton.setSolid(Ui.STOP_BG, Ui.STOP_PRESSED, Ui.STOP_TEXT, 0xFF4B2A33, 16);
    }

    private void updateTxAmplitudeUi() {
        if (txAmpValue != null) txAmpValue.setText(amplitudePct + "%");
        if (txAmpSlider != null && txAmpSlider.getValue() != amplitudePct) txAmpSlider.setValue(amplitudePct);
    }

    private void updateLoopAmplitudeUi() {
        if (loopAmpValue != null) loopAmpValue.setText(loopAmpPct + "%");
        if (loopAmpSlider != null && loopAmpSlider.getValue() != loopAmpPct) loopAmpSlider.setValue(loopAmpPct);
    }

    private void updateWaveformUi() {
        if (txWaveField != null) txWaveField.setValue(Strings.waveLabel(waveform));
        if (txPreview != null) txPreview.setWaveform(waveform);
        updateSharedWaveField();
        if (mode != MODE_TX) {
            refreshScopeWithLastReading();
            updateScopeLegendText();
            updateConfidenceUi();
        }
    }

    private void updateFrequencyFields() {
        if (txFreqField != null) txFreqField.setValue(Strings.fmt("freq_value_format", frequencyHz));
        if (sharedFreqField == null) return;
        if (mode == MODE_RX && autoDetect) {
            if (autoLocked && autoTonePresent) {
                sharedFreqField.setValue(Strings.fmt("field_auto_value_format",
                        Strings.fmt("freq_value_format", (int) Math.round(autoLockedFreq))));
            } else {
                sharedFreqField.setValue(Strings.get(rxRunning ? "field_auto_detecting" : "field_auto"));
            }
        } else {
            sharedFreqField.setValue(Strings.fmt("freq_value_format", frequencyHz));
        }
    }

    private String waveformLabelForShared() {
        if (mode == MODE_RX) return rxWaveFieldValue();
        return Strings.waveLabel(waveform);
    }

    private String rxWaveFieldValue() {
        if (rxWaveMode == RX_WAVE_PRESET) return Strings.waveLabel(rxManualWave);
        if (rxWaveMode == RX_WAVE_CUSTOM) {
            return Strings.fmt("field_custom_value_format", Strings.waveLabel(rxManualWave));
        }
        int detected = ToneAutoDetector.WAVE_UNKNOWN;
        if (autoDetect) {
            if (autoLocked && autoTonePresent) detected = autoWaveform;
        } else {
            detected = manualWaveform;
        }
        return detected == ToneAutoDetector.WAVE_UNKNOWN
                ? Strings.get("field_auto")
                : Strings.fmt("field_auto_value_format", Strings.waveLabel(detected));
    }

    private void updateSharedWaveField() {
        if (sharedWaveField == null) return;
        if (mode == MODE_RX) {
            sharedWaveField.setValue(rxWaveFieldValue());
            sharedWaveField.setAccent(Ui.TX);
        } else {
            sharedWaveField.setValue(Strings.waveLabel(waveform));
            sharedWaveField.setAccent(Ui.TX);
        }
    }

    private boolean isReceiverAuto() {
        return mode == MODE_LOOP || (mode == MODE_RX && autoDetect);
    }

    private int scopeWaveformForDisplay() {
        if (mode == MODE_LOOP) {
            int detected = ToneAutoDetector.WAVE_UNKNOWN;
            if (autoLocked && autoTonePresent) detected = autoWaveform;
            return detected == ToneAutoDetector.WAVE_UNKNOWN ? Waveforms.SINE : detected;
        }
        if (mode == MODE_RX) {
            if (rxWaveMode == RX_WAVE_PRESET || rxWaveMode == RX_WAVE_CUSTOM) return rxManualWave;
            int detected = ToneAutoDetector.WAVE_UNKNOWN;
            if (autoDetect) {
                if (autoLocked && autoTonePresent) detected = autoWaveform;
            } else {
                detected = manualWaveform;
            }
            return detected == ToneAutoDetector.WAVE_UNKNOWN ? Waveforms.SINE : detected;
        }
        return Waveforms.SINE;
    }

    private void refreshScopeWithLastReading() {
        if (scope == null || !rxRunning || !rxHasReading) return;
        double activeFreq = frequencyHz;
        if (isReceiverAuto()) {
            if (!autoLocked) return;
            activeFreq = autoLockedFreq;
        }
        scope.setSignal(rxLastAmp, clampInt((int) Math.round(activeFreq), MIN_FREQ, MAX_FREQ), scopeWaveformForDisplay());
        updateScopeLegendText();
    }

    private void updateScopeLegendText() {
        if (legendLabel == null || scope == null) return;
        if (!rxRunning || !rxHasReading) {
            int idleFreq = frequencyHz;
            if (isReceiverAuto() && autoLocked) {
                idleFreq = clampInt((int) Math.round(autoLockedFreq), MIN_FREQ, MAX_FREQ);
            }
            scope.setLegendState(idleFreq, scopeWaveformForDisplay());
        }
        legendLabel.setText(scope.getLegendText());
    }

    private void updateConfidenceUi() {
        if (confValue != null) confValue.setText(scopeConfidenceText());
    }

    private String scopeConfidenceText() {
        if (mode == MODE_TX || (mode == MODE_RX && rxWaveMode != RX_WAVE_AUTO)) return "--";
        int wf;
        double conf;
        if (isReceiverAuto()) {
            if (!rxRunning || !autoLocked || !autoTonePresent) return "--";
            wf = autoWaveform;
            conf = autoWaveConfidence;
        } else {
            if (!rxRunning) return "--";
            wf = manualWaveform;
            conf = manualWaveConfidence;
        }
        if (wf == ToneAutoDetector.WAVE_UNKNOWN) return "--";
        return String.valueOf(Math.round(conf * 100f));
    }

    private void updateAutoUi() {
        updateSharedWaveField();
        refreshScopeWithLastReading();
        updateScopeLegendText();
        updateConfidenceUi();
        updateFrequencyFields();
    }

    private void updateWindowButton() {
        if (windowButton == null) return;
        windowButton.setText(Strings.fmt("trend_window_button_format", Strings.get(WINDOW_KEYS[trendWindowIndex])));
        if (scope != null) scope.setTrendWindowSeconds(TREND_WINDOW_SECONDS[trendWindowIndex]);
    }

    private void setRxStatus(int state) {
        rxStatusState = state;
        if (statusChip == null) return;
        switch (state) {
            case RX_SETTLING:
                statusChip.setText(Strings.get("status_settling"));
                statusChip.setPill(0xFFD0A15E, Ui.RX_SOFT);
                break;
            case RX_UNSTABLE:
                statusChip.setText(Strings.get("status_unstable"));
                statusChip.setPill(0xFFFFA45E, Ui.RX_SOFT);
                break;
            case RX_LOCKED:
                statusChip.setText(Strings.get("status_locked"));
                statusChip.setPill(Ui.GOOD, Ui.GOOD_SOFT);
                break;
            case RX_ERROR:
                statusChip.setText(Strings.get("status_error"));
                statusChip.setPill(Ui.DANGER, Ui.DANGER_SOFT);
                break;
            case RX_IDLE:
            default:
                statusChip.setText(Strings.get("status_idle"));
                statusChip.setPill(Ui.MUTED, Ui.SURFACE_2);
                break;
        }
    }

    private void updateStabilityText() {
        if (stabilityLabel == null) return;
        if (!rxRunning) {
            stabilityLabel.setText(Strings.get("stability_waiting"));
            stabilityLabel.setForeground(Ui.col(Ui.DIM));
            return;
        }
        if (isReceiverAuto() && !autoLocked) {
            stabilityLabel.setText(Strings.get("stability_waiting_auto"));
            stabilityLabel.setForeground(Ui.col(Ui.DIM));
            return;
        }
        if (stabCount < STAB_WINDOW) {
            stabilityLabel.setText(Strings.fmt("stability_sampling_format", stabCount, STAB_WINDOW));
            stabilityLabel.setForeground(Ui.col(Ui.DIM));
            return;
        }
        stabilityLabel.setText(Strings.fmt("stability_metrics_format", stabAmpRangeDb, stabPhaseResidDeg));
        stabilityLabel.setForeground(Ui.col(rxStable ? Ui.GOOD : 0xFFFFA45E));
    }

    private void updateSourceInfo() {
        if (sourceInfo == null) return;
        if (mode == MODE_TX) return;
        if (!rxRunning) {
            sourceInfo.setText(Strings.get("source_none"));
            return;
        }
        String src = Strings.isZh() ? "系统默认输入" : "System default input";
        sourceInfo.setText(Strings.fmt("source_line_format", src, AudioEngine.SAMPLE_RATE));
        if (scope != null) scope.setTrendSampleRateHz(publishRateForSampleRate(AudioEngine.SAMPLE_RATE));
    }

    private static double publishRateForSampleRate(int sampleRate) {
        int blocks = Math.max(1, Math.round((sampleRate / 12f) / 1024f));
        return sampleRate / (double) (blocks * 1024);
    }

    // ---------------------------------------------------------------------------------------------
    // Actions and mode switching
    // ---------------------------------------------------------------------------------------------

    private void onActionClick() {
        if (actionBusy) return;
        if (mode == MODE_TX) {
            if (txRunning) stopTx(); else startTx();
        } else if (mode == MODE_RX) {
            if (rxRunning) stopRx(); else startRx();
        } else {
            if (txRunning || rxRunning) stopLoop(); else startLoop();
        }
    }

    private void switchMode(int newMode) {
        if (newMode == mode) return;
        if (mode == MODE_RX && autoDetect && autoLocked) {
            frequencyHz = clampInt((int) Math.round(autoLockedFreq), MIN_FREQ, MAX_FREQ);
            DesktopPrefs.putInt(KEY_FREQ, frequencyHz);
        }
        stopAllAudio();
        resetAutoState();
        resetManualWaveform();
        resetBaselineState();
        engine.setTxFrequency(frequencyHz);
        mode = newMode;
        saveMode();
        rxStatusState = RX_IDLE;
        resetRxReadingUi(true);
        updateAll();
        if (scrollPane != null) scrollPane.getVerticalScrollBar().setValue(0);
    }

    private void showLanguageMenu() {
        String[] items = {Strings.get("lang_zh"), Strings.get("lang_en")};
        int checked = Strings.isZh() ? 0 : 1;
        Ui.choice(this, Strings.get("language_title"), items, checked, null, which -> {
            String target = which == 0 ? "zh" : "en";
            if (target.equals(Strings.isZh() ? "zh" : "en")) return;
            stopAllAudio();
            Strings.setLanguage(target);
            buildUi();
            updateAll();
            revalidate();
            repaint();
        });
    }

    private void setWaveform(int w) {
        waveform = Waveforms.clamp(w);
        DesktopPrefs.putInt(KEY_WAVEFORM, waveform);
        engine.setTxWaveform(waveform);
        updateWaveformUi();
        updateFrequencyFields();
        if (mode != MODE_TX) {
            updateSharedWaveField();
            updateScopeLegendText();
        }
    }

    private void setTxAmplitude(int v) {
        amplitudePct = clampInt(v, 0, MAX_AMP);
        DesktopPrefs.putInt(KEY_AMP, amplitudePct);
        engine.setTxAmplitude(amplitudePct);
        updateTxAmplitudeUi();
    }

    private void setLoopAmplitude(int v) {
        loopAmpPct = clampInt(v, 0, MAX_AMP);
        DesktopPrefs.putInt(KEY_LOOP_AMP, loopAmpPct);
        if (mode == MODE_LOOP && txRunning) engine.setTxAmplitude(loopAmpPct);
        updateLoopAmplitudeUi();
    }

    private void applyFrequencyInternal(int hz, boolean force) {
        int clamped = clampInt(hz, MIN_FREQ, MAX_FREQ);
        boolean changed = clamped != frequencyHz;
        frequencyHz = clamped;
        DesktopPrefs.putInt(KEY_FREQ, frequencyHz);
        updateFrequencyFields();
        engine.setTxFrequency(frequencyHz);
        if (!changed && !force) return;
        resetManualWaveform();
        resetBaselineState();
        if (rxRunning) {
            if (mode == MODE_LOOP) {
                engine.setRxAuto(true, frequencyHz, Math.max(10.0, 0.005 * frequencyHz));
                resetAutoState();
            }
            engine.setRxFrequency(frequencyHz);
            resetRxReadingUi(true);
            setRxStatus(RX_SETTLING);
        } else {
            resetRxReadingUi(true);
        }
        updateWaveformUi();
    }

    // ---------------------------------------------------------------------------------------------
    // Menus
    // ---------------------------------------------------------------------------------------------

    private void showTxWaveformMenu() {
        String[] labels = {
                Strings.waveLabel(Waveforms.SINE), Strings.waveLabel(Waveforms.TRIANGLE),
                Strings.waveLabel(Waveforms.SQUARE), Strings.waveLabel(Waveforms.SAWTOOTH)
        };
        Ui.choice(this, Strings.get("wave_menu_title"), labels, waveform, null, this::setWaveform);
    }

    private void showSharedWaveformMenu() {
        if (mode == MODE_RX) {
            showRxWaveformMenu();
            return;
        }
        showTxWaveformMenu();
    }

    private void showRxWaveformMenu() {
        String[] items = {
                Strings.get("field_auto"), Strings.get("field_custom_ellipsis"),
                Strings.waveLabel(Waveforms.SINE), Strings.waveLabel(Waveforms.TRIANGLE),
                Strings.waveLabel(Waveforms.SQUARE), Strings.waveLabel(Waveforms.SAWTOOTH)
        };
        int checked;
        if (rxWaveMode == RX_WAVE_AUTO) checked = 0;
        else if (rxWaveMode == RX_WAVE_CUSTOM) checked = 1;
        else checked = 2 + rxManualWave;
        Ui.choice(this, Strings.get("wave_menu_title"), items, checked, null, which -> {
            if (which == 0) {
                rxWaveMode = RX_WAVE_AUTO;
                DesktopPrefs.putInt(KEY_RX_WAVE_MODE, rxWaveMode);
                resetManualWaveform();
                updateWaveformUi();
                updateFrequencyFields();
            } else if (which == 1) {
                showRxCustomWaveMenu();
            } else {
                rxWaveMode = RX_WAVE_PRESET;
                rxManualWave = Waveforms.clamp(which - 2);
                DesktopPrefs.putInt(KEY_RX_WAVE_MODE, rxWaveMode);
                DesktopPrefs.putInt(KEY_RX_WAVE_MANUAL, rxManualWave);
                updateWaveformUi();
                updateFrequencyFields();
            }
        });
    }

    private void showRxCustomWaveMenu() {
        String[] labels = {
                Strings.waveFullLabel(Waveforms.SINE), Strings.waveFullLabel(Waveforms.TRIANGLE),
                Strings.waveFullLabel(Waveforms.SQUARE), Strings.waveFullLabel(Waveforms.SAWTOOTH)
        };
        Ui.choice(this, Strings.get("custom_wave_title"), labels, rxManualWave, null, which -> {
            rxWaveMode = RX_WAVE_CUSTOM;
            rxManualWave = Waveforms.clamp(which);
            DesktopPrefs.putInt(KEY_RX_WAVE_MODE, rxWaveMode);
            DesktopPrefs.putInt(KEY_RX_WAVE_MANUAL, rxManualWave);
            updateWaveformUi();
            updateFrequencyFields();
        });
    }

    private void showTxFrequencyMenu() {
        String[] items = new String[1 + FREQ_PRESETS.length];
        items[0] = Strings.fmt("field_custom_current_format", frequencyHz);
        for (int i = 0; i < FREQ_PRESETS.length; i++) {
            items[i + 1] = Strings.fmt("freq_value_format", FREQ_PRESETS[i]);
        }
        Ui.choice(this, Strings.get("freq_menu_title"), items, -1, null, which -> {
            if (which == 0) {
                showCustomFrequencyDialog(false);
            } else {
                applyFrequencyInternal(FREQ_PRESETS[which - 1], false);
            }
        });
    }

    private void showSharedFrequencyMenu() {
        if (mode == MODE_LOOP) {
            showTxFrequencyMenu();
            return;
        }
        // RX: 自动 / 自定义… / 预设
        String[] items = new String[2 + FREQ_PRESETS.length];
        items[0] = Strings.get("field_auto");
        items[1] = Strings.fmt("field_custom_current_format", frequencyHz);
        for (int i = 0; i < FREQ_PRESETS.length; i++) {
            items[i + 2] = Strings.fmt("freq_value_format", FREQ_PRESETS[i]);
        }
        int checked = autoDetect ? 0 : (containsPreset(frequencyHz) ? 2 + presetIndex(frequencyHz) : 1);
        Ui.choice(this, Strings.get("freq_menu_title"), items, checked, null, which -> {
            if (which == 0) {
                enableAutoDetect();
            } else if (which == 1) {
                autoDetect = false;
                DesktopPrefs.putBoolean(KEY_RX_AUTO_FREQ, false);
                showCustomFrequencyDialog(true);
            } else {
                autoDetect = false;
                DesktopPrefs.putBoolean(KEY_RX_AUTO_FREQ, false);
                applyFrequencyInternal(FREQ_PRESETS[which - 2], false);
            }
            updateAutoUi();
        });
    }

    private static boolean containsPreset(int hz) {
        return presetIndex(hz) >= 0;
    }

    private static int presetIndex(int hz) {
        for (int i = 0; i < FREQ_PRESETS.length; i++) {
            if (FREQ_PRESETS[i] == hz) return i;
        }
        return -1;
    }

    private void enableAutoDetect() {
        if (mode != MODE_RX) return;
        autoDetect = true;
        DesktopPrefs.putBoolean(KEY_RX_AUTO_FREQ, true);
        resetAutoState();
        resetManualWaveform();
        resetBaselineState();
        if (rxRunning) {
            engine.setRxAuto(true, 0, 0);
            engine.setRxFrequency(frequencyHz);
            resetRxReadingUi(true);
            setRxStatus(RX_SETTLING);
        } else {
            resetRxReadingUi(true);
        }
        updateFrequencyFields();
        updateWaveformUi();
        updateAutoUi();
        updateStabilityText();
    }

    private void showCustomFrequencyDialog(boolean inRx) {
        String initial = String.valueOf(frequencyHz);
        String result = Ui.input(this, Strings.get("custom_freq_title"), initial,
                Strings.get("custom_freq_hint"), text -> {
                    try {
                        double v = Double.parseDouble(text.replace(',', '.'));
                        if (v < MIN_FREQ || v > MAX_FREQ) return Strings.get("custom_freq_invalid");
                        return null;
                    } catch (Exception e) {
                        return Strings.get("custom_freq_invalid");
                    }
                });
        if (result == null) return;
        try {
            int hz = clampInt((int) Math.round(Double.parseDouble(result.replace(',', '.'))), MIN_FREQ, MAX_FREQ);
            if (inRx) {
                autoDetect = false;
                DesktopPrefs.putBoolean(KEY_RX_AUTO_FREQ, false);
            }
            applyFrequencyInternal(hz, false);
            updateAutoUi();
        } catch (Exception ignored) {
        }
    }

    private void showTrendWindowMenu() {
        String[] labels = new String[WINDOW_KEYS.length];
        for (int i = 0; i < WINDOW_KEYS.length; i++) labels[i] = Strings.get(WINDOW_KEYS[i]);
        Ui.choice(this, Strings.get("trend_window_title"), labels, trendWindowIndex, null, which -> {
            trendWindowIndex = which;
            DesktopPrefs.putInt(KEY_TREND_WINDOW, trendWindowIndex);
            updateWindowButton();
        });
    }

    // ---------------------------------------------------------------------------------------------
    // Audio control
    // ---------------------------------------------------------------------------------------------

    private void startTx() {
        String err = engine.startTx(frequencyHz, amplitudePct, waveform, message -> SwingUtilities.invokeLater(() -> {
            if (mode == MODE_TX && txRunning) {
                txRunning = false;
                updateActionButton();
                Ui.toast(this, Strings.fmt("tx_failed_format", message), 2400);
            }
        }));
        if (err != null) {
            Ui.toast(this, Strings.fmt("tx_failed_format", err), 2600);
            return;
        }
        txRunning = true;
        actionBusy = false;
        actionButton.setEnabled(true);
        updateActionButton();
        updateWaveformUi();
    }

    /**
     * Stops run off the EDT (with the action button disabled until done) so a
     * slow audio-line close can never freeze the UI or turn a double-click into
     * stop-then-restart.
     */
    private void runStopAsync(String name, Runnable stopWork) {
        actionBusy = true;
        updateActionButton();
        Thread t = new Thread(() -> {
            try {
                stopWork.run();
            } catch (Throwable ignored) {
            } finally {
                SwingUtilities.invokeLater(() -> {
                    actionBusy = false;
                    updateActionButton();
                });
            }
        }, name);
        t.setDaemon(true);
        t.start();
    }

    private void stopTx() {
        if (actionBusy) return;
        txRunning = false;
        runStopAsync("bobo-stop-tx", engine::stopTx);
    }

    private void startRx() {
        resetAutoState();
        resetManualWaveform();
        rxSession++;
        final long session = rxSession;
        engine.setRxAuto(true, 0.0, 0.0);
        String err = engine.startRx(frequencyHz, makeRxListener(session));
        if (err != null) {
            rxRunning = false;
            failRxStart(Strings.fmt("rx_failed_format", err));
            return;
        }
        rxRunning = true;
        actionBusy = false;
        rxHasReading = false;
        resetStability();
        beginBaselineSession();
        rxLastClipMs = 0;
        scope.resetTrend();
        if (clipWarn != null) clipWarn.setVisible(false);
        showWaitingForReading();
        setRxStatus(RX_SETTLING);
        updateSourceInfo();
        updateActionButton();
        updateFrequencyFields();
        updateAutoUi();
        updateStabilityText();
    }

    private void startLoop() {
        resetAutoState();
        resetManualWaveform();
        rxSession++;
        final long session = rxSession;
        engine.setTxFrequency(frequencyHz);
        engine.setTxAmplitude(loopAmpPct);
        engine.setTxWaveform(waveform);
        String txErr = engine.startTx(frequencyHz, loopAmpPct, waveform, message -> SwingUtilities.invokeLater(() -> {
            if (mode == MODE_LOOP) {
                handleRxFailure(Strings.fmt("loop_tx_failed_format", message));
            }
        }));
        if (txErr != null) {
            txRunning = false;
            Ui.toast(this, Strings.fmt("loop_tx_failed_format", txErr), 2600);
            updateActionButton();
            return;
        }
        txRunning = true;
        engine.setRxAuto(true, frequencyHz, Math.max(10.0, 0.005 * frequencyHz));
        String rxErr = engine.startRx(frequencyHz, makeRxListener(session));
        if (rxErr != null) {
            engine.stopTx();
            txRunning = false;
            rxRunning = false;
            failRxStart(Strings.fmt("rx_failed_format", rxErr));
            return;
        }
        rxRunning = true;
        actionBusy = false;
        rxHasReading = false;
        resetStability();
        beginBaselineSession();
        rxLastClipMs = 0;
        scope.resetTrend();
        if (clipWarn != null) clipWarn.setVisible(false);
        showWaitingForReading();
        setRxStatus(RX_SETTLING);
        updateSourceInfo();
        updateActionButton();
        updateFrequencyFields();
        updateAutoUi();
        updateStabilityText();
        updateWaveformUi();
    }

    private AudioEngine.RxListener makeRxListener(final long session) {
        return new AudioEngine.RxListener() {
            @Override
            public void onReading(double amplitude, double db, double phaseRad, boolean clipping) {
                SwingUtilities.invokeLater(() -> {
                    if (rxRunning && mode != MODE_TX && session == rxSession) {
                        handleRxReading(amplitude, db, phaseRad, clipping);
                    }
                });
            }

            @Override
            public void onAuto(ToneAutoDetector.Result result) {
                SwingUtilities.invokeLater(() -> {
                    if (rxRunning && mode != MODE_TX && session == rxSession) {
                        if (isReceiverAuto()) handleAutoResult(result);
                        else handleManualRxDetection(result);
                    }
                });
            }

            @Override
            public void onError(String message) {
                SwingUtilities.invokeLater(() -> {
                    if (rxRunning && mode != MODE_TX && session == rxSession) {
                        handleRxFailure(Strings.fmt("rx_failed_format", message));
                    }
                });
            }
        };
    }

    private void failRxStart(String message) {
        rxRunning = false;
        actionBusy = false;
        rxHasReading = false;
        resetStability();
        resetManualWaveform();
        if (isReceiverAuto()) resetAutoState();
        endBaselineSession();
        setRxStatus(RX_ERROR);
        if (sourceInfo != null) sourceInfo.setText(Strings.fmt("source_error_format", message));
        updateStabilityText();
        updateActionButton();
        updateAutoUi();
        Ui.toast(this, message, 2600);
    }

    private void handleRxFailure(String message) {
        if (!rxRunning && mode != MODE_LOOP) return;
        rxSession++;
        engine.stopRx();
        rxRunning = false;
        rxHasReading = false;
        resetStability();
        resetManualWaveform();
        if (isReceiverAuto()) resetAutoState();
        endBaselineSession();
        updateStabilityText();
        if (clipWarn != null) clipWarn.setVisible(false);
        if (mode == MODE_LOOP && txRunning) {
            engine.stopTx();
            txRunning = false;
        }
        setRxStatus(RX_ERROR);
        if (sourceInfo != null) sourceInfo.setText(Strings.fmt("source_error_format", message));
        updateActionButton();
        updateFrequencyFields();
        updateAutoUi();
        Ui.toast(this, message, 2600);
    }

    private void uiAfterRxStopped() {
        rxRunning = false;
        rxHasReading = false;
        resetStability();
        resetManualWaveform();
        if (isReceiverAuto()) resetAutoState();
        endBaselineSession();
        updateStabilityText();
        if (clipWarn != null) clipWarn.setVisible(false);
        setRxStatus(RX_IDLE);
        updateFrequencyFields();
        updateAutoUi();
        showWaitingForReading();
        updateSourceInfo();
    }

    private void stopRx() {
        if (actionBusy) return;
        rxSession++;
        uiAfterRxStopped();
        runStopAsync("bobo-stop-rx", engine::stopRx);
    }

    private void stopLoop() {
        if (actionBusy) return;
        rxSession++;
        uiAfterRxStopped();
        txRunning = false;
        runStopAsync("bobo-stop-loop", () -> {
            engine.stopRx();
            engine.stopTx();
        });
    }

    private void stopAllAudio() {
        rxSession++;
        engine.stopRx();
        engine.stopTx();
        txRunning = false;
        rxRunning = false;
        actionBusy = false;
        rxHasReading = false;
        resetStability();
        resetManualWaveform();
        if (isReceiverAuto()) resetAutoState();
        endBaselineSession();
        if (clipWarn != null) clipWarn.setVisible(false);
        setRxStatus(RX_IDLE);
        updateStabilityText();
        updateActionButton();
    }

    private void shutdown() {
        stopAllAudio();
        if (previewTimer != null) previewTimer.stop();
        if (clipTimer != null) clipTimer.stop();
        dispose();
        System.exit(0);
    }

    // ---------------------------------------------------------------------------------------------
    // Readings, stability and baseline
    // ---------------------------------------------------------------------------------------------

    private void handleRxReading(double amplitude, double db, double phaseRad, boolean clipping) {
        long now = System.currentTimeMillis();
        if (isReceiverAuto() && !autoLocked) return;
        rxHasReading = true;
        rxLastAmp = amplitude;
        rxLastDb = db;

        double activeFreq = frequencyHz;
        String freqText = String.valueOf(frequencyHz);
        if (isReceiverAuto()) {
            activeFreq = autoLockedFreq;
            freqText = formatAutoFrequencyValue(autoLockedFreq);
        }
        if (scope != null) {
            scope.setSignal(amplitude, clampInt((int) Math.round(activeFreq), MIN_FREQ, MAX_FREQ),
                    scopeWaveformForDisplay());
        }
        if (freqValue != null) freqValue.setText(freqText);
        if (ampValue != null) ampValue.setText(formatAmplitude(amplitude));
        if (dbValue != null) {
            dbValue.setForeground(Ui.col(Ui.GOOD));
            dbValue.setText(formatDb(db));
        }
        updateScopeLegendText();
        if (scope != null) scope.addLevelDb(db);

        stabAmp[stabPos] = amplitude;
        stabPhase[stabPos] = phaseRad;
        stabDb[stabPos] = db;
        stabPos = (stabPos + 1) % STAB_WINDOW;
        if (stabCount < STAB_WINDOW) stabCount++;
        int desired;
        if (stabCount < STAB_WINDOW) {
            desired = RX_SETTLING;
        } else {
            computeStabilityMetrics();
            boolean stable = stabAmpRangeDb <= STAB_AMP_RANGE_DB && stabPhaseResidDeg <= STAB_PHASE_RESID_DEG;
            desired = stable ? RX_LOCKED : RX_UNSTABLE;
        }
        boolean stableNow = desired == RX_LOCKED;
        rxStable = stableNow;
        if (desired != rxStatusState) setRxStatus(desired);
        updateStabilityText();

        if (rxStable && rxHasReading && baselineDb == null && !autoBaselineSuppressed) {
            baselineDb = medianStableDb();
            baselineAuto = true;
            if (scope != null) scope.setBaseline(baselineDb);
            updateBaselineUi();
        }
        updateAttenUi(db);

        if (clipping) rxLastClipMs = now;
        boolean showClip = rxLastClipMs > 0 && (now - rxLastClipMs) < 1800;
        if (clipWarn != null) {
            clipWarn.setVisible(showClip);
            if (showClip) {
                if (clipTimer != null) clipTimer.stop();
                clipTimer = new Timer(1850, e -> {
                    if (clipWarn != null) clipWarn.setVisible(false);
                });
                clipTimer.setRepeats(false);
                clipTimer.start();
            }
        }
        updateConfidenceUi();
        updateAutoUi();
    }

    private void computeStabilityMetrics() {
        final int n = STAB_WINDOW;
        double[] amps = new double[n];
        double[] phase = new double[n];
        int start = (stabPos - stabCount + n * 2) % n;
        double minAmp = Double.MAX_VALUE;
        double maxAmp = 0.0;
        for (int i = 0; i < n; i++) {
            int idx = (start + i) % n;
            amps[i] = stabAmp[idx];
            phase[i] = stabPhase[idx];
            minAmp = Math.min(minAmp, amps[i]);
            maxAmp = Math.max(maxAmp, amps[i]);
        }
        stabAmpRangeDb = minAmp <= 0.0 ? 999.0 : 20.0 * Math.log10(maxAmp / minAmp);
        for (int i = 1; i < n; i++) {
            while (phase[i] - phase[i - 1] > Math.PI) phase[i] -= 2.0 * Math.PI;
            while (phase[i] - phase[i - 1] < -Math.PI) phase[i] += 2.0 * Math.PI;
        }
        double meanI = (n - 1) / 2.0;
        double meanP = 0.0;
        for (double v : phase) meanP += v;
        meanP /= n;
        double sxy = 0.0, sxx = 0.0;
        for (int i = 0; i < n; i++) {
            sxy += (i - meanI) * (phase[i] - meanP);
            sxx += (i - meanI) * (i - meanI);
        }
        double slope = sxx > 0.0 ? sxy / sxx : 0.0;
        double intercept = meanP - slope * meanI;
        double sse = 0.0;
        for (int i = 0; i < n; i++) {
            double r = phase[i] - (slope * i + intercept);
            sse += r * r;
        }
        stabPhaseResidDeg = Math.min(180.0, Math.sqrt(sse / n) * 180.0 / Math.PI);
    }

    private double medianStableDb() {
        if (stabCount <= 0) return rxLastDb;
        double[] vals = new double[stabCount];
        System.arraycopy(stabDb, 0, vals, 0, stabCount);
        return new Median().evaluate(vals);
    }

    private void resetStability() {
        stabPos = 0;
        stabCount = 0;
        rxStable = false;
        stabAmpRangeDb = 0.0;
        stabPhaseResidDeg = 0.0;
    }

    private void showWaitingForReading() {
        rxHasReading = false;
        rxLastAmp = 0.0;
        rxLastDb = 0.0;
        if (scope != null) scope.clear();
        if (freqValue != null) {
            if (mode != MODE_TX && isReceiverAuto()) {
                freqValue.setText(autoLocked ? formatAutoFrequencyValue(autoLockedFreq) : Strings.get("field_auto"));
            } else {
                freqValue.setText(String.valueOf(frequencyHz));
            }
        }
        if (ampValue != null) ampValue.setText("--");
        if (confValue != null) confValue.setText("--");
        if (dbValue != null) dbValue.setText("--");
        if (deltaValue != null) deltaValue.setVisible(false);
        if (clipWarn != null) clipWarn.setVisible(false);
        updateStabilityText();
        updateAutoUi();
    }

    private void resetRxReadingUi(boolean resetChart) {
        rxLastClipMs = 0;
        resetStability();
        resetManualWaveform();
        resetAutoBaselineForNewReading();
        if (resetChart && scope != null) scope.resetTrend();
        showWaitingForReading();
    }

    private void resetBaselineState() {
        baselineDb = null;
        baselineAuto = false;
        autoBaselineSuppressed = false;
        if (scope != null) scope.setBaseline(null);
        updateBaselineUi();
        if (deltaValue != null) deltaValue.setVisible(false);
    }

    private void beginBaselineSession() {
        autoBaselineSuppressed = false;
        if (baselineAuto) {
            baselineDb = null;
            baselineAuto = false;
            if (scope != null) scope.setBaseline(null);
        }
        updateBaselineUi();
    }

    private void endBaselineSession() {
        autoBaselineSuppressed = false;
        if (baselineAuto) {
            baselineDb = null;
            baselineAuto = false;
            if (scope != null) scope.setBaseline(null);
        }
        updateBaselineUi();
        if (deltaValue != null) deltaValue.setVisible(false);
    }

    private void resetAutoBaselineForNewReading() {
        if (baselineAuto) {
            baselineDb = null;
            baselineAuto = false;
            if (scope != null) scope.setBaseline(null);
        }
        updateBaselineUi();
        if (deltaValue != null) deltaValue.setVisible(false);
    }

    private void updateBaselineUi() {
        if (baselineInfo == null) return;
        boolean has = baselineDb != null;
        if (has) {
            baselineInfo.setText(Strings.fmt(baselineAuto ? "baseline_info_auto_format" : "baseline_info_manual_format",
                    formatDb(baselineDb)));
            baselineInfo.setForeground(Ui.col(Ui.BASELINE_COLOR));
        } else {
            baselineInfo.setText(Strings.get("baseline_info_none"));
            baselineInfo.setForeground(Ui.col(Ui.DIM));
        }
        if (baselineButton != null) {
            baselineButton.setText(Strings.get(has ? "baseline_reset" : "baseline_record"));
        }
        if (clearBaselineButton != null) clearBaselineButton.setVisible(has);
        if (!has && deltaValue != null) deltaValue.setVisible(false);
    }

    private void updateAttenUi(double db) {
        if (deltaValue == null) return;
        if (baselineDb == null || !rxRunning || !rxHasReading) {
            deltaValue.setVisible(false);
            return;
        }
        double delta = db - baselineDb;
        deltaValue.setVisible(true);
        deltaValue.setText(Strings.fmt("delta_format", String.format(Locale.US, "%.1f", Math.abs(delta))));
        deltaValue.setForeground(Ui.col(Ui.CURRENT_COLOR));
    }

    private void setManualBaseline(double value, boolean showToast) {
        baselineDb = Math.max(-140.0, Math.min(0.0, value));
        baselineAuto = false;
        autoBaselineSuppressed = false;
        if (scope != null) scope.setBaseline(baselineDb);
        updateBaselineUi();
        if (rxRunning && rxHasReading) updateAttenUi(rxLastDb);
        else if (deltaValue != null) deltaValue.setVisible(false);
        if (showToast) Ui.toast(this, Strings.fmt("baseline_manual_set_format", formatDb(baselineDb)), 1000);
    }

    private void showManualBaselineDialog() {
        double initial = baselineDb != null ? baselineDb : (rxHasReading ? rxLastDb : -60.0);
        String result = Ui.input(this, Strings.get("baseline_manual_title"),
                String.format(Locale.US, "%.1f", initial), Strings.get("baseline_manual_hint"), text -> {
                    try {
                        double v = Double.parseDouble(text.trim().replace(',', '.'));
                        if (v < -140.0 || v > 0.0) return Strings.get("baseline_manual_invalid");
                        return null;
                    } catch (Exception e) {
                        return Strings.get("baseline_manual_invalid");
                    }
                });
        if (result != null) {
            try {
                setManualBaseline(Double.parseDouble(result.replace(',', '.')), true);
            } catch (Exception ignored) {
            }
        }
    }

    private void captureBaseline() {
        if (!rxRunning) {
            Ui.toast(this, Strings.get("baseline_toast_start_first"), 1600);
            return;
        }
        if (isReceiverAuto() && (!autoLocked || !autoTonePresent)) {
            Ui.toast(this, Strings.get("baseline_toast_auto_wait"), 1600);
            return;
        }
        if (!rxStable || !rxHasReading) {
            Ui.toast(this, Strings.get("baseline_toast_not_stable"), 1800);
            return;
        }
        baselineDb = medianStableDb();
        baselineAuto = false;
        autoBaselineSuppressed = false;
        if (scope != null) scope.setBaseline(baselineDb);
        updateBaselineUi();
        updateAttenUi(rxLastDb);
        Ui.toast(this, Strings.fmt("baseline_recorded_format", formatDb(baselineDb)), 1000);
    }

    private void clearBaseline() {
        if (baselineDb == null) return;
        baselineDb = null;
        baselineAuto = false;
        autoBaselineSuppressed = true;
        if (scope != null) scope.setBaseline(null);
        updateBaselineUi();
        if (deltaValue != null) deltaValue.setVisible(false);
    }

    // ---------------------------------------------------------------------------------------------
    // Automatic detection
    // ---------------------------------------------------------------------------------------------

    private void resetAutoState() {
        autoLocked = false;
        autoLockedFreq = 0.0;
        autoTonePresent = false;
        autoLostCount = 0;
        autoDifferentCount = 0;
        autoCandidateFreq = 0.0;
        autoWaveform = ToneAutoDetector.WAVE_UNKNOWN;
        autoWaveConfidence = 0.0;
        autoHarmonicsMeasured = false;
        resetAutoVotes();
    }

    private void resetAutoVotes() {
        autoVotePos = 0;
        autoVoteCount = 0;
        Arrays.fill(autoVotes, ToneAutoDetector.WAVE_UNKNOWN);
        Arrays.fill(autoVoteConfidence, 0.0);
    }

    private void resetManualWaveform() {
        manualWaveform = ToneAutoDetector.WAVE_UNKNOWN;
        manualWaveConfidence = 0.0;
        manualHarmonicsMeasured = false;
        manualLostCount = 0;
        manualVotePos = 0;
        manualVoteCount = 0;
        Arrays.fill(manualVotes, ToneAutoDetector.WAVE_UNKNOWN);
        Arrays.fill(manualVoteConfidence, 0.0);
    }

    private void handleManualRxDetection(ToneAutoDetector.Result result) {
        if (result == null || mode != MODE_RX || autoDetect) return;
        double tolerance = Math.max(4.0, 0.004 * frequencyHz);
        boolean matches = result.frequencyHz > 0.0
                && result.snrDb >= AUTO_LOCK_MIN_SNR_DB
                && Math.abs(result.frequencyHz - frequencyHz) <= tolerance;
        if (!matches) {
            manualLostCount++;
            if (manualLostCount >= AUTO_LOST_FRAMES && manualWaveform != ToneAutoDetector.WAVE_UNKNOWN) {
                resetManualWaveform();
                updateAutoUi();
            }
            return;
        }
        manualLostCount = 0;
        pushManualVote(result);
        updateAutoUi();
    }

    private void pushManualVote(ToneAutoDetector.Result result) {
        manualVotes[manualVotePos] = result.waveform;
        manualVoteConfidence[manualVotePos] = result.confidence;
        manualVotePos = (manualVotePos + 1) % manualVotes.length;
        if (manualVoteCount < manualVotes.length) manualVoteCount++;
        int n = manualVoteCount;
        int bestWave = result.waveform;
        int bestCount = 0;
        for (int i = 0; i < n; i++) {
            if (manualVotes[i] == bestWave) bestCount++;
        }
        int[] candidates = {Waveforms.SINE, Waveforms.TRIANGLE, Waveforms.SQUARE, ToneAutoDetector.WAVE_UNKNOWN};
        for (int w : candidates) {
            int count = 0;
            for (int i = 0; i < n; i++) if (manualVotes[i] == w) count++;
            if (count > bestCount) {
                bestCount = count;
                bestWave = w;
            }
        }
        double confSum = 0.0;
        int confCount = 0;
        for (int i = 0; i < n; i++) {
            if (manualVotes[i] == bestWave) {
                confSum += manualVoteConfidence[i];
                confCount++;
            }
        }
        manualWaveform = bestWave;
        manualWaveConfidence = confCount > 0 ? confSum / confCount : result.confidence;
        manualHarmonicsMeasured = result.harmonicsMeasured;
    }

    private void handleAutoResult(ToneAutoDetector.Result result) {
        if (result == null) return;
        if (result.frequencyHz <= 0.0) {
            if (!autoLocked) {
                autoCandidateFreq = 0.0;
                autoDifferentCount = 0;
                updateAutoUi();
                return;
            }
            autoLostCount++;
            if (autoLostCount >= AUTO_LOST_FRAMES && autoTonePresent) {
                autoTonePresent = false;
                updateAutoUi();
                updateFrequencyFields();
            }
            return;
        }
        double freq = result.frequencyHz;
        if (!autoLocked) {
            if (result.snrDb < AUTO_LOCK_MIN_SNR_DB) {
                autoCandidateFreq = 0.0;
                autoDifferentCount = 0;
                updateAutoUi();
                return;
            }
            double tolerance = Math.max(AUTO_RELOCK_MIN_HZ, AUTO_RELOCK_REL * freq);
            if (autoCandidateFreq > 0.0 && Math.abs(freq - autoCandidateFreq) <= tolerance) {
                autoDifferentCount++;
            } else {
                autoCandidateFreq = freq;
                autoDifferentCount = 1;
            }
            if (autoDifferentCount >= AUTO_RELOCK_FRAMES) lockAutoFrequency(freq, result);
            else updateAutoUi();
            return;
        }
        double tolerance = Math.max(AUTO_RELOCK_MIN_HZ, AUTO_RELOCK_REL * autoLockedFreq);
        if (Math.abs(freq - autoLockedFreq) > tolerance) {
            if (autoCandidateFreq > 0.0 && Math.abs(freq - autoCandidateFreq) <= tolerance) {
                autoDifferentCount++;
            } else {
                autoCandidateFreq = freq;
                autoDifferentCount = 1;
            }
            if (autoDifferentCount >= AUTO_RELOCK_FRAMES && result.snrDb >= AUTO_LOCK_MIN_SNR_DB) {
                lockAutoFrequency(freq, result);
                return;
            }
            autoLostCount++;
            if (autoLostCount >= AUTO_LOST_FRAMES && autoTonePresent) {
                autoTonePresent = false;
                autoLostCount = AUTO_LOST_FRAMES;
                updateAutoUi();
                updateFrequencyFields();
            }
            return;
        }
        autoCandidateFreq = 0.0;
        autoDifferentCount = 0;
        autoLostCount = 0;
        boolean wasTonePresent = autoTonePresent;
        autoTonePresent = true;
        pushAutoVote(result);
        updateAutoUi();
        if (!wasTonePresent) updateFrequencyFields();
    }

    private void lockAutoFrequency(double freq, ToneAutoDetector.Result result) {
        autoLocked = true;
        autoLockedFreq = freq;
        autoTonePresent = true;
        autoLostCount = 0;
        autoDifferentCount = 0;
        autoCandidateFreq = 0.0;
        resetAutoVotes();
        engine.setRxFrequency(freq);
        resetRxReadingUi(true);
        setRxStatus(RX_SETTLING);
        pushAutoVote(result);
        updateFrequencyFields();
        updateAutoUi();
    }

    private void pushAutoVote(ToneAutoDetector.Result result) {
        autoVotes[autoVotePos] = result.waveform;
        autoVoteConfidence[autoVotePos] = result.confidence;
        autoVotePos = (autoVotePos + 1) % autoVotes.length;
        if (autoVoteCount < autoVotes.length) autoVoteCount++;
        int n = autoVoteCount;
        int bestWave = result.waveform;
        int bestCount = 0;
        for (int i = 0; i < n; i++) {
            if (autoVotes[i] == bestWave) bestCount++;
        }
        int[] candidates = {Waveforms.SINE, Waveforms.TRIANGLE, Waveforms.SQUARE, ToneAutoDetector.WAVE_UNKNOWN};
        for (int w : candidates) {
            int count = 0;
            for (int i = 0; i < n; i++) if (autoVotes[i] == w) count++;
            if (count > bestCount) {
                bestCount = count;
                bestWave = w;
            }
        }
        double confSum = 0.0;
        int confCount = 0;
        for (int i = 0; i < n; i++) {
            if (autoVotes[i] == bestWave) {
                confSum += autoVoteConfidence[i];
                confCount++;
            }
        }
        autoWaveform = bestWave;
        autoWaveConfidence = confCount > 0 ? confSum / confCount : result.confidence;
        autoHarmonicsMeasured = result.harmonicsMeasured;
    }

    // ---------------------------------------------------------------------------------------------
    // Formatting helpers
    // ---------------------------------------------------------------------------------------------

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static String formatDb(double db) {
        return String.format(Locale.US, "%.1f", db).replace('-', '−');
    }

    private static String formatAmplitude(double amplitude) {
        if (amplitude < 0.0001) return String.format(Locale.US, "%.6f", amplitude);
        if (amplitude < 0.01) return String.format(Locale.US, "%.5f", amplitude);
        return String.format(Locale.US, "%.4f", amplitude);
    }

    private static String formatAutoFrequencyValue(double freq) {
        double rounded = Math.round(freq);
        if (Math.abs(freq - rounded) < 0.05) return String.valueOf((long) rounded);
        return String.format(Locale.US, "%.1f", freq);
    }
}
