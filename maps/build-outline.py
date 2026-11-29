"""Build the kingdom atlas and shared coordinates at the validation world's scale."""
import heapq
import importlib.util
import json
import math
import struct
import zlib
from array import array
from html import escape
from pathlib import Path

MAPS = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location('design', MAPS / 'outline-design.py')
design = importlib.util.module_from_spec(spec)
spec.loader.exec_module(design)
WIDTH, DEPTH, STEP = 1800, 1280, 6
WORLD = 'world_three_continents_outline'
TYPES = ('capital', 'metropolis', 'city', 'village', 'village', 'village')
HAMLET_BOX = (572, 480, 825, 716)


def load_elevation():
    png = (MAPS / 'continents-height-16bit.png').read_bytes()
    compressed = []
    offset = 8
    while offset < len(png):
        length, tag = struct.unpack_from('>I4s', png, offset)
        if tag == b'IDAT':
            compressed.append(png[offset + 8:offset + 8 + length])
        offset += 12 + length
    pixels = zlib.decompress(b''.join(compressed))
    rows = []
    for z in range(DEPTH):
        start = z * (2 * WIDTH + 1)
        if pixels[start] != 0:
            raise ValueError('Unexpected elevation PNG row filter')
        data = array('H')
        data.frombytes(pixels[start + 1:start + 2 * WIDTH + 1])
        data.byteswap()
        rows.append(array('h', (round(v * 383 / 65535 - 64) for v in data)))
    return rows


def partition(heights):
    """Trace approximate borders by travelling over terrain from seven political centres."""
    land = {(x, z): heights[z][x] for z in range(354, 1020, STEP) for x in range(84, 1116, STEP)
            if heights[z][x] >= 63}
    distances = {}
    queue = []
    for kingdom, _, _, point, _ in design.KINGDOMS:
        loc = min(land, key=lambda p: math.dist(p, point) if hasattr(math, 'dist')
                  else (p[0] - point[0]) ** 2 + (p[1] - point[1]) ** 2)
        distances[loc] = 0, kingdom
        heapq.heappush(queue, (0, kingdom, *loc))
    while queue:
        cost, kingdom, x, z = heapq.heappop(queue)
        if distances[x, z] != (cost, kingdom):
            continue
        for p in ((x + STEP, z), (x - STEP, z), (x, z + STEP), (x, z - STEP)):
            if p not in land:
                continue
            higher = max(land[x, z], land[p])
            slope = abs(land[x, z] - land[p])
            change = 6 + slope * 0.4 + max(0, higher - 120) * 0.065
            if min(land[x, z], land[p]) < 70:
                change += 3
            candidate = cost + change, kingdom
            if p not in distances or candidate < distances[p]:
                distances[p] = candidate
                heapq.heappush(queue, (*candidate, *p))
    return {p: k for p, (_, k) in distances.items()}


def inside_hamlet(x, z, margin=10):
    a, b, c, d = HAMLET_BOX
    return a - margin <= x <= c + margin and b - margin <= z <= d + margin


