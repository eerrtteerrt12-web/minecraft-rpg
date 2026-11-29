"""Package the K02 demonstration hamlet for the 1:32 development world."""
import argparse
import importlib.util
import json
import math
import random
import zipfile
from collections import defaultdict
from pathlib import Path


HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location('hamlet', HERE.parent / 'build-hamlet.py')
hamlet = importlib.util.module_from_spec(spec)
spec.loader.exec_module(hamlet)
hamlet.ORIGIN_X, hamlet.GROUND, hamlet.ORIGIN_Z = 612, 80, 537

SCOPE = (-40, -57, 213, 179)
CORE = (-9, 23, 165, 133)
NAMESPACE = 'atlas_hamlet'
WORLD = 'world_three_continents_outline'
G = hamlet.GROUND
ARENA = (182, 113)
ENTRY = (168, 113)
COMMON = (73, 67)
ARENA_LANE = ((143, 66), (149, 74), (151, 87), (153, 98),
              (158, 105), (164, 111), ENTRY, (170, 113))
RESIDENTS = (
    ('farmer', '보리', '농부', 20, 64, 'composter', '씨앗은 밭 남쪽 창고에 있어요.'),
    ('shepherd', '소라', '직조공', 48, 34, 'loom', '산길에 들면 짙은 울 수건이 필요해요.'),
    ('mason', '도윤', '석공', 112, 47, 'stonecutter', '빗물이 흐르도록 돌기단을 세웠지요.'),
    ('butcher', '가람', '식량 상인', 139, 78, 'smoker[facing=west]', '동쪽 훈련장으로 갈 땐 식량을 챙겨요.'),
    ('cartographer', '여울', '지도공', 91, 96, 'cartography_table', '산기슭 등불을 따라 돌아오세요.'),
    ('toolsmith', '미르', '도구공', 40, 99, 'smithing_table', '연습장 앞의 수리대는 누구나 써도 돼요.'),
)


def surface_profiles(world):
    """Read WorldPainter exports even when the chunks have no heightmaps yet."""
    t = hamlet.terrain
    x1, z1 = hamlet.world_pos(*SCOPE[:2])
    x2, z2 = hamlet.world_pos(*SCOPE[2:])
    result = {}
    empty = {'air', 'cave_air', 'void_air'}
    for cx, cz, chunk in t.chunks(world, (x1, z1, x2, z2)):
        sections = t.sections(chunk)
        nonempty = [y for y, state in sections.items()
                    if any(entry['Name'].split(':')[-1] not in empty
                           for entry in state.get('palette', []))]
        if not nonempty:
            continue
        top_candidates = sorted(nonempty, reverse=True)
        for x in range(max(x1, cx * 16), min(x2 + 1, cx * 16 + 16)):
            for z in range(max(z1, cz * 16), min(z2 + 1, cz * 16 + 16)):
                top = None
                for section_y in top_candidates:
                    for y in range(section_y * 16 + 15, section_y * 16 - 1, -1):
                        block = t.block_state(sections, x, y, z)['Name'].split(':')[-1]
                        if block in empty:
                            continue
                        if top is None:
                            top = y
                        if not t.is_vegetation(block) and block not in ('water', 'seagrass',
                                                                        'tall_seagrass', 'kelp'):
                            result[x - hamlet.ORIGIN_X, z - hamlet.ORIGIN_Z] = (top, y, block)
                            break
                    else:
                        continue
                    break
    expected = (x2 - x1 + 1) * (z2 - z1 + 1)
    if len(result) != expected:
        raise ValueError(f'Expected {expected} source columns, found {len(result)}')
    return result


def distance_to_core(x, z):
    f = hamlet.outside_box
    if z > 91 and x > 144:
        return min(f(x, z, CORE), f(x, z, (165, 99, 197, 127)),
                   f(x, z, (145, 90, 168, 114)))
    return min(f(x, z, CORE), f(x, z, (-28, 86, -7, 94)),
               f(x, z, (160, 46, 192, 58)))


