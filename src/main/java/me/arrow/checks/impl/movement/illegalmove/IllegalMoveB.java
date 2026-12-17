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
import me.arrow.utils.customutils.OtherUtility;

/** Supplies local inventory and world evidence to the IllegalMoveB evaluator. */
public class IllegalMoveB extends Check {
    private volatile double engineLimit;
    private volatile double engineAirticklimit;
    private volatile double enginePredictedX;
    private volatile double enginePredictedZ;
    private volatile double enginePredictedXZ;
    private volatile double engineDifference;

    public IllegalMoveB(Profile profile) {
        super(profile, CheckType.ILLEGALMOVE, "B", "Checks if the player is strafing correctly");
    }

    @Override public void handle(PacketSendEvent event) { }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!OtherUtility.isFlying(event.getPacketType())) return;
        long profiler = Profiler.start();
        try {
            MovementData movement = profile.getMovementData();

            double deltaXZ = movement.getDeltaXZ();
            String verboseInfo = MsgType.MAIN_THEME_COLOR.getMessage() + "* Verbose (Strafe)"
                    + "\n * deltaXZ " + theme(deltaXZ)
                    + "\n * limit (engine result) " + theme(engineLimit)
                    + "\n * blockFriction " + theme(movement.getFrictionFactor())
                    + "\n * airTicks " + theme(movement.getClientAirTicks())
                    + "\n * airTickLimit (engine result) " + theme(engineAirticklimit)
                    + "\n * predictedX (engine result) " + theme(enginePredictedX)
                    + "\n * predictedZ (engine result) " + theme(enginePredictedZ)
                    + "\n * predicted (engine result) " + theme(enginePredictedXZ)
                    + "\n * difference (engine result) " + theme(engineDifference)
                    + "\n * sprinting " + theme(profile.getActionData().isSprinting())
                    + "\n * clientGroundTicks " + theme(movement.getClientGroundTicks());
            if (engineDifference != 0.0D && deltaXZ != 0.0D) {
                verbose(getClass().getSimpleName(), deltaXZ, engineLimit, verboseInfo);
            }
            registerMovementCheck("IllegalMoveB", this::handleEngineFlag, this::updateEngineMetrics);
        } finally {
            Profiler.stop("IllegalMove B", profiler);
        }
    }

    private void handleEngineFlag(MovementEngineClient.Flag flag) {
        if (!"IMPROBABLE_AIR_STRAFE".equals(flag.getRuleId())) return;
        JsonObject values = flag.getValues();
        String info = "deltaXZ " + MovementEngineUtil.value(values, "deltaXZ")
                + "\nairTicks " + MovementEngineUtil.value(values, "airTicks")
                + "\nairTickLimit " + MovementEngineUtil.value(values, "airTickLimit")
                + "\npredicted " + MovementEngineUtil.value(values, "predicted")
                + "\ndifference " + MovementEngineUtil.value(values, "difference")
                + "\nsprinting " + MovementEngineUtil.value(values, "sprinting");
        profile.getCheckHolder().getMovementCheck().failFromMovementEngine(
                "IllegalMoveB", "Improbable air strafe", info);
    }

    private void updateEngineMetrics(JsonObject metrics) {
        if (metrics == null) return;
        if (metrics.has("exemptReason")) me.arrow.utils.ChatUtils.debugExempt(
                metrics.get("exemptReason").getAsString(), getClass().getSimpleName());
        engineLimit = MovementEngineUtil.number(metrics, "limit");
        engineAirticklimit = MovementEngineUtil.number(metrics, "airTickLimit");
        enginePredictedX = MovementEngineUtil.number(metrics, "predictedX");
        enginePredictedZ = MovementEngineUtil.number(metrics, "predictedZ");
        enginePredictedXZ = MovementEngineUtil.number(metrics, "predictedXZ");
        engineDifference = MovementEngineUtil.number(metrics, "difference");
    }

    private static String theme(Object value) { return MsgType.MAIN_THEME_COLOR.getMessage() + value; }
}
