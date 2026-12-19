package me.arrow.checks.impl.movement.motion;

import com.google.gson.JsonObject;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import me.arrow.Arrow;
import me.arrow.checks.types.Check;
import me.arrow.core.check.CheckType;
import me.arrow.core.check.annotation.Experimental;
import me.arrow.enums.MsgType;
import me.arrow.managers.profile.Profile;
import me.arrow.managers.profiler.Profiler;
import me.arrow.movement.engine.MovementEngineUtil;
import me.arrow.movement.engine.MovementEngineClient;
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.utils.CollisionUtils;
import me.arrow.utils.custom.CustomLocation;
import me.arrow.utils.customutils.OtherUtility;

/** Supplies local exemptions and verbose data for the engine's water-walking evaluator. */
@Experimental
public class MotionE extends Check {
    private static final int REQUIRED_SAMPLES = 23;
    private static final long VERBOSE_INTERVAL_NANOS = 500_000_000L;

    private long lastVerboseNanos;
    private volatile int engineSampleCount;
    private volatile String engineSampledMode = "none";

    public MotionE(Profile profile) {
        super(profile, CheckType.MOTION, "E", "Checks for Jesus hacks");
    }

    @Override public void handle(PacketSendEvent event) { }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!OtherUtility.isFlying(event.getPacketType())) return;
        registerMovementCheck("MotionE", this::handleEngineFlag, this::updateEngineMetrics);
        long profiler = Profiler.start();
        try {
            MovementData movement = profile.getMovementData();
            if (movement == null || movement.getLocation() == null) {
                verboseState("noMovementData", null);
                return;
            }

            int underPlaceTicks = profile.getActionData() == null
                    ? Integer.MAX_VALUE : profile.getActionData().getLastConfirmedUnderPlaceTicks();
            String exemptReason = getExemptionReason(movement, underPlaceTicks);
            verboseState(exemptReason == null ? "sample" : "exempt=" + exemptReason, movement);
        } finally {
            Profiler.stop("Motion E", profiler);
        }
    }

    private String getExemptionReason(MovementData movement, int underPlaceTicks) {
        if (exempt("cancelled", profile.shouldCancel())) return "cancelled";
        if (exempt("underBlock", movement.isUnderblock())) return "underBlock";
        if (exempt("onBoat", movement.isOnBoat())) return "onBoat";
        if (exempt("teleports", movement.getSinceTeleportTicks() <= 2 || profile.isExempt().isTeleports())) return "teleports";
        if (exempt("swimming", isSwimming())) return "swimming";
        if (exempt("riptiding", movement.getSinceRiptidingTicks() < 5)) return "riptiding";
        if (exempt("underPlace", underPlaceTicks < 5)) return "underPlace";
        if (exempt("nearBuggyBlock", movement.isNearBuggyBlock())) return "nearBuggyBlock";
        if (exempt("gliding", movement.isGlidingOrRecentlyGlided(30))) return "gliding";
        return null;
    }

    private void verboseState(String stage, MovementData movement) {
        long now = System.nanoTime();
        if (now - lastVerboseNanos < VERBOSE_INTERVAL_NANOS) return;
        lastVerboseNanos = now;

        String theme = MsgType.MAIN_THEME_COLOR.getMessage();
        StringBuilder info = new StringBuilder("* MotionE\n * stage ").append(MovementEngineUtil.theme(stage))
                .append("\n * engineMode ").append(MovementEngineUtil.theme(engineSampledMode))
                .append("\n * engineSamples ").append(MovementEngineUtil.theme(engineSampleCount + "/" + REQUIRED_SAMPLES));
        if (movement != null) {
            CustomLocation location = movement.getLocation();
            info.append("\n * location ").append(theme).append(String.format(java.util.Locale.US, "%.3f, %.3f, %.3f",
                    location.getX(), location.getY(), location.getZ()))
                    .append("\n * deltaY ").append(MovementEngineUtil.theme(movement.getDeltaY()))
                    .append("\n * deltaXZ ").append(MovementEngineUtil.theme(movement.getDeltaXZ()))
                    .append("\n * waterSurfaceCandidate ").append(MovementEngineUtil.theme(movement.isOnTopOfWater()))
                    .append("\n * insideWater ").append(MovementEngineUtil.theme(movement.isInsideWater()))
                    .append("\n * insideLiquid ").append(MovementEngineUtil.theme(movement.isInsideLiquid()))
                    .append("\n * bottomWater ").append(MovementEngineUtil.theme(movement.isBottomOfWater()))
                    .append("\n * customInAir ").append(MovementEngineUtil.theme(movement.isCustomInAir()))
                    .append("\n * serverGround ").append(MovementEngineUtil.theme(movement.isServerGround()))
                    .append("\n * clientGround ").append(MovementEngineUtil.theme(movement.isOnGround()))
                    .append("\n * underBlock ").append(MovementEngineUtil.theme(movement.isUnderblock()))
                    .append("\n * teleportTicks ").append(MovementEngineUtil.theme(movement.getSinceTeleportTicks()))
                    .append("\n * riptidingTicks ").append(MovementEngineUtil.theme(movement.getSinceRiptidingTicks()));

            CollisionUtils.NearbyBlocksResult nearby = movement.getNearbyBlocksResult();
            info.append("\n * exactGroundSupport ").append(MovementEngineUtil.theme(
                            nearby == null ? "unknown" : nearby.hasExactGroundSupport()))
                    .append("\n * landingGroundSupport ").append(MovementEngineUtil.theme(
                            nearby == null ? "unknown" : nearby.hasLandingGroundSupport()))
                    .append("\n * blockAbove ").append(MovementEngineUtil.theme(
                            nearby == null ? "unknown" : nearby.hasBlockAbove()));
        }
        verbose(getClass().getSimpleName(), engineSampleCount, REQUIRED_SAMPLES, info.toString());
    }

    private boolean isSwimming() {
        try {
            return Arrow.getInstance().getNmsManager().getNmsInstance().isSwimming(profile.getPlayer());
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void handleEngineFlag(MovementEngineClient.Flag flag) {
        JsonObject values = flag.getValues();
        if ("WALKING_ON_WATER".equals(flag.getRuleId()) && values.has("launches")) {
            String info = "mode " + MovementEngineUtil.value(values, "waterMode")
                    + "\nlaunches " + MovementEngineUtil.value(values, "launches")
                    + "\nlastDeltaY " + MovementEngineUtil.value(values, "lastDeltaY")
                    + "\ndeltaY " + MovementEngineUtil.value(values, "deltaY");
            profile.getCheckHolder().getMovementCheck().failFromMovementEngine(
                    flag.getTargetCheckId(), "Unsupported water jumps", info);
            return;
        }
        if (!"WALKING_ON_WATER".equals(flag.getRuleId())) return;
        String info = "mode " + MovementEngineUtil.value(values, "waterMode")
                + "\nwater " + MovementEngineUtil.value(values, "waterLocation")
                + "\nsamples " + MovementEngineUtil.number(values, "stationarySamples")
                + "/" + MovementEngineUtil.number(values, "sampleCount")
                + "\nairSamples " + MovementEngineUtil.number(values, "airborneSamples")
                + "/" + MovementEngineUtil.number(values, "sampleCount")
                + "\noffGroundSamples " + MovementEngineUtil.number(values, "offGroundSamples")
                + "/" + MovementEngineUtil.number(values, "sampleCount")
                + "\nunsupportedSamples " + MovementEngineUtil.number(values, "unsupportedSamples")
                + "/" + MovementEngineUtil.number(values, "sampleCount")
                + "\ndeltaY " + MovementEngineUtil.value(values, "deltaY")
                + "\ndeltaXZ " + MovementEngineUtil.value(values, "deltaXZ")
                + "\nserverGround " + MovementEngineUtil.value(values, "serverGround")
                + "\nclientGround " + MovementEngineUtil.value(values, "clientGround")
                + "\ninsideWater " + MovementEngineUtil.value(values, "immersed")
                + "\nbottomWater " + MovementEngineUtil.value(values, "floorSupported");
        profile.getCheckHolder().getMovementCheck().failFromMovementEngine(
                flag.getTargetCheckId(), "Walking On Water?", info);
    }

    private void updateEngineMetrics(JsonObject metrics) {
        if (metrics == null) return;
        engineSampleCount = (int) MovementEngineUtil.number(metrics, "sampleCount");
        engineSampledMode = MovementEngineUtil.string(metrics, "waterMode", "none");
    }
}
