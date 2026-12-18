package me.arrow.checks.impl.combat.velocity;

import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientInteractEntity;
import me.arrow.checks.impl.movement.speed.SpeedMath.MovementMath;
import me.arrow.checks.impl.movement.speed.SpeedMath.SpeedUtilities;
import me.arrow.checks.types.Check;
import me.arrow.core.check.CheckType;
import me.arrow.core.check.annotation.Experimental;
import me.arrow.enums.MsgType;
import me.arrow.managers.profile.Profile;
import me.arrow.movement.engine.MovementEngineManager;
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.utils.customutils.OtherUtility;
import org.bukkit.util.Vector;

import java.util.Locale;

import static com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Client.INTERACT_ENTITY;

/**
 * Velocity C check combining Karhu VelocityA (vertical prediction)
 * and Karhu VelocityB (horizontal prediction using MovementMath simulator).
 */
@Experimental
public class VelocityC extends Check {

    // --- Vertical State (Karhu VelocityA) ---
    private double kbY;
    private double startKbY;
    private int posDesyncStreak;
    private int verticalTicks;
    private double verticalViolations;

    // --- Horizontal State (Karhu VelocityB) ---
    double horizontalAllowance;
    private int attacks;
    private boolean canCheckHorizontal;
    private double horizontalViolations;

    public VelocityC(Profile profile) {
        super(profile, CheckType.VELOCITY, "Prediction", "Calculates velocity using predictions (Credits: Karhu)");
    }

    @Override
    public void handle(PacketSendEvent event) {
        // Handled via transaction confirmation in VelocityData
    }

    @Override
    public void handle(PacketReceiveEvent event) {
        if (!MovementEngineManager.isSimulationModeEnabled()) {
            resetVerticalState(0, 0);
            resetHorizontalState();
            verticalViolations = 0.0D;
            horizontalViolations = 0.0D;
            attacks = 0;
            return;
        }

        if (event.getPacketType().equals(INTERACT_ENTITY)) {
            WrapperPlayClientInteractEntity wrapper = new WrapperPlayClientInteractEntity(event);
            if (wrapper.getAction() == WrapperPlayClientInteractEntity.InteractAction.ATTACK) {
                attacks++;
            }
            return;
        }

        if (!OtherUtility.isFlying(event.getPacketType())) {
            return;
        }

        predictVertical();
        predictHorizontal();

        attacks = 0;
    }

