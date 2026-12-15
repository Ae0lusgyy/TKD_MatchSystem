package com.tkd.arena;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import com.tkd.arena.core.HostHttpServer;
import com.tkd.arena.core.HostHttpServer.SparringConfig;
import com.tkd.arena.core.HostHttpServer.SparringRoundView;
import com.tkd.arena.core.HostHttpServer.SparringSnapshot;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Native host controller for the sparring (kyorugi) desk, round clock and winner flow. */
final class SparringHostController {
    interface Callbacks {
        void onGoHome();
        void onOpenManagement(Competition competition);
    }

    private static final int WHITE = 0xFFFFFFFF;
    private static final int WHITE_SOFT = 0xCCFFFFFF;
    private static final int WHITE_MUTED = 0x99FFFFFF;
    private static final int GOLD = 0xFFFFD166;
    private static final int RED = 0xFFB51E35;
    private static final int RED_DARK = 0xFF721322;
    private static final int BLUE = 0xFF0F68BF;
    private static final int BLUE_DARK = 0xFF083E78;
    private static final int PANEL_DARK = 0x99081220;

    private final Activity activity;
    private final CompetitionStore store;
    private final Callbacks callbacks;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private HostHttpServer server;
    private FrameLayout page;
    private FrameLayout restOverlay;
    private FrameLayout winnerOverlay;
    private LinearLayout content;
    private TextView tvIp;
    private TextView tvCount;
    private TextView tvWeightStage;
    private TextView tvMatchNo;
    private TextView tvRound;
    private TextView tvTimer;
    private TextView tvPhaseHint;
    private TextView tvRedName;
    private TextView tvRedUnit;
    private TextView tvRedScore;
    private TextView tvRedFouls;
    private TextView tvRedP1;
    private TextView tvRedP2;
    private TextView tvRedP4;
    private TextView tvBlueName;
    private TextView tvBlueUnit;
    private TextView tvBlueScore;
    private TextView tvBlueFouls;
    private TextView tvBlueP1;
    private TextView tvBlueP2;
    private TextView tvBlueP4;
    private TextView btnStartPause;
    private TextView btnReset;
    private TextView btnEndMatch;
    private TextView btnRedFoul;
    private TextView btnBlueFoul;
    private TextView tvRestWeight;
    private TextView tvRestNext;
    private TextView tvRestCount;
    private TextView tvWinMeta;
    private TextView tvWinName;
    private TextView tvWinUnit;
    private TextView tvWinLabel;
    private TextView tvWinHint;

    private Competition competition;
    private SparringSettings settings = new SparringSettings();
    private SparringSnapshot snapshot;
    private int currentMatchNumber = 1;
    private String phase = "ready";
    private int currentRound = 1;
    private int totalRounds = 3;
    private long remainingMs = 120_000L;
    private long roundDurationMs = 120_000L;
    private long restDurationMs = 60_000L;
    private long lastTickRealtime;
    private boolean running;
    private boolean visible;
    private boolean destroyed;
    private boolean restTenSecondHornPlayed;
    private int restCountdownStage;
    private boolean finishingMatch;
    private boolean settingsChanging;
    private boolean reopenedCompletedRecord;
    private ToneGenerator toneGenerator;
    private Toast transientToast;
    private final List<AudioTrack> activeSynthTracks = new ArrayList<>();
    private int onlineRefereeCount;
    private String hostAddress = "";

    private final Runnable clockTicker = new Runnable() {
        @Override
        public void run() {
            if (destroyed || !visible) {
                return;
            }
            if (running) {
                long now = SystemClock.elapsedRealtime();
                long elapsed = Math.max(0L, now - lastTickRealtime);
                lastTickRealtime = now;
                remainingMs = Math.max(0L, remainingMs - elapsed);
                if (server != null) {
                    server.updateSparringClock("running", currentRound, remainingMs);
                }
                if (remainingMs <= 0L) {
                    running = false;
                    handler.removeCallbacks(this);
                    handleRoundTimeEnd();
                    return;
                }
                render();
                handler.postDelayed(this, 50L);
            } else if ("rest".equals(phase)) {
                long now = SystemClock.elapsedRealtime();
                long elapsed = Math.max(0L, now - lastTickRealtime);
                lastTickRealtime = now;
                remainingMs = Math.max(0L, remainingMs - elapsed);
                if (server != null) {
                    server.updateSparringClock("rest", currentRound, remainingMs);
                }
                if (!restTenSecondHornPlayed && remainingMs <= 10_000L) {
                    restTenSecondHornPlayed = true;
                    playTone(ToneGenerator.TONE_SUP_ERROR, 700);
                }
                if (restCountdownStage == 0 && remainingMs <= 3_000L) {
                    restCountdownStage = 1;
                    playTone(ToneGenerator.TONE_PROP_BEEP, 160);
                } else if (restCountdownStage == 1 && remainingMs <= 2_000L) {
                    restCountdownStage = 2;
                    playTone(ToneGenerator.TONE_PROP_BEEP, 160);
                } else if (restCountdownStage == 2 && remainingMs <= 1_000L) {
                    restCountdownStage = 3;
                    playTone(ToneGenerator.TONE_SUP_ERROR, 900);
                }
                if (remainingMs <= 0L) {
                    handler.removeCallbacks(this);
                    handleRestEnd();
                    return;
                }
                render();
                handler.postDelayed(this, 50L);
            }
        }
    };

    SparringHostController(Activity activity, CompetitionStore store, Callbacks callbacks) {
        this.activity = activity;
        this.store = store;
        this.callbacks = callbacks;
        this.page = buildPage();
    }

    View getPage() {
        return page;
    }

    void setServer(HostHttpServer server) {
        this.server = server;
    }

    void setVisible(boolean visible) {
        this.visible = visible;
        if (!visible) {
            if (running) {
                pauseClock(true);
            }
            handler.removeCallbacks(clockTicker);
        }
    }

    boolean isVisible() {
        return visible;
    }

    boolean hasOpenCompetition() {
        return competition != null;
    }

    int getCurrentMatchNumber() {
        return currentMatchNumber;
    }

    void destroy() {
        destroyed = true;
        running = false;
        visible = false;
        handler.removeCallbacksAndMessages(null);
        for (AudioTrack track : activeSynthTracks) {
            try {
                track.stop();
            } catch (Exception ignored) {
            }
            try {
                track.release();
            } catch (Exception ignored) {
            }
        }
        activeSynthTracks.clear();
        if (toneGenerator != null) {
            try {
                toneGenerator.release();
            } catch (Exception ignored) {
            }
            toneGenerator = null;
        }
    }

    void updateHostAddress(String value, int color) {
        hostAddress = value == null ? "" : value;
        if (tvIp != null) {
            tvIp.setText(value == null || value.isEmpty() ? "正在启动服务…" : value);
            tvIp.setTextColor(color == 0 ? WHITE : color);
        }
    }

    void updateLegacyPresence(int connected, String mode) {
        if (tvCount == null) {
            return;
        }
        if (!"sparring".equals(mode)) {
            onlineRefereeCount = 0;
            tvCount.setText("裁判 0/3");
        }
    }

    void onServerChanged(SparringSnapshot next) {
        if (destroyed || next == null) {
            return;
        }
        SparringSnapshot previous = snapshot;
        snapshot = next;
        if (previous != null && previous.matchNumber == next.matchNumber
                && previous.currentRound == next.currentRound) {
            if (next.redPlus4 > previous.redPlus4 || next.bluePlus4 > previous.bluePlus4) {
                playScoreSound(4);
            } else if (next.redPlus2 > previous.redPlus2 || next.bluePlus2 > previous.bluePlus2) {
                playScoreSound(2);
            } else if (next.redPlus1 > previous.redPlus1 || next.bluePlus1 > previous.bluePlus1) {
                playScoreSound(1);
            }
        }
        onlineRefereeCount = next.refereeCount;
        totalRounds = next.totalRounds;
        if ("ended".equals(next.phase) && !finishingMatch && !"ended".equals(phase)) {
            running = false;
            handler.removeCallbacks(clockTicker);
            phase = "ended";
            remainingMs = 0L;
            currentRound = next.currentRound;
            saveAndShowWinner(next);
            return;
        }
        if (!running && !"rest".equals(phase)) {
            phase = next.phase;
            currentRound = next.currentRound;
            remainingMs = next.remainingMs;
            roundDurationMs = next.roundDurationMs;
            restDurationMs = next.restDurationMs;
        }
        render();
    }

