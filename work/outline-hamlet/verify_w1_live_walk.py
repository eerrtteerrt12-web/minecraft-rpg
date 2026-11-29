"""Live Paper Protocol 772 3D walk verification across Solsaemtteul -> W1 Zones 1..6 on port 25653."""
from __future__ import annotations

import argparse
import hashlib
import importlib.util
import io
import json
import socket
import struct
import subprocess
import sys
import threading
import time
import uuid
from pathlib import Path
from typing import List, Tuple

sys.dont_write_bytecode = True

REPO_ROOT = Path(__file__).resolve().parents[2]
CLIENT_TMP = Path(r"C:\마인크래프트 로컬\v1-w1-client-qa")
JAVA_EXE = Path.home() / (
    "AppData/Local/Packages/Microsoft.4297127D64EC6_8wekyb3d8bbwe"
    "/LocalCache/Local/runtime/java-runtime-delta/windows-x64/java-runtime-delta/bin/java.exe"
)
PROTOCOL = 772
PLAYER = "W1WalkQA_Live"


def load_mca_reader():
    spec = importlib.util.spec_from_file_location(
        "_ro_mca_reader", str(REPO_ROOT / "tests" / "e2e" / "mca_reader.py")
    )
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def offline_uuid(name: str) -> uuid.UUID:
    return uuid.UUID(bytes=hashlib.md5(("OfflinePlayer:" + name).encode("utf-8")).digest(), version=3)


def varint(number: int) -> bytes:
    result = bytearray()
    while number > 127:
        result.append((number & 127) | 128)
        number >>= 7
    result.append(number)
    return bytes(result)


def read_int(stream) -> int:
    value = 0
    for shift in range(0, 35, 7):
        data = stream.read(1)
        if not data:
            raise EOFError("Connection closed while reading packet")
        byte = data[0]
        value |= (byte & 127) << shift
        if not byte & 128:
            return value
    raise ValueError("Invalid VarInt")


def pstring(value: str) -> bytes:
    data = value.encode("utf-8")
    return varint(len(data)) + data


class Connection:
    def __init__(self, host: str, port: int) -> None:
        self.host = host
        self.port = port

    def __enter__(self):
        self.socket = socket.create_connection((self.host, self.port), timeout=15)
        self.socket.settimeout(30)
        self.stream = self.socket.makefile("rb")
        return self

    def __exit__(self, *_):
        self.stream.close()
        self.socket.close()

    def send(self, packet_id: int, payload: bytes = b"") -> None:
        packet = varint(packet_id) + payload
        self.socket.sendall(varint(len(packet)) + packet)

    def receive(self) -> Tuple[int, bytes]:
        length = read_int(self.stream)
        assert 0 < length <= 2**21, length
        packet = io.BytesIO(self.stream.read(length))
        return read_int(packet), packet.read()

    def handshake(self, next_state: int) -> None:
        self.send(0, varint(PROTOCOL) + pstring(self.host) + struct.pack(">H", self.port) + varint(next_state))


class PaperProcess:
    def __init__(self, server_dir: Path, log_path: Path, config_override: Path) -> None:
        self.server_dir = server_dir
        self.log_path = log_path
        self.command = [
            str(JAVA_EXE),
            "-Xms512M",
            "-Xmx3G",
            "-jar",
            "paper-1.21.8-60.jar",
            "--nogui",
            "--config",
            str(config_override),
        ]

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
                raise RuntimeError(f"Paper exited with {code}. See {self.log_path}")
            time.sleep(0.25)
        raise RuntimeError(f"Missing marker {marker!r}. See {self.log_path}")


def make_temp_qa_properties(server_dir: Path, port: int) -> Path:
    CLIENT_TMP.mkdir(parents=True, exist_ok=True)
    lines = (server_dir / "server.properties").read_text(encoding="utf-8").splitlines()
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
    tmp_props = CLIENT_TMP / f"walk-temp-{port}.properties"
    tmp_props.write_text("\n".join(out) + "\n", encoding="utf-8")
    return tmp_props


def login(client: Connection) -> None:
    client.handshake(2)
    client.send(0, pstring(PLAYER) + offline_uuid(PLAYER).bytes)
    packet_id, payload = client.receive()
    assert packet_id == 2, (packet_id, payload[:300])
    client.send(3)
    client.send(0, pstring("en_us") + bytes([8, 0, 1, 127, 1, 0, 1, 0]))
    while True:
        packet_id, payload = client.receive()
        if packet_id == 0x0E:
            client.send(0x07, b"\x00")
        elif packet_id == 0x04:
            client.send(0x04, payload)
        elif packet_id == 0x05:
            client.send(0x05, payload)
        elif packet_id == 0x03:
            client.send(0x03)
            return
        elif packet_id == 0x02:
            raise RuntimeError(f"Configuration disconnected: {payload!r}")


