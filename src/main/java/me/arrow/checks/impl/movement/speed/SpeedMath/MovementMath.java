package me.arrow.checks.impl.movement.speed.SpeedMath;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import lombok.Getter;
import lombok.Setter;
import me.arrow.managers.profile.Profile;
import me.arrow.checks.impl.simulation.fullSim.StuckMotion;
import me.arrow.checks.impl.simulation.fullSim.PistonMotion;
import me.arrow.checks.impl.simulation.fullSim.AirStrafeEvidence;
import me.arrow.playerdata.data.impl.*;
import me.arrow.checks.impl.movement.fly.GravityUtility;
import me.arrow.playerdata.cache.ChunkCache;
import me.arrow.utils.ReflectionUtils;
import me.arrow.utils.custom.CustomLocation;
import me.arrow.utils.custom.materials.MaterialType;
import org.bukkit.Material;
import me.arrow.playerdata.processors.impl.CollisionProcessor.EntityPush;
import me.arrow.utils.CollisionUtils;
import me.arrow.utils.custom.BoundingBox;
import me.arrow.utils.custom.materials.PEMaterials.CollisionBounds;
import me.arrow.utils.minecraft.MathHelper;
import me.arrow.utils.vec.Vec2f;
import me.arrow.utils.vec.Vec3;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.World;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.ArrayList;

/**
 * Adapted from Karhu's SimulationHandler. Performs movement simulation using the Arrow {@link Profile}
 * data to predict the player's movement vector for a given tick. Mirrors the original Karhu logic
 * closely, but operates on Arrow's API.
 */
public class MovementMath {
    private final Profile profile;
    private final AirStrafeEvidence airStrafe = new AirStrafeEvidence();
    @Getter private boolean preciseStrafe;
    private boolean evidenceAirSample;
    public void resetAirEvidence() { airStrafe.reset(); }
    public void skipAirEvidence() { airStrafe.skip(); }
    public double getEvidenceStrafeMean() { return evidenceAirSample ? airStrafe.getLastMean() : lastStrafeMean; }
    private boolean wasRiptiding;
    private int riptideWindow;
    private double riptideX, riptideY, riptideZ, previousGeyser;
    @Getter private double geyserLimit;

    @Getter
    private final StuckMotion stuckMotion = new StuckMotion();

    public static final List<float[]> KEY_COMBOS = Collections.synchronizedList(Arrays.asList(
            new float[]{0F, 0F},
            new float[]{0F, 1F},
            new float[]{1F, 1F},
            new float[]{-1F, 1F},
            new float[]{1F, 0F},
            new float[]{1F, -1F},
            new float[]{0F, -1F},
            new float[]{-1F, -1F},
            new float[]{-1F, 0F}
    ));

    public static final List<float[]> KEY_COMBOS_MOVING = Collections.synchronizedList(Arrays.asList(
            new float[]{0F, 1F},
            new float[]{1F, 1F},
            new float[]{-1F, 1F},
            new float[]{1F, 0F},
            new float[]{1F, -1F},
            new float[]{0F, -1F},
            new float[]{-1F, -1F},
            new float[]{-1F, 0F},
            new float[]{0F, 0F}
    ));

    public static final float[][] WATER_KEY_COMBOS = {
            {1.0F, -1.0F},
            {1.0F,  0.0F},
            {1.0F,  1.0F},
            {0.0F, -1.0F},
            {0.0F,  0.0F},
            {0.0F,  1.0F},
            {-1.0F, -1.0F},
            {-1.0F,  0.0F},
            {-1.0F,  1.0F}
    };

    public static final boolean[] WATER_BOOLS = {
            false, true
    };

    public static final boolean[] BOOLEANS = new boolean[]{true, false};
    public static final boolean[] BOOLEANS_REVERSED = new boolean[]{false, true};


    @Getter
    private double outputX;
    @Getter
    private double outputZ;
    @Getter
    private double outputXZ;
    @Getter
    double lowestMatch;
    @Getter
    double testLowest;
    @Getter
    double testOutputX;
    @Getter
    double testOutputZ;
    @Getter
    private boolean sprinting;
    @Getter
    private boolean attacking;
    @Getter
    private boolean sneak;
    @Getter
    private boolean jumped;
    @Getter
    private float moveForward;
    @Getter
    private float moveStrafe;
    @Getter
    private float attributeSpeed;
    @Getter
    private float f5;
    @Getter
    private float blockFriction;
    @Getter
    private int scenarioAmount;
    @Setter
    @Getter
    private float knownInputF;
    @Setter
    @Getter
    private float knownInputS;

    private double verticalVelocity, verticalPending;
    private boolean verticalInitialized, verticalSupported, edgeJumpGrace, climbLaunchPossible;
    private CollisionContext frameCollision;
    private boolean ceilingHit;
    private boolean lastStep, lastLastStep, edgeGroundDrag;
    private double sneakDepth;
    private double edgeCarryX, edgeCarryZ, nextEdgeX, nextEdgeZ;
    @Getter
    private boolean collisionDataKnown = true;

    private double blockMovementLimit = -1.0D;
    private int blockMotionCarryTicks;
    private boolean soulSpeedActive;

    public double getBlockMovementLimit() {
        return collisionDataKnown ? blockMovementLimit : -1.0D;
    }
    @Getter
    private boolean partialInput;
    private int strafeCount, strafePositive, strafeConfirmed;
    private double strafeMean;
    private double strafeVariance;
    @Getter
    private double lastStrafeMean;


    public void resetExternalMotion() {
        geyserLimit = previousGeyser = 0.0D;
        wasRiptiding = false;
        riptideWindow = 0;
    }

    public boolean updateExternalMotion(boolean hasPosition) {
        previousGeyser = geyserLimit;
        geyserLimit = profile.getGeysersTracker().getLaunchLimit();
        updateRiptide();
        boolean active = riptideWindow > 0;
        if (hasPosition && active) riptideWindow--;
        return active;
    }

