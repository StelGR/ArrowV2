package me.arrow.playerdata.data.impl.worldcomp;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import lombok.Getter;
import me.arrow.managers.profile.Profile;
import me.arrow.playerdata.processors.Processor;
import me.arrow.utils.CollisionUtils;
import me.arrow.utils.TaskUtils;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.PotentSulfur;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

public class GeysersTracker implements Processor {

    int PUSH_GRACE_TICKS = 2;
    int SCAN_DOWN_BLOCKS = 32;

    Profile profile;

    @Getter
    volatile boolean beingPushedByGeyser;

    // Maximum pre-launch vertical speed for the last intersected active column.
    private volatile double launchLimit;

    int trackerTick;
    int lastPushedTick = Integer.MIN_VALUE;

    public GeysersTracker(Profile profile) {
        this.profile = profile;
        start(profile.getPlayer());
    }

    public void start(Player player) {
        if (player == null) {
            return;
        }

        TaskUtils.playerTimer(player, 1L, 1L, () -> tick(player));
    }

    public void stop() {
        beingPushedByGeyser = false;
        launchLimit = 0.0D;
        lastPushedTick = Integer.MIN_VALUE;
        trackerTick = 0;
    }

    public boolean isBeingPushed() {
        int diff = trackerTick - lastPushedTick;
        return diff >= 0 && diff <= PUSH_GRACE_TICKS;
    }

    private void tick(Player player) {
        trackerTick++;

        if (player == null || !player.isOnline() || player.isDead()) {
            beingPushedByGeyser = false;
            launchLimit = 0.0D;
            return;
        }

        double limit = getActiveGeyserLimit(player);
        boolean pushed = limit > 0.0D;
        launchLimit = limit;
        beingPushedByGeyser = pushed;

        if (pushed) {
            lastPushedTick = trackerTick;
        }
    }

    /** Returns the launch threshold only for an unobstructed active geyser column. */
    public double getLaunchLimit() {
        return launchLimit;
    }

    private double getActiveGeyserLimit(Player player) {
        try {
            if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_26_2)) return 0.0D;
            World world = player.getWorld();
            BoundingBox box = player.getBoundingBox();
            int minX = floor(box.getMinX() + 1.0E-7D), maxX = floor(box.getMaxX() - 1.0E-7D);
            int minZ = floor(box.getMinZ() + 1.0E-7D), maxZ = floor(box.getMaxZ() - 1.0E-7D);
            int topY = Math.min(world.getMaxHeight() - 1, floor(box.getMinY()));
            int bottomY = Math.max(world.getMinHeight(), topY - SCAN_DOWN_BLOCKS);
            double limit = 0.0D;
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
                    for (int y = topY; y >= bottomY; y--) {
                        Block block = world.getBlockAt(x, y, z);
                        if (!block.getType().name().equals("POTENT_SULFUR") || !(block.getBlockData() instanceof PotentSulfur)) continue;
                        PotentSulfur sulfur = (PotentSulfur) block.getBlockData();
                        if (!isActiveGeyserState(sulfur.getPotentSulfurState())) continue;
                        int waterHeight = waterHeight(world, x, y, z);
                        if (waterHeight <= 0) continue;
                        int height = 0;
                        while (height < 6 * waterHeight && y + 1 + height < world.getMaxHeight()
                                && world.getBlockAt(x, y + 1 + height, z).isPassable()) height++;
                        if (height > 0 && box.getMaxY() > y + 1 && box.getMinY() < y + 1 + height) {
                            limit = Math.max(limit, 0.3F + waterHeight * 0.1D);
                        }
                    }
                }
            }
            return limit;
        } catch (LinkageError ignored) {
            return 0.0D;
        }
    }

    private int waterHeight(World world, int x, int y, int z) {
        return waterColumnHeight(offset -> {
            if (y + offset >= world.getMaxHeight()) return -1;
            Block block = world.getBlockAt(x, y + offset, z);
            if (!block.isPassable()) return -1;
            return isSourceWater(block) ? 1 : 0;
        });
    }

    // The source must be found within five blocks. Five water blocks leave
    // no position for the gas source in vanilla's search.
    static int waterColumnHeight(java.util.function.IntUnaryOperator blockAt) {
        for (int offset = 1; offset <= 5; offset++) {
            int block = blockAt.applyAsInt(offset);
            if (block < 0) return 0;
            if (block == 0) return offset - 1;
        }
        return 0;
    }

    private boolean isSourceWater(Block block) {
        String name = block.getType().name();
        if (name.equals("BUBBLE_COLUMN") || name.equals("KELP") || name.equals("KELP_PLANT")
                || name.equals("SEAGRASS") || name.equals("TALL_SEAGRASS")) return true;
        org.bukkit.block.data.BlockData data = block.getBlockData();
        if (name.equals("WATER") && data instanceof org.bukkit.block.data.Levelled)
            return ((org.bukkit.block.data.Levelled) data).getLevel() == 0;
        return data instanceof org.bukkit.block.data.Waterlogged
                && ((org.bukkit.block.data.Waterlogged) data).isWaterlogged();
    }

    private boolean isActiveGeyserState(PotentSulfur.State state) {
        if (state == null) {
            return false;
        }

        String name = state.name();

        return name.equals("ERUPTING")
                || name.equals("CONTINUOUS");
    }

    private static int floor(double value) {
        int i = (int) value;
        return value < i ? i - 1 : i;
    }

    @Override
    public void process() {

    }
}