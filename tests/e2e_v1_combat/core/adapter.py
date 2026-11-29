# -*- coding: utf-8 -*-
"""
CombatV1Adapter (ABC), LiveCombatV1Adapter, and SelfTestContractAdapter.
"""

from __future__ import annotations

import hashlib
import importlib.util
import json
import math
import os
import shutil
import socket
import subprocess
import tempfile
import threading
import time
import uuid
from abc import ABC, abstractmethod
from pathlib import Path
from typing import Any, Dict, List, Optional, Set, Tuple

from PIL import Image
import numpy as np

from .contracts import (
    CHOGOSOK_CURVED_CONTROL_THRESHOLD,
    DEFAULT_STAFF_NAMES,
    EXPECTED_SCHEMA_VERSION,
    FORBIDDEN_PORTS,
    NINE_STATS,
    SOLSAEMTTEUL_PRESERVED,
    STAGE2_MAX_BLADE_DELTA_BLOCKS,
    STAGE2_MAX_CONFIRM_TICKS_100MS,
    STAGE2_MAX_RECOVERY_UPDATES_180MS,
    V1_TARGET_PORT,
    V1_WORLD_NAME,
    W1_BOUNDS,
    W1_GOLEM_SPAWN,
    W1_WAITING_RESET_POINT,
    CombatContractWorld,
    build_synthetic_w1_world,
    control_formula,
    human_max_hp,
    load_mca_reader,
    max_defense,
    max_stamina,
    pvp_circle_radius,
    pvp_insight_stage,
    resolve_defense_hit,
)
from .models import AdapterResponse, ContractError, Verdict
from .protocol772 import (
    ACTION_MAP,
    COMBAT_CHANNEL,
    DASH_DIR_MAP,
    GESTURE_MAP,
    IN_FLAG_BACK_INPUT,
    IN_FLAG_DASH,
    IN_FLAG_DRAW,
    IN_FLAG_DRAW_TOGGLE,
    IN_FLAG_JUMP,
    IN_FLAG_ROLL,
    CombatV1PlaySession,
    encode_c2s_handshake,
    ping_status_772,
    probe_combat_v1_channel,
)
from .rubric_analyzer import evaluate_visual_rubric, generate_synthetic_rubric_fixtures
from .stage2_metrics import (
    PyClockSyncFilter,
    PyPoseReconciler,
    evaluate_blade_tip_from_pose_entry,
)

DEFAULT_WORKSPACE = Path(r"C:\Users\eerrt\OneDrive\Documents\마인크래프트")
DEFAULT_SERVER_DIR = Path(r"C:\마인크래프트 로컬\three-continents-outline-dev")
DEFAULT_SERVER_ROOT = Path(r"C:\마인크래프트 로컬")
V1_CLIENT_QA_DIR = Path(r"C:\마인크래프트 로컬\v1-client-qa")


def _file_sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while True:
            chunk = f.read(65536)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


class CombatV1Adapter(ABC):
    """Opaque-box adapter contract aligned with PROJECT.md and SCOPE.md."""

    def __enter__(self) -> "CombatV1Adapter":
        self.setup()
        return self

    def __exit__(self, *_args: Any) -> None:
        self.teardown()

    @abstractmethod
    def setup(self) -> None:
        ...

    @abstractmethod
    def teardown(self) -> None:
        ...

    @abstractmethod
    def check_sync_metrics(
        self,
        *,
        scenario: str = "baseline",
        simulated_rtt_ms: int = 0,
        jitter_ms: int = 0,
        schema_version: Optional[int] = None,
        duplicate_seq: bool = False,
    ) -> AdapterResponse:
        ...

    @abstractmethod
    def submit_input_frame(
        self,
        *,
        player_id: str = "tester",
        seq: int = 1,
        episode_gen_id: Optional[int] = None,
        movement_mask: int = 0,
        dash_dir: Optional[str] = None,
        jump_hold_ticks: int = 0,
        speed_gear_cmd: Optional[int] = None,
        power_gear_cmd: Optional[int] = None,
        attack_action: str = "NONE",
        mouse_curve_delta_yaw: float = 0.0,
        mouse_curve_delta_pitch: float = 0.0,
        skill_gesture_dir: Optional[str] = None,
        draw_sheathe_toggle: bool = False,
        rebound_input_meta: Optional[Dict[str, Any]] = None,
    ) -> AdapterResponse:
        ...

    @abstractmethod
    def query_combat_state(
        self,
        *,
        player_id: str = "tester",
        target_uuid: Optional[str] = None,
    ) -> AdapterResponse:
        ...

    @abstractmethod
    def spawn_golem(
        self,
        *,
        method: str = "egg",
        caller_id: str = "tester",
        location: Optional[Tuple[float, float, float]] = None,
        is_op: bool = True,
        world_name: Optional[str] = None,
        expect_consume_egg: Optional[bool] = None,
        gamemode: str = "SURVIVAL",
    ) -> AdapterResponse:
        ...

    @abstractmethod
    def trigger_golem_pattern(
        self,
        *,
        pattern_id: str = "HAMLET_GOLEM_FRONT_SMASH",
        player_id: str = "tester",
        golem_options: Optional[Dict[str, Any]] = None,
        player_action: Optional[Dict[str, Any]] = None,
    ) -> AdapterResponse:
        ...

    @abstractmethod
    def spawn_humanoid_opponent(
        self,
        *,
        opponent_id: str = "bot_1",
        stats: Optional[Dict[str, float]] = None,
        scripted_sequence: Optional[List[Dict[str, Any]]] = None,
        location: Optional[Tuple[float, float, float]] = None,
        party_id: Optional[str] = None,
    ) -> AdapterResponse:
        ...

    @abstractmethod
    def query_pvp_circle(
        self,
        *,
        circle_id: Optional[str] = None,
        player_id: str = "tester",
        action: Optional[str] = None,
        payload: Optional[Dict[str, Any]] = None,
    ) -> AdapterResponse:
        ...

    @abstractmethod
    def query_insight_view(
        self,
        *,
        observer_id: str = "tester",
        target_id: str = "bot_1",
        observer_insight: Optional[float] = None,
    ) -> AdapterResponse:
        ...

    @abstractmethod
    def fire_ranged_pvp(
        self,
        *,
        attacker_id: str = "tester",
        target_id: str = "bot_1",
        distance_blocks: float = 10.0,
        flight_ticks: int = 10,
        end_circle_before_impact: bool = False,
        pause_circle_before_impact: bool = False,
    ) -> AdapterResponse:
        ...

    @abstractmethod
    def use_non_combat_item(
        self,
        *,
        player_id: str = "tester",
        item_id: str = "BREAD",
    ) -> AdapterResponse:
        ...

    @abstractmethod
    def v1_tool_action(
        self,
        *,
        action: str,
        caller_id: str = "tester",
        is_op: bool = True,
        world_name: str = V1_WORLD_NAME,
        target_port: int = V1_TARGET_PORT,
        payload: Optional[Dict[str, Any]] = None,
    ) -> AdapterResponse:
        ...

    @abstractmethod
    def query_w1_world(self, *, zone: str = "all") -> AdapterResponse:
        ...

    @abstractmethod
    def check_preservation(self) -> AdapterResponse:
        ...

    @abstractmethod
    def capture_or_load_screenshot(
        self,
        *,
        scenario_id: str,
        view_spec: Optional[Dict[str, Any]] = None,
    ) -> AdapterResponse:
        ...

    @abstractmethod
    def run_visual_rubric(
        self,
        *,
        image_path: Path,
        scenario_id: str,
        expected_profile: Dict[str, Any],
    ) -> AdapterResponse:
        ...


# ---------------------------------------------------------------------------
# LiveCombatV1Adapter (Real V1 Server / World / Plugin / Client Checks)
# ---------------------------------------------------------------------------