    public void sampleMovementEvidence(MovementData data, PistonMotion.Push push, int omittedPositions,
                                       boolean riptideActive, int previousBubble, int sprintEdgeAirTicks) {
        boolean hasPosition = data.isPacketMoving(), bedrock = profile.isBedrockPlayer();
        boolean collisionDataKnown = this.collisionDataKnown;
        StuckMotion stuck = stuckMotion;
        double horizontalScale = stuck.horizontalScale();
        double actualX = data.getPostElytraAdjustedDeltaX(), actualZ = data.getPostElytraAdjustedDeltaZ();
        double actualXZ = Math.hypot(actualX, actualZ);
        double horizontalError = collisionDataKnown ? lowestMatch : 0.0D;
        double horizontalTolerance = horizontalTolerance(data, bedrock, horizontalScale, sprintEdgeAirTicks);
        preciseStrafe = false;
        boolean measurable = push == null && collisionDataKnown && canMeasureStrafe(data, hasPosition, omittedPositions, bedrock,
                riptideActive, horizontalScale, previousBubble);
        boolean dry = measurable && !data.isInsideWater() && !data.isWasInWater()
                && !data.getLiquidData().active() && !data.hasClimbableContact()
                && profile.getVelocityData().getSimulationVelocity() == null && !stuck.resetCarry();
        measurable &= data.isLastGroundContact() == data.isLastLastGroundContact();
        boolean airSample = dry && measurable && !data.isOnGround() && !data.isLastOnGround() && !data.isLastLastOnGround();
        evidenceAirSample = airSample;
        if (airSample) {
            resetStrafePrecision();
            preciseStrafe = airStrafe.sampleAcceleration(actualXZ, data.getAccelXZ(), horizontalError,
                    horizontalTolerance, profile.getRotationData().getDeltaYaw(), profile.getRotationData().getLastDeltaYaw())
                    || airStrafe.sample(actualX, actualZ, outputX, outputZ);
        } else {
            skipAirEvidence();
            if (measurable && !isPartialInput() && data.isOnGround()) {
                preciseStrafe = sampleStrafe(actualX, actualZ, getOutputX(), getOutputZ());
            } else resetStrafePrecision();
        }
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

    public static final class HorizontalPrediction {
        public final double predictedXZ, error;
        HorizontalPrediction(double predictedXZ, double error) {
            this.predictedXZ = predictedXZ;
            this.error = error;
        }
    }

    public HorizontalPrediction adjustHorizontal(MovementData data, PistonMotion.Push push,
                                                 boolean riptideActive, double actualXZ) {
        StuckMotion stuck = stuckMotion;
        boolean bedrock = profile.isBedrockPlayer();
        double horizontalScale = stuck.horizontalScale();
        double predictedX = outputX, predictedZ = outputZ;
        double actualX = data.getPostElytraAdjustedDeltaX(), actualZ = data.getPostElytraAdjustedDeltaZ();
        double predictedXZ = collisionDataKnown ? outputXZ : actualXZ;
        double horizontalError = collisionDataKnown ? lowestMatch : 0.0D;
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
            double inputLimit = Math.abs(f5) * horizontalScale;
            double px = PistonMotion.horizontalAxis(predictedX, actualX, push.x, push.slime, inputLimit);
            double pz = PistonMotion.horizontalAxis(predictedZ, actualZ, push.z, push.slime, inputLimit);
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

        return new HorizontalPrediction(predictedXZ, horizontalError);
    }

    public static final class VerticalPrediction {
        public final double predictedY, tolerance;
        public final boolean slimeLaunch;
        VerticalPrediction(double predictedY, double tolerance, boolean slimeLaunch) {
            this.predictedY = predictedY;
            this.tolerance = tolerance;
            this.slimeLaunch = slimeLaunch;
        }
    }

    public VerticalPrediction adjustVertical(MovementData data, double ordinaryPrediction, boolean ordinaryVertical,
                                             boolean checkVertical, double actualY, PistonMotion.Push push,
                                             boolean riptideActive, double verticalTolerance) {
        StuckMotion stuck = stuckMotion;
        double verticalScale = stuck.verticalScale();
        boolean bedrock = profile.isBedrockPlayer();
        double predictedY = 0.0D;
        boolean slimeLaunch = ordinaryVertical && PistonMotion.launches(push, actualY);
        if (slimeLaunch) launchVertical(push.y);
        if (checkVertical) {
            if (ordinaryVertical) {
                predictedY = ordinaryPrediction;
            } else if (data.getLiquidData().active()) {
                LiquidData liquid = data.getLiquidData();
                predictedY = liquid.prediction;
                verticalTolerance = Math.max(verticalTolerance, liquid.tolerance);
                predictedY *= verticalScale;
            } else {
                predictedY = predictStuckVertical(data, actualY, stuck.resetCarry() ? 0.0D : data.getLastDeltaY(),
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
        }
        return new VerticalPrediction(predictedY, verticalTolerance, slimeLaunch);
    }

    private boolean canCheckWaterDirection(MovementData data, boolean bedrock, boolean riptide) {
        return !bedrock && !riptide && data.isInsideWater() && data.isWasInWater() && data.isWasWasInWater()
                && !data.isInsideFlowingWater() && !data.isWasInsideFlowingWater() && !profile.isSwimming()
                && !data.isNearWall() && !data.isUnderblock() && !data.isNearStepMaterial()
                && data.isLastGroundContact() == data.isLastLastGroundContact()
                && profile.getActionData().isSprinting() == profile.getActionData().isLastSprinting()
                && profile.getActionData().isLastSprinting() == profile.getActionData().isLastLastSprinting();
    }

    private void updateRiptide() {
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

    private double predictStuckVertical(MovementData data, double actualY, double previous,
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
                || collisionSupport(data.getLastNearbyBlocksResult());
        if (supported) {
            double jump = GravityUtility.getExpectedJumpMotion(profile) * scale;
            if (web) jump = model.clipVertical(jump);
            if (Math.abs(actualY - jump) < Math.abs(actualY - predicted)) predicted = jump;
        }
        return predicted;
    }

    public double horizontalTolerance(MovementData data, boolean bedrock, double scale, int sprintEdgeAirTicks) {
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
        if (sprintEdgeAirTicks > 0 && !data.isOnGround()
                && (profile.getActionData().isSprinting() || profile.getActionData().isLastSprinting())) tolerance += 0.012D / scale;
        return tolerance * scale + data.getHorizontalRounding();
    }

    public void resetVertical() {
        verticalInitialized = verticalSupported = false;
        lastStep = lastLastStep = edgeGroundDrag = false;
        edgeJumpGrace = false;
        climbLaunchPossible = false;
        verticalVelocity = verticalPending = 0.0D;
    }

    private boolean verticalContact(MovementData data) {
        CollisionUtils.NearbyBlocksResult blocks = data.getNearbyBlocksResult();
        return blocks != null && (blocks.hasGroundContact(profile.isBedrockPlayer() ? 0.01D : 0.001D)
                || (!blocks.hasUnresolvedCollisionShape() && !data.isCustomInAir()
                    && data.getCustomAirTicks() == 0 && (data.isOnGround() || data.isServerGround())));
    }

    private boolean collisionSupport(CollisionUtils.NearbyBlocksResult blocks) {
        return blocks != null && !blocks.hasUnresolvedCollisionShape()
                && (blocks.hasExactGroundSupport() || blocks.hasLandingGroundSupport()
                    || (profile.isBedrockPlayer() && blocks.hasGroundContact(0.06D)));
    }

    private double sneakProbeDepth() {
        return profile.getVersion() != null && profile.getVersion().isOlderThan(ClientVersion.V_1_14)
                ? 1.0D : stepHeight();
    }

    private double stepHeight() {
        double height = 0.6D;
        if (profile.getVersion() != null && profile.getVersion().isNewerThanOrEquals(ClientVersion.V_1_20_5)) {
            height = ReflectionUtils.getAttributeValue(profile.getPlayer(), "STEP_HEIGHT", height);
            if (!Double.isFinite(height) || height < 0.0D) height = 0.6D;
        }
        return Math.min(4.0D, height);
    }

    public double nextVertical(double dy) {
        if (!Double.isFinite(dy)) dy = 0.0D;
        PotionData potions = profile.getPotionData();
        double drag = modernAttributes() ? modifiedFactor(0.98F, attributeModifier("AIR_DRAG_MODIFIER"))
                : GravityUtility.AIR_DRAG;
        if (potions.isHasLevitation()) {
            return (dy + (0.05D * potions.getLevitationAmplifier() - dy) * 0.2D)
                    * drag;
        }
        double gravity = gravityFor(dy);
        double prediction = (dy - gravity) * drag;
        ClientVersion version = profile.getVersion();
        boolean legacy = !profile.isBedrockPlayer() && version != null && version.isOlderThanOrEquals(ClientVersion.V_1_8);
        return snapVerticalVelocity(prediction, legacy);
    }

    // Legacy clients zero small motion components before travel. In particular,
    // a ~0.003016 apex velocity becomes zero on 1.8.
    static double snapVerticalVelocity(double velocity, boolean legacy) {
        return Math.abs(velocity) < (legacy ? 0.005D : 0.003D) ? 0.0D : velocity;
    }

    private double gravityFor(double dy) {
        double gravity = GravityUtility.DEFAULT_GRAVITY;
        ClientVersion version = profile.getVersion();
        if (version != null && version.isNewerThanOrEquals(ClientVersion.V_1_20_5)) {
            gravity = ReflectionUtils.getAttributeValue(profile.getPlayer(), "GRAVITY", gravity);
            if (!Double.isFinite(gravity) || gravity < 0.0D) gravity = GravityUtility.DEFAULT_GRAVITY;
        }
        if (profile.getPotionData().isHasSlowFalling() && dy <= 0.0D) gravity = Math.min(gravity, 0.01D);
        return gravity;
    }

    private boolean modernAttributes() {
        return profile.getVersion() != null && profile.getVersion().isNewerThanOrEquals(ClientVersion.V_26_2);
    }

    private float attributeModifier(String name) {
        double value = ReflectionUtils.getAttributeValue(profile.getPlayer(), name, 1.0D);
        return Double.isFinite(value) && value >= 0.0D ? (float) Math.min(value, 2048.0D) : 1.0F;
    }

    private static float modifiedFactor(float friction, float modifier) {
        return Math.max(0.0F, Math.min(1.0F, 1.0F - (1.0F - friction) * modifier));
    }

    static boolean soulSpeedActive(boolean previous, boolean grounded, boolean onSoulBlock, int level) {
        return level > 0 && (onSoulBlock || (!grounded && previous));
    }

    static double soulSpeedBonus(int level) {
        return level <= 0 ? 0.0D : 0.0405D + 0.0105D * (Math.min(level, 3) - 1);
    }

    static float blockEfficiency(double efficiency) {
        return modifiedFactor(0.4F, 1.0F - (float) Math.max(0.0D, Math.min(1.0D, efficiency)));
    }

    static double blockSpeedLimit(double x, double z, double inputX, double inputZ, double push) {
        return Math.max(Math.hypot(x, z), Math.hypot(x + inputX, z + inputZ)) + push;
    }

    static double slimeStepFactor(double y) {
        return Math.abs(y) < 0.1D ? 0.4D + Math.abs(y) * 0.2D : 1.0D;
    }

    static double honeySlideScale(double dy) {
        return dy < -0.13D ? -0.05D / dy : 1.0D;
    }

    static boolean leavesSupport(boolean supportedAtStart, double horizontal, double dy, double incoming) {
        return supportedAtStart && horizontal > 0.0D && Math.abs(dy) <= 0.003D && incoming < 0.0D;
    }

    static boolean edgeJumpSupported(boolean lastPacketGround, boolean priorSupport, double lastDy) {
        // Vertical collision is resolved before horizontal movement. The last
        // packet can still be grounded after its horizontal move leaves a corner.
        return lastPacketGround && priorSupport && lastDy <= 1.0E-5D;
    }

    static boolean upwardCollisionPossible(double move, double pending) {
        return move > 0.0D || pending > 0.0D;
    }

    public double predictVertical(MovementData data, boolean hasPosition) {
        double actual = data.getDeltaY();
        // A ground packet can describe the previous contact while the
        // reported position has already risen away from the floor.
        boolean onSurface = verticalContact(data) && (actual <= 1.0E-5D
                || frameCollision != null && frameCollision.hasSupportAt(data.getDeltaX(), data.getDeltaZ(), actual));
        boolean wasSupported = verticalSupported || lastStep || data.isLastGroundContact()
                || collisionSupport(data.getLastNearbyBlocksResult())
                || frameCollision != null && frameCollision.hasSupportAt(0.0D, 0.0D, 0.0D);
        // A late jump can use the preceding collision, but cannot create another floor.
        boolean canJump = wasSupported || edgeJumpGrace
                || edgeJumpSupported(data.isLastOnGround(), collisionSupport(data.getLastLastNearbyBlocksResult()),
                        data.getLastDeltaY());
        edgeJumpGrace = false;
        boolean headContact = ceilingHit || (data.isUnderblock() && data.hasHeadContact())
                || (data.isLastUnderblock() && data.hasHeadContact(data.getLastLocation()));
        if (!headContact && hasPosition && (actual > 0.0D || data.getLastDeltaY() > 0.0D)) {
            headContact = data.hasHeadContact() || data.hasHeadContact(data.getLastLocation());
        }
        if (!verticalInitialized) {
            if (hasPosition) {
                resyncVertical(data, actual);
                return actual;
            }
            return 0.0D;
        }

        double move = verticalVelocity;
        int climb = climbableAt(data.getLastLocation());
        if (climb != 0) {
            move = Math.max(move, -0.15F);
            if (move < 0.0D && climb != 2 && profile.getActionData().isSneaking()) move = 0.0D;
        }
        // Jump input is not present in every movement packet. Require a
        // preceding climbable contact and a matching climb impulse.
        if (hasPosition && climbLaunchPossible) {
            double launch = nextVertical(0.2D);
            double tolerance = profile.isBedrockPlayer() ? 0.025D : 0.003D;
            if (Math.abs(data.getDeltaY() - (verticalPending + launch)) <= tolerance) move = launch;
        }
        double expectedMove = move;
        double bounceVelocity = Double.NaN;
        boolean headClipped = false, stepped = false;
        if (hasPosition && headContact && actual <= 0.0D
                && upwardCollisionPossible(move, verticalPending)) {
            // Cancel upward velocity once. A previous positive displacement
            // alone does not mean the player is still moving into the ceiling.
            move = actual - verticalPending;
            headClipped = true;
        }
        // A downward move can be clipped by the actual collision top.
        if (onSurface && move < 0.0D) {
            move = hasPosition ? Math.max(move, Math.min(0.0D, actual - verticalPending)) : 0.0D;
        }
        double predicted = verticalPending + move;
        boolean jumpImpulse = false;
        boolean edgeDeparture = hasPosition && !onSurface && !headContact
                && leavesSupport(wasSupported, data.getDeltaXZ(), actual, expectedMove);
        if (edgeDeparture) {
            // The client can finish the horizontal move that leaves a ledge
            // before gravity changes its reported Y on the following tick.
            move = -verticalPending;
            predicted = 0.0D;
        }
        if (hasPosition && canJump && !headClipped && !edgeDeparture) {
            double jump = simulationJumpMotion(data);
            if (headContact) {
                double clippedJump = actual - verticalPending;
                if (clippedJump >= 0.0D && clippedJump < jump) {
                    if (Math.abs(actual - (verticalPending + clippedJump)) < Math.abs(actual - predicted)) {
                        move = clippedJump;
                        predicted = actual;
                        headClipped = true;
                    }
                }
            }
            double jumpTolerance = profile.isBedrockPlayer() ? 0.025D : 0.003D;
            if (!headClipped && Math.abs(actual - (verticalPending + jump)) <= jumpTolerance) {
                move = jump;
                predicted = verticalPending + jump;
                jumpImpulse = true;
            }
        }
        // A fall can hit the floor and step up onto another shape in the same move.
        // The net rise may be positive even though the incoming velocity was negative.
        double step = actual - verticalPending;
        if (hasPosition && !headClipped && !jumpImpulse && step > 0.0D
                && frameCollision != null && collisionDataKnown
                && (wasSupported || expectedMove < 0.0D)) {
            boolean modernSteps = profile.isBedrockPlayer() || profile.getVersion() != null
                    && profile.getVersion().isNewerThanOrEquals(ClientVersion.V_1_21);
            stepped = modernSteps
                    ? frameCollision.canStepAtHeight(data.getDeltaX(), data.getDeltaZ(), actual, expectedMove, wasSupported)
                    : wasSupported && frameCollision.canStep(data.getDeltaX(), data.getDeltaZ(), actual);
            if (stepped) {
                move = step;
                predicted = actual;
            }
        }
        // A ceiling can shorten an upward move. Only accept the shortened
        // displacement when the head is actually close to a collision shape.
        if (hasPosition && !headClipped && move > 0.0D && headContact) {
            double clipped = actual - verticalPending;
            if (clipped >= 0.0D && clipped < move) {
                move = clipped;
                predicted = actual;
                headClipped = true;
            }
        }

        double bounceFactor = bounceFactor(data);
        if (hasPosition && onSurface && !verticalSupported && expectedMove < 0.0D
                && (actual <= 0.0D || stepped) && bounceFactor > 0.0D) {
            // Landing displacement is collision-clipped, then the block
            // applies its own rebound velocity for the following movement.
            move = actual - verticalPending;
            predicted = actual;
            ClientVersion version = profile.getVersion();
            boolean restitution = version != null && version.isNewerThanOrEquals(ClientVersion.V_26_2);
            double drag = modifiedFactor(0.98F, attributeModifier("AIR_DRAG_MODIFIER"));
            double rebound = reboundVelocity(expectedMove, actual - verticalPending, bounceFactor,
                    gravityFor(expectedMove), drag, restitution);
            bounceVelocity = nextVertical(rebound);
        }

        if (hasPosition) {
            // Preserve the predicted trajectory on a large mismatch so a
            // fabricated Y position cannot seed the nextVertical prediction.
            double tolerance = profile.isBedrockPlayer() ? 0.025D : 1.0E-5D;
            if (Double.isFinite(bounceVelocity)) {
                verticalVelocity = bounceVelocity;
            } else if (jumpImpulse) {
                verticalVelocity = nextVertical(move);
            } else if (Math.abs(actual - predicted) <= tolerance) {
                verticalVelocity = nextVertical(onSurface || headClipped || edgeDeparture || stepped ? 0.0D : actual - verticalPending);
            } else {
                verticalVelocity = nextVertical(onSurface || headClipped || edgeDeparture || stepped ? 0.0D : move);
            }
            verticalPending = 0.0D;
            edgeJumpGrace = edgeDeparture;
        } else {
            verticalPending = Math.max(-64.0D, Math.min(64.0D, predicted));
            verticalVelocity = nextVertical(onSurface ? 0.0D : move);
        }
        // Block effects run after travel and change the velocity for the next move.
        if (hasPosition && !onSurface && honeySlideAt(data.getLocation(), move, false)) {
            verticalVelocity = profile.isBedrockPlayer() ? -0.05D : nextVertical(-0.05D);
        }
        climbLaunchPossible = climbableAt(data.getLocation()) != 0;
        // The next input and the following drag still use this collision
        // when the horizontal part of the step ended beyond the corner.
        lastLastStep = lastStep;
        lastStep = stepped && expectedMove < 0.0D;
        verticalSupported = onSurface && !jumpImpulse;
        return predicted;
    }

    private double bounceFactor(MovementData data) {
        CollisionUtils.NearbyBlocksResult blocks = data.getNearbyBlocksResult();
        if (blocks == null) return 0.0D;
        ClientVersion version = profile.getVersion();
        boolean modern = version != null && version.isNewerThanOrEquals(ClientVersion.V_26_2);
        double factor = modern ? ReflectionUtils.getAttributeValue(profile.getPlayer(), "BOUNCINESS", 0.0D) : 0.0D;
        CollisionUtils.SupportPosition support = blocks.getSupportPosition();
        Iterable<Material> surfaces = support != null && version != null && version.isNewerThanOrEquals(ClientVersion.V_1_20_3)
                ? java.util.Collections.singletonList(support.getMaterial()) : blocks.getGroundSupportMaterials();
        for (Material material : surfaces) {
            String name = material.name();
            if (MaterialType.isMaterialEqual(name, MaterialType.BED)
                    && (profile.isBedrockPlayer() || version == null || version.isNewerThanOrEquals(ClientVersion.V_1_12))) {
                factor = Math.max(factor, modern ? 0.75D : 0.66D);
            } else if (name.equals("SLIME_BLOCK") || name.equals("SLIME")) {
                factor = 1.0D;
            } else if (MaterialType.isMaterialEqual(name, MaterialType.SHELF_MUSHROOM)
                    && (profile.isBedrockPlayer() || version == null || version.isNewerThanOrEquals(ClientVersion.V_26_3))) {
                factor = Math.max(factor, 0.75D);
            }
        }
        return profile.getActionData().isSneaking() || !Double.isFinite(factor)
                ? 0.0D : Math.max(0.0D, Math.min(1.0D, factor));
    }

    static double reboundVelocity(double incoming, double clipped, double factor, double gravity,
                                  double drag, boolean restitution) {
        if (incoming >= 0.0D || factor <= 0.0D) return 0.0D;
        if (!restitution) return -incoming * factor;
        if (-incoming <= gravity) return 0.0D;
        // A landing that steps up has a negative displacement/velocity ratio.
        double ratio = clipped / incoming;
        return (ratio * gravity - incoming) * (1.0D + ratio * (drag - 1.0D)) * factor;
    }

    public void launchVertical(double velocity) {
        resetVertical();
        verticalInitialized = true;
        verticalVelocity = nextVertical(velocity);
    }

    public void resyncVertical(MovementData data, double actual) {
        verticalSupported = verticalContact(data);
        verticalVelocity = nextVertical(verticalSupported ? 0.0D : actual);
        verticalPending = 0.0D;
        verticalInitialized = true;
    }

    private Material movementBlock(CustomLocation location, double offset) {
        if (location == null || location.getWorld() == null) return null;
        return profile.getClientWorldTracker().getClientMaterial(location.getBlockX(),
                (int) Math.floor(location.getY() - offset), location.getBlockZ());
    }

    private Material surfaceBlock(CustomLocation location, CollisionUtils.NearbyBlocksResult blocks, double offset) {
        ClientVersion version = profile.getVersion();
        CollisionUtils.SupportPosition support = blocks == null ? null : blocks.getSupportPosition();
        if (location == null || location.getWorld() == null || support == null || version == null
                || version.isOlderThan(ClientVersion.V_1_20_3)) return movementBlock(location, offset);

        String name = support.getMaterial().name();
        // Vanilla keeps the supporting position for fences and walls.
        if (name.endsWith("_FENCE") || name.endsWith("_WALL") || name.endsWith("_FENCE_GATE")
                || name.equals("FENCE") || name.equals("COBBLE_WALL")) return support.getMaterial();
        return profile.getClientWorldTracker().getClientMaterial(support.getX(),
                (int) Math.floor(location.getY() - offset), support.getZ());
    }

    private float frictionAt(CustomLocation location, CollisionUtils.NearbyBlocksResult support, float fallback) {
        ClientVersion version = profile.getVersion();
        boolean legacy = !profile.isBedrockPlayer() && version != null && version.isOlderThan(ClientVersion.V_1_15);
        // Older clients sample one block below the feet. This matters for
        // slabs and soul sand placed over ice.
        Material block = legacy ? movementBlock(location, 1.0D) : surfaceBlock(location, support, 0.500001D);
        if (block == null) return fallback;
        float friction = CollisionUtils.getBlockSlipperiness(block);
        // Air drag is applied separately by the travel calculation. A sampled
        // air or pass-through block has ordinary block friction.
        return friction == me.arrow.utils.MoveUtils.FRICTION ? me.arrow.utils.MoveUtils.FRICTION_FACTOR : friction;
    }

    /** Honey's inside effect applies only while descending against its side. */
    private boolean honeySlideAt(CustomLocation location, double dy, boolean grounded) {
        if (location == null || grounded || dy >= -0.08D || !supportsHoney()) return false;
        MovementData data = profile.getMovementData();
        if (!data.isNearHoney() && data.getSinceHoneyTicks() > 2) return false;
        BoundingBox box = profile.getBoundingBox();
        double half = box == null ? 0.3D : (box.getMaxX() - box.getMinX()) * 0.5D;
        double height = box == null ? 1.8D : box.getMaxY() - box.getMinY();
        if (!(half > 0.0D && half < 0.6D)) half = 0.3D;
        if (!(height > 0.0D && height < 2.5D)) height = 1.8D;
        double x = location.getX(), y = location.getY(), z = location.getZ();
        double reach = 0.5D + half;
        for (int bx = (int) Math.floor(x - reach); bx <= (int) Math.floor(x + reach); bx++) {
            for (int bz = (int) Math.floor(z - reach); bz <= (int) Math.floor(z + reach); bz++) {
                double dx = Math.abs(x - bx - 0.5D), dz = Math.abs(z - bz - 0.5D);
                if (dx >= reach || dz >= reach || (dx + 1.0E-7D <= half + 0.4375D
                        && dz + 1.0E-7D <= half + 0.4375D)) continue;
                for (int by = (int) Math.floor(y); by < y + height; by++) {
                    if (y > by + 0.9375D - 1.0E-7D) continue;
                    Material block = profile.getClientWorldTracker().getClientMaterial(bx, by, bz);
                    if (named(block, "HONEY_BLOCK")) return true;
                }
            }
        }
        return false;
    }

    private boolean named(Material material, String name) {
        return material != null && material.name().equals(name);
    }

    public boolean isOnClimbable(CustomLocation location) {
        return climbableAt(location) != 0;
    }

    private int climbableAt(CustomLocation location) {
        Material block = movementBlock(location, 0.0D);
        if (block == null) return 0;
        if (named(block, "SCAFFOLDING")) return 2;
        if (MaterialType.isMaterialEqual(block.name(), MaterialType.CLIMBABLE)) return 1;
        if ((block.name().endsWith("_TRAPDOOR") || named(block, "TRAP_DOOR")) && location.getWorld() != null
                && named(movementBlock(location, 1.0D), "LADDER")) {
            com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState trapdoor =
                    ChunkCache.get().getBlockState(location);
            com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState ladder =
                    ChunkCache.get().getBlockState(location.getWorld(), location.getBlockX(), location.getBlockY() - 1, location.getBlockZ());
            if (trapdoor != null && ladder != null && trapdoor.isOpen()
                    && trapdoor.getFacing() == ladder.getFacing()) return 1;
        }
        return 0;
    }

    private boolean supportsHoney() {
        ClientVersion version = profile.getVersion();
        return profile.isBedrockPlayer() || version == null || version.isNewerThanOrEquals(ClientVersion.V_1_15);
    }

    private double simulationJumpMotion(MovementData data) {
        ClientVersion version = profile.getVersion();
        CustomLocation start = data.getLastLocation();
        Material feet = movementBlock(start, 0.0D);
        Material below = surfaceBlock(start, data.getLastNearbyBlocksResult(), 0.500001F);
        float factor = supportsHoney() && (named(feet, "HONEY_BLOCK") || named(below, "HONEY_BLOCK")) ? 0.5F : 1.0F;
        if (profile.isBedrockPlayer() || version == null || version.isOlderThan(ClientVersion.V_1_20_5)) {
            double jump = GravityUtility.getExpectedJumpMotion(profile);
            double boost = 0.1D * profile.getPotionData().getJumpAmplifier();
            return (jump - boost) * factor + boost;
        }
        float strength = (float) ReflectionUtils.getAttributeValue(profile.getPlayer(), "JUMP_STRENGTH", 0.42D);
        if (!Float.isFinite(strength) || strength < 0.0F) strength = 0.42F;
        int level = profile.getPotionData().getJumpAmplifier();
        return strength * factor + 0.1F * level;
    }

    private float blockSpeedFactor(CustomLocation location, int soulLevel) {
        if (location == null) return 1.0F;
        ClientVersion version = profile.getVersion();
        boolean legacy = !profile.isBedrockPlayer() && version != null && version.isOlderThan(ClientVersion.V_1_15);
        double legacyFactor = 1.0D;
        if (legacy) {
            BoundingBox box = profile.getBoundingBox();
            double halfX = box == null ? 0.3D : (box.getMaxX() - box.getMinX()) * 0.5D;
            double halfZ = box == null ? 0.3D : (box.getMaxZ() - box.getMinZ()) * 0.5D;
            double height = box == null ? 1.8D : box.getMaxY() - box.getMinY();
            legacyFactor = LegacyBlockMotion.soulSandFactor(location.getX(), location.getY(), location.getZ(),
                    halfX, height, halfZ, (x, y, z) -> named(profile.getClientWorldTracker().getClientMaterial(x, y, z), "SOUL_SAND"));
        }
        Material feet = movementBlock(location, 0.0D);
        boolean water = named(feet, "WATER") || named(feet, "STATIONARY_WATER") || named(feet, "BUBBLE_COLUMN");
        Material block = named(feet, "SOUL_SAND") || named(feet, "HONEY_BLOCK") ? feet
                : surfaceBlock(location, profile.getMovementData().getLastNearbyBlocksResult(), 0.500001F);
        MovementData data = profile.getMovementData();
        if (block != null && (named(block, "SLIME_BLOCK") || named(block, "SLIME"))
                && data.isLastGroundContact() && !profile.getActionData().isSneaking()
                && !profile.isBouncingOnSlime()) {
            return (float) (legacyFactor * slimeStepFactor(data.getLastDeltaY()));
        }
        if (legacy || water) return (float) legacyFactor;
        if (!named(block, "SOUL_SAND") && (!named(block, "HONEY_BLOCK") || !supportsHoney())) return 1.0F;
        double efficiency = 0.0D;
        boolean soulSpeed = named(block, "SOUL_SAND")
                && (profile.isBedrockPlayer() || version == null || version.isNewerThanOrEquals(ClientVersion.V_1_16))
                && soulLevel > 0;
        if (version != null && version.isNewerThanOrEquals(ClientVersion.V_1_21)) {
            efficiency = ReflectionUtils.getMovementEfficiencyWithoutSoulSpeed(profile.getPlayer());
            if (!Double.isFinite(efficiency)) {
                efficiency = ReflectionUtils.getAttributeValue(profile.getPlayer(), "MOVEMENT_EFFICIENCY", 0.0D);
            } else if (soulSpeedActive) {
                efficiency += 1.0D;
            }
        }
        // The enchantment grants full movement efficiency on soul blocks.
        // Bukkit's attribute update can arrive after the client's first step.
        if (soulSpeed) {
            efficiency = 1.0D;
        }
        if (!Double.isFinite(efficiency)) efficiency = 0.0D;
        return blockEfficiency(efficiency);
    }

    // Closest legal acceleration along this yaw/key direction after removing
    // carried motion and jump impulses. The remaining X/Z error includes turns.
    static double inputScale(double accelX, double accelZ, double inputX, double inputZ) {
        double squared = inputX * inputX + inputZ * inputZ;
        if (squared <= 1.0E-12D) return 0.0D;
        return Math.max(0.0D, Math.min(1.0D, (accelX * inputX + accelZ * inputZ) / squared));
    }

    public void resetStrafePrecision() {
        strafeCount = strafePositive = strafeConfirmed = 0;
        strafeMean = strafeVariance = lastStrafeMean = 0.0D;
    }

    public boolean sampleStrafe(double actualX, double actualZ, double predictedX, double predictedZ) {
        double speed = Math.hypot(predictedX, predictedZ);
        double error = Math.hypot(actualX - predictedX, actualZ - predictedZ);
        if (!Double.isFinite(error) || speed < 0.03D || error > 0.003D) {
            resetStrafePrecision();
            return false;
        }
        double excess = ((actualX - predictedX) * predictedX + (actualZ - predictedZ) * predictedZ) / speed;
        strafeCount++;
        if (excess > 0.0D) strafePositive++;
        double difference = excess - strafeMean;
        strafeMean += difference / strafeCount;
        strafeVariance += difference * (excess - strafeMean);
        if (strafeCount < 128) return false;

        double standardError = Math.sqrt(Math.max(0.0D, strafeVariance) / (strafeCount * (strafeCount - 1.0D)));
        lastStrafeMean = strafeMean;
        boolean consistent = strafeMean > Math.max(0.0000002D, 6.0D * standardError) && strafePositive >= 116;
        strafeConfirmed = consistent ? strafeConfirmed + 1 : 0;
        strafeCount = strafePositive = 0;
        strafeMean = strafeVariance = 0.0D;
        if (strafeConfirmed < 2) return false;
        strafeConfirmed = 0;
        return true;
    }

    public MovementMath(Profile profile) {
        this.profile = profile;
    }

    // ---------------------------------------------------------------------
    // Simulation core (ported from Karhu)
    // ---------------------------------------------------------------------
    public void simulateMovement(double kbX, double kbZ, boolean test) {
        if (test) {
            simulateMovement(kbX, kbZ, true, false, 1.0D);
            return;
        }
        // Edge backoff shortens displacement without cancelling the underlying velocity.
        boolean carry = collisionDataKnown && lowestMatch <= 0.003D && !profile.getTeleportData().isTeleporting();
        edgeCarryX = carry ? nextEdgeX : 0.0D;
        edgeCarryZ = carry ? nextEdgeZ : 0.0D;
        nextEdgeX = nextEdgeZ = 0.0D;
        stuckMotion.update(profile, profile.getMovementData());
        simulateMovement(kbX, kbZ, false, stuckMotion.resetCarry(), stuckMotion.horizontalScale());
    }

    private void simulateMovement(double kbX, double kbZ, boolean test, boolean resetCarry, double horizontalScale) {
        MovementData movementData = profile.getMovementData();
        ActionData actionData = profile.getActionData();
        boolean modernMovement = profile.getVersion().isNewerThan(ClientVersion.V_1_12_2);

        boolean wasOnBoat = movementData.isLastOnBoat() || movementData.isOnBoat() || movementData.getSinceOnBoatTicks() <= 1;
        boolean wasWasOnBoat = movementData.isLastLastOnBoat() || movementData.getSinceOnBoatTicks() <= 2;

        // Friction belongs to the position at the start of each move.
        float friction = wasOnBoat ? 0.6F : frictionAt(movementData.getLastLocation(),
                movementData.getLastNearbyBlocksResult(), movementData.getFrictionFactor());
        float lastTickFriction = wasWasOnBoat ? 0.6F : frictionAt(movementData.getLastLastLocation(),
                movementData.getLastLastNearbyBlocksResult(), movementData.getLastFrictionFactor());
        boolean slipperySurface = ((movementData.isLastGroundContact()
                || collisionSupport(movementData.getLastNearbyBlocksResult())) && friction > 0.60001F)
                || (movementData.isLastLastGroundContact() && lastTickFriction > 0.60001F);
        boolean attributes = modernAttributes();
        float airDrag = attributes ? attributeModifier("AIR_DRAG_MODIFIER") : 1.0F;
        if (attributes) {
            float groundModifier = attributeModifier("FRICTION_MODIFIER");
            friction = modifiedFactor(friction, groundModifier);
            lastTickFriction = modifiedFactor(lastTickFriction, groundModifier);
        }
        if (!modernMovement) {
            friction *= 0.91F;
        }
        // Acceleration uses support at the start of the move. A landing in
        // this packet cannot retroactively give the player ground acceleration.
        boolean onGround = movementData.isLastGroundContact() || lastStep || wasOnBoat || edgeJumpGrace
                || collisionSupport(movementData.getLastNearbyBlocksResult())
                || edgeJumpSupported(movementData.isLastOnGround(),
                    collisionSupport(movementData.getLastLastNearbyBlocksResult()), movementData.getLastDeltaY());
        // RotationData is processed before this simulation.  MovementData's
        // location intentionally retains its old yaw for rotation-only
        // packets, so reading it here makes the predicted input vector one
        // packet stale while a player turns.  Karhu uses the current packet
        // yaw, which is exactly what RotationData represents in Arrow.
        float yaw = profile.getRotationData().getYaw();
        boolean bruteforceSprint = actionData.isSprinting() != actionData.isLastSprinting()
                || actionData.isLastSprinting() != actionData.isLastLastSprinting();
        // Karhu also brute-forces immediately after a server-side sprint
        // attribute update.  Arrow does not retain that packet timestamp, but
        // Bukkit's state still differs from the just-received entity action
        // for that transition, which is the same ambiguous frame.
        try {
            bruteforceSprint |= profile.getPlayer().isSprinting() != actionData.isSprinting();
        } catch (Throwable ignored) {
        }
        org.bukkit.util.Vector velocity = profile.getVelocityData().getSimulationVelocity();
        boolean additiveVelocity = profile.getVelocityData().isSimulationAdditive();

        // Read attributes once per frame. Each candidate starts from the same
        // unsprinted value, regardless of the order in which inputs are tried.
        double baseSpeed = Double.NaN;
        CustomLocation start = movementData.getLastLocation();
        Material below = surfaceBlock(start, movementData.getLastNearbyBlocksResult(), 0.500001D);
        int soulLevel = SpeedUtilities.getSoulSpeedLevel(profile);
        ClientVersion version = profile.getVersion();
        boolean supportsSoulSpeed = profile.isBedrockPlayer() || version == null
                || version.isNewerThanOrEquals(ClientVersion.V_1_16);
        boolean soulSpeedBlock = supportsSoulSpeed && soulLevel > 0
                && (named(below, "SOUL_SAND") || named(below, "SOUL_SOIL"));
        boolean grounded = movementData.isLastGroundContact()
                || collisionSupport(movementData.getLastNearbyBlocksResult());
        boolean active = supportsSoulSpeed && !profile.getPlayer().isFlying() && !profile.getPlayer().isInsideVehicle()
                && soulSpeedActive(soulSpeedActive, grounded, soulSpeedBlock, soulLevel);
        if (!test) soulSpeedActive = active;
        // The server can retain a Soul Speed modifier even when the client
        // does not support it or has already left the block.
        baseSpeed = ReflectionUtils.getMovementSpeedWithSoulBonus(profile.getPlayer(),
                active ? soulSpeedBonus(soulLevel) : 0.0D);
        if (!Double.isFinite(baseSpeed) || baseSpeed <= 0.0D) {
            baseSpeed = ReflectionUtils.getPlayerMovementSpeedWithoutSprint(profile.getPlayer());
        }
        if (!Double.isFinite(baseSpeed) || baseSpeed <= 0.0D) baseSpeed = 0.1D;
        collisionDataKnown = true;
        if (!test) {
            partialInput = false;
            blockMovementLimit = -1.0D;
        }
        sneakDepth = actionData.isSneaking() || actionData.getSinceSneakingTicks() <= 2 ? sneakProbeDepth() : 0.0D;
        CollisionContext collision = test ? null : collisionContext(movementData, velocity, baseSpeed);
        if (!test) {
            frameCollision = collision;
            ceilingHit = collision != null && movementData.isPacketMoving()
                    && collision.hitsCeiling(movementData.getDeltaY(), profile.isBedrockPlayer()
                        || version.isNewerThanOrEquals(ClientVersion.V_1_14));
        }
        float sneakScale = profile.getVersion().isNewerThanOrEquals(ClientVersion.V_1_19)
                ? clampFloat(0.3F + getSwiftSneakevel(profile.getPlayer()) * 0.15F, 0F, 1F) : 0.3F;
        if (profile.getVersion().isNewerThanOrEquals(ClientVersion.V_1_21)) {
            double attribute = ReflectionUtils.getAttributeValue(profile.getPlayer(), "SNEAKING_SPEED", sneakScale);
            if (Double.isFinite(attribute)) sneakScale = clampFloat((float) attribute, 0.0F, 1.0F);
        }
        float depthStrider = movementData.isWasInWater() || movementData.isWasWasInWater()
                ? movementData.getWaterEfficiency() * 3.0F : 0.0F;
        boolean bedrock = profile.isBedrockPlayer();
        boolean sprintAllowed = profile.getPlayer().getFoodLevel() > 6
                || actionData.isAllowFlight() || !actionData.isLastSprinting();
        double jumpY = simulationJumpMotion(movementData);
        float blockSpeed = blockSpeedFactor(movementData.getLastLocation(), soulLevel);
        int climb = climbableAt(movementData.getLastLocation());
        double lastDY = movementData.getLastDeltaY();
        double honeyScale = lastDY < -0.13D && honeySlideAt(movementData.getLastLocation(), lastDY,
                movementData.isLastGroundContact()) ? honeySlideScale(lastDY) : 1.0D;
        // Only publish a block limit for ordinary movement with a known world
        // snapshot. Other movement modes have their own impulse models.
        boolean blockMotion = slipperySurface || blockSpeed != 1.0F || honeyScale != 1.0D || soulSpeedBlock || soulSpeedActive
                || (!test && (stuckMotion.stuck() || stuckMotion.resetCarry()));
        // Continue predicting carried velocity after leaving a block.
        if (!test) blockMotionCarryTicks = blockMotion ? 20 : Math.max(0, blockMotionCarryTicks - 1);
        boolean blockLimitEligible = !test && !stuckMotion.unknown() && movementData.isPacketMoving()
                && blockMotionCarryTicks > 0
                && velocity == null && !movementData.isWasInWater() && !movementData.isInsideWater()
                && !movementData.getLiquidData().active() && (!movementData.isNearWebs() || stuckMotion.stuck() || resetCarry)
                && !movementData.hasClimbableContact() && !movementData.isGlidingOrRecentlyGlided()
                && !profile.getPredictionData().isRiptiding() && !profile.getGeysersTracker().isBeingPushed()
                && !actionData.hasRecentPistonUpdate(8 + profile.getConnectionData().getClientTickTrans() * 2)
                && !profile.getPlayer().isFlying() && !profile.getPlayer().isInsideVehicle();
        double dy = movementData.getDeltaY();
        boolean jumpPossible = onGround && ((collision != null && collision.canClipJump(jumpY, dy))
                || dy > 0.0D && (Math.abs(dy - jumpY) <= (bedrock ? 0.025D : 1.0E-4D)
                || (dy < jumpY && ((!test && ceilingHit) || movementData.isUnderblock() && movementData.hasHeadContact()))
                || (movementData.getDeltaXZ() > 0.0D && dy <= stepHeight() + 1.0E-6D
                    && collisionSupport(movementData.getNearbyBlocksResult()))));

        // reset outputs
        if (!test) {
            lowestMatch = Double.MAX_VALUE;
        } else {
            testLowest = Double.MAX_VALUE;
        }
        scenarioAmount = 0;

        // A descending partial block can leave the packet's ground flag and
        // the sampled collision footprint on opposite sides of the step.
        boolean descending = !test && descendingStepAlternative(movementData.isNearStepMaterial(),
                movementData.getDeltaY(), stepHeight(), movementData.isLastOnGround(),
                movementData.isLastGroundContact(), movementData.isLastLastOnGround(),
                movementData.isLastLastGroundContact());
        // A sprint jump can finish flush with the next tread while the client
        // is still airborne. Its next move carries air drag despite foot contact.
        boolean ascending = !test && onGround && collisionDataKnown && collision != null
                && movementData.isLastOnGround() && !movementData.isLastLastOnGround()
                && (movementData.isLastLastGroundContact() || lastLastStep)
                && collision.supportedRise(movementData.getDeltaX(), movementData.getDeltaZ(), dy);
        jumpPossible |= ascending;
        boolean stepAlternative = descending || ascending;
        // A move starting just beyond a ledge can still use ground acceleration.
        // Its drag belongs to that same move, even after the footprint loses support.
        boolean groundDrag = movementData.isLastLastGroundContact() || lastLastStep || (!test && edgeGroundDrag);
        if (!test) {
            edgeGroundDrag = edgeJumpGrace && movementData.isLastOnGround()
                    && !movementData.isLastGroundContact() && !resetCarry;
        }
        boolean alternateGroundDrag = descending && (groundDrag || movementData.isLastLastOnGround());
        boolean edgeCarry = !test && !resetCarry && (edgeCarryX != 0 || edgeCarryZ != 0);
        mainLoop:
        for (float[] floats : KEY_COMBOS) {
            for (boolean attack : BOOLEANS_REVERSED) {
                for (boolean sprint : BOOLEANS_REVERSED) {
                    if (!bruteforceSprint && !test && sprint != actionData.isSprinting()) continue;
                    for (int alternative = 0; alternative <= (stepAlternative ? 1 : 0); alternative++) {
                        for (int carry = edgeCarry ? 1 : 0; carry >= 0; carry--) {
                            if (processScenario(floats, attack, sprint, kbX, kbZ, test,
                                    friction, lastTickFriction, airDrag, attributes, velocity, additiveVelocity, sprintAllowed,
                                    onGround || (alternative != 0 && movementData.isLastOnGround()), yaw, modernMovement,
                                    baseSpeed, sneakScale, depthStrider, bedrock, resetCarry, horizontalScale, jumpPossible,
                                    blockSpeed, climb, honeyScale, collision, blockLimitEligible, wasWasOnBoat || (alternative == 0 ? groundDrag : alternateGroundDrag), carry != 0)) {
                                break mainLoop;
                            }
                        }
                    }
                }
            }
        }
    }

    static float horizontalDrag(boolean grounded, float friction) {
        return grounded ? friction * 0.91F : 0.91F;
    }

    static boolean descendingStepAlternative(boolean nearStep, double dy, double height,
                                             boolean lastPacketGround, boolean lastContact,
                                             boolean priorPacketGround, boolean priorContact) {
        return nearStep && dy < 0.0D && dy >= -height
                && ((priorPacketGround && !priorContact) || (lastPacketGround && !lastContact));
    }

    private boolean processScenario(float[] floats, boolean attack, boolean sprint,
                                    double kbX, double kbZ, boolean test,
                                    float friction, float lastTickFriction, float airDrag, boolean attributes,
                                    Vector velocity, boolean additiveVelocity, boolean sprintAllowed, boolean onGround, float yaw,
                                    boolean modernMovement, double baseSpeed, float sneakScale,
                                    float depthStrider, boolean bedrock, boolean resetCarry, double horizontalScale, boolean jumpPossible,
                                    float blockSpeed, int climb, double honeyScale,
                                    CollisionContext collision, boolean blockLimitEligible, boolean useGroundDrag, boolean carryEdge) {
        // A sustained land sprint needs forward input. Forward plus strafe
        // remains legal, as does swimming with a different input model.
        if (!sprintAllowed) sprint = false;
        if (sprint && floats[1] <= 0.0F && profile.getActionData().isLastSprinting()
                && !profile.getMovementData().isWasInWater() && !profile.isSwimming()) {
            sprint = false;
        }
        double moveSpeed = baseSpeed * (sprint ? (modernTrig() ? 1.3D : 1.0D + 0.3F) : 1.0D);

        double moveForward = floats[1];
        double moveStrafe = floats[0];
        MovementData movementData = profile.getMovementData();
        ActionData actionData = profile.getActionData();
        PredictionData prediction = profile.getPredictionData();
        boolean requireSneak = actionData.isSneaking() && prediction.getSneakingTicks() > 2;
        boolean allowSneak = actionData.isSneaking() || actionData.getSinceSneakingTicks() <= 2;
        for (boolean sneaking : BOOLEANS_REVERSED) {
            if ((requireSneak && !sneaking) || (!allowSneak && sneaking)) continue;
            for (boolean jump : BOOLEANS_REVERSED) {
                if (jump && onGround && !jumpPossible) continue;
                if (attack && (profile.getCombatData().getAttackedTicks() > 2 || profile.getCombatData().getTarget() == -696969)) {
                    if (!test && (profile.getCombatData() == null || profile.getCombatData().getSinceUsedSpear() > 5)) {
                        continue; // skip impossible case
                    }
                }
                boolean squareInput = profile.getVersion().isNewerThanOrEquals(ClientVersion.V_1_21_5);
                double currentMoveForward = moveForward;
                double currentMoveStrafe = moveStrafe;
                if (squareInput && !bedrock && moveForward != 0 && moveStrafe != 0) {
                    currentMoveForward /= (float) Math.sqrt(2);
                    currentMoveStrafe /= (float) Math.sqrt(2);
                }
                if (sneaking) {
                    float multiplier = sneakScale;
                    currentMoveForward *= multiplier;
                    currentMoveStrafe *= multiplier;
                }
                float forward = (float) currentMoveForward;
                float strafe = (float) currentMoveStrafe;
                forward *= 0.98f;
                strafe *= 0.98f;
                if (squareInput) {
                    float length = (float) Math.sqrt(forward * forward + strafe * strafe);
                    if (length > 0.0F) {
                        forward /= length;
                        strafe /= length;
                        float ratio = Math.min(Math.abs(forward), Math.abs(strafe))
                                / Math.max(Math.abs(forward), Math.abs(strafe));
                        float scale = Math.min(length * (float) Math.sqrt(1.0F + ratio * ratio), 1.0F);
                        forward *= scale;
                        strafe *= scale;
                    }
                }

                // The new movement must be predicted from Karhu's lastDX/Z,
                // rather than feeding this packet's observation back in.
                double lastDX = movementData.getLastDeltaX() + (carryEdge ? edgeCarryX : 0.0D);
                double lastDZ = movementData.getLastDeltaZ() + (carryEdge ? edgeCarryZ : 0.0D);
                lastDX *= honeyScale;
                lastDZ *= honeyScale;
                // Block speed is applied after the preceding move, before its
                // velocity is carried into this tick.
                lastDX *= blockSpeed;
                lastDZ *= blockSpeed;

                if (!movementData.isWasWasInWater()) {
                    float drag = horizontalDrag(useGroundDrag, lastTickFriction);
                    if (attributes) drag = modifiedFactor(drag, airDrag);
                    lastDX *= drag;
                    lastDZ *= drag;
                } else {
                    float f3 = depthStrider;
                    float f9 = sprint && modernMovement
                            ? 0.9F : 0.8F;

                    if (f3 > 3.0F) f3 = 3.0F;
                    if (!onGround) f3 *= 0.5F;
                    if (f3 > 0.0F) {
                        f9 += (0.54600006F - f9) * f3 / 3.0F;
                    }
                    if (movementData.getDolphinGraceTicks() > 0) {
                        f9 = 0.96F;
                    }
                    lastDX *= f9;
                    lastDZ *= f9;
                }

                if (!test) {
                    if (resetCarry) {
                        lastDX = 0.0D;
                        lastDZ = 0.0D;
                    }
                    if (velocity != null) {
                        // Explosion and wind-charge impulses add to motion.
                        // Entity velocity packets replace the current motion.
                        lastDX = (additiveVelocity ? lastDX : 0.0D) + velocity.getX();
                        lastDZ = (additiveVelocity ? lastDZ : 0.0D) + velocity.getZ();
                    }
                } else {
                    lastDX = kbX;
                    lastDZ = kbZ;
                }

                if (attack) {
                    lastDX *= 0.6;
                    lastDZ *= 0.6;
                }

                if (Math.abs(lastDX) < clamp()) lastDX = 0;
                if (Math.abs(lastDZ) < clamp()) lastDZ = 0;

                float f5;
                double inputX = 0.0D, inputZ = 0.0D;
                if (!movementData.isWasInWater()) {
                    if (onGround) {
                        if (!modernMovement) {
                            f5 = (float) moveSpeed * (0.16277136f / (friction * friction * friction));
                        } else if (attributes && (double) friction <= 0.6D) {
                            f5 = (float) moveSpeed;
                        } else {
                            f5 = (float) moveSpeed * (0.21600002f / (friction * friction * friction));
                        }
                        if (jump && sprint) {
                            float radians = yaw * ((float) Math.PI / 180);
                            if (modernTrig()) {
                                boolean rounded = profile.getVersion().isNewerThanOrEquals(ClientVersion.V_26_4);
                                lastDX -= MathHelper.sinModern(radians, rounded) * 0.2D;
                                lastDZ += MathHelper.cosModern(radians, rounded) * 0.2D;
                            } else {
                                lastDX -= MathHelper.sin(radians) * 0.2F;
                                lastDZ += MathHelper.cos(radians) * 0.2F;
                            }
                        }
                    } else {
                        f5 = (float) (sprint ? ((double) 0.02F + (double) 0.02F * 0.3D) : 0.02F);
                    }
                    if (modernMovement) {
                        Vec3 result = getInputVector(new Vec3(strafe, 0, forward), f5, yaw);
                        inputX = result.xCoord;
                        inputZ = result.zCoord;
                    } else {
                        Vec2f result = moveFlying(forward, strafe, f5, yaw);
                        inputX = result.x;
                        inputZ = result.y;
                    }
                } else {
                    float accel = 0.02F;
                    float f3 = depthStrider;
                    if (!onGround) f3 *= 0.5F;
                    if (f3 > 0.0F) {
                        accel += ((float) moveSpeed - accel) * f3 / 3.0F;
                    }
                    f5 = accel;
                    if (modernMovement) {
                        Vec3 result = getInputVector(new Vec3(strafe, 0, forward), f5, yaw);
                        inputX = result.xCoord;
                        inputZ = result.zCoord;
                    } else {
                        Vec2f result = moveFlying(forward, strafe, f5, yaw);
                        inputX = result.x;
                        inputZ = result.y;
                    }
                }

                if (blockLimitEligible) {
                    // The reachable input segment is bounded by its endpoints.
                    // Entity pushes can arrive in either adjacent snapshot.
                    EntityPush previous = movementData.getLastEntityPush();
                    EntityPush current = movementData.getEntityPush();
                    double push = Math.max(Math.hypot(previous.x, previous.z), Math.hypot(current.x, current.z));
                    double limit = blockSpeedLimit(lastDX, lastDZ, inputX, inputZ, push) * horizontalScale;
                    blockMovementLimit = Math.max(blockMovementLimit, limit);
                }

                // Fit input separately for each possible entity-update timing.
                // Fitting before adding the push biases the selected input.
                double targetX = movementData.getDeltaX() / horizontalScale;
                double targetZ = movementData.getDeltaZ() / horizontalScale;
                boolean backOff = sneaking && collision != null && sneakDepth > 0.0D
                        && collision.canBackOff(onGround, movementData.getLastFallDistance(), sneakDepth,
                                jump && onGround && jumpPossible);
                double bestX = lastDX + inputX, bestZ = lastDZ + inputZ;
                double chosenInputX = inputX, chosenInputZ = inputZ;
                if (!test) {
                    EntityPush previous = movementData.getLastEntityPush();
                    EntityPush current = movementData.getEntityPush();
                    double bestError = Double.POSITIVE_INFINITY;
                    int timings = previous.count == 0 && current.count == 0 ? 1 : 3;
                    for (int timing = 0; timing < timings; timing++) {
                        EntityPush push = timing == 1 ? previous : timing == 2 ? current : EntityPush.NONE;
                        if (timing != 0 && push.count == 0) continue;
                        double baseX = lastDX + push.x, baseZ = lastDZ + push.z;
                        double ix, iz;
                        if (bedrock) {
                            double radius = Math.hypot(inputX, inputZ);
                            double tx = targetX - baseX, tz = targetZ - baseZ;
                            double distance = Math.hypot(tx, tz);
                            double scale = distance > radius && distance > 0.0D ? radius / distance : 1.0D;
                            ix = tx * scale;
                            iz = tz * scale;
                        } else {
                            double scale = inputScale(targetX - baseX, targetZ - baseZ, inputX, inputZ);
                            ix = inputX * scale;
                            iz = inputZ * scale;
                        }
                        double px = baseX + ix, pz = baseZ + iz;
                        if (climb != 0) {
                            px = Math.max(-0.15F, Math.min(0.15F, px));
                            pz = Math.max(-0.15F, Math.min(0.15F, pz));
                        }
                        double error;
                        if (backOff && (!collision.sneakSupported(px * horizontalScale, pz * horizontalScale, sneakDepth)
                                || !collision.sneakSupported((baseX + inputX) * horizontalScale,
                                        (baseZ + inputZ) * horizontalScale, sneakDepth))) {
                            // The client backs off each axis before collision resolution.
                            // Try the full input too, since diagonal backoff is asymmetric.
                            error = collision.sneakError(px * horizontalScale, pz * horizontalScale,
                                    sneakDepth, movementData.getDeltaX(), movementData.getDeltaZ());
                            double fullX = baseX + inputX, fullZ = baseZ + inputZ;
                            if (climb != 0) {
                                fullX = Math.max(-0.15F, Math.min(0.15F, fullX));
                                fullZ = Math.max(-0.15F, Math.min(0.15F, fullZ));
                            }
                            double fullError = collision.sneakError(fullX * horizontalScale, fullZ * horizontalScale,
                                    sneakDepth, movementData.getDeltaX(), movementData.getDeltaZ());
                            if (fullError <= error) {
                                px = fullX;
                                pz = fullZ;
                                ix = inputX;
                                iz = inputZ;
                                error = fullError;
                            }
                        } else {
                            error = squaredDistance(px, pz, targetX, targetZ);
                        }
                        if (error < bestError) {
                            bestError = error;
                            bestX = px;
                            bestZ = pz;
                            chosenInputX = ix;
                            chosenInputZ = iz;
                        }
                    }
                }
                boolean partial = Math.hypot(chosenInputX, chosenInputZ) + 1.0E-9D < Math.abs(f5) * 0.98D;
                lastDX = bestX;
                lastDZ = bestZ;
                if (test && climb != 0) {
                    lastDX = Math.max(-0.15F, Math.min(0.15F, lastDX));
                    lastDZ = Math.max(-0.15F, Math.min(0.15F, lastDZ));
                }
                lastDX *= horizontalScale;
                lastDZ *= horizontalScale;
                if (collision != null) {
                    if (backOff) {
                        collision.clipSneaking(lastDX, lastDZ, sneakDepth);
                    } else {
                        collision.clip(lastDX, lastDZ);
                    }
                    lastDX = collision.clippedX;
                    lastDZ = collision.clippedZ;
                }
                double moveDiff = Math.hypot(movementData.getDeltaX() - lastDX, movementData.getDeltaZ() - lastDZ);

                if (test) {
                    if (moveDiff < testLowest) {
                        testLowest = moveDiff;
                        testOutputX = lastDX;
                        testOutputZ = lastDZ;
                        if (testLowest < 1e-15) {
                            return true;
                        }
                    }
                } else {
                    if (moveDiff < lowestMatch) {
                        nextEdgeX = backOff ? collision.retainedX : 0.0D;
                        nextEdgeZ = backOff ? collision.retainedZ : 0.0D;
                        lowestMatch = moveDiff;
                        outputX = lastDX;
                        outputZ = lastDZ;
                        outputXZ = Math.hypot(outputX, outputZ);
                        this.sprinting = sprint;
                        this.sneak = sneaking;
                        this.jumped = jump;
                        this.attacking = attack;
                        this.partialInput = partial;
                        this.attributeSpeed = (float) moveSpeed;
                        this.moveForward = forward;
                        this.moveStrafe = strafe;
                        this.f5 = f5;
                        this.blockFriction = friction;
                        if (this.lowestMatch < 1e-15) {
                            //Bukkit.broadcastMessage("test");
                            //return true;
                        }
                    }
                }
                ++scenarioAmount;
            }
        }
        return false;
    }

    private CollisionContext collisionContext(MovementData data, Vector velocity, double baseSpeed) {
        me.arrow.utils.custom.CustomLocation last = data.getLastLocation();
        if (last == null || last.getWorld() == null) return null;

        BoundingBox current = profile.getBoundingBox();
        double widthX = current == null ? 0.6D : current.getMaxX() - current.getMinX();
        double widthZ = current == null ? 0.6D : current.getMaxZ() - current.getMinZ();
        double height = current == null ? 1.8D : current.getMaxY() - current.getMinY();
        if (!Double.isFinite(widthX) || widthX <= 0.0D) widthX = 0.6D;
        if (!Double.isFinite(widthZ) || widthZ <= 0.0D) widthZ = 0.6D;
        if (!Double.isFinite(height) || height <= 0.0D) height = 1.8D;

        double velocityXZ = velocity == null ? 0.0D : Math.hypot(velocity.getX(), velocity.getZ());
        double reach = Math.min(4.0D, Math.max(0.5D,
                Math.hypot(data.getLastDeltaX(), data.getLastDeltaZ()) + velocityXZ + baseSpeed * 1.7D + 0.2D));
        double feetY = last.getY() + Math.max(-1.0D, Math.min(1.0D, data.getDeltaY()));
        double stepHeight = 0.0D;
        if (data.getDeltaY() > 0.0D && (verticalVelocity < 0.0D || lastStep || data.isLastGroundContact()
                || collisionSupport(data.getLastNearbyBlocksResult())
                || edgeJumpSupported(data.isLastOnGround(), collisionSupport(data.getLastLastNearbyBlocksResult()), data.getLastDeltaY()))) {
            stepHeight = stepHeight();
        }
        // Include the floor below a possible landing, even if the packet ends higher.
        double minY = Math.min(feetY, last.getY());
        if (stepHeight > 0.0D) minY = Math.min(minY, last.getY() - 1.0E-6D);
        if (sneakDepth > 0.0D) minY = Math.min(minY, last.getY() - sneakDepth);
        if (stepHeight > 0.0D && verticalVelocity < 0.0D) {
            minY = Math.min(minY, feetY - stepHeight - 1.0E-6D);
        }
        // A jump may report no rise when the ceiling clips it immediately.
        // Include the attempted rise in the collision query for that frame.
        double jumpSweep = data.getDeltaY() >= 0.0D && (data.isLastGroundContact()
                || collisionSupport(data.getLastNearbyBlocksResult()))
                ? simulationJumpMotion(data) : 0.0D;
        double maxY = Math.max(feetY, last.getY() + Math.max(stepHeight, jumpSweep)) + height;
        double halfX = widthX * 0.5D, halfZ = widthZ * 0.5D;
        int minX = (int) Math.floor(last.getX() - halfX - reach);
        int maxX = (int) Math.floor(last.getX() + halfX + reach);
        int minZ = (int) Math.floor(last.getZ() - halfZ - reach);
        int maxZ = (int) Math.floor(last.getZ() + halfZ + reach);
        // Fences, walls and moving pistons can extend above their block cell.
        int floorY = (int) Math.floor(minY);
        int minBlockY = floorY - 1;
        int maxBlockY = (int) Math.floor(maxY);
        World world = last.getWorld();
        List<CollisionBounds> boxes = new ArrayList<>();
        for (int x = minX; x <= maxX; x++) {
            for (int y = minBlockY; y <= maxBlockY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    Material material = profile.getClientWorldTracker().getClientMaterial(x, y, z);
                    if (y < floorY && material != null) {
                        String name = material.name();
                        if (!name.contains("FENCE") && !name.contains("WALL") && !name.contains("PISTON")
                                && !name.contains("SHULKER_BOX")) continue;
                    }
                    List<CollisionBounds> blockBoxes = named(material, "POWDER_SNOW")
                            ? CollisionUtils.powderSnowBounds(profile, last, x, y, z)
                            : profile.getClientWorldTracker().getCollisionBounds(world, x, y, z, material);
                    if (blockBoxes == null) {
                        collisionDataKnown = false;
                    } else {
                        boxes.addAll(blockBoxes);
                    }
                }
            }
        }
        CollisionContext context = new CollisionContext(last.getX(), feetY, last.getZ(), halfX, halfZ, height, boxes,
                last.getY(), stepHeight, profile.isBedrockPlayer() ? 0.025D : 1.0E-5D);
        context.footProbe = profile.getVersion().isNewerThanOrEquals(ClientVersion.V_1_21_5) && !profile.isBedrockPlayer();
        return context;
    }

    /** Resolve a slowed movement against the starting footprint before comparing Y. */
    public double clipVertical(double movement) {
        // Known shapes remain usable even when an unrelated nearby block has
        // an unresolved shape. In particular, do not lose the floor under a web.
        return frameCollision == null ? movement : frameCollision.clipVertical(movement);
    }

    static final class CollisionContext {
        private final double x, y, z, halfX, halfZ, height, startY, stepHeight, stepTolerance;
        private final List<CollisionBounds> boxes;
        double clippedX, clippedZ, retainedX, retainedZ;
        boolean footProbe;

        boolean canBackOff(boolean grounded, double fall, double depth, boolean jumping) {
            if (!footProbe) return grounded;
            return !jumping && (grounded || (fall >= 0 && fall < depth
                    && hasSneakCollision(0, 0, depth - fall)));
        }

        CollisionContext(double x, double y, double z, double halfX, double halfZ,
                                 double height, List<CollisionBounds> boxes) {
            this(x, y, z, halfX, halfZ, height, boxes, y, 0.0D, 1.0E-5D);
        }

        CollisionContext(double x, double y, double z, double halfX, double halfZ, double height,
                         List<CollisionBounds> boxes, double startY, double stepHeight, double stepTolerance) {
            this.startY = startY;
            this.stepHeight = stepHeight;
            this.stepTolerance = stepTolerance;
            this.x = x;
            this.y = y;
            this.z = z;
            this.halfX = halfX;
            this.halfZ = halfZ;
            this.height = height;
            this.boxes = boxes;
        }

        // Y is resolved at the starting footprint. The server may already see
        // the standing pose after the horizontal move exits a low passage.
        boolean hitsCeiling(double rise, boolean canCrawl) {
            if (rise <= 0.0D) return false;
            double clearance = Double.POSITIVE_INFINITY;
            for (CollisionBounds box : boxes) {
                if (x + halfX <= box.minX || x - halfX >= box.maxX
                        || z + halfZ <= box.minZ || z - halfZ >= box.maxZ) continue;
                if (box.minY > startY) clearance = Math.min(clearance, box.minY - startY);
            }
            double body = height;
            if (canCrawl && clearance < height - 1.0E-6D) {
                body = clearance >= 1.5D ? 1.5D : 0.6F;
            }
            return Math.abs(clearance - body - rise) <= stepTolerance;
        }

        // Jump input is applied before vertical collision. Even a ceiling
        // touching the head can leave a zero-Y sprint-jump displacement.
        boolean canClipJump(double jump, double observed) {
            if (jump <= 0.0D || observed < -stepTolerance || observed >= jump) return false;
            double clipped = clipY(startY, 0.0D, 0.0D, jump);
            return clipped < jump - 1.0E-7D && Math.abs(clipped - observed) <= stepTolerance;
        }

        // Check the actual footprint, including narrow corners and partial
        // block shapes, at the beginning or end of the move.
        boolean hasSupportAt(double dx, double dz, double dy) {
            double feet = startY + dy;
            for (CollisionBounds box : boxes) {
                if (Math.abs(box.maxY - feet) <= stepTolerance
                        && x + dx + halfX > box.minX && x + dx - halfX < box.maxX
                        && z + dz + halfZ > box.minZ && z + dz - halfZ < box.maxZ) return true;
            }
            return false;
        }

        boolean supportedRise(double dx, double dz, double dy) {
            return dy > stepTolerance && dy <= stepHeight + stepTolerance
                    && hasSupportAt(0, 0, 0) && hasSupportAt(dx, dz, dy);
        }

        // Sneaking probes the shifted player box below the starting position.
        // Reduce X, then Z, then both in 0.05-block increments.
        void clipSneaking(double dx, double dz, double depth) {
            retainedX = retainedZ = 0.0D;
            // Do not iterate beyond the collision query's maximum reach.
            if (!(Math.abs(dx) <= 4 && Math.abs(dz) <= 4)) {
                clip(dx, dz);
                return;
            }
            double requestedX = dx, requestedZ = dz;
            while (dx != 0.0D && !hasSneakCollision(dx, 0.0D, depth)) dx = reduceSneak(dx);
            while (dz != 0.0D && !hasSneakCollision(0.0D, dz, depth)) dz = reduceSneak(dz);
            while (dx != 0.0D && dz != 0.0D && !hasSneakCollision(dx, dz, depth)) {
                dx = reduceSneak(dx);
                dz = reduceSneak(dz);
            }
            clip(dx, dz);
            retainedX = clippedX == dx ? requestedX - dx : 0.0D;
            retainedZ = clippedZ == dz ? requestedZ - dz : 0.0D;
        }

        boolean sneakSupported(double dx, double dz, double depth) {
            return (dx == 0.0D || hasSneakCollision(dx, 0.0D, depth))
                    && (dz == 0.0D || hasSneakCollision(0.0D, dz, depth))
                    && (dx == 0.0D || dz == 0.0D || hasSneakCollision(dx, dz, depth));
        }

        double sneakError(double dx, double dz, double depth, double actualX, double actualZ) {
            clipSneaking(dx, dz, depth);
            return squaredDistance(clippedX, clippedZ, actualX, actualZ);
        }

        private static double reduceSneak(double value) {
            return Math.abs(value) <= 0.05D ? 0.0D : value - Math.copySign(0.05D, value);
        }

        private boolean hasSneakCollision(double dx, double dz, double depth) {
            double minX = x + dx - halfX, maxX = x + dx + halfX;
            double minZ = z + dz - halfZ, maxZ = z + dz + halfZ;
            double minY = startY - depth, maxY = minY + height;
            if (footProbe) {
                minX += 1e-7;
                minZ += 1e-7;
                maxX -= 1e-7;
                maxZ -= 1e-7;
                minY -= 1e-7;
                maxY = startY;
            }
            for (CollisionBounds box : boxes) {
                if (maxX > box.minX && minX < box.maxX && maxZ > box.minZ && minZ < box.maxZ
                        && maxY > box.minY && minY < box.maxY) return true;
            }
            return false;
        }

        void clip(double dx, double dz) {
            clipAt(y, dx, dz);
            double directX = clippedX, directZ = clippedZ;
            if (stepHeight <= 0.0D || y <= startY || y - startY > stepHeight + stepTolerance
                    || squaredDistance(directX, directZ, dx, dz) < 1.0E-12D) return;

            // A step moves up first, then horizontally, then down onto the
            // collision shape. The final feet height must match the packet.
            double rise = clipY(startY, 0.0D, 0.0D, stepHeight);
            if (rise <= 0.0D) return;
            clipAt(startY + rise, dx, dz);
            double stepX = clippedX, stepZ = clippedZ;
            double endY = startY + rise + clipY(startY + rise, stepX, stepZ, -rise);
            if (Math.abs(endY - y) > stepTolerance
                    || squaredDistance(stepX, stepZ, dx, dz) >= squaredDistance(directX, directZ, dx, dz)) {
                clippedX = directX;
                clippedZ = directZ;
            }
        }

        boolean canStep(double dx, double dz, double deltaY) {
            double actualY = startY + deltaY;
            if (stepHeight <= 0.0D || actualY <= startY || actualY - startY > stepHeight + stepTolerance) return false;
            clipAt(startY, dx, dz);
            if (squaredDistance(clippedX, clippedZ, dx, dz) < 1.0E-12D) return false;
            double rise = clipY(startY, 0.0D, 0.0D, stepHeight);
            if (rise <= 0.0D) return false;
            clipAt(startY + rise, dx, dz);
            if (squaredDistance(clippedX, clippedZ, dx, dz) > 1.0E-8D) return false;
            double endY = startY + rise + clipY(startY + rise, clippedX, clippedZ, -rise);
            return Math.abs(endY - actualY) <= stepTolerance;
        }

        // Modern clients try collision heights in ascending order and keep the first
        // one that improves horizontal travel. They do not settle back down at the end.
        boolean canStepAtHeight(double dx, double dz, double deltaY, double incoming, boolean supported) {
            if (stepHeight <= 0.0D || deltaY <= 0.0D || deltaY > stepHeight + stepTolerance) return false;
            double down = incoming < 0.0D ? clipY(startY, 0, 0, incoming) : 0.0D;
            boolean landed = down > incoming && incoming < 0.0D;
            if (!landed && !supported) return false;
            double base = landed ? startY + down : startY;
            double target = startY + deltaY;
            if (target > base + stepHeight + stepTolerance) return false;
            clipAt(base, dx, dz);
            double direct = clippedX * clippedX + clippedZ * clippedZ;
            if (direct >= dx * dx + dz * dz - 1.0E-12D) return false;

            double best = Double.POSITIVE_INFINITY;
            for (CollisionBounds box : boxes) {
                double rise = box.maxY - base;
                if (rise <= 0.0D || rise >= best || rise > stepHeight + 1.0E-7D
                        || box.maxY > target + stepTolerance
                        || box.maxX <= x - halfX + Math.min(dx, 0) || box.minX >= x + halfX + Math.max(dx, 0)
                        || box.maxZ <= z - halfZ + Math.min(dz, 0) || box.minZ >= z + halfZ + Math.max(dz, 0)) continue;
                if (clipY(base, 0, 0, rise) < rise - 1.0E-7D) continue;
                clipAt(box.maxY, dx, dz);
                if (clippedX * clippedX + clippedZ * clippedZ > direct + 1.0E-12D) best = rise;
            }
            if (Math.abs(base + best - target) > stepTolerance) return false;
            clipAt(base + best, dx, dz);
            return squaredDistance(clippedX, clippedZ, dx, dz) <= 1.0E-8D;
        }

        private void clipAt(double atY, double dx, double dz) {
            if (Math.abs(dx) < Math.abs(dz)) {
                clippedZ = clipZ(0.0D, dz, atY);
                clippedX = clipX(dx, clippedZ, atY);
            } else {
                clippedX = clipX(dx, 0.0D, atY);
                clippedZ = clipZ(clippedX, dz, atY);
            }
        }

        double clipVertical(double movement) {
            return clipY(startY, 0.0D, 0.0D, movement);
        }

        private double clipY(double atY, double dx, double dz, double dy) {
            double minX = x - halfX + dx, maxX = x + halfX + dx;
            double minZ = z - halfZ + dz, maxZ = z + halfZ + dz;
            for (CollisionBounds box : boxes) {
                if (maxX <= box.minX || minX >= box.maxX || maxZ <= box.minZ || minZ >= box.maxZ) continue;
                if (dy > 0.0D && atY + height <= box.minY + 1.0E-6D) {
                    dy = Math.min(dy, Math.max(0.0D, box.minY - atY - height));
                } else if (dy < 0.0D && atY >= box.maxY - 1.0E-6D) {
                    dy = Math.max(dy, Math.min(0.0D, box.maxY - atY));
                }
            }
            return dy;
        }

        // Collision clipping can leave the feet a few float ulps above the
        // exact contact height. A touching ceiling must not become a wall.
        private static final double CONTACT_EPSILON = 1.0E-6D;

        private static boolean overlapsVertically(double minY, double maxY, CollisionBounds box) {
            return maxY > box.minY + CONTACT_EPSILON && minY < box.maxY - CONTACT_EPSILON;
        }

        private double clipX(double dx, double dz, double atY) {
            double minZ = z - halfZ + dz;
            double maxZ = z + halfZ + dz;
            double minY = atY, maxY = atY + height;
            double minX = x - halfX, maxX = x + halfX;
            for (CollisionBounds box : boxes) {
                if (!overlapsVertically(minY, maxY, box) || maxZ <= box.minZ || minZ >= box.maxZ) continue;
                if (dx > 0.0D && maxX <= box.minX) dx = Math.min(dx, box.minX - maxX);
                else if (dx < 0.0D && minX >= box.maxX) dx = Math.max(dx, box.maxX - minX);
            }
            return dx;
        }

        private double clipZ(double dx, double dz, double atY) {
            double minX = x - halfX + dx;
            double maxX = x + halfX + dx;
            double minY = atY, maxY = atY + height;
            double minZ = z - halfZ, maxZ = z + halfZ;
            for (CollisionBounds box : boxes) {
                if (!overlapsVertically(minY, maxY, box) || maxX <= box.minX || minX >= box.maxX) continue;
                if (dz > 0.0D && maxZ <= box.minZ) dz = Math.min(dz, box.minZ - maxZ);
                else if (dz < 0.0D && minZ >= box.maxZ) dz = Math.max(dz, box.maxZ - minZ);
            }
            return dz;
        }
    }

    private static double squaredDistance(double x, double z, double targetX, double targetZ) {
        double dx = x - targetX, dz = z - targetZ;
        return dx * dx + dz * dz;
    }

    // ---------------------------------------------------------------------
    // Helper methods (mirrored from Karhu)
    // ---------------------------------------------------------------------
    private Vec2f moveFlying(float forward, float strafe, float f5, float yaw) {
        float inputForce = forward * forward + strafe * strafe;
        if (inputForce >= 1.0E-4F) {
            inputForce = MathHelper.sqrt_float(inputForce);
            if (inputForce < 1.0F) {
                inputForce = 1.0F;
            }
            inputForce = f5 / inputForce;
            forward *= inputForce;
            strafe *= inputForce;
            float yawRad = yaw * (float) Math.PI / 180.0F;
            float yawSin = MathHelper.sin(yawRad);
            float yawCos = MathHelper.cos(yawRad);
            float xAdd = strafe * yawCos - forward * yawSin;
            float zAdd = forward * yawCos + strafe * yawSin;
            return new Vec2f(xAdd, zAdd);
        }
        return new Vec2f(0, 0);
    }

    private Vec3 getInputVector(Vec3 inputs, float f5, float yaw) {
        double inputForce = inputs.lengthSqr();
        if (inputForce >= 1.0E-4F) {
            Vec3 vec3 = (inputForce > 1.0D ? inputs.normalizeModern() : inputs).scale(f5);
            float radians = yaw * ((float) Math.PI / 180F);
            boolean rounded = modernTrig() && profile.getVersion().isNewerThanOrEquals(ClientVersion.V_26_4);
            float yawSin = modernTrig() ? MathHelper.sinModern(radians, rounded) : MathHelper.sin(radians);
            float yawCos = modernTrig() ? MathHelper.cosModern(radians, rounded) : MathHelper.cos(radians);
            return new Vec3(vec3.xCoord * (double) yawCos - vec3.zCoord * (double) yawSin,
                    0,
                    vec3.zCoord * (double) yawCos + vec3.xCoord * (double) yawSin);
        }
        return Vec3.ZERO;
    }

    private boolean modernTrig() {
        return profile.getVersion() != null && profile.getVersion().isNewerThanOrEquals(ClientVersion.V_26_1);
    }

    public double clamp() {
        return profile.getVersion().getProtocolVersion() > 47 ? 0.003D : 0.005D;
    }

    public float clampFloat(float val, float min, float max) {
        return Math.max(min, Math.min(max, val));
    }

    public static int getSwiftSneakevel(Player player) {
        if (player.getInventory().getLeggings() != null) {
            Enchantment enchLegacy = Enchantment.getByName("SWIFT_SNEAK");
            Enchantment enchModern = Enchantment.getByName("swift_sneak");

            if(enchLegacy != null && hasEnchantment(player.getInventory().getLeggings(), enchLegacy)) {
                return player.getInventory().getLeggings().getEnchantments().get(enchLegacy);

            } else if(enchModern != null && hasEnchantment(player.getInventory().getLeggings(), enchModern)) {
                return player.getInventory().getLeggings().getEnchantments().get(enchModern);
            }

        }

        return 0;
    }

    public static boolean hasEnchantment(ItemStack item, Enchantment enchantment) {
        return item.getEnchantments().containsKey(enchantment);
    }
}
