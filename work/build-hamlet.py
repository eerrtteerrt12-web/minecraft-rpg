"""Build the inland starter hamlet in a Paper world (world_flat_dev or inland_3816)."""
import argparse
import importlib.util
import json
import math
import random
from collections import defaultdict
from pathlib import Path

spec = importlib.util.spec_from_file_location('terrain', Path(__file__).with_name('hamlet-terrain.py'))
terrain = importlib.util.module_from_spec(spec)
spec.loader.exec_module(terrain)

PROFILES = {
    'world_flat_dev': (0, 64, 0),
    'inland_3816': (-3816, 92, 2288),
}
ORIGIN_X, GROUND, ORIGIN_Z = PROFILES['world_flat_dev']
SPAWN = (11, 84)
WELL = (73, 74)
RIDGE_PEAK = (70, 90, -20)
TERRAIN_BOX = (-64, -80, 227, 195)
FLAT_BOX = (-18, 23, 184, 150)
RIDGE_Z_MAX = 8

DIRECTIONS = ('north', 'east', 'south', 'west')
MAIN_ROAD = ((-25, 91), (-12, 90), (0, 89), (12, 84), (22, 80), (33, 77), (42, 78),
             (52, 75), (62, 70), (75, 65), (88, 63), (101, 65), (114, 71),
             (127, 73), (138, 69), (152, 63), (165, 55), (190, 49))
LANES = (
    ((32, 77), (29, 71), (26, 67), (22, 64), (22, 63)),
    ((61, 71), (54, 66), (48, 59), (45, 50), (46, 44), (47, 39), (48, 37)),
    ((45, 50), (43, 43), (42, 35), (43, 29), (43, 24)),
    ((111, 70), (117, 61), (119, 54), (115, 49), (109, 46)),
    ((124, 73), (130, 75), (133, 77)),
    ((96, 64), (100, 77), (97, 90), (91, 94), (89, 94)),
    ((97, 90), (94, 99), (84, 104), (72, 105), (61, 104), (54, 100), (48, 96),
     (43, 88), (42, 78)),
    ((48, 96), (45, 97), (44, 98)),
)

# House centre, half-width and half-depth, turn, walls, structure/roof, and household colour.
FARMS = (
    ((22, 57), 6, 4, 0, 'stripped_birch_wood', 'spruce', 'dark_oak', 'yellow'),
    ((54, 37), 6, 4, 1, 'white_terracotta', 'dark_oak', 'spruce', 'green'),
    ((109, 39), 7, 5, 0, 'white_terracotta', 'spruce', 'dark_oak', 'red'),
    ((133, 83), 6, 4, 2, 'light_gray_terracotta', 'dark_oak', 'spruce', 'cyan'),
    ((83, 94), 7, 4, 3, 'stripped_birch_wood', 'dark_oak', 'dark_oak', 'blue'),
    ((44, 104), 6, 4, 2, 'white_terracotta', 'spruce', 'spruce', 'orange'),
)

# Field rectangle, gate, and a footpath joining the nearest lane.
FIELDS = (
    ((3, 36, 17, 49), (17, 43, 'east'), ((18, 43), (19, 48), (14, 52), (13, 60), (16, 65), (24, 66))),
    ((63, 29, 79, 43), (63, 37, 'west'), ((62, 37), (60, 44), (54, 46), (47, 46))),
    ((121, 30, 137, 44), (129, 44, 'south'), ((129, 45), (126, 49), (122, 51), (118, 52))),
    ((124, 95, 141, 108), (133, 95, 'north'), ((133, 94), (138, 92), (142, 88),
     (143, 81), (141, 78), (133, 76))),
    ((60, 87, 74, 100), (67, 100, 'south'), ((67, 101), (67, 103), (67, 105))),
    ((37, 113, 54, 126), (37, 119, 'west'), ((36, 119), (33, 116), (32, 110),
     (33, 104), (36, 99), (41, 97), (44, 97))),
)

CROPS = (
    ('wheat', 'wheat'), ('carrots', 'potatoes'), ('beetroots', 'wheat'),
    ('potatoes', 'potatoes'), ('wheat', 'carrots'), ('beetroots', 'carrots'),
)