def prepare_ground(build, profiles, road):
    targets = {}
    low_x, low_z, high_x, high_z = SCOPE
    for z in range(low_z, high_z + 1):
        row = defaultdict(list)
        for x in range(low_x, high_x + 1):
            top, ground, _ = profiles[x, z]
            distance = distance_to_core(x, z)
            blend = 30 if z < CORE[1] else 36
            fixed = distance == 0 or (x, z) in road
            height = G if fixed else round(G + (ground - G) * hamlet.smoothstep(distance / blend))
            targets[x, z] = height
            edge = min(x - low_x, high_x - x, z - low_z, high_z - z)
            if not fixed and edge < 8:
                height = round(ground + (height - ground) * hamlet.smoothstep(edge / 8))
                targets[x, z] = height
            open_field = -25 <= x <= 204 and 17 <= z <= 151
            if not fixed and height == ground and not open_field:
                continue
            if top > height:
                row[height + 1, top, 'air'].append(x)
            if height > ground:
                if ground + 1 <= height - 4:
                    row[ground + 1, height - 4, 'stone'].append(x)
                if max(ground, height - 3) < height:
                    row[max(ground, height - 3), height - 1, 'dirt'].append(x)
            elif fixed:
                row[height - 2, height - 1, 'dirt'].append(x)
            surface = 'grass_block'
            if z < 17 and not fixed and abs(ground - height) > 12 and (x * 5 + z * 3) % 7 < 2:
                surface = 'andesite'
            row[height, height, surface].append(x)

        for (bottom, top, block), xs in row.items():
            first = last = xs[0]
            for x in xs[1:]:
                if x > last + 1 or (x - first + 1) * (top - bottom + 1) > 32768:
                    build.fill(first, bottom, z, last, top, z, block)
                    first = x
                last = x
            build.fill(first, bottom, z, last, top, z, block)
    return targets


def build_forest(build, targets, profiles):
    rng = random.Random(71127)
    trees = {}
    for z0 in range(-49, 11, 8):
        for x0 in range(-27, 198, 8):
            x, z = x0 + rng.randrange(-2, 3), z0 + rng.randrange(-2, 3)
            y = targets[x, z]
            if y < G + 5 or y > 190 or profiles[x, z][0] > y + 1 or rng.random() < .18:
                continue
            if max(abs(y - targets[x + dx, z + dz])
                   for dx, dz in ((-1, 0), (1, 0), (0, -1), (0, 1))) > 7:
                continue
            size = rng.randrange(5, 9)
            for dy, radius in ((size - 4, 2), (size - 3, 2), (size - 2, 1),
                               (size - 1, 2), (size, 1), (size + 1, 0)):
                for dz in range(-radius, radius + 1):
                    span = radius - int(radius == 2 and abs(dz) == 2)
                    build.fill(x - span, y + dy, z + dz, x + span, y + dy, z + dz,
                               'spruce_leaves[persistent=true] keep')
            build.fill(x, y + 1, z, x, y + size, z, 'spruce_log')
            trees[x, z] = y
    return trees


def signs(build, x, z, lines, rotation=0):
    wx, wz = hamlet.world_pos(x, z)
    texts = ','.join(json.dumps(line, ensure_ascii=False) for line in lines)
    build.lines.append(f'setblock {wx} {G + 1} {wz} minecraft:spruce_sign[rotation={rotation}]'
                       f'{{front_text:{{messages:[{texts}],has_glowing_text:1b}},is_waxed:1b}}')


def build_arena(build):
    for x in range(169, 196):
        for z in range(101, 126):
            if ((x - 182) / 13.5) ** 2 + ((z - 113) / 12.5) ** 2 > 1.01:
                continue
            variant = (7 * x + 3 * z + x * z) % 13
            ground = 'stone_bricks' if variant == 0 else 'packed_mud' if variant <= 3 else 'gravel'
            build.set(x, G, z, ground)
    for x in range(170, 195):
        for z in (102, 124):
            build.set(x, G, z, 'cobblestone')
            build.set(x, G + 1, z, 'cobblestone_wall')
    for z in range(103, 124):
        for x in (170, 194):
            if x == 170 and abs(z - 113) <= 2:
                continue
            build.set(x, G, z, 'cobblestone')
            build.set(x, G + 1, z, 'cobblestone_wall')
    for x, z in ((170, 102), (194, 102), (170, 124), (194, 124), (170, 110), (170, 116)):
        build.fill(x, G + 1, z, x, G + 2, z, 'polished_andesite')
        build.set(x, G + 3, z, 'lantern')
    for z in range(112, 115):
        build.fill(166, G, z, 173, G, z, 'packed_mud')
    build.set(*((ARENA[0], G, ARENA[1])), 'polished_andesite')
    for x, z in ((181, 113), (183, 113), (182, 112), (182, 114)):
        build.set(x, G, z, 'cut_copper')
    for x, z in ((177, 107), (187, 107), (177, 119), (187, 119)):
        build.set(x, G, z, 'chiseled_stone_bricks')
    signs(build, 166, 116, ('솔샘뜰 훈련장', '철골렘 시험 구역', '동쪽 입구', ''), 4)
    build.set(165, G + 1, 116, 'grindstone[face=floor,facing=north]')
    build.set(164, G + 1, 116, 'barrel')


