package me.arrow.core.movement;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import me.arrow.Arrow;
import me.arrow.checks.impl.movement.fly.GravityUtility;
import me.arrow.checks.impl.movement.prediction.MovementPredictionUtil;
import me.arrow.checks.impl.movement.speed.SpeedMath.SpeedUtilities;
import me.arrow.files.Config;
import me.arrow.managers.profile.Profile;
import me.arrow.movement.engine.MovementEngineClient;
import me.arrow.playerdata.cache.ChunkCache;
import me.arrow.playerdata.data.impl.ActionData;
import me.arrow.playerdata.data.impl.ConnectionData;
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.playerdata.data.impl.PotionData;
import me.arrow.playerdata.data.impl.RotationData;
import me.arrow.playerdata.data.impl.VelocityData;
import me.arrow.utils.ChatUtils;
import me.arrow.utils.CollisionUtils;
import me.arrow.utils.MoveUtils;
import me.arrow.utils.custom.CustomLocation;
import me.arrow.utils.custom.PotionType;
import me.arrow.utils.custom.materials.MaterialType;
import me.arrow.utils.custom.materials.PEMaterials;
import me.arrow.utils.customutils.Math.MathUtil;
import me.arrow.utils.customutils.OtherUtility;
import me.arrow.utils.minecraft.MathHelper;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/** One flat packet snapshot of shared movement stats for every evaluator check. */
public class CloudData {
    private static final java.util.Set<EntityDamageEvent.DamageCause> FLY_B_IGNORED_CAUSES = buildIgnoredDamageCauses();
    private static final java.util.Set<EntityDamageEvent.DamageCause> MOTION_A_IGNORED_CAUSES = buildMotionAIgnoredCauses();
    private final JsonObject sharedFields = new JsonObject();
    private final JsonObject enabledChecks = new JsonObject();
    private final Map<String, Consumer<MovementEngineClient.Flag>> flagHandlers = new LinkedHashMap<>();
    private final Map<String, Consumer<JsonObject>> resultHandlers = new LinkedHashMap<>();

