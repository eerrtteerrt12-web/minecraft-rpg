// Headless WorldPainter 2.27.1 build & Paper 1.21.8 export script for Three Continents V2 (1:32).
// Run via JDK 21:
//   java.exe -Xmx6G -Djava.util.prefs.PreferencesFactory=ExportPreferences ^
//     -cp "C:\마인크래프트 로컬\three-continents-v2-dev\verification;C:\마인크래프트 로컬\tools\WorldPainter-2.27.1\WorldPainter\lib\*" ^
//     org.pepsoft.worldpainter.tools.ScriptingTool ^
//     C:\Users\eerrt\OneDrive\Documents\마인크래프트\maps\v2\export-v2.js

var Border = Java.type("org.pepsoft.worldpainter.Dimension$Border");
var Terrain = Java.type("org.pepsoft.worldpainter.Terrain");
var Biome = Java.type("org.pepsoft.worldpainter.layers.Biome").INSTANCE;
var Frost = Java.type("org.pepsoft.worldpainter.layers.Frost").INSTANCE;
var Point = Java.type("java.awt.Point");
var File = Java.type("java.io.File");
var ByteBuffer = Java.type("java.nio.ByteBuffer");
var ByteOrder = Java.type("java.nio.ByteOrder");
var Files = Java.type("java.nio.file.Files");
var StandardCharsets = Java.type("java.nio.charset.StandardCharsets");

var WIDTH = 1800;
var DEPTH = 1280;
var TILE_EAST_PAD = 1920;
var SEA = 62;

var DATA_DIR = "C:/Users/eerrt/OneDrive/Documents/마인크래프트/maps/v2/data";
var VERIFY_DIR = "C:/마인크래프트 로컬/three-continents-v2-dev/verification";
var WORLD_OUT = "C:/Users/eerrt/OneDrive/Documents/마인크래프트/maps/v2/three-continents-v2.world";
var EXPORT_DIR = "C:/마인크래프트 로컬/three-continents-v2-dev";

print("Creating v2 world from 16-bit heightmap...");
var heightMap = wp.getHeightMap().fromFile(DATA_DIR + "/height_16bit.png").go();
var mapFormat = wp.getMapFormat().withId("org.pepsoft.anvil.1.20.5").go();
var world = wp.createWorld()
    .fromHeightMap(heightMap)
    .scale(100)
    .fromLevels(0, 65535)
    .toLevels(-64, 319)
    .withWaterLevel(SEA)
    .withMapFormat(mapFormat)
    .withLowerBuildLimit(-64)
    .withUpperBuildLimit(320)
    .go();

var surface = world.getDimensions().iterator().next();

// Load terrain palette mapping 0..42 -> Terrain enum
var paletteJson = Files.readString(new File(DATA_DIR + "/terrain_palette.json").toPath(), StandardCharsets.UTF_8);
var paletteNames = JSON.parse(paletteJson);
var terrains = [];
for (var i = 0; i < paletteNames.length; i++) {
    terrains.push(Terrain.valueOf(paletteNames[i]));
}

// Load packed 18,432,000-byte column buffer (<i2 height_y, <i2 water_y, <i2 biome_id, u1 terrain_id, u1 frost)
var binBytes = Files.readAllBytes(new File(VERIFY_DIR + "/v2_columns.bin").toPath());
if (binBytes.length !== WIDTH * DEPTH * 8) {
    throw new Error("Unexpected v2_columns.bin size: " + binBytes.length);
}
var buf = ByteBuffer.wrap(binBytes).order(ByteOrder.LITTLE_ENDIAN);

function clearSurfaceClutter(px, pz) {
    surface.setBitLayerValueAt(Frost, px, pz, false);
    var curT = surface.getTerrainAt(px, pz);
    if (curT === Terrain.GRASS || curT === Terrain.MOSS || curT === Terrain.PALE_MOSS) {
        surface.setTerrainAt(px, pz, Terrain.BARE_GRASS);
    } else if (curT === Terrain.MUD) {
        surface.setTerrainAt(px, pz, Terrain.CLAY);
    }
}

