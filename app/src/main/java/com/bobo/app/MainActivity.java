package com.bobo.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.apache.commons.math3.stat.descriptive.rank.Median;

import java.util.Locale;

/**
 * Signal generator + oscilloscope-style receiver + single-phone loopback.
 *
 * Three mutually exclusive modes:
 *  - 发射 TX: speaker sine generator, digital amplitude capped at 20 %, media volume capped at 20 %.
 *  - 接收 RX: microphone narrow-band lock-in receiver with recovered-sine scope, amplitude/dBFS readout.
 *  - 环回 LOOP: transmits and receives simultaneously at the same frequency; amplitude/volume capped at 10 %.
 *
 * The oscilloscope shows the recovered waveform on the left axis and the rolling dBFS level
 * trend on the right axis; the trend window selector sits in the scope title row.
 */
public class MainActivity extends Activity {

    private static final String TAG = "MainActivity";
    private static final int REQ_RECORD_AUDIO = 71;
    private static final String PREFS = "bobo_prefs";
    private static final String KEY_FREQ = "frequency_hz";
    private static final String KEY_AMP = "amplitude_pct";
    private static final String KEY_LOOP_AMP = "loop_amplitude_pct";
    private static final String KEY_WAVEFORM = "waveform";
    private static final String KEY_MODE = "mode";
    private static final String KEY_RX_MODE_OLD = "rx_mode";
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

    /** Stability decision: sliding window of readings, ~1.4 s at 11.7 readings/s. */
    private static final int STAB_WINDOW = 16;
    private static final double STAB_AMP_RANGE_DB = 1.2;
    private static final double STAB_PHASE_RESID_DEG = 5.0;
    private static final long PERMISSION_CLICK_GUARD_MS = 2500;

    /** Auto-detection tracking: re-lock only after consecutive differing estimates, tolerate jitter. */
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

    private static final int[] TREND_WINDOW_LABEL_RES = {
            R.string.window_15s, R.string.window_30s, R.string.window_1m, R.string.window_2m,
            R.string.window_5m, R.string.window_10m, R.string.window_30m,
            R.string.window_1h, R.string.window_2h, R.string.window_4h, R.string.window_6h,
            R.string.window_8h, R.string.window_12h, R.string.window_24h
    };
    private static final double[] TREND_WINDOW_SECONDS = {
            15, 30, 60, 120, 300, 600, 1800, 3600, 7200, 14400, 21600, 28800, 43200, 86400
    };
    private static final int DEFAULT_TREND_WINDOW_INDEX = 1; // 30 s

    private SharedPreferences prefs;
    private Handler mainHandler;
    private ToneTransmitter transmitter;
    private ToneReceiver receiver;

    private int frequencyHz = DEFAULT_FREQ;
    private int amplitudePct = DEFAULT_TX_AMP;
    private int loopAmpPct = DEFAULT_LOOP_AMP;
    private int waveform = Waveforms.SINE;
    private int mode = MODE_TX;
    private boolean txRunning = false;
    private boolean rxRunning = false;
    private boolean startRxAfterPermission = false;
    private boolean permissionRequestInFlight = false;
    private long actionClickGuardUntilMs = 0L;

    // Root views
    private LinearLayout root;
    private ScrollView scrollView;
    private LinearLayout content;
    private LinearLayout txPanel;
    private LinearLayout rxPanel;
    private TextView tabTx;
    private TextView tabRx;
    private TextView tabLoop;
    private TextView languageButton;
    private TextView actionButton;

    // Transmit mode
    private DropdownField txWaveField;
    private DropdownField txFreqField;
    private SineWaveView sineView;
    private TextView txAmpValue;
    private SeekBar txAmpSeek;

    // Receive / loopback scope
    private DropdownField sharedWaveField;
    private DropdownField sharedFreqField;
    private LinearLayout rxScopeCard;
    private LinearLayout rxSelectorRow;
    private TextView scopeTitle;
    private ScopeView scopeView;
    private TextView rxStatusChip;
    private TextView rxScopeFreq;
    private TextView rxScopeAmp;
    private TextView rxScopeConf;
    private TextView rxScopeDb;
    private TextView rxAttenText;
    private TextView rxScopeLegend;
    private TextView rxStabilityText;
    private TextView rxClipWarn;
    private TextView rxSourceInfo;
    private TextView rxHint;

    // Trend window selector in the scope header
    private TextView rxWindowButton;
    private int trendWindowIndex = 0;

    // Isolation baseline (auto first stable plateau or manual override)
    private static final int CURRENT_COLOR = 0xFF7DD3FC;   // real-time line + delta
    private static final int BASELINE_COLOR = 0xFFBAE6FD;  // lighter baseline line / info
    private TextView rxBaselineInfo;
    private TextView rxManualBaselineBtn;
    private TextView rxBaselineBtn;
    private TextView rxClearBaselineBtn;
    private Double baselineDb = null;
    private boolean baselineAuto = false;
    private boolean autoBaselineSuppressed = false;

    // Loopback output card
    private LinearLayout loopCard;
    private TextView loopAmpValue;
    private SeekBar loopAmpSeek;

    // Receive runtime state
    private int rxSession = 0;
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

    // RX detection settings: both default to automatic; dropdown order 自动 / 自定义 / presets
    private boolean autoDetect = true;
    private int rxWaveMode = RX_WAVE_AUTO;
    private int rxManualWave = Waveforms.SINE;

    // Automatic frequency + waveform detection (RX mode only)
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

