"""Stage 1 + Stage 2 End-to-End Verification Harness for Milestone M1.
Runs isolated Paper 1.21.8 (v1-qa-staging:25651), Python TCP latency/jitter proxy (25652 -> 25651),
dual Fabric 1.21.8 KnotClient instances (V1QaAlpha, V1QaBravo), and Protocol 772 adversarial probes.
Never touches 25566 (PID 41596), 25568, PID 51740, PID 39308, or %APPDATA%/.minecraft/mods.
"""
import ctypes
import ctypes.wintypes
import hashlib
import io
import json
import math
import os
import shutil
import socket
import struct
import subprocess
import sys
import threading
import time
import urllib.request
import uuid
from pathlib import Path
from typing import Dict, List, Optional, Tuple

import numpy as np
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parent))
from net_proxy import TcpDelayProxy  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]
PLUGIN_JAR = REPO_ROOT / "plugin" / "build" / "libs" / "IsekaiRpg-0.1.0.jar"
MOD_JAR = REPO_ROOT / "client-mod" / "build" / "libs" / "isekai-combat-client-0.1.0.jar"
QA_SERVER_DIR = Path(r"C:\마인크래프트 로컬\v1-qa-staging")
QA_CLIENT_1 = Path(r"C:\마인크래프트 로컬\v1-client-qa-1")
QA_CLIENT_2 = Path(r"C:\마인크래프트 로컬\v1-client-qa-2")
FABRIC_CACHE = Path(r"C:\마인크래프트 로컬\v1-client-qa-cache")
OUT_DIR = Path(__file__).resolve().parent / "screenshots"
REPORT_PATH = Path(__file__).resolve().parent / "stage2_report.json"

MC_ROOT = Path(os.environ["APPDATA"]) / ".minecraft"
MC_NATIVES_SRC = MC_ROOT / "bin" / "85749ddd9def8db6eb9314e991f60be987676670"
JAVA_EXE = Path.home() / (
    "AppData/Local/Packages/Microsoft.4297127D64EC6_8wekyb3d8bbwe"
    "/LocalCache/Local/runtime/java-runtime-delta/windows-x64/java-runtime-delta/bin/java.exe"
)

FABRIC_LOADER_VER = "0.20.1"
FABRIC_API_VER = "0.136.1+1.21.8"
MC_VER = "1.21.8"
PROTOCOL_772 = 772
COMBAT_CHANNEL = "isekai:combat_v1"

# Exact Play packet IDs verified from paper-1.21.8.jar GameProtocols
PLAY_S2C_CUSTOM_PAYLOAD = 0x18
PLAY_S2C_KEEP_ALIVE = 0x26
PLAY_C2S_CUSTOM_PAYLOAD = 0x15
PLAY_C2S_KEEP_ALIVE = 0x1B

user32 = ctypes.windll.user32
gdi32 = ctypes.windll.gdi32
VK_F2 = 0x71
VK_F5 = 0x74
VK_F6 = 0x75
VK_F7 = 0x76
VK_F8 = 0x77
VK_F9 = 0x78
VK_F10 = 0x79
WM_KEYDOWN = 0x0100
WM_KEYUP = 0x0101
WM_CHAR = 0x0102
WM_CLOSE = 0x0010
WM_RBUTTONDOWN = 0x0204
WM_RBUTTONUP = 0x0205


def offline_uuid(name: str) -> uuid.UUID:
    return uuid.UUID(bytes=hashlib.md5(("OfflinePlayer:" + name).encode("utf-8")).digest(), version=3)


def encode_varint(v: int) -> bytes:
    out = bytearray()
    v &= 0xFFFFFFFF
    while True:
        b = v & 0x7F
        v >>= 7
        if v:
            out.append(b | 0x80)
        else:
            out.append(b)
            break
    return bytes(out)


def decode_varint(stream: io.BytesIO) -> int:
    num = 0
    for i in range(5):
        r = stream.read(1)
        if not r:
            raise EOFError("EOF varint")
        val = r[0]
        num |= (val & 0x7F) << (7 * i)
        if not (val & 0x80):
            return num
    raise ValueError("VarInt > 5 bytes")


def encode_mc_str(s: str) -> bytes:
    b = s.encode("utf-8")
    return encode_varint(len(b)) + b


def decode_mc_str(stream: io.BytesIO) -> str:
    n = decode_varint(stream)
    return stream.read(n).decode("utf-8", errors="replace")


def pack_mc(pid: int, payload: bytes = b"") -> bytes:
    body = encode_varint(pid) + payload
    return encode_varint(len(body)) + body


def _recv_exact(sock: socket.socket, n: int) -> bytes:
    buf = bytearray()
    while len(buf) < n:
        c = sock.recv(n - len(buf))
        if not c:
            raise EOFError("socket closed")
        buf.extend(c)
    return bytes(buf)


def _read_varint_sock(sock: socket.socket) -> int:
    num = 0
    for i in range(5):
        b = sock.recv(1)
        if not b:
            raise EOFError("socket closed varint")
        v = b[0]
        num |= (v & 0x7F) << (7 * i)
        if not (v & 0x80):
            return num
    raise ValueError("VarInt > 5 bytes")


def recv_mc(sock: socket.socket) -> Tuple[int, bytes]:
    ln = _read_varint_sock(sock)
    raw = _recv_exact(sock, ln)
    bio = io.BytesIO(raw)
    pid = decode_varint(bio)
    return pid, bio.read()


def pack_utf8_be(s: str) -> bytes:
    b = s.encode("utf-8")
    return struct.pack(">H", len(b)) + b


def unpack_utf8_be(bio: io.BytesIO) -> str:
    n = struct.unpack(">H", bio.read(2))[0]
    return bio.read(n).decode("utf-8", errors="replace")


class PaperProcess:
    def __init__(self, server_dir: Path, log_name: str):
        self.server_dir = server_dir
        self.log_path = server_dir / "logs" / log_name
        self.log_path.parent.mkdir(parents=True, exist_ok=True)
        self.command = [
            str(JAVA_EXE),
            "-Xms512M",
            "-Xmx3G",
            "-jar",
            "paper-1.21.8-60.jar",
            "--nogui",
        ]

    def __enter__(self):
        self.log = self.log_path.open("wb")
        self.process = subprocess.Popen(
            self.command,
            cwd=str(self.server_dir),
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
        )

        def capture():
            for line in iter(self.process.stdout.readline, b""):
                self.log.write(line)
                self.log.flush()

        self.thread = threading.Thread(target=capture, daemon=True)
        self.thread.start()
        return self

    def __exit__(self, *_):
        if self.process.poll() is None:
            try:
                self.send("stop")
            except OSError:
                pass
        try:
            self.process.wait(timeout=90)
        finally:
            self.thread.join(timeout=3)
            self.log.close()

    def send(self, command: str) -> None:
        self.process.stdin.write((command + "\n").encode("utf-8"))
        self.process.stdin.flush()

    def wait(self, marker: bytes, timeout: int = 120) -> None:
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if self.log_path.exists() and marker in self.log_path.read_bytes():
                return
            code = self.process.poll()
            if code is not None:
                raise RuntimeError(f"Paper exited with code {code}. See {self.log_path}")
            time.sleep(0.25)
        raise RuntimeError(f"Missing server marker {marker!r}. See {self.log_path}")

    def log_text(self) -> str:
        return self.log_path.read_text(encoding="utf-8", errors="replace")


