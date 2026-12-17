package me.arrow.checks.impl.movement.illegalmove;

import com.google.gson.JsonObject;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import me.arrow.checks.impl.movement.speed.SpeedMath.SpeedUtilities;
import me.arrow.checks.types.Check;
import me.arrow.core.check.CheckType;
import me.arrow.core.check.annotation.Experimental;
import me.arrow.enums.MsgType;
import me.arrow.managers.profile.Profile;
import me.arrow.managers.profiler.Profiler;
import me.arrow.movement.engine.MovementEngineClient;
import me.arrow.movement.engine.MovementEngineUtil;
import me.arrow.playerdata.data.impl.ActionData;
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.utils.customutils.Math.MathUtil;
import me.arrow.utils.customutils.OtherUtility;

/** Supplies local speed utility values and exemptions to the IllegalMoveC evaluator. */
@Experimental
public class IllegalMoveC extends Check {
    private volatile double airLimit;
    private volatile double groundLimit;
    private volatile double frictionMultiplier = 1.0D;
    private volatile double airBuffer;
    private volatile double groundBuffer;

    public IllegalMoveC(Profile profile) {
        super(profile, CheckType.ILLEGALMOVE, "C", "Checks for correct non sprint motion");
    }

    @Override public void handle(PacketSendEvent event) { }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!OtherUtility.isFlying(event.getPacketType())) return;
        long profiler = Profiler.start();
        try {
            MovementData movement = profile.getMovementData();
            ActionData action = profile.getActionData();
            boolean isGround = movement.isOnGround();
            boolean isSprinting = action.isSprinting();
            verboseLocal(movement, isGround, isSprinting);
            registerMovementCheck("IllegalMoveC", this::handleEngineFlag, this::updateEngineMetrics);
        } finally {
            Profiler.stop("IllegalMove C", profiler);
        }
    }

    private void verboseLocal(MovementData movement, boolean isGround, boolean isSprinting) {
        double deltaXZWF = movement.getDeltaXZ() * movement.getFrictionFactor();
        double debugLimit = groundLimit;
        String mode = isGround ? "Ground" : "Air";
        String info = MsgType.MAIN_THEME_COLOR.getMessage() + "* Verbose (" + mode + ")"
                + "\n * predicted " + theme(deltaXZWF)
                + "\n * expected deltaXZ " + theme(debugLimit)
                + "\n * expected deltaXZ (No Friction) " + theme(debugLimit / Math.max(0.0001D, frictionMultiplier))
                + "\n * blockFriction " + theme(movement.getFrictionFactor())
                + "\n * frictionMultiplier " + theme(frictionMultiplier)
                + "\n * deltaY " + theme(movement.getDeltaY())
                + "\n * airTicks " + theme(movement.getCustomAirTicks())
                + "\n * isSprinting " + theme(isSprinting)
                + "\n * attributeValue " + theme(MathUtil.getAttributeSpeed(profile, isSprinting))
                + "\n * attributeBonus " + theme(isGround ? SpeedUtilities.getGroundAttributeBonus(profile) : SpeedUtilities.getAirAttributeBonus(profile))
                + "\n * potionBonus " + theme(isGround ? SpeedUtilities.getGroundPotionBonus(profile) : SpeedUtilities.getAirPotionBonus(profile))
                + "\n * comboBonus " + theme(isGround ? SpeedUtilities.getGroundAttributePotionBonus(profile) : SpeedUtilities.getAirAttributePotionBonus(profile))
                + "\n * serverGroundTicks " + theme(movement.getServerGroundTicks())
                + "\n * engineBuffer (last response) " + theme(isGround ? groundBuffer : airBuffer);
        verbose(getClass().getSimpleName(), deltaXZWF, debugLimit, info);
    }

    private void handleEngineFlag(MovementEngineClient.Flag flag) {
        JsonObject values = flag.getValues();
        boolean ground;
        if ("INCORRECT_SPRINT_GROUND".equals(flag.getRuleId())) ground = true;
        else if ("INCORRECT_SPRINT_AIR".equals(flag.getRuleId())) ground = false;
        else return;
        String title = ground ? "Incorrect sprint (ground)" : "Incorrect sprint (air)";
        String prefix = "deltaXZ " + MovementEngineUtil.value(values, "deltaXZ")
                + "\nexpected deltaXZ " + MovementEngineUtil.value(values, "expectedDeltaXZ")
                + "\nblockFriction " + MovementEngineUtil.value(values, "blockFriction");
        String info = prefix + (ground
                ? "\nattributeBonus " + MovementEngineUtil.value(values, "groundAttributeBonus")
                    + "\npotionBonus " + MovementEngineUtil.value(values, "groundPotionBonus")
                    + "\ncomboBonus " + MovementEngineUtil.value(values, "groundComboBonus")
                : "\nattributeBonus " + MovementEngineUtil.value(values, "airAttributeBonus")
                    + "\npotionBonus " + MovementEngineUtil.value(values, "airPotionBonus")
                    + "\ncomboBonus " + MovementEngineUtil.value(values, "airComboBonus"));
        profile.getCheckHolder().getMovementCheck().failFromMovementEngine("IllegalMoveC", title, info);
    }

    private void updateEngineMetrics(JsonObject metrics) {
        if (metrics == null) return;
        if (metrics.has("exemptReason")) {
            me.arrow.utils.ChatUtils.debugExempt(metrics.get("exemptReason").getAsString(), "IllegalMoveC");
        }
        if (metrics.has("airLimit")) airLimit = MovementEngineUtil.number(metrics, "airLimit");
        if (metrics.has("groundLimit")) groundLimit = MovementEngineUtil.number(metrics, "groundLimit");
        if (metrics.has("frictionMultiplier")) frictionMultiplier = MovementEngineUtil.number(metrics, "frictionMultiplier");
        if (metrics.has("airBuffer")) airBuffer = MovementEngineUtil.number(metrics, "airBuffer");
        if (metrics.has("groundBuffer")) groundBuffer = MovementEngineUtil.number(metrics, "groundBuffer");
    }

    private static String theme(Object value) { return MsgType.MAIN_THEME_COLOR.getMessage() + value; }
}
