"""Build the editable elevation source and the colour preview for the world map."""

import math
import struct
import zlib
from array import array
from pathlib import Path


WIDTH, DEPTH = 1800, 1280
SEA = 62
BLOCKS_PER_PIXEL = 32
STEP = 4
GRID_W, GRID_D = WIDTH // STEP + 1, DEPTH // STEP + 1
OUTPUT = Path(__file__).resolve().parent

# x increases eastward and z southward. Each outline is original.
CENTRAL = [
    (104, 685), (154, 624), (125, 576), (222, 558), (246, 496), (222, 440),
    (306, 399), (345, 428), (328, 493), (396, 517), (445, 480), (516, 501),
    (591, 454), (673, 438), (697, 395), (752, 382), (793, 423), (771, 471),
    (849, 446), (940, 456), (975, 416), (1036, 437), (1013, 510), (1085, 541),
    (1091, 617), (1044, 657), (1057, 728), (995, 765), (988, 832), (918, 860),
    (909, 933), (843, 958), (806, 1007), (759, 979), (768, 913), (693, 893),
    (633, 932), (577, 910), (567, 848), (505, 829), (436, 864), (393, 829),
    (407, 782), (348, 764), (310, 807), (265, 796), (252, 748), (176, 764),
    (124, 745),
]
SECOND = [
    (1310, 413), (1367, 385), (1418, 421), (1471, 393), (1538, 411),
    (1588, 370), (1661, 383), (1716, 445), (1697, 500), (1736, 545),
    (1703, 603), (1734, 652), (1702, 707), (1638, 726), (1656, 788),
    (1609, 828), (1650, 889), (1627, 950), (1577, 983), (1573, 1059),
    (1520, 1097), (1502, 1171), (1446, 1190), (1403, 1156), (1434, 1102),
    (1399, 1045), (1431, 990), (1388, 955), (1401, 884), (1350, 849),
    (1366, 790), (1327, 742), (1341, 680), (1281, 632), (1290, 570),
    (1268, 529), (1308, 482),
]
POLAR = [
    (696, 152), (741, 121), (780, 124), (791, 82), (847, 66), (884, 49),
    (929, 66), (945, 103), (987, 93), (1008, 64), (1060, 78), (1086, 115),
    (1142, 106), (1182, 143), (1145, 166), (1162, 195), (1106, 219),
    (1054, 203), (1026, 228), (978, 212), (940, 229), (920, 198), (877, 211),
    (858, 182), (807, 205), (771, 177), (735, 199), (702, 179),
]

# The ranges define the principal ridges, not borders.
RIDGES = (
    (((278, 443), (290, 511), (337, 571), (306, 646)), 37, 100),
    (((365, 721), (475, 686), (553, 716), (640, 752), (726, 768),
      (805, 844), (844, 925)), 53, 161),
    (((720, 481), (810, 503), (877, 546), (933, 602), (990, 661)), 44, 118),
    (((1403, 453), (1377, 551), (1402, 635), (1427, 725), (1459, 828),
      (1452, 934), (1490, 1033), (1470, 1114)), 51, 160),
    (((1601, 444), (1608, 512), (1621, 574), (1598, 644)), 49, 108),
    (((796, 137), (874, 115), (955, 144), (1022, 133), (1090, 150)), 48, 161),
)


def rounded_polygon(points):
    return [p for a, b in zip(points, points[1:] + points[:1])
            for p in ((.82*a[0] + .18*b[0], .82*a[1] + .18*b[1]),
                      (.18*a[0] + .82*b[0], .18*a[1] + .82*b[1]))]


def outline_mask(points):
    points = rounded_polygon(points)
    edges = [(a, b) for a, b in zip(points, points[1:] + points[:1]) if a[1] != b[1]]
    mask = []
    for z in range(0, DEPTH + 1, STEP):
        crossings = sorted(a[0] + (z - a[1]) * (b[0] - a[0]) / (b[1] - a[1])
                           for a, b in edges if min(a[1], b[1]) <= z < max(a[1], b[1]))
        row = bytearray(GRID_W)
        for left, right in zip(crossings[::2], crossings[1::2]):
            lo, hi = math.ceil(left / STEP), math.ceil(right / STEP)
            row[lo:hi] = b"\x01" * (hi - lo)
        mask.append(row)
    return mask


