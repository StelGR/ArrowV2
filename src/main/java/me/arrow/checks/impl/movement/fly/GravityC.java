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

/** GravityC sends local physics predictions; stateful rule evaluation runs in the movement engine. */
public class GravityC extends Check {
    private volatile double engineBuffer;

    public GravityC(Profile profile) {
        super(profile, CheckType.GRAVITY, "C", "Checks for impossible changes between consecutive vertical movements.");
    }

    @Override
    public void handle(PacketSendEvent event) {
    }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!OtherUtility.isFlying(event.getPacketType())) return;
        registerMovementCheck("GravityC", this::handleEngineFlag, this::updateEngineMetrics);
        long profiler = Profiler.start();
        try {
            MovementData movementData = profile.getMovementData();
            if (isExempt(movementData)) {
                return;
            }
            if (profile.isBedrockPlayer()) {
                return;
            }

            double deltaY = movementData.getDeltaY();
            double lastDeltaY = movementData.getLastDeltaY();
            boolean clientGround = movementData.isOnGround();
            double normalPred1 = (lastDeltaY - 0.08D) * 0.9800000190734863D;
            if (Math.abs(normalPred1) < 0.005D) normalPred1 = 0.0D;
            GravityUtility.PredictionResult pred1Result = GravityUtility.selectGravityPrediction(
                    profile, movementData, profile.getActionData(), normalPred1, true);
            double normalPred2 = (normalPred1 - 0.08D) * 0.9800000190734863D;
            if (Math.abs(normalPred2) < 0.005D) normalPred2 = 0.0D;
            GravityUtility.PredictionResult pred2Result = GravityUtility.selectGravityPrediction(
                    profile, movementData, profile.getActionData(), normalPred2, true);

            double off1 = Math.abs(deltaY - pred1Result.prediction);
            double off2 = Math.abs(deltaY - pred2Result.prediction);
            double offset = Math.min(off1, off2);
            String predictionType = off1 <= off2 ? pred1Result.type : pred2Result.type;
            String info = "offset " + MovementEngineUtil.theme(offset)
                    + "\nprediction1 " + MovementEngineUtil.theme(pred1Result.prediction)
                    + "\nprediction2 " + MovementEngineUtil.theme(pred2Result.prediction)
                    + "\nnormalPrediction1 " + MovementEngineUtil.theme(normalPred1)
                    + "\nnormalPrediction2 " + MovementEngineUtil.theme(normalPred2)
                    + "\npredictionType " + MsgType.MAIN_THEME_COLOR.getMessage() + predictionType
                    + "\ndeltaY " + MovementEngineUtil.theme(deltaY)
                    + "\nlastDeltaY " + MovementEngineUtil.theme(lastDeltaY)
                    + "\nground " + MovementEngineUtil.theme(clientGround)
                    + "\nserverGround " + MovementEngineUtil.theme(movementData.isServerGround())
                    + "\ntook Damage? " + MsgType.MAIN_THEME_COLOR.getMessage()
                    + (profile.getDamageData().getLastCause() == null ? "No" : profile.getDamageData().getLastCause());
            if (deltaY != 0.0D) {
                verbose(getClass().getSimpleName(), engineBuffer, 3, "Verbose (3)\n" + info);
            }

        } finally {
            Profiler.stop("Gravity C", profiler);
        }
    }

    private boolean isExempt(MovementData data) {
        if (data == null || profile.getTick() < 120) return true;
        if (GravityUtility.isCommonGravityExempt(profile, data, "GravityC", true)) return true;
        return data.getMovingOnIceTicks() > 0 || data.isNearWall() || data.isNearPane();
    }

    private void handleEngineFlag(MovementEngineClient.Flag flag) {
        if (!"GRAVITY_NOT_FOLLOWING".equals(flag.getRuleId())) return;
        JsonObject values = flag.getValues();
        String info = "offset " + MovementEngineUtil.value(values, "offset")
                + "\nprediction1 " + MovementEngineUtil.value(values, "prediction1")
                + "\nprediction2 " + MovementEngineUtil.value(values, "prediction2")
                + "\nnormalPrediction1 " + MovementEngineUtil.value(values, "normalPrediction1")
                + "\nnormalPrediction2 " + MovementEngineUtil.value(values, "normalPrediction2")
                + "\npredictionType " + MovementEngineUtil.value(values, "predictionType")
                + "\ndeltaY " + MovementEngineUtil.value(values, "deltaY")
                + "\nlastDeltaY " + MovementEngineUtil.value(values, "lastDeltaY")
                + "\nground " + MovementEngineUtil.value(values, "ground")
                + "\nserverGround " + MovementEngineUtil.value(values, "serverGround")
                + "\ntook Damage? " + MovementEngineUtil.value(values, "damageCause");
        profile.getCheckHolder().getMovementCheck().failFromMovementEngine(
                "GravityC", "Not following Gravity", info);
    }

    private void updateEngineMetrics(JsonObject metrics) {
        if (metrics == null) return;
        engineBuffer = MovementEngineUtil.number(metrics, "buffer");
    }

}
