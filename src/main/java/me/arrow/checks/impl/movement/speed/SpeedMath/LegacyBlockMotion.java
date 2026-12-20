package me.arrow.checks.impl.movement.speed.SpeedMath;

/** Block collision effects used before the block speed factor was introduced. */
class LegacyBlockMotion {
    interface SoulSandLookup {
        boolean at(int x, int y, int z);
    }

    static double soulSandFactor(double x, double y, double z, double halfX, double height, double halfZ,
                                 SoulSandLookup blocks) {
        int minX = (int) Math.floor(x - halfX + 0.001D), maxX = (int) Math.floor(x + halfX - 0.001D);
        int minY = (int) Math.floor(y + 0.001D), maxY = (int) Math.floor(y + height - 0.001D);
        int minZ = (int) Math.floor(z - halfZ + 0.001D), maxZ = (int) Math.floor(z + halfZ - 0.001D);
        double factor = 1.0D;
        for (int bx = minX; bx <= maxX; bx++)
            for (int by = minY; by <= maxY; by++)
                for (int bz = minZ; bz <= maxZ; bz++)
                    if (blocks.at(bx, by, bz)) factor *= 0.4D;
        return factor;
    }

    private LegacyBlockMotion() {
    }
}
