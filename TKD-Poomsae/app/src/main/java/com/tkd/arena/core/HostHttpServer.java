package com.tkd.arena.core;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

/**
 * Embedded LAN HTTP server for the technical desk. It has no Android dependencies and uses
 * standard JDK sockets so it can also be exercised by a plain JVM integration test.
 */
public final class HostHttpServer {
    public static final int MAX_REFEREES = 7;
    public static final int MAX_SPARRING_REFEREES = 3;
    public static final long DEFAULT_DURATION_MS = 90_000L;
    public static final int DEFAULT_PORT = 8080;

    private static final long DISCONNECT_TIMEOUT_NANOS = 2_800_000_000L;
    private static final long REAPER_INTERVAL_MS = 300L;
    private static final int MAX_REQUEST_BODY_BYTES = 8_192;
    private static final Pattern TOKEN_PATTERN = Pattern.compile("[A-Za-z0-9_-]{8,80}");

    public interface Listener {
        void onStateChanged(Snapshot snapshot);

        default void onSparringChanged(SparringSnapshot snapshot) {
        }
    }

    public static final class Resource {
        public final byte[] body;
        public final String contentType;

        public Resource(String body, String contentType) {
            this.body = body.getBytes(StandardCharsets.UTF_8);
            this.contentType = contentType;
        }
    }

    public static final class JudgeView {
        public final int judgeId;
        public final String slot;
        public final boolean submitted;
        public final boolean online;
        public final int standardTenths;
        public final int presentationTenths;

        private JudgeView(Session session, int currentRound) {
            this.judgeId = session.judgeId;
            this.slot = "J" + session.judgeId;
            this.submitted = session.submittedRoundId == currentRound;
            this.online = session.connected;
            this.standardTenths = submitted ? session.standardTenths : -1;
            this.presentationTenths = submitted ? session.presentationTenths : -1;
        }

        private JudgeView(int judgeId, int standardTenths, int presentationTenths) {
            this.judgeId = judgeId;
            this.slot = "J" + judgeId;
            this.submitted = true;
            this.online = false;
            this.standardTenths = standardTenths;
            this.presentationTenths = presentationTenths;
        }
    }

    public static final class RecordedJudgeScore {
        public final int judgeId;
        public final int standardTenths;
        public final int presentationTenths;

        public RecordedJudgeScore(int judgeId, int standardTenths, int presentationTenths) {
            this.judgeId = judgeId;
            this.standardTenths = standardTenths;
            this.presentationTenths = presentationTenths;
        }
    }

    public static final class Snapshot {
        public final String mode;
        public final int roundId;
        public final int matchNumber;
        public final String name;
        public final String unit;
        public final String event;
        public final long durationMs;
        public final int connectedCount;
        public final int maxReferees;
        public final List<JudgeView> onlineJudges;
        public final List<JudgeView> submittedJudges;
        public final boolean allOnlineSubmitted;
        public final int submittedCount;
        public final double averageStandard;
        public final double averagePresentation;
        public final double finalScore;

        private Snapshot(String mode, int roundId, int matchNumber, String name, String unit, String event,
                         long durationMs, int connectedCount, List<JudgeView> onlineJudges,
                         List<JudgeView> submittedJudges, boolean allOnlineSubmitted, int submittedCount,
                         double averageStandard, double averagePresentation, double finalScore) {
            this.mode = mode;
            this.roundId = roundId;
            this.matchNumber = matchNumber;
            this.name = name;
            this.unit = unit;
            this.event = event;
            this.durationMs = durationMs;
            this.connectedCount = connectedCount;
            this.maxReferees = MAX_REFEREES;
            this.onlineJudges = Collections.unmodifiableList(onlineJudges);
            this.submittedJudges = Collections.unmodifiableList(submittedJudges);
            this.allOnlineSubmitted = allOnlineSubmitted;
            this.submittedCount = submittedCount;
            this.averageStandard = averageStandard;
            this.averagePresentation = averagePresentation;
            this.finalScore = finalScore;
        }
    }

    public static final class SparringRoundView {
        public final int roundNumber;
        public final int redScore;
        public final int blueScore;
        public final int redFouls;
        public final int blueFouls;
        public final int redPlus1;
        public final int redPlus2;
        public final int redPlus4;
        public final int bluePlus1;
        public final int bluePlus2;
        public final int bluePlus4;

        public SparringRoundView(int roundNumber, int redScore, int blueScore, int redFouls, int blueFouls,
                                 int redPlus1, int redPlus2, int redPlus4,
                                 int bluePlus1, int bluePlus2, int bluePlus4) {
            this.roundNumber = roundNumber;
            this.redScore = redScore;
            this.blueScore = blueScore;
            this.redFouls = redFouls;
            this.blueFouls = blueFouls;
            this.redPlus1 = redPlus1;
            this.redPlus2 = redPlus2;
            this.redPlus4 = redPlus4;
            this.bluePlus1 = bluePlus1;
            this.bluePlus2 = bluePlus2;
            this.bluePlus4 = bluePlus4;
        }
    }

    public static final class SparringConfig {
        public int matchNumber = 1;
        public long roundDurationMs = 120_000L;
        public long restDurationMs = 60_000L;
        public int totalRounds = 3;
        public int foulLimit = 10;
        public int initialRound = 1;
        public long initialRemainingMs = -1L;
        public String scoringSystem = "total";
        public String ruleMode = "noHead";
        public String weightClass = "";
        public String stage = "";
        public String redName = "";
        public String redUnit = "";
        public String blueName = "";
        public String blueUnit = "";
        public int redScore;
        public int blueScore;
        public int redFouls;
        public int blueFouls;
        public int redPlus1;
        public int redPlus2;
        public int redPlus4;
        public int bluePlus1;
        public int bluePlus2;
        public int bluePlus4;
        public int redRoundScore;
        public int blueRoundScore;
        public int redRoundFouls;
        public int blueRoundFouls;
        public int redRoundPlus1;
        public int redRoundPlus2;
        public int redRoundPlus4;
        public int blueRoundPlus1;
        public int blueRoundPlus2;
        public int blueRoundPlus4;
        public List<SparringRoundView> previousRounds = new ArrayList<>();
    }

    public static final class SparringSnapshot {
        public final String phase;
        public final String winnerSide;
        public final String endReason;
        public final String scoringSystem;
        public final String ruleMode;
        public final String weightClass;
        public final String stage;
        public final String redName;
        public final String redUnit;
        public final String blueName;
        public final String blueUnit;
        public final int matchNumber;
        public final int currentRound;
        public final int totalRounds;
        public final int foulLimit;
        public final int refereeCount;
        public final int maxReferees;
        public final long remainingMs;
        public final long roundDurationMs;
        public final long restDurationMs;
        public final int redScore;
        public final int blueScore;
        public final int redFouls;
        public final int blueFouls;
        public final int redPlus1;
        public final int redPlus2;
        public final int redPlus4;
        public final int bluePlus1;
        public final int bluePlus2;
        public final int bluePlus4;
        public final List<SparringRoundView> rounds;
        public final boolean canScore;

