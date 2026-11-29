// Export the editable 1:32 overview at one world block per map pixel.
var world = wp.getWorld().fromFile(arguments[0]).go();
var surface = world.getDimensions().iterator().next();
var Point = Java.type("java.awt.Point");
var Border = Java.type("org.pepsoft.worldpainter.Dimension$Border");
var Frost = Java.type("org.pepsoft.worldpainter.layers.Frost").INSTANCE;
var DataOutputStream = Java.type("java.io.DataOutputStream");
var BufferedOutputStream = Java.type("java.io.BufferedOutputStream");
var FileOutputStream = Java.type("java.io.FileOutputStream");

var width = 1800;
var depth = 1280;
var seaLevel = 62;
var locations = [
    ["central", 500, 650],
    ["second", 1500, 750],
    ["north", 950, 145],
    ["east sea", 1170, 625],
    ["north sea", 940, 300]
];

print("Source: " + world.getName() + ", " + world.getPlatform()
        + ", " + surface.getWidth() + " by " + surface.getHeight() + " tiles"
        + ", border " + surface.getBorder() + ", generator " + surface.getGenerator().getType());

locations.forEach(function (location, index) {
    var x = location[1];
    var z = location[2];
    var height = surface.getIntHeightAt(x, z);
    var water = surface.getWaterLevelAt(x, z);
    var frost = surface.getBitLayerValueAt(Frost, x, z);
    if ((index < 3 && height <= seaLevel) || (index >= 3 && (height >= seaLevel || water !== seaLevel))
            || (index === 2 && !frost)) {
        throw new Error("Unexpected source terrain at " + location[0]);
    }
    print(location[0] + ": " + x + ", " + height + ", " + z
            + ", water " + water + ", frost " + frost);
});

// Save the source heights and frost mask separately for verification against the export.
var reference = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(arguments[2])));
try {
    reference.writeInt(width);
    reference.writeInt(depth);
    for (var z = 0; z < depth; z++) {
        for (var x = 0; x < width; x++) {
            var height = surface.getIntHeightAt(x, z);
            if (height < -64 || height > 319) {
                throw new Error("Missing source terrain at " + x + ", " + z);
            }
            reference.writeShort(height);
            reference.writeBoolean(surface.getBitLayerValueAt(Frost, x, z));
        }
    }
} finally {
    reference.close();
}

// Set the spawn and the generator beyond the overview in the export copy only.
world.setName("world_three_continents_1_32");
world.setSpawnPoint(new Point(locations[0][1], locations[0][2]));
world.setMapFeatures(false);
surface.setBorder(Border.ENDLESS_WATER);
surface.setBorderLevel(seaLevel);
surface.setBorderSize(1);
wp.exportWorld(world).toDirectory(arguments[1]).go();
print("CONTINENTS_EXPORT_DONE");