def ensure_fabric_assets() -> Tuple[dict, Path]:
    FABRIC_CACHE.mkdir(parents=True, exist_ok=True)
    profile_path = FABRIC_CACHE / "fabric-profile.json"
    if not profile_path.exists():
        url = f"https://meta.fabricmc.net/v2/versions/loader/{MC_VER}/{FABRIC_LOADER_VER}/profile/json"
        profile_path.write_bytes(urllib.request.urlopen(url).read())
    fabric_meta = json.loads(profile_path.read_text(encoding="utf-8"))

    for lib in fabric_meta["libraries"]:
        parts = lib["name"].split(":")
        g, a, v = parts[0].replace(".", "/"), parts[1], parts[2]
        rel = f"{g}/{a}/{v}/{a}-{v}.jar"
        local_mc = MC_ROOT / "libraries" / rel
        cached = FABRIC_CACHE / "libs" / rel
        if not local_mc.exists() and not cached.exists():
            cached.parent.mkdir(parents=True, exist_ok=True)
            base_url = lib.get("url", "https://maven.fabricmc.net/").rstrip("/")
            urllib.request.urlretrieve(f"{base_url}/{rel}", cached)

    fapi_jar = FABRIC_CACHE / f"fabric-api-{FABRIC_API_VER}.jar"
    if not fapi_jar.exists():
        url = f"https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/{FABRIC_API_VER}/fabric-api-{FABRIC_API_VER}.jar"
        urllib.request.urlretrieve(url, fapi_jar)

    return fabric_meta, fapi_jar


def stage_fabric_client(client_dir: Path, fapi_jar: Path) -> None:
    client_dir.mkdir(parents=True, exist_ok=True)
    nat_dst = client_dir / "natives"
    nat_dst.mkdir(parents=True, exist_ok=True)
    for dll in MC_NATIVES_SRC.glob("*.dll"):
        shutil.copy2(dll, nat_dst / dll.name)

    mods_dir = client_dir / "mods"
    mods_dir.mkdir(parents=True, exist_ok=True)
    for old_jar in mods_dir.glob("*.jar"):
        old_jar.unlink()
    shutil.copy2(fapi_jar, mods_dir / fapi_jar.name)
    shutil.copy2(MOD_JAR, mods_dir / MOD_JAR.name)

    logs_dir = client_dir / "logs"
    logs_dir.mkdir(parents=True, exist_ok=True)
    stage2_log = logs_dir / "client-stage2.jsonl"
    if stage2_log.exists():
        stage2_log.unlink()

    shots_dir = client_dir / "screenshots"
    shots_dir.mkdir(parents=True, exist_ok=True)
    for old_png in shots_dir.glob("*.png"):
        old_png.unlink()

    opts = "\n".join([
        "version:4440",
        "fov:0.0",
        "graphicsMode:1",
        "guiScale:2",
        "maxFps:60",
        "renderDistance:8",
        "simulationDistance:6",
        "lang:en_us",
        "pauseOnLostFocus:false",
        "skipMultiplayerWarning:true",
        "joinedFirstServer:true",
        "onboardAccessibility:false",
        "telemetryOptInExtra:false",
        "startedCleanly:true",
        "tutorialStep:none",
        "key_key.screenshot:key.keyboard.f2",
        "key_key.use:key.keyboard.u",
        "",
    ])
    (client_dir / "options.txt").write_text(opts, encoding="utf-8")


def build_fabric_client_cmd(client_dir: Path, fabric_meta: dict, username: str, server_addr: str) -> List[str]:
    ver_dir = MC_ROOT / "versions" / MC_VER
    vanilla_meta = json.loads((ver_dir / f"{MC_VER}.json").read_text(encoding="utf-8"))
    cp = []
    seen_ga = set()
    for lib in fabric_meta["libraries"]:
        parts = lib["name"].split(":")
        g, a, v = parts[0].replace(".", "/"), parts[1], parts[2]
        seen_ga.add(f"{parts[0]}:{parts[1]}")
        rel = f"{g}/{a}/{v}/{a}-{v}.jar"
        local_mc = MC_ROOT / "libraries" / rel
        cached = FABRIC_CACHE / "libs" / rel
        cp.append(str(local_mc if local_mc.exists() else cached))

    for lib in vanilla_meta["libraries"]:
        rules = lib.get("rules", [])
        if rules and not any(
            r["action"] == "allow"
            and r.get("os", {}).get("name") == "windows"
            and r.get("os", {}).get("arch") in (None, "x86_64")
            for r in rules
        ):
            continue
        if lib["name"].endswith(("natives-windows-arm64", "natives-windows-x86")):
            continue
        vparts = lib["name"].split(":")
        if len(vparts) >= 2 and f"{vparts[0]}:{vparts[1]}" in seen_ga:
            continue
        art = lib.get("downloads", {}).get("artifact")
        if art:
            cp.append(str(MC_ROOT / "libraries" / art["path"]))
    cp.append(str(ver_dir / f"{MC_VER}.jar"))

    return [
        str(JAVA_EXE),
        "-Xms512M",
        "-Xmx1536M",
        "-DFabricMcEmu= net.minecraft.client.main.Main ",
        "-Dminecraft.api.session.host=http://127.0.0.1:1",
        "-Dminecraft.api.services.host=http://127.0.0.1:1",
        f"-Djava.library.path={client_dir / 'natives'}",
        f"-Dorg.lwjgl.system.SharedLibraryExtractPath={client_dir / 'natives'}",
        "-cp",
        os.pathsep.join(cp),
        fabric_meta["mainClass"],
        "--username",
        username,
        "--version",
        fabric_meta["id"],
        "--gameDir",
        str(client_dir),
        "--assetsDir",
        str(MC_ROOT / "assets"),
        "--assetIndex",
        vanilla_meta["assetIndex"]["id"],
        "--uuid",
        offline_uuid(username).hex,
        "--accessToken",
        "0",
        "--userType",
        "legacy",
        "--versionType",
        "release",
        "--quickPlayMultiplayer",
        server_addr,
        "--width",
        "1152",
        "--height",
        "720",
    ]


