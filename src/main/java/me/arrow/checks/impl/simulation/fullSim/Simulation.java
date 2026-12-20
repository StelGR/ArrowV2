package me.arrow.checks.impl.simulation.fullSim;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import me.arrow.checks.impl.movement.fly.GravityUtility;
import me.arrow.checks.impl.movement.speed.SpeedMath.MovementMath;
import me.arrow.checks.types.Check;
import me.arrow.core.check.CheckType;
import me.arrow.enums.MsgType;
import me.arrow.managers.profile.Profile;
import me.arrow.movement.engine.MovementEngineManager;
import me.arrow.playerdata.data.impl.LiquidData;
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.playerdata.data.impl.VelocityData;
import me.arrow.utils.customutils.OtherUtility;
import me.arrow.utils.custom.BoundingBox;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.util.Vector;
import java.util.List;

/** Local movement prediction, used when simulation mode is enabled or the engine is unavailable. */
public class Simulation extends Check {
    private double horizontalBuffer, verticalBuffer, groundBuffer;
    private int positionlessTicks, bubbleContact, sprintEdgeAirTicks;
    private double geyserLimit;
    private final PistonMotion pistons = new PistonMotion();
    private final AirStrafeEvidence airStrafe = new AirStrafeEvidence();
    private boolean wasRiptiding;
    private int riptideWindow;
    private double riptideX, riptideY, riptideZ;

    /** Called from the server's piston event after cancellation has been resolved. */
    public void recordPiston(Block piston, BlockFace direction, List<Block> blocks, boolean retracting) {
        if (!dataWorldMatches(piston)) return;
        BoundingBox box = profile.getBoundingBox();
        if (box == null || Math.abs(box.getMinX() - piston.getX()) > 16
                || Math.abs(box.getMinY() - piston.getY()) > 16
                || Math.abs(box.getMinZ() - piston.getZ()) > 16) return;
        BlockFace facing = retracting ? PistonMotion.facing(piston, direction) : direction;
        pistons.record(box, piston, facing, blocks, retracting);
    }

    private boolean dataWorldMatches(Block block) {
        MovementData data = profile.getMovementData();
        return data != null && data.getLocation() != null && data.getLocation().getWorld() != null
                && data.getLocation().getWorld().equals(block.getWorld());
    }

    public Simulation(Profile profile) {
        super(profile, CheckType.SIMULATION, "", "Simulation check");
    }

