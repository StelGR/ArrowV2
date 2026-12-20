package me.arrow.checks.impl.simulation.fullSim;

import me.arrow.utils.custom.BoundingBox;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/** Short-lived, spatially verified piston pushes for one player. */
public class PistonMotion {
    private final Deque<Push> pushes = new ArrayDeque<>();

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
        boolean contact = !retracting && touches(player, piston.getX() + dx, piston.getY() + dy, piston.getZ() + dz, dx, dy, dz);
        boolean slime = false;
        for (Block block : blocks) {
            if (!touches(player, block.getX(), block.getY(), block.getZ(), dx, dy, dz)) continue;
            contact = true;
            String name = block.getType().name();
            slime |= name.equals("SLIME_BLOCK") || name.equals("SLIME");
        }
        if (!contact) return;
        if (pushes.size() >= 8) pushes.removeFirst();
        pushes.addLast(new Push(dx, dy, dz, slime, 2, System.currentTimeMillis()));
    }

    private boolean touches(BoundingBox p, int x, int y, int z, int dx, int dy, int dz) {
        double epsilon = 0.02D;
        return p.getMaxX() > x + Math.min(0, dx) - epsilon && p.getMinX() < x + 1 + Math.max(0, dx) + epsilon
                && p.getMaxY() > y + Math.min(0, dy) - epsilon && p.getMinY() < y + 1 + Math.max(0, dy) + epsilon
                && p.getMaxZ() > z + Math.min(0, dz) - epsilon && p.getMinZ() < z + 1 + Math.max(0, dz) + epsilon;
    }

    synchronized boolean hasRecent() {
        return !pushes.isEmpty() && System.currentTimeMillis() - pushes.peekFirst().created < 1000L;
    }

    synchronized Push next(int latencyTicks, double deltaY) {
        long now = System.currentTimeMillis();
        long lifetime = Math.min(1000L, 200L + Math.max(0, latencyTicks) * 50L);
        for (int i = pushes.size(); i > 0; i--) {
            Push push = pushes.removeFirst();
            if (now - push.created > lifetime) continue;
            // A linked slime can start moving several packets before contact.
            // A stationary or falling packet must not consume its upward launch.
            if (launches(push, deltaY)) return push;
            boolean verticalSlime = push.slime && push.y != 0;
            if (verticalSlime && (deltaY * push.y <= 0.0D || push.remaining == 0)) {
                pushes.addLast(push);
                continue;
            }
            if (verticalSlime || push.remaining > 1) pushes.addFirst(new Push(push.x, push.y, push.z, push.slime, push.remaining - 1, push.created));
            return push;
        }
        return null;
    }

    static final class Push {
        int x, y, z, remaining;
        boolean slime;
        long created;

        Push(int x, int y, int z, boolean slime, int remaining, long created) {
            this.x = x; this.y = y; this.z = z;
            this.slime = slime; this.remaining = remaining; this.created = created;
        }
    }

    // A slime sets the axis velocity to one. The piston can also translate
    // the player this tick, but that translation is never carried into drag.
    static boolean launches(Push push, double dy) {
        if (push == null || !push.slime || push.y == 0) return false;
        double along = dy * push.y;
        return along >= 1.0D - 1.0E-6D && along <= 1.51D + 1.0E-6D;
    }

    // A moving piston clips displacement to at most half a block per tick.
    // Slime additionally sets velocity on the pushed axis.
    static double axis(double base, double actual, int direction, boolean slime) {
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