def find_hwnd_for_pid(pid: int) -> int:
    result = []
    EnumWindowsProc = ctypes.WINFUNCTYPE(ctypes.c_bool, ctypes.wintypes.HWND, ctypes.wintypes.LPARAM)

    def callback(hwnd, _):
        if not user32.IsWindowVisible(hwnd):
            return True
        proc_id = ctypes.wintypes.DWORD()
        user32.GetWindowThreadProcessId(hwnd, ctypes.byref(proc_id))
        if proc_id.value == pid:
            rect = ctypes.wintypes.RECT()
            user32.GetWindowRect(hwnd, ctypes.byref(rect))
            if (rect.right - rect.left) >= 400 and (rect.bottom - rect.top) >= 300:
                result.append(hwnd)
                return False
        return True

    user32.EnumWindows(EnumWindowsProc(callback), 0)
    return result[0] if result else 0


def post_key(hwnd: int, vk: int, scancode: int, hold_sec: float = 0.14) -> None:
    lparam_down = 1 | (scancode << 16)
    lparam_up = 1 | (scancode << 16) | (1 << 30) | (1 << 31)
    user32.PostMessageW(hwnd, WM_KEYDOWN, vk, lparam_down)
    time.sleep(hold_sec)
    user32.PostMessageW(hwnd, WM_KEYUP, vk, lparam_up)


def count_jsonl_event(path: Path, event_name: str) -> int:
    return sum(1 for e in read_jsonl(path) if e.get("event") == event_name)


def fire_and_confirm_event(
    hwnd: int,
    vk: int,
    scancode: int,
    log_path: Path,
    event_name: str,
    confirm_timeout_sec: float = 0.50,
    max_retries: int = 4,
) -> float:
    lparam_down = 1 | (scancode << 16)
    lparam_up = 1 | (scancode << 16) | (1 << 30) | (1 << 31)
    baseline = count_jsonl_event(log_path, event_name)
    for _attempt in range(1, max_retries + 1):
        user32.PostMessageW(hwnd, WM_KEYDOWN, vk, lparam_down)
        deadline = time.monotonic() + confirm_timeout_sec
        confirmed_at = None
        while time.monotonic() < deadline:
            if count_jsonl_event(log_path, event_name) > baseline:
                confirmed_at = time.monotonic()
                break
            time.sleep(0.02)
        user32.PostMessageW(hwnd, WM_KEYUP, vk, lparam_up)
        if confirmed_at is not None:
            time.sleep(0.06)
            return confirmed_at
        time.sleep(0.15)
    raise RuntimeError(
        f"Key vk={hex(vk)} failed to emit '{event_name}' in {log_path} after {max_retries} attempts (baseline={baseline})"
    )


def fire_and_confirm_swing(hwnd: int, client_log_path: Path, confirm_timeout_sec: float = 0.50, max_retries: int = 4) -> float:
    return fire_and_confirm_event(hwnd, VK_F9, 0x43, client_log_path, "input_sent", confirm_timeout_sec, max_retries)


def send_chat_command(hwnd: int, cmd: str) -> None:
    post_key(hwnd, 0x54, 0x14)  # T opens chat
    time.sleep(0.25)
    for ch in cmd:
        user32.PostMessageW(hwnd, WM_CHAR, ord(ch), 0)
        time.sleep(0.015)
    time.sleep(0.15)
    post_key(hwnd, 0x0D, 0x1C)  # Enter submits
    time.sleep(0.35)


def capture_window_printwindow(hwnd: int, dest: Path) -> bool:
    rect = ctypes.wintypes.RECT()
    user32.GetClientRect(hwnd, ctypes.byref(rect))
    w, h = rect.right - rect.left, rect.bottom - rect.top
    if w < 800 or h < 600:
        return False

    class BITMAPINFOHEADER(ctypes.Structure):
        _fields_ = [
            ("biSize", ctypes.c_uint32),
            ("biWidth", ctypes.c_int32),
            ("biHeight", ctypes.c_int32),
            ("biPlanes", ctypes.c_uint16),
            ("biBitCount", ctypes.c_uint16),
            ("biCompression", ctypes.c_uint32),
            ("biSizeImage", ctypes.c_uint32),
            ("biXPelsPerMeter", ctypes.c_int32),
            ("biYPelsPerMeter", ctypes.c_int32),
            ("biClrUsed", ctypes.c_uint32),
            ("biClrImportant", ctypes.c_uint32),
        ]

    hdc_win = user32.GetDC(hwnd)
    hdc_mem = gdi32.CreateCompatibleDC(hdc_win)
    hbmp = gdi32.CreateCompatibleBitmap(hdc_win, w, h)
    old_obj = gdi32.SelectObject(hdc_mem, hbmp)
    ok = user32.PrintWindow(hwnd, hdc_mem, 2)
    if not ok:
        ok = gdi32.BitBlt(hdc_mem, 0, 0, w, h, hdc_win, 0, 0, 0x00CC0020)
    bmi = BITMAPINFOHEADER()
    bmi.biSize = ctypes.sizeof(BITMAPINFOHEADER)
    bmi.biWidth = w
    bmi.biHeight = -h
    bmi.biPlanes = 1
    bmi.biBitCount = 32
    bmi.biCompression = 0
    buf = ctypes.create_string_buffer(w * h * 4)
    gdi32.GetDIBits(hdc_mem, hbmp, 0, h, buf, ctypes.byref(bmi), 0)
    gdi32.SelectObject(hdc_mem, old_obj)
    gdi32.DeleteObject(hbmp)
    gdi32.DeleteDC(hdc_mem)
    user32.ReleaseDC(hwnd, hdc_win)

    im = Image.frombuffer("RGBA", (w, h), buf.raw, "raw", "BGRA", 0, 1).convert("RGB")
    if float(np.std(np.asarray(im, dtype=np.float32))) <= 10.0:
        return False
    im.save(dest, "PNG")
    return True


def trigger_f2_screenshot(hwnd: int, shots_dir: Path, seen: set, dest: Path) -> bool:
    post_key(hwnd, VK_F2, 0x3C, hold_sec=0.05)
    deadline = time.monotonic() + 2.5
    while time.monotonic() < deadline:
        new_files = sorted(p for p in shots_dir.glob("*.png") if p.name not in seen)
        if new_files:
            time.sleep(0.35)
            src = new_files[-1]
            seen.add(src.name)
            im = Image.open(src).convert("RGB")
            if im.size[0] >= 800 and float(np.std(np.asarray(im, dtype=np.float32))) > 10.0:
                shutil.copy2(src, dest)
                return True
        time.sleep(0.15)
    return capture_window_printwindow(hwnd, dest)


