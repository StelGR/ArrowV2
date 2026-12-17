package me.arrow.checks.impl.movement.fly;

import com.google.gson.JsonObject;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import me.arrow.core.check.annotation.Experimental;
import me.arrow.core.check.CheckType;
import me.arrow.checks.types.Check;
import me.arrow.enums.MsgType;
import me.arrow.managers.profile.Profile;
import me.arrow.managers.profiler.Profiler;
import me.arrow.movement.engine.MovementEngineClient;
import me.arrow.movement.engine.MovementEngineUtil;
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.utils.MoveUtils;
import me.arrow.utils.customutils.OtherUtility;

import static me.arrow.utils.ChatUtils.debugExempt;

/** Supplies movement inputs locally; FlyB rules and its shared buffer run in the engine. */
@Experimental
public class FlyB extends Check {
    private volatile double engineBuffer;

    public FlyB(Profile profile) {
        super(profile, CheckType.FLY, "B", "Checks for impossible vertical acceleration while a player is airborne.");
    }

    @Override public void handle(PacketSendEvent event) { }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!OtherUtility.isFlying(event.getPacketType())) return;
        long profiler = Profiler.start();
        try {
            MovementData movement = profile.getMovementData();
            double deltaY = movement.getDeltaY();
            double lastDeltaY = movement.getLastDeltaY();
            double deltaXZ = movement.getDeltaXZ();
            double lastDeltaXZ = movement.getLastDeltaXZ();
            double jumpStart = MoveUtils.getJumpMotion(profile);
            double verticalVelocity = profile.getVelocityData().getTotalVerticalVelocity();
            boolean levitationExempt = movement.getSinceLevitationEffectTicks() < 20
                    && profile.getPotionData().getLevitationTicks() > 0;

            registerMovementCheck("FlyB", this::handleEngineFlag, this::updateEngineMetrics);

            if (!levitationExempt) {
                double acceleration = deltaY - lastDeltaY;
                verbose(getClass().getSimpleName(), deltaXZ - lastDeltaXZ, acceleration,
                        "* Verbose\n * acceleration " + theme(acceleration)
                                + "\n * deltaY " + theme(deltaY)
                                + "\n * lastDeltaY " + theme(lastDeltaY)
                                + "\n * serverAirTicks " + theme(movement.getServerAirTicks())
                                + "\n * clientAirTicks " + theme(movement.getClientAirTicks())
                                + "\n * jumpStart " + theme(jumpStart)
                                + "\n * velocity " + theme(verticalVelocity)
                                + "\n * deltaXZ " + theme(deltaXZ)
                                + "\n * lastDeltaXZ " + theme(lastDeltaXZ)
                                + "\n * engineBuffer (last response) " + theme(engineBuffer));
            }
        } finally {
            Profiler.stop("Fly B", profiler);
        }
    }

    private void handleEngineFlag(MovementEngineClient.Flag flag) {
        JsonObject values = flag.getValues();
        String title;
        String info;
        switch (flag.getRuleId()) {
            case "IMPOSSIBLE_LEVITATION": title = "Impossible acceleration with levitation"; info = verticalInfo(values); break;
            case "IMPOSSIBLE_VERTICAL": title = "Impossible vertical speed (" + (MovementEngineUtil.number(values, "variant") == 1.0D ? "1" : "2") + ")"; info = verticalInfo(values); break;
            case "IMPOSSIBLE_NEGATIVE_VERTICAL": title = "Impossible negative vertical speed"; info = verticalInfo(values); break;
            case "IMPOSSIBLE_HORIZONTAL":
                title = "Impossible horizontal speed";
                info = "accelerationXZ " + MovementEngineUtil.value(values, "accelerationXZ")
                        + "\ndeltaXZ " + MovementEngineUtil.value(values, "deltaXZ")
                        + "\nlastDeltaXZ " + MovementEngineUtil.value(values, "lastDeltaXZ")
                        + "\nserverAirTicks " + MovementEngineUtil.value(values, "serverAirTicks")
                        + "\nclientAirTicks " + MovementEngineUtil.value(values, "clientAirTicks");
                break;
            default: return;
        }
        profile.getCheckHolder().getMovementCheck().failFromMovementEngine("FlyB", title, info);
    }

    private String verticalInfo(JsonObject values) {
        String info = "acceleration " + MovementEngineUtil.value(values, "acceleration")
                + "\ndeltaY " + MovementEngineUtil.value(values, "deltaY")
                + "\n+expected " + MovementEngineUtil.value(values, "expectedY")
                + "\n-expected " + MovementEngineUtil.theme(-MovementEngineUtil.number(values, "expectedY"))
                + "\nlastDeltaY " + MovementEngineUtil.value(values, "lastDeltaY")
                + "\nserverAirTicks " + MovementEngineUtil.value(values, "serverAirTicks")
                + "\nclientAirTicks " + MovementEngineUtil.value(values, "clientAirTicks")
                + "\njumpStart " + MovementEngineUtil.value(values, "jumpStart")
                + "\nvelocity " + MovementEngineUtil.value(values, "velocity");
        return MovementEngineUtil.bool(values, "hasLevitation")
                ? info + "\nlevitation level " + MovementEngineUtil.value(values, "levitationLevel") : info;
    }

    private void updateEngineMetrics(JsonObject metrics) {
        if (metrics == null) return;
        if (metrics.has("buffer")) engineBuffer = MovementEngineUtil.number(metrics, "buffer");
        if (!metrics.has("exemptReason")) return;
        String reason = metrics.get("exemptReason").getAsString();
        switch (reason) {
            case "geysersPushed": debugExempt("geysers (26.2+)", "Fly B"); break;
            case "teleports": debugExempt("sinceTeleports", "Fly B"); break;
            case "vehicle": debugExempt("vehicle", "Fly B"); break;
            case "ghostPhysics": debugExempt("ghostblock Physics", "Fly B"); break;
            case "recentGhostBlock": debugExempt("ghostblock", "Fly B"); break;
            case "insideWater": debugExempt("insideWater", "Fly B"); break;
            case "reelingIn": debugExempt("fishingRod", "Fly B"); break;
            default: debugExempt(reason, "Fly B"); break;
        }
    }


    private static String theme(Object value) { return MsgType.MAIN_THEME_COLOR.getMessage() + value; }
}
