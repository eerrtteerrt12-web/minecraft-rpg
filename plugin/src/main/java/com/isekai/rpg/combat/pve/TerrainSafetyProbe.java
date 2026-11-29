package com.isekai.rpg.combat.pve;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java terrain & obstacle safety probe used by AutoDodgeService (D4) and GolemSkillEvadeAI (D5)
 * to validate solid footing, cliff/air-drop limits, and solid wall collisions without requiring Bukkit.
 */
public interface TerrainSafetyProbe {

    enum ProbeResult {
        SAFE,
        WALL_BLOCKED,
        CLIFF_OR_AIR_DROP
    }

    /**
     * Evaluates whether standing at (x, y, z) with given body half-width and height is clear of
     * solid walls/liquids and has solid ground within maxWalkableDropBlocks().
     */
    ProbeResult probePosition(double x, double y, double z, float halfWidth, float height);

    /**
     * Evaluates whether a straight physical movement step from (fromX, fromY, fromZ) to (toX, toY, toZ)
     * is continuously clear of walls and cliff/air drops.
     */
    default ProbeResult probePath(
            double fromX, double fromY, double fromZ,
            double toX, double toY, double toZ,
            float halfWidth, float height
    ) {
        double dist = Math.hypot(toX - fromX, toZ - fromZ);
        int steps = Math.max(2, (int) Math.ceil(dist / 0.25));
        for (int i = 1; i <= steps; i++) {
            double u = i / (double) steps;
            double x = fromX + (toX - fromX) * u;
            double y = fromY + (toY - fromY) * u;
            double z = fromZ + (toZ - fromZ) * u;
            ProbeResult res = probePosition(x, y, z, halfWidth, height);
            if (res != ProbeResult.SAFE) {
                return res;
            }
        }
        return ProbeResult.SAFE;
    }

    default boolean isStandableAndClear(double x, double y, double z, float halfWidth, float height) {
        return probePosition(x, y, z, halfWidth, height) == ProbeResult.SAFE;
    }

    default boolean isStepSafe(
            double fromX, double fromY, double fromZ,
            double toX, double toY, double toZ,
            float halfWidth, float height
    ) {
        return probePath(fromX, fromY, fromZ, toX, toY, toZ, halfWidth, height) == ProbeResult.SAFE;
    }

    default double maxWalkableDropBlocks() {
        return 1.5;
    }

    /**
     * Unobstructed flat ground probe at a fixed floor Y.
     */
    static TerrainSafetyProbe flat(double groundY) {
        return new ConfigurableTerrainProbe(groundY);
    }

    /**
     * Pure-Java configurable terrain probe supporting wall AABBs and cliff/void pits for deterministic
     * W1 Zone 2 (1-wall, 2-wall, cliff drop) unit tests.
     */
    final class ConfigurableTerrainProbe implements TerrainSafetyProbe {

        public record BoxBounds(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
            public boolean intersects(double minX2, double minY2, double minZ2, double maxX2, double maxY2, double maxZ2) {
                return minX2 < maxX && maxX2 > minX
                        && minY2 < maxY && maxY2 > minY
                        && minZ2 < maxZ && maxZ2 > minZ;
            }

            public boolean containsXZ(double x, double z) {
                return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
            }
        }

        private final double baseFloorY;
        private final List<BoxBounds> walls = new ArrayList<>();
        private final List<BoxBounds> cliffDropZones = new ArrayList<>();

        public ConfigurableTerrainProbe(double baseFloorY) {
            this.baseFloorY = baseFloorY;
        }

        public ConfigurableTerrainProbe addWall(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
            walls.add(new BoxBounds(minX, minY, minZ, maxX, maxY, maxZ));
            return this;
        }

        public ConfigurableTerrainProbe addCliffDropZone(double minX, double minZ, double maxX, double maxZ) {
            cliffDropZones.add(new BoxBounds(minX, Double.NEGATIVE_INFINITY, minZ, maxX, Double.POSITIVE_INFINITY, maxZ));
            return this;
        }

        @Override
        public ProbeResult probePosition(double x, double y, double z, float halfWidth, float height) {
            double hw = Math.max(0.15, halfWidth);
            double h = Math.max(0.5, height);
            for (BoxBounds w : walls) {
                if (w.intersects(x - hw, y + 0.05, z - hw, x + hw, y + h, z + hw)) {
                    return ProbeResult.WALL_BLOCKED;
                }
            }
            if (y - baseFloorY > maxWalkableDropBlocks()) {
                return ProbeResult.CLIFF_OR_AIR_DROP;
            }
            for (BoxBounds c : cliffDropZones) {
                if (c.containsXZ(x, z)) {
                    return ProbeResult.CLIFF_OR_AIR_DROP;
                }
            }
            return ProbeResult.SAFE;
        }
    }
}