    private static void captureMovementInputs(Profile profile, PacketTypeCommon packetType, JsonObject fields) {
        MovementData movementData = profile.getMovementData();
        PotionData potionData = profile.getPotionData();
        ActionData actionData = profile.getActionData();
        RotationData rotationData = profile.getRotationData();
        VelocityData velocityData = profile.getVelocityData();
        ConnectionData connectionData = profile.getConnectionData();
        int clientTickTrans = connectionData.getClientTickTrans();
        boolean compatibility = Config.Setting.COMPATIBILITY.getBoolean();
        boolean travelerBoots = compatibility && OtherUtility.itemContains(
                profile.getPlayer().getInventory().getBoots(), "traveler");
        addGlobal(fields, "lastConfirmedUnderPlaceTicks", actionData.getLastConfirmedUnderPlaceTicks());
        if (profile.getGeysersTracker().isBeingPushed()) movementData.setCustomAirTicks(0);
        else if (movementData.getSinceLevitationEffectTicks() < 10 && potionData.getLevitationTicks() > 0
                && ((movementData.getDeltaY() != 0.0D && movementData.getLastDeltaY() != 0.0D)
                || movementData.isUnderblock())) {
            movementData.setCustomAirTicks(0);
            ChatUtils.debugExempt("is Resetting AirTicks for levitation", "FlyA");
        }
        {

            boolean serverGround = movementData.isServerGround();
            double deltaX = movementData.getPostElytraAdjustedDeltaX();
            double deltaY = movementData.getPostElytraAdjustedDeltaY();
            double deltaZ = movementData.getPostElytraAdjustedDeltaZ();
            double deltaXZ = Math.hypot(deltaX, deltaZ);
            double blockFriction = movementData.getFrictionFactor();

            MovementPredictionUtil.DirectionalMovement inputDirection = null;
            boolean forwardStrafe = false;
            String inputDirectionSector = "unknown";
            if (serverGround) {
                double inputX = deltaX - movementData.getPostElytraAdjustedLastDeltaX() * blockFriction;
                double inputZ = deltaZ - movementData.getPostElytraAdjustedLastDeltaZ() * blockFriction;
                inputDirection = MovementPredictionUtil.predictDirectionalMovement(
                    inputX, inputZ, rotationData.getYaw());
                forwardStrafe = inputDirection.isForwardStrafe();
                inputDirectionSector = inputDirection.getSector().name();
            }
            Vector explosionKnockback = velocityData.getExplosionKnockback();
            double explosionH = explosionKnockback == null ? 0.0D
                : Math.hypot(explosionKnockback.getX(), explosionKnockback.getZ());

            addGlobal(fields, "glidingNow", movementData.isGlidingNow());
            addGlobal(fields, "cancelled", profile.shouldCancel());
            addGlobal(fields, "dead", profile.getPlayer().isDead());
            addGlobal(fields, "hasPostElytraHorizontalMomentum", movementData.hasPostElytraHorizontalMomentum());
            addGlobal(fields, "sinceTeleportTicks", movementData.getSinceTeleportTicks());
            addGlobal(fields, "teleportsExempt", profile.isExempt().isTeleports());
            addGlobal(fields, "respawned", profile.isExempt().isRespawned());
            addGlobal(fields, "vehicleExempt", profile.isExempt().vehicle());
            addGlobal(fields, "sinceVehicleTicks", profile.getVehicleData().getSinceVehicleTicks());
            addGlobal(fields, "sinceOnGhostBlock", movementData.getSinceOnGhostBlock());
            addGlobal(fields, "glidingOrRecentlyGlided", movementData.isGlidingOrRecentlyGlided(30));
            addGlobal(fields, "postElytraModelActive", movementData.isPostElytraModelActive());
            addGlobal(fields, "onBoat", movementData.isOnBoat());
            addGlobal(fields, "sinceGlidingTicks", movementData.getSinceGlidingTicks());
            addGlobal(fields, "postElytraAdjustedDeltaX", deltaX);
            addGlobal(fields, "postElytraAdjustedDeltaY", deltaY);
            addGlobal(fields, "postElytraAdjustedDeltaZ", deltaZ);
            addGlobal(fields, "postElytraAdjustedDeltaXZ", deltaXZ);
            addGlobal(fields, "blockFriction", blockFriction);
            addGlobal(fields, "serverGround", serverGround);
            addGlobal(fields, "onGround", movementData.isOnGround());
            addGlobal(fields, "lastServerGround", movementData.isLastServerGround());
            addGlobal(fields, "lastPositionYGround", movementData.isLastPositionYGround());
            addGlobal(fields, "clientAirTicks", movementData.getClientAirTicks());
            addGlobal(fields, "serverAirTicks", movementData.getServerAirTicks());
            addGlobal(fields, "serverGroundTicks", movementData.getServerGroundTicks());
            addGlobal(fields, "movingSlimeTicks", movementData.getMovingOnSlimeTicks());
            addGlobal(fields, "movingIceTicks", movementData.getMovingOnIceTicks());
            addGlobal(fields, "groundLimit", SpeedUtilities.computeGroundLimit(profile, MoveUtils.GROUND_BASE_SPEED));
            double blockMovementLimit = profile.getSimulation().getBlockMovementLimit();
            if (blockMovementLimit >= 0.0D) {
                addGlobal(fields, "blockMovementLimit", blockMovementLimit);
                double error = profile.getSimulation().getLowestMatch();
                if (Double.isFinite(error) && error >= 0.0D && error < Double.MAX_VALUE)
                    addGlobal(fields, "blockMovementError", error);
            }
            addGlobal(fields, "forwardStrafe", forwardStrafe);
            addGlobal(fields, "inputDirectionSector", inputDirectionSector);
            boolean bedrock = profile.isBedrockPlayer();
            addGlobal(fields, "bedrockPlayer", bedrock);
            if (bedrock) addGlobal(fields, "horizontalRounding", movementData.getHorizontalRounding());
            addGlobal(fields, "clientProtocol", profile.getVersion() == null ? Integer.MAX_VALUE : profile.getVersion().getProtocolVersion());
            addGlobal(fields, "sinceCollideTicks", movementData.getSinceCollideTicks());
            addGlobal(fields, "clientTickTrans", clientTickTrans);
            addGlobal(fields, "recentPistonUpdate", actionData.hasRecentPistonUpdate(8 + clientTickTrans * 2));
            addGlobal(fields, "sincePredictUpwardsTicks", movementData.getSincePredictUpwardsTicks());
            addGlobal(fields, "underBoat", movementData.isUnderBoat());
            addGlobal(fields, "lastUnderBoat", movementData.isLastUnderBoat());
            addGlobal(fields, "waterPredictionActive", movementData.isWaterPredictionActive());
            if (movementData.isWaterPredictionActive()) {
                addGlobal(fields, "absoluteWaterLimit", true);
                addGlobal(fields, "waterImpulsesIncluded", true);
            }
            addGlobal(fields, "insideWater", movementData.isInsideWater());
            addGlobal(fields, "expectedWaterDeltaXZ", movementData.getExpectedWaterDeltaXZ());
            addGlobal(fields, "waterMomentumBonus", movementData.getWaterMomentumBonus());
            addGlobal(fields, "sinceRiptidingTicks", movementData.getSinceRiptidingTicks());
            addGlobal(fields, "riptideLevel", profile.getPredictionData().riptideLevel());
            addGlobal(fields, "dolphinGraceBoost", movementData.getDolphinGraceBoost());
            addGlobal(fields, "reelingIn", profile.getExempt().isReelingIn());
            addGlobal(fields, "rodSelf", profile.getRodData().isSelf());
            addGlobal(fields, "takingVelocity", velocityData.isTakingVelocity());
            addGlobal(fields, "totalHorizontalVelocity", velocityData.getTotalHorizontalVelocity());
            addGlobal(fields, "soulSpeedLevel", SpeedUtilities.getSoulSpeedLevel(profile));
            addGlobal(fields, "movingOnSoulBlocksTicks", movementData.getMovingOnSoulBlocksTicks());
            addGlobal(fields, "colliding", movementData.isColliding());
            addGlobal(fields, "movementSpeedAttribute", SpeedUtilities.getMovementSpeedAttribute(profile));
            addGlobal(fields, "sincePredictUpwardsTicksWithoutMaterial", movementData.getSincePredictUpwardsTicksWithoutMaterial());
            addGlobal(fields, "sinceMovingOnIceTicks", movementData.getSinceMovingOnIceTicks());
            addGlobal(fields, "sinceMovingOnSlimeTicks", movementData.getSinceMovingOnSlimeTicks());
            addGlobal(fields, "cancelledBlockPlacement", profile.getActionData().hasRecentCancelledSolidBlockPlacement(10 + clientTickTrans * 2));
            addGlobal(fields, "jumpBoostLevel", SpeedUtilities.getJumpBoostPotionLevel(profile));
            addGlobal(fields, "speedLevel", SpeedUtilities.getSpeedPotionLevel(profile));
            addGlobal(fields, "lastFallDistance", movementData.getLastFallDistance());
            addGlobal(fields, "hasSpeed", potionData.isHasSpeed());
            addGlobal(fields, "nearBoat", movementData.isNearBoat());
            addGlobal(fields, "sinceSpeedPotionEffectTicks", movementData.getSinceSpeedPotionEffectTicks());
            addGlobal(fields, "velocityH", velocityData.getVelocityH());
            addGlobal(fields, "velocityTicks", velocityData.getVelocityTicks());
            addGlobal(fields, "explosionH", explosionH);
            addGlobal(fields, "sincePredictDownwardsTicks", movementData.getSincePredictDownwardsTicks());
            addGlobal(fields, "sincePredictDownwardsTicksWithoutMaterial", movementData.getSincePredictDownwardsTicksWithoutMaterial());
            addGlobal(fields, "hasPostElytraMomentum", movementData.hasPostElytraMomentum());
            addGlobal(fields, "postElytraSpeedAllowance", movementData.getPostElytraSpeedAllowance());
            addGlobal(fields, "postElytraCarryX", movementData.getPostElytraCarryX());
            addGlobal(fields, "postElytraCarryY", movementData.getPostElytraCarryY());
            addGlobal(fields, "postElytraCarryZ", movementData.getPostElytraCarryZ());
            addGlobal(fields, "sprinting", actionData.isSprinting());
            addGlobal(fields, "movementSpeedMin", SpeedUtilities.getMinMovementSpeedGround(profile));
            addGlobal(fields, "movementSpeedScale", SpeedUtilities.getMovementScaleGround(profile));
            addGlobal(fields, "groundAttributeBonus", SpeedUtilities.getGroundAttributeBonus(profile));
            addGlobal(fields, "groundPotionBonus", SpeedUtilities.getGroundPotionBonus(profile));
            addGlobal(fields, "groundComboBonus", SpeedUtilities.getGroundAttributePotionBonus(profile));
            addGlobal(fields, "airAttributeBonus", SpeedUtilities.getAirAttributeBonus(profile));
            addGlobal(fields, "airPotionBonus", SpeedUtilities.getAirPotionBonus(profile));
            addGlobal(fields, "airComboBonus", SpeedUtilities.getAirAttributePotionBonus(profile));
            addGlobal(fields, "velocityV", velocityData.getVelocityV());
            addGlobal(fields, "nearStepMaterial", movementData.isNearStepMaterial());

        }
        {

            double deltaX = movementData.getDeltaX(), deltaZ = movementData.getDeltaZ();
            double lastDeltaX = movementData.getLastDeltaX(), lastDeltaZ = movementData.getLastDeltaZ();
            float yaw = rotationData.getYaw();
            MovementPredictionUtil.DirectionalMovement velocityDirection =
                MovementPredictionUtil.predictDirectionalMovement(deltaX, deltaZ, yaw);
            double groundFriction = movementData.isLastOnGround() ? movementData.getLastFrictionFactor() * 0.91D : 0.91D;
            if (!Double.isFinite(groundFriction) || groundFriction <= 0.0D || groundFriction > 1.0D) groundFriction = 0.91D;
            double groundInputX = deltaX - lastDeltaX * groundFriction;
            double groundInputZ = deltaZ - lastDeltaZ * groundFriction;
            double airInputX = deltaX - lastDeltaX * 0.91D;
            double airInputZ = deltaZ - lastDeltaZ * 0.91D;
            MovementPredictionUtil.DirectionalMovement groundInputDirection = MovementPredictionUtil.predictDirectionalMovement(groundInputX, groundInputZ, yaw);
            MovementPredictionUtil.DirectionalMovement airInputDirection = MovementPredictionUtil.predictDirectionalMovement(airInputX, airInputZ, yaw);

            int sinceVehicleTicks = profile.getVehicleData().getSinceVehicleTicks();

            addGlobal(fields, "packetNotMoving", !movementData.isPacketMoving());
            addGlobal(fields, "noDirectionalMovement", !velocityDirection.isMoving());
            addGlobal(fields, "nearWater", movementData.isNearWater());
            addGlobal(fields, "nearWebs", movementData.isNearWebs());
            addGlobal(fields, "nearClimbable", movementData.isNearClimbable());
            addGlobal(fields, "onIce", movementData.isOnIce());
            addGlobal(fields, "onSlime", movementData.isOnSlime());
            addGlobal(fields, "onSoulSand", movementData.isOnSoulSand());
            addGlobal(fields, "onHoney", movementData.isOnHoney());
            addGlobal(fields, "nearWall", movementData.isNearWall());
            addGlobal(fields, "underblock", movementData.isUnderblock());
            addGlobal(fields, "riptiding", movementData.isRiptiding());
            addGlobal(fields, "bouncingOnSlime", profile.isBouncingOnSlime());
            addGlobal(fields, "insideVehicle", profile.getPlayer() != null && profile.getPlayer().isInsideVehicle());
            addGlobal(fields, "deltaX", deltaX);
            addGlobal(fields, "deltaZ", deltaZ);
            addGlobal(fields, "deltaXZ", movementData.getDeltaXZ());
            addGlobal(fields, "lastDeltaX", lastDeltaX);
            addGlobal(fields, "lastDeltaZ", lastDeltaZ);
            addGlobal(fields, "lastFrictionFactor", movementData.getLastFrictionFactor());
            addGlobal(fields, "yaw", yaw);
            addGlobal(fields, "deltaYaw", rotationData.getDeltaYaw());
            addGlobal(fields, "yawAccel", rotationData.getYawAccel());
            addGlobal(fields, "lastYaw", rotationData.getLastYaw());
            addGlobal(fields, "baseSpeed", MathUtil.getBaseSpeed_2(profile.getPlayer()));
            addGlobal(fields, "packetMoving", movementData.isPacketMoving());
            addGlobal(fields, "lastOnGround", movementData.isLastOnGround());
            addGlobal(fields, "clientGroundTicks", movementData.getClientGroundTicks());
            addGlobal(fields, "serverGroundTicksPlus", movementData.getServerGroundTicksPlus());
            addGlobal(fields, "lastSprinting", actionData.isLastSprinting());
            addGlobal(fields, "largeTurn", rotationData.getDeltaYaw() > 45.0F || rotationData.getYawAccel() > 60.0F
                || MovementPredictionUtil.yawDifference(yaw, rotationData.getLastYaw()) > 45.0D);
            addGlobal(fields, "groundInputXZ", Math.hypot(groundInputX, groundInputZ));
            addGlobal(fields, "airInputX", airInputX);
            addGlobal(fields, "airInputZ", airInputZ);
            addGlobal(fields, "airInputXZ", Math.hypot(airInputX, airInputZ));
            addDirection(fields, "velocityDirection", velocityDirection);
            addDirection(fields, "groundInputDirection", groundInputDirection);
            addDirection(fields, "airInputDirection", airInputDirection);

        }
        {


        }
        {

            int ghostLiquidWebTicks = Math.min(profile.getBlockProcessor().getLastGhostLiquidWebTick(),
                profile.getBlockProcessor().getLastPendingPhysicsPlaceTick());
            addGlobal(fields, "deltaY", movementData.getDeltaY());
            addGlobal(fields, "airSpeedMultiplier", SpeedUtilities.getPotionSpeedAirMultiplier(profile));
            addGlobal(fields, "nearBed", movementData.isNearBed());
            addGlobal(fields, "chunkNotLoaded", !CollisionUtils.isChunkLoaded(movementData.getLocation()));
            addGlobal(fields, "sinceBubbleTicks", movementData.getSinceBubbleTicks());
            addGlobal(fields, "ghostLiquidWebTicks", ghostLiquidWebTicks);
            addGlobal(fields, "sinceNearSlimeTicks", movementData.getSinceNearSlimeTicks());
            addGlobal(fields, "sinceNearPistonTicks", movementData.getSinceNearPistonTicks());
            addGlobal(fields, "jumpMotion", MoveUtils.getJumpMotion(profile));
            addGlobal(fields, "sincePowderSnowTicks", movementData.getSincePowderSnowTicks());
            addGlobal(fields, "nearLava", movementData.isNearLava());

            addGlobal(fields, "climbing", movementData.isClimb());
            addGlobal(fields, "glidingOrRecentlyGlided25", movementData.isGlidingOrRecentlyGlided(25));
            addGlobal(fields, "nearShelfMushroom", movementData.isNearShelfMushroom());
            addGlobal(fields, "compatibility", compatibility);
            addGlobal(fields, "travelerBoots", travelerBoots);
            addGlobal(fields, "nearFence", movementData.isNearFence());

            addGlobal(fields, "lastNearWall", movementData.isLastNearWall());
            addGlobal(fields, "lastLastNearWall", movementData.isLastLastNearWall());

        }
        {

            boolean holdingBlock = Arrow.getInstance().getNmsManager().getNmsInstance()
                .getItemInMainHand(profile.getPlayer()).getType().isBlock()
                || Arrow.getInstance().getNmsManager().getNmsInstance()
                .getItemInOffHand(profile.getPlayer()).getType().isBlock();
            addGlobal(fields, "rodExempt", profile.getRodData().isRodExempt());
            addGlobal(fields, "nearGhast", movementData.isNearGhast());
            addGlobal(fields, "movingOnIce", movementData.getMovingOnIceTicks() > 0);
            addGlobal(fields, "movingOnSlime", movementData.getMovingOnSlimeTicks() > 0);
            addGlobal(fields, "holdingBlock", holdingBlock);
            addGlobal(fields, "elytraHorizontalMomentum", movementData.elytraHorizontalMomentum());
            addGlobal(fields, "velocity", velocityData.getVelocityTicks() <= 10);

        }
        {

            addGlobal(fields, "insideLiquid", movementData.isInsideLiquid());
            addGlobal(fields, "pistonUpdate", actionData.hasRecentPistonUpdate(5 + clientTickTrans * 2));
            addGlobal(fields, "airSpeedLimitBonus", SpeedUtilities.getAirSpeedLimitBonus(profile));
            addGlobal(fields, "groundSpeedLimitBonus", SpeedUtilities.getGroundSpeedLimitBonus(profile));
            addGlobal(fields, "velocityVertical", velocityData.getTotalVerticalVelocity());
            addGlobal(fields, "playerFallDistance", profile.getPlayer().getFallDistance());

            addGlobal(fields, "customAirTicks", movementData.getCustomAirTicks());
            addGlobal(fields, "sinceLastSprintingTicks", actionData.getSinceLastSprintingTicks());

            addGlobal(fields, "lastLastSprinting", actionData.isLastLastSprinting());

        }
        {

            double deltaX = movementData.getPostElytraAdjustedDeltaX();
            double deltaY = movementData.getPostElytraAdjustedDeltaY();
            double deltaZ = movementData.getPostElytraAdjustedDeltaZ();
            double deltaXZ = Math.hypot(deltaX, deltaZ);
            double lastDeltaXZ = Math.hypot(movementData.getPostElytraAdjustedLastDeltaX(),
                movementData.getPostElytraAdjustedLastDeltaZ());
            double velocityH = velocityData.getTotalHorizontalVelocity();
            boolean clientGround = movementData.isOnGround();
            boolean serverGround = movementData.isServerGround();
            boolean sprinting = actionData.isSprinting();

            boolean velocity = velocityData.isTakingVelocity() || velocityData.getVelocityTicks() <= 1;
            String invalidReason = speedBInvalidReason(profile, movementData, velocity);
            boolean recentAttack = profile.getCombatData().getAttackedTicks() <= 3
                && profile.getCombatData().getTarget() != -696969;
            int placementSyncTicks = 4 + clientTickTrans;
            boolean recentUnderPlace = actionData.getLastBlockPlaceAttemptTicks() <= placementSyncTicks
                || actionData.hasRecentConfirmedUnderPlace(placementSyncTicks + 4);
            float movementSpeed = (float) SpeedUtilities.getMovementSpeedAttribute(profile);
            if (!Float.isFinite(movementSpeed) || movementSpeed <= 0.0F) movementSpeed = 0.1F;
            float yaw = rotationData.getYaw();
            float jumpYawRadians = yaw * (float) (Math.PI / 180.0);
            float flyingYawRadians = yaw * (float) Math.PI / 180.0F;
            int swiftSneakLevel = swiftSneakLevel(profile);
            boolean decelerationExempt = movementData.isNearWater() || movementData.isNearLava()
                || movementData.isNearWebs() || movementData.isNearClimbable() || profile.isBouncingOnSlime();
            int ghostLiquidWebTicks = Math.min(profile.getBlockProcessor().getLastGhostLiquidWebTick(),
                profile.getBlockProcessor().getLastPendingPhysicsPlaceTick());

            addGlobal(fields, "ghostLiquidWebExempt", ghostLiquidWebTicks < 10 + (clientTickTrans * 4));

            addGlobal(fields, "postElytraAdjustedLastDeltaXZ", lastDeltaXZ);

            addGlobal(fields, "accel", Math.abs(deltaXZ - lastDeltaXZ));

            addGlobal(fields, "movingTicks", movementData.getMovingTicks());

            addGlobal(fields, "serverSprinting", profile.getPlayer().isSprinting());
            addGlobal(fields, "modernMovement", profile.getVersion().isNewerThan(ClientVersion.V_1_12_2));
            addGlobal(fields, "wasOnBoat", movementData.isLastOnBoat());
            addGlobal(fields, "wasWasOnBoat", movementData.isLastLastOnBoat());
            addGlobal(fields, "lastLastOnGround", movementData.isLastLastOnGround());
            addGlobal(fields, "speedBVelocity", velocity);
            addGlobal(fields, "sneaking", actionData.isSneaking());
            addGlobal(fields, "modernSwiftSneak", profile.getVersion().isNewerThanOrEquals(ClientVersion.V_1_19));
            addGlobal(fields, "valid", invalidReason == null);
            addGlobal(fields, "recentAttack", recentAttack);
            addGlobal(fields, "recentUnderPlace", recentUnderPlace);
            addGlobal(fields, "decelerationExempt", decelerationExempt);
            addGlobal(fields, "swiftSneakLevel", swiftSneakLevel);
            addGlobal(fields, "sinceSneakingTicks", actionData.getSinceSneakingTicks());

            addGlobal(fields, "sinceOnBoatTicks", movementData.getSinceOnBoatTicks());
            addGlobal(fields, "movingUnderblockTicks", movementData.getMovingUnderblockTicks());

            addGlobal(fields, "movingOnHoneyTicks", movementData.getMovingOnHoneyTicks());
            addGlobal(fields, "attackedTicks", profile.getCombatData().getAttackedTicks());
            addGlobal(fields, "lastNearEdgeTicks", movementData.getLastNearEdgeTicks());

            addGlobal(fields, "movementSpeed", movementSpeed);

            addGlobal(fields, "frictionFactor", movementData.getFrictionFactor());
            addGlobal(fields, "yawSinJump", MathHelper.sin(jumpYawRadians));
            addGlobal(fields, "yawCosJump", MathHelper.cos(jumpYawRadians));
            addGlobal(fields, "yawSinFlying", MathHelper.sin(flyingYawRadians));
            addGlobal(fields, "yawCosFlying", MathHelper.cos(flyingYawRadians));

            addGlobal(fields, "invalidReason", invalidReason == null ? "none" : invalidReason);

        }
        {

            int ghostTicks = Math.min(profile.getBlockProcessor().getLastGhostLiquidWebTick(),
                    profile.getBlockProcessor().getLastPendingPhysicsPlaceTick());
            double deltaY = movementData.getDeltaY();
            double lastDeltaY = movementData.getLastDeltaY();
            double deltaXZ = movementData.getDeltaXZ();
            double lastDeltaXZ = movementData.getLastDeltaXZ();
            double jumpStart = MoveUtils.getJumpMotion(profile);
            boolean levitationExempt = movementData.getSinceLevitationEffectTicks() < 20
                    && potionData.getLevitationTicks() > 0;

            addGlobal(fields, "recentDamage", profile.getDamageData().hasAnyCause(FLY_B_IGNORED_CAUSES, 6 + clientTickTrans * 2));

            addGlobal(fields, "underPlace", actionData.hasRecentConfirmedUnderPlace(5 + clientTickTrans * 2));

            addGlobal(fields, "recentWater", movementData.getSinceNearWaterTicks() < 15 + clientTickTrans * 2);

            addGlobal(fields, "predictUpwards", movementData.getSincePredictUpwardsTicks() < 10);
            addGlobal(fields, "predictDownwards", movementData.getSincePredictDownwardsTicks() < 10);
            addGlobal(fields, "recentBubble", movementData.getSinceBubbleTicks() < 10 + clientTickTrans * 2);

            addGlobal(fields, "ghostPhysics", ghostTicks < 3 + clientTickTrans * 4);
            addGlobal(fields, "recentGhostBlock", movementData.getSinceOnGhostBlock() < 15 + clientTickTrans);

            addGlobal(fields, "lastDeltaY", lastDeltaY);
            addGlobal(fields, "jumpStart", jumpStart);
            addGlobal(fields, "verticalVelocity", velocityData.getTotalVerticalVelocity());

            addGlobal(fields, "lastDeltaXZ", lastDeltaXZ);

            addGlobal(fields, "levitationAmplifier", potionData.getLevitationAmplifier());

            addGlobal(fields, "hasSlowFalling", potionData.isHasSlowFalling());
            addGlobal(fields, "hasLevitation", potionData.isHasLevitation());

            addGlobal(fields, "levitationExempt", levitationExempt);

        }
        {

            addGlobal(fields, "ladderTicks", movementData.getLadderTicks());
            addGlobal(fields, "expected", profile.isBedrockPlayer() ? 0.21D : 0.11760000228885D);

            addGlobal(fields, "exempt", profile.shouldCancel() || profile.getPlayer().isDead()
                    || !profile.isExempt().isRespawned()
                    || movementData.getSinceTeleportTicks() <= 2 || profile.isExempt().isTeleports()
                    || profile.isBouncingOnSlime() || movementData.isNearWater()
                    || velocityData.getTotalVerticalVelocity() > 0.0D
                    || movementData.isGlidingOrRecentlyGlided(30) || profile.getPlayer().isInsideVehicle()
                    || movementData.isNearShulker() || movementData.isNearShulkerBox() || movementData.isNearBubble()
                    || movementData.getSincePowderSnowTicks() < 5 || movementData.getLadderTicks() < 10
                    || movementData.isOnGround() || movementData.isLastOnGround()
                    || movementData.getSinceLevitationEffectTicks() < 10 && potionData.getLevitationTicks() > 0);

        }
        {
            double deltaY = movementData.getDeltaY();
            boolean onGround = movementData.isOnGround();
            double lastDeltaY = Double.isFinite(movementData.getLastDeltaY()) ? movementData.getLastDeltaY() : 0.0D;
            double normalPrediction;
            if (onGround) normalPrediction = 0.0D;
            else if (movementData.isLastOnGround() && deltaY > 0.0D) normalPrediction = 0.42D + potionData.getJumpAmplifier() * 0.1D;
            else {
                double gravity = potionData.isHasSlowFalling() ? 0.01D : 0.08D;
                normalPrediction = (lastDeltaY - gravity) * 0.9800000190734863D;
                if (potionData.isHasSlowFalling() && normalPrediction < -0.125D) normalPrediction = -0.125D;
                if (normalPrediction < -3.92D) normalPrediction = -3.92D;
                if (!Double.isFinite(normalPrediction)) normalPrediction = 0.0D;
            }
            GravityUtility.PredictionResult predictionResult = GravityUtility.selectGravityPrediction(
                    profile, movementData, actionData, normalPrediction, !onGround);
            double prediction = predictionResult.prediction;
            double totalUp = Math.abs(deltaY - prediction);

            double pingMs = Math.max(0.0D, connectionData.getTransPing());
            boolean reset = GravityUtility.isCommonGravityExempt(profile, movementData, "GravityA")
                    || movementData.isNearShelfMushroom() || movementData.isNearDripLeaf();
            boolean microFallException = totalUp == 0.2268933260512424D
                    && deltaY == -0.07840000152587834D && !onGround
                    && movementData.getSincePredictDownwardsTicksWithoutMaterial() < 8;

            if (movementData.getLiquidData().active()) {
                addGlobal(fields, "liquidGravityTolerance", movementData.getLiquidData().tolerance);
                normalPrediction = movementData.getLiquidData().passive;
            }
            addGlobal(fields, "gravityAReset", reset);

            addGlobal(fields, "gravityAPrediction", prediction);
            addGlobal(fields, "gravityANormalPrediction", normalPrediction);
            addGlobal(fields, "gravityAPredictionType", predictionResult.type);
            addGlobal(fields, "pingMs", pingMs);

            addGlobal(fields, "serverYGround", movementData.isServerYGround());
            addGlobal(fields, "positionYGround", movementData.isPositionYGround());

            addGlobal(fields, "microFallException", microFallException);

        }
        {
            double deltaY = movementData.getDeltaY();
            double lastDeltaY = movementData.getLastDeltaY();
            boolean clientGround = movementData.isOnGround();
            boolean velocityDecay = velocityData.isTakingVelocity()
                    && velocityData.getVelocityTicks() <= 6;
            boolean exempt = GravityUtility.isCommonGravityExempt(profile, movementData, "GravityB");
            boolean legacyTower = GravityUtility.isLegacyTower(profile, movementData, deltaY);
            double normalPrediction = (lastDeltaY - 0.08D) * 0.9800000190734863D;
            GravityUtility.PredictionResult predictionResult = GravityUtility.selectGravityPrediction(
                    profile, movementData, actionData, normalPrediction, true);
            boolean decayExempt = movementData.getSincePredictUpwardsTicks() < 10
                    || movementData.getSincePredictDownwardsTicks() < 10;
            String mode = exempt ? "reset" : legacyTower ? "keep"
                    : velocityDecay || (clientGround && !movementData.getLiquidData().active()) ? "decaySmall" : decayExempt ? "decayExempt" : "evaluate";

            addGlobal(fields, "gravityBMode", mode);

            addGlobal(fields, "gravityBPrediction", predictionResult.prediction);
            addGlobal(fields, "gravityBNormalPrediction", movementData.getLiquidData().active()
                    ? movementData.getLiquidData().passive : normalPrediction);
            addGlobal(fields, "gravityBPredictionType", predictionResult.type);
            addGlobal(fields, "jumpStartExempt", Math.abs(deltaY - MoveUtils.getJumpMotion(profile)) <= 1.0E-9D);

        }
        {
            double deltaY = movementData.getDeltaY();
            double lastDeltaY = movementData.getLastDeltaY();
            boolean clientGround = movementData.isOnGround();
            double jumpStart = MoveUtils.getJumpMotion(profile);
            double normalPred1 = (lastDeltaY - 0.08D) * 0.9800000190734863D;
            if (Math.abs(normalPred1) < 0.005D) normalPred1 = 0.0D;
            GravityUtility.PredictionResult pred1 = GravityUtility.selectGravityPrediction(
                    profile, movementData, actionData, normalPred1, true);
            double normalPred2 = (normalPred1 - 0.08D) * 0.9800000190734863D;
            if (Math.abs(normalPred2) < 0.005D) normalPred2 = 0.0D;
            GravityUtility.PredictionResult pred2 = GravityUtility.selectGravityPrediction(
                    profile, movementData, actionData, normalPred2, true);
            boolean exempt = profile.getTick() < 120
                    || GravityUtility.isCommonGravityExempt(profile, movementData, "GravityC", true)
                    || movementData.getMovingOnIceTicks() > 0 || movementData.isNearWall() || movementData.isNearPane();
            String mode = exempt ? "reset" : "evaluate";
            double off1 = Math.abs(deltaY - pred1.prediction);
            double off2 = Math.abs(deltaY - pred2.prediction);

            addGlobal(fields, "gravityCMode", mode);
            if (movementData.getLiquidData().active()) {
                normalPred1 = normalPred2 = movementData.getLiquidData().passive;
            }
            addGlobal(fields, "normalPred1", normalPred1);
            addGlobal(fields, "normalPred2", normalPred2);
            addGlobal(fields, "prediction1", pred1.prediction);
            addGlobal(fields, "prediction2", pred2.prediction);
            addGlobal(fields, "predictionType1", pred1.type);
            addGlobal(fields, "predictionType2", pred2.type);

            addGlobal(fields, "jumpAmplifier", potionData.getJumpAmplifier());
            addGlobal(fields, "y", movementData.getLocation() == null ? 0.0D : movementData.getLocation().getY());

            addGlobal(fields, "legacyTower", GravityUtility.isLegacyTower(profile, movementData, deltaY));
            Object damageCause = profile.getDamageData().getLastCause();
            addGlobal(fields, "damageCause", damageCause == null ? "No" : damageCause.toString());
            addGlobal(fields, "offset", Math.min(off1, off2));

        }
        {
            double deltaY = movementData.getDeltaY();
            double motion = MoveUtils.getJumpMotion(profile);
            double maxJumpHeight = movementData.isOnHoney() ? motion * 0.5D : motion;
            boolean skip = movementData.isNearBoat() && (deltaY > 0.0D || movementData.getLastDeltaY() > 0.0D)
                    && deltaY < 0.7D && movementData.getLastDeltaY() < 0.7D
                    || profile.getActionData().hasRecentCancelledSolidBlockPlacement(12 + clientTickTrans * 2)
                    || profile.getBlockProcessor().isUnderGhostBlock()
                    || Math.min(profile.getBlockProcessor().getLastGhostLiquidWebTick(), profile.getBlockProcessor().getLastPendingPhysicsPlaceTick())
                    < 10 + clientTickTrans * 4
                    || profile.shouldCancel() || movementData.getSinceTeleportTicks() <= 2 || profile.isExempt().isTeleports()
                    || !profile.isExempt().isRespawned()
                    || actionData.hasRecentConfirmedUnderPlace(6 + clientTickTrans * 2)
                    || profile.isBouncingOnSlime() || profile.getPlayer().isInsideVehicle()
                    || profile.getVehicleData().getSinceVehicleTicks() <= 4 || movementData.isNearWater() || movementData.isNearLava()
                    || movementData.isNearWebs() || movementData.isNearWall() || movementData.isNearBuggyBlock() || movementData.isNearBed()
                    || movementData.isNearShulker() || movementData.isNearShulkerBox() || movementData.isNearShelfMushroom()
                    || movementData.isUnderblock() || movementData.getMovingUnderblockTicks() > 0 || movementData.isOnSlime()
                    || movementData.getNearbyBlocksResult() != null && movementData.getNearbyBlocksResult().getBlockTypes().stream()
                    .anyMatch(material -> MaterialType.isMaterial(material.name(), MaterialType.BERRIES))
                    || movementData.getSinceRiptidingTicks() < 20 || velocityData.isTakingVelocity()
                    || profile.getExempt().isReelingIn() || movementData.getSincePredictUpwardsTicks() < 20 + clientTickTrans * 2
                    || movementData.getSincePredictDownwardsTicks() < 20 + clientTickTrans * 2
                    || movementData.getSincePredictUpwardsTicksWithoutMaterial() < 10 + clientTickTrans * 2
                    || movementData.isGlidingOrRecentlyGlided(30);

            addGlobal(fields, "motionASkip", skip);

            addGlobal(fields, "motionAMaxJumpHeight", maxJumpHeight);
            addGlobal(fields, "motionAJumpMotion", motion);
            addGlobal(fields, "skipLowerJumpRule", profile.getDamageData().hasAnyCause(
                    MOTION_A_IGNORED_CAUSES, 6 + clientTickTrans * 2));

        }
        {

            String mode = "none";
            if (profile.shouldCancel() || profile.isBouncingOnSlime() || movementData.isOnSlime()
                    || movementData.getMovingUnderblockTicks() > 0 || movementData.getSinceTeleportTicks() <= 2
                    || profile.isExempt().isTeleports() || movementData.isUnderblock() || movementData.isNearBed()
                    || movementData.isOnBoat() || movementData.isNearWebs() || movementData.isNearWater() || movementData.isNearLava()
                    || movementData.isNearClimbable() || movementData.isGlidingOrRecentlyGlided(30)
                    || profile.getActionData().hasRecentCancelledSolidBlockPlacement(12 + clientTickTrans * 2)
                    || velocityData.isTakingVelocity() && velocityData.getVelocityTicks() < 10
                    || profile.getPlayer().isInsideVehicle()) mode = "reset";
            else if (movementData.getSincePredictUpwardsTicks() < 10) mode = "decreaseHalf";

            addGlobal(fields, "motionDExemptionMode", mode);

        }
        {

            boolean reset = profile.shouldCancel() || movementData.getSinceTeleportTicks() <= 2 || profile.isExempt().isTeleports()
                    || profile.isBouncingOnSlime() || movementData.isOnSlime() || movementData.isNearShulker()
                    || movementData.isNearShulkerBox() || profile.getPlayer().isInsideVehicle()
                    || movementData.getSincePredictUpwardsTicks() < 10 || movementData.isNearClimbable()
                    || movementData.isUnderblock() || movementData.isNearBed() || movementData.isGlidingOrRecentlyGlided(30)
                    || movementData.isNearWall();
            CollisionUtils.NearbyBlocksResult nearby = movementData.getNearbyBlocksResult();
            if (!reset && nearby != null) {
                reset = nearby.getBlockTypes().stream()
                        .anyMatch(material -> MaterialType.isMaterial(material.name(), MaterialType.BERRIES));
            }
            boolean skip = profile.getActionData().hasRecentCancelledSolidBlockPlacement(10 + clientTickTrans * 4)
                    || actionData.getLastConfirmedUnderBreakTicks() < 5 + clientTickTrans * 2
                    || actionData.getLastConfirmedUnderPlaceTicks() < 5 + clientTickTrans * 2;
            boolean resetThirdBuffer = movementData.getSincePredictUpwardsTicks() < 10 + clientTickTrans * 2
                    || movementData.getSincePredictUpwardsTicksWithoutMaterial() < 10 + clientTickTrans * 2;

            addGlobal(fields, "motionBMode", reset ? "resetAll" : skip ? "skip" : "evaluate");
            addGlobal(fields, "locationY", profile.getPlayer().getLocation().getY());
            addGlobal(fields, "fallDistance", movementData.getFallDistance());
            addGlobal(fields, "environmentExempt", movementData.isNearWater() || movementData.isNearLava() || movementData.isNearWebs());

            addGlobal(fields, "standingOnHoney", CollisionUtils.isStandingOnMaterial(
                    movementData.getLocation(), movementData.getNearbyBlocksResult(), MaterialType.HONEY));
            addGlobal(fields, "horizontalVelocity", velocityData.getTotalHorizontalVelocity());

            addGlobal(fields, "slimeTicks", movementData.getSlimeTicks());
            addGlobal(fields, "resetThirdBuffer", resetThirdBuffer);

        }
        {

            boolean noLocation = movementData.getLocation() == null;

            addGlobal(fields, "positionPacket", packetType.equals(PacketType.Play.Client.PLAYER_POSITION)
                    || packetType.equals(PacketType.Play.Client.PLAYER_POSITION_AND_ROTATION));

            addGlobal(fields, "startup", profile.getTick() < 60);
            addGlobal(fields, "nearShulkerBox", movementData.isNearShulkerBox());
            addGlobal(fields, "nearShulker", movementData.isNearShulker());
            addGlobal(fields, "noLocation", noLocation);
            addGlobal(fields, "underPlaceSupport", actionData.hasRecentUnderPlaceSupport(10 + clientTickTrans * 2));
            addGlobal(fields, "towerBlockPlace", actionData.hasRecentTowerBlockPlace(10 + clientTickTrans * 2, 2 + clientTickTrans));
            addGlobal(fields, "ghostPhysicsTicks", Math.min(profile.getBlockProcessor().getLastGhostLiquidWebTick(),
                    profile.getBlockProcessor().getLastPendingPhysicsPlaceTick()));

            addGlobal(fields, "powderSnow", movementData.getSincePowderSnowTicks() < 10);
            addGlobal(fields, "customInAir", movementData.isCustomInAir());

        }
        {

            addGlobal(fields, "moving", movementData.isMoving());

            addGlobal(fields, "nearEdge", CollisionUtils.isNearEdge(movementData.getLocation()));

            addGlobal(fields, "transPing", connectionData.getTransPing());
            addGlobal(fields, "dropTransTime", connectionData.getDropTransTime());

            addGlobal(fields, "horizontalVelocitySustain", velocityData.getTotalHorizontalVelocitySustain());
            addGlobal(fields, "stackedHorizontalVelocity", velocityData.getStackedHorizontalVelocity());
            addGlobal(fields, "verticalVelocitySustain", velocityData.getTotalVerticalVelocitySustain());
            addGlobal(fields, "stackedVerticalVelocity", velocityData.getStackedVerticalVelocity());

            addGlobal(fields, "underBreak", actionData.hasRecentConfirmedUnderBreak(5 + clientTickTrans * 2));
            addGlobal(fields, "groundBTowerBlockPlace", actionData.hasRecentTowerBlockPlace(5 + clientTickTrans * 2, 2 + clientTickTrans));

        }
        {
            int serverAirTicks = movementData.getCustomAirTicks();
            int clientAirTicks = movementData.getClientAirTicks();

            double velocitySustainV = velocityData.getTotalVerticalVelocitySustain();
            double velocityStackedV = velocityData.getStackedVerticalVelocity();
            double velocityTotalV = velocityData.getTotalVerticalVelocity();
            double velocityTotalH = velocityData.getTotalHorizontalVelocity();
            double deltaY = movementData.getDeltaY();
            double lastDeltaY = movementData.getLastDeltaY();
            double fallDistance = profile.getPlayer().getFallDistance();
            double deltaXZ = movementData.getDeltaXZ();
            boolean hasJumpBoost = SpeedUtilities.getJumpBoostPotionLevel(profile) > 0;
            double jumpLevel = hasJumpBoost
                    ? potionData.getPotionEffectLevel(PotionType.JUMP_BOOST) + 4 + potionData.getJumpAmplifier() : 0.0D;
            int sinceNearPistonTicks = movementData.getSinceNearPistonTicks();
            int sinceNearSlimeTicks = movementData.getSinceNearSlimeTicks();
            int ghostLiquidWebTicks = Math.min(profile.getBlockProcessor().getLastGhostLiquidWebTick(),
                    profile.getBlockProcessor().getLastPendingPhysicsPlaceTick());
            CollisionUtils.NearbyBlocksResult nearbyBlocks = movementData.getNearbyBlocksResult();
            boolean nearBerries = nearbyBlocks != null && nearbyBlocks.getBlockTypes().stream()
                    .anyMatch(material -> MaterialType.isMaterial(material.name(), MaterialType.BERRIES));
            boolean yLevelBelowBedrock = PacketEvents.getAPI().getServerManager().getVersion()
                    .isNewerThanOrEquals(ServerVersion.V_1_18)
                    ? movementData.getLocation().getY() < -64 : movementData.getLocation().getY() < 0;

            addGlobal(fields, "geyserPushed", profile.getGeysersTracker().isBeingPushed());

            addGlobal(fields, "nearHoney", movementData.isNearHoney());

            addGlobal(fields, "sinceNearGhastTicks", movementData.getSinceNearGhastTicks());
            addGlobal(fields, "extendedMomentum", movementData.hasExtendedMomentum());
            addGlobal(fields, "slowFallingActive", potionData.getSlowFallingTicks() > 0);
            addGlobal(fields, "sinceSlowFallingEffectTicks", movementData.getSinceSlowFallingEffectTicks());

            addGlobal(fields, "onTopOfWater", movementData.isOnTopOfWater());
            addGlobal(fields, "sinceInsideWaterTicks", movementData.getSinceInsideWaterTicks());
            addGlobal(fields, "nearBerries", nearBerries);

            addGlobal(fields, "flyACancelledBlockPlacement", profile.getActionData().hasRecentCancelledSolidBlockPlacement(5 + clientTickTrans * 2));
            addGlobal(fields, "sinceUnderBreakTicks", actionData.getLastConfirmedUnderBreakTicks());

            addGlobal(fields, "sinceLevitationEffectTicks", movementData.getSinceLevitationEffectTicks());
            addGlobal(fields, "velocitySustainV", velocitySustainV);
            addGlobal(fields, "velocityStackedV", velocityStackedV);
            addGlobal(fields, "velocityTotalV", velocityTotalV);
            addGlobal(fields, "velocityTotalH", velocityTotalH);

            addGlobal(fields, "jumpLevel", jumpLevel);

            addGlobal(fields, "selfBowNoPunch", profile.getDamageData().isSelfBowNoPunch(serverAirTicks + 10 + clientTickTrans * 2));
            addGlobal(fields, "hasJumpBoost", hasJumpBoost);
            addGlobal(fields, "yLevelBelowBedrock", yLevelBelowBedrock);

            addGlobal(fields, "jumpAmplifierMath", 0.42D + ((potionData.getJumpAmplifier() + 1) * 0.1D));

        }
        {
            CustomLocation location = movementData.getLocation();
            String status = "sample";
            String waterMode = "NONE";
            String waterLocation = "unknown";
            boolean floorSupported = false;
            boolean floorUnknown = false;
            boolean immersed = (movementData.isInsideWater() || movementData.isInsideLiquid());
            boolean swimming = false;
            try { swimming = Arrow.getInstance().getNmsManager().getNmsInstance().isSwimming(profile.getPlayer()); }
            catch (Throwable ignored) { }
            if (location == null || location.getWorld() == null) {
                status = "clear";
            } else if (profile.shouldCancel() || movementData.isUnderblock() || movementData.isOnBoat()
                    || movementData.getSinceTeleportTicks() <= 2 || profile.isExempt().isTeleports() || swimming
                    || movementData.getSinceRiptidingTicks() < 5
                    || actionData.getLastConfirmedUnderPlaceTicks() < 5
                    || movementData.isNearBuggyBlock() || movementData.isGlidingOrRecentlyGlided(30)) {
                status = "skip";
            } else {
                World world = location.getWorld();
                int waterY = (int) Math.floor(location.getY() - 0.01D);
                double playerMinX = location.getX() - 0.30D, playerMaxX = location.getX() + 0.30D;
                double playerMinZ = location.getZ() - 0.30D, playerMaxZ = location.getZ() + 0.30D;
                int minX = (int) Math.floor(playerMinX), maxX = (int) Math.floor(playerMaxX);
                int minZ = (int) Math.floor(playerMinZ), maxZ = (int) Math.floor(playerMaxZ);
                String surface = null;
                for (int x = minX; x <= maxX && surface == null; x++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        if (!ChunkCache.get().isChunkLoaded(world, x >> 4, z >> 4)) continue;
                        Material material = ChunkCache.get().getBlock(world, x, waterY, z);
                        if (isWater(material) && Math.abs(location.getY() - (waterY + 1.0D)) <= 0.10D) {
                            surface = x + ", " + waterY + ", " + z;
                            break;
                        }
                    }
                }
                int feetY = (int) Math.floor(location.getY() + 0.05D);
                int torsoY = (int) Math.floor(location.getY() + 1.0D);
                String submerged = null;
                for (int x = minX; x <= maxX && submerged == null; x++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        if (!ChunkCache.get().isChunkLoaded(world, x >> 4, z >> 4)) continue;
                        Material feet = ChunkCache.get().getBlock(world, x, feetY, z);
                        Material torso = ChunkCache.get().getBlock(world, x, torsoY, z);
                        if (isWater(feet) && isWater(torso)) {
                            submerged = x + ", " + feetY + " -> " + torsoY + ", " + z;
                            break;
                        }
                    }
                }
                boolean waterCandidate = surface != null || submerged != null || movementData.isInsideWater();
                if (waterCandidate) {
                    double halfWidth = 0.30D, feetYValue = location.getY();
                    boolean unknown = false, supported = false;
                    int floorMinY = (int) Math.floor(feetYValue) - 1;
                    int floorMaxY = (int) Math.floor(feetYValue);
                    for (int x = (int) Math.floor(location.getX() - halfWidth); x <= (int) Math.floor(location.getX() + halfWidth) && !supported; x++) {
                        for (int z = (int) Math.floor(location.getZ() - halfWidth); z <= (int) Math.floor(location.getZ() + halfWidth) && !supported; z++) {
                            if (!ChunkCache.get().isChunkLoaded(world, x >> 4, z >> 4)) { unknown = true; continue; }
                            for (int y = floorMinY; y <= floorMaxY && !supported; y++) {
                                List<PEMaterials.CollisionBounds> bounds = ChunkCache.get().getCollisionBounds(world, x, y, z);
                                if (bounds == null) { unknown = true; continue; }
                                for (PEMaterials.CollisionBounds bound : bounds) {
                                    if (Math.abs(bound.maxY - feetYValue) <= 1.0E-5D
                                            && bound.maxX > location.getX() - halfWidth && bound.minX < location.getX() + halfWidth
                                            && bound.maxZ > location.getZ() - halfWidth && bound.minZ < location.getZ() + halfWidth) {
                                        supported = true;
                                        break;
                                    }
                                }
                            }
                        }
                    }
                    floorSupported = supported;
                    floorUnknown = !supported && unknown;
                    if (floorUnknown || !waterCandidate) status = "clear";
                    else if (floorSupported) status = "clear";
                    else if (surface != null) { waterMode = "SURFACE"; waterLocation = surface; }
                    else if (submerged != null || movementData.isInsideWater()) {
                        waterMode = "SUBMERGED";
                        waterLocation = submerged == null ? "inside water" : submerged;
                    } else status = "clear";
                } else status = "clear";
            }

