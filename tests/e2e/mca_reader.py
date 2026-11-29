# -*- coding: utf-8 -*-
"""
Pure-stdlib NBT & Minecraft 1.21.8 (.mca) reader/writer, 3D walkable BFS,
multi-region & multi-profile support, and Kingdom 2 Starter Hamlet opaque-box validators (Python 3.7–3.13).
"""

import collections
import gzip
import io
import json
import os
import re
import struct
import zlib
from pathlib import Path

HAMLET_BOUNDS = (352, 32, 511, 159)
SPAWN_XYZ = (363, 69, 116)
WELL_XYZ = (424, 68, 104)
RIDGE_PEAK_XYZ = (422, 114, 38)
RIDGE_Z_MAX = 63  # Back ridge is Z < 63; village & plain is Z >= 63

# FARMS[0..5] world coordinates derived from work/build-hamlet.py & verify.mcfunction (trial_r00)
FARMS = [
    {
        "index": 0,
        "center": (375, 67, 88),
        "corner": (371, 67, 85),
        "door": (375, 68, 91),
        "house_box": (370, 66, 84, 381, 77, 93),
        "field_box": (360, 65, 71, 370, 72, 82),
    },
    {
        "index": 1,
        "center": (409, 69, 69),
        "corner": (405, 69, 66),
        "door": (409, 70, 72),
        "house_box": (404, 68, 65, 415, 79, 74),
        "field_box": (416, 67, 63, 428, 74, 75),
    },
    {
        "index": 2,
        "center": (461, 68, 71),
        "corner": (456, 68, 68),
        "door": (461, 69, 74),
        "house_box": (455, 66, 66, 468, 79, 77),
        "field_box": (469, 66, 61, 481, 73, 73),
    },
    {
        "index": 3,
        "center": (485, 66, 114),
        "corner": (480, 66, 111),
        "door": (485, 67, 117),
        "house_box": (479, 64, 109, 492, 77, 120),
        "field_box": (476, 64, 121, 489, 71, 130),
    },
    {
        "index": 4,
        "center": (436, 68, 126),
        "corner": (431, 68, 123),
        "door": (436, 69, 129),
        "house_box": (430, 66, 121, 443, 79, 132),
        "field_box": (416, 66, 121, 427, 73, 132),
    },
    {
        "index": 5,
        "center": (397, 68, 132),
        "corner": (393, 68, 129),
        "door": (397, 69, 135),
        "house_box": (391, 66, 127, 404, 79, 138),
        "field_box": (389, 66, 138, 405, 73, 148),
    },
]


def _build_farms_from_origin(ox, g, oz):
    # From work/build-hamlet.py FARMS & FIELDS
    specs = [
        (0, (22, 57), 6, 4, 0, (3, 36, 17, 49)),
        (1, (54, 37), 6, 4, 1, (63, 29, 79, 43)),
        (2, (109, 39), 7, 5, 0, (121, 30, 137, 44)),
        (3, (133, 83), 6, 4, 2, (124, 95, 141, 108)),
        (4, (83, 94), 7, 4, 3, (60, 87, 74, 100)),
        (5, (44, 104), 6, 4, 2, (37, 113, 54, 126)),
    ]
    out = []
    for idx, (cx_l, cz_l), w, d, turn, (fx1_l, fz1_l, fx2_l, fz2_l) in specs:
        def tf(u, v, cx0=cx_l, cz0=cz_l, t=turn):
            dx, dz = ((u, v), (-v, u), (-u, -v), (v, -u))[t]
            return ox + cx0 + dx, oz + cz0 + dz

        c_wx, c_wz = ox + cx_l, oz + cz_l
        d_wx, d_wz = tf(0, d)
        c1x, c1z = tf(-w, -d)
        c2x, c2z = tf(w, d)
        hx1, hx2 = min(c1x, c2x) - 1, max(c1x, c2x) + 1
        hz1, hz2 = min(c1z, c2z) - 1, max(c1z, c2z) + 1
        out.append({
            "index": idx,
            "center": (c_wx, g + 1, c_wz),
            "corner": (hx1 + 1, g + 1, hz1 + 1),
            "door": (d_wx, g + 2, d_wz),
            "house_box": (hx1, g, hz1, hx2, g + 11, hz2),
            "field_box": (ox + fx1_l, g - 1, oz + fz1_l, ox + fx2_l, g + 6, oz + fz2_l),
        })
    return out


def _build_inland_3816_farms():
    return _build_farms_from_origin(-3816, 92, 2288)


TRIAL_R00_PROFILE = {
    "id": "trial_r00",
    "world_name": "world",
    "bounds": HAMLET_BOUNDS,
    "spawn": SPAWN_XYZ,
    "well": WELL_XYZ,
    "ridge_peak": RIDGE_PEAK_XYZ,
    "ridge_z_max": RIDGE_Z_MAX,
    "farms": FARMS,
    "water_inject_xy": (450, 95),
    "water_inject_y": 70,
}

INLAND_3816_PROFILE = {
    "id": "inland_3816",
    "world_name": "world",
    "bounds": (-3880, 2208, -3589, 2483),
    "spawn": (-3805, 93, 2372),
    "well": (-3743, 92, 2362),
    "ridge_peak": (-3746, 118, 2268),
    "ridge_z_max": 2296,
    "farms": _build_inland_3816_farms(),
    "water_inject_xy": (-3720, 2350),
    "water_inject_y": 93,
}

BUILTIN_PROFILES = {
    "trial_r00": TRIAL_R00_PROFILE,
    "inland_3816": INLAND_3816_PROFILE,
}

AQUATIC_BLOCKS = {
    "water",
    "seagrass",
    "tall_seagrass",
    "kelp",
    "kelp_plant",
    "bubble_column",
}

PASSABLE_BLOCKS = {
    "air",
    "cave_air",
    "void_air",
    "short_grass",
    "tall_grass",
    "fern",
    "large_fern",
    "dandelion",
    "poppy",
    "blue_orchid",
    "allium",
    "azure_bluet",
    "oxeye_daisy",
    "cornflower",
    "lily_of_the_valley",
    "torch",
    "wall_torch",
    "soul_torch",
    "soul_wall_torch",
    "oak_sign",
    "oak_wall_sign",
    "spruce_sign",
    "spruce_wall_sign",
    "birch_sign",
    "birch_wall_sign",
    "dark_oak_sign",
    "dark_oak_wall_sign",
    "oak_pressure_plate",
    "spruce_pressure_plate",
    "stone_pressure_plate",
    "light_weighted_pressure_plate",
    "heavy_weighted_pressure_plate",
    "white_carpet",
    "light_gray_carpet",
    "gray_carpet",
    "black_carpet",
    "brown_carpet",
    "red_carpet",
    "orange_carpet",
    "yellow_carpet",
    "lime_carpet",
    "green_carpet",
    "cyan_carpet",
    "light_blue_carpet",
    "blue_carpet",
    "purple_carpet",
    "magenta_carpet",
    "pink_carpet",
    "rail",
    "powered_rail",
    "detector_rail",
    "oak_leaf_litter",
    "vine",
    "moss_carpet",
    "wheat",
    "carrots",
    "potatoes",
    "beetroots",
}

HAZARD_OR_NON_SOLID = {
    "air",
    "cave_air",
    "void_air",
    "water",
    "lava",
    "barrier",
    "fire",
    "soul_fire",
    "cactus",
    "magma_block",
    "sweet_berry_bush",
    "powder_snow",
    "cobweb",
    "campfire",
    "soul_campfire",
    "seagrass",
    "tall_seagrass",
    "kelp",
    "kelp_plant",
    "bubble_column",
    "lily_pad",
    "scaffolding",
} | PASSABLE_BLOCKS


def _parse_int_list_inline(val):
    s = val.strip()
    if s.startswith("[") and s.endswith("]"):
        parts = [p.strip() for p in s[1:-1].split(",") if p.strip()]
        return tuple(int(p) for p in parts)
    return None


def _parse_scalar_or_int_list(v):
    v = v.strip().strip("\"'")
    parsed_tuple = _parse_int_list_inline(v)
    if parsed_tuple is not None:
        return parsed_tuple
    try:
        return int(v)
    except ValueError:
        return v


def parse_hamlet_config(config_path):
    """Pure-stdlib reader for hamlet.active-profile & hamlet.profiles.<id> (including farms) in config.yml."""
    path = Path(config_path)
    if not path.is_file():
        return {"active_profile": None, "profiles": {}}

    active_profile = None
    profiles = {}
    in_hamlet = False
    in_profiles = False
    cur_prof = None
    in_farms = False
    cur_farm = None

    for raw in path.read_text(encoding="utf-8", errors="replace").splitlines():
        line = raw.split("#", 1)[0].rstrip()
        if not line.strip():
            continue
        indent = len(line) - len(line.lstrip(" "))
        s = line.strip()

        if indent == 0:
            in_hamlet = s.startswith("hamlet:")
            in_profiles = False
            cur_prof = None
            in_farms = False
            cur_farm = None
            continue
        if not in_hamlet:
            continue

        if indent <= 2:
            in_profiles = False
            cur_prof = None
            in_farms = False
            cur_farm = None
            if s.startswith("active-profile:"):
                active_profile = s.split(":", 1)[1].strip().strip("\"'")
            elif s.startswith("profiles:"):
                in_profiles = True
        elif in_profiles and indent <= 4 and s.endswith(":"):
            cur_prof = s[:-1].strip().strip("\"'")
            profiles.setdefault(cur_prof, {})
            in_farms = False
            cur_farm = None
        elif in_profiles and cur_prof is not None:
            if in_farms and indent <= 6 and not s.startswith("-") and ":" in s:
                in_farms = False
                cur_farm = None

            if not in_farms:
                if s.startswith("farms:"):
                    in_farms = True
                    cur_farm = None
                    profiles[cur_prof].setdefault("farms", [])
                elif ":" in s:
                    k, v = s.split(":", 1)
                    profiles[cur_prof][k.strip()] = _parse_scalar_or_int_list(v)
            else:
                if s.startswith("-"):
                    cur_farm = {"index": len(profiles[cur_prof]["farms"])}
                    profiles[cur_prof]["farms"].append(cur_farm)
                    rest = s[1:].strip()
                    if rest and ":" in rest:
                        fk, fv = rest.split(":", 1)
                        fk = fk.strip().replace("-", "_")
                        cur_farm[fk] = _parse_scalar_or_int_list(fv)
                elif s.endswith(":") and indent <= 8:
                    cur_farm = {"index": len(profiles[cur_prof]["farms"])}
                    profiles[cur_prof]["farms"].append(cur_farm)
                elif cur_farm is not None and ":" in s:
                    fk, fv = s.split(":", 1)
                    fk = fk.strip().replace("-", "_")
                    cur_farm[fk] = _parse_scalar_or_int_list(fv)

    return {"active_profile": active_profile, "profiles": profiles}


def _normalize_config_farms(raw_farms):
    out = []
    for idx, f in enumerate(raw_farms):
        if not isinstance(f, dict):
            continue
        if "center" in f and "door" in f and "house_box" in f and "field_box" in f:
            entry = {
                "index": int(f.get("index", idx)),
                "center": tuple(int(x) for x in f["center"][:3]),
                "door": tuple(int(x) for x in f["door"][:3]),
                "house_box": tuple(int(x) for x in f["house_box"][:6]),
                "field_box": tuple(int(x) for x in f["field_box"][:6]),
            }
            if "corner" in f and isinstance(f["corner"], (tuple, list)) and len(f["corner"]) >= 3:
                entry["corner"] = tuple(int(x) for x in f["corner"][:3])
            else:
                hb = entry["house_box"]
                entry["corner"] = (hb[0] + 1, hb[1] + 1, hb[2] + 1)
            out.append(entry)
    return out


def resolve_hamlet_profile(profile_id, server_dir=None, workspace_dir=None):
    """Resolve a HamletProfile dict by ID, checking config.yml overrides & deriving missing geometry."""
    cfg_data = {"active_profile": None, "profiles": {}}
    candidates = []
    if server_dir is not None:
        candidates.append(Path(server_dir) / "plugins" / "IsekaiRpg" / "config.yml")
    if workspace_dir is not None:
        candidates.append(Path(workspace_dir) / "plugin" / "src" / "main" / "resources" / "config.yml")
    for cfg in candidates:
        if cfg.is_file():
            cfg_data = parse_hamlet_config(cfg)
            break

    if profile_id in BUILTIN_PROFILES and profile_id not in cfg_data["profiles"]:
        return dict(BUILTIN_PROFILES[profile_id])

    if profile_id in cfg_data["profiles"]:
        raw_p = cfg_data["profiles"][profile_id]
        base = dict(BUILTIN_PROFILES.get(profile_id, {}))
        base["id"] = profile_id
        if "world" in raw_p:
            base["world_name"] = str(raw_p["world"])
        elif "world_name" not in base:
            base["world_name"] = profile_id if profile_id == "world_flat_dev" else "world"

        if "spawn" in raw_p and isinstance(raw_p["spawn"], tuple) and len(raw_p["spawn"]) >= 3:
            base["spawn"] = raw_p["spawn"][:3]
        if "well" in raw_p and isinstance(raw_p["well"], tuple) and len(raw_p["well"]) >= 3:
            base["well"] = raw_p["well"][:3]
        if "ridge-peak" in raw_p and isinstance(raw_p["ridge-peak"], tuple) and len(raw_p["ridge-peak"]) >= 3:
            base["ridge_peak"] = raw_p["ridge-peak"][:3]
        if "bounds" in raw_p and isinstance(raw_p["bounds"], tuple) and len(raw_p["bounds"]) == 4:
            base["bounds"] = raw_p["bounds"]
        if "ridge-z-max" in raw_p:
            base["ridge_z_max"] = int(raw_p["ridge-z-max"])

        if "farms" in raw_p and isinstance(raw_p["farms"], list):
            parsed_farms = _normalize_config_farms(raw_p["farms"])
            if parsed_farms:
                base["farms"] = parsed_farms

        # Derive origin / ground / spawn / farms cleanly if farms or auxiliary geometry omitted in config.yml
        ox = oy = oz = None
        if "origin" in raw_p and isinstance(raw_p["origin"], tuple) and len(raw_p["origin"]) >= 3:
            ox, oy, oz = raw_p["origin"][:3]
        elif "origin-x" in raw_p and "origin-z" in raw_p:
            ox = int(raw_p["origin-x"])
            oz = int(raw_p["origin-z"])
            oy = int(raw_p.get("ground", raw_p.get("origin-y", 64)))
        elif "spawn" in base:
            sx, sy, sz = base["spawn"]
            ox = sx - 11
            oy = int(raw_p.get("ground", raw_p.get("origin-y", sy - 1)))
            oz = sz - 84

        if ox is not None:
            g = int(raw_p.get("ground", oy))
            if "spawn" not in base:
                base["spawn"] = (ox + 11, g + 1, oz + 84)
            if "bounds" not in base:
                base["bounds"] = (ox - 64, oz - 80, ox + 227, oz + 195)
            if "well" not in base:
                base["well"] = (ox + 73, g, oz + 74)
            if "ridge_peak" not in base:
                base["ridge_peak"] = (ox + 70, g + 26, oz - 20)
            if "ridge_z_max" not in base:
                base["ridge_z_max"] = oz + 8
            if "farms" not in base:
                base["farms"] = _build_farms_from_origin(ox, g, oz)
            if "water_inject_xy" not in base:
                bx1, bz1, bx2, bz2 = base["bounds"]
                wx_inj = min(max(ox + 96, bx1 + 2), bx2 - 5)
                wz_inj = min(max(oz + 62, bz1 + 2), bz2 - 5)
                base["water_inject_xy"] = (wx_inj, wz_inj)
            if "water_inject_y" not in base:
                base["water_inject_y"] = g + 1

        if "spawn" in base and "bounds" in base and "farms" in base:
            return base
        return None

    return None


# ---------------------------------------------------------------------------
# Explicit NBT Tag Wrappers for lossless write_nbt()
# ---------------------------------------------------------------------------

class NbtByte(int):
    pass


class NbtShort(int):
    pass


class NbtInt(int):
    pass


class NbtLong(int):
    pass


class NbtFloat(float):
    pass


class NbtDouble(float):
    pass


class NbtByteArray(bytes):
    pass


class NbtIntArray(list):
    pass


class NbtLongArray(list):
    pass


class NbtList(list):
    def __init__(self, element_tag, items=()):
        super(NbtList, self).__init__(items)
        self.element_tag = element_tag


def read_nbt(data):
    """Decode uncompressed NBT bytes into Python objects."""
    stream = io.BytesIO(data)

    def read_exact(n):
        buf = stream.read(n)
        if len(buf) != n:
            raise EOFError("Unexpected EOF in NBT stream")
        return buf

    def number(fmt):
        return struct.unpack(">" + fmt, read_exact(struct.calcsize(">" + fmt)))[0]

    def read_string():
        length = number("H")
        return read_exact(length).decode("utf-8", errors="replace")

    def payload(tag):
        if 1 <= tag <= 6:
            return number("bhiqfd"[tag - 1])
        if tag == 7:
            count = number("i")
            return read_exact(count)
        if tag == 8:
            return read_string()
        if tag == 9:
            elem_tag = number("B")
            count = number("i")
            if count <= 0:
                return []
            return [payload(elem_tag) for _ in range(count)]
        if tag == 10:
            result = {}
            while True:
                kind = number("B")
                if kind == 0:
                    return result
                key = read_string()
                result[key] = payload(kind)
        if tag == 11:
            count = number("i")
            if count <= 0:
                return ()
            return struct.unpack(">" + str(count) + "i", read_exact(count * 4))
        if tag == 12:
            count = number("i")
            if count <= 0:
                return ()
            return struct.unpack(">" + str(count) + "q", read_exact(count * 8))
        raise ValueError("Unsupported NBT tag id: %s" % tag)

    root_tag = number("B")
    if root_tag == 0:
        return {}
    _ = read_string()
    return payload(root_tag)


def read_nbt_file(path):
    """Read an NBT file (auto-detecting gzip, zlib, or raw)."""
    raw = Path(path).read_bytes()
    if len(raw) >= 2 and raw[:2] == b"\x1f\x8b":
        raw = gzip.decompress(raw)
    elif len(raw) >= 2 and raw[0] == 0x78:
        raw = zlib.decompress(raw)
    return read_nbt(raw)


def _infer_nbt_tag(val):
    if isinstance(val, NbtByte) or isinstance(val, bool):
        return 1
    if isinstance(val, NbtShort):
        return 2
    if isinstance(val, NbtInt):
        return 3
    if isinstance(val, NbtLong):
        return 4
    if isinstance(val, NbtFloat):
        return 5
    if isinstance(val, NbtDouble):
        return 6
    if isinstance(val, (NbtByteArray, bytes, bytearray)):
        return 7
    if isinstance(val, str):
        return 8
    if isinstance(val, NbtIntArray):
        return 11
    if isinstance(val, NbtLongArray):
        return 12
    if isinstance(val, (NbtList, list, tuple)):
        return 9
    if isinstance(val, dict):
        return 10
    if isinstance(val, int):
        return 3 if -2147483648 <= val <= 2147483647 else 4
    if isinstance(val, float):
        return 6
    raise TypeError("Unsupported NBT value type: %r" % type(val))


def write_nbt(root_compound, root_name="", gzip_compress=False):
    """Encode a Python dict (with optional Nbt* tag wrappers) into NBT bytes."""
    buf = io.BytesIO()

    def write_str(s):
        encoded = s.encode("utf-8")
        buf.write(struct.pack(">H", len(encoded)))
        buf.write(encoded)

    def write_payload(tag, val):
        if tag == 1:
            buf.write(struct.pack(">b", int(val)))
        elif tag == 2:
            buf.write(struct.pack(">h", int(val)))
        elif tag == 3:
            buf.write(struct.pack(">i", int(val)))
        elif tag == 4:
            buf.write(struct.pack(">q", int(val)))
        elif tag == 5:
            buf.write(struct.pack(">f", float(val)))
        elif tag == 6:
            buf.write(struct.pack(">d", float(val)))
        elif tag == 7:
            b = bytes(val)
            buf.write(struct.pack(">i", len(b)))
            buf.write(b)
        elif tag == 8:
            write_str(str(val))
        elif tag == 9:
            items = list(val)
            if isinstance(val, NbtList):
                elem_tag = val.element_tag
            elif items:
                elem_tag = _infer_nbt_tag(items[0])
            else:
                elem_tag = 0
            buf.write(struct.pack(">Bi", elem_tag, len(items)))
            for it in items:
                write_payload(elem_tag, it)
        elif tag == 10:
            for k, v in val.items():
                t = _infer_nbt_tag(v)
                buf.write(struct.pack(">B", t))
                write_str(str(k))
                write_payload(t, v)
            buf.write(b"\x00")
        elif tag == 11:
            items = [int(x) for x in val]
            buf.write(struct.pack(">i", len(items)))
            if items:
                buf.write(struct.pack(">" + str(len(items)) + "i", *items))
        elif tag == 12:
            items = [int(x) for x in val]
            buf.write(struct.pack(">i", len(items)))
            if items:
                buf.write(struct.pack(">" + str(len(items)) + "q", *items))
        else:
            raise ValueError("Unsupported NBT tag id: %s" % tag)

    buf.write(struct.pack(">B", 10))
    write_str(root_name)
    write_payload(10, root_compound)
    raw = buf.getvalue()
    if gzip_compress:
        return gzip.compress(raw)
    return raw


def pack_block_states(palette, block_indices):
    """
    Pack 4096 section block indices (y*256 + z*16 + x) into Minecraft 1.16+ non-spanning
    64-bit longs matching RegionReader decoding.
    """
    if len(palette) <= 1:
        return NbtLongArray([])
    bits = max(4, (len(palette) - 1).bit_length())
    per_word = 64 // bits
    num_words = (4096 + per_word - 1) // per_word
    words = [0] * num_words
    mask = (1 << bits) - 1
    for idx in range(4096):
        val = block_indices[idx] & mask
        word_idx = idx // per_word
        shift = (idx % per_word) * bits
        words[word_idx] |= (val << shift)
    signed_words = [
        w - (1 << 64) if (w & (1 << 63)) else w for w in words
    ]
    return NbtLongArray(signed_words)


def write_region_mca(mca_path, chunks_dict):
    """
    Write a valid Minecraft .mca region file from {(cx, cz): chunk_nbt_dict}.
    Coordinates (cx, cz) are world chunk coordinates; local index uses (cx % 32, cz % 32).
    """
    locations = bytearray(4096)
    timestamps = bytearray(4096)
    sectors = bytearray()
    next_sector = 2

    for (cx, cz), chunk_nbt in sorted(chunks_dict.items()):
        local_x = cx % 32
        local_z = cz % 32
        idx = local_x + local_z * 32
        compressed = zlib.compress(write_nbt(chunk_nbt, ""))
        payload = struct.pack(">IB", len(compressed) + 1, 2) + compressed
        pad = (-len(payload)) % 4096
        padded = payload + (b"\x00" * pad)
        sector_count = len(padded) // 4096
        if sector_count > 255:
            raise ValueError("Chunk (%d, %d) exceeds 255 sectors" % (cx, cz))
        locations[idx * 4 : idx * 4 + 3] = next_sector.to_bytes(3, "big")
        locations[idx * 4 + 3] = sector_count
        timestamps[idx * 4 : idx * 4 + 4] = struct.pack(">I", 1700000000)
        sectors.extend(padded)
        next_sector += sector_count

    Path(mca_path).parent.mkdir(parents=True, exist_ok=True)
    with open(mca_path, "wb") as f:
        f.write(locations)
        f.write(timestamps)
        f.write(sectors)


# ---------------------------------------------------------------------------
# RegionReader & MultiRegionReader
# ---------------------------------------------------------------------------

def _normalize_block_name(raw_name):
    if not raw_name:
        return "air"
    return raw_name.split(":")[-1]


class RegionReader(object):
    """Pure-stdlib single-.mca region reader with chunk caching and optional in-memory block overrides."""

    def __init__(self, mca_path):
        self.mca_path = Path(mca_path)
        self._chunk_cache = {}
        self._sections_cache = {}
        self._overrides = {}
        self._header = None
        if self.mca_path.is_file():
            with self.mca_path.open("rb") as f:
                self._header = f.read(4096)

    def clone_with_overrides(self, overrides):
        """Return a shallow wrapper sharing decoded chunks but adding in-memory block overrides."""
        clone = RegionReader(self.mca_path)
        clone._chunk_cache = self._chunk_cache
        clone._sections_cache = self._sections_cache
        clone._overrides = dict(self._overrides)
        clone._overrides.update(overrides)
        return clone

    def has_chunk(self, cx, cz):
        return self.get_chunk(cx, cz) is not None

    def get_chunk(self, cx, cz):
        key = (cx, cz)
        if key in self._chunk_cache:
            return self._chunk_cache[key]
        if not self._header or len(self._header) < 4096:
            self._chunk_cache[key] = None
            return None
        local_x = cx % 32
        local_z = cz % 32
        index = local_x + local_z * 32
        offset = int.from_bytes(self._header[index * 4 : index * 4 + 3], "big")
        if offset == 0:
            self._chunk_cache[key] = None
            return None
        with self.mca_path.open("rb") as f:
            f.seek(offset * 4096)
            hdr = f.read(5)
            if len(hdr) < 5:
                self._chunk_cache[key] = None
                return None
            size, compression = struct.unpack(">IB", hdr)
            data = f.read(max(0, size - 1))
        if compression == 1:
            raw = gzip.decompress(data)
        elif compression == 2:
            raw = zlib.decompress(data)
        elif compression == 3:
            raw = data
        else:
            raise ValueError("Unknown chunk compression %s at (%d, %d)" % (compression, cx, cz))
        chunk_nbt = read_nbt(raw)
        self._chunk_cache[key] = chunk_nbt
        return chunk_nbt

    def _get_sections(self, cx, cz):
        key = (cx, cz)
        if key in self._sections_cache:
            return self._sections_cache[key]
        chunk = self.get_chunk(cx, cz)
        if not chunk:
            self._sections_cache[key] = {}
            return {}
        secs = {}
        raw_sections = chunk.get("sections", [])
        if not raw_sections and isinstance(chunk.get("Level"), dict):
            raw_sections = chunk["Level"].get("Sections", [])
        for sec in raw_sections:
            sy = sec.get("Y")
            if sy is not None and "block_states" in sec:
                secs[sy] = sec["block_states"]
        self._sections_cache[key] = secs
        return secs

    def get_block_state(self, x, y, z):
        pos = (x, y, z)
        if pos in self._overrides:
            return self._overrides[pos]
        cx = x >> 4
        cz = z >> 4
        secs = self._get_sections(cx, cz)
        states = secs.get(y >> 4)
        if not states:
            return {"Name": "minecraft:air"}
        palette = states.get("palette", [])
        if not palette:
            return {"Name": "minecraft:air"}
        if len(palette) == 1:
            return palette[0]
        data = states.get("data")
        if not data:
            return palette[0]
        bits = max(4, (len(palette) - 1).bit_length())
        per_word = 64 // bits
        index = (y & 15) * 256 + (z & 15) * 16 + (x & 15)
        word_idx = index // per_word
        if word_idx >= len(data):
            return {"Name": "minecraft:air"}
        word = data[word_idx] & 0xFFFFFFFFFFFFFFFF
        entry = (word >> ((index % per_word) * bits)) & ((1 << bits) - 1)
        if entry >= len(palette):
            return {"Name": "minecraft:air"}
        return palette[entry]

    def get_block_name(self, x, y, z):
        return _normalize_block_name(self.get_block_state(x, y, z).get("Name", "minecraft:air"))

    def get_block_entities(self, bounds=None):
        """Return list of block_entity dicts within optional (x1, z1, x2, z2) bounds."""
        results = []
        if bounds is None:
            bounds = HAMLET_BOUNDS
        x1, z1, x2, z2 = bounds
        for cx in range(x1 >> 4, (x2 >> 4) + 1):
            for cz in range(z1 >> 4, (z2 >> 4) + 1):
                chunk = self.get_chunk(cx, cz)
                if not chunk:
                    continue
                bes = chunk.get("block_entities", [])
                if not bes and isinstance(chunk.get("Level"), dict):
                    bes = chunk["Level"].get("TileEntities", [])
                for be in bes:
                    bx = be.get("x")
                    bz = be.get("z")
                    if bx is not None and bz is not None and x1 <= bx <= x2 and z1 <= bz <= z2:
                        results.append(be)
        return results


class MultiRegionReader(object):
    """
    Lazy multi-region .mca reader resolving region_dir / f'r.{cx>>5}.{cz>>5}.mca'
    while preserving the exact RegionReader public interface.
    """

    def __init__(self, region_dir):
        self.region_dir = Path(region_dir)
        self._regions = {}
        self._overrides = {}

    def _get_region(self, cx, cz):
        rkey = (cx >> 5, cz >> 5)
        reg = self._regions.get(rkey)
        if reg is None:
            mca_path = self.region_dir / ("r.%d.%d.mca" % rkey)
            reg = RegionReader(mca_path)
            self._regions[rkey] = reg
        return reg

    def clone_with_overrides(self, overrides):
        clone = MultiRegionReader(self.region_dir)
        clone._regions = self._regions
        clone._overrides = dict(self._overrides)
        clone._overrides.update(overrides)
        return clone

    def has_chunk(self, cx, cz):
        return self._get_region(cx, cz).has_chunk(cx, cz)

    def get_chunk(self, cx, cz):
        return self._get_region(cx, cz).get_chunk(cx, cz)

    def get_block_state(self, x, y, z):
        pos = (x, y, z)
        if pos in self._overrides:
            return self._overrides[pos]
        return self._get_region(x >> 4, z >> 4).get_block_state(x, y, z)

    def get_block_name(self, x, y, z):
        return _normalize_block_name(self.get_block_state(x, y, z).get("Name", "minecraft:air"))

    def get_block_entities(self, bounds=None):
        results = []
        if bounds is None:
            bounds = HAMLET_BOUNDS
        x1, z1, x2, z2 = bounds
        for cx in range(x1 >> 4, (x2 >> 4) + 1):
            for cz in range(z1 >> 4, (z2 >> 4) + 1):
                chunk = self.get_chunk(cx, cz)
                if not chunk:
                    continue
                bes = chunk.get("block_entities", [])
                if not bes and isinstance(chunk.get("Level"), dict):
                    bes = chunk["Level"].get("TileEntities", [])
                for be in bes:
                    bx = be.get("x")
                    bz = be.get("z")
                    if bx is not None and bz is not None and x1 <= bx <= x2 and z1 <= bz <= z2:
                        results.append(be)
        return results


