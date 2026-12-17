package me.arrow.checks.impl.movement.fly;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import me.arrow.core.check.CheckType;
import me.arrow.checks.impl.movement.speed.SpeedMath.SpeedUtilities;
import me.arrow.checks.types.Check;
import me.arrow.enums.MsgType;
import me.arrow.managers.profile.Profile;
import me.arrow.managers.profiler.Profiler;
import me.arrow.movement.engine.MovementEngineUtil;
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.playerdata.data.impl.PotionData;
import me.arrow.utils.ChatUtils;
import me.arrow.utils.custom.PotionType;
import me.arrow.utils.customutils.OtherUtility;


// my completely custom air time check, i don't know if anyone else already does this, but i came up with the idea
// by my self, to have an air time check, because.. yk. it makes sense?
// it does not use client air ticks, although they are in the code in here, cus they work differently
// but i do plan in the future to start using them as well in cases where you can completely bypass the air tick limit
// from the server side, but so far that hasn't been an issue

public class FlyA extends Check {

    public FlyA(Profile profile) {
        super(profile, CheckType.FLY, "A", "Checks whether a player stays airborne longer than the world allows.");
    }

    @Override
    public void handle(PacketSendEvent event) {

    }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (OtherUtility.isFlying(event.getPacketType())) {

            long profiler = Profiler.start();

            try {

                MovementData movementData = profile.getMovementData();
                PotionData potionData = profile.getPotionData();


                int serverAirTicks = movementData.getCustomAirTicks();
                int clientAirTicks = movementData.getClientAirTicks();
                int clientTickTrans = profile.getConnectionData().getClientTickTrans();
                int sinceNearPistonTicks = movementData.getSinceNearPistonTicks();
                int sinceNearSlimeTicks = movementData.getSinceNearSlimeTicks();

                double velocitySustainV = profile.getVelocityData().getTotalVerticalVelocitySustain();
                double velocityStackedV = profile.getVelocityData().getStackedVerticalVelocity();
                double velocityTotalV = profile.getVelocityData().getTotalVerticalVelocity();
                double velocityTotalH = profile.getVelocityData().getTotalHorizontalVelocity();
                double deltaY = movementData.getDeltaY();
                double lastDeltaY = movementData.getLastDeltaY();
                double fallDistance = profile.getPlayer().getFallDistance();
                double deltaXZ = movementData.getDeltaXZ();

                boolean underblock = movementData.isUnderblock();
                boolean inAir = movementData.isCustomInAir();
                boolean isNearFence = movementData.isNearFence();
                boolean serverGround = movementData.isServerGround();
                boolean clientGround = movementData.isOnGround();
                boolean serverYGround = movementData.isServerYGround();
                boolean serverPositionYGround = movementData.isPositionYGround();
                double velocityHorizontalSustain = profile.getVelocityData().getTotalHorizontalVelocitySustain();
                double jumpAmplifierMath = 0.42 + ((potionData.getJumpAmplifier() + 1) * 0.1);
                boolean selfBowNoPunch = profile.getDamageData().isSelfBowNoPunch(serverAirTicks + 10 + (clientTickTrans * 2));
                boolean hasJumpBoost = SpeedUtilities.getJumpBoostPotionLevel(profile) > 0;
                boolean recentlyPlaced = profile.getActionData().getLastConfirmedUnderPlaceTicks() < 5 + (clientTickTrans * 2);

                double jumpLevel = hasJumpBoost
                        ? potionData.getPotionEffectLevel(PotionType.JUMP_BOOST)
                        + (4 + (potionData.getJumpAmplifier()))
                        : 0;

                double velocityMagnitude = Math.max(
                        Math.max(velocitySustainV, velocityStackedV), velocityTotalV) + velocityTotalH;
                double extraTicksVelocity = selfBowNoPunch ? 3
                        : velocityMagnitude <= 0.01 ? 0 : 4 + (32 * (velocityMagnitude - 0.01));
                boolean pistonFixApplied = sinceNearSlimeTicks <= 40 && sinceNearPistonTicks <= 40;
                double verboseAirTickLimit = getVerboseAirTickLimit(hasJumpBoost, recentlyPlaced,
                        clientTickTrans, jumpLevel, deltaXZ, extraTicksVelocity, isNearFence,
                        selfBowNoPunch, pistonFixApplied);
                double verboseClientAirTickLimit = 4 + jumpLevel;

                if (pistonFixApplied) ChatUtils.debugExempt("pistonFix", "FlyA");
                if (wantsVerbose()) {
                    String verboseData = MsgType.MAIN_THEME_COLOR.getMessage() + "* Verbose"
                            + "\n * serverGround " + MovementEngineUtil.theme(serverGround)
                            + "\n * clientGround " + MovementEngineUtil.theme(clientGround)
                            + "\n * serverYGround " + MovementEngineUtil.theme(serverYGround)
                            + "\n * serverPositionYGround " + MovementEngineUtil.theme(serverPositionYGround)
                            + "\n * inAir " + MovementEngineUtil.theme(inAir)
                            + "\n * serverAirTicks " + MovementEngineUtil.theme(serverAirTicks)
                            + "\n * clientAirTicks " + MovementEngineUtil.theme(clientAirTicks)
                            + "\n * deltaY " + MovementEngineUtil.theme(deltaY)
                            + "\n * fallDistance " + MovementEngineUtil.theme(fallDistance)
                            + "\n * underBlock " + MovementEngineUtil.theme(underblock)
                            + "\n * sAirTickLimit " + MovementEngineUtil.theme(verboseAirTickLimit)
                            + "\n * cAirTickLimit " + MovementEngineUtil.theme(verboseClientAirTickLimit)
                            + "\n * extraTicksVel " + MovementEngineUtil.theme(extraTicksVelocity)
                            + "\n * selfBowNoPunch " + MovementEngineUtil.theme(selfBowNoPunch)
                            + "\n * sinceNearSlimeTicks " + MovementEngineUtil.theme(sinceNearSlimeTicks)
                            + "\n * velMag " + MovementEngineUtil.theme(velocityMagnitude)
                            + "\n * velocityH " + MovementEngineUtil.theme(velocityTotalH)
                            + "\n * velocityV " + MovementEngineUtil.theme(velocityTotalV)
                            + "\n * velocityH Sustain " + MovementEngineUtil.theme(velocityHorizontalSustain)
                            + "\n * velocityV Sustain " + MovementEngineUtil.theme(velocitySustainV)
                            + "\n * jumpAmplifierMath " + MovementEngineUtil.theme(jumpAmplifierMath);
                    verbose("FlyA", serverAirTicks, verboseAirTickLimit, verboseData);
                }

                registerMovementCheck("FlyA", flag -> {
                    double airTickLimit = flag.getNumber("airTickLimit", 0.0);
                    String title;
                    String info;
                    if ("NOT_FALLING_1".equals(flag.getRuleId())) {
                        title = "Not falling (1)";
                        info = "serverGround " + MovementEngineUtil.theme(true)
                                + "\nclientGround " + MovementEngineUtil.theme(true)
                                + "\ninAir " + MovementEngineUtil.theme(true)
                                + "\ndeltaY " + MovementEngineUtil.theme(deltaY)
                                + "\nlastDeltaY " + MovementEngineUtil.theme(lastDeltaY)
                                + "\ndeviation " + MovementEngineUtil.theme(flag.getNumber("metric", 0.0));
                    } else if ("NOT_FALLING_2".equals(flag.getRuleId())) {
                        title = "Not falling (2)";
                        info = "serverGround " + MovementEngineUtil.theme(false)
                                + "\nclientGround " + MovementEngineUtil.theme(false)
                                + "\ninAir " + MovementEngineUtil.theme(true)
                                + "\ndeltaY " + MovementEngineUtil.theme(deltaY)
                                + "\nlastDeltaY " + MovementEngineUtil.theme(lastDeltaY)
                                + "\naverage " + MovementEngineUtil.theme(flag.getNumber("metric", 0.0));
                    } else if ("IMPROBABLE_AIR_TIME".equals(flag.getRuleId())) {
                        title = "MotionC".equals(flag.getTargetCheckId())
                                ? "Improbable air time near a wall (" + serverAirTicks + "/" + airTickLimit + ")"
                                : "Improbable air time (" + serverAirTicks + "/" + airTickLimit + ")";
                        info = "serverGround " + MovementEngineUtil.theme(serverGround)
                                + "\nclientGround " + MovementEngineUtil.theme(clientGround)
                                + "\ninAir " + MovementEngineUtil.theme(true)
                                + "\nserverAirTicks " + MovementEngineUtil.theme(serverAirTicks)
                                + "\nclientAirTicks " + MovementEngineUtil.theme(clientAirTicks)
                                + "\nairTickLimit " + MovementEngineUtil.theme(airTickLimit)
                                + " / " + MovementEngineUtil.theme(4 + jumpLevel)
                                + "\ndeltaY " + MovementEngineUtil.theme(deltaY)
                                + "\nfallDistance " + MovementEngineUtil.theme(fallDistance)
                                + "\nunderBlock " + MovementEngineUtil.theme(underblock);
                    } else return;
                    profile.getCheckHolder().getMovementCheck().failFromMovementEngine(
                            flag.getTargetCheckId(), title, info);
                }, metrics -> {
                    if (metrics.has("exemptReason")) ChatUtils.debugExempt(
                            metrics.get("exemptReason").getAsString(), getClass().getSimpleName());
                });
            } finally {
                Profiler.stop("Fly A", profiler);
            }
        }
    }

    /** Mirrors evaluator metrics for verbose display only; evaluator flags remain authoritative. */
    private double getVerboseAirTickLimit(boolean hasJumpBoost, boolean recentlyPlaced,
                                          int clientTickTrans, double jumpLevel, double deltaXZ,
                                          double extraTicksVelocity, boolean isNearFence,
                                          boolean selfBowNoPunch, boolean pistonFixApplied) {
        double limit;
        if (hasJumpBoost) {
            limit = recentlyPlaced ? 20 + clientTickTrans + jumpLevel : 11 + jumpLevel;
        } else {
            limit = recentlyPlaced ? 20 + clientTickTrans : 11;
        }

        if (deltaXZ != 0) limit += recentlyPlaced ? 8 + clientTickTrans : 2;
        limit += selfBowNoPunch ? extraTicksVelocity : Math.ceil(extraTicksVelocity);
        if (isNearFence) limit += 4;
        if (pistonFixApplied) limit += 16;
        return Math.max(limit, 11);
    }

    private boolean wantsVerbose() {
        if (!profile.isVerbose()) return false;
        String selection = profile.getVerbosingClass();
        return selection != null && (selection.equalsIgnoreCase("All")
                || selection.equalsIgnoreCase("FlyA"));
    }

}
