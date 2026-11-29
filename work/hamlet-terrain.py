"""Read surface heights and block states from a local Minecraft world."""
import gzip
import io
import struct
import sys
import zlib
from pathlib import Path


def read_nbt(data):
    stream = io.BytesIO(data)

    def number(fmt):
        return struct.unpack('>' + fmt, stream.read(struct.calcsize(fmt)))[0]

    def string():
        return stream.read(number('H')).decode('utf-8', errors='replace')

    def payload(tag):
        if 1 <= tag <= 6:
            return number('bhiqfd'[tag - 1])
        if tag == 7:
            return stream.read(number('i'))
        if tag == 8:
            return string()
        if tag == 9:
            element = number('B')
            return [payload(element) for _ in range(number('i'))]
        if tag == 10:
            result = {}
            while True:
                kind = number('B')
                if not kind:
                    return result
                key = string()
                result[key] = payload(kind)
        if tag in (11, 12):
            count = number('i')
            fmt = 'i' if tag == 11 else 'Q'
            return struct.unpack('>' + str(count) + fmt, stream.read(count * struct.calcsize(fmt)))
        raise ValueError(tag)

    tag = number('B')
    string()
    return payload(tag)


def chunks(world, bounds=None):
    for path in sorted((world / 'region').glob('r.*.mca')):
        _, rx, rz, _ = path.name.split('.')
        rx, rz = int(rx), int(rz)
        if bounds and (rx * 512 > bounds[2] or (rx + 1) * 512 <= bounds[0]
                       or rz * 512 > bounds[3] or (rz + 1) * 512 <= bounds[1]):
            continue
        with path.open('rb') as region:
            header = region.read(4096)
            for index in range(1024):
                cx, cz = rx * 32 + index % 32, rz * 32 + index // 32
                if bounds and (cx * 16 > bounds[2] or (cx + 1) * 16 <= bounds[0]
                               or cz * 16 > bounds[3] or (cz + 1) * 16 <= bounds[1]):
                    continue
                offset = int.from_bytes(header[index * 4:index * 4 + 3], 'big')
                if not offset:
                    continue
                region.seek(offset * 4096)
                size, compression = struct.unpack('>IB', region.read(5))
                if compression not in (1, 2, 3):
                    continue
                data = region.read(size - 1)
                decode = {1: gzip.decompress, 2: zlib.decompress, 3: bytes}[compression]
                yield cx, cz, read_nbt(decode(data))


def sections(chunk):
    return {section['Y']: section.get('block_states', {}) for section in chunk.get('sections', [])}


def block_state(chunk_sections, x, y, z):
    states = chunk_sections.get(y // 16, {})
    palette = states.get('palette', [])
    if not palette:
        return {'Name': 'minecraft:air'}
    if len(palette) == 1:
        return palette[0]
    bits = max(4, (len(palette) - 1).bit_length())
    per_word = 64 // bits
    index = (y % 16) * 256 + (z % 16) * 16 + x % 16
    entry = (states['data'][index // per_word] >> (index % per_word * bits)) & ((1 << bits) - 1)
    return palette[entry]


def is_vegetation(block):
    return (block.endswith(('_log', '_wood', '_leaves', '_roots', '_stem', '_hyphae', '_sapling'))
            or block in {'vine', 'moss_carpet', 'bee_nest', 'short_grass', 'tall_grass', 'bush',
                         'firefly_bush', 'oak_leaf_litter', 'brown_mushroom_block', 'red_mushroom_block'})


def surface_profile(world, bounds=None):
    """Map each column to its highest block, underlying ground, and ground material."""
    result = {}
    for cx, cz, chunk in chunks(world, bounds):
        maps = chunk.get('Heightmaps', {})
        surface = maps.get('WORLD_SURFACE')
        ocean = maps.get('OCEAN_FLOOR')
        if not surface or not ocean:
            continue
        chunk_sections = sections(chunk)
        for index in range(256):
            x, z = cx * 16 + index % 16, cz * 16 + index // 16
            if bounds and not (bounds[0] <= x <= bounds[2] and bounds[1] <= z <= bounds[3]):
                continue
            shift = index % 7 * 9
            top = ((surface[index // 7] >> shift) & 511) - 65
            bed = ((ocean[index // 7] >> shift) & 511) - 65
            for y in range(bed, max(-65, bed - 48), -1):
                name = block_state(chunk_sections, x, y, z)['Name'].split(':')[-1]
                if not is_vegetation(name) and name not in ('air', 'cave_air', 'water'):
                    result[x, z] = (top, y, name)
                    break
    return result


def heights(world):
    return {position: profile[:2] for position, profile in surface_profile(world).items()}


if __name__ == '__main__':
    for (x, z), (surface, floor) in heights(Path(sys.argv[1])).items():
        print(x, z, surface, floor)
