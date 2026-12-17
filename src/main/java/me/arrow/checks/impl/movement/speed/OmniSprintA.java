package me.arrow.checks.impl.movement.speed;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.google.gson.JsonObject;
import me.arrow.checks.types.Check;
import me.arrow.core.check.CheckType;
import me.arrow.core.check.annotation.Experimental;
import me.arrow.enums.MsgType;
import me.arrow.managers.profile.Profile;
import me.arrow.managers.profiler.Profiler;
import me.arrow.movement.engine.MovementEngineClient;
import me.arrow.movement.engine.MovementEngineUtil;
import me.arrow.utils.ChatUtils;
import me.arrow.utils.custom.desync.DesyncType;
import me.arrow.utils.customutils.OtherUtility;

import java.util.Locale;

/** Local packet inputs and actions for the server evaluated OmniSprintA rules. */
@Experimental
public class OmniSprintA extends Check {
    public OmniSprintA(Profile profile) {
        super(profile, CheckType.OMNISPRINT, "A", "Checks for omnisprint");
    }

    @Override public void handle(PacketSendEvent event) { }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!OtherUtility.isFlying(event.getPacketType())) return;
        long profiler = Profiler.start();
        try {
            registerMovementCheck("OmniSprintA", this::handleEngineFlag, this::verboseFromEngine);
        } finally {
            Profiler.stop("OmniSprint A", profiler);
        }
    }



    private void verboseFromEngine(JsonObject metrics) {
        if (metrics != null && metrics.has("exemptReason")) {
            ChatUtils.debugExempt(MovementEngineUtil.string(metrics, "exemptReason", "unknown"), getClass().getSimpleName());
            updateEngineMetrics(metrics);
            return;
        }
        if (metrics == null || !metrics.has("deltaXZ")) return;
        String theme = MsgType.MAIN_THEME_COLOR.getMessage();
        String info = theme + "* Verbose (OmniSprint)\n"
                + " * velocitySector " + theme + MovementEngineUtil.value(metrics, "velocityDirectionSector")
                + "\ngroundInputSector " + theme + MovementEngineUtil.value(metrics, "groundInputDirectionSector")
                + "\ngroundInputXZ " + theme + format(MovementEngineUtil.number(metrics, "groundInputXZ"))
                + "\ngroundInputAngle " + theme + format(MovementEngineUtil.number(metrics, "groundInputDirectionSignedAngle"))
                + "\ngroundInputDot " + theme + format(MovementEngineUtil.number(metrics, "groundInputDirectionDot"))
                + "\nairInputSector " + theme + MovementEngineUtil.value(metrics, "airInputDirectionSector")
                + "\nvelocityAngle " + theme + format(MovementEngineUtil.number(metrics, "velocityDirectionSignedAngle"))
                + "\nvelocityAbsAngle " + theme + format(MovementEngineUtil.number(metrics, "velocityDirectionAbsoluteAngle"))
                + "\nvelocityDot " + theme + format(MovementEngineUtil.number(metrics, "velocityDirectionDot"))
                + "\nvelocityCross " + theme + format(MovementEngineUtil.number(metrics, "velocityDirectionCross"))
                + "\nairInputX " + theme + format(MovementEngineUtil.number(metrics, "airInputX"))
                + "\nairInputZ " + theme + format(MovementEngineUtil.number(metrics, "airInputZ"))
                + "\nairInputXZ " + theme + format(MovementEngineUtil.number(metrics, "airInputXZ"))
                + "\nairInputAngle " + theme + format(MovementEngineUtil.number(metrics, "airInputDirectionSignedAngle"))
                + "\nairInputAbsAngle " + theme + format(MovementEngineUtil.number(metrics, "airInputDirectionAbsoluteAngle"))
                + "\nairInputDot " + theme + format(MovementEngineUtil.number(metrics, "airInputDirectionDot"))
                + "\nairInputCross " + theme + format(MovementEngineUtil.number(metrics, "airInputDirectionCross"))
                + "\ndeltaYaw " + theme + format(MovementEngineUtil.number(metrics, "deltaYaw"))
                + "\nyawAccel " + theme + format(MovementEngineUtil.number(metrics, "yawAccel"))
                + "\ndeltaXZ " + theme + format(MovementEngineUtil.number(metrics, "deltaXZ"))
                + "\nbaseSpeed " + theme + format(MovementEngineUtil.number(metrics, "baseSpeed"))
                + "\nturnGraceTicks " + theme + MovementEngineUtil.value(metrics, "turnGraceTicks")
                + "\nsprintTicks " + theme + MovementEngineUtil.value(metrics, "sprintTicks")
                + "\nsprinting " + theme + MovementEngineUtil.value(metrics, "sprinting")
                + "\nlastSprinting " + theme + MovementEngineUtil.value(metrics, "lastSprinting")
                + "\ngroundBuffer " + theme + format(MovementEngineUtil.number(metrics, "groundBuffer"))
                + "\nairBuffer " + theme + format(MovementEngineUtil.number(metrics, "airBuffer"));
        verbose(getClass().getSimpleName(), Math.max(MovementEngineUtil.number(metrics, "groundBuffer"),
                MovementEngineUtil.number(metrics, "airBuffer")), 8.0D, info);
        engineBuffer = Math.max(MovementEngineUtil.number(metrics, "groundBuffer"), MovementEngineUtil.number(metrics, "airBuffer"));
    }

    private double engineBuffer;

    private void updateEngineMetrics(JsonObject metrics) {
        if (metrics != null) engineBuffer = Math.max(MovementEngineUtil.number(metrics, "groundBuffer"),
                MovementEngineUtil.number(metrics, "airBuffer"));
    }

    private void handleEngineFlag(MovementEngineClient.Flag flag) {
        JsonObject values = flag.getValues();
        String title;
        String info;
        if ("SPRINTING_IMPOSSIBLE_DIRECTION_GROUND".equals(flag.getRuleId())) {
            title = "Sprinting in impossible direction (ground)";
            info = "type " + MovementEngineUtil.value(values, "type")
                    + "\nsector " + MovementEngineUtil.value(values, "sector")
                    + "\nangle " + MovementEngineUtil.theme(format(MovementEngineUtil.number(values, "angle")))
                    + "\nabsAngle " + MovementEngineUtil.theme(format(MovementEngineUtil.number(values, "absAngle")))
                    + "\ndot " + MovementEngineUtil.theme(format(MovementEngineUtil.number(values, "dot")))
                    + "\ncross " + MovementEngineUtil.theme(format(MovementEngineUtil.number(values, "cross")))
                    + "\nyaw " + MovementEngineUtil.theme(format(MovementEngineUtil.number(values, "yaw")))
                    + "\ndeltaXZ " + MovementEngineUtil.theme(format(MovementEngineUtil.number(values, "deltaXZ")))
                    + "\nbaseSpeed " + MovementEngineUtil.theme(format(MovementEngineUtil.number(values, "baseSpeed")))
                    + "\nsprinting " + MovementEngineUtil.value(values, "sprinting")
                    + "\nlastSprinting " + MovementEngineUtil.value(values, "lastSprinting");
            profile.getCheckHolder().getMovementCheck().failFromMovementEngine("OmniSprintA", title, info);
            profile.getActionData().getDesync().fix(DesyncType.SPRINTING);
        } else if ("SPRINTING_IMPOSSIBLE_DIRECTION_AIR".equals(flag.getRuleId())) {
            title = "Sprinting in impossible direction (air)";
            info = "type " + MovementEngineUtil.value(values, "type")
                    + "\nvelocitySector " + MovementEngineUtil.value(values, "velocitySector")
                    + "\nairInputSector " + MovementEngineUtil.value(values, "airInputSector")
                    + "\nvelocityAngle " + MovementEngineUtil.theme(format(MovementEngineUtil.number(values, "velocityAngle")))
                    + "\nvelocityAbsAngle " + MovementEngineUtil.theme(format(MovementEngineUtil.number(values, "velocityAbsAngle")))
                    + "\nvelocityDot " + MovementEngineUtil.theme(format(MovementEngineUtil.number(values, "velocityDot")))
                    + "\nairInputAngle " + MovementEngineUtil.theme(format(MovementEngineUtil.number(values, "airInputAngle")))
                    + "\nairInputAbsAngle " + MovementEngineUtil.theme(format(MovementEngineUtil.number(values, "airInputAbsAngle")))
                    + "\nairInputDot " + MovementEngineUtil.theme(format(MovementEngineUtil.number(values, "airInputDot")))
                    + "\nairInputXZ " + MovementEngineUtil.theme(format(MovementEngineUtil.number(values, "airInputXZ")))
                    + "\nyaw " + MovementEngineUtil.theme(format(MovementEngineUtil.number(values, "yaw")))
                    + "\ndeltaXZ " + MovementEngineUtil.theme(format(MovementEngineUtil.number(values, "deltaXZ")))
                    + "\nclientAirTicks " + MovementEngineUtil.value(values, "clientAirTicks")
                    + "\nserverAirTicks " + MovementEngineUtil.value(values, "serverAirTicks")
                    + "\nsprinting " + MovementEngineUtil.value(values, "sprinting")
                    + "\nlastSprinting " + MovementEngineUtil.value(values, "lastSprinting");
            profile.getCheckHolder().getMovementCheck().failFromMovementEngine("OmniSprintA", title, info);
            profile.getActionData().getDesync().fix(DesyncType.SPRINTING);
        }
    }

    private static String format(double value) { return String.format(Locale.US, "%.5f", value); }
}
