package me.arrow.playerdata.data.impl;

import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import me.arrow.managers.profile.Profile;
import me.arrow.playerdata.cache.ChunkCache;
import me.arrow.utils.custom.BoundingBox;
import org.bukkit.Material;
import org.bukkit.World;

import java.util.Arrays;
import java.util.List;
import me.arrow.utils.custom.materials.PEMaterials.CollisionBounds;

/** Bubble columns modify velocity after travel, once per intersected column block. */
public class BubbleMotion {
    static final BubbleMotion NONE = new BubbleMotion(new int[0]);
    private final int[] contacts;

    BubbleMotion(int[] contacts) {
        this.contacts = contacts;
    }

    static BubbleMotion contact(Profile profile, MovementData data) {
        ClientVersion version = profile.getVersion();
        if (!profile.isBedrockPlayer() && version != null && version != ClientVersion.UNKNOWN
                && version.isOlderThan(ClientVersion.V_1_13)) return NONE;
        if ((!data.isNearBubble() && !data.isInsideWater()) || data.getLocation() == null) return NONE;
        World world = data.getLocation().getWorld();
        BoundingBox box = profile.getBoundingBox();
        if (world == null || box == null) return NONE;
        int minX = floor(box.getMinX() + 1.0E-7D), maxX = floor(box.getMaxX() - 1.0E-7D);
        int minY = floor(box.getMinY() + 1.0E-7D), maxY = floor(box.getMaxY() - 1.0E-7D);
        int minZ = floor(box.getMinZ() + 1.0E-7D), maxZ = floor(box.getMaxZ() - 1.0E-7D);
        int[] contacts = new int[16];
        int count = 0;
        ChunkCache cache = ChunkCache.get();
        for (int z = minZ; z <= maxZ; z++) for (int y = minY; y <= maxY; y++) for (int x = minX; x <= maxX; x++) {
            Material material = profile.getClientWorldTracker().getClientMaterial(x, y, z);
            if (material == null || !material.name().equals("BUBBLE_COLUMN")) continue;
            WrappedBlockState state = profile.getClientWorldTracker().getClientOverrideState(x, y, z);
            if (state == null) state = cache.getBlockState(world, x, y, z);
            if (state == null) continue;
            Material above = profile.getClientWorldTracker().getClientMaterial(x, y + 1, z);
            boolean fluid = cache.isWaterLogged(world, x, y + 1, z)
                    || (above != null && (ChunkCache.isWaterMaterial(above) || ChunkCache.isLavaMaterial(above)));
            List<CollisionBounds> shape = above == null ? null : profile.getClientWorldTracker()
                    .getCollisionBounds(world, x, y + 1, z, above);
            boolean surface = above != null && !fluid && shape != null && shape.isEmpty();
            if (count < contacts.length) contacts[count++] = state.isDrag() ? (surface ? -2 : -1) : (surface ? 2 : 1);
        }
        return count == 0 ? NONE : new BubbleMotion(Arrays.copyOf(contacts, count));
    }

    public boolean active() { return contacts.length != 0; }

    double apply(double velocity) {
        for (int contact : contacts) {
            if (contact < 0) velocity = Math.max(contact == -2 ? -0.9D : -0.3D, velocity - 0.03D);
            else velocity = Math.min(contact == 2 ? 1.8D : 0.7D, velocity + (contact == 2 ? 0.1D : 0.06D));
        }
        return velocity;
    }

    private static int floor(double value) { return (int) Math.floor(value); }
}
