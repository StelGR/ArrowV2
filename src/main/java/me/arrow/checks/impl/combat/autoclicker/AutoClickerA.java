package me.arrow.checks.impl.combat.autoclicker;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import me.arrow.core.check.CheckType;
import me.arrow.checks.types.Check;
import me.arrow.enums.MsgType;
import me.arrow.files.Checks;
import me.arrow.managers.profile.Profile;

public class AutoClickerA extends Check {

    private final int maxCPS ;

    public AutoClickerA(Profile profile) {
        super(profile, CheckType.AUTOCLICKER, "A", "Checks if the player is clicking above the cps limit");
        maxCPS = Checks.Setting.AUTOCLICKER_A_MAX_CPS.getInt();
    }

    @Override
    public void handle(PacketSendEvent event) {}

    @Override
    public void handle(PacketReceiveEvent event) {
        if (profile.getCombatData().isCountedAnimation()) {
            double cps = profile.getCombatData().getCurrentCps();
            if (cps >= maxCPS) {
                fail("CPS Limit",
                        "CPS " + MsgType.MAIN_THEME_COLOR.getMessage() + cps +
                                "\nMax CPS " + MsgType.MAIN_THEME_COLOR.getMessage() + maxCPS);
            }
        }
    }
}