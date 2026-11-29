# -*- coding: utf-8 -*-
"""
Opaque-box validators for F12 (Isolated v2 Server, MapProjection, SafeArrival,
Protocol-772 QA Logs & Visual Screenshots) and F13 server-port isolation.
"""

import json
import math
import socket
import struct
from pathlib import Path
from typing import Dict, List, Optional, Tuple

import numpy as np
from PIL import Image

from conftest_v2 import (
    CANVAS_DEPTH,
    CANVAS_WIDTH,
    FORBIDDEN_PORTS,
    FORBIDDEN_WORLD_NAMES,
    V2_GAME_PORT,
    V2_QA_PORT,
    file_sha256,
)
from validators.world_mca_v2 import NON_SOLID_SURFACE, PASSABLE_FEET, PASSABLE_HEAD, V2WorldReader

SAFE_ARRIVAL_HAZARDS = {
    "lava", "water", "fire", "soul_fire", "cactus", "magma_block",
    "campfire", "soul_campfire", "powder_snow", "sweet_berry_bush",
    "wither_rose", "pointed_dripstone", "nether_portal", "end_portal",
    "end_gateway", "bubble_column",
}


def _ok(details: Optional[dict] = None) -> dict:
    return {"passed": True, "errors": [], "details": details or {}}


def _fail(errors: List[str], details: Optional[dict] = None) -> dict:
    return {"passed": False, "errors": list(errors), "details": details or {}}


class MapProjectionV2:
    """Exact Python replica of com.isekai.rpg.trial.MapProjection."""

    def __init__(
        self,
        world: str = "world_three_continents_v2",
        source_width: int = CANVAS_WIDTH,
        source_depth: int = CANVAS_DEPTH,
        blocks_per_pixel: float = 1.0,
        min_x: int = 0,
        min_z: int = 0,
    ):
        if not world or not world.strip():
            raise ValueError("world is blank")
        if source_width < 1 or source_depth < 1:
            raise ValueError("invalid source dimensions")
        if not math.isfinite(blocks_per_pixel) or blocks_per_pixel <= 0:
            raise ValueError("invalid blocksPerPixel")
        self.world = world
        self.source_width = source_width
        self.source_depth = source_depth
        self.blocks_per_pixel = blocks_per_pixel
        self.min_x = min_x
        self.min_z = min_z

    def rect(self, display_width: int = 384, display_height: int = 256) -> Tuple[int, int, int, int]:
        scale = min(display_width / self.source_width, display_height / self.source_depth)
        width = max(1, round(self.source_width * scale))
        height = max(1, round(self.source_depth * scale))
        left = (display_width - width) // 2
        top = (display_height - height) // 2
        return (left, top, width, height)

    def destination(
        self, px: float, pz: float, rect: Tuple[int, int, int, int]
    ) -> Optional[Tuple[int, int]]:
        left, top, width, height = rect
        image_x = px - left
        image_z = pz - top
        if image_x < 0 or image_z < 0 or image_x >= width or image_z >= height:
            return None
        dest_x = self.min_x + math.floor(image_x * self.source_width * self.blocks_per_pixel / width)
        dest_z = self.min_z + math.floor(image_z * self.source_depth * self.blocks_per_pixel / height)
        return (int(dest_x), int(dest_z))

    def inverse_pixel(self, world_x: float, world_z: float, rect: Tuple[int, int, int, int]) -> Tuple[float, float]:
        left, top, width, height = rect
        px = left + (world_x - self.min_x + 0.5) * width / (self.source_width * self.blocks_per_pixel)
        pz = top + (world_z - self.min_z + 0.5) * height / (self.source_depth * self.blocks_per_pixel)
        return (px, pz)


