package me.arrow.checks.impl.simulation.fullSim;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import me.arrow.managers.profile.Profile;
import me.arrow.playerdata.data.impl.MovementData;
import me.arrow.utils.custom.BoundingBox;
import me.arrow.utils.custom.CustomLocation;
import me.arrow.utils.custom.PotionType;
import org.bukkit.Material;

/** Tracks the block contact from one move to the next, as the client does. */
public class StuckMotion {
    private int next, applied;
    private boolean initialized, resetCarry;

    public void reset() {
        next = applied = 0;
        initialized = resetCarry = false;
    }

    public void update(Profile profile, MovementData data) {
        if (profile.getTeleportData().isTeleporting() || data.getLocation() == null
                || data.getLastLocation() == null || profile.getBoundingBox() == null) {
            reset();
            applied = -1;
            return;
        }

        BoundingBox box = profile.getBoundingBox();
        double width = (box.getMaxX() - box.getMinX()) * 0.5D;
        double height = box.getMaxY() - box.getMinY();
        // Bounding boxes can lose precision at large coordinates.
        if (width < 0.05D || width > 0.6D) width = 0.3D;
        if (height < 0.1D || height > 2.5D) height = 1.8D;
        CustomLocation from = data.getLastLocation(), to = data.getLocation();
        if (!initialized) {
            next = contact(profile, from, from, width, height);
            initialized = true;
        }

        resetCarry = applied > 0;
        applied = next;
        ClientVersion version = profile.getVersion();
        boolean swept = version != null && version.isNewerThanOrEquals(ClientVersion.V_1_21);
        next = contact(profile, swept ? from : to, to, width, height);
    }

    // 0 is clear, -1 is unknown, 1 is web, 2 is Weaving, 3 is powder snow and 4 is berry bush.
    public boolean unknown() { return applied < 0; }
    public boolean stuck() { return applied > 0; }
    public boolean web() { return applied == 1 || applied == 2; }
    public boolean resetCarry() { return resetCarry; }
    public double horizontalScale() { return applied == 3 ? (double) 0.9F : applied == 4 ? (double) 0.8F : applied == 2 ? 0.5D : applied == 1 ? 0.25D : 1.0D; }
    public double verticalScale() { return applied == 3 ? 1.5D : applied == 4 ? 0.75D : applied == 2 ? 0.25D : applied == 1 ? (double) 0.05F : 1.0D; }

