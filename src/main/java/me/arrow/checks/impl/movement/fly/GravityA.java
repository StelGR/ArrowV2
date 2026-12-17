package me.arrow.checks.impl.movement.fly;

import com.google.gson.JsonObject;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import me.arrow.core.check.annotation.Experimental;
import me.arrow.core.check.CheckType;
import me.arrow.checks.types.Check;
import me.arrow.enums.MsgType;
import me.arrow.managers.profile.Profile;
import me.arrow.managers.profiler.Profiler;
import me.arrow.movement.engine.MovementEngineClient;
import me.arrow.movement.engine.MovementEngineUtil;
import me.arrow.playerdata.data.impl.ActionData;
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.utils.customutils.OtherUtility;
import static me.arrow.utils.ChatUtils.debugExempt;


@Experimental
public class GravityA extends Check {

    private volatile double engineBufferA;

    public GravityA(Profile profile) {
        super(profile, CheckType.GRAVITY, "A", "Checks whether a player's vertical movement follows normal gravity.");
    }

    @Override
    public void handle(PacketSendEvent event) {
    }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!OtherUtility.isFlying(event.getPacketType())) {
            return;
        }

        registerMovementCheck("GravityA", this::handleEngineFlag, this::updateEngineMetrics);
        long profiler = Profiler.start();

        try {

            MovementData movementData = profile.getMovementData();
            ActionData actionData = profile.getActionData();

            if (isExempt(movementData)) return;

            sendGravityFrame(movementData, actionData);
        } finally {
            Profiler.stop("Gravity A", profiler);
        }
    }

    private void sendGravityFrame(MovementData movementData, ActionData actionData) {
        double deltaY = movementData.getDeltaY();
        boolean onGround = movementData.isOnGround();
        double normalPrediction = getPrediction(profile, deltaY);
        GravityUtility.PredictionResult predictionResult = GravityUtility.selectGravityPrediction(profile, movementData, actionData, normalPrediction, !onGround);
        double prediction = predictionResult.prediction;
        double totalUp = Math.abs(deltaY - prediction);
        if (deltaY != 0.0D) {
            verbose(this.getClass().getSimpleName(), engineBufferA, 4,
                    MsgType.MAIN_THEME_COLOR.getMessage() + "* Verbose (1)"
                            + "\n * motion " + MsgType.MAIN_THEME_COLOR.getMessage() + totalUp
                            + "\n * deltaY " + MsgType.MAIN_THEME_COLOR.getMessage() + deltaY
                            + "\n * prediction " + MsgType.MAIN_THEME_COLOR.getMessage() + prediction
                            + "\n * normalPrediction " + MsgType.MAIN_THEME_COLOR.getMessage() + normalPrediction
                            + "\n * predictionType " + MsgType.MAIN_THEME_COLOR.getMessage() + predictionResult.type
                            + "\n * predictionABS " + MsgType.MAIN_THEME_COLOR.getMessage() + Math.abs(prediction)
                            + "\n * ground " + MsgType.MAIN_THEME_COLOR.getMessage() + movementData.isOnGround()
                            + "\n * lastGround " + MsgType.MAIN_THEME_COLOR.getMessage() + movementData.isLastLastOnGround()
                            + "\n * inAir " + MsgType.MAIN_THEME_COLOR.getMessage() + movementData.isCustomInAir()
                            + "\n * sYGround " + MsgType.MAIN_THEME_COLOR.getMessage() + movementData.isServerYGround()
                            + "\n * sGround " + MsgType.MAIN_THEME_COLOR.getMessage() + movementData.isServerGround()
                            + "\n * pYGround " + MsgType.MAIN_THEME_COLOR.getMessage() + movementData.isPositionYGround());
        }

    }

    private void handleEngineFlag(MovementEngineClient.Flag flag) {
        if (!"GRAVITY_NOT_FOLLOWING".equals(flag.getRuleId())) return;
        JsonObject values = flag.getValues();
        String info = "motion " + MovementEngineUtil.value(values, "motion")
                + "\ndeltaY " + MovementEngineUtil.value(values, "deltaY")
                + "\nprediction " + MovementEngineUtil.value(values, "prediction")
                + "\nnormalPrediction " + MovementEngineUtil.value(values, "normalPrediction")
                + "\npredictionType " + MovementEngineUtil.value(values, "predictionType")
                + "\nground " + MovementEngineUtil.value(values, "ground")
                + "\ninAir " + MovementEngineUtil.value(values, "inAir")
                + "\nsYGround " + MovementEngineUtil.value(values, "sYGround")
                + "\nsGround " + MovementEngineUtil.value(values, "sGround")
                + "\npYGround " + MovementEngineUtil.value(values, "pYGround");
        profile.getCheckHolder().getMovementCheck().failFromMovementEngine(
                "GravityA", "Not following Gravity", info);
    }

    private void updateEngineMetrics(JsonObject metrics) {
        if (metrics != null) engineBufferA = MovementEngineUtil.number(metrics, "buffer");
    }

    private double getPrediction(Profile user, double deltaY) {
        MovementData md = user.getMovementData();
        double lastDeltaY = Double.isFinite(md.getLastDeltaY()) ? md.getLastDeltaY() : 0.0D;
        if (md.isOnGround()) return 0.0D;

//        if (profile.getMovementData().getSinceLevitationEffectTicks() < 10 && profile.getPotionData().getLevitationTicks() > 0) {
//            int amp = user.getPotionData().getLevitationAmplifier();
//            double levPerTick = (0.9D * (amp + 1)) / 20.0D;
//            double predicted = lastDeltaY + levPerTick;
//            return Double.isFinite(predicted) ? predicted : levPerTick;
//        }

        if (md.isLastOnGround() && deltaY > 0.0D) {
            return 0.42D + (user.getPotionData().getJumpAmplifier() * 0.1D);
        }

        double gravity = user.getPotionData().isHasSlowFalling() ? 0.01D : 0.08D;
        double predicted = (lastDeltaY - gravity) * 0.9800000190734863D;
        if (user.getPotionData().isHasSlowFalling() && predicted < -0.125D) predicted = -0.125D;
        if (predicted < -3.92D) predicted = -3.92D;
        return Double.isFinite(predicted) ? predicted : 0.0D;
    }

    boolean isExempt(MovementData movementData) {
        if (GravityUtility.isCommonGravityExempt(profile, movementData, "GravityA")) {
            return true;
        }
        if (movementData.isNearShelfMushroom() || movementData.isNearDripLeaf()) {
            debugExempt("specialPlant", "GravityA");
            return true;
        }
        return false;
    }

}
