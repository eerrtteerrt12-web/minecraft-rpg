"""Isolated Minecraft 1.21.8 client screenshot capture for W1 on port 25653.

Supports both staging (`v1-w1-staging`) and V1 (`three-continents-outline-dev` via
temporary --config override that preserves V1 server.properties, ops.json, and gamerules).
"""
from __future__ import annotations

import argparse
import ctypes
import ctypes.wintypes
import hashlib
import json
import os
import shutil
import subprocess
import threading
import time
import uuid
from pathlib import Path
from typing import Optional

import numpy as np
from PIL import Image

REPO_ROOT = Path(__file__).resolve().parents[2]
CLIENT_DIR = Path(r"C:\마인크래프트 로컬\v1-w1-client-qa")
MC_ROOT = Path(os.environ["APPDATA"]) / ".minecraft"
MC_NATIVES_SRC = MC_ROOT / "bin" / "85749ddd9def8db6eb9314e991f60be987676670"
JAVA_EXE = Path.home() / (
    "AppData/Local/Packages/Microsoft.4297127D64EC6_8wekyb3d8bbwe"
    "/LocalCache/Local/runtime/java-runtime-delta/windows-x64/java-runtime-delta/bin/java.exe"
)

VIEWPOINTS = [
    ("01-w1-aerial-overview.png", "spectator", 773.5, 108.0, 622.5, -45.0, 38.0),
    ("02-zone1-flat-court.png", "creative", 787.5, 81.0, 650.5, -90.0, 2.0),
    ("03-zone2-dodge-corridors.png", "spectator", 785.5, 89.0, 661.5, -35.0, 32.0),
    ("04-zone3-elevation-steps.png", "spectator", 783.5, 85.0, 634.5, -65.0, 18.0),
    ("05-zone4-5a-5b-east-pvp.png", "spectator", 804.5, 92.0, 657.5, -130.0, 28.0),
    ("06-zone5c-3rd-party-lane.png", "spectator", 811.5, 84.5, 671.5, 180.0, 12.0),
    ("07-zone6-observer-sightline.png", "creative", 779.5, 82.0, 642.5, -65.0, 8.0),
    ("08-solsaemtteul-road-gate.png", "creative", 774.5, 81.0, 649.5, -85.0, 4.0),
]

user32 = ctypes.windll.user32
gdi32 = ctypes.windll.gdi32
VK_F2 = 0x71
WM_KEYDOWN = 0x0100
WM_KEYUP = 0x0101
WM_CLOSE = 0x0010


def offline_uuid(name: str) -> uuid.UUID:
    return uuid.UUID(bytes=hashlib.md5(("OfflinePlayer:" + name).encode("utf-8")).digest(), version=3)


class PaperProcess:
    def __init__(self, server_dir: Path, log_path: Path, config_override: Optional[Path]):
        self.server_dir = server_dir
        self.log_path = log_path
        self.command = [
            str(JAVA_EXE),
            "-Xms512M",
            "-Xmx3G",
            "-jar",
            "paper-1.21.8-60.jar",
            "--nogui",
        ]
        if config_override is not None:
            self.command.extend(["--config", str(config_override)])

    def __enter__(self):
        self.log_path.parent.mkdir(parents=True, exist_ok=True)
        self.log = self.log_path.open("wb")
        self.process = subprocess.Popen(
            self.command,
            cwd=str(self.server_dir),
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
        )

        def capture():
            assert self.process.stdout is not None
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
        except subprocess.TimeoutExpired:
            self.process.terminate()
            self.process.wait(timeout=15)
        finally:
            self.thread.join(timeout=3)
            self.log.close()

    def send(self, command: str) -> None:
        assert self.process.stdin is not None
        self.process.stdin.write((command + "\n").encode("ascii"))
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


def stage_client_dir() -> None:
    CLIENT_DIR.mkdir(parents=True, exist_ok=True)
    nat_dst = CLIENT_DIR / "natives"
    nat_dst.mkdir(parents=True, exist_ok=True)
    for dll in MC_NATIVES_SRC.glob("*.dll"):
        shutil.copy2(dll, nat_dst / dll.name)

    shots_dir = CLIENT_DIR / "screenshots"
    shots_dir.mkdir(parents=True, exist_ok=True)
    for old_png in shots_dir.glob("*.png"):
        old_png.unlink()

    opts = "\n".join([
        "version:4440",
        "fov:0.0",
        "graphicsMode:1",
        "guiScale:2",
        "maxFps:60",
        'renderClouds:"true"',
        "cloudRange:128",
        "renderDistance:12",
        "simulationDistance:6",
        "lang:en_us",
        "chatVisibility:2",
        "pauseOnLostFocus:false",
        "skipMultiplayerWarning:true",
        "joinedFirstServer:true",
        "onboardAccessibility:false",
        "telemetryOptInExtra:false",
        "startedCleanly:true",
        "tutorialStep:none",
        "key_key.screenshot:key.keyboard.f2",
        "",
    ])
    (CLIENT_DIR / "options.txt").write_text(opts, encoding="utf-8")


