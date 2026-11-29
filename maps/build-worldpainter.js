var elevation = wp.getHeightMap().fromFile(arguments[0]).go();
var format = wp.getMapFormat().withId("org.pepsoft.anvil.1.20.5").go();

// Keep the editable overview at source resolution. Build full-scale sectors
// from the elevation source as needed, using 32 blocks per source pixel.
var atlas = wp.createWorld()
    .fromHeightMap(elevation)
    .scale(100)
    .fromLevels(0, 65535).toLevels(-64, 319)
    .withWaterLevel(62)
    .withMapFormat(format)
    .withLowerBuildLimit(-64)
    .withUpperBuildLimit(320)
    .go();

atlas.setName("Three Continents - Overview");
var surface = atlas.getDimensions().iterator().next();
var frost = Java.type("org.pepsoft.worldpainter.layers.Frost").INSTANCE;
for (var z = 25; z < 260; z++) {
    for (var x = 660; x < 1220; x++) {
        if (surface.getIntHeightAt(x, z) > 62) {
            surface.setBitLayerValueAt(frost, x, z, true);
        }
    }
}
wp.saveWorld(atlas).toFile(arguments[1]).go();

var saved = wp.getWorld().fromFile(arguments[1]).go();
var dimension = saved.getDimensions().iterator().next();
var land = [[500, 650], [1500, 750], [950, 145]];
var water = [[1170, 625], [940, 300]];
land.forEach(function (point) {
    if (dimension.getIntHeightAt(point[0], point[1]) <= 62) {
        throw new Error("Expected land at " + point);
    }
});
water.forEach(function (point) {
    if (dimension.getIntHeightAt(point[0], point[1]) >= 62 ||
        dimension.getWaterLevelAt(point[0], point[1]) !== 62) {
        throw new Error("Expected sea at " + point);
    }
});
if (!dimension.getBitLayerValueAt(frost, 950, 145)) {
    throw new Error("Polar land is missing its frost layer.");
}
print("Reopened WorldPainter overview and verified three landmasses, both seas, and polar frost.");
