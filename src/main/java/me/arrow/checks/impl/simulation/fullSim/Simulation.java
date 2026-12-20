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
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.playerdata.data.impl.VelocityData;
import me.arrow.utils.customutils.OtherUtility;
import me.arrow.utils.custom.BoundingBox;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import java.util.List;

/** Local movement prediction, used when simulation mode is enabled or the engine is unavailable. */
public class Simulation extends Check {
    private double horizontalBuffer, verticalBuffer, groundBuffer;
    private int positionlessTicks, bubbleContact, sprintEdgeAirTicks;
    private final PistonMotion pistons = new PistonMotion();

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
            model.resetExternalMotion();
            model.resetVertical();
            model.resetStrafePrecision();
            model.resetAirEvidence();
            return;
        }

        MovementData data = profile.getMovementData();
        StuckMotion stuck = model.getStuckMotion();
        int previousBubble = bubbleContact;
        bubbleContact = data.getLiquidData().getBubble().active() ? 1 : 0;
        boolean hasPosition = data.isPacketMoving();
        int omittedPositions = positionlessTicks;
        boolean riptideActive = model.updateExternalMotion(hasPosition);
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
            model.resetAirEvidence();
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
            model.skipAirEvidence();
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
            model.skipAirEvidence();
            horizontalBuffer = Math.max(0.0D, horizontalBuffer - 0.01D);
            verticalBuffer = Math.max(0.0D, verticalBuffer - 0.01D);
            groundBuffer = Math.max(0.0D, groundBuffer - 0.01D);
            return;
        }

        double horizontalScale = stuck.horizontalScale();
        boolean bedrock = profile.isBedrockPlayer();
        double actualXZ = Math.hypot(data.getPostElytraAdjustedDeltaX(), data.getPostElytraAdjustedDeltaZ());
        boolean collisionDataKnown = model.isCollisionDataKnown();
        double predictedXZ = collisionDataKnown ? model.getOutputXZ() : actualXZ;
        double horizontalError = collisionDataKnown ? model.getLowestMatch() : 0.0D;
        double horizontalTolerance = model.horizontalTolerance(data, bedrock, horizontalScale, sprintEdgeAirTicks);
        PistonMotion.Push push = null;
        if (hasPosition && pistons.hasPending()) {
            BoundingBox box = profile.getBoundingBox();
            BoundingBox swept = box == null ? null : new BoundingBox(
                    box.getMinX() + Math.min(0.0D, -data.getDeltaX()),
                    box.getMinY() + Math.min(0.0D, -data.getDeltaY()),
                    box.getMinZ() + Math.min(0.0D, -data.getDeltaZ()),
                    box.getMaxX() + Math.max(0.0D, -data.getDeltaX()),
                    box.getMaxY() + Math.max(0.0D, -data.getDeltaY()),
                    box.getMaxZ() + Math.max(0.0D, -data.getDeltaZ()));
            push = pistons.next(profile.getConnectionData().getClientTickTrans(),
                    data.getDeltaX(), data.getDeltaY(), data.getDeltaZ(), swept);
        }
        model.sampleMovementEvidence(data, push, omittedPositions, riptideActive, previousBubble, sprintEdgeAirTicks);
        boolean preciseStrafe = model.isPreciseStrafe(), overspeed = model.isOverspeed();
        MovementMath.HorizontalPrediction horizontal = model.adjustHorizontal(data, push, riptideActive, actualXZ);
        predictedXZ = horizontal.predictedXZ;
        horizontalError = horizontal.error;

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
        MovementMath.VerticalPrediction vertical = model.adjustVertical(data, ordinaryPrediction, ordinaryVertical,
                checkVertical, actualY, push, riptideActive, verticalTolerance);
        boolean slimeLaunch = vertical.slimeLaunch;
        predictedY = vertical.predictedY;
        verticalTolerance = vertical.tolerance;
        if (checkVertical) {
            verticalError = Math.abs(actualY - predictedY);
            if (!slimeLaunch && ordinaryVertical && hasPosition && omittedPositions == 0
                    && Math.abs(actualY - ordinaryPrediction) > verticalTolerance && verticalError <= verticalTolerance) {
                model.resyncVertical(data, actualY);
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
                            + "\nforwardLimit " + theme + model.getMaxSpeed()
                            + "\noverspeed " + theme + overspeed
                            + "\naccelXZ " + theme + data.getAccelXZ()
                            + "\nstrafePrecision " + theme + preciseStrafe
                            + "\nstrafeMean " + theme + model.getEvidenceStrafeMean()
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

    static boolean leftSupport(double startY, double surfaceY) {
        return !Double.isFinite(surfaceY) || surfaceY < startY - 0.001D;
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
        return mismatch ? Math.min(12.0D, buffer + 1.0D) : Math.max(0.0D, buffer - 0.05D);
    }
}
