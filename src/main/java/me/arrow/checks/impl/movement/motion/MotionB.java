package me.arrow.checks.impl.movement.motion;

import com.google.gson.JsonObject;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import me.arrow.core.check.CheckType;
import me.arrow.checks.types.Check;
import me.arrow.enums.MsgType;
import me.arrow.managers.profile.Profile;
import me.arrow.managers.profiler.Profiler;
import me.arrow.movement.engine.MovementEngineClient;
import me.arrow.movement.engine.MovementEngineUtil;
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.utils.custom.materials.MaterialType;
import me.arrow.utils.customutils.OtherUtility;

/** Supplies packet-derived inputs and local exemptions for the MotionB evaluator. */
public class MotionB extends Check {
    private volatile double engineBuffer2;
    private volatile double lastEngineLocationY;

    public MotionB(Profile profile) {
        super(profile, CheckType.MOTION, "B", "Checks for invalid deltaY movements");
    }

    @Override
    public void handle(PacketSendEvent event) {
    }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!OtherUtility.isFlying(event.getPacketType())) return;
        registerMovementCheck("MotionB", this::handleEngineFlag, this::updateDebugMetrics);
        long profiler = Profiler.start();
        try {
            MovementData movement = profile.getMovementData();
            if (isResetExempt(movement) || isSkipExempt()) return;

            double locationY = profile.getPlayer().getLocation().getY();
            double deltaY = movement.getDeltaY();
            boolean clientGround = movement.isOnGround();
            boolean serverGround = movement.isServerGround();
            double fallDistance = movement.getFallDistance();
            double locationDeltaY = locationY - lastEngineLocationY;
            if (deltaY != 0.0D) {
                verbose(getClass().getSimpleName(), engineBuffer2, 4,
                        MsgType.MAIN_THEME_COLOR.getMessage() + "* Verbose (2)"
                                + MsgType.SECOND_THEME_COLOR.getMessage() + "\n * deltaY "
                                + MsgType.MAIN_THEME_COLOR.getMessage() + deltaY
                                + MsgType.SECOND_THEME_COLOR.getMessage() + "\n * locationDeltaY (last engine state) "
                                + MsgType.MAIN_THEME_COLOR.getMessage() + locationDeltaY
                                + MsgType.SECOND_THEME_COLOR.getMessage() + "\n * ground "
                                + MsgType.MAIN_THEME_COLOR.getMessage() + clientGround
                                + MsgType.SECOND_THEME_COLOR.getMessage() + "\n * serverGround "
                                + MsgType.MAIN_THEME_COLOR.getMessage() + serverGround
                                + MsgType.SECOND_THEME_COLOR.getMessage() + "\n * fallDistance "
                                + MsgType.MAIN_THEME_COLOR.getMessage() + fallDistance);
            }

        } finally {
            Profiler.stop("Motion B", profiler);
        }
    }

    private boolean isResetExempt(MovementData movement) {
        return exempt("cancelled", profile.shouldCancel())
                || exempt("teleports", movement.getSinceTeleportTicks() <= 2 || profile.isExempt().isTeleports())
                || exempt("slimeBounce", profile.isBouncingOnSlime())
                || exempt("onSlime", movement.isOnSlime())
                || exempt("nearShulker", movement.isNearShulker())
                || exempt("nearShulkerBox", movement.isNearShulkerBox())
                || exempt("insideVehicle", profile.getPlayer().isInsideVehicle())
                || exempt("predictUpwards", movement.getSincePredictUpwardsTicks() < 10)
                || exempt("nearClimbable", movement.isNearClimbable())
                || exempt("underBlock", movement.isUnderblock())
                || exempt("nearBerries", movement.getNearbyBlocksResult() != null
                && movement.getNearbyBlocksResult().getBlockTypes().stream()
                .anyMatch(material -> MaterialType.isMaterial(material.name(), MaterialType.BERRIES)))
                || exempt("nearBed", movement.isNearBed())
                || exempt("gliding", movement.isGlidingOrRecentlyGlided(30))
                || exempt("nearWall", movement.isNearWall());
    }

    private boolean isSkipExempt() {
        int trans = profile.getConnectionData().getClientTickTrans();
        if (exempt("cancelledSolidPlacement", profile.getActionData().hasRecentCancelledSolidBlockPlacement(10 + trans * 4))) return true;
        if (exempt("underBreak", profile.getActionData().getLastConfirmedUnderBreakTicks() < 5 + trans * 2)) return true;
        return exempt("underPlace", profile.getActionData().getLastConfirmedUnderPlaceTicks() < 5 + trans * 2);
    }

    private void updateDebugMetrics(JsonObject metrics) {
        if (metrics == null) return;
        engineBuffer2 = MovementEngineUtil.number(metrics, "buffer2");
        lastEngineLocationY = MovementEngineUtil.number(metrics, "lastLocationY");
    }

    private void handleEngineFlag(MovementEngineClient.Flag flag) {
        com.google.gson.JsonObject values = flag.getValues();
        String title;
        switch (flag.getRuleId()) {
            case "IMPOSSIBLE_DELTA_Y": title = "Impossible deltaY"; break;
            case "INVALID_MOTION_Y_MOVEMENTS": title = "Invalid motionY movements"; break;
            case "ACCELERATING_UPWARDS_ON_GROUND": title = "Accelerating upwards while being on ground"; break;
            default: return;
        }
        String info = "deltaY " + MovementEngineUtil.value(values, "deltaY")
                + "\nlocationDeltaY " + MovementEngineUtil.value(values, "locationDeltaY")
                + "\nclientGround " + MovementEngineUtil.value(values, "clientGround")
                + "\nserverGround " + MovementEngineUtil.value(values, "serverGround")
                + "\nfallDistance " + MovementEngineUtil.value(values, "fallDistance");
        profile.getCheckHolder().getMovementCheck().failFromMovementEngine(flag.getTargetCheckId(), title, info);
    }
}