            if (floorUnknown) status = "skip";
            addGlobal(fields, "motionEStatus", status);
            addGlobal(fields, "waterMode", waterMode);
            addGlobal(fields, "waterLocation", waterLocation);

            addGlobal(fields, "floorSupported", floorSupported);
            addGlobal(fields, "immersed", immersed);

        }
    }

    private static boolean isWater(Material material) {
        if (material == null) return false;
        String name = material.name();
        return name.equals("WATER") || name.equals("STATIONARY_WATER")
                || name.equals("LEGACY_WATER") || name.equals("LEGACY_STATIONARY_WATER");
    }

    private static void addDirection(JsonObject fields, String name,
                                     MovementPredictionUtil.DirectionalMovement direction) {
        addGlobal(fields, name + "Sector", direction.getSector().name());
        addGlobal(fields, name + "Moving", direction.isMoving());
        addGlobal(fields, name + "Forward", direction.isForward());
        addGlobal(fields, name + "SignedAngle", direction.getSignedAngle());
        addGlobal(fields, name + "AbsoluteAngle", direction.getAbsoluteAngle());
        addGlobal(fields, name + "Dot", direction.getDot());
        addGlobal(fields, name + "Cross", direction.getCross());
    }

    private static void addGlobal(JsonObject fields, String key, Object value) {
        JsonElement element = primitive(value);
        if (element != null && !fields.has(key)) fields.add(key, element);
    }

    private static JsonElement primitive(Object value) {
        if (value instanceof JsonElement) return ((JsonElement) value).deepCopy();
        if (value instanceof Boolean) return new JsonPrimitive((Boolean) value);
        if (value instanceof Number) {
            double number = ((Number) value).doubleValue();
            return Double.isFinite(number) ? new JsonPrimitive((Number) value) : null;
        }
        if (value instanceof Character || value instanceof String || value instanceof Enum<?>) {
            return new JsonPrimitive(String.valueOf(value instanceof Enum<?> ? ((Enum<?>) value).name() : value));
        }
        return null;
    }


    /** Local-only SpeedB inputs shared by the single movement packet snapshot. */


    private static String speedBInvalidReason(Profile profile, MovementData movementData, boolean velocity) {
        if (velocity) return "velocity";
        if (profile.getPlayer().getGameMode() == org.bukkit.GameMode.SPECTATOR) return "spectator";
        if (profile.getPlayer().isFlying()) return "flying";
        if (!profile.isExempt().isRespawned()) return "notRespawned";
        if (profile.isExempt().vehicle()) return "vehicle";
        if (movementData.getSinceTeleportTicks() <= 2 || profile.isExempt().isTeleports()) return "teleport";
        if (movementData.getSinceOnGhostBlock() <= 2) return "ghostBlock";
        if (movementData.getSinceGlidingTicks() < 30) return "gliding";
        if (movementData.getSinceRiptidingTicks() < 30) return "riptiding";
        if (movementData.isInsideLiquid() || movementData.getSinceInsideWaterTicks() <= 2) return "liquid";
        if (movementData.isNearBed()) return "bed";
        if (movementData.getSinceSlimeTicks() <= 3) return "slime";
        if (movementData.getSinceSoulTicks() <= 3) return "soulSand";
        if (movementData.isNearClimbable()) return "climbable";
        return movementData.getSinceNearPistonTicks() <= 3 ? "piston" : null;
    }

    private static int swiftSneakLevel(Profile profile) {
        if (!profile.getVersion().isNewerThanOrEquals(ClientVersion.V_1_19)) return 0;
        ItemStack leggings = profile.getPlayer().getInventory().getLeggings();
        if (leggings == null) return 0;
        int level = 0;
        for (Map.Entry<Enchantment, Integer> entry : leggings.getEnchantments().entrySet()) {
            Enchantment enchantment = entry.getKey();
            Integer enchantmentLevel = entry.getValue();
            if (enchantmentLevel != null && isSwiftSneak(enchantment)) level = Math.max(level, enchantmentLevel);
        }
        return Math.min(3, Math.max(0, level));
    }

    private static boolean isSwiftSneak(Enchantment enchantment) {
        if (enchantment == null) return false;
        try {
            Object key = Enchantment.class.getMethod("getKey").invoke(enchantment);
            if (isSwiftSneakIdentifier(key)) return true;
        } catch (ReflectiveOperationException ignored) { }
        try {
            Object name = Enchantment.class.getMethod("getName").invoke(enchantment);
            if (isSwiftSneakIdentifier(name)) return true;
        } catch (ReflectiveOperationException ignored) { }
        return isSwiftSneakIdentifier(enchantment);
    }

    private static boolean isSwiftSneakIdentifier(Object value) {
        return value != null && String.valueOf(value).toLowerCase(Locale.ROOT).contains("swift_sneak");
    }

    private static java.util.Set<EntityDamageEvent.DamageCause> buildIgnoredDamageCauses() {
        java.util.EnumSet<EntityDamageEvent.DamageCause> causes = java.util.EnumSet.noneOf(EntityDamageEvent.DamageCause.class);
        for (String name : new String[]{"VOID", "SUFFOCATION", "LIGHTNING", "CONTACT"}) {
            try { causes.add(EntityDamageEvent.DamageCause.valueOf(name)); }
            catch (IllegalArgumentException ignored) { }
        }
        return causes;
    }

    private static java.util.Set<EntityDamageEvent.DamageCause> buildMotionAIgnoredCauses() {
        java.util.EnumSet<EntityDamageEvent.DamageCause> causes = java.util.EnumSet.noneOf(EntityDamageEvent.DamageCause.class);
        for (String name : new String[]{"VOID", "POISON", "WITHER", "MAGIC", "SUFFOCATION", "LIGHTNING", "CONTACT", "CRAMMING", "WORLD_BORDER"}) {
            try { causes.add(EntityDamageEvent.DamageCause.valueOf(name)); }
            catch (IllegalArgumentException ignored) { }
        }
        return causes;
    }

    public void setCheckEnabled(String checkId, boolean enabled) {
        enabledChecks.addProperty(checkId, enabled);
    }

    public void register(String checkId, Consumer<MovementEngineClient.Flag> handler,
                         Consumer<JsonObject> resultHandler) {
        if (handler != null) flagHandlers.put(checkId, handler);
        if (resultHandler != null) resultHandlers.put(checkId, resultHandler);
    }

    public void setField(String key, Object value) {
        JsonElement element = primitive(value);
        if (element != null) sharedFields.add(key, element);
    }

    public Snapshot snapshot() {
        return new Snapshot(sharedFields.deepCopy(), enabledChecks.deepCopy(),
                Collections.unmodifiableMap(new LinkedHashMap<>(flagHandlers)),
                Collections.unmodifiableMap(new LinkedHashMap<>(resultHandlers)));
    }

    public static final class Snapshot {
        private final JsonObject sharedFields;
        private final JsonObject enabledChecks;
        private final Map<String, Consumer<MovementEngineClient.Flag>> flagHandlers;
        private final Map<String, Consumer<JsonObject>> resultHandlers;

        private Snapshot(JsonObject sharedFields, JsonObject enabledChecks,
                         Map<String, Consumer<MovementEngineClient.Flag>> flagHandlers,
                         Map<String, Consumer<JsonObject>> resultHandlers) {
            this.sharedFields = sharedFields;
            this.enabledChecks = enabledChecks;
            this.flagHandlers = flagHandlers;
            this.resultHandlers = resultHandlers;
        }

        public JsonObject toJson(Profile profile, PacketTypeCommon packetType) {
            JsonObject data = new JsonObject();
            data.addProperty("mode", "evaluate");
            data.addProperty("packetType", packetType.toString());
            JsonObject fields = new JsonObject();
            captureMovementInputs(profile, packetType, fields);
            for (Map.Entry<String, JsonElement> entry : sharedFields.entrySet()) {
                addGlobal(fields, entry.getKey(), entry.getValue());
            }
            data.add("fields", fields);
            data.add("enabledChecks", enabledChecks.deepCopy());
            return data;
        }

        public Consumer<MovementEngineClient.Flag> handler(String checkId) { return flagHandlers.get(checkId); }
        public Consumer<JsonObject> resultHandler(String checkId) { return resultHandlers.get(checkId); }
        public Iterable<String> checkIds() {
            java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>(enabledChecks.keySet());
            ids.addAll(flagHandlers.keySet());
            ids.addAll(resultHandlers.keySet());
            return ids;
        }
    }
}
