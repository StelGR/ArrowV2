package me.arrow.checks.types;

import com.google.gson.JsonObject;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import me.arrow.core.check.CheckType;
import me.arrow.movement.engine.MovementEngineClient;
import me.arrow.managers.profile.Profile;
import me.arrow.movement.engine.MovementEngineClient;
import me.arrow.movement.engine.MovementEngineManager;
import me.arrow.utils.ChatUtils;
import org.bukkit.entity.Player;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.UUID;

/*
 * Abstract class for Checks
 */
public abstract class Check extends AbstractCheck {
    private final AtomicLong movementEngineSequence = new AtomicLong();
    private final String movementEngineStreamId = UUID.randomUUID().toString();


    public Check(Profile profile, CheckType check, String type, String description) {
        super(profile, check, type, description);
    }

    public Check(Profile profile, CheckType check, String description) {
        super(profile, check, "", description);
    }

    /**
     * Records one named exemption before its caller returns from a movement
     * check. Keeping this here gives every check the same debug format.
     */
    protected final boolean exempt(String reason, boolean condition) {
        if (!condition) {
            return false;
        }

        ChatUtils.debugExempt(reason, getClass().getSimpleName());
        return true;
    }

    /** Submit one compact snapshot through the shared evaluator transport. */
    protected final synchronized boolean submitMovementFrame(
            String checkId,
            JsonObject data,
            boolean receiveEveryResult,
            Consumer<MovementEngineClient.Evaluation> resultHandler
    ) {
        if (!MovementEngineManager.isCloudMovementEnabled()) return false;
        long generation = MovementEngineManager.getGeneration();
        MovementEngineClient client = MovementEngineManager.getClient();
        if (client == null) return false;

        long sequence = movementEngineSequence.incrementAndGet();
        Player player = profile.getPlayer();
        Player submittedPlayer = player;
        String playerName = player == null ? profile.getUUID().toString() : player.getName();
        client.submitFrame(profile.getUUID().toString(), playerName, movementEngineStreamId,
                        sequence, checkId, data)
                .whenCompleteAsync((evaluation, failure) -> {
                    if (!MovementEngineManager.isCloudMovementEnabled()
                            || generation != MovementEngineManager.getGeneration()) return;
                    if (failure != null) {
                        MovementEngineManager.reportTransportFailure(failure);
                        return;
                    }
                    if (evaluation == null || (!evaluation.hasResultAction() && !receiveEveryResult)
                            || resultHandler == null) return;

                    if (submittedPlayer == null || profile.getPlayer() != submittedPlayer
                            || !submittedPlayer.isOnline()) return;
                    try {
                        // Keep evaluator-originated events on this dedicated async
                        // callback queue; completing early must never run them inline
                        // on a main-thread packet caller.
                        resultHandler.accept(evaluation);
                    } catch (Throwable callbackFailure) {
                        MovementEngineManager.reportCallbackFailure(
                                checkId, playerName, callbackFailure);
                    }
                }, client.getCallbackExecutor());
        return true;
    }

    /** Adds this check's packet-local inputs to the one shared Movement request. */
    protected final void registerMovementCheck(
            String checkId,
            Consumer<MovementEngineClient.Flag> flagHandler,
            Consumer<JsonObject> resultHandler
    ) {
        profile.getCheckHolder().registerMovementCheck(checkId, flagHandler, resultHandler);
    }

    protected final void setMovementField(String key, Object value) {
        profile.getCheckHolder().setMovementField(key, value);
    }

    public abstract void handle(PacketSendEvent event);
    public abstract void handle(PacketReceiveEvent event);
}
