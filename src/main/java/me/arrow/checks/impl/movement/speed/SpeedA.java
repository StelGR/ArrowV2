package me.arrow.checks.impl.movement.speed;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.google.gson.JsonObject;
import me.arrow.checks.types.Check;
import me.arrow.core.check.CheckType;
import me.arrow.enums.MsgType;
import me.arrow.managers.profile.Profile;
import me.arrow.managers.profiler.Profiler;
import me.arrow.movement.engine.MovementEngineClient;
import me.arrow.movement.engine.MovementEngineUtil;
import me.arrow.utils.ChatUtils;
import me.arrow.utils.customutils.OtherUtility;

/** Local packet inputs and exemptions for server evaluated SpeedA rules. */
public class SpeedA extends Check {
    public SpeedA(Profile profile) {
        super(profile, CheckType.SPEED, "A", "Checks if the player is following vanilla speed");
    }

    @Override public void handle(PacketSendEvent event) { }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!OtherUtility.isFlying(event.getPacketType())) return;
        long profiler = Profiler.start();
        try {
            registerMovementCheck("SpeedA", this::handleEngineFlag, this::verboseFromEngine);
        } finally {
            Profiler.stop("Speed A", profiler);
        }
    }
    private void handleEngineFlag(MovementEngineClient.Flag flag) {
        if (!"SPEED_LIMIT".equals(flag.getRuleId())) return;
        JsonObject values = flag.getValues();
        boolean ground = "ground".equals(MovementEngineUtil.string(values, "branch", "air"));
        String theme = MsgType.MAIN_THEME_COLOR.getMessage();
        String info;
        if (ground) {
            info = "deltaXZ " + theme + MovementEngineUtil.value(values, "deltaXZ")
                    + "\nexpected deltaXZ " + theme + MovementEngineUtil.value(values, "expectedSpeed")
                    + "\nblock friction " + theme + MovementEngineUtil.value(values, "blockFriction")
                    + "\npredictedWater " + theme + MovementEngineUtil.value(values, "expectedWaterDeltaXZ") + " | " + MovementEngineUtil.value(values, "waterMomentumBonus")
                    + "\nstrafe sector " + theme + MovementEngineUtil.value(values, "inputDirectionSector")
                    + "\nisSprinting " + theme + MovementEngineUtil.value(values, "isSprinting")
                    + "\nserverGroundTicks " + theme + MovementEngineUtil.value(values, "serverGroundTicks");
        } else {
            info = "deltaXZ " + theme + MovementEngineUtil.value(values, "deltaXZ")
                    + "\nexpected deltaXZ " + theme + MovementEngineUtil.value(values, "expectedSpeed")
                    + "\ndeltaY " + theme + MovementEngineUtil.value(values, "deltaY")
                    + "\ndifference " + theme + MovementEngineUtil.value(values, "difference")
                    + "\npostElytraCarry " + theme + MovementEngineUtil.value(values, "postElytraCarryX") + " | " + MovementEngineUtil.value(values, "postElytraCarryZ")
                    + "\npostElytraAllowance " + theme + MovementEngineUtil.value(values, "postElytraSpeedAllowance")
                    + "\npredictedWater " + theme + MovementEngineUtil.value(values, "expectedWaterDeltaXZ") + " | " + MovementEngineUtil.value(values, "waterMomentumBonus")
                    + "\nclientAirTicks " + theme + MovementEngineUtil.value(values, "clientAirTicks")
                    + "\nserverAirTicks " + theme + MovementEngineUtil.value(values, "serverAirTicks")
                    + "\nupwardsTicks " + theme + MovementEngineUtil.value(values, "sincePredictUpwardsTicks")
                    + "\ndownwardsTicks " + theme + MovementEngineUtil.value(values, "sincePredictDownwardsTicks")
                    + "\nPUT " + theme + MovementEngineUtil.value(values, "sincePredictUpwardsTicksWithoutMaterial")
                    + "\nPDT " + theme + MovementEngineUtil.value(values, "sincePredictDownwardsTicksWithoutMaterial")
                    + "\nisSprinting " + theme + MovementEngineUtil.value(values, "isSprinting");
        }
        profile.getCheckHolder().getMovementCheck().failFromMovementEngine(flag.getTargetCheckId(),
                "Speed limit exceeded (" + (ground ? "Ground" : "Air") + ")", info);
    }

    private void verboseFromEngine(JsonObject metrics) {
        if (metrics != null && metrics.has("exemptReason")) {
            ChatUtils.debugExempt(MovementEngineUtil.string(metrics, "exemptReason", "unknown"), getClass().getSimpleName());
            return;
        }
        if (metrics == null || !metrics.has("deltaXZ") || MovementEngineUtil.number(metrics, "deltaXZ") == 0.0D) return;
        String main = MsgType.MAIN_THEME_COLOR.getMessage();
        String second = MsgType.SECOND_THEME_COLOR.getMessage();
        String[] fields = {"deltaXZ", "expectedSpeed", "blockFriction", "movementSpeedAttribute", "movementSpeedMin",
                "movementSpeedScale", "deltaY", "reelingIn", "predictedDifference", "isSprinting", "sincePredictUpwardsTicks", "sincePredictUpwardsTicksWithoutMaterial",
                "sincePredictDownwardsTicks", "sincePredictDownwardsTicksWithoutMaterial", "nearStepMaterial", "groundAttributeBonus", "groundPotionBonus", "groundComboBonus",
                "serverGroundTicks", "clientGround", "serverGround", "speedLevel", "movingSlimeTicks", "movingIceTicks",
                "underBlockMoveTime", "movingHoneyTicks", "airAttributeBonus", "airPotionBonus", "airComboBonus", "totalHorizontalVelocity",
                "velocityV", "clientAirTicks", "serverAirTicks", "maxJumpHeight", "teleportsExempt", "postElytraCarryX", "postElytraCarryY",
                "postElytraCarryZ", "dolphinGraceBoost", "airLimitDebug", "difference"};
        StringBuilder info = new StringBuilder(main).append("* Verbose (").append(MovementEngineUtil.bool(metrics, "clientGround") ? "Ground" : "Air").append(')');
        for (String field : fields) info.append("\n * ").append(second).append(field).append(' ').append(main).append(MovementEngineUtil.value(metrics, field));
        verbose(getClass().getSimpleName(), MovementEngineUtil.number(metrics, "deltaXZ"),
                MovementEngineUtil.number(metrics, "expectedSpeed"), info.toString());
    }
}