def read_jsonl(path: Path) -> List[dict]:
    if not path.exists():
        return []
    out = []
    for line in path.read_text(encoding="utf-8", errors="replace").splitlines():
        line = line.strip()
        if line:
            try:
                out.append(json.loads(line))
            except json.JSONDecodeError:
                pass
    return out


class Proto772ProbeClient:
    """Minimal raw Protocol 772 Play-state client for adversarial Stage 2 boundary/duplicate/mismatch tests."""

    def __init__(self, host: str, port: int, username: str):
        self.host = host
        self.port = port
        self.username = username
        self.sock: Optional[socket.socket] = None

    def connect(self) -> None:
        sock = socket.create_connection((self.host, self.port), timeout=5.0)
        sock.settimeout(3.0)
        self.sock = sock
        hs = encode_varint(PROTOCOL_772) + encode_mc_str(self.host) + struct.pack(">H", self.port) + encode_varint(2)
        sock.sendall(pack_mc(0x00, hs))
        sock.sendall(pack_mc(0x00, encode_mc_str(self.username) + offline_uuid(self.username).bytes))
        pid, _ = recv_mc(sock)
        if pid != 0x02:
            raise RuntimeError(f"Expected LoginSuccess 0x02, got {hex(pid)}")
        sock.sendall(pack_mc(0x03, b""))  # Login Ack
        sock.sendall(pack_mc(0x00, encode_mc_str("en_us") + bytes([8, 0, 1, 127, 1, 0, 1, 0])))
        sock.sendall(pack_mc(0x02, encode_mc_str("minecraft:register") + COMBAT_CHANNEL.encode("utf-8")))

        for _ in range(32):
            cpid, cpl = recv_mc(sock)
            if cpid == 0x0E:
                sock.sendall(pack_mc(0x07, b"\x00"))
            elif cpid == 0x04:
                sock.sendall(pack_mc(0x04, cpl))
            elif cpid == 0x05:
                sock.sendall(pack_mc(0x05, cpl))
            elif cpid == 0x03:
                sock.sendall(pack_mc(0x03, b""))
                break

        # Also register channel in Play state just in case
        sock.sendall(pack_mc(PLAY_C2S_CUSTOM_PAYLOAD, encode_mc_str("minecraft:register") + COMBAT_CHANNEL.encode("utf-8")))

    def send_combat_payload(self, raw_bytes: bytes) -> None:
        assert self.sock is not None
        self.sock.sendall(pack_mc(PLAY_C2S_CUSTOM_PAYLOAD, encode_mc_str(COMBAT_CHANNEL) + raw_bytes))

    def pump_combat_packets(self, duration_sec: float = 0.8, stop_on_type: Optional[int] = None) -> List[Tuple[int, bytes]]:
        assert self.sock is not None
        out = []
        deadline = time.monotonic() + duration_sec
        self.sock.settimeout(0.05)
        while time.monotonic() < deadline:
            try:
                pid, pl = recv_mc(self.sock)
            except socket.timeout:
                continue
            except EOFError:
                break
            if pid == PLAY_S2C_KEEP_ALIVE:
                self.sock.sendall(pack_mc(PLAY_C2S_KEEP_ALIVE, pl))
            elif pid == PLAY_S2C_CUSTOM_PAYLOAD:
                bio = io.BytesIO(pl)
                ch = decode_mc_str(bio)
                if ch == COMBAT_CHANNEL:
                    data = bio.read()
                    if len(data) >= 5:
                        ptype = data[0]
                        out.append((ptype, data))
                        if stop_on_type is not None and ptype == stop_on_type:
                            break
        return out

    def close(self) -> None:
        if self.sock is not None:
            try:
                self.sock.close()
            except OSError:
                pass
            self.sock = None


