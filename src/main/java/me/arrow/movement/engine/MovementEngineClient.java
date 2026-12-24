package me.arrow.movement.engine;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import lombok.Getter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/** Async, ordered transport for per-check movement snapshots. */
public class MovementEngineClient {
    private static final int MAX_REQUEST_BYTES = 1_048_576;
    private static final int MAX_RESPONSE_BYTES = 1_048_576;
    private static final int MAX_FRAMES_PER_BATCH = 256;
    private static final int CONNECT_TIMEOUT_MILLIS = 2_000;
    private static final int READ_TIMEOUT_MILLIS = 3_000;
    private static final long BATCH_WINDOW_MILLIS = 8L;
    private static final long INITIAL_RETRY_DELAY_MILLIS = 50L;
    private static final long MAX_RETRY_DELAY_MILLIS = 2_000L;
    private static final long HEALTH_POLL_INTERVAL_MILLIS = 5_000L;
    private static final int ENGINE_SCHEMA_VERSION = 3;

    private final URL endpoint;
    private final URL healthEndpoint;
    private final String apiKey;
    private final String serverId;
    // Only the single transport executor changes the session.
    private String sessionId = UUID.randomUUID().toString();
    private final LinkedBlockingQueue<PendingFrame> pendingFrames = new LinkedBlockingQueue<>();
    private final ScheduledThreadPoolExecutor executor;
    private final ScheduledThreadPoolExecutor healthExecutor;
    private final ExecutorService callbackExecutor;
    private final AtomicBoolean flushQueued = new AtomicBoolean();
    private final AtomicLong batchSequence = new AtomicLong();
    private volatile long acknowledgedBatchSequence;
    private volatile boolean healthAvailable;
    private volatile boolean evaluationFailed;
    private volatile boolean closed;

    public MovementEngineClient(String endpoint, String apiKey, String serverId) {
        this.endpoint = validateEndpoint(endpoint);
        this.healthEndpoint = createHealthEndpoint(this.endpoint);
        String configuredKey = apiKey == null ? "" : apiKey.trim();
        if (!configuredKey.matches("[!-~]{32}")) {
            throw new IllegalArgumentException("Movement evaluator API key must be exactly 32 printable ASCII characters.");
        }
        if (serverId == null || serverId.trim().isEmpty()) {
            throw new IllegalArgumentException("Movement evaluator server id is empty.");
        }
        this.apiKey = configuredKey;
        this.serverId = serverId.trim();

        AtomicInteger threadNumber = new AtomicInteger();
        ThreadFactory threadFactory = runnable -> {
            Thread thread = new Thread(runnable, "ArrowV2-Movement-Transport-" + threadNumber.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        this.executor = new ScheduledThreadPoolExecutor(1, threadFactory);
        this.executor.setRemoveOnCancelPolicy(true);
        this.healthExecutor = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "ArrowV2-Movement-Health");
            thread.setDaemon(true);
            return thread;
        });
        this.healthExecutor.setRemoveOnCancelPolicy(true);

        ThreadFactory callbackThreadFactory = runnable -> {
            Thread thread = new Thread(runnable, "ArrowV2-Movement-Callbacks");
            thread.setDaemon(true);
            return thread;
        };
        this.callbackExecutor = Executors.newSingleThreadExecutor(callbackThreadFactory);
        this.healthExecutor.scheduleWithFixedDelay(this::checkHealth, 0L,
                HEALTH_POLL_INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
    }

    /** True when the evaluator health route is ready and evaluation requests are succeeding. */
    public boolean isAvailable() {
        return !closed && healthAvailable && !evaluationFailed;
    }