def world_pos(x, z):
    return ORIGIN_X + x, ORIGIN_Z + z


def clamp(n, low, high):
    return min(high, max(low, n))


def smoothstep(t):
    t = clamp(t, 0, 1)
    return t * t * (3 - 2 * t)


def spline(points):
    """Sample a smooth path and retain its integer centreline."""
    extended = [points[0], *points, points[-1]]
    for p, a, b, q in zip(extended, extended[1:], extended[2:], extended[3:]):
        steps = max(abs(p1 - p2) for p1, p2 in zip(a, b)) * 3
        for i in range(steps):
            t = i / steps
            yield tuple(round(0.5 * (2 * w + (-u + v) * t
                                     + (2 * u - 5 * w + 4 * v - k) * t ** 2
                                     + (-u + 3 * w - 3 * v + k) * t ** 3))
                        for u, w, v, k in zip(p, a, b, q))
    yield points[-1]


class Commands:
    def __init__(self):
        self.lines = []

    def fill(self, x1, y1, z1, x2, y2, z2, block):
        if y1 > y2:
            return
        x1, z1 = world_pos(x1, z1)
        x2, z2 = world_pos(x2, z2)
        if (x1, y1, z1) == (x2, y2, z2):
            self.lines.append('setblock {} {} {} minecraft:{}'.format(x1, y1, z1, block))
        else:
            self.lines.append('fill {} {} {} {} {} {} minecraft:{}'.format(x1, y1, z1, x2, y2, z2, block))

    def set(self, x, y, z, block):
        self.fill(x, y, z, x, y, z, block)


