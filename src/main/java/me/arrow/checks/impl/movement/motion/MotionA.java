package me.arrow.checks.impl.movement.motion;

import com.google.gson.JsonObject;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import me.arrow.core.check.CheckType;
import me.arrow.checks.types.Check;
import me.arrow.enums.MsgType;
import me.arrow.managers.profile.Profile;
import me.arrow.managers.profiler.Profiler;
import me.arrow.movement.engine.MovementEngineUtil;
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.utils.MoveUtils;
import me.arrow.utils.custom.materials.MaterialType;
import me.arrow.utils.customutils.OtherUtility;

// this is a fairly simple jump height check, for jumping lower or higher than normal, it is easy to bypass though so
// it's only for terrible cheats, like high jump

public class MotionA extends Check {
    public MotionA(Profile profile) {
        super(profile, CheckType.MOTION, "A", "Checks for invalid jump height");
    }

    private volatile double engineBuffer;

    @Override
    public void handle(PacketSendEvent event) {

    }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (OtherUtility.isFlying(event.getPacketType())) {

            registerMovementCheck("MotionA", this::handleEngineFlag, metrics -> engineBuffer = metrics.has("buffer")
                    ? metrics.get("buffer").getAsDouble() : engineBuffer);
            long profiler = Profiler.start();

            try {

                MovementData movementData = profile.getMovementData();

                double deltaY = movementData.getDeltaY();

                boolean isGround = movementData.isOnGround(),
                        lastGround = movementData.isLastOnGround();
                boolean serverGround = movementData.isServerGround(), positionGround = movementData.isPositionYGround();
                boolean lastServerGround = movementData.isLastServerGround(), lastPositionGround = movementData.isLastPositionYGround();

                double motion = MoveUtils.getJumpMotion(profile);

                double maxJumpHeight = movementData.isOnHoney() ? motion * 0.5F : motion;

                String data = MsgType.MAIN_THEME_COLOR.getMessage() + "* Verbose\n * deltaY " + MsgType.MAIN_THEME_COLOR.getMessage() + deltaY
                        + "\n * maxJumpHeight " + MsgType.MAIN_THEME_COLOR.getMessage() + maxJumpHeight
                        + "\n * clientGround " + MsgType.MAIN_THEME_COLOR.getMessage() + isGround
                        + "\n * lastClientGround " + MsgType.MAIN_THEME_COLOR.getMessage() + lastGround
                        + "\n * serverGround " + MsgType.MAIN_THEME_COLOR.getMessage() + serverGround
                        + "\n * lastServerGround " + MsgType.MAIN_THEME_COLOR.getMessage() + lastServerGround
                        + "\n * positionGround " + MsgType.MAIN_THEME_COLOR.getMessage() + positionGround
                        + "\n * lastPositionGround " + MsgType.MAIN_THEME_COLOR.getMessage() + lastPositionGround
                        + "\n * underblock (M) " + MsgType.MAIN_THEME_COLOR.getMessage() + movementData.isUnderblock();

                if (deltaY != 0) verbose(this.getClass().getSimpleName(), deltaY, maxJumpHeight, data);

                if (isExempt(movementData)) return;

                if (deltaY != 0) verbose(this.getClass().getSimpleName(), engineBuffer, 2, data);
            } finally {
                Profiler.stop("Motion A", profiler);
            }
        }
    }

    private void handleEngineFlag(me.arrow.movement.engine.MovementEngineClient.Flag flag) {
        if (!"JUMPING_HIGHER_THAN_EXPECTED".equals(flag.getRuleId())
                && !"JUMPING_LOWER_THAN_EXPECTED".equals(flag.getRuleId())) return;
        JsonObject values = flag.getValues();
        String title = "JUMPING_HIGHER_THAN_EXPECTED".equals(flag.getRuleId())
                ? "Jumping Higher Than Expected" : "Jumping Lower Than Expected";
        String info = "deltaY " + MovementEngineUtil.value(values, "deltaY")
                + "\nmaxJumpHeight " + MovementEngineUtil.value(values, "maxJumpHeight")
                + "\nmotion " + MovementEngineUtil.value(values, "motion")
                + "\ntravelerBoots " + MovementEngineUtil.value(values, "travelerBoots")
                + "\nclientGround " + MovementEngineUtil.value(values, "clientGround")
                + "\nlastClientGround " + MovementEngineUtil.value(values, "lastClientGround")
                + "\nunderblock (M) " + MovementEngineUtil.value(values, "underBlock");
        profile.getCheckHolder().getMovementCheck().failFromMovementEngine(flag.getTargetCheckId(), title, info);
    }

    public boolean isExempt(MovementData movementData) {
        if (exempt("nearBoat", profile.getMovementData().isNearBoat())
                && (movementData.getDeltaY() > 0 || movementData.getLastDeltaY() > 0)
                && (movementData.getDeltaY() < 0.7 && movementData.getLastDeltaY() < 0.7)) {
            return true;
        }
        if (exempt("cancelledSolidPlacement", profile.getActionData().hasRecentCancelledSolidBlockPlacement(12 + (profile.getConnectionData().getClientTickTrans() * 2)))) {
            return true;
        }

        if (exempt("underGhostBlock", profile.getBlockProcessor().isUnderGhostBlock())) return true;

        int ghostLiquidWebTicks = Math.min(
                profile.getBlockProcessor().getLastGhostLiquidWebTick(),
                profile.getBlockProcessor().getLastPendingPhysicsPlaceTick()
        );

        if (exempt("ghostPhysics", ghostLiquidWebTicks < 10 + (profile.getConnectionData().getClientTickTrans() * 4))) return true;

        if (exempt("cancelled", profile.shouldCancel())) return true;
        if (exempt("teleports", movementData.getSinceTeleportTicks() <= 2 || profile.isExempt().isTeleports())) return true;
        if (exempt("notRespawned", !profile.isExempt().isRespawned())) return true;
        if (exempt("underPlace", profile.getActionData().hasRecentConfirmedUnderPlace(6 + (profile.getConnectionData().getClientTickTrans() * 2)))) return true;
        if (exempt("slimeBounce", profile.isBouncingOnSlime())) return true;
        if (exempt("insideVehicle", profile.getPlayer().isInsideVehicle() || profile.getVehicleData().getSinceVehicleTicks() <= 4)) return true;
        if (exempt("nearWater", movementData.isNearWater())) return true;
        if (exempt("nearLava", movementData.isNearLava())) return true;
        if (exempt("nearWebs", movementData.isNearWebs())) return true;
        if (exempt("nearWall", movementData.isNearWall())) return true;
        if (exempt("nearBuggyBlock", movementData.isNearBuggyBlock())) return true;
        if (exempt("nearBed", movementData.isNearBed())) return true;
        if (exempt("nearShulker", movementData.isNearShulker())) return true;
        if (exempt("nearShulkerBox", movementData.isNearShulkerBox())) return true;
        if (exempt("nearShelfMushroom", movementData.isNearShelfMushroom())) return true;
        if (exempt("underBlock", movementData.isUnderblock())) return true;
        if (exempt("movingUnderBlock", movementData.getMovingUnderblockTicks() > 0)) return true;
        if (exempt("onSlime", movementData.isOnSlime())) return true;
        if (exempt("nearBerries", movementData.getNearbyBlocksResult() != null
                && movementData.getNearbyBlocksResult().getBlockTypes().stream().anyMatch(material -> MaterialType.isMaterial(material.name(), MaterialType.BERRIES)))) return true;
        if (exempt("riptiding", profile.getMovementData().getSinceRiptidingTicks() < 20)) return true;
        if (exempt("velocity", profile.getVelocityData().isTakingVelocity())) return true;
        if (exempt("reelingIn", profile.getExempt().isReelingIn())) return true;
        if (exempt("predictUpwards", movementData.getSincePredictUpwardsTicks() < 10)) return true;
        if (exempt("predictDownwards", movementData.getSincePredictDownwardsTicks() < 10)) return true;
        if (exempt("verticalMomentum", movementData.elytraVerticalMomentum() > 0)) return true;
        if (exempt("gliding", profile.getMovementData().isGlidingOrRecentlyGlided(30))) return true;

        double expected = 0.40444491418477924D;

        int trans = profile.getConnectionData().getClientTickTrans();

        if (profile.getVersion().isOlderThanOrEquals(ClientVersion.V_1_8)
                && !movementData.isOnGround()
                && Math.abs(movementData.getDeltaY() - expected) < 1E-6
                && profile.getActionData().hasRecentTowerBlockPlace(20 + (trans * 2), 2 + trans)) {
            return true; // vanilla 1.8 tower/building up first tick
        }


        //temporary fix for pistons slime blocks.
        if (exempt("slimePiston", movementData.getSinceNearSlimeTicks() <= (20 + (profile.getConnectionData().getClientTickTrans() * 2))
                && movementData.getDeltaY() > MoveUtils.getJumpMotion(profile)
                && movementData.getSinceNearPistonTicks() <= (20 + (profile.getConnectionData().getClientTickTrans() * 2)))) return true;

        if (exempt("predictUpwards", movementData.getSincePredictUpwardsTicks() < 20 + (profile.getConnectionData().getClientTickTrans() * 2))) return true;
        if (exempt("predictDownwards", movementData.getSincePredictDownwardsTicks() < 20 + (profile.getConnectionData().getClientTickTrans() * 2))) return true;
        if (exempt("predictUpwardsWithoutMaterial", movementData.getSincePredictUpwardsTicksWithoutMaterial() < 10 + (profile.getConnectionData().getClientTickTrans() * 2))) return true;

        return false;
    }
}
