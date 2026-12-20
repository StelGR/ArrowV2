package me.arrow.checks.impl.movement.speed;

import com.google.gson.JsonObject;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import me.arrow.core.check.annotation.Experimental;
import me.arrow.core.check.CheckType;
import me.arrow.checks.types.Check;
import me.arrow.managers.profile.Profile;
import me.arrow.movement.engine.MovementEngineClient;
import me.arrow.movement.engine.MovementEngineUtil;
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.playerdata.data.impl.RotationData;
import me.arrow.utils.ChatUtils;
import me.arrow.utils.customutils.OtherUtility;

// this is a very decent check, it accounts for acceleration and deceleration, the acceleration part is based off of OpenKarhu's speed b
// it does have alot of improvements though, but it has some issues with modified attribute speed, remember the goal of the anticheat is to work on ALL minecraft versions.

@Experimental
public class SpeedB extends Check {
    public SpeedB(Profile profile) {
        super(profile, CheckType.SPEED, "B", "Checks for deceleration/acceleration (Prediction By KarhuAC)");
    }

    @Override
    public void handle(PacketSendEvent event) {

    }

    @Override
    public void handle(PacketReceiveEvent event) {

        if (!OtherUtility.isFlying(event.getPacketType())) return;

        MovementData movementData = profile.getMovementData();
        RotationData rotationData = profile.getRotationData();

        double deltaX = movementData.getPostElytraAdjustedDeltaX();
        double deltaZ = movementData.getPostElytraAdjustedDeltaZ();
        double deltaY = movementData.getPostElytraAdjustedDeltaY();
        double deltaXZ = Math.hypot(deltaX, deltaZ);
        boolean serverGround = movementData.isServerGround();
        boolean clientGround = movementData.isOnGround();
        boolean sprinting = profile.getActionData().isSprinting();

        double velocityH = profile.getVelocityData().getTotalHorizontalVelocity();

        registerMovementCheck("SpeedB", this::handleMovementFlag, this::updateEngineMetrics);
        verbose(getClass().getSimpleName(), 0.0D, 45.0D, "Verbose (Accel)"
                + "\ndeltaXZ " + deltaXZ
                + "\ndeltaY " + deltaY
                + "\ndeltaX " + deltaX
                + "\ndeltaZ " + deltaZ
                + "\nyaw " + rotationData.getYaw()
                + "\nclientGround " + clientGround
                + "\nserverGround " + serverGround
                + "\nsprinting " + sprinting
                + "\nvelocity " + velocityH);
    }

    private void handleMovementFlag(MovementEngineClient.Flag flag) {
        JsonObject values = flag.getValues();
        if ("INVALID_ACCELERATION".equals(flag.getRuleId())) {
            String info = "deltaXZ " + MovementEngineUtil.value(values, "deltaXZ")
                    + "\ndeltaY " + MovementEngineUtil.value(values, "deltaY")
                    + "\nprediction " + MovementEngineUtil.value(values, "prediction")
                    + "\nfriction " + MovementEngineUtil.value(values, "friction")
                    + "\ncarryFriction " + MovementEngineUtil.value(values, "carryFriction")
                    + "\nsneakMultiplier " + MovementEngineUtil.value(values, "sneakMultiplier")
                    + "\nswiftSneakLevel " + MovementEngineUtil.value(values, "swiftSneakLevel")
                    + "\nactionSneaking " + MovementEngineUtil.value(values, "actionSneaking")
                    + "\nsinceSneakingTicks " + MovementEngineUtil.value(values, "sinceSneakingTicks")
                    + "\ncurrentBlockFriction " + MovementEngineUtil.value(values, "currentBlockFriction")
                    + "\nclientGround " + MovementEngineUtil.value(values, "clientGround")
                    + "\nserverGround " + MovementEngineUtil.value(values, "serverGround")
                    + "\nvelocity " + MovementEngineUtil.value(values, "velocity");
            profile.getCheckHolder().getMovementCheck().failFromMovementEngine(
                    flag.getTargetCheckId(), "Invalid acceleration", info);
        } else if ("INVALID_DECELERATION".equals(flag.getRuleId())) {
            String info = "deltaYaw " + MovementEngineUtil.value(values, "deltaYaw")
                    + "\nlastDeltaYaw " + MovementEngineUtil.value(values, "lastDeltaYaw")
                    + "\naccel " + MovementEngineUtil.value(values, "accel")
                    + "\nmdAccel " + MovementEngineUtil.value(values, "mdAccel")
                    + "\ndeltaXZ " + MovementEngineUtil.value(values, "deltaXZ")
                    + "\nlastDeltaXZ " + MovementEngineUtil.value(values, "lastDeltaXZ");
            profile.getCheckHolder().getMovementCheck().failFromMovementEngine(
                    flag.getTargetCheckId(), "Invalid deceleration", info);
        }
    }

    private void updateEngineMetrics(JsonObject metrics) {
        if (metrics != null && metrics.has("exemptReason")) {
            ChatUtils.debugExempt(MovementEngineUtil.string(metrics, "exemptReason", "unknown"), getClass().getSimpleName());
        }
        if (metrics != null && metrics.has("valid") && !MovementEngineUtil.bool(metrics, "valid")) {
            ChatUtils.debugExempt(MovementEngineUtil.string(metrics, "invalidReason", "unknown"), getClass().getSimpleName());
        }
    }

}

