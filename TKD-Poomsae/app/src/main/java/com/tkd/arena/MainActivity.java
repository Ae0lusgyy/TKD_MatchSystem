package com.tkd.arena;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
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
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.net.Uri;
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
import com.tkd.arena.core.HostHttpServer.RecordedJudgeScore;
import com.tkd.arena.core.HostHttpServer.Snapshot;
import com.tkd.arena.core.HostHttpServer.SparringSnapshot;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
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
    private static final String DRAFT_COMP_ID = "competition_id";
    private static final String DRAFT_MATCH_NUMBER = "match_number";
    private static final String[] DRAFT_KEYS = {"name", "unit", "event", "duration"};
    private static final int REQUEST_IMPORT_ROSTER = 4101;
    private static final int REQUEST_EXPORT_RESULTS = 4102;
    private static final int REQUEST_EXPORT_TEMPLATE = 4103;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService networkExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "tkd-network-info");
        thread.setDaemon(true);
        return thread;
    });
    private final ExecutorService fileExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "tkd-excel-io");
        thread.setDaemon(true);
        return thread;
    });

    private CompetitionStore competitionStore;
    private SharedPreferences draftPreferences;
    private Competition currentCompetition;
    private long loadedCompetitionId = -1L;
    private int currentMatchNumber = 1;
    private int lockedCompletedPoomsaeMatch = -1;
    private long pendingImportCompetitionId = -1L;
    private long pendingExportCompetitionId = -1L;
    private long pendingTemplateCompetitionId = -1L;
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
    private boolean advanceAfterScoreOverlay;
    private final List<AudioTrack> activeWhooshTracks = new ArrayList<>();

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
    private TextView btnShowScore;
    private FrameLayout rootContainer;
    private LinearLayout homePage;
    private LinearLayout deskPage;
    private View sparringPage;
    private SparringHostController sparringController;
    private LinearLayout competitionList;
    private TextView tvHomeIp;
    private TextView tvHomeCount;
    private TextView tvHomeCompetitionStat;
    private TextView tvHomeRecordStat;
    private TextView tvHomeListCount;
    private TextView tvSparringIp;
    private TextView tvSparringCount;
    private TextView tvSparringCompetitionName;
    private TextView tvSparringCompetitionMeta;
    private TextView tvDeskCompetitionName;
    private TextView tvDeskCompetitionMeta;
    private TextView btnDeskHome;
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

        competitionStore = new CompetitionStore(this);
        draftPreferences = getSharedPreferences(DRAFT_PREFS, MODE_PRIVATE);

        loadingDraft = true;
        setContentView(buildRoot());
        loadingDraft = false;
        bindInputListeners();
        showHomeScreen();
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
        if (sparringController != null && sparringPage != null
                && sparringPage.getVisibility() == View.VISIBLE) {
            sparringController.setVisible(true);
        }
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
        if (sparringController != null) {
            sparringController.setVisible(false);
        }
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        uiHandler.removeCallbacksAndMessages(null);
        for (AudioTrack track : activeWhooshTracks) {
            try {
                track.stop();
            } catch (Exception ignored) {
            }
            try {
                track.release();
            } catch (Exception ignored) {
            }
        }
        activeWhooshTracks.clear();
        if (sparringController != null) {
            sparringController.destroy();
        }
        if (server != null) {
            server.stop();
        }
        networkExecutor.shutdownNow();
        fileExecutor.shutdownNow();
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
            closeScoreDisplayAndAdvance();
            return;
        }
        if (sparringController != null && sparringController.handleBackFromWinner()) {
            return;
        }
        if (deskPage != null && (deskPage.getVisibility() == View.VISIBLE
                || (sparringPage != null && sparringPage.getVisibility() == View.VISIBLE))) {
            showHomeScreen();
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
                Snapshot before = snapshot;
                boolean receivedPoomsaeScore = before != null && newSnapshot != null
                        && "poomsae".equals(before.mode) && "poomsae".equals(newSnapshot.mode)
                        && before.roundId == newSnapshot.roundId
                        && before.matchNumber == newSnapshot.matchNumber
                        && newSnapshot.submittedCount > before.submittedCount;
                applySnapshot(newSnapshot, true);
                if (receivedPoomsaeScore) {
                    playPoomsaeScoreReceivedSound();
                }
                if (sparringController != null) {
                    if ("sparring".equals(newSnapshot.mode) && server != null) {
                        sparringController.onServerChanged(server.getSparringSnapshot());
                    } else {
                        sparringController.updateLegacyPresence(newSnapshot.connectedCount, newSnapshot.mode);
                    }
                }
            }
        });
    }

    @Override
    public void onSparringChanged(final SparringSnapshot newSnapshot) {
        if (destroyed || sparringController == null) {
            return;
        }
        runOnUiThread(() -> {
            if (!destroyed) {
                sparringController.onServerChanged(newSnapshot);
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
        rootContainer = new FrameLayout(this);
        rootContainer.setBackgroundColor(COLOR_BG);

        BackdropView backdrop = new BackdropView(this);
        rootContainer.addView(backdrop, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        homePage = (LinearLayout) buildHomePage();
        rootContainer.addView(homePage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        deskPage = (LinearLayout) buildDeskPage();
        deskPage.setVisibility(View.GONE);
        rootContainer.addView(deskPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        sparringController = new SparringHostController(this, competitionStore,
                new SparringHostController.Callbacks() {
                    @Override
                    public void onGoHome() {
                        showHomeScreen();
                    }

                    @Override
                    public void onOpenManagement(Competition competition) {
                        showMatchManagementDialog(competition.id);
                    }
                });
        sparringPage = sparringController.getPage();
        sparringPage.setVisibility(View.GONE);
        rootContainer.addView(sparringPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        buildScoreOverlay(rootContainer);
        return rootContainer;
    }

    private View buildDeskPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(12), dp(6), dp(12), dp(8));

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
        return page;
    }

    private View buildHomePage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(6), dp(14), dp(8));

        page.addView(buildHomeTopBar(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        contentLp.topMargin = dp(8);
        page.addView(content, contentLp);

        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 0.36f);
        heroLp.setMarginEnd(dp(9));
        content.addView(buildHomeHero(), heroLp);
        content.addView(buildHomeListPanel(), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 0.64f));
        return page;
    }

    private View buildHomeTopBar() {
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView mark = new TextView(this);
        mark.setText("T");
        mark.setTextColor(Color.WHITE);
        mark.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        mark.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        mark.setGravity(Gravity.CENTER);
        mark.setIncludeFontPadding(false);
        mark.setBackground(gradientBackground(new int[]{COLOR_BLUE, COLOR_RED},
                GradientDrawable.Orientation.TL_BR, 9, 0, Color.TRANSPARENT));
        top.addView(mark, new LinearLayout.LayoutParams(dp(28), dp(28)));

        LinearLayout brandText = new LinearLayout(this);
        brandText.setOrientation(LinearLayout.VERTICAL);
        brandText.setPadding(dp(7), 0, 0, 0);
        TextView title = text("TKD 赛事管理", 15, COLOR_TEXT, true);
        TextView subtitle = text("TOURNAMENT HUB", 8, COLOR_MUTED, true);
        subtitle.setLetterSpacing(0.13f);
        brandText.addView(title);
        brandText.addView(subtitle);
        top.addView(brandText);

        Space spacer = new Space(this);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        LinearLayout ipBox = buildHomeIpBox();
        LinearLayout.LayoutParams ipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ipLp.setMarginStart(dp(8));
        top.addView(ipBox, ipLp);

        tvHomeCount = text("已连接 0/7", 11, COLOR_MUTED, true);
        tvHomeCount.setGravity(Gravity.CENTER);
        tvHomeCount.setSingleLine(true);
        tvHomeCount.setPadding(dp(10), dp(8), dp(10), dp(8));
        tvHomeCount.setBackground(roundedBackground(COLOR_SURFACE, 9, 1, COLOR_BORDER));
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        countLp.setMarginStart(dp(7));
        top.addView(tvHomeCount, countLp);

        TextView history = button("场次管理", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                COLOR_TEXT, 9, 11, true);
        history.setOnClickListener(v -> showMatchManagementDialog());
        LinearLayout.LayoutParams historyLp = new LinearLayout.LayoutParams(dp(78), dp(34));
        historyLp.setMarginStart(dp(7));
        top.addView(history, historyLp);
        return top;
    }

    private LinearLayout buildHomeIpBox() {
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
        tvHomeIp = text("正在启动服务…", 11, COLOR_TEXT, true);
        tvHomeIp.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        tvHomeIp.setSingleLine(true);
        box.addView(caption);
        box.addView(tvHomeIp);
        return box;
    }

    private View buildHomeHero() {
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(18), dp(16), dp(18), dp(14));
        hero.setBackground(gradientBackground(new int[]{0xFF132B48, 0xFF0B192C},
                GradientDrawable.Orientation.TL_BR, 18, 1, 0xFF264A72));

        TextView kicker = text("TOURNAMENT HUB", 9, COLOR_BLUE, true);
        kicker.setLetterSpacing(0.16f);
        hero.addView(kicker);
        TextView title = text("创建比赛\n管理每一场赛事", 25, COLOR_TEXT, true);
        title.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = dp(6);
        hero.addView(title, titleLp);
        TextView description = text("创建赛事后，所有场次、边裁评分和竞赛记录都会自动归入该比赛。", 12, COLOR_MUTED, false);
        description.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        descLp.topMargin = dp(7);
        hero.addView(description, descLp);

        Space spacer = new Space(this);
        hero.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1f));

        TextView create = button("＋ 创建比赛", COLOR_BLUE, COLOR_BLUE_PRESSED, COLOR_DISABLED,
                Color.WHITE, 12, 16, true);
        create.setBackground(stateBackground(COLOR_BLUE, COLOR_BLUE_PRESSED, COLOR_DISABLED,
                12, 0xFF55B4FF, 0xFF7BC5FF, COLOR_BORDER));
        create.setOnClickListener(v -> showCreateCompetitionDialog());
        hero.addView(create, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));

        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams statsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        statsLp.topMargin = dp(10);
        hero.addView(stats, statsLp);

        LinearLayout competitionsStat = buildHomeStatCard("已创建比赛", "0");
        tvHomeCompetitionStat = (TextView) competitionsStat.getChildAt(0);
        stats.addView(competitionsStat, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        LinearLayout recordsStat = buildHomeStatCard("累计场次", "0");
        tvHomeRecordStat = (TextView) recordsStat.getChildAt(0);
        LinearLayout.LayoutParams recordsStatLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        recordsStatLp.setMarginStart(dp(7));
        stats.addView(recordsStat, recordsStatLp);
        return hero;
    }

    private LinearLayout buildHomeStatCard(String label, String value) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setBackground(roundedBackground(0xFF0A1729, 11, 1, 0xFF203A5A));
        TextView number = text(value, 21, COLOR_TEXT, true);
        number.setGravity(Gravity.CENTER);
        number.setFontFeatureSettings("tnum");
        TextView caption = text(label, 9, COLOR_MUTED, true);
        caption.setGravity(Gravity.CENTER);
        card.addView(number);
        card.addView(caption);
        return card;
    }

    private View buildHomeListPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(14), dp(12), dp(14), dp(12));
        panel.setBackground(roundedBackground(COLOR_SURFACE, 18, 1, COLOR_BORDER));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("我的比赛", 16, COLOR_TEXT, true);
        header.addView(title);
        tvHomeListCount = text("共 0 场赛事", 10, COLOR_MUTED, false);
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        countLp.setMarginStart(dp(8));
        header.addView(tvHomeListCount, countLp);
        TextView hint = text("点击比赛卡片进入技术台", 9, COLOR_MUTED, false);
        header.addView(hint);
        panel.addView(header);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.topMargin = dp(9);
        panel.addView(scroll, scrollLp);

        competitionList = new LinearLayout(this);
        competitionList.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(competitionList, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return panel;
    }

    private View buildSparringPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(12), dp(6), dp(12), dp(8));
        page.addView(buildSparringTopBar(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(dp(24), dp(18), dp(24), dp(18));
        panel.setBackground(gradientBackground(new int[]{0xFF2B1722, 0xFF0A1729},
                GradientDrawable.Orientation.TL_BR, 18, 1, 0xFF6B3040));
        LinearLayout.LayoutParams panelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        panelLp.topMargin = dp(9);
        page.addView(panel, panelLp);

        TextView tag = text("竞技板块 · 已创建比赛", 11, COLOR_RED, true);
        tag.setLetterSpacing(0.12f);
        panel.addView(tag);
        TextView title = text("竞技计分功能将在下一阶段接入", 26, COLOR_TEXT, true);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = dp(8);
        panel.addView(title, titleLp);
        TextView desc = text("当前比赛信息已经保存，边裁端会显示“竞技比赛暂未开放”。\n返回首页可以继续创建或进入品势比赛。", 13, COLOR_MUTED, false);
        desc.setGravity(Gravity.CENTER);
        desc.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        descLp.topMargin = dp(8);
        panel.addView(desc, descLp);
        TextView back = button("返回比赛首页", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                COLOR_TEXT, 11, 13, true);
        back.setOnClickListener(v -> showHomeScreen());
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(dp(144), dp(40));
        backLp.topMargin = dp(16);
        panel.addView(back, backLp);
        return page;
    }

    private View buildSparringTopBar() {
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView home = button("‹ 首页", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                COLOR_TEXT, 9, 11, true);
        home.setOnClickListener(v -> showHomeScreen());
        top.addView(home, new LinearLayout.LayoutParams(dp(56), dp(34)));

        LinearLayout brandText = new LinearLayout(this);
        brandText.setOrientation(LinearLayout.VERTICAL);
        brandText.setPadding(dp(8), 0, 0, 0);
        tvSparringCompetitionName = text("竞技比赛", 13, COLOR_TEXT, true);
        tvSparringCompetitionName.setSingleLine(true);
        tvSparringCompetitionName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvSparringCompetitionName.setMaxWidth(dp(150));
        tvSparringCompetitionMeta = text("竞技 · —", 8, COLOR_MUTED, true);
        tvSparringCompetitionMeta.setSingleLine(true);
        tvSparringCompetitionMeta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvSparringCompetitionMeta.setMaxWidth(dp(170));
        brandText.addView(tvSparringCompetitionName);
        brandText.addView(tvSparringCompetitionMeta);
        top.addView(brandText);

        Space spacer = new Space(this);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        LinearLayout ipBox = new LinearLayout(this);
        ipBox.setOrientation(LinearLayout.VERTICAL);
        ipBox.setGravity(Gravity.CENTER_VERTICAL);
        ipBox.setPadding(dp(9), dp(4), dp(9), dp(4));
        ipBox.setBackground(roundedBackground(COLOR_SURFACE, 9, 1, 0xFF1D426B));
        ipBox.setClickable(true);
        ipBox.setOnClickListener(v -> copyHostAddress());
        ipBox.addView(text("主机 IP · 点击复制", 8, COLOR_MUTED, true));
        tvSparringIp = text("正在启动服务…", 11, COLOR_TEXT, true);
        tvSparringIp.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        tvSparringIp.setSingleLine(true);
        ipBox.addView(tvSparringIp);
        top.addView(ipBox);

        tvSparringCount = text("已连接 0/7", 11, COLOR_MUTED, true);
        tvSparringCount.setGravity(Gravity.CENTER);
        tvSparringCount.setPadding(dp(10), dp(8), dp(10), dp(8));
        tvSparringCount.setBackground(roundedBackground(COLOR_SURFACE, 9, 1, COLOR_BORDER));
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        countLp.setMarginStart(dp(7));
        top.addView(tvSparringCount, countLp);

        TextView history = button("场次管理", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                COLOR_TEXT, 9, 11, true);
        history.setOnClickListener(v -> showMatchManagementDialog());
        LinearLayout.LayoutParams historyLp = new LinearLayout.LayoutParams(dp(78), dp(34));
        historyLp.setMarginStart(dp(7));
        top.addView(history, historyLp);
        return top;
    }

    private View buildTopBar() {
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        btnDeskHome = button("‹ 首页", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                COLOR_TEXT, 9, 11, true);
        btnDeskHome.setOnClickListener(v -> showHomeScreen());
        top.addView(btnDeskHome, new LinearLayout.LayoutParams(dp(56), dp(34)));

        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.HORIZONTAL);
        brand.setGravity(Gravity.CENTER_VERTICAL);

        TextView mark = new TextView(this);
        mark.setText("T");
        mark.setTextColor(Color.WHITE);
        mark.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        mark.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        mark.setGravity(Gravity.CENTER);
        mark.setIncludeFontPadding(false);
        mark.setBackground(gradientBackground(new int[]{COLOR_BLUE, COLOR_RED},
                GradientDrawable.Orientation.TL_BR, 9, 0, Color.TRANSPARENT));
        LinearLayout.LayoutParams markLp = new LinearLayout.LayoutParams(dp(26), dp(26));
        markLp.setMarginStart(dp(6));
        brand.addView(mark, markLp);

        LinearLayout brandText = new LinearLayout(this);
        brandText.setOrientation(LinearLayout.VERTICAL);
        brandText.setPadding(dp(6), 0, 0, 0);
        tvDeskCompetitionName = text("比赛技术台", 13, COLOR_TEXT, true);
        tvDeskCompetitionName.setSingleLine(true);
        tvDeskCompetitionName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvDeskCompetitionName.setMaxWidth(dp(138));
        tvDeskCompetitionMeta = text("品势 · —", 8, COLOR_MUTED, true);
        tvDeskCompetitionMeta.setSingleLine(true);
        tvDeskCompetitionMeta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvDeskCompetitionMeta.setMaxWidth(dp(158));
        brandText.addView(tvDeskCompetitionName);
        brandText.addView(tvDeskCompetitionMeta);
        brand.addView(brandText);
        top.addView(brand);

        Space spacer = new Space(this);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        LinearLayout modeGroup = new LinearLayout(this);
        modeGroup.setOrientation(LinearLayout.HORIZONTAL);
        modeGroup.setGravity(Gravity.CENTER_VERTICAL);
        btnModePoomsae = button("品势", COLOR_BLUE, COLOR_BLUE_PRESSED, COLOR_SURFACE_2,
                Color.WHITE, 9, 12, true);
        btnModePoomsae.setOnClickListener(v -> {
            if (currentCompetition == null) {
                return;
            }
            if (currentCompetition.isSparring()) {
                Toast.makeText(this, "当前为竞技比赛；请返回首页创建或进入品势比赛", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "当前为品势比赛", Toast.LENGTH_SHORT).show();
            }
        });
        modeGroup.addView(btnModePoomsae, new LinearLayout.LayoutParams(dp(58), dp(34)));
        btnModeSparring = button("竞技", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_SURFACE_2,
                COLOR_RED, 9, 12, true);
        btnModeSparring.setBackground(stateBackground(COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_SURFACE_2,
                9, COLOR_RED_DARK, COLOR_RED, COLOR_BORDER));
        btnModeSparring.setOnClickListener(v -> showSparringNotice());
        LinearLayout.LayoutParams sparringLp = new LinearLayout.LayoutParams(dp(54), dp(34));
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

        btnRecords = button("场次管理", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                COLOR_TEXT, 9, 11, true);
        btnRecords.setOnClickListener(v -> showMatchManagementDialog());
        LinearLayout.LayoutParams recordsLp = new LinearLayout.LayoutParams(dp(74), dp(34));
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
        addActionButton(row, btnStartPause, 1.25f, 0);

        btnReset = button("重置", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                COLOR_TEXT, 11, 14, true);
        btnReset.setBackground(stateBackground(COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                11, COLOR_BORDER, 0xFF365B86, COLOR_BORDER));
        btnReset.setOnClickListener(v -> resetRound());
        addActionButton(row, btnReset, 0.95f, 6);

        btnShowScore = button("展示得分", COLOR_GREEN, COLOR_GREEN_DARK, COLOR_DISABLED,
                0xFF06251C, 11, 15, true);
        btnShowScore.setOnClickListener(v -> showScoreOverlay());
        addActionButton(row, btnShowScore, 1.35f, 6);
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
        scoreOverlay.setOnClickListener(v -> closeScoreDisplayAndAdvance());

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

    private void showHomeScreen() {
        hideScoreOverlay();
        if (running) {
            pauseTimer();
        }
        if (currentCompetition != null && !currentCompetition.isSparring()) {
            saveDraft();
        }
        if (sparringController != null) {
            sparringController.setVisible(false);
        }
        currentCompetition = null;
        if (server != null) {
            server.setMode("idle");
        }
        if (homePage != null) {
            homePage.setVisibility(View.VISIBLE);
            deskPage.setVisibility(View.GONE);
            sparringPage.setVisibility(View.GONE);
        }
        renderHome();
        renderControls();
        applyImmersiveMode();
    }

    private void prepareCompetitionContext(Competition competition) {
        pauseTimer();
        hideScoreOverlay();
        loadedCompetitionId = competition.id;
        lockedCompletedPoomsaeMatch = -1;
        loadingDraft = true;
        long savedCompetition = draftPreferences.getLong(DRAFT_COMP_ID, -1L);
        boolean resumed = false;
        if (savedCompetition == competition.id) {
            int savedMatch = Math.max(1, draftPreferences.getInt(DRAFT_MATCH_NUMBER,
                    competition.nextMatchNumber));
            if (competitionStore.findRecord(competition, savedMatch) == null) {
                currentMatchNumber = savedMatch;
                etName.setText(draftPreferences.getString(DRAFT_KEYS[0], ""));
                etUnit.setText(draftPreferences.getString(DRAFT_KEYS[1], ""));
                etEvent.setText(draftPreferences.getString(DRAFT_KEYS[2], ""));
                durationMs = draftPreferences.getLong(DRAFT_KEYS[3], HostHttpServer.DEFAULT_DURATION_MS);
                resumed = true;
            }
        }
        if (!resumed) {
            durationMs = HostHttpServer.DEFAULT_DURATION_MS;
            ScheduleEntry next = competitionStore.findNextPending(competition);
            if (next != null) {
                currentMatchNumber = next.matchNumber;
                etName.setText(next.name);
                etUnit.setText(next.unit);
                etEvent.setText(next.event);
            } else {
                currentMatchNumber = competition.nextMatchNumber;
                etName.setText("");
                etUnit.setText("");
                etEvent.setText("");
            }
        }
        if (resumed) {
            ScheduleEntry scheduled = competitionStore.findScheduleEntry(competition, currentMatchNumber);
            if (scheduled != null && etName.getText().toString().trim().isEmpty()
                    && etUnit.getText().toString().trim().isEmpty()
                    && etEvent.getText().toString().trim().isEmpty()
                    && !(scheduled.name.isEmpty() && scheduled.unit.isEmpty() && scheduled.event.isEmpty())) {
                etName.setText(scheduled.name);
                etUnit.setText(scheduled.unit);
                etEvent.setText(scheduled.event);
            }
        }
        if (durationMs < 1_000L || durationMs > 5_999_000L) {
            durationMs = HostHttpServer.DEFAULT_DURATION_MS;
        }
        remainingMs = durationMs;
        etDuration.setText(formatCountdown(durationMs));
        loadingDraft = false;
        lastTimerText = "";
        lastTimerStatus = "";
        if (server != null) {
            server.resetRound(currentMatchNumber);
            server.setDurationMs(durationMs);
        }
        saveDraft();
    }

    private void enterCompetition(Competition competition) {
        if (competition == null) {
            return;
        }
        if (competition.isSparring()) {
            enterSparringMatch(competition, -1);
            return;
        }
        hideScoreOverlay();
        if (running) {
            pauseTimer();
        }
        if (loadedCompetitionId != competition.id) {
            prepareCompetitionContext(competition);
        } else {
            adoptScheduleEntryIfBlank(competition);
        }
        currentCompetition = competition;
        tvDeskCompetitionName.setText(competition.name);
        tvDeskCompetitionMeta.setText("品势 · " + competition.date + " · " + competition.location);
        homePage.setVisibility(View.GONE);
        sparringPage.setVisibility(View.GONE);
        deskPage.setVisibility(View.VISIBLE);
        if (sparringController != null) {
            sparringController.setVisible(false);
        }
        syncDraftToServer();
        if (server != null) {
            server.setDurationMs(durationMs);
            server.setMode("poomsae");
        }
        renderTimer();
        renderControls();
        applyImmersiveMode();
    }

    private void enterCompetitionAt(Competition competition, int matchNumber) {
        if (competition == null) {
            return;
        }
        if (competition.isSparring()) {
            enterSparringMatch(competition, matchNumber);
        } else {
            enterPoomsaeMatch(competition, matchNumber);
        }
    }

    private void enterSparringMatch(Competition competition, int requestedMatchNumber) {
        hideScoreOverlay();
        if (running) {
            pauseTimer();
        }
        if (sparringController != null) {
            sparringController.setVisible(false);
        }
        currentCompetition = competition;
        homePage.setVisibility(View.GONE);
        deskPage.setVisibility(View.GONE);
        sparringPage.setVisibility(View.VISIBLE);
        if (sparringController != null) {
            sparringController.openMatch(competition, requestedMatchNumber);
            currentMatchNumber = sparringController.getCurrentMatchNumber();
            sparringController.setVisible(true);
        }
        if (server != null) {
            server.setMode("sparring");
        }
        renderControls();
        applyImmersiveMode();
    }

    private void enterPoomsaeMatch(Competition competition, int matchNumber) {
        hideScoreOverlay();
        if (running) {
            pauseTimer();
        }
        if (sparringController != null) {
            sparringController.setVisible(false);
        }
        if (matchNumber > 0) {
            preparePoomsaeMatchContext(competition, matchNumber);
        } else if (loadedCompetitionId != competition.id) {
            prepareCompetitionContext(competition);
        } else {
            adoptScheduleEntryIfBlank(competition);
        }
        currentCompetition = competition;
        tvDeskCompetitionName.setText(competition.name);
        tvDeskCompetitionMeta.setText("品势 · " + competition.date + " · " + competition.location);
        homePage.setVisibility(View.GONE);
        sparringPage.setVisibility(View.GONE);
        deskPage.setVisibility(View.VISIBLE);
        syncDraftToServer();
        if (server != null) {
            server.setDurationMs(durationMs);
            server.setMode("poomsae");
        }
        renderTimer();
        renderControls();
        applyImmersiveMode();
    }

    private void preparePoomsaeMatchContext(Competition competition, int matchNumber) {
        pauseTimer();
        hideScoreOverlay();
        loadedCompetitionId = competition.id;
        currentMatchNumber = Math.max(1, matchNumber);
        loadingDraft = true;
        ContestRecord record = competitionStore.findRecord(competition, currentMatchNumber);
        ScheduleEntry scheduled = competitionStore.findScheduleEntry(competition, currentMatchNumber);
        List<RecordedJudgeScore> restoredScores = null;
        if (record != null) {
            etName.setText(record.name);
            etUnit.setText(record.unit);
            etEvent.setText(record.event);
            durationMs = record.durationMs;
            restoredScores = new ArrayList<>();
            for (ContestRecord.JudgeScore score : record.judges) {
                restoredScores.add(new RecordedJudgeScore(score.judgeId,
                        score.standardTenths, score.presentationTenths));
            }
            lockedCompletedPoomsaeMatch = currentMatchNumber;
        } else if (scheduled != null) {
            etName.setText(scheduled.name);
            etUnit.setText(scheduled.unit);
            etEvent.setText(scheduled.event);
            durationMs = HostHttpServer.DEFAULT_DURATION_MS;
            lockedCompletedPoomsaeMatch = -1;
        } else {
            etName.setText("");
            etUnit.setText("");
            etEvent.setText("");
            durationMs = HostHttpServer.DEFAULT_DURATION_MS;
            lockedCompletedPoomsaeMatch = -1;
        }
        if (durationMs < 1_000L || durationMs > 5_999_000L) {
            durationMs = HostHttpServer.DEFAULT_DURATION_MS;
        }
        remainingMs = record == null ? durationMs
                : Math.max(0L, durationMs - Math.max(0L, Math.min(durationMs, record.elapsedMs)));
        etDuration.setText(formatCountdown(durationMs));
        loadingDraft = false;
        lastTimerText = "";
        lastTimerStatus = "";
        if (server != null) {
            if (record != null) {
                server.restoreRound(currentMatchNumber, restoredScores);
                snapshot = server.setDurationMs(durationMs);
            } else {
                server.resetRound(currentMatchNumber);
                snapshot = server.setDurationMs(durationMs);
            }
        }
        saveDraft();
    }

    private void adoptScheduleEntryIfBlank(Competition competition) {
        adoptScheduleEntry(competition, false);
    }

    private void adoptScheduleEntry(Competition competition, boolean overwriteExisting) {
        if (etName == null) {
            return;
        }
        if (!overwriteExisting && (!etName.getText().toString().trim().isEmpty()
                || !etUnit.getText().toString().trim().isEmpty()
                || !etEvent.getText().toString().trim().isEmpty())) {
            return;
        }
        ScheduleEntry scheduled = competitionStore.findScheduleEntry(competition, currentMatchNumber);
        if (scheduled == null) {
            return;
        }
        if (!overwriteExisting && scheduled.name.isEmpty() && scheduled.unit.isEmpty()
                && scheduled.event.isEmpty()) {
            return;
        }
        loadingDraft = true;
        etName.setText(scheduled.name);
        etUnit.setText(scheduled.unit);
        etEvent.setText(scheduled.event);
        loadingDraft = false;
        saveDraft();
    }

    private int totalRecords(Competition competition) {
        return competition == null ? 0 : competition.records.size() + competition.sparringRecords.size();
    }

    private boolean hasRecords(Competition competition) {
        return totalRecords(competition) > 0;
    }

    private void renderHome() {
        if (competitionList == null || competitionStore == null) {
            return;
        }
        List<Competition> competitions = competitionStore.load();
        int totalRecords = 0;
        for (Competition competition : competitions) {
            totalRecords += totalRecords(competition);
        }
        tvHomeCompetitionStat.setText(String.valueOf(competitions.size()));
        tvHomeRecordStat.setText(String.valueOf(totalRecords));
        tvHomeListCount.setText("共 " + competitions.size() + " 场赛事");
        competitionList.removeAllViews();

        if (competitions.isEmpty()) {
            TextView empty = text("还没有比赛\n点击左侧“＋ 创建比赛”，建立第一场赛事。\n创建后，所有场次和边裁评分都会归入该比赛。",
                    14, COLOR_MUTED, false);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(dp(5), 1f);
            competitionList.addView(empty, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(240)));
            return;
        }

        for (Competition competition : competitions) {
            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(70));
            cardLp.bottomMargin = dp(7);
            competitionList.addView(buildCompetitionCard(competition), cardLp);
        }
    }

    private View buildCompetitionCard(Competition competition) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(10), dp(8), dp(9), dp(8));
        card.setBackground(stateBackground(COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_SURFACE_2,
                13, 0xFF294664, 0xFF3E6A9B, COLOR_BORDER));
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(v -> enterCompetition(competition));

        boolean sparring = competition.isSparring();
        TextView badge = text(competition.typeLabel(), 10, sparring ? 0xFFFFA1AC : 0xFF9CD7FF, true);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(roundedBackground(sparring ? 0xFF421C28 : 0xFF123A64, 10, 1,
                sparring ? 0xFF8A3C4D : 0xFF2A75BC));
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(dp(44), dp(40));
        card.addView(badge, badgeLp);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(10), 0, dp(6), 0);
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        card.addView(content, contentLp);

        TextView name = text(competition.name, 15, COLOR_TEXT, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        content.addView(name);
        String location = competition.location == null || competition.location.isEmpty()
                ? "未填写地点" : competition.location;
        TextView meta = text(competition.date + "  ·  " + location, 10, COLOR_MUTED, false);
        meta.setSingleLine(true);
        meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        content.addView(meta);
        int pendingMatches = 0;
        for (ScheduleEntry entry : competition.schedule) {
            if (!competitionStore.isCompleted(competition, entry.matchNumber)) {
                pendingMatches++;
            }
        }
        ScheduleEntry nextPending = competitionStore.findNextPending(competition);
        String cardStats;
        if (nextPending != null) {
            cardStats = totalRecords(competition) + " 场成绩  ·  " + pendingMatches
                    + " 场待赛  ·  下一场 " + formatMatchNumber(nextPending.matchNumber);
        } else {
            cardStats = totalRecords(competition) + " 场成绩  ·  下一场 场次 "
                    + formatMatchNumber(competition.nextMatchNumber);
        }
        TextView stats = text(cardStats, 9, COLOR_GOLD, true);
        content.addView(stats);

        TextView enter = button("进入 ›", COLOR_SURFACE_3, 0xFF264B75, COLOR_DISABLED,
                COLOR_TEXT, 9, 11, true);
        enter.setOnClickListener(v -> enterCompetition(competition));
        card.addView(enter, new LinearLayout.LayoutParams(dp(62), dp(32)));
        return card;
    }

    private void saveDraft() {
        if (draftPreferences == null || loadedCompetitionId <= 0L || etName == null) {
            return;
        }
        draftPreferences.edit()
                .putLong(DRAFT_COMP_ID, loadedCompetitionId)
                .putInt(DRAFT_MATCH_NUMBER, currentMatchNumber)
                .putString(DRAFT_KEYS[0], etName.getText().toString())
                .putString(DRAFT_KEYS[1], etUnit.getText().toString())
                .putString(DRAFT_KEYS[2], etEvent.getText().toString())
                .putLong(DRAFT_KEYS[3], durationMs)
                .apply();
    }

    private void syncDraftToServer() {
        if (server == null || currentCompetition == null || currentCompetition.isSparring()) {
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
        String sparHtml = readAsset("sparring.html");
        String sparCss = readAsset("sparring.css");
        String sparJs = readAsset("sparring.js");
        resources.put("/sparring.html", new HostHttpServer.Resource(sparHtml, "text/html; charset=utf-8"));
        resources.put("/assets/sparring.css", new HostHttpServer.Resource(sparCss, "text/css; charset=utf-8"));
        resources.put("/assets/sparring.js", new HostHttpServer.Resource(sparJs, "application/javascript; charset=utf-8"));
        server = new HostHttpServer(HostHttpServer.DEFAULT_PORT, resources, this);
        if (sparringController != null) {
            sparringController.setServer(server);
        }
        server.setMode("idle");
        server.updateContestant("", "", "");
        server.setDurationMs(HostHttpServer.DEFAULT_DURATION_MS);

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
        String textValue;
        int color;
        if (serverStartError != null) {
            hostAddress = "";
            textValue = "服务启动失败";
            color = COLOR_RED;
        } else if (serverPort < 0) {
            hostAddress = "";
            textValue = "正在启动服务…";
            color = COLOR_TEXT;
        } else if (hostIp == null || hostIp.isEmpty()) {
            hostAddress = "";
            textValue = "未检测到局域网";
            color = COLOR_GOLD;
        } else {
            hostAddress = "http://" + hostIp + ":" + serverPort;
            textValue = hostAddress;
            color = COLOR_TEXT;
        }
        applyHostAddress(tvIp, textValue, color);
        applyHostAddress(tvHomeIp, textValue, color);
        applyHostAddress(tvSparringIp, textValue, color);
        if (sparringController != null) {
            sparringController.updateHostAddress(textValue, color);
        }
    }

    private void applyHostAddress(TextView view, String value, int color) {
        if (view == null) {
            return;
        }
        view.setText(value);
        view.setTextColor(color);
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

    private void startRosterImport(long competitionId) {
        pendingImportCompetitionId = competitionId;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                ExcelService.XLSX_MIME, "application/octet-stream"});
        try {
            startActivityForResult(intent, REQUEST_IMPORT_ROSTER);
        } catch (Exception e) {
            pendingImportCompetitionId = -1L;
            Toast.makeText(this, "无法打开文件选择器，请确认系统文件管理器可用", Toast.LENGTH_LONG).show();
        }
    }

    private void startResultsExport(long competitionId) {
        Competition competition = competitionStore.findById(competitionId);
        if (competition == null) {
            Toast.makeText(this, "比赛不存在", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!hasRecords(competition)) {
            Toast.makeText(this, "该比赛暂无已保存成绩，请先完成至少一场", Toast.LENGTH_SHORT).show();
            return;
        }
        pendingExportCompetitionId = competitionId;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(ExcelService.XLSX_MIME);
        intent.putExtra(Intent.EXTRA_TITLE, safeExportName(competition.name + "_最终成绩.xlsx"));
        try {
            startActivityForResult(intent, REQUEST_EXPORT_RESULTS);
        } catch (Exception e) {
            pendingExportCompetitionId = -1L;
            Toast.makeText(this, "无法打开文件保存界面", Toast.LENGTH_LONG).show();
        }
    }

    private void startTemplateExport(long competitionId) {
        pendingTemplateCompetitionId = competitionId;
        Competition target = competitionStore.findById(competitionId);
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(ExcelService.XLSX_MIME);
        intent.putExtra(Intent.EXTRA_TITLE, target != null && target.isSparring()
                ? ExcelService.SPARRING_TEMPLATE_FILE_NAME : ExcelService.TEMPLATE_FILE_NAME);
        try {
            startActivityForResult(intent, REQUEST_EXPORT_TEMPLATE);
        } catch (Exception e) {
            pendingTemplateCompetitionId = -1L;
            Toast.makeText(this, "无法打开文件保存界面", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        if (requestCode == REQUEST_IMPORT_ROSTER) {
            handleRosterImport(uri);
        } else if (requestCode == REQUEST_EXPORT_RESULTS) {
            handleResultsExport(uri);
        } else if (requestCode == REQUEST_EXPORT_TEMPLATE) {
            handleTemplateExport(uri);
        }
    }

    private void handleRosterImport(Uri uri) {
        final long competitionId = pendingImportCompetitionId;
        pendingImportCompetitionId = -1L;
        if (competitionId <= 0L) {
            return;
        }
        Toast.makeText(this, "正在读取 Excel 名单…", Toast.LENGTH_SHORT).show();
        fileExecutor.execute(() -> {
            try {
                byte[] bytes = readUriBytes(uri);
                Competition target = competitionStore.findById(competitionId);
                if (target != null && target.isSparring()) {
                    ExcelService.SparringParseResult parsed = ExcelService.parseSparringRoster(bytes);
                    runOnUiThread(() -> confirmOrApplySparringImport(competitionId, parsed));
                } else {
                    ExcelService.RosterParseResult parsed = ExcelService.parseRoster(bytes);
                    runOnUiThread(() -> confirmOrApplyRosterImport(competitionId, parsed));
                }
            } catch (Exception e) {
                String message = e.getMessage() == null ? "Excel 名单读取失败" : e.getMessage();
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "导入失败：" + message, Toast.LENGTH_LONG).show());
            }
        });
    }

    private void confirmOrApplyRosterImport(long competitionId, ExcelService.RosterParseResult parsed) {
        Competition competition = competitionStore.findById(competitionId);
        if (competition == null) {
            Toast.makeText(this, "比赛不存在，无法导入名单", Toast.LENGTH_SHORT).show();
            renderHome();
            return;
        }
        int pendingCount = 0;
        for (ScheduleEntry entry : competition.schedule) {
            if (!competitionStore.isCompleted(competition, entry.matchNumber)) {
                pendingCount++;
            }
        }
        if (pendingCount == 0) {
            applyRosterImport(competitionId, parsed, false);
            return;
        }
        final int existingPending = pendingCount;
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("导入方式")
                .setMessage("“" + competition.name + "”已有 " + existingPending
                        + " 个待赛场次。\n\n替换待赛名单：保留已完成记录，移除尚未比赛的旧名单，新名单从已完成的最大场次后开始编号。\n追加到末尾：保留全部旧名单，把新名单接在现有场次之后。")
                .setPositiveButton("替换待赛名单", (dialog, which) -> applyRosterImport(competitionId, parsed, true))
                .setNeutralButton("追加到末尾", (dialog, which) -> applyRosterImport(competitionId, parsed, false))
                .setNegativeButton("取消", (dialog, which) -> showMatchManagementDialog(competitionId))
                .show();
    }

    private void applyRosterImport(long competitionId, ExcelService.RosterParseResult parsed,
                                   boolean replacePending) {
        Competition updated = competitionStore.importRoster(competitionId, parsed.entries, replacePending);
        if (updated == null) {
            Toast.makeText(this, "导入失败：没有可用的名单行", Toast.LENGTH_LONG).show();
            return;
        }
        if (loadedCompetitionId == competitionId && etName != null) {
            adoptScheduleEntry(updated, replacePending);
            if (currentCompetition != null && currentCompetition.id == competitionId) {
                currentCompetition = updated;
                syncDraftToServer();
            }
            saveDraft();
        }
        renderHome();
        String message = "已导入 " + parsed.entries.size() + " 位选手"
                + (replacePending ? "（替换待赛名单）" : "（追加到名单）");
        if (parsed.skippedRows > 0) {
            message += "，跳过 " + parsed.skippedRows + " 行缺少姓名的数据";
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        showMatchManagementDialog(competitionId);
    }

    private void confirmOrApplySparringImport(long competitionId, ExcelService.SparringParseResult parsed) {
        Competition competition = competitionStore.findById(competitionId);
        if (competition == null) {
            Toast.makeText(this, "比赛不存在，无法导入对阵名单", Toast.LENGTH_SHORT).show();
            renderHome();
            return;
        }
        int pendingCount = 0;
        for (ScheduleEntry entry : competition.schedule) {
            if (!competitionStore.isCompleted(competition, entry.matchNumber)) {
                pendingCount++;
            }
        }
        if (pendingCount == 0) {
            applySparringImport(competitionId, parsed, false);
            return;
        }
        final int existingPending = pendingCount;
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("导入方式")
                .setMessage("“" + competition.name + "”已有 " + existingPending
                        + " 个待赛对阵。\\n\\n替换待赛名单：保留已完成成绩，移除尚未比赛的旧对阵。\\n追加到末尾：保留全部旧对阵，把新对阵接在后面。")
                .setPositiveButton("替换待赛名单", (dialog, which) -> applySparringImport(competitionId, parsed, true))
                .setNeutralButton("追加到末尾", (dialog, which) -> applySparringImport(competitionId, parsed, false))
                .setNegativeButton("取消", (dialog, which) -> showMatchManagementDialog(competitionId))
                .show();
    }

    private void applySparringImport(long competitionId, ExcelService.SparringParseResult parsed,
                                     boolean replacePending) {
        Competition updated = competitionStore.importSparringRoster(competitionId, parsed.entries, replacePending);
        if (updated == null) {
            Toast.makeText(this, "导入失败：没有完整的红方/青方对阵行", Toast.LENGTH_LONG).show();
            return;
        }
        if (currentCompetition != null && currentCompetition.id == competitionId) {
            currentCompetition = updated;
        }
        renderHome();
        String message = "已导入 " + parsed.entries.size() + " 场竞技对阵"
                + (replacePending ? "（替换待赛名单）" : "（追加到名单）");
        if (parsed.skippedRows > 0) {
            message += "，跳过 " + parsed.skippedRows + " 行缺少红方或青方姓名的数据";
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        showMatchManagementDialog(competitionId);
    }

    private void handleResultsExport(Uri uri) {
        final long competitionId = pendingExportCompetitionId;
        pendingExportCompetitionId = -1L;
        if (competitionId <= 0L) {
            return;
        }
        fileExecutor.execute(() -> {
            try {
                Competition competition = competitionStore.findById(competitionId);
                if (competition == null || !hasRecords(competition)) {
                    runOnUiThread(() -> Toast.makeText(MainActivity.this,
                            "比赛不存在或暂无已保存成绩", Toast.LENGTH_LONG).show());
                    return;
                }
                byte[] bytes = competition.isSparring()
                        ? ExcelService.exportSparringResults(competition)
                        : ExcelService.exportResults(competition);
                writeUriBytes(uri, bytes);
                final int count = totalRecords(competition);
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this, "已导出 " + count + " 场最终成绩",
                            Toast.LENGTH_LONG).show();
                    showMatchManagementDialog(competitionId);
                });
            } catch (Exception e) {
                String message = e.getMessage() == null ? "成绩导出失败" : e.getMessage();
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "导出失败：" + message, Toast.LENGTH_LONG).show());
            }
        });
    }

    private void handleTemplateExport(Uri uri) {
        final long competitionId = pendingTemplateCompetitionId;
        pendingTemplateCompetitionId = -1L;
        fileExecutor.execute(() -> {
            try {
                Competition target = competitionId > 0L ? competitionStore.findById(competitionId) : null;
                boolean sparringTemplate = target != null && target.isSparring();
                byte[] bytes = sparringTemplate
                        ? ExcelService.createSparringTemplate() : ExcelService.createRosterTemplate();
                writeUriBytes(uri, bytes);
                final String savedMessage = sparringTemplate
                        ? "竞技对阵导入模板已保存" : "比赛名单导入模板已保存";
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this, savedMessage, Toast.LENGTH_LONG).show();
                    if (competitionId > 0L && competitionStore.findById(competitionId) != null) {
                        showMatchManagementDialog(competitionId);
                    } else {
                        showMatchManagementDialog();
                    }
                });
            } catch (Exception e) {
                String message = e.getMessage() == null ? "模板导出失败" : e.getMessage();
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "模板保存失败：" + message, Toast.LENGTH_LONG).show());
            }
        });
    }

    private byte[] readUriBytes(Uri uri) throws IOException {
        try (InputStream input = getContentResolver().openInputStream(uri);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (input == null) {
                throw new IOException("无法打开所选文件");
            }
            byte[] buffer = new byte[8_192];
            int count;
            int total = 0;
            while ((count = input.read(buffer)) >= 0) {
                total += count;
                if (total > 24 * 1024 * 1024) {
                    throw new IOException("Excel 文件超过 24 MB 限制");
                }
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }

    private void writeUriBytes(Uri uri, byte[] bytes) throws IOException {
        try (java.io.OutputStream output = getContentResolver().openOutputStream(uri, "wt")) {
            if (output == null) {
                throw new IOException("无法写入所选位置");
            }
            output.write(bytes);
            output.flush();
        }
    }

    private static String safeExportName(String name) {
        String value = name == null ? "比赛" : name.trim();
        value = value.replaceAll("[\\\\/:*?\"<>|]", "_");
        if (value.isEmpty()) {
            value = "比赛";
        }
        return value.length() > 80 ? value.substring(0, 80) : value;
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
        if (isLockedCompletedPoomsae()) {
            Toast.makeText(this, "已结束场次不能直接计时，请先点击“重置”", Toast.LENGTH_SHORT).show();
            return;
        }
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
        lockedCompletedPoomsaeMatch = -1;
        pauseTimer();
        commitDurationEdit(false);
        remainingMs = durationMs;
        if (server != null) {
            server.resetRound(currentMatchNumber);
        }
        renderTimer();
        renderControls();
        Toast.makeText(this, "已重置计时，并刷新边裁评分（场次 "
                + formatMatchNumber(currentMatchNumber) + "）", Toast.LENGTH_SHORT).show();
    }

    private void nextRound() {
        hideScoreOverlay();
        pauseTimer();
        commitDurationEdit(false);
        Competition updated = currentCompetition == null ? null
                : competitionStore.findById(currentCompetition.id);
        if (updated == null) {
            renderControls();
            return;
        }
        if (competitionStore.findRecord(updated, currentMatchNumber) == null) {
            Toast.makeText(this, "当前场次尚未保存，请先点击“展示得分”保存成绩", Toast.LENGTH_LONG).show();
            renderControls();
            return;
        }
        ScheduleEntry next = findNextPreparedPending(updated);
        if (next == null) {
            Toast.makeText(this, "没有下一场已录入场次，请在右上角“场次管理”中添加或选择",
                    Toast.LENGTH_LONG).show();
            renderControls();
            return;
        }
        currentCompetition = updated;
        lockedCompletedPoomsaeMatch = -1;
        advanceAfterScoreOverlay = false;
        loadingDraft = true;
        currentMatchNumber = next.matchNumber;
        etName.setText(next.name);
        etUnit.setText(next.unit);
        etEvent.setText(next.event);
        loadingDraft = false;
        remainingMs = durationMs;
        syncDraftToServer();
        saveDraft();
        if (server != null) {
            server.resetRound(currentMatchNumber);
        }
        renderTimer();
        renderControls();
        String message = "已进入下一场 场次 " + formatMatchNumber(currentMatchNumber);
        if (!next.name.isEmpty()) {
            message += " · " + next.name;
        } else {
            message += " · 现场场次";
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private boolean saveCurrentRecord() {
        if (snapshot == null || currentCompetition == null) {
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
        ContestRecord record = new ContestRecord(createdAt, createdAt, currentMatchNumber,
                name, unit, event, durationMs, elapsed, judgeScores, snapshot.averageStandard,
                snapshot.averagePresentation, snapshot.finalScore);
        Competition updated = competitionStore.addRecord(currentCompetition.id, record);
        if (updated == null) {
            return false;
        }
        currentCompetition = updated;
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

    private static String formatMatchNumber(int number) {
        return String.format(Locale.US, "%03d", Math.max(1, number));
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
        } else if (isLockedCompletedPoomsae()) {
            status = "已 结 束 · 请 先 重 置";
            statusBg = 0xFF4A1C28;
            timerColor = 0xFFFFB3BC;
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
        boolean archivedLock = isLockedCompletedPoomsae();
        if (archivedLock) {
            if (!"需先重置".contentEquals(btnStartPause.getText())) {
                btnStartPause.setText("需先重置");
            }
        } else if (lastRunningUi != running) {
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
        btnStartPause.setEnabled(!archivedLock);
        btnStartPause.setAlpha(archivedLock ? 0.45f : 1f);

        boolean archivedOnlyView = archivedLock && snapshot != null
                && snapshot.connectedCount == 0 && snapshot.submittedCount > 0;
        boolean liveReady = snapshot != null && snapshot.allOnlineSubmitted && snapshot.connectedCount > 0;
        boolean canShow = liveReady || archivedOnlyView;
        if (lastShowScoreEnabled != canShow) {
            lastShowScoreEnabled = canShow;
            btnShowScore.setEnabled(canShow);
            btnShowScore.setAlpha(canShow ? 1f : 0.72f);
        }
        if (snapshot != null && lastConnectedCount != snapshot.connectedCount) {
            lastConnectedCount = snapshot.connectedCount;
            String countText = "已连接 " + snapshot.connectedCount + "/" + snapshot.maxReferees;
            boolean online = snapshot.connectedCount > 0;
            int textColor = online ? COLOR_GREEN : COLOR_MUTED;
            int fillColor = online ? 0xFF10372F : COLOR_SURFACE;
            int strokeColor = online ? 0xFF1C6F58 : COLOR_BORDER;
            applyConnectionCount(tvCount, countText, textColor, fillColor, strokeColor);
            applyConnectionCount(tvHomeCount, countText, textColor, fillColor, strokeColor);
            applyConnectionCount(tvSparringCount, countText, textColor, fillColor, strokeColor);
        }
    }

    private void applyConnectionCount(TextView view, String textValue, int textColor,
                                      int fillColor, int strokeColor) {
        if (view == null) {
            return;
        }
        view.setText(textValue);
        view.setTextColor(textColor);
        view.setBackground(roundedBackground(fillColor, 9, 1, strokeColor));
    }

    private void applySnapshot(Snapshot newSnapshot, boolean updateDurationFromServer) {
        snapshot = newSnapshot;
        if (currentCompetition != null && !currentCompetition.isSparring()
                && updateDurationFromServer && newSnapshot.durationMs > 0L
                && newSnapshot.durationMs != durationMs) {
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
            Map<Integer, JudgeView> merged = new LinkedHashMap<>();
            for (JudgeView judge : snapshot.onlineJudges) {
                merged.put(judge.judgeId, judge);
            }
            for (JudgeView judge : snapshot.submittedJudges) {
                merged.putIfAbsent(judge.judgeId, judge);
            }
            List<JudgeView> display = new ArrayList<>(merged.values());
            if (display.isEmpty()) {
                judgeScroll.setVisibility(View.GONE);
                tvJudgeEmpty.setVisibility(View.VISIBLE);
                tvJudgeSummary.setText("仅展示边裁提交后的分数 · 最多连接 7 位");
                tvJudgeSummary.setTextColor(COLOR_MUTED);
                return;
            }
            judgeScroll.setVisibility(View.VISIBLE);
            tvJudgeEmpty.setVisibility(View.GONE);

            int count = display.size();
            int available = lastJudgeStageWidth > 0 ? lastJudgeStageWidth : dp(620);
            int gap = dp(6);
            int cardWidth = Math.min(dp(154),
                    Math.max(dp(104), (available - gap * (count - 1)) / Math.max(1, count)));
            int onlineCount = snapshot.onlineJudges.size();
            int onlineSubmitted = 0;
            List<String> waiting = new ArrayList<>();
            for (JudgeView judge : snapshot.onlineJudges) {
                if (judge.submitted) {
                    onlineSubmitted++;
                } else {
                    waiting.add(judge.slot);
                }
            }
            if (onlineCount == 0) {
                tvJudgeSummary.setText("已保存 " + snapshot.submittedCount + " 位边裁给分 · 总分 "
                        + formatTwoDecimals(snapshot.finalScore));
                tvJudgeSummary.setTextColor(COLOR_GOLD);
            } else if (onlineSubmitted == onlineCount) {
                String savedPrefix = snapshot.submittedCount > onlineCount
                        ? "已保存 " + snapshot.submittedCount + " 位" : "全部已提交";
                tvJudgeSummary.setText(savedPrefix + " · 总分 " + formatTwoDecimals(snapshot.finalScore)
                        + " · 可展示得分");
                tvJudgeSummary.setTextColor(COLOR_GREEN);
            } else {
                String waitingText = waiting.size() <= 2
                        ? String.join("、", waiting)
                        : waiting.get(0) + " 等 " + waiting.size() + " 位";
                tvJudgeSummary.setText("已提交 " + onlineSubmitted + "/" + onlineCount + " · 等待 " + waitingText);
                tvJudgeSummary.setTextColor(COLOR_MUTED);
            }

            for (int i = 0; i < count; i++) {
                JudgeView judge = display.get(i);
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
        String cardState = judge.submitted ? (judge.online ? " 已提交" : " 已保存") : " 未提交";
        card.setContentDescription(judge.slot + cardState);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView slot = text(judge.slot, 15, COLOR_TEXT, true);
        top.addView(slot);
        Space spacer = new Space(this);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        String statusText = judge.submitted ? (judge.online ? "已提交" : "已保存") : "未提交";
        TextView status = text(statusText, 9, judge.submitted ? COLOR_GREEN : COLOR_MUTED, true);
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
        boolean archivedOnlyView = isLockedCompletedPoomsae() && snapshot != null
                && snapshot.connectedCount == 0 && snapshot.submittedCount > 0;
        boolean liveReady = snapshot != null && snapshot.allOnlineSubmitted && snapshot.connectedCount > 0;
        if (!liveReady && !archivedOnlyView) {
            Toast.makeText(this, "请等待所有在线边裁提交后再展示得分", Toast.LENGTH_SHORT).show();
            return;
        }
        if (currentCompetition == null) {
            Toast.makeText(this, "请先进入一场比赛", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean wasCompleted = competitionStore.findRecord(currentCompetition, currentMatchNumber) != null;
        advanceAfterScoreOverlay = !wasCompleted;
        if (!saveCurrentRecord()) {
            advanceAfterScoreOverlay = false;
            Toast.makeText(this, "保存当前场次失败，请检查姓名、单位、项目或比赛数据", Toast.LENGTH_LONG).show();
            return;
        }
        renderControls();
        boolean nextReady = advanceAfterScoreOverlay
                && findNextPreparedPending(currentCompetition) != null;
        String scoreToast = "场次 " + formatMatchNumber(currentMatchNumber) + " 成绩已保存";
        scoreToast += nextReady ? " · 点击屏幕进入下一场" : " · 点击屏幕返回本场";
        Toast.makeText(this, scoreToast, Toast.LENGTH_LONG).show();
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

    private boolean isLockedCompletedPoomsae() {
        return currentCompetition != null && !currentCompetition.isSparring()
                && lockedCompletedPoomsaeMatch == currentMatchNumber;
    }

    private void closeScoreDisplayAndAdvance() {
        if (currentCompetition == null || currentCompetition.isSparring()) {
            hideScoreOverlay();
            return;
        }
        Competition updated = competitionStore.findById(currentCompetition.id);
        if (updated != null) {
            currentCompetition = updated;
        }
        if (advanceAfterScoreOverlay && updated != null
                && findNextPreparedPending(updated) != null) {
            nextRound();
            return;
        }
        advanceAfterScoreOverlay = false;
        hideScoreOverlay();
        lockedCompletedPoomsaeMatch = currentMatchNumber;
        renderTimer();
        renderControls();
        renderJudgeCards();
    }

    private ScheduleEntry findNextPreparedPending(Competition competition) {
        if (competition == null) {
            return null;
        }
        ScheduleEntry entry = competitionStore.findNextPending(competition);
        if (entry == null) {
            return null;
        }
        if (!competition.isSparring()) {
            return entry.name != null && !entry.name.trim().isEmpty() ? entry : null;
        }
        boolean redReady = entry.name != null && !entry.name.trim().isEmpty();
        boolean blueReady = entry.opponentName != null && !entry.opponentName.trim().isEmpty();
        return redReady && blueReady ? entry : null;
    }

    private void playPoomsaeScoreReceivedSound() {
        try {
            final int sampleRate = 22050;
            final int durationMs = 150;
            final int samples = sampleRate * durationMs / 1000;
            short[] pcm = new short[samples];
            double phase = 0.0;
            for (int i = 0; i < samples; i++) {
                double progress = i / (double) samples;
                double frequency = 1550.0 - 950.0 * progress;
                phase += 2.0 * Math.PI * frequency / sampleRate;
                double envelope = Math.pow(1.0 - progress, 1.8);
                pcm[i] = (short) Math.round(Math.sin(phase) * 0.30 * 32767.0 * envelope);
            }
            int minBuffer = AudioTrack.getMinBufferSize(sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int bufferSize = Math.max(samples * 2, Math.max(0, minBuffer));
            AudioTrack track = new AudioTrack(AudioManager.STREAM_MUSIC, sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize, AudioTrack.MODE_STATIC);
            activeWhooshTracks.add(track);
            track.write(pcm, 0, pcm.length);
            track.play();
            uiHandler.postDelayed(() -> {
                try {
                    track.stop();
                } catch (Exception ignored) {
                }
                try {
                    track.release();
                } catch (Exception ignored) {
                }
                activeWhooshTracks.remove(track);
            }, durationMs + 100L);
        } catch (Exception ignored) {
        }
    }

    private void hideScoreOverlay() {
        if (scoreOverlay != null) {
            scoreOverlay.setVisibility(View.GONE);
        }
    }

    private void showSparringNotice() {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("比赛类型")
                .setMessage("比赛类型在创建时确定，不能中途切换。\n\n如需竞技比赛，请返回首页创建或进入竞技比赛。")
                .setPositiveButton("知道了", null)
                .show();
    }

    private void showCreateCompetitionDialog() {
        hideKeyboard(getCurrentFocus());
        final Dialog dialog = new Dialog(this, android.R.style.Theme_Translucent_NoTitleBar);
        final String[] selectedType = {"poomsae"};

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(18), dp(14), dp(18), dp(14));
        outer.setBackground(roundedBackground(0xFF0B1728, 16, 1, 0xFF274566));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(text("创建比赛", 19, COLOR_TEXT, true));
        TextView subtitle = text("本场比赛的所有场次与竞赛记录都会归入该比赛", 10, COLOR_MUTED, false);
        LinearLayout.LayoutParams subtitleLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        subtitleLp.setMarginStart(dp(10));
        header.addView(subtitle, subtitleLp);
        TextView close = button("关闭", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                COLOR_TEXT, 9, 11, true);
        close.setOnClickListener(v -> dialog.dismiss());
        header.addView(close, new LinearLayout.LayoutParams(dp(64), dp(32)));
        outer.addView(header);

        final EditText nameField = createDialogEdit("请输入比赛名称");
        final EditText locationField = createDialogEdit("请输入比赛地点");
        final EditText dateField = createDialogEdit("yyyy-MM-dd");
        dateField.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        dateField.setText(todayDateString());

        LinearLayout typeGroup = new LinearLayout(this);
        typeGroup.setOrientation(LinearLayout.HORIZONTAL);
        typeGroup.setGravity(Gravity.CENTER_VERTICAL);
        final TextView typePoomsae = button("品势", COLOR_BLUE, COLOR_BLUE_PRESSED, COLOR_SURFACE_2,
                Color.WHITE, 9, 12, true);
        final TextView typeSparring = button("竞技", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_SURFACE_2,
                COLOR_RED, 9, 12, true);
        typeGroup.addView(typePoomsae, new LinearLayout.LayoutParams(0, dp(37), 1f));
        LinearLayout.LayoutParams typeSparringLp = new LinearLayout.LayoutParams(0, dp(37), 1f);
        typeSparringLp.setMarginStart(dp(5));
        typeGroup.addView(typeSparring, typeSparringLp);

        final Runnable refreshType = () -> {
            styleTypeChoice(typePoomsae, "poomsae".equals(selectedType[0]), COLOR_BLUE);
            styleTypeChoice(typeSparring, "sparring".equals(selectedType[0]), COLOR_RED);
        };
        typePoomsae.setOnClickListener(v -> {
            selectedType[0] = "poomsae";
            refreshType.run();
        });
        typeSparring.setOnClickListener(v -> {
            selectedType[0] = "sparring";
            refreshType.run();
        });
        refreshType.run();

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams row1Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row1Lp.topMargin = dp(12);
        outer.addView(row1, row1Lp);
        addDialogField(row1, "比赛名称 · 必填", nameField, 1.35f, 0);
        addDialogField(row1, "比赛类型 · 品势 / 竞技", typeGroup, 1.0f, 8);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams row2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row2Lp.topMargin = dp(8);
        outer.addView(row2, row2Lp);

        LinearLayout dateRow = new LinearLayout(this);
        dateRow.setOrientation(LinearLayout.HORIZONTAL);
        dateRow.setGravity(Gravity.CENTER_VERTICAL);
        dateRow.addView(dateField, new LinearLayout.LayoutParams(0, dp(37), 1f));
        TextView pickDate = button("选择", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                COLOR_TEXT, 8, 10, true);
        pickDate.setOnClickListener(v -> showCompetitionDatePicker(dateField));
        LinearLayout.LayoutParams pickLp = new LinearLayout.LayoutParams(dp(48), dp(37));
        pickLp.setMarginStart(dp(4));
        dateRow.addView(pickDate, pickLp);
        addDialogField(row2, "比赛日期 · 必填", dateRow, 1.0f, 0);
        addDialogField(row2, "比赛地点 · 必填", locationField, 1.35f, 8);

        TextView hint = text("比赛类型创建后不可修改；如需更换类型，请返回首页新建另一场比赛。",
                9, COLOR_MUTED, false);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = dp(8);
        outer.addView(hint, hintLp);

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        Space spacer = new Space(this);
        footer.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        TextView cancel = button("取消", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                COLOR_TEXT, 9, 12, true);
        cancel.setOnClickListener(v -> dialog.dismiss());
        footer.addView(cancel, new LinearLayout.LayoutParams(dp(80), dp(36)));

        TextView create = button("创建并进入比赛", COLOR_BLUE, COLOR_BLUE_PRESSED, COLOR_DISABLED,
                Color.WHITE, 9, 12, true);
        create.setBackground(stateBackground(COLOR_BLUE, COLOR_BLUE_PRESSED, COLOR_DISABLED,
                9, 0xFF55B4FF, 0xFF7BC5FF, COLOR_BORDER));
        create.setOnClickListener(v -> {
            String name = nameField.getText().toString().trim();
            String location = locationField.getText().toString().trim();
            String date = dateField.getText().toString().trim();
            if (name.isEmpty()) {
                nameField.requestFocus();
                Toast.makeText(this, "请输入比赛名称", Toast.LENGTH_SHORT).show();
                return;
            }
            if (!isValidCompetitionDate(date)) {
                dateField.requestFocus();
                Toast.makeText(this, "比赛日期格式应为 yyyy-MM-dd，例如 2026-12-15", Toast.LENGTH_SHORT).show();
                return;
            }
            if (location.isEmpty()) {
                locationField.requestFocus();
                Toast.makeText(this, "请输入比赛地点", Toast.LENGTH_SHORT).show();
                return;
            }
            Competition competition = competitionStore.addCompetition(name, selectedType[0], date, location);
            hideKeyboard(getCurrentFocus());
            dialog.dismiss();
            renderHome();
            enterCompetition(competition);
        });
        LinearLayout.LayoutParams createLp = new LinearLayout.LayoutParams(dp(126), dp(36));
        createLp.setMarginStart(dp(6));
        footer.addView(create, createLp);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footerLp.topMargin = dp(10);
        outer.addView(footer, footerLp);

        dialog.setContentView(outer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.88f);
            window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.CENTER);
        }
    }

    private EditText createDialogEdit(String hint) {
        EditText edit = new EditText(this);
        edit.setHint(hint);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        edit.setTextColor(COLOR_TEXT);
        edit.setHintTextColor(0xFF58708F);
        edit.setSingleLine(true);
        edit.setSelectAllOnFocus(true);
        edit.setIncludeFontPadding(false);
        edit.setPadding(dp(10), 0, dp(10), 0);
        edit.setBackground(fieldBackground());
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        return edit;
    }

    private void addDialogField(LinearLayout parent, String labelText, View field,
                                float weight, int startMarginDp) {
        LinearLayout wrapper = new LinearLayout(this);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        TextView label = text(labelText, 9, COLOR_MUTED, true);
        label.setIncludeFontPadding(false);
        wrapper.addView(label);
        LinearLayout.LayoutParams fieldLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(37));
        fieldLp.topMargin = dp(3);
        wrapper.addView(field, fieldLp);
        LinearLayout.LayoutParams wrapperLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        wrapperLp.setMarginStart(dp(startMarginDp));
        parent.addView(wrapper, wrapperLp);
    }

    private void styleTypeChoice(TextView button, boolean selected, int accentColor) {
        int pressed = accentColor == COLOR_RED ? COLOR_RED_DARK : COLOR_BLUE_PRESSED;
        int normal = selected ? accentColor : COLOR_SURFACE_2;
        int press = selected ? pressed : COLOR_SURFACE_3;
        int stroke = selected ? accentColor : COLOR_BORDER;
        button.setBackground(stateBackground(normal, press, COLOR_SURFACE_2,
                9, stroke, accentColor, COLOR_BORDER));
        button.setTextColor(selected ? Color.WHITE : accentColor);
        button.setSelected(selected);
    }

    private void showCompetitionDatePicker(EditText dateField) {
        Calendar calendar = Calendar.getInstance();
        long parsed = parseCompetitionDateMillis(dateField.getText().toString().trim());
        if (parsed > 0L) {
            calendar.setTimeInMillis(parsed);
        }
        DatePickerDialog picker = new DatePickerDialog(this,
                (view, year, month, dayOfMonth) -> dateField.setText(
                        String.format(Locale.US, "%04d-%02d-%02d", year, month + 1, dayOfMonth)),
                calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH),
                calendar.get(Calendar.DAY_OF_MONTH));
        picker.show();
        hideKeyboard(dateField);
    }

    private static String todayDateString() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date());
    }

    private static boolean isValidCompetitionDate(String value) {
        return parseCompetitionDateMillis(value) > 0L;
    }

    private static long parseCompetitionDateMillis(String value) {
        if (value == null || !value.matches("\\d{4}-\\d{2}-\\d{2}")) {
            return -1L;
        }
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        format.setLenient(false);
        ParsePosition position = new ParsePosition(0);
        Date date = format.parse(value, position);
        if (date == null || position.getIndex() != value.length()) {
            return -1L;
        }
        return date.getTime();
    }

    private void showMatchManagementDialog() {
        showMatchManagementDialog(-1L);
    }

    private void showMatchManagementDialog(long requestedCompetitionId) {
        hideKeyboard(getCurrentFocus());
        if (running) {
            pauseTimer();
        }
        final List<Competition> competitions = competitionStore.load();
        Competition selected = null;
        if (requestedCompetitionId > 0L) {
            for (Competition competition : competitions) {
                if (competition.id == requestedCompetitionId) {
                    selected = competition;
                    break;
                }
            }
        }
        if (selected == null && currentCompetition != null) {
            for (Competition competition : competitions) {
                if (competition.id == currentCompetition.id) {
                    selected = competition;
                    break;
                }
            }
        }
        if (selected == null && !competitions.isEmpty()) {
            selected = competitions.get(0);
        }

        final Dialog dialog = new Dialog(this, android.R.style.Theme_Translucent_NoTitleBar);
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(16), dp(12), dp(16), dp(12));
        outer.setBackground(roundedBackground(0xFF0B1728, 16, 1, 0xFF274566));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(text("场次管理", 19, COLOR_TEXT, true));
        TextView count = text(selected == null ? "暂无比赛" : "当前比赛共 " + totalRecords(selected) + " 场",
                11, COLOR_MUTED, false);
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        countLp.setMarginStart(dp(10));
        header.addView(count, countLp);
        TextView close = button("关闭", COLOR_SURFACE_2, COLOR_SURFACE_3, COLOR_DISABLED,
                COLOR_TEXT, 9, 11, true);
        close.setOnClickListener(v -> dialog.dismiss());
        header.addView(close, new LinearLayout.LayoutParams(dp(64), dp(32)));
        outer.addView(header);

        if (!competitions.isEmpty()) {
            LinearLayout selectorRow = new LinearLayout(this);
            selectorRow.setOrientation(LinearLayout.HORIZONTAL);
            selectorRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams selectorRowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(34));
            selectorRowLp.topMargin = dp(8);
            outer.addView(selectorRow, selectorRowLp);
            TextView selectorLabel = text("选择比赛", 10, COLOR_MUTED, true);
            selectorRow.addView(selectorLabel);
            HorizontalScrollView selectorScroll = new HorizontalScrollView(this);
            selectorScroll.setHorizontalScrollBarEnabled(false);
            selectorScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            LinearLayout chips = new LinearLayout(this);
            chips.setOrientation(LinearLayout.HORIZONTAL);
            chips.setGravity(Gravity.CENTER_VERTICAL);
            selectorScroll.addView(chips, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
            LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            scrollLp.setMarginStart(dp(8));
            selectorRow.addView(selectorScroll, scrollLp);

            for (int i = 0; i < competitions.size(); i++) {
                final Competition competition = competitions.get(i);
                boolean active = selected != null && competition.id == selected.id;
                String chipText = competition.typeLabel() + " · " + competition.name
                        + "  (" + totalRecords(competition) + ")";
                TextView chip = button(chipText,
                        active ? COLOR_BLUE : COLOR_SURFACE_2,
                        active ? COLOR_BLUE_PRESSED : COLOR_SURFACE_3,
                        COLOR_SURFACE_2,
                        active ? Color.WHITE : COLOR_MUTED, 9, 10, true);
                chip.setSingleLine(true);
                chip.setPadding(dp(12), 0, dp(12), 0);
                chip.setOnClickListener(v -> {
                    dialog.dismiss();
                    showMatchManagementDialog(competition.id);
                });
                LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(30));
                if (i > 0) {
                    chipLp.setMarginStart(dp(5));
                }
                chips.addView(chip, chipLp);
            }
        }

        if (selected == null) {
            TextView empty = text("暂无比赛\n请先返回首页创建一场比赛，比赛记录会自动归入对应比赛。",
                    14, COLOR_MUTED, false);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(dp(5), 1f);
            LinearLayout.LayoutParams emptyLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            outer.addView(empty, emptyLp);
        } else {
            final Competition historyCompetition = selected;
            int pendingMatchCount = 0;
            for (ScheduleEntry entry : historyCompetition.schedule) {
                if (!competitionStore.isCompleted(historyCompetition, entry.matchNumber)) {
                    pendingMatchCount++;
                }
            }
            LinearLayout summary = new LinearLayout(this);
            summary.setOrientation(LinearLayout.HORIZONTAL);
            summary.setGravity(Gravity.CENTER_VERTICAL);
            summary.setPadding(dp(11), dp(8), dp(10), dp(8));
            summary.setBackground(roundedBackground(0xFF102035, 12, 1, 0xFF223D5C));
            LinearLayout.LayoutParams summaryLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(62));
            summaryLp.topMargin = dp(8);
            outer.addView(summary, summaryLp);

            TextView typeBadge = text(historyCompetition.typeLabel(), 10,
                    historyCompetition.isSparring() ? 0xFFFFA1AC : 0xFF9CD7FF, true);
            typeBadge.setGravity(Gravity.CENTER);
            typeBadge.setBackground(roundedBackground(historyCompetition.isSparring()
                    ? 0xFF421C28 : 0xFF123A64, 9, 1,
                    historyCompetition.isSparring() ? 0xFF8A3C4D : 0xFF2A75BC));
            summary.addView(typeBadge, new LinearLayout.LayoutParams(dp(42), dp(34)));

            LinearLayout summaryText = new LinearLayout(this);
            summaryText.setOrientation(LinearLayout.VERTICAL);
            summaryText.setPadding(dp(9), 0, dp(8), 0);
            LinearLayout.LayoutParams summaryTextLp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            summary.addView(summaryText, summaryTextLp);
            TextView name = text(historyCompetition.name, 14, COLOR_TEXT, true);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            summaryText.addView(name);
            String location = historyCompetition.location == null || historyCompetition.location.isEmpty()
                    ? "未填写地点" : historyCompetition.location;
            TextView meta = text(historyCompetition.date + "  ·  " + location, 9, COLOR_MUTED, false);
            meta.setSingleLine(true);
            meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
            summaryText.addView(meta);
            summaryText.addView(text("已记录 " + totalRecords(historyCompetition)
                    + " 场  ·  名单已排 " + historyCompetition.schedule.size()
                    + " 场  ·  待比赛 " + pendingMatchCount + " 场", 9, COLOR_GOLD, true));

            TextView enter = button("进入比赛", COLOR_BLUE, COLOR_BLUE_PRESSED, COLOR_DISABLED,
                    Color.WHITE, 9, 11, true);
            enter.setBackground(stateBackground(COLOR_BLUE, COLOR_BLUE_PRESSED, COLOR_DISABLED,
                    9, 0xFF55B4FF, 0xFF7BC5FF, COLOR_BORDER));
            enter.setOnClickListener(v -> {
                dialog.dismiss();
                enterCompetition(historyCompetition);
            });
            summary.addView(enter, new LinearLayout.LayoutParams(dp(78), dp(34)));

            LinearLayout managementActions = new LinearLayout(this);
            managementActions.setOrientation(LinearLayout.HORIZONTAL);
            managementActions.setGravity(Gravity.CENTER_VERTICAL);
            addHistoryAction(managementActions, "导入Excel", false, 0, v -> {
                dialog.dismiss();
                startRosterImport(historyCompetition.id);
            });
            addHistoryAction(managementActions, "导出模板", false, 5, v -> {
                dialog.dismiss();
                startTemplateExport(historyCompetition.id);
            });
            addHistoryAction(managementActions, "＋空白场次", false, 5, v -> {
                Competition updated = competitionStore.addOnSiteMatch(historyCompetition.id);
                if (updated == null) {
                    Toast.makeText(this, "添加空白场次失败", Toast.LENGTH_SHORT).show();
                    return;
                }
                int addedNumber = updated.nextMatchNumber - 1;
                if (currentCompetition != null && currentCompetition.id == historyCompetition.id) {
                    currentCompetition = updated;
                }
                renderHome();
                renderControls();
                dialog.dismiss();
                showMatchManagementDialog(historyCompetition.id);
                Toast.makeText(this, "已添加空白场次 " + formatMatchNumber(addedNumber)
                        + "，姓名、单位、项目为空", Toast.LENGTH_LONG).show();
            });
            addHistoryAction(managementActions, "导出成绩", false, 5, v -> {
                if (!hasRecords(historyCompetition)) {
                    Toast.makeText(this, "该比赛暂无已保存成绩", Toast.LENGTH_SHORT).show();
                    return;
                }
                dialog.dismiss();
                startResultsExport(historyCompetition.id);
            });
            TextView clear = addHistoryAction(managementActions, "清空成绩", true, 5,
                    v -> confirmClearCompetitionRecords(historyCompetition, dialog));
            clear.setEnabled(hasRecords(historyCompetition));
            clear.setAlpha(hasRecords(historyCompetition) ? 1f : 0.45f);
            addHistoryAction(managementActions, "删除比赛", true, 5,
                    v -> confirmDeleteCompetition(historyCompetition, dialog));
            LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(32));
            actionsLp.topMargin = dp(6);
            outer.addView(managementActions, actionsLp);

            View divider = new View(this);
            divider.setBackgroundColor(0xFF1E3551);
            LinearLayout.LayoutParams dividerLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
            dividerLp.topMargin = dp(8);
            dividerLp.bottomMargin = dp(7);
            outer.addView(divider, dividerLp);

            ScrollView scroll = new ScrollView(this);
            scroll.setFillViewport(true);
            scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
            LinearLayout list = new LinearLayout(this);
            list.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            listLp.bottomMargin = dp(7);
            scroll.addView(list, listLp);
            outer.addView(scroll, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            List<ScheduleEntry> items = rosterDisplayItems(historyCompetition);
            if (items.isEmpty()) {
                String emptyText = historyCompetition.isSparring()
                        ? "暂无竞技对阵\n点击“导入Excel”或“＋空白场次”创建第一场对阵。"
                        : "暂无场次\n点击“导入Excel”或“＋空白场次”创建第一场比赛。";
                TextView empty = text(emptyText, 13, COLOR_MUTED, false);
                empty.setGravity(Gravity.CENTER);
                empty.setLineSpacing(dp(5), 1f);
                list.addView(empty, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(150)));
            } else {
                for (final ScheduleEntry entry : items) {
                    ContestRecord record = competitionStore.findRecord(historyCompetition, entry.matchNumber);
                    SparringMatchRecord sparringRecord = competitionStore.findSparringRecord(
                            historyCompetition, entry.matchNumber);
                    View rowView;
                    if (historyCompetition.isSparring()) {
                        rowView = sparringRecord != null
                                ? buildSparringRecordCard(historyCompetition, sparringRecord, dialog)
                                : buildScheduleRow(historyCompetition, entry, null, dialog);
                    } else {
                        rowView = record != null
                                ? buildRecordCard(historyCompetition, record, dialog)
                                : buildScheduleRow(historyCompetition, entry, null, dialog);
                    }
                    rowView.setClickable(true);
                    rowView.setFocusable(true);
                    rowView.setOnClickListener(v -> {
                        dialog.dismiss();
                        boolean currentSparring = historyCompetition.isSparring()
                                && currentCompetition != null
                                && currentCompetition.id == historyCompetition.id
                                && sparringPage != null && sparringPage.getVisibility() == View.VISIBLE
                                && sparringController != null
                                && sparringController.getCurrentMatchNumber() == entry.matchNumber;
                        boolean currentPoomsae = !historyCompetition.isSparring()
                                && currentCompetition != null
                                && currentCompetition.id == historyCompetition.id
                                && deskPage != null && deskPage.getVisibility() == View.VISIBLE
                                && currentMatchNumber == entry.matchNumber;
                        if (!currentSparring && !currentPoomsae) {
                            enterCompetitionAt(historyCompetition, entry.matchNumber);
                        }
                    });
                    LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rowLp.bottomMargin = dp(7);
                    list.addView(rowView, rowLp);
                }
            }
        }

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        TextView hint = text(selected == null ? "赛事首页可创建比赛"
                : "场次按编号顺序进行；需要加赛或跳场请在此导入、添加空白场次或点击场次", 9, COLOR_MUTED, false);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        footer.addView(hint, hintLp);
        TextView done = button("完成", COLOR_BLUE, COLOR_BLUE_PRESSED, COLOR_DISABLED,
                Color.WHITE, 9, 12, true);
        done.setOnClickListener(v -> dialog.dismiss());
        footer.addView(done, new LinearLayout.LayoutParams(dp(86), dp(34)));
        outer.addView(footer);

        dialog.setContentView(outer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int width = (int) (getResources().getDisplayMetrics().widthPixels * 0.92f);
            int height = (int) (getResources().getDisplayMetrics().heightPixels * 0.88f);
            window.setLayout(width, height);
            window.setGravity(Gravity.CENTER);
        }
    }

    private List<ScheduleEntry> rosterDisplayItems(Competition competition) {
        List<ScheduleEntry> items = competitionStore.scheduleSorted(competition);
        for (ContestRecord record : competition.records) {
            if (competitionStore.findScheduleEntry(competition, record.matchNumber) == null) {
                items.add(new ScheduleEntry(record.id, record.matchNumber, record.name, record.unit,
                        record.event, "onsite"));
            }
        }
        for (SparringMatchRecord record : competition.sparringRecords) {
            if (competitionStore.findScheduleEntry(competition, record.matchNumber) == null) {
                items.add(new ScheduleEntry(record.id, record.matchNumber, record.redName, record.redUnit,
                        record.blueName, record.blueUnit, record.weightClass, record.stage, "", "onsite"));
            }
        }
        java.util.Collections.sort(items, (left, right) -> Integer.compare(left.matchNumber, right.matchNumber));
        return items;
    }

    private int completedScheduleCount(Competition competition, List<ScheduleEntry> items) {
        int completed = 0;
        for (ScheduleEntry entry : items) {
            if (competitionStore.isCompleted(competition, entry.matchNumber)) {
                completed++;
            }
        }
        return completed;
    }

    private LinearLayout buildScheduleRow(Competition competition, ScheduleEntry entry,
                                          ContestRecord record, Dialog parentDialog) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(10), dp(8), dp(9), dp(8));
        card.setBackground(roundedBackground(record != null ? 0xFF102A40 : 0xFF102035,
                11, 1, record != null ? 0xFF247FD0 : 0xFF223D5C));

        TextView number = text("场次\n" + formatMatchNumber(entry.matchNumber), 10, COLOR_TEXT, true);
        number.setGravity(Gravity.CENTER);
        number.setLineSpacing(dp(1), 1f);
        number.setBackground(roundedBackground(record != null ? 0xFF123B64 : 0xFF172C47,
                9, 1, record != null ? 0xFF2D8CDF : 0xFF2B496C));
        card.addView(number, new LinearLayout.LayoutParams(dp(58), dp(40)));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(10), 0, dp(8), 0);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        card.addView(info, infoLp);
        boolean sparring = competition.isSparring();
        String title;
        String metaText;
        if (sparring) {
            String red = entry.name.isEmpty() ? "红方待定" : entry.name;
            String blue = entry.opponentName.isEmpty() ? "青方待定" : entry.opponentName;
            title = red + "  VS  " + blue;
            String weight = entry.weightClass.isEmpty()
                    ? competition.sparringSettings.weightClass : entry.weightClass;
            String stage = entry.stage.isEmpty()
                    ? competition.sparringSettings.stage : entry.stage;
            String prefix = waitNonEmpty(" · ", weight, stage);
            String redUnit = entry.unit.isEmpty() ? "未填单位" : entry.unit;
            String blueUnit = entry.opponentUnit.isEmpty() ? "未填单位" : entry.opponentUnit;
            metaText = (prefix.isEmpty() ? "" : prefix + "  ·  ")
                    + "红方 " + redUnit + " / 青方 " + blueUnit;
        } else {
            title = entry.name.isEmpty()
                    ? (entry.isOnSite() ? "现场空白场次" : "未填写姓名") : entry.name;
            String unit = entry.unit.isEmpty() ? "未填写单位" : entry.unit;
            String event = entry.event.isEmpty() ? "未填写项目" : entry.event;
            metaText = unit + "  ·  " + event;
        }
        TextView name = text(title, 13, COLOR_TEXT, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(name);
        TextView meta = text(metaText, 9, COLOR_MUTED, false);
        meta.setSingleLine(true);
        meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(meta);
        String stateText;
        int stateColor;
        if (record != null) {
            stateText = "已完成  ·  最终 " + formatTwoDecimals(record.finalScore)
                    + "  ·  用时 " + formatElapsed(record.elapsedMs);
            stateColor = COLOR_GREEN;
        } else if (entry.isOnSite()) {
            stateText = sparring ? "现场加场  ·  待比赛" : "现场加场  ·  待比赛";
            stateColor = COLOR_GOLD;
        } else {
            stateText = sparring ? "导入对阵  ·  待比赛" : "导入名单  ·  待比赛";
            stateColor = COLOR_BLUE;
        }
        info.addView(text(stateText, 9, stateColor, true));

        if (record == null) {
            int activeMatchNumber = sparring && sparringController != null
                    && currentCompetition != null && currentCompetition.id == competition.id
                    ? sparringController.getCurrentMatchNumber() : currentMatchNumber;
            boolean isCurrent = currentCompetition != null && currentCompetition.id == competition.id
                    && activeMatchNumber == entry.matchNumber;
            if (isCurrent) {
                TextView current = text("当前", 9, COLOR_GREEN, true);
                current.setGravity(Gravity.CENTER);
                current.setBackground(roundedBackground(0xFF113B32, 8, 1, 0xFF236C59));
                card.addView(current, new LinearLayout.LayoutParams(dp(44), dp(28)));
            } else {
                TextView remove = button("移除", 0xFF341923, 0xFF4A202D, COLOR_DISABLED,
                        0xFFFF8490, 8, 9, true);
                remove.setBackground(stateBackground(0xFF341923, 0xFF4A202D, COLOR_DISABLED,
                        8, 0xFF6B2D3B, 0xFFA03A4F, COLOR_BORDER));
                remove.setOnClickListener(v -> confirmDeletePendingSchedule(competition.id, entry, parentDialog));
                card.addView(remove, new LinearLayout.LayoutParams(dp(46), dp(28)));
            }
        }
        return card;
    }

    private void confirmDeletePendingSchedule(long competitionId, ScheduleEntry entry, Dialog parentDialog) {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("移除待赛场次")
                .setMessage("确定从名单中移除场次 " + formatMatchNumber(entry.matchNumber)
                        + (entry.name.isEmpty() ? "" : " · " + entry.name) + " 吗？")
                .setNegativeButton("取消", null)
                .setPositiveButton("移除", (dialog, which) -> {
                    competitionStore.deletePendingSchedule(competitionId, entry.matchNumber);
                    parentDialog.dismiss();
                    renderHome();
                    showMatchManagementDialog(competitionId);
                })
                .show();
    }

    private TextView addHistoryAction(LinearLayout row, String label, boolean danger,
                                      int startMarginDp, View.OnClickListener listener) {
        int normal = danger ? 0xFF341923 : COLOR_SURFACE_2;
        int pressed = danger ? 0xFF4A202D : COLOR_SURFACE_3;
        int textColor = danger ? 0xFFFF8490 : COLOR_TEXT;
        int stroke = danger ? 0xFF6B2D3B : COLOR_BORDER;
        TextView action = button(label, normal, pressed, COLOR_DISABLED, textColor, 8, 10, true);
        action.setBackground(stateBackground(normal, pressed, COLOR_DISABLED,
                8, stroke, danger ? 0xFFA03A4F : 0xFF365B86, COLOR_BORDER));
        action.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(32), 1f);
        lp.setMarginStart(dp(startMarginDp));
        row.addView(action, lp);
        return action;
    }

    private View buildSparringRecordCard(Competition competition, SparringMatchRecord record,
                                         Dialog parentDialog) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(9), dp(12), dp(9));
        card.setBackground(roundedBackground(0xFF102035, 12, 1, 0xFF223D5C));

        LinearLayout first = new LinearLayout(this);
        first.setOrientation(LinearLayout.HORIZONTAL);
        first.setGravity(Gravity.CENTER_VERTICAL);
        String date = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                .format(new Date(record.createdAt));
        first.addView(text("场次 " + formatMatchNumber(record.matchNumber) + "  ·  " + date,
                10, COLOR_MUTED, true));
        Space spacer = new Space(this);
        first.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        first.addView(text(record.redScore + " : " + record.blueScore, 18, COLOR_GOLD, true));
        TextView delete = button("删除", 0xFF341923, 0xFF4A202D, COLOR_DISABLED,
                0xFFFF8490, 8, 9, true);
        delete.setBackground(stateBackground(0xFF341923, 0xFF4A202D, COLOR_DISABLED,
                8, 0xFF6B2D3B, 0xFFA03A4F, COLOR_BORDER));
        delete.setOnClickListener(v -> confirmDeleteSparringRecord(competition, record, parentDialog));
        LinearLayout.LayoutParams deleteLp = new LinearLayout.LayoutParams(dp(44), dp(25));
        deleteLp.setMarginStart(dp(8));
        first.addView(delete, deleteLp);
        card.addView(first);

        String redName = record.redName.isEmpty() ? "红方待定" : record.redName;
        String blueName = record.blueName.isEmpty() ? "青方待定" : record.blueName;
        TextView matchup = text("红方 " + redName + "  VS  青方 " + blueName, 14, COLOR_TEXT, true);
        LinearLayout.LayoutParams matchupLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        matchupLp.topMargin = dp(5);
        card.addView(matchup, matchupLp);

        String weightStage = waitNonEmpty(" · ", record.weightClass, record.stage);
        String winner = "red".equals(record.winnerSide) ? "红方胜" : "青方胜";
        StringBuilder meta = new StringBuilder();
        if (!weightStage.isEmpty()) meta.append(weightStage).append("  ·  ");
        meta.append("ROUND ").append(record.finalRound).append(" / ").append(record.settings.totalRounds)
                .append("  ·  ").append(winner).append("  ·  ").append(sparringEndReasonLabel(record.endReason));
        card.addView(text(meta.toString(), 10, COLOR_MUTED, false));

        TextView breakdown = text("红方  犯规 " + record.redFouls + "/" + record.settings.foulLimit
                        + "  +1×" + record.redPlus1 + "  +2×" + record.redPlus2 + "  +4×" + record.redPlus4
                        + "    青方  犯规 " + record.blueFouls + "/" + record.settings.foulLimit
                        + "  +1×" + record.bluePlus1 + "  +2×" + record.bluePlus2 + "  +4×" + record.bluePlus4,
                9, 0xFFB7CBE3, true);
        LinearLayout.LayoutParams breakdownLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        breakdownLp.topMargin = dp(6);
        card.addView(breakdown, breakdownLp);

        if (!record.rounds.isEmpty()) {
            StringBuilder rounds = new StringBuilder();
            for (SparringRoundRecord round : record.rounds) {
                if (rounds.length() > 0) rounds.append("  ");
                rounds.append("R").append(round.roundNumber).append(" ")
                        .append(round.redScore).append(":").append(round.blueScore);
            }
            TextView details = text("各回合小分  " + rounds, 9, COLOR_MUTED, false);
            LinearLayout.LayoutParams detailsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            detailsLp.topMargin = dp(4);
            card.addView(details, detailsLp);
        }
        return card;
    }

    private void confirmDeleteSparringRecord(Competition competition, SparringMatchRecord record,
                                             Dialog parentDialog) {
        String redName = record.redName.isEmpty() ? "红方待定" : record.redName;
        String blueName = record.blueName.isEmpty() ? "青方待定" : record.blueName;
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("删除竞技成绩")
                .setMessage("确定删除场次 " + formatMatchNumber(record.matchNumber) + "（红方 " + redName
                        + " VS 青方 " + blueName + "）的成绩吗？删除后该场次回到待比赛状态。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> {
                    competitionStore.deleteRecord(competition.id, record.id);
                    if (currentCompetition != null && currentCompetition.id == competition.id) {
                        currentCompetition = competitionStore.findById(competition.id);
                    }
                    parentDialog.dismiss();
                    renderHome();
                    showMatchManagementDialog(competition.id);
                })
                .show();
    }

    private static String sparringEndReasonLabel(String reason) {
        if ("foul_limit".equals(reason)) return "犯规达到上限";
        if ("advantage".equals(reason)) return "优势判定";
        if ("manual".equals(reason)) return "终止比赛判定";
        return "回合结束判定";
    }

    private static String waitNonEmpty(String delimiter, String first, String second) {
        String a = first == null ? "" : first.trim();
        String b = second == null ? "" : second.trim();
        if (a.isEmpty()) return b;
        if (b.isEmpty()) return a;
        return a + delimiter + b;
    }

    private View buildRecordCard(Competition competition, ContestRecord record, Dialog parentDialog) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(9), dp(12), dp(9));
        card.setBackground(roundedBackground(0xFF102035, 12, 1, 0xFF223D5C));

        LinearLayout first = new LinearLayout(this);
        first.setOrientation(LinearLayout.HORIZONTAL);
        first.setGravity(Gravity.CENTER_VERTICAL);
        String date = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                .format(new Date(record.createdAt));
        TextView number = text("场次 " + formatMatchNumber(record.matchNumber) + "  ·  " + date,
                10, COLOR_MUTED, true);
        first.addView(number);
        Space spacer = new Space(this);
        first.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        String judgesText = record.judges.isEmpty()
                ? "未完成评分" : "最终 " + formatTwoDecimals(record.finalScore);
        TextView finalScore = text(judgesText, record.judges.isEmpty() ? 10 : 17,
                record.judges.isEmpty() ? COLOR_MUTED : COLOR_GOLD, true);
        finalScore.setFontFeatureSettings("tnum");
        first.addView(finalScore);
        TextView delete = button("删除", 0xFF341923, 0xFF4A202D, COLOR_DISABLED,
                0xFFFF8490, 8, 9, true);
        delete.setBackground(stateBackground(0xFF341923, 0xFF4A202D, COLOR_DISABLED,
                8, 0xFF6B2D3B, 0xFFA03A4F, COLOR_BORDER));
        delete.setOnClickListener(v -> confirmDeleteRecord(competition, record, parentDialog));
        LinearLayout.LayoutParams deleteLp = new LinearLayout.LayoutParams(dp(44), dp(25));
        deleteLp.setMarginStart(dp(8));
        first.addView(delete, deleteLp);
        card.addView(first);

        String name = record.name.isEmpty() ? "未填写姓名" : record.name;
        String unit = record.unit.isEmpty() ? "未填写单位" : record.unit;
        TextView contestant = text(name + "  ·  " + unit, 15, COLOR_TEXT, true);
        LinearLayout.LayoutParams contestantLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        contestantLp.topMargin = dp(4);
        card.addView(contestant, contestantLp);

        String event = record.event.isEmpty() ? "未填写项目" : record.event;
        card.addView(text("竞赛项目  " + event, 11, COLOR_MUTED, false));

        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams statsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statsLp.topMargin = dp(7);
        card.addView(stats, statsLp);
        stats.addView(text("用时 " + formatElapsed(record.elapsedMs) + " / "
                + formatCountdown(record.durationMs), 10, COLOR_MUTED, true));
        Space statsSpacer = new Space(this);
        stats.addView(statsSpacer, new LinearLayout.LayoutParams(0, 1, 1f));
        stats.addView(text("标准度 " + formatTwoDecimals(record.averageStandard), 11, COLOR_BLUE, true));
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

    private void confirmDeleteRecord(Competition competition, ContestRecord record, Dialog parentDialog) {
        String contestant = record.name == null || record.name.isEmpty() ? "未填写姓名" : record.name;
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("删除单场成绩")
                .setMessage("确定删除“场次 " + formatMatchNumber(record.matchNumber) + " · "
                        + contestant + "”的成绩吗？该场次将回到名单中的待比赛状态。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> {
                    competitionStore.deleteRecord(competition.id, record.id);
                    if (currentCompetition != null && currentCompetition.id == competition.id) {
                        currentCompetition = competitionStore.findById(competition.id);
                    }
                    parentDialog.dismiss();
                    renderHome();
                    showMatchManagementDialog(competition.id);
                })
                .show();
    }

    private void confirmClearCompetitionRecords(Competition competition, Dialog parentDialog) {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("清空本场成绩")
                .setMessage("将删除“" + competition.name + "”中的全部 " + totalRecords(competition)
                        + " 场已保存成绩，比赛、名单和场次编号进度会保留。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空", (dialog, which) -> {
                    competitionStore.clearRecords(competition.id);
                    if (currentCompetition != null && currentCompetition.id == competition.id) {
                        currentCompetition = competitionStore.findById(competition.id);
                    }
                    parentDialog.dismiss();
                    renderHome();
                    showMatchManagementDialog(competition.id);
                })
                .show();
    }

    private void confirmDeleteCompetition(Competition competition, Dialog parentDialog) {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("删除比赛")
                .setMessage("将永久删除比赛“" + competition.name + "”及其全部 "
                        + totalRecords(competition) + " 场已保存成绩和 "
                        + competition.schedule.size() + " 个名单场次，无法恢复。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除比赛", (dialog, which) -> {
                    boolean wasHome = currentCompetition == null;
                    boolean deletedLoaded = loadedCompetitionId == competition.id;
                    competitionStore.deleteCompetition(competition.id);
                    if (deletedLoaded) {
                        if (running) {
                            pauseTimer();
                        }
                        loadedCompetitionId = -1L;
                        currentCompetition = null;
                        currentMatchNumber = 1;
                        if (server != null) {
                            server.updateContestant("", "", "");
                            server.resetRound(1);
                            server.setMode("idle");
                        }
                    }
                    parentDialog.dismiss();
                    if (deletedLoaded && !wasHome) {
                        showHomeScreen();
                    } else {
                        renderHome();
                        if (wasHome) {
                            List<Competition> remaining = competitionStore.load();
                            if (!remaining.isEmpty()) {
                                showMatchManagementDialog(remaining.get(0).id);
                            }
                        }
                    }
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