    // Waveform classification for manual RX (the lock-in frequency is still chosen by the user)
    private int manualWaveform = ToneAutoDetector.WAVE_UNKNOWN;
    private double manualWaveConfidence = 0.0;
    private boolean manualHarmonicsMeasured = false;
    private int manualLostCount = 0;
    private final int[] manualVotes = new int[3];
    private final double[] manualVoteConfidence = new double[3];
    private int manualVotePos = 0;
    private int manualVoteCount = 0;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(AppLocale.wrap(newBase));
    }

    private String languageButtonText() {
        // Cross display: show the OTHER language the user can switch to.
        // Chinese page -> "EN ▾"; English page -> "中文 ▾".
        String shortLabel = getString(AppLocale.isChinese(this)
                ? R.string.lang_short_en : R.string.lang_short_zh);
        return getString(R.string.lang_button_format, shortLabel);
    }

    private void showLanguageMenu() {
        final String[] items = {getString(R.string.lang_zh), getString(R.string.lang_en)};
        int checked = AppLocale.isChinese(this) ? 0 : 1;
        new AlertDialog.Builder(this)
                .setTitle(R.string.language_title)
                .setSingleChoiceItems(items, checked, (dialog, which) -> {
                    dialog.dismiss();
                    String target = which == 0 ? AppLocale.ZH : AppLocale.EN;
                    if (target.equals(AppLocale.currentLanguage(this))) {
                        return;
                    }
                    AppLocale.setLanguage(this, target);
                    recreate();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private String trendWindowLabel(int index) {
        return getString(TREND_WINDOW_LABEL_RES[clampInt(index, 0, TREND_WINDOW_LABEL_RES.length - 1)]);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        frequencyHz = clampInt(prefs.getInt(KEY_FREQ, DEFAULT_FREQ), MIN_FREQ, MAX_FREQ);
        amplitudePct = clampInt(prefs.getInt(KEY_AMP, DEFAULT_TX_AMP), 0, MAX_AMP);
        loopAmpPct = clampInt(prefs.getInt(KEY_LOOP_AMP, DEFAULT_LOOP_AMP), 0, MAX_AMP);
        waveform = Waveforms.clamp(prefs.getInt(KEY_WAVEFORM, Waveforms.SINE));
        autoDetect = prefs.getBoolean(KEY_RX_AUTO_FREQ, true);
        rxWaveMode = clampInt(prefs.getInt(KEY_RX_WAVE_MODE, RX_WAVE_AUTO), RX_WAVE_AUTO, RX_WAVE_CUSTOM);
        rxManualWave = Waveforms.clamp(prefs.getInt(KEY_RX_WAVE_MANUAL, Waveforms.SINE));
        trendWindowIndex = clampInt(prefs.getInt(KEY_TREND_WINDOW, DEFAULT_TREND_WINDOW_INDEX), 0, TREND_WINDOW_SECONDS.length - 1);

        int savedMode = prefs.getInt(KEY_MODE, -1);
        if (savedMode < MODE_TX || savedMode > MODE_LOOP) {
            savedMode = prefs.getBoolean(KEY_RX_MODE_OLD, false) ? MODE_RX : MODE_TX;
        }
        mode = savedMode;

        mainHandler = new Handler(Looper.getMainLooper());
        transmitter = new ToneTransmitter(this);
        receiver = new ToneReceiver(this);

        buildUi();
        applyModeVisibility();
        updateTabs();
        updateWaveformUi();
        updateFrequencyFields();
        resetRxReadingUi(true);
        updateActionButton();
    }

    // ---------------------------------------------------------------------------------------------
    // UI construction
    // ---------------------------------------------------------------------------------------------

    private void buildUi() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Ui.BG_TOP, Ui.BG_BOTTOM});
        root.setBackground(bg);
        setContentView(root);
        int side = Ui.dp(this, 18);
        root.setPadding(side, Ui.dp(this, 8), side, 0);

        // Header: title/subtitle on the left, language switch on the right.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = Ui.textView(this, getString(R.string.header_title), 23, Ui.TEXT, true);
        titleCol.addView(title);
        TextView subtitle = Ui.textView(this, getString(R.string.header_subtitle), 12, Ui.MUTED, false);
        titleCol.addView(subtitle, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, Ui.dp(this, 5), 0, 0));
        header.addView(titleCol, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        languageButton = Ui.center(Ui.textView(this, languageButtonText(), 12, Ui.TEXT, true));
        languageButton.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));
        languageButton.setBackground(Ui.selector(this, Ui.SURFACE_2, Ui.SURFACE_3, 100, Ui.STROKE, 1f));
        languageButton.setContentDescription(getString(R.string.language_title));
        languageButton.setOnClickListener(v -> showLanguageMenu());
        header.addView(languageButton, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 8), 0, 0, 0));
        root.addView(header, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Mode switcher: 发射 / 接收 / 环回
        LinearLayout modeBar = new LinearLayout(this);
        modeBar.setOrientation(LinearLayout.HORIZONTAL);
        modeBar.setBackground(Ui.roundedStroke(this, Ui.SURFACE, 16, Ui.STROKE, 1));
        modeBar.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        tabTx = Ui.center(Ui.textView(this, getString(R.string.tab_tx), 14, Ui.MUTED, true));
        tabRx = Ui.center(Ui.textView(this, getString(R.string.tab_rx), 14, Ui.MUTED, true));
        tabLoop = Ui.center(Ui.textView(this, getString(R.string.tab_loop), 14, Ui.MUTED, true));
        tabTx.setOnClickListener(v -> selectMode(MODE_TX));
        tabRx.setOnClickListener(v -> selectMode(MODE_RX));
        tabLoop.setOnClickListener(v -> selectMode(MODE_LOOP));
        modeBar.addView(tabTx, Ui.lpWeight(1f, Ui.dp(this, 40)));
        modeBar.addView(tabRx, Ui.lpWeight(1f, Ui.dp(this, 40)));
        modeBar.addView(tabLoop, Ui.lpWeight(1f, Ui.dp(this, 40)));
        root.addView(modeBar, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0, Ui.dp(this, 12), 0, 0));

        // Scrollable panels
        scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        scrollView.setClipToPadding(false);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, 0, 0, Ui.dp(this, 6));
        scrollView.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        buildTxPanel();
        buildRxPanel();
        content.addView(txPanel, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(rxPanel, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.setMargins(0, Ui.dp(this, 12), 0, 0);
        root.addView(scrollView, scrollLp);

        // Fixed bottom action button
        actionButton = Ui.center(Ui.textView(this, "", 16, Ui.TX_DARK, true));
        actionButton.setLetterSpacing(0.03f);
        actionButton.setClickable(true);
        actionButton.setOnClickListener(v -> onActionClick());
        root.addView(actionButton, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 56),
                0, Ui.dp(this, 10), 0, Ui.dp(this, 12)));
    }

    private void buildTxPanel() {
        txPanel = new LinearLayout(this);
        txPanel.setOrientation(LinearLayout.VERTICAL);

        LinearLayout txCtrlCard = new LinearLayout(this);
        txCtrlCard.setOrientation(LinearLayout.VERTICAL);
        txCtrlCard.setBackground(Ui.roundedStroke(this, Ui.SURFACE, 22, Ui.STROKE, 1));
        txCtrlCard.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 12));

        LinearLayout txFieldRow = new LinearLayout(this);
        txFieldRow.setOrientation(LinearLayout.HORIZONTAL);
        txFieldRow.setGravity(Gravity.CENTER_VERTICAL);
        txWaveField = new DropdownField(this, getString(R.string.label_waveform), Ui.TX);
        txWaveField.setOnClickListener(v -> showWaveformMenu());
        txFreqField = new DropdownField(this, getString(R.string.label_frequency), Ui.TX);
        txFreqField.setOnClickListener(v -> showFrequencyMenu());
        txFieldRow.addView(txWaveField, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        txFieldRow.addView(txFreqField, Ui.lpWeight(1.15f, ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 10), 0, 0, 0));
        txCtrlCard.addView(txFieldRow, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView freqTip = Ui.textView(this, getString(R.string.tx_freq_tip), 11, Ui.MUTED, false);
        txCtrlCard.addView(freqTip, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, Ui.dp(this, 8), 0, 0));

        sineView = new SineWaveView(this, Ui.TX);
        txCtrlCard.addView(sineView, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 124),
                0, Ui.dp(this, 8), 0, 0));
        txPanel.addView(txCtrlCard, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Amplitude card
        LinearLayout ampCard = new LinearLayout(this);
        ampCard.setOrientation(LinearLayout.VERTICAL);
        ampCard.setBackground(Ui.roundedStroke(this, Ui.SURFACE, 22, Ui.STROKE, 1));
        ampCard.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 12));

        LinearLayout ampHeader = new LinearLayout(this);
        ampHeader.setOrientation(LinearLayout.HORIZONTAL);
        ampHeader.setGravity(Gravity.CENTER_VERTICAL);
        ampHeader.addView(Ui.textView(this, getString(R.string.amp_prefix_tx), 13, Ui.MUTED, true),
                Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        txAmpValue = Ui.textView(this, "", 18, Ui.TX, true);
        ampHeader.addView(txAmpValue, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ampCard.addView(ampHeader, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        txAmpSeek = new SeekBar(this);
        txAmpSeek.setMax(MAX_AMP);
        txAmpSeek.setProgress(amplitudePct);
        Ui.tintSeekBar(txAmpSeek, Ui.TX, 0xFF26364D);
        txAmpSeek.setPadding(0, 0, 0, 0);
        txAmpSeek.setContentDescription(getString(R.string.label_output_amplitude));
        txAmpSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    setTxAmplitude(progress);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        ampCard.addView(txAmpSeek, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 42),
                0, Ui.dp(this, 2), 0, 0));
        txPanel.addView(ampCard, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, Ui.dp(this, 12), 0, 0));

        TextView hint = Ui.textView(this, getString(R.string.hint_tx), 12, Ui.MUTED, false);
        hint.setLineSpacing(Ui.dp(this, 3), 1f);
        txPanel.addView(hint, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 6)));

        updateTxAmplitudeUi();
    }

    private void buildRxPanel() {
        rxPanel = new LinearLayout(this);
        rxPanel.setOrientation(LinearLayout.VERTICAL);

        // ----- Oscilloscope card (hero) -----
        rxScopeCard = new LinearLayout(this);
        rxScopeCard.setOrientation(LinearLayout.VERTICAL);
        rxScopeCard.setBackground(Ui.roundedStroke(this, Ui.SURFACE, 22, Ui.STROKE, 1));
        // Narrow side padding lets the dual-axis plot extend close to both edges.
        rxScopeCard.setPadding(Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14));

        LinearLayout scopeHeader = new LinearLayout(this);
        scopeHeader.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        scopeHeader.setOrientation(LinearLayout.HORIZONTAL);
        scopeHeader.setGravity(Gravity.CENTER_VERTICAL);
        scopeTitle = Ui.textView(this, getString(R.string.scope_title_rx), 13, Ui.MUTED, true);
        scopeHeader.addView(scopeTitle, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rxWindowButton = Ui.center(Ui.textView(this,
                getString(R.string.trend_window_button_format, trendWindowLabel(trendWindowIndex)),
                11, Ui.TEXT, true));
        rxWindowButton.setPadding(Ui.dp(this, 9), Ui.dp(this, 4), Ui.dp(this, 9), Ui.dp(this, 4));
        rxWindowButton.setBackground(Ui.selector(this, Ui.SURFACE_2, Ui.SURFACE_3, 100, Ui.STROKE, 1f));
        rxWindowButton.setContentDescription(getString(R.string.trend_window_title));
        rxWindowButton.setOnClickListener(v -> showTrendWindowMenu());
        scopeHeader.addView(rxWindowButton, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Ui.dp(this, 8), 0, 0, 0));
        View headerSpacer = new View(this);
        scopeHeader.addView(headerSpacer, Ui.lpWeight(1f, 1));
        rxStatusChip = Ui.center(Ui.textView(this, getString(R.string.status_idle), 11, Ui.MUTED, true));
        rxStatusChip.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
        scopeHeader.addView(rxStatusChip, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rxScopeCard.addView(scopeHeader, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scopeView = new ScopeView(this, Ui.RX);
        scopeView.setTrendWindowSeconds(TREND_WINDOW_SECONDS[trendWindowIndex]);
        rxScopeCard.addView(scopeView, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 192),
                0, Ui.dp(this, 4), 0, 0));

        LinearLayout readoutRow = new LinearLayout(this);
        readoutRow.setOrientation(LinearLayout.HORIZONTAL);
        // Leave only 2dp at the right edge so amplitude gets enough room and confidence/level shift right.
        readoutRow.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 2), 0);
        // Readouts: frequency, amplitude (waveform colour), confidence, level (trend colour).
        rxScopeFreq = addReadoutColumn(readoutRow, getString(R.string.readout_freq), Ui.TEXT, 18, false, 1.04f, 0);
        rxScopeAmp = addReadoutColumn(readoutRow, getString(R.string.readout_amp), Ui.RX, 18, false, 1.47f, 6);
        rxScopeConf = addReadoutColumn(readoutRow, getString(R.string.readout_conf), Ui.TEXT, 18, false, 1.04f, 6);
        rxScopeDb = addReadoutColumn(readoutRow, getString(R.string.readout_db), Ui.GOOD, 18, false, 1.40f, 6);
        LinearLayout dbCol = (LinearLayout) rxScopeDb.getParent();
        // Same font size as the level value (18sp), colour = real-time line colour.
        rxAttenText = Ui.textView(this, "", 18, CURRENT_COLOR, true);
        rxAttenText.setVisibility(View.GONE);
        dbCol.addView(rxAttenText, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, Ui.dp(this, 1), 0, 0));
        rxScopeCard.addView(readoutRow, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, Ui.dp(this, 4), 0, 0));

        // Waveform/period/range legend moved below the plot, grouped with the stability line.
        rxScopeLegend = Ui.textView(this, "", 11, Ui.MUTED, false);
        rxScopeLegend.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        rxScopeCard.addView(rxScopeLegend, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, Ui.dp(this, 8), 0, 0));

        rxStabilityText = Ui.textView(this, getString(R.string.stability_waiting), 11, Ui.DIM, false);
        rxStabilityText.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        rxScopeCard.addView(rxStabilityText, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, Ui.dp(this, 6), 0, 0));

        // Baseline: automatic from the first stable window (manual override / clear available).
        LinearLayout baselineRow = new LinearLayout(this);
        baselineRow.setOrientation(LinearLayout.HORIZONTAL);
        baselineRow.setGravity(Gravity.CENTER_VERTICAL);
        baselineRow.setPadding(Ui.dp(this, 8), 0, Ui.dp(this, 8), 0);
        rxBaselineInfo = Ui.textView(this, getString(R.string.baseline_info_none), 11, Ui.DIM, false);
        baselineRow.addView(rxBaselineInfo, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        // Outlined secondary button (clearly a button, not a status pill).
        rxManualBaselineBtn = Ui.center(Ui.textView(this, getString(R.string.baseline_manual_input), 11, CURRENT_COLOR, true));
        rxManualBaselineBtn.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
        rxManualBaselineBtn.setBackground(Ui.selector(this, 0xFF142A3E, 0xFF1E3B56, 8, CURRENT_COLOR, 1f));
        rxManualBaselineBtn.setOnClickListener(v -> showManualBaselineDialog());
        baselineRow.addView(rxManualBaselineBtn, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, 0, Ui.dp(this, 6), 0));
        rxClearBaselineBtn = Ui.center(Ui.textView(this, getString(R.string.clear), 11, Ui.MUTED, true));
        rxClearBaselineBtn.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
        rxClearBaselineBtn.setBackground(Ui.selector(this, Ui.SURFACE_2, Ui.SURFACE_3, 8, Ui.STROKE, 1f));
        rxClearBaselineBtn.setOnClickListener(v -> clearBaseline());
        rxClearBaselineBtn.setVisibility(View.GONE);
        baselineRow.addView(rxClearBaselineBtn, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, 0, Ui.dp(this, 6), 0));
        // Filled primary button: bright blue fill + dark text, rounded rectangle (not a pill).
        rxBaselineBtn = Ui.center(Ui.textView(this, getString(R.string.baseline_record), 11, 0xFF052A3A, true));
        rxBaselineBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 5), Ui.dp(this, 12), Ui.dp(this, 5));
        rxBaselineBtn.setBackground(Ui.selector(this, 0xFF38BDF8, 0xFF0EA5E9, 8));
        rxBaselineBtn.setOnClickListener(v -> captureBaseline());
        baselineRow.addView(rxBaselineBtn, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rxScopeCard.addView(baselineRow, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, Ui.dp(this, 8), 0, 0));

        rxClipWarn = Ui.center(Ui.textView(this, getString(R.string.clip_warning), 11, 0xFFFFD6D6, true));
        rxClipWarn.setPadding(Ui.dp(this, 10), Ui.dp(this, 5), Ui.dp(this, 10), Ui.dp(this, 5));
        rxClipWarn.setBackground(Ui.rounded(this, Ui.DANGER_SOFT, 100));
        rxClipWarn.setVisibility(View.GONE);
        rxScopeCard.addView(rxClipWarn, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Ui.dp(this, 8), Ui.dp(this, 8), 0, 0));

        rxPanel.addView(rxScopeCard, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ----- Waveform + frequency: two independent fields in one row (no shared outer card) -----
        rxSelectorRow = new LinearLayout(this);
        rxSelectorRow.setOrientation(LinearLayout.HORIZONTAL);
        rxSelectorRow.setGravity(Gravity.CENTER_VERTICAL);
        sharedWaveField = new DropdownField(this, getString(R.string.label_waveform), Ui.TX);
        sharedWaveField.setOnClickListener(v -> showWaveformMenu());
        sharedFreqField = new DropdownField(this, getString(R.string.label_detected_frequency), Ui.RX);
        sharedFreqField.setOnClickListener(v -> showFrequencyMenu());
        rxSelectorRow.addView(sharedWaveField, Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        rxSelectorRow.addView(sharedFreqField, Ui.lpWeight(1.15f, ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 10), 0, 0, 0));
        rxPanel.addView(rxSelectorRow, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, Ui.dp(this, 12), 0, 0));

        // ----- Loopback output card (visible only in LOOP mode) -----
        loopCard = buildLoopCard();
        rxPanel.addView(loopCard, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, Ui.dp(this, 12), 0, 0));

        rxSourceInfo = Ui.textView(this, getString(R.string.source_none), 11, Ui.DIM, false);
        rxPanel.addView(rxSourceInfo, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4), 0));

        rxHint = Ui.textView(this, getString(R.string.hint_rx), 12, Ui.MUTED, false);
        rxHint.setLineSpacing(Ui.dp(this, 3), 1f);
        arrangeRxPanelOrder(mode == MODE_LOOP);
    }

    /** RX: scope first then selectors; LOOP: transmit controls first, scope below. */
    private void arrangeRxPanelOrder(boolean loop) {
        if (rxPanel == null || rxScopeCard == null || rxSelectorRow == null || loopCard == null) {
            return;
        }
        if (sharedWaveField != null) {
            sharedWaveField.setCompact(loop);
        }
        if (sharedFreqField != null) {
            sharedFreqField.setCompact(loop);
        }
        rxPanel.removeAllViews();
        if (loop) {
            rxPanel.addView(rxSelectorRow, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            rxPanel.addView(loopCard, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    0, Ui.dp(this, 8), 0, 0));
            rxPanel.addView(rxScopeCard, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    0, Ui.dp(this, 10), 0, 0));
        } else {
            rxPanel.addView(rxScopeCard, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            rxPanel.addView(rxSelectorRow, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    0, Ui.dp(this, 12), 0, 0));
        }
        if (rxSourceInfo != null) {
            rxPanel.addView(rxSourceInfo, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4), 0));
        }
        if (rxHint != null) {
            rxHint.setLineSpacing(Ui.dp(this, 3), 1f);
            rxPanel.addView(rxHint, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 8)));
        }
    }

    private void updateWaveformUi() {
        if (txWaveField != null) {
            txWaveField.setValue(Waveforms.label(this, waveform));
        }
        updateSharedWaveField();
        updateSine();
        if (rxRunning && mode != MODE_TX) {
            refreshScopeWithLastReading();
        }
        if (mode != MODE_TX) {
            updateScopeLegendText();
            updateConfidenceUi();
        }
    }

    /** Value shown in the RX waveform dropdown field. */
    private String rxWaveFieldValue() {
        if (rxWaveMode == RX_WAVE_PRESET) {
            return Waveforms.label(this, rxManualWave);
        }
        if (rxWaveMode == RX_WAVE_CUSTOM) {
            return getString(R.string.field_custom_value_format, Waveforms.label(this, rxManualWave));
        }
        int detected = ToneAutoDetector.WAVE_UNKNOWN;
        if (autoDetect) {
            if (autoLocked && autoTonePresent) {
                detected = autoWaveform;
            }
        } else {
            detected = manualWaveform;
        }
        return detected == ToneAutoDetector.WAVE_UNKNOWN
                ? getString(R.string.field_auto)
                : getString(R.string.field_auto_value_format, Waveforms.label(this, detected));
    }

    private void updateSharedWaveField() {
        if (sharedWaveField == null) {
            return;
        }
        if (mode == MODE_RX) {
            sharedWaveField.setValue(rxWaveFieldValue());
        } else {
            sharedWaveField.setValue(Waveforms.label(this, waveform));
        }
    }

    private void updateFrequencyFields() {
        if (txFreqField != null) {
            txFreqField.setValue(getString(R.string.freq_value_format, frequencyHz));
        }
        if (sharedFreqField != null) {
            if (mode == MODE_RX && autoDetect) {
                if (autoLocked && autoTonePresent) {
                    sharedFreqField.setValue(getString(R.string.field_auto_value_format,
                            getString(R.string.freq_value_format, (int) Math.round(autoLockedFreq))));
                } else {
                    sharedFreqField.setValue(getString(rxRunning
                            ? R.string.field_auto_detecting : R.string.field_auto));
                }
            } else {
                sharedFreqField.setValue(getString(R.string.freq_value_format, frequencyHz));
            }
        }
    }

    private void showWaveformMenu() {
        if (mode == MODE_RX) {
            showRxWaveformMenu();
            return;
        }
        final String[] labels = {
                Waveforms.label(this, Waveforms.SINE),
                Waveforms.label(this, Waveforms.TRIANGLE),
                Waveforms.label(this, Waveforms.SQUARE),
                Waveforms.label(this, Waveforms.SAWTOOTH)
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.wave_menu_title)
                .setSingleChoiceItems(labels, waveform, (dialog, which) -> {
                    dialog.dismiss();
                    setWaveform(which);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** RX waveform dropdown order: 自动 / 自定义… / 正弦 / 三角 / 方波. */
    private void showRxWaveformMenu() {
        final String[] items = {
                getString(R.string.field_auto),
                getString(R.string.field_custom_ellipsis),
                Waveforms.label(this, Waveforms.SINE),
                Waveforms.label(this, Waveforms.TRIANGLE),
                Waveforms.label(this, Waveforms.SQUARE),
                Waveforms.label(this, Waveforms.SAWTOOTH)
        };
        int checked;
        if (rxWaveMode == RX_WAVE_AUTO) {
            checked = 0;
        } else if (rxWaveMode == RX_WAVE_CUSTOM) {
            checked = 1;
        } else {
            checked = 2 + rxManualWave;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.wave_menu_title)
                .setSingleChoiceItems(items, checked, (dialog, which) -> {
                    dialog.dismiss();
                    if (which == 0) {
                        setRxWaveMode(RX_WAVE_AUTO, rxManualWave);
                    } else if (which == 1) {
                        showCustomRxWaveformDialog();
                    } else {
                        setRxWaveMode(RX_WAVE_PRESET, which - 2);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showCustomRxWaveformDialog() {
        int initial = rxManualWave;
        if (rxWaveMode == RX_WAVE_AUTO) {
            int detected = autoDetect
                    ? (autoLocked && autoTonePresent ? autoWaveform : ToneAutoDetector.WAVE_UNKNOWN)
                    : manualWaveform;
            if (detected != ToneAutoDetector.WAVE_UNKNOWN) {
                initial = detected;
            }
        }
        final String[] labels = {
                Waveforms.fullLabel(this, Waveforms.SINE),
                Waveforms.fullLabel(this, Waveforms.TRIANGLE),
                Waveforms.fullLabel(this, Waveforms.SQUARE),
                Waveforms.fullLabel(this, Waveforms.SAWTOOTH)
        };
        new AlertDialog.Builder(this)
                .setTitle(R.string.custom_wave_title)
                .setSingleChoiceItems(labels, initial, (dialog, which) -> {
                    dialog.dismiss();
                    setRxWaveMode(RX_WAVE_CUSTOM, which);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void setRxWaveMode(int waveMode, int manualWave) {
        rxWaveMode = clampInt(waveMode, RX_WAVE_AUTO, RX_WAVE_CUSTOM);
        if (rxWaveMode != RX_WAVE_AUTO) {
            rxManualWave = Waveforms.clamp(manualWave);
        }
        prefs.edit()
                .putInt(KEY_RX_WAVE_MODE, rxWaveMode)
                .putInt(KEY_RX_WAVE_MANUAL, rxManualWave)
                .apply();
        updateSharedWaveField();
        updateAutoUi();
        refreshScopeWithLastReading();
    }

    private void showFrequencyMenu() {
        int presetIndex = -1;
        for (int i = 0; i < FREQ_PRESETS.length; i++) {
            if (FREQ_PRESETS[i] == frequencyHz) {
                presetIndex = i;
                break;
            }
        }
        if (mode == MODE_RX) {
            // RX order: 自动 / 自定义… / presets
            final String[] items = new String[2 + FREQ_PRESETS.length];
            items[0] = getString(R.string.field_auto);
            items[1] = (!autoDetect && presetIndex < 0)
                    ? getString(R.string.field_custom_current_format, frequencyHz)
                    : getString(R.string.field_custom_ellipsis);
            for (int i = 0; i < FREQ_PRESETS.length; i++) {
                items[2 + i] = getString(R.string.freq_value_format, FREQ_PRESETS[i]);
            }
            int checked;
            if (autoDetect) {
                checked = 0;
            } else if (presetIndex >= 0) {
                checked = 2 + presetIndex;
            } else {
                checked = 1;
            }
            new AlertDialog.Builder(this)
                    .setTitle(R.string.freq_menu_title)
                    .setSingleChoiceItems(items, checked, (dialog, which) -> {
                        dialog.dismiss();
                        if (which == 0) {
                            if (!autoDetect) {
                                enableAutoDetect();
                            }
                        } else if (which == 1) {
                            showCustomFrequencyDialog();
                        } else {
                            applyManualFrequency(FREQ_PRESETS[which - 2]);
                        }
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
            return;
        }

        // TX / LOOP: custom first, followed by presets (transmitter frequency)
        final String[] items = new String[FREQ_PRESETS.length + 1];
        items[0] = presetIndex < 0
                ? getString(R.string.field_custom_current_format, frequencyHz)
                : getString(R.string.field_custom_ellipsis);
        for (int i = 0; i < FREQ_PRESETS.length; i++) {
            items[1 + i] = getString(R.string.freq_value_format, FREQ_PRESETS[i]);
        }
        int checked = presetIndex >= 0 ? 1 + presetIndex : 0;
        new AlertDialog.Builder(this)
                .setTitle(R.string.freq_menu_title)
                .setSingleChoiceItems(items, checked, (dialog, which) -> {
                    dialog.dismiss();
                    if (which == 0) {
                        showCustomFrequencyDialog();
                    } else {
                        applyManualFrequency(FREQ_PRESETS[which - 1]);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void showCustomFrequencyDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(5)});
        int initial = mode == MODE_RX && autoDetect && autoLocked
                ? clampInt((int) Math.round(autoLockedFreq), MIN_FREQ, MAX_FREQ)
                : frequencyHz;
        input.setText(String.valueOf(initial));
        input.setSelectAllOnFocus(true);
        input.setGravity(Gravity.CENTER_HORIZONTAL);
        input.setTextColor(Ui.TEXT);
        input.setHintTextColor(Ui.DIM);
        input.setHint(R.string.custom_freq_hint);
        FrameLayout container = new FrameLayout(this);
        int pad = Ui.dp(this, 22);
        container.setPadding(pad, Ui.dp(this, 12), pad, 0);
        container.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.custom_freq_title)
                .setView(container)
                .setPositiveButton(R.string.ok, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int value;
            try {
                value = Integer.parseInt(input.getText().toString().trim());
            } catch (NumberFormatException e) {
                value = -1;
            }
            if (value < MIN_FREQ || value > MAX_FREQ) {
                Toast.makeText(this, R.string.custom_freq_invalid, Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            applyManualFrequency(value);
        }));
        dialog.setOnDismissListener(d -> hideKeyboard());
        dialog.show();
        input.requestFocus();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
    }

    private void setWaveform(int w) {
        int clamped = Waveforms.clamp(w);
        if (clamped == waveform) {
            return;
        }
        waveform = clamped;
        prefs.edit().putInt(KEY_WAVEFORM, waveform).apply();
        transmitter.setWaveform(waveform);
        updateWaveformUi();
    }

    // ---------------------------------------------------------------------------------------------
    // Automatic frequency + waveform detection (RX mode)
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
        java.util.Arrays.fill(autoVotes, ToneAutoDetector.WAVE_UNKNOWN);
        java.util.Arrays.fill(autoVoteConfidence, 0.0);
    }

    private void enableAutoDetect() {
        if (mode != MODE_RX) {
            return;
        }
        autoDetect = true;
        prefs.edit().putBoolean(KEY_RX_AUTO_FREQ, true).apply();
        resetAutoState();
        resetManualWaveform();
        resetBaselineState();
        if (rxRunning) {
            // The receiver's automatic analysis is already running in RX; switch handling to auto mode.
            receiver.setAutoDetection(true, createAutoCallback(rxSession));
            resetRxReadingUi(true);
            setRxStatus(RX_SETTLING);
        } else {
            receiver.setAutoDetection(false, null);
            resetRxReadingUi(true);
        }
        updateFrequencyFields();
        updateSharedWaveField();
        updateAutoUi();
    }

    private void applyManualFrequency(int hz) {
        if (mode == MODE_RX) {
            boolean wasAuto = autoDetect;
            if (wasAuto) {
                autoDetect = false;
                prefs.edit().putBoolean(KEY_RX_AUTO_FREQ, false).apply();
                resetAutoState();
            }
            resetManualWaveform();
            applyFrequencyInternal(hz, wasAuto);
        } else if (mode == MODE_LOOP) {
            // LOOP: this is the transmitter frequency; the receiver keeps auto-detecting.
            resetAutoState();
            resetManualWaveform();
            applyFrequencyInternal(hz, false);
        } else {
            applyFrequencyInternal(hz, false);
        }
        updateAutoUi();
    }

    private ToneReceiver.AutoCallback createAutoCallback(final int session) {
        return result -> mainHandler.post(() -> {
            if (rxRunning && mode != MODE_TX && session == rxSession) {
                if (isReceiverAuto()) {
                    handleAutoResult(result);
                } else {
                    handleManualRxDetection(result);
                }
            }
        });
    }

    // ---------------------------------------------------------------------------------------------
    // Waveform classification in manual RX (frequency stays user-controlled) and scope shape
    // ---------------------------------------------------------------------------------------------

    private void resetManualWaveform() {
        manualWaveform = ToneAutoDetector.WAVE_UNKNOWN;
        manualWaveConfidence = 0.0;
        manualHarmonicsMeasured = false;
        manualLostCount = 0;
        manualVotePos = 0;
        manualVoteCount = 0;
        java.util.Arrays.fill(manualVotes, ToneAutoDetector.WAVE_UNKNOWN);
        java.util.Arrays.fill(manualVoteConfidence, 0.0);
    }

    private void handleManualRxDetection(ToneAutoDetector.Result result) {
        if (result == null || mode != MODE_RX || autoDetect) {
            return;
        }
        // Manual RX: accept a classification when the detected tone lies inside the lock-in passband.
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
        if (manualVoteCount < manualVotes.length) {
            manualVoteCount++;
        }
        int n = manualVoteCount;
        int bestWave = result.waveform;
        int bestCount = 0;
        for (int i = 0; i < n; i++) {
            if (manualVotes[i] == bestWave) {
                bestCount++;
            }
        }
        int[] candidates = {
                Waveforms.SINE, Waveforms.TRIANGLE, Waveforms.SQUARE, ToneAutoDetector.WAVE_UNKNOWN
        };
        for (int w : candidates) {
            int count = 0;
            for (int i = 0; i < n; i++) {
                if (manualVotes[i] == w) {
                    count++;
                }
            }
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

    /** True when the receiver frequency follows automatic detection (RX auto or LOOP always). */
    private boolean isReceiverAuto() {
        return mode == MODE_LOOP || (mode == MODE_RX && autoDetect);
    }

    /** Waveform shape the scope should draw for the current mode / detection state. */
    private int scopeWaveformForDisplay() {
        if (mode == MODE_LOOP) {
            int detected = ToneAutoDetector.WAVE_UNKNOWN;
            if (autoLocked && autoTonePresent) {
                detected = autoWaveform;
            }
            return detected == ToneAutoDetector.WAVE_UNKNOWN ? Waveforms.SINE : detected;
        }
        if (mode == MODE_RX) {
            if (rxWaveMode == RX_WAVE_PRESET || rxWaveMode == RX_WAVE_CUSTOM) {
                return rxManualWave;
            }
            int detected = ToneAutoDetector.WAVE_UNKNOWN;
            if (autoDetect) {
                if (autoLocked && autoTonePresent) {
                    detected = autoWaveform;
                }
            } else {
                detected = manualWaveform;
            }
            return detected == ToneAutoDetector.WAVE_UNKNOWN ? Waveforms.SINE : detected;
        }
        return Waveforms.SINE;
    }

    private void refreshScopeWithLastReading() {
        if (!rxRunning || !rxHasReading) {
            return;
        }
        double activeFreq = frequencyHz;
        if (isReceiverAuto()) {
            if (!autoLocked) {
                return;
            }
            activeFreq = autoLockedFreq;
        }
        scopeView.setSignal(rxLastAmp,
                clampInt((int) Math.round(activeFreq), MIN_FREQ, MAX_FREQ),
                scopeWaveformForDisplay());
        updateScopeLegendText();
    }

    private void handleAutoResult(ToneAutoDetector.Result result) {
        if (result == null) {
            return;
        }
        if (result.frequencyHz <= 0.0) {
            // No dominant tone in this frame.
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
            // First acquisition: require two consecutive frames with a consistent, reasonably strong tone.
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
            if (autoDifferentCount >= AUTO_RELOCK_FRAMES) {
                lockAutoFrequency(freq, result);
            } else {
                updateAutoUi();
            }
            return;
        }
        double tolerance = Math.max(AUTO_RELOCK_MIN_HZ, AUTO_RELOCK_REL * autoLockedFreq);
        if (Math.abs(freq - autoLockedFreq) > tolerance) {
            // A different fundamental is present; require two consecutive agreeing frames before re-locking.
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
        // Same tone: update waveform classification with a 3-frame majority vote.
        autoCandidateFreq = 0.0;
        autoDifferentCount = 0;
        autoLostCount = 0;
        boolean wasTonePresent = autoTonePresent;
        autoTonePresent = true;
        pushAutoVote(result);
        updateAutoUi();
        if (!wasTonePresent) {
            updateFrequencyFields();
        }
    }

    private void lockAutoFrequency(double freq, ToneAutoDetector.Result result) {
        autoLocked = true;
        autoLockedFreq = freq;
        autoTonePresent = true;
        autoLostCount = 0;
        autoDifferentCount = 0;
        autoCandidateFreq = 0.0;
        resetAutoVotes();
        receiver.setFrequencyHz(freq);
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
        if (autoVoteCount < autoVotes.length) {
            autoVoteCount++;
        }
        int n = autoVoteCount;
        int bestWave = result.waveform;
        int bestCount = 0;
        for (int i = 0; i < n; i++) {
            if (autoVotes[i] == bestWave) {
                bestCount++;
            }
        }
        int[] candidates = {
                Waveforms.SINE, Waveforms.TRIANGLE, Waveforms.SQUARE, ToneAutoDetector.WAVE_UNKNOWN
        };
        for (int w : candidates) {
            int count = 0;
            for (int i = 0; i < n; i++) {
                if (autoVotes[i] == w) {
                    count++;
                }
            }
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

    private void updateAutoUi() {
        updateSharedWaveField();
        refreshScopeWithLastReading();
        updateScopeLegendText();
        updateConfidenceUi();
    }

    /** Waveform/period/range legend now shown below the plot, above the stability line. */
    private void updateScopeLegendText() {
        if (rxScopeLegend == null || scopeView == null) {
            return;
        }
        if (!rxRunning || !rxHasReading) {
            int idleFreq = frequencyHz;
            if (isReceiverAuto() && autoLocked) {
                idleFreq = clampInt((int) Math.round(autoLockedFreq), MIN_FREQ, MAX_FREQ);
            }
            scopeView.setLegendState(idleFreq, scopeWaveformForDisplay());
        }
        rxScopeLegend.setText(scopeView.getLegendText());
    }

    private void updateConfidenceUi() {
        if (rxScopeConf == null) {
            return;
        }
        rxScopeConf.setText(scopeConfidenceText());
    }

    /** Confidence of the automatic waveform classification, shown between amplitude and level. */
    private String scopeConfidenceText() {
        if (mode == MODE_TX || (mode == MODE_RX && rxWaveMode != RX_WAVE_AUTO)) {
            return "--";
        }
        int wf;
        double conf;
        if (isReceiverAuto()) {
            if (!rxRunning || !autoLocked || !autoTonePresent) {
                return "--";
            }
            wf = autoWaveform;
            conf = autoWaveConfidence;
        } else {
            if (!rxRunning) {
                return "--";
            }
            wf = manualWaveform;
            conf = manualWaveConfidence;
        }
        if (wf == ToneAutoDetector.WAVE_UNKNOWN) {
            return "--";
        }
        return String.valueOf(Math.round(conf * 100f));
    }

    /** Frequency number without unit, for the readout row (unit is in the label). */
    private static String formatAutoFrequencyValue(double freq) {
        double rounded = Math.round(freq);
        if (Math.abs(freq - rounded) < 0.05) {
            return String.valueOf((long) rounded);
        }
        return String.format(Locale.US, "%.1f", freq);
    }

    /** Frequency with unit, for dropdown field values such as "Auto · 1234 Hz". */
    private static String formatAutoFrequency(double freq) {
        return formatAutoFrequencyValue(freq) + " Hz";
    }

    private TextView addReadoutColumn(LinearLayout row, String label, int valueColor, float valueSp,
                                      boolean light, float weight, float leftMarginDp) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(Ui.textView(this, label, 9.5f, Ui.DIM, false));
        TextView value = light
                ? Ui.lightText(this, "--", valueSp, valueColor)
                : Ui.textView(this, "--", valueSp, valueColor, true);
        col.addView(value, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                0, Ui.dp(this, 4), 0, 0));
        row.addView(col, Ui.lpWeight(weight, ViewGroup.LayoutParams.WRAP_CONTENT,
                Ui.dp(this, leftMarginDp), 0, 0, 0));
        return value;
    }

    private LinearLayout buildLoopCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.roundedStroke(this, Ui.SURFACE, 22, Ui.STROKE, 1));
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 6));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(Ui.textView(this, getString(R.string.amp_prefix_loop), 13, Ui.MUTED, true),
                Ui.lpWeight(1f, ViewGroup.LayoutParams.WRAP_CONTENT));
        loopAmpValue = Ui.textView(this, "", 18, Ui.TX, true);
        header.addView(loopAmpValue, Ui.lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(header, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        loopAmpSeek = new SeekBar(this);
        loopAmpSeek.setMax(MAX_AMP);
        loopAmpSeek.setProgress(loopAmpPct);
        Ui.tintSeekBar(loopAmpSeek, Ui.TX, 0xFF26364D);
        loopAmpSeek.setPadding(0, 0, 0, 0);
        loopAmpSeek.setContentDescription(getString(R.string.label_loop_amplitude));
        loopAmpSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    setLoopAmplitude(progress);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        card.addView(loopAmpSeek, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 30),
                0, 0, 0, 0));

        updateLoopAmplitudeUi();
        return card;
    }

    private void showTrendWindowMenu() {
        final String[] labels = new String[TREND_WINDOW_LABEL_RES.length];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = trendWindowLabel(i);
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.trend_window_title)
                .setSingleChoiceItems(labels, trendWindowIndex, (dialog, which) -> {
                    dialog.dismiss();
                    setTrendWindowIndex(which);
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void setTrendWindowIndex(int index) {
        trendWindowIndex = clampInt(index, 0, TREND_WINDOW_SECONDS.length - 1);
        prefs.edit().putInt(KEY_TREND_WINDOW, trendWindowIndex).apply();
        if (rxWindowButton != null) {
            rxWindowButton.setText(getString(R.string.trend_window_button_format,
                    trendWindowLabel(trendWindowIndex)));
        }
        if (scopeView != null) {
            scopeView.setTrendWindowSeconds(TREND_WINDOW_SECONDS[trendWindowIndex]);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Mode / state UI
    // ---------------------------------------------------------------------------------------------

    private void styleTab(TextView tab, boolean selected, int accent, int darkText) {
        tab.setBackground(selected ? Ui.rounded(this, accent, 12) : null);
        tab.setTextColor(selected ? darkText : Ui.MUTED);
        tab.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tab.setClickable(true);
    }

    private void styleLoopTab(boolean selected) {
        if (selected) {
            tabLoop.setBackground(Ui.gradient(this, Ui.TX, Ui.RX, 12));
            tabLoop.setTextColor(0xFF06231F);
        } else {
            tabLoop.setBackground(null);
            tabLoop.setTextColor(Ui.MUTED);
        }
        tabLoop.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tabLoop.setClickable(true);
    }

    private void updateTabs() {
        styleTab(tabTx, mode == MODE_TX, Ui.TX, Ui.TX_DARK);
        styleTab(tabRx, mode == MODE_RX, Ui.RX, Ui.RX_DARK);
        styleLoopTab(mode == MODE_LOOP);
    }

    private void applyModeVisibility() {
        boolean tx = mode == MODE_TX;
        boolean loop = mode == MODE_LOOP;
        txPanel.setVisibility(tx ? View.VISIBLE : View.GONE);
        rxPanel.setVisibility(tx ? View.GONE : View.VISIBLE);
        loopCard.setVisibility(loop ? View.VISIBLE : View.GONE);
        if (sharedWaveField != null) {
            sharedWaveField.setVisibility(View.VISIBLE);
        }
        if (sharedFreqField != null) {
            sharedFreqField.setLabel(getString(mode == MODE_RX
                    ? R.string.label_detected_frequency : R.string.label_frequency));
        }
        scopeTitle.setText(loop ? getString(R.string.scope_title_loop) : getString(R.string.scope_title_rx));
        rxHint.setText(loop ? getString(R.string.hint_loop) : getString(R.string.hint_rx));
        arrangeRxPanelOrder(loop);
    }

    private void updateActionButton() {
        boolean running;
        if (mode == MODE_TX) {
            running = txRunning;
            if (running) {
                styleStopAction(getString(R.string.tx_stop));
            } else {
                actionButton.setText(R.string.tx_start);
                actionButton.setTextColor(Ui.TX_DARK);
                actionButton.setBackground(Ui.selector(this, Ui.TX, Ui.TX_PRESSED, 18));
            }
        } else if (mode == MODE_RX) {
            running = rxRunning;
            if (running) {
                styleStopAction(getString(R.string.rx_stop));
            } else {
                actionButton.setText(R.string.rx_start);
                actionButton.setTextColor(Ui.RX_DARK);
                actionButton.setBackground(Ui.selector(this, Ui.RX, Ui.RX_PRESSED, 18));
            }
        } else {
            running = txRunning || rxRunning;
            if (running) {
                styleStopAction(getString(R.string.loop_stop));
            } else {
                actionButton.setText(R.string.loop_start);
                actionButton.setTextColor(0xFF06231F);
                actionButton.setBackground(Ui.gradientSelector(this, Ui.TX, Ui.RX,
                        Ui.TX_PRESSED, Ui.RX_PRESSED, 18));
            }
        }
    }

    private void styleStopAction(String text) {
        actionButton.setText(text);
        actionButton.setTextColor(Ui.STOP_TEXT);
        actionButton.setBackground(Ui.selector(this, Ui.STOP_BG, Ui.STOP_PRESSED, 18, 0xFF4B2A33, 1f));
    }

    private void setRxStatus(int state) {
        rxStatusState = state;
        switch (state) {
            case RX_SETTLING:
                rxStatusChip.setText(R.string.status_settling);
                rxStatusChip.setTextColor(0xFFD0A15E);
                rxStatusChip.setBackground(Ui.rounded(this, Ui.RX_SOFT, 100));
                break;
            case RX_UNSTABLE:
                rxStatusChip.setText(R.string.status_unstable);
                rxStatusChip.setTextColor(0xFFFFA45E);
                rxStatusChip.setBackground(Ui.rounded(this, 0xFF3A2A16, 100));
                break;
            case RX_LOCKED:
                rxStatusChip.setText(R.string.status_locked);
                rxStatusChip.setTextColor(Ui.GOOD);
                rxStatusChip.setBackground(Ui.rounded(this, Ui.GOOD_SOFT, 100));
                break;
            case RX_ERROR:
                rxStatusChip.setText(R.string.status_error);
                rxStatusChip.setTextColor(Ui.DANGER);
                rxStatusChip.setBackground(Ui.rounded(this, Ui.DANGER_SOFT, 100));
                break;
            case RX_IDLE:
            default:
                rxStatusChip.setText(R.string.status_idle);
                rxStatusChip.setTextColor(Ui.MUTED);
                rxStatusChip.setBackground(Ui.rounded(this, Ui.SURFACE_2, 100));
                break;
        }
    }

    private void updateKeepScreenOn() {
        if (txRunning || rxRunning) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void updateSine() {
        if (sineView != null) {
            sineView.setState(frequencyHz, amplitudePct / 100f, txRunning, waveform);
        }
    }

    private void selectMode(int newMode) {
        if (newMode == mode) {
            scrollView.smoothScrollTo(0, 0);
            return;
        }
        hideKeyboard();
        if (mode != MODE_TX && newMode != mode) {
            // Leaving RX: adopt the last auto-detected frequency as the manual TX frequency.
            // Leaving LOOP: keep the manual transmitter frequency. Auto preference stays saved.
            if (mode == MODE_RX && autoDetect && autoLocked) {
                frequencyHz = clampInt((int) Math.round(autoLockedFreq), MIN_FREQ, MAX_FREQ);
                prefs.edit().putInt(KEY_FREQ, frequencyHz).apply();
            }
            resetAutoState();
            resetManualWaveform();
            transmitter.setFrequency(frequencyHz);
        }
        stopAllAudio();
        resetBaselineState();
        mode = newMode;
        prefs.edit().putInt(KEY_MODE, mode).apply();
        applyModeVisibility();
        updateTabs();
        if (mode != MODE_TX) {
            setRxStatus(RX_IDLE);
            resetRxReadingUi(true);
        }
        updateSharedWaveField();
        updateFrequencyFields();
        updateSine();
        updateAutoUi();
        updateActionButton();
        updateKeepScreenOn();
        scrollView.scrollTo(0, 0);
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(root.getWindowToken(), 0);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Amplitude controls
    // ---------------------------------------------------------------------------------------------

    private void updateTxAmplitudeUi() {
        txAmpValue.setText(amplitudePct + "%");
        if (txAmpSeek != null && txAmpSeek.getProgress() != amplitudePct) {
            txAmpSeek.setProgress(amplitudePct);
        }
        updateSine();
    }

    private void setTxAmplitude(int percent) {
        amplitudePct = clampInt(percent, 0, MAX_AMP);
        prefs.edit().putInt(KEY_AMP, amplitudePct).apply();
        if (txRunning && mode == MODE_TX) {
            transmitter.setAmplitude(amplitudePct);
        }
        updateTxAmplitudeUi();
    }

    private void updateLoopAmplitudeUi() {
        if (loopAmpValue == null) {
            return;
        }
        loopAmpValue.setText(loopAmpPct + "%");
        if (loopAmpSeek != null && loopAmpSeek.getProgress() != loopAmpPct) {
            loopAmpSeek.setProgress(loopAmpPct);
        }
    }

    private void setLoopAmplitude(int percent) {
        loopAmpPct = clampInt(percent, 0, MAX_AMP);
        prefs.edit().putInt(KEY_LOOP_AMP, loopAmpPct).apply();
        if (txRunning && mode == MODE_LOOP) {
            transmitter.setAmplitude(loopAmpPct);
        }
        updateLoopAmplitudeUi();
    }

    // ---------------------------------------------------------------------------------------------
    // Transmit / loopback output
    // ---------------------------------------------------------------------------------------------

    private ToneTransmitter.Listener createTxListener() {
        return new ToneTransmitter.Listener() {
            @Override
            public void onError(String message) {
                mainHandler.post(() -> handleTxFailure(message));
            }

            @Override
            public void onInterrupted(String message) {
                mainHandler.post(() -> handleTxFailure(message));
            }
        };
    }

    private void startTransmitter() {
        String error = transmitter.start(frequencyHz, amplitudePct, waveform, createTxListener());
        if (error != null) {
            Toast.makeText(this, getString(R.string.tx_failed_format, error), Toast.LENGTH_LONG).show();
            return;
        }
        txRunning = true;
        updateSine();
        updateActionButton();
        updateKeepScreenOn();
        scrollView.post(() -> scrollView.smoothScrollTo(0, 0));
    }

    private void handleTxFailure(String message) {
        if (!txRunning) {
            return;
        }
        transmitter.stop();
        txRunning = false;
        updateSine();
        if (mode == MODE_LOOP && rxRunning) {
            stopReceiver();
        }
        updateActionButton();
        updateKeepScreenOn();
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void stopTransmitter() {
        transmitter.stop();
        txRunning = false;
        updateSine();
        updateActionButton();
        updateKeepScreenOn();
    }

    private void startLoopback() {
        if (txRunning || rxRunning) {
            return;
        }
        String error = transmitter.start(frequencyHz, loopAmpPct, waveform, createTxListener());
        if (error != null) {
            Toast.makeText(this, getString(R.string.loop_tx_failed_format, error), Toast.LENGTH_LONG).show();
            return;
        }
        txRunning = true;
        updateSine();
        updateActionButton();
        startReceiver();
        if (!rxRunning) {
            // Microphone could not start: roll the transmitter back so no tone is left playing.
            transmitter.stop();
            txRunning = false;
            updateSine();
            updateActionButton();
            updateKeepScreenOn();
        }
    }

    private void stopLoopback() {
        if (txRunning) {
            stopTransmitter();
        }
        if (rxRunning) {
            stopReceiver();
        }
        updateActionButton();
        updateKeepScreenOn();
    }

    private void stopAllAudio() {
        if (txRunning) {
            stopTransmitter();
        }
        if (rxRunning) {
            stopReceiver();
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Receive / loopback input
    // ---------------------------------------------------------------------------------------------

    private void onActionClick() {
        if (permissionRequestInFlight || SystemClock.uptimeMillis() < actionClickGuardUntilMs) {
            // Ignore stray clicks while the system permission dialog is transitioning.
            Log.d(TAG, "onActionClick ignored during permission transition");
            return;
        }
        if (mode == MODE_TX) {
            if (txRunning) {
                stopTransmitter();
            } else {
                startTransmitter();
            }
            return;
        }

        if (mode == MODE_RX) {
            if (rxRunning) {
                stopReceiver();
            } else {
                requestOrStartMic();
            }
            return;
        }

        // MODE_LOOP
        if (txRunning || rxRunning) {
            stopLoopback();
        } else {
            requestOrStartMic();
        }
    }

    private void requestOrStartMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startCollectMode();
            return;
        }
        if (permissionRequestInFlight) {
            return;
        }
        permissionRequestInFlight = true;
        startRxAfterPermission = true;
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO);
    }

    private void startCollectMode() {
        if (mode == MODE_RX) {
            startReceiver();
        } else if (mode == MODE_LOOP) {
            startLoopback();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_RECORD_AUDIO) {
            return;
        }
        permissionRequestInFlight = false;
        actionClickGuardUntilMs = SystemClock.uptimeMillis() + PERMISSION_CLICK_GUARD_MS;
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        boolean shouldStart = startRxAfterPermission;
        startRxAfterPermission = false;
        if (granted) {
            if (shouldStart && (mode == MODE_RX || mode == MODE_LOOP) && !rxRunning) {
                startCollectMode();
            }
            return;
        }
        boolean canAskAgain = shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO);
        if (!canAskAgain) {
            showPermissionSettingsDialog();
        } else {
            Toast.makeText(this, R.string.perm_denied_toast, Toast.LENGTH_SHORT).show();
            rxSourceInfo.setText(R.string.perm_denied_toast);
        }
    }

    private void showPermissionSettingsDialog() {
        if (isFinishing()) {
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.perm_title)
                .setMessage(R.string.perm_message)
                .setPositiveButton(R.string.perm_settings, (dialog, which) -> {
                    Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", getPackageName(), null));
                    try {
                        startActivity(intent);
                    } catch (Exception ignored) {
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void startReceiver() {
        if (rxRunning) {
            return;
        }
        if (isReceiverAuto()) {
            resetAutoState();
        } else {
            resetManualWaveform();
        }
        final int session = ++rxSession;
        String error = receiver.start(frequencyHz, createRxCallback(session));
        if (error != null) {
            setRxStatus(RX_ERROR);
            rxSourceInfo.setText(getString(R.string.source_mic_failed_format, error));
            Toast.makeText(this, getString(R.string.rx_failed_format, error), Toast.LENGTH_LONG).show();
            updateActionButton();
            updateAutoUi();
            updateFrequencyFields();
            return;
        }
        if (mode != MODE_TX) {
            // RX: auto frequency + waveform classification; LOOP: auto frequency/waveform
            // detection restricted around the manual transmit frequency.
            if (mode == MODE_LOOP) {
                receiver.setAutoPreferredFrequency(frequencyHz, Math.max(10.0, 0.005 * frequencyHz));
            } else {
                receiver.setAutoPreferredFrequency(0.0, 0.0);
            }
            receiver.setAutoDetection(true, createAutoCallback(session));
        } else {
            receiver.setAutoDetection(false, null);
        }

        rxRunning = true;
        resetStability();
        beginBaselineSession();
        rxLastClipMs = 0;
        scopeView.resetTrend();
        rxClipWarn.setVisibility(View.GONE);
        showWaitingForReading();
        setRxStatus(RX_SETTLING);
        updateReceiverSourceInfo();
        updateActionButton();
        updateKeepScreenOn();
        updateFrequencyFields();
        updateAutoUi();
        scrollView.post(() -> scrollView.smoothScrollTo(0, 0));
    }

    private ToneReceiver.Callback createRxCallback(final int session) {
        return new ToneReceiver.Callback() {
            @Override
            public void onReading(double amplitude, double db, double phaseRad, boolean clipping) {
                mainHandler.post(() -> {
                    if (rxRunning && mode != MODE_TX && session == rxSession) {
                        handleRxReading(amplitude, db, phaseRad, clipping);
                    }
                });
            }

            @Override
            public void onError(String message) {
                mainHandler.post(() -> {
                    if (rxRunning && mode != MODE_TX && session == rxSession) {
                        handleRxFailure(message);
                    }
                });
            }
        };
    }

    private static double publishRateForSampleRate(int sampleRate) {
        int blocks = Math.max(1, Math.round((sampleRate / 12f) / 1024f));
        return sampleRate / (double) (blocks * 1024);
    }

    private void updateReceiverSourceInfo() {
        ToneReceiver.Config cfg = receiver.getConfig();
        if (cfg != null) {
            rxSourceInfo.setText(getString(R.string.source_line_format, cfg.sourceLabel, cfg.sampleRate));
            scopeView.setTrendSampleRateHz(publishRateForSampleRate(cfg.sampleRate));
        }
    }

    private void handleRxFailure(String message) {
        if (!rxRunning) {
            return;
        }
        rxSession++;
        receiver.stop();
        rxRunning = false;
        rxHasReading = false;
        resetStability();
        if (isReceiverAuto()) {
            resetAutoState();
        }
        resetManualWaveform();
        endBaselineSession();
        updateStabilityText();
        rxClipWarn.setVisibility(View.GONE);
        if (mode == MODE_LOOP && txRunning) {
            transmitter.stop();
            txRunning = false;
            updateSine();
        }
        setRxStatus(RX_ERROR);
        rxSourceInfo.setText(getString(R.string.source_error_format, message));
        updateActionButton();
        updateKeepScreenOn();
        updateFrequencyFields();
        updateAutoUi();
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void stopReceiver() {
        rxSession++;
        receiver.stop();
        rxRunning = false;
        rxHasReading = false;
        resetStability();
        if (isReceiverAuto()) {
            resetAutoState();
        }
        resetManualWaveform();
        endBaselineSession();
        updateStabilityText();
        rxClipWarn.setVisibility(View.GONE);
        setRxStatus(RX_IDLE);
        updateActionButton();
        updateKeepScreenOn();
        updateFrequencyFields();
        updateAutoUi();
    }

    private void resetStability() {
        stabPos = 0;
        stabCount = 0;
        rxStable = false;
        stabAmpRangeDb = 0.0;
        stabPhaseResidDeg = 0.0;
    }

    private void updateStabilityText() {
        if (rxStabilityText == null) {
            return;
        }
        if (!rxRunning) {
            rxStabilityText.setText(R.string.stability_waiting);
            rxStabilityText.setTextColor(Ui.DIM);
            return;
        }
        if (isReceiverAuto() && !autoLocked) {
            rxStabilityText.setText(R.string.stability_waiting_auto);
            rxStabilityText.setTextColor(Ui.DIM);
            return;
        }
        if (stabCount < STAB_WINDOW) {
            rxStabilityText.setText(getString(R.string.stability_sampling_format, stabCount, STAB_WINDOW));
            rxStabilityText.setTextColor(Ui.DIM);
            return;
        }
        String metrics = getString(R.string.stability_metrics_format,
                stabAmpRangeDb, stabPhaseResidDeg);
        rxStabilityText.setText(metrics);
        rxStabilityText.setTextColor(rxStable ? Ui.GOOD : 0xFFFFA45E);
    }

    /**
     * Scientific stability check over the last STAB_WINDOW readings:
     *  - amplitude peak-to-peak spread in dB;
     *  - RMS residual of phase around a best-fit straight line. Fitting a linear
     *    phase trend removes a constant frequency offset (e.g. clock difference
     *    between two phones) while noise still leaves a large residual.
     */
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

        // Unwrap phase across consecutive readings, then remove the best-fit linear trend.
        for (int i = 1; i < n; i++) {
            while (phase[i] - phase[i - 1] > Math.PI) {
                phase[i] -= 2.0 * Math.PI;
            }
            while (phase[i] - phase[i - 1] < -Math.PI) {
                phase[i] += 2.0 * Math.PI;
            }
        }
        double meanI = (n - 1) / 2.0;
        double meanP = 0.0;
        for (double v : phase) {
            meanP += v;
        }
        meanP /= n;
        double sxy = 0.0;
        double sxx = 0.0;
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

    private void handleRxReading(double amplitude, double db, double phaseRad, boolean clipping) {
        long now = SystemClock.uptimeMillis();
        if (isReceiverAuto() && !autoLocked) {
            // Auto mode before the first lock: keep the scope/readouts waiting.
            return;
        }
        rxHasReading = true;
        rxLastAmp = amplitude;
        rxLastDb = db;

        // Live scope + readouts (available from the first filtered sample).
        double activeFreq = frequencyHz;
        String freqText = String.valueOf(frequencyHz);
        if (isReceiverAuto()) {
            activeFreq = autoLockedFreq;
            freqText = formatAutoFrequencyValue(autoLockedFreq);
        }
        scopeView.setSignal(amplitude, clampInt((int) Math.round(activeFreq), MIN_FREQ, MAX_FREQ),
                scopeWaveformForDisplay());
        rxScopeFreq.setText(freqText);
        rxScopeAmp.setText(formatAmplitude(amplitude));
        rxScopeDb.setTextColor(Ui.GOOD);
        rxScopeDb.setText(formatDb(db));
        updateScopeLegendText();

        scopeView.addLevelDb(db);

        // Sliding-window amplitude/phase stability decision.
        stabAmp[stabPos] = amplitude;
        stabPhase[stabPos] = phaseRad;
        stabDb[stabPos] = db;
        stabPos = (stabPos + 1) % STAB_WINDOW;
        if (stabCount < STAB_WINDOW) {
            stabCount++;
        }
        int desired;
        if (stabCount < STAB_WINDOW) {
            desired = RX_SETTLING;
        } else {
            computeStabilityMetrics();
            boolean stable = stabAmpRangeDb <= STAB_AMP_RANGE_DB && stabPhaseResidDeg <= STAB_PHASE_RESID_DEG;
            desired = stable ? RX_LOCKED : RX_UNSTABLE;
        }
        boolean stableNow = desired == RX_LOCKED;
        if (desired != rxStatusState) {
            rxStable = stableNow;
            setRxStatus(desired);
        } else {
            rxStable = stableNow;
        }
        updateStabilityText();

        // Auto baseline: the first stable 16-reading window becomes the baseline (median dBFS).
        if (rxStable && rxHasReading && baselineDb == null && !autoBaselineSuppressed) {
            baselineDb = medianStableDb();
            baselineAuto = true;
            scopeView.setBaseline(baselineDb);
            updateBaselineUi();
        }
        updateAttenUi(db);

        if (clipping) {
            rxLastClipMs = now;
        }
        boolean showClip = rxLastClipMs > 0 && (now - rxLastClipMs) < 1800;
        rxClipWarn.setVisibility(showClip ? View.VISIBLE : View.GONE);
    }

    private void showWaitingForReading() {
        rxHasReading = false;
        rxLastAmp = 0.0;
        rxLastDb = 0.0;
        scopeView.clear();
        if (isReceiverAuto()) {
            rxScopeFreq.setText(autoLocked ? formatAutoFrequencyValue(autoLockedFreq) : getString(R.string.field_auto));
        } else {
            rxScopeFreq.setText(String.valueOf(frequencyHz));
        }
        rxScopeAmp.setText("--");
        rxScopeConf.setText("--");
        rxScopeDb.setText("--");
        if (rxAttenText != null) {
            rxAttenText.setVisibility(View.GONE);
        }
        rxClipWarn.setVisibility(View.GONE);
        updateStabilityText();
        updateAutoUi();
    }

    /** Clears the reading, scope and (optionally) the trend; used on frequency/mode changes. */
    private void resetRxReadingUi(boolean resetChart) {
        rxLastClipMs = 0;
        resetStability();
        resetManualWaveform();
        resetAutoBaselineForNewReading();
        if (resetChart) {
            scopeView.resetTrend();
        }
        showWaitingForReading();
    }

    // ---------------------------------------------------------------------------------------------
    // Baseline / real-time attenuation
    // ---------------------------------------------------------------------------------------------

    private double medianStableDb() {
        if (stabCount <= 0) {
            return rxLastDb;
        }
        double[] vals = new double[stabCount];
        System.arraycopy(stabDb, 0, vals, 0, stabCount);
        return new Median().evaluate(vals);
    }

    private void resetBaselineState() {
        baselineDb = null;
        baselineAuto = false;
        autoBaselineSuppressed = false;
        if (scopeView != null) {
            scopeView.setBaseline(null);
        }
        updateBaselineUi();
        if (rxAttenText != null) {
            rxAttenText.setVisibility(View.GONE);
        }
    }

    /** Start of a reception session: auto baseline is reset, a manual baseline is kept. */
    private void beginBaselineSession() {
        autoBaselineSuppressed = false;
        if (baselineAuto) {
            baselineDb = null;
            baselineAuto = false;
            if (scopeView != null) {
                scopeView.setBaseline(null);
            }
        }
        updateBaselineUi();
    }

    /** Stop/failure: clear an automatic baseline but keep a manual one. */
    private void endBaselineSession() {
        autoBaselineSuppressed = false;
        if (baselineAuto) {
            baselineDb = null;
            baselineAuto = false;
            if (scopeView != null) {
                scopeView.setBaseline(null);
            }
        }
        updateBaselineUi();
        if (rxAttenText != null) {
            rxAttenText.setVisibility(View.GONE);
        }
    }

    /** New reading / frequency lock: clear an auto baseline, keep a manual one. */
    private void resetAutoBaselineForNewReading() {
        if (baselineAuto) {
            baselineDb = null;
            baselineAuto = false;
            if (scopeView != null) {
                scopeView.setBaseline(null);
            }
        }
        updateBaselineUi();
        if (rxAttenText != null) {
            rxAttenText.setVisibility(View.GONE);
        }
    }

    private void updateBaselineUi() {
        if (rxBaselineInfo == null) {
            return;
        }
        boolean has = baselineDb != null;
        if (has) {
            rxBaselineInfo.setText(getString(baselineAuto
                    ? R.string.baseline_info_auto_format : R.string.baseline_info_manual_format,
                    formatDb(baselineDb)));
            rxBaselineInfo.setTextColor(BASELINE_COLOR);
        } else {
            rxBaselineInfo.setText(R.string.baseline_info_none);
            rxBaselineInfo.setTextColor(Ui.DIM);
        }
        rxBaselineBtn.setText(has ? R.string.baseline_reset : R.string.baseline_record);
        rxClearBaselineBtn.setVisibility(has ? View.VISIBLE : View.GONE);
        if (!has && rxAttenText != null) {
            rxAttenText.setVisibility(View.GONE);
        }
    }

    private void updateAttenUi(double db) {
        if (rxAttenText == null) {
            return;
        }
        if (baselineDb == null || !rxRunning || !rxHasReading) {
            rxAttenText.setVisibility(View.GONE);
            return;
        }
        double delta = db - baselineDb;
        rxAttenText.setVisibility(View.VISIBLE);
        rxAttenText.setText(getString(R.string.delta_format,
                String.format(Locale.US, "%.1f", Math.abs(delta))));
        // Colour of the real-time dashed line (brighter than the baseline line).
        rxAttenText.setTextColor(CURRENT_COLOR);
    }

    private void setManualBaseline(double value, boolean showToast) {
        baselineDb = Math.max(-140.0, Math.min(0.0, value));
        baselineAuto = false;
        autoBaselineSuppressed = false;
        scopeView.setBaseline(baselineDb);
        updateBaselineUi();
        if (rxRunning && rxHasReading) {
            updateAttenUi(rxLastDb);
        } else if (rxAttenText != null) {
            rxAttenText.setVisibility(View.GONE);
        }
        if (showToast) {
            showBaselineToast(getString(R.string.baseline_manual_set_format, formatDb(baselineDb)));
        }
    }

    /** Baseline confirmation toasts are dismissed after 1 s instead of the system ~2 s short duration. */
    private void showBaselineToast(CharSequence text) {
        final Toast toast = Toast.makeText(this, text, Toast.LENGTH_SHORT);
        toast.show();
        mainHandler.postDelayed(toast::cancel, 1000L);
    }

    private void showManualBaselineDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER
                | InputType.TYPE_NUMBER_FLAG_DECIMAL
                | InputType.TYPE_NUMBER_FLAG_SIGNED);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(7)});
        double initial = baselineDb != null ? baselineDb : (rxHasReading ? rxLastDb : -60.0);
        input.setText(String.format(Locale.US, "%.1f", initial));
        input.setSelectAllOnFocus(true);
        input.setGravity(Gravity.CENTER_HORIZONTAL);
        input.setTextColor(Ui.TEXT);
        input.setHintTextColor(Ui.DIM);
        input.setHint(R.string.baseline_manual_hint);
        FrameLayout container = new FrameLayout(this);
        int pad = Ui.dp(this, 22);
        container.setPadding(pad, Ui.dp(this, 12), pad, 0);
        container.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.baseline_manual_title)
                .setView(container)
                .setPositiveButton(R.string.ok, null)
                .setNegativeButton(R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            double value;
            try {
                value = Double.parseDouble(input.getText().toString().trim().replace(',', '.'));
            } catch (NumberFormatException e) {
                value = Double.NaN;
            }
            if (Double.isNaN(value) || value < -140.0 || value > 0.0) {
                Toast.makeText(this, R.string.baseline_manual_invalid, Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            setManualBaseline(value, true);
        }));
        dialog.setOnDismissListener(d -> hideKeyboard());
        dialog.show();
        input.requestFocus();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
    }

    private void captureBaseline() {
        if (!rxRunning) {
            Toast.makeText(this, R.string.baseline_toast_start_first, Toast.LENGTH_SHORT).show();
            return;
        }
        if (isReceiverAuto() && (!autoLocked || !autoTonePresent)) {
            Toast.makeText(this, R.string.baseline_toast_auto_wait, Toast.LENGTH_SHORT).show();
            return;
        }
        if (!rxStable || !rxHasReading) {
            Toast.makeText(this, R.string.baseline_toast_not_stable, Toast.LENGTH_SHORT).show();
            return;
        }
        baselineDb = medianStableDb();
        baselineAuto = false;
        autoBaselineSuppressed = false;
        scopeView.setBaseline(baselineDb);
        updateBaselineUi();
        updateAttenUi(rxLastDb);
        showBaselineToast(getString(R.string.baseline_recorded_format, formatDb(baselineDb)));
    }

    private void clearBaseline() {
        if (baselineDb == null) {
            return;
        }
        baselineDb = null;
        baselineAuto = false;
        // Do not immediately re-capture while the same stable segment continues.
        autoBaselineSuppressed = true;
        scopeView.setBaseline(null);
        updateBaselineUi();
        if (rxAttenText != null) {
            rxAttenText.setVisibility(View.GONE);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Shared settings
    // ---------------------------------------------------------------------------------------------

    private void onFrequencyChanged(int hz) {
        applyFrequencyInternal(hz, false);
    }

    private void applyFrequencyInternal(int hz, boolean force) {
        int clamped = clampInt(hz, MIN_FREQ, MAX_FREQ);
        boolean changed = clamped != frequencyHz;
        frequencyHz = clamped;
        prefs.edit().putInt(KEY_FREQ, frequencyHz).apply();
        updateFrequencyFields();
        transmitter.setFrequency(frequencyHz);
        if (!changed && !force) {
            updateSine();
            return;
        }
        resetManualWaveform();
        resetBaselineState();
        if (rxRunning) {
            // The running audio thread retunes its oscillator and creates fresh IIRJ filters.
            if (mode == MODE_LOOP) {
                receiver.setAutoPreferredFrequency(frequencyHz, Math.max(10.0, 0.005 * frequencyHz));
            }
            receiver.setFrequency(frequencyHz);
            resetRxReadingUi(true);
            setRxStatus(RX_SETTLING);
        } else {
            resetRxReadingUi(true);
        }
        updateSine();
    }

    // ---------------------------------------------------------------------------------------------
    // Formatting / small helpers
    // ---------------------------------------------------------------------------------------------

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static String formatDb(double db) {
        return String.format(Locale.US, "%.1f", db).replace('-', '−');
    }

    private static String formatSigned(double value) {
        if (Math.abs(value) < 0.05) {
            return "0.0";
        }
        String number = String.format(Locale.US, "%.1f", Math.abs(value));
        return (value < 0 ? "−" : "+") + number;
    }

    private static String formatAmplitude(double amplitude) {
        if (amplitude < 0.0001) {
            return String.format(Locale.US, "%.6f", amplitude);
        }
        if (amplitude < 0.01) {
            return String.format(Locale.US, "%.5f", amplitude);
        }
        return String.format(Locale.US, "%.4f", amplitude);
    }

    // ---------------------------------------------------------------------------------------------
    // Lifecycle and keys
    // ---------------------------------------------------------------------------------------------

    @Override
    protected void onResume() {
        super.onResume();
        permissionRequestInFlight = false;
    }

    @Override
    protected void onStop() {
        // Never leave a tone or the microphone running while in the background.
        stopAllAudio();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        stopAllAudio();
        transmitter.stop();
        receiver.stop();
        super.onDestroy();
    }
}