    @Override
    public void handle(PacketSendEvent event) {
    }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (OtherUtility.isFlying(event.getPacketType())) runPrediction();
    }

    private void runPrediction() {
        MovementMath model = profile.getSimulation();
        if (!isEnabled() || !MovementEngineManager.isSimulationModeEnabled()) {
            horizontalBuffer = verticalBuffer = groundBuffer = 0.0D;
            positionlessTicks = bubbleContact = 0;
            sprintEdgeAirTicks = 0;
            geyserLimit = 0.0D;
            wasRiptiding = false;
            riptideWindow = 0;
            model.resetVertical();
            model.resetStrafePrecision();
            airStrafe.reset();
            return;
        }

        MovementData data = profile.getMovementData();
        StuckMotion stuck = model.getStuckMotion();
        int previousBubble = bubbleContact;
        bubbleContact = data.getLiquidData().getBubble().active() ? 1 : 0;
        double previousGeyser = geyserLimit;
        geyserLimit = profile.getGeysersTracker().getLaunchLimit();
        updateRiptide(data);
        boolean hasPosition = data.isPacketMoving();
        int omittedPositions = positionlessTicks;
        boolean riptideActive = riptideWindow > 0;
        if (hasPosition && riptideActive) riptideWindow--;
        positionlessTicks = hasPosition ? 0 : Math.min(20, positionlessTicks + 1);
        if (hasPosition) {
            boolean supported = hasCollisionSupport(data);
            boolean previouslySupported = data.isLastGroundContact()
                    || hasCollisionSupport(data.getLastNearbyBlocksResult());
            // Losing foot contact on takeoff is normal. Only carry edge uncertainty
            // when the new footprint actually left the launch surface.
            if (!data.isOnGround() && previouslySupported && !supported && data.getDeltaXZ() > 0.0D
                    && data.getNearbyBlocksResult() != null && data.getLastLocation() != null
                    && leftSupport(data.getLastLocation().getY(), data.getNearbyBlocksResult().getGroundContactY())) {
                sprintEdgeAirTicks = 14;
            } else if (supported) {
                sprintEdgeAirTicks = 0;
            } else if (sprintEdgeAirTicks > 0) {
                sprintEdgeAirTicks--;
            }
        }
        // A position may cover several client ticks. Web displacement is often
        // below the protocol's reporting threshold, especially on old clients.
        if (stuck.unknown() || ((stuck.stuck() || stuck.resetCarry()) && (!hasPosition || omittedPositions > 0))) {
            model.resetStrafePrecision();
            airStrafe.reset();
            model.resetVertical();
            horizontalBuffer = verticalBuffer = groundBuffer = 0.0D;
            sprintEdgeAirTicks = 0;
            return;
        }
        if (isExempt(data, previousBubble)) {
            horizontalBuffer = Math.max(0.0D, horizontalBuffer - 0.05D);
            verticalBuffer = Math.max(0.0D, verticalBuffer - 0.05D);
            groundBuffer = Math.max(0.0D, groundBuffer - 0.05D);
            positionlessTicks = 0;
            sprintEdgeAirTicks = 0;
            model.resetVertical();
            model.resetStrafePrecision();
            airStrafe.skip();
            return;
        }

        boolean ordinaryVertical = !data.getLiquidData().active() && !stuck.stuck() && !stuck.resetCarry();
        double ordinaryPrediction = 0.0D;
        if (ordinaryVertical) {
            ordinaryPrediction = model.predictVertical(data, hasPosition);
        } else {
            model.resetVertical();
        }

        // Position can be omitted near the client movement threshold. Keep
        // advancing the vertical trajectory even while waiting for a report.
        if (!hasPosition && positionlessTicks < 5) {
            model.resetStrafePrecision();
            airStrafe.skip();
            horizontalBuffer = Math.max(0.0D, horizontalBuffer - 0.01D);
            verticalBuffer = Math.max(0.0D, verticalBuffer - 0.01D);
            groundBuffer = Math.max(0.0D, groundBuffer - 0.01D);
            return;
        }

        double horizontalScale = stuck.horizontalScale(), verticalScale = stuck.verticalScale();
        MovementMath math = model;
        boolean bedrock = profile.isBedrockPlayer();
        double actualXZ = Math.hypot(data.getPostElytraAdjustedDeltaX(), data.getPostElytraAdjustedDeltaZ());
        boolean collisionDataKnown = math.isCollisionDataKnown();
        double predictedXZ = collisionDataKnown ? math.getOutputXZ() : actualXZ;
        double horizontalError = collisionDataKnown ? math.getLowestMatch() : 0.0D;
        double horizontalTolerance = horizontalTolerance(data, bedrock, horizontalScale);
        if (sprintEdgeAirTicks > 0 && !data.isOnGround()
                && (profile.getActionData().isSprinting() || profile.getActionData().isLastSprinting())) {
            horizontalTolerance += 0.012D;
        }
        double predictedX = math.getOutputX(), predictedZ = math.getOutputZ();
        double actualX = data.getPostElytraAdjustedDeltaX(), actualZ = data.getPostElytraAdjustedDeltaZ();
        PistonMotion.Push push = hasPosition ? pistons.next(profile.getConnectionData().getClientTickTrans(), data.getDeltaY()) : null;
        boolean preciseStrafe = false;
        boolean measurable = push == null && collisionDataKnown && canMeasureStrafe(data, hasPosition, omittedPositions, bedrock,
                riptideActive, horizontalScale, previousBubble);
        boolean dry = measurable && !data.isInsideWater() && !data.isWasInWater()
                && !data.getLiquidData().active() && !data.hasClimbableContact()
                && profile.getVelocityData().getSimulationVelocity() == null && !stuck.resetCarry();
        boolean overspeed = dry && sprintEdgeAirTicks == 0 && airStrafe.sampleSpeed(actualXZ, math.getMaxSpeed());
        measurable &= data.isLastGroundContact() == data.isLastLastGroundContact();
        boolean airSample = dry && measurable && !data.isOnGround() && !data.isLastOnGround() && !data.isLastLastOnGround();
        if (airSample) {
            model.resetStrafePrecision();
            preciseStrafe = airStrafe.sampleAcceleration(actualXZ, data.getAccelXZ(), horizontalError,
                    horizontalTolerance, profile.getRotationData().getDeltaYaw(), profile.getRotationData().getLastDeltaYaw())
                    || airStrafe.sample(actualX, actualZ, predictedX, predictedZ);
        } else {
            airStrafe.skip();
            if (measurable && !math.isPartialInput() && data.isOnGround()) {
                preciseStrafe = model.sampleStrafe(actualX, actualZ, math.getOutputX(), math.getOutputZ());
            } else model.resetStrafePrecision();
        }
        // LiquidData tracks carried momentum across water entry and exit.
        double lavaLimit = data.getLiquidData().lavaHorizontalLimit();
        if (!stuck.stuck() && !stuck.resetCarry() && lavaLimit >= 0.0D) {
            predictedXZ = lavaLimit;
            horizontalError = Math.max(0.0D, actualXZ - predictedXZ);
        } else if (!stuck.stuck() && !stuck.resetCarry() && data.isWaterPredictionActive() && data.getExpectedWaterDeltaXZ() > 0.0D) {
            double waterLimit = data.getExpectedWaterDeltaXZ();
            double waterError = Math.max(0.0D, actualXZ - waterLimit);
            if (canCheckWaterDirection(data, bedrock, riptideActive)) {
                horizontalError = Math.max(horizontalError, waterError);
            } else {
                predictedXZ = waterLimit;
                horizontalError = waterError;
            }
        }
        if (push != null) {
            double px = PistonMotion.axis(predictedX, actualX, push.x, push.slime);
            double pz = PistonMotion.axis(predictedZ, actualZ, push.z, push.slime);
            double error = Math.hypot(actualX - px, actualZ - pz);
            if (error < horizontalError) {
                horizontalError = error;
                predictedXZ = Math.hypot(px, pz);
            }
        }
        if (riptideActive) {
            double rx = ((stuck.resetCarry() ? 0.0D : data.getLastDeltaX() * 0.91D) + riptideX) * horizontalScale;
            double rz = ((stuck.resetCarry() ? 0.0D : data.getLastDeltaZ() * 0.91D) + riptideZ) * horizontalScale;
            double error = Math.max(0.0D, Math.hypot(actualX - rx, actualZ - rz) - 0.13D * horizontalScale);
            if (error < horizontalError) {
                horizontalError = error;
                predictedXZ = Math.hypot(rx, rz);
            }
        }

        double actualY = data.getDeltaY();
        double predictedY = 0.0D;
        double verticalError = 0.0D;
        double verticalTolerance = bedrock ? 0.025D : 1.0E-5D;
        boolean checkVertical = ordinaryVertical
                ? data.getNearbyBlocksResult() != null && !data.getNearbyBlocksResult().hasUnresolvedCollisionShape()
                    && !data.isOnBoat() && !GravityUtility.hasRecentGravitySupportChange(profile, 3)
                : (hasPosition || !data.getLiquidData().active()) && !data.isNearWall() && !data.isUnderblock()
                    && !(data.getLiquidData().active() && (stuck.stuck() || stuck.resetCarry()))
                    && !data.isNearStepMaterial() && !data.isOnBoat()
                    && !GravityUtility.hasRecentGravitySupportChange(profile, 3);
        boolean slimeLaunch = ordinaryVertical && PistonMotion.launches(push, actualY);
        if (slimeLaunch) model.launchVertical(push.y);
        if (checkVertical) {
            if (ordinaryVertical) {
                predictedY = ordinaryPrediction;
            } else if (data.getLiquidData().active()) {
                LiquidData liquid = data.getLiquidData();
                predictedY = liquid.prediction;
                verticalTolerance = Math.max(verticalTolerance, liquid.tolerance);
                predictedY *= verticalScale;
            } else {
                predictedY = predictVertical(data, actualY, stuck.resetCarry() ? 0.0D : data.getLastDeltaY(),
                        verticalScale, stuck.web());
            }
            double baseY = predictedY;
            if (bedrock && data.getLocation() != null) {
                verticalTolerance += Math.min(0.05D,
                        2.0D * Math.ulp((float) data.getLocation().getY()));
            }
            if (push != null && push.y != 0) {
                double displaced = PistonMotion.axis(predictedY, actualY, push.y, push.slime);
                if (Math.abs(actualY - displaced) < Math.abs(actualY - predictedY)) predictedY = displaced;
            }
            if (riptideActive) {
                double launched = ((stuck.resetCarry() ? 0.0D : data.getLastDeltaY()) + riptideY) * verticalScale;
                if (Math.abs(actualY - launched) < Math.abs(actualY - predictedY)) predictedY = launched;
                launched = baseY + riptideY * verticalScale;
                if (Math.abs(actualY - launched) < Math.abs(actualY - predictedY)) predictedY = launched;
            }
            Vector velocity = profile.getVelocityData().getSimulationVelocity();
            if (velocity != null) {
                double launched = (profile.getVelocityData().isSimulationAdditive() ? baseY : 0.0D)
                        + velocity.getY() * verticalScale;
                if (Math.abs(actualY - launched) < Math.abs(actualY - predictedY)) predictedY = launched;
            }
            double limit = Math.max(previousGeyser, geyserLimit);
            if (limit > 0.0D && predictedY < limit) {
                double boosted = predictedY + 0.20000000298023224D;
                if (Math.abs(actualY - boosted) < Math.abs(actualY - predictedY)) predictedY = boosted;
            }
            // A slime collision may clip the first upward displacement.
            // Subsequent frames use the ordinary gravity step from the observed rise.
            if (profile.isBouncingOnSlime() && data.getLastDeltaY() <= 0.0D && actualY > 0.0D) {
                double launch = data.getSlimeProcessor().getLaunchVelocity();
                if (launch > 0.0D && actualY <= launch + 0.03D) predictedY = actualY;
            }
            verticalError = Math.abs(actualY - predictedY);
            if (!slimeLaunch && ordinaryVertical && hasPosition && omittedPositions == 0
                    && Math.abs(actualY - baseY) > verticalTolerance && verticalError <= verticalTolerance) {
                model.resyncVertical(data, actualY / verticalScale);
            }
        }

        horizontalBuffer = preciseStrafe || overspeed ? 7.0D
                : updateBuffer(horizontalBuffer, hasPosition && horizontalError > horizontalTolerance);
        verticalBuffer = checkVertical
                ? updateVerticalBuffer(verticalBuffer, verticalError, verticalTolerance) : Math.max(0.0D, verticalBuffer - 0.05D);
        groundBuffer = updateGroundBuffer(data, hasPosition, groundBuffer);

        if (profile.isVerbose()) {
            verbose(getClass().getSimpleName(), Math.max(groundBuffer, Math.max(horizontalBuffer, verticalBuffer)), 6.0D,
                    "Movement prediction\ndeltaXZ " + actualXZ + "\npredictedXZ " + predictedXZ
                            + "\nhorizontalOffset " + horizontalError + "\nhorizontalTolerance " + horizontalTolerance
                            + "\ndeltaY " + actualY + "\npredictedY " + predictedY
                            + "\nverticalOffset " + verticalError + "\nverticalTolerance " + verticalTolerance
                            + "\nentityPushers " + data.getEntityPush().count
                            + "\npreviousEntityPushers " + data.getLastEntityPush().count
                            + "\nentityPushXZ " + data.getEntityPush().x + " | " + data.getEntityPush().z);
        }

        if (horizontalBuffer > 6.0D || verticalBuffer > 6.0D || groundBuffer > 6.0D) {
            String axis = groundBuffer > 6.0D ? "ground" : horizontalBuffer > 6.0D ? "horizontal" : "vertical";
            String theme = MsgType.MAIN_THEME_COLOR.getMessage();
            fail("Movement prediction (" + axis + ")",
                    "deltaXZ " + theme + actualXZ
                            + "\npredictedXZ " + theme + predictedXZ
                            + "\nhorizontalOffset " + theme + horizontalError
                            + "\nhorizontalTolerance " + theme + horizontalTolerance
                            + "\ndeltaY " + theme + actualY
                            + "\npredictedY " + theme + predictedY
                            + "\nverticalOffset " + theme + verticalError
                            + "\nverticalTolerance " + theme + verticalTolerance
                            + "\nforwardLimit " + theme + math.getMaxSpeed()
                            + "\noverspeed " + theme + overspeed
                            + "\naccelXZ " + theme + data.getAccelXZ()
                            + "\nstrafePrecision " + theme + preciseStrafe
                            + "\nstrafeMean " + theme + (airSample ? airStrafe.getLastMean() : model.getLastStrafeMean())
                            + "\nentityPushers " + theme + data.getEntityPush().count
                            + "\npreviousEntityPushers " + theme + data.getLastEntityPush().count
                            + "\nentityPushXZ " + theme + data.getEntityPush().x + " | " + data.getEntityPush().z
                            + "\npacketGround " + theme + data.isOnGround()
                            + "\ngroundContact " + theme + (data.getNearbyBlocksResult() != null
                                && data.getNearbyBlocksResult().hasGroundContact(0.001D))
                            + "\nbedrock " + theme + bedrock
                            + (stuck.web() ? "\nweb true\ncollisionKnown " + theme + collisionDataKnown
                                + "\npreviousSupportY " + theme + (data.getLastNearbyBlocksResult() == null
                                    ? Double.NaN : data.getLastNearbyBlocksResult().getGroundContactY())
                                + "\npreviousFeetY " + theme + (data.getLastLocation() == null
                                    ? Double.NaN : data.getLastLocation().getY()) : ""));
            if (horizontalBuffer > 6.0D) horizontalBuffer = 6.0D;
            if (verticalBuffer > 6.0D) verticalBuffer = 6.0D;
            if (groundBuffer > 6.0D) groundBuffer = 6.0D;
        }
    }

    private boolean canCheckWaterDirection(MovementData data, boolean bedrock, boolean riptide) {
        return !bedrock && !riptide && data.isInsideWater() && data.isWasInWater() && data.isWasWasInWater()
                && !data.isInsideFlowingWater() && !data.isWasInsideFlowingWater() && !profile.isSwimming()
                && !data.isNearWall() && !data.isUnderblock() && !data.isNearStepMaterial()
                && data.isLastGroundContact() == data.isLastLastGroundContact()
                && profile.getActionData().isSprinting() == profile.getActionData().isLastSprinting()
                && profile.getActionData().isLastSprinting() == profile.getActionData().isLastLastSprinting();
    }

    private double updateGroundBuffer(MovementData data, boolean hasPosition, double buffer) {
        me.arrow.utils.CollisionUtils.NearbyBlocksResult blocks = data.getNearbyBlocksResult();
        if (!hasPosition || blocks == null || blocks.hasUnresolvedCollisionShape()
                || data.getLiquidData().active() || data.isNearWebs() || data.hasClimbableContact()
                || data.isNearPowderSnow() || data.isNearContact() || data.isColliding()
                || data.isNearPiston() || data.isOnBoat() || profile.isBouncingOnSlime()
                || GravityUtility.hasRecentGravitySupportChange(profile, 3)) {
            return Math.max(0.0D, buffer - 0.05D);
        }
        // A horizontal move can leave the edge after its downward collision
        // was resolved against the previous frame's support.
        boolean supported = blocks.hasExactGroundSupport() || blocks.hasLandingGroundSupport()
                || (profile.isBedrockPlayer() && blocks.hasGroundContact(0.06D))
                || data.isLastGroundContact();
        return data.isOnGround() && !supported ? Math.min(12.0D, buffer + 1.0D)
                : Math.max(0.0D, buffer - 0.05D);
    }

    private boolean canMeasureStrafe(MovementData data, boolean hasPosition, int omitted, boolean bedrock,
                                     boolean riptide, double scale, int previousBubble) {
        VelocityData velocity = profile.getVelocityData();
        return hasPosition && omitted == 0 && !bedrock && !riptide && scale == 1.0D
                && previousBubble == 0 && geyserLimit == 0.0D
                && !data.isNearWall() && !data.isUnderblock() && !data.isNearStepMaterial()
                && !data.isNearContact() && !data.isColliding() && data.getSinceCollideTicks() > 5
                && data.getEntityPush().count == 0 && data.getLastEntityPush().count == 0
                && !data.isNearPiston() && !data.isNearWebs() && !data.isNearBubble()
                && !data.isInsideFlowingWater() && !profile.isSwimming()
                && !data.isOnSlime() && !data.isOnHoney() && !data.isOnSoulSand()
                && !data.isNearPowderSnow() && data.getLastFrictionFactorUpdateTicks() > 5
                && profile.getActionData().isSprinting() == profile.getActionData().isLastSprinting()
                && profile.getActionData().isLastSprinting() == profile.getActionData().isLastLastSprinting()
                && profile.getCombatData().getAttackedTicks() > 5
                && velocity.getEntityVelocityTicks() > 20 && velocity.getExplosionVelocityTicks() > 20
                && !profile.getPotionData().isHasLevitation()
                && (!data.isWaterPredictionActive() || (data.isInsideWater()
                    && data.isWasInWater() && data.isWasWasInWater()));
    }

    private boolean isExempt(MovementData data, int previousBubble) {
        return exempt("cancelled", profile.shouldCancel())
                || exempt("teleport", profile.getTeleportData().isTeleporting() || data.getSinceTeleportTicks() <= 3)
                || exempt("flight", profile.getPlayer().isFlying() || profile.getLastFlightToggleTimer().hasNotPassed(30))
                || exempt("vehicle", profile.getPlayer().isInsideVehicle() || data.isOnBoat()
                    || data.getSinceOnBoatTicks() <= 4 || profile.getExempt().isVehicle())
                || exempt("gliding", data.isGlidingOrRecentlyGlided() || data.isPostElytraModelActive())
                || exempt("pendingVelocity", hasPendingVelocity())
                || exempt("unknownPiston", data.getSinceNearPistonTicks() <= 3 && !pistons.hasRecent())
                || exempt("unknownBubble", data.getSinceBubbleTicks() < 5
                    && bubbleContact == 0 && previousBubble == 0 && !data.isInsideWater())
                || exempt("ghostBlock", data.getSinceOnGhostBlock() < 2);
    }

    private boolean hasPendingVelocity() {
        me.arrow.playerdata.data.impl.VelocityData velocity = profile.getVelocityData();
        int window = 2 + Math.max(0, profile.getConnectionData().getClientTickTrans());
        return (velocity.getEntityVelocityPacketTicks() <= window
                && velocity.getEntityVelocityPacketTicks() < velocity.getEntityVelocityTicks())
                || (velocity.getExplosionVelocityPacketTicks() <= window
                && velocity.getExplosionVelocityPacketTicks() < velocity.getExplosionVelocityTicks());
    }

    private void updateRiptide(MovementData data) {
        boolean riptiding = profile.getPredictionData().isRiptiding();
        if (riptiding && !wasRiptiding) {
            int level = profile.getPredictionData().riptideLevel();
            if (level > 0) {
                double yaw = Math.toRadians(profile.getRotationData().getYaw());
                double pitch = Math.toRadians(profile.getRotationData().getPitch());
                double strength = 3.0D * (1.0D + level) / 4.0D;
                riptideX = -Math.sin(yaw) * Math.cos(pitch) * strength;
                riptideY = -Math.sin(pitch) * strength;
                riptideZ = Math.cos(yaw) * Math.cos(pitch) * strength;
                riptideWindow = 3;
            }
        }
        wasRiptiding = riptiding;
    }

    private double predictVertical(MovementData data, double actualY, double previous,
                                   double scale, boolean web) {
        MovementMath model = profile.getSimulation();
        double predicted = model.nextVertical(previous) * scale;
        if (web) {
            predicted = model.clipVertical(predicted);
            // The broad collision scan can be incomplete even when the previous
            // footprint has a known floor. Y resolves before horizontal travel.
            if (data.getLastLocation() != null && data.getLastNearbyBlocksResult() != null) {
                predicted = StuckMotion.clipToSupport(predicted, data.getLastLocation().getY(),
                        data.getLastNearbyBlocksResult().getGroundContactY());
            }
        }

        // A jump is applied before the web multiplier and collision clipping.
        // Compare both legal inputs from the same supported starting position.
        boolean supported = data.isLastGroundContact()
                || hasCollisionSupport(data.getLastNearbyBlocksResult());
        if (supported) {
            double jump = GravityUtility.getExpectedJumpMotion(profile) * scale;
            if (web) jump = model.clipVertical(jump);
            if (Math.abs(actualY - jump) < Math.abs(actualY - predicted)) predicted = jump;
        }
        return predicted;
    }

    private double horizontalTolerance(MovementData data, boolean bedrock, double scale) {
        double tolerance = 0.003D;
        if (bedrock) tolerance += 0.015D;
        if (data.getMovingTicks() <= 3) tolerance += 0.015D;
        if (!data.isOnGround() && data.isLastOnGround() && data.getClientAirTicks() <= 2) tolerance += 0.04D;
        if (data.isUnderblock()) tolerance += 0.003D;
        if (data.isNearWall() || data.isNearContact()) tolerance += 0.02D;
        if (data.getEntityPush().count > 0 || data.getLastEntityPush().count > 0) tolerance += 0.003D;
        if (data.getSinceSlimeTicks() <= 3) tolerance += 0.05D;
        if (data.getSinceNearWaterTicks() <= 4 && !data.getLiquidData().active()) tolerance += 0.005D;
        int ghostTicks = Math.min(profile.getBlockProcessor().getLastGhostLiquidWebTick(),
                profile.getBlockProcessor().getLastPendingPhysicsPlaceTick());
        if (ghostTicks < 10 + profile.getConnectionData().getClientTickTrans() * 4) tolerance += 0.1D;
        if (data.getLastFrictionFactorUpdateTicks() <= profile.getConnectionData().getClientTickTrans() + 1) {
            tolerance += 0.015D;
        }
        return tolerance * scale + data.getHorizontalRounding();
    }

    static boolean leftSupport(double startY, double surfaceY) {
        return !Double.isFinite(surfaceY) || surfaceY < startY - 0.001D;
    }

    private boolean hasCollisionSupport(MovementData data) {
        return hasCollisionSupport(data.getNearbyBlocksResult());
    }

    private boolean hasCollisionSupport(me.arrow.utils.CollisionUtils.NearbyBlocksResult blocks) {
        return blocks != null && !blocks.hasUnresolvedCollisionShape()
                && (blocks.hasExactGroundSupport() || blocks.hasLandingGroundSupport()
                    || (profile.isBedrockPlayer() && blocks.hasGroundContact(0.06D)));
    }

    static double updateVerticalBuffer(double buffer, double error, double tolerance) {
        if (error <= tolerance) return Math.max(0.0D, buffer - 0.025D);
        return Math.min(12.0D, buffer + Math.max(1.0D, Math.min(7.0D, error / 0.08D)));
    }

    static double updateBuffer(double buffer, boolean mismatch) {
        return mismatch ? Math.min(12.0D, buffer + 1.0D) : Math.max(0.0D, buffer - 0.025D);
    }
}