def run_protocol772_adversarial_tests(layout_hash_int: int) -> dict:
    # Scenario (e): Schema version mismatch rejection
    mismatch_probe = Proto772ProbeClient("127.0.0.1", 25651, "MismatchProbe")
    mismatch_probe.connect()
    try:
        bad_hs = struct.pack(">Bi", 0x01, 999) + pack_utf8_be("bad-mod") + struct.pack(">q", layout_hash_int)
        mismatch_probe.send_combat_payload(bad_hs)
        pkts = mismatch_probe.pump_combat_packets(0.8)
        acks = [d for (t, d) in pkts if t == 0x81]
        assert acks, "Expected S2C_HANDSHAKE_ACK for mismatch probe"
        ack_bio = io.BytesIO(acks[0][5:])
        accepted = ack_bio.read(1)[0] != 0
        assert not accepted, "Mismatch handshake must return accepted=0"
        _srv_hash = struct.unpack(">q", ack_bio.read(8))[0]
        _tr = ack_bio.read(1)
        reason = unpack_utf8_be(ack_bio)
        assert "SCHEMA_MISMATCH" in reason, f"Expected SCHEMA_MISMATCH in reason, got {reason!r}"

        # Now send C2S_INPUT_FRAME after mismatch and verify REJECT_SCHEMA_MISMATCH (2)
        in_frame = (
            struct.pack(">Bi", 0x03, 1)
            + struct.pack(">iqqqBBBbbBffBBH", 1, 10, 10, 1, 0, 0, 0, 0, 0, 1, 0.0, 0.0, 0, 0, 0)
        )
        mismatch_probe.send_combat_payload(in_frame)
        pkts2 = mismatch_probe.pump_combat_packets(0.8)
        dbg_pkts = [d for (t, d) in pkts2 if t == 0x85]
        assert dbg_pkts, "Expected S2C_DEBUG_BLADE_STATE rejection packet after mismatch"
        rej_reason = dbg_pkts[-1][-1]
        assert rej_reason == 2, f"Expected rejectReason=2 (SCHEMA_MISMATCH), got {rej_reason}"
    finally:
        mismatch_probe.close()

    # Scenario (d): Boundary / Late / Duplicate inputs (10 repeats)
    bad_probe = Proto772ProbeClient("127.0.0.1", 25651, "BoundaryProbe")
    bad_probe.connect()
    dup_rejects = 0
    late_rejects = 0
    boundary_ok = 0
    try:
        good_hs = struct.pack(">Bi", 0x01, 1) + pack_utf8_be("probe-0.1.0") + struct.pack(">q", layout_hash_int)
        bad_probe.send_combat_payload(good_hs)
        pkts = bad_probe.pump_combat_packets(0.8)
        acks = [d for (t, d) in pkts if t == 0x81]
        assert acks and acks[0][5] == 1, "Expected accepted=1 for valid probe handshake"

        # Learn serverTick from CLOCK_PONG
        ping = struct.pack(">Bi", 0x02, 1) + struct.pack(">iqq", 1, time.monotonic_ns(), 1)
        bad_probe.send_combat_payload(ping)
        pkts = bad_probe.pump_combat_packets(0.5)
        pongs = [d for (t, d) in pkts if t == 0x82]
        assert pongs, "Expected S2C_CLOCK_PONG"
        srv_tick = struct.unpack(">q", pongs[-1][5 + 4 + 8 : 5 + 4 + 16])[0]

        seq = 1
        for rep in range(10):
            # Query fresh serverTick and return immediately on S2C_CLOCK_PONG (0x82)
            ping = struct.pack(">Bi", 0x02, 1) + struct.pack(">iqq", 100 + rep, time.monotonic_ns(), 100 + rep)
            bad_probe.send_combat_payload(ping)
            pongs = [d for (t, d) in bad_probe.pump_combat_packets(0.50, stop_on_type=0x82) if t == 0x82]
            if pongs:
                srv_tick = struct.unpack(">q", pongs[-1][5 + 4 + 8 : 5 + 4 + 16])[0]

            # 1) Valid frame at exact boundary (srv_tick)
            cur_est = max(0, srv_tick)
            f_ok = struct.pack(">Bi", 0x03, 1) + struct.pack(">iqqqBBBbbBffBBH", seq, seq, cur_est, 1, 0, 0, 0, 0, 0, 0, 0.0, 0.0, 0, 0, 0)
            bad_probe.send_combat_payload(f_ok)
            boundary_ok += 1

            # 2) Duplicate same seq replay -> REJECT_DUPLICATE_OR_OLD_SEQ (4)
            bad_probe.send_combat_payload(f_ok)
            pkts = bad_probe.pump_combat_packets(0.40, stop_on_type=0x85)
            for t, d in pkts:
                if t == 0x85 and d[-1] == 4:
                    dup_rejects += 1
                    break

            seq += 1
            # 3) Late tick window (estServerTick = srv_tick - 20) -> REJECT_LATE_TICK_WINDOW (5)
            f_late = struct.pack(">Bi", 0x03, 1) + struct.pack(">iqqqBBBbbBffBBH", seq, seq, max(0, srv_tick - 20), 1, 0, 0, 0, 0, 0, 1, 0.0, 0.0, 0, 0, 0)
            bad_probe.send_combat_payload(f_late)
            pkts2 = bad_probe.pump_combat_packets(0.40, stop_on_type=0x85)
            for t, d in pkts2:
                if t == 0x85 and d[-1] == 5:
                    late_rejects += 1
                    break
            seq += 1

        assert dup_rejects == 10, f"Expected 10/10 duplicate seq rejections, got {dup_rejects}"
        assert late_rejects == 10, f"Expected 10/10 late tick rejections, got {late_rejects}"
    finally:
        bad_probe.close()

    return {
        "schema_mismatch_rejected": True,
        "boundary_frames_sent": boundary_ok,
        "duplicate_seq_rejects": dup_rejects,
        "late_tick_rejects": late_rejects,
    }