def signed_distance(mask):
    """Two chamfer sweeps from the coastline; distances are in source pixels."""
    field = [[1e6] * GRID_W for _ in range(GRID_D)]
    for z in range(1, GRID_D - 1):
        for x in range(1, GRID_W - 1):
            if (mask[z][x] != mask[z][x - 1] or mask[z][x] != mask[z][x + 1]
                    or mask[z][x] != mask[z - 1][x] or mask[z][x] != mask[z + 1][x]):
                field[z][x] = .5
    diagonal = math.sqrt(2)
    for z in range(1, GRID_D):
        row, prev = field[z], field[z - 1]
        for x in range(1, GRID_W - 1):
            row[x] = min(row[x], row[x-1] + 1, prev[x] + 1,
                         prev[x-1] + diagonal, prev[x+1] + diagonal)
    for z in range(GRID_D - 2, -1, -1):
        row, nxt = field[z], field[z + 1]
        for x in range(GRID_W - 2, 0, -1):
            row[x] = min(row[x], row[x+1] + 1, nxt[x] + 1,
                         nxt[x-1] + diagonal, nxt[x+1] + diagonal)
    return [[distance * STEP * (1 if inside else -1)
             for distance, inside in zip(row, band)] for row, band in zip(field, mask)]


def noise(x, z, period, salt):
    def corner(a, b):
        value = (a * 374761393 + b * 668265263 + salt * 2246822519) & 0xffffffff
        value = ((value ^ (value >> 13)) * 1274126177) & 0xffffffff
        return ((value ^ (value >> 16)) & 65535) / 32767.5 - 1

    ix, fx = divmod(x, period)
    iz, fz = divmod(z, period)
    u, v = fx / period, fz / period
    u, v = u*u*(3-2*u), v*v*(3-2*v)
    a = corner(ix, iz) * (1-u) + corner(ix+1, iz) * u
    b = corner(ix, iz+1) * (1-u) + corner(ix+1, iz+1) * u
    return a * (1-v) + b * v


def ridge_distance(x, z, path):
    distances = []
    for (ax, az), (bx, bz) in zip(path, path[1:]):
        dx, dz = bx - ax, bz - az
        t = max(0, min(1, ((x-ax)*dx + (z-az)*dz) / (dx*dx + dz*dz)))
        distances.append((x - ax - dx*t)**2 + (z - az - dz*t)**2)
    return min(distances)


def elevation_grid(shore):
    grid = []
    for gz, band in enumerate(shore):
        z = gz * STEP
        row = []
        for gx, shore_distance in enumerate(band):
            x = gx * STEP
            coast = shore_distance + 9 * noise(x, z, 43, 8) + 3 * noise(x, z, 13, 9)
            if coast < 0:
                depth = 38 * (1 - math.exp(coast / 55)) + min(21, -coast / 17)
                row.append(SEA + .25 - depth)
                continue
            regional = noise(x, z, 111, 20)
            fine = noise(x, z, 18, 21)
            mountains = max(amplitude * math.exp(-ridge_distance(x, z, path) / (2*spread*spread))
                            for path, spread, amplitude in RIDGES)
            interior = min(1, coast / 29)
            plain = 10 + 10 * regional + 4 * fine
            relief = (mountains * (.78 + .23 * regional + .16 * fine))
            row.append(SEA + 1 + interior * max(3, plain + relief))
        grid.append(row)
    return grid


def full_resolution(grid):
    heights = []
    for z in range(DEPTH):
        gz, dz = divmod(z, STEP)
        t = dz / STEP
        north, south = grid[gz], grid[gz + 1]
        row = array("f")
        for x in range(WIDTH):
            gx, dx = divmod(x, STEP)
            a = north[gx] * (1-t) + south[gx] * t
            b = north[gx+1] * (1-t) + south[gx+1] * t
            row.append(a + (b-a) * dx / STEP)
        heights.append(row)
    return heights


