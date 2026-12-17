package me.arrow.checks.impl.combat.autoclicker;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import me.arrow.core.check.CheckType;
import me.arrow.checks.types.Check;
import me.arrow.enums.MsgType;
import me.arrow.managers.profile.Profile;
import me.arrow.utils.customutils.Math.MathUtil;

import java.util.ArrayList;
import java.util.List;

public class AutoClickerB extends Check {

    public AutoClickerB(Profile profile) {
        super(profile, CheckType.AUTOCLICKER, "B", "Checks if the player is clicking too consistently");
    }

    @Override
    public void handle(PacketSendEvent event) {

    }

    List<Integer> delays = new ArrayList<>();
    double buffer;

    private int movements;

    @Override
    public void handle(PacketReceiveEvent event) {
        if (profile.getCombatData().isClickTimingTick()) {
            movements++;
        }
        if (profile.getCombatData().isCountedAnimation()) {
            double cps = profile.getCombatData().getCurrentCps();

            if (profile.getPredictionData().isDigging() || profile.shouldCancel()) {
                return;
            }

            if (movements < 10) {
                delays.add(movements);

                if (delays.size() >= 150) {
                    double std = MathUtil.getStandardDeviation(delays);

                    if (std <= 0.45) {
                        if (buffer++ > 2 && cps > 7) {
                            fail( "Consistent clicks (1)",
                                    "std " + MsgType.MAIN_THEME_COLOR.getMessage() + std
                                            + "\ncps " +  MsgType.MAIN_THEME_COLOR.getMessage() + cps
                                            + "\nbuffer " +  MsgType.MAIN_THEME_COLOR.getMessage() + buffer);
                        }
                    } else {
                        buffer -= Math.min(buffer, 0.125);
                    }

                    delays.clear();
                }
            }
            movements = 0;
        }
    }
}
