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
import me.arrow.utils.customutils.OtherUtility;

// i think i don't need to explain this, very simple check

public class MotionD extends Check {

    public MotionD(Profile profile) {
        super(profile, CheckType.MOTION, "D", "Checks for invalid vertical motion");
    }

    private volatile double engineBuffer;

    @Override
    public void handle(PacketSendEvent event) {

    }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (OtherUtility.isFlying(event.getPacketType())) {
            registerMovementCheck("MotionD", this::handleEngineFlag, this::updateEngineMetrics);
            long profiler = Profiler.start();

            try {

                MovementData movementData = profile.getMovementData();

                double deltaY = movementData.getDeltaY();
                double lastDeltaY = movementData.getLastDeltaY();

                if (isExempt(movementData)) return;

                if (deltaY != 0)
                    verbose(this.getClass().getSimpleName(), engineBuffer, 3, MsgType.MAIN_THEME_COLOR.getMessage() + "* Verbose\n * deltaY " + MsgType.MAIN_THEME_COLOR.getMessage() + deltaY
                            + "\n * lastDeltaY " + MsgType.MAIN_THEME_COLOR.getMessage() + lastDeltaY
                            + "\n * underBlock " + MsgType.MAIN_THEME_COLOR.getMessage() + movementData.isUnderblock()
                            + "\n * engineBuffer (last response) " + MsgType.MAIN_THEME_COLOR.getMessage() + engineBuffer);


            } finally {
                Profiler.stop("Motion D", profiler);
            }
        }
    }

    public boolean isExempt(MovementData movementData) {
        if (exempt("cancelled", profile.shouldCancel())) { return true; }
        if (exempt("slimeBounce", profile.isBouncingOnSlime())) { return true; }
        if (exempt("onSlime", movementData.isOnSlime())) { return true; }
        if (exempt("movingUnderBlock", movementData.getMovingUnderblockTicks() > 0)) { return true; }
        if (exempt("teleports", movementData.getSinceTeleportTicks() <= 2 || profile.isExempt().isTeleports())) { return true; }
        if (exempt("underBlock", movementData.isUnderblock())) { return true; }
        if (exempt("nearBed", movementData.isNearBed())) { return true; }
        if (exempt("onBoat", movementData.isOnBoat())) { return true; }
        if (exempt("nearWebs", movementData.isNearWebs())) { return true; }
        //if (exempt("nearBoat", movementData.isNearBoat())) return;
        if (exempt("nearWater", movementData.isNearWater())) { return true; }
        if (exempt("nearLava", movementData.isNearLava())) { return true; }
        if (exempt("nearClimbable", movementData.isNearClimbable())) { return true; }
        if (exempt("gliding", movementData.isGlidingOrRecentlyGlided(30))) { return true; }
        if (exempt("cancelledSolidPlacement", profile.getActionData().hasRecentCancelledSolidBlockPlacement(12 + (profile.getConnectionData().getClientTickTrans() * 2)))) { return true; }
        if (exempt("recentVelocity", profile.getVelocityData().isTakingVelocity() && profile.getVelocityData().getVelocityTicks() < 10)) { return true; }
        if (exempt("insideVehicle", profile.getPlayer().isInsideVehicle())) { return true; }

        if (exempt("predictUpwards", movementData.getSincePredictUpwardsTicks() < 10)) {
            return true;
        }
        return false;
    }

    private void handleEngineFlag(MovementEngineClient.Flag flag) {
        if (!"IMPOSSIBLE_VERTICAL_MOTION".equals(flag.getRuleId())) return;
        JsonObject values = flag.getValues();
        profile.getCheckHolder().getMovementCheck().failFromMovementEngine(
                flag.getTargetCheckId(), "Impossible Vertical Motion",
                "deltaY " + MovementEngineUtil.value(values, "deltaY")
                        + "\nlastDeltaY " + MovementEngineUtil.value(values, "lastDeltaY")
                        + "\nunderBlock " + MovementEngineUtil.value(values, "underBlock"));
    }

    private void updateEngineMetrics(JsonObject metrics) {
        engineBuffer = metrics.has("buffer") ? metrics.get("buffer").getAsDouble() : engineBuffer;
    }


}
