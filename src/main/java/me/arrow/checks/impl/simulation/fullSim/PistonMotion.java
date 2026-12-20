package me.arrow.checks.impl.simulation.fullSim;

import me.arrow.utils.custom.BoundingBox;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Short-lived, spatially verified piston pushes for one player. */
public class PistonMotion {
    private final Deque<Motion> pushes = new ArrayDeque<>();

    static BlockFace facing(Block piston, BlockFace fallback) {
        try {
            if (piston.getBlockData() instanceof org.bukkit.block.data.Directional) {
                return ((org.bukkit.block.data.Directional) piston.getBlockData()).getFacing();
            }
        } catch (LinkageError ignored) {
            // Legacy servers expose the facing through the block data byte.
        }
        switch (piston.getData() & 7) {
            case 0: return BlockFace.DOWN;
            case 1: return BlockFace.UP;
            case 2: return BlockFace.NORTH;
            case 3: return BlockFace.SOUTH;
            case 4: return BlockFace.WEST;
            case 5: return BlockFace.EAST;
            default: return fallback;
        }
    }

    synchronized void record(BoundingBox player, Block piston, BlockFace facing, List<Block> blocks, boolean retracting) {
        BlockFace direction = retracting && facing != null ? facing.getOppositeFace() : facing;
        if (player == null || direction == null) return;
        int dx = direction.getModX(), dy = direction.getModY(), dz = direction.getModZ();
        if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) != 1) return;
        // Save the moved blocks themselves. The player can enter the swept
        // volume after the Bukkit event, particularly for side-linked slime.
        List<Cell> cells = new ArrayList<>();
        if (!retracting) cells.add(new Cell(piston.getX() + dx, piston.getY() + dy, piston.getZ() + dz, false));
        for (Block block : blocks) {
            String name = block.getType().name();
            cells.add(new Cell(block.getX(), block.getY(), block.getZ(),
                    name.equals("SLIME_BLOCK") || name.equals("SLIME")));
        }
        if (cells.isEmpty()) return;
        if (pushes.size() >= 8) pushes.removeFirst();
        pushes.addLast(new Motion(dx, dy, dz, cells, System.currentTimeMillis()));
    }

    private static boolean touches(BoundingBox p, Cell cell, int dx, int dy, int dz) {
        double epsilon = 0.02D;
        return p.getMaxX() > cell.x + Math.min(0, dx) - epsilon && p.getMinX() < cell.x + 1 + Math.max(0, dx) + epsilon
                && p.getMaxY() > cell.y + Math.min(0, dy) - epsilon && p.getMinY() < cell.y + 1 + Math.max(0, dy) + epsilon
                && p.getMaxZ() > cell.z + Math.min(0, dz) - epsilon && p.getMinZ() < cell.z + 1 + Math.max(0, dz) + epsilon;
    }

    synchronized boolean hasRecent() {
        return !pushes.isEmpty() && System.currentTimeMillis() - pushes.peekFirst().created < 1000L;
    }

    synchronized boolean hasPending() {
        return !pushes.isEmpty();
    }

    synchronized Push next(int latencyTicks, double deltaX, double deltaY, double deltaZ, BoundingBox player) {
        long now = System.currentTimeMillis();
        long lifetime = Math.min(1000L, 200L + Math.max(0, latencyTicks) * 50L);
        for (int i = pushes.size(); i > 0; i--) {
            Motion motion = pushes.removeFirst();
            if (now - motion.created > lifetime) continue;
            if (player != null) {
                boolean contact = false, slime = false;
                for (Cell cell : motion.cells) {
                    if (!touches(player, cell, motion.x, motion.y, motion.z)) continue;
                    contact = true;
                    slime |= cell.slime;
                }
                if (contact && motion.active == null) {
                    motion.active = new Push(motion.x, motion.y, motion.z, slime, 2, motion.created);
                } else if (slime && motion.active != null) {
                    motion.active.slime = true;
                }
            }
            Push push = motion.active;
            if (push == null) {
                pushes.addLast(motion);
                continue;
            }
            // Slime launches can arrive after the initial piston displacement.
            if (launches(push, deltaY) || horizontalLaunch(push, deltaX, deltaZ)) return push;
            boolean verticalSlime = push.slime && push.y != 0;
            boolean horizontalSlime = push.slime && (push.x != 0 || push.z != 0);
            if ((verticalSlime && deltaY * push.y <= 0.0D) || push.remaining <= 0) {
                if (verticalSlime || horizontalSlime) pushes.addLast(motion);
                continue;
            }
            push.remaining--;
            if (verticalSlime || horizontalSlime) pushes.addLast(motion);
            else if (push.remaining > 0) pushes.addFirst(motion);
            return push;
        }
        return null;
    }

    private static final class Cell {
        final int x, y, z;
        final boolean slime;
        Cell(int x, int y, int z, boolean slime) {
            this.x = x; this.y = y; this.z = z; this.slime = slime;
        }
    }

    private static final class Motion {
        final int x, y, z;
        final List<Cell> cells;
        final long created;
        Push active;
        Motion(int x, int y, int z, List<Cell> cells, long created) {
            this.x = x; this.y = y; this.z = z; this.cells = cells; this.created = created;
        }
    }

    public static final class Push {
        public final int x, y, z;
        int remaining;
        public boolean slime;
        long created;

        Push(int x, int y, int z, boolean slime, int remaining, long created) {
            this.x = x; this.y = y; this.z = z;
            this.slime = slime; this.remaining = remaining; this.created = created;
        }
    }

    static boolean horizontalLaunch(Push push, double dx, double dz) {
        if (push == null || !push.slime || push.y != 0) return false;
        double along = dx * push.x + dz * push.z;
        return along >= 0.75D && along <= 1.51D;
    }

    // A slime sets the axis velocity to one. The piston can also translate
    // the player this tick, but that translation is never carried into drag.
    public static boolean launches(Push push, double dy) {
        if (push == null || !push.slime || push.y == 0) return false;
        double along = dy * push.y;
        return along >= 1.0D - 1.0E-6D && along <= 1.51D + 1.0E-6D;
    }

    // Slime sets the pushed axis velocity before drag and player input.
    // The packet can describe either the immediate or the dragged launch.
    public static double horizontalAxis(double base, double actual, int direction, boolean slime, double inputLimit) {
        double result = axis(base, actual, direction, false);
        if (!slime || direction == 0) return result;
        double limit = Math.max(0.0D, inputLimit);
        for (double launch : new double[]{1.0D, 0.98D}) {
            double center = direction * launch;
            double candidate = center + Math.max(-limit, Math.min(limit, actual - center));
            if (Math.abs(actual - candidate) < Math.abs(actual - result)) result = candidate;
        }
        return result;
    }

    // A moving piston clips displacement to at most half a block per tick.
    // Slime additionally sets velocity on the pushed axis.
    public static double axis(double base, double actual, int direction, boolean slime) {
        if (direction == 0) return base;
        double signed = (actual - base) * direction;
        double displacement = Math.max(0.0D, Math.min(0.51D, signed));
        double result = base + direction * displacement;
        if (slime) {
            // Slime replaces the velocity on the pushed axis. Piston displacement
            // can be observed in the same packet or in the preceding one.
            double launch = direction * Math.max(1.0D, Math.min(1.51D, actual * direction));
            if (Math.abs(actual - launch) < Math.abs(actual - result)) result = launch;
        }
        return result;
    }
}