        private SparringSnapshot(SparringState state, int refereeCount) {
            phase = state.phase;
            winnerSide = state.winnerSide;
            endReason = state.endReason;
            scoringSystem = state.scoringSystem;
            ruleMode = state.ruleMode;
            weightClass = state.weightClass;
            stage = state.stage;
            redName = state.redName;
            redUnit = state.redUnit;
            blueName = state.blueName;
            blueUnit = state.blueUnit;
            matchNumber = state.matchNumber;
            currentRound = state.currentRound;
            totalRounds = state.totalRounds;
            foulLimit = state.foulLimit;
            this.refereeCount = refereeCount;
            maxReferees = MAX_SPARRING_REFEREES;
            remainingMs = Math.max(0L, state.remainingMs);
            roundDurationMs = state.roundDurationMs;
            restDurationMs = state.restDurationMs;
            redScore = state.redScore;
            blueScore = state.blueScore;
            redFouls = state.redFouls;
            blueFouls = state.blueFouls;
            redPlus1 = state.redPlus1;
            redPlus2 = state.redPlus2;
            redPlus4 = state.redPlus4;
            bluePlus1 = state.bluePlus1;
            bluePlus2 = state.bluePlus2;
            bluePlus4 = state.bluePlus4;
            rounds = Collections.unmodifiableList(new ArrayList<>(state.rounds));
            canScore = "running".equals(phase) && refereeCount >= 2;
        }
    }

    private static final class PressMark {
        final int judgeId;
        final long timestampNanos;

        PressMark(int judgeId, long timestampNanos) {
            this.judgeId = judgeId;
            this.timestampNanos = timestampNanos;
        }
    }

    private static final class SparringState {
        String phase = "ready";
        String winnerSide = "";
        String endReason = "";
        String scoringSystem = "total";
        String ruleMode = "noHead";
        String weightClass = "";
        String stage = "";
        String redName = "";
        String redUnit = "";
        String blueName = "";
        String blueUnit = "";
        int matchNumber = 1;
        int currentRound = 1;
        int totalRounds = 3;
        int foulLimit = 10;
        long remainingMs = 120_000L;
        long roundDurationMs = 120_000L;
        long restDurationMs = 60_000L;
        int redScore;
        int blueScore;
        int redFouls;
        int blueFouls;
        int redPlus1;
        int redPlus2;
        int redPlus4;
        int bluePlus1;
        int bluePlus2;
        int bluePlus4;
        int redRoundScore;
        int blueRoundScore;
        int redRoundFouls;
        int blueRoundFouls;
        int redRoundPlus1;
        int redRoundPlus2;
        int redRoundPlus4;
        int blueRoundPlus1;
        int blueRoundPlus2;
        int blueRoundPlus4;
        boolean completed;
        final List<SparringRoundView> rounds = new ArrayList<>();
        final long[] lastPressNanos = new long[MAX_SPARRING_REFEREES * 2 * 3];
        final List<List<PressMark>> pendingPresses = new ArrayList<>();

        SparringState() {
            for (int i = 0; i < 2 * 3; i++) {
                pendingPresses.add(new ArrayList<>());
            }
        }
    }

    private static final class Session {
        final int judgeId;
        String token;
        boolean connected;
        long lastSeenNanos;
        int submittedRoundId = -1;
        int standardTenths;
        int presentationTenths;

        Session(int judgeId, String token, long lastSeenNanos) {
            this.judgeId = judgeId;
            this.token = token;
            this.connected = true;
            this.lastSeenNanos = lastSeenNanos;
        }
    }

    private static final class Request {
        final String method;
        final String path;
        final String query;
        final Map<String, String> headers;
        final byte[] body;

        Request(String method, String path, String query, Map<String, String> headers, byte[] body) {
            this.method = method;
            this.path = path;
            this.query = query;
            this.headers = headers;
            this.body = body;
        }
    }

    private static final class Response {
        final int status;
        final String contentType;
        final byte[] body;

        Response(int status, String contentType, byte[] body) {
            this.status = status;
            this.contentType = contentType;
            this.body = body;
        }
    }

    private final Object lock = new Object();
    private final int preferredPort;
    private final Map<String, Resource> resources;
    private final Listener listener;
    private final Session[] sessions = new Session[MAX_REFEREES];
    private final AtomicBoolean running = new AtomicBoolean(false);

    private ServerSocket serverSocket;
    private ExecutorService clientPool;
    private ScheduledExecutorService reaper;
    private Thread acceptThread;
    private int port = -1;

    private final String instanceId = UUID.randomUUID().toString().replace("-", "");
    private String mode = "poomsae";
    private int roundId = 1;
    private int matchNumber = 1;
    private String contestantName = "";
    private String contestantUnit = "";
    private String contestantEvent = "";
    private long durationMs = DEFAULT_DURATION_MS;
    private final List<RecordedJudgeScore> restoredScores = new ArrayList<>();
    private final SparringState sparring = new SparringState();

