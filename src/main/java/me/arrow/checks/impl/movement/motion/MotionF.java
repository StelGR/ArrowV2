package me.arrow.checks.impl.movement.motion;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import me.arrow.core.check.annotation.Experimental;
import me.arrow.core.check.CheckType;
import me.arrow.checks.types.Check;
import me.arrow.managers.profile.Profile;
import me.arrow.managers.profiler.Profiler;
import me.arrow.movement.engine.MovementEngineUtil;
import me.arrow.utils.customutils.OtherUtility;

// very basic fast ladder check, falses alot

// old MotionG

@Experimental
public class MotionF extends Check {

    public MotionF(Profile profile) {
        super(profile, CheckType.MOTION, "F", "Fast Ladder Check (Basic)");
    }

    @Override
    public void handle(PacketSendEvent event) {

    }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!OtherUtility.isFlying(event.getPacketType())) return;

        long profiler = Profiler.start();

        try {
            registerMovementCheck("MotionF", flag -> {
                if (!"FAST_LADDER".equals(flag.getRuleId())) return;
                com.google.gson.JsonObject values = flag.getValues();
                failFromMovementEngine("MotionF", "Fast Ladder?", "deltaY " + MovementEngineUtil.value(values, "deltaY")
                        + "\nlastDeltaY " + MovementEngineUtil.value(values, "lastDeltaY")
                        + "\nclientAirTicks " + MovementEngineUtil.value(values, "clientAirTicks")
                        + "\nserverAirTicks " + MovementEngineUtil.value(values, "serverAirTicks")
                        + "\nladderTicks " + MovementEngineUtil.value(values, "ladderTicks"));
            }, null);
        } finally {
            Profiler.stop("Motion F", profiler);
        }
    }
}