def locate_sites(height, territory):
    result = []

    def add(id_, name, type_, x, z, y=None, **meta):
        result.append(dict(id=id_, name=name, type=type_, x=x, y=height[z][x]+1 if y is None else y,
                           z=z, **meta))

    def fit(x, z, kingdom=None, radius=8, spacing=18, stretch=126, settlement_distance=0):
        winner = None
        for dz in range(-stretch, stretch+1, STEP):
            for dx in range(-stretch, stretch+1, STEP):
                px, pz = STEP * round((x + dx) / STEP), STEP * round((z + dz) / STEP)
                if (px, pz) not in territory or (kingdom and territory[px, pz] != kingdom):
                    continue
                if inside_hamlet(px, pz, radius + 2):
                    continue
                if any((p['x']-px)**2 + (p['z']-pz)**2 < spacing**2 for p in result):
                    continue
                if settlement_distance and any((p['x']-px)**2 + (p['z']-pz)**2 < settlement_distance**2
                                               for p in result if p['type'] in TYPES):
                    continue
                local = [height[pz+rz][px+rx] for rz in (-radius, 0, radius)
                         for rx in (-radius, 0, radius)]
                if min(local) < 64:
                    continue
                score = math.hypot(dx, dz) + (max(local)-min(local)) * 1.1
                if winner is None or (score, px, pz) < winner:
                    winner = score, px, pz
        if winner is None:
            raise ValueError('No plot near {}, {} for {}'.format(x, z, kingdom))
        return winner[1:]

    add('test-hamlet', '솔샘뜰', 'village', 623, 621, 81, kingdom='K02',
        concept='2번 중앙왕국 시험 촌락. 소환 및 안전한 지도 착지.')
    for kingdom, title, _, _, towns in design.KINGDOMS:
        counts = {}
        for (name, x, z), type_ in zip(towns, TYPES):
            if name == '솔샘뜰':
                continue
            counts[type_] = counts.get(type_, 0) + 1
            radii = {'capital': 13, 'metropolis': 11, 'city': 9, 'village': 7}
            x, z = fit(x, z, kingdom, radius=radii[type_], spacing=31)
            add('{}-{}-{}'.format(kingdom.lower(), type_, counts[type_]), name, type_, x, z,
                kingdom=kingdom, concept=title + '의 정착지와 생활권.')

    for id_, name, type_, x, z, concept in design.LANDMARKS:
        if inside_hamlet(x, z):
            add(id_, name, type_, x, z, kingdom='K02', concept=concept, display_only=True)
            continue
        x, z = fit(x, z, radius=6, spacing=19, stretch=80)
        add(id_, name, type_, x, z, kingdom=territory[x, z], concept=concept)

    for level, (rank, group) in enumerate(design.DUNGEONS):
        for index, (sector_index, title, concept) in enumerate(group, 1):
            sector, x, z, material, barrier = design.SECTORS[sector_index]
            x, z = fit(x, z, radius=4, spacing=19, stretch=162,
                       settlement_distance=(90, 72, 60, 46, 32, 28, 25, 21, 19, 19)[level])
            access = barrier if level <= 4 else ('외곽 교차로에서 갈라지는 옛 길' if level <= 7 else '정착지 연결로 주변')
            add('d-{}-{:02}'.format(rank.lower(), index), title, 'dungeon', x, z, rank=rank,
                kingdom=territory[x, z], sector=sector, access=access, concept=concept,
                entrance=material)

    for id_, name, type_, x, z in (('saltport-pier','염등 외항','port',152,654),
                                   ('eastern-pier','동수문 외항','port',1068,555),
                                   ('west-border-post','해안·모험가 경계 초소','border',270,588),
                                   ('south-border-post','중앙·신성 경계 초소','border',540,740),
                                   ('east-border-post','상인·연합 경계 초소','border',938,731)):
        x,z = fit(x,z,radius=5,spacing=15,stretch=48)
        add(id_,name,type_,x,z,kingdom=territory[x,z])
    add('hamlet-center', '솔샘뜰 중심', 'npc_hub', 685, 604, 81, kingdom='K02')
    add('hamlet-well', '솔샘뜰 우물', 'npc_hub', 685, 611, 81, kingdom='K02', display_only=True)
    add('hamlet-arena-entry', '철골렘 시험장 입구', 'arena_entry', 780, 650, 81, kingdom='K02')
    add('hamlet-golem-spawn', '철골렘 시험 스폰', 'boss_spawn', 794, 650, 81, kingdom='K02')
    add('caelum-landfall', '카엘룸 상륙', 'continent', 1500, 750, 144)
    add('ashveil-plain', '애쉬벨 초록 벌판', 'continent', 950, 145, 83,
        concept='북쪽 멸망 대륙의 조용한 평원.')
    hamlet = json.loads((MAPS.parent/'work'/'outline-hamlet'/'coordinates.json').read_text(encoding='utf-8'))
    for resident in hamlet['residents']:
        add(resident['id'], resident['name'], 'resident', resident['x'], resident['z'], resident['y'],
            kingdom='K02', npc_tag=resident['tag'], profession=resident['job'],
            concept=resident['job'] + ' · ' + resident['line'], display_only=True)
    for index, farm in enumerate(hamlet['farmhouses'], 1):
        entry = farm['house_entrance']
        add(farm['id'], '솔샘뜰 농가 {}'.format(index), 'farmhouse', entry['x'], entry['z'], entry['y']+1,
            kingdom='K02', field=farm['field_center'], interior=farm['house_inside'])
    return result


LABELS = {'capital':'수도', 'metropolis':'대도시', 'city':'도시', 'village':'촌락', 'dungeon':'던전',
          'hazard':'위험 지역', 'district':'도시 지구', 'ridge':'산맥', 'plains':'초원', 'farmland':'곡창',
          'coast':'해안', 'river':'강 계획선', 'npc_hub':'촌락 중심', 'arena_entry':'시험장 입구',
          'boss_spawn':'시험 스폰', 'continent':'대륙 대표 지점', 'border':'국경 초소', 'port':'항구',
          'resident':'원주민', 'farmhouse':'농가'}