    /**
     * Vertical knockback prediction mirroring Karhu VelocityA.
     */
    public void predictVertical() {
        if (!MovementEngineManager.isSimulationModeEnabled()) {
            return;
        }

        Vector tickVel = profile.getVelocityData().getTickedVelocity();
        if (tickVel == null && profile.getVelocityData().getVelocityTicks() == 1) {
            tickVel = profile.getVelocityData().getVelocity();
        }

        double allowance = 0.0005D;

        if (tickVel != null) {
            this.kbY = tickVel.getY();
            this.startKbY = this.kbY;
            allowance += 0.00125D;
        }

        if (profile.getVelocityData().getExplosionVelocityTicks() <= 20) {
            allowance += 0.14D;
        }

        this.kbY = Math.abs(this.kbY) < (isNewerThan8() ? 0.003D : 0.005D) ? 0.0D : this.kbY;

        MovementData movementData = profile.getMovementData();
        double dClientKb = movementData.getDeltaY();

        if (this.kbY > 0.0D) {
            boolean exempt = movementData.isNearClimbable()
                    || movementData.getLadderTicks() > 0
                    || movementData.isNearWebs()
                    || movementData.getSinceTeleportTicks() <= 3
                    || movementData.isGlidingNow()
                    || isJumped(movementData)
                    || movementData.isColliding()
                    || isFlightActive()
                    || movementData.isNearWater()
                    || movementData.isWasInWater()
                    || movementData.getSinceNearWaterTicks() <= 5
                    || movementData.isNearLava()
                    || isRidingVehicle()
                    || movementData.isNearPowderSnow()
                    || movementData.getSincePowderSnowTicks() <= 3
                    || movementData.getSinceNearPistonTicks() <= 3
                    || movementData.getSinceOnBoatTicks() <= 1
                    || movementData.isOnBoat()
                    || movementData.isNearBoat()
                    || movementData.isOnSlime()
                    || movementData.isNearSlime()
                    || movementData.getSinceSlimeTicks() <= 10;

            if (!exempt) {
                double tempKbY = this.kbY;
                tempKbY -= 0.08D;
                tempKbY *= 0.98F;

                if (Math.abs(dClientKb - tempKbY) < 0.0001F) {
                    if (posDesyncStreak < 10) {
                        this.kbY = tempKbY;
                    }
                    ++posDesyncStreak;
                } else {
                    --posDesyncStreak;
                }

                if (checkHori() && this.kbY < 0.09D && this.startKbY < 0.4D) {
                    resetVerticalState(dClientKb, 2);
                    return;
                }

                if (this.kbY < 0.0325D) {
                    resetVerticalState(dClientKb, 3);
                    return;
                }

                if ((movementData.getSinceUnderblockTicks() <= 1 || movementData.isUnderblock() || movementData.isLastUnderblock()) && dClientKb >= 0.0D) {
                    resetVerticalState(dClientKb, 4);
                    return;
                }

                if (checkHori() || movementData.isNearFence() || movementData.isNearPane()) {
                    if (Math.abs(0.5D - dClientKb) < 0.005D
                            || Math.abs(0.375D - dClientKb) < 0.005D
                            || Math.abs(0.5625D - dClientKb) < 0.005D) {
                        resetVerticalState(dClientKb, 5);
                        return;
                    }
                } else if (movementData.getSinceOnBoatTicks() <= 1 || movementData.isNearBoat() || movementData.isOnBoat()) {
                    if (Math.abs(0.6D - dClientKb) < 0.005D) {
                        resetVerticalState(dClientKb, 6);
                        return;
                    }
                }

                final double dKb = this.kbY;
                final double ptc = (dClientKb / dKb) * 100.0D;
                final double diff = Math.abs(dClientKb - dKb);

                if (checkHori() && movementData.getDeltaXZ() <= 0.1D) {
                    if (Math.abs(dKb - dClientKb) <= 0.03125D) {
                        allowance = 0.05D;
                    }
                }

                ++verticalTicks;

                int maxNoDamageTicks = profile.getPlayer() != null ? profile.getPlayer().getMaximumNoDamageTicks() : 20;
                final double minPtc = maxNoDamageTicks < 5 ? 90.0D : 99.9915D;
                final double maxPtc = maxNoDamageTicks < 10 ? 600.0D : 101.0D;

                final double addition = 1.0D + Math.min(2.0D, Math.abs((dKb - dClientKb) * 1.5D));

                if ((ptc < minPtc || ptc > maxPtc) && diff >= allowance) {
                    if ((this.verticalViolations += addition) > 3.5D) {
                        this.fail("Vertical Modification",
                                "\napprox pct " + MsgType.MAIN_THEME_COLOR.getMessage() + format(2, ptc) + "%"
                                        + "\nclient " + MsgType.MAIN_THEME_COLOR.getMessage() + format(4, dClientKb)
                                        + "\nserver " + MsgType.MAIN_THEME_COLOR.getMessage() + format(4, dKb)
                                        + "\ncoll " + MsgType.MAIN_THEME_COLOR.getMessage() + (checkHori() ? 1 : 0)
                                        + "\ntick " + MsgType.MAIN_THEME_COLOR.getMessage() + verticalTicks);
                    }
                    resetVerticalState(dClientKb, 69);
                } else {
                    this.verticalViolations = Math.max(this.verticalViolations - 0.125D, 0.0D);
                }

                this.kbY -= 0.08D;
                this.kbY *= 0.98F;

                if (movementData.isOnGround() || this.kbY == 0.0D || verticalTicks > 10) {
                    resetVerticalState(dClientKb, 420);
                }
            } else {
                resetVerticalState(dClientKb, 1);
                this.verticalViolations = Math.max(this.verticalViolations - 0.125D, 0.0D);
            }
        } else {
            this.verticalViolations = Math.max(this.verticalViolations - 0.125D, 0.0D);
        }
    }

