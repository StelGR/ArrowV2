package me.arrow.checks.impl.movement.illegalmove;

import com.google.gson.JsonObject;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import me.arrow.checks.types.Check;
import me.arrow.core.check.CheckType;
import me.arrow.enums.MsgType;
import me.arrow.managers.profile.Profile;
import me.arrow.managers.profiler.Profiler;
import me.arrow.movement.engine.MovementEngineClient;
import me.arrow.movement.engine.MovementEngineUtil;
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.utils.CollisionUtils;
import me.arrow.utils.customutils.OtherUtility;

/** Supplies local speed and exemption inputs to the IllegalMoveA evaluator. */
public class IllegalMoveA extends Check {
    public IllegalMoveA(Profile profile) {
        super(profile, CheckType.ILLEGALMOVE, "A", "Checks for fast fall, step, and too high deltaXZ");
    }

    @Override public void handle(PacketSendEvent event) { }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!OtherUtility.isFlying(event.getPacketType())) return;
        long profiler = Profiler.start();
        try {
            MovementData movement = profile.getMovementData();

            double deltaY = movement.getDeltaY();
            double deltaXZ = movement.getDeltaXZ();
            String verboseInfo = "* Verbose\n * deltaY " + theme(deltaY)
                    + "\n * deltaXZ " + theme(deltaXZ)
                    + "\n * nearWall " + theme(movement.isNearWall())
                    + "\n * lastNearWall " + theme(movement.isLastNearWall())
                    + "\n * lastLastNearWall " + theme(movement.isLastLastNearWall())
                    + "\n * nearWallPacket " + theme(movement.isPacketNearWall())
                    + "\n * nearWall(2) " + theme(CollisionUtils.isNearWall(movement.getLocation()));
            verbose(getClass().getSimpleName(), deltaY, 1.0D, verboseInfo);

            registerMovementCheck("IllegalMoveA", this::handleEngineFlag, metrics -> {
                if (metrics.has("exemptReason")) me.arrow.utils.ChatUtils.debugExempt(
                        metrics.get("exemptReason").getAsString(), getClass().getSimpleName());
            });
        } finally {
            Profiler.stop("IllegalMove A", profiler);
        }
    }

    private void handleEngineFlag(MovementEngineClient.Flag flag) {
        JsonObject values = flag.getValues();
        String title;
        String info;
        switch (flag.getRuleId()) {
            case "FALLING_TOO_FAST":
                title = "Falling too fast";
                info = "deltaY " + MovementEngineUtil.value(values, "deltaY");
                break;
            case "IMPOSSIBLE_DELTA_XZ":
                title = "Impossible deltaXZ movement";
                info = "deltaXZ " + MovementEngineUtil.value(values, "deltaXZ");
                break;
            case "STEP_HEIGHT":
                title = "Step?";
                info = "deltaY " + MovementEngineUtil.value(values, "deltaY")
                        + "\nmaxStepHeight " + MovementEngineUtil.value(values, "maxStepHeight");
                break;
            default: return;
        }
        profile.getCheckHolder().getMovementCheck().failFromMovementEngine(
                "IllegalMoveA", title, info);
    }

    private static String theme(Object value) {
        return MsgType.MAIN_THEME_COLOR.getMessage() + value;
    }
}
