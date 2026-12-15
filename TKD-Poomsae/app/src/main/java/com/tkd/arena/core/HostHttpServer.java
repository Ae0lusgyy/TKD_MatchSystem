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
    public static final long DEFAULT_DURATION_MS = 90_000L;
    public static final int DEFAULT_PORT = 8080;

    private static final long DISCONNECT_TIMEOUT_NANOS = 2_800_000_000L;
    private static final long REAPER_INTERVAL_MS = 300L;
    private static final int MAX_REQUEST_BODY_BYTES = 8_192;
    private static final Pattern TOKEN_PATTERN = Pattern.compile("[A-Za-z0-9_-]{8,80}");

    public interface Listener {
        void onStateChanged(Snapshot snapshot);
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
        public final int standardTenths;
        public final int presentationTenths;

        private JudgeView(Session session, int currentRound) {
            this.judgeId = session.judgeId;
            this.slot = "J" + session.judgeId;
            this.submitted = session.submittedRoundId == currentRound;
            this.standardTenths = submitted ? session.standardTenths : -1;
            this.presentationTenths = submitted ? session.presentationTenths : -1;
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
            notifyLocked();
            return snapshotLocked();
        }
    }

    /** Resets judge submissions and publishes the display number ("场次 001") for the new match. */
    public Snapshot resetRound(int newMatchNumber) {
        synchronized (lock) {
            roundId++;
            matchNumber = Math.max(1, newMatchNumber);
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
        if (!"GET".equals(request.method) && !"HEAD".equals(request.method)) {
            return jsonError(405, "METHOD_NOT_ALLOWED", "不支持的请求方法");
        }
        String resourcePath = "/".equals(request.path) || "/index.html".equals(request.path)
                ? "/referee.html"
                : request.path;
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
                session = allocateSessionLocked(token, now);
                if (session == null) {
                    return jsonError(409, "FULL", "裁判席位已满（最多 7 位），请等待空位");
                }
                changed = true;
            } else {
                if (!session.connected) {
                    session.connected = true;
                    changed = true;
                }
                session.lastSeenNanos = now;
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

    private Session allocateSessionLocked(String token, long now) {
        for (int i = 0; i < sessions.length; i++) {
            if (sessions[i] == null) {
                Session created = new Session(i + 1, token, now);
                sessions[i] = created;
                return created;
            }
        }

        int victimIndex = -1;
        Session victim = null;
        for (int i = 0; i < sessions.length; i++) {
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

    private int submittedCountLocked() {
        int count = 0;
        for (Session session : sessions) {
            if (session != null && session.submittedRoundId == roundId) {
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
        int standardSum = 0;
        int presentationSum = 0;
        int count = 0;
        for (Session session : sessions) {
            if (session != null && session.submittedRoundId == roundId) {
                standardSum += session.standardTenths;
                presentationSum += session.presentationTenths;
                count++;
            }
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
        for (Session session : sessions) {
            if (session == null) {
                continue;
            }
            if (session.connected) {
                online.add(new JudgeView(session, roundId));
            }
            if (session.submittedRoundId == roundId) {
                submitted.add(new JudgeView(session, roundId));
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