    /**
     * Horizontal knockback prediction mirroring Karhu VelocityB using MovementMath simulator.
     */
    public void predictHorizontal() {
        if (!MovementEngineManager.isSimulationModeEnabled()) {
            return;
        }

        Vector tickVel = profile.getVelocityData().getTickedVelocity();
        if (tickVel == null && profile.getVelocityData().getVelocityTicks() == 1) {
            tickVel = profile.getVelocityData().getVelocity();
        }

        if (tickVel != null) {
            this.horizontalAllowance = 1.25E-3D;
            this.canCheckHorizontal = true;
        } else {
            this.horizontalAllowance = 0.0005D;
        }

        MovementData movementData = profile.getMovementData();
        double clamp = clamp();
        double offsetMove = clamp;

        if (profile.getVelocityData().getExplosionVelocityTicks() <= 8) {
            horizontalAllowance += ((offsetMove + clamp) * 2.5D);
        }

        if (movementData.getMovingTicks() <= 3) {
            horizontalAllowance = offsetMove + clamp;
        } else if (movementData.getDeltaXZ() <= offsetMove) {
            horizontalAllowance = offsetMove + clamp;
        }

        boolean entity = movementData.getCollidingEntityCount() > 0 || movementData.isColliding();
        if (entity) {
            horizontalAllowance += 0.1D;
        }

        if (!isNewerThan8()) {
            horizontalAllowance += 0.0005D;
        }

        if (canCheckHorizontalCondition() && canCheckHorizontal) {
            boolean exempt = movementData.isNearWebs()
                    || movementData.isGlidingNow()
                    || isRidingVehicle()
                    || movementData.getLastNearEdgeTicks() <= 5
                    || movementData.getSinceTeleportTicks() <= 2
                    || movementData.isNearClimbable()
                    || movementData.getLadderTicks() > 0
                    || movementData.isNearWater()
                    || movementData.isWasInWater()
                    || movementData.getSinceNearWaterTicks() <= 5
                    || movementData.isNearLava()
                    || movementData.isNearPowderSnow()
                    || movementData.getSincePowderSnowTicks() <= 3
                    || movementData.getSinceOnBoatTicks() <= 1
                    || movementData.isOnBoat()
                    || movementData.isNearBoat()
                    || movementData.getSinceCollideTicks() <= 1
                    || checkHori();

            if (!exempt) {
                MovementMath simulation = profile.getSimulation();

                if (simulation != null && simulation.getOutputXZ() > 1E-5D) {
                    double outputX = simulation.getOutputX();
                    double outputZ = simulation.getOutputZ();
                    double outputXZ = simulation.getOutputXZ();

                    double deltaX = movementData.getDeltaX();
                    double deltaZ = movementData.getDeltaZ();
                    double deltaXZ = movementData.getDeltaXZ();

                    double dKbZ = Math.abs(outputX) > 1E-5D ? deltaX / outputX : 1.0D;
                    double dKbX = Math.abs(outputZ) > 1E-5D ? deltaZ / outputZ : 1.0D;

                    final double percent = (deltaXZ / outputXZ) * 100.0D;
                    final boolean reversed = (dKbZ < -0.05D || dKbX < -0.05D);

                    if ((percent < 99.99D || reversed) && simulation.getLowestMatch() > horizontalAllowance) {
                        if ((this.horizontalViolations += 1.0D) > 3.0D) {
                            this.fail("Horizontal Modification",
                                    "\napprox pct " + MsgType.MAIN_THEME_COLOR.getMessage() + format(4, percent) + "%"
                                            + "\nclient " + MsgType.MAIN_THEME_COLOR.getMessage() + format(4, deltaXZ) + " | match: " + format(4, simulation.getLowestMatch())
                                            + "\nserver " + MsgType.MAIN_THEME_COLOR.getMessage() + format(4, outputXZ)
                                            + "\njump " + MsgType.MAIN_THEME_COLOR.getMessage() + simulation.isJumped()
                                            + "\ntick " + MsgType.MAIN_THEME_COLOR.getMessage() + profile.getVelocityData().getVelocityTicks()
                                            + "\nattack " + MsgType.MAIN_THEME_COLOR.getMessage() + simulation.isAttacking() + " | attacks=" + attacks
                                            + "\nreverse " + MsgType.MAIN_THEME_COLOR.getMessage() + reversed + " | " + format(3, dKbX) + " | " + format(3, dKbZ));
                        }
                        resetHorizontalState();
                    } else {
                        this.horizontalViolations = Math.max(this.horizontalViolations - 0.075D, 0.0D);
                    }
                } else {
                    this.horizontalViolations = Math.max(this.horizontalViolations - 0.075D, 0.0D);
                }
            } else {
                this.horizontalViolations = Math.max(this.horizontalViolations - 0.075D, 0.0D);
            }

            if (profile.getVelocityData().getVelocityTicks() > 8) {
                resetHorizontalState();
            }
        } else {
            resetHorizontalState();
            this.horizontalViolations = Math.max(this.horizontalViolations - 0.075D, 0.0D);
        }
    }

