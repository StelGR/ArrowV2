package me.arrow.checks.impl.movement.speed;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import me.arrow.core.check.annotation.Experimental;
import me.arrow.core.check.CheckType;
import me.arrow.checks.types.Check;
import me.arrow.managers.profile.Profile;
import me.arrow.movement.engine.MovementEngineUtil;
import me.arrow.playerdata.data.impl.ActionData;
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.playerdata.data.impl.PredictionData;
import me.arrow.utils.customutils.OtherUtility;

@Experimental
public class NoSlowdown extends Check {

    public NoSlowdown(Profile profile) {
        super(profile, CheckType.NOSLOWDOWN, "A", "Checks for sprinting while hunger prevents it.");
    }

    @Override
    public void handle(PacketSendEvent event) {

    }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!OtherUtility.isFlying(event.getPacketType())) return;

        MovementData movementData = profile.getMovementData();
        ActionData actionData = profile.getActionData();
        PredictionData predictionData = profile.getPredictionData();
        verbose(this.getClass().getSimpleName(), movementData.getDeltaXZ(), movementData.getDeltaY(), " * Verbose\n * deltaXZ " + movementData.getDeltaXZ()
                + "\n * sprinting " + actionData.isSprinting()
                + "\n * lastSprinting " + actionData.isLastSprinting()
                + "\n * lastLastSprinting " + actionData.isLastLastSprinting()
                + "\n * isGround " + movementData.isOnGround()
                + "\n * isUseItem " + predictionData.isUseItem()
                + "\n * isUseSword " + predictionData.isUseSword()
                + "\n * isUseShield " + predictionData.isUseShield()
                + "\n * honeyTicks " + movementData.getMovingOnHoneyTicks()
                + "\n * soulTicks " + movementData.getMovingOnSoulTicks()
                + "\n * slimeTicks " + movementData.getMovingOnSlimeTicks());

        registerMovementCheck("NoSlowdown", flag -> {
            if (!"SPRINTING_WHILE_HUNGRY".equals(flag.getRuleId())) return;
            failFromMovementEngine("NoSlowdown", "Sprinting while hungry", "(No Debug Information)");
        }, metrics -> {
            if (metrics != null && metrics.has("exemptReason")) {
                me.arrow.utils.ChatUtils.debugExempt(MovementEngineUtil.string(metrics, "exemptReason", "unknown"), getClass().getSimpleName());
            }
        });
    }
}
