package me.arrow.utils;

import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import lombok.Getter;
import me.arrow.playerdata.cache.ChunkCache;
import me.arrow.managers.profile.Profile;
import me.arrow.utils.custom.CustomLocation;
import me.arrow.utils.custom.materials.MaterialType;
import me.arrow.utils.custom.materials.PEMaterials;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

import static me.arrow.utils.customutils.Math.MathUtil.floor;

/**
 * A small utility class to use for nearby blocks and such.
 * NOTE: You may notice that things in here seem overly
 * Complicated or way different than what you're usually
 * Supposed to do, The reason for it is to avoid certain method calls
 * And focus on perfomance more than anything, Due to collisions usually being heavy.
 */
public class CollisionUtils {

    private CollisionUtils() {
    }

    /*
    The exact amount that gives us whether or not the player is serverside onground by using the modulo operator.
    The math for this is

    location.getY() % SERVER_GROUND_DIVISOR
     */
    public static final double SERVER_GROUND_DIVISOR = .015625D;

    /*
    The exact horizontal expansion we need in order to get all the blocks near the player.
     */
    private static final double EXPAND_HORIZONTAL = .75D;

    /* Slightly expanded footprint for ceiling collision. */
    private static final double PLAYER_HALF_WIDTH = .300001D;

    /* Expand the search only. Side contact with a pillar must never count as footing. */
    private static final double GROUND_PLAYER_HALF_WIDTH = .3D;
    private static final double GROUND_OVERLAP_EPSILON = 1.0E-7D;
    private static final double GROUND_SEARCH_MARGIN = .1D;
    private static final double GROUND_SUPPORT_VERTICAL_TOLERANCE = .05D;
    private static final double GROUND_DESCENT_EPSILON = 1.0E-5D;
    /* Fences, walls, and closed gates have a collision top 1.5 blocks above their base. */
    private static final double MAX_SUPPORT_HEIGHT = 1.5D;

    /*
    The exact additional expansion we need in order to correctly account for blocks on top and below.
     */
    //private static final double EXPAND_ADDITIONAL = 2.000000000002E-6;
    private static final double EXPAND_ADDITIONAL = 2.000000000002E-6;

    /*
    The modulo values for full blocks in order to get if the player is at the edge of a block.
    The math for this is

    Math.abs(location.getX() % 1)
    Math.abs(location.getZ() % 1)
     */
    private static final double[] EDGE_MODULOS = {
            .7D,
            .72D,
            .28D,
            .3D
    };

    /*
    The modulo values for every single block in order to get if the player is against a wall.
    The math for this is

    Math.abs(location.getX() % 1)
    Math.abs(location.getZ() % 1)
     */
    private static final double[] WALL_MODULOS = {
            /*
            Full Blocks
             */
            .699999988079071D,
            .30000001192092896D,
            /*
            Glass Panes
             */
            .13749998807907104D,
            .862500011920929D,
            /*
            Cobblestone Walls
             */
            .050000011920928955D,
            .949999988079071D,
            .012499988079071045D,
            .987500011920929D,
            /*
            Fences
             */
            .07499998807907104D,
            .925000011920929D,
            /*
            Chests
             */
            .23750001192092896D,
            .762499988079071D,
            /*
            Heads
             */
            .19999998807907104D,
            .800000011920929D,
            /*
            Chains
             */
            .10624998807907104D,
            .893750011920929D,
            /*
            Bamboo
             */
            .9895833283662796D,
            .35624998807907104D,
            .7770833522081375D,
            .14375001192092896D,
            /*
            Anvils
             */
            .824999988079071D,
            .17500001192092896D,
            .11250001192092896D,
            .887499988079071D
    };

    public static boolean isNearWall(final CustomLocation location) {
        if (location == null) return false;

        final double x = location.getX() - Math.floor(location.getX());
        final double z = location.getZ() - Math.floor(location.getZ());

        for (double modulo : WALL_MODULOS) {
            final double moduloX = Math.abs(x - modulo);
            final double moduloZ = Math.abs(z - modulo);

            if (moduloX < 1.0E-4D || moduloZ < 1.0E-4D) return true;
        }

        return false;
    }

    /*
    Check if the player is near the edge of a block by using the fractional coordinate within the block.
    Verifies that the adjacent block below is actually empty/non-solid so flat ground is not flagged as an edge.
     */
    public static boolean isNearEdge(final CustomLocation location) {
        if (location == null) return false;

        final double x = location.getX() - Math.floor(location.getX());
        final double z = location.getZ() - Math.floor(location.getZ());

        boolean nearMinX = x > EDGE_MODULOS[2] && x < EDGE_MODULOS[3]; // [0.28, 0.30]
        boolean nearMaxX = x > EDGE_MODULOS[0] && x < EDGE_MODULOS[1]; // [0.70, 0.72]
        boolean nearMinZ = z > EDGE_MODULOS[2] && z < EDGE_MODULOS[3]; // [0.28, 0.30]
        boolean nearMaxZ = z > EDGE_MODULOS[0] && z < EDGE_MODULOS[1]; // [0.70, 0.72]

        if (!nearMinX && !nearMaxX && !nearMinZ && !nearMaxZ) {
            return false;
        }

        if (location.getWorld() != null) {
            int blockX = location.getBlockX();
            int blockY = (int) Math.floor(location.getY() - 0.5D);
            int blockZ = location.getBlockZ();

            if (nearMinX && !isSolidAt(location.getWorld(), blockX - 1, blockY, blockZ)) return true;
            if (nearMaxX && !isSolidAt(location.getWorld(), blockX + 1, blockY, blockZ)) return true;
            if (nearMinZ && !isSolidAt(location.getWorld(), blockX, blockY, blockZ - 1)) return true;
            if (nearMaxZ && !isSolidAt(location.getWorld(), blockX, blockY, blockZ + 1)) return true;

            return false;
        }

        return true;
    }

    private static boolean isSolidAt(World world, int x, int y, int z) {
        Material mat = ChunkCache.get().getBlock(world.getName(), x, y, z);
        return mat != null && mat.isSolid();
    }

    public static float getBlockSlipperiness(final Material type) {
        if (type == null) return MoveUtils.FRICTION_FACTOR;

        /*
         * This lookup sometimes samples a pass-through block beside/below the
         * player (for example a sign).  It must behave as air, not as a normal
         * 0.6 floor.  Do not use Material#isTransparent alone: glass, carpets,
         * fences and closed gates are transparent-looking but still have a
         * collision shape a player can stand on.
         */
        if (usesAirFriction(type)) {
            return MoveUtils.FRICTION;
        }

        return blockSlipperiness(type.name());
    }

