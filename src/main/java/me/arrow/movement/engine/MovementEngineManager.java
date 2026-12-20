package me.arrow.movement.engine;

import lombok.Getter;
import me.arrow.files.Config;
import me.arrow.utils.customutils.OtherUtility;

import java.util.concurrent.atomic.AtomicLong;

/** Owns the optional external movement-evaluator transport. */
public class MovementEngineManager {
    @Getter
    private static volatile MovementEngineClient client;
    private static volatile boolean runtimeEnabled;
    private static final AtomicLong generation = new AtomicLong();
    private static final AtomicLong lastFailureLog = new AtomicLong();
    private static final AtomicLong lastCallbackFailureLog = new AtomicLong();

    private MovementEngineManager() {
    }

    public static synchronized void initialize() {
        shutdown();
        runtimeEnabled = Config.Setting.MOVEMENT_ENGINE_ENABLED.getBoolean();
        if (!runtimeEnabled) {
            OtherUtility.log("[ArrowV2] Cloud movement checks disabled. Using local prediction only.");
            return;
        }

        startClient();
    }

    private static void startClient() {
        String apiKey = Config.Setting.MOVEMENT_ENGINE_API_KEY.getString();
        if (apiKey == null || apiKey.trim().isEmpty()) {
            OtherUtility.log("[ArrowV2] No movement API key configured. Using local prediction only.");
            return;
        }

        String endpoint = Config.Setting.MOVEMENT_ENGINE_URL.getString();
        String serverId = Config.Setting.MOVEMENT_ENGINE_SERVER_ID.getString();
        try {
            client = new MovementEngineClient(endpoint, apiKey, serverId);
        } catch (IllegalArgumentException exception) {
            client = null;
            OtherUtility.log(
                    "[ArrowV2] Movement evaluator transport disabled: " + exception.getMessage());
        }
    }

    /** Avoid one log line per player packet when the evaluator is unavailable. */
    public static void reportTransportFailure(Throwable failure) {
        long now = System.currentTimeMillis();
        long previous = lastFailureLog.get();
        if (now - previous < 60_000L || !lastFailureLog.compareAndSet(previous, now)) return;
        String reason = failure == null ? "unknown transport error" : failure.getClass().getSimpleName();
        if (failure != null && failure.getMessage() != null && !failure.getMessage().trim().isEmpty()) {
            reason += ": " + failure.getMessage().replace('\n', ' ').replace('\r', ' ');
        }
        if (reason.length() > 300) reason = reason.substring(0, 300);
        OtherUtility.log("[ArrowV2] Movement evaluator request failed (" + reason
                + "). Migrated checks cannot evaluate until the evaluator is reachable.");
    }

    /** Log unexpected local delivery errors without producing one line per failed frame. */
    public static void reportCallbackFailure(String checkId, String playerName, Throwable failure) {
        String check = checkId == null ? "unknown" : checkId;
        String player = playerName == null ? "unknown player" : playerName;
        String reason = failure == null ? "unknown failure"
                : failure.getClass().getSimpleName() + (failure.getMessage() == null ? "" : ": " + failure.getMessage());
        long now = System.currentTimeMillis();
        long previous = lastCallbackFailureLog.get();
        if (now - previous < 60_000L || !lastCallbackFailureLog.compareAndSet(previous, now)) return;
        OtherUtility.log("[ArrowV2] Evaluator " + check + " flag callback failed for " + player + " (" + reason + ").");
    }

    /** Runtime override only. The configuration is read again on the next initialization. */
    public static synchronized boolean toggleCloudMovement() {
        runtimeEnabled = !runtimeEnabled;
        generation.incrementAndGet();
        if (runtimeEnabled && client == null) startClient();
        return runtimeEnabled;
    }

    public static boolean isCloudMovementEnabled() {
        return runtimeEnabled;
    }

    public static long getGeneration() {
        return generation.get();
    }

    public static synchronized void shutdown() {
        runtimeEnabled = false;
        generation.incrementAndGet();
        MovementEngineClient current = client;
        client = null;
        if (current != null) current.shutdown();
    }

    public static boolean isAvailable() {
        MovementEngineClient current = client;
        return current != null && current.isAvailable();
    }

    public static boolean isSimulationModeEnabled() {
        return !runtimeEnabled || !isAvailable() || Config.Setting.SIMULATION_MODE.getBoolean();
    }
}