def check_safe_arrival_in_mca(
    v2_reader: V2WorldReader, x: int, z: int
) -> Tuple[bool, Optional[int], str]:
    """Replicate SafeArrival.surface() on exported .mca column."""
    surf_y, support_blk, top_w = v2_reader.get_column_surface_and_water(x, z)
    if surf_y is None:
        return False, None, "missing_chunk"
    if top_w is not None and top_w >= surf_y:
        return False, surf_y, f"submerged_under_water(top_w={top_w}, surf={surf_y})"
    if support_blk in SAFE_ARRIVAL_HAZARDS or support_blk in NON_SOLID_SURFACE or support_blk.endswith("_leaves"):
        return False, surf_y, f"hazard_or_nonsolid_support({support_blk})"
    feet = v2_reader.get_block_name(x, surf_y + 1, z)
    head = v2_reader.get_block_name(x, surf_y + 2, z)
    if feet in SAFE_ARRIVAL_HAZARDS or head in SAFE_ARRIVAL_HAZARDS:
        return False, surf_y, f"hazard_headroom({feet}/{head})"
    if feet not in PASSABLE_FEET or head not in PASSABLE_HEAD:
        return False, surf_y, f"blocked_headroom({feet}/{head})"
    return True, surf_y + 1, "ok"


def _parse_properties(path: Path) -> Dict[str, str]:
    props: Dict[str, str] = {}
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        s = line.strip()
        if not s or s.startswith("#") or "=" not in s:
            continue
        k, v = s.split("=", 1)
        props[k.strip()] = v.strip()
    return props


def check_f12_server_config_and_assets(
    v2_server_dir: Path, v2_maps_dir: Path
) -> dict:
    errors: List[str] = []
    props_path = v2_server_dir / "server.properties"
    if not props_path.is_file():
        return _fail([f"Missing v2 server.properties: {props_path}"])
    props = _parse_properties(props_path)

    port_str = props.get("server-port", "")
    if not port_str.isdigit() or int(port_str) != V2_GAME_PORT:
        errors.append(f"v2 server-port '{port_str}' != {V2_GAME_PORT}")
    if port_str.isdigit() and int(port_str) in FORBIDDEN_PORTS:
        errors.append(f"v2 server-port {port_str} collides with forbidden port set {sorted(FORBIDDEN_PORTS)}")

    level_name = props.get("level-name", "")
    if level_name != "world_three_continents_v2" or level_name in FORBIDDEN_WORLD_NAMES:
        errors.append(f"v2 level-name '{level_name}' != 'world_three_continents_v2'")

    if props.get("server-ip", "") not in ("127.0.0.1", ""):
        errors.append(f"Unexpected server-ip '{props.get('server-ip')}'")

    plug_dir = v2_server_dir / "plugins"
    jar_path = plug_dir / "IsekaiRpg-0.1.0.jar"
    if not jar_path.is_file() or jar_path.stat().st_size == 0:
        errors.append(f"Missing or empty plugin JAR: {jar_path}")

    cfg_path = plug_dir / "IsekaiRpg" / "config.yml"
    if not cfg_path.is_file():
        errors.append(f"Missing IsekaiRpg config.yml: {cfg_path}")
    else:
        cfg_txt = cfg_path.read_text(encoding="utf-8", errors="replace")
        for req in ("enabled: true", "continents-v2-map.png", "v2-locations.json", "world_three_continents_v2"):
            if req not in cfg_txt:
                errors.append(f"IsekaiRpg config.yml missing '{req}'")

    # Byte-for-byte SHA-256 parity of deployed map image & projection JSON
    for asset in ("continents-v2-map.png", "v2-locations.json"):
        src = v2_maps_dir / asset
        dst = plug_dir / "IsekaiRpg" / asset
        if not src.is_file():
            errors.append(f"Missing source asset {src}")
        elif not dst.is_file():
            errors.append(f"Missing deployed plugin asset {dst}")
        elif file_sha256(src) != file_sha256(dst):
            errors.append(f"Deployed {asset} SHA-256 differs from maps/v2/{asset}")

    # Also verify deployed JSON world matches level-name
    dep_json = plug_dir / "IsekaiRpg" / "v2-locations.json"
    if dep_json.is_file():
        try:
            jdoc = json.loads(dep_json.read_text(encoding="utf-8"))
            if jdoc.get("world") != level_name:
                errors.append(f"Deployed v2-locations.json world '{jdoc.get('world')}' != level-name '{level_name}'")
        except Exception as exc:
            errors.append(f"Invalid deployed v2-locations.json: {exc}")

    return _fail(errors) if errors else _ok()