def wait_for_arrival(client: Connection, sx: int, sy: int, sz: int) -> Tuple[float, float, float]:
    target = (sx >> 4, sz >> 4)
    chunk_seen = False
    position = None
    logged_in = False
    deadline = time.monotonic() + 60
    while time.monotonic() < deadline:
        packet_id, payload = client.receive()
        if packet_id == 0x41:
            body = io.BytesIO(payload)
            teleport_id = read_int(body)
            actual = struct.unpack(">ddd", body.read(24))
            client.send(0x00, varint(teleport_id))
            if abs(actual[0] - sx - 0.5) < 0.2 and abs(actual[2] - sz - 0.5) < 0.2 and abs(actual[1] - sy) < 0.2:
                position = actual
        elif packet_id == 0x27:
            if struct.unpack_from(">ii", payload) == target:
                chunk_seen = True
        elif packet_id == 0x0B:
            client.send(0x0A, struct.pack(">f", 10))
        elif packet_id == 0x26:
            client.send(0x1B, payload)
        elif packet_id == 0x2B:
            logged_in = True
        elif packet_id == 0x1C:
            raise RuntimeError(f"Play disconnected: {payload!r}")

        if chunk_seen and position is not None and logged_in:
            client.send(0x2B)
            return position
    raise RuntimeError(f"No arrival at {sx,sy,sz}: pos={position} chunk={chunk_seen} login={logged_in}")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--server-dir", type=Path, required=True)
    parser.add_argument("--port", type=int, default=25653)
    args = parser.parse_args()

    mca = load_mca_reader()
    reader = mca.MultiRegionReader(args.server_dir / "world_three_continents_outline" / "region")

    waypoints: List[Tuple[str, Tuple[int, int, int]]] = [
        ("spawn", (623, 81, 621)),
        ("hamlet_center", (685, 81, 604)),
        ("z6_waiting", (777, 81, 646)),
        ("arena_entry", (780, 81, 650)),
        ("z1_golem_center", (794, 81, 650)),
        ("z1_front_player", (787, 81, 650)),
        ("z1_los_behind", (789, 81, 659)),
        ("z2_inside_r12", (794, 81, 662)),
        ("z2_outside_r12", (794, 81, 663)),
        ("z2_1wall_start", (788, 81, 672)),
        ("z2_1wall_escape", (795, 81, 672)),
        ("z2_2wall_start", (800, 81, 668)),
        ("z2_2wall_escape_e", (805, 81, 668)),
        ("z5c_staging", (811, 81, 670)),
        ("z5c_circle_join", (811, 81, 658)),
        ("z4_dual_overlap", (812, 81, 651)),
        ("z4_escape_east", (817, 81, 651)),
        ("z4_ranged_west", (808, 81, 651)),
        ("z5a_approach", (804, 81, 650)),
        ("z5b_exit", (816, 81, 644)),
        ("z5b_corner_turn", (816, 81, 638)),
        ("z5b_ambush_start", (810, 81, 638)),
        ("z3_lane_a", (785, 81, 633)),
        ("z3_lane_b_start", (785, 81, 629)),
        ("z3_step_plus1", (793, 82, 629)),
        ("z3_step_plus2", (800, 83, 629)),
        ("z3_landing", (805, 81, 629)),
        ("z6_reset_pad", (779, 81, 645)),
        ("z6_observer_deck", (779, 82, 642)),
        ("z6_waiting_return", (777, 81, 646)),
    ]

    legs = []
    # Wrap reader so 1.5-tall blocks (*_wall, *_fence, iron_bars) are never treated as 1-block steps
    orig_is_walkable = mca.is_walkable_cell

    def strict_walkable(rdr, x, y, z):
        if not orig_is_walkable(rdr, x, y, z):
            return False
        sup = rdr.get_block_name(x, y - 1, z)
        if sup.endswith("_wall") or sup.endswith("_fence") or sup == "iron_bars":
            return False
        return True

    mca.is_walkable_cell = strict_walkable
    try:
        for (n1, p1), (n2, p2) in zip(waypoints, waypoints[1:]):
            b = (572, 480, 830, 720) if n1 in ("spawn", "hamlet_center") else (775, 625, 820, 675)
            res = mca.walkable_bfs(reader, p1, [p2], bounds=b, max_nodes=120000)
            assert res.get("found"), f"BFS failed for leg {n1} {p1} -> {n2} {p2}"
            legs.append((n1, n2, res["path"]))
    finally:
        mca.is_walkable_cell = orig_is_walkable

    tmp_props = make_temp_qa_properties(args.server_dir, args.port)
    events: List[str] = []
    log_path = CLIENT_TMP / f"paper-walk-{args.port}.log"
    qa_pdata = args.server_dir / "world_three_continents_outline" / "playerdata" / f"{offline_uuid(PLAYER)}.dat"
    qa_pdata_old = args.server_dir / "world_three_continents_outline" / "playerdata" / f"{offline_uuid(PLAYER)}.dat_old"
    for p in (qa_pdata, qa_pdata_old):
        if p.exists():
            p.unlink()

    try:
        with PaperProcess(args.server_dir, log_path, tmp_props) as paper:
            paper.wait(b"For help, type", timeout=480)
            paper.wait(b"IsekaiRpg v0.1.0 enabled", timeout=60)
            paper.send("time set 6000")
            with Connection("127.0.0.1", args.port) as client:
                login(client)
                pos = wait_for_arrival(client, 623, 81, 621)
                print(f"JOINED at {pos}", flush=True)
                paper.send(f"effect give {PLAYER} minecraft:resistance 600 4 true")
                paper.send(f"effect give {PLAYER} minecraft:saturation 600 4 true")

                lock = threading.Lock()
                running = True

                def send_pkt(pid: int, payload: bytes = b"") -> None:
                    with lock:
                        client.send(pid, payload)

                def recv_loop() -> None:
                    try:
                        while running:
                            pk, data = client.receive()
                            if pk == 0x26:
                                send_pkt(0x1B, data)
                            elif pk == 0x0B:
                                send_pkt(0x0A, struct.pack(">f", 10))
                            elif pk == 0x41:
                                body = io.BytesIO(data)
                                tid = read_int(body)
                                actual = struct.unpack(">ddd", body.read(24))
                                events.append(f"position_corrected@{actual}")
                                send_pkt(0, varint(tid))
                            elif pk == 0x1C:
                                events.append(f"disconnected:{data[:120]!r}")
                                return
                    except (OSError, EOFError):
                        pass

                t = threading.Thread(target=recv_loop, daemon=True)
                t.start()

                total_blocks = 0
                for idx, (n1, n2, path) in enumerate(legs, 1):
                    for (x1, y1, z1), (x2, y2, z2) in zip(path, path[1:]):
                        # Smoothly step in 0.5-block increments; handle +1/-1 Y steps cleanly
                        if y2 > y1:
                            send_pkt(29, struct.pack(">dddB", x1 + 0.5, float(y1) + 0.6, z1 + 0.5, 0))
                            time.sleep(0.06)
                            send_pkt(29, struct.pack(">dddB", x1 + (x2 - x1) * 0.5 + 0.5, float(y2) + 0.15, z1 + (z2 - z1) * 0.5 + 0.5, 0))
                            time.sleep(0.06)
                            send_pkt(29, struct.pack(">dddB", x2 + 0.5, float(y2), z2 + 0.5, 1))
                            time.sleep(0.08)
                        elif y2 < y1:
                            send_pkt(29, struct.pack(">dddB", x1 + (x2 - x1) * 0.5 + 0.5, float(y1), z1 + (z2 - z1) * 0.5 + 0.5, 0))
                            time.sleep(0.06)
                            send_pkt(29, struct.pack(">dddB", x2 + 0.5, float(y2), z2 + 0.5, 1))
                            time.sleep(0.08)
                        else:
                            for factor in (0.5, 1.0):
                                send_pkt(29, struct.pack(">dddB", x1 + (x2 - x1) * factor + 0.5, float(y2), z1 + (z2 - z1) * factor + 0.5, 1))
                                time.sleep(0.08)
                    total_blocks += len(path) - 1
                    gx, gy, gz = path[-1]
                    marker = f"W1_LIVE_LEG_{idx}_{n2}"
                    paper.send(
                        f"execute positioned {gx + 0.5} {gy} {gz + 0.5} if entity @a[name={PLAYER},distance=..0.5] run say {marker}"
                    )
                    paper.wait(marker.encode("ascii"), timeout=15)
                    print(f"LIVE_LEG_OK {idx:02d}/{len(legs)} {n1}->{n2} ({len(path)-1} blks, end={gx,gy,gz})", flush=True)

                running = False
                client.socket.shutdown(socket.SHUT_RDWR)
                t.join(timeout=4)

            paper.send("save-all flush")
            paper.wait(b"Saved the game", timeout=60)

        assert not events, f"Server corrections/disconnects during live walk: {events}"
        print(f"W1_LIVE_WALK_ALL_OK legs={len(legs)} total_blocks={total_blocks} server_corrections=0", flush=True)
    finally:
        if tmp_props.exists():
            tmp_props.unlink()
        for p in (qa_pdata, qa_pdata_old):
            if p.exists():
                p.unlink()


if __name__ == "__main__":
    main()