    /** Powder snow has a player-dependent collision shape. */
    public static List<PEMaterials.CollisionBounds> powderSnowBounds(Profile profile, CustomLocation location,
                                                                      int x, int y, int z) {
        com.github.retrooper.packetevents.protocol.player.ClientVersion version = profile.getVersion();
        if (!profile.isBedrockPlayer() && version != null
                && version.isOlderThan(com.github.retrooper.packetevents.protocol.player.ClientVersion.V_1_17)) {
            return java.util.Collections.emptyList();
        }
        boolean leather = false;
        try {
            org.bukkit.inventory.ItemStack boots = profile.getPlayer().getInventory().getBoots();
            leather = boots != null && boots.getType().name().equals("LEATHER_BOOTS");
        } catch (RuntimeException ignored) {
        }
        double height = powderSnowHeight(location.getY() - y, leather, profile.getActionData().isSneaking(),
                Math.max(profile.getMovementData().getFallDistance(), profile.getMovementData().getLastFallDistance()));
        if (height == 0.0D) return java.util.Collections.emptyList();
        return java.util.Collections.singletonList(new PEMaterials.CollisionBounds(x, y, z, x + 1.0D, y + height, z + 1.0D));
    }

    public static double powderSnowHeight(double feetAboveBlock, boolean leather, boolean descending, double fallDistance) {
        if (fallDistance > 2.5D) return 0.9D;
        return leather && !descending && feetAboveBlock >= 1.0D - 1.0E-5D ? 1.0D : 0.0D;
    }

    static float blockSlipperiness(String name) {
        switch (name) {
            case "SLIME_BLOCK": return 0.8F;
            case "BLUE_ICE": return 0.989F;
            case "ICE":
            case "PACKED_ICE":
            case "FROSTED_ICE":
            case "BRITTLE_ICE": return 0.98F;
            default: return MoveUtils.FRICTION_FACTOR;
        }
    }

    private static boolean usesAirFriction(final Material material) {
        String name = material.name();

        if (name.equals("AIR") || name.equals("VOID_AIR") || name.equals("CAVE_AIR")) {
            return true;
        }

        // Fluids and powder snow have dedicated movement handling.  They are
        // not a floor, but also must not be reduced to the ordinary air case.
        if (MaterialType.isMaterial(name, MaterialType.LIQUID) || name.equals("POWDER_SNOW")) {
            return false;
        }

        // This is cached by PEMaterials and recognises signs, plants, torches,
        // rails, banners, vines and other genuinely pass-through shapes while
        // preserving collision-bearing transparent materials as block support.
        return !PEMaterials.hasPotentialCollision(material);
    }

    public static boolean isServerGround(final double y) {
        /*
        You should be checking if it's zero, Otherwise falling from very high
        Distances can mess with this, I'm sorry dawson but it's true.
         */
        return Math.abs(y) % SERVER_GROUND_DIVISOR == 0D;
    }

    /*
    A smart way to check if the player has a certain block under them
    Without touching the block itself.
     */
    public static boolean hasBlockUnder(final CustomLocation location, final CustomLocation blockLocation) {
        if (location == null || blockLocation == null) return false;

        final double locationX = location.getX();
        final double locationY = location.getY();
        final double locationZ = location.getZ();

        final double blockX = blockLocation.getX();
        final double blockY = blockLocation.getY();
        final double blockZ = blockLocation.getZ();

        final double deltaX = MathUtils.getAbsoluteDelta(blockX, locationX);
        final double deltaY = blockY - locationY;
        final double deltaZ = MathUtils.getAbsoluteDelta(blockZ, locationZ);

        return deltaX <= 0.8D && deltaY < 0D && deltaY >= -2.5D && deltaZ <= 0.8D;
    }

    public static boolean hasBlockUnder2(final CustomLocation location, final CustomLocation blockLocation) {
        final double locationX = location.getX();
        final double locationZ = location.getZ();

        final double blockX = blockLocation.getX();
        final double blockZ = blockLocation.getZ();

        final double deltaX = MathUtils.getAbsoluteDelta(blockX, locationX);
        final double deltaZ = MathUtils.getAbsoluteDelta(blockZ, locationZ);

        final double maxHorizontal = 0.8D;

        return deltaX <= maxHorizontal && deltaZ <= maxHorizontal;
    }


    public static boolean isStandingOnMaterial(final CustomLocation loc,
                                               final CollisionUtils.NearbyBlocksResult nearby,
                                               final MaterialType... targets) {
        if (loc == null || targets == null || targets.length == 0) return false;

        // Build predicate from MaterialType targets
        Predicate<Material> predicate = material -> {
            if (material == null) return false;
            for (MaterialType t : targets) {
                if (MaterialType.isMaterial(material.name(), t)) return true;
            }
            return false;
        };

        return isStandingOnMaterial(loc, nearby, predicate);
    }

    public static boolean isStandingOnSlime(final CustomLocation loc,
                                            final CollisionUtils.NearbyBlocksResult nearby,
                                            final MaterialType... targets) {
        if (loc == null || targets == null || targets.length == 0) return false;

        // Build predicate from MaterialType targets
        Predicate<Material> predicate = material -> {
            if (material == null) return false;
            for (MaterialType t : targets) {
                if (MaterialType.isMaterial(material.name(), t)) return true;
            }
            return false;
        };

        return isStandingOnSlime(loc, nearby, predicate);
    }


    /**
     * General check using Bukkit Material constants.
     */
    public static boolean isStandingOnMaterial(final CustomLocation loc,
                                               final CollisionUtils.NearbyBlocksResult nearby,
                                               final Material... targets) {
        if (loc == null || targets == null || targets.length == 0) return false;

        Predicate<Material> predicate = material -> {
            if (material == null) return false;
            for (Material t : targets) {
                if (material == t) return true;
            }
            return false;
        };

        return isStandingOnMaterial(loc, nearby, predicate);
    }


    public static boolean hasWaterUnder(final CustomLocation location, final CustomLocation blockLocation) {
        if (location == null || blockLocation == null) return false;

        final double locationX = location.getX();
        final double locationY = location.getY();
        final double locationZ = location.getZ();

        final double blockX = blockLocation.getX();
        final double blockY = blockLocation.getY();
        final double blockZ = blockLocation.getZ();

        final double deltaX = MathUtils.getAbsoluteDelta(blockX, locationX);
        final double deltaY = blockY - locationY;
        final double deltaZ = MathUtils.getAbsoluteDelta(blockZ, locationZ);

        return deltaX < .61D && deltaY <= 0.2D && deltaY >= -1.3D && deltaZ < .61D;
    }

    public static boolean isStandingOnWater(final CustomLocation loc,
                                            final CollisionUtils.NearbyBlocksResult nearby,
                                            final MaterialType... targets) {
        if (loc == null || targets == null || targets.length == 0) return false;

        // Build predicate from MaterialType targets
        Predicate<Material> predicate = material -> {
            if (material == null) return false;
            for (MaterialType t : targets) {
                if (MaterialType.isMaterial(material.name(), t)) return true;
            }
            return false;
        };

        return isStandingOnWater(loc, nearby, predicate);
    }

    public static boolean isStandingOnWater(final CustomLocation loc,
                                            final CollisionUtils.NearbyBlocksResult nearby,
                                            final Predicate<Material> predicate) {
        return isStandingOnWater(loc, nearby, predicate, true);
    }