def check_f12_map_projection_contract(locations_doc: dict) -> dict:
    proj = MapProjectionV2(
        world=locations_doc.get("world", "world_three_continents_v2"),
        source_width=int(locations_doc.get("width", CANVAS_WIDTH)),
        source_depth=int(locations_doc.get("depth", CANVAS_DEPTH)),
        blocks_per_pixel=float(locations_doc.get("pixels_to_blocks", 1)),
    )
    rect = proj.rect(384, 256)
    errors: List[str] = []
    if rect != (12, 0, 360, 256):
        errors.append(f"MapProjection.rect(384, 256) == {rect} != (12, 0, 360, 256)")

    # Letterbox boundary tests
    for mx, mz in ((11.9, 100.0), (372.0, 100.0), (-1.0, 50.0), (100.0, 256.0)):
        if proj.destination(mx, mz, rect) is not None:
            errors.append(f"Letterbox margin ({mx}, {mz}) should return None")

    c0 = proj.destination(12.0, 0.0, rect)
    c1 = proj.destination(371.99, 255.99, rect)
    if c0 != (0, 0):
        errors.append(f"Top-left image corner (12.0, 0.0) mapped to {c0} != (0, 0)")
    if c1 is None or not (1795 <= c1[0] <= 1799 and 1275 <= c1[1] <= 1279):
        errors.append(f"Bottom-right image corner (371.99, 255.99) mapped to {c1}")

    # Round-trip test across representative teleport sites
    tp_locs = [l for l in locations_doc.get("locations", []) if l.get("teleport") is True]
    for loc in tp_locs[:20]:
        wx, wz = int(loc["x"]), int(loc["z"])
        px, pz = proj.inverse_pixel(wx, wz, rect)
        dest = proj.destination(px, pz, rect)
        if dest is None:
            errors.append(f"Site {loc['id']} ({wx},{wz}) inverse pixel ({px:.2f},{pz:.2f}) returned None")
            continue
        if abs(dest[0] - wx) > 5 or abs(dest[1] - wz) > 5:
            errors.append(f"Site {loc['id']} round-trip ({wx},{wz}) -> {dest} error > 5 blocks")

    return _fail(errors) if errors else _ok({"rect": rect})