def main() -> None:
    assert PLUGIN_JAR.is_file(), f"Missing built plugin JAR: {PLUGIN_JAR}"
    assert MOD_JAR.is_file(), f"Missing built client-mod JAR: {MOD_JAR}"
    qa_plugins_dir = QA_SERVER_DIR / "plugins"
    qa_plugins_dir.mkdir(parents=True, exist_ok=True)
    shutil.copy2(PLUGIN_JAR, qa_plugins_dir / "IsekaiRpg-0.1.0.jar")
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    fabric_meta, fapi_jar = ensure_fabric_assets()
    stage_fabric_client(QA_CLIENT_1, fapi_jar)
    stage_fabric_client(QA_CLIENT_2, fapi_jar)

    ops_path = QA_SERVER_DIR / "ops.json"
    original_ops = ops_path.read_text(encoding="utf-8")
    stage2_srv_log = QA_SERVER_DIR / "plugins" / "IsekaiRpg" / "logs" / "stage2-sync.jsonl"
    if stage2_log_dir := stage2_srv_log.parent:
        stage2_log_dir.mkdir(parents=True, exist_ok=True)
    if stage2_srv_log.exists():
        stage2_srv_log.unlink()
    qa_players_dir = QA_SERVER_DIR / "plugins" / "IsekaiRpg" / "players"
    if qa_players_dir.exists():
        shutil.rmtree(qa_players_dir)
    qa_playerdata = QA_SERVER_DIR / "world_three_continents_outline" / "playerdata"
    if qa_playerdata.exists():
        for pdat in qa_playerdata.glob("*.dat*"):
            pdat.unlink()

    c1_proc = None
    c2_proc = None
    try:
        ops_list = json.loads(original_ops)
        ops_list = [o for o in ops_list if o.get("name") not in ("V1QaAlpha", "V1QaBravo")]
        for uname in ("V1QaAlpha", "V1QaBravo"):
            ops_list.append({
                "uuid": str(offline_uuid(uname)),
                "name": uname,
                "level": 4,
                "bypassesPlayerLimit": False,
            })
        ops_path.write_text(json.dumps(ops_list, indent=2) + "\n", encoding="utf-8")

        with PaperProcess(QA_SERVER_DIR, "paper-stage2-25651.log") as paper:
            paper.wait(b"For help, type", timeout=240)
            paper.wait(b"IsekaiRpg v0.1.0 enabled (hamlet profile=solsam_outline)", timeout=60)
            # Set safe QA daylight/mob rules BEFORE clients connect so no night Zombie kills them
            paper.send("time set 6000")
            paper.send("gamerule doDaylightCycle false")
            paper.send("gamerule doMobSpawning false")
            paper.send("gamerule doImmediateRespawn true")
            paper.send("weather clear")
            paper.send("kill @e[type=minecraft:zombie]")
            paper.send("kill @e[type=minecraft:husk]")
            paper.send("forceload add 780 650 800 660")
            time.sleep(0.8)

            with TcpDelayProxy(listen_port=25652, target_port=25651, c2s_delay_ms=0.0, s2c_delay_ms=0.0, jitter_ms=0.0) as proxy:
                c1_log = (QA_CLIENT_1 / "logs" / "stdout.log").open("wb")
                c1_proc = subprocess.Popen(
                    build_fabric_client_cmd(QA_CLIENT_1, fabric_meta, "V1QaAlpha", "127.0.0.1:25652"),
                    cwd=str(QA_CLIENT_1),
                    stdout=c1_log,
                    stderr=subprocess.STDOUT,
                )
                paper.wait(b"V1QaAlpha joined the game", timeout=180)

                c2_log = (QA_CLIENT_2 / "logs" / "stdout.log").open("wb")
                c2_proc = subprocess.Popen(
                    build_fabric_client_cmd(QA_CLIENT_2, fabric_meta, "V1QaBravo", "127.0.0.1:25652"),
                    cwd=str(QA_CLIENT_2),
                    stdout=c2_log,
                    stderr=subprocess.STDOUT,
                )
                paper.wait(b"V1QaBravo joined the game", timeout=180)
                time.sleep(3.5)

                hwnd1 = 0
                for _ in range(30):
                    hwnd1 = find_hwnd_for_pid(c1_proc.pid)
                    if hwnd1:
                        break
                    time.sleep(0.5)
                assert hwnd1 != 0, "Could not locate V1QaAlpha window"

                hwnd2 = 0
                for _ in range(30):
                    hwnd2 = find_hwnd_for_pid(c2_proc.pid)
                    if hwnd2:
                        break
                    time.sleep(0.5)
                assert hwnd2 != 0, "Could not locate V1QaBravo window"

                # Stage 1 Smoke Checks on v1-qa-staging
                paper.send("gamemode survival V1QaAlpha")
                paper.send("gamemode survival V1QaBravo")
                # Walk checkpoints: (623,81,621) -> (780,81,650) -> (794,81,650)
                paper.send("tp V1QaAlpha 623.5 81 621.5 -90 0")
                time.sleep(0.8)
                paper.send("tp V1QaAlpha 780.5 81 650.5 -90 0")
                time.sleep(0.8)
                paper.send("tp V1QaAlpha 793.0 81 650.5 -90 0")
                time.sleep(0.8)
                paper.send("hamletgolem spawn")
                time.sleep(2.5)  # Allow Golem to target V1QaAlpha and trigger HAMLET_GOLEM_FRONT_SMASH
                paper.send("hamletgolem reset")
                paper.send("clear V1QaAlpha")
                time.sleep(0.4)
                send_chat_command(hwnd1, "/rpgdev givebook")
                time.sleep(0.5)
                # Use Swordsman book in Survival (bound to key U)
                post_key(hwnd1, 0x55, 0x16)
                time.sleep(0.6)
                send_chat_command(hwnd1, "/rpgdev giveegg")
                time.sleep(0.5)
                paper.send("rpg save")
                time.sleep(0.6)

                alpha_yml = QA_SERVER_DIR / "plugins" / "IsekaiRpg" / "players" / f"{offline_uuid('V1QaAlpha')}.yml"
                assert alpha_yml.is_file(), f"Missing Alpha profile YAML: {alpha_yml}"
                alpha_yml_text = alpha_yml.read_text(encoding="utf-8", errors="replace")
                assert "SWORDSMAN" in alpha_yml_text, f"Expected SWORDSMAN class in {alpha_yml}, got:\n{alpha_yml_text}"
                assert "HAMLET_GOLEM_FRONT_SMASH" in paper.log_text(), "Expected HAMLET_GOLEM_FRONT_SMASH trace in server log"

                # Verify handshakes accepted & extract server layout hash
                c1_events = read_jsonl(QA_CLIENT_1 / "logs" / "client-stage2.jsonl")
                c2_events = read_jsonl(QA_CLIENT_2 / "logs" / "client-stage2.jsonl")
                ack1 = [e for e in c1_events if e.get("event") == "handshake_ack" and e.get("accepted")]
                ack2 = [e for e in c2_events if e.get("event") == "handshake_ack" and e.get("accepted")]
                assert ack1 and ack2, "Both Fabric clients must complete isekai:combat_v1 handshake"
                layout_hash_hex = ack1[0]["serverLayoutHash"]
                layout_hash_int = struct.unpack(">q", bytes.fromhex(layout_hash_hex.zfill(16)))[0]

                # Boost V1QaBravo VIT/HP so V1QaBravo survives all 11 hits with 0 unintended deaths
                send_chat_command(hwnd2, "/rpgdev xp 10000")
                time.sleep(0.25)
                send_chat_command(hwnd2, "/rpgdev xp 10000")
                time.sleep(0.25)
                send_chat_command(hwnd2, "/status vit 40")
                time.sleep(0.4)

                # Position V1QaAlpha and V1QaBravo facing each other (offset slightly in X so 3rd-person view shows both + contact clearly)
                paper.send("tp V1QaAlpha 780.5 81 650.5 0 0")
                paper.send("tp V1QaBravo 780.9 81 651.80 180 0")
                time.sleep(1.5)

                # Enter 3rd-person back view on V1QaBravo for Scenario (a) so both combatants, gold blade, and red cross are unobstructed
                post_key(hwnd2, VK_F5, 0x3F, hold_sec=0.10)
                time.sleep(0.3)

                shots_dir1 = QA_CLIENT_1 / "screenshots"
                seen1 = set(p.name for p in shots_dir1.glob("*.png"))
                shots_dir2 = QA_CLIENT_2 / "screenshots"
                seen2 = set(p.name for p in shots_dir2.glob("*.png"))
                cli1_log = QA_CLIENT_1 / "logs" / "client-stage2.jsonl"

                # Scenario (a): Local RTT (0ms) - Pelvis test, Wrist test, Slash hit, 0.05 near-miss
                post_key(hwnd1, VK_F6, 0x40, hold_sec=0.10)  # Pelvis-only test
                time.sleep(0.8)
                post_key(hwnd1, VK_F7, 0x41, hold_sec=0.10)  # Wrist-only test
                time.sleep(0.8)
                t_sent = fire_and_confirm_swing(hwnd1, cli1_log)  # Basic slash hit on V1QaBravo
                time.sleep(max(0.0, 0.39 - (time.monotonic() - t_sent)))
                assert trigger_f2_screenshot(hwnd2, shots_dir2, seen2, OUT_DIR / "stage2-a-local-slash.png")
                time.sleep(0.8)
                # Return V1QaBravo to 1st-person observer view for Scenario (c)
                post_key(hwnd2, VK_F5, 0x3F, hold_sec=0.10)
                time.sleep(0.15)
                post_key(hwnd2, VK_F5, 0x3F, hold_sec=0.10)
                time.sleep(0.2)

                # Near-miss at z=652.85 (0.05 blk outside reach)
                paper.send("tp V1QaBravo 780.5 81 652.85 180 0")
                time.sleep(1.0)
                t_sent = fire_and_confirm_swing(hwnd1, cli1_log)
                time.sleep(max(0.0, 1.20 - (time.monotonic() - t_sent)))

                # Scenario (b): 100ms RTT (50ms C2S + 50ms S2C, 10 repeats)
                paper.send("tp V1QaBravo 780.5 81 651.85 180 0")
                proxy.set_profile(50.0, 50.0, 0.0)
                time.sleep(3.2)
                for _ in range(10):
                    t_sent = fire_and_confirm_swing(hwnd1, cli1_log)
                    time.sleep(max(0.0, 1.15 - (time.monotonic() - t_sent)))

                # Scenario (c): 180ms RTT + +/-30ms jitter (90ms +/- 15ms each way, 10 repeats)
                # Park V1QaBravo as side observer watching V1QaAlpha slash Husk so both 11-joint skeletons + gold blade + red cross are unobstructed
                paper.send("tp V1QaBravo 778.0 81 648.5 -35 5")
                paper.send('summon minecraft:husk 780.5 81 651.85 {NoAI:1b,Silent:1b,PersistenceRequired:1b}')
                proxy.set_profile(90.0, 90.0, 15.0)
                time.sleep(3.2)
                for i in range(10):
                    t_sent = fire_and_confirm_swing(hwnd1, cli1_log)
                    if i == 2:
                        time.sleep(max(0.0, 0.66 - (time.monotonic() - t_sent)))  # ~90ms C2S + 350ms ACTIVE tick 7 + ~90ms S2C
                        assert trigger_f2_screenshot(hwnd2, shots_dir2, seen2, OUT_DIR / "stage2-c-jitter-sync.png")
                        time.sleep(0.68)
                    elif i == 5:
                        # Inject 2.0-tick pose drift mid-swing to verify bounded 1..3 update convergence
                        time.sleep(max(0.0, 0.28 - (time.monotonic() - t_sent)))
                        fire_and_confirm_event(hwnd1, VK_F10, 0x44, cli1_log, "pose_drift_injected", confirm_timeout_sec=0.35, max_retries=2)
                        time.sleep(max(0.0, 1.35 - (time.monotonic() - t_sent)))
                    else:
                        time.sleep(max(0.0, 1.35 - (time.monotonic() - t_sent)))

                # Scenarios (d) and (e): Direct Protocol 772 adversarial checks
                adv_results = run_protocol772_adversarial_tests(layout_hash_int)

                # Clean shutdown of dual Fabric clients
                hwnd2 = find_hwnd_for_pid(c2_proc.pid)
                user32.PostMessageW(hwnd1, WM_CLOSE, 0, 0)
                if hwnd2:
                    user32.PostMessageW(hwnd2, WM_CLOSE, 0, 0)
                c1_proc.wait(timeout=20)
                c2_proc.wait(timeout=20)
                c1_log.close()
                c2_log.close()
                c1_proc = None
                c2_proc = None

                paper.send("save-all flush")
                paper.wait(b"Saved the game", timeout=60)

        # Analyze server & client JSONL logs
        srv_events = read_jsonl(stage2_srv_log)
        cli_events = read_jsonl(QA_CLIENT_1 / "logs" / "client-stage2.jsonl")
        paper_log = paper.log_text()

        # 1. Predicted blade tip delta: client_blade_tick (estServerTick) vs server blade_tick (tick)
        srv_tips_by_tick = {}
        srv_phase_by_tick = {}
        for ev in srv_events:
            if ev.get("event") == "blade_tick":
                srv_tips_by_tick[(ev["tick"], ev["attackId"])] = ev["tip"]
                srv_phase_by_tick[(ev["tick"], ev["attackId"])] = ev.get("phase")

        # Identify last swing tick of Scenario (b) (first 12 swings: local + near-miss + 10x 100ms RTT, attackId <= 14)
        max_local_100ms_tick = max(
            (ev["tick"] for ev in srv_events if ev.get("event") == "blade_tick" and ev.get("attackId", 999) <= 14),
            default=0,
        )
        predicted_deltas = []
        predicted_active_deltas = []
        predicted_local_100ms_deltas = []
        predicted_jitter_pre_reconcile_deltas = []
        for ev in cli_events:
            if ev.get("event") == "client_blade_tick":
                est_tick = ev.get("estServerTick")
                ctip = ev.get("tip")
                for (stick, atk), stip in srv_tips_by_tick.items():
                    if stick == est_tick:
                        d = math.sqrt(sum((ctip[k] - stip[k]) ** 2 for k in range(3)))
                        predicted_deltas.append(d)
                        phase = srv_phase_by_tick.get((stick, atk))
                        if phase == "ACTIVE":
                            predicted_active_deltas.append(d)
                        if stick <= max_local_100ms_tick:
                            predicted_local_100ms_deltas.append(d)
                        elif phase == "PREP":
                            predicted_jitter_pre_reconcile_deltas.append(d)

        max_predicted_delta = max(predicted_deltas) if predicted_deltas else 999.0
        max_predicted_active_delta = max(predicted_active_deltas) if predicted_active_deltas else 999.0
        max_predicted_local_100ms_delta = max(predicted_local_100ms_deltas) if predicted_local_100ms_deltas else 999.0
        max_predicted_jitter_pre_reconcile_delta = (
            max(predicted_jitter_pre_reconcile_deltas) if predicted_jitter_pre_reconcile_deltas else 0.0
        )

        # 2. Converged pose_stream_eval delta (reconcileRem == 0) vs server blade_tick
        pose_stream_deltas = []
        for ev in cli_events:
            if ev.get("event") == "pose_stream_eval" and int(ev.get("reconcileRem", 0)) == 0:
                st = ev.get("serverTick")
                ctip = ev.get("tip")
                for (stick, _atk), stip in srv_tips_by_tick.items():
                    if stick == st:
                        d = math.sqrt(sum((ctip[k] - stip[k]) ** 2 for k in range(3)))
                        pose_stream_deltas.append(d)

        max_pose_stream_delta = max(pose_stream_deltas) if pose_stream_deltas else 999.0

        # 3. Bounded reconciliation verification (injected 2.0-tick drift + any natural jitter drift)
        drift_injections = [e for e in cli_events if e.get("event") == "pose_drift_injected"]
        reconcile_steps = [e for e in cli_events if e.get("event") == "pose_reconcile_step"]
        max_reconcile_used = max((int(e.get("reconcileUsed", 0)) for e in reconcile_steps), default=0)
        converged_steps = [e for e in reconcile_steps if e.get("converged")]
        post_drift_converged = [
            e for e in converged_steps
            if drift_injections and int(e.get("clientTick", 0)) >= int(drift_injections[0].get("clientTick", 0))
        ]
        injected_reconcile_updates = int(post_drift_converged[0]["reconcileUsed"]) if post_drift_converged else 0

        # 4. Articulated mob streaming check (HUMANOID_OPPONENT seen by Fabric client)
        seen_skeleton_types = sorted({e.get("skeletonType") for e in cli_events if e.get("event") == "pose_entity_seen"})

        hits_confirmed = [e for e in srv_events if e.get("event") == "hit_confirmed"]
        local_100ms_start_reconciled = [
            e for e in cli_events
            if e.get("event") == "local_start_reconciled"
            and max_local_100ms_tick > 0
            and int(e.get("serverTick", 0)) <= max_local_100ms_tick
        ]
        # Verify <= 1 tick confirmation delta for local + 100ms RTT swings (all 12 swings: seq=3..14)
        srv_starts = {e["seq"]: e["tick"] for e in srv_events if e.get("event") == "swing_start"}
        cli_inputs = [e for e in cli_events if e.get("event") == "input_sent"]
        local_100ms_inputs = [ci for ci in cli_inputs if int(ci.get("seq", 0)) <= 14]
        confirm_deltas_local_100ms = [
            abs(int(ci["estServerTick"]) - int(srv_starts[ci["seq"]]))
            for ci in local_100ms_inputs
            if ci.get("seq") in srv_starts
        ]
        max_confirm_tick_delta = max(confirm_deltas_local_100ms) if confirm_deltas_local_100ms else 999

        # Verify 0 duplicate damage per attackId
        atk_hit_counts: Dict[int, int] = {}
        for h in hits_confirmed:
            aid = h["attackId"]
            atk_hit_counts[aid] = atk_hit_counts.get(aid, 0) + 1
        max_hits_per_attack = max(atk_hit_counts.values()) if atk_hit_counts else 0
        bravo_died = ("V1QaBravo died" in paper_log) or ("V1QaBravo was slain" in paper_log)

        report = {
            "stage1_clean_boot": True,
            "stage1_swordsman_persisted": True,
            "stage1_golem_front_smash_logged": True,
            "dual_clients_connected": True,
            "max_predicted_blade_tip_delta": round(max_predicted_delta, 6),
            "max_predicted_local_and_100ms_blade_tip_delta": round(max_predicted_local_100ms_delta, 6),
            "max_predicted_active_blade_tip_delta": round(max_predicted_active_delta, 6),
            "max_predicted_jitter_pre_reconcile_delta": round(max_predicted_jitter_pre_reconcile_delta, 6),
            "predicted_samples_compared": len(predicted_deltas),
            "predicted_local_and_100ms_samples_compared": len(predicted_local_100ms_deltas),
            "predicted_active_samples_compared": len(predicted_active_deltas),
            "max_aligned_pose_stream_delta": round(max_pose_stream_delta, 6),
            "pose_stream_samples_compared": len(pose_stream_deltas),
            "local_start_reconciled_local_and_100ms": len(local_100ms_start_reconciled),
            "max_confirm_tick_delta_local_and_100ms": max_confirm_tick_delta,
            "max_reconcile_updates": max_reconcile_used,
            "injected_drift_reconcile_updates_used": injected_reconcile_updates,
            "reconcile_episodes_converged": len(converged_steps),
            "skeleton_types_streamed": seen_skeleton_types,
            "v1_qa_bravo_survived": not bravo_died,
            "total_hits_confirmed": len(hits_confirmed),
            "max_hits_per_attack_id": max_hits_per_attack,
            "adversarial_protocol772": adv_results,
            "screenshots": [str(OUT_DIR / "stage2-a-local-slash.png"), str(OUT_DIR / "stage2-c-jitter-sync.png")],
        }
        REPORT_PATH.write_text(json.dumps(report, indent=2), encoding="utf-8")
        print("STAGE2_REPORT:", json.dumps(report, indent=2), flush=True)

        assert not bravo_died, "V1QaBravo must stay alive cleanly across all Stage 2 scenarios"
        assert "PLAYER" in seen_skeleton_types and "HUMANOID_OPPONENT" in seen_skeleton_types, (
            f"Expected PLAYER and HUMANOID_OPPONENT skeleton streams, got {seen_skeleton_types}"
        )
        assert len(local_100ms_start_reconciled) == 0, (
            f"Expected 0 local_start_reconciled in local/100ms RTT, got {len(local_100ms_start_reconciled)}"
        )
        assert len(confirm_deltas_local_100ms) == 12 and max_confirm_tick_delta <= 1, (
            f"Confirm tick delta/count failed: count={len(confirm_deltas_local_100ms)}, max={max_confirm_tick_delta}"
        )
        assert len(predicted_local_100ms_deltas) > 0 and max_predicted_local_100ms_delta <= 0.15, (
            f"Predicted local/100ms client_blade_tick delta failed: count={len(predicted_local_100ms_deltas)}, max={max_predicted_local_100ms_delta}"
        )
        assert len(predicted_active_deltas) > 0 and max_predicted_active_delta <= 0.15, (
            f"Predicted ACTIVE client_blade_tick delta failed: count={len(predicted_active_deltas)}, max={max_predicted_active_delta}"
        )
        assert len(pose_stream_deltas) > 0 and max_pose_stream_delta <= 0.15, (
            f"Pose stream delta failed: count={len(pose_stream_deltas)}, max={max_pose_stream_delta}"
        )
        assert len(drift_injections) == 1 and int(drift_injections[0].get("affected", 0)) >= 1, (
            f"Expected 1 drift injection affecting >=1 entity, got {drift_injections}"
        )
        assert 1 <= injected_reconcile_updates <= 3 and 1 <= max_reconcile_used <= 3, (
            f"Expected bounded reconciliation in 1..3 updates, got injected={injected_reconcile_updates}, max={max_reconcile_used}"
        )
        swings_started = [e for e in srv_events if e.get("event") == "swing_start"]
        assert len(cli_inputs) == 22 and len(swings_started) == 22, (
            f"Expected 22 client input_sent & server swing_start events, got cli={len(cli_inputs)}, srv={len(swings_started)}"
        )
        hit_aids = {h["attackId"] for h in hits_confirmed}
        near_miss_hit = len(swings_started) >= 2 and (swings_started[1]["attackId"] in hit_aids)
        assert not near_miss_hit, f"Near-miss swing #2 must register 0 hits! swings={len(swings_started)}"
        assert max_hits_per_attack == 1 and len(hits_confirmed) == 21, (
            f"Expected 21 hits (1+0+10+10) with max_hits_per_attack==1, got {len(hits_confirmed)}, max={max_hits_per_attack}"
        )
    finally:
        for p in (c1_proc, c2_proc):
            if p is not None and p.poll() is None:
                p.terminate()
        ops_path.write_text(original_ops, encoding="utf-8")


if __name__ == "__main__":
    main()