    private int contact(Profile profile, CustomLocation from, CustomLocation to, double width, double height) {
        double x0 = from.getX(), y0 = from.getY(), z0 = from.getZ();
        double x1 = to.getX(), y1 = to.getY(), z1 = to.getZ();
        if (Math.abs(x1 - x0) > 4 || Math.abs(y1 - y0) > 4 || Math.abs(z1 - z0) > 4) return -1;

        double epsilon = 0.001D;
        int minX = floor(Math.min(x0, x1) - width), maxX = floor(Math.max(x0, x1) + width);
        int minY = floor(Math.min(y0, y1)), maxY = floor(Math.max(y0, y1) + height);
        int minZ = floor(Math.min(z0, z1) - width), maxZ = floor(Math.max(z0, z1) + width);
        boolean unknown = false;
        int effect = 0, bestX = 0, bestY = 0, bestZ = 0;
        double bestEntry = -1.0D;
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    Material material = profile.getClientWorldTracker().getClientMaterial(x, y, z);
                    if (material != null && !isWeb(material) && !material.name().equals("POWDER_SNOW")
                            && !material.name().equals("SWEET_BERRY_BUSH")) continue;
                    double entry = entryTime(x0, y0, z0, x1, y1, z1,
                            x - width + epsilon, y - height + epsilon, z - width + epsilon,
                            x + 1 + width - epsilon, y + 1 - epsilon, z + 1 + width - epsilon);
                    if (entry < 0.0D) continue;
                    if (material == null) {
                        unknown = true;
                        continue;
                    }
                    int candidate;
                    if (material.name().equals("POWDER_SNOW")) {
                        if (!insideBlock(x1, y1, z1, x, y, z)) continue;
                        candidate = 3;
                    } else if (material.name().equals("SWEET_BERRY_BUSH")) {
                        ClientVersion version = profile.getVersion();
                        if (!profile.isBedrockPlayer() && version != null && version.isOlderThan(ClientVersion.V_1_14)) continue;
                        candidate = 4;
                    } else {
                        ClientVersion version = profile.getVersion();
                        boolean weaving = (profile.isBedrockPlayer()
                                || (version != null && version.isNewerThanOrEquals(ClientVersion.V_1_21)))
                                && profile.getPotionData().getPotionEffectLevel(PotionType.WEAVING) > 0;
                        candidate = weaving ? 2 : 1;
                    }
                    // makeStuckInBlock replaces the previous multiplier. A swept
                    // contact reached later takes precedence over an earlier one.
                    if (entry > bestEntry || (entry == bestEntry && visitsAfter(x, y, z, bestX, bestY, bestZ,
                            x1 - x0, y1 - y0, z1 - z0))) {
                        effect = candidate;
                        bestEntry = entry;
                        bestX = x;
                        bestY = y;
                        bestZ = z;
                    }
                }
            }
        }
        return effect != 0 ? effect : unknown ? -1 : 0;
    }

    static boolean visitsAfter(int x, int y, int z, int bx, int by, int bz, double dx, double dy, double dz) {
        if (dx * dx + dy * dy + dz * dz < 1.0E-10D) {
            if (z != bz) return z > bz;
            if (y != by) return y > by;
            return x > bx;
        }
        // Moving visits are ordered along Y, then the dominant horizontal
        // axis, then the other axis. Zero components use the positive direction.
        if (y != by) return dy < 0.0D ? y < by : y > by;
        if (Math.abs(dx) >= Math.abs(dz)) {
            if (x != bx) return dx < 0.0D ? x < bx : x > bx;
            return dz < 0.0D ? z < bz : z > bz;
        }
        if (z != bz) return dz < 0.0D ? z < bz : z > bz;
        return dx < 0.0D ? x < bx : x > bx;
    }

    static boolean isWeb(Material material) {
        String name = material.name();
        return name.equals("WEB") || name.equals("COBWEB") || name.equals("LEGACY_WEB");
    }

    /** Clip a downward move to a known top under the starting footprint. */
    public static double clipToSupport(double movement, double feetY, double supportY) {
        if (movement >= 0.0D || !Double.isFinite(feetY) || !Double.isFinite(supportY)
                || supportY > feetY + 1.0E-6D) return movement;
        return Math.max(movement, Math.min(0.0D, supportY - feetY));
    }

    static boolean insideBlock(double x, double y, double z, int bx, int by, int bz) {
        return floor(x) == bx && floor(y) == by && floor(z) == bz;
    }

    static boolean intersects(double x0, double y0, double z0, double x1, double y1, double z1,
                              double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        return entryTime(x0, y0, z0, x1, y1, z1, minX, minY, minZ, maxX, maxY, maxZ) >= 0.0D;
    }

    private static double entryTime(double x0, double y0, double z0, double x1, double y1, double z1,
                                    double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        double[] interval = {0.0D, 1.0D};
        return clip(x0, x1, minX, maxX, interval) && clip(y0, y1, minY, maxY, interval)
                && clip(z0, z1, minZ, maxZ, interval) ? interval[0] : -1.0D;
    }

    private static boolean clip(double start, double end, double min, double max, double[] interval) {
        double delta = end - start;
        if (Math.abs(delta) < 1.0E-12D) return start > min && start < max;
        double a = (min - start) / delta, b = (max - start) / delta;
        interval[0] = Math.max(interval[0], Math.min(a, b));
        interval[1] = Math.min(interval[1], Math.max(a, b));
        return interval[0] < interval[1];
    }

    private static int floor(double value) {
        int i = (int) value;
        return value < i ? i - 1 : i;
    }
}