    private FrameLayout buildPage() {
        FrameLayout root = new FrameLayout(activity);
        LinearLayout background = new LinearLayout(activity);
        background.setOrientation(LinearLayout.HORIZONTAL);
        View leftBg = new View(activity);
        leftBg.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFFA51D34, 0xFF6F1322, 0xFF3B0E1A}));
        background.addView(leftBg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        View rightBg = new View(activity);
        rightBg.setBackground(new GradientDrawable(GradientDrawable.Orientation.TR_BL,
                new int[]{0xFF126FC9, 0xFF0A4C90, 0xFF062A54}));
        background.addView(rightBg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        root.addView(background, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(8), dp(6), dp(8), dp(8));
        root.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        content.addView(buildTopBar(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38)));

        tvWeightStage = text("公斤级 · 阶段", 16, WHITE, true);
        tvWeightStage.setGravity(Gravity.CENTER);
        tvWeightStage.setSingleLine(true);
        tvWeightStage.setLetterSpacing(0.08f);
        tvWeightStage.setShadowLayer(dp(6), 0, dp(1), 0x66000000);
        content.addView(tvWeightStage, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(25)));

        LinearLayout arena = new LinearLayout(activity);
        arena.setOrientation(LinearLayout.HORIZONTAL);
        arena.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams arenaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        arenaLp.topMargin = dp(3);
        content.addView(arena, arenaLp);

        arena.addView(buildAthletePanel(true), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        LinearLayout controls = buildCenterControls();
        LinearLayout.LayoutParams controlsLp = new LinearLayout.LayoutParams(dp(322),
                ViewGroup.LayoutParams.MATCH_PARENT);
        controlsLp.setMarginStart(dp(6));
        controlsLp.setMarginEnd(dp(6));
        arena.addView(controls, controlsLp);
        arena.addView(buildAthletePanel(false), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        restOverlay = buildRestOverlay();
        restOverlay.setVisibility(View.GONE);
        root.addView(restOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        winnerOverlay = buildWinnerOverlay();
        winnerOverlay.setVisibility(View.GONE);
        root.addView(winnerOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return root;
    }

    private LinearLayout buildTopBar() {
        LinearLayout top = new LinearLayout(activity);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(6), 0, dp(6), 0);
        top.setBackground(rounded(PANEL_DARK, 11, 1, 0x55FFFFFF));

        TextView home = transparentButton("‹ 首页", 11, 52, 30);
        home.setOnClickListener(v -> callbacks.onGoHome());
        top.addView(home);

        TextView settingsButton = transparentButton("竞赛设置", 10, 62, 30);
        LinearLayout.LayoutParams settingsLp = new LinearLayout.LayoutParams(dp(62), dp(30));
        settingsLp.setMarginStart(dp(5));
        settingsButton.setOnClickListener(v -> showSettingsDialog());
        top.addView(settingsButton, settingsLp);

        Space spacer = new Space(activity);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        LinearLayout ipBox = new LinearLayout(activity);
        ipBox.setOrientation(LinearLayout.VERTICAL);
        ipBox.setGravity(Gravity.CENTER);
        ipBox.setPadding(dp(9), dp(2), dp(9), dp(2));
        ipBox.setBackground(rounded(0x88071323, 9, 1, 0x55FFFFFF));
        TextView caption = text("主机 IP · 点击复制", 7, WHITE_MUTED, true);
        caption.setGravity(Gravity.CENTER);
        tvIp = text("正在启动服务…", 10, WHITE, true);
        tvIp.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        tvIp.setSingleLine(true);
        ipBox.addView(caption);
        ipBox.addView(tvIp);
        ipBox.setOnClickListener(v -> copyAddress());
        top.addView(ipBox);

        tvCount = text("裁判 0/3", 10, WHITE, true);
        tvCount.setGravity(Gravity.CENTER);
        tvCount.setSingleLine(true);
        tvCount.setPadding(dp(9), dp(7), dp(9), dp(7));
        tvCount.setBackground(rounded(0x88071323, 9, 1, 0x55FFFFFF));
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        countLp.setMarginStart(dp(6));
        top.addView(tvCount, countLp);

        TextView management = transparentButton("场次管理", 10, 64, 30);
        management.setOnClickListener(v -> {
            if (competition != null) {
                callbacks.onOpenManagement(competition);
            }
        });
        LinearLayout.LayoutParams managementLp = new LinearLayout.LayoutParams(dp(64), dp(30));
        managementLp.setMarginStart(dp(6));
        top.addView(management, managementLp);
        return top;
    }

    private LinearLayout buildAthletePanel(boolean red) {
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(dp(8), dp(7), dp(8), dp(7));
        panel.setBackground(rounded(0x26000000, 18, 1, 0x55FFFFFF));

        TextView name = text(red ? "红方选手" : "青方选手", 18, WHITE, true);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setShadowLayer(dp(5), 0, dp(1), 0x66000000);
        panel.addView(name, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView unit = text("单位未录入", 10, WHITE_SOFT, false);
        unit.setGravity(Gravity.CENTER);
        unit.setSingleLine(true);
        unit.setEllipsize(android.text.TextUtils.TruncateAt.END);
        panel.addView(unit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView score = text("0", 72, WHITE, true);
        score.setGravity(Gravity.CENTER);
        score.setIncludeFontPadding(false);
        score.setFontFeatureSettings("tnum");
        score.setShadowLayer(dp(12), 0, dp(3), 0x66000000);
        LinearLayout.LayoutParams scoreLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scoreLp.topMargin = dp(2);
        panel.addView(score, scoreLp);

        TextView fouls = text("犯规 0 / 10", 13, WHITE, true);
        fouls.setGravity(Gravity.CENTER);
        fouls.setPadding(dp(10), dp(3), dp(10), dp(3));
        fouls.setBackground(rounded(0x44000000, 12, 1, 0x33FFFFFF));
        panel.addView(fouls, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout breakdown = new LinearLayout(activity);
        breakdown.setOrientation(LinearLayout.HORIZONTAL);
        breakdown.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams breakdownLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        breakdownLp.topMargin = dp(6);
        panel.addView(breakdown, breakdownLp);

        if (red) {
            tvRedName = name;
            tvRedUnit = unit;
            tvRedScore = score;
            tvRedFouls = fouls;
            tvRedP1 = text("0", 13, WHITE, true);
            tvRedP2 = text("0", 13, WHITE, true);
            tvRedP4 = text("0", 13, WHITE, true);
            breakdown.addView(breakdownItem(1, "+1", tvRedP1));
            breakdown.addView(breakdownItem(2, "+2", tvRedP2));
            breakdown.addView(breakdownItem(0, "+4", tvRedP4));
        } else {
            tvBlueName = name;
            tvBlueUnit = unit;
            tvBlueScore = score;
            tvBlueFouls = fouls;
            tvBlueP1 = text("0", 13, WHITE, true);
            tvBlueP2 = text("0", 13, WHITE, true);
            tvBlueP4 = text("0", 13, WHITE, true);
            breakdown.addView(breakdownItem(1, "+1", tvBlueP1));
            breakdown.addView(breakdownItem(2, "+2", tvBlueP2));
            breakdown.addView(breakdownItem(0, "+4", tvBlueP4));
        }
        return panel;
    }

    private LinearLayout breakdownItem(int iconType, String pointsLabel, TextView countView) {
        LinearLayout item = new LinearLayout(activity);
        item.setOrientation(LinearLayout.HORIZONTAL);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(dp(5), dp(3), dp(6), dp(3));
        item.setBackground(rounded(0x33000000, 8, 1, 0x22FFFFFF));
        SparringIconView icon = new SparringIconView(activity, iconType);
        item.addView(icon, new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView label = text(pointsLabel, 9, WHITE, true);
        LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        labelLp.setMarginStart(dp(2));
        item.addView(label, labelLp);
        countView.setTextColor(WHITE);
        countView.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        countLp.setMarginStart(dp(4));
        item.addView(countView, countLp);
        item.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return item;
    }

    private LinearLayout buildCenterControls() {
        LinearLayout center = new LinearLayout(activity);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER_HORIZONTAL);
        center.setPadding(dp(8), dp(7), dp(8), dp(7));
        center.setBackground(rounded(0xB3081222, 18, 1, 0x55FFFFFF));

        tvMatchNo = text("场次 001", 12, WHITE, true);
        tvMatchNo.setGravity(Gravity.CENTER);
        tvMatchNo.setLetterSpacing(0.08f);
        center.addView(tvMatchNo);

        tvRound = text("ROUND 1 / 3", 18, WHITE, true);
        tvRound.setGravity(Gravity.CENTER);
        tvRound.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams roundLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        roundLp.topMargin = dp(2);
        center.addView(tvRound, roundLp);

        tvTimer = text("2:00", 58, WHITE, true);
        tvTimer.setGravity(Gravity.CENTER);
        tvTimer.setIncludeFontPadding(false);
        tvTimer.setFontFeatureSettings("tnum");
        tvTimer.setShadowLayer(dp(10), 0, dp(2), 0x77000000);
        LinearLayout.LayoutParams timerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        center.addView(tvTimer, timerLp);

        tvPhaseHint = text("等待开始", 11, WHITE_SOFT, true);
        tvPhaseHint.setGravity(Gravity.CENTER);
        tvPhaseHint.setLetterSpacing(0.08f);
        center.addView(tvPhaseHint);

        Space spacer = new Space(activity);
        center.addView(spacer, new LinearLayout.LayoutParams(1, 0, 1f));

        LinearLayout utility = new LinearLayout(activity);
        utility.setOrientation(LinearLayout.HORIZONTAL);
        utility.setGravity(Gravity.CENTER_VERTICAL);
        btnReset = controlButton("重置", 12, 0x22FFFFFF, 0x44FFFFFF);
        btnReset.setOnClickListener(v -> showResetScopeDialog());
        LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(0, dp(34), 1f);
        resetLp.setMarginEnd(dp(4));
        utility.addView(btnReset, resetLp);
        btnEndMatch = controlButton("终止比赛", 12, 0x22FFFFFF, 0x44FFFFFF);
        btnEndMatch.setOnClickListener(v -> showEndMatchDialog());
        utility.addView(btnEndMatch, new LinearLayout.LayoutParams(0, dp(34), 1f));
        center.addView(utility, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(34)));

        LinearLayout mainControls = new LinearLayout(activity);
        mainControls.setOrientation(LinearLayout.HORIZONTAL);
        mainControls.setGravity(Gravity.CENTER_VERTICAL);
        btnRedFoul = controlButton("红方犯规", 11, RED, RED_DARK);
        btnRedFoul.setOnClickListener(v -> addFoul("red"));
        LinearLayout.LayoutParams redLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        redLp.setMarginEnd(dp(4));
        mainControls.addView(btnRedFoul, redLp);

        btnStartPause = controlButton("开始", 15, 0xFFB58A24, 0xFF8D6A17);
        btnStartPause.setOnClickListener(v -> toggleClock());
        LinearLayout.LayoutParams startLp = new LinearLayout.LayoutParams(0, dp(44), 1.12f);
        startLp.setMarginEnd(dp(4));
        mainControls.addView(btnStartPause, startLp);

        btnBlueFoul = controlButton("青方犯规", 11, BLUE, BLUE_DARK);
        btnBlueFoul.setOnClickListener(v -> addFoul("blue"));
        mainControls.addView(btnBlueFoul, new LinearLayout.LayoutParams(0, dp(44), 1f));

        LinearLayout.LayoutParams mainLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        mainLp.topMargin = dp(6);
        center.addView(mainControls, mainLp);
        return center;
    }

    private TextView controlButton(String label, float sizeSp, int normal, int pressed) {
        TextView button = text(label, sizeSp, WHITE, true);
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setPadding(dp(4), 0, dp(4), 0);
        button.setClickable(true);
        button.setFocusable(true);
        button.setBackground(stateBackground(normal, pressed, 0x33101824, 10,
                0x66FFFFFF, 0xAAFFFFFF, 0x33FFFFFF));
        return button;
    }

    private FrameLayout buildRestOverlay() {
        FrameLayout overlay = new FrameLayout(activity);
        overlay.setBackgroundColor(Color.BLACK);
        overlay.setClickable(true);
        LinearLayout center = new LinearLayout(activity);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        overlay.addView(center, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        tvRestWeight = text("公斤级 · 阶段", 20, WHITE, true);
        tvRestWeight.setGravity(Gravity.CENTER);
        center.addView(tvRestWeight);
        TextView title = text("局间休息", 34, WHITE, true);
        title.setGravity(Gravity.CENTER);
        title.setLetterSpacing(0.1f);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = dp(8);
        center.addView(title, titleLp);
        tvRestNext = text("下一回合准备中", 18, WHITE_SOFT, true);
        tvRestNext.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams nextLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nextLp.topMargin = dp(6);
        center.addView(tvRestNext, nextLp);
        tvRestCount = text("1:00", 86, WHITE, true);
        tvRestCount.setGravity(Gravity.CENTER);
        tvRestCount.setIncludeFontPadding(false);
        tvRestCount.setFontFeatureSettings("tnum");
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        countLp.topMargin = dp(8);
        center.addView(tvRestCount, countLp);
        TextView hint = text("休息结束后恢复技术台与边裁界面，请手动开始下一回合", 13, WHITE_MUTED, false);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = dp(8);
        center.addView(hint, hintLp);
        return overlay;
    }

    private FrameLayout buildWinnerOverlay() {
        FrameLayout overlay = new FrameLayout(activity);
        overlay.setClickable(true);
        LinearLayout center = new LinearLayout(activity);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        center.setPadding(dp(32), dp(18), dp(32), dp(18));
        overlay.addView(center, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        tvWinMeta = text("公斤级 · 阶段", 28, WHITE, true);
        tvWinMeta.setGravity(Gravity.CENTER);
        center.addView(tvWinMeta);
        tvWinName = text("获胜选手", 50, WHITE, true);
        tvWinName.setGravity(Gravity.CENTER);
        tvWinName.setShadowLayer(dp(8), 0, dp(2), 0x66000000);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nameLp.topMargin = dp(12);
        center.addView(tvWinName, nameLp);
        tvWinUnit = text("参赛单位", 25, WHITE_SOFT, false);
        tvWinUnit.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams unitLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        unitLp.topMargin = dp(4);
        center.addView(tvWinUnit, unitLp);
        tvWinLabel = text("winner！", 64, GOLD, true);
        tvWinLabel.setGravity(Gravity.CENTER);
        tvWinLabel.setShadowLayer(dp(8), 0, dp(2), 0x55000000);
        LinearLayout.LayoutParams winLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        winLp.topMargin = dp(18);
        center.addView(tvWinLabel, winLp);
        tvWinHint = text("点击屏幕：进入下一未赛场次 / 全部完赛查看最后场次 · 返回键回本场", 12, WHITE_MUTED, true);
        tvWinHint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = dp(20);
        center.addView(tvWinHint, hintLp);
        overlay.setOnClickListener(v -> openNextAfterWinner());
        return overlay;
    }

    void openCompetition(Competition comp) {
        openMatch(comp, -1, true);
    }

    void openMatch(Competition comp) {
        openMatch(comp, -1, true);
    }

    void openMatch(Competition comp, int requestedMatchNumber) {
        openMatch(comp, requestedMatchNumber, true);
    }

    private void openMatch(Competition comp, int requestedMatchNumber, boolean loadSavedRecord) {
        if (comp == null) {
            return;
        }
        if (requestedMatchNumber <= 0 && competition != null && competition.id == comp.id
                && snapshot != null) {
            competition = comp;
            return;
        }
        running = false;
        handler.removeCallbacks(clockTicker);
        competition = comp;
        settings = comp.sparringSettings == null ? new SparringSettings() : comp.sparringSettings.copy();
        settings.normalize();
        roundDurationMs = settings.roundDurationMs;
        restDurationMs = settings.restDurationMs;
        totalRounds = settings.totalRounds;

        ScheduleEntry scheduled = null;
        SparringMatchRecord record = null;
        if (requestedMatchNumber > 0) {
            currentMatchNumber = requestedMatchNumber;
            scheduled = store.findScheduleEntry(comp, requestedMatchNumber);
            if (loadSavedRecord) {
                record = store.findSparringRecord(comp, requestedMatchNumber);
            }
        } else {
            scheduled = store.findNextPending(comp);
            if (scheduled != null) {
                currentMatchNumber = scheduled.matchNumber;
            } else {
                currentMatchNumber = comp.nextMatchNumber;
            }
        }

        if (record != null) {
            // Reopening an archived bout should replay it with the rules captured in that record.
            settings = record.settings == null ? settings : record.settings.copy();
            settings.normalize();
            roundDurationMs = settings.roundDurationMs;
            restDurationMs = settings.restDurationMs;
            totalRounds = settings.totalRounds;
        }
        reopenedCompletedRecord = record != null && loadSavedRecord;

        SparringConfig config = new SparringConfig();
        config.matchNumber = currentMatchNumber;
        config.roundDurationMs = settings.roundDurationMs;
        config.restDurationMs = settings.restDurationMs;
        config.totalRounds = settings.totalRounds;
        config.foulLimit = settings.foulLimit;
        config.scoringSystem = settings.scoringSystem;
        config.ruleMode = settings.mode;
        config.initialRemainingMs = record != null ? 0L : -1L;

        if (record != null) {
            config.initialRound = record.finalRound;
            config.weightClass = record.weightClass.isEmpty() ? settings.weightClass : record.weightClass;
            config.stage = record.stage.isEmpty() ? settings.stage : record.stage;
            config.redName = record.redName;
            config.redUnit = record.redUnit;
            config.blueName = record.blueName;
            config.blueUnit = record.blueUnit;
            config.redScore = record.redScore;
            config.blueScore = record.blueScore;
            config.redFouls = record.redFouls;
            config.blueFouls = record.blueFouls;
            config.redPlus1 = record.redPlus1;
            config.redPlus2 = record.redPlus2;
            config.redPlus4 = record.redPlus4;
            config.bluePlus1 = record.bluePlus1;
            config.bluePlus2 = record.bluePlus2;
            config.bluePlus4 = record.bluePlus4;
            for (SparringRoundRecord round : record.rounds) {
                if (round.roundNumber < record.finalRound) {
                    config.previousRounds.add(new SparringRoundView(round.roundNumber,
                            round.redScore, round.blueScore, round.redFouls, round.blueFouls,
                            round.redPlus1, round.redPlus2, round.redPlus4,
                            round.bluePlus1, round.bluePlus2, round.bluePlus4));
                } else if (round.roundNumber == record.finalRound) {
                    config.redRoundScore = round.redScore;
                    config.blueRoundScore = round.blueScore;
                    config.redRoundFouls = round.redFouls;
                    config.blueRoundFouls = round.blueFouls;
                    config.redRoundPlus1 = round.redPlus1;
                    config.redRoundPlus2 = round.redPlus2;
                    config.redRoundPlus4 = round.redPlus4;
                    config.blueRoundPlus1 = round.bluePlus1;
                    config.blueRoundPlus2 = round.bluePlus2;
                    config.blueRoundPlus4 = round.bluePlus4;
                }
            }
        } else {
            config.initialRound = 1;
            if (scheduled != null) {
                config.redName = scheduled.name;
                config.redUnit = scheduled.unit;
                config.blueName = scheduled.opponentName;
                config.blueUnit = scheduled.opponentUnit;
                config.weightClass = scheduled.weightClass.isEmpty() ? settings.weightClass : scheduled.weightClass;
                config.stage = scheduled.stage.isEmpty() ? settings.stage : scheduled.stage;
            } else {
                config.weightClass = settings.weightClass;
                config.stage = settings.stage;
            }
        }

        if (server != null) {
            snapshot = server.configureSparringMatch(config);
        }
        phase = "ready";
        currentRound = config.initialRound;
        remainingMs = reopenedCompletedRecord ? 0L : roundDurationMs;
        restTenSecondHornPlayed = false;
        restCountdownStage = 0;
        hideWinnerOverlay();
        hideRestOverlay();
        if (record != null) {
            Toast.makeText(activity, "已打开场次 " + formatMatchNumber(currentMatchNumber)
                    + "（0:00），需先重置才能重新计时或修改比分", Toast.LENGTH_LONG).show();
        }
        render();
    }

    private void copyAddress() {
        if (hostAddress == null || hostAddress.isEmpty()) {
            Toast.makeText(activity, "主机地址尚未就绪，请先开启热点", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("TKD 主机地址", hostAddress));
            Toast.makeText(activity, "已复制 " + hostAddress, Toast.LENGTH_SHORT).show();
        }
    }

    private void render() {
        SparringSnapshot s = snapshot;
        if (s == null && server != null) {
            s = server.getSparringSnapshot();
            snapshot = s;
        }
        if (s == null) {
            return;
        }
        onlineRefereeCount = s.refereeCount;
        if (tvCount != null) {
            tvCount.setText("裁判 " + s.refereeCount + "/" + s.maxReferees);
        }
        String title = joinNonEmpty(" · ", s.weightClass, s.stage);
        tvWeightStage.setText(title.isEmpty() ? "竞技比赛 · 无击头模式" : title);
        tvMatchNo.setText("场次 " + formatMatchNumber(s.matchNumber));
        tvRound.setText("ROUND " + s.currentRound + " / " + s.totalRounds);
        tvRedName.setText(s.redName.isEmpty() ? "红方选手" : s.redName);
        tvRedUnit.setText(s.redUnit.isEmpty() ? "单位未录入" : s.redUnit);
        tvBlueName.setText(s.blueName.isEmpty() ? "青方选手" : s.blueName);
        tvBlueUnit.setText(s.blueUnit.isEmpty() ? "单位未录入" : s.blueUnit);
        tvRedScore.setText(String.valueOf(s.redScore));
        tvBlueScore.setText(String.valueOf(s.blueScore));
        tvRedFouls.setText("犯规 " + s.redFouls + " / " + s.foulLimit);
        tvBlueFouls.setText("犯规 " + s.blueFouls + " / " + s.foulLimit);
        tvRedP1.setText(String.valueOf(s.redPlus1));
        tvRedP2.setText(String.valueOf(s.redPlus2));
        tvRedP4.setText(String.valueOf(s.redPlus4));
        tvBlueP1.setText(String.valueOf(s.bluePlus1));
        tvBlueP2.setText(String.valueOf(s.bluePlus2));
        tvBlueP4.setText(String.valueOf(s.bluePlus4));

        renderClock(s);
        renderControls(s);
        renderOverlays(s);
    }

    private void renderClock(SparringSnapshot s) {
        String text;
        int color = WHITE;
        if ("rest".equals(phase)) {
            text = formatClock(remainingMs);
        } else if ("ended".equals(phase) || "advantage".equals(phase)) {
            text = "0.0秒";
            color = WHITE;
        } else if (("running".equals(phase) || "paused".equals(phase)) && remainingMs <= 10_000L) {
            text = String.format(Locale.US, "%.1f秒", Math.max(0L, remainingMs) / 1000.0);
            color = ((SystemClock.elapsedRealtime() / 500L) % 2L == 0L) ? GOLD : WHITE;
        } else {
            text = formatClock(remainingMs);
        }
        tvTimer.setText(text);
        tvTimer.setTextColor(color);
        if ("running".equals(phase)) {
            tvPhaseHint.setText("计 时 中");
        } else if ("paused".equals(phase)) {
            tvPhaseHint.setText("已 暂 停");
        } else if ("rest".equals(phase)) {
            tvPhaseHint.setText("局 间 休 息");
        } else if ("ended".equals(phase) || "advantage".equals(phase)) {
            tvPhaseHint.setText("比 赛 结 束");
        } else if (reopenedCompletedRecord) {
            tvPhaseHint.setText("已 结 束 · 请 先 重 置");
        } else if (("ready".equals(phase) || "paused".equals(phase)) && s.refereeCount < 2) {
            tvPhaseHint.setText("需 至 少 2 位 裁 判 在 线");
        } else {
            tvPhaseHint.setText("等 待 开 始");
        }
    }

    private void renderControls(SparringSnapshot s) {
        boolean activeRound = "ready".equals(phase) || "paused".equals(phase) || "running".equals(phase);
        boolean stoppedForActions = "ready".equals(phase) || "paused".equals(phase);
        boolean enoughReferees = s != null && s.refereeCount >= 2;
        if (reopenedCompletedRecord) {
            btnStartPause.setText("需先重置");
        } else if ("running".equals(phase)) {
            btnStartPause.setText("暂停");
        } else if (activeRound && !enoughReferees) {
            btnStartPause.setText("裁判不足");
        } else if (activeRound) {
            btnStartPause.setText("开始");
        } else {
            btnStartPause.setText("等待");
        }
        boolean clockToggleEnabled = "running".equals(phase)
                || (!reopenedCompletedRecord && stoppedForActions && enoughReferees);
        btnStartPause.setEnabled(clockToggleEnabled);
        btnReset.setEnabled(stoppedForActions && competition != null);
        btnEndMatch.setEnabled(stoppedForActions && competition != null);
        // Fouls may be recorded before the clock starts or while paused, never while running.
        boolean foulEnabled = !reopenedCompletedRecord && stoppedForActions;
        btnRedFoul.setEnabled(foulEnabled);
        btnBlueFoul.setEnabled(foulEnabled);
        btnReset.setAlpha(btnReset.isEnabled() ? 1f : 0.45f);
        btnEndMatch.setAlpha(btnEndMatch.isEnabled() ? 1f : 0.45f);
        btnStartPause.setAlpha(btnStartPause.isEnabled() ? 1f : 0.45f);
        btnRedFoul.setAlpha(btnRedFoul.isEnabled() ? 1f : 0.45f);
        btnBlueFoul.setAlpha(btnBlueFoul.isEnabled() ? 1f : 0.45f);
    }

    private void renderOverlays(SparringSnapshot s) {
        if ("rest".equals(phase)) {
            restOverlay.setVisibility(View.VISIBLE);
            tvRestWeight.setText(joinNonEmpty(" · ", s.weightClass, s.stage));
            tvRestNext.setText("下一回合：ROUND " + Math.min(s.totalRounds, currentRound + 1)
                    + " / " + s.totalRounds);
            tvRestCount.setText(formatClock(remainingMs));
            winnerOverlay.setVisibility(View.GONE);
            return;
        }
        restOverlay.setVisibility(View.GONE);
        if ("ended".equals(phase) && !s.winnerSide.isEmpty()) {
            showWinnerOverlay(s);
        } else if (!"ended".equals(phase)) {
            winnerOverlay.setVisibility(View.GONE);
        }
    }

    private void showWinnerOverlay(SparringSnapshot s) {
        boolean redWon = "red".equals(s.winnerSide);
        winnerOverlay.setBackgroundColor(redWon ? 0xFF9E1730 : 0xFF0A559F);
        tvWinMeta.setText(joinNonEmpty(" · ", s.weightClass, s.stage));
        tvWinName.setText(redWon ? (s.redName.isEmpty() ? "红方选手" : s.redName)
                : (s.blueName.isEmpty() ? "青方选手" : s.blueName));
        tvWinUnit.setText(redWon ? (s.redUnit.isEmpty() ? "参赛单位" : s.redUnit)
                : (s.blueUnit.isEmpty() ? "参赛单位" : s.blueUnit));
        tvWinLabel.setText("winner！");
        winnerOverlay.setVisibility(View.VISIBLE);
        winnerOverlay.bringToFront();
    }

    private void hideWinnerOverlay() {
        if (winnerOverlay != null) {
            winnerOverlay.setVisibility(View.GONE);
        }
    }

    private void hideRestOverlay() {
        if (restOverlay != null) {
            restOverlay.setVisibility(View.GONE);
        }
    }

    private void toggleClock() {
        if (reopenedCompletedRecord) {
            Toast.makeText(activity, "已结束场次不能直接开始，请先点击“重置”", Toast.LENGTH_SHORT).show();
            return;
        }
        if ("running".equals(phase)) {
            pauseClock(true);
            return;
        }
        if (!"ready".equals(phase) && !"paused".equals(phase)) {
            return;
        }
        if (snapshot == null || snapshot.refereeCount < 2) {
            Toast.makeText(activity, "至少 2 位边裁在线后才能开始比赛", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean startsNewRound = "ready".equals(phase);
        if (remainingMs <= 0L) {
            remainingMs = roundDurationMs;
        }
        running = true;
        phase = "running";
        lastTickRealtime = SystemClock.elapsedRealtime();
        if (startsNewRound) {
            playBellSound();
        }
        if (server != null) {
            server.updateSparringClock("running", currentRound, remainingMs);
        }
        handler.removeCallbacks(clockTicker);
        handler.post(clockTicker);
        render();
    }

    private void pauseClock(boolean updateServer) {
        if (!running) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        remainingMs = Math.max(0L, remainingMs - Math.max(0L, now - lastTickRealtime));
        running = false;
        phase = "paused";
        handler.removeCallbacks(clockTicker);
        if (updateServer && server != null) {
            server.updateSparringClock("paused", currentRound, remainingMs);
        }
        render();
    }

    private void addFoul(String side) {
        if (server == null || competition == null) {
            return;
        }
        if (reopenedCompletedRecord || (!"ready".equals(phase) && !"paused".equals(phase))) {
            Toast.makeText(activity, "计时进行中不能判犯规", Toast.LENGTH_SHORT).show();
            return;
        }
        SparringSnapshot before = snapshot;
        SparringSnapshot result = server.addSparringFoul(side);
        if (before != null && (result.redFouls > before.redFouls || result.blueFouls > before.blueFouls)) {
            playFoulTone();
        }
        // Foul limit can end the match immediately; onServerChanged() handles that transition.
        snapshot = result;
        render();
    }

    private void handleRoundTimeEnd() {
        playTone(ToneGenerator.TONE_SUP_ERROR, 1000);
        long now = SystemClock.elapsedRealtime();
        if (server != null) {
            server.updateSparringClock("round_end", currentRound, 0L);
            snapshot = server.finishSparringRound();
        }
        if (currentRound < totalRounds) {
            if (restDurationMs > 0L) {
                phase = "rest";
                running = false;
                remainingMs = restDurationMs;
                restTenSecondHornPlayed = false;
                restCountdownStage = 0;
                lastTickRealtime = now;
                if (server != null) {
                    server.updateSparringClock("rest", currentRound, remainingMs);
                }
                handler.removeCallbacks(clockTicker);
                handler.post(clockTicker);
                render();
            } else {
                advanceAfterRest();
            }
        } else {
            String winner = determineWinner(snapshot);
            if (winner != null) {
                finishMatch(winner, "decision");
            } else {
                running = false;
                handler.removeCallbacks(clockTicker);
                phase = "advantage";
                remainingMs = 0L;
                if (server != null) {
                    server.updateSparringClock("paused", currentRound, 0L);
                }
                render();
                showAdvantageDialog();
            }
        }
    }

    private void advanceAfterRest() {
        running = false;
        handler.removeCallbacks(clockTicker);
        restTenSecondHornPlayed = false;
        restCountdownStage = 0;
        if (server != null) {
            snapshot = server.startNextSparringRound();
        }
        if (snapshot != null) {
            currentRound = snapshot.currentRound;
        }
        phase = "ready";
        remainingMs = roundDurationMs;
        hideRestOverlay();
        hideWinnerOverlay();
        render();
        Toast.makeText(activity, "休息结束，ROUND " + currentRound + " 等待手动开始",
                Toast.LENGTH_LONG).show();
    }

    private void handleRestEnd() {
        advanceAfterRest();
    }

    private void playScoreSound(int points) {
        final int sampleRate = 22050;
        final int durationMs = points == 4 ? 205 : (points == 2 ? 150 : 115);
        final int samples = sampleRate * durationMs / 1000;
        final short[] pcm = new short[samples];
        long seed = points == 4 ? 0x51A7F2D3L : (points == 2 ? 0x35C91B47L : 0x24E7A91DL);
        double lp = 0.0;
        double gain = points == 4 ? 0.85 : (points == 2 ? 0.75 : 0.65);
        for (int i = 0; i < samples; i++) {
            double progress = i / (double) samples;
            double time = i / (double) sampleRate;
            seed = seed * 1664525L + 1013904223L;
            double white = (((seed >>> 8) & 0xFFFFFFL) / (double) 0x7FFFFFL) - 1.0;
            double alpha = points == 4 ? 0.12 : 0.17;
            lp += alpha * (white - lp);
            double hiss = white - lp;
            double attack = Math.min(1.0, progress / 0.055);
            double decay = Math.pow(Math.max(0.0, 1.0 - progress), points == 4 ? 1.15 : 1.45);
            double envelope = attack * decay;
            double puffBody = Math.sin(2.0 * Math.PI * (165.0 - points * 12.0) * time)
                    * Math.exp(-progress * 8.0) * 0.55;
            double air = lp * 0.95 + hiss * 0.25;
            double secondHiss = 0.0;
            if (points >= 2) {
                double center = points == 4 ? 0.43 : 0.38;
                double width = points == 4 ? 0.16 : 0.12;
                double d = (progress - center) / width;
                secondHiss = Math.exp(-d * d) * hiss * (points == 4 ? 0.62 : 0.38);
            }
            double sample = Math.tanh((puffBody * 0.65 + air * 1.65 + secondHiss) * gain);
            pcm[i] = (short) Math.round(sample * envelope * 0.82 * 32767.0);
        }
        playPcm(pcm, durationMs);
    }

    private void playBellSound() {
        final int sampleRate = 22050;
        final int durationMs = 1350;
        final int samples = sampleRate * durationMs / 1000;
        final short[] pcm = new short[samples];
        final double[] strikes = {0.0, 0.19, 0.38};
        final double[] pitches = {1230.0, 1320.0, 1410.0};
        final double[] weights = {0.82, 0.92, 1.0};
        for (int i = 0; i < samples; i++) {
            double time = i / (double) sampleRate;
            double mixed = 0.0;
            for (int s = 0; s < strikes.length; s++) {
                double local = time - strikes[s];
                if (local < 0.0) {
                    continue;
                }
                double strikeEnv = Math.min(1.0, local / 0.004) * Math.exp(-local * 5.2);
                double base = pitches[s];
                double ring = Math.sin(2.0 * Math.PI * base * local) * 0.55
                        + Math.sin(2.0 * Math.PI * base * 2.72 * local) * 0.25
                        + Math.sin(2.0 * Math.PI * base * 5.31 * local) * 0.12;
                mixed += ring * strikeEnv * weights[s];
            }
            double tail = Math.sin(2.0 * Math.PI * 1410.0 * Math.max(0.0, time - 0.38))
                    * Math.exp(-Math.max(0.0, time - 0.38) * 4.4) * 0.32;
            double sample = Math.tanh((mixed + tail) * 0.30);
            pcm[i] = (short) Math.round(sample * 32767.0);
        }
        playPcm(pcm, durationMs);
    }

    private void playPcm(short[] pcm, int durationMs) {
        AudioTrack track = null;
        try {
            final int sampleRate = 22050;
            int minBuffer = AudioTrack.getMinBufferSize(sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int bufferSize = Math.max(pcm.length * 2, Math.max(0, minBuffer));
            track = new AudioTrack(AudioManager.STREAM_MUSIC, sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize, AudioTrack.MODE_STATIC);
            activeSynthTracks.add(track);
            track.write(pcm, 0, pcm.length);
            track.play();
            final AudioTrack playing = track;
            handler.postDelayed(() -> {
                try {
                    playing.stop();
                } catch (Exception ignored) {
                }
                try {
                    playing.release();
                } catch (Exception ignored) {
                }
                activeSynthTracks.remove(playing);
            }, durationMs + 100L);
        } catch (Exception ignored) {
            if (track != null) {
                try {
                    track.release();
                } catch (Exception ignored2) {
                }
                activeSynthTracks.remove(track);
            }
        }
    }

    private void playFoulTone() {
        playTone(ToneGenerator.TONE_PROP_NACK, 240);
    }

    private void playTone(int tone, int durationMs) {
        try {
            if (toneGenerator == null) {
                toneGenerator = new ToneGenerator(AudioManager.STREAM_MUSIC, 100);
            }
            toneGenerator.startTone(tone, durationMs);
        } catch (Exception ignored) {
        }
    }

    private void showResetScopeDialog() {
        if (competition == null) {
            return;
        }
        if ("running".equals(phase)) {
            Toast.makeText(activity, "计时进行中不能重置，请先暂停", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("重置范围")
                .setMessage("请选择重置当回合，还是重置整场比赛。")
                .setNegativeButton("取消", null)
                .setNeutralButton("当回合", (dialog, which) -> confirmReset("round"))
                .setPositiveButton("整体", (dialog, which) -> confirmReset("match"))
                .show();
    }

    private void confirmReset(String scope) {
        boolean whole = "match".equals(scope);
        String title = whole ? "确认重置整场比赛" : "确认重置当前回合";
        String message = whole
                ? "将清空全部回合的比分、犯规、技术得分数量、回合记录与计时，回到 ROUND 1，并把本场已保存记录恢复为未比赛。是否确认？"
                : "将把当前回合时间恢复为 " + formatClock(roundDurationMs)
                    + "，扣除本回合已得分数与犯规，并清空本回合技术得分。是否确认？";
        new AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton("取消", null)
                .setPositiveButton("确认重置", (dialog, which) -> performReset(scope))
                .show();
    }

    private void performReset(String scope) {
        if ("running".equals(phase)) {
            return;
        }
        reopenedCompletedRecord = false;
        restCountdownStage = 0;
        running = false;
        handler.removeCallbacks(clockTicker);
        restTenSecondHornPlayed = false;
        hideRestOverlay();
        hideWinnerOverlay();
        if (server != null) {
            snapshot = server.resetSparring(scope);
        }
        boolean recordRemoved = false;
        if ("match".equals(scope) && competition != null) {
            SparringMatchRecord existing = store.findSparringRecord(competition, currentMatchNumber);
            if (existing != null) {
                Competition updated = store.deleteRecord(competition.id, existing.id);
                if (updated != null) {
                    competition = updated;
                    recordRemoved = true;
                }
            }
        }
        phase = "ready";
        currentRound = snapshot == null ? 1 : snapshot.currentRound;
        remainingMs = roundDurationMs;
        lastTickRealtime = SystemClock.elapsedRealtime();
        render();
        String message = "match".equals(scope)
                ? (recordRemoved ? "已重置整场比赛，原记录已恢复为未比赛" : "已重置整场比赛")
                : "已重置当前回合";
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }

    private void showEndMatchDialog() {
        if (competition == null) {
            return;
        }
        if ("running".equals(phase)) {
            Toast.makeText(activity, "计时进行中不能终止比赛，请先暂停", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("终止比赛")
                .setMessage("请选择获胜方：")
                .setNegativeButton("红方胜", (dialog, which) -> confirmEndMatch("red"))
                .setNeutralButton("取消", null)
                .setPositiveButton("青方胜", (dialog, which) -> confirmEndMatch("blue"))
                .show();
    }

    private void confirmEndMatch(String side) {
        String sideLabel = "red".equals(side) ? "红方" : "青方";
        new AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("确认终止比赛")
                .setMessage("确定终止比赛并判" + sideLabel + "获胜吗？当前比赛信息和小分将自动保存。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认终止", (dialog, which) -> finishMatch(side, "manual"))
                .show();
    }

    private String determineWinner(SparringSnapshot s) {
        if (s == null) {
            return null;
        }
        if (s.redScore != s.blueScore) {
            return s.redScore > s.blueScore ? "red" : "blue";
        }
        if (s.redPlus4 != s.bluePlus4) {
            return s.redPlus4 > s.bluePlus4 ? "red" : "blue";
        }
        if (s.redPlus2 != s.bluePlus2) {
            return s.redPlus2 > s.bluePlus2 ? "red" : "blue";
        }
        if (s.redPlus1 != s.bluePlus1) {
            return s.redPlus1 > s.bluePlus1 ? "red" : "blue";
        }
        return null;
    }

    private void showAdvantageDialog() {
        new AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("优势判定")
                .setMessage("双方总分相同，且 +4、+2、+1 数量也全部相同。请判定本场优势方。")
                .setNegativeButton("青方胜", (dialog, which) -> finishMatch("blue", "advantage"))
                .setPositiveButton("红方胜", (dialog, which) -> finishMatch("red", "advantage"))
                .setCancelable(false)
                .show();
    }

    private void finishMatch(String winnerSide, String endReason) {
        if (competition == null || server == null) {
            return;
        }
        running = false;
        handler.removeCallbacks(clockTicker);
        finishingMatch = true;
        phase = "ended";
        remainingMs = 0L;
        SparringSnapshot ended;
        try {
            ended = server.endSparringMatch(winnerSide, endReason);
            snapshot = ended;
        } finally {
            finishingMatch = false;
        }
        saveAndShowWinner(ended);
    }

    private void saveAndShowWinner(SparringSnapshot ended) {
        if (ended == null || competition == null) {
            return;
        }
        running = false;
        handler.removeCallbacks(clockTicker);
        phase = "ended";
        currentRound = ended.currentRound;
        remainingMs = 0L;
        hideRestOverlay();
        long now = System.currentTimeMillis();
        List<SparringRoundRecord> rounds = new ArrayList<>();
        for (SparringRoundView round : ended.rounds) {
            rounds.add(new SparringRoundRecord(round.roundNumber, round.redScore, round.blueScore,
                    round.redFouls, round.blueFouls, round.redPlus1, round.redPlus2, round.redPlus4,
                    round.bluePlus1, round.bluePlus2, round.bluePlus4));
        }
        SparringMatchRecord record = new SparringMatchRecord(now, now, ended.matchNumber,
                ended.weightClass, ended.stage, ended.redName, ended.redUnit, ended.blueName, ended.blueUnit,
                settings, ended.redScore, ended.blueScore, ended.redFouls, ended.blueFouls,
                ended.redPlus1, ended.redPlus2, ended.redPlus4,
                ended.bluePlus1, ended.bluePlus2, ended.bluePlus4,
                ended.currentRound, ended.winnerSide, ended.endReason, rounds);
        Competition updated = store.addSparringRecord(competition.id, record);
        if (updated != null) {
            competition = updated;
        }
        showWinnerOverlay(ended);
        render();
        showTransientToast("场次 " + formatMatchNumber(ended.matchNumber)
                + " 比赛信息已自动保存", Toast.LENGTH_LONG);
    }

    private void openNextAfterWinner() {
        if (competition == null) {
            return;
        }
        Competition fresh = store.findById(competition.id);
        if (fresh == null) {
            callbacks.onGoHome();
            return;
        }
        int target = findNextPendingAfter(fresh, currentMatchNumber);
        boolean allCompleted = false;
        if (target < 0) {
            target = findFirstPendingMatchNumber(fresh);
            if (target < 0) {
                target = findLastMatchNumber(fresh);
                allCompleted = true;
            }
        }
        if (target <= 0) {
            returnToFinishedCurrentMatch();
            return;
        }
        hideWinnerOverlay();
        snapshot = null;
        openMatch(fresh, target, true);
        if (allCompleted) {
            showTransientToast("当前全部场次已完成", Toast.LENGTH_LONG);
        }
    }

    boolean handleBackFromWinner() {
        if (winnerOverlay != null && winnerOverlay.getVisibility() == View.VISIBLE) {
            returnToFinishedCurrentMatch();
            return true;
        }
        return false;
    }

    private void returnToFinishedCurrentMatch() {
        if (competition == null) {
            return;
        }
        hideWinnerOverlay();
        openMatch(competition, currentMatchNumber, true);
    }

    private int findNextPendingAfter(Competition comp, int afterMatchNumber) {
        if (comp == null) {
            return -1;
        }
        int best = Integer.MAX_VALUE;
        for (ScheduleEntry entry : store.scheduleSorted(comp)) {
            if (entry.matchNumber > afterMatchNumber && entry.matchNumber < best
                    && !store.isCompleted(comp, entry.matchNumber)) {
                best = entry.matchNumber;
            }
        }
        return best == Integer.MAX_VALUE ? -1 : best;
    }

    private int findFirstPendingMatchNumber(Competition comp) {
        if (comp == null) {
            return -1;
        }
        ScheduleEntry next = store.findNextPending(comp);
        return next == null ? -1 : next.matchNumber;
    }

    private int findLastMatchNumber(Competition comp) {
        if (comp == null) {
            return -1;
        }
        int last = -1;
        for (ScheduleEntry entry : comp.schedule) {
            last = Math.max(last, entry.matchNumber);
        }
        for (SparringMatchRecord record : comp.sparringRecords) {
            last = Math.max(last, record.matchNumber);
        }
        return last;
    }

    private void showTransientToast(String message, int duration) {
        if (transientToast != null) {
            transientToast.cancel();
        }
        transientToast = Toast.makeText(activity, message, duration);
        transientToast.show();
    }

    private static String formatMatchNumber(int number) {
        return String.format(Locale.US, "%03d", Math.max(1, number));
    }

    private static String formatClock(long milliseconds) {
        long seconds = Math.max(0L, (milliseconds + 999L) / 1000L);
        return String.format(Locale.US, "%d:%02d", seconds / 60L, seconds % 60L);
    }

    private static String joinNonEmpty(String delimiter, String left, String right) {
        String a = left == null ? "" : left.trim();
        String b = right == null ? "" : right.trim();
        if (a.isEmpty()) return b;
        if (b.isEmpty()) return a;
        return a + delimiter + b;
    }

    private void showSettingsDialog() {
        if (competition == null || snapshot == null && server == null) {
            return;
        }
        SparringSnapshot s = snapshot != null ? snapshot : server.getSparringSnapshot();
        final Dialog dialog = new Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar);
        LinearLayout outer = new LinearLayout(activity);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(16), dp(12), dp(16), dp(12));
        outer.setBackground(rounded(0xFF0A1627, 16, 1, 0x8899B8DD));

        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(text("竞技竞赛设置", 19, WHITE, true));
        TextView sub = text("总分制 · 无击头模式（其他规则后续开放）", 10, WHITE_MUTED, false);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        subLp.setMarginStart(dp(10));
        header.addView(sub, subLp);
        TextView close = controlButton("关闭", 11, 0x22FFFFFF, 0x44FFFFFF);
        close.setOnClickListener(v -> dialog.dismiss());
        header.addView(close, new LinearLayout.LayoutParams(dp(60), dp(32)));
        outer.addView(header);

        final EditText redName = dialogEdit("红方姓名", false);
        final EditText redUnit = dialogEdit("红方单位", false);
        final EditText blueName = dialogEdit("青方姓名", false);
        final EditText blueUnit = dialogEdit("青方单位", false);
        redName.setText(s.redName);
        redUnit.setText(s.redUnit);
        blueName.setText(s.blueName);
        blueUnit.setText(s.blueUnit);

        LinearLayout row1 = new LinearLayout(activity);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams row1Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row1Lp.topMargin = dp(10);
        outer.addView(row1, row1Lp);
        addDialogField(row1, "红方姓名", redName, 1f, 0);
        addDialogField(row1, "红方单位", redUnit, 1f, 6);
        addDialogField(row1, "青方姓名", blueName, 1f, 6);
        addDialogField(row1, "青方单位", blueUnit, 1f, 6);

        final EditText weightClass = dialogEdit("例：男子 -68kg", false);
        final EditText stage = dialogEdit("例：1/8 决赛", false);
        final EditText roundDuration = dialogEdit("2:00", false);
        final EditText totalRounds = dialogEdit("3", true);
        final EditText restDuration = dialogEdit("1:00", false);
        final EditText foulLimit = dialogEdit("10", true);
        weightClass.setText(s.weightClass.isEmpty() ? settings.weightClass : s.weightClass);
        stage.setText(s.stage.isEmpty() ? settings.stage : s.stage);
        roundDuration.setText(formatClock(s.roundDurationMs));
        totalRounds.setText(String.valueOf(s.totalRounds));
        restDuration.setText(formatClock(s.restDurationMs));
        foulLimit.setText(String.valueOf(s.foulLimit));

        LinearLayout row2 = new LinearLayout(activity);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams row2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row2Lp.topMargin = dp(8);
        outer.addView(row2, row2Lp);
        addDialogField(row2, "公斤级", weightClass, 1.35f, 0);
        addDialogField(row2, "阶段", stage, 1.15f, 6);
        addDialogField(row2, "单回合时长", roundDuration, 0.9f, 6);
        addDialogField(row2, "总回合数", totalRounds, 0.72f, 6);
        addDialogField(row2, "休息时长", restDuration, 0.88f, 6);
        addDialogField(row2, "犯规上限 n", foulLimit, 0.8f, 6);

        LinearLayout modeRow = new LinearLayout(activity);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams modeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
        modeLp.topMargin = dp(9);
        outer.addView(modeRow, modeLp);
        modeRow.addView(text("计分制", 10, WHITE_SOFT, true));
        modeRow.addView(modePill("总分制", true), weighted(0, dp(34), 0.9f, 5));
        TextView league = modePill("局胜制 · 待开放", false);
        league.setEnabled(false);
        modeRow.addView(league, weighted(0, dp(34), 1.15f, 5));
        Space modeSpace = new Space(activity);
        modeRow.addView(modeSpace, weighted(0, 1, 0.25f, 0));
        modeRow.addView(text("竞赛模式", 10, WHITE_SOFT, true));
        modeRow.addView(modePill("无击头模式", true), weighted(0, dp(34), 1.05f, 5));
        TextView wt = modePill("WT模式 · 待开放", false);
        wt.setEnabled(false);
        modeRow.addView(wt, weighted(0, dp(34), 1.15f, 5));

        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
        footerLp.topMargin = dp(10);
        outer.addView(footer, footerLp);
        Space spacer = new Space(activity);
        footer.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        TextView cancel = controlButton("取消", 12, 0x22FFFFFF, 0x44FFFFFF);
        cancel.setOnClickListener(v -> dialog.dismiss());
        footer.addView(cancel, new LinearLayout.LayoutParams(dp(84), dp(36)));
        TextView save = controlButton("保存并应用", 12, 0xFF196BA8, 0xFF0D4E81);
        save.setOnClickListener(v -> saveSettingsFromDialog(dialog, redName, redUnit, blueName, blueUnit,
                weightClass, stage, roundDuration, totalRounds, restDuration, foulLimit));
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(dp(118), dp(36));
        saveLp.setMarginStart(dp(6));
        footer.addView(save, saveLp);

        dialog.setContentView(outer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.setLayout((int) (activity.getResources().getDisplayMetrics().widthPixels * 0.93f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.CENTER);
        }
    }

    private void saveSettingsFromDialog(Dialog dialog, EditText redNameView, EditText redUnitView,
                                        EditText blueNameView, EditText blueUnitView,
                                        EditText weightView, EditText stageView,
                                        EditText roundDurationView, EditText totalRoundsView,
                                        EditText restDurationView, EditText foulLimitView) {
        long parsedRound = parseDurationInput(roundDurationView.getText().toString(), false);
        long parsedRest = parseDurationInput(restDurationView.getText().toString(), true);
        int parsedRounds;
        int parsedFouls;
        try {
            parsedRounds = Integer.parseInt(totalRoundsView.getText().toString().trim());
            parsedFouls = Integer.parseInt(foulLimitView.getText().toString().trim());
        } catch (NumberFormatException e) {
            Toast.makeText(activity, "总回合数和犯规上限必须为整数", Toast.LENGTH_SHORT).show();
            return;
        }
        if (parsedRound < 0L) {
            Toast.makeText(activity, "单回合时长格式示例：2:00 或 120", Toast.LENGTH_SHORT).show();
            return;
        }
        if (parsedRest < 0L) {
            Toast.makeText(activity, "休息时长格式示例：1:00、60 或 0", Toast.LENGTH_SHORT).show();
            return;
        }
        if (parsedRounds < 1 || parsedRounds > 15) {
            Toast.makeText(activity, "总回合数范围为 1–15", Toast.LENGTH_SHORT).show();
            return;
        }
        if (parsedFouls < 1 || parsedFouls > 99) {
            Toast.makeText(activity, "犯规上限范围为 1–99", Toast.LENGTH_SHORT).show();
            return;
        }
        final String redName = redNameView.getText().toString().trim();
        final String redUnit = redUnitView.getText().toString().trim();
        final String blueName = blueNameView.getText().toString().trim();
        final String blueUnit = blueUnitView.getText().toString().trim();
        final String weight = weightView.getText().toString().trim();
        final String stage = stageView.getText().toString().trim();
        final SparringSettings newSettings = settings.copy();
        newSettings.scoringSystem = "total";
        newSettings.mode = "noHead";
        newSettings.roundDurationMs = parsedRound;
        newSettings.restDurationMs = parsedRest;
        newSettings.totalRounds = parsedRounds;
        newSettings.foulLimit = parsedFouls;
        newSettings.weightClass = weight;
        newSettings.stage = stage;
        newSettings.normalize();

        boolean hasProgress = snapshot != null && (snapshot.redScore > 0 || snapshot.blueScore > 0
                || snapshot.redFouls > 0 || snapshot.blueFouls > 0 || "running".equals(phase)
                || "paused".equals(phase));
        if (hasProgress) {
            new AlertDialog.Builder(activity, android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle("应用竞赛设置")
                    .setMessage("当前场次已有计时或比分进度。保存设置会重置当前场次的比分、犯规和计时，是否继续？")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("保存并重置当前场次", (d, w) -> applySettingsAndReload(dialog,
                            newSettings, redName, redUnit, blueName, blueUnit, weight, stage))
                    .show();
        } else {
            applySettingsAndReload(dialog, newSettings, redName, redUnit, blueName, blueUnit, weight, stage);
        }
    }

    private void applySettingsAndReload(Dialog dialog, SparringSettings newSettings,
                                        String redName, String redUnit, String blueName, String blueUnit,
                                        String weight, String stage) {
        if (competition == null) {
            dialog.dismiss();
            return;
        }
        hideKeyboard();
        Competition updated = store.updateSparringMatchInfo(competition.id, newSettings, currentMatchNumber,
                redName, redUnit, blueName, blueUnit, weight, stage);
        dialog.dismiss();
        if (updated != null) {
            settingsChanging = true;
            openMatch(updated, currentMatchNumber, false);
            settingsChanging = false;
            Toast.makeText(activity, "竞技竞赛设置已保存", Toast.LENGTH_SHORT).show();
        }
    }

    private EditText dialogEdit(String hint, boolean numeric) {
        EditText edit = new EditText(activity);
        edit.setHint(hint);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        edit.setTextColor(WHITE);
        edit.setHintTextColor(0x66FFFFFF);
        edit.setSingleLine(true);
        edit.setSelectAllOnFocus(true);
        edit.setIncludeFontPadding(false);
        edit.setPadding(dp(8), 0, dp(8), 0);
        edit.setBackground(dialogFieldBackground());
        edit.setImeOptions(EditorInfo.IME_ACTION_DONE);
        if (numeric) {
            edit.setInputType(InputType.TYPE_CLASS_NUMBER);
        } else {
            edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        }
        return edit;
    }

    private void addDialogField(LinearLayout parent, String label, View field, float weight, int marginStartDp) {
        LinearLayout wrapper = new LinearLayout(activity);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        TextView caption = text(label, 9, WHITE_MUTED, true);
        wrapper.addView(caption);
        LinearLayout.LayoutParams fieldLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
        fieldLp.topMargin = dp(3);
        wrapper.addView(field, fieldLp);
        parent.addView(wrapper, weighted(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight, marginStartDp));
    }

    private LinearLayout.LayoutParams weighted(float width, float height, float weight, int marginStartDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) width, (int) height, weight);
        lp.setMarginStart(dp(marginStartDp));
        return lp;
    }

    private TextView modePill(String label, boolean selected) {
        TextView pill = controlButton(label, 11, selected ? 0x552E9BFF : 0x22101825,
                selected ? 0x663EA7FF : 0x33101825);
        pill.setEnabled(selected);
        pill.setAlpha(selected ? 1f : 0.58f);
        return pill;
    }

    private StateListDrawable dialogFieldBackground() {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, rounded(0xCC102640, 8, 2, WHITE));
        states.addState(new int[]{}, rounded(0xCC0C1B2E, 8, 1, 0x66FFFFFF));
        return states;
    }

    private static long parseDurationInput(String raw, boolean allowZero) {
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
        if ((!allowZero && seconds < 1L) || seconds > 5_999L) {
            return -1L;
        }
        return seconds * 1_000L;
    }

    private void hideKeyboard() {
        View focus = activity.getCurrentFocus();
        if (focus == null) {
            return;
        }
        InputMethodManager manager = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
        focus.clearFocus();
    }

    private TextView text(String value, float sizeSp, int color, boolean bold) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        view.setTextColor(color);
        view.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        view.setIncludeFontPadding(false);
        return view;
    }

    private TextView transparentButton(String value, float sizeSp, int widthDp, int heightDp) {
        return textButton(value, sizeSp, widthDp, heightDp, 0x22FFFFFF, 0x44FFFFFF, 10);
    }

    private TextView textButton(String value, float sizeSp, int widthDp, int heightDp,
                                int fill, int pressedFill, int radiusDp) {
        TextView button = text(value, sizeSp, WHITE, true);
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setPadding(dp(6), 0, dp(6), 0);
        button.setClickable(true);
        button.setFocusable(true);
        button.setBackground(stateBackground(fill, pressedFill, 0x22101825,
                radiusDp, 0x66FFFFFF, 0x99FFFFFF, 0x33FFFFFF));
        return button;
    }

    private StateListDrawable stateBackground(int normal, int pressed, int disabled,
                                              float radiusDp, int normalStroke,
                                              int pressedStroke, int disabledStroke) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, rounded(disabled, radiusDp, 1, disabledStroke));
        states.addState(new int[]{android.R.attr.state_pressed}, rounded(pressed, radiusDp, 1, pressedStroke));
        states.addState(new int[]{}, rounded(normal, radiusDp, 1, normalStroke));
        return states;
    }

    private GradientDrawable rounded(int color, float radiusDp, int strokeDp, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) {
            drawable.setStroke(dp(strokeDp), strokeColor);
        }
        return drawable;
    }

    private int dp(float value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