def build_client_cmd(username: str, port: int) -> list:
    ver_dir = MC_ROOT / "versions" / "1.21.8"
    meta = json.loads((ver_dir / "1.21.8.json").read_text(encoding="utf-8"))
    cp = []
    for lib in meta["libraries"]:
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
        art = lib.get("downloads", {}).get("artifact")
        if art:
            cp.append(str(MC_ROOT / "libraries" / art["path"]))
    cp.append(str(ver_dir / "1.21.8.jar"))

    return [
        str(JAVA_EXE),
        "-Xms512M",
        "-Xmx2G",
        f"-Djava.library.path={CLIENT_DIR / 'natives'}",
        f"-Dorg.lwjgl.system.SharedLibraryExtractPath={CLIENT_DIR / 'natives'}",
        "-cp",
        os.pathsep.join(cp),
        meta["mainClass"],
        "--username",
        username,
        "--version",
        "1.21.8",
        "--gameDir",
        str(CLIENT_DIR),
        "--assetsDir",
        str(MC_ROOT / "assets"),
        "--assetIndex",
        meta["assetIndex"]["id"],
        "--uuid",
        offline_uuid(username).hex,
        "--accessToken",
        "0",
        "--userType",
        "legacy",
        "--versionType",
        "release",
        "--quickPlayMultiplayer",
        f"127.0.0.1:{port}",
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


def trigger_f2_and_collect(hwnd: int, shots_dir: Path, existing: set, dest: Path) -> bool:
    lparam_down = 1 | (0x3C << 16)
    lparam_up = 1 | (0x3C << 16) | (1 << 30) | (1 << 31)
    user32.PostMessageW(hwnd, WM_KEYDOWN, VK_F2, lparam_down)
    time.sleep(0.08)
    user32.PostMessageW(hwnd, WM_KEYUP, VK_F2, lparam_up)

    deadline = time.monotonic() + 2.5
    while time.monotonic() < deadline:
        new_files = sorted(p for p in shots_dir.glob("*.png") if p.name not in existing)
        if new_files:
            time.sleep(0.4)
            src = new_files[-1]
            existing.add(src.name)
            im = Image.open(src).convert("RGB")
            std = float(np.std(np.asarray(im, dtype=np.float32)))
            if im.size[0] >= 800 and im.size[1] >= 600 and std > 10.0:
                shutil.copy2(src, dest)
                return True
        time.sleep(0.15)

    user32.ShowWindow(hwnd, 9)
    user32.SetForegroundWindow(hwnd)
    time.sleep(0.25)
    user32.keybd_event(VK_F2, 0x3C, 0, 0)
    time.sleep(0.08)
    user32.keybd_event(VK_F2, 0x3C, 2, 0)

    deadline = time.monotonic() + 2.5
    while time.monotonic() < deadline:
        new_files = sorted(p for p in shots_dir.glob("*.png") if p.name not in existing)
        if new_files:
            time.sleep(0.4)
            src = new_files[-1]
            existing.add(src.name)
            im = Image.open(src).convert("RGB")
            std = float(np.std(np.asarray(im, dtype=np.float32)))
            if im.size[0] >= 800 and im.size[1] >= 600 and std > 10.0:
                shutil.copy2(src, dest)
                return True
        time.sleep(0.15)

    return capture_window_printwindow(hwnd, dest)


def make_temp_qa_properties(server_dir: Path, port: int) -> Path:
    src_props = server_dir / "server.properties"
    lines = src_props.read_text(encoding="utf-8").splitlines()
    overrides = {
        "server-port": str(port),
        "online-mode": "false",
        "enforce-secure-profile": "false",
        "network-compression-threshold": "-1",
    }
    out = []
    for line in lines:
        replaced = False
        for k, v in overrides.items():
            if line.startswith(f"{k}="):
                out.append(f"{k}={v}")
                replaced = True
                break
        if not replaced:
            out.append(line)
    tmp_props = CLIENT_DIR / f"qa-temp-{port}.properties"
    tmp_props.write_text("\n".join(out) + "\n", encoding="utf-8")
    return tmp_props


def run_capture(server_dir: Path, out_dir: Path, port: int, temp_config: bool) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    stage_client_dir()

    ops_path = server_dir / "ops.json"
    original_ops = ops_path.read_text(encoding="utf-8")
    username = "W1VisualQA"
    tmp_props: Optional[Path] = None
    client_proc = None
    qa_pdata = server_dir / "world_three_continents_outline" / "playerdata" / f"{offline_uuid(username)}.dat"
    if qa_pdata.exists():
        qa_pdata.unlink()

    try:
        ops_list = json.loads(original_ops)
        ops_list = [o for o in ops_list if o.get("name") != username]
        ops_list.append({
            "uuid": str(offline_uuid(username)),
            "name": username,
            "level": 4,
            "bypassesPlayerLimit": False,
        })
        ops_path.write_text(json.dumps(ops_list, indent=2) + "\n", encoding="utf-8")

        if temp_config:
            tmp_props = make_temp_qa_properties(server_dir, port)

        log_path = CLIENT_DIR / f"paper-visual-{port}.log"
        with PaperProcess(server_dir, log_path, tmp_props) as paper:
            paper.wait(b"For help, type", timeout=480)
            paper.wait(b"IsekaiRpg v0.1.0 enabled", timeout=60)

            client_log = (CLIENT_DIR / "client-output.log").open("wb")
            client_proc = subprocess.Popen(
                build_client_cmd(username, port),
                cwd=str(CLIENT_DIR),
                stdout=client_log,
                stderr=subprocess.STDOUT,
            )
            paper.wait(f"{username} joined the game".encode("utf-8"), timeout=300)
            time.sleep(3.0)

            hwnd = 0
            for _ in range(30):
                hwnd = find_hwnd_for_pid(client_proc.pid)
                if hwnd:
                    break
                time.sleep(0.5)
            assert hwnd != 0, "Could not locate isolated MC 1.21.8 client window"

            paper.send("time set 6000")
            paper.send("gamerule doDaylightCycle false")
            paper.send("weather clear")
            paper.send("gamerule doWeatherCycle false")
            paper.send(f"effect give {username} minecraft:night_vision infinite 0 true")
            time.sleep(1.0)

            shots_dir = CLIENT_DIR / "screenshots"
            seen = set(p.name for p in shots_dir.glob("*.png"))
            results = []

            for idx, (fname, mode, x, y, z, yaw, pitch) in enumerate(VIEWPOINTS):
                paper.send(f"gamemode {mode} {username}")
                paper.send(f"tp {username} {x} {y} {z} {yaw} {pitch}")
                time.sleep(5.5 if idx == 0 else 4.0)
                dest = out_dir / fname
                ok = trigger_f2_and_collect(hwnd, shots_dir, seen, dest)
                assert ok and dest.is_file(), f"Screenshot capture missed for {fname}"
                im = Image.open(dest).convert("RGB")
                std = float(np.std(np.asarray(im, dtype=np.float32)))
                results.append((fname, im.size, round(std, 2)))
                print(f"Captured {fname}: size={im.size}, std={std:.2f}", flush=True)

            # Restore clean player & gamerule state before closing/saving
            paper.send(f"effect clear {username}")
            paper.send(f"gamemode survival {username}")
            paper.send("gamerule doDaylightCycle true")
            paper.send("gamerule doWeatherCycle true")
            time.sleep(0.5)

            user32.PostMessageW(hwnd, WM_CLOSE, 0, 0)
            try:
                client_proc.wait(timeout=20)
            except subprocess.TimeoutExpired:
                client_proc.terminate()
                client_proc.wait(timeout=10)
            client_log.close()
            client_proc = None

            paper.send("save-all flush")
            paper.wait(b"Saved the game", timeout=60)

        print("W1_SCREENSHOTS_DONE", results, flush=True)
    finally:
        if client_proc is not None and client_proc.poll() is None:
            client_proc.terminate()
        if tmp_props is not None and tmp_props.exists():
            tmp_props.unlink()
        if qa_pdata.exists():
            qa_pdata.unlink()
        ops_path.write_text(original_ops, encoding="utf-8")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--server-dir", type=Path, required=True)
    parser.add_argument("--out-dir", type=Path, required=True)
    parser.add_argument("--port", type=int, default=25653)
    parser.add_argument("--temp-config", action="store_true")
    args = parser.parse_args()
    run_capture(args.server_dir, args.out_dir, args.port, args.temp_config)


if __name__ == "__main__":
    main()