    private void checkHealth() {
        if (closed) return;
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) healthEndpoint.openConnection();
            connection.setConnectTimeout(CONNECT_TIMEOUT_MILLIS);
            connection.setReadTimeout(READ_TIMEOUT_MILLIS);
            connection.setRequestMethod("GET");
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);

            if (connection.getResponseCode() != 200) {
                healthAvailable = false;
                return;
            }
            try (InputStream input = connection.getInputStream()) {
                JsonObject status = JsonParser.parseString(
                        new String(readLimited(input, 8_192), StandardCharsets.UTF_8)).getAsJsonObject();
                healthAvailable = status.has("status") && "ok".equals(status.get("status").getAsString())
                        && status.has("ready") && status.get("ready").getAsBoolean()
                        && status.has("schemaVersion")
                        && status.get("schemaVersion").getAsInt() == ENGINE_SCHEMA_VERSION
                        && status.has("registeredChecks") && status.get("registeredChecks").getAsInt() > 0;
            }
        } catch (Exception ignored) {
            healthAvailable = false;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** Queue one server-captured frame. Its callback completes on the transport thread. */
    public synchronized CompletableFuture<Evaluation> submitFrame(
            String playerId,
            String playerName,
            String playerSessionId,
            long playerSequence,
            String checkId,
            JsonObject data
    ) {
        CompletableFuture<Evaluation> future = new CompletableFuture<>();
        if (closed) {
            future.completeExceptionally(new IllegalStateException("Movement evaluator client is closed."));
            return future;
        }
        if (playerId == null || playerId.trim().isEmpty()
                || playerName == null || playerName.trim().isEmpty() || playerSequence < 0L
                || playerSessionId == null || playerSessionId.trim().isEmpty()
                || checkId == null || checkId.trim().isEmpty() || data == null) {
            future.completeExceptionally(new IllegalArgumentException("Movement frame is incomplete."));
            return future;
        }

        PendingFrame pending = new PendingFrame(playerId, playerName.trim(), playerSessionId.trim(),
                playerSequence, checkId, data, future);
        pendingFrames.add(pending);
        scheduleFlush(BATCH_WINDOW_MILLIS);
        return future;
    }

    private void scheduleFlush(long delayMillis) {
        if (closed || !flushQueued.compareAndSet(false, true)) return;
        try {
            executor.schedule(this::flushFrames, delayMillis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException stopped) {
            flushQueued.set(false);
            failQueued(stopped);
        }
    }

    private void flushFrames() {
        List<PendingFrame> batch = new ArrayList<>(MAX_FRAMES_PER_BATCH);
        pendingFrames.drainTo(batch, MAX_FRAMES_PER_BATCH);

        try {
            if (!batch.isEmpty()) sendBatch(batch);
        } finally {
            flushQueued.set(false);
            if (!pendingFrames.isEmpty()) scheduleFlush(0L);
        }
    }

    private void sendBatch(List<PendingFrame> batch) {
        sendBatch(batch, true);
    }

    private void sendBatch(List<PendingFrame> batch, boolean allowSequenceRecovery) {
        JsonObject request = new JsonObject();
        request.addProperty("schemaVersion", 3);
        request.addProperty("serverId", serverId);
        request.addProperty("sessionId", sessionId);
        long currentBatchSequence = batchSequence.incrementAndGet();
        request.addProperty("batchSequence", currentBatchSequence);
        request.addProperty("acknowledgedBatchSequence", acknowledgedBatchSequence);
        JsonArray frames = new JsonArray();
        Map<String, PendingFrame> byKey = new HashMap<>();

        for (PendingFrame pending : batch) {
            JsonObject frame = new JsonObject();
            frame.addProperty("playerId", pending.playerId);
            frame.addProperty("playerName", pending.playerName);
            frame.addProperty("playerSessionId", pending.playerSessionId);
            frame.addProperty("playerSequence", pending.playerSequence);
            frame.addProperty("checkId", pending.checkId);
            frame.add("data", pending.data);
            frames.add(frame);
            String frameKey = key(pending.playerId, pending.playerSessionId, pending.checkId,
                    pending.playerSequence);
            if (byKey.put(frameKey, pending) != null) {
                failBatch(batch, new IllegalStateException("Duplicate movement frame sequence in transport batch."));
                return;
            }
        }
        request.add("frames", frames);

        byte[] requestBody;
        try {
            requestBody = request.toString().getBytes(StandardCharsets.UTF_8);
            if (requestBody.length == 0 || requestBody.length > MAX_REQUEST_BYTES) {
                if (batch.size() > 1) {
                    batchSequence.decrementAndGet();
                    int middle = batch.size() / 2;
                    sendBatch(new ArrayList<>(batch.subList(0, middle)));
                    sendBatch(new ArrayList<>(batch.subList(middle, batch.size())));
                } else {
                    failBatch(batch, new IOException("Movement evaluator frame exceeded the request-size limit."));
                }
                return;
            }
        } catch (RuntimeException failure) {
            failBatch(batch, failure);
            return;
        }

        long retryDelay = INITIAL_RETRY_DELAY_MILLIS;
        while (!closed) {
            try {
                HttpResponse response = post(requestBody);
                if (allowSequenceRecovery && response.statusCode == 409
                        && isPlayerSequenceConflict(response.body)) {
                    // Retrying the identical request cannot repair a stream
                    // that the engine has already advanced. A new session
                    // isolates its state while retaining every pending frame.
                    sessionId = UUID.randomUUID().toString();
                    batchSequence.set(0L);
                    acknowledgedBatchSequence = 0L;
                    sendBatch(batch, false);
                    return;
                }
                if (response.statusCode < 200 || response.statusCode >= 300) {
                    String detail = response.body == null ? "" : response.body.replace('\n', ' ').replace('\r', ' ');
                    if (detail.length() > 240) detail = detail.substring(0, 240);
                    throw new IOException("Movement evaluator returned HTTP " + response.statusCode
                            + (detail.isEmpty() ? "." : ": " + detail));
                }

                JsonObject responseJson = JsonParser.parseString(response.body).getAsJsonObject();
                if (!responseJson.has("batchSequence")
                        || responseJson.get("batchSequence").getAsLong() != currentBatchSequence) {
                    throw new IOException("Movement evaluator returned a mismatched batch sequence.");
                }
                if (!responseJson.has("sessionId")
                        || !sessionId.equals(responseJson.get("sessionId").getAsString())) {
                    throw new IOException("Movement evaluator returned a mismatched session id.");
                }
                JsonArray results = responseJson.getAsJsonArray("results");
                if (results == null || results.size() != batch.size()) {
                    throw new IOException("Movement evaluator returned an incomplete batch result.");
                }

                Map<String, Evaluation> evaluationsByKey = new HashMap<>();
                for (JsonElement element : results) {
                    if (!element.isJsonObject()) {
                        throw new IOException("Movement evaluator returned an invalid frame result.");
                    }
                    JsonObject result = element.getAsJsonObject();
                    if (!result.has("playerId") || !result.has("playerName")
                            || !result.has("playerSessionId") || !result.has("sessionId")
                            || !result.has("playerSequence") || !result.has("checkId")) {
                        throw new IOException("Movement evaluator returned incomplete frame metadata.");
                    }
                    String resultKey = key(result.get("playerId").getAsString(),
                            result.get("playerSessionId").getAsString(), result.get("checkId").getAsString(),
                            result.get("playerSequence").getAsLong());
                    PendingFrame pending = byKey.get(resultKey);
                    if (pending == null
                            || !pending.playerName.equals(result.get("playerName").getAsString())
                            || !sessionId.equals(result.get("sessionId").getAsString())) {
                        throw new IOException("Movement evaluator returned mismatched frame metadata.");
                    }
                    Evaluation evaluation = Evaluation.fromJson(result);
                    if (evaluationsByKey.put(resultKey, evaluation) != null) {
                        throw new IOException("Movement evaluator returned a duplicate frame result.");
                    }
                }
                if (evaluationsByKey.size() != batch.size()) {
                    throw new IOException("Movement evaluator omitted one or more frame results.");
                }

                for (PendingFrame pending : batch) {
                    pending.future.complete(evaluationsByKey.get(key(pending.playerId,
                            pending.playerSessionId, pending.checkId, pending.playerSequence)));
                }
                acknowledgedBatchSequence = currentBatchSequence;
                healthAvailable = true;
                evaluationFailed = false;
                return;
            } catch (Exception failure) {
                if (closed) break;
                evaluationFailed = true;
                MovementEngineManager.reportTransportFailure(failure);
                try {
                    Thread.sleep(retryDelay);
                } catch (InterruptedException interrupted) {
                    if (closed) break;
                }
                retryDelay = Math.min(MAX_RETRY_DELAY_MILLIS, retryDelay * 2L);
            }
        }

        failBatch(batch, new IllegalStateException("Movement evaluator client shut down before the batch was acknowledged."));
    }

    static boolean isPlayerSequenceConflict(String body) {
        try {
            JsonObject response = JsonParser.parseString(body).getAsJsonObject();
            return response.has("error")
                    && "out_of_order_player_sequence".equals(response.get("error").getAsString());
        } catch (RuntimeException invalidResponse) {
            return false;
        }
    }

    private static void failBatch(List<PendingFrame> batch, Throwable failure) {
        for (PendingFrame pending : batch) pending.future.completeExceptionally(failure);
    }

    private HttpResponse post(byte[] body) throws IOException {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) endpoint.openConnection();
            connection.setConnectTimeout(CONNECT_TIMEOUT_MILLIS);
            connection.setReadTimeout(READ_TIMEOUT_MILLIS);
            connection.setRequestMethod("POST");
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Authorization", "Bearer " + apiKey);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Accept", "application/json");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);

            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }

            int statusCode = connection.getResponseCode();
            InputStream responseStream = statusCode >= 400
                    ? connection.getErrorStream()
                    : connection.getInputStream();
            String responseBody = responseStream == null
                    ? ""
                    : new String(readLimited(responseStream, MAX_RESPONSE_BYTES), StandardCharsets.UTF_8);
            return new HttpResponse(statusCode, responseBody);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static byte[] readLimited(InputStream input, int limit) throws IOException {
        try (InputStream source = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while ((read = source.read(buffer)) != -1) {
                total += read;
                if (total > limit) throw new IOException("Movement evaluator response exceeded the size limit.");
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        }
    }

    private static String key(String playerId, String playerSessionId, String checkId, long sequence) {
        return playerId + ':' + playerSessionId + ':' + checkId + ':' + sequence;
    }

    private void failQueued(Throwable failure) {
        PendingFrame pending;
        while ((pending = pendingFrames.poll()) != null) pending.future.completeExceptionally(failure);
    }

    private static URL validateEndpoint(String endpoint) {
        if (endpoint == null || endpoint.trim().isEmpty()) {
            throw new IllegalArgumentException("Movement evaluator URL is empty.");
        }
        try {
            URL url = new URL(endpoint.trim());
            String protocol = url.getProtocol();
            String host = url.getHost();
            boolean localHost = isLoopbackHost(host);
            if (!"https".equalsIgnoreCase(protocol)
                    && !("http".equalsIgnoreCase(protocol) && localHost)) {
                throw new IllegalArgumentException("Movement evaluator requires HTTPS, except for loopback development URLs.");
            }
            if (url.getUserInfo() != null || url.getQuery() != null || url.getRef() != null) {
                throw new IllegalArgumentException("Movement evaluator URL cannot contain credentials, query, or fragment data.");
            }
            if (!"/evaluate_movement".equals(url.getPath()) && !"/v1/movement/evaluate".equals(url.getPath())) {
                throw new IllegalArgumentException("Movement evaluator URL must end in /evaluate_movement or /v1/movement/evaluate.");
            }
            return url;
        } catch (IOException exception) {
            throw new IllegalArgumentException("Movement evaluator URL is invalid.", exception);
        }
    }

    private static URL createHealthEndpoint(URL endpoint) {
        try {
            return new URL(endpoint.getProtocol(), endpoint.getHost(), endpoint.getPort(), "/health");
        } catch (IOException exception) {
            throw new IllegalArgumentException("Movement evaluator health URL is invalid.", exception);
        }
    }

    private static boolean isLoopbackHost(String host) {
        return "localhost".equalsIgnoreCase(host)
                || "127.0.0.1".equals(host)
                || "::1".equals(host)
                || "[::1]".equals(host);
    }

    public int getQueuedFrameCount() {
        return pendingFrames.size();
    }

    /** Runs result handlers on a dedicated async FIFO, never inline on the packet caller. */
    public Executor getCallbackExecutor() {
        return callbackExecutor;
    }

    public synchronized void shutdown() {
        closed = true;
        executor.shutdownNow();
        healthExecutor.shutdownNow();
        callbackExecutor.shutdownNow();
        failQueued(new IllegalStateException("Movement evaluator client shut down before the frame was sent."));
    }

    private static final class PendingFrame {
        private final String playerId;
        private final String playerName;
        private final String playerSessionId;
        private final long playerSequence;
        private final String checkId;
        private final JsonObject data;
        private final CompletableFuture<Evaluation> future;

        private PendingFrame(String playerId, String playerName, String playerSessionId,
                             long playerSequence, String checkId,
                             JsonObject data, CompletableFuture<Evaluation> future) {
            this.playerId = playerId;
            this.playerName = playerName;
            this.playerSessionId = playerSessionId;
            this.playerSequence = playerSequence;
            this.checkId = checkId;
            this.data = data.deepCopy();
            this.future = future;
        }
    }

    private static final class HttpResponse {
        private final int statusCode;
        private final String body;

        private HttpResponse(int statusCode, String body) {
            this.statusCode = statusCode;
            this.body = body;
        }
    }

    private static double numberValue(JsonObject object, String key, double fallback) {
        try {
            return object.has(key) && object.get(key).isJsonPrimitive()
                    ? object.get(key).getAsDouble() : fallback;
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    public static final class Evaluation {
        @Getter
        private final List<Flag> flags;
        @Getter
        private final List<Action> actions;
        private final JsonObject metrics;

        private Evaluation(List<Flag> flags, List<Action> actions, JsonObject metrics) {
            this.flags = Collections.unmodifiableList(flags);
            this.actions = Collections.unmodifiableList(actions);
            this.metrics = metrics.deepCopy();
        }

        private static Evaluation fromJson(JsonObject json) {
            JsonObject metrics = json.has("metrics") && json.get("metrics").isJsonObject()
                    ? json.getAsJsonObject("metrics") : new JsonObject();
            List<Flag> flags = new ArrayList<>();
            if (json.has("flags") && json.get("flags").isJsonArray()) {
                for (JsonElement element : json.getAsJsonArray("flags")) {
                    if (!element.isJsonObject()) continue;
                    JsonObject flag = element.getAsJsonObject();
                    flags.add(new Flag(
                            stringValue(flag, "ruleId", ""),
                            stringValue(flag, "targetCheckId", ""),
                            stringValue(flag, "sourceCheckId", ""),
                            flag.has("values") && flag.get("values").isJsonObject()
                                    ? flag.getAsJsonObject("values") : new JsonObject()
                    ));
                }
            }
            List<Action> actions = new ArrayList<>();
            if (json.has("actions") && json.get("actions").isJsonArray()) {
                for (JsonElement element : json.getAsJsonArray("actions")) {
                    if (!element.isJsonObject()) continue;
                    JsonObject action = element.getAsJsonObject();
                    actions.add(new Action(
                            stringValue(action, "actionId", ""),
                            action.has("values") && action.get("values").isJsonObject()
                                    ? action.getAsJsonObject("values") : new JsonObject()
                    ));
                }
            }
            return new Evaluation(flags, actions, metrics);
        }

        private static String stringValue(JsonObject object, String key, String fallback) {
            return object.has(key) && object.get(key).isJsonPrimitive()
                    ? object.get(key).getAsString() : fallback;
        }

        public boolean isFlagged() { return !flags.isEmpty(); }
        public boolean hasResultAction() { return isFlagged() || !actions.isEmpty(); }

        public double getNumberMetric(String key, double fallback) {
            return MovementEngineClient.numberValue(metrics, key, fallback);
        }
        public boolean getBooleanMetric(String key, boolean fallback) {
            try {
                return metrics.has(key) && metrics.get(key).isJsonPrimitive()
                        ? metrics.get(key).getAsBoolean() : fallback;
            } catch (RuntimeException ignored) {
                return fallback;
            }
        }
        public JsonObject getMetrics() { return metrics.deepCopy(); }
    }

    public static final class Flag {
        @Getter
        private final String ruleId;
        @Getter
        private final String targetCheckId;
        @Getter
        private final String sourceCheckId;
        private final JsonObject values;

        private Flag(String ruleId, String targetCheckId, String sourceCheckId, JsonObject values) {
            this.ruleId = ruleId;
            this.targetCheckId = targetCheckId;
            this.sourceCheckId = sourceCheckId;
            this.values = values.deepCopy();
        }

        public double getNumber(String key, double fallback) {
            return MovementEngineClient.numberValue(values, key, fallback);
        }
        public JsonObject getValues() { return values.deepCopy(); }
    }

    public static final class Action {
        @Getter
        private final String actionId;
        private final JsonObject values;

        private Action(String actionId, JsonObject values) {
            this.actionId = actionId;
            this.values = values.deepCopy();
        }

        public JsonObject getValues() { return values.deepCopy(); }
    }
}