print("Applying 2,304,000 column arrays (height, water, terrain, biome, frost)...");
surface.setEventsInhibited(true);
try {
    for (var z = 0; z < DEPTH; z++) {
        for (var x = 0; x < WIDTH; x++) {
            var hy = buf.getShort();
            var wy = buf.getShort();
            var bid = buf.getShort();
            var tid = buf.get() & 0xFF;
            var fr = buf.get() & 0xFF;

            // Preserve sub-block heightmap precision within +/-0.0625 so Math.round(h) === hy
            var subFrac = (((x * 73 ^ z * 137) & 31) - 15) / 256.0;
            surface.setHeightAt(x, z, hy + subFrac);
            // Guard 1: suppress any water level <= terrain height or < -64, and never freeze water or grow kelp over water surface
            var isSubmerged = (wy > hy && wy >= -64);
            surface.setWaterLevelAt(x, z, isSubmerged ? wy : -64);
            var t = terrains[tid];
            if (isSubmerged) {
                if (t === Terrain.GRASS) {
                    t = Terrain.BARE_GRASS;
                } else if (t === Terrain.BEACHES) {
                    t = Terrain.SAND;
                }
            }
            surface.setTerrainAt(x, z, t);
            surface.setLayerValueAt(Biome, x, z, bid);
            surface.setBitLayerValueAt(Frost, x, z, (fr !== 0) && !isSubmerged);
        }
    }

    // Pad tile column tx=14 (x=1800..1919, z=0..1279) with ocean floor to prevent -64 cliff
    for (var pz = 0; pz < DEPTH; pz++) {
        for (var px = WIDTH; px < TILE_EAST_PAD; px++) {
            surface.setHeightAt(px, pz, 25);
            surface.setWaterLevelAt(px, pz, SEA);
            surface.setTerrainAt(px, pz, Terrain.GRAVEL);
            surface.setLayerValueAt(Biome, px, pz, 24);
            surface.setBitLayerValueAt(Frost, px, pz, false);
        }
    }

    // Guard 2a: Clear surface vegetation/frost inside HAMLET_BOX (605..670, 605..655)
    for (var hz = 605; hz <= 655; hz++) {
        for (var hx = 605; hx <= 670; hx++) {
            clearSurfaceClutter(hx, hz);
        }
    }

    // Guard 2b: SafeArrival guard on all 141 teleport=True pins + shoreline berm against adjacent highland water overflow
    var pinsJson = Files.readString(new File(VERIFY_DIR + "/v2_teleport_pins.json").toPath(), StandardCharsets.UTF_8);
    var pins = JSON.parse(pinsJson);
    for (var p = 0; p < pins.length; p++) {
        var ppx = pins[p][0];
        var ppz = pins[p][1];
        clearSurfaceClutter(ppx, ppz);
        var pinH = surface.getIntHeightAt(ppx, ppz);
        for (var dz = -2; dz <= 2; dz++) {
            for (var dx = -2; dx <= 2; dx++) {
                if (dx === 0 && dz === 0) {
                    continue;
                }
                var nx = ppx + dx;
                var nz = ppz + dz;
                if (nx < 0 || nx >= WIDTH || nz < 0 || nz >= DEPTH) {
                    continue;
                }
                var nw = surface.getWaterLevelAt(nx, nz);
                if (nw > pinH) {
                    surface.setHeightAt(nx, nz, nw + 1);
                    surface.setWaterLevelAt(nx, nz, -64);
                    surface.setBitLayerValueAt(Frost, nx, nz, false);
                }
            }
        }
    }
    print("Applied SafeArrival guard to " + pins.length + " teleport pins and HAMLET_BOX.");
} finally {
    surface.setEventsInhibited(false);
}

surface.setPopulate(false);
world.setName("world_three_continents_v2");
world.setSpawnPoint(new Point(625, 628));
world.setMapFeatures(false);
surface.setBorder(Border.ENDLESS_WATER);
surface.setBorderLevel(SEA);
surface.setBorderSize(1);

print("Saving .world to " + WORLD_OUT + "...");
wp.saveWorld(world).toFile(WORLD_OUT).go();

print("Exporting Paper 1.21.8 world to " + EXPORT_DIR + "/world_three_continents_v2 ...");
wp.exportWorld(world).toDirectory(EXPORT_DIR).go();
print("V2_WORLDPAINTER_EXPORT_DONE");