def check_f12_qa_logs(qa_dir: Path) -> dict:
    import re
    if not qa_dir.is_dir():
        return _fail([f"Missing QA directory: {qa_dir}"])
    errors: List[str] = []
    json_files = list(qa_dir.rglob("*.json"))
    log_files = list(qa_dir.rglob("*.log"))
    if not json_files and not log_files:
        return _fail([f"No QA .json or .log files found under {qa_dir}"])

    log_texts = [(p.name, p.read_text(encoding="utf-8", errors="replace")) for p in log_files]
    raw_json_texts = [(p.name, p.read_text(encoding="utf-8", errors="replace")) for p in json_files]
    combined_text = "\n".join(t for _, t in log_texts + raw_json_texts)
    low = combined_text.lower()

    if "772" not in combined_text and "1.21.8" not in combined_text:
        errors.append("QA logs missing Paper 1.21.8 / protocol 772 evidence")
    if "25650" not in combined_text and "25568" not in combined_text:
        errors.append("QA logs missing isolated v2 port (25650 / 25568) evidence")
    if "installmap" not in low:
        errors.append("QA logs missing /rpgdev installmap verification")

    # Reject explicit failure markers on log lines or JSON string values
    fail_tok_re = re.compile(
        r"\b(?:failed|failures?|not\s+rejected|exceptions?|traceback|fatal|errors?|timed\s*out)\b"
        r"|\b0\s*/\s*[1-9]\d*\s*passed\b",
        re.I,
    )
    safe_zero_re = re.compile(
        r"\b(?:0\s+(?:errors?|failures?|failed|exceptions?)|(?:errors?|failures?|failed|exceptions?)\s*[:=]\s*0)\b",
        re.I,
    )

    def _has_hostile_failure(line_str: str) -> Optional[str]:
        cleaned = safe_zero_re.sub("", line_str)
        m = fail_tok_re.search(cleaned)
        if m:
            return m.group(0)
        return None

    for fname, ltxt in log_texts:
        for ln in ltxt.splitlines():
            bad = _has_hostile_failure(ln)
            if bad:
                errors.append(f"QA log {fname} reports failure token '{bad}': {ln.strip()[:90]}")
                break

    merged_json = {}
    for jf in json_files:
        try:
            data = json.loads(jf.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                merged_json[jf.name] = data
        except Exception as exc:
            errors.append(f"Invalid QA JSON {jf.name}: {exc}")

    # Check structured pass flags and hostile strings inside JSON
    def _scan_json_strings(obj, fname: str) -> None:
        if isinstance(obj, dict):
            for k, v in obj.items():
                if k in ("errors", "failures") and isinstance(v, list) and len(v) > 0:
                    errors.append(f"QA JSON {fname} reports non-empty '{k}': {v[:2]}")
                elif k in ("error_count", "failures", "failed") and isinstance(v, (int, float)) and v > 0:
                    errors.append(f"QA JSON {fname} reports {k}={v}")
                else:
                    _scan_json_strings(v, fname)
        elif isinstance(obj, list):
            for item in obj:
                _scan_json_strings(item, fname)
        elif isinstance(obj, str):
            bad = _has_hostile_failure(obj)
            if bad:
                errors.append(f"QA JSON {fname} contains failure string '{bad}': {obj[:90]}")

    for fname, obj in merged_json.items():
        if obj.get("passed") is False or obj.get("ok") is False:
            errors.append(f"QA JSON {fname} reports passed/ok=False")
        for k in ("ocean_rejected", "non_op_rejected", "ashveil_teleported", "caelum_teleported", "solaris_teleported"):
            if k in obj and obj[k] is not True:
                errors.append(f"QA JSON {fname} field '{k}' != True")
        _scan_json_strings(obj, fname)

    # Check 3 continents + ocean rejection + non-op rejection on non-failing lines/values
    clean_lines = [
        ln for ln in combined_text.splitlines()
        if not _has_hostile_failure(ln)
    ]
    clean_str = (json.dumps(merged_json, ensure_ascii=False) + "\n" + "\n".join(clean_lines)).lower()
    for term, msg in (
        ("solaris", "QA logs missing Solaris map-click landing verification"),
        ("caelum", "QA logs missing Caelum map-click landing verification"),
        ("ashveil", "QA logs missing Ashveil map-click landing verification"),
        ("바다 또는 위험한 지면", "QA logs missing ocean click rejection ('바다 또는 위험한 지면')"),
        ("개발 권한이 필요합니다", "QA logs missing non-op click rejection ('개발 권한이 필요합니다')"),
    ):
        if (
            term not in clean_str
            and not (term == "solaris" and "솔라리스" in clean_str)
            and not (term == "caelum" and "카엘룸" in clean_str)
            and not (term == "ashveil" and "애쉬벨" in clean_str)
        ):
            errors.append(msg)

    return _fail(errors) if errors else _ok({"json_count": len(json_files), "log_count": len(log_files)})


def check_f12_qa_screenshots(qa_dir: Path, min_count: int = 5) -> dict:
    if not qa_dir.is_dir():
        return _fail([f"Missing QA directory: {qa_dir}"])
    pngs = sorted(p for p in qa_dir.rglob("*.png") if p.is_file())
    if len(pngs) < min_count:
        return _fail([f"Visual screenshots count {len(pngs)} < {min_count} in {qa_dir}"])

    errors: List[str] = []
    valid = 0
    for p in pngs:
        try:
            im = Image.open(p).convert("RGB")
            if im.size[0] < 800 or im.size[1] < 600:
                errors.append(f"Screenshot {p.name} too small: {im.size}")
                continue
            std = float(np.std(np.asarray(im, dtype=np.float32)))
            if std <= 10.0:
                errors.append(f"Screenshot {p.name} is blank/monochrome (std={std:.2f})")
                continue
            valid += 1
        except Exception as exc:
            errors.append(f"Corrupt screenshot {p.name}: {exc}")

    if valid < min_count:
        errors.append(f"Valid non-blank screenshots {valid} < {min_count}")
    return _fail(errors, {"valid_screenshots": valid}) if errors else _ok({"valid_screenshots": valid})


# ---------------------------------------------------------------------------
# Minecraft Protocol 772 Status Ping (Real TCP Socket)
# ---------------------------------------------------------------------------

def _encode_varint(val: int) -> bytes:
    out = bytearray()
    v = val & 0xFFFFFFFF
    while True:
        b = v & 0x7F
        v >>= 7
        if v:
            out.append(b | 0x80)
        else:
            out.append(b)
            break
    return bytes(out)


def _read_varint_sock(sock: socket.socket) -> int:
    num = 0
    for i in range(5):
        b = sock.recv(1)
        if not b:
            raise EOFError("Socket closed while reading varint")
        val = b[0]
        num |= (val & 0x7F) << (7 * i)
        if not (val & 0x80):
            return num
    raise ValueError("Varint too long")


def _recv_exact(sock: socket.socket, n: int) -> bytes:
    buf = bytearray()
    while len(buf) < n:
        chunk = sock.recv(n - len(buf))
        if not chunk:
            raise EOFError("Unexpected EOF from server")
        buf.extend(chunk)
    return bytes(buf)


def ping_mc_protocol_772(host: str, port: int, timeout: float = 3.0) -> dict:
    """Perform a genuine Minecraft Java protocol-772 Status handshake & JSON response parse."""
    try:
        with socket.create_connection((host, port), timeout=timeout) as sock:
            sock.settimeout(timeout)
            host_b = host.encode("utf-8")
            handshake_payload = (
                b"\x00"
                + _encode_varint(772)
                + _encode_varint(len(host_b))
                + host_b
                + struct.pack(">H", port)
                + _encode_varint(1)
            )
            sock.sendall(_encode_varint(len(handshake_payload)) + handshake_payload)
            # Status request packet (0x00)
            sock.sendall(b"\x01\x00")

            pkt_len = _read_varint_sock(sock)
            pkt_data = _recv_exact(sock, pkt_len)
            # Parse packet_id (0x00) + varint string length + json string
            idx = 0
            # read varint packet id
            while pkt_data[idx] & 0x80:
                idx += 1
            idx += 1
            str_len = 0
            shift = 0
            while True:
                b = pkt_data[idx]
                idx += 1
                str_len |= (b & 0x7F) << shift
                if not (b & 0x80):
                    break
                shift += 7
            status_json = json.loads(pkt_data[idx : idx + str_len].decode("utf-8"))

        ver = status_json.get("version", {})
        if ver.get("protocol") != 772 or "1.21.8" not in str(ver.get("name", "")):
            return _fail([f"Unexpected server version response: {ver}"], status_json)
        return _ok(status_json)
    except Exception as exc:
        return _fail([f"Protocol-772 status ping to {host}:{port} failed: {exc}"])