    public static boolean isStandingOnWater(CustomLocation loc, NearbyBlocksResult nearby,
                                            Predicate<Material> predicate, boolean includeWaterlogged) {
        if (loc == null || predicate == null) return false;

        final int baseX = loc.getBlockX();
        final int baseY = (int) Math.floor(loc.getY() - 0.01D);
        final int baseZ = loc.getBlockZ();

        boolean anyCandidateChecked = false;

        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                CustomLocation blockLoc = loc.clone();
                blockLoc.setX(baseX + dx + 0.5);
                blockLoc.setY(baseY);
                blockLoc.setZ(baseZ + dz + 0.5);

                Material blockMat = getMaterial(blockLoc);
                if (blockMat != null && blockMat != Material.AIR) {
                    anyCandidateChecked = true;
                    if (CollisionUtils.hasWaterUnder(loc, blockLoc) && (predicate.test(blockMat) || (includeWaterlogged && isWaterLogged(blockLoc)))) {
                        return true;
                    }
                }
            }
        }

        if (!anyCandidateChecked && nearby != null) {
            if (includeWaterlogged && nearby.isNearWaterLogged()) return true;
            if (CollisionUtils.hasBlockUnder2(loc, loc.clone().subtract(0, 1, 0))) {
                for (Material m : nearby.getBlockTypes()) {
                    if (predicate.test(m)) return true;
                }
            }
        }

        return false;
    }

    public static double lavaDepth(CustomLocation location, double halfWidth, double height, boolean legacy) {
        if (location == null || location.getWorld() == null) return 0.0D;
        String world = location.getWorld().getName();
        ChunkCache cache = ChunkCache.get();
        double width = halfWidth - (legacy ? 0.1D : 0.001D);
        double inset = legacy ? 0.4D : 0.001D;
        double depth = 0.0D;
        for (int x = floor(location.getX() - width); x <= floor(location.getX() + width); x++) {
            for (int z = floor(location.getZ() - width); z <= floor(location.getZ() + width); z++) {
                for (int y = floor(location.getY() + inset); y <= floor(location.getY() + height - inset); y++) {
                    if (!ChunkCache.isLavaMaterial(cache.getBlock(world, x, y, z))) continue;
                    int level = cache.getFluidLevel(world, x, y, z);
                    if (level < 0) level = cache.getLegacyBlockData(world, x, y, z);
                    double surface = ChunkCache.isLavaMaterial(cache.getBlock(world, x, y + 1, z))
                            ? 1.0D : (8 - (level > 0 && level < 8 ? level : 0)) / 9.0D;
                    depth = Math.max(depth, y + surface - location.getY());
                }
            }
        }
        return depth > inset ? depth : 0.0D;
    }

    /** Legacy material acceleration uses occupied cells in a vertically contracted standing box. */
    public static boolean isInsideLegacyWater(CustomLocation location) {
        if (location == null || location.getWorld() == null) return false;
        String world = location.getWorld().getName();
        ChunkCache cache = ChunkCache.get();
        double width = 0.3F - 0.001D;
        int bottom = floor(location.getY() + 0.4F + 0.001D);
        int top = floor(location.getY() + 1.8F - 0.4F - 0.001D);
        for (int x = floor(location.getX() - width); x <= floor(location.getX() + width); x++) {
            for (int z = floor(location.getZ() - width); z <= floor(location.getZ() + width); z++) {
                for (int y = bottom; y <= top; y++) {
                    if (ChunkCache.isLegacyWater(cache.getBlock(world, x, y, z))) return true;
                }
            }
        }
        return false;
    }

    public static boolean isInsideWater(final CustomLocation location) {
        return isInsideWater(location, 0.3D, 1.8D);
    }

    public static boolean isInsideWater(final CustomLocation location, final double halfWidth, final double height) {
        return isInsideWater(location, halfWidth, height, 0.0D);
    }

    public static boolean isInsideWater(CustomLocation location, double halfWidth, double height, double feetInset) {
        if (location == null || location.getWorld() == null) {
            return false;
        }

        final World world = location.getWorld();
        final String worldName = world.getName();

        // Player bounding box deflated by 0.001D to match vanilla Minecraft fluid collision
        final double minX = location.getX() - halfWidth + 0.001D;
        final double maxX = location.getX() + halfWidth - 0.001D;
        final double minY = location.getY() + feetInset + 0.001D;
        final double maxY = location.getY() + height - 0.001D;
        final double minZ = location.getZ() - halfWidth + 0.001D;
        final double maxZ = location.getZ() + halfWidth - 0.001D;

        if (minX >= maxX || minY >= maxY || minZ >= maxZ) {
            return false;
        }

        final int minBX = (int) Math.floor(minX);
        final int maxBX = (int) Math.floor(maxX);
        final int minBY = (int) Math.floor(minY);
        final int maxBY = (int) Math.floor(maxY);
        final int minBZ = (int) Math.floor(minZ);
        final int maxBZ = (int) Math.floor(maxZ);

        final ChunkCache cache = ChunkCache.get();

        for (int bx = minBX; bx <= maxBX; bx++) {
            for (int bz = minBZ; bz <= maxBZ; bz++) {
                for (int by = minBY; by <= maxBY; by++) {
                    Material mat = cache.getBlock(worldName, bx, by, bz);
                    if (mat == null || mat == Material.AIR) {
                        continue;
                    }

                    boolean isWater = ChunkCache.isWaterMaterial(mat);
                    boolean isWaterlogged = !isWater && cache.isWaterLogged(worldName, bx, by, bz);

                    if (!isWater && !isWaterlogged) {
                        continue;
                    }

                    // Flowing water height calculation:
                    double waterMaxY = by + getWaterHeight(world, bx, by, bz);

                    // Overlap between player's deflated AABB and the block's water volume
                    double overlapMinX = Math.max(minX, bx);
                    double overlapMaxX = Math.min(maxX, bx + 1.0D);
                    double overlapMinY = Math.max(minY, by);
                    double overlapMaxY = Math.min(maxY, waterMaxY);
                    double overlapMinZ = Math.max(minZ, bz);
                    double overlapMaxZ = Math.min(maxZ, bz + 1.0D);

                    if (overlapMinX >= overlapMaxX || overlapMinY >= overlapMaxY || overlapMinZ >= overlapMaxZ) {
                        continue;
                    }

                    // Fluid occupancy is independent of the block's collision shape.
                    // Waterlogged fences and walls contain source water throughout
                    // the fluid cell, even where their solid shape also exists.
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Unified representation of fluid data supporting legacy 1.8-1.12 metadata,
     * modern 1.13-1.21 level states, and upcoming (e.g. 26.4+) isSourceBlock boolean states.
     */
    public static class FluidInfo {
        public final boolean isWater;
        public final boolean isSource;
        public final boolean isFalling;
        public final int level;

        public FluidInfo(boolean isWater, boolean isSource, boolean isFalling, int level) {
            this.isWater = isWater;
            this.isSource = isSource;
            this.isFalling = isFalling;
            this.level = level;
        }
    }

    public static FluidInfo getFluidInfo(final World world, final int x, final int y, final int z) {
        if (world == null) return new FluidInfo(false, false, false, 0);
        final String worldName = world.getName();
        final ChunkCache cache = ChunkCache.get();

        Material mat = cache.getBlock(worldName, x, y, z);

        boolean isWaterMat = ChunkCache.isWaterMaterial(mat);
        boolean isWaterlogged = !isWaterMat && cache.isWaterLogged(worldName, x, y, z);

        if (!isWaterMat && !isWaterlogged) {
            return new FluidInfo(false, false, false, 0);
        }

        // Waterlogged blocks (like slabs/stairs in water) behave as water source blocks
        if (isWaterlogged) {
            return new FluidInfo(true, true, false, 0);
        }

        // 1. Try PacketEvents cached block state (1.13+ and upcoming versions e.g. 26.4)
        WrappedBlockState state = cache.getBlockState(worldName, x, y, z);
        if (state != null) {
            Boolean explicitSource = null;
            Boolean explicitFalling = null;
            int parsedLevel = -1;

            // Probe reflection for modern / upcoming PacketEvents getters (e.g. isSourceBlock(), isSource(), isFalling(), getLevel())
            try {
                Method m = state.getClass().getMethod("isSourceBlock");
                explicitSource = (Boolean) m.invoke(state);
            } catch (Throwable ignored) {
                try {
                    Method m = state.getClass().getMethod("isSource");
                    explicitSource = (Boolean) m.invoke(state);
                } catch (Throwable ignored2) {}
            }

            try {
                Method m = state.getClass().getMethod("isFalling");
                explicitFalling = (Boolean) m.invoke(state);
            } catch (Throwable ignored) {}

            try {
                Method m = state.getClass().getMethod("getLevel");
                Object lvlObj = m.invoke(state);
                if (lvlObj instanceof Number) {
                    parsedLevel = ((Number) lvlObj).intValue();
                }
            } catch (Throwable ignored) {}

            // Parse state string representation (e.g. "minecraft:water[isSourceBlock=true,level=0]" or "minecraft:water[level=0]")
            String str = state.toString().toLowerCase(Locale.ROOT);

            if (explicitSource == null) {
                if (str.contains("issourceblock=true") || str.contains("source=true") || str.contains("is_source_block=true") || str.contains("issource=true")) {
                    explicitSource = true;
                } else if (str.contains("issourceblock=false") || str.contains("source=false") || str.contains("is_source_block=false") || str.contains("issource=false")) {
                    explicitSource = false;
                }
            }

            if (explicitFalling == null) {
                if (str.contains("falling=true") || str.contains("is_falling=true")) {
                    explicitFalling = true;
                }
            }

            if (parsedLevel == -1) {
                int idx = str.indexOf("level=");
                if (idx != -1) {
                    int end = idx + 6;
                    while (end < str.length() && Character.isDigit(str.charAt(end))) {
                        end++;
                    }
                    try {
                        parsedLevel = Integer.parseInt(str.substring(idx + 6, end));
                    } catch (Throwable ignored) {}
                }
            }

            boolean falling = explicitFalling != null ? explicitFalling : (parsedLevel >= 8);

            if (explicitSource != null) {
                boolean source = explicitSource;
                int level = parsedLevel >= 0 ? parsedLevel : (source ? 0 : 1);
                return new FluidInfo(true, source, falling, level);
            }

            if (parsedLevel >= 0) {
                boolean source = (parsedLevel == 0 && !falling);
                return new FluidInfo(true, source, falling, parsedLevel);
            }
        }

        // 2. Try legacy block data (1.8 - 1.12)
        int legacyData = cache.getLegacyBlockData(worldName, x, y, z);
        if (legacyData >= 0) {
            boolean falling = (legacyData & 0x8) != 0;
            int level = legacyData & 0x7;
            boolean source = (level == 0 && !falling);
            return new FluidInfo(true, source, falling, level);
        }

        // Modern packet updates keep the fluid level in a compact chunk-cache
        // nibble, so prediction does not have to guess source water when Bukkit
        // block data is unavailable on the packet/check thread.
        int cachedFluidLevel = cache.getFluidLevel(worldName, x, y, z);
        if (cachedFluidLevel >= 0) {
            boolean falling = cachedFluidLevel >= 8;
            return new FluidInfo(true, cachedFluidLevel == 0 && !falling, falling, cachedFluidLevel);
        }

        return new FluidInfo(true, true, false, 0); // Default to source water block
    }

    public static FluidInfo getFluidInfo(final CustomLocation location) {
        if (location == null || location.getWorld() == null) {
            return new FluidInfo(false, false, false, 0);
        }
        return getFluidInfo(location.getWorld(), location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    public static int getWaterLevel(final World world, final int x, final int y, final int z) {
        return getFluidInfo(world, x, y, z).level;
    }

    public static int getWaterLevel(final CustomLocation location) {
        if (location == null || location.getWorld() == null) return 0;
        return getWaterLevel(location.getWorld(), location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    public static double getWaterHeight(final World world, final int x, final int y, final int z) {
        if (world == null) return 0.0D;
        final String worldName = world.getName();
        final ChunkCache cache = ChunkCache.get();

        // If water or waterlogged block is directly above, fluid fills the entire 1.0 block height
        Material matAbove = cache.getBlock(worldName, x, y + 1, z);
        if (ChunkCache.isWaterMaterial(matAbove) || cache.isWaterLogged(worldName, x, y + 1, z)) {
            return 1.0D;
        }

        FluidInfo info = getFluidInfo(world, x, y, z);
        if (!info.isWater) {
            return 0.0D;
        }

        if (info.isFalling) {
            return 1.0D; // Falling water fills the block
        }

        if (info.isSource) {
            return 8.0D / 9.0D; // Source block surface level (~0.8888889D)
        }

        // Flowing water stages 1 to 7:
        if (info.level >= 1 && info.level <= 7) {
            return (8 - info.level) / 9.0D;
        }
        if (info.level >= 8) {
            return 1.0D;
        }

        // Fallback for flowing water without explicit level (e.g. 26.4 isSourceBlock=false):
        return 4.0D / 9.0D;
    }

    public static double getWaterHeight(final CustomLocation location) {
        if (location == null || location.getWorld() == null) return 0.0D;
        return getWaterHeight(location.getWorld(), location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    public static boolean isFlowingWater(final World world, final int x, final int y, final int z) {
        FluidInfo info = getFluidInfo(world, x, y, z);
        return info.isWater && !info.isSource;
    }

    public static boolean isFlowingWater(final CustomLocation location) {
        if (location == null || location.getWorld() == null) return false;
        return isFlowingWater(location.getWorld(), location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    public static boolean isWaterSource(final World world, final int x, final int y, final int z) {
        FluidInfo info = getFluidInfo(world, x, y, z);
        return info.isWater && info.isSource;
    }

    public static boolean isWaterSource(final CustomLocation location) {
        if (location == null || location.getWorld() == null) return false;
        return isWaterSource(location.getWorld(), location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    // A source block next to lower water also produces a current. Signs and dry blocks do not.
    private static int waterDrop(String world, int x, int y, int z) {
        ChunkCache cache = ChunkCache.get();
        if (!ChunkCache.isWaterMaterial(cache.getBlock(world, x, y, z))) return 0;
        int level = cache.getFluidLevel(world, x, y, z);
        if (level < 0) level = cache.getLegacyBlockData(world, x, y, z);
        return level > 0 && level < 8 ? level : 0;
    }

    private static boolean hasSourceCurrent(String world, int x, int y, int z) {
        return waterDrop(world, x - 1, y, z) != waterDrop(world, x + 1, y, z)
                || waterDrop(world, x, y, z - 1) != waterDrop(world, x, y, z + 1);
    }

    public static boolean isInsideFlowingWater(final CustomLocation location) {
        return isInsideFlowingWater(location, 0.3D, 1.8D);
    }

    public static boolean isInsideFlowingWater(final CustomLocation location, final double halfWidth, final double height) {
        if (location == null || location.getWorld() == null) {
            return false;
        }

        final World world = location.getWorld();

        final double minX = location.getX() - halfWidth + 0.001D;
        final double maxX = location.getX() + halfWidth - 0.001D;
        final double minY = location.getY() + 0.001D;
        final double maxY = location.getY() + height - 0.001D;
        final double minZ = location.getZ() - halfWidth + 0.001D;
        final double maxZ = location.getZ() + halfWidth - 0.001D;

        if (minX >= maxX || minY >= maxY || minZ >= maxZ) {
            return false;
        }

        final int minBX = (int) Math.floor(minX);
        final int maxBX = (int) Math.floor(maxX);
        final int minBY = (int) Math.floor(minY);
        final int maxBY = (int) Math.floor(maxY);
        final int minBZ = (int) Math.floor(minZ);
        final int maxBZ = (int) Math.floor(maxZ);

        for (int bx = minBX; bx <= maxBX; bx++) {
            for (int bz = minBZ; bz <= maxBZ; bz++) {
                for (int by = minBY; by <= maxBY; by++) {
                    FluidInfo info = getFluidInfo(world, bx, by, bz);
                    if (!info.isWater || (info.isSource && !hasSourceCurrent(world.getName(), bx, by, bz))) {
                        continue;
                    }

                    double waterMaxY = by + getWaterHeight(world, bx, by, bz);
                    double overlapMinX = Math.max(minX, bx);
                    double overlapMaxX = Math.min(maxX, bx + 1.0D);
                    double overlapMinY = Math.max(minY, by);
                    double overlapMaxY = Math.min(maxY, waterMaxY);
                    double overlapMinZ = Math.max(minZ, bz);
                    double overlapMaxZ = Math.min(maxZ, bz + 1.0D);

                    if (overlapMinX < overlapMaxX && overlapMinY < overlapMaxY && overlapMinZ < overlapMaxZ) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    public static boolean isStandingOnMaterial(final CustomLocation loc,
                                               final CollisionUtils.NearbyBlocksResult nearby,
                                               final Predicate<Material> predicate) {
        if (loc == null || predicate == null) return false;

        final int baseX = loc.getBlockX();
        final int baseZ = loc.getBlockZ();

        final int feetBlockY = (int) Math.floor(loc.getY() - 0.001D);

        boolean anyCandidateChecked = false;

        for (int dy = 0; dy >= -1; dy--) {
            final int y = feetBlockY + dy;

            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    CustomLocation blockLoc = loc.clone();
                    blockLoc.setX(baseX + dx + 0.5);
                    blockLoc.setY(y);
                    blockLoc.setZ(baseZ + dz + 0.5);

                    Material blockMat = getMaterial(blockLoc);
                    if (blockMat != null && blockMat != Material.AIR) {
                        anyCandidateChecked = true;
                        if (hasBlockUnder2(loc, blockLoc) && predicate.test(blockMat)) {
                            return true;
                        }
                    }
                }
            }
        }

        if (!anyCandidateChecked && nearby != null) {
            for (Material m : nearby.getBlockTypes()) {
                if (predicate.test(m)) return true;
            }
        }

        return false;
    }

    public static boolean isStandingOnSlime(final CustomLocation loc,
                                            final NearbyBlocksResult nearby,
                                            final Predicate<Material> predicate) {
        if (loc == null || predicate == null) return false;

        final int baseX = loc.getBlockX();
        final int baseZ = loc.getBlockZ();

        final int feetBlockY = (int) Math.floor(loc.getY() - 0.001D);

        boolean anyCandidateChecked = false;

        for (int dy = 0; dy >= -1; dy--) {
            final int y = feetBlockY + dy;

            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    CustomLocation blockLoc = loc.clone();
                    blockLoc.setX(baseX + dx + 0.5);
                    blockLoc.setY(y);
                    blockLoc.setZ(baseZ + dz + 0.5);

                    Material blockMat = getMaterial(blockLoc);
                    if (blockMat != null && blockMat != Material.AIR) {
                        anyCandidateChecked = true;
                        if (hasBlockUnder(loc, blockLoc) && predicate.test(blockMat)) {
                            return true;
                        }
                    }
                }
            }
        }

        if (!anyCandidateChecked && nearby != null) {
            for (Material m : nearby.getBlockTypes()) {
                if (predicate.test(m)) return true;
            }
        }

        return false;
    }

    public static Material getMaterial(final CustomLocation location) {
        if (location == null || location.getWorld() == null) {
            return Material.AIR;
        }
        Material cached = me.arrow.playerdata.cache.ChunkCache.get().getBlock(location);
        if (cached != null && cached != Material.AIR) {
            return cached;
        }
        return cached != null ? cached : Material.AIR;
    }

    public static boolean isChunkLoaded(final CustomLocation location) {
        if (location == null || location.getWorld() == null) return false;
        double x = location.getX();
        double z = location.getZ();
        int cx = (int) Math.floor(x) >> 4;
        int cz = (int) Math.floor(z) >> 4;
        if (!ChunkCache.get().isChunkLoaded(location.getWorld(), cx, cz)) {
            return false;
        }
        int minCx = (int) Math.floor(x - 0.3) >> 4;
        int maxCx = (int) Math.floor(x + 0.3) >> 4;
        int minCz = (int) Math.floor(z - 0.3) >> 4;
        int maxCz = (int) Math.floor(z + 0.3) >> 4;
        if (minCx != cx && !ChunkCache.get().isChunkLoaded(location.getWorld(), minCx, cz)) {
            return false;
        }
        if (maxCx != cx && !ChunkCache.get().isChunkLoaded(location.getWorld(), maxCx, cz)) {
            return false;
        }
        if (minCz != cz && !ChunkCache.get().isChunkLoaded(location.getWorld(), cx, minCz)) {
            return false;
        }
        if (maxCz != cz && !ChunkCache.get().isChunkLoaded(location.getWorld(), cx, maxCz)) {
            return false;
        }
        return true;
    }

    public static boolean isChunkLoaded(final Location location) {
        if (location == null || location.getWorld() == null) return false;
        double x = location.getX();
        double z = location.getZ();
        int cx = (int) Math.floor(x) >> 4;
        int cz = (int) Math.floor(z) >> 4;
        if (!ChunkCache.get().isChunkLoaded(location.getWorld(), cx, cz)) {
            return false;
        }
        int minCx = (int) Math.floor(x - 0.3) >> 4;
        int maxCx = (int) Math.floor(x + 0.3) >> 4;
        int minCz = (int) Math.floor(z - 0.3) >> 4;
        int maxCz = (int) Math.floor(z + 0.3) >> 4;
        if (minCx != cx && !ChunkCache.get().isChunkLoaded(location.getWorld(), minCx, cz)) {
            return false;
        }
        if (maxCx != cx && !ChunkCache.get().isChunkLoaded(location.getWorld(), maxCx, cz)) {
            return false;
        }
        if (minCz != cz && !ChunkCache.get().isChunkLoaded(location.getWorld(), cx, minCz)) {
            return false;
        }
        if (maxCz != cz && !ChunkCache.get().isChunkLoaded(location.getWorld(), cx, maxCz)) {
            return false;
        }
        return true;
    }

    public static boolean isWaterLogged(final World world, final int x, final int y, final int z) {
        if (world == null) return false;
        return ChunkCache.get().isWaterLogged(world, x, y, z);
    }

    public static boolean isWaterLogged(final CustomLocation location) {
        if (location == null || location.getWorld() == null) return false;
        return isWaterLogged(location.getWorld(), location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    public static NearbyBlocksResult getNearbyBlocks(final CustomLocation location, final boolean async) {
        return getNearbyBlocks(location, null, async);
    }

    public static NearbyBlocksResult getNearbyBlocks(final CustomLocation location,
                                                     final CustomLocation previousLocation,
                                                     final boolean async) {
        return getNearbyBlocks(location, previousLocation, async, null);
    }

    public static NearbyBlocksResult getNearbyBlocks(final CustomLocation location,
                                                     final CustomLocation previousLocation,
                                                     final boolean async, final Profile profile) {

        NearbyBlocksResult result = new NearbyBlocksResult();

        /*
        A list that we'll be using in order to detect duplicate blocks.
         */
        final double locationX = location.getX();
        final double locationY = location.getY();
        final double locationZ = location.getZ();

        final double aboveY = locationY + 1.9D;
        final double middleY = locationY + 1D;
        /*
         * The original -0.5 probe skips bottom slabs because their top is at
         * Y + 0.5. Sampling immediately below the feet works for every support
         * height while PEMaterials still decides whether the block can collide.
         */
        final double underY = locationY - 1.0E-6D;

        CustomLocation cloned = location.clone();

        for (double x = -EXPAND_HORIZONTAL; x <= EXPAND_HORIZONTAL; x += EXPAND_HORIZONTAL) {

            for (double z = -EXPAND_HORIZONTAL; z <= EXPAND_HORIZONTAL; z += EXPAND_HORIZONTAL) {

                /*
                Get the additional expansion amount.
                 */
                final double additionalX = x > 0D ? -EXPAND_ADDITIONAL : EXPAND_ADDITIONAL;
                final double additionalZ = z > 0D ? -EXPAND_ADDITIONAL : EXPAND_ADDITIONAL;

                /*
                Get the horizontal expansion amount.
                 */
                final double expandX = locationX + x;
                final double expandZ = locationZ + z;

                /*
                Expand additionally since we're going to get the blocks above and under first.
                 */
                cloned.setX(expandX + additionalX);
                cloned.setZ(expandZ + additionalZ);

                above:
                {
                    cloned.setY(aboveY);
                    result.handle(cloned);
                }

                under:
                {
                    cloned.setY(underY);
                    result.handle(cloned);
                }

                /*
                Expand properly.
                 */
                cloned.setX(expandX);
                cloned.setZ(expandZ);

                middle:
                {
                    cloned.setY(middleY);
                    result.handle(cloned);
                }

                below:
                {
                    cloned.setY(locationY);
                    result.handle(cloned);
                }
            }
        }

        /* Ground and ceiling state come from collision shapes, not the wider nearby-material scan. */
        result.resolveExactCollision(location, previousLocation, profile);

        return result;
    }

    /** The closest collision-bearing support block, using vanilla's center-distance tie break. */
    @Getter
    public static final class SupportPosition {
        private final int x, y, z;
        private final Material material;

        private SupportPosition(int x, int y, int z, Material material) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.material = material;
        }

        static boolean closer(int x, int y, int z, int oldX, int oldY, int oldZ,
                              double px, double py, double pz) {
            double distance = distanceSquared(x, y, z, px, py, pz);
            double previous = distanceSquared(oldX, oldY, oldZ, px, py, pz);
            if (distance != previous) return distance < previous;
            if (y != oldY) return y > oldY;
            if (z != oldZ) return z > oldZ;
            return x > oldX;
        }

        private static double distanceSquared(int x, int y, int z, double px, double py, double pz) {
            double dx = x + 0.5D - px, dy = y + 0.5D - py, dz = z + 0.5D - pz;
            return dx * dx + dy * dy + dz * dz;
        }
    }

    @Getter
    public static class NearbyBlocksResult {

        private final List<Material> blockTypes = new ArrayList<>();
        private final List<Material> groundSupportMaterials = new ArrayList<>();
        private SupportPosition supportPosition;

        private boolean exactGroundSupport, landingGroundSupport, blockAbove, nearWaterLogged;
        private double groundContactDistance = Double.POSITIVE_INFINITY;
        private double groundContactY = Double.NaN;
        private boolean unresolvedCollisionShape;

        private void handle(CustomLocation location) {

            Material type = null;
            if (location != null) {
                type = me.arrow.playerdata.cache.ChunkCache.get().getBlock(location);
            }
            if (type == null || type == Material.AIR) return;

            // [LAVA-DIAG] log when lava is detected in handle()
            if (me.arrow.files.Config.Setting.DEBUG.getBoolean()
                    && (type == Material.LAVA || type.name().contains("LAVA"))) {
                me.arrow.utils.customutils.OtherUtility.log(
                        "[LAVA-DIAG/handle] LAVA found! loc=" + (location != null
                                ? location.getBlockX() + "," + location.getBlockY() + "," + location.getBlockZ()
                                : "null")
                        + " type=" + type.name());
            }

            if (!this.nearWaterLogged) {
                if (type.name().contains("WATER")
                        || (location != null && ChunkCache.get().isWaterLogged(location))) {
                    this.nearWaterLogged = true;
                }
            }

            if (this.blockTypes.contains(type)) return;

            this.blockTypes.add(type);
        }

        private void resolveExactCollision(CustomLocation location, CustomLocation previousLocation, Profile profile) {
            if (location == null || location.getWorld() == null) {
                return;
            }

            double playerMinX = location.getX() - PLAYER_HALF_WIDTH;
            double playerMaxX = location.getX() + PLAYER_HALF_WIDTH;
            double playerMinZ = location.getZ() - PLAYER_HALF_WIDTH;
            double playerMaxZ = location.getZ() + PLAYER_HALF_WIDTH;
            double feetY = location.getY();

            boolean descending = previousLocation != null
                    && previousLocation.getWorld() == location.getWorld()
                    && feetY < previousLocation.getY() - GROUND_DESCENT_EPSILON;
            double sweepMinX = descending
                    ? Math.min(location.getX(), previousLocation.getX()) - GROUND_PLAYER_HALF_WIDTH
                    : location.getX() - GROUND_PLAYER_HALF_WIDTH;
            double sweepMaxX = descending
                    ? Math.max(location.getX(), previousLocation.getX()) + GROUND_PLAYER_HALF_WIDTH
                    : location.getX() + GROUND_PLAYER_HALF_WIDTH;
            double sweepMinZ = descending
                    ? Math.min(location.getZ(), previousLocation.getZ()) - GROUND_PLAYER_HALF_WIDTH
                    : location.getZ() - GROUND_PLAYER_HALF_WIDTH;
            double sweepMaxZ = descending
                    ? Math.max(location.getZ(), previousLocation.getZ()) + GROUND_PLAYER_HALF_WIDTH
                    : location.getZ() + GROUND_PLAYER_HALF_WIDTH;

            /* Player head/ceiling band. */
            double headMinY = feetY + 1.425D;
            double headMaxY = feetY + 1.950001D;

            int minX = floor(Math.min(playerMinX, sweepMinX) - GROUND_SEARCH_MARGIN);
            int maxX = floor(Math.max(playerMaxX, sweepMaxX) + GROUND_SEARCH_MARGIN);
            int minZ = floor(Math.min(playerMinZ, sweepMinZ) - GROUND_SEARCH_MARGIN);
            int maxZ = floor(Math.max(playerMaxZ, sweepMaxZ) + GROUND_SEARCH_MARGIN);
            /*
             * A fence's top can be below the feet block (for example, its base
             * is Y=64 while its collision top and the player's feet are 65.5).
             * Include every possible support base, then let the exact top and
             * footprint tests below decide whether it is actually supporting.
             */
            int minY = floor(feetY - MAX_SUPPORT_HEIGHT);
            int maxY = floor(headMaxY);

            CustomLocation probe = location.clone();

            for (int x = minX; x <= maxX; x++) {
                for (int y = minY; y <= maxY; y++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        probe.setX(x + 0.5D);
                        probe.setY(y + 0.5D);
                        probe.setZ(z + 0.5D);

                        WrappedBlockState clientState = profile == null ? null
                                : profile.getClientWorldTracker().getDifferentClientState(location.getWorld(), x, y, z);
                        Material material = clientState == null ? ChunkCache.get().getBlock(probe)
                                : PEMaterials.materialFromState(clientState.getType());
                        if (material == null && !ChunkCache.get().isChunkLoaded(probe)) {
                            // Do not interpret an uncached chunk as air or valid ground.
                            this.unresolvedCollisionShape = true;
                            continue;
                        }

                        // [GROUND-DIAG] log sand blocks and [LAVA-DIAG] log lava blocks near feet
                        if (me.arrow.files.Config.Setting.DEBUG.getBoolean()) {
                            if (material == Material.SAND) {
                                String _wn = location.getWorld().getName();
                                int _cx = x >> 4, _cz = z >> 4;
                                me.arrow.playerdata.cache.ChunkCache.CachedChunk _ck =
                                        ChunkCache.get().getChunk(_wn, _cx, _cz);
                                boolean _chunkPresent = _ck != null;
                                boolean _complete = _chunkPresent && _ck.hasCompleteStatefulCollisionData();
                                me.arrow.utils.customutils.OtherUtility.log(
                                        "[GROUND-DIAG] sand at (" + x + "," + y + "," + z + ")"
                                        + " feetY=" + String.format("%.4f", feetY)
                                        + " deltaY=" + String.format("%.6f", Math.abs((y + 1.0) - feetY))
                                        + " complete=" + _complete
                                        + " support=" + (Math.abs((y + 1.0) - feetY) <= 1.0E-3D)
                                );
                            } else if (material != null && (material == Material.LAVA || material.name().contains("LAVA"))) {
                                String _wn = location.getWorld().getName();
                                int _cx = x >> 4, _cz = z >> 4;
                                me.arrow.playerdata.cache.ChunkCache.CachedChunk _ck =
                                        ChunkCache.get().getChunk(_wn, _cx, _cz);
                                boolean _complete = _ck != null && _ck.hasCompleteStatefulCollisionData();
                                me.arrow.utils.customutils.OtherUtility.log(
                                        "[LAVA-DIAG/resolve] LAVA at (" + x + "," + y + "," + z + ")"
                                        + " feetY=" + String.format("%.4f", feetY)
                                        + " complete=" + _complete
                                );
                            }
                        }
                        int legacyData =
                                ChunkCache.get().getLegacyBlockData(
                                        location.getWorld().getName(),
                                        x,
                                        y,
                                        z
                                );
                        WrappedBlockState cachedState = clientState == null
                                ? ChunkCache.get().getBlockState(probe) : clientState;
                        boolean needsExactStateShape = !PEMaterials.usesLegacyServerShapes()
                                && (cachedState != null
                                ? PEMaterials.requiresStatefulCollision(cachedState)
                                : PEMaterials.requiresStatefulCollision(material))
                                && !PEMaterials.hasCachedCollisionShape(cachedState);
                        boolean useLegacyMetadata = clientState == null && legacyData >= 0
                                && !PEMaterials.isDoubleSlab(cachedState)
                                && (PEMaterials.isLegacySlabMaterial(material)
                                || PEMaterials.isCarpet(material)
                                || (material != null && (material.name().equals("SNOW")
                                || material.name().equals("SNOW_LAYER")))
                                || PEMaterials.isTrapdoor(material)
                                || PEMaterials.isDoor(material)
                                || PEMaterials.isSkull(material)
                                || PEMaterials.isCake(material)
                                || PEMaterials.isCocoa(material)
                                || PEMaterials.isEndPortalFrame(material)
                                || ((PEMaterials.isAnvil(material) || PEMaterials.isAnvil(cachedState))
                                && PEMaterials.usesLegacyServerShapes())
                                || (PEMaterials.isStair(material) && PEMaterials.usesLegacyServerShapes())
                                || PEMaterials.isPistonHead(material)
                                || PEMaterials.isPistonBase(material));

                        List<PEMaterials.CollisionBounds> boxes;

                        if (profile != null && profile.getClientWorldTracker().usesLegacyBedShape(material)) {
                            boxes = PEMaterials.legacyBedBounds(x, y, z);
                        } else if (clientState != null) {
                            boxes = PEMaterials.getCollisionBounds(clientState, x, y, z);
                        } else if (useLegacyMetadata && PEMaterials.isStair(material)) {
                            boxes = PEMaterials.legacyStairBounds(location.getWorld().getName(), legacyData, x, y, z);
                            if (boxes == null) this.unresolvedCollisionShape = true;
                        } else if (useLegacyMetadata && PEMaterials.isDoor(material)) {
                            int lowerData = (legacyData & 0x8) != 0
                                    ? ChunkCache.get().getLegacyBlockData(location.getWorld().getName(), x, y - 1, z)
                                    : legacyData;
                            int upperData = (legacyData & 0x8) != 0
                                    ? legacyData
                                    : ChunkCache.get().getLegacyBlockData(location.getWorld().getName(), x, y + 1, z);
                            boxes = PEMaterials.doorBounds(lowerData, upperData, x, y, z);
                        } else if (useLegacyMetadata) {
                            boxes = PEMaterials.getCollisionBounds(
                                    material, legacyData, x, y, z
                            );
                        } else {
                            boxes = ChunkCache.get().getCollisionBounds(location.getWorld(), x, y, z);
                        }
                        if (profile != null && material != null && material.name().equals("POWDER_SNOW")) {
                            boxes = powderSnowBounds(profile, location, x, y, z);
                        }
                        boolean trapdoorCandidate = PEMaterials.isTrapdoor(material)
                                || PEMaterials.isTrapdoor(cachedState);
                        boolean snowLayerCandidate = PEMaterials.isSnowLayer(material)
                                || PEMaterials.isSnowLayer(cachedState);
                        // If packet state and cached legacy metadata do not contain enough
                        // shape data, leave it unresolved rather than reading the live world.
                        if (boxes == null && (clientState != null || needsExactStateShape || trapdoorCandidate || snowLayerCandidate)) {
                            this.unresolvedCollisionShape = true;
                        }

                        boolean pistonHead = PEMaterials.isPistonHead(material)
                                || PEMaterials.isPistonHead(cachedState);
                        if ((material == null || material == Material.AIR)
                                && (boxes == null || boxes.isEmpty())
                                && !pistonHead) {
                            continue;
                        }

                        if (material != null && material != Material.AIR && !this.blockTypes.contains(material)) {
                            this.blockTypes.add(material);
                        }

                        if (!this.nearWaterLogged) {
                            if ((material != null && material.name().contains("WATER"))
                                    || me.arrow.playerdata.cache.ChunkCache.get().isWaterLogged(probe)) {
                                this.nearWaterLogged = true;
                            }
                        }

                        if (boxes == null && PEMaterials.usesLegacyServerShapes() && PEMaterials.isStair(material)) {
                            this.unresolvedCollisionShape = true;
                        }

                        if (boxes == null && clientState == null && !needsExactStateShape
                                && !(PEMaterials.usesLegacyServerShapes() && PEMaterials.isStair(material))) {
                            boxes = PEMaterials.getCollisionBounds(material, x, y, z);
                        }

                        if (needsExactStateShape && !PEMaterials.hasCachedCollisionShape(cachedState) && boxes == null) {
                            this.unresolvedCollisionShape = true;
                        }

                        if ((boxes == null || boxes.isEmpty()) && !pistonHead) {
                            continue;
                        }

                        boolean pistonHeadHasExactSupport = false;
                        if (boxes != null) {
                            for (PEMaterials.CollisionBounds box : boxes) {
                                if (overlapsHorizontally(box,
                                        location.getX() - GROUND_PLAYER_HALF_WIDTH,
                                        location.getZ() - GROUND_PLAYER_HALF_WIDTH,
                                        location.getX() + GROUND_PLAYER_HALF_WIDTH,
                                        location.getZ() + GROUND_PLAYER_HALF_WIDTH)) {
                                    double distance = Math.abs(box.maxY - feetY);
                                    if (distance < groundContactDistance) {
                                        groundContactDistance = distance;
                                        groundContactY = box.maxY;
                                    }
                                }
                                if (overlapsHorizontally(
                                                box,
                                                location.getX() - GROUND_PLAYER_HALF_WIDTH,
                                                location.getZ() - GROUND_PLAYER_HALF_WIDTH,
                                                location.getX() + GROUND_PLAYER_HALF_WIDTH,
                                                location.getZ() + GROUND_PLAYER_HALF_WIDTH
                                        )
                                        && Math.abs(box.maxY - feetY) <= GROUND_SUPPORT_VERTICAL_TOLERANCE) {
                                    this.exactGroundSupport = true;
                                    if (material != null && (supportPosition == null || SupportPosition.closer(
                                            x, y, z, supportPosition.x, supportPosition.y, supportPosition.z,
                                            location.getX(), feetY, location.getZ()))) {
                                        supportPosition = new SupportPosition(x, y, z, material);
                                    }
                                    addGroundSupportMaterial(material);
                                    if (pistonHead) pistonHeadHasExactSupport = true;
                                }

                                if (descending
                                        && overlapsHorizontally(
                                                box,
                                                sweepMinX, sweepMinZ,
                                                sweepMaxX, sweepMaxZ
                                        )
                                        && Math.abs(box.maxY - feetY) <= GROUND_SUPPORT_VERTICAL_TOLERANCE) {
                                    this.landingGroundSupport = true;
                                    addGroundSupportMaterial(material);
                                }

                                if (!this.blockAbove && box.intersects(
                                        playerMinX, headMinY, playerMinZ,
                                        playerMaxX, headMaxY, playerMaxZ)) {
                                    this.blockAbove = true;
                                }
                            }
                        }

                        /*
                         * Prefer the exact state shape above. If it does not
                         * meet the player's feet, retry a piston head using
                         * each legal facing. This covers stale/mismatched
                         * packet state while keeping the fallback scoped to
                         * actual piston-head blocks.
                         */
                        if (pistonHead && !pistonHeadHasExactSupport) {
                            for (PEMaterials.CollisionBounds possibleBox :
                                    PEMaterials.possiblePistonHeadBounds(x, y, z)) {
                                if (!this.exactGroundSupport
                                        && overlapsHorizontally(
                                                possibleBox,
                                                location.getX() - GROUND_PLAYER_HALF_WIDTH,
                                                location.getZ() - GROUND_PLAYER_HALF_WIDTH,
                                                location.getX() + GROUND_PLAYER_HALF_WIDTH,
                                                location.getZ() + GROUND_PLAYER_HALF_WIDTH
                                        )
                                        && Math.abs(possibleBox.maxY - feetY) <= GROUND_SUPPORT_VERTICAL_TOLERANCE) {
                                    this.exactGroundSupport = true;
                                }

                                if (!this.landingGroundSupport
                                        && descending
                                        && overlapsHorizontally(
                                                possibleBox,
                                                sweepMinX, sweepMinZ,
                                                sweepMaxX, sweepMaxZ
                                        )
                                        && Math.abs(possibleBox.maxY - feetY) <= GROUND_SUPPORT_VERTICAL_TOLERANCE) {
                                    this.landingGroundSupport = true;
                                }
                            }
                        }
                    }
                }
            }
        }

        private boolean overlapsHorizontally(PEMaterials.CollisionBounds box,
                                             double minX, double minZ,
                                             double maxX, double maxZ) {
            return box.maxX > minX + GROUND_OVERLAP_EPSILON
                    && box.minX < maxX - GROUND_OVERLAP_EPSILON
                    && box.maxZ > minZ + GROUND_OVERLAP_EPSILON
                    && box.minZ < maxZ - GROUND_OVERLAP_EPSILON;
        }

        private void addGroundSupportMaterial(Material material) {
            if (material != null && !groundSupportMaterials.contains(material)) {
                groundSupportMaterials.add(material);
            }
        }

        public boolean hasBlockAbove() {
            return blockAbove;
        }

        public boolean hasGroundContact(double tolerance) {
            return groundContactDistance <= tolerance;
        }

        /** Top of the closest collision shape under the current footprint. */
        public double getGroundContactY() {
            return groundContactY;
        }

        public boolean hasExactGroundSupport() {
            return exactGroundSupport;
        }

        public boolean hasLandingGroundSupport() {
            return landingGroundSupport;
        }

        /** One nearby partial state is still waiting for its first server-shape read. */
        public boolean hasUnresolvedCollisionShape() {
            return unresolvedCollisionShape;
        }
    }
}
