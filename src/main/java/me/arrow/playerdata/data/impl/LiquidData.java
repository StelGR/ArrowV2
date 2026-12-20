package me.arrow.playerdata.data.impl;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import me.arrow.checks.impl.movement.fly.GravityUtility;
import me.arrow.managers.profile.Profile;
import me.arrow.playerdata.processors.impl.CollisionProcessor.EntityPush;
import me.arrow.utils.ReflectionUtils;
import org.bukkit.util.Vector;

/** Per-player horizontal and vertical liquid travel. The previous travel step supplies drag, the current one supplies input. */
public class LiquidData {
    enum Medium { AIR, WATER, LAVA, SHALLOW_LAVA }
    private static final double INPUT = 0.04F;
    private Medium origin = Medium.AIR, previous = Medium.AIR;
    private boolean sprinted, supported, shallow, flowing, skipped;
    private double lastGravity = 0.08D;
    private BubbleMotion bubble = BubbleMotion.NONE;
    public BubbleMotion getBubble() { return bubble; }
    private double actual;
    public double prediction, passive, tolerance;
    public String type;

    double limit, carry;
    private float drag = 0.91F;
    private boolean waterDrag, residual, externalImpulse;
    private double lavaLimit = -1.0D;

    boolean applies(boolean destinationWet) {
        // Keep the same bound through a surface hop, including dry ticks before landing.
        return destinationWet || origin == Medium.WATER || waterDrag || (limit > 0.0D && (!supported || residual));
    }

    void reset() {
        previous = origin = Medium.AIR;
        shallow = flowing = supported = waterDrag = residual = skipped = externalImpulse = false;
        type = null;
        drag = 0.91F;
        limit = carry = 0.0D;
        lavaLimit = -1.0D;
        bubble = BubbleMotion.NONE;
    }

    void applyImpulses(Vector velocity, boolean additive, double lastX, double lastZ, EntityPush previous, EntityPush current) {
        double before = carry;
        double length = Math.hypot(lastX, lastZ);
        double x = length > 1.0E-9D ? lastX * carry / length : 0.0D;
        double z = length > 1.0E-9D ? lastZ * carry / length : 0.0D;
        if (velocity != null) {
            if (!additive) x = z = 0.0D;
            x += velocity.getX();
            z += velocity.getZ();
        }
        if (length > 1.0E-9D || velocity != null) {
            carry = EntityPush.maxSpeed(x, z, previous, current);
        } else {
            // An unreported displacement has no reliable direction.
            carry += Math.max(Math.hypot(previous.x, previous.z), Math.hypot(current.x, current.z));
        }
        limit += carry - before;
    }

    void advance(double lastXZ, float slipperiness, boolean grounded, boolean modern, boolean sprint,
                 float speed, float efficiency, boolean grace, boolean jump, boolean external,
                 double resolution, boolean active) {
        grounded |= supported;
        // Travel applies drag AFTER moving. Never use the destination's medium for this move.
        float previousDrag = drag;
        boolean inWater = origin == Medium.WATER;
        waterDrag = inWater;
        float acceleration;
        if (inWater) {
            if (!grounded) efficiency *= 0.5F;
            drag = modern && sprint ? 0.9F : 0.8F;
            drag += (0.54600006F - drag) * efficiency;
            if (modern && grace) drag = 0.96F;
            acceleration = 0.02F + (speed - 0.02F) * efficiency;
        } else if (grounded) {
            // CollisionUtils uses 0.91 for air/passable samples. Vanilla ground travel uses default slipperiness there.
            if (!(slipperiness > 0.0F) || slipperiness == 0.91F) slipperiness = 0.6F;
            drag = slipperiness * 0.91F;
            float friction = modern ? slipperiness : drag;
            acceleration = speed * ((modern ? 0.21600002F : 0.16277136F) / (friction * friction * friction));
        } else {
            drag = 0.91F;
            acceleration = sprint ? 0.026F : 0.02F;
        }

        // Bound carried speed by the previous legal move. Re-entry cannot bank excess speed.
        double previous = limit > 0.0D && !externalImpulse ? Math.min(lastXZ, limit) : lastXZ;
        carry = active ? previous * previousDrag : 0.0D;
        // A look-only packet can hide both a sub-threshold displacement and its remaining velocity.
        if (active && skipped) carry += resolution * (1.0D + previousDrag);
        if (inWater && flowing) carry += 0.014D;
        // Stop once dry ground can sustain the remaining momentum by itself.
        residual = active && !inWater && grounded && carry > acceleration * drag / (1.0F - drag) + resolution;
        if (jump && supported && (!inWater || shallow)) acceleration += 0.2F;
        // Normalized input has length at most one. Leave only floating-point rounding room.
        limit = active ? carry + acceleration + 1.0E-6D : 0.0D;
        externalImpulse = external;
    }
    // Geyser positions originate as floats. Keep rounding outside the carried speed.
    public static double horizontalRounding(double x, double z) {
        return Math.min(0.05D, 0.0016D + 2 * Math.hypot(Math.ulp((float) x), Math.ulp((float) z)));
    }