class House:
    def __init__(self, commands, spec):
        self.commands = commands
        self.centre, self.w, self.d, self.turn, self.walls, self.frame, self.roof, self.colour = spec

    def transform(self, u, v):
        x, z = ((u, v), (-v, u), (-u, -v), (v, -u))[self.turn]
        return self.centre[0] + x, self.centre[1] + z

    def rotate_block(self, block):
        name, bracket, data = block.partition('[')
        if not bracket:
            return name
        states = dict(prop.split('=') for prop in data[:-1].split(','))
        if 'facing' in states and states['facing'] in DIRECTIONS:
            states['facing'] = DIRECTIONS[(DIRECTIONS.index(states['facing']) + self.turn) % 4]
        if self.turn % 2 and states.get('axis') in ('x', 'z'):
            states['axis'] = {'x': 'z', 'z': 'x'}[states['axis']]
        return name + '[' + ','.join(key + '=' + value for key, value in states.items()) + ']'

    def fill(self, u, h, v, u2, h2, v2, block):
        x, z = self.transform(u, v)
        x2, z2 = self.transform(u2, v2)
        self.commands.fill(x, GROUND + h, z, x2, GROUND + h2, z2, self.rotate_block(block))

    def set(self, u, h, v, block):
        self.fill(u, h, v, u, h, v, block)

    def build(self, workbench):
        w, d = self.w, self.d
        log = self.frame + '_log'
        planks = self.frame + '_planks'
        # Continuous masonry plinth and a raised timber floor.
        self.fill(-w, 0, -d, w, 1, d, 'stone_bricks')
        self.fill(-w + 1, 1, -d + 1, w - 1, 1, d - 1, planks)
        for edge in (-1, 1):
            u, v = edge * w, edge * d
            self.fill(-w, 2, v, w, 4, v, self.walls)
            self.fill(u, 2, -d, u, 4, d, self.walls)
            self.fill(-w, 5, v, w, 5, v, log + '[axis=x]')
            self.fill(u, 5, -d, u, 5, d, log + '[axis=z]')
            for post in (-w, 0, w):
                self.fill(post, 2, v, post, 5, v, log)
            self.fill(u, 2, -d, u, 5, -d, log)
            self.fill(u, 2, d, u, 5, d, log)
            for window in (-3, 3):
                self.set(window, 3, v, 'glass_pane')
                self.set(window + (1 if window > 0 else -1), 3, v, 'glass_pane')
                for sill in (window, window + (1 if window > 0 else -1)):
                    self.set(sill, 2, v + edge, 'stone_brick_slab[type=top]')
            self.fill(u, 3, -1, u, 4, 1, 'glass_pane')
            self.fill(u + edge, 2, -1, u + edge, 2, 1, 'stone_brick_slab[type=top]')
            for level in range(d + 1):
                v_inset = d - level
                self.fill(u, 6 + level, -v_inset, u, 6 + level, v_inset, self.walls)
            self.set(u, 6 + d - 1, 0, 'glass')

        # Closed gables, overhanging stair roof and a continuous ridge cap.
        for level in range(d + 1):
            v = d + 1 - level
            for edge, facing in ((-1, 'south'), (1, 'north')):
                self.fill(-w - 1, 6 + level, v * edge, w + 1, 6 + level, v * edge,
                          self.roof + '_stairs[facing=' + facing + ']')
        self.fill(-w - 1, 6 + d, 0, w + 1, 6 + d, 0, self.roof + '_planks')
        self.fill(-w - 1, 7 + d, 0, w + 1, 7 + d, 0, self.roof + '_slab[type=bottom]')
        self.fill(-w + 1, 5, -d + 1, w - 1, 5, d - 1, planks)
        chimney_u = w - 2
        self.fill(chimney_u, 2, -d + 1, chimney_u, 8 + d, -d + 1, 'bricks')
        self.set(chimney_u, 9 + d, -d + 1, 'brick_wall')
        self.set(0, 2, d, 'spruce_door[facing=south,half=lower]')
        self.set(0, 3, d, 'spruce_door[facing=south,half=upper]')
        self.fill(-1, 1, d + 1, 1, 1, d + 1, 'stone_brick_stairs[facing=north]')
        self.set(-1, 5, d + 1, planks)
        self.set(-1, 4, d + 1, 'lantern[hanging=true]')

        # Furnish both sides while leaving a clear aisle from the door.
        self.set(-w + 2, 2, -d + 3, self.colour + '_bed[part=foot,facing=north]')
        self.set(-w + 2, 2, -d + 2, self.colour + '_bed[part=head,facing=north]')
        self.set(-w + 3, 2, -d + 1, 'barrel')
        self.set(-w + 1, 2, -d + 1, workbench)
        self.set(chimney_u, 2, -d + 2, 'furnace[facing=south]')
        self.set(w - 1, 2, 1, 'barrel[facing=south]')
        self.set(w - 2, 2, 2, 'spruce_fence')
        self.set(w - 2, 3, 2, 'spruce_pressure_plate')
        self.set(w - 2, 2, 3, 'spruce_stairs[facing=south]')
        self.fill(-1, 2, -2, 1, 2, 1, self.colour + '_carpet')
        self.set(0, 4, -2, 'lantern[hanging=true]')
        self.set(-w - 1, 1, -d + 1, 'composter[level=6]')
        self.set(-w - 1, 1, -d, 'hay_block')
        self.set(-w - 1, 2, -d, 'hay_block')


def outside_box(x, z, bounds):
    x1, z1, x2, z2 = bounds
    return math.hypot(max(x1 - x, x - x2, 0), max(z1 - z, z - z2, 0))


def grade_land(ground, profile, roads):
    targets = {}
    x1, z1, x2, z2 = TERRAIN_BOX
    road_ends = ((-26, 86, -16, 94), (181, 46, 191, 52))
    for z in range(z1, z2 + 1):
        row_changes = defaultdict(list)
        for x in range(x1, x2 + 1):
            top, natural, material = profile[x, z]
            distance = outside_box(x, z, FLAT_BOX)
            distance = min(distance, *(outside_box(x, z, end) for end in road_ends))
            blend = 35 if z < FLAT_BOX[1] else 38
            fixed = (x, z) in roads or distance == 0
            if fixed:
                height = GROUND
            else:
                height = round(GROUND + (natural - GROUND) * smoothstep(distance / blend))
            forest_edge = 5 + 5 * math.sin(x / 19) + 2 * math.sin(x / 7)
            open_plain = -58 <= x <= 213 and forest_edge <= z <= 188
            if distance >= blend and not open_plain:
                targets[x, z] = natural
                continue

            if height != natural or top > height or fixed:
                targets[x, z] = height
                if top > height:
                    row_changes[height + 1, top, 'air'].append(x)
                if height > natural:
                    row_changes[natural, height - 4, 'stone'].append(x)
                    row_changes[max(natural, height - 3), height - 1, 'dirt'].append(x)
                surface = 'grass_block'
                if not fixed and z < 5 and height > GROUND + 9:
                    rubble = math.sin(x / 7 + z / 4) + math.sin((x - z) / 10)
                    if (material == 'stone' or height < natural - 5) and rubble > 0.3:
                        surface = 'stone' if rubble > 0.95 else 'andesite'
                elif not fixed and distance >= blend:
                    surface = material
                if surface != material or height != natural or fixed:
                    row_changes[height, height, surface].append(x)
            else:
                targets[x, z] = natural

        for (bottom, top, block), columns in row_changes.items():
            if bottom > top:
                continue
            start = last = columns[0]
            for x in columns[1:]:
                if x > last + 1:
                    ground.fill(start, bottom, z, last, top, z, block)
                    start = x
                last = x
            ground.fill(start, bottom, z, last, top, z, block)
    return targets


