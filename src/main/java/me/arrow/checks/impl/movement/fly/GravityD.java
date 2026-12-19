package me.arrow.checks.impl.movement.fly;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.google.gson.JsonObject;
import me.arrow.checks.impl.movement.speed.SpeedMath.SpeedUtilities;
import me.arrow.checks.types.Check;
import me.arrow.core.check.CheckType;
import me.arrow.core.check.annotation.Experimental;
import me.arrow.managers.profile.Profile;
import me.arrow.managers.profiler.Profiler;
import me.arrow.movement.engine.MovementEngineClient;
import me.arrow.movement.engine.MovementEngineUtil;
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.utils.ChatUtils;
import me.arrow.utils.customutils.OtherUtility;

import static me.arrow.checks.impl.movement.fly.GravityUtility.DEFAULT_GRAVITY;
import static me.arrow.checks.impl.movement.fly.GravityUtility.GravityMotion;
import static me.arrow.checks.impl.movement.fly.GravityUtility.PredictionResult;

/** Local GravityUtility prediction inputs and exemptions for server evaluated GravityD rules. */
@Experimental
public class GravityD extends Check {
    private static final int MAX_AGGREGATED_GRAVITY_TICKS = 4;

    // Prediction state remains local because GravityUtility is a plugin utility.
    private boolean trackingFall;
    private double predictedDY;
    private double predictedFallDist;
    private int predictedTicks;
    private double lastObservedDY = Double.NaN;
    private int lastSampleTick = Integer.MIN_VALUE;
    private boolean lastExactGroundSupport;
    private double cachedGravity = DEFAULT_GRAVITY;
    private double cachedJumpStrength = Double.NaN;
    private int lastAttributeTick = Integer.MIN_VALUE;
    private boolean attributesInitialized;

    public GravityD(Profile profile) {
        super(profile, CheckType.GRAVITY, "D", "Checks for modified downward gravity during jumps and falls.");
    }