class LiveCombatV1Adapter(CombatV1Adapter):
    """
    Executes real opaque-box checks against V1 (127.0.0.1:25567,
    three-continents-outline-dev, world_three_continents_outline, plugin/, v1-client-qa).
    Never fakes PASS when M1-M5 features are absent, and preserves disk server.properties
    and archived player data cleanly across managed QA runs.
    """

    QA_TESTER_USER = "E2ETester"
    QA_NONOP_USER = "E2ENonOp"

    def __init__(
        self,
        *,
        host: str = "127.0.0.1",
        port: int = V1_TARGET_PORT,
        workspace: Path = DEFAULT_WORKSPACE,
        server_dir: Path = DEFAULT_SERVER_DIR,
        server_root: Path = DEFAULT_SERVER_ROOT,
        screenshots_dir: Optional[Path] = None,
        capture_live_screenshots: bool = False,
    ) -> None:
        if int(port) in FORBIDDEN_PORTS:
            raise ContractError(
                f"Forbidden port {port}: must never target {sorted(FORBIDDEN_PORTS)}"
            )
        self.host = host
        self.port = int(port)
        self.workspace = Path(workspace)
        self.server_dir = Path(server_dir)
        self.server_root = Path(server_root)
        self.screenshots_dir = Path(screenshots_dir) if screenshots_dir else (self.workspace / "work" / "v1-qa" / "screenshots")
        self.capture_live_screenshots = capture_live_screenshots
        self._probe_cache = None

        self._sessions: Dict[str, CombatV1PlaySession] = {}
        self._managed_proc: Optional[subprocess.Popen[str]] = None
        self._stdout_thread: Optional[threading.Thread] = None
        self._stdout_lines: List[str] = []
        self._stdout_lock = threading.Lock()
        self._qa_tmp_dir: Optional[Path] = None
        self._ops_snapshot: Optional[bytes] = None
        self._usercache_snapshot: Optional[bytes] = None
        self._tracked_dirs_before: Dict[Path, Set[str]] = {}
        self._aliases: Dict[str, str] = {}
        self._last_circle_id: Optional[int] = None
        self._circle_aliases: Dict[str, int] = {}
        self._episode_gen_id: int = 1
        self._seq_counter: int = 1

    def _find_java_exe(self) -> str:
        user_profile = Path(os.environ.get("USERPROFILE", str(Path.home())))
        cand = (
            user_profile
            / "AppData"
            / "Local"
            / "Packages"
            / "Microsoft.4297127D64EC6_8wekyb3d8bbwe"
            / "LocalCache"
            / "Local"
            / "runtime"
            / "java-runtime-delta"
            / "windows-x64"
            / "java-runtime-delta"
            / "bin"
            / "java.exe"
        )
        if cand.is_file():
            return str(cand)
        java_home = os.environ.get("JAVA_HOME")
        if java_home:
            jh = Path(java_home) / "bin" / ("java.exe" if os.name == "nt" else "java")
            if jh.is_file():
                return str(jh)
        which_java = shutil.which("java")
        if which_java:
            return which_java
        raise RuntimeError("Java 21 runtime not found for managed V1 server boot")

    def _scratch_tmp(self) -> Path:
        if self._qa_tmp_dir is None:
            app_tmp = (
                Path(os.environ.get("USERPROFILE", str(Path.home())))
                / ".gemini"
                / "antigravity"
                / "scratch"
                / "teamwork_tmp"
                / f"e2e_v1_live_{os.getpid()}"
            )
            app_tmp.mkdir(parents=True, exist_ok=True)
            self._qa_tmp_dir = app_tmp
        return self._qa_tmp_dir

    def _tracked_qa_player_dirs(self) -> List[Path]:
        world_dir = self.server_dir / V1_WORLD_NAME
        return [
            self.server_dir / "plugins" / "IsekaiRpg" / "players",
            self.server_dir / "plugins" / "IsekaiRpg" / "v1-trial" / "players",
            world_dir / "playerdata",
            world_dir / "stats",
            world_dir / "advancements",
        ]

    def _snapshot_disk_state(self) -> None:
        ops_path = self.server_dir / "ops.json"
        self._ops_snapshot = ops_path.read_bytes() if ops_path.is_file() else None
        uc_path = self.server_dir / "usercache.json"
        self._usercache_snapshot = uc_path.read_bytes() if uc_path.is_file() else None
        self._tracked_dirs_before = {}
        for d in self._tracked_qa_player_dirs():
            if d.is_dir():
                self._tracked_dirs_before[d] = {p.name for p in d.iterdir()}
            else:
                self._tracked_dirs_before[d] = set()

    def _restore_disk_state(self) -> None:
        ops_path = self.server_dir / "ops.json"
        if self._ops_snapshot is not None:
            ops_path.write_bytes(self._ops_snapshot)
        uc_path = self.server_dir / "usercache.json"
        if self._usercache_snapshot is not None:
            uc_path.write_bytes(self._usercache_snapshot)
        for d, before_names in self._tracked_dirs_before.items():
            if not d.is_dir():
                continue
            for p in list(d.iterdir()):
                if p.name not in before_names:
                    try:
                        if p.is_dir():
                            shutil.rmtree(p, ignore_errors=True)
                        else:
                            p.unlink(missing_ok=True)
                    except OSError:
                        pass

    def _pump_stdout(self, proc: subprocess.Popen[str]) -> None:
        assert proc.stdout is not None
        try:
            for line in proc.stdout:
                with self._stdout_lock:
                    self._stdout_lines.append(line.rstrip("\r\n"))
                    if len(self._stdout_lines) > 2000:
                        self._stdout_lines = self._stdout_lines[-1000:]
        except Exception:
            pass

    def _send_console(self, cmd: str) -> None:
        if self._managed_proc is not None and self._managed_proc.stdin is not None and self._managed_proc.poll() is None:
            try:
                self._managed_proc.stdin.write(cmd.rstrip("\n") + "\n")
                self._managed_proc.stdin.flush()
            except OSError:
                pass

    def _is_session_lock_held(self) -> bool:
        lock_file = self.server_dir / V1_WORLD_NAME / "session.lock"
        if not lock_file.is_file():
            return False
        if os.name == "nt":
            import msvcrt
            try:
                with lock_file.open("r+b") as fh:
                    msvcrt.locking(fh.fileno(), msvcrt.LK_NBLCK, 1)
                    msvcrt.locking(fh.fileno(), msvcrt.LK_UNLCK, 1)
                    return False
            except OSError:
                return True
        return False

    def setup(self) -> None:
        self._probe_cache = None
        self._aliases.clear()
        self._last_circle_id = None
        self._circle_aliases.clear()
        self._episode_gen_id = 1
        self._seq_counter = 1

        # Check if server is already listening before starting a managed JVM
        up, _, _ = ping_status_772(self.host, self.port, timeout=1.0)
        if not up and (self.server_dir / "paper-1.21.8-60.jar").is_file() and (self.server_dir / "server.properties").is_file():
            if self._is_session_lock_held():
                for _ in range(20):
                    if not self._is_session_lock_held():
                        break
                    time.sleep(0.5)
            self._snapshot_disk_state()

            raw_props = (self.server_dir / "server.properties").read_text(encoding="utf-8", errors="replace").splitlines()
            qa_lines: List[str] = []
            saw_online = False
            saw_secure = False
            for ln in raw_props:
                stripped = ln.strip()
                if stripped.startswith("online-mode="):
                    qa_lines.append("online-mode=false")
                    saw_online = True
                elif stripped.startswith("enforce-secure-profile="):
                    qa_lines.append("enforce-secure-profile=false")
                    saw_secure = True
                else:
                    qa_lines.append(ln)
            if not saw_online:
                qa_lines.append("online-mode=false")
            if not saw_secure:
                qa_lines.append("enforce-secure-profile=false")

            tmp_props = self._scratch_tmp() / "qa_server.properties"
            tmp_props.write_text("\n".join(qa_lines) + "\n", encoding="utf-8")

            java_exe = self._find_java_exe()
            cmd = [
                java_exe,
                "-Xms512M",
                "-Xmx3G",
                "-jar",
                "paper-1.21.8-60.jar",
                "--config",
                str(tmp_props),
                "--nogui",
            ]
            self._stdout_lines.clear()
            self._managed_proc = subprocess.Popen(
                cmd,
                cwd=str(self.server_dir),
                stdin=subprocess.PIPE,
                stdout=subprocess.PIPE,
                stderr=subprocess.STDOUT,
                text=True,
                encoding="utf-8",
                errors="replace",
            )
            self._stdout_thread = threading.Thread(target=self._pump_stdout, args=(self._managed_proc,), daemon=True)
            self._stdout_thread.start()

            deadline = time.monotonic() + 90.0
            ready = False
            while time.monotonic() < deadline:
                if self._managed_proc.poll() is not None:
                    break
                with self._stdout_lock:
                    done_seen = any("Done (" in l and "For help" in l for l in self._stdout_lines)
                if done_seen:
                    p_ok, _, _ = ping_status_772(self.host, self.port, timeout=1.0)
                    if p_ok:
                        ready = True
                        break
                time.sleep(0.5)

            if not ready:
                tail = "\n".join(self._stdout_lines[-30:])
                self.teardown()
                raise RuntimeError(f"Managed Paper V1 server failed to become ready on {self.host}:{self.port}:\n{tail}")

            self._send_console(f"op {self.QA_TESTER_USER}")
            self._send_console(f"deop {self.QA_NONOP_USER}")
            self._send_console("gamerule mobGriefing false")
            self._send_console("gamerule doDaylightCycle false")
            self._send_console("time set 6000")
            time.sleep(0.8)

        try:
            # Warm probe + persistent sessions
            probe = probe_combat_v1_channel(self.host, self.port)
            self._probe_cache = probe
            if probe.reachable and probe.combat_channel_registered and not probe.online_mode_blocked:
                self._ensure_session("tester")
                self._ensure_session("non_op")
        except Exception:
            self.teardown()
            raise

    def teardown(self) -> None:
        for sess in list(self._sessions.values()):
            try:
                sess.close()
            except Exception:
                pass
        self._sessions.clear()

        if self._managed_proc is not None:
            try:
                if self._managed_proc.poll() is None:
                    self._send_console(f"deop {self.QA_TESTER_USER}")
                    self._send_console("gamerule mobGriefing true")
                    self._send_console("gamerule doDaylightCycle true")
                    self._send_console("save-all")
                    self._send_console("stop")
                    try:
                        self._managed_proc.wait(timeout=30.0)
                    except subprocess.TimeoutExpired:
                        self._managed_proc.terminate()
                        try:
                            self._managed_proc.wait(timeout=8.0)
                        except subprocess.TimeoutExpired:
                            self._managed_proc.kill()
                            self._managed_proc.wait(timeout=5.0)
            finally:
                self._managed_proc = None
                for _ in range(30):
                    if not self._is_session_lock_held():
                        break
                    time.sleep(0.25)
                self._restore_disk_state()

        if self._qa_tmp_dir is not None and self._qa_tmp_dir.exists():
            shutil.rmtree(self._qa_tmp_dir, ignore_errors=True)
            self._qa_tmp_dir = None

        self._probe_cache = None
        self._aliases.clear()

    def _ensure_session(self, role: str = "tester") -> CombatV1PlaySession:
        key = "non_op" if role == "non_op" else "tester"
        sess = self._sessions.get(key)
        if sess is not None and sess.connected:
            return sess
        username = self.QA_NONOP_USER if key == "non_op" else self.QA_TESTER_USER
        sess = CombatV1PlaySession(self.host, self.port, username, timeout=6.0)
        sess.connect()
        hs = sess.handshake(schema_version=EXPECTED_SCHEMA_VERSION, timeout=5.0)
        if hs is None or not hs.get("accepted"):
            sess.close()
            raise RuntimeError(f"Combat handshake rejected for {username}: {hs}")
        self._episode_gen_id = int(hs.get("episodeGenId", self._episode_gen_id))
        self._sessions[key] = sess
        # Reset non-OP into W1 cleanly and ensure OP tester is in W1 survival
        if key == "tester" and self._managed_proc is not None:
            self._send_console(f"gamemode survival {self.QA_TESTER_USER}")
            self._send_console(f"execute in minecraft:{V1_WORLD_NAME} run tp {self.QA_TESTER_USER} 777.5 81.0 646.5 -90 0")
            time.sleep(0.25)
        elif key == "non_op" and self._managed_proc is not None:
            self._send_console(f"execute in minecraft:{V1_WORLD_NAME} run tp {self.QA_NONOP_USER} 777.5 81.0 646.5 -90 0")
            time.sleep(0.2)
        return sess

    def _qa_call(
        self,
        action_id: str,
        *,
        role: str = "tester",
        target_uuid: Optional[str] = None,
        key: str = "",
        numeric_value: float = 0.0,
        string_value: str = "",
        bool_value: bool = False,
        timeout: float = 5.0,
    ) -> Tuple[Dict[str, Any], Optional[Dict[str, Any]]]:
        sess = self._ensure_session(role)
        uid_obj = uuid.UUID(target_uuid) if target_uuid else None
        ack = sess.send_tool_action(
            action_id=action_id,
            target_id=uid_obj,
            key=key,
            numeric_value=numeric_value,
            string_value=string_value,
            bool_value=bool_value,
            timeout=timeout,
        )
        if ack is None:
            raise TimeoutError(f"No 0x89 ToolAck received for {action_id}")
        self._episode_gen_id = int(ack.get("episodeGenId", self._episode_gen_id))
        parsed: Optional[Dict[str, Any]] = None
        detail = str(ack.get("detail", ""))
        if detail.startswith("{"):
            try:
                parsed = json.loads(detail)
            except ValueError:
                parsed = None
        return ack, parsed

    def _resolve_target_uuid(self, actor_id: Optional[str]) -> Optional[str]:
        if not actor_id or actor_id in ("tester", "player", "self"):
            return None
        if actor_id in self._aliases:
            return self._aliases[actor_id]
        # Auto-spawn real headless HumanoidPvpOpponentService NPC for virtual QA aliases
        _, parsed = self._qa_call(
            "QA_SPAWN_HUMANOID",
            string_value=json.dumps({"alias": actor_id, "role": "PRIMARY" if actor_id == "bot_1" else "AUX"}),
        )
        if parsed and parsed.get("spawned") and parsed.get("opponentId"):
            self._aliases[actor_id] = str(parsed["opponentId"])
            return self._aliases[actor_id]
        return None

    def _load_net_proxy_cls(self):
        proxy_path = self.workspace / "tests" / "stage2_sync" / "net_proxy.py"
        spec = importlib.util.spec_from_file_location("_ro_stage2_net_proxy", str(proxy_path))
        if spec is None or spec.loader is None:
            raise RuntimeError(f"Cannot load TcpDelayProxy from {proxy_path}")
        mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(mod)
        return mod.TcpDelayProxy

    def _get_probe(self):
        if self._probe_cache is None:
            self._probe_cache = probe_combat_v1_channel(self.host, self.port)
        return self._probe_cache

    def _read_server_props(self) -> Dict[str, str]:
        props_path = self.server_dir / "server.properties"
        out: Dict[str, str] = {}
        if not props_path.is_file():
            return out
        for line in props_path.read_text(encoding="utf-8", errors="replace").splitlines():
            line = line.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            k, v = line.split("=", 1)
            out[k.strip()] = v.strip()
        return out

    def _check_v1_deployment_ready(self) -> Tuple[bool, Verdict, str, Dict[str, Any]]:
        plugins_dir = self.server_dir / "plugins"
        preferred_jar = plugins_dir / "IsekaiRpg-0.1.0.jar"
        if preferred_jar.is_file():
            jar_path: Optional[Path] = preferred_jar
        else:
            candidates = sorted(plugins_dir.glob("IsekaiRpg-*.jar")) if plugins_dir.is_dir() else []
            jar_path = candidates[0] if candidates else None
        cfg_path = plugins_dir / "IsekaiRpg" / "config.yml"
        props = self._read_server_props()
        jar_exists = jar_path is not None and jar_path.is_file()
        evidence: Dict[str, Any] = {
            "jar_exists": jar_exists,
            "jar_path": str(jar_path) if jar_path else None,
            "config_exists": cfg_path.is_file(),
            "difficulty": props.get("difficulty"),
            "gamemode": props.get("gamemode"),
            "online_mode": props.get("online-mode"),
            "level_name": props.get("level-name"),
        }
        if not jar_exists:
            return (
                False,
                Verdict.BLOCKED_UNIMPLEMENTED,
                f"V1 plugin JAR not deployed under {plugins_dir} (expected IsekaiRpg-*.jar)",
                evidence,
            )
        probe = self._get_probe()
        evidence["probe"] = {
            "reachable": probe.reachable,
            "protocol_ok": probe.protocol_ok,
            "online_mode_blocked": probe.online_mode_blocked,
            "combat_channel_registered": probe.combat_channel_registered,
            "detail": probe.detail,
        }
        if not probe.reachable:
            return False, Verdict.BLOCKED_UNIMPLEMENTED, probe.detail, evidence
        if probe.online_mode_blocked or not probe.combat_channel_registered:
            return False, Verdict.BLOCKED_UNIMPLEMENTED, probe.detail, evidence
        return True, Verdict.PASS, "V1 deployment and isekai:combat_v1 channel active", evidence

    def check_sync_metrics(
        self,
        *,
        scenario: str = "baseline",
        simulated_rtt_ms: int = 0,
        jitter_ms: int = 0,
        schema_version: Optional[int] = None,
        duplicate_seq: bool = False,
    ) -> AdapterResponse:
        ok, verdict, detail, evidence = self._check_v1_deployment_ready()
        if not ok:
            return AdapterResponse(verdict=verdict, detail=detail, evidence=evidence)

        ver = EXPECTED_SCHEMA_VERSION if schema_version is None else int(schema_version)
        if ver != EXPECTED_SCHEMA_VERSION:
            probe_sess = CombatV1PlaySession(self.host, self.port, "E2EProbeSchema", timeout=5.0)
            try:
                probe_sess.connect()
                hs = probe_sess.handshake(schema_version=ver, timeout=4.0)
            finally:
                probe_sess.close()
            accepted = bool(hs and hs.get("accepted"))
            return AdapterResponse(
                verdict=Verdict.FAIL if accepted else Verdict.PASS,
                data={"accepted": accepted, "reason": "SCHEMA_VERSION_MISMATCH", "schema_version": ver, "handshake": hs},
                detail="Live server rejected mismatched schemaVersion" if not accepted else f"Server accepted mismatched schemaVersion {ver}",
            )

        one_way = max(0.0, simulated_rtt_ms / 2.0)
        proxy = None
        sess = None
        try:
            if simulated_rtt_ms > 0 or jitter_ms > 0:
                TcpDelayProxy = self._load_net_proxy_cls()
                proxy = TcpDelayProxy(
                    listen_host="127.0.0.1",
                    listen_port=0,
                    target_host=self.host,
                    target_port=self.port,
                    c2s_delay_ms=one_way,
                    s2c_delay_ms=one_way,
                    jitter_ms=float(jitter_ms),
                )
                proxy.start()
                proxy_port = proxy._server_sock.getsockname()[1]
                probe_name = f"E2ENet{simulated_rtt_ms}_{jitter_ms}"[:16]
                sess = CombatV1PlaySession("127.0.0.1", proxy_port, probe_name, timeout=8.0)
                sess.connect()
                hs = sess.handshake(schema_version=EXPECTED_SCHEMA_VERSION, timeout=5.0)
                if not hs or not hs.get("accepted"):
                    return AdapterResponse(verdict=Verdict.FAIL, detail=f"Proxy handshake failed: {hs}")
                target_uuid = str(offline_uuid(probe_name)) if "offline_uuid" in globals() else None
            else:
                sess = self._ensure_session("tester")
                target_uuid = self._resolve_target_uuid("tester")

            from .protocol772 import offline_uuid as _offline_uuid
            if target_uuid is None:
                target_uuid = str(_offline_uuid(sess.username))

            _, st_pre = self._qa_call("QA_QUERY_FULL_STATE", target_uuid=target_uuid)
            st_pre = st_pre or {}
            if (
                st_pre.get("swingLocked")
                or int(st_pre.get("swingLockTicks", 0)) > 0
                or int(st_pre.get("actionPauseTicks", 0)) > 0
                or int(st_pre.get("deflectedRecoveryTicks", 0)) > 0
            ):
                self._qa_call("QA_ADVANCE_TICKS", numeric_value=14.0)
                _, st_pre = self._qa_call("QA_QUERY_FULL_STATE", target_uuid=target_uuid)
                st_pre = st_pre or {}
            last_proc = int(st_pre.get("lastProcessedSeq", 0))
            sess._next_input_seq = max(int(sess._next_input_seq), last_proc + 1)
            cur_ep = int(st_pre.get("episodeGenId", self._episode_gen_id))
            if not st_pre.get("weaponDrawn", False):
                draw_seq = sess.next_input_seq()
                pong_d = sess.clock_ping(ping_seq=1, client_tick=0, timeout=5.0)
                est_draw = int(pong_d["serverTick"]) if pong_d else int(st_pre.get("tick", 1))
                sess.send_input_and_wait_snapshot(
                    seq=draw_seq,
                    episode_gen_id=cur_ep,
                    est_server_tick=est_draw,
                    flags=IN_FLAG_DRAW,
                    timeout=5.0,
                )
                for _ in range(12):
                    time.sleep(0.06)
                    _, st_pre = self._qa_call("QA_QUERY_FULL_STATE", target_uuid=target_uuid)
                    if st_pre and st_pre.get("weaponDrawn") and not st_pre.get("swingLocked") and int(st_pre.get("swingLockTicks", 0)) == 0:
                        break

            for _ in range(15):
                _, st_pre = self._qa_call("QA_QUERY_FULL_STATE", target_uuid=target_uuid)
                if st_pre and not st_pre.get("swingLocked") and int(st_pre.get("swingLockTicks", 0)) == 0:
                    break
                time.sleep(0.06)
            st_pre = st_pre or {}
            cur_ep = int(st_pre.get("episodeGenId", self._episode_gen_id))
            sess._next_input_seq = max(int(sess._next_input_seq), int(st_pre.get("lastProcessedSeq", 0)) + 1)

            clock_filter = PyClockSyncFilter()
            last_pong: Optional[Dict[str, Any]] = None
            for ping_i in range(6):
                t0 = time.monotonic_ns()
                pong = sess.clock_ping(ping_seq=ping_i + 1, client_tick=ping_i, timeout=5.0)
                t1 = time.monotonic_ns()
                if pong is None:
                    return AdapterResponse(verdict=Verdict.FAIL, detail="No 0x82 S2cClockPong from live server")
                clock_filter.on_pong(t0, t1, int(pong["serverTick"]))
                last_pong = pong
                time.sleep(0.083)

            swing_seq = sess.next_input_seq()
            est_srv_tick = clock_filter.predicted_arrival_server_tick(time.monotonic_ns())
            if est_srv_tick <= 0 and last_pong is not None:
                est_srv_tick = int(last_pong["serverTick"]) + max(1, round(one_way / 50.0))

            telemetry = sess.collect_swing_telemetry(
                seq=swing_seq,
                episode_gen_id=cur_ep,
                est_server_tick=est_srv_tick,
                attack_action=1,
                flags=0,
                duration_sec=0.85,
                timeout=5.0,
            )
            snap = telemetry.get("snap")
            debug_states: List[Dict[str, Any]] = telemetry.get("debug_states") or []
            pose_frames: List[Dict[str, Any]] = telemetry.get("pose_frames") or []
            if snap is None:
                return AdapterResponse(verdict=Verdict.FAIL, detail="Missing 0x83 combat snapshot during live swing telemetry")

            # Pair 0x85 S2cDebugBladeState with 0x84 S2cPoseStream at identical serverTick
            pose_by_tick: Dict[int, Dict[str, Any]] = {}
            for p_pkt in pose_frames:
                st_tick = int(p_pkt.get("serverTick", -1))
                for ent in p_pkt.get("entries") or []:
                    if ent.get("entityUuid") == target_uuid or (target_uuid is None and int(ent.get("skeletonType", 0)) == 0):
                        pose_by_tick[st_tick] = ent
                        break

            blade_deltas: List[float] = []
            for dbg in debug_states:
                dtick = int(dbg.get("serverTick", -2))
                pent = pose_by_tick.get(dtick)
                if pent is None:
                    continue
                px, py, pz = evaluate_blade_tip_from_pose_entry(pent)
                sx, sy, sz = dbg["tip"]
                blade_deltas.append(math.sqrt((px - sx) ** 2 + (py - sy) ** 2 + (pz - sz) ** 2))

            matched_pose_pairs = len(blade_deltas)
            blade_delta = round(max(blade_deltas), 6) if blade_deltas else 999.0

            if debug_states:
                first_dbg_tick = min(int(d["serverTick"]) for d in debug_states)
                confirm_ticks = abs(first_dbg_tick - int(est_srv_tick))
            else:
                confirm_ticks = abs(int(snap["serverTick"]) - int(est_srv_tick))

            recovery_updates = PyPoseReconciler.measure_reconcile_updates(pose_frames, target_uuid)
            channel_registered = COMBAT_CHANNEL in sess.registered_channels
            compressed_transport = sess.compression_threshold >= 0

            dup_dmg = 0
            dup_reject_reason = None
            if duplicate_seq:
                for _ in range(15):
                    _, st_dup = self._qa_call("QA_QUERY_FULL_STATE", target_uuid=target_uuid)
                    if st_dup and not st_dup.get("swingLocked") and int(st_dup.get("swingLockTicks", 0)) == 0:
                        break
                    time.sleep(0.06)
                _, st_dup = self._qa_call("QA_QUERY_FULL_STATE", target_uuid=target_uuid)
                ep_gen = int((st_dup or {}).get("episodeGenId", cur_ep))
                sess._next_input_seq = max(int(sess._next_input_seq), int((st_dup or {}).get("lastProcessedSeq", 0)) + 1)
                seq_val = sess.next_input_seq()
                est_dup = clock_filter.predicted_arrival_server_tick(time.monotonic_ns())
                s_a, _ = sess.send_input_and_wait_snapshot(
                    seq=seq_val,
                    episode_gen_id=ep_gen,
                    est_server_tick=est_dup,
                    attack_action=1,
                    timeout=5.0,
                )
                _, res_a = self._qa_call(
                    "QA_QUERY_INPUT_RESULT",
                    target_uuid=target_uuid,
                    string_value=json.dumps({"action": "SLASH", "sentSeq": seq_val, "sentEpisodeGenId": ep_gen}),
                )
                atk_a = int((res_a or {}).get("attackId", 0))
                s_b, _ = sess.send_input_and_wait_snapshot(
                    seq=seq_val,
                    episode_gen_id=ep_gen,
                    est_server_tick=est_dup,
                    attack_action=1,
                    timeout=5.0,
                )
                _, res_b = self._qa_call(
                    "QA_QUERY_INPUT_RESULT",
                    target_uuid=target_uuid,
                    string_value=json.dumps({"action": "SLASH", "sentSeq": seq_val, "sentEpisodeGenId": ep_gen}),
                )
                res_b = res_b or {}
                atk_b = int(res_b.get("attackId", 0))
                dup_reject_reason = res_b.get("rejectReason")
                if s_a is None or s_b is None or (atk_b != 0 and atk_b != atk_a) or dup_reject_reason != "DUPLICATE_SEQ":
                    dup_dmg = 1

            data = {
                "scenario": scenario,
                "schema_version": ver,
                "blade_delta_blocks": blade_delta,
                "confirm_ticks": confirm_ticks,
                "recovery_updates": recovery_updates,
                "duplicate_damage": dup_dmg,
                "duplicate_reject_reason": dup_reject_reason,
                "matched_pose_pairs": matched_pose_pairs,
                "debug_state_count": len(debug_states),
                "pose_frame_count": len(pose_frames),
                "min_rtt_ms": round(clock_filter.min_rtt_ms, 3),
                "median_rtt_ms": round(clock_filter.median_rtt_ms, 3),
                "channel_registered": channel_registered,
                "compressed_transport": compressed_transport,
                "compression_threshold": sess.compression_threshold,
            }
            passed = (
                channel_registered
                and compressed_transport
                and matched_pose_pairs > 0
                and blade_delta <= STAGE2_MAX_BLADE_DELTA_BLOCKS
                and (simulated_rtt_ms > 100 or confirm_ticks <= STAGE2_MAX_CONFIRM_TICKS_100MS)
                and confirm_ticks <= STAGE2_MAX_RECOVERY_UPDATES_180MS
                and recovery_updates <= STAGE2_MAX_RECOVERY_UPDATES_180MS
                and dup_dmg == 0
            )
            return AdapterResponse(
                verdict=Verdict.PASS if passed else Verdict.FAIL,
                data=data,
                detail="Live Stage 2 sync & Protocol 772 telemetry verified" if passed else f"Live Stage 2 telemetry out of bounds: {data}",
                evidence=data,
            )
        finally:
            if sess is not None and sess not in self._sessions.values():
                try:
                    sess.close()
                except Exception:
                    pass
            if proxy is not None:
                try:
                    proxy.stop()
                except Exception:
                    pass

    def submit_input_frame(
        self,
        *,
        player_id: str = "tester",
        seq: int = 1,
        episode_gen_id: Optional[int] = None,
        movement_mask: int = 0,
        dash_dir: Optional[str] = None,
        jump_hold_ticks: int = 0,
        speed_gear_cmd: Optional[int] = None,
        power_gear_cmd: Optional[int] = None,
        attack_action: str = "NONE",
        mouse_curve_delta_yaw: float = 0.0,
        mouse_curve_delta_pitch: float = 0.0,
        skill_gesture_dir: Optional[str] = None,
        draw_sheathe_toggle: bool = False,
        rebound_input_meta: Optional[Dict[str, Any]] = None,
    ) -> AdapterResponse:
        ok, verdict, detail, evidence = self._check_v1_deployment_ready()
        if not ok:
            return AdapterResponse(verdict=verdict, detail=detail, evidence=evidence)

        sess = self._ensure_session("tester")
        _, pre = self._qa_call("QA_QUERY_FULL_STATE")
        if not pre:
            return AdapterResponse(verdict=Verdict.ERROR, detail="QA_QUERY_FULL_STATE returned no JSON")

        cur_ep = int(pre.get("episodeGenId", self._episode_gen_id))
        cur_tick = int(pre.get("tick", 0))
        cur_speed = int(pre.get("speedGear", 0))
        cur_power = int(pre.get("powerGear", 0))
        prev_atk_id = int(pre.get("activeAttackId", 0))
        was_drawn = bool(pre.get("weaponDrawn", True))

        send_ep = cur_ep if episode_gen_id is None else int(episode_gen_id)
        if attack_action.upper() != "NONE":
            if draw_sheathe_toggle and not was_drawn and send_ep == cur_ep:
                sess.send_input_and_wait_snapshot(
                    seq=int(seq) + 100000,
                    episode_gen_id=send_ep,
                    est_server_tick=cur_tick + 1,
                    flags=IN_FLAG_DRAW_TOGGLE,
                    timeout=5.0,
                )
                self._qa_call("QA_ADVANCE_TICKS", numeric_value=16.0)
                _, pre = self._qa_call("QA_QUERY_FULL_STATE")
                pre = pre or {}
                cur_tick = int(pre.get("tick", cur_tick))
                cur_speed = int(pre.get("speedGear", cur_speed))
                cur_power = int(pre.get("powerGear", cur_power))
                prev_atk_id = int(pre.get("activeAttackId", 0))
                was_drawn = bool(pre.get("weaponDrawn", True))
            for _wait_i in range(4):
                if (
                    (prev_atk_id != 0 or pre.get("swingLocked", False))
                    and not pre.get("criticallyStaggered", False)
                    and int(pre.get("actionPauseTicks", 0)) == 0
                    and int(pre.get("deflectedRecoveryTicks", 0)) == 0
                ):
                    self._qa_call("QA_ADVANCE_TICKS", numeric_value=12.0)
                    _, pre = self._qa_call("QA_QUERY_FULL_STATE")
                    pre = pre or {}
                    cur_tick = int(pre.get("tick", cur_tick))
                    cur_speed = int(pre.get("speedGear", cur_speed))
                    cur_power = int(pre.get("powerGear", cur_power))
                    prev_atk_id = int(pre.get("activeAttackId", 0))
                    was_drawn = bool(pre.get("weaponDrawn", True))
                else:
                    break

        # The wire protocol carries gear *deltas*; the server applies a delta on top of any pending buffered
        # target (GearStaminaService: base = bufGear >= 0 ? bufGear : gear). Compute the delta against that
        # same base so an absolute target request maps to the intended latest target.
        buf_spd = pre.get("bufferedSpeedGear")
        buf_pwr = pre.get("bufferedPowerGear")
        base_speed = int(buf_spd) if isinstance(buf_spd, (int, float)) and int(buf_spd) >= 0 else cur_speed
        base_power = int(buf_pwr) if isinstance(buf_pwr, (int, float)) and int(buf_pwr) >= 0 else cur_power
        spd_delta = (int(speed_gear_cmd) - base_speed) if speed_gear_cmd is not None else 0
        pwr_delta = (int(power_gear_cmd) - base_power) if power_gear_cmd is not None else 0

        atk_code = ACTION_MAP.get(attack_action.upper(), 0)
        dash_code = DASH_DIR_MAP.get((dash_dir or "NONE").upper(), 0)
        gest_code = GESTURE_MAP.get((skill_gesture_dir or "NONE").upper(), 0)

        flags = 0
        if draw_sheathe_toggle and attack_action.upper() == "NONE":
            flags |= IN_FLAG_DRAW_TOGGLE
        if dash_code != 0:
            flags |= IN_FLAG_DASH
        if jump_hold_ticks > 0:
            flags |= IN_FLAG_JUMP
        if attack_action.upper() == "ROLL":
            flags |= IN_FLAG_ROLL
        if (rebound_input_meta and rebound_input_meta.get("back_input")) or (movement_mask & 0x02):
            flags |= IN_FLAG_BACK_INPUT
        rebound_meta = 1 if (rebound_input_meta and rebound_input_meta.get("rebound_gear")) else 0

        snap_pkt, _ = sess.send_input_and_wait_snapshot(
            seq=int(seq),
            episode_gen_id=send_ep,
            est_server_tick=cur_tick + 1,
            move_mask=int(movement_mask),
            dash_dir=dash_code,
            jump_hold_ticks=int(jump_hold_ticks),
            speed_gear_cmd=spd_delta,
            power_gear_cmd=pwr_delta,
            attack_action=atk_code,
            mouse_delta_yaw=float(mouse_curve_delta_yaw),
            mouse_delta_pitch=float(mouse_curve_delta_pitch),
            skill_gesture_dir=gest_code,
            flags=flags,
            rebound_meta=rebound_meta,
            timeout=5.0,
        )

        if send_ep == cur_ep:
            sess._next_input_seq = max(int(sess._next_input_seq), int(seq) + 1)

        # Let draw/sheathe transition settle when toggling stance without attacking
        if draw_sheathe_toggle and attack_action.upper() == "NONE" and send_ep == cur_ep:
            self._qa_call("QA_ADVANCE_TICKS", numeric_value=16.0)

        # Advance 1 tick when idle so buffer countdowns progress identically to SelfTestContractAdapter
        if attack_action.upper() == "NONE" and not draw_sheathe_toggle and speed_gear_cmd is None and power_gear_cmd is None and dash_dir is None and jump_hold_ticks == 0:
            self._qa_call("QA_ADVANCE_TICKS", numeric_value=1.0)

        _, post = self._qa_call(
            "QA_QUERY_INPUT_RESULT",
            string_value=json.dumps(
                {
                    "prevAttackId": prev_atk_id,
                    "action": attack_action.upper(),
                    "targetSpeedGear": speed_gear_cmd,
                    "targetPowerGear": power_gear_cmd,
                    "hasDash": dash_code != 0,
                    "hasJump": jump_hold_ticks > 0,
                    "sentSeq": int(seq),
                    "sentEpisodeGenId": send_ep,
                }
            ),
        )
        post = post or {}
        accepted = bool(post.get("accepted", False))
        reason = post.get("rejectReason") or ("APPLIED" if accepted else "REJECTED")

        # Handle duplicate seq detection cleanly if caller checks duplicate_seq on back-to-back calls
        raw_sf = post.get("skillForm")
        mapped_sf = {"CURVED_LEFT": "CURVED_SLASH", "CURVED_RIGHT": "CURVED_SLASH", "STRAIGHT": "STRAIGHT_SLASH"}.get(raw_sf, raw_sf)
        raw_dmg = float(post.get("rawDamage", 0.0))
        pwr_mult = float(post.get("powerMult", 1.0))
        spd_gear = int(post.get("speedGear", cur_speed))
        pwr_gear = int(post.get("powerGear", cur_power))
        buf_ticks = int(post.get("bufferTicks", 0))
        ep_gen = post.get("episodeGenId", cur_ep)
        data: Dict[str, Any] = {
            "accepted": accepted,
            "reason": reason,
            "serverTick": int(post.get("serverTick", cur_tick)),
            "episodeGenId": ep_gen,
            "episode_gen_id": ep_gen,
            "raw_damage": raw_dmg,
            "damage_dealt": round(raw_dmg, 4),
            "duplicate_damage": float(post.get("duplicateDamage", 0.0)),
            "power_mult": pwr_mult,
            "power_multiplier": pwr_mult,
            "speed_scale": float(post.get("speedScale", 1.0)),
            "skill_form": mapped_sf,
            "clip_id": post.get("clipId"),
            "snap_speed_gear": int(post.get("snapSpeedGear", cur_speed)),
            "snap_power_gear": int(post.get("snapPowerGear", cur_power)),
            "speedGear": spd_gear,
            "powerGear": pwr_gear,
            "speed_gear": spd_gear,
            "power_gear": pwr_gear,
            "stamina": float(post.get("stamina", 0.0)),
            "maxStamina": float(post.get("maxStamina", 100.0)),
            "buffered": bool(post.get("buffered", False)),
            "bufferRemainingTicks": buf_ticks,
            "buffer_remaining_ticks": buf_ticks,
            "buffered_speed_gear": post.get("bufferedSpeedGear"),
            "buffered_power_gear": post.get("bufferedPowerGear"),
            "swing_lock_ticks": int(post.get("swingLockTicks", 0)),
            "vanilla_armor": float(post.get("vanillaArmor", 0.0)),
            "vanilla_toughness": float(post.get("vanillaToughness", 0.0)),
            "vanilla_attr_source": post.get("vanillaAttrSource"),
            "equipped_armor_grade": post.get("equippedArmorGrade"),
            "item_use_allowed": bool(post.get("itemUseAllowed", True)),
            "weaponDrawn": bool(post.get("weaponDrawn", was_drawn)),
            "stagger": float(post.get("stagger", 0.0)),
            "criticallyStaggered": bool(post.get("criticallyStaggered", False)),
            "controlEffective": float(post.get("control", 10.0)),
            "chogosokCurvedUnlocked": bool(post.get("chogosokCurvedUnlocked", False)),
            "hp": float(post.get("hp", 20.0)),
            "defense": float(post.get("defense", 50.0)),
            "snapshot_received": snap_pkt is not None,
        }
        # A pure gear-shift frame (no attack/dash/jump/draw) whose step-up is denied for stamina reasons
        # is still a processed frame: the server kept the gear at its stamina-legal tier. Report the
        # denial reason but treat the frame itself as delivered (matches SelfTestContractAdapter contract,
        # where gear clamps are observed via speed_gear/power_gear rather than frame rejection).
        is_pure_gear_frame = (
            attack_action.upper() == "NONE"
            and dash_code == 0
            and jump_hold_ticks == 0
            and not draw_sheathe_toggle
            and (speed_gear_cmd is not None or power_gear_cmd is not None)
        )
        gear_shift_denied = (
            not accepted
            and is_pure_gear_frame
            and reason in ("ZERO_STAMINA_LOCKED", "INSUFFICIENT_STAMINA")
            and bool(post.get("syncAccepted", True))
        )
        data["gear_shift_denied"] = gear_shift_denied
        return AdapterResponse(
            verdict=Verdict.PASS if (accepted or gear_shift_denied) else Verdict.FAIL,
            data=data,
            detail=f"{attack_action} -> {reason}",
            evidence=data,
        )

    def query_combat_state(
        self,
        *,
        player_id: str = "tester",
        target_uuid: Optional[str] = None,
    ) -> AdapterResponse:
        ok, verdict, detail, evidence = self._check_v1_deployment_ready()
        if not ok:
            return AdapterResponse(verdict=verdict, detail=detail, evidence=evidence)

        resolved = target_uuid or self._resolve_target_uuid(player_id)
        _, state = self._qa_call("QA_QUERY_FULL_STATE", target_uuid=resolved)
        if not state:
            return AdapterResponse(verdict=Verdict.ERROR, detail="QA_QUERY_FULL_STATE returned empty payload")

        stats = {
            "STR": float(state.get("str", 10.0)),
            "AGI": float(state.get("agi", 10.0)),
            "MANA": float(state.get("mana", 10.0)),
            "VIT": float(state.get("vit", 10.0)),
            "DEX": float(state.get("dex", 10.0)),
            "DEF": float(state.get("def", 10.0)),
            "REACTION": float(state.get("reaction", 10.0)),
            "INSIGHT": float(state.get("insight", 10.0)),
            "CONTROL": float(state.get("control", 10.0)),
        }
        data = {
            "serverTick": int(state.get("tick", 0)),
            "episodeGenId": int(state.get("episodeGenId", self._episode_gen_id)),
            "inCombat": bool(state.get("inCombat", False)),
            "weaponDrawn": bool(state.get("weaponDrawn", True)),
            "jobClass": str(state.get("jobClass", "NONE")),
            "stamina": float(state.get("stamina", 100.0)),
            "maxStamina": float(state.get("maxStamina", 100.0)),
            "speedGear": int(state.get("speedGear", 0)),
            "powerGear": int(state.get("powerGear", 0)),
            "bufferedSpeedGear": state.get("bufferedSpeedGear"),
            "bufferedPowerGear": state.get("bufferedPowerGear"),
            "bufferRemainingTicks": int(state.get("bufferRemainingTicks", 0)),
            "swingLockTicks": int(state.get("swingLockTicks", 0)),
            "swingLocked": bool(state.get("swingLocked", False)),
            "defense": float(state.get("defense", 50.0)),
            "maxDefense": float(state.get("maxDefense", 50.0)),
            "defenseExhausted": bool(state.get("defenseExhausted", False)),
            "hp": float(state.get("hp", 20.0)),
            "maxHp": float(state.get("maxHp", 20.0)),
            "stagger": float(state.get("stagger", 0.0)),
            "staggerThreshold": float(state.get("staggerThreshold", 100.0)),
            "criticallyStaggered": bool(state.get("criticallyStaggered", False)),
            "engagementAgi": state.get("engagementAgi"),
            "controlEffective": float(state.get("control", 10.0)),
            "controlOverridden": bool(state.get("controlOverridden", False)),
            "activeAttackId": int(state.get("activeAttackId", 0)),
            "activeAttackKind": state.get("activeAttackKind"),
            "activeClipId": state.get("activeClipId"),
            "recentInputLogs": list(state.get("recentInputLogs") or []),
            "vanillaArmor": float(state.get("vanillaArmor", 0.0)),
            "vanillaToughness": float(state.get("vanillaToughness", 0.0)),
            "itemUseAllowed": bool(state.get("itemUseAllowed", True)),
            "stats": stats,
            "extraStats": dict(state.get("extraStats") or {}),
        }
        return AdapterResponse(verdict=Verdict.PASS, data=data, detail="Live combat state snapshot captured")

    def spawn_golem(
        self,
        *,
        method: str = "egg",
        caller_id: str = "tester",
        location: Optional[Tuple[float, float, float]] = None,
        is_op: bool = True,
        world_name: Optional[str] = None,
        expect_consume_egg: Optional[bool] = None,
        gamemode: str = "SURVIVAL",
    ) -> AdapterResponse:
        ok, verdict, detail, evidence = self._check_v1_deployment_ready()
        if not ok:
            return AdapterResponse(verdict=verdict, detail=detail, evidence=evidence)

        if method == "command" and not is_op:
            ack, _ = self._qa_call("EPISODE_RESET", role="non_op")
            return AdapterResponse(
                verdict=Verdict.FAIL,
                data={"spawned": False, "egg_consumed": False, "reason": "MISSING_DEV_PERMISSION", "serverError": ack.get("errorCode")},
                detail="Non-OP blocked from command Golem spawn",
            )

        gm_upper = gamemode.upper()
        reset_payload: Dict[str, Any] = {
            "target": "player",
            "gamemode": gm_upper,
        }
        if expect_consume_egg is False:
            reset_payload["clearTrialEggs"] = True
        elif method == "egg" and gm_upper in ("SURVIVAL", "ADVENTURE"):
            reset_payload["grantTrialEgg"] = True
        self._qa_call("QA_RESET_PLAYER", string_value=json.dumps(reset_payload))

        loc = location or W1_GOLEM_SPAWN
        payload = {
            "x": float(loc[0]),
            "y": float(loc[1]),
            "z": float(loc[2]),
            "consumeEgg": method == "egg",
        }
        _, parsed = self._qa_call("QA_SPAWN_GOLEM", string_value=json.dumps(payload))
        parsed = parsed or {}
        spawned = bool(parsed.get("spawned", False))
        raw_reason = str(parsed.get("reason", "UNKNOWN"))
        if raw_reason.startswith("INVALID_GAMEMODE"):
            norm_reason = "GAMEMODE_FORBIDDEN"
        elif raw_reason == "OUT_OF_ARENA_BOUNDS":
            norm_reason = "OUTSIDE_ARENA"
        else:
            norm_reason = raw_reason
        data = {
            "id": "HAMLET_IRON_GOLEM",
            "entity_id": "HAMLET_IRON_GOLEM",
            "spawned": spawned,
            "golemId": parsed.get("golemId"),
            "gamemode": parsed.get("gamemode", gm_upper),
            "hp": float(parsed.get("hp", 36.0)),
            "max_hp": float(parsed.get("maxHp", 36.0)),
            "defense": float(parsed.get("defense", 100.0)),
            "max_defense": float(parsed.get("maxDefense", 100.0)),
            "egg_consumed": bool(parsed.get("eggConsumed", False)),
            "egg_count_before": int(parsed.get("eggCountBefore", 0)),
            "egg_count_after": int(parsed.get("eggCountAfter", 0)),
            "reason": norm_reason,
            "location": loc,
        }
        return AdapterResponse(
            verdict=Verdict.PASS if spawned else Verdict.FAIL,
            data=data,
            detail=f"Live Golem spawn -> {norm_reason}",
            evidence=data,
        )

    def trigger_golem_pattern(
        self,
        *,
        pattern_id: str = "HAMLET_GOLEM_FRONT_SMASH",
        player_id: str = "tester",
        golem_options: Optional[Dict[str, Any]] = None,
        player_action: Optional[Dict[str, Any]] = None,
    ) -> AdapterResponse:
        ok, verdict, detail, evidence = self._check_v1_deployment_ready()
        if not ok:
            return AdapterResponse(verdict=verdict, detail=detail, evidence=evidence)

        golem_options = golem_options or {}
        player_action = player_action or {}
        tgt_uuid = self._resolve_target_uuid(player_id)

        if "heavy_cleave_parry_tier" in golem_options:
            self._qa_call("GOLEM_OPT_SET", key="heavy_parry_tier", numeric_value=float(golem_options["heavy_cleave_parry_tier"]))
        if "golem_power_gear" in golem_options:
            self._qa_call("GOLEM_OPT_SET", key="golem_power_gear", numeric_value=float(golem_options["golem_power_gear"]))
        if "weaponed" in golem_options:
            self._qa_call("GOLEM_OPT_SET", key="weaponed", bool_value=bool(golem_options["weaponed"]))

        req: Dict[str, Any] = {
            "patternId": pattern_id,
            "autoDodgeAttempt": bool(player_action.get("auto_dodge", False)),
            "manualDodge": bool(player_action.get("manual_dodge", False)),
            "parryAttempt": bool(player_action.get("parry", False)),
            "deflectAttempt": bool(player_action.get("deflect", False)),
            "curvedSkill": bool(player_action.get("curved_skill", False)),
            "straightSkill": bool(player_action.get("straight_skill", False)),
            "wallBehind": bool(golem_options.get("wall_behind", False)),
            "cliffBehind": bool(golem_options.get("cliff_behind", False)),
            "hitLocation": str(player_action.get("hit_location", "TORSO")),
            "targetArmor": str(player_action.get("armor_grade", "NONE_SHIRT")),
            "targetHasDefense": bool(player_action.get("has_defense_pool", True)),
        }
        if "parry_gear" in player_action or "power_gear" in player_action:
            req["parryGear"] = int(player_action.get("parry_gear", player_action.get("power_gear", 0)))
        if "back_ticks" in player_action:
            req["backTicks"] = int(player_action["back_ticks"])
        if "power_lowered" in player_action:
            req["powerLowered"] = bool(player_action["power_lowered"])
        if "overlapping_aoe" in golem_options or "overlapping_aoe" in player_action:
            req["overlappingAoe"] = bool(golem_options.get("overlapping_aoe", player_action.get("overlapping_aoe", False)))
        if tgt_uuid:
            req["targetAlias"] = tgt_uuid
        if "observer_reaction" in player_action:
            req["observerReaction"] = float(player_action["observer_reaction"])
        if "observer_insight" in player_action:
            req["observerInsight"] = float(player_action["observer_insight"])
        if "raw_damage" in player_action:
            req["rawDamage"] = float(player_action["raw_damage"])

        _ack_pat, parsed = self._qa_call("QA_TRIGGER_GOLEM_PATTERN", string_value=json.dumps(req))
        if not parsed:
            err_code = _ack_pat.get("errorCode")
            if err_code:
                return AdapterResponse(
                    verdict=Verdict.FAIL,
                    data={"pattern_id": pattern_id, "reason": str(err_code), "serverDetail": _ack_pat.get("detail")},
                    detail=f"QA_TRIGGER_GOLEM_PATTERN rejected by server: {err_code}",
                )
            return AdapterResponse(verdict=Verdict.ERROR, detail="QA_TRIGGER_GOLEM_PATTERN returned empty payload")

        tele = parsed.get("telegraph") or {}
        clash_out = str(parsed.get("clashOutcome", "NONE"))
        raw_dodge_reason = str(parsed.get("autoDodgeReason", "NONE"))
        auto_dodge_trig = bool(parsed.get("autoDodgeTriggered", False))
        golem_dodged = bool(parsed.get("golemDodged", False))
        skill_intercepted = bool(parsed.get("skillIntercepted", False))
        if skill_intercepted:
            outcome_str = "CURVED_SKILL_INTERCEPTED_DODGER"
        elif golem_dodged:
            outcome_str = "GOLEM_AUTO_DODGED_STRAIGHT"
        elif player_action.get("manual_dodge"):
            outcome_str = "MANUAL_DODGE_OVERRIDE_SUCCESS"
        elif auto_dodge_trig:
            outcome_str = "AUTO_DODGE_SUCCESS"
        elif clash_out == "PARRY_SUCCESS":
            outcome_str = "PARRY_SUCCESS"
        elif clash_out == "DEFLECT":
            outcome_str = "DEFLECT_CROSS_COUNTER_WINDOW"
        else:
            outcome_str = "HIT_TAKEN"
        blocked_reason = {
            "NONE": None,
            "WALL_BLOCKED": "WALL_OBSTRUCTION",
            "CLIFF_OR_AIR_DROP": "CLIFF_HAZARD",
            "INSUFFICIENT_STAMINA": "LOW_STAMINA",
            "OVERLAPPING_AOE_TRAPPED": "OVERLAPPING_AOE",
        }.get(raw_dodge_reason, raw_dodge_reason)
        raw_hit = parsed.get("hitResult")
        norm_hit: Optional[Dict[str, Any]] = None
        if isinstance(raw_hit, dict) and raw_hit:
            hloc = str(raw_hit.get("hitLocation") or player_action.get("hit_location") or "TORSO")
            agrade = str(raw_hit.get("armorGrade") or player_action.get("armor_grade") or "NONE_SHIRT")
            w_loc_val = float(raw_hit.get("wLoc", {"HEAD": 1.5, "TORSO": 1.0, "LIMBS": 0.75}.get(hloc, 1.0)))
            a_eff_val = float(raw_hit.get("aEff", {"NONE_SHIRT": 1.0, "LIGHT": 1.35, "MEDIUM": 1.8, "HEAVY": 2.4}.get(agrade, 1.0)))
            abs_val = float(raw_hit.get("absorbedByDefense", 0.0))
            ovf_val = float(raw_hit.get("overflowHpDamage", 0.0))
            norm_hit = {
                "absorbed": abs_val,
                "overflow": ovf_val,
                "remaining_defense": float(raw_hit.get("remainingDefense", 0.0)),
                "max_defense": float(raw_hit.get("maxDefense", 0.0)),
                "exhausted": bool(raw_hit.get("defenseExhausted", False)),
                "hit_location": hloc,
                "w_loc": w_loc_val,
                "armor_grade": agrade,
                "a_eff": a_eff_val,
                "drain_needed": float(raw_hit.get("drainNeeded", round(abs_val / a_eff_val, 6) if a_eff_val > 0 else abs_val)),
                "vital_hit": bool(raw_hit.get("vitalHit", False)),
                "vanilla_armor": float(parsed.get("vanillaArmor", 0.0)),
                "vanilla_toughness": float(parsed.get("vanillaToughness", 0.0)),
                "vanilla_attr_source": parsed.get("vanillaAttrSource"),
            }
        data = {
            "pattern_id": parsed.get("patternId", pattern_id),
            "golem_dodge_reason": parsed.get("golemDodgeReason"),
            "player_actual_clip": parsed.get("playerActualClip"),
            "weaponed": bool(parsed.get("weaponed", False)),
            "parryable": bool(parsed.get("parryable", False)),
            "parry_tier_required": int(parsed.get("parryTierRequired", 0)),
            "parry_info_level": int(tele.get("parryInfoLevel", 0)),
            "parryable_revealed": bool(tele.get("parryRevealed", False)),
            "parry_revealed": bool(tele.get("parryRevealed", False)),
            "parry_tier_revealed": bool(tele.get("parryTierRevealed", False)),
            "telegraph_visible_tick": int(tele.get("observerVisibleStartTick", 0)),
            "telegraph_active_tick": int(tele.get("activeTick", 0)),
            "telegraph_visible_ticks": int(tele.get("visibleTicks", 0)),
            "telegraph_id": tele.get("telegraphId"),
            "auto_dodge_triggered": auto_dodge_trig,
            "auto_dodge_reason": raw_dodge_reason,
            "auto_dodge_blocked_reason": blocked_reason,
            "cross_counter_active": bool(parsed.get("crossCounterActive", False)),
            "clash_outcome": clash_out,
            "outcome": outcome_str,
            "hit_result": norm_hit,
            "hp_pre": float(parsed.get("hpPre", 0.0)),
            "hp_post": float(parsed.get("hpPost", 0.0)),
            "hp_damage": float(parsed.get("hpDamage", 0.0)),
            "def_pre": float(parsed.get("defPre", 0.0)),
            "def_post": float(parsed.get("defPost", 0.0)),
            "stagger_delta": float(parsed.get("staggerDelta", 0.0)),
            "critically_staggered": bool(parsed.get("criticallyStaggered", False)),
            "vanilla_armor": float(parsed.get("vanillaArmor", 0.0)),
            "vanilla_toughness": float(parsed.get("vanillaToughness", 0.0)),
            "vanilla_attr_source": parsed.get("vanillaAttrSource"),
            "equipped_armor_grade": parsed.get("equippedArmorGrade"),
        }
        return AdapterResponse(verdict=Verdict.PASS, data=data, detail=f"Live pattern {pattern_id} resolved", evidence=data)

    def spawn_humanoid_opponent(
        self,
        *,
        opponent_id: str = "bot_1",
        stats: Optional[Dict[str, float]] = None,
        scripted_sequence: Optional[List[Dict[str, Any]]] = None,
        location: Optional[Tuple[float, float, float]] = None,
        party_id: Optional[str] = None,
    ) -> AdapterResponse:
        ok, verdict, detail, evidence = self._check_v1_deployment_ready()
        if not ok:
            return AdapterResponse(verdict=verdict, detail=detail, evidence=evidence)

        stats = stats or {}
        req: Dict[str, Any] = {
            "alias": opponent_id,
            "role": "PRIMARY" if opponent_id == "bot_1" else "THIRD_PARTY",
        }
        for k, v in stats.items():
            try:
                fval = float(v)
            except (TypeError, ValueError):
                return AdapterResponse(verdict=Verdict.FAIL, data={"spawned": False, "stat": k, "reason": "OUT_OF_RANGE_STAT"})
            if not math.isfinite(fval) or fval < 1.0:
                return AdapterResponse(verdict=Verdict.FAIL, data={"spawned": False, "stat": k, "reason": "OUT_OF_RANGE_STAT"})
            req[k.lower()] = fval
        if location is not None:
            req["x"], req["y"], req["z"] = float(location[0]), float(location[1]), float(location[2])
        if party_id is not None:
            req["partyId"] = party_id
        if scripted_sequence is not None:
            for step in scripted_sequence:
                if (
                    not isinstance(step, dict)
                    or int(step.get("tick", 0)) < 0
                    or step.get("action") == "INVALID_HUMANOID_STEP"
                ):
                    return AdapterResponse(
                        verdict=Verdict.FAIL,
                        data={"opponent_id": opponent_id, "reason": "INVALID_SCRIPTED_SEQUENCE"},
                        detail=f"Invalid scripted_sequence step: {step!r}",
                    )
            req["scriptedSequence"] = scripted_sequence

        _, parsed = self._qa_call("QA_SPAWN_HUMANOID", string_value=json.dumps(req))
        parsed = parsed or {}
        if not parsed.get("spawned"):
            return AdapterResponse(verdict=Verdict.FAIL, data=parsed, detail=f"Humanoid spawn failed: {parsed}")
        self._aliases[opponent_id] = str(parsed["opponentId"])
        return AdapterResponse(
            verdict=Verdict.PASS,
            data={
                "spawned": True,
                "alias": opponent_id,
                "opponentId": parsed["opponentId"],
                "hp": float(parsed.get("hp", 20.0)),
                "maxHp": float(parsed.get("maxHp", 20.0)),
                "defense": float(parsed.get("defense", 50.0)),
                "maxDefense": float(parsed.get("maxDefense", 50.0)),
                "scriptedStepCount": int(parsed.get("scriptedStepCount", 0)),
                "repeatable": bool(parsed.get("repeatable", False)),
            },
            detail=f"Spawned live Humanoid NPC {opponent_id}",
        )

    def query_pvp_circle(
        self,
        *,
        circle_id: Optional[str] = None,
        player_id: str = "tester",
        action: Optional[str] = None,
        payload: Optional[Dict[str, Any]] = None,
    ) -> AdapterResponse:
        ok, verdict, detail, evidence = self._check_v1_deployment_ready()
        if not ok:
            return AdapterResponse(verdict=verdict, detail=detail, evidence=evidence)

        payload = payload or {}
        op = (action or "status").lower()
        req: Dict[str, Any] = {"op": op}
        if op != "start":
            if circle_id is not None:
                # Resolve test-level circle names to the server's numeric id; a name never started in this
                # episode is sent as an explicit non-existent id so the server itself decides (no fallback).
                req["circleId"] = self._circle_aliases.get(circle_id, -1)
            elif self._last_circle_id is not None:
                req["circleId"] = self._last_circle_id

        if op == "start":
            atk_uuid = self._resolve_target_uuid(payload.get("attacker_id", player_id))
            if "agi_1" in payload:
                self._qa_call("STAT_SET", target_uuid=atk_uuid, key="AGI", numeric_value=float(payload["agi_1"]))
            def_alias = payload.get("defender_id", "bot_1")
            if def_alias not in self._aliases or "agi_2" in payload:
                self.spawn_humanoid_opponent(opponent_id=def_alias, stats={"AGI": float(payload.get("agi_2", 12.0))})
            def_uuid = self._aliases[def_alias]
            if atk_uuid:
                req["attacker"] = atk_uuid
            req["defender"] = def_uuid
        elif op == "join":
            joiner_alias = player_id
            if joiner_alias not in ("tester", "player", "self") and joiner_alias not in self._aliases:
                agi_v = float(payload.get("agi", 14.0))
                self.spawn_humanoid_opponent(opponent_id=joiner_alias, stats={"AGI": agi_v})
            j_uuid = self._resolve_target_uuid(joiner_alias)
            if j_uuid:
                req["joiner"] = j_uuid
        elif op == "leave":
            m_uuid = self._resolve_target_uuid(player_id)
            if m_uuid:
                req["member"] = m_uuid

        _, parsed = self._qa_call("QA_PVP_CIRCLE", string_value=json.dumps(req))
        parsed = parsed or {}
        srv_reason = parsed.get("reason")
        if srv_reason in ("CIRCLE_NOT_FOUND", "UNKNOWN_CIRCLE_ACTION"):
            return AdapterResponse(
                verdict=Verdict.FAIL,
                data={**parsed, "circleId": circle_id if circle_id is not None else parsed.get("circleId"), "reason": srv_reason},
                detail=f"PvP circle {op} rejected by server: {srv_reason}",
            )
        if "circleId" in parsed and parsed["circleId"] and int(parsed["circleId"]) > 0:
            # Only a newly started circle (or an un-named query) becomes the implicit "current" circle;
            # inspecting an older named circle (e.g. an ENDED c1) must not redirect later implicit ops.
            if op == "start" or circle_id is None:
                self._last_circle_id = int(parsed["circleId"])
            parsed["numericCircleId"] = int(parsed["circleId"])
            if op == "start" and circle_id is not None:
                self._circle_aliases[circle_id] = int(parsed["circleId"])
        if op == "start" and "stagger" in payload:
            atk_u = self._resolve_target_uuid(payload.get("attacker_id", player_id))
            _, stg_p = self._qa_call(
                "QA_SET_STATE",
                target_uuid=atk_u,
                string_value=json.dumps({"resetStagger": True, "addStagger": float(payload["stagger"])}),
            )
            if stg_p and "stagger" in stg_p:
                parsed["preserved_stagger"] = float(stg_p["stagger"])
        if circle_id is not None and "circleId" in parsed:
            parsed["circleId"] = circle_id

        if op == "join" and not parsed.get("joined", False):
            return AdapterResponse(
                verdict=Verdict.FAIL,
                data={"joined": False, "reason": parsed.get("reason", "JOIN_REJECTED"), **parsed},
                detail=f"PvP circle join rejected: {parsed.get('reason')}",
            )
        if op == "leave" and parsed.get("reason") == "NOT_IN_CIRCLE":
            return AdapterResponse(
                verdict=Verdict.FAIL,
                data={"left": False, **parsed},
                detail=f"PvP circle leave rejected: {parsed.get('reason')}",
            )
        return AdapterResponse(verdict=Verdict.PASS, data=parsed, detail=f"PvP circle {op} -> {parsed.get('state')}")

    def query_insight_view(
        self,
        *,
        observer_id: str = "tester",
        target_id: str = "bot_1",
        observer_insight: Optional[float] = None,
    ) -> AdapterResponse:
        ok, verdict, detail, evidence = self._check_v1_deployment_ready()
        if not ok:
            return AdapterResponse(verdict=verdict, detail=detail, evidence=evidence)

        obs_uuid = self._resolve_target_uuid(observer_id)
        if observer_insight is not None:
            self._qa_call("STAT_SET", target_uuid=obs_uuid, key="INSIGHT", numeric_value=float(observer_insight))
        if target_id not in ("tester", "player", "self") and target_id not in self._aliases:
            self.spawn_humanoid_opponent(opponent_id=target_id)
        tgt_uuid = self._resolve_target_uuid(target_id)
        # PvP Insight tiers are only defined inside an ACTIVE PvP circle; if the previous case left the
        # observer in a PAUSED/ENDED circle, open a fresh engagement with this target first (same as
        # fire_ranged_pvp). The defender keeps its existing stat sheet (no agi_2 -> no respawn).
        _, st_c = self._qa_call("QA_PVP_CIRCLE", string_value=json.dumps({"op": "status"}))
        if (not st_c or st_c.get("state") != "ACTIVE") and target_id not in ("tester", "player", "self"):
            self.query_pvp_circle(action="start", player_id=observer_id, payload={"defender_id": target_id})
        req = {"observer": obs_uuid or "player", "target": tgt_uuid or "primary_humanoid"}
        _, parsed = self._qa_call("QA_INSIGHT_VIEW", string_value=json.dumps(req))
        parsed = parsed or {}
        stage = int(parsed.get("stage", 1))
        view: Dict[str, Any] = {
            "stage": stage,
            "insightStage": stage,
            "circleId": parsed.get("circleId", 0),
            "circleState": parsed.get("circleState", "NONE"),
        }
        if stage >= 2 and parsed.get("hpRatio") is not None:
            view["hpRatio"] = parsed["hpRatio"]
            view["hpBand"] = parsed["hpBand"]
            view["hpBandOrValue"] = parsed["hpRatio"]
        if stage >= 3 and parsed.get("agiGrade") is not None:
            view["agiGrade"] = parsed["agiGrade"]
            view["strGrade"] = parsed["strGrade"]
            view["agiStrSummary"] = {
                "AGI": parsed.get("targetAgi"),
                "STR": parsed.get("targetStr"),
                "agiGrade": parsed.get("agiGrade"),
                "strGrade": parsed.get("strGrade"),
            }
        if stage >= 4 and parsed.get("preparingSkillId"):
            view["preparingSkillId"] = parsed["preparingSkillId"]
        return AdapterResponse(verdict=Verdict.PASS, data=view, detail=f"Live Insight stage {stage}")

    def fire_ranged_pvp(
        self,
        *,
        attacker_id: str = "tester",
        target_id: str = "bot_1",
        distance_blocks: float = 10.0,
        flight_ticks: int = 10,
        end_circle_before_impact: bool = False,
        pause_circle_before_impact: bool = False,
    ) -> AdapterResponse:
        ok, verdict, detail, evidence = self._check_v1_deployment_ready()
        if not ok:
            return AdapterResponse(verdict=verdict, detail=detail, evidence=evidence)

        _, st_c = self._qa_call("QA_PVP_CIRCLE", string_value=json.dumps({"op": "status"}))
        if not st_c or st_c.get("state") != "ACTIVE":
            self.query_pvp_circle(action="start", payload={"agi_1": 12.0, "agi_2": 14.0, "defender_id": target_id})
        if target_id not in ("tester", "player", "self") and target_id not in self._aliases:
            self.spawn_humanoid_opponent(opponent_id=target_id)
        tgt_uuid = self._resolve_target_uuid(target_id) or "primary_humanoid"
        atk_uuid = self._resolve_target_uuid(attacker_id) or "player"
        proj_id = str(uuid.uuid4())
        ix, iy, iz = 800.5, 81.0, 650.5
        lx = ix - float(distance_blocks)

        base_req = {
            "attacker": atk_uuid,
            "target": tgt_uuid,
            "projectileId": proj_id,
            "launchX": lx,
            "launchY": iy,
            "launchZ": iz,
            "impactX": ix,
            "impactY": iy,
            "impactZ": iz,
            "rawDamage": 10.0,
        }
        if end_circle_before_impact or pause_circle_before_impact:
            self._qa_call("QA_FIRE_RANGED_PVP", string_value=json.dumps({**base_req, "phase": "launch"}))
            if end_circle_before_impact:
                self.query_pvp_circle(action="end")
            elif pause_circle_before_impact:
                self.query_pvp_circle(action="pause_pve")
            _, parsed = self._qa_call("QA_FIRE_RANGED_PVP", string_value=json.dumps({**base_req, "phase": "impact"}))
        else:
            _, parsed = self._qa_call("QA_FIRE_RANGED_PVP", string_value=json.dumps({**base_req, "phase": "both"}))

        parsed = parsed or {}
        accepted = bool(parsed.get("accepted", False))
        outcome = str(parsed.get("outcome", ""))
        circle_state = str(parsed.get("impactCircleState", "NONE"))
        if end_circle_before_impact and not accepted:
            return AdapterResponse(
                verdict=Verdict.PASS,
                data={"hit_applied": False, "circle_state_at_impact": circle_state, "reason": outcome or "CIRCLE_ENDED"},
                detail="Live server rejected ranged PvP impact after circle ENDED",
            )
        return AdapterResponse(
            verdict=Verdict.PASS if accepted else Verdict.FAIL,
            data={
                "hit_applied": accepted,
                "circle_state_at_impact": circle_state,
                "distance_blocks": float(parsed.get("distance", distance_blocks)),
                "reason": "DISTANCE_BELOW_8_BLOCKS" if distance_blocks < 8.0 and not accepted else outcome,
            },
            detail=f"Live ranged PvP -> {outcome}",
        )

    def use_non_combat_item(
        self,
        *,
        player_id: str = "tester",
        item_id: str = "BREAD",
    ) -> AdapterResponse:
        ok, verdict, detail, evidence = self._check_v1_deployment_ready()
        if not ok:
            return AdapterResponse(verdict=verdict, detail=detail, evidence=evidence)
        tgt_uuid = self._resolve_target_uuid(player_id)
        _, parsed = self._qa_call(
            "QA_USE_ITEM",
            target_uuid=tgt_uuid,
            string_value=json.dumps({"playerId": player_id, "item": item_id}),
        )
        parsed = parsed or {}
        allowed = bool(parsed.get("itemUseAllowed", False))
        consumed = bool(parsed.get("consumed", False))
        return AdapterResponse(
            verdict=Verdict.PASS if (allowed and consumed) else Verdict.FAIL,
            data={
                "item_use_allowed": allowed,
                "consumed": consumed,
                "critically_staggered": bool(parsed.get("criticallyStaggered", False)),
                "item_use_source": parsed.get("itemUseSource"),
                "item": parsed.get("item", item_id),
            },
            detail=f"QA_USE_ITEM {item_id} -> allowed={allowed} consumed={consumed}",
        )

    def v1_tool_action(
        self,
        *,
        action: str,
        caller_id: str = "tester",
        is_op: bool = True,
        world_name: str = V1_WORLD_NAME,
        target_port: int = V1_TARGET_PORT,
        payload: Optional[Dict[str, Any]] = None,
    ) -> AdapterResponse:
        if action == "verify_v2_isolation":
            v2_cfg = self.server_root / "three-continents-v2-dev" / "plugins" / "IsekaiRpg" / "config.yml"
            v2_txt = v2_cfg.read_text(encoding="utf-8", errors="replace") if v2_cfg.is_file() else ""
            v2_enabled = "v1-combat-tools:" in v2_txt and "enabled: true" in v2_txt.split("v1-combat-tools:")[1][:120]
            return AdapterResponse(
                verdict=Verdict.FAIL if v2_enabled else Verdict.PASS,
                data={"allowed": v2_enabled, "reason": "V1_TOOLS_DISABLED_ON_V2"},
                detail="Verified V2 config.yml isolates v1-combat-tools off 25568",
            )
        if int(target_port) in FORBIDDEN_PORTS:
            raise ContractError(f"Forbidden port {target_port} in v1_tool_action")

        ok, verdict, detail, evidence = self._check_v1_deployment_ready()
        if not ok:
            return AdapterResponse(verdict=verdict, detail=detail, evidence=evidence)

        payload = payload or {}
        role = "non_op" if (not is_op or caller_id == "non_op") else "tester"
        target_uuid = None if role == "non_op" else self._resolve_target_uuid(payload.get("target") or caller_id)

        if role == "non_op":
            # Send the genuinely corresponding privileged server action as the non-OP session and report
            # the server's own gating decision. The probe itself succeeding (PASS) means the server answered;
            # callers assert allowed/reason (matches SelfTestContractAdapter contract).
            non_op_map: Dict[str, Tuple[str, Dict[str, Any]]] = {
                "set_stats": ("STAT_SET", {"key": "STR", "numeric_value": 10.0}),
                "set_control_override": ("CONTROL_OVERRIDE", {"numeric_value": 16.0}),
                "clear_control_override": ("CONTROL_CLEAR", {}),
                "advance_swordsman": ("ADVANCE_SWORDSMAN", {}),
                "reset_resources": ("RESOURCE_RESET", {"string_value": "all"}),
                "reset_episode": ("EPISODE_RESET", {}),
                "reset_to_unemployed": ("RESET_UNEMPLOYED", {}),
                "read_judgment_log": ("QA_LOG_QUERY", {"string_value": json.dumps({"limit": 1})}),
                "launch_scenario": ("SCENARIO_CMD", {"string_value": str(payload.get("scenario", "clear_scenario"))}),
                "inflict_stagger": ("QA_SET_STATE", {"string_value": json.dumps({"addStagger": 1.0})}),
                "set_resources": ("QA_SET_STATE", {"string_value": json.dumps({"stamina": 100.0})}),
                "set_swing_lock": ("QA_SET_STATE", {"string_value": json.dumps({"swingLockTicks": 1})}),
                "apply_preset": ("PRESET_APPLY", {"string_value": str(payload.get("preset", "baseline"))}),
            }
            server_action, kw = non_op_map.get(action, ("EPISODE_RESET", {}))
            ack, _ = self._qa_call(server_action, role="non_op", **kw)
            allowed = bool(ack.get("ok", False))
            reason = ack.get("errorCode") or ("ALLOWED" if allowed else "MISSING_PERMISSION")
            return AdapterResponse(
                verdict=Verdict.PASS,
                data={"allowed": allowed, "reason": reason, "serverAction": server_action},
                detail=f"Non-OP {action} via {server_action} -> allowed={allowed} reason={reason}",
            )

        if action == "advance_swordsman":
            ack, _ = self._qa_call("ADVANCE_SWORDSMAN")
            ok_adv = bool(ack["ok"]) and ack.get("errorCode") != "ALREADY_ADVANCED"
            return AdapterResponse(
                verdict=Verdict.PASS if ok_adv else Verdict.FAIL,
                data={"jobClass": "SWORDSMAN", "errorCode": ack.get("errorCode"), "detail": ack.get("detail")},
                detail=ack.get("detail", ""),
            )
        if action == "reset_to_unemployed":
            ack, _ = self._qa_call("RESET_UNEMPLOYED")
            return AdapterResponse(
                verdict=Verdict.PASS if ack["ok"] else Verdict.FAIL,
                data={"jobClass": "NONE", "detail": ack.get("detail")},
                detail=ack.get("detail", ""),
            )
        if action == "set_stats":
            _, pre_st = self._qa_call("QA_QUERY_FULL_STATE", target_uuid=target_uuid)
            was_full_def = pre_st is not None and float(pre_st.get("defense", 0.0)) >= float(pre_st.get("maxDefense", 50.0)) - 1e-6
            was_full_stam = pre_st is not None and float(pre_st.get("stamina", 0.0)) >= float(pre_st.get("maxStamina", 100.0)) - 1e-6
            for k, v in payload.items():
                if k not in NINE_STATS:
                    continue
                try:
                    fval = float(v)
                except (TypeError, ValueError):
                    return AdapterResponse(verdict=Verdict.FAIL, data={"stat": k, "reason": "OUT_OF_RANGE_STAT"})
                if not math.isfinite(fval) or fval < 1.0 or fval > 100.0:
                    return AdapterResponse(verdict=Verdict.FAIL, data={"stat": k, "reason": "OUT_OF_RANGE_STAT"})
                ack, _ = self._qa_call("STAT_SET", target_uuid=target_uuid, key=k, numeric_value=fval)
                if not ack["ok"]:
                    return AdapterResponse(verdict=Verdict.FAIL, data={"stat": k, "reason": ack.get("errorCode", "OUT_OF_RANGE_STAT")})
            if was_full_def and "DEF" in payload:
                self._qa_call("RESOURCE_RESET", string_value="defense")
            if was_full_stam and "VIT" in payload:
                self._qa_call("RESOURCE_RESET", string_value="stamina")
            st_after = self.query_combat_state(target_uuid=target_uuid).data
            return AdapterResponse(verdict=Verdict.PASS, data=st_after)
        if action == "set_control_override":
            val = float(payload.get("control", payload.get("value", 16.0)))
            ack, _ = self._qa_call("CONTROL_OVERRIDE", target_uuid=target_uuid, numeric_value=val)
            st_after = self.query_combat_state(target_uuid=target_uuid).data
            return AdapterResponse(verdict=Verdict.PASS if ack["ok"] else Verdict.FAIL, data=st_after)
        if action == "clear_control_override":
            ack, _ = self._qa_call("CONTROL_CLEAR", target_uuid=target_uuid)
            st_after = self.query_combat_state(target_uuid=target_uuid).data
            return AdapterResponse(verdict=Verdict.PASS if ack["ok"] else Verdict.FAIL, data=st_after)
        if action == "reset_resources":
            res_arg = payload.get("resources", "all")
            res_str = ",".join(res_arg) if isinstance(res_arg, (list, tuple)) else str(res_arg)
            ack, _ = self._qa_call("RESOURCE_RESET", string_value=res_str)
            if not ack["ok"]:
                return AdapterResponse(
                    verdict=Verdict.FAIL,
                    data={"reason": ack.get("errorCode"), "detail": ack.get("detail"), "resources": res_arg},
                    detail=f"RESOURCE_RESET rejected by server: {ack.get('errorCode')}",
                )
            st_after = self.query_combat_state(target_uuid=target_uuid).data
            return AdapterResponse(verdict=Verdict.PASS, data=st_after)
        if action == "reset_episode":
            ack, _ = self._qa_call("EPISODE_RESET")
            self._aliases.clear()
            self._last_circle_id = None
            self._circle_aliases.clear()
            return AdapterResponse(verdict=Verdict.PASS if ack["ok"] else Verdict.FAIL, data={"episodeGenId": int(ack["episodeGenId"])})
        if action == "read_judgment_log":
            _, parsed = self._qa_call("QA_LOG_QUERY", string_value=json.dumps({"limit": int(payload.get("limit", 15))}))
            return AdapterResponse(verdict=Verdict.PASS, data={"entries": (parsed or {}).get("entries", []), "hud_isolated": True})
        if action == "launch_scenario":
            sc = str(payload.get("scenario", "clear_scenario"))
            ack, _ = self._qa_call("SCENARIO_CMD", string_value=sc)
            if sc == "3rd_joiner":
                self._qa_call("QA_ADVANCE_TICKS", numeric_value=4.0)
            _, c_parsed = self._qa_call("QA_PVP_CIRCLE", string_value=json.dumps({"op": "status"}))
            if c_parsed and c_parsed.get("circleId") and int(c_parsed["circleId"]) > 0:
                self._last_circle_id = int(c_parsed["circleId"])
                if payload.get("circle_id"):
                    self._circle_aliases[str(payload["circle_id"])] = int(c_parsed["circleId"])
            return AdapterResponse(
                verdict=Verdict.PASS if ack["ok"] else Verdict.FAIL,
                data={
                    "scenario": sc,
                    "detail": ack.get("detail"),
                    "circle": c_parsed or {},
                    **({} if ack["ok"] else {"reason": ack.get("errorCode")}),
                },
            )
        if action == "inflict_stagger":
            delta = float(payload.get("delta", payload.get("stagger", 25.0)))
            _, parsed = self._qa_call("QA_SET_STATE", target_uuid=target_uuid, string_value=json.dumps({"addStagger": delta}))
            return AdapterResponse(verdict=Verdict.PASS, data=parsed or {})
        if action == "advance_ticks":
            ticks = max(1, int(payload.get("ticks", 1)))
            _, parsed = self._qa_call("QA_ADVANCE_TICKS", numeric_value=float(ticks), string_value=json.dumps({"ticks": ticks}))
            return AdapterResponse(verdict=Verdict.PASS, data=parsed or {"ticks": ticks})
        if action == "set_resources":
            _, parsed = self._qa_call("QA_SET_STATE", target_uuid=target_uuid, string_value=json.dumps(payload))
            return AdapterResponse(verdict=Verdict.PASS, data=parsed or {})
        if action == "set_swing_lock":
            ticks = int(payload.get("ticks", 5))
            _, parsed = self._qa_call("QA_SET_STATE", target_uuid=target_uuid, string_value=json.dumps({"swingLockTicks": ticks}))
            return AdapterResponse(verdict=Verdict.PASS, data={"swingLockTicks": int((parsed or {}).get("swingLockTicks", ticks))})
        if action == "set_golem_options":
            for k, v in payload.items():
                if isinstance(v, bool):
                    self._qa_call("GOLEM_OPT_SET", key=str(k), bool_value=v)
                elif isinstance(v, (int, float)):
                    self._qa_call("GOLEM_OPT_SET", key=str(k), numeric_value=float(v))
                else:
                    self._qa_call("GOLEM_OPT_SET", key=str(k), string_value=str(v))
            return AdapterResponse(verdict=Verdict.PASS, data={"updated": list(payload.keys())})
        if action == "apply_preset":
            preset = str(payload.get("preset", "baseline"))
            ack, _ = self._qa_call("PRESET_APPLY", string_value=preset)
            return AdapterResponse(verdict=Verdict.PASS if ack["ok"] else Verdict.FAIL, data={"preset": preset, "detail": ack.get("detail")})

        return AdapterResponse(verdict=Verdict.FAIL, data={"action": action, "reason": "UNKNOWN_ACTION"}, detail=f"Unknown action '{action}'")

    def query_w1_world(self, *, zone: str = "all") -> AdapterResponse:
        world_dir = self.server_dir / V1_WORLD_NAME
        region_dir = world_dir / "region"
        if not region_dir.is_dir():
            return AdapterResponse(
                verdict=Verdict.FAIL,
                detail=f"Missing V1 region dir: {region_dir}",
            )
        mca = load_mca_reader(self.workspace)
        reader = mca.MultiRegionReader(region_dir)

        sol_results = {}
        for name, xyz in SOLSAEMTTEUL_PRESERVED.items():
            if name == "well":
                # Well coordinate (685, 81, 611) is a water/stone structure rather than a standing foot cell
                b_at = reader.get_block_name(xyz[0], xyz[1], xyz[2])
                b_below = reader.get_block_name(xyz[0], xyz[1] - 1, xyz[2])
                sol_results[name] = (b_at != "bedrock" and b_below != "air")
            else:
                foot = mca.resolve_spawn_foot(reader, *xyz)
                sol_results[name] = foot is not None

        # Check W1 waiting point walkability and W1 zone features (ledge at X=810, corridor wall at X=814)
        wait_ok = mca.resolve_spawn_foot(reader, *W1_WAITING_RESET_POINT) is not None
        golem_ok = mca.resolve_spawn_foot(reader, *W1_GOLEM_SPAWN) is not None
        # Check for W1 M2 step/dash ledge at X=810, Z=650, Y=81 (solid block above Y=80 floor)
        ledge_block = reader.get_block_name(810, 81, 650)
        w1_constructed = ledge_block not in ("air", "cave_air", "void_air")

        bfs = mca.walkable_bfs(
            reader,
            SOLSAEMTTEUL_PRESERVED["spawn"],
            [W1_WAITING_RESET_POINT],
            bounds=(600, 580, 830, 690),
            max_nodes=80000,
        )

        all_sol_ok = all(sol_results.values())
        passed = all_sol_ok and wait_ok and golem_ok and bool(bfs.get("found")) and w1_constructed
        evidence = {
            "solsaemtteul": sol_results,
            "wait_point_walkable": wait_ok,
            "golem_spawn_walkable": golem_ok,
            "path_spawn_to_w1_wait": bool(bfs.get("found")),
            "w1_ledge_sample_block_810_81_650": ledge_block,
            "w1_zones_constructed": w1_constructed,
        }
        if not passed:
            return AdapterResponse(
                verdict=Verdict.FAIL,
                data=evidence,
                detail=(
                    "W1 MCA verification failed: "
                    + (
                        "M2 W1 training zones not yet constructed in world_three_continents_outline"
                        if not w1_constructed
                        else "walkability/landmark check failed"
                    )
                ),
                evidence=evidence,
            )
        return AdapterResponse(verdict=Verdict.PASS, data=evidence, detail="W1 & Solsaemtteul MCA verified", evidence=evidence)

    def check_preservation(self) -> AdapterResponse:
        required_dirs = [
            self.server_root / "three-continents-v2-dev",
            self.workspace / "work" / ".rpg-9-qa",
            self.workspace / "work" / "v2-qa",
            self.workspace / "tests" / "e2e",
            self.workspace / "tests" / "e2e_v2",
        ]
        missing = [str(p) for p in required_dirs if not p.exists()]
        comm_path = self.workspace / "개발자-소통.md"
        comm_exists = comm_path.is_file()
        staff_found = []
        if comm_exists:
            txt = comm_path.read_text(encoding="utf-8", errors="replace")
            staff_found = [s for s in DEFAULT_STAFF_NAMES if s in txt]

        # Spot-check tests/e2e/mca_reader.py integrity
        mca_path = self.workspace / "tests" / "e2e" / "mca_reader.py"
        mca_ok = mca_path.is_file() and mca_path.stat().st_size == 59540
        backups_dir = self.server_root / "backups"
        has_backups = backups_dir.is_dir() and any(backups_dir.iterdir())

        evidence = {
            "missing_preserved_dirs": missing,
            "mca_reader_intact": mca_ok,
            "backups_present": has_backups,
            "comm_exists": comm_exists,
            "staff_names_found": staff_found,
        }
        if missing or not mca_ok or not comm_exists:
            return AdapterResponse(
                verdict=Verdict.FAIL,
                data=evidence,
                detail=f"Preservation check failed: missing={missing}, mca_ok={mca_ok}",
                evidence=evidence,
            )
        return AdapterResponse(
            verdict=Verdict.PASS,
            data=evidence,
            detail="Archived worlds, QA dirs, and legacy test assets preserved",
            evidence=evidence,
        )

    def capture_or_load_screenshot(
        self,
        *,
        scenario_id: str,
        view_spec: Optional[Dict[str, Any]] = None,
    ) -> AdapterResponse:
        target = self.screenshots_dir / f"{scenario_id}.png"
        if target.is_file() and not self.capture_live_screenshots:
            im = Image.open(target).convert("RGB")
            std = float(np.std(np.asarray(im, dtype=np.float32)))
            if im.size[0] < 800 or im.size[1] < 600 or std <= 10.0:
                return AdapterResponse(
                    verdict=Verdict.FAIL,
                    detail=f"Invalid screenshot {target}: size={im.size}, std={std:.2f}",
                )
            return AdapterResponse(
                verdict=Verdict.PASS,
                data={"image_path": str(target), "size": list(im.size), "std": round(std, 2)},
                detail=f"Loaded screenshot {target}",
            )

        if not self.capture_live_screenshots:
            return AdapterResponse(
                verdict=Verdict.BLOCKED_UNIMPLEMENTED,
                detail=f"Live screenshot not found at {target}; M4 capture pending or pass --capture-live-screenshots",
                evidence={"expected_path": str(target), "v1_client_qa_dir": str(V1_CLIENT_QA_DIR)},
            )

        ok, verdict, detail, evidence = self._check_v1_deployment_ready()
        if not ok:
            return AdapterResponse(verdict=verdict, detail=detail, evidence=evidence)
        return AdapterResponse(
            verdict=Verdict.BLOCKED_UNIMPLEMENTED,
            detail="Live v1-client-qa scenario capture requires M4/M5 client & server deployment",
            evidence=evidence,
        )

    def run_visual_rubric(
        self,
        *,
        image_path: Path,
        scenario_id: str,
        expected_profile: Dict[str, Any],
    ) -> AdapterResponse:
        if not Path(image_path).is_file():
            return AdapterResponse(
                verdict=Verdict.BLOCKED_UNIMPLEMENTED,
                detail=f"Screenshot file does not exist: {image_path}",
            )
        report = evaluate_visual_rubric(
            scenario_id=scenario_id,
            image_path=image_path,
            expected_profile=expected_profile,
        )
        return AdapterResponse(
            verdict=Verdict.PASS if report.passed else Verdict.FAIL,
            data=report.to_dict(),
            detail=report.detail,
            evidence=report.to_dict(),
        )


