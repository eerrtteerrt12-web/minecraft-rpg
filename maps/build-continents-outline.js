// Update only the northern landmass in the editable 1:32 overview.
var world = wp.getWorld().fromFile(arguments[0]).go();
var surface = world.getDimensions().iterator().next();
var File = Java.type("java.io.File");
var Point = Java.type("java.awt.Point");
var ImageIO = Java.type("javax.imageio.ImageIO");
var Terrain = Java.type("org.pepsoft.worldpainter.Terrain");
var Border = Java.type("org.pepsoft.worldpainter.Dimension$Border");
var Biome = Java.type("org.pepsoft.worldpainter.layers.Biome").INSTANCE;
var Frost = Java.type("org.pepsoft.worldpainter.layers.Frost").INSTANCE;
var Files = Java.type("java.nio.file.Files");
var StandardCharsets = Java.type("java.nio.charset.StandardCharsets");
var FloatArray = Java.type("float[]");
var ShortArray = Java.type("short[]");
var BooleanArray = Java.type("boolean[]");

var WIDTH = 1800, DEPTH = 1280, SEA = 62;
var X0 = 490, Z0 = 0, X1 = 1390, Z1 = 352;
var patchWidth = X1 - X0, patchDepth = Z1 - Z0;
var area = patchWidth * patchDepth;
var previous = new ShortArray(area);
var land = new BooleanArray(area);
var distance = new FloatArray(area);
var preview = ImageIO.read(new File(arguments[1]));
if (preview.getWidth() !== WIDTH || preview.getHeight() !== DEPTH) {
    throw new Error("The overview image and WorldPainter coordinates are not aligned.");
}

function index(x, z) {
    return (z - Z0) * patchWidth + x - X0;
}

function sample(x, z) {
    if (x < X0 || x >= X1 - 1 || z < Z0 || z >= Z1 - 1) {
        return 0;
    }
    var ix = Math.floor(x), iz = Math.floor(z);
    var u = x - ix, v = z - iz, p = index(ix, iz);
    return (previous[p] * (1 - u) + previous[p + 1] * u) * (1 - v)
        + (previous[p + patchWidth] * (1 - u) + previous[p + patchWidth + 1] * u) * v;
}

var previousLand = 0, currentLand = 0, lastNorthRow = -1, firstSouthRow = DEPTH;
var northernBounds = [WIDTH, DEPTH, -1, -1];
for (var z = Z0; z < Z1; z++) {
    for (var x = X0; x < X1; x++) {
        var before = surface.getIntHeightAt(x, z);
        previous[index(x, z)] = before;
        if (before >= SEA) {
            previousLand++;
        }
    }
}
for (var z = Z0; z < Z1; z++) {
    for (var x = X0; x < X1; x++) {
        var i = index(x, z);
        land[i] = sample(940 + (x - 940) / 1.31, 139 + (z - 143) / 1.30) >= SEA - 0.5;
        if (land[i]) {
            currentLand++;
            lastNorthRow = Math.max(lastNorthRow, z);
            northernBounds[0] = Math.min(northernBounds[0], x);
            northernBounds[1] = Math.min(northernBounds[1], z);
            northernBounds[2] = Math.max(northernBounds[2], x);
            northernBounds[3] = Math.max(northernBounds[3], z);
        }
    }
}
for (var z = Z1; z < DEPTH && firstSouthRow === DEPTH; z++) {
    for (var x = 0; x < WIDTH; x++) {
        if (surface.getIntHeightAt(x, z) >= SEA) {
            firstSouthRow = z;
            break;
        }
    }
}
var oceanRows = firstSouthRow - lastNorthRow - 1;
if (previousLand <= 0 || currentLand / previousLand < 1.55
        || currentLand / previousLand > 2.00 || oceanRows < 70) {
    throw new Error("The new northern coastline is outside the area or ocean-gap target.");
}

// Chamfer distance to the nearest coast, used for shallow shelves and gentle field slopes.
var diagonal = Math.sqrt(2);
for (var z = 0; z < patchDepth; z++) {
    for (var x = 0; x < patchWidth; x++) {
        var i = z * patchWidth + x;
        var beach = (x > 0 && land[i] !== land[i - 1])
            || (x + 1 < patchWidth && land[i] !== land[i + 1])
            || (z > 0 && land[i] !== land[i - patchWidth])
            || (z + 1 < patchDepth && land[i] !== land[i + patchWidth]);
        distance[i] = beach ? 0.5 : 10000;
    }
}
for (var z = 1; z < patchDepth; z++) {
    for (var x = 1; x < patchWidth - 1; x++) {
        var i = z * patchWidth + x;
        distance[i] = Math.min(distance[i], distance[i - 1] + 1, distance[i - patchWidth] + 1,
            distance[i - patchWidth - 1] + diagonal, distance[i - patchWidth + 1] + diagonal);
    }
}
for (var z = patchDepth - 2; z >= 0; z--) {
    for (var x = patchWidth - 2; x >= 1; x--) {
        var i = z * patchWidth + x;
        distance[i] = Math.min(distance[i], distance[i + 1] + 1, distance[i + patchWidth] + 1,
            distance[i + patchWidth - 1] + diagonal, distance[i + patchWidth + 1] + diagonal);
    }
}

function clamp01(t) {
    return Math.max(0, Math.min(1, t));
}