def _decode_text_component(raw):
    if raw is None:
        return ""
    if isinstance(raw, dict):
        parts = [str(raw.get("text", ""))]
        for ex in raw.get("extra", []):
            parts.append(_decode_text_component(ex))
        return "".join(parts)
    if isinstance(raw, str):
        s = raw.strip()
        if s.startswith("{") or s.startswith('"'):
            try:
                parsed = json.loads(s)
                return _decode_text_component(parsed)
            except Exception:
                return raw
        return raw
    return str(raw)


def extract_sign_lines(be):
    """Extract non-empty text lines from a Minecraft 1.20+/legacy sign block entity."""
    lines = []
    for side_key in ("front_text", "back_text"):
        side = be.get(side_key)
        if isinstance(side, dict):
            for msg in side.get("messages", []):
                decoded = _decode_text_component(msg).strip()
                if decoded:
                    lines.append(decoded)
    for legacy_key in ("Text1", "Text2", "Text3", "Text4"):
        if legacy_key in be:
            decoded = _decode_text_component(be[legacy_key]).strip()
            if decoded:
                lines.append(decoded)
    return lines


# ---------------------------------------------------------------------------
# 3D Walkable BFS
# ---------------------------------------------------------------------------

def is_passable(block_name):
    return _normalize_block_name(block_name) in PASSABLE_BLOCKS


def is_solid_support(block_name):
    name = _normalize_block_name(block_name)
    if name in HAZARD_OR_NON_SOLID:
        return False
    return True


def is_walkable_cell(reader, x, y, z):
    """
    A foot cell (x, y, z) is walkable iff:
    - (x, y, z) and (x, y+1, z) are passable (2-block headroom)
    - (x, y-1, z) is solid non-hazardous, non-aquatic support
    """
    support = reader.get_block_name(x, y - 1, z)
    if not is_solid_support(support):
        return False
    foot = reader.get_block_name(x, y, z)
    head = reader.get_block_name(x, y + 1, z)
    return is_passable(foot) and is_passable(head)


def resolve_spawn_foot(reader, x, y, z):
    """Resolve player's standing foot cell at spawn (handles spawn_y 1 block above ground)."""
    if is_walkable_cell(reader, x, y, z):
        return (x, y, z)
    if is_walkable_cell(reader, x, y - 1, z):
        return (x, y - 1, z)
    return None


def walkable_bfs(reader, start_xyz, goal_xyzs, bounds=HAMLET_BOUNDS, max_nodes=250000, return_visited=False):
    """
    Genuine 3D walkable BFS.
    - 4-cardinal (dx, dz) neighbors with |y_next - y| <= 1
    - Requires 2-block passable headroom at (x, y, z) & (x, y+1, z)
    - Requires solid non-hazardous support at (x, y-1, z)
    - When stepping up (+1), requires (x, y+2, z) passable at origin cell
    - When stepping down (-1), requires (nx, y+1, nz) passable so 2-block players cannot pass overhangs
    Returns dict: {found, path, visited, start_foot, goal_reached, reason}.
    """
    sx, sy, sz = start_xyz
    start_foot = resolve_spawn_foot(reader, sx, sy, sz)
    if start_foot is None:
        out = {
            "found": False,
            "path": [],
            "visited": 0,
            "start_foot": None,
            "goal_reached": None,
            "reason": "Start (%d, %d, %d) is not walkable (support=%s, foot=%s, head=%s)"
            % (
                sx,
                sy,
                sz,
                reader.get_block_name(sx, sy - 1, sz),
                reader.get_block_name(sx, sy, sz),
                reader.get_block_name(sx, sy + 1, sz),
            ),
        }
        if return_visited:
            out["visited_set"] = set()
        return out

    goal_set = set(goal_xyzs)
    x1, z1, x2, z2 = bounds
    queue = collections.deque([start_foot])
    parent = {start_foot: None}

    while queue and len(parent) < max_nodes:
        cx, cy, cz = queue.popleft()
        if (cx, cy, cz) in goal_set:
            path = []
            cur = (cx, cy, cz)
            while cur is not None:
                path.append(cur)
                cur = parent[cur]
            path.reverse()
            out = {
                "found": True,
                "path": path,
                "visited": len(parent),
                "start_foot": start_foot,
                "goal_reached": (cx, cy, cz),
                "reason": "Connected path length %d" % len(path),
            }
            if return_visited:
                out["visited_set"] = set(parent.keys())
            return out

        can_step_up = is_passable(reader.get_block_name(cx, cy + 2, cz))
        for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            nx, nz = cx + dx, cz + dz
            if not (x1 <= nx <= x2 and z1 <= nz <= z2):
                continue
            for dy in (0, 1, -1):
                if dy == 1 and not can_step_up:
                    continue
                if dy == -1 and not is_passable(reader.get_block_name(nx, cy + 1, nz)):
                    continue
                ny = cy + dy
                nxt = (nx, ny, nz)
                if nxt in parent:
                    continue
                if is_walkable_cell(reader, nx, ny, nz):
                    parent[nxt] = (cx, cy, cz)
                    queue.append(nxt)

    out = {
        "found": False,
        "path": [],
        "visited": len(parent),
        "start_foot": start_foot,
        "goal_reached": None,
        "reason": "No walkable path to goals %s (visited %d cells)" % (sorted(goal_set)[:4], len(parent)),
    }
    if return_visited:
        out["visited_set"] = set(parent.keys())
    return out


# ---------------------------------------------------------------------------
# Hamlet & World Validators
# ---------------------------------------------------------------------------

def validate_spawn(world_dir, reader, profile=None):
    prof = profile or TRIAL_R00_PROFILE
    spawn_xyz = prof["spawn"]
    errors = []
    level_path = Path(world_dir) / "level.dat"
    if not level_path.is_file():
        return {"passed": False, "errors": ["Missing level.dat: %s" % level_path]}
    nbt = read_nbt_file(level_path)
    data = nbt.get("Data", nbt)
    sx = data.get("SpawnX")
    sy = data.get("SpawnY")
    sz = data.get("SpawnZ")
    if (sx, sy, sz) != spawn_xyz:
        errors.append("Expected spawn %s, got (%s, %s, %s)" % (spawn_xyz, sx, sy, sz))
    rules = data.get("GameRules", {})
    sr = str(rules.get("spawnRadius", ""))
    if sr != "0":
        errors.append("Expected GameRules.spawnRadius == '0', got '%s'" % sr)

    if reader is not None:
        foot = resolve_spawn_foot(reader, *spawn_xyz)
        if foot is None:
            errors.append("Spawn %s is not walkable in .mca (air/solid ground check failed)" % (spawn_xyz,))
    return {"passed": len(errors) == 0, "errors": errors, "spawn": (sx, sy, sz), "spawnRadius": sr}