    public HostHttpServer(int preferredPort, Map<String, Resource> resources, Listener listener) {
        this.preferredPort = preferredPort > 0 ? preferredPort : DEFAULT_PORT;
        this.resources = resources == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(resources));
        this.listener = listener;
    }

    /** Binds the first available port in the preferred range and starts accepting clients. */
    public void start() throws IOException {
        synchronized (lock) {
            if (running.get()) {
                return;
            }
            ServerSocket bound = bindAvailableSocket();
            serverSocket = bound;
            port = bound.getLocalPort();
            running.set(true);
            clientPool = Executors.newCachedThreadPool(daemonFactory("tkd-http-"));
            reaper = Executors.newSingleThreadScheduledExecutor(daemonFactory("tkd-reaper-"));
            reaper.scheduleWithFixedDelay(this::reapDisconnectedClients,
                    REAPER_INTERVAL_MS, REAPER_INTERVAL_MS, TimeUnit.MILLISECONDS);
            acceptThread = new Thread(this::acceptLoop, "tkd-accept-loop");
            acceptThread.setDaemon(true);
            acceptThread.start();
        }
        notifyStateChanged();
    }

    public void stop() {
        ServerSocket socketToClose;
        ExecutorService poolToStop;
        ScheduledExecutorService reaperToStop;
        Thread threadToStop;
        synchronized (lock) {
            if (!running.getAndSet(false)) {
                return;
            }
            socketToClose = serverSocket;
            poolToStop = clientPool;
            reaperToStop = reaper;
            threadToStop = acceptThread;
            serverSocket = null;
            clientPool = null;
            reaper = null;
            acceptThread = null;
            port = -1;
        }
        closeQuietly(socketToClose);
        if (threadToStop != null) {
            threadToStop.interrupt();
        }
        if (reaperToStop != null) {
            reaperToStop.shutdownNow();
        }
        if (poolToStop != null) {
            poolToStop.shutdownNow();
        }
    }

    public boolean isRunning() {
        return running.get();
    }

    public int getPort() {
        synchronized (lock) {
            return port;
        }
    }

    public Snapshot getSnapshot() {
        synchronized (lock) {
            return snapshotLocked();
        }
    }

    public Snapshot setMode(String newMode) {
        synchronized (lock) {
            if ("idle".equals(newMode) || "sparring".equals(newMode)) {
                mode = newMode;
            } else {
                mode = "poomsae";
            }
            notifyLocked();
            return snapshotLocked();
        }
    }

    public Snapshot updateContestant(String name, String unit, String event) {
        synchronized (lock) {
            contestantName = safeText(name);
            contestantUnit = safeText(unit);
            contestantEvent = safeText(event);
            notifyLocked();
            return snapshotLocked();
        }
    }

    public Snapshot setDurationMs(long newDurationMs) {
        synchronized (lock) {
            durationMs = Math.max(1_000L, Math.min(5_999_000L, newDurationMs));
            notifyLocked();
            return snapshotLocked();
        }
    }

    /** Starts a fresh scoring round; previous judge submissions no longer count. */
    public Snapshot resetRound() {
        synchronized (lock) {
            roundId++;
            restoredScores.clear();
            notifyLocked();
            return snapshotLocked();
        }
    }

    /** Resets judge submissions and publishes the display number ("场次 001") for the new match. */
    public Snapshot resetRound(int newMatchNumber) {
        synchronized (lock) {
            roundId++;
            matchNumber = Math.max(1, newMatchNumber);
            restoredScores.clear();
            notifyLocked();
            return snapshotLocked();
        }
    }

    /**
     * Reopens an archived poomsae bout without losing its submitted judge scores. Connected
     * sessions that still occupy the same J-slot inherit the recorded values and stay locked;
     * missing slots remain visible as archived score cards until the host resets the round.
     */
    public Snapshot restoreRound(int newMatchNumber, List<RecordedJudgeScore> scores) {
        synchronized (lock) {
            roundId++;
            matchNumber = Math.max(1, newMatchNumber);
            restoredScores.clear();
            RecordedJudgeScore[] byJudge = new RecordedJudgeScore[MAX_REFEREES + 1];
            if (scores != null) {
                for (RecordedJudgeScore score : scores) {
                    if (score == null || score.judgeId < 1 || score.judgeId > MAX_REFEREES
                            || score.standardTenths < 0 || score.standardTenths > 40
                            || score.presentationTenths < 0 || score.presentationTenths > 60) {
                        continue;
                    }
                    byJudge[score.judgeId] = new RecordedJudgeScore(score.judgeId,
                            score.standardTenths, score.presentationTenths);
                }
            }
            for (int i = 1; i <= MAX_REFEREES; i++) {
                RecordedJudgeScore score = byJudge[i];
                if (score == null) {
                    continue;
                }
                restoredScores.add(score);
                Session session = sessions[i - 1];
                if (session != null) {
                    applyRestoredScoreLocked(session, score);
                }
            }
            notifyLocked();
            return snapshotLocked();
        }
    }

    public Snapshot setMatchNumber(int newMatchNumber) {
        synchronized (lock) {
            matchNumber = Math.max(1, newMatchNumber);
            notifyLocked();
            return snapshotLocked();
        }
    }

    /** Semantic alias used by the technical desk when advancing to the next contestant. */
    public Snapshot nextRound() {
        return resetRound();
    }

    public SparringSnapshot configureSparringMatch(SparringConfig config) {
        synchronized (lock) {
            SparringConfig c = config == null ? new SparringConfig() : config;
            synchronized (sparring) {
                sparring.phase = "ready";
                sparring.winnerSide = "";
                sparring.endReason = "";
                sparring.scoringSystem = "total";
                sparring.ruleMode = "noHead";
                sparring.weightClass = safeText(c.weightClass);
                sparring.stage = safeText(c.stage);
                sparring.redName = safeText(c.redName);
                sparring.redUnit = safeText(c.redUnit);
                sparring.blueName = safeText(c.blueName);
                sparring.blueUnit = safeText(c.blueUnit);
                sparring.matchNumber = Math.max(1, c.matchNumber);
                sparring.currentRound = Math.max(1, Math.min(c.totalRounds, c.initialRound));
                sparring.totalRounds = Math.max(1, Math.min(15, c.totalRounds));
                sparring.foulLimit = Math.max(1, Math.min(99, c.foulLimit));
                sparring.roundDurationMs = Math.max(1_000L, Math.min(5_999_000L, c.roundDurationMs));
                sparring.restDurationMs = Math.max(0L, Math.min(5_999_000L, c.restDurationMs));
                sparring.remainingMs = c.initialRemainingMs < 0L
                        ? sparring.roundDurationMs
                        : Math.max(0L, Math.min(sparring.roundDurationMs, c.initialRemainingMs));
                sparring.redScore = Math.max(0, c.redScore);
                sparring.blueScore = Math.max(0, c.blueScore);
                sparring.redFouls = Math.max(0, c.redFouls);
                sparring.blueFouls = Math.max(0, c.blueFouls);
                sparring.redPlus1 = Math.max(0, c.redPlus1);
                sparring.redPlus2 = Math.max(0, c.redPlus2);
                sparring.redPlus4 = Math.max(0, c.redPlus4);
                sparring.bluePlus1 = Math.max(0, c.bluePlus1);
                sparring.bluePlus2 = Math.max(0, c.bluePlus2);
                sparring.bluePlus4 = Math.max(0, c.bluePlus4);
                clearRoundAccumulatorsLocked();
                sparring.redRoundScore = Math.max(0, c.redRoundScore);
                sparring.blueRoundScore = Math.max(0, c.blueRoundScore);
                sparring.redRoundFouls = Math.max(0, c.redRoundFouls);
                sparring.blueRoundFouls = Math.max(0, c.blueRoundFouls);
                sparring.redRoundPlus1 = Math.max(0, c.redRoundPlus1);
                sparring.redRoundPlus2 = Math.max(0, c.redRoundPlus2);
                sparring.redRoundPlus4 = Math.max(0, c.redRoundPlus4);
                sparring.blueRoundPlus1 = Math.max(0, c.blueRoundPlus1);
                sparring.blueRoundPlus2 = Math.max(0, c.blueRoundPlus2);
                sparring.blueRoundPlus4 = Math.max(0, c.blueRoundPlus4);
                clearPressWindowsLocked();
                sparring.rounds.clear();
                if (c.previousRounds != null) {
                    sparring.rounds.addAll(c.previousRounds);
                }
                sparring.completed = false;
                notifySparringLocked();
            }
            return new SparringSnapshot(sparring, connectedSparringRefereesLocked());
        }
    }

    public SparringSnapshot updateSparringClock(String phase, int currentRound, long remainingMs) {
        synchronized (lock) {
            synchronized (sparring) {
                if (phase != null) {
                    sparring.phase = phase;
                }
                sparring.currentRound = Math.max(1, Math.min(sparring.totalRounds, currentRound));
                sparring.remainingMs = Math.max(0L, remainingMs);
            }
            return new SparringSnapshot(sparring, connectedSparringRefereesLocked());
        }
    }

    public SparringSnapshot finishSparringRound() {
        synchronized (lock) {
            synchronized (sparring) {
                sparring.rounds.add(new SparringRoundView(sparring.currentRound,
                        sparring.redRoundScore, sparring.blueRoundScore,
                        sparring.redRoundFouls, sparring.blueRoundFouls,
                        sparring.redRoundPlus1, sparring.redRoundPlus2, sparring.redRoundPlus4,
                        sparring.blueRoundPlus1, sparring.blueRoundPlus2, sparring.blueRoundPlus4));
                clearRoundAccumulatorsLocked();
                clearPressWindowsLocked();
                notifySparringLocked();
            }
            return new SparringSnapshot(sparring, connectedSparringRefereesLocked());
        }
    }

    public SparringSnapshot startNextSparringRound() {
        synchronized (lock) {
            synchronized (sparring) {
                sparring.currentRound = Math.min(sparring.totalRounds, sparring.currentRound + 1);
                sparring.phase = "ready";
                sparring.remainingMs = sparring.roundDurationMs;
                sparring.winnerSide = "";
                sparring.endReason = "";
                clearRoundAccumulatorsLocked();
                clearPressWindowsLocked();
                notifySparringLocked();
            }
            return new SparringSnapshot(sparring, connectedSparringRefereesLocked());
        }
    }

    public SparringSnapshot resetSparring(String scope) {
        synchronized (lock) {
            synchronized (sparring) {
                if ("round".equals(scope)) {
                    sparring.redScore = Math.max(0, sparring.redScore - sparring.redRoundScore);
                    sparring.blueScore = Math.max(0, sparring.blueScore - sparring.blueRoundScore);
                    sparring.redFouls = Math.max(0, sparring.redFouls - sparring.redRoundFouls);
                    sparring.blueFouls = Math.max(0, sparring.blueFouls - sparring.blueRoundFouls);
                    sparring.redPlus1 = Math.max(0, sparring.redPlus1 - sparring.redRoundPlus1);
                    sparring.redPlus2 = Math.max(0, sparring.redPlus2 - sparring.redRoundPlus2);
                    sparring.redPlus4 = Math.max(0, sparring.redPlus4 - sparring.redRoundPlus4);
                    sparring.bluePlus1 = Math.max(0, sparring.bluePlus1 - sparring.blueRoundPlus1);
                    sparring.bluePlus2 = Math.max(0, sparring.bluePlus2 - sparring.blueRoundPlus2);
                    sparring.bluePlus4 = Math.max(0, sparring.bluePlus4 - sparring.blueRoundPlus4);
                } else {
                    sparring.currentRound = 1;
                    sparring.redScore = 0;
                    sparring.blueScore = 0;
                    sparring.redFouls = 0;
                    sparring.blueFouls = 0;
                    sparring.redPlus1 = 0;
                    sparring.redPlus2 = 0;
                    sparring.redPlus4 = 0;
                    sparring.bluePlus1 = 0;
                    sparring.bluePlus2 = 0;
                    sparring.bluePlus4 = 0;
                    sparring.rounds.clear();
                }
                clearRoundAccumulatorsLocked();
                clearPressWindowsLocked();
                sparring.phase = "ready";
                sparring.remainingMs = sparring.roundDurationMs;
                sparring.winnerSide = "";
                sparring.endReason = "";
                sparring.completed = false;
                notifySparringLocked();
            }
            return new SparringSnapshot(sparring, connectedSparringRefereesLocked());
        }
    }

    public SparringSnapshot endSparringMatch(String winnerSide, String endReason) {
        synchronized (lock) {
            synchronized (sparring) {
                appendCurrentRoundIfMissingLocked();
                sparring.phase = "ended";
                sparring.winnerSide = "red".equals(winnerSide) ? "red" : "blue";
                sparring.endReason = safeText(endReason);
                sparring.completed = true;
                clearPressWindowsLocked();
                notifySparringLocked();
            }
            return new SparringSnapshot(sparring, connectedSparringRefereesLocked());
        }
    }

    public SparringSnapshot addSparringFoul(String side) {
        synchronized (lock) {
            synchronized (sparring) {
                boolean red = "red".equals(side);
                // Fouls are recorded while the clock is stopped (before start or paused),
                // never while the round clock is flowing.
                if (!"ready".equals(sparring.phase) && !"paused".equals(sparring.phase)) {
                    return new SparringSnapshot(sparring, connectedSparringRefereesLocked());
                }
                if (red) {
                    sparring.redFouls++;
                    sparring.redRoundFouls++;
                    sparring.blueScore++;
                    sparring.blueRoundScore++;
                    if (sparring.redFouls >= sparring.foulLimit) {
                        appendCurrentRoundIfMissingLocked();
                        sparring.phase = "ended";
                        sparring.winnerSide = "blue";
                        sparring.endReason = "foul_limit";
                        sparring.completed = true;
                    }
                } else {
                    sparring.blueFouls++;
                    sparring.blueRoundFouls++;
                    sparring.redScore++;
                    sparring.redRoundScore++;
                    if (sparring.blueFouls >= sparring.foulLimit) {
                        appendCurrentRoundIfMissingLocked();
                        sparring.phase = "ended";
                        sparring.winnerSide = "red";
                        sparring.endReason = "foul_limit";
                        sparring.completed = true;
                    }
                }
                clearPressWindowsLocked();
                notifySparringLocked();
            }
            return new SparringSnapshot(sparring, connectedSparringRefereesLocked());
        }
    }

    public SparringSnapshot getSparringSnapshot() {
        synchronized (lock) {
            synchronized (sparring) {
                return new SparringSnapshot(sparring, connectedSparringRefereesLocked());
            }
        }
    }

    private int maxRefereesForModeLocked() {
        return "sparring".equals(mode) ? MAX_SPARRING_REFEREES : MAX_REFEREES;
    }

    private int connectedSparringRefereesLocked() {
        int count = 0;
        for (int i = 0; i < MAX_SPARRING_REFEREES; i++) {
            if (sessions[i] != null && sessions[i].connected) {
                count++;
            }
        }
        return count;
    }

    private void appendCurrentRoundIfMissingLocked() {
        boolean present = false;
        for (SparringRoundView round : sparring.rounds) {
            if (round.roundNumber == sparring.currentRound) {
                present = true;
                break;
            }
        }
        if (!present) {
            sparring.rounds.add(new SparringRoundView(sparring.currentRound,
                    sparring.redRoundScore, sparring.blueRoundScore,
                    sparring.redRoundFouls, sparring.blueRoundFouls,
                    sparring.redRoundPlus1, sparring.redRoundPlus2, sparring.redRoundPlus4,
                    sparring.blueRoundPlus1, sparring.blueRoundPlus2, sparring.blueRoundPlus4));
        }
        clearRoundAccumulatorsLocked();
    }

    private void clearRoundAccumulatorsLocked() {
        sparring.redRoundScore = 0;
        sparring.blueRoundScore = 0;
        sparring.redRoundFouls = 0;
        sparring.blueRoundFouls = 0;
        sparring.redRoundPlus1 = 0;
        sparring.redRoundPlus2 = 0;
        sparring.redRoundPlus4 = 0;
        sparring.blueRoundPlus1 = 0;
        sparring.blueRoundPlus2 = 0;
        sparring.blueRoundPlus4 = 0;
    }

    private void clearPressWindowsLocked() {
        for (List<PressMark> pending : sparring.pendingPresses) {
            pending.clear();
        }
        for (int i = 0; i < sparring.lastPressNanos.length; i++) {
            sparring.lastPressNanos[i] = 0L;
        }
    }

    private void notifySparringLocked() {
        if (listener != null) {
            listener.onSparringChanged(new SparringSnapshot(sparring, connectedSparringRefereesLocked()));
        }
    }

    private static int pointIndexFor(int points) {
        return points == 4 ? 0 : (points == 2 ? 1 : 2);
    }

    private String sparringStateJsonLocked(Session viewer) {
        if (!"sparring".equals(mode)) {
            return "null";
        }
        SparringSnapshot s = new SparringSnapshot(sparring, connectedSparringRefereesLocked());
        StringBuilder json = new StringBuilder();
        json.append('{')
                .append("\"phase\":").append(Json.quote(s.phase))
                .append(",\"winnerSide\":").append(Json.quote(s.winnerSide))
                .append(",\"endReason\":").append(Json.quote(s.endReason))
                .append(",\"scoringSystem\":").append(Json.quote(s.scoringSystem))
                .append(",\"ruleMode\":").append(Json.quote(s.ruleMode))
                .append(",\"weightClass\":").append(Json.quote(s.weightClass))
                .append(",\"stage\":").append(Json.quote(s.stage))
                .append(",\"redName\":").append(Json.quote(s.redName))
                .append(",\"redUnit\":").append(Json.quote(s.redUnit))
                .append(",\"blueName\":").append(Json.quote(s.blueName))
                .append(",\"blueUnit\":").append(Json.quote(s.blueUnit))
                .append(",\"currentRound\":").append(s.currentRound)
                .append(",\"totalRounds\":").append(s.totalRounds)
                .append(",\"foulLimit\":").append(s.foulLimit)
                .append(",\"remainingMs\":").append(s.remainingMs)
                .append(",\"roundDurationMs\":").append(s.roundDurationMs)
                .append(",\"restDurationMs\":").append(s.restDurationMs)
                .append(",\"redScore\":").append(s.redScore)
                .append(",\"blueScore\":").append(s.blueScore)
                .append(",\"redFouls\":").append(s.redFouls)
                .append(",\"blueFouls\":").append(s.blueFouls)
                .append(",\"redPlus1\":").append(s.redPlus1)
                .append(",\"redPlus2\":").append(s.redPlus2)
                .append(",\"redPlus4\":").append(s.redPlus4)
                .append(",\"bluePlus1\":").append(s.bluePlus1)
                .append(",\"bluePlus2\":").append(s.bluePlus2)
                .append(",\"bluePlus4\":").append(s.bluePlus4)
                .append(",\"refereeCount\":").append(s.refereeCount)
                .append(",\"maxReferees\":").append(s.maxReferees)
                .append(",\"canScore\":").append(s.canScore)
                .append(",\"eligible\":").append(viewer.judgeId <= MAX_SPARRING_REFEREES)
                .append('}');
        return json.toString();
    }

    private ServerSocket bindAvailableSocket() throws IOException {
        IOException lastError = null;
        for (int offset = 0; offset <= 10; offset++) {
            int candidatePort = preferredPort + offset;
            if (candidatePort > 65_535) {
                break;
            }
            ServerSocket candidate = new ServerSocket();
            try {
                candidate.setReuseAddress(true);
                candidate.bind(new InetSocketAddress(candidatePort));
                return candidate;
            } catch (BindException e) {
                lastError = e;
                closeQuietly(candidate);
            } catch (IOException e) {
                closeQuietly(candidate);
                throw e;
            }
        }
        throw new IOException("端口 " + preferredPort + "-" + (preferredPort + 10) + " 均不可用", lastError);
    }

    private void acceptLoop() {
        while (running.get()) {
            try {
                final Socket socket = serverSocket.accept();
                socket.setSoTimeout(5_000);
                socket.setTcpNoDelay(true);
                clientPool.execute(() -> handleSocket(socket));
            } catch (IOException e) {
                if (!running.get()) {
                    return;
                }
            } catch (RuntimeException e) {
                if (!running.get()) {
                    return;
                }
            }
        }
    }

    private void handleSocket(Socket socket) {
        try (Socket ignored = socket) {
            InputStream input = new BufferedInputStream(socket.getInputStream());
            OutputStream output = socket.getOutputStream();
            Request request;
            try {
                request = readRequest(input);
            } catch (IllegalArgumentException badRequest) {
                writeResponse(output, jsonError(400, "BAD_REQUEST", "请求格式无效"));
                return;
            }
            if (request == null) {
                return;
            }
            Response response;
            try {
                response = route(request);
            } catch (RuntimeException unexpected) {
                response = jsonError(500, "SERVER_ERROR", "主机处理请求时发生错误");
            }
            writeResponse(output, response);
        } catch (IOException ignored) {
            // A phone browser can close a connection at any time; this is not an error state.
        }
    }

    private Response route(Request request) {
        if ("OPTIONS".equals(request.method)) {
            return new Response(204, "text/plain; charset=utf-8", new byte[0]);
        }
        if ("/api/join".equals(request.path)) {
            if (!"POST".equals(request.method)) {
                return jsonError(405, "METHOD_NOT_ALLOWED", "请使用 POST");
            }
            return handleJoin(request);
        }
        if ("/api/state".equals(request.path)) {
            if (!"GET".equals(request.method)) {
                return jsonError(405, "METHOD_NOT_ALLOWED", "请使用 GET");
            }
            return handleState(request);
        }
        if ("/api/submit".equals(request.path)) {
            if (!"POST".equals(request.method)) {
                return jsonError(405, "METHOD_NOT_ALLOWED", "请使用 POST");
            }
            return handleSubmit(request);
        }
        if ("/api/sparring/press".equals(request.path)) {
            if (!"POST".equals(request.method)) {
                return jsonError(405, "METHOD_NOT_ALLOWED", "请使用 POST");
            }
            return handleSparringPress(request);
        }
        if (!"GET".equals(request.method) && !"HEAD".equals(request.method)) {
            return jsonError(405, "METHOD_NOT_ALLOWED", "不支持的请求方法");
        }
        String resourcePath;
        if ("/".equals(request.path) || "/index.html".equals(request.path)) {
            resourcePath = "/referee.html";
        } else if ("/sparring".equals(request.path) || "/sparring.html".equals(request.path)) {
            resourcePath = "/sparring.html";
        } else {
            resourcePath = request.path;
        }
        if ("/favicon.ico".equals(resourcePath)) {
            return new Response(204, "image/x-icon", new byte[0]);
        }
        Resource resource = resources.get(resourcePath);
        if (resource == null) {
            return jsonError(404, "NOT_FOUND", "页面不存在");
        }
        return new Response(200, resource.contentType, resource.body);
    }

    private Response handleJoin(Request request) {
        Map<String, Object> body;
        try {
            body = Json.parseObject(new String(request.body, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            return jsonError(400, "BAD_JSON", "请求内容不是有效的 JSON");
        }
        String token = validToken(Json.asString(body.get("token")));
        if (token == null) {
            return jsonError(400, "INVALID_TOKEN", "裁判设备标识无效");
        }
        synchronized (lock) {
            long now = System.nanoTime();
            boolean changed = false;
            Session session = findByTokenLocked(token);
            if (session == null) {
                int limit = maxRefereesForModeLocked();
                session = allocateSessionLocked(token, now, limit);
                if (session == null) {
                    return jsonError(409, "FULL", "裁判席位已满（本场最多 " + limit + " 位）");
                }
                changed = true;
            } else {
                if (!session.connected) {
                    session.connected = true;
                    changed = true;
                }
                session.lastSeenNanos = now;
            }
            if ("poomsae".equals(mode) && adoptRestoredScoreLocked(session)) {
                changed = true;
            }
            Response response = judgeStateResponseLocked(200, session, null);
            if (changed) {
                notifyLocked();
            }
            return response;
        }
    }

    private Response handleState(Request request) {
        String token = validToken(queryParameter(request.query, "token"));
        if (token == null) {
            return jsonError(400, "INVALID_TOKEN", "裁判设备标识无效");
        }
        synchronized (lock) {
            Session session = findByTokenLocked(token);
            if (session == null) {
                return jsonError(404, "NOT_JOINED", "尚未加入主机，请重新连接");
            }
            boolean changed = !session.connected;
            session.connected = true;
            session.lastSeenNanos = System.nanoTime();
            Response response = judgeStateResponseLocked(200, session, null);
            if (changed) {
                notifyLocked();
            }
            return response;
        }
    }

    private Response handleSubmit(Request request) {
        Map<String, Object> body;
        try {
            body = Json.parseObject(new String(request.body, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            return jsonError(400, "BAD_JSON", "请求内容不是有效的 JSON");
        }
        String token = validToken(Json.asString(body.get("token")));
        Long submittedRound = Json.asLong(body.get("roundId"));
        Long standard = Json.asLong(body.get("standardTenths"));
        Long presentation = Json.asLong(body.get("presentationTenths"));
        if (token == null) {
            return jsonError(400, "INVALID_TOKEN", "裁判设备标识无效");
        }
        if (submittedRound == null || standard == null || presentation == null) {
            return jsonError(400, "INVALID_SCORE", "评分数据不完整");
        }
        if (standard < 0 || standard > 40 || presentation < 0 || presentation > 60) {
            return jsonError(400, "INVALID_SCORE", "分数超出允许范围");
        }
        synchronized (lock) {
            if ("sparring".equals(mode)) {
                return jsonError(409, "WRONG_MODE", "当前为竞技比赛，请使用竞技计分按键");
            }
            long now = System.nanoTime();
            Session session = findByTokenLocked(token);
            if (session == null) {
                return jsonError(404, "NOT_JOINED", "尚未加入主机，请重新连接");
            }
            boolean becameConnected = !session.connected;
            session.connected = true;
            session.lastSeenNanos = now;

            if (submittedRound != roundId) {
                if (becameConnected) {
                    notifyLocked();
                }
                return judgeStateResponseLocked(409, session, "STALE_ROUND",
                        "主机已刷新本轮，请按最新状态重新评分");
            }
            if (session.submittedRoundId == roundId) {
                if (becameConnected) {
                    notifyLocked();
                }
                return judgeStateResponseLocked(409, session, "ALREADY_SUBMITTED",
                        "本轮已经提交，请等待主机刷新");
            }

            session.submittedRoundId = roundId;
            session.standardTenths = standard.intValue();
            session.presentationTenths = presentation.intValue();
            notifyLocked();
            return judgeStateResponseLocked(200, session, null);
        }
    }

    private Response handleSparringPress(Request request) {
        Map<String, Object> body;
        try {
            body = Json.parseObject(new String(request.body, StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            return jsonError(400, "BAD_JSON", "请求内容不是有效的 JSON");
        }
        String token = validToken(Json.asString(body.get("token")));
        String side = Json.asString(body.get("side"));
        Long pointsLong = Json.asLong(body.get("points"));
        if (token == null) {
            return jsonError(400, "INVALID_TOKEN", "裁判设备标识无效");
        }
        if (!"red".equals(side) && !"blue".equals(side)) {
            return jsonError(400, "INVALID_SIDE", "得分方无效");
        }
        if (pointsLong == null || (pointsLong != 1 && pointsLong != 2 && pointsLong != 4)) {
            return jsonError(400, "INVALID_POINTS", "竞技按键分值无效");
        }
        final int points = pointsLong.intValue();
        final int sideIndex = "red".equals(side) ? 0 : 1;
        final int pointIndex = pointIndexFor(points);

        synchronized (lock) {
            if (!"sparring".equals(mode)) {
                return jsonError(409, "WRONG_MODE", "主机当前不在竞技比赛");
            }
            Session session = findByTokenLocked(token);
            if (session == null) {
                return jsonError(404, "NOT_JOINED", "尚未加入主机，请重新连接");
            }
            boolean becameConnected = !session.connected;
            session.connected = true;
            session.lastSeenNanos = System.nanoTime();
            if (becameConnected) {
                notifySparringLocked();
            }
            if (session.judgeId > MAX_SPARRING_REFEREES) {
                return sparringPressResponseLocked(403, session, false, false, "NOT_ELIGIBLE",
                        "当前竞技比赛仅支持 J1–J3 上场");
            }
            synchronized (sparring) {
                if (!"running".equals(sparring.phase)) {
                    return sparringPressResponseLocked(409, session, false, false, "SP_LOCKED",
                            "当前不是比赛进行阶段，评分按键已锁定");
                }
                long now = System.nanoTime();
                int cooldownKey = (session.judgeId - 1) * 6 + sideIndex * 3 + pointIndex;
                if (sparring.lastPressNanos[cooldownKey] > 0L
                        && now - sparring.lastPressNanos[cooldownKey] < 500_000_000L) {
                    return sparringPressResponseLocked(409, session, false, false, "COOLDOWN",
                            "该按钮正在冷却（0.5秒）");
                }
                sparring.lastPressNanos[cooldownKey] = now;

                List<PressMark> pending = sparring.pendingPresses.get(sideIndex * 3 + pointIndex);
                for (int i = pending.size() - 1; i >= 0; i--) {
                    if (now - pending.get(i).timestampNanos > 500_000_000L
                            || pending.get(i).judgeId == session.judgeId) {
                        pending.remove(i);
                    }
                }
                pending.add(new PressMark(session.judgeId, now));
                boolean awarded = pending.size() >= 2;
                if (awarded) {
                    if (sideIndex == 0) {
                        sparring.redScore += points;
                        sparring.redRoundScore += points;
                        if (points == 1) {
                            sparring.redPlus1++;
                            sparring.redRoundPlus1++;
                        } else if (points == 2) {
                            sparring.redPlus2++;
                            sparring.redRoundPlus2++;
                        } else {
                            sparring.redPlus4++;
                            sparring.redRoundPlus4++;
                        }
                    } else {
                        sparring.blueScore += points;
                        sparring.blueRoundScore += points;
                        if (points == 1) {
                            sparring.bluePlus1++;
                            sparring.blueRoundPlus1++;
                        } else if (points == 2) {
                            sparring.bluePlus2++;
                            sparring.blueRoundPlus2++;
                        } else {
                            sparring.bluePlus4++;
                            sparring.blueRoundPlus4++;
                        }
                    }
                    pending.clear();
                    notifySparringLocked();
                }
                return sparringPressResponseLocked(200, session, true, awarded, null, null);
            }
        }
    }

    private Response sparringPressResponseLocked(int status, Session viewer, boolean accepted,
                                                  boolean awarded, String code, String message) {
        StringBuilder json = new StringBuilder();
        json.append("{\"ok\":").append(code == null).append(",\"accepted\":").append(accepted)
                .append(",\"awarded\":").append(awarded);
        if (code != null) {
            json.append(",\"code\":").append(Json.quote(code))
                    .append(",\"message\":").append(Json.quote(message));
        }
        json.append(",\"state\":").append(judgeStateJsonLocked(viewer)).append('}');
        return jsonResponse(status, json.toString());
    }

    private Response judgeStateResponseLocked(int status, Session viewer, String ignored) {
        return judgeStateResponseLocked(status, viewer, null, null);
    }

    private Response judgeStateResponseLocked(int status, Session viewer) {
        return judgeStateResponseLocked(status, viewer, null, null);
    }

    private Response judgeStateResponseLocked(int status, Session viewer, String errorCode, String errorMessage) {
        String state = judgeStateJsonLocked(viewer);
        if (errorCode == null) {
            return jsonResponse(status, "{\"ok\":true,\"state\":" + state + "}");
        }
        return jsonResponse(status, "{\"ok\":false,\"code\":" + Json.quote(errorCode)
                + ",\"message\":" + Json.quote(errorMessage) + ",\"state\":" + state + "}");
    }

    private String judgeStateJsonLocked(Session viewer) {
        boolean mine = viewer.submittedRoundId == roundId;
        int onlineCount = connectedCountLocked();
        int submittedCount = submittedCountLocked();
        boolean allOnline = allOnlineSubmittedLocked();
        return "{"
                + "\"instanceId\":" + Json.quote(instanceId)
                + ",\"mode\":" + Json.quote(mode)
                + ",\"roundId\":" + roundId
                + ",\"matchNumber\":" + matchNumber
                + ",\"contestant\":{\"name\":" + Json.quote(contestantName)
                + ",\"unit\":" + Json.quote(contestantUnit)
                + ",\"event\":" + Json.quote(contestantEvent) + "}"
                + ",\"you\":{\"judgeId\":" + viewer.judgeId
                + ",\"slot\":" + Json.quote("J" + viewer.judgeId)
                + ",\"submitted\":" + mine
                + ",\"standardTenths\":" + (mine ? viewer.standardTenths : -1)
                + ",\"presentationTenths\":" + (mine ? viewer.presentationTenths : -1) + "}"
                + ",\"onlineCount\":" + onlineCount
                + ",\"submittedCount\":" + submittedCount
                + ",\"allOnlineSubmitted\":" + allOnline
                + ",\"sparring\":" + sparringStateJsonLocked(viewer)
                + "}";
    }

    private Session findByTokenLocked(String token) {
        for (Session session : sessions) {
            if (session != null && session.token.equals(token)) {
                return session;
            }
        }
        return null;
    }

    private Session allocateSessionLocked(String token, long now, int limit) {
        for (int i = 0; i < limit; i++) {
            if (sessions[i] == null) {
                Session created = new Session(i + 1, token, now);
                sessions[i] = created;
                return created;
            }
        }

        int victimIndex = -1;
        Session victim = null;
        for (int i = 0; i < limit; i++) {
            Session candidate = sessions[i];
            if (candidate == null || candidate.connected) {
                continue;
            }
            if (now - candidate.lastSeenNanos < DISCONNECT_TIMEOUT_NANOS) {
                continue;
            }
            boolean candidateSubmitted = candidate.submittedRoundId == roundId;
            boolean victimSubmitted = victim != null && victim.submittedRoundId == roundId;
            if (victim == null
                    || (victimSubmitted && !candidateSubmitted)
                    || (victimSubmitted == candidateSubmitted && candidate.lastSeenNanos < victim.lastSeenNanos)) {
                victim = candidate;
                victimIndex = i;
            }
        }
        if (victimIndex < 0) {
            return null;
        }
        Session created = new Session(victimIndex + 1, token, now);
        sessions[victimIndex] = created;
        return created;
    }

    private int connectedCountLocked() {
        int count = 0;
        for (Session session : sessions) {
            if (session != null && session.connected) {
                count++;
            }
        }
        return count;
    }

    private boolean adoptRestoredScoreLocked(Session session) {
        if (session == null || session.submittedRoundId == roundId) {
            return false;
        }
        for (RecordedJudgeScore score : restoredScores) {
            if (score.judgeId == session.judgeId) {
                applyRestoredScoreLocked(session, score);
                return true;
            }
        }
        return false;
    }

    private void applyRestoredScoreLocked(Session session, RecordedJudgeScore score) {
        session.submittedRoundId = roundId;
        session.standardTenths = score.standardTenths;
        session.presentationTenths = score.presentationTenths;
    }

    private int[] effectiveStandardLocked() {
        int[] values = new int[MAX_REFEREES];
        for (int i = 0; i < MAX_REFEREES; i++) {
            values[i] = -1;
        }
        for (Session session : sessions) {
            if (session != null && session.submittedRoundId == roundId) {
                values[session.judgeId - 1] = session.standardTenths;
            }
        }
        for (RecordedJudgeScore score : restoredScores) {
            if (values[score.judgeId - 1] < 0) {
                values[score.judgeId - 1] = score.standardTenths;
            }
        }
        return values;
    }

    private int submittedCountLocked() {
        int[] standards = effectiveStandardLocked();
        int count = 0;
        for (int value : standards) {
            if (value >= 0) {
                count++;
            }
        }
        return count;
    }

    private boolean allOnlineSubmittedLocked() {
        boolean hasOnline = false;
        for (Session session : sessions) {
            if (session != null && session.connected) {
                hasOnline = true;
                if (session.submittedRoundId != roundId) {
                    return false;
                }
            }
        }
        return hasOnline;
    }

    private double[] averagesLocked() {
        int[] standards = effectiveStandardLocked();
        int standardSum = 0;
        int presentationSum = 0;
        int count = 0;
        for (int i = 0; i < MAX_REFEREES; i++) {
            if (standards[i] < 0) {
                continue;
            }
            Session session = sessions[i];
            int presentation = session != null && session.submittedRoundId == roundId
                    ? session.presentationTenths : -1;
            if (presentation < 0) {
                for (RecordedJudgeScore score : restoredScores) {
                    if (score.judgeId == i + 1) {
                        presentation = score.presentationTenths;
                        break;
                    }
                }
            }
            if (presentation < 0) {
                continue;
            }
            standardSum += standards[i];
            presentationSum += presentation;
            count++;
        }
        if (count == 0) {
            return new double[]{0.0, 0.0, 0.0};
        }
        // Round each shown average to two decimals first so the displayed equation
        // "final = standard average + presentation average" is always exact.
        double standard = roundHundredths(standardSum / 10.0 / count);
        double presentation = roundHundredths(presentationSum / 10.0 / count);
        return new double[]{standard, presentation, roundHundredths(standard + presentation)};
    }

    private static double roundHundredths(double value) {
        return Math.floor(value * 100.0 + 0.5) / 100.0;
    }

    private Snapshot snapshotLocked() {
        List<JudgeView> online = new ArrayList<>();
        List<JudgeView> submitted = new ArrayList<>();
        JudgeView[] submittedByJudge = new JudgeView[MAX_REFEREES + 1];
        for (Session session : sessions) {
            if (session == null) {
                continue;
            }
            if (session.connected) {
                online.add(new JudgeView(session, roundId));
            }
            if (session.submittedRoundId == roundId) {
                submittedByJudge[session.judgeId] = new JudgeView(session, roundId);
            }
        }
        for (RecordedJudgeScore score : restoredScores) {
            if (submittedByJudge[score.judgeId] == null) {
                submittedByJudge[score.judgeId] = new JudgeView(score.judgeId,
                        score.standardTenths, score.presentationTenths);
            }
        }
        for (int i = 1; i <= MAX_REFEREES; i++) {
            if (submittedByJudge[i] != null) {
                submitted.add(submittedByJudge[i]);
            }
        }
        double[] averages = averagesLocked();
        return new Snapshot(mode, roundId, matchNumber, contestantName, contestantUnit, contestantEvent,
                durationMs, connectedCountLocked(), online, submitted, allOnlineSubmittedLocked(),
                submittedCountLocked(), averages[0], averages[1], averages[2]);
    }

    private void reapDisconnectedClients() {
        synchronized (lock) {
            long now = System.nanoTime();
            boolean changed = false;
            for (Session session : sessions) {
                if (session != null && session.connected
                        && now - session.lastSeenNanos > DISCONNECT_TIMEOUT_NANOS) {
                    session.connected = false;
                    changed = true;
                }
            }
            if (changed) {
                notifyLocked();
            }
        }
    }

    private void notifyLocked() {
        if (listener != null) {
            listener.onStateChanged(snapshotLocked());
        }
    }

    private void notifyStateChanged() {
        synchronized (lock) {
            notifyLocked();
        }
    }

    private Request readRequest(InputStream input) throws IOException {
        String requestLine = readLine(input);
        if (requestLine == null || requestLine.isEmpty()) {
            return null;
        }
        String[] parts = requestLine.split(" ");
        if (parts.length < 3) {
            throw new IllegalArgumentException("Malformed request line");
        }
        String method = parts[0].toUpperCase(Locale.US);
        String target = parts[1];
        String path = target;
        String query = null;
        int queryIndex = target.indexOf('?');
        if (queryIndex >= 0) {
            path = target.substring(0, queryIndex);
            query = target.substring(queryIndex + 1);
        }

        Map<String, String> headers = new LinkedHashMap<>();
        String headerLine;
        while ((headerLine = readLine(input)) != null && !headerLine.isEmpty()) {
            int colon = headerLine.indexOf(':');
            if (colon > 0) {
                headers.put(headerLine.substring(0, colon).trim().toLowerCase(Locale.US),
                        headerLine.substring(colon + 1).trim());
            }
        }

        int contentLength = 0;
        String contentLengthHeader = headers.get("content-length");
        if (contentLengthHeader != null) {
            try {
                contentLength = Integer.parseInt(contentLengthHeader);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid Content-Length");
            }
        }
        if (contentLength < 0 || contentLength > MAX_REQUEST_BODY_BYTES) {
            throw new IllegalArgumentException("Request body too large");
        }

        byte[] body = new byte[contentLength];
        int read = 0;
        while (read < contentLength) {
            int count = input.read(body, read, contentLength - read);
            if (count < 0) {
                throw new IllegalArgumentException("Incomplete request body");
            }
            read += count;
        }
        return new Request(method, path, query, headers, body);
    }

    private static String readLine(InputStream input) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int value;
        boolean sawAny = false;
        while ((value = input.read()) >= 0) {
            sawAny = true;
            if (value == '\n') {
                break;
            }
            if (value != '\r') {
                buffer.write(value);
            }
            if (buffer.size() > 16_384) {
                throw new IOException("HTTP header line too long");
            }
        }
        if (!sawAny) {
            return null;
        }
        return buffer.toString(StandardCharsets.UTF_8.name());
    }

    private void writeResponse(OutputStream output, Response response) throws IOException {
        String reason = reasonPhrase(response.status);
        StringBuilder head = new StringBuilder();
        head.append("HTTP/1.1 ").append(response.status).append(' ').append(reason).append("\r\n");
        head.append("Content-Type: ").append(response.contentType).append("\r\n");
        head.append("Content-Length: ").append(response.body.length).append("\r\n");
        head.append("Cache-Control: no-store, no-cache, must-revalidate\r\n");
        head.append("Pragma: no-cache\r\n");
        head.append("X-Content-Type-Options: nosniff\r\n");
        head.append("Referrer-Policy: no-referrer\r\n");
        head.append("Access-Control-Allow-Origin: *\r\n");
        head.append("Access-Control-Allow-Headers: Content-Type\r\n");
        head.append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n");
        head.append("Connection: close\r\n\r\n");
        output.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
        if (response.body.length > 0) {
            output.write(response.body);
        }
        output.flush();
    }

    private static String reasonPhrase(int status) {
        switch (status) {
            case 200: return "OK";
            case 204: return "No Content";
            case 400: return "Bad Request";
            case 404: return "Not Found";
            case 405: return "Method Not Allowed";
            case 409: return "Conflict";
            case 500: return "Internal Server Error";
            default: return "Response";
        }
    }

    private static Response jsonError(int status, String code, String message) {
        return jsonResponse(status, "{\"ok\":false,\"code\":" + Json.quote(code)
                + ",\"message\":" + Json.quote(message) + "}");
    }

    private static Response jsonResponse(int status, String json) {
        return new Response(status, "application/json; charset=utf-8",
                json.getBytes(StandardCharsets.UTF_8));
    }

    private static String validToken(String token) {
        return token != null && TOKEN_PATTERN.matcher(token).matches() ? token : null;
    }

    private static String safeText(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        return trimmed.length() > 80 ? trimmed.substring(0, 80) : trimmed;
    }

    private static String queryParameter(String query, String name) {
        if (query == null || query.isEmpty()) {
            return null;
        }
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            String key = equals >= 0 ? pair.substring(0, equals) : pair;
            if (!name.equals(key)) {
                continue;
            }
            String value = equals >= 0 ? pair.substring(equals + 1) : "";
            try {
                return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    private static ThreadFactory daemonFactory(String prefix) {
        AtomicInteger counter = new AtomicInteger(1);
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + counter.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
    }

    private static void closeQuietly(ServerSocket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }
}





