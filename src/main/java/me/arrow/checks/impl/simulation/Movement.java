package me.arrow.checks.impl.simulation;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.google.gson.JsonObject;
import me.arrow.core.check.CheckType;
import me.arrow.checks.types.Check;
import me.arrow.managers.profile.Profile;
import me.arrow.movement.engine.MovementEngineClient;
import me.arrow.core.movement.CloudData;
import me.arrow.utils.customutils.OtherUtility;

// this is "simulation" mode. (to poke fun at grim), all it will do when you enable simulation mode, is instead of flagging Speed A, it will call the fail in this class instead. I will add some basic prediction in the future as well, but for now this is it.

// the same thing will happen for combat, and world.

public class Movement extends Check {
    public Movement(Profile profile) {
        super(profile, CheckType.MOVEMENT, "", "Movement simulation");
        // This instance is the shared sender and alert sink. Individual movement
        // check enablement is carried in the frame and enforced by the engine.
        setEnabled(true);
    }


    @Override
    public void handle(PacketSendEvent event) {

    }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!OtherUtility.isFlying(event.getPacketType())) return;

        CloudData.Snapshot frame = profile.getCheckHolder().cloudDataSnapshot();
        JsonObject data = frame.toJson(profile, event.getPacketType());

        submitMovementFrame("Movement", data, true, evaluation -> {
            for (MovementEngineClient.Flag flag : evaluation.getFlags()) {
                String sourceCheckId = flag.getSourceCheckId();
                if (sourceCheckId == null || sourceCheckId.isEmpty()) {
                    sourceCheckId = flag.getTargetCheckId();
                }
                java.util.function.Consumer<MovementEngineClient.Flag> handler = frame.handler(sourceCheckId);
                if (handler != null) handler.accept(flag);
            }
            JsonObject metrics = evaluation.getMetrics();
            for (String checkId : frame.checkIds()) {
                java.util.function.Consumer<JsonObject> resultHandler = frame.resultHandler(checkId);
                if (resultHandler == null || !metrics.has(checkId) || !metrics.get(checkId).isJsonObject()) continue;
                resultHandler.accept(metrics.getAsJsonObject(checkId).deepCopy());
            }
        });
    }
}