def populate(build):
    for i, (profession, name, job, x, z, workstation, line) in enumerate(RESIDENTS, 1):
        wx, wz = hamlet.world_pos(x, z)
        role = f'atlas_hamlet_npc_{i}'
        custom_name = json.dumps(f'{name} · {job}', ensure_ascii=False)
        data = (f'{{VillagerData:{{type:"minecraft:plains",profession:"minecraft:{profession}",level:2}},'
                f'CustomName:{{text:{custom_name}}},CustomNameVisible:1b,PersistenceRequired:1b,'
                f'NoAI:1b,Invulnerable:1b,Tags:["atlas_hamlet_resident","{role}"]}}')
        build.lines.append(f'execute unless entity @e[type=minecraft:villager,tag={role}] '
                           f'run summon minecraft:villager {wx + .5:.1f} {G + 1} {wz + .5:.1f} {data}')
        build.set(x, G + 1, z - 1, workstation)
        signs(build, x + 1, z - 1, (name, job, line, ''), 0)
    signs(build, hamlet.SPAWN[0] - 2, hamlet.SPAWN[1] - 3,
          ('솔샘뜰', '중앙왕국 · 2번 왕국', '큰길 → 훈련장', ''), 1)


def coordinates(trees):
    def point(x, z, y=G + 1):
        wx, wz = hamlet.world_pos(x, z)
        return dict(x=wx, y=y, z=wz)

    results = {
        'world': WORLD, 'scale': '1:32',
        'spawn': point(*hamlet.SPAWN), 'hamlet_center': point(*COMMON),
        'well': point(*hamlet.WELL), 'arena_entry': point(*ENTRY),
        'iron_golem_spawn': point(*ARENA),
        'forest_trees': len(trees),
        'farmhouses': [],
        'residents': [],
    }
    for i, (farm, field) in enumerate(zip(hamlet.FARMS, hamlet.FIELDS), 1):
        house = hamlet.House(None, farm)
        field_x1, field_z1, field_x2, field_z2 = field[0]
        results['farmhouses'].append({
            'id': f'k02_solsam_farm_{i}', 'house_entrance': point(*house.transform(0, house.d + 1)),
            'house_threshold': point(*house.transform(0, house.d), G + 2),
            'house_inside': point(*house.transform(0, house.d - 1), G + 2),
            'field_center': point((field_x1 + field_x2) // 2, (field_z1 + field_z2) // 2),
            'field_gate': point(*field[1][:2]),
        })
    for i, (profession, name, job, x, z, _, line) in enumerate(RESIDENTS, 1):
        results['residents'].append({'id': f'k02_solsam_resident_{i}', 'tag': f'atlas_hamlet_npc_{i}',
                                     'name': name, 'job': job, 'profession': profession, 'line': line,
                                     **point(x, z)})
    return results


def verification(trees):
    checks = []

    def expect(label, condition):
        checks.append(f'execute {condition} run scoreboard players add #pass atlas_hamlet 1')
        inverse = {'unless': 'if', 'if': 'unless'}
        verb, rest = condition.split(' ', 1)
        checks.append(f'execute {inverse[verb]} {rest} run say ATLAS_HAMLET_FAIL {label}')

    def block(label, x, y, z, expected):
        wx, wz = hamlet.world_pos(x, z)
        expect(label, f'if block {wx} {y} {wz} minecraft:{expected}')

    for i, (farm, field, crops) in enumerate(zip(hamlet.FARMS, hamlet.FIELDS, hamlet.CROPS), 1):
        house = hamlet.House(None, farm)
        wx, wz = hamlet.world_pos(*house.transform(0, house.d))
        expect(f'farm_{i}_door', f'if block {wx} {G + 2} {wz} minecraft:spruce_door[half=lower]')
        block(f'farm_{i}_interior', *inside_block(house, 0, G + 2, house.d - 1), 'air')
        block(f'farm_{i}_bed', *inside_block(house, -house.w + 2, G + 2, -house.d + 3),
              f'{house.colour}_bed')
        block(f'farm_{i}_lantern', *inside_block(house, 0, G + 4, -2), 'lantern')
        bounds, gate, _ = field
        block(f'field_{i}_gate', gate[0], G + 1, gate[1], 'oak_fence_gate')
        block(f'field_{i}_crop', bounds[0] + 1, G + 1, bounds[1] + 1,
              crops[(bounds[1] if gate[2] in ('east', 'west') else bounds[0]) % 2 ^ 1])
        expect(f'resident_{i}', f'if entity @e[type=minecraft:villager,tag=atlas_hamlet_npc_{i}]')
    for label, pos in (('spawn', hamlet.SPAWN), ('arena_entry', ENTRY), ('golem_spawn', ARENA),
                       ('common', COMMON)):
        for level in (1, 2):
            block(f'{label}_clear_{level}', pos[0], G + level, pos[1], 'air')
    block('arena_spawn_stone', ARENA[0], G, ARENA[1], 'polished_andesite')
    block('arena_entry_path', ENTRY[0], G, ENTRY[1], 'packed_mud')
    if trees:
        (x, z), ground = sorted(trees.items(), key=lambda entry: entry[1])[-1]
        block('ridge_spruce', x, ground + 1, z, 'spruce_log')
    count = len(checks) // 2
    return ['scoreboard objectives add atlas_hamlet dummy', 'scoreboard players set #pass atlas_hamlet 0',
            *checks, 'scoreboard players get #pass atlas_hamlet',
            f'execute if score #pass atlas_hamlet matches {count} run say ATLAS_HAMLET_VERIFY_OK {count}']


def inside_block(house, u, y, v):
    x, z = house.transform(u, v)
    return x, y, z


def package(source, output):
    profiles = surface_profiles(source)
    roads = hamlet.plan_roads()
    for x, z in set(hamlet.spline(ARENA_LANE)):
        for dx in range(-1, 2):
            for dz in range(-1, 2):
                roads[x + dx, z + dz] = 1.6
    terrain_commands = hamlet.Commands()
    targets = prepare_ground(terrain_commands, profiles, roads)
    build = hamlet.Commands()
    hamlet.build_village(build, roads)
    trees = build_forest(build, targets, profiles)
    if len(trees) < 25:
        raise ValueError(f'Expected a wooded ridge, found {len(trees)} trees')
    build_arena(build)
    populate(build)
    x1, z1 = hamlet.world_pos(*SCOPE[:2])
    x2, z2 = hamlet.world_pos(*SCOPE[2:])
    functions = {
        'load': [f'forceload add {x1} {z1} {x2} {z2}'],
        'unload': [f'forceload remove {x1} {z1} {x2} {z2}'],
        'build': [],
        'details': [*build.lines, 'say ATLAS_HAMLET_BUILD_DONE'],
        'verify': verification(trees),
    }
    estimated = len(terrain_commands.lines) + len(build.lines)
    if estimated > 59000:
        raise ValueError(f'Build exceeds the function command budget: {estimated}')
    for start in range(0, len(terrain_commands.lines), 9000):
        name = f'grade_{start // 9000 + 1}'
        functions[name] = terrain_commands.lines[start:start + 9000]
        functions['build'].append(f'function {NAMESPACE}:{name}')
    functions['build'].append(f'function {NAMESPACE}:details')
    output.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output / 'atlas_hamlet.zip', 'w', zipfile.ZIP_DEFLATED) as pack:
        pack.writestr('pack.mcmeta', json.dumps({'pack': {'pack_format': 81,
                      'description': 'Solaris K02 Solsaem Hamlet | Paper 1.21.8 validation'}}))
        for name, commands in functions.items():
            pack.writestr(f'data/{NAMESPACE}/function/{name}.mcfunction', '\n'.join(commands) + '\n')
    (output / 'coordinates.json').write_text(
        json.dumps(coordinates(trees), indent=2, ensure_ascii=False) + '\n', encoding='utf-8')
    print(f'{estimated:,} build commands, {len(trees)} ridge trees, {len(verification(trees)) // 2 - 2} checks')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source', type=Path)
    parser.add_argument('--output', type=Path, default=HERE)
    args = parser.parse_args()
    package(args.source, args.output)
