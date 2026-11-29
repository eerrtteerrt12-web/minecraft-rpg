package com.isekai.rpg.combat.pve;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;

import java.util.Objects;

/**
 * Paper World implementation of TerrainSafetyProbe for live W1 walls, ledges, and liquid checks.
 */
public final class PaperTerrainSafetyProbe implements TerrainSafetyProbe {

    private final World world;

    public PaperTerrainSafetyProbe(World world) {
        this.world = Objects.requireNonNull(world, "world must not be null");
    }

    @Override
    public ProbeResult probePosition(double x, double y, double z, float halfWidth, float height) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return ProbeResult.WALL_BLOCKED;
        }
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        if (!world.isChunkLoaded(bx >> 4, bz >> 4)) {
            return ProbeResult.WALL_BLOCKED;
        }
        if (y <= world.getMinHeight() || y + height > world.getMaxHeight()) {
            return ProbeResult.CLIFF_OR_AIR_DROP;
        }

        double hw = Math.max(0.2, halfWidth);
        double h = Math.max(0.5, height);
        BoundingBox body = new BoundingBox(x - hw, y + 0.05, z - hw, x + hw, y + h, z + hw);
        if (world.hasCollisionsIn(body)) {
            return ProbeResult.WALL_BLOCKED;
        }

        Location feet = new Location(world, x, y, z);
        if (feet.getBlock().isLiquid()) {
            return ProbeResult.CLIFF_OR_AIR_DROP;
        }

        boolean foundGround = false;
        for (double dy = 0.05; dy <= maxWalkableDropBlocks() + 0.1; dy += 0.35) {
            Block below = new Location(world, x, y - dy, z).getBlock();
            if (below.isLiquid()) {
                return ProbeResult.CLIFF_OR_AIR_DROP;
            }
            if (below.getType().isSolid() && below.getType() != Material.AIR) {
                foundGround = true;
                break;
            }
        }
        return foundGround ? ProbeResult.SAFE : ProbeResult.CLIFF_OR_AIR_DROP;
    }
}
