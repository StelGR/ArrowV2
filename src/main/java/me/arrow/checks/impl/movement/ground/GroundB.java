package me.arrow.checks.impl.movement.ground;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import me.arrow.core.check.CheckType;
import me.arrow.checks.impl.movement.speed.SpeedMath.SpeedUtilities;
import me.arrow.checks.types.Check;
import me.arrow.enums.MsgType;
import me.arrow.managers.profile.Profile;
import me.arrow.managers.profiler.Profiler;
import me.arrow.utils.customutils.OtherUtility;
import me.arrow.playerdata.data.impl.MovementData;

// other impossible states, like the description claims, it uses material from the world, instead of listening to either the server
// from math, or client packet, it sees what is in the chunks, kind of, and verifies if you are in air or not.

public class GroundB extends Check {

    public GroundB(Profile profile) {
        super(profile, CheckType.GROUND, "B", "Verifies the players ground state by using world material");
    }

    @Override
    public void handle(PacketSendEvent event) {
    }

    private volatile double engineAirTickLimit;
    private volatile double engineSpeedLimit;

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!OtherUtility.isFlying(event.getPacketType())) {
            return;
        }

        long profiler = Profiler.start();

        try {

            MovementData movementData = profile.getMovementData();

            int airTicks = movementData.getCustomAirTicks();
            int clientAirTicks = movementData.getClientAirTicks();

            boolean clientGround = movementData.isOnGround();
            boolean serverGround = movementData.isServerGround();
            boolean serverYGround = movementData.isServerYGround();
            boolean inAir = movementData.isCustomInAir();

            double deltaXZ = movementData.getDeltaXZ();
            double deltaY = movementData.getDeltaY();

            if (inAir) {
                verbose(this.getClass().getSimpleName(), airTicks, engineAirTickLimit,
                        MsgType.MAIN_THEME_COLOR.getMessage() + "* Verbose"
                                + "\n * ServerGround " + MsgType.MAIN_THEME_COLOR.getMessage() + serverGround
                                + "\n * ServerYGround " + MsgType.MAIN_THEME_COLOR.getMessage() + serverYGround
                                + "\n * ClientGround " + MsgType.MAIN_THEME_COLOR.getMessage() + clientGround
                                + "\n * InAir " + MsgType.MAIN_THEME_COLOR.getMessage() + inAir
                                + "\n * AirTicks " + MsgType.MAIN_THEME_COLOR.getMessage() + airTicks
                                + "\n * ClientAirTicks " + MsgType.MAIN_THEME_COLOR.getMessage() + clientAirTicks
                                + "\n * AirTickLimit (last engine response) " + MsgType.MAIN_THEME_COLOR.getMessage() + engineAirTickLimit
                                + "\n * DeltaXZ " + MsgType.MAIN_THEME_COLOR.getMessage() + deltaXZ
                                + "\n * DeltaY " + MsgType.MAIN_THEME_COLOR.getMessage() + deltaY
                                + "\n * LagTicks " + MsgType.MAIN_THEME_COLOR.getMessage() + getLagTicks()
                                + "\n * TransPing " + MsgType.MAIN_THEME_COLOR.getMessage() + profile.getConnectionData().getTransPing()
                                + "\n * VelocityH " + MsgType.MAIN_THEME_COLOR.getMessage() + profile.getVelocityData().getTotalHorizontalVelocity()
                                + "\n * VelocityV " + MsgType.MAIN_THEME_COLOR.getMessage() + profile.getVelocityData().getTotalVerticalVelocity()
                                + "\n * JumpLevel " + MsgType.MAIN_THEME_COLOR.getMessage() + SpeedUtilities.getJumpBoostPotionLevel(profile)
                                + "\n * JumpExpected " + MsgType.MAIN_THEME_COLOR.getMessage() + getExpectedJumpMotion()
                                + "\n * SpeedLimit (last engine response) " + MsgType.MAIN_THEME_COLOR.getMessage() + engineSpeedLimit);
            }

            String verboseInfo = "serverGround " + MsgType.MAIN_THEME_COLOR.getMessage() + serverGround
                    + "\nserverYGround " + MsgType.MAIN_THEME_COLOR.getMessage() + serverYGround
                    + "\nclientGround " + MsgType.MAIN_THEME_COLOR.getMessage() + clientGround
                    + "\ninAir " + MsgType.MAIN_THEME_COLOR.getMessage() + inAir
                    + "\ncustomAirTicks " + MsgType.MAIN_THEME_COLOR.getMessage() + airTicks
                    + "\nserverAirTicks " + MsgType.MAIN_THEME_COLOR.getMessage() + movementData.getServerAirTicks()
                    + "\nclientAirTicks " + MsgType.MAIN_THEME_COLOR.getMessage() + clientAirTicks
                    + "\ndeltaXZ " + MsgType.MAIN_THEME_COLOR.getMessage() + deltaXZ
                    + "\ndeltaY " + MsgType.MAIN_THEME_COLOR.getMessage() + deltaY;
            String checkInfo = verboseInfo;
            registerMovementCheck("GroundB", flag -> {
                String title;
                switch (flag.getRuleId()) {
                    case "IMPOSSIBLE_GROUND_STATE_1": title = "Impossible ground state (1)"; break;
                    case "IMPOSSIBLE_GROUND_STATE_2": title = "Impossible ground state (2)"; break;
                    default: return;
                }
                profile.getCheckHolder().getMovementCheck().failFromMovementEngine(
                        flag.getTargetCheckId(), title, checkInfo);
            }, metrics -> {
                if (metrics.has("exemptReason")) me.arrow.utils.ChatUtils.debugExempt(
                        metrics.get("exemptReason").getAsString(), getClass().getSimpleName());
                if (metrics.has("airTickLimit")) engineAirTickLimit = metrics.get("airTickLimit").getAsDouble();
                if (metrics.has("speedLimit")) engineSpeedLimit = metrics.get("speedLimit").getAsDouble();
            });
        } finally {
            Profiler.stop("Ground B", profiler);
        }
    }

    private int getLagTicks() {
        int ticks = 0;

        try {
            ticks = Math.max(ticks, profile.getConnectionData().getClientTickTrans());
        } catch (Throwable ignored) {
        }

        try {
            ticks = Math.max(ticks, profile.getConnectionData().getClientTick());
        } catch (Throwable ignored) {
        }

        return Math.min(10, ticks);
    }

    private double getExpectedJumpMotion() {
        return 0.42D + (SpeedUtilities.getJumpBoostPotionLevel(profile) * 0.1D);
    }

}
