package com.isekai.rpg.trial;

import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.util.Set;

final class SafeArrival {
    private static final Set<Material> HAZARDS = Set.of(Material.LAVA, Material.WATER, Material.FIRE,
            Material.SOUL_FIRE, Material.CACTUS, Material.MAGMA_BLOCK, Material.CAMPFIRE, Material.SOUL_CAMPFIRE,
            Material.POWDER_SNOW, Material.SWEET_BERRY_BUSH, Material.WITHER_ROSE, Material.POINTED_DRIPSTONE,
            Material.NETHER_PORTAL, Material.END_PORTAL, Material.END_GATEWAY, Material.BUBBLE_COLUMN);

    private SafeArrival() {}

    static Location surface(World world, int x, int z) {
        Block support = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING);
        return standingAt(world, x, support.getY() + 1, z);
    }

    static Location standingAt(World world, int x, int y, int z) {
        if (y <= world.getMinHeight() || y > world.getMaxHeight() - 2) {
            return null;
        }
        Location location = new Location(world, x + 0.5, y, z + 0.5);
        if (!world.getWorldBorder().isInside(location)) {
            return null;
        }
        Block support = world.getBlockAt(x, y - 1, z);
        Block feet = world.getBlockAt(x, y, z);
        Block head = world.getBlockAt(x, y + 1, z);
        if (!support.getType().isSolid() || HAZARDS.contains(support.getType())
                || Tag.LEAVES.isTagged(support.getType())
                || support.getBoundingBox().getMaxY() < y - 0.01
                || !clear(feet) || !clear(head)) {
            return null;
        }
        return location;
    }

    private static boolean clear(Block block) {
        return block.isPassable() && !block.isLiquid() && !HAZARDS.contains(block.getType());
    }
}