def local_routes(locations):
    routes = []
    for kingdom, _, _, _, _ in design.KINGDOMS:
        sites = [item for item in locations if item.get('kingdom') == kingdom and item['type'] in TYPES]
        connected = [next(site for site in sites if site['type'] == 'capital')]
        waiting = [site for site in sites if site['type'] != 'capital']
        while waiting:
            a, b = min(((a,b) for a in connected for b in waiting),
                       key=lambda p: math.hypot(p[0]['x']-p[1]['x'], p[0]['z']-p[1]['z']))
            routes.append([a['id'], b['id']])
            waiting.remove(b)
            connected.append(b)
    return routes


def render(locations, partition, routes):
    territories = []
    edge = []
    for kingdom, name, color, _, _ in design.KINGDOMS:
        boxes = []
        for z in sorted({z for x, z in partition}):
            cells = sorted(x for (x, row), k in partition.items() if z == row and k == kingdom)
            if not cells:
                continue
            lo = hi = cells[0]
            for x in cells[1:] + [9999]:
                if x != hi + STEP:
                    boxes.append('M{} {}h{}v{}h-{}z'.format(lo-3,z-3,hi-lo+STEP,STEP,hi-lo+STEP))
                    lo = x
                hi = x
        territories.append('<path fill="{}" fill-opacity=".28" d="{}"/>'.format(color, ''.join(boxes)))
    for (x, z), k in partition.items():
        if partition.get((x+STEP,z), k) != k:
            edge.append('M{} {}v6'.format(x+3,z-3))
        if partition.get((x,z+STEP), k) != k:
            edge.append('M{} {}h6'.format(x-3,z+3))
    boundary = '<path class="boundaries" d="{}"/>'.format(''.join(edge))
    by_id = {p['id']:p for p in locations}
    roads = []
    for a,b in routes:
        a,b = by_id[a], by_id[b]
        roads.append('<path d="M{} {} Q{} {} {} {}"/>'.format(
            a['x'],a['z'],(a['x']+b['x'])/2+12,(a['z']+b['z'])/2-12,b['x'],b['z']))
    pins = []
    options = []
    for p in locations:
        name = escape(p['name'])
        id_ = p['id']
        kind = p['type']
        r = 8 if kind == 'capital' or id_ == 'test-hamlet' else 5 if kind in ('city','metropolis') else 3.6
        tag = '{} {}'.format(p.get('rank',''), LABELS[kind]).strip()
        pins.append('<g class="pin {}" data-id="{}" transform="translate({} {})" tabindex="0"><title>{} · {}</title><circle r="{}"/>{}</g>'.format(
            kind,id_,p['x'],p['z'],name,tag,r,
            '<text x="10" y="-7">{}</text>'.format(name) if kind == 'capital' or id_ == 'test-hamlet' else ''))
        options.append('<option value="{}">{} · {}</option>'.format(id_,name,tag))
    legend = ''.join('<li><i style="background:{}"></i>{}</li>'.format(color, name)
                     for _, name, color, _, _ in design.KINGDOMS)
    template = (MAPS / 'outline-template.html').read_text(encoding='utf-8')
    for tag, value in {'TERRITORIES': ''.join(territories) + boundary, 'ROADS': ''.join(roads),
                       'PINS': ''.join(pins), 'OPTIONS': ''.join(options), 'LEGEND':legend,
                       'LOCATIONS':json.dumps(by_id,ensure_ascii=False,separators=(',',':'))}.items():
        template = template.replace('%%'+tag+'%%',value)
    (MAPS/'three-continents-atlas.html').write_text(template,encoding='utf-8')


def main():
    heights = load_elevation()
    claims = partition(heights)
    locations = locate_sites(heights, claims)
    for point in locations:
        if point.get('display_only'):
            point['teleport'] = False
        else:
            point['teleport'] = True
    routes = local_routes(locations)
    data = dict(world=WORLD, scale='1:32', width=WIDTH, depth=DEPTH, pixels_to_blocks=1,
                map_origin={'x':0,'z':0}, axis={'right':'positive_x','down':'positive_z'},
                planned_routes=routes, locations=locations)
    (MAPS/'outline-locations.json').write_text(json.dumps(data,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    render(locations,claims,routes)
    print('{} locations, {} territorial cells, {} road connections'.format(len(locations),len(claims),len(routes)))


if __name__ == '__main__':
    main()
