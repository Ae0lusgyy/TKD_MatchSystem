package com.tkd.arena;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import com.tkd.arena.core.HostHttpServer;
import com.tkd.arena.core.HostHttpServer.JudgeView;
import com.tkd.arena.core.HostHttpServer.Snapshot;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity implements HostHttpServer.Listener {
    private static final int COLOR_BG = 0xFF07101D;
    private static final int COLOR_SURFACE = 0xFF0D1A2C;
    private static final int COLOR_SURFACE_2 = 0xFF12233A;
    private static final int COLOR_SURFACE_3 = 0xFF172C47;
    private static final int COLOR_BORDER = 0xFF223955;
    private static final int COLOR_TEXT = 0xFFF4F8FF;
    private static final int COLOR_MUTED = 0xFF8EA4BF;
    private static final int COLOR_BLUE = 0xFF1C8FF4;
    private static final int COLOR_BLUE_PRESSED = 0xFF1078D7;
    private static final int COLOR_RED = 0xFFFF4D62;
    private static final int COLOR_RED_DARK = 0xFFB92F45;
    private static final int COLOR_GREEN = 0xFF31D6A0;
    private static final int COLOR_GREEN_DARK = 0xFF168964;
    private static final int COLOR_GOLD = 0xFFFFC857;
    private static final int COLOR_DISABLED = 0xFF1A2A40;
    private static final int COLOR_DISABLED_TEXT = 0xFF667C98;

    private static final String DRAFT_PREFS = "tkd_draft";
    private static final String[] DRAFT_KEYS = {"name", "unit", "event", "duration"};

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService networkExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "tkd-network-info");
        thread.setDaemon(true);
        return thread;
    });

    private RecordStore recordStore;
    private SharedPreferences draftPreferences;
    private HostHttpServer server;
    private volatile boolean destroyed;
    private volatile int serverPort = -1;
    private volatile String serverStartError;
    private volatile String hostIp;
    private String hostAddress = "";

    private Snapshot snapshot;
    private long durationMs = HostHttpServer.DEFAULT_DURATION_MS;
    private long remainingMs = HostHttpServer.DEFAULT_DURATION_MS;
    private long lastTickRealtime;
    private boolean running;
    private boolean loadingDraft;
    private boolean renderingJudges;
    private int lastJudgeStageWidth;
    private String lastTimerText = "";
    private String lastTimerStatus = "";
    private int lastConnectedCount = -1;
    private boolean lastShowScoreEnabled;
    private boolean lastRunningUi;

    private TextView tvIp;
    private View ipBox;
    private TextView tvCount;
    private TextView btnModePoomsae;
    private TextView btnModeSparring;
    private TextView btnRecords;
    private EditText etName;
    private EditText etUnit;
    private EditText etEvent;
    private EditText etDuration;
    private TextView tvTimer;
    private TextView tvTimerStatus;
    private TimerGaugeView timerGauge;
    private TextView tvJudgeSummary;
    private FrameLayout judgeStage;
    private HorizontalScrollView judgeScroll;
    private LinearLayout judgeCards;
    private TextView tvJudgeEmpty;
    private TextView btnStartPause;
    private TextView btnReset;
    private TextView btnNext;
    private TextView btnShowScore;
    private FrameLayout scoreOverlay;
    private TextView overlayName;
    private TextView overlayUnit;
    private TextView overlayEvent;
    private TextView overlayFinalScore;
    private TextView overlayStandard;
    private TextView overlayPresentation;

    private final Runnable timerTicker = new Runnable() {
        @Override
        public void run() {
            if (!running || destroyed) {
                return;
            }
            long now = SystemClock.elapsedRealtime();
            long elapsed = Math.max(0L, now - lastTickRealtime);
            lastTickRealtime = now;
            remainingMs = Math.max(0L, remainingMs - elapsed);
            if (remainingMs == 0L) {
                running = false;
                uiHandler.removeCallbacks(timerTicker);
                Toast.makeText(MainActivity.this, "本局时间到", Toast.LENGTH_SHORT).show();
                renderTimer();
                renderControls();
                return;
            }
            renderTimer();
            uiHandler.postDelayed(this, 50L);
        }
    };

    private final Runnable ipPollRunnable = new Runnable() {
        @Override
        public void run() {
            if (destroyed) {
                return;
            }
            networkExecutor.execute(() -> {
                final String found = findLocalIpv4();
                runOnUiThread(() -> {
                    if (destroyed) {
                        return;
                    }
                    hostIp = found;
                    renderHostAddress();
                    uiHandler.postDelayed(ipPollRunnable, 2_000L);
                });
            });
        }
    };

    private final Runnable draftSaver = this::saveDraft;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);

        recordStore = new RecordStore(this);
        draftPreferences = getSharedPreferences(DRAFT_PREFS, MODE_PRIVATE);

        loadingDraft = true;
        setContentView(buildRoot());
        loadDraftValues();
        loadingDraft = false;
        bindInputListeners();
        syncDraftToServer();
        renderTimer();
        renderControls();

        applyImmersiveMode();
        startEmbeddedServer();
        uiHandler.post(ipPollRunnable);
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyImmersiveMode();
        renderHostAddress();
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveDraft();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (running) {
            pauseTimer();
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        uiHandler.removeCallbacksAndMessages(null);
        if (server != null) {
            server.stop();
        }
        networkExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyImmersiveMode();
        }
    }

    @Override
    public void onBackPressed() {
        if (scoreOverlay != null && scoreOverlay.getVisibility() == View.VISIBLE) {
            hideScoreOverlay();
            return;
        }
        super.onBackPressed();
    }

    @Override
    public void onStateChanged(final Snapshot newSnapshot) {
        if (destroyed) {
            return;
        }
        runOnUiThread(() -> {
            if (!destroyed) {
                applySnapshot(newSnapshot, true);
            }
        });
    }

    private void applyImmersiveMode() {
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private View buildRoot() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(COLOR_BG);

        BackdropView backdrop = new BackdropView(this);
        root.addView(backdrop, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(6), dp(14), dp(8));
        root.addView(page, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        page.addView(buildTopBar(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        page.addView(buildInfoRow(), linearMatchWrapWithTopMargin(7));
        page.addView(buildTimerArea(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        page.addView(buildJudgeSection(), linearMatchWrapWithTopMargin(4));
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        actionsLp.topMargin = dp(6);
        page.addView(buildActionsRow(), actionsLp);

        buildScoreOverlay(root);
        return root;
    }

    private View buildTopBar() {
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.HORIZONTAL);
        brand.setGravity(Gravity.CENTER_VERTICAL);

        TextView mark = new TextView(this);
        mark.setText("T");
        mark.setTextColor(Color.WHITE);
        mark.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        mark.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        mark.setGravity(Gravity.CENTER);
        mark.setIncludeFontPadding(false);
        mark.setBackground(gradientBackground(new int[]{COLOR_BLUE, COLOR_RED},
                GradientDrawable.Orientation.TL_BR, 9, 0, Color.TRANSPARENT));
        brand.addView(mark, new LinearLayout.LayoutParams(dp(28), dp(28)));

        LinearLayout brandText = new LinearLayout(this);
        brandText.setOrientation(LinearLayout.VERTICAL);
        brandText.setPadding(dp(7), 0, 0, 0);
        TextView title = text("TKD 技术台", 15, COLOR_TEXT, true);
        title.setIncludeFontPadding(false);
        TextView subtitle = text("TAEKWONDO DESK", 8, COLOR_MUTED, true);
        subtitle.setLetterSpacing(0.13f);
        subtitle.setIncludeFontPadding(false);
        brandText.addView(title);
        brandText.addView(subtitle);
        brand.addView(brandText);
        top.addView(brand);

        Space spacer = new Space(this);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        LinearLayout modeGroup = new LinearLayout(this);
        modeGroup.setOrientation(LinearLayout.HORIZONTAL);
        modeGroup.setGravity(Gravity.CENTER_VERTICAL);
        btnModePoomsae = button("品势", COLOR_BLUE, COLOR_BLUE_PRESSED, COLOR_SURFACE_2,
                Color.WHITE, 9, 12, true);
        btnModePoomsae.setOnClickListener(v -> Toast.makeText(this, "当前为品势板块", Toast.LENGTH_SHORT).show());
        modeGroup.addView(btnModePoomsae, new LinearLayout.LayoutParams(dp(62), dp(34)));
        btnModeSparring = button("竞技", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_SURFACE_2,
                COLOR_RED, 9, 12, true);
        btnModeSparring.setBackground(stateBackground(COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_SURFACE_2,
                9, COLOR_RED_DARK, COLOR_RED, COLOR_BORDER));
        btnModeSparring.setOnClickListener(v -> showSparringNotice());
        LinearLayout.LayoutParams sparringLp = new LinearLayout.LayoutParams(dp(58), dp(34));
        sparringLp.setMarginStart(dp(4));
        modeGroup.addView(btnModeSparring, sparringLp);
        top.addView(modeGroup);

        ipBox = buildIpBox();
        LinearLayout.LayoutParams ipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ipLp.setMarginStart(dp(8));
        top.addView(ipBox, ipLp);

        tvCount = text("已连接 0/7", 11, COLOR_MUTED, true);
        tvCount.setGravity(Gravity.CENTER);
        tvCount.setSingleLine(true);
        tvCount.setPadding(dp(10), dp(8), dp(10), dp(8));
        tvCount.setBackground(roundedBackground(COLOR_SURFACE, 9, 1, COLOR_BORDER));
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        countLp.setMarginStart(dp(7));
        top.addView(tvCount, countLp);

        btnRecords = button("竞赛记录", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                COLOR_TEXT, 9, 11, true);
        btnRecords.setOnClickListener(v -> showRecordsDialog());
        LinearLayout.LayoutParams recordsLp = new LinearLayout.LayoutParams(dp(78), dp(34));
        recordsLp.setMarginStart(dp(7));
        top.addView(btnRecords, recordsLp);
        return top;
    }

    private View buildIpBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(9), dp(4), dp(9), dp(4));
        box.setBackground(roundedBackground(COLOR_SURFACE, 9, 1, 0xFF1D426B));
        box.setClickable(true);
        box.setFocusable(true);
        box.setOnClickListener(v -> copyHostAddress());

        TextView caption = text("主机 IP · 点击复制", 8, COLOR_MUTED, true);
        caption.setLetterSpacing(0.05f);
        caption.setIncludeFontPadding(false);
        tvIp = text("正在启动服务…", 11, COLOR_TEXT, true);
        tvIp.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        tvIp.setIncludeFontPadding(false);
        tvIp.setSingleLine(true);
        box.addView(caption);
        box.addView(tvIp);
        return box;
    }

    private View buildInfoRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.BOTTOM);

        etName = addField(row, "参赛者姓名", "请输入姓名", 1.18f, 0, false);
        etUnit = addField(row, "参赛单位", "请输入单位", 1.25f, 5, false);
        etEvent = addField(row, "竞赛项目", "请输入品势项目", 1.52f, 5, false);
        etDuration = addField(row, "单局时长 · 可修改", "1:30", 0.76f, 5, true);
        etDuration.setText("1:30");
        return row;
    }

    private EditText addField(LinearLayout parent, String labelText, String hintText,
                              float weight, int startMarginDp, boolean durationField) {
        LinearLayout field = new LinearLayout(this);
        field.setOrientation(LinearLayout.VERTICAL);
        TextView label = text(labelText, 10, COLOR_MUTED, true);
        label.setLetterSpacing(0.04f);
        label.setIncludeFontPadding(false);
        field.addView(label);

        EditText edit = new EditText(this);
        edit.setHint(hintText);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        edit.setTextColor(COLOR_TEXT);
        edit.setHintTextColor(0xFF58708F);
        edit.setSingleLine(true);
        edit.setSelectAllOnFocus(true);
        edit.setIncludeFontPadding(false);
        edit.setPadding(dp(10), 0, dp(10), 0);
        edit.setBackground(fieldBackground());
        edit.setImeOptions(durationField ? EditorInfo.IME_ACTION_DONE : EditorInfo.IME_ACTION_NEXT);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        if (durationField) {
            edit.setGravity(Gravity.CENTER);
            edit.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        }
        LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(37));
        editLp.topMargin = dp(3);
        field.addView(edit, editLp);

        LinearLayout.LayoutParams fieldLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        fieldLp.setMarginStart(dp(startMarginDp));
        parent.addView(field, fieldLp);
        return edit;
    }

    private View buildTimerArea() {
        LinearLayout area = new LinearLayout(this);
        area.setOrientation(LinearLayout.VERTICAL);
        area.setGravity(Gravity.CENTER);
        area.setPadding(0, dp(1), 0, dp(1));

        tvTimerStatus = text("准备就绪", 10, COLOR_MUTED, true);
        tvTimerStatus.setLetterSpacing(0.13f);
        tvTimerStatus.setGravity(Gravity.CENTER);
        tvTimerStatus.setPadding(dp(11), dp(3), dp(11), dp(3));
        tvTimerStatus.setBackground(roundedBackground(0xFF172840, 12, 0, Color.TRANSPARENT));
        area.addView(tvTimerStatus);

        tvTimer = text("1:30", 64, COLOR_TEXT, true);
        tvTimer.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        tvTimer.setGravity(Gravity.CENTER);
        tvTimer.setFontFeatureSettings("tnum");
        tvTimer.setShadowLayer(dp(12), 0, dp(2), 0x66338EEA);
        LinearLayout.LayoutParams timerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        timerLp.topMargin = dp(-2);
        area.addView(tvTimer, timerLp);

        timerGauge = new TimerGaugeView(this);
        LinearLayout.LayoutParams gaugeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(5));
        gaugeLp.setMarginStart(dp(48));
        gaugeLp.setMarginEnd(dp(48));
        gaugeLp.topMargin = dp(4);
        area.addView(timerGauge, gaugeLp);
        return area;
    }

    private View buildJudgeSection() {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("边裁在线评分", 12, COLOR_TEXT, true);
        header.addView(title);
        tvJudgeSummary = text("仅展示边裁提交后的分数", 10, COLOR_MUTED, false);
        tvJudgeSummary.setGravity(Gravity.END);
        tvJudgeSummary.setSingleLine(true);
        LinearLayout.LayoutParams summaryLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        summaryLp.setMarginStart(dp(8));
        header.addView(tvJudgeSummary, summaryLp);
        section.addView(header);

        judgeStage = new FrameLayout(this);
        LinearLayout.LayoutParams stageLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(69));
        stageLp.topMargin = dp(4);
        section.addView(judgeStage, stageLp);

        judgeScroll = new HorizontalScrollView(this);
        judgeScroll.setHorizontalScrollBarEnabled(false);
        judgeScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        judgeScroll.setFillViewport(false);
        judgeCards = new LinearLayout(this);
        judgeCards.setOrientation(LinearLayout.HORIZONTAL);
        judgeCards.setGravity(Gravity.CENTER_VERTICAL);
        judgeScroll.addView(judgeCards, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        judgeStage.addView(judgeScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        tvJudgeEmpty = text("等待边裁连接  ·  连接主机热点后访问上方 IP（最多 7 位）",
                12, COLOR_MUTED, false);
        tvJudgeEmpty.setGravity(Gravity.CENTER);
        tvJudgeEmpty.setBackground(roundedBackground(0xFF0B1728, 12, 1, 0xFF1C334F));
        judgeStage.addView(tvJudgeEmpty, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        judgeStage.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int width = right - left;
            if (width > 0 && width != lastJudgeStageWidth && !renderingJudges) {
                lastJudgeStageWidth = width;
                renderJudgeCards();
            }
        });
        return section;
    }

    private View buildActionsRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        btnStartPause = button("开始计时", COLOR_BLUE, COLOR_BLUE_PRESSED, COLOR_DISABLED,
                Color.WHITE, 11, 15, true);
        btnStartPause.setOnClickListener(v -> {
            hideKeyboard(getCurrentFocus());
            commitDurationEdit(false);
            if (running) {
                pauseTimer();
            } else {
                startTimer();
            }
        });
        addActionButton(row, btnStartPause, 1.18f, 0);

        btnReset = button("重置", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                COLOR_TEXT, 11, 14, true);
        btnReset.setBackground(stateBackground(COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                11, COLOR_BORDER, 0xFF365B86, COLOR_BORDER));
        btnReset.setOnClickListener(v -> resetRound());
        addActionButton(row, btnReset, 0.92f, 6);

        btnNext = button("下一局", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                COLOR_TEXT, 11, 14, true);
        btnNext.setBackground(stateBackground(COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                11, COLOR_BORDER, 0xFF365B86, COLOR_BORDER));
        btnNext.setOnClickListener(v -> nextRound());
        addActionButton(row, btnNext, 0.92f, 6);

        btnShowScore = button("展示得分", COLOR_GREEN, COLOR_GREEN_DARK, COLOR_DISABLED,
                0xFF06251C, 11, 15, true);
        btnShowScore.setOnClickListener(v -> showScoreOverlay());
        addActionButton(row, btnShowScore, 1.25f, 6);
        return row;
    }

    private void addActionButton(LinearLayout row, TextView button, float weight, int startMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight);
        lp.setMarginStart(dp(startMarginDp));
        row.addView(button, lp);
    }

    private void buildScoreOverlay(FrameLayout root) {
        scoreOverlay = new FrameLayout(this);
        scoreOverlay.setBackgroundColor(Color.BLACK);
        scoreOverlay.setClickable(true);
        scoreOverlay.setFocusable(true);
        scoreOverlay.setVisibility(View.GONE);
        scoreOverlay.setOnClickListener(v -> hideScoreOverlay());

        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.HORIZONTAL);
        center.setGravity(Gravity.CENTER);
        scoreOverlay.addView(center, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setGravity(Gravity.CENTER);
        overlayName = text("", 23, Color.WHITE, true);
        overlayName.setGravity(Gravity.CENTER);
        overlayUnit = text("", 17, Color.WHITE, false);
        overlayUnit.setGravity(Gravity.CENTER);
        overlayEvent = text("", 17, Color.WHITE, false);
        overlayEvent.setGravity(Gravity.CENTER);
        left.addView(overlayName);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        infoLp.topMargin = dp(7);
        left.addView(overlayUnit, infoLp);
        LinearLayout.LayoutParams infoLp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        infoLp2.topMargin = dp(4);
        left.addView(overlayEvent, infoLp2);
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        leftLp.setMarginEnd(dp(44));
        center.addView(left, leftLp);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.CENTER);
        overlayFinalScore = text("0.00", 98, Color.WHITE, true);
        overlayFinalScore.setGravity(Gravity.CENTER);
        overlayFinalScore.setFontFeatureSettings("tnum");
        right.addView(overlayFinalScore);

        LinearLayout averages = new LinearLayout(this);
        averages.setOrientation(LinearLayout.HORIZONTAL);
        averages.setGravity(Gravity.CENTER);
        overlayStandard = text("标准度 0.00", 28, COLOR_BLUE, true);
        overlayPresentation = text("表现力 0.00", 28, COLOR_RED, true);
        averages.addView(overlayStandard);
        LinearLayout.LayoutParams presLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        presLp.setMarginStart(dp(28));
        averages.addView(overlayPresentation, presLp);
        LinearLayout.LayoutParams averagesLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        averagesLp.topMargin = dp(4);
        right.addView(averages, averagesLp);
        center.addView(right, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(scoreOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void bindInputListeners() {
        TextWatcher watcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (loadingDraft) {
                    return;
                }
                syncDraftToServer();
                uiHandler.removeCallbacks(draftSaver);
                uiHandler.postDelayed(draftSaver, 250L);
            }
        };
        etName.addTextChangedListener(watcher);
        etUnit.addTextChangedListener(watcher);
        etEvent.addTextChangedListener(watcher);

        etDuration.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                uiHandler.post(() -> {
                    if (etDuration.hasFocus()) {
                        etDuration.selectAll();
                    }
                });
            } else {
                commitDurationEdit(false);
            }
        });
        etDuration.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                commitDurationEdit(true);
                return true;
            }
            return false;
        });
        etDuration.setOnClickListener(v -> etDuration.selectAll());
    }

    private void loadDraftValues() {
        String name = draftPreferences.getString(DRAFT_KEYS[0], "");
        String unit = draftPreferences.getString(DRAFT_KEYS[1], "");
        String event = draftPreferences.getString(DRAFT_KEYS[2], "");
        durationMs = draftPreferences.getLong(DRAFT_KEYS[3], HostHttpServer.DEFAULT_DURATION_MS);
        if (durationMs < 1_000L || durationMs > 5_999_000L) {
            durationMs = HostHttpServer.DEFAULT_DURATION_MS;
        }
        remainingMs = durationMs;
        etName.setText(name);
        etUnit.setText(unit);
        etEvent.setText(event);
        etDuration.setText(formatCountdown(durationMs));
        etName.setSelection(etName.length());
    }

    private void saveDraft() {
        if (draftPreferences == null) {
            return;
        }
        draftPreferences.edit()
                .putString(DRAFT_KEYS[0], etName.getText().toString())
                .putString(DRAFT_KEYS[1], etUnit.getText().toString())
                .putString(DRAFT_KEYS[2], etEvent.getText().toString())
                .putLong(DRAFT_KEYS[3], durationMs)
                .apply();
    }

    private void syncDraftToServer() {
        if (server == null) {
            return;
        }
        server.updateContestant(etName.getText().toString(), etUnit.getText().toString(),
                etEvent.getText().toString());
    }

    private void startEmbeddedServer() {
        Map<String, HostHttpServer.Resource> resources = new LinkedHashMap<>();
        String html = readAsset("referee.html");
        String css = readAsset("referee.css");
        String js = readAsset("referee.js");
        resources.put("/referee.html", new HostHttpServer.Resource(html, "text/html; charset=utf-8"));
        resources.put("/assets/referee.css", new HostHttpServer.Resource(css, "text/css; charset=utf-8"));
        resources.put("/assets/referee.js", new HostHttpServer.Resource(js, "application/javascript; charset=utf-8"));
        resources.put("/referee.css", new HostHttpServer.Resource(css, "text/css; charset=utf-8"));
        resources.put("/referee.js", new HostHttpServer.Resource(js, "application/javascript; charset=utf-8"));
        server = new HostHttpServer(HostHttpServer.DEFAULT_PORT, resources, this);
        server.updateContestant(etName.getText().toString(), etUnit.getText().toString(),
                etEvent.getText().toString());
        server.setDurationMs(durationMs);

        Thread starter = new Thread(() -> {
            try {
                server.start();
                if (destroyed) {
                    server.stop();
                    return;
                }
                serverPort = server.getPort();
                runOnUiThread(this::renderHostAddress);
            } catch (IOException e) {
                serverStartError = e.getMessage() == null ? "端口不可用" : e.getMessage();
                runOnUiThread(() -> {
                    renderHostAddress();
                    Toast.makeText(MainActivity.this, "主机服务启动失败：" + serverStartError,
                            Toast.LENGTH_LONG).show();
                });
            }
        }, "tkd-server-starter");
        starter.setDaemon(true);
        starter.start();
    }

    private String readAsset(String name) {
        try (InputStream input = getAssets().open(name);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4_096];
            int count;
            while ((count = input.read(buffer)) >= 0) {
                output.write(buffer, 0, count);
            }
            return output.toString(StandardCharsets.UTF_8.name());
        } catch (IOException e) {
            return "<!doctype html><meta charset='utf-8'><body style='background:#07101d;color:white;font-family:sans-serif'>"
                    + "<h2>边裁页面资源缺失</h2><p>" + name + "</p></body>";
        }
    }

    private void renderHostAddress() {
        if (tvIp == null) {
            return;
        }
        if (serverStartError != null) {
            hostAddress = "";
            tvIp.setText("服务启动失败");
            tvIp.setTextColor(COLOR_RED);
            return;
        }
        if (serverPort < 0) {
            hostAddress = "";
            tvIp.setText("正在启动服务…");
            tvIp.setTextColor(COLOR_TEXT);
            return;
        }
        if (hostIp == null || hostIp.isEmpty()) {
            hostAddress = "";
            tvIp.setText("未检测到局域网");
            tvIp.setTextColor(COLOR_GOLD);
            return;
        }
        hostAddress = "http://" + hostIp + ":" + serverPort;
        tvIp.setText(hostAddress);
        tvIp.setTextColor(COLOR_TEXT);
    }

    private void copyHostAddress() {
        if (hostAddress == null || hostAddress.isEmpty()) {
            Toast.makeText(this, "主机地址尚未就绪，请先开启热点并连接局域网", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("TKD 主机地址", hostAddress));
            Toast.makeText(this, "已复制 " + hostAddress, Toast.LENGTH_SHORT).show();
        }
    }

    private String findLocalIpv4() {
        List<IpCandidate> candidates = new ArrayList<>();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            if (interfaces == null) {
                return null;
            }
            while (interfaces.hasMoreElements()) {
                NetworkInterface networkInterface = interfaces.nextElement();
                try {
                    if (!networkInterface.isUp() || networkInterface.isLoopback()) {
                        continue;
                    }
                } catch (Exception ignored) {
                    continue;
                }
                String name = networkInterface.getName() == null
                        ? "" : networkInterface.getName().toLowerCase(Locale.ROOT);
                int score = interfaceScore(name);
                if (score < 0) {
                    continue;
                }
                Enumeration<InetAddress> addresses = networkInterface.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (!(address instanceof Inet4Address) || address.isLoopbackAddress()
                            || address.isLinkLocalAddress()) {
                        continue;
                    }
                    if (!address.isSiteLocalAddress() && !isCarrierGradeNat(address)) {
                        continue;
                    }
                    candidates.add(new IpCandidate(address.getHostAddress(), score, name));
                }
            }
        } catch (Exception ignored) {
            return null;
        }
        if (candidates.isEmpty()) {
            return null;
        }
        Collections.sort(candidates, (left, right) -> {
            int scoreCompare = Integer.compare(right.score, left.score);
            return scoreCompare != 0 ? scoreCompare : left.address.compareTo(right.address);
        });
        return candidates.get(0).address;
    }

    private static int interfaceScore(String name) {
        if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("pdp")
                || name.startsWith("radio") || name.contains("cellular")) {
            return -1;
        }
        if (name.startsWith("ap") || name.contains("softap") || name.startsWith("swlan")) {
            return 100;
        }
        if (name.startsWith("wlan") || name.contains("wifi")) {
            return 90;
        }
        if (name.startsWith("rndis") || name.startsWith("usb") || name.startsWith("eth")) {
            return 75;
        }
        if (name.startsWith("tun") || name.startsWith("tap") || name.startsWith("dummy")) {
            return -1;
        }
        return 40;
    }

    private static boolean isCarrierGradeNat(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (bytes.length != 4) {
            return false;
        }
        int first = bytes[0] & 0xFF;
        int second = bytes[1] & 0xFF;
        return first == 100 && second >= 64 && second <= 127;
    }

    private void startTimer() {
        if (running) {
            return;
        }
        if (remainingMs <= 0L) {
            remainingMs = durationMs;
        }
        running = true;
        lastTickRealtime = SystemClock.elapsedRealtime();
        uiHandler.removeCallbacks(timerTicker);
        uiHandler.post(timerTicker);
        renderTimer();
        renderControls();
    }

    private void pauseTimer() {
        if (!running) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        remainingMs = Math.max(0L, remainingMs - Math.max(0L, now - lastTickRealtime));
        running = false;
        uiHandler.removeCallbacks(timerTicker);
        renderTimer();
        renderControls();
    }

    private void resetRound() {
        hideScoreOverlay();
        pauseTimer();
        commitDurationEdit(false);
        remainingMs = durationMs;
        if (server != null) {
            server.resetRound();
        }
        renderTimer();
        renderControls();
        Toast.makeText(this, "已重置计时，并刷新边裁手机评分", Toast.LENGTH_SHORT).show();
    }

    private void nextRound() {
        hideScoreOverlay();
        pauseTimer();
        commitDurationEdit(false);
        boolean saved = saveCurrentRecord();
        loadingDraft = true;
        etName.setText("");
        etUnit.setText("");
        loadingDraft = false;
        remainingMs = durationMs;
        syncDraftToServer();
        saveDraft();
        if (server != null) {
            server.resetRound();
        }
        renderTimer();
        renderControls();
        Toast.makeText(this, saved ? "本局记录已保存，下一局已就绪" : "下一局已就绪",
                Toast.LENGTH_SHORT).show();
    }

    private boolean saveCurrentRecord() {
        if (snapshot == null) {
            return false;
        }
        String name = etName.getText().toString().trim();
        String unit = etUnit.getText().toString().trim();
        String event = etEvent.getText().toString().trim();
        if (name.isEmpty() && unit.isEmpty() && event.isEmpty() && snapshot.submittedCount == 0) {
            return false;
        }
        List<ContestRecord.JudgeScore> judgeScores = new ArrayList<>();
        for (JudgeView judge : snapshot.submittedJudges) {
            judgeScores.add(new ContestRecord.JudgeScore(judge.judgeId,
                    judge.standardTenths, judge.presentationTenths));
        }
        judgeScores.sort((a, b) -> Integer.compare(a.judgeId, b.judgeId));
        long createdAt = System.currentTimeMillis();
        long elapsed = Math.max(0L, Math.min(durationMs, durationMs - remainingMs));
        ContestRecord record = new ContestRecord(createdAt, createdAt, name, unit, event,
                durationMs, elapsed, judgeScores, snapshot.averageStandard,
                snapshot.averagePresentation, snapshot.finalScore);
        recordStore.add(record);
        return true;
    }

    private void commitDurationEdit(boolean hideKeyboardAfter) {
        String raw = etDuration.getText() == null ? "" : etDuration.getText().toString();
        long parsed = parseDuration(raw);
        if (parsed < 0L) {
            etDuration.setText(formatCountdown(durationMs));
            etDuration.setSelection(etDuration.length());
            Toast.makeText(this, "时长格式示例：1:30 或 90（范围 1 秒–99:59）", Toast.LENGTH_SHORT).show();
        } else if (parsed != durationMs) {
            if (running) {
                pauseTimer();
            }
            durationMs = parsed;
            remainingMs = durationMs;
            if (server != null) {
                server.setDurationMs(durationMs);
            }
            etDuration.setText(formatCountdown(durationMs));
            etDuration.setSelection(etDuration.length());
            saveDraft();
            renderTimer();
            renderControls();
        } else {
            String formatted = formatCountdown(durationMs);
            if (!formatted.contentEquals(raw)) {
                etDuration.setText(formatted);
                etDuration.setSelection(etDuration.length());
            }
        }
        if (hideKeyboardAfter) {
            hideKeyboard(etDuration);
        }
        uiHandler.removeCallbacks(draftSaver);
        uiHandler.postDelayed(draftSaver, 250L);
    }

    private static long parseDuration(String raw) {
        if (raw == null) {
            return -1L;
        }
        String value = raw.trim().replace('：', ':');
        if (value.isEmpty()) {
            return -1L;
        }
        long seconds;
        try {
            if (value.contains(":")) {
                String[] parts = value.split(":", -1);
                if (parts.length != 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
                    return -1L;
                }
                long minutes = Long.parseLong(parts[0]);
                long secs = Long.parseLong(parts[1]);
                if (minutes < 0 || minutes > 99 || secs < 0 || secs > 59) {
                    return -1L;
                }
                seconds = minutes * 60L + secs;
            } else {
                seconds = Long.parseLong(value);
            }
        } catch (NumberFormatException e) {
            return -1L;
        }
        if (seconds < 1L || seconds > 5_999L) {
            return -1L;
        }
        return seconds * 1_000L;
    }

    private static String formatCountdown(long milliseconds) {
        long seconds = Math.max(0L, (milliseconds + 999L) / 1_000L);
        long minutes = seconds / 60L;
        long remainder = seconds % 60L;
        return String.format(Locale.US, "%d:%02d", minutes, remainder);
    }

    private static String formatElapsed(long milliseconds) {
        long seconds = Math.max(0L, (milliseconds + 500L) / 1_000L);
        return String.format(Locale.US, "%d:%02d", seconds / 60L, seconds % 60L);
    }

    private static String formatTwoDecimals(double value) {
        return String.format(Locale.US, "%.2f", value);
    }

    private static String formatTenths(int tenths) {
        return String.format(Locale.US, "%.1f", tenths / 10.0);
    }

    private void renderTimer() {
        if (tvTimer == null) {
            return;
        }
        String timerText = formatCountdown(remainingMs);
        if (!timerText.equals(lastTimerText)) {
            lastTimerText = timerText;
            tvTimer.setText(timerText);
        }

        String status;
        int statusBg;
        int timerColor;
        if (running) {
            status = "计 时 中";
            statusBg = 0xFF123B63;
            timerColor = COLOR_TEXT;
        } else if (remainingMs <= 0L) {
            status = "时 间 到";
            statusBg = 0xFF4A1C28;
            timerColor = 0xFFFF7785;
        } else if (remainingMs < durationMs) {
            status = "已 暂 停";
            statusBg = 0xFF473919;
            timerColor = 0xFFF2F6FF;
        } else if (snapshot != null && snapshot.allOnlineSubmitted) {
            status = "等待展示得分";
            statusBg = 0xFF123F34;
            timerColor = COLOR_TEXT;
        } else if (snapshot == null || snapshot.connectedCount == 0) {
            status = "等待边裁连接";
            statusBg = 0xFF172840;
            timerColor = COLOR_TEXT;
        } else {
            status = "准 备 就 绪";
            statusBg = 0xFF123B63;
            timerColor = COLOR_TEXT;
        }
        tvTimer.setTextColor(timerColor);
        if (!status.equals(lastTimerStatus)) {
            lastTimerStatus = status;
            tvTimerStatus.setText(status);
            tvTimerStatus.setTextColor(status.startsWith("时") ? 0xFFFF8D98
                    : status.startsWith("已") ? COLOR_GOLD
                    : status.startsWith("等待") ? COLOR_GREEN : 0xFFB9D9FF);
            tvTimerStatus.setBackground(roundedBackground(statusBg, 12, 0, Color.TRANSPARENT));
        }
        float fraction = durationMs <= 0L ? 0f : (float) remainingMs / (float) durationMs;
        timerGauge.setFraction(fraction);
    }

    private void renderControls() {
        if (btnStartPause == null) {
            return;
        }
        if (lastRunningUi != running) {
            lastRunningUi = running;
            if (running) {
                btnStartPause.setText("暂停计时");
                btnStartPause.setBackground(stateBackground(0xFFFFB84D, 0xFFE59C32, COLOR_DISABLED,
                        11, 0xFFFFC766, 0xFFFFD181, COLOR_BORDER));
                btnStartPause.setTextColor(stateTextColors(0xFF1D1607, COLOR_DISABLED_TEXT));
            } else {
                btnStartPause.setText(remainingMs <= 0L ? "重新开始" : "开始计时");
                btnStartPause.setBackground(stateBackground(COLOR_BLUE, COLOR_BLUE_PRESSED, COLOR_DISABLED,
                        11, 0xFF43A6FF, 0xFF5BB4FF, COLOR_BORDER));
                btnStartPause.setTextColor(stateTextColors(Color.WHITE, COLOR_DISABLED_TEXT));
            }
        } else if (!running) {
            String wanted = remainingMs <= 0L ? "重新开始" : "开始计时";
            if (!wanted.contentEquals(btnStartPause.getText())) {
                btnStartPause.setText(wanted);
            }
        }

        boolean canShow = snapshot != null && snapshot.allOnlineSubmitted && snapshot.connectedCount > 0;
        if (lastShowScoreEnabled != canShow) {
            lastShowScoreEnabled = canShow;
            btnShowScore.setEnabled(canShow);
            btnShowScore.setAlpha(canShow ? 1f : 0.72f);
        }
        if (tvCount != null && snapshot != null) {
            if (lastConnectedCount != snapshot.connectedCount) {
                lastConnectedCount = snapshot.connectedCount;
                tvCount.setText("已连接 " + snapshot.connectedCount + "/" + snapshot.maxReferees);
                boolean online = snapshot.connectedCount > 0;
                tvCount.setTextColor(online ? COLOR_GREEN : COLOR_MUTED);
                tvCount.setBackground(roundedBackground(online ? 0xFF10372F : COLOR_SURFACE,
                        9, 1, online ? 0xFF1C6F58 : COLOR_BORDER));
            }
        }
    }

    private void applySnapshot(Snapshot newSnapshot, boolean updateDurationFromServer) {
        snapshot = newSnapshot;
        if (updateDurationFromServer && newSnapshot.durationMs > 0L && newSnapshot.durationMs != durationMs) {
            durationMs = newSnapshot.durationMs;
            if (!running) {
                remainingMs = Math.min(remainingMs, durationMs);
            }
            if (!etDuration.hasFocus()) {
                String formatted = formatCountdown(durationMs);
                if (!formatted.contentEquals(etDuration.getText().toString())) {
                    etDuration.setText(formatted);
                }
            }
        }
        renderJudgeCards();
        renderTimer();
        renderControls();
    }

    private void renderJudgeCards() {
        if (judgeCards == null || snapshot == null || renderingJudges) {
            return;
        }
        renderingJudges = true;
        try {
            judgeCards.removeAllViews();
            List<JudgeView> online = snapshot.onlineJudges;
            if (online.isEmpty()) {
                judgeScroll.setVisibility(View.GONE);
                tvJudgeEmpty.setVisibility(View.VISIBLE);
                tvJudgeSummary.setText("仅展示边裁提交后的分数 · 最多连接 7 位");
                tvJudgeSummary.setTextColor(COLOR_MUTED);
                return;
            }
            judgeScroll.setVisibility(View.VISIBLE);
            tvJudgeEmpty.setVisibility(View.GONE);

            int count = online.size();
            int available = lastJudgeStageWidth > 0 ? lastJudgeStageWidth : dp(620);
            int gap = dp(6);
            int cardWidth = Math.min(dp(154),
                    Math.max(dp(104), (available - gap * (count - 1)) / Math.max(1, count)));
            int onlineSubmitted = 0;
            List<String> waiting = new ArrayList<>();
            for (JudgeView judge : online) {
                if (judge.submitted) {
                    onlineSubmitted++;
                } else {
                    waiting.add(judge.slot);
                }
            }
            if (onlineSubmitted == count) {
                tvJudgeSummary.setText("全部已提交 · 可展示得分");
                tvJudgeSummary.setTextColor(COLOR_GREEN);
            } else {
                String waitingText = waiting.size() <= 2
                        ? String.join("、", waiting)
                        : waiting.get(0) + " 等 " + waiting.size() + " 位";
                tvJudgeSummary.setText("已提交 " + onlineSubmitted + "/" + count + " · 等待 " + waitingText);
                tvJudgeSummary.setTextColor(COLOR_MUTED);
            }

            for (int i = 0; i < count; i++) {
                JudgeView judge = online.get(i);
                LinearLayout card = buildJudgeCard(judge, cardWidth);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        cardWidth, ViewGroup.LayoutParams.MATCH_PARENT);
                if (i < count - 1) {
                    lp.setMarginEnd(gap);
                }
                judgeCards.addView(card, lp);
            }
        } finally {
            renderingJudges = false;
        }
    }

    private LinearLayout buildJudgeCard(JudgeView judge, int width) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(8), dp(6), dp(8), dp(6));
        card.setBackground(judge.submitted
                ? roundedBackground(0xFF102A40, 11, 1, 0xFF247FD0)
                : roundedBackground(0xFF0B1829, 11, 1, 0xFF203650));
        card.setContentDescription(judge.slot + (judge.submitted ? " 已提交" : " 未提交"));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView slot = text(judge.slot, 15, COLOR_TEXT, true);
        top.addView(slot);
        Space spacer = new Space(this);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        TextView status = text(judge.submitted ? "已提交" : "未提交",
                9, judge.submitted ? COLOR_GREEN : COLOR_MUTED, true);
        status.setGravity(Gravity.CENTER);
        status.setPadding(dp(6), dp(2), dp(6), dp(2));
        status.setBackground(roundedBackground(judge.submitted ? 0xFF113B32 : 0xFF15253A,
                8, 0, Color.TRANSPARENT));
        top.addView(status);
        card.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout scores = new LinearLayout(this);
        scores.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams scoresLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scoresLp.topMargin = dp(4);
        card.addView(scores, scoresLp);

        LinearLayout left = scoreMiniColumn("标准度", judge.submitted ? formatTenths(judge.standardTenths) : "--",
                judge.submitted ? COLOR_BLUE : COLOR_MUTED);
        scores.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout right = scoreMiniColumn("表现力", judge.submitted ? formatTenths(judge.presentationTenths) : "--",
                judge.submitted ? COLOR_RED : COLOR_MUTED);
        scores.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (width <= 0) {
            card.setMinimumWidth(dp(104));
        }
        return card;
    }

    private LinearLayout scoreMiniColumn(String label, String valueText, int valueColor) {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        TextView labelView = text(label, 8, COLOR_MUTED, true);
        TextView value = text(valueText, 13, valueColor, true);
        value.setFontFeatureSettings("tnum");
        column.addView(labelView);
        column.addView(value);
        return column;
    }

    private void showScoreOverlay() {
        if (snapshot == null || !snapshot.allOnlineSubmitted || snapshot.connectedCount == 0) {
            Toast.makeText(this, "请等待所有在线边裁提交后再展示得分", Toast.LENGTH_SHORT).show();
            return;
        }
        String name = snapshot.name == null || snapshot.name.isEmpty() ? "未录入姓名" : snapshot.name;
        String unit = snapshot.unit == null || snapshot.unit.isEmpty() ? "未录入单位" : snapshot.unit;
        String event = snapshot.event == null || snapshot.event.isEmpty() ? "未录入项目" : snapshot.event;
        overlayName.setText(name);
        overlayUnit.setText(unit);
        overlayEvent.setText(event);
        overlayFinalScore.setText(formatTwoDecimals(snapshot.finalScore));
        overlayStandard.setText("标准度 " + formatTwoDecimals(snapshot.averageStandard));
        overlayPresentation.setText("表现力 " + formatTwoDecimals(snapshot.averagePresentation));
        int screenWidthDp = getResources().getConfiguration().screenWidthDp;
        overlayFinalScore.setTextSize(TypedValue.COMPLEX_UNIT_SP, screenWidthDp < 720 ? 82 : 98);
        overlayStandard.setTextSize(TypedValue.COMPLEX_UNIT_SP, screenWidthDp < 720 ? 23 : 28);
        overlayPresentation.setTextSize(TypedValue.COMPLEX_UNIT_SP, screenWidthDp < 720 ? 23 : 28);
        scoreOverlay.setVisibility(View.VISIBLE);
        scoreOverlay.bringToFront();
    }

    private void hideScoreOverlay() {
        if (scoreOverlay != null) {
            scoreOverlay.setVisibility(View.GONE);
        }
    }

    private void showSparringNotice() {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("竞技板块")
                .setMessage("竞技板块将在下一阶段接入。当前版本已开放品势主机、1–7 位边裁浏览器评分、局域网同步与竞赛记录。")
                .setPositiveButton("知道了", null)
                .show();
    }

    private void showRecordsDialog() {
        hideKeyboard(getCurrentFocus());
        if (running) {
            pauseTimer();
        }
        final List<ContestRecord> records = recordStore.load();
        final Dialog dialog = new Dialog(this, android.R.style.Theme_Translucent_NoTitleBar);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(18), dp(14), dp(18), dp(14));
        outer.setBackground(roundedBackground(0xFF0B1728, 16, 1, 0xFF274566));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("竞赛记录", 19, COLOR_TEXT, true);
        header.addView(title);
        TextView count = text("共 " + records.size() + " 条", 11, COLOR_MUTED, false);
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        countLp.setMarginStart(dp(10));
        header.addView(count, countLp);
        TextView close = button("关闭", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                COLOR_TEXT, 9, 11, true);
        close.setOnClickListener(v -> dialog.dismiss());
        header.addView(close, new LinearLayout.LayoutParams(dp(66), dp(34)));
        outer.addView(header);

        View divider = new View(this);
        divider.setBackgroundColor(0xFF1E3551);
        LinearLayout.LayoutParams dividerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        dividerLp.topMargin = dp(10);
        dividerLp.bottomMargin = dp(8);
        outer.addView(divider, dividerLp);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        listLp.bottomMargin = dp(8);
        scroll.addView(list, listLp);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        outer.addView(scroll, scrollLp);

        if (records.isEmpty()) {
            TextView empty = text("暂无竞赛记录\n点击主机下方“下一局”后，本局信息会自动保存在这里。",
                    14, COLOR_MUTED, false);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(dp(5), 1f);
            list.addView(empty, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(220)));
        } else {
            for (int i = 0; i < records.size(); i++) {
                int displayNumber = records.size() - i;
                View card = buildRecordCard(records.get(i), displayNumber);
                LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                cardLp.bottomMargin = dp(8);
                list.addView(card, cardLp);
            }
        }

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        if (!records.isEmpty()) {
            TextView clear = button("清空记录", 0xFF341923, 0xFF4A202D, COLOR_DISABLED,
                    0xFFFF8490, 9, 11, true);
            clear.setBackground(stateBackground(0xFF341923, 0xFF4A202D, COLOR_DISABLED,
                    9, 0xFF6B2D3B, 0xFFA03A4F, COLOR_BORDER));
            clear.setOnClickListener(v -> confirmClearRecords(dialog));
            footer.addView(clear, new LinearLayout.LayoutParams(dp(92), dp(36)));
        }
        Space spacer = new Space(this);
        footer.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        TextView done = button("完成", COLOR_BLUE, COLOR_BLUE_PRESSED, COLOR_DISABLED,
                Color.WHITE, 9, 12, true);
        done.setOnClickListener(v -> dialog.dismiss());
        footer.addView(done, new LinearLayout.LayoutParams(dp(92), dp(36)));
        outer.addView(footer);

        dialog.setContentView(outer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.88f);
            int height = (int) (getResources().getDisplayMetrics().heightPixels * 0.84f);
            window.setLayout(width, height);
            window.setGravity(Gravity.CENTER);
        }
    }

    private View buildRecordCard(ContestRecord record, int displayNumber) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.setBackground(roundedBackground(0xFF102035, 12, 1, 0xFF223D5C));

        LinearLayout first = new LinearLayout(this);
        first.setOrientation(LinearLayout.HORIZONTAL);
        first.setGravity(Gravity.CENTER_VERTICAL);
        String date = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                .format(new Date(record.createdAt));
        TextView number = text("#" + String.format(Locale.US, "%03d", displayNumber) + "  ·  " + date,
                10, COLOR_MUTED, true);
        first.addView(number);
        Space spacer = new Space(this);
        first.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        String judgesText = record.judges.isEmpty() ? "未完成评分" : "最终 " + formatTwoDecimals(record.finalScore);
        TextView finalScore = text(judgesText, record.judges.isEmpty() ? 11 : 17,
                record.judges.isEmpty() ? COLOR_MUTED : COLOR_GOLD, true);
        finalScore.setFontFeatureSettings("tnum");
        first.addView(finalScore);
        card.addView(first);

        String name = record.name.isEmpty() ? "未填写姓名" : record.name;
        String unit = record.unit.isEmpty() ? "未填写单位" : record.unit;
        TextView contestant = text(name + "  ·  " + unit, 15, COLOR_TEXT, true);
        LinearLayout.LayoutParams contestantLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        contestantLp.topMargin = dp(4);
        card.addView(contestant, contestantLp);

        String event = record.event.isEmpty() ? "未填写项目" : record.event;
        TextView eventView = text("竞赛项目  " + event, 11, COLOR_MUTED, false);
        card.addView(eventView);

        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams statsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statsLp.topMargin = dp(7);
        card.addView(stats, statsLp);
        TextView used = text("用时 " + formatElapsed(record.elapsedMs) + " / "
                + formatCountdown(record.durationMs), 10, COLOR_MUTED, true);
        stats.addView(used);
        Space statsSpacer = new Space(this);
        stats.addView(statsSpacer, new LinearLayout.LayoutParams(0, 1, 1f));
        TextView standard = text("标准度 " + formatTwoDecimals(record.averageStandard), 11, COLOR_BLUE, true);
        stats.addView(standard);
        TextView presentation = text("表现力 " + formatTwoDecimals(record.averagePresentation), 11, COLOR_RED, true);
        LinearLayout.LayoutParams presLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        presLp.setMarginStart(dp(12));
        stats.addView(presentation, presLp);

        TextView judgeCaption = text("边裁给分（标准度 / 表现力）", 9, COLOR_MUTED, true);
        LinearLayout.LayoutParams captionLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        captionLp.topMargin = dp(7);
        card.addView(judgeCaption, captionLp);

        LinearLayout judgeRow = new LinearLayout(this);
        judgeRow.setOrientation(LinearLayout.HORIZONTAL);
        judgeRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams judgeRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        judgeRowLp.topMargin = dp(4);
        card.addView(judgeRow, judgeRowLp);
        if (record.judges.isEmpty()) {
            judgeRow.addView(text("暂无裁判提交", 11, COLOR_MUTED, false));
        } else {
            for (ContestRecord.JudgeScore judge : record.judges) {
                TextView pill = text("J" + judge.judgeId + "  " + formatTenths(judge.standardTenths)
                                + " / " + formatTenths(judge.presentationTenths),
                        10, COLOR_TEXT, true);
                pill.setGravity(Gravity.CENTER);
                pill.setPadding(dp(8), dp(4), dp(8), dp(4));
                pill.setBackground(roundedBackground(0xFF1A304C, 7, 1, 0xFF2A4B70));
                LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (judgeRow.getChildCount() > 0) {
                    pillLp.setMarginStart(dp(5));
                }
                judgeRow.addView(pill, pillLp);
            }
        }
        return card;
    }

    private void confirmClearRecords(Dialog recordsDialog) {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("清空竞赛记录")
                .setMessage("将永久删除本机保存的全部竞赛记录，边裁当前评分不受影响。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", (dialog, which) -> {
                    recordStore.clear();
                    recordsDialog.dismiss();
                    showRecordsDialog();
                })
                .show();
    }

    private static final class IpCandidate {
        final String address;
        final int score;

        IpCandidate(String address, int score, String name) {
            this.address = address;
            this.score = score;
        }
    }

    private static final class BackdropView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        BackdropView(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int width = getWidth();
            int height = getHeight();
            paint.setShader(new LinearGradient(0f, 0f, width, height,
                    new int[]{0xFF07101D, 0xFF0A182B, 0xFF07101D},
                    new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, width, height, paint);

            paint.setShader(new RadialGradient(width * 0.08f, -height * 0.15f,
                    Math.max(width, height) * 0.55f,
                    new int[]{0x332D9BFF, 0x001E7EDB, 0x00000000},
                    new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, width, height, paint);

            paint.setShader(new RadialGradient(width * 0.93f, -height * 0.12f,
                    Math.max(width, height) * 0.42f,
                    new int[]{0x28FF4D62, 0x00FF4D62, 0x00000000},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, width, height, paint);
        }
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView text(String value, float sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        view.setTextColor(color);
        view.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        view.setIncludeFontPadding(false);
        return view;
    }

    private TextView button(String value, int normalColor, int pressedColor, int disabledColor,
                            int textColor, int radiusDp, float sizeSp, boolean bold) {
        TextView button = text(value, sizeSp, textColor, bold);
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setClickable(true);
        button.setFocusable(true);
        button.setPadding(dp(8), 0, dp(8), 0);
        button.setBackground(stateBackground(normalColor, pressedColor, disabledColor,
                radiusDp, lightenBorder(normalColor), lightenBorder(pressedColor), COLOR_BORDER));
        button.setTextColor(stateTextColors(textColor, COLOR_DISABLED_TEXT));
        return button;
    }

    private StateListDrawable stateBackground(int normalColor, int pressedColor, int disabledColor,
                                              int radiusDp, int normalStroke, int pressedStroke,
                                              int disabledStroke) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},
                roundedBackground(disabledColor, radiusDp, 1, disabledStroke));
        states.addState(new int[]{android.R.attr.state_pressed},
                roundedBackground(pressedColor, radiusDp, 1, pressedStroke));
        states.addState(new int[]{},
                roundedBackground(normalColor, radiusDp, 1, normalStroke));
        return states;
    }

    private StateListDrawable fieldBackground() {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},
                roundedBackground(0xFF10243C, 9, 2, COLOR_BLUE));
        states.addState(new int[]{}, roundedBackground(0xFF102035, 9, 1, COLOR_BORDER));
        return states;
    }

    private GradientDrawable roundedBackground(int color, float radiusDp, int strokeWidthDp, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        if (strokeWidthDp > 0) {
            drawable.setStroke(dp(strokeWidthDp), strokeColor);
        }
        return drawable;
    }

    private GradientDrawable gradientBackground(int[] colors, GradientDrawable.Orientation orientation,
                                                float radiusDp, int strokeWidthDp, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable(orientation, colors);
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setCornerRadius(dp(radiusDp));
        if (strokeWidthDp > 0) {
            drawable.setStroke(dp(strokeWidthDp), strokeColor);
        }
        return drawable;
    }

    private ColorStateList stateTextColors(int enabledColor, int disabledTextColor) {
        return new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{disabledTextColor, enabledColor});
    }

    private static int lightenBorder(int color) {
        int alpha = Color.alpha(color);
        if (alpha == 0) {
            return COLOR_BORDER;
        }
        int r = Math.min(255, Math.round(Color.red(color) * 1.16f + 18));
        int g = Math.min(255, Math.round(Color.green(color) * 1.16f + 18));
        int b = Math.min(255, Math.round(Color.blue(color) * 1.16f + 18));
        return Color.argb(alpha, r, g, b);
    }

    private LinearLayout.LayoutParams linearMatchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams linearMatchWrapWithTopMargin(int topMarginDp) {
        LinearLayout.LayoutParams lp = linearMatchWrap();
        lp.topMargin = dp(topMarginDp);
        return lp;
    }

    private void hideKeyboard(View view) {
        if (view == null) {
            return;
        }
        InputMethodManager manager = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
        view.clearFocus();
    }
}
