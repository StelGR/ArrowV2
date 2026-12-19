package me.arrow.checks.impl.movement.speed;

import com.google.gson.JsonObject;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import me.arrow.core.check.annotation.Experimental;
import me.arrow.core.check.CheckType;
import me.arrow.checks.impl.movement.speed.SpeedMath.MovementMath;
import me.arrow.checks.types.Check;
import me.arrow.enums.MsgType;
import me.arrow.managers.profile.Profile;
import me.arrow.movement.engine.MovementEngineClient;
import me.arrow.movement.engine.MovementEngineManager;
import me.arrow.movement.engine.MovementEngineUtil;
import me.arrow.playerdata.data.impl.ActionData;
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.playerdata.data.impl.RotationData;
import me.arrow.utils.ReflectionUtils;
import me.arrow.utils.custom.materials.MaterialType;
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
        ActionData actionData = profile.getActionData();
        RotationData rotationData = profile.getRotationData();

        double deltaX = movementData.getPostElytraAdjustedDeltaX();
        double deltaZ = movementData.getPostElytraAdjustedDeltaZ();
        double deltaY = movementData.getPostElytraAdjustedDeltaY();
        double deltaXZ = Math.hypot(deltaX, deltaZ);
        boolean serverGround = movementData.isServerGround();
        boolean clientGround = movementData.isOnGround();
        boolean sprinting = actionData.isSprinting();

        double velocityH = profile.getVelocityData().getTotalHorizontalVelocity();

        runPrediction(movementData, actionData);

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

    private double predictionBuffer;

    String leniencyReason;

    public void runPrediction(MovementData movementData, ActionData actionData) {

        MovementMath sim = profile.getSimulation();
        // Match Karhu's NMS value parser: this threshold includes the current
        // sprint state exactly once, while MovementMath itself brute-forces
        // sprint from a speed value with that modifier removed.
        double attributeSpeed = ReflectionUtils.getPlayerMovementSpeedWithoutSprint(profile.getPlayer());
        if (actionData.isSprinting()) {
            attributeSpeed *= 1.0D + 0.3F;
        }
        if (!Double.isFinite(attributeSpeed) || attributeSpeed <= 0.0D) {
            attributeSpeed = 0.1D;
        }

        // Speed C's entry conditions, translated only to Arrow's shared data.
        double measuredDeltaX = movementData.getPostElytraAdjustedDeltaX();
        double measuredDeltaZ = movementData.getPostElytraAdjustedDeltaZ();
        double measuredDeltaXZ = Math.hypot(measuredDeltaX, measuredDeltaZ);
        double previousDeltaXZ = Math.hypot(
                movementData.getPostElytraAdjustedLastDeltaX(),
                movementData.getPostElytraAdjustedLastDeltaZ()
        );


        if (isPredictionExempt(movementData, attributeSpeed, measuredDeltaXZ, previousDeltaXZ)) return;

        leniencyReason = "default";

        final double leniency = getLeniency(0.003D, movementData, actionData);
        double predicted = sim.getOutputXZ();

        double diff = measuredDeltaXZ - predicted;

        verbose(this.getClass().getSimpleName(), predictionBuffer, 2, "Verbose" + "\npredicted " + predicted
                + "\nlowest " + sim.getLowestMatch()
                + "\nattribute " + sim.getAttributeSpeed()
                + "\ndiff " + diff
                + "\nstrafe " + sim.getMoveStrafe()
                + "\nforward " + sim.getMoveForward()
                + "\nonGround " + movementData.isOnGround()
                + "\nlastOnGround " + movementData.isLastOnGround()
                + "\nlastLastOnGround " + movementData.isLastLastOnGround()
                + "\nclientAirTicks " + movementData.getClientAirTicks()
                + "\njumped " + sim.isJumped()
                + "\nleniency " + leniency
                + "\nleniencyReason " + leniencyReason
                + "\nsprinting " + sim.isSprinting()
                + "\ndeltaXZ " + measuredDeltaXZ
                + "\nvel " + profile.getVelocityData().getTotalVelocity()
                + "\nuseItem " + sim.isUseItem()
                + "\nmoveTicks " + movementData.getMovingTicks()
                + "\nscenarios " + sim.getScenarioAmount());

        if (sim.getLowestMatch() > leniency && MovementEngineManager.isSimulationModeEnabled()) {
            if (++predictionBuffer > 6) {
                fail("Prediction", "Failed Prediction", "predicted " + MsgType.MAIN_THEME_COLOR.getMessage() + predicted
                        + "\nlowest " + MsgType.MAIN_THEME_COLOR.getMessage() + sim.getLowestMatch()
                        + "\nattribute " + MsgType.MAIN_THEME_COLOR.getMessage() + sim.getAttributeSpeed()
                        + "\ndiff " + MsgType.MAIN_THEME_COLOR.getMessage() + diff
                        + "\nleniency " + MsgType.MAIN_THEME_COLOR.getMessage() + leniency
                        + "\nsprinting " + MsgType.MAIN_THEME_COLOR.getMessage() + sim.isSprinting()
                        + "\ndeltaXZ " + MsgType.MAIN_THEME_COLOR.getMessage() + measuredDeltaXZ
                        + "\nvel " + MsgType.MAIN_THEME_COLOR.getMessage() + profile.getVelocityData().getTotalVelocity()
                        + "\nuseItem " + MsgType.MAIN_THEME_COLOR.getMessage() + sim.isUseItem()
                        + "\nmoveTicks " + MsgType.MAIN_THEME_COLOR.getMessage() + movementData.getMovingTicks()
                        + "\nscenarios " + MsgType.MAIN_THEME_COLOR.getMessage() + sim.getScenarioAmount());

                predictionBuffer = 6.0D;
            }
        } else {
            predictionBuffer = Math.max(0.0D, predictionBuffer - 0.075D);
        }

    }


    private double getLeniency(double threshold, MovementData movementData, ActionData actionData) {
        double leniency = threshold + movementData.getHorizontalRounding();

        boolean entity = movementData.getSinceCollideTicks() <= 2;
        boolean waterPush = movementData.getSinceNearWaterTicks() <= 4;
        int lastInLiquid = movementData.getSinceInsideWaterTicks();
        boolean modernMovement = profile.getVersion().isNewerThan(ClientVersion.V_1_12_2);
        boolean onWater = movementData.isInsideWater() || movementData.isOnTopOfWater();

        if (movementData.getMovingTicks() <= 3) {
            leniency += (offsetMove() + clamp()) * 2;
            leniencyReason += ", lowMovingTicks";
        }

        if (movementData.isUnderblock()) {
            leniency += 0.04;
            leniencyReason += ", underblock";
        }

        boolean justJumpedFromSolid = !movementData.isOnGround()
                && (movementData.isLastOnGround() || movementData.isLastOnBoat() || movementData.getSinceOnBoatTicks() <= 1)
                && movementData.getClientAirTicks() <= 2;
        if (justJumpedFromSolid) {
            leniency += 0.04;
            leniencyReason += ", justJumped";
        }

        if (movementData.isOnBoat() || movementData.isLastOnBoat() || movementData.getSinceOnBoatTicks() <= 4) {
            leniency += 0.06;
            leniencyReason += ", boatMovement";
        }

        if (movementData.isNearWall()) {
            leniency += 0.04;
            leniencyReason += ", nearWall";
        }

        if (profile.getSimulation().getEdgeSneakTick() > 0
                && profile.getTick() - profile.getSimulation().getEdgeSneakTick() <= 3) {
            leniency += 0.15D;
            leniencyReason += ", edgeSneak";
        }
        if (movementData.getSinceSoulTicks() <= 3) {
            leniency += 0.05;
            leniencyReason += ", soulTicks";
        }
        if (movementData.getSinceSlimeTicks() <= 3) {
            leniency += 0.05;
            leniencyReason += ", slimeTicks";
        }

        if (movementData.getNearbyBlocksResult() != null
                && movementData.getNearbyBlocksResult().getBlockTypes().stream().anyMatch(material -> MaterialType.isMaterial(material.name(), MaterialType.BERRIES))) {
            leniency += 0.05;
            leniencyReason += ", berries";
        }
        if (movementData.isOnHoney() || (movementData.getSinceHoneyTicks() <= 3)) {
            leniency += 0.05;
            leniencyReason += ", honey/Ticks";
        }

        if (waterPush) {
            leniency += 0.02D;
            leniencyReason += ", waterPush";
        }

        if (actionData.getLastBlockPlaceAttemptTicks() <= profile.getConnectionData().getClientTickTrans() + 3) {
            leniency += 0.12D;
            leniencyReason += ", bucketPlace";
        }

        if (modernMovement && !movementData.isWasInWater() && movementData.isWasWasInWater() && !waterPush) {
            leniency += 0.05D;
            leniencyReason += ", leavingWater2";
        }
        if (modernMovement && !onWater && movementData.isWasInWater() && !waterPush) {
            leniency += 0.005D;
            leniencyReason += ", leavingWater";
        }
        if (modernMovement && movementData.getSinceInsideWaterTicks() <= 1) {
            leniency += 0.02D;
            leniencyReason += ", recentWater";
        }
        if (!movementData.isWasInWater()
                && lastInLiquid > 2
                && lastInLiquid <= 5 + Math.min(15, profile.getConnectionData().getClientTickTrans())) {
            leniency += 0.05D;
            leniencyReason += ", postWater";
        }

        if (movementData.getLastFrictionFactorUpdateTicks() <= profile.getConnectionData().getClientTickTrans() + 1) {
            leniency += 0.2D;
            leniencyReason += ", frictionUncertain";
        }

        int ghostLiquidWebTicks = Math.min(
                profile.getBlockProcessor().getLastGhostLiquidWebTick(),
                profile.getBlockProcessor().getLastPendingPhysicsPlaceTick()
        );

        if (ghostLiquidWebTicks < 10 + (profile.getConnectionData().getClientTickTrans() * 4)) {
            leniency += 0.1;
            leniencyReason += ", ghostLiquid/Bucket";
        }

        if (movementData.getServerGroundTicks() < 5) {
            leniency += 0.05;
        }

        if (movementData.isNearWebs()) {
            leniency += 0.25;
            leniencyReason += ", webs";
        }
        if (movementData.getSincePowderSnowTicks() <= 3) {
            leniency += 0.25; 
            leniencyReason += ", powderSnowTicks";
        }
        if (entity) {
            leniency += 0.055D;
            leniencyReason += ", entityPush";
        }

        return leniency;
    }

    public double offsetMove() {
        return profile.getVersion().isNewerThanOrEquals(ClientVersion.V_1_18_2) ? 0.0002 : 0.03;
    }

    public double clamp() {
        return profile.getVersion().getProtocolVersion() > 47 ? 0.003D : 0.005D;
    }

    private void resetPredictionBuffers() {
        predictionBuffer = Math.max(0.0D, predictionBuffer - 0.005D);
    }

    public boolean isPredictionExempt(MovementData movementData, double attributeSpeed,
                                      double measuredDeltaXZ, double previousDeltaXZ) {
        boolean exempt = exempt("belowAttributeSpeed", measuredDeltaXZ < attributeSpeed)
                || exempt("lowLastDeltaXZ", previousDeltaXZ < offsetMove() + 0.01)
                || exempt("nearClimbable", movementData.isNearClimbable())
                || exempt("cancelled", profile.shouldCancel())
                || exempt("velocity", profile.getVelocityData().isTakingVelocity())
                || exempt("recentPiston", movementData.getSinceNearPistonTicks() <= 3)
                || exempt("recentFlight", profile.getLastFlightToggleTimer().hasNotPassed(30))
                || exempt("recentGliding", movementData.getSinceGlidingTicks() <= 15)
                || exempt("recentRiptiding", movementData.getSinceRiptidingTicks() < 15)
                || exempt("nearBed", movementData.isNearBed())
                || exempt("recentCollision", movementData.getSinceCollideTicks() <= 2)
                || exempt("recentGhostBlock", movementData.getSinceOnGhostBlock() < 2);
        if (exempt) resetPredictionBuffers();
        return exempt;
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
            me.arrow.utils.ChatUtils.debugExempt(MovementEngineUtil.string(metrics, "exemptReason", "unknown"), getClass().getSimpleName());
        }
        if (metrics != null && metrics.has("valid") && !MovementEngineUtil.bool(metrics, "valid")) {
            me.arrow.utils.ChatUtils.debugExempt(MovementEngineUtil.string(metrics, "invalidReason", "unknown"), getClass().getSimpleName());
        }
    }

}

