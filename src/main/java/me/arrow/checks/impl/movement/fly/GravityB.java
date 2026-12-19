package me.arrow.checks.impl.movement.fly;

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

/** GravityB prediction comparison and buffer are evaluated by the local movement engine. */
public class GravityB extends Check {
    private volatile double engineBuffer;

    public GravityB(Profile profile) {
        super(profile, CheckType.GRAVITY, "B", "Checks for invalid gravity");
    }

    @Override
    public void handle(PacketSendEvent event) {
    }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!OtherUtility.isFlying(event.getPacketType())) return;

        registerMovementCheck("GravityB", this::handleEngineFlag, this::updateEngineMetrics);
        long profiler = Profiler.start();
        try {
            MovementData movementData = profile.getMovementData();
            if (isExempt(movementData)) {
                return;
            }

            double deltaY = movementData.getDeltaY();
            double lastDeltaY = movementData.getLastDeltaY();
            if (isLegacyTowerExempt(movementData, deltaY)) return;

            boolean clientGround = movementData.isOnGround();
            if ((clientGround && !movementData.getLiquidData().active()) || (profile.getVelocityData().isTakingVelocity()
                    && profile.getVelocityData().getVelocityTicks() <= 6)) {
                return;
            }

            double normalPrediction = (lastDeltaY - 0.08D) * 0.9800000190734863D;
            GravityUtility.PredictionResult predictionResult = GravityUtility.selectGravityPrediction(
                    profile, movementData, profile.getActionData(), normalPrediction, true);
            double prediction = predictionResult.prediction;

            if (isPredictionExempt(movementData)) return;

            if (deltaY != 0.0D) {
                verbose(getClass().getSimpleName(), engineBuffer, 3,
                        MsgType.MAIN_THEME_COLOR.getMessage() + "* Verbose (2)"
                                + "\n * deltaY " + MovementEngineUtil.theme(deltaY)
                                + "\n * prediction " + MovementEngineUtil.theme(prediction)
                                + "\n * normalPrediction " + MovementEngineUtil.theme(normalPrediction)
                                + "\n * predictionType " + MsgType.MAIN_THEME_COLOR.getMessage() + predictionResult.type
                                + "\n * predictionABS " + MovementEngineUtil.theme(Math.abs(prediction))
                                + "\n * ground " + MovementEngineUtil.theme(clientGround)
                                + "\n * lastGround " + MovementEngineUtil.theme(movementData.isLastLastOnGround())
                                + "\n * inAir " + MovementEngineUtil.theme(movementData.isCustomInAir())
                                + "\n * sYGround " + MovementEngineUtil.theme(movementData.isServerYGround())
                                + "\n * sGround " + MovementEngineUtil.theme(movementData.isServerGround())
                                + "\n * pYGround " + MovementEngineUtil.theme(movementData.isPositionYGround()));
            }


        } finally {
            Profiler.stop("Gravity B", profiler);
        }
    }

    private void handleEngineFlag(MovementEngineClient.Flag flag) {
        if (!"GRAVITY_NOT_FOLLOWING".equals(flag.getRuleId())) return;
        JsonObject values = flag.getValues();
        String info = "deltaY " + MovementEngineUtil.value(values, "deltaY")
                + "\nlastDeltaY " + MovementEngineUtil.value(values, "lastDeltaY")
                + "\nprediction " + MovementEngineUtil.value(values, "prediction")
                + "\nnormalPrediction " + MovementEngineUtil.value(values, "normalPrediction")
                + "\npredictionType " + MovementEngineUtil.value(values, "predictionType")
                + "\nclientGround " + MovementEngineUtil.value(values, "clientGround")
                + "\nserverGround " + MovementEngineUtil.value(values, "serverGround")
                + "\nserverYGround " + MovementEngineUtil.value(values, "serverYGround");
        profile.getCheckHolder().getMovementCheck().failFromMovementEngine(
                "GravityB", "Not following Gravity", info);
    }

    private void updateEngineMetrics(JsonObject metrics) {
        if (metrics != null) engineBuffer = MovementEngineUtil.number(metrics, "buffer");
    }

    private boolean isExempt(MovementData movementData) {
        if (profile.getTick() < 120) return true;
        return GravityUtility.isCommonGravityExempt(profile, movementData, "GravityB");
    }

    private boolean isLegacyTowerExempt(MovementData movementData, double deltaY) {
        return exempt("legacyTower", GravityUtility.isLegacyTower(profile, movementData, deltaY));
    }

    private boolean isPredictionExempt(MovementData movementData) {
        return exempt("predictUpwards", movementData.getSincePredictUpwardsTicks() < 10)
                || exempt("predictDownwards", movementData.getSincePredictDownwardsTicks() < 10);
    }
}