    @Override public void handle(PacketSendEvent event) { }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!OtherUtility.isFlying(event.getPacketType())) return;
        long profiler = Profiler.start();
        try {
            MovementData data = profile.getMovementData();
            if (data == null) {
                queueMode("keep");
                return;
            }
            int transTicks = GravityUtility.getLagCompensationTicks(profile);
            if (isExempt(data, transTicks)) return;
            if (refreshMovementAttributes(data)) {
                resetGravityD("movementAttributeChange");
                return;
            }
            if (data.getLiquidData().active()) {
                // A dry fall trajectory cannot be continued through fluid drag.
                lastSampleTick = data.getTick();
                lastObservedDY = data.getDeltaY();
                lastExactGroundSupport = hasExactGroundSupport(data);
                resetTracking();
                queueMode("liquid");
                return;
            }
            processGravity(data, transTicks);
        } finally {
            Profiler.stop("Gravity D (Total)", profiler);
        }
    }

    private boolean isExempt(MovementData data, int transTicks) {
        if (GravityUtility.isCommonGravityExempt(profile, data, "GravityD", true)) {
            resetGravityD("commonExempt");
            return true;
        }
        if (data.isNearWall() || data.isNearPane()) {
            resetGravityD("wall");
            return true;
        }
        if (data.isNearStepMaterial() || GravityUtility.hasRecentGravitySupportChange(profile, 5 + (transTicks * 2))) {
            resetGravityD("supportChange");
            return true;
        }
        return false;
    }

    private void processGravity(MovementData data, int transTicks) {
        final boolean grounded = isGrounded(data);
        final int tick = data.getTick();

        if (!data.isPacketMoving()) {
            if (grounded) {
                lastObservedDY = 0.0D;
                lastSampleTick = tick;
                resetTracking();
                if (data.getClientGroundTicks() > 3 || data.getServerGroundTicks() > 3) queueIdleGroundedDecay(0.75D, 0.50D);
                else queueMode("keep");
            } else if (!profile.isBedrockPlayer() && trackingFall && Double.isFinite(lastObservedDY)
                    && lastObservedDY > 0.080D && lastSampleTick != Integer.MIN_VALUE) {
                int sampleTicks = tick - lastSampleTick;
                if (sampleTicks > 0 && sampleTicks <= MAX_AGGREGATED_GRAVITY_TICKS) {
                    GravityMotion expectedMotion = GravityUtility.simulateGravity(lastObservedDY, cachedGravity, sampleTicks);
                    double doubleGravityDY = GravityUtility.predictGravityDY(expectedMotion.terminalDY, cachedGravity);
                    queue("noPosition", "lastDY", lastObservedDY, "gravity", cachedGravity,
                            "expectedDY", expectedMotion.terminalDY, "doubleGravityDY", doubleGravityDY,
                            "expectedDisplacement", expectedMotion.displacementY, "sampleTicks", sampleTicks);
                } else queueMode("keep");
            } else queueMode("keep");
            lastExactGroundSupport = hasExactGroundSupport(data);
            return;
        }

        final double displacementY = data.getDeltaY();
        final double fallDist = data.getFallDistance();
        if (!Double.isFinite(displacementY)) {
            resetGravityD("invalidMotion");
            return;
        }

        final boolean prevExactSupport = lastExactGroundSupport;
        lastExactGroundSupport = hasExactGroundSupport(data);
        final int airTicks = getAirTicks(data);

        if (grounded && !trackingFall) {
            lastSampleTick = tick;
            lastObservedDY = 0.0D;
            queueDecay(0.45D, 0.20D);
            return;
        }
        if (lastSampleTick == Integer.MIN_VALUE || !Double.isFinite(lastObservedDY)) {
            lastSampleTick = tick;
            synchronize(data, displacementY, grounded);
            queueMode("keep");
            return;
        }

        final int sampleTicks = tick - lastSampleTick;
        if (sampleTicks <= 0) {
            queueMode("keep");
            return;
        }
        lastSampleTick = tick;
        if (sampleTicks > MAX_AGGREGATED_GRAVITY_TICKS) {
            synchronize(data, displacementY, grounded);
            queueDecay(0.75D, 0.35D);
            return;
        }

        final double lastDY = lastObservedDY;
        final double gravity = cachedGravity;
        final double jumpMotion = getExpectedJumpMotion();
        final boolean launch = sampleTicks == 1 && displacementY > 0.0D && !grounded
                && Math.abs(lastDY) < 0.035D && (prevExactSupport || data.isLastOnGround() || data.getClientAirTicks() <= 2);

        PredictionResult expectedResult;
        GravityMotion localMotion;
        if (launch) {
            expectedResult = GravityUtility.selectGravityPrediction(profile, data, profile.getActionData(), jumpMotion,
                    true, jumpMotion, transTicks);
            localMotion = new GravityMotion(expectedResult.prediction, expectedResult.prediction);
        } else {
            PredictionResult recovered = sampleTicks == 1
                    ? GravityUtility.getRecoveredGravityPhasePrediction(profile, data, lastDY, displacementY, fallDist, jumpMotion, gravity)
                    : null;
            if (recovered != null) {
                expectedResult = recovered;
                localMotion = new GravityMotion(recovered.prediction, recovered.prediction);
            } else {
                GravityMotion normal = GravityUtility.simulateGravity(lastDY, gravity, sampleTicks);
                expectedResult = sampleTicks == 1
                        ? GravityUtility.selectGravityPrediction(profile, data, profile.getActionData(), normal.terminalDY,
                        false, jumpMotion, transTicks)
                        : new PredictionResult(normal.terminalDY, "normal-aggregate", 0.0D);
                localMotion = sampleTicks == 1
                        ? new GravityMotion(expectedResult.prediction, expectedResult.prediction) : normal;
            }
        }

        final boolean hasTrajectory = trackingFall && Double.isFinite(predictedDY) && !expectedResult.type.startsWith("recovered-");
        final GravityMotion trajectoryMotion = hasTrajectory && !launch
                ? GravityUtility.simulateGravity(predictedDY, gravity, sampleTicks) : localMotion;
        final boolean useLocal = localMotion.displacementY <= trajectoryMotion.displacementY;
        final double expectedDisplacement = useLocal ? localMotion.displacementY : trajectoryMotion.displacementY;
        final double expectedDY = useLocal ? localMotion.terminalDY : trajectoryMotion.terminalDY;
        final String expectedType = useLocal ? expectedResult.type : "trajectory";
        final double currentDY = GravityUtility.estimateTerminalDY(displacementY, sampleTicks, launch, localMotion, jumpMotion);
        final double normalExpectedDY = launch ? jumpMotion : GravityUtility.simulateGravity(lastDY, gravity, sampleTicks).terminalDY;
        final double doubleGravityDY = sampleTicks == 1 ? GravityUtility.predictGravityDY(expectedDY, gravity) : Double.NaN;
        final boolean vanillaMicroFallGuard = !profile.isBedrockPlayer() && sampleTicks == 1
                && GravityUtility.isVanillaMicroFallTransition(currentDY, lastDY, expectedDY, doubleGravityDY);

        queue("analyze", "dy", currentDY, "lastDY", lastDY, "expectedDY", expectedDY,
                "normalExpectedDY", normalExpectedDY, "expectedDisplacement", expectedDisplacement,
                "trajectoryDisplacementY", trajectoryMotion.displacementY,
                "localDisplacementY", localMotion.displacementY,
                "doubleGravityDY", Double.isFinite(doubleGravityDY) ? doubleGravityDY : 0.0D,
                "doubleGravityDYValid", Double.isFinite(doubleGravityDY), "gravity", gravity,
                "sampleTicks", sampleTicks, "predictedTicks", predictedTicks,
                "grounded", grounded, "launch", launch, "hasTrajectory", hasTrajectory,
                "expectedType", expectedType, "vanillaMicroFallGuard", vanillaMicroFallGuard,
                "prevExactSupport", prevExactSupport, "trackingFall", trackingFall,
                "predictedFallDist", predictedFallDist, "gravityDJumpMotion", jumpMotion);

        lastObservedDY = currentDY;
        if (grounded) {
            resetTracking();
            lastObservedDY = 0.0D;
            return;
        }
        updateTracking(currentDY, displacementY, sampleTicks);
    }

    private void queueDecay(double streakAmount, double bufferAmount) {
        queue("decay", "streakAmount", streakAmount, "bufferAmount", bufferAmount);
    }

    private void queueIdleGroundedDecay(double streakAmount, double bufferAmount) {
        queue("idleGroundedDecay", "streakAmount", streakAmount, "bufferAmount", bufferAmount);
    }

    private void queueMode(String mode) {
        queue(mode);
    }

    private void queue(String mode, Object... values) {
        setMovementField("gravityDMode", mode);
        for (int i = 0; i + 1 < values.length; i += 2) {
            setMovementField((String) values[i], values[i + 1]);
        }
        registerMovementCheck("GravityD", this::handleEngineFlag, this::handleEngineMetrics);
    }

    private void handleEngineFlag(MovementEngineClient.Flag flag) {
        if (!"NEGATIVE_GRAVITY_MODIFICATION".equals(flag.getRuleId())) return;
        JsonObject values = flag.getValues();
        profile.getCheckHolder().getMovementCheck().failFromMovementEngine("GravityD",
                "Negative Gravity Modification", gravityInfo(values));
    }

    private void handleEngineMetrics(JsonObject metrics) {
        if (MovementEngineUtil.bool(metrics, "verbose") && metrics.has("verboseValues")) {
            JsonObject verbose = metrics.getAsJsonObject("verboseValues");
            JsonObject values = verbose.getAsJsonObject("values");
            verbose(getClass().getSimpleName(), MovementEngineUtil.number(values, "streak"),
                    MovementEngineUtil.number(verbose, "required"), gravityInfo(values));
        }
    }

    private static String gravityInfo(JsonObject values) {
        return "type " + MovementEngineUtil.value(values, "type")
                + "\ndy " + MovementEngineUtil.value(values, "dy")
                + "\nlastDY " + MovementEngineUtil.value(values, "lastDY")
                + "\nexpectedDY " + MovementEngineUtil.value(values, "expectedDY")
                + "\nnormalExpectedDY " + MovementEngineUtil.value(values, "normalExpectedDY")
                + "\ndoubleGravityDY " + MovementEngineUtil.value(values, "doubleGravityDY")
                + "\nexcess " + MovementEngineUtil.value(values, "excess")
                + "\nallowed " + MovementEngineUtil.value(values, "allowed")
                + "\nairTicks " + MovementEngineUtil.value(values, "airTicks")
                + "\nfallDist " + MovementEngineUtil.value(values, "fallDist")
                + "\nstreak " + MovementEngineUtil.value(values, "streak");
    }

    private boolean isGrounded(MovementData data) {
        if (!hasExactGroundSupport(data) || data.getDeltaY() > 1.0E-7D) return false;
        return data.isOnGround() || data.isServerGround() || data.isServerYGround() || data.isPositionYGround();
    }

    private boolean hasExactGroundSupport(MovementData data) {
        try {
            return data != null && data.getNearbyBlocksResult() != null && data.getNearbyBlocksResult().hasExactGroundSupport();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private int getAirTicks(MovementData data) {
        return Math.max(data.getCustomAirTicks(), Math.max(data.getClientAirTicks(), data.getServerAirTicks()));
    }

    private void updateTracking(double currentDY, double displacementY, int sampleTicks) {
        trackingFall = true;
        predictedTicks = Math.max(predictedTicks + sampleTicks, profile.getMovementData().getCustomAirTicks());
        predictedDY = GravityUtility.predictGravityDY(currentDY, cachedGravity);
        if (displacementY < 0.0D) predictedFallDist += -displacementY;
        else if (currentDY > 0.0D) predictedFallDist = 0.0D;
    }

    private void synchronize(MovementData data, double displacementY, boolean grounded) {
        resetTracking();
        if (grounded) {
            lastObservedDY = 0.0D;
            return;
        }
        double maxUpward = Math.max(0.62D, getExpectedJumpMotion() + 0.30D);
        double seed = Math.max(-64.0D, Math.min(maxUpward, displacementY));
        lastObservedDY = seed;
        predictedDY = seed;
        predictedTicks = Math.max(1, data.getCustomAirTicks());
        predictedFallDist = Math.max(0.0D, -seed);
        trackingFall = true;
    }

    private void resetTracking() {
        trackingFall = false;
        predictedDY = Double.NaN;
        predictedFallDist = 0.0D;
        predictedTicks = 0;
    }

    private void resetGravityD(String reason) {
        ChatUtils.debugExempt(reason, "GravityD");
        lastSampleTick = Integer.MIN_VALUE;
        lastObservedDY = Double.NaN;
        lastExactGroundSupport = false;
        resetBuffer();
        resetTracking();
        queueMode("reset");
    }

    private double getExpectedJumpMotion() {
        if (!profile.isBedrockPlayer() && Double.isFinite(cachedJumpStrength)) {
            double motion = cachedJumpStrength;
            int boost = SpeedUtilities.getJumpBoostPotionLevelInstant(profile);
            return boost > 0 ? motion + boost * 0.10D : motion;
        }
        return GravityUtility.getExpectedJumpMotion(profile);
    }

    private boolean refreshMovementAttributes(MovementData data) {
        if (profile.isBedrockPlayer() || data == null) return false;
        int tick = data.getTick();
        if (lastAttributeTick != Integer.MIN_VALUE && tick - lastAttributeTick >= 0 && tick - lastAttributeTick < 10) return false;
        lastAttributeTick = tick;
        double gravity = GravityUtility.readBukkitAttribute(profile, "GRAVITY", "GENERIC_GRAVITY");
        double jumpStrength = GravityUtility.readBukkitAttribute(profile, "JUMP_STRENGTH", "GENERIC_JUMP_STRENGTH");
        if (!Double.isFinite(gravity) || gravity < 0.0D || gravity > 4.0D) gravity = DEFAULT_GRAVITY;
        if (!Double.isFinite(jumpStrength) || jumpStrength < 0.0D || jumpStrength > 4.0D) jumpStrength = Double.NaN;
        boolean changed = attributesInitialized
                && (Math.abs(cachedGravity - gravity) > 1.0E-7D
                || (Double.isFinite(cachedJumpStrength) != Double.isFinite(jumpStrength)
                || (Double.isFinite(cachedJumpStrength) && Math.abs(cachedJumpStrength - jumpStrength) > 1.0E-7D)));
        cachedGravity = gravity;
        cachedJumpStrength = jumpStrength;
        attributesInitialized = true;
        return changed;
    }
}