    public boolean checkHori() {
        MovementData md = profile.getMovementData();
        return md.isNearWall() || md.isLastNearWall() || md.getNearWallTicks() > 0 || md.getSinceCollideTicks() <= 1;
    }

    private void resetVerticalState(double dClientKb, int state) {
        this.kbY = 0.0D;
        this.verticalTicks = 0;
    }

    private void resetHorizontalState() {
        this.canCheckHorizontal = false;
    }

    private boolean canCheckHorizontalCondition() {
        return profile.getVelocityData().getVelocityTicks() <= 8
                && !isFlightActive();
    }

    private boolean isFlightActive() {
        if (profile.getPlayer() != null && (profile.getPlayer().isFlying() || profile.getPlayer().getAllowFlight())) {
            return true;
        }
        if (profile.getLastFlightToggleTimer() != null && !profile.getLastFlightToggleTimer().passed(30)) {
            return true;
        }
        return false;
    }

    private boolean isRidingVehicle() {
        if (profile.getPlayer() != null && profile.getPlayer().isInsideVehicle()) {
            return true;
        }
        return profile.getVehicleData() != null && profile.getVehicleData().getSinceVehicleTicks() <= 3;
    }

    private boolean isJumped(MovementData movementData) {
        double jumpMotion = 0.42F;
        if (profile.getPotionData() != null && SpeedUtilities.getJumpBoostPotionLevel(profile) > 0) {
            jumpMotion += (float) profile.getPotionData().getJumpAmplifier() * 0.1F;
        }
        double difference = movementData.getDeltaY() - jumpMotion;
        return (Math.abs(difference) <= 0.03125D && movementData.isLastOnGround() && !movementData.isOnGround())
                || (movementData.isLastOnGround() && !movementData.isOnGround() && movementData.getDeltaY() > 0.0D)
                || movementData.getSinceTeleportTicks() <= 2;
    }

    private double clamp() {
        return isNewerThan8() ? 0.003D : 0.005D;
    }

    private boolean isNewerThan8() {
        return profile.getVersion() != null
                && !profile.getVersion().isOlderThanOrEquals(ClientVersion.V_1_8);
    }

    private String format(int places, double value) {
        return String.format(Locale.US, "%." + places + "f", value);
    }
}