def plan_roads():
    roads = {}
    for width, points in [(2.65, MAIN_ROAD), *[(1.5, lane) for lane in LANES],
                          *[(0.95, access) for _, _, access in FIELDS]]:
        for x, z in set(spline(points)):
            for dx in range(-3, 4):
                for dz in range(-3, 4):
                    if math.hypot(dx, dz) <= width:
                        key = x + dx, z + dz
                        roads[key] = max(width, roads.get(key, 0))
    for x in range(SPAWN[0] - 4, SPAWN[0] + 5):
        for z in range(SPAWN[1] - 4, SPAWN[1] + 5):
            if math.hypot(x - SPAWN[0], z - SPAWN[1]) <= 4.4:
                roads[x, z] = 2.65
    return roads


def build_field(build, bounds, gate, crops):
    x1, z1, x2, z2 = bounds
    g = GROUND
    gx, gz, facing = gate
    build.fill(x1, g, z1, x2, g, z2, 'dirt')
    for a, b, c, d in ((x1, z1, x1, z2), (x2, z1, x2, z2),
                       (x1, z1, x2, z1), (x1, z2, x2, z2)):
        build.fill(a, g, b, c, g, d, 'cobblestone')
        build.fill(a, g + 1, b, c, g + 1, d, 'oak_fence')
    for x in (x1, x2):
        for z in (z1, z2):
            build.set(x, g + 2, z, 'lantern')
    build.set(gx, g + 1, gz, 'oak_fence_gate[facing=' + facing + ']')
    west_east = facing in ('east', 'west')
    start, end = (z1, z2) if west_east else (x1, x2)
    irrigation = {start + (end - start) // 4, end - (end - start) // 4}
    walkway = gz if west_east else gx
    for row in range(start + 1, end):
        if west_east:
            a, b, c, d = x1 + 1, row, x2 - 1, row
        else:
            a, b, c, d = row, z1 + 1, row, z2 - 1
        if row == walkway:
            build.fill(a, g, b, c, g, d, 'coarse_dirt')
        elif row in irrigation:
            build.fill(a, g, b, c, g, d, 'water')
        else:
            crop = crops[row % 2]
            age = 3 if crop == 'beetroots' else 7
            build.fill(a, g, b, c, g, d, 'farmland[moisture=7]')
            build.fill(a, g + 1, b, c, g + 1, d, '{}[age={}]'.format(crop, age))


def lamp(build, x, z):
    g = GROUND
    build.set(x, g, z, 'stone_bricks')
    build.fill(x, g + 1, z, x, g + 2, z, 'spruce_fence')
    build.set(x, g + 3, z, 'lantern')


def build_village(build, roads):
    g = GROUND
    for (x, z), width in sorted(roads.items()):
        variant = (x * 97 + z * 73 + x * z * 11) % 29
        if width < 2 and variant in (0, 7, 11, 20):
            surface = 'coarse_dirt'
        else:
            surface = 'packed_mud' if variant not in (6, 18, 23) else 'mud_bricks'
        build.set(x, g, z, surface)
    for x, z in ((7, 81), (15, 87), (31, 74), (43, 81), (53, 72), (64, 73),
                 (86, 60), (103, 68), (123, 76), (140, 66), (153, 68), (47, 58),
                 (31, 67), (113, 59), (102, 87), (57, 101), (40, 91)):
        if (x, z) not in roads:
            lamp(build, x, z)
    for farm, field, crops, workbench in zip(FARMS, FIELDS, CROPS,
            ('crafting_table', 'loom', 'stonecutter[facing=south]', 'crafting_table', 'cartography_table', 'smithing_table')):
        House(build, farm).build(workbench)
        bounds, gate, _ = field
        build_field(build, bounds, gate, crops)
    # Paved common with a rimmed, roofed well.
    for x in range(67, 80):
        for z in range(68, 81):
            if math.hypot(x - 73, z - 74) <= 6:
                build.set(x, g, z, 'gravel' if (x + z) % 5 else 'cobblestone')
    for x in range(71, 76):
        for z in range(72, 77):
            build.set(x, g - 1, z, 'stone_bricks')
            if x in (71, 75) or z in (72, 76):
                build.set(x, g, z, 'stone_bricks')
                build.set(x, g + 1, z, 'stone_brick_slab[type=bottom]')
            else:
                build.set(x, g, z, 'water')
    for x in (71, 75):
        build.fill(x, g + 2, 74, x, g + 4, 74, 'spruce_fence')
    for z, facing in ((72, 'south'), (76, 'north')):
        build.fill(70, g + 4, z, 76, g + 4, z, 'spruce_stairs[facing=' + facing + ']')
    build.fill(70, g + 5, 73, 76, g + 5, 75, 'spruce_slab[type=bottom]')
    build.set(73, g + 4, 74, 'lantern[hanging=true]')


def build_woods(build, targets, profile):
    rng = random.Random(20261126)
    trunks = []
    for centre_z in range(-71, 9, 9):
        for centre_x in range(-27, 191, 8):
            x, z = centre_x + rng.randrange(-2, 3), centre_z + rng.randrange(-2, 3)
            y = targets[x, z]
            old_top, _, _ = profile[x, z]
            if y < GROUND + 5 or y > 147 or (old_top > y + 3 and z < -12):
                continue
            if z > 3 + 5 * math.sin(x / 19) or rng.random() < 0.18:
                continue
            if any(abs(y - targets[x + dx, z + dz]) > 4 for dx, dz in ((-1, 0), (1, 0), (0, -1), (0, 1))):
                continue
            size = rng.randrange(5, 9)
            for dy, radius in ((size - 4, 2), (size - 3, 2), (size - 2, 1),
                               (size - 1, 2), (size, 1), (size + 1, 0)):
                for dz in range(-radius, radius + 1):
                    span = radius - (1 if radius > 1 and abs(dz) == radius else 0)
                    build.fill(x - span, y + dy, z + dz, x + span, y + dy, z + dz,
                               'spruce_leaves[persistent=true] keep')
            build.fill(x, y + 1, z, x, y + size, z, 'spruce_log')
            trunks.append((x, y + 1, z))
    return trunks


def write_function(directory, name, lines):
    (directory / (name + '.mcfunction')).write_text('\n'.join(lines) + '\n', encoding='utf-8')
    print('{}: {} commands'.format(name, len(lines)))


def generate(world, output):
    x1, z1 = world_pos(*TERRAIN_BOX[:2])
    x2, z2 = world_pos(*TERRAIN_BOX[2:])
    natural = terrain.surface_profile(world, (x1, z1, x2, z2))
    profiles = {}
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            if (x, z) not in natural:
                raise ValueError('Terrain is not fully generated at {}, {}'.format(x, z))
            profiles[x - ORIGIN_X, z - ORIGIN_Z] = natural[x, z]
    roads = plan_roads()
    land = Commands()
    targets = grade_land(land, profiles, roads)
    architecture = Commands()
    build_village(architecture, roads)
    build_woods(architecture, targets, profiles)
    output.mkdir(parents=True, exist_ok=True)
    for index, i in enumerate(range(0, len(land.lines), 24000)):
        write_function(output, 'grade_{}'.format(index + 1), land.lines[i:i + 24000])
    write_function(output, 'build', architecture.lines + ['say INLAND_HAMLET_BUILT'])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('world', type=Path)
    parser.add_argument('output', type=Path)
    args = parser.parse_args()
    generate(args.world, args.output)