def _find_farm_door_goals(reader, farm):
    """
    Find *_door lower-half blocks near farm["door"] inside house_box and walkable exterior
    cells immediately adjacent to the doorway (avoiding decoy doors elsewhere in house_box).
    Returns (door_lowers, goal_to_door_map, sorted_goals).
    """
    hx1, hy1, hz1, hx2, hy2, hz2 = farm["house_box"]
    door_columns = {}
    for x in range(hx1, hx2 + 1):
        for z in range(hz1, hz2 + 1):
            for y in range(hy1, hy2 + 1):
                if reader.get_block_name(x, y, z).endswith("_door"):
                    door_columns.setdefault((x, z), []).append(y)

    door_lowers = []
    for (x, z), ys in sorted(door_columns.items()):
        ys.sort()
        y_low = ys[0]
        door_lowers.append((x, y_low, z))

    if farm.get("door"):
        exp_dx, exp_dy, exp_dz = farm["door"]
        if door_lowers:
            near_doors = [
                (x, y, z)
                for (x, y, z) in door_lowers
                if abs(x - exp_dx) <= 2 and abs(z - exp_dz) <= 2 and abs(y - exp_dy) <= 1
            ]
            near_doors.sort(key=lambda d: abs(d[0] - exp_dx) + abs(d[1] - exp_dy) + abs(d[2] - exp_dz))
            door_lowers = near_doors
        else:
            door_lowers = [(exp_dx, exp_dy, exp_dz)]

    goals = set()
    goal_map = {}  # goal_xyz -> (door_xyz, ox, oz)
    for dx, dy, dz in door_lowers:
        for ox, oz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            for oy in (dy, dy - 1, dy + 1):
                if is_walkable_cell(reader, dx + ox, oy, dz + oz):
                    g = (dx + ox, oy, dz + oz)
                    goals.add(g)
                    goal_map.setdefault(g, ((dx, dy, dz), ox, oz))
    return door_lowers, goal_map, sorted(goals)


def validate_walk_to_farms(reader, farm_indices=(0, 1), profile=None, require_interior=False):
    prof = profile or TRIAL_R00_PROFILE
    farms = prof["farms"]
    spawn_xyz = prof["spawn"]
    bounds = prof["bounds"]
    errors = []
    paths = {}

    for idx in farm_indices:
        farm = farms[idx]
        doors, goal_map, goals = _find_farm_door_goals(reader, farm)
        valid_door_pairs = [
            (x, y, z)
            for x, y, z in doors
            if reader.get_block_name(x, y, z).endswith("_door")
            and reader.get_block_name(x, y + 1, z).endswith("_door")
        ]
        if not valid_door_pairs:
            has_any_door = any(reader.get_block_name(x, y, z).endswith("_door") for x, y, z in doors)
            if not has_any_door:
                errors.append("Farm %d has no *_door block near %s" % (idx, farm["door"]))
            else:
                errors.append("Farm %d door %s is missing intact upper/lower *_door pair" % (idx, doors[0]))
            continue

        if not goals:
            errors.append("Farm %d door %s has no walkable threshold cell" % (idx, valid_door_pairs[0]))
            continue

        res = walkable_bfs(reader, spawn_xyz, goals, bounds)
        paths[idx] = res
        if not res["found"]:
            errors.append("Spawn -> Farm %d door %s failed BFS: %s" % (idx, valid_door_pairs[0], res["reason"]))
            continue

        if require_interior:
            reached = res["goal_reached"]
            (dx, dy, dz), ox, oz = goal_map[reached]
            # Verify doorway sill has solid support
            if not is_solid_support(reader.get_block_name(dx, dy - 1, dz)):
                errors.append("Farm %d doorway %s lacks solid floor support" % (idx, (dx, dy, dz)))
                continue

            cx, _, cz = farm["center"]
            if (cx - dx) * (-ox) + (cz - dz) * (-oz) < 0:
                errors.append(
                    "Farm %d door %s approached from wrong side %s (not entering toward center %s)"
                    % (idx, (dx, dy, dz), reached, farm["center"])
                )
                continue

            # Opposite interior threshold cell behind the door
            ix, iz = dx - ox, dz - oz
            ey = reached[1]
            interior_entry = None
            if is_walkable_cell(reader, ix, dy, iz):
                interior_entry = (ix, dy, iz)
            elif abs((dy - 1) - ey) <= 1 and is_walkable_cell(reader, ix, dy - 1, iz) and is_passable(reader.get_block_name(ix, dy + 1, iz)):
                interior_entry = (ix, dy - 1, iz)
            elif abs((dy + 1) - ey) <= 1 and is_walkable_cell(reader, ix, dy + 1, iz) and is_passable(reader.get_block_name(dx, dy + 2, dz)):
                interior_entry = (ix, dy + 1, iz)

            if interior_entry is None:
                blk_foot = reader.get_block_name(ix, dy, iz)
                blk_head = reader.get_block_name(ix, dy + 1, iz)
                errors.append(
                    "Farm %d interior behind door %s is blocked at %s (foot=%s, head=%s)"
                    % (idx, (dx, dy, dz), (ix, dy, iz), blk_foot, blk_head)
                )
                continue

            hx1, _, hz1, hx2, _, hz2 = farm["house_box"]
            int_bfs = walkable_bfs(reader, interior_entry, [], bounds=(hx1, hz1, hx2, hz2), max_nodes=250, return_visited=True)
            center_goals = {
                (cx + ddx, cy_s, cz + ddz)
                for ddx in (-1, 0, 1)
                for ddz in (-1, 0, 1)
                for cy_s in (dy, dy - 1, dy + 1)
            }
            reaches_center = any(g in int_bfs["visited_set"] for g in center_goals)
            if int_bfs["visited"] < 4 or not reaches_center:
                errors.append(
                    "Farm %d interior behind door %s failed interior check (visited=%d, reaches_center=%s)"
                    % (idx, (dx, dy, dz), int_bfs["visited"], reaches_center)
                )

    return {"passed": len(errors) == 0, "errors": errors, "paths": paths}


def validate_farmhouses_and_fields(reader, farm_indices=(0, 1, 2, 3, 4, 5), profile=None):
    prof = profile or TRIAL_R00_PROFILE
    farms = prof["farms"]
    errors = []
    details = {}
    crops_set = {"wheat", "carrots", "potatoes", "beetroots", "melon_stem", "pumpkin_stem"}
    foundation_set = {"stone_bricks", "cobblestone", "mossy_stone_bricks", "polished_andesite"}
    wall_set = {
        "oak_planks", "spruce_planks", "birch_planks", "dark_oak_planks",
        "white_terracotta", "light_gray_terracotta", "terracotta",
        "cobblestone", "stone_bricks",
        "stripped_oak_wood", "stripped_spruce_wood", "stripped_birch_wood", "stripped_dark_oak_wood",
        "stripped_oak_log", "stripped_spruce_log", "stripped_birch_log", "stripped_dark_oak_log",
    }

    for idx in farm_indices:
        farm = farms[idx]
        hx1, hy1, hz1, hx2, hy2, hz2 = farm["house_box"]
        foundation_count = 0
        wall_count = 0
        roof_count = 0
        door_positions = set()

        for x in range(hx1, hx2 + 1):
            for z in range(hz1, hz2 + 1):
                for y in range(hy1, hy2 + 1):
                    b = reader.get_block_name(x, y, z)
                    if b in foundation_set:
                        foundation_count += 1
                    if b in wall_set:
                        wall_count += 1
                    if b.endswith("_slab") or b.endswith("_stairs"):
                        roof_count += 1
                    if b.endswith("_door"):
                        door_positions.add((x, y, z))

        door_pair_count = sum(1 for (x, y, z) in door_positions if (x, y + 1, z) in door_positions)
        house_ok = (
            foundation_count >= 12
            and wall_count >= 16
            and roof_count >= 9
            and door_pair_count >= 1
        )
        if not house_ok:
            errors.append(
                "Farmhouse %d incomplete (foundation=%d>=12, wall=%d>=16, roof=%d>=9, door_pairs=%d>=1)"
                % (idx, foundation_count, wall_count, roof_count, door_pair_count)
            )

        fx1, fy1, fz1, fx2, fy2, fz2 = farm["field_box"]
        fence_count = 0
        gate_count = 0
        water_count = 0
        farmland_count = 0
        crop_count = 0
        for x in range(fx1, fx2 + 1):
            for z in range(fz1, fz2 + 1):
                for y in range(fy1, fy2 + 1):
                    b = reader.get_block_name(x, y, z)
                    if b.endswith("_fence"):
                        fence_count += 1
                    if b.endswith("_fence_gate"):
                        gate_count += 1
                    if b == "water":
                        water_count += 1
                    if b == "farmland":
                        farmland_count += 1
                    if b in crops_set:
                        crop_count += 1
        field_ok = (
            fence_count >= 8
            and gate_count >= 1
            and water_count >= 1
            and farmland_count >= 6
            and crop_count >= 4
        )
        if not field_ok:
            errors.append(
                "Field %d incomplete (fence=%d>=8, gate=%d>=1, water=%d>=1, farmland=%d>=6, crop=%d>=4)"
                % (idx, fence_count, gate_count, water_count, farmland_count, crop_count)
            )
        details[idx] = {"house_ok": house_ok, "field_ok": field_ok}
    return {"passed": len(errors) == 0, "errors": errors, "details": details}