def png(path, bits, mode, rows):
    def chunk(name, data):
        return struct.pack(">I", len(data)) + name + data + struct.pack(">I", zlib.crc32(name + data))

    compressor = zlib.compressobj(7)
    blocks = [compressor.compress(b"\x00" + row) for row in rows]
    blocks.append(compressor.flush())
    header = struct.pack(">IIBBBBB", WIDTH, DEPTH, bits, mode, 0, 0, 0)
    path.write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header)
                     + chunk(b"IDAT", b"".join(blocks)) + chunk(b"IEND", b""))


def greyscale(heights):
    for row in heights:
        values = array("H", (round((height + 64) * 65535 / 383) for height in row))
        values.byteswap()
        yield values.tobytes()


def tint(a, b, amount):
    amount = max(0, min(1, amount))
    return tuple(round(low + (high-low) * amount) for low, high in zip(a, b))


def preview(heights):
    for z, row in enumerate(heights):
        north, south = heights[max(0, z-1)], heights[min(DEPTH-1, z+1)]
        pixels = bytearray()
        for x, y in enumerate(row):
            if y <= SEA:
                color = tint((26, 56, 78), (91, 154, 158), ((y - 3) / 59)**1.7 if y > 3 else 0)
            elif y < SEA + 5 and z > 275:
                color = tint((190, 204, 151), (106, 144, 105), (y-SEA) / 5)
            else:
                if z < 275:
                    color = tint((161, 189, 186), (242, 240, 226), (y-SEA) / 94)
                else:
                    color = tint((120, 148, 103), (159, 144, 112), (y-78) / 77)
                    color = tint(color, (232, 226, 202), (y-152) / 79)
                slope = south[x] - north[x] + (row[min(WIDTH-1,x+1)] - row[max(0,x-1)]) * .65
                light = max(.72, min(1.19, 1 + slope * .087))
                color = tuple(max(0, min(255, round(c * light))) for c in color)
            pixels.extend(color)
        yield bytes(pixels)


def report(heights):
    def coast_points(bounds):
        lx, lz, rx, rz = bounds
        return [(x, z) for z in range(lz, rz, STEP) for x in range(lx, rx, STEP)
                if heights[z][x] > SEA and any(heights[z+dz][x+dx] <= SEA
                   for dx, dz in ((-STEP,0),(STEP,0),(0,-STEP),(0,STEP)))]

    central = coast_points((70, 345, 1140, 1040))
    second = coast_points((1220, 330, 1780, 1220))
    polar = coast_points((660, 25, 1220, 260))
    for label, coast in (("Central", central), ("Second", second), ("Polar", polar)):
        width = max(p[0] for p in coast) - min(p[0] for p in coast)
        depth = max(p[1] for p in coast) - min(p[1] for p in coast)
        print("{}: {} x {} intended blocks".format(label, width*BLOCKS_PER_PIXEL, depth*BLOCKS_PER_PIXEL))
    for label, a, b in (("Central to second", central, second),
                        ("Polar to central", polar, central), ("Polar to second", polar, second)):
        distance = math.sqrt(min((ax-bx)**2 + (az-bz)**2 for ax, az in a for bx, bz in b))
        print("{}: about {} intended blocks of water".format(label, round(distance*BLOCKS_PER_PIXEL/100)*100))


if __name__ == "__main__":
    masks = [outline_mask(points) for points in (CENTRAL, SECOND, POLAR)]
    fields = [signed_distance(mask) for mask in masks]
    shore = [[max(values) for values in zip(*bands)] for bands in zip(*fields)]
    heights = full_resolution(elevation_grid(shore))
    png(OUTPUT / "continents-height-16bit.png", 16, 0, greyscale(heights))
    png(OUTPUT / "continents-preview.png", 8, 2, preview(heights))
    report(heights)