    boolean inWater() { return origin == Medium.WATER; }

    public double lavaHorizontalLimit() { return lavaLimit; }

    public boolean active() {
        return type != null;
    }

    void updateVertical(Profile profile, MovementData data, Medium destination, boolean floor, boolean shallowNow,
                boolean flowingNow, double resolution) {
        // The current move starts in the previous destination. Lava applies
        // 0.5 horizontal drag after travel and 0.02 input on the next step.
        if (origin == Medium.LAVA || origin == Medium.SHALLOW_LAVA) {
            double previousXZ = Math.hypot(data.getPostElytraAdjustedLastDeltaX(), data.getPostElytraAdjustedLastDeltaZ());
            if (lavaLimit >= 0.0D) previousXZ = Math.min(previousXZ, lavaLimit);
            double drag = previous == Medium.LAVA || previous == Medium.SHALLOW_LAVA ? 0.5D
                    : previous == Medium.WATER ? 0.9D
                    : data.isLastOnGround() ? Math.max(0.546D, data.getLastFrictionFactor() * 0.91D) : 0.91D;
            // Allow the lava current impulse, including the stronger Nether flow.
            double lastX = data.getPostElytraAdjustedLastDeltaX();
            double lastZ = data.getPostElytraAdjustedLastDeltaZ();
            double length = Math.hypot(lastX, lastZ);
            double scale = length > 1.0E-9D ? previousXZ * drag / length : 0.0D;
            double x = lastX * scale, z = lastZ * scale;
            Vector velocity = profile.getVelocityData().getSimulationVelocity();
            if (velocity != null) {
                if (!profile.getVelocityData().isSimulationAdditive()) x = z = 0.0D;
                x += velocity.getX();
                z += velocity.getZ();
            }
            lavaLimit = EntityPush.maxSpeed(x, z, data.getLastEntityPush(), data.getEntityPush()) + 0.027D;
        } else {
            lavaLimit = -1.0D;
        }
        BubbleMotion previousBubble = bubble;
        bubble = BubbleMotion.contact(profile, data);
        type = null;
        tolerance = 0.0D;
        ClientVersion version = profile.getVersion();
        boolean bedrock = profile.isBedrockPlayer();
        boolean modern = bedrock || (version != null && version.isNewerThan(ClientVersion.V_1_12_2));
        if (profile.getTeleportData().isTeleporting()) {
            previous = origin = Medium.AIR;
            supported = skipped = flowing = false;
            bubble = BubbleMotion.NONE;
        } else if (origin != Medium.AIR || previous != Medium.AIR || previousBubble.active()) {
            double prior = supported && data.getLastDeltaY() < 0 ? 0 : data.getLastDeltaY();
            actual = data.getDeltaY();
            passive = vertical(prior, previous, modern, sprinted, lastGravity);
            // The column changes velocity after the previous travel drag and
            // before this tick's swim input. Multiple intersected blocks apply.
            passive = previousBubble.apply(passive);
            double cutoff = version != null && version.isOlderThan(ClientVersion.V_1_9) ? 0.005D : 0.003D;
            if (Math.abs(passive) < cutoff) passive = 0;
            prediction = passive;
            type = (origin == Medium.AIR ? (previous == Medium.AIR ? Medium.WATER : previous) : origin).name();
            tolerance = bedrock ? 0.025D : 1E-5D;
            if (skipped) tolerance += resolution * 2;
            if (flowing) tolerance += origin == Medium.WATER ? 0.014D : 0.007D;
            if (origin != Medium.AIR) {
                // Older clients do not transmit the jump key. Compare discrete legal inputs.
                candidate(passive + INPUT);
                if (bedrock && previous == Medium.WATER) {
                    // Also compare the stronger sinking step on translated swim packets.
                    double sinking = vertical(prior, previous, false, false, lastGravity);
                    candidate(sinking);
                    candidate(sinking + INPUT);
                }
                if (modern && origin == Medium.WATER) {
                    if (profile.getActionData().isSneaking()) candidate(passive - INPUT);
                    if (ReflectionUtils.isSwimming(profile.getPlayer()) || profile.getActionData().isSprinting()) {
                        double lookY = -Math.sin(Math.toRadians(profile.getRotationData().getPitch()));
                        double steering = lookY < -0.2D ? 0.085D : 0.06D;
                        double swim = passive + (lookY - passive) * steering;
                        candidate(swim);
                        candidate(swim + INPUT * (1 - steering));
                        if (profile.getActionData().isSneaking()) candidate(swim - INPUT * (1 - steering));
                        tolerance += 0.002D;
                    }
                }
            }
            if (supported && (shallow || origin == Medium.AIR || bedrock)) candidate(GravityUtility.getExpectedJumpMotion(profile));
            if (floor && actual <= 0.0D) {
                candidate(0.0D);
                // A downward move can stop partway through a tick on a fence,
                // wall, slab or other partial collision shape.
                if (data.getNearbyBlocksResult() != null && data.getLastLocation() != null) {
                    double clipped = clippedFall(data.getLastLocation().getY(),
                            data.getLocation().getY(), data.getNearbyBlocksResult().getGroundContactY(),
                            passive, bedrock ? 0.025D : 1.0E-5D);
                    if (Double.isFinite(clipped)) candidate(clipped);
                }
            }
            if (previous != Medium.AIR && data.isLastNearWall()) {
                candidate(0.3F);
                if (origin != Medium.AIR) candidate(0.3F + INPUT);
            }
        }
        previous = origin;
        origin = destination;
        supported = floor;
        shallow = shallowNow;
        flowing = flowingNow;
        skipped = !data.isPacketMoving();
        sprinted = profile.getActionData().isSprinting();
        if (previous != Medium.AIR || origin != Medium.AIR) {
            lastGravity = version != null && version.isNewerThanOrEquals(ClientVersion.V_1_20_5)
                    ? ReflectionUtils.getAttributeValue(profile.getPlayer(), "GRAVITY", 0.08D) : 0.08D;
            if (!Double.isFinite(lastGravity) || lastGravity < 0) lastGravity = 0.08D;
            if (data.getDeltaY() <= 0 && profile.getPotionData().isHasSlowFalling()) lastGravity = Math.min(0.01D, lastGravity);
        }
    }

    private void candidate(double velocity) {
        if (Math.abs(actual - velocity) < Math.abs(actual - prediction)) prediction = velocity;
    }

    static double clippedFall(double startY, double endY, double topY, double velocity, double tolerance) {
        double displacement = topY - startY;
        if (!Double.isFinite(displacement) || Math.abs(endY - topY) > tolerance
                || displacement > 0.0D || velocity > displacement) return Double.NaN;
        return displacement;
    }

    static double vertical(double dy, Medium medium, boolean modern, boolean sprint, double gravity) {
        if (medium == Medium.AIR) return (dy - gravity) * GravityUtility.AIR_DRAG;
        if (medium == Medium.LAVA) return dy * 0.5D - gravity / 4.0D;
        double velocity = dy * 0.8F;
        if (!modern) return velocity - 0.02D;
        if (!sprint && gravity != 0) {
            double adjusted = velocity - gravity / 16.0D;
            velocity = dy <= 0 && Math.abs(velocity - 0.005D) >= 0.003D && Math.abs(adjusted) < 0.003D
                    ? -0.003D : adjusted;
        }
        return medium == Medium.SHALLOW_LAVA ? velocity - gravity / 4.0D : velocity;
    }
}
