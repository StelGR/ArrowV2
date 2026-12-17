package me.arrow.checks.impl.movement.ground;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import me.arrow.core.check.CheckType;
import me.arrow.checks.types.Check;
import me.arrow.managers.profile.Profile;
import me.arrow.managers.profiler.Profiler;
import me.arrow.movement.engine.MovementEngineUtil;
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.utils.customutils.OtherUtility;

/** Sends server-observed ground state to the private evaluator; exemptions and fail text stay local. */
public class GroundA extends Check {
    public GroundA(Profile profile) {
        super(profile, CheckType.GROUND, "A", "Checks for mismatch between server and client ground");
    }

    @Override
    public void handle(PacketSendEvent event) {
    }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!OtherUtility.isFlying(event.getPacketType())) return;

        long profiler = Profiler.start();
        try {
            MovementData movementData = profile.getMovementData();
            boolean serverGround = movementData.isServerGround();
            boolean clientGround = movementData.isOnGround();
            boolean serverYGround = movementData.isServerYGround();
            boolean inAir = movementData.isCustomInAir();
            int clientAirTicks = movementData.getClientAirTicks();
            int serverAirTicks = movementData.getServerAirTicks();
            int customAirTicks = movementData.getCustomAirTicks();
            registerMovementCheck("GroundA", flag -> {
                    String title;
                    switch (flag.getRuleId()) {
                        case "GROUND_MISMATCH_1": title = "Mismatched ground status (1)"; break;
                        case "GROUND_MISMATCH_2": title = "Mismatched ground status (2)"; break;
                        case "GROUND_MISMATCH_3": title = "Mismatched ground status (3)"; break;
                        case "GROUND_MISMATCH_4": title = "Mismatched ground status (4)"; break;
                        default: return;
                    }
                    profile.getCheckHolder().getMovementCheck().failFromMovementEngine(
                            flag.getTargetCheckId(), title, groundInfo(serverGround, serverYGround, inAir,
                                    clientGround, clientAirTicks, serverAirTicks, customAirTicks));
            }, metrics -> {
                if (metrics.has("exemptReason")) me.arrow.utils.ChatUtils.debugExempt(
                        metrics.get("exemptReason").getAsString(), getClass().getSimpleName());
            });
        } finally {
            Profiler.stop("Ground A", profiler);
        }
    }

    private static String groundInfo(boolean serverGround, boolean serverYGround, boolean inAir,
                                     boolean clientGround, int clientAirTicks,
                                     int serverAirTicks, int customAirTicks) {
        return "serverGround " + MovementEngineUtil.theme(serverGround)
                + "\nserverYGround " + MovementEngineUtil.theme(serverYGround)
                + "\ninAir " + MovementEngineUtil.theme(inAir)
                + "\nclientGround " + MovementEngineUtil.theme(clientGround)
                + "\nclientAirTicks " + MovementEngineUtil.theme(clientAirTicks)
                + "\nserverAirTicks (1) " + MovementEngineUtil.theme(serverAirTicks)
                + "\nserverAirTicks (2) " + MovementEngineUtil.theme(customAirTicks);
    }
}