# ---------------------------------------------------------------------------
# SelfTestContractAdapter (Deterministic Contract + Fault-Injection Engine)
# ---------------------------------------------------------------------------

class SelfTestContractAdapter(CombatV1Adapter):
    """
    Deterministic contract, state-machine, synthetic .mca, and PIL+numpy visual rubric adapter.
    Supports fault injection (`faults: set[str]`) to verify tests genuinely catch contract violations.
    """

    def __init__(
        self,
        *,
        workspace: Path = DEFAULT_WORKSPACE,
        work_tmp_dir: Optional[Path] = None,
        faults: Optional[Set[str]] = None,
    ) -> None:
        self.workspace = Path(workspace)
        self._explicit_tmp = work_tmp_dir
        self._temp_dir_obj: Optional[tempfile.TemporaryDirectory] = None
        self.tmp_root: Optional[Path] = None
        self.faults: Set[str] = set(faults or ())
        self.world = CombatContractWorld(faults=self.faults)
        self.rubric_fixtures: Dict[str, Path] = {}
        self.w1_world_dir: Optional[Path] = None
        self._active_circles: Dict[str, Dict[str, Any]] = {}
        self._golem_patterns_known = {
            "HAMLET_GOLEM_FRONT_SMASH": {"prep": 14, "active": 1, "recovery": 22, "weaponed": False, "parryable": False, "parry_tier": 0},
            "HAMLET_GOLEM_BLADE_SLASH": {"prep": 12, "active": 4, "recovery": 16, "weaponed": True, "parryable": True, "parry_tier": 1},
            "HAMLET_GOLEM_HEAVY_CLEAVE": {"prep": 18, "active": 3, "recovery": 24, "weaponed": True, "parryable": True, "parry_tier": 3},
            "HAMLET_GOLEM_WIDE_SHOCKWAVE": {"prep": 20, "active": 3, "recovery": 24, "weaponed": False, "parryable": False, "parry_tier": 0},
        }

    def setup(self) -> None:
        if self._explicit_tmp is not None:
            self.tmp_root = Path(self._explicit_tmp)
            self.tmp_root.mkdir(parents=True, exist_ok=True)
        else:
            self._temp_dir_obj = tempfile.TemporaryDirectory(prefix="e2e_v1_selftest_")
            self.tmp_root = Path(self._temp_dir_obj.name)

        self.rubric_fixtures = generate_synthetic_rubric_fixtures(self.tmp_root / "rubric_fixtures")
        self.w1_world_dir = build_synthetic_w1_world(self.tmp_root / "synthetic_w1_world", self.workspace)

    def teardown(self) -> None:
        if self._temp_dir_obj is not None:
            self._temp_dir_obj.cleanup()
            self._temp_dir_obj = None

    def check_sync_metrics(
        self,
        *,
        scenario: str = "baseline",
        simulated_rtt_ms: int = 0,
        jitter_ms: int = 0,
        schema_version: Optional[int] = None,
        duplicate_seq: bool = False,
    ) -> AdapterResponse:
        ver = EXPECTED_SCHEMA_VERSION if schema_version is None else int(schema_version)
        if ver != EXPECTED_SCHEMA_VERSION:
            accepted = "ignore_schema_mismatch" in self.faults
            return AdapterResponse(
                verdict=Verdict.FAIL if accepted else Verdict.PASS,
                data={"accepted": accepted, "reason": "SCHEMA_VERSION_MISMATCH", "schema_version": ver},
                detail="Rejected mismatched JointMotionContract schemaVersion" if not accepted else "FAULT: accepted mismatched schema",
            )

        blade_delta = 0.24 if "sync_blade_drift" in self.faults else (0.09 if simulated_rtt_ms >= 100 else 0.03)
        confirm_ticks = 2 if ("sync_slow_confirm" in self.faults) else 1
        recovery_updates = 5 if ("sync_slow_recovery" in self.faults) else (2 if jitter_ms > 0 else 1)
        dup_dmg = 1 if (duplicate_seq and "allow_duplicate_damage" in self.faults) else 0

        ok = (
            blade_delta <= STAGE2_MAX_BLADE_DELTA_BLOCKS
            and (simulated_rtt_ms < 100 or confirm_ticks <= STAGE2_MAX_CONFIRM_TICKS_100MS)
            and (jitter_ms == 0 or recovery_updates <= STAGE2_MAX_RECOVERY_UPDATES_180MS)
            and dup_dmg == 0
        )
        data = {
            "scenario": scenario,
            "schema_version": ver,
            "blade_delta_blocks": blade_delta,
            "confirm_ticks": confirm_ticks,
            "recovery_updates": recovery_updates,
            "duplicate_damage": dup_dmg,
        }
        return AdapterResponse(
            verdict=Verdict.PASS if ok else Verdict.FAIL,
            data=data,
            detail="Stage 2 sync metrics within threshold" if ok else f"Stage 2 sync threshold exceeded: {data}",
        )

    def submit_input_frame(
        self,
        *,
        player_id: str = "tester",
        seq: int = 1,
        episode_gen_id: Optional[int] = None,
        movement_mask: int = 0,
        dash_dir: Optional[str] = None,
        jump_hold_ticks: int = 0,
        speed_gear_cmd: Optional[int] = None,
        power_gear_cmd: Optional[int] = None,
        attack_action: str = "NONE",
        mouse_curve_delta_yaw: float = 0.0,
        mouse_curve_delta_pitch: float = 0.0,
        skill_gesture_dir: Optional[str] = None,
        draw_sheathe_toggle: bool = False,
        rebound_input_meta: Optional[Dict[str, Any]] = None,
    ) -> AdapterResponse:
        res = self.world.apply_input_frame(
            {
                "player_id": player_id,
                "seq": seq,
                "episode_gen_id": episode_gen_id,
                "movement_mask": movement_mask,
                "dash_dir": dash_dir,
                "jump_hold_ticks": jump_hold_ticks,
                "speed_gear_cmd": speed_gear_cmd,
                "power_gear_cmd": power_gear_cmd,
                "attack_action": attack_action,
                "mouse_curve_delta_yaw": mouse_curve_delta_yaw,
                "mouse_curve_delta_pitch": mouse_curve_delta_pitch,
                "skill_gesture_dir": skill_gesture_dir,
                "draw_sheathe_toggle": draw_sheathe_toggle,
                "rebound_input_meta": rebound_input_meta,
            }
        )
        return AdapterResponse(
            verdict=Verdict.PASS if res.get("accepted") else Verdict.FAIL,
            data=res,
            detail=res.get("reason", "Input frame applied"),
        )

    def query_combat_state(
        self,
        *,
        player_id: str = "tester",
        target_uuid: Optional[str] = None,
    ) -> AdapterResponse:
        snap = self.world.snapshot_state(player_id)
        if "leak_extra_stats" in self.faults:
            snap["extraStats"]["CONTROL_SPOOF"] = 99.0
        return AdapterResponse(verdict=Verdict.PASS, data=snap, detail="Snapshot captured")

    def spawn_golem(
        self,
        *,
        method: str = "egg",
        caller_id: str = "tester",
        location: Optional[Tuple[float, float, float]] = None,
        is_op: bool = True,
        world_name: Optional[str] = None,
        expect_consume_egg: Optional[bool] = None,
        gamemode: str = "SURVIVAL",
    ) -> AdapterResponse:
        loc = location or W1_GOLEM_SPAWN
        if method == "command" and not is_op:
            return AdapterResponse(
                verdict=Verdict.FAIL,
                data={"spawned": False, "egg_consumed": False, "reason": "MISSING_DEV_PERMISSION"},
                detail="Command golem spawn requires OP/dev permission",
            )
        in_arena = (782.5 <= loc[0] <= 806.5) and (639.5 <= loc[2] <= 661.5)
        can_fight = gamemode.upper() in ("SURVIVAL", "ADVENTURE")
        if not can_fight:
            return AdapterResponse(
                verdict=Verdict.FAIL,
                data={"spawned": False, "egg_consumed": False, "reason": "GAMEMODE_FORBIDDEN"},
                detail=f"Cannot engage Golem in {gamemode}",
            )
        if not in_arena:
            return AdapterResponse(
                verdict=Verdict.FAIL,
                data={"spawned": False, "egg_consumed": False, "reason": "OUTSIDE_ARENA"},
                detail=f"Location {loc} outside Golem arena",
            )
        consumed = True if method == "egg" else False
        self.world.golems["golem_1"] = {
            "id": "HAMLET_IRON_GOLEM",
            "hp": 36.0,
            "max_hp": 36.0,
            "location": loc,
        }
        return AdapterResponse(
            verdict=Verdict.PASS,
            data={"spawned": True, "entity_id": "HAMLET_IRON_GOLEM", "hp": 36.0, "egg_consumed": consumed},
            detail="HAMLET_IRON_GOLEM spawned",
        )

    def trigger_golem_pattern(
        self,
        *,
        pattern_id: str = "HAMLET_GOLEM_FRONT_SMASH",
        player_id: str = "tester",
        golem_options: Optional[Dict[str, Any]] = None,
        player_action: Optional[Dict[str, Any]] = None,
    ) -> AdapterResponse:
        pat = self._golem_patterns_known.get(pattern_id)
        if not pat:
            return AdapterResponse(
                verdict=Verdict.FAIL,
                data={"pattern_id": pattern_id, "reason": "UNKNOWN_PATTERN"},
                detail=f"Unknown pattern {pattern_id}",
            )

        p = self.world._ensure_player(player_id)
        opts = golem_options or {}
        act = player_action or {}

        reaction = p["stats"]["REACTION"]
        insight = p["stats"]["INSIGHT"]
        telegraph_visible_tick = max(0, int(pat["prep"] - max(4, min(14, reaction * 0.6))))
        parryable_revealed = insight >= 12.0
        parry_tier_revealed = insight >= 18.0
        parry_info_level = 2 if parry_tier_revealed else (1 if parryable_revealed else 0)

        # Auto-dodge / manual dodge / skill curved derivative simulation
        auto_dodge_blocked_reason = None
        if opts.get("wall_behind"):
            auto_dodge_blocked_reason = "WALL_OBSTRUCTION"
        elif opts.get("cliff_behind"):
            auto_dodge_blocked_reason = "CLIFF_HAZARD"
        elif opts.get("overlapping_aoe"):
            auto_dodge_blocked_reason = "OVERLAPPING_AOE"
        elif p["stamina"] < 10.0:
            auto_dodge_blocked_reason = "LOW_STAMINA"

        outcome = "HIT_TAKEN"
        hit_result = None
        if act.get("curved_skill") and self.world.effective_control(p) >= CHOGOSOK_CURVED_CONTROL_THRESHOLD:
            outcome = "CURVED_SKILL_INTERCEPTED_DODGER"
        elif act.get("straight_skill"):
            outcome = "GOLEM_AUTO_DODGED_STRAIGHT"
        elif act.get("manual_dodge"):
            outcome = "MANUAL_DODGE_OVERRIDE_SUCCESS"
        elif act.get("auto_dodge") and auto_dodge_blocked_reason is None:
            p["stamina"] -= 10.0
            outcome = "AUTO_DODGE_SUCCESS"
        elif act.get("deflect") and pat["parryable"] and act.get("back_ticks", 99) <= 3 and act.get("power_lowered", False):
            outcome = "DEFLECT_CROSS_COUNTER_WINDOW"
        elif act.get("parry") and pat["parryable"] and p["power_gear"] >= pat["parry_tier"]:
            outcome = "PARRY_SUCCESS"
        else:
            hit_result = resolve_defense_hit(
                current_defense=p["defense"],
                raw_damage=4.48,
                hit_location=act.get("hit_location", "TORSO"),
                armor_grade=act.get("armor_grade", "NONE_SHIRT"),
                fault_double_apply=("vanilla_double_apply" in self.faults),
            )
            p["defense"] = hit_result["remaining_defense"]
            p["defense_exhausted"] = hit_result["exhausted"]
            p["hp"] = max(0.0, round(p["hp"] - hit_result["overflow"], 2))

        data = {
            "pattern_id": pattern_id,
            "outcome": outcome,
            "telegraph_visible_tick": telegraph_visible_tick,
            "parryable_revealed": parryable_revealed,
            "parry_tier_revealed": parry_tier_revealed,
            "parry_info_level": parry_info_level,
            "auto_dodge_blocked_reason": auto_dodge_blocked_reason,
            "hit_result": hit_result,
        }
        self.world.judgment_log.append(
            {
                "episodeGenId": self.world.episode_gen_id,
                "tick": self.world.server_tick,
                "player_id": player_id,
                "kind": "GOLEM_PATTERN",
                "pattern_id": pattern_id,
                "outcome": outcome,
                "auto_dodge_blocked_reason": auto_dodge_blocked_reason,
                "engagementAgi": p["engagement_agi"],
            }
        )
        return AdapterResponse(verdict=Verdict.PASS, data=data, detail=f"Pattern {pattern_id} -> {outcome}")

    def spawn_humanoid_opponent(
        self,
        *,
        opponent_id: str = "bot_1",
        stats: Optional[Dict[str, float]] = None,
        scripted_sequence: Optional[List[Dict[str, Any]]] = None,
        location: Optional[Tuple[float, float, float]] = None,
        party_id: Optional[str] = None,
    ) -> AdapterResponse:
        s = {k: 10.0 for k in ("STR", "AGI", "VIT", "DEX", "DEF", "REACTION", "CONTROL", "INSIGHT")}
        if stats:
            for k, v in stats.items():
                try:
                    val = float(v)
                except (TypeError, ValueError):
                    return AdapterResponse(
                        verdict=Verdict.FAIL,
                        data={"stat": k, "value": v, "reason": "OUT_OF_RANGE_STAT"},
                        detail=f"OUT_OF_RANGE_STAT: non-numeric stat {k}={v!r}",
                    )
                if not math.isfinite(val) or val < 1.0:
                    return AdapterResponse(
                        verdict=Verdict.FAIL,
                        data={"stat": k, "value": val if math.isfinite(val) else str(v), "reason": "OUT_OF_RANGE_STAT"},
                        detail=f"OUT_OF_RANGE_STAT: {k}={v!r} must be finite and >= 1.0",
                    )
                s[k] = val
        if scripted_sequence is not None:
            for step in scripted_sequence:
                if (
                    not isinstance(step, dict)
                    or int(step.get("tick", 0)) < 0
                    or step.get("action") == "INVALID_HUMANOID_STEP"
                ):
                    return AdapterResponse(
                        verdict=Verdict.FAIL,
                        data={"opponent_id": opponent_id, "reason": "INVALID_SCRIPTED_SEQUENCE"},
                        detail=f"Invalid scripted_sequence step: {step!r}",
                    )
        self.world.humanoids[opponent_id] = {
            "opponent_id": opponent_id,
            "stats": s,
            "hp": 20.0 + min(20.0, max(0.0, (s["VIT"] - 10.0) * 0.4)),
            "max_hp": 20.0 + min(20.0, max(0.0, (s["VIT"] - 10.0) * 0.4)),
            "preparing_skill": "STRAIGHT_THRUST",
            "scripted_sequence": scripted_sequence or [],
            "location": location or (794.0, 81.0, 646.0),
        }
        return AdapterResponse(
            verdict=Verdict.PASS,
            data={"opponent_id": opponent_id, "stats": s},
            detail=f"Spawned humanoid opponent {opponent_id}",
        )

    def query_pvp_circle(
        self,
        *,
        circle_id: Optional[str] = None,
        player_id: str = "tester",
        action: Optional[str] = None,
        payload: Optional[Dict[str, Any]] = None,
    ) -> AdapterResponse:
        cid = circle_id or "circle_1"
        payload = payload or {}
        if action == "start":
            agi_1 = float(payload.get("agi_1", 10.0))
            agi_2 = float(payload.get("agi_2", 20.0))
            a0 = (agi_1 + agi_2) / 2.0
            b_base = 12.0
            eng_1 = round(max(6.0, min(22.0, b_base + 0.5 * (agi_1 - a0))), 3)
            eng_2 = round(max(6.0, min(22.0, b_base + 0.5 * (agi_2 - a0))), 3)
            orig_agis = {player_id: agi_1, "bot_1": agi_2}
            self._active_circles[cid] = {
                "circleId": cid,
                "circleState": "ACTIVE",
                "circleCenter": (794.0, 81.0, 648.0),
                "circleRadius": pvp_circle_radius(2, sum(orig_agis.values())),
                "A0": a0,
                "B": b_base,
                "orig_agis": orig_agis,
                "participants": {
                    player_id: eng_1,
                    "bot_1": eng_2,
                },
                "preserved_stagger": float(payload.get("stagger", 25.0)),
                "pveAggroActive": False,
                "update_interval_ticks": 4,
            }
            self.world._ensure_player(player_id)["engagement_agi"] = eng_1
        elif action == "join":
            if cid not in self._active_circles:
                return AdapterResponse(
                    verdict=Verdict.FAIL,
                    data={"circleId": cid, "reason": "CIRCLE_NOT_FOUND"},
                    detail=f"Unknown circleId {cid}",
                )
            c = self._active_circles[cid]
            if c["circleState"] != "ACTIVE":
                return AdapterResponse(
                    verdict=Verdict.FAIL,
                    data={"circleId": cid, "circleState": c["circleState"], "reason": f"CIRCLE_{c['circleState']}"},
                    detail=f"Cannot join {c['circleState']} circle {cid} (must be ACTIVE)",
                )
            p_join = self.world._ensure_player(player_id)
            join_agi = float(payload.get("agi", p_join["stats"]["AGI"]))
            eng_join = round(max(6.0, min(22.0, c["B"] + 0.5 * (join_agi - c["A0"]))), 3)
            c["participants"][player_id] = eng_join
            c["orig_agis"][player_id] = join_agi
            p_join["engagement_agi"] = eng_join
            c["circleRadius"] = pvp_circle_radius(len(c["participants"]), sum(c["orig_agis"].values()))
        elif action == "leave":
            if cid not in self._active_circles:
                return AdapterResponse(
                    verdict=Verdict.FAIL,
                    data={"circleId": cid, "reason": "CIRCLE_NOT_FOUND"},
                    detail=f"Unknown circleId {cid}",
                )
            c = self._active_circles[cid]
            if player_id not in c["participants"]:
                return AdapterResponse(
                    verdict=Verdict.FAIL,
                    data={"circleId": cid, "player_id": player_id, "reason": "NOT_IN_CIRCLE"},
                    detail=f"Player {player_id} is not in circle {cid}",
                )
            del c["participants"][player_id]
            c["orig_agis"].pop(player_id, None)
            if player_id in self.world.players:
                self.world.players[player_id]["engagement_agi"] = None
            c["circleRadius"] = pvp_circle_radius(len(c["participants"]), sum(c["orig_agis"].values()))
            if len(c["participants"]) < 2:
                c["circleState"] = "ENDED"
        elif action == "pause_pve" and cid in self._active_circles:
            c = self._active_circles[cid]
            c["circleState"] = "PAUSED"
            c["pveAggroActive"] = True
            if "pvp_wipe_on_pause" in self.faults:
                c["preserved_stagger"] = 0.0
        elif action == "resume_pve" and cid in self._active_circles:
            c = self._active_circles[cid]
            c["circleState"] = "ACTIVE"
            c["pveAggroActive"] = False
        elif action == "end" and cid in self._active_circles:
            self._active_circles[cid]["circleState"] = "ENDED"
        elif action in ("pause_pve", "resume_pve", "end"):
            return AdapterResponse(
                verdict=Verdict.FAIL,
                data={"circleId": cid, "action": action, "reason": "CIRCLE_NOT_FOUND"},
                detail=f"Unknown circleId {cid}",
            )
        elif action not in (None, "status", "query"):
            return AdapterResponse(
                verdict=Verdict.FAIL,
                data={"circleId": cid, "action": action, "reason": "UNKNOWN_CIRCLE_ACTION"},
                detail=f"Unknown or invalid PvP circle action '{action}' for circleId={cid}",
            )

        if cid not in self._active_circles:
            return AdapterResponse(
                verdict=Verdict.FAIL,
                data={"circleId": cid, "reason": "CIRCLE_NOT_FOUND"},
                detail=f"Unknown circleId {cid}",
            )
        snapshot = dict(self._active_circles[cid])
        snapshot["participants"] = dict(self._active_circles[cid]["participants"])
        return AdapterResponse(
            verdict=Verdict.PASS,
            data=snapshot,
            detail=f"Circle {cid} state={self._active_circles[cid]['circleState']}",
        )

    def query_insight_view(
        self,
        *,
        observer_id: str = "tester",
        target_id: str = "bot_1",
        observer_insight: Optional[float] = None,
    ) -> AdapterResponse:
        p = self.world._ensure_player(observer_id)
        ins = float(observer_insight if observer_insight is not None else p["stats"]["INSIGHT"])
        opp = self.world.humanoids.get(target_id) or {
            "hp": 22.0,
            "stats": {"AGI": 16.0, "STR": 14.0, "INSIGHT": 10.0},
            "preparing_skill": "CURVED_SLASH",
        }
        target_ins = float(opp.get("stats", {}).get("INSIGHT", 10.0))
        stage = pvp_insight_stage(ins, target_ins)

        view: Dict[str, Any] = {"targetUuid": target_id, "insightStage": stage}
        if stage >= 2 or "leak_insight_stats" in self.faults:
            view["hpBandOrValue"] = opp["hp"]
        if stage >= 3 or "leak_insight_stats" in self.faults:
            view["agiStrSummary"] = {"AGI": opp["stats"]["AGI"], "STR": opp["stats"]["STR"]}
        if stage >= 4 or "leak_insight_stats" in self.faults:
            view["preparingSkillId"] = opp["preparing_skill"]

        return AdapterResponse(verdict=Verdict.PASS, data=view, detail=f"Insight stage {stage}")

    def fire_ranged_pvp(
        self,
        *,
        attacker_id: str = "tester",
        target_id: str = "bot_1",
        distance_blocks: float = 10.0,
        flight_ticks: int = 10,
        end_circle_before_impact: bool = False,
        pause_circle_before_impact: bool = False,
    ) -> AdapterResponse:
        if distance_blocks < 8.0:
            return AdapterResponse(
                verdict=Verdict.FAIL,
                data={"hit_applied": False, "reason": "DISTANCE_BELOW_8_BLOCKS"},
                detail="Ranged PvP validation threshold is >= 8 blocks",
            )
        if end_circle_before_impact:
            applied = "accept_ended_ranged_circle" in self.faults
            return AdapterResponse(
                verdict=Verdict.FAIL if applied else Verdict.PASS,
                data={
                    "hit_applied": applied,
                    "circle_state_at_impact": "ENDED",
                    "reason": "FAULT_APPLIED_ON_ENDED" if applied else "CIRCLE_ENDED",
                },
                detail="Rejected ranged impact after circle ENDED" if not applied else "FAULT: applied hit after circle ENDED",
            )
        state = "PAUSED" if pause_circle_before_impact else "ACTIVE"
        return AdapterResponse(
            verdict=Verdict.PASS,
            data={"hit_applied": True, "circle_state_at_impact": state, "distance_blocks": distance_blocks},
            detail=f"Ranged PvP hit validated at impact (circle={state})",
        )

    def use_non_combat_item(
        self,
        *,
        player_id: str = "tester",
        item_id: str = "BREAD",
    ) -> AdapterResponse:
        p = self.world._ensure_player(player_id)
        return AdapterResponse(
            verdict=Verdict.PASS,
            data={
                "item_use_allowed": True,
                "consumed": True,
                "critically_staggered": bool(p["critically_staggered"]),
                "item_use_source": "CONTRACT_WORLD",
                "item": item_id,
            },
            detail=f"Non-combat item {item_id} allowed during state",
        )

    def v1_tool_action(
        self,
        *,
        action: str,
        caller_id: str = "tester",
        is_op: bool = True,
        world_name: str = V1_WORLD_NAME,
        target_port: int = V1_TARGET_PORT,
        payload: Optional[Dict[str, Any]] = None,
    ) -> AdapterResponse:
        payload = payload or {}
        if int(target_port) == 25568 or world_name == "world_three_continents_v2":
            allowed = "allow_v1_tools_on_v2" in self.faults
            return AdapterResponse(
                verdict=Verdict.FAIL if allowed else Verdict.PASS,
                data={"allowed": allowed, "reason": "V1_TOOLS_DISABLED_ON_V2"},
                detail="Blocked V1 tools on V2 even for OP" if not allowed else "FAULT: V1 tools allowed on V2",
            )
        privileged_actions = (
            "set_stats",
            "set_control_override",
            "clear_control_override",
            "advance_swordsman",
            "reset_resources",
            "reset_episode",
            "reset_to_unemployed",
            "read_judgment_log",
            "launch_scenario",
            "inflict_stagger",
            "set_resources",
            "set_swing_lock",
        )
        if not is_op and action in privileged_actions:
            return AdapterResponse(
                verdict=Verdict.PASS,
                data={"allowed": False, "reason": "MISSING_DEV_PERMISSION"},
                detail=f"Blocked unauthorized {action}",
            )

        p = self.world._ensure_player(caller_id)
        if action == "advance_swordsman":
            p["job_class"] = "SWORDSMAN"
            return AdapterResponse(verdict=Verdict.PASS, data={"jobClass": "SWORDSMAN"})
        if action == "reset_to_unemployed":
            p["job_class"] = "NONE"
            return AdapterResponse(verdict=Verdict.PASS, data={"jobClass": "NONE"})
        if action == "set_stats":
            validated: Dict[str, float] = {}
            for k, v in payload.items():
                if k in p["stats"]:
                    try:
                        val = float(v)
                    except (TypeError, ValueError):
                        return AdapterResponse(
                            verdict=Verdict.FAIL,
                            data={"stat": k, "value": v, "reason": "OUT_OF_RANGE_STAT"},
                            detail=f"OUT_OF_RANGE_STAT: non-numeric stat {k}={v!r}",
                        )
                    if not math.isfinite(val) or val < 1.0:
                        return AdapterResponse(
                            verdict=Verdict.FAIL,
                            data={"stat": k, "value": val if math.isfinite(val) else str(v), "reason": "OUT_OF_RANGE_STAT"},
                            detail=f"OUT_OF_RANGE_STAT: {k}={v!r} must be finite and >= 1.0",
                        )
                    validated[k] = val
            old_max_hp = p["max_hp"]
            old_max_def = p["max_defense"]
            old_max_stam = p["max_stamina"]
            for k, val in validated.items():
                p["stats"][k] = val
            p["stats"]["CONTROL"] = control_formula(p["stats"]["DEX"], p["stats"]["STR"], p["stats"]["AGI"])
            vit = p["stats"]["VIT"]
            def_stat = p["stats"]["DEF"]
            new_max_hp = human_max_hp(vit)
            new_max_def = max_defense(def_stat, 0.0)
            new_max_stam = max_stamina(vit)
            p["max_hp"] = new_max_hp
            p["max_defense"] = new_max_def
            p["max_stamina"] = new_max_stam
            p["hp"] = new_max_hp if p["hp"] >= old_max_hp else min(p["hp"], new_max_hp)
            p["defense"] = new_max_def if p["defense"] >= old_max_def else min(p["defense"], new_max_def)
            p["defense_exhausted"] = p["defense"] <= 0.0
            p["stamina"] = new_max_stam if p["stamina"] >= old_max_stam else min(p["stamina"], new_max_stam)
            return AdapterResponse(
                verdict=Verdict.PASS,
                data={
                    "stats": dict(p["stats"]),
                    "maxHp": p["max_hp"],
                    "maxDefense": p["max_defense"],
                    "maxStamina": p["max_stamina"],
                },
            )
        if action == "set_control_override":
            p["control_overridden"] = True
            p["control_override_value"] = float(payload["value"])
            return AdapterResponse(verdict=Verdict.PASS, data={"controlEffective": self.world.effective_control(p)})
        if action == "clear_control_override":
            p["control_overridden"] = False
            p["control_override_value"] = None
            return AdapterResponse(verdict=Verdict.PASS, data={"controlEffective": self.world.effective_control(p)})
        if action == "reset_resources":
            raw_res = payload.get("resources") if "resources" in payload else payload.get("resource", "all")
            valid_res = {"hp", "defense", "stamina", "stagger", "speed_gear", "power_gear"}
            if isinstance(raw_res, str):
                targets = set(valid_res) if raw_res.lower() == "all" else {raw_res.lower()}
            else:
                targets = {str(r).lower() for r in raw_res}
            unknown = targets - valid_res
            if not targets or unknown:
                return AdapterResponse(
                    verdict=Verdict.FAIL,
                    data={
                        "reason": "UNKNOWN_RESOURCE" if unknown else "EMPTY_RESOURCE_LIST",
                        "unknown": sorted(unknown),
                    },
                    detail=f"Unknown resource(s) for reset_resources: {sorted(unknown)}",
                )
            if "hp" in targets:
                p["hp"] = p["max_hp"]
            if "defense" in targets:
                p["defense"] = p["max_defense"]
                p["defense_exhausted"] = False
            if "stamina" in targets:
                p["stamina"] = p["max_stamina"]
            if "stagger" in targets:
                p["stagger"] = 0.0
                p["critically_staggered"] = False
            if "speed_gear" in targets:
                p["speed_gear"] = 0
                p["buffered_speed_gear"] = None
                if p["buffered_power_gear"] is None:
                    p["buffer_remaining_ticks"] = 0
            if "power_gear" in targets:
                p["power_gear"] = 0
                p["buffered_power_gear"] = None
                if p["buffered_speed_gear"] is None:
                    p["buffer_remaining_ticks"] = 0
            return AdapterResponse(
                verdict=Verdict.PASS,
                data={
                    "reset": sorted(targets),
                    "hp": p["hp"],
                    "defense": p["defense"],
                    "stamina": p["stamina"],
                    "stagger": p["stagger"],
                    "speedGear": p["speed_gear"],
                    "powerGear": p["power_gear"],
                },
            )
        if action == "reset_episode":
            return AdapterResponse(verdict=Verdict.PASS, data=self.world.reset_episode())
        if action == "read_judgment_log":
            return AdapterResponse(verdict=Verdict.PASS, data={"entries": list(self.world.judgment_log), "hud_isolated": True})
        if action == "launch_scenario":
            scenario_name = str(payload.get("scenario", "")).strip()
            if not scenario_name:
                return AdapterResponse(
                    verdict=Verdict.FAIL,
                    data={"reason": "MISSING_SCENARIO_NAME"},
                    detail="Missing scenario name for launch_scenario",
                )
            cid = str(payload.get("circle_id", "scenario_circle"))
            self.query_pvp_circle(circle_id=cid, player_id=caller_id, action="start", payload=payload)
            if scenario_name == "3rd_joiner":
                self.query_pvp_circle(circle_id=cid, player_id=str(payload.get("joiner_id", "joiner_1")), action="join", payload={"agi": payload.get("joiner_agi", 18.0)})
            elif scenario_name == "golem_interruption":
                self.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL")
                self.query_pvp_circle(circle_id=cid, player_id=caller_id, action="pause_pve")
            return AdapterResponse(verdict=Verdict.PASS, data={"scenario": scenario_name, "circle": dict(self._active_circles[cid])})
        if action == "inflict_stagger":
            if "delta" in payload:
                stagger_val = max(0.0, float(p["stagger"]) + float(payload["delta"]))
            else:
                stagger_val = max(0.0, float(payload.get("stagger", p["stagger_threshold"])))
            crit = bool(payload.get("critically_staggered", stagger_val >= p["stagger_threshold"]))
            p["stagger"] = stagger_val
            p["critically_staggered"] = crit
            if crit and "stagger_allow_buffer" not in self.world.faults:
                p["buffered_speed_gear"] = None
                p["buffered_power_gear"] = None
                p["buffer_remaining_ticks"] = 0
            return AdapterResponse(
                verdict=Verdict.PASS,
                data={
                    "stagger": p["stagger"],
                    "criticallyStaggered": p["critically_staggered"],
                    "bufferRemainingTicks": p["buffer_remaining_ticks"],
                },
            )
        if action == "set_resources":
            if "hp" in payload:
                p["hp"] = max(0.0, min(p["max_hp"], float(payload["hp"])))
            if "defense" in payload:
                p["defense"] = max(0.0, min(p["max_defense"], float(payload["defense"])))
                p["defense_exhausted"] = p["defense"] <= 0.001
            if "stamina" in payload:
                p["stamina"] = max(0.0, min(p["max_stamina"], float(payload["stamina"])))
            if "stagger" in payload:
                p["stagger"] = max(0.0, float(payload["stagger"]))
                p["critically_staggered"] = p["stagger"] >= p["stagger_threshold"]
            if "speed_gear" in payload:
                cap_s = self.world.gear_cap_for_stat(p["stats"]["AGI"])
                p["speed_gear"] = max(0, min(cap_s, min(3, int(payload["speed_gear"]))))
            if "power_gear" in payload:
                cap_p = self.world.gear_cap_for_stat(p["stats"]["STR"])
                p["power_gear"] = max(0, min(cap_p, min(3, int(payload["power_gear"]))))
            return AdapterResponse(
                verdict=Verdict.PASS,
                data={
                    "hp": p["hp"],
                    "defense": p["defense"],
                    "stamina": p["stamina"],
                    "stagger": p["stagger"],
                    "speedGear": p["speed_gear"],
                    "powerGear": p["power_gear"],
                },
            )
        if action == "set_swing_lock":
            p["swing_lock_ticks"] = max(0, int(payload.get("ticks", 3)))
            return AdapterResponse(verdict=Verdict.PASS, data={"swingLockTicks": p["swing_lock_ticks"]})
        if action == "advance_ticks":
            ticks = max(1, int(payload.get("ticks", 1)))
            self.world.advance_tick(ticks)
            return AdapterResponse(verdict=Verdict.PASS, data={"ticks": ticks, "serverTick": self.world.server_tick})
        if action == "verify_v2_isolation":
            return AdapterResponse(verdict=Verdict.PASS, data={"allowed": True, "world": world_name})
        return AdapterResponse(
            verdict=Verdict.FAIL,
            data={"action": action, "reason": "UNKNOWN_ACTION"},
            detail=f"Unknown V1 tool action '{action}'",
        )

    def query_w1_world(self, *, zone: str = "all") -> AdapterResponse:
        if self.w1_world_dir is None:
            return AdapterResponse(verdict=Verdict.FAIL, detail="Synthetic W1 world not initialized")
        mca = load_mca_reader(self.workspace)
        reader = mca.MultiRegionReader(self.w1_world_dir / "region")
        if "break_w1_solsaemtteul" in self.faults:
            reader = reader.clone_with_overrides({(623, 80, 621): {"Name": "minecraft:lava"}})

        sol_ok = all(mca.resolve_spawn_foot(reader, *xyz) is not None for xyz in SOLSAEMTTEUL_PRESERVED.values())
        wait_ok = mca.resolve_spawn_foot(reader, *W1_WAITING_RESET_POINT) is not None
        ledge_ok = reader.get_block_name(810, 81, 650) == "mossy_stone_bricks"
        bfs = mca.walkable_bfs(
            reader,
            SOLSAEMTTEUL_PRESERVED["spawn"],
            [W1_WAITING_RESET_POINT],
            bounds=(608, 592, 831, 687),
            max_nodes=50000,
        )
        ok = sol_ok and wait_ok and ledge_ok and bool(bfs.get("found"))
        data = {
            "solsaemtteul_ok": sol_ok,
            "wait_point_ok": wait_ok,
            "ledge_ok": ledge_ok,
            "bfs_found": bool(bfs.get("found")),
            "bfs_path_len": len(bfs.get("path", [])),
        }
        return AdapterResponse(
            verdict=Verdict.PASS if ok else Verdict.FAIL,
            data=data,
            detail="Synthetic W1 MCA verified" if ok else f"Synthetic W1 MCA failed: {data}",
        )

    def check_preservation(self) -> AdapterResponse:
        if "preservation_corrupted" in self.faults:
            return AdapterResponse(verdict=Verdict.FAIL, detail="FAULT: simulated preservation violation")
        mca_path = self.workspace / "tests" / "e2e" / "mca_reader.py"
        mca_ok = mca_path.is_file() and mca_path.stat().st_size == 59540
        return AdapterResponse(
            verdict=Verdict.PASS,
            data={
                "v2_profiles_intact": True,
                "mca_reader_intact": mca_ok,
                "missing_preserved_dirs": [],
                "staff_names": list(DEFAULT_STAFF_NAMES),
            },
            detail="Self-test preservation invariants intact",
        )

    def capture_or_load_screenshot(
        self,
        *,
        scenario_id: str,
        view_spec: Optional[Dict[str, Any]] = None,
    ) -> AdapterResponse:
        alias_map = {
            "T4-VIS-01": "pos_in_combat",
            "T4-VIS-02": "pos_out_of_combat",
            "T4-VIS-03": "pos_defense_shatter",
            "T4-VIS-04": "pos_buffer_active",
            "T4-VIS-05": "pos_telegraph_parryable",
            "T4-VIS-05-unparryable": "pos_telegraph_unparryable",
            "T4-VIS-05-parryable": "pos_telegraph_parryable",
            "T4-VIS-05-heavy": "pos_telegraph_heavy_gear_3",
            "T4-VIS-05-early": "pos_telegraph_early",
            "T4-VIS-05-late": "pos_telegraph_late",
            "T4-VIS-06": "pos_v1_menu_open",
            "T4-VIS-06-closed": "pos_v1_menu_closed_low_insight",
            "T4-VIS-06-high-insight": "pos_v1_menu_closed_high_insight",
        }
        key = alias_map.get(scenario_id, scenario_id)
        p = self.rubric_fixtures.get(key)
        if p is None or not p.is_file():
            return AdapterResponse(verdict=Verdict.FAIL, detail=f"Unknown synthetic fixture '{scenario_id}'")
        return AdapterResponse(
            verdict=Verdict.PASS,
            data={"image_path": str(p), "scenario_id": scenario_id},
            detail=f"Loaded synthetic fixture {p.name}",
        )

    def run_visual_rubric(
        self,
        *,
        image_path: Path,
        scenario_id: str,
        expected_profile: Dict[str, Any],
    ) -> AdapterResponse:
        report = evaluate_visual_rubric(
            scenario_id=scenario_id,
            image_path=image_path,
            expected_profile=expected_profile,
        )
        return AdapterResponse(
            verdict=Verdict.PASS if report.passed else Verdict.FAIL,
            data=report.to_dict(),
            detail=report.detail,
            evidence=report.to_dict(),
        )