def validate_well_and_ridge(reader, profile=None):
    prof = profile or TRIAL_R00_PROFILE
    errors = []
    wx, wy, wz = prof["well"]
    if reader.get_block_name(wx, wy, wz) != "water":
        errors.append("Well at %s is %s (expected water)" % ((wx, wy, wz), reader.get_block_name(wx, wy, wz)))
    rx, ry, rz = prof["ridge_peak"]
    ridge_blk = reader.get_block_name(rx, ry, rz)
    if ridge_blk in PASSABLE_BLOCKS or ridge_blk in HAZARD_OR_NON_SOLID:
        errors.append("Ridge peak %s is '%s' (expected solid stone/terrain)" % ((rx, ry, rz), ridge_blk))
    return {"passed": len(errors) == 0, "errors": errors}


def validate_livelihood_props(reader, profile=None):
    """Verify Kingdom 2 stone plinths and livelihood props exist across hamlet."""
    prof = profile or TRIAL_R00_PROFILE
    errors = []
    prop_blocks = {"lantern", "barrel", "crafting_table", "furnace", "hay_block", "composter", "chest", "bell"}
    plinth_blocks = {"stone_bricks", "stone_brick_stairs", "stone_brick_wall", "polished_andesite", "chiseled_stone_bricks"}
    props_found = set()
    plinth_count = 0
    x1, z1, x2, z2 = prof["bounds"]
    base_y = prof["spawn"][1]
    y_lo, y_hi = max(-64, base_y - 7), min(256, base_y + 16)
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            for y in range(y_lo, y_hi + 1):
                b = reader.get_block_name(x, y, z)
                if b in prop_blocks:
                    props_found.add(b)
                if b in plinth_blocks:
                    plinth_count += 1
    if len(props_found) < 3:
        errors.append("Insufficient Kingdom 2 livelihood props found: %s (expected >= 3 distinct types)" % sorted(props_found))
    if plinth_count < 8:
        errors.append("Insufficient Kingdom 2 stone plinth blocks found: %d (expected >= 8)" % plinth_count)
    return {"passed": len(errors) == 0, "errors": errors, "props_found": sorted(props_found), "plinth_count": plinth_count}


def validate_signs(reader, profile=None):
    """Verify >= 2 non-empty signs including >= 1 quest/village sign and >= 1 ancient/raw/numeric sign."""
    prof = profile or TRIAL_R00_PROFILE
    errors = []
    bes = reader.get_block_entities(prof["bounds"])
    non_empty_signs = []
    for be in bes:
        be_id = _normalize_block_name(str(be.get("id", "")))
        if "sign" in be_id or "front_text" in be or "Text1" in be:
            lines = extract_sign_lines(be)
            if lines:
                non_empty_signs.append({"pos": (be.get("x"), be.get("y"), be.get("z")), "lines": lines})

    if len(non_empty_signs) < 2:
        errors.append("Expected >= 2 non-empty signs (quest/village + ancient/raw marker), found %d" % len(non_empty_signs))
    else:
        quest_re = re.compile(r"(quest|퀘스트|hamlet|촌락|마을|솔레이유|농가|우물|벨포르|왕국|kingdom|board|안내)", re.I)
        ancient_re = re.compile(r"([◈⟊⟁⌬⍙⍜⏣⎊⍧§]|\d+|ancient|device|유적|장치)", re.I)
        has_quest = any(quest_re.search(" ".join(s["lines"])) for s in non_empty_signs)
        has_ancient = any(ancient_re.search(" ".join(s["lines"])) for s in non_empty_signs)
        distinct_texts = {"\n".join(s["lines"]) for s in non_empty_signs}
        if not has_quest:
            errors.append("Signs lack any quest/village/hamlet notice text")
        if not has_ancient:
            errors.append("Signs lack any raw/ancient/numeric marker text")
        if len(distinct_texts) < 2:
            errors.append("Expected >= 2 distinct sign contents")

    return {"passed": len(errors) == 0, "errors": errors, "signs": non_empty_signs}


def _in_box_2d(x, z, box):
    return box[0] <= x <= box[2] and box[1] <= z <= box[3]


def validate_inland_no_sea(reader, bounds=None, profile=None, y_min=50, y_max=256):
    """
    Ensure no surface/exposed sea water, waterlogged blocks, or aquatic blocks exist
    outside the well and 6 farm irrigation channels.
    Scans top-down per (x, z) column so buried underground cave aquifers beneath solid
    stone/dirt/grass do not trigger false positives, while surface water, waterlogged=true
    blocks, and submerged aquatic blocks (seagrass, kelp, bubble_column) ARE flagged.
    """
    prof = profile or TRIAL_R00_PROFILE
    scan_bounds = bounds or prof["bounds"]
    x1, z1, x2, z2 = scan_bounds
    wx, _, wz = prof["well"]
    allowed_zones = [(wx - 4, wz - 4, wx + 4, wz + 4)]
    for farm in prof["farms"]:
        fx1, _, fz1, fx2, _, fz2 = farm["field_box"]
        allowed_zones.append((fx1 - 1, fz1 - 1, fx2 + 1, fz2 + 1))

    skip_surface_cover = (PASSABLE_BLOCKS - AQUATIC_BLOCKS) | {"snow", "lily_pad"}

    rogue_water = []
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            if any(_in_box_2d(x, z, box) for box in allowed_zones):
                continue
            for y in range(y_max, y_min - 1, -1):
                st = reader.get_block_state(x, y, z)
                b = _normalize_block_name(st.get("Name", "minecraft:air"))
                props = st.get("Properties") or {}
                if str(props.get("waterlogged", "")).lower() == "true":
                    rogue_water.append((x, y, z, b + "[waterlogged=true]"))
                    break
                if b in AQUATIC_BLOCKS:
                    rogue_water.append((x, y, z, b))
                    break
                if b in skip_surface_cover or b.endswith("_leaves"):
                    continue
                # Hit solid non-aquatic terrain/structure block first -> column is dry land above ground
                break
            if len(rogue_water) >= 50:
                break
        if len(rogue_water) >= 50:
            break

    errors = []
    if len(rogue_water) > 0:
        errors.append(
            "Inland no-sea rule violated: found %d+ surface aquatic/water blocks outside well/irrigation (e.g. %s)"
            % (len(rogue_water), rogue_water[:5])
        )
    return {"passed": len(errors) == 0, "errors": errors, "rogue_water_sample": rogue_water[:10]}