function smooth(t) {
    t = clamp01(t);
    return t * t * (3 - 2 * t);
}

function blend(a, b, t) {
    return Math.round(a + (b - a) * clamp01(t));
}

function colour(a, b, t) {
    return (blend(a[0], b[0], t) << 16) | (blend(a[1], b[1], t) << 8) | blend(a[2], b[2], t);
}

var grassBlocks = 0, lowest = 319, highest = -64;
surface.setEventsInhibited(true);
try {
    for (var z = Z0; z < Z1; z++) {
        for (var x = X0; x < X1; x++) {
            var i = index(x, z), shoreDistance = distance[i];
            if (!land[i] && shoreDistance >= 84 && previous[i] < SEA) {
                continue;
            }
            var y;
            if (land[i]) {
                var softRelief = 6 * Math.sin(x / 64 + z / 30) * Math.sin(z / 45)
                    + 2 * Math.cos(x / 33 - z / 17);
                y = SEA + Math.max(0, Math.round(shoreDistance / 4))
                    + Math.round((5 + softRelief / 2) * smooth(shoreDistance / 29))
                    + Math.round(softRelief * smooth((shoreDistance - 14) / 29) / 2);
                y = Math.max(SEA, Math.min(83, y));
                var beachSand = shoreDistance <= 3.6;
                surface.setTerrainAt(x, z, beachSand ? Terrain.SAND : Terrain.GRASS);
                surface.setLayerValueAt(Biome, x, z, 1); // minecraft:plains
                if (!beachSand) {
                    grassBlocks++;
                }
                lowest = Math.min(lowest, y);
                highest = Math.max(highest, y);
                preview.setRGB(x, z, beachSand ? colour([196, 203, 150], [167, 182, 122], shoreDistance / 4)
                    : colour([115, 151, 81], [167, 179, 99], 0.3 + 0.7 * (y - SEA) / 21 + softRelief / 60));
            } else {
                var shelfY = SEA - Math.max(1, Math.min(37, Math.round(shoreDistance * 0.59 + 1)));
                var blendToOld = smooth((shoreDistance - 32) / 52);
                y = Math.min(SEA - 1, blend(shelfY, previous[i], blendToOld));
                surface.setTerrainAt(x, z, shoreDistance < 22 ? Terrain.SAND : Terrain.GRAVEL);
                surface.setLayerValueAt(Biome, x, z, y < 41 ? 24 : 0); // deep ocean / ocean
                var waterRgb = colour([26, 56, 78], [91, 154, 158], Math.pow(clamp01((y - 3) / 59), 1.7));
                var oldRgb = preview.getRGB(x, z);
                var oceanRgb = colour([(waterRgb >>> 16) & 255, (waterRgb >>> 8) & 255, waterRgb & 255],
                    [(oldRgb >>> 16) & 255, (oldRgb >>> 8) & 255, oldRgb & 255], blendToOld);
                preview.setRGB(x, z, oceanRgb);
            }
            surface.setHeightAt(x, z, y);
            surface.setWaterLevelAt(x, z, SEA);
            surface.setBitLayerValueAt(Frost, x, z, false);
        }
    }
} finally {
    surface.setEventsInhibited(false);
}

var verificationLocations = {};
[["central", 500, 650], ["second", 1500, 750], ["north", 950, 145],
 ["east_sea", 1170, 625], ["north_sea", 940, 308]].forEach(function (location) {
    var x = location[1], z = location[2], ground = surface.getIntHeightAt(x, z);
    verificationLocations[location[0]] = {
        x: x, y: Math.max(ground, SEA) + 1, z: z, ground_y: ground,
        water_y: surface.getWaterLevelAt(x, z), frost: surface.getBitLayerValueAt(Frost, x, z)
    };
});
if (verificationLocations.north.ground_y <= SEA || verificationLocations.north.frost
        || verificationLocations.north_sea.ground_y >= SEA || verificationLocations.east_sea.ground_y >= SEA) {
    throw new Error("The expanded plains or separation seas failed coordinate validation.");
}
var result = {
    world: "world_three_continents_outline",
    scale: "1:32",
    projection: { min_x: 0, min_z: 0, width: WIDTH, depth: DEPTH, blocks_per_pixel: 1 },
    sea_level: SEA,
    north: {
        previous_land_blocks: previousLand, current_land_blocks: currentLand, grass_blocks: grassBlocks,
        area_increase_percent: Math.round((currentLand / previousLand - 1) * 1000) / 10,
        bounds_xz: northernBounds, surface_y: [lowest, highest], ocean_rows_to_south: oceanRows
    },
    locations: verificationLocations
};
world.setName(result.world);
world.setSpawnPoint(new Point(500, 650));
world.setMapFeatures(false);
surface.setBorder(Border.ENDLESS_WATER);
surface.setBorderLevel(SEA);
surface.setBorderSize(1);
wp.saveWorld(world).toFile(arguments[2]).go();
ImageIO.write(preview, "png", new File(arguments[3]));
var json = JSON.stringify(result, null, 2) + "\n";
Files.writeString(new File(arguments[4]).toPath(), json, StandardCharsets.UTF_8);
print(json);
wp.exportWorld(world).toDirectory(arguments[5]).go();
print("OUTLINE_EXPORT_DONE");