def validate_trees_ridge_only(reader, bounds=None, ridge_z_max=None, profile=None):
    """
    Ensure trees (_leaves, and non-structural _log/_wood) exist ONLY on the back ridge (Z < ridge_z_max),
    and zero trees appear in village/plain (Z >= ridge_z_max). Scans up to Y=256.
    """
    prof = profile or TRIAL_R00_PROFILE
    scan_bounds = bounds or prof["bounds"]
    z_cutoff = ridge_z_max if ridge_z_max is not None else prof["ridge_z_max"]
    x1, z1, x2, z2 = scan_bounds
    house_boxes = [f["house_box"] for f in prof["farms"]]

    def in_any_house(x, y, z):
        for hx1, hy1, hz1, hx2, hy2, hz2 in house_boxes:
            if hx1 <= x <= hx2 and hy1 <= y <= hy2 and hz1 <= z <= hz2:
                return True
        return False

    violations = []
    for x in range(x1, x2 + 1):
        for z in range(max(z1, z_cutoff), z2 + 1):
            for y in range(58, 257):
                b = reader.get_block_name(x, y, z)
                if b.endswith("_leaves"):
                    violations.append((x, y, z, b))
                elif (b.endswith("_log") or b.endswith("_wood")) and not in_any_house(x, y, z):
                    violations.append((x, y, z, b))
                if len(violations) >= 50:
                    break
            if len(violations) >= 50:
                break
        if len(violations) >= 50:
            break

    errors = []
    if violations:
        errors.append(
            "Village/plain tree rule violated in Z >= %d: found %d+ tree blocks (e.g. %s)"
            % (z_cutoff, len(violations), violations[:5])
        )
    return {"passed": len(errors) == 0, "errors": errors, "violations_sample": violations[:10]}


def evaluate_verify_mcfunction(mcfunction_path, reader):
    """
    Evaluate verify.mcfunction block assertions directly against .mca blocks.
    Supports `execute unless block X Y Z <block>[props] run scoreboard players add <group> hamlet_check 1`.
    """
    path = Path(mcfunction_path)
    if not path.is_file():
        return {"passed": False, "errors": ["Missing verify.mcfunction: %s" % path], "total_checks": 0, "groups": {}}

    groups = {}
    mismatches = []
    total_checks = 0
    set_re = re.compile(r"^scoreboard\s+players\s+set\s+(\S+)\s+hamlet_check\s+0\s*$")
    chk_re = re.compile(
        r"^execute\s+unless\s+block\s+(-?\d+)\s+(-?\d+)\s+(-?\d+)\s+(\S+)\s+run\s+scoreboard\s+players\s+add\s+(\S+)\s+hamlet_check\s+1\s*$"
    )
    has_done_marker = False

    for line in path.read_text(encoding="utf-8").splitlines():
        s = line.strip()
        if not s or s.startswith("#"):
            continue
        if s == "say HAMLET_CHECK_DONE":
            has_done_marker = True
            continue
        ms = set_re.match(s)
        if ms:
            groups.setdefault(ms.group(1), 0)
            continue
        mc = chk_re.match(s)
        if mc:
            total_checks += 1
            bx, by, bz = int(mc.group(1)), int(mc.group(2)), int(mc.group(3))
            spec = mc.group(4)
            grp = mc.group(5)
            groups.setdefault(grp, 0)

            if "[" in spec:
                blk_name, props_str = spec.split("[", 1)
                props_str = props_str.rstrip("]")
                req_props = {}
                for kv in props_str.split(","):
                    if "=" in kv:
                        k, v = kv.split("=", 1)
                        req_props[k.strip()] = v.strip()
            else:
                blk_name = spec
                req_props = {}

            expected_name = _normalize_block_name(blk_name)
            actual_state = reader.get_block_state(bx, by, bz)
            actual_name = _normalize_block_name(actual_state.get("Name", "minecraft:air"))
            actual_props = actual_state.get("Properties", {})

            matched = (actual_name == expected_name)
            if matched and req_props:
                for pk, pv in req_props.items():
                    if str(actual_props.get(pk, "")) != pv:
                        matched = False
                        break

            if not matched:
                groups[grp] += 1
                if len(mismatches) < 20:
                    mismatches.append((grp, bx, by, bz, spec, actual_state))

    errors = []
    if not has_done_marker:
        errors.append("verify.mcfunction missing 'say HAMLET_CHECK_DONE'")
    if total_checks == 0:
        errors.append("verify.mcfunction contained 0 block checks")
    for grp, cnt in groups.items():
        if cnt > 0:
            errors.append("verify.mcfunction group '%s' had %d mismatches" % (grp, cnt))

    return {
        "passed": len(errors) == 0,
        "errors": errors,
        "total_checks": total_checks,
        "groups": groups,
        "mismatches": mismatches,
    }


def validate_scoreboard_hamlet(scoreboard_path):
    """Read <world>/data/scoreboard.dat and verify hamlet_check scores == 0."""
    path = Path(scoreboard_path)
    if not path.is_file():
        return {"passed": False, "errors": ["Missing scoreboard.dat: %s" % path]}
    nbt = read_nbt_file(path)
    data = nbt.get("data", nbt)
    scores = {}
    for entry in data.get("PlayerScores", []):
        if entry.get("Objective") == "hamlet_check":
            scores[entry.get("Name")] = entry.get("Score", entry.get("score", 0))
    errors = []
    for req_grp in ("farmhouses", "plots", "route", "ridge"):
        if req_grp not in scores:
            errors.append("scoreboard.dat missing hamlet_check group '%s'" % req_grp)
        elif scores[req_grp] != 0:
            errors.append("scoreboard.dat hamlet_check '%s' = %s (expected 0)" % (req_grp, scores[req_grp]))
    return {"passed": len(errors) == 0, "errors": errors, "scores": scores}


def validate_backups(backups_dir, level_name="world", require_revision_backup=False):
    """
    Validate at least one valid 3-dimension world backup:
      [level_name, f"{level_name}_nether", f"{level_name}_the_end"]
    Never touches visual-preview directories.
    """
    bdir = Path(backups_dir)
    if not bdir.is_dir():
        return {"passed": False, "errors": ["Missing backups directory: %s" % bdir], "valid_backups": []}

    dims = [level_name, "%s_nether" % level_name, "%s_the_end" % level_name]
    candidate_roots = []
    for item in sorted(bdir.iterdir()):
        if not item.is_dir():
            continue
        if item.name == "visual-preview":
            continue
        if (item / level_name).is_dir():
            candidate_roots.append(item)
        if (item / "before").is_dir() and (item / "before" / level_name).is_dir():
            candidate_roots.append(item / "before")

    valid_backups = []
    errors = []
    for root in candidate_roots:
        missing_dims = [d for d in dims if not (root / d).is_dir()]
        if missing_dims:
            errors.append("Backup '%s' missing dimensions: %s" % (root, missing_dims))
            continue
        if not (root / level_name / "level.dat").is_file():
            errors.append("Backup '%s/%s' missing level.dat" % (root, level_name))
            continue
        valid_backups.append(str(root))

    if not valid_backups:
        errors.append("No complete 3-dimension backup (%s) found in %s" % (", ".join(dims), bdir))
    if require_revision_backup:
        has_rev = any("revision" in b.lower() or "m4" in b.lower() or "phase2" in b.lower() for b in valid_backups)
        if not has_rev:
            errors.append("No post-first-pass revision backup found for Phase 2 expansion")

    return {"passed": len(errors) == 0 and len(valid_backups) > 0, "errors": errors, "valid_backups": valid_backups}
