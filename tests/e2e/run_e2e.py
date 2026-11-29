# -*- coding: utf-8 -*-
"""
Opaque-box E2E test suite runner for IsekaiRpg (Paper 1.21.8).
Pure-stdlib Python (3.7–3.13 compatible).

Executes all 150 Tier 1–4 requirement-driven cases:
  - Tier 1: 65 feature coverage cases (F1–F12)
  - Tier 2: 65 boundary & negative cases (F1–F12)
  - Tier 3: 14 cross-feature pairwise cases (T3-01..T3-14)
  - Tier 4: 6 real-world application scenarios (T4-S1..T4-S6)
Plus 36 deterministic negative-detector & regression checks (Neg-1A..Neg-5H) in --self-test mode.
"""

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
import zipfile
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

import doc_validators
import mca_reader
from fixtures import self_test_builder

DEFAULT_WORKSPACE = Path(r"C:\Users\eerrt\OneDrive\Documents\마인크래프트")
DEFAULT_SERVER = Path(r"C:\마인크래프트 로컬")


# ---------------------------------------------------------------------------
# Tooling, Server Properties & Classpath Discovery
# ---------------------------------------------------------------------------

def resolve_jdk21(explicit_bin=None):
    candidates = []
    if explicit_bin:
        candidates.append(Path(explicit_bin))
    if os.environ.get("JAVA_BIN"):
        candidates.append(Path(os.environ["JAVA_BIN"]))
    if os.environ.get("JAVA_HOME"):
        candidates.append(Path(os.environ["JAVA_HOME"]) / "bin")
    which_javac = shutil.which("javac")
    if which_javac:
        candidates.append(Path(which_javac).resolve().parent)
    mc_delta = (
        Path(os.path.expanduser("~"))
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
    )
    candidates.append(mc_delta)

    for d in candidates:
        javac = d / ("javac.exe" if os.name == "nt" else "javac")
        jar = d / ("jar.exe" if os.name == "nt" else "jar")
        java = d / ("java.exe" if os.name == "nt" else "java")
        if javac.is_file() and jar.is_file() and java.is_file():
            return {"bin_dir": d, "javac": javac, "jar": jar, "java": java}
    return None


def collect_server_library_jars(server_dir):
    libs = []
    lib_root = Path(server_dir) / "libraries"
    if lib_root.is_dir():
        for p in sorted(lib_root.rglob("*.jar")):
            libs.append(str(p))
    return libs


def read_server_level_name(server_dir):
    """Read level-name=... from server.properties (default 'world' if absent)."""
    props_path = Path(server_dir) / "server.properties"
    if not props_path.is_file():
        return "world"
    for raw in props_path.read_text(encoding="utf-8", errors="replace").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or line.startswith("!"):
            continue
        if "=" in line:
            k, v = line.split("=", 1)
            if k.strip() == "level-name":
                val = v.strip().replace("\\:", ":").replace("\\\\", "\\")
                if val:
                    return val
    return "world"


def resolve_hamlet_profile_id(workspace_dir, server_dir, world_name):
    """Resolve hamlet.active-profile from plugin config.yml or infer from world_name."""
    for cfg in (
        Path(server_dir) / "plugins" / "IsekaiRpg" / "config.yml",
        Path(workspace_dir) / "plugin" / "src" / "main" / "resources" / "config.yml",
    ):
        if cfg.is_file():
            parsed = mca_reader.parse_hamlet_config(cfg)
            if parsed.get("active_profile"):
                return parsed["active_profile"]
    if world_name == "world":
        return "trial_r00"
    return world_name


# ---------------------------------------------------------------------------
# Pure-Stdlib JAR, plugin.yml & Paper Log Validators
# ---------------------------------------------------------------------------

def parse_plugin_yml_minimal(text):
    """Pure-stdlib parser for plugin.yml fields (name, version, main, api-version, commands/aliases)."""
    info = {
        "name": None,
        "version": None,
        "main": None,
        "api-version": None,
        "has_status_cmd": False,
        "status_aliases": [],
        "status_permission": None,
    }
    lines = text.splitlines()
    in_commands = False
    in_status = False
    in_aliases = False

    for raw in lines:
        if not raw.strip() or raw.strip().startswith("#"):
            continue
        indent = len(raw) - len(raw.lstrip(" "))
        s = raw.strip()

        if indent == 0:
            in_commands = False
            in_status = False
            in_aliases = False
            if s.startswith("name:"):
                info["name"] = s.split(":", 1)[1].strip().strip("\"'")
            elif s.startswith("version:"):
                info["version"] = s.split(":", 1)[1].strip().strip("\"'")
            elif s.startswith("main:"):
                info["main"] = s.split(":", 1)[1].strip().strip("\"'")
            elif s.startswith("api-version:"):
                info["api-version"] = s.split(":", 1)[1].strip().strip("\"'")
            elif s.startswith("commands:"):
                in_commands = True
        elif in_commands:
            if indent <= 2:
                in_status = s.startswith("status:")
                in_aliases = False
                if in_status:
                    info["has_status_cmd"] = True
            elif in_status:
                if s.startswith("permission:"):
                    info["status_permission"] = s.split(":", 1)[1].strip().strip("\"'")
                    in_aliases = False
                elif s.startswith("aliases:"):
                    rhs = s.split(":", 1)[1].strip()
                    if rhs.startswith("[") and rhs.endswith("]"):
                        for part in rhs[1:-1].split(","):
                            al = part.strip().strip("\"'")
                            if al:
                                info["status_aliases"].append(al)
                        in_aliases = False
                    else:
                        in_aliases = True
                elif in_aliases and s.startswith("-"):
                    al = s[1:].strip().strip("\"'")
                    if al:
                        info["status_aliases"].append(al)
                elif ":" in s:
                    in_aliases = False
    return info


def validate_plugin_jar(jar_path):
    path = Path(jar_path)
    errors = []
    if not path.is_file():
        return {"passed": False, "errors": ["Missing JAR: %s" % path], "sha256": None, "plugin_yml": {}}

    sha256 = hashlib.sha256(path.read_bytes()).hexdigest()
    parsed = {}
    try:
        with zipfile.ZipFile(path, "r") as zf:
            names = set(zf.namelist())
            class_files = [n for n in names if n.startswith("com/isekai/rpg/") and n.endswith(".class")]
            if not class_files:
                errors.append("JAR contains no compiled com/isekai/rpg/*.class files")
            if "plugin.yml" not in names:
                errors.append("JAR missing plugin.yml")
            else:
                yml_text = zf.read("plugin.yml").decode("utf-8", errors="replace")
                parsed = parse_plugin_yml_minimal(yml_text)
                if parsed.get("name") != "IsekaiRpg":
                    errors.append("plugin.yml name expected 'IsekaiRpg', got %r" % parsed.get("name"))
                if parsed.get("version") != "0.1.0":
                    errors.append("plugin.yml version expected '0.1.0', got %r" % parsed.get("version"))
                if parsed.get("main") != "com.isekai.rpg.IsekaiRpgPlugin":
                    errors.append("plugin.yml main expected 'com.isekai.rpg.IsekaiRpgPlugin', got %r" % parsed.get("main"))
                api_ver = str(parsed.get("api-version") or "")
                if not api_ver.startswith("1.21"):
                    errors.append("plugin.yml api-version expected '1.21*', got %r" % api_ver)
                if not parsed.get("has_status_cmd"):
                    errors.append("plugin.yml missing 'status' command")
                if "상태창" not in parsed.get("status_aliases", []):
                    errors.append("plugin.yml 'status' command missing '상태창' alias (found: %s)" % parsed.get("status_aliases"))
    except zipfile.BadZipFile as exc:
        errors.append("Corrupt JAR file: %s" % exc)

    return {"passed": len(errors) == 0, "errors": errors, "sha256": sha256, "plugin_yml": parsed}


def validate_paper_log(log_path, require_plugin_enabled=True, require_clean_shutdown=True):
    path = Path(log_path)
    errors = []
    if not path.is_file():
        return {"passed": False, "errors": ["Missing Paper log: %s" % path]}

    text = path.read_text(encoding="utf-8", errors="replace")
    if "Done (" not in text:
        errors.append("Paper log missing 'Done (...)!' startup completion marker")

    if require_plugin_enabled:
        if "Enabling IsekaiRpg" not in text:
            errors.append("Paper log missing 'Enabling IsekaiRpg' plugin enablement line")

    if require_clean_shutdown:
        if "All dimensions are saved" not in text:
            errors.append("Paper log missing 'All dimensions are saved' clean shutdown marker")

    bad_patterns = [
        "Error occurred while enabling IsekaiRpg",
        "NullPointerException",
        "ClassCastException",
        "NoClassDefFoundError",
        "NoSuchMethodError",
        "IllegalArgumentException",
        "IllegalStateException",
        "IndexOutOfBoundsException",
        "UnsupportedOperationException",
        "Exception in thread",
        "Caused by:",
    ]
    for line in text.splitlines():
        if any(bp in line for bp in bad_patterns):
            errors.append("Paper log error line: %s" % line.strip()[:120])
        elif ("SEVERE" in line or "ERROR" in line) and ("IsekaiRpg" in line or "com.isekai.rpg" in line):
            errors.append("Plugin error in Paper log: %s" % line.strip()[:120])

    return {"passed": len(errors) == 0, "errors": errors}


# ---------------------------------------------------------------------------
# Java Contract Harness Compiler & Executor (--out file isolation)
# ---------------------------------------------------------------------------

def run_java_harness(jar_path, server_dir, jdk_info, work_tmp_dir, jvm_props=None, spawn_xyz=None):
    """Compile and run tests/e2e/java/E2EContractHarness.java against jar_path + server libs."""
    harness_java = SCRIPT_DIR / "java" / "E2EContractHarness.java"
    if not harness_java.is_file():
        return {"ok": False, "error": "Missing E2EContractHarness.java", "cases": {}}
    if jdk_info is None:
        return {"ok": False, "error": "JDK 21 (javac/java) not found", "cases": {}}
    if not Path(jar_path).is_file():
        return {"ok": False, "error": "Missing plugin JAR: %s" % jar_path, "cases": {}}

    cls_dir = Path(work_tmp_dir) / "harness_classes"
    data_dir = Path(work_tmp_dir) / "harness_data"
    out_json = Path(work_tmp_dir) / "harness_out.json"
    shutil.rmtree(cls_dir, ignore_errors=True)
    shutil.rmtree(data_dir, ignore_errors=True)
    if out_json.exists():
        out_json.unlink()
    cls_dir.mkdir(parents=True, exist_ok=True)
    data_dir.mkdir(parents=True, exist_ok=True)

    cp_entries = [str(jar_path)] + collect_server_library_jars(server_dir)
    cp_str = os.pathsep.join(cp_entries)

    compile_cmd = [
        str(jdk_info["javac"]),
        "--release", "21",
        "-encoding", "UTF-8",
        "-cp", cp_str,
        "-d", str(cls_dir),
        str(harness_java),
    ]
    try:
        comp = subprocess.run(
            compile_cmd, capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=60
        )
    except subprocess.TimeoutExpired as exc:
        return {
            "ok": False,
            "error": "E2EContractHarness compilation timed out after %ss" % exc.timeout,
            "cases": {},
        }
    if comp.returncode != 0:
        return {
            "ok": False,
            "error": "E2EContractHarness compilation failed:\n%s\n%s" % (comp.stdout.strip(), comp.stderr.strip()),
            "cases": {},
        }

    run_cp = str(cls_dir) + os.pathsep + cp_str
    run_cmd = [str(jdk_info["java"]), "-Dfile.encoding=UTF-8"]
    if jvm_props:
        for k, v in jvm_props.items():
            run_cmd.append("-D%s=%s" % (k, v))
    run_cmd.extend([
        "-cp", run_cp, "E2EContractHarness",
        "--data-dir", str(data_dir),
        "--out", str(out_json),
    ])
    if spawn_xyz is not None and len(spawn_xyz) >= 3:
        run_cmd.extend([
            "--spawn-x", str(spawn_xyz[0]),
            "--spawn-y", str(spawn_xyz[1]),
            "--spawn-z", str(spawn_xyz[2]),
        ])

    try:
        proc = subprocess.run(
            run_cmd, capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=45
        )
    except subprocess.TimeoutExpired as exc:
        return {
            "ok": False,
            "error": "E2EContractHarness timed out after %ss" % exc.timeout,
            "cases": {},
        }
    if proc.returncode != 0:
        return {
            "ok": False,
            "error": "E2EContractHarness exited %d:\n%s\n%s" % (proc.returncode, proc.stdout.strip(), proc.stderr.strip()),
            "cases": {},
        }

    if not out_json.is_file():
        return {"ok": False, "error": "E2EContractHarness did not write --out JSON file", "cases": {}}

    try:
        payload = json.loads(out_json.read_text(encoding="utf-8"))
    except Exception as exc:
        return {"ok": False, "error": "Invalid JSON in E2EContractHarness --out file: %s" % exc, "cases": {}}

    cases_map = {c["id"]: c for c in payload.get("cases", [])}
    return {
        "ok": True,
        "error": None,
        "cases": cases_map,
        "harness_ok": payload.get("harness_ok", False),
        "capabilities": payload.get("capabilities", {"m3_combat": True, "m3_entity": True, "m3_endgame": True}),
    }


# ---------------------------------------------------------------------------
# Case Registry & Evaluator (150 Cases across Tiers 1–4)
# ---------------------------------------------------------------------------

class CaseRecorder(object):
    def __init__(self, mode, tier_filter):
        self.mode = mode
        self.tier_filter = tier_filter
        self.results = []

    def add(self, case_id, tier, feature, status, detail):
        if self.tier_filter != "all" and str(tier) != str(self.tier_filter):
            return
        self.results.append({
            "id": case_id,
            "tier": tier,
            "feature": feature,
            "status": status,
            "detail": detail,
        })

    def skip_or_fail(self, case_id, tier, feature, reason):
        status = "FAIL" if self.mode == "full" else "SKIP"
        self.add(case_id, tier, feature, status, reason or "Pending prerequisite")

    def from_bool(self, case_id, tier, feature, ok, detail):
        self.add(case_id, tier, feature, "PASS" if ok else "FAIL", detail)

    def from_java(self, case_id, tier, feature, java_res, java_key=None, required_caps=()):
        key = java_key or case_id
        if not java_res.get("ok"):
            self.skip_or_fail(case_id, tier, feature, java_res.get("error") or "Java harness unavailable")
            return
        if self.mode in ("auto", "first-pass") and required_caps:
            caps = java_res.get("capabilities", {})
            for cap in required_caps:
                if not caps.get(cap, True):
                    self.skip_or_fail(case_id, tier, feature, "Module '%s' not yet implemented (M3 pending)" % cap)
                    return
        entry = java_res["cases"].get(key)
        if not entry:
            self.add(case_id, tier, feature, "FAIL", "Missing case '%s' in E2EContractHarness output" % key)
            return
        self.add(case_id, tier, feature, "PASS" if entry["passed"] else "FAIL", entry["detail"])


def _safe_fail_res(reason, extra=None):
    base = {"passed": False, "errors": [reason]}
    if extra:
        base.update(extra)
    return base


def _join_errs(*res_objs, fallback="Check failed"):
    errs = []
    for r in res_objs:
        if isinstance(r, dict):
            errs.extend([e for e in r.get("errors", []) if e])
    return "; ".join(errs) if errs else fallback


def evaluate_suite(
    workspace_dir,
    server_dir,
    mode,
    tier_filter,
    jdk_info,
    work_tmp_dir,
    check_deploy_sync=True,
    world_name_override=None,
    hamlet_profile_override=None,
):
    ws = Path(workspace_dir)
    srv = Path(server_dir)
    rec = CaseRecorder(mode, tier_filter)

    if mode == "first-pass":
        world_name = world_name_override or "world"
        profile_id = hamlet_profile_override or "trial_r00"
        require_interior = False
    else:
        world_name = world_name_override or read_server_level_name(srv)
        profile_id = hamlet_profile_override or resolve_hamlet_profile_id(ws, srv, world_name)
        require_interior = True

    profile = mca_reader.resolve_hamlet_profile(profile_id, server_dir=srv, workspace_dir=ws)

    world_dir = srv / world_name
    region_dir = world_dir / "region"
    verify_mc = world_dir / "datapacks" / "hamlet_first_pass" / "data" / "hamlet" / "function" / "verify.mcfunction"
    sb_path = world_dir / "data" / "scoreboard.dat"
    backups_dir = srv / "backups"
    log_path = srv / "logs" / "latest.log"

    comm_path = ws / "개발자-소통.md"
    design_path = ws / "docs" / "RPG-세부-설계.md"
    built_jar = ws / "plugin" / "build" / "libs" / "IsekaiRpg-0.1.0.jar"
    deployed_jar = srv / "plugins" / "IsekaiRpg-0.1.0.jar"

    has_mca_files = region_dir.is_dir() and any(region_dir.glob("r.*.mca"))
    reader = mca_reader.MultiRegionReader(region_dir) if has_mca_files else None

    if profile is None:
        unbuilt_reason = "Active world '%s' has no M4 hamlet profile/build yet" % world_name
        world_built_ready = False
    elif reader is None:
        unbuilt_reason = "Active world '%s' has no .mca region files yet" % world_name
        world_built_ready = False
    else:
        sx, _, sz = profile["spawn"]
        if not reader.has_chunk(sx >> 4, sz >> 4):
            unbuilt_reason = "Active world '%s' has no M4 hamlet profile/build yet (spawn chunk (%d,%d) ungenerated)" % (
                world_name, sx >> 4, sz >> 4
            )
            world_built_ready = False
        else:
            unbuilt_reason = None
            world_built_ready = True

    # Core world & doc checks (strictly guarded against None)
    if profile is not None and world_dir.is_dir() and world_built_ready:
        spawn_res = mca_reader.validate_spawn(world_dir, reader, profile=profile)
        walk_p1_res = mca_reader.validate_walk_to_farms(
            reader, (0, 1), profile=profile, require_interior=require_interior
        )
        walk_p2_res = (
            mca_reader.validate_walk_to_farms(
                reader, (0, 1, 2, 3, 4, 5), profile=profile, require_interior=require_interior
            )
            if mode != "first-pass"
            else _safe_fail_res("Phase 2 walk skipped in first-pass", {"paths": {}})
        )
        vm_res = (
            mca_reader.evaluate_verify_mcfunction(verify_mc, reader)
            if verify_mc.is_file()
            else _safe_fail_res("Missing verify.mcfunction", {"total_checks": 0})
        )
        sb_res = (
            mca_reader.validate_scoreboard_hamlet(sb_path)
            if sb_path.is_file()
            else _safe_fail_res("Missing scoreboard.dat")
        )
        farms6_res = mca_reader.validate_farmhouses_and_fields(reader, (0, 1, 2, 3, 4, 5), profile=profile)
        well_ridge_res = mca_reader.validate_well_and_ridge(reader, profile=profile)
        props_res = mca_reader.validate_livelihood_props(reader, profile=profile)
        signs_res = mca_reader.validate_signs(reader, profile=profile)
        inland_res = mca_reader.validate_inland_no_sea(reader, profile=profile)
        trees_res = mca_reader.validate_trees_ridge_only(reader, profile=profile)
    else:
        reason = unbuilt_reason or ("Missing world dir: %s" % world_dir)
        spawn_res = _safe_fail_res(reason)
        walk_p1_res = _safe_fail_res(reason, {"paths": {}})
        walk_p2_res = _safe_fail_res(reason, {"paths": {}})
        vm_res = _safe_fail_res(reason, {"total_checks": 0})
        sb_res = _safe_fail_res(reason)
        farms6_res = _safe_fail_res(reason, {"details": {}})
        well_ridge_res = _safe_fail_res(reason)
        props_res = _safe_fail_res(reason, {"props_found": []})
        signs_res = _safe_fail_res(reason, {"signs": []})
        inland_res = _safe_fail_res(reason)
        trees_res = _safe_fail_res(reason)

    comm_text = comm_path.read_text(encoding="utf-8") if comm_path.is_file() else ""
    comm_res = doc_validators.validate_comm_doc(comm_path, require_walk_done=(mode == "full"))
    design_res = doc_validators.validate_design_doc(design_path) if design_path.is_file() else None
    backup_res = mca_reader.validate_backups(backups_dir, level_name=world_name)

    built_jar_res = validate_plugin_jar(built_jar) if built_jar.is_file() else None
    deployed_jar_res = validate_plugin_jar(deployed_jar) if deployed_jar.is_file() else None
    log_res = validate_paper_log(log_path, require_plugin_enabled=(mode == "full"), require_clean_shutdown=True)

    # Run Java Contract Harness only if built_jar exists
    if built_jar.is_file():
        spawn_arg = profile["spawn"] if profile else None
        java_res = run_java_harness(built_jar, srv, jdk_info, work_tmp_dir, spawn_xyz=spawn_arg)
    else:
        java_res = {"ok": False, "error": "Missing built plugin JAR: %s" % built_jar, "cases": {}}

    # =======================================================================
    # TIER 1 (65 Cases)
    # =======================================================================
    # F1 (5)
    if mode == "auto" and not world_built_ready:
        for cid in ("T1-F1-01", "T1-F1-02", "T1-F1-03", "T1-F1-04"):
            rec.skip_or_fail(cid, 1, "F1", unbuilt_reason)
    else:
        rec.from_bool(
            "T1-F1-01", 1, "F1", spawn_res["passed"],
            _join_errs(spawn_res, fallback="Spawn %s & spawnRadius=0" % (str(profile["spawn"]) if profile else world_name)),
        )
        rec.from_bool(
            "T1-F1-02", 1, "F1",
            walk_p1_res["passed"] and walk_p1_res.get("paths", {}).get(0, {}).get("found", False),
            _join_errs(walk_p1_res, fallback=("Farm 0 BFS path len=%d" % len(walk_p1_res.get("paths", {}).get(0, {}).get("path", [])))),
        )
        rec.from_bool(
            "T1-F1-03", 1, "F1",
            walk_p1_res["passed"] and walk_p1_res.get("paths", {}).get(1, {}).get("found", False),
            _join_errs(walk_p1_res, fallback=("Farm 1 BFS path len=%d" % len(walk_p1_res.get("paths", {}).get(1, {}).get("path", [])))),
        )
        rec.from_bool(
            "T1-F1-04", 1, "F1",
            vm_res["passed"] and sb_res["passed"],
            _join_errs(vm_res, sb_res, fallback=("verify.mcfunction %d checks + scoreboard=0" % vm_res.get("total_checks", 0))),
        )

    if mode == "first-pass":
        rec.skip_or_fail("T1-F1-05", 1, "F1", "[RPG 총괄-1] walk-through completion pending M1/M4")
    else:
        t1_obj = next((t for t in comm_res.get("tickets", []) if t.get("id") == "RPG 총괄-1"), None)
        t1_ok = comm_res["passed"] and t1_obj is not None and t1_obj.get("state") == "완료"
        if t1_ok or mode == "full":
            rec.from_bool("T1-F1-05", 1, "F1", t1_ok, "개발자-소통.md [RPG 총괄-1] state=%s" % (t1_obj.get("state") if t1_obj else "missing"))
        else:
            rec.skip_or_fail("T1-F1-05", 1, "F1", "[RPG 총괄-1] not yet 완료")

    # F2 (6) — Phase 2 expansion checks (skipped in first-pass; strict in full; clean skip in auto when unbuilt)
    if mode == "first-pass":
        for cid, msg in (
            ("T1-F2-01", "Phase 2 FARMS[2..5] houses pending M4"),
            ("T1-F2-02", "Phase 2 FARMS[2..5] irrigated fields pending M4"),
            ("T1-F2-03", "Phase 2 Kingdom 2 stone plinths & props pending M4"),
            ("T1-F2-04", "Phase 2 quest/device signs pending M4"),
            ("T1-F2-05", "Inland no-sea & ridge-only tree revision pending M4"),
        ):
            rec.skip_or_fail(cid, 1, "F2", msg)
    elif mode == "auto" and (not world_built_ready or not all(v.get("house_ok") for v in farms6_res.get("details", {}).values()) or not farms6_res.get("details")):
        if not world_built_ready:
            for cid in ("T1-F2-01", "T1-F2-02", "T1-F2-03", "T1-F2-04", "T1-F2-05"):
                rec.skip_or_fail(cid, 1, "F2", unbuilt_reason)
        else:
            rec.skip_or_fail("T1-F2-01", 1, "F2", _join_errs(farms6_res, fallback="Phase 2 farmhouses pending M4"))
            rec.skip_or_fail("T1-F2-02", 1, "F2", _join_errs(farms6_res, fallback="Phase 2 fields pending M4"))
            rec.skip_or_fail("T1-F2-03", 1, "F2", _join_errs(props_res, well_ridge_res, fallback="Phase 2 props/well pending M4"))
            rec.skip_or_fail("T1-F2-04", 1, "F2", _join_errs(signs_res, fallback="Phase 2 signs pending M4"))
            rec.skip_or_fail("T1-F2-05", 1, "F2", _join_errs(inland_res, trees_res, fallback="Phase 2 inland/tree revision pending M4"))
    else:
        f2_houses_ok = bool(farms6_res.get("details")) and all(v["house_ok"] for v in farms6_res["details"].values())
        f2_fields_ok = bool(farms6_res.get("details")) and all(v["field_ok"] for v in farms6_res["details"].values())
        rec.from_bool("T1-F2-01", 1, "F2", f2_houses_ok, _join_errs(farms6_res, fallback="All 6 farmhouses built"))
        rec.from_bool("T1-F2-02", 1, "F2", f2_fields_ok, _join_errs(farms6_res, fallback="All 6 fields irrigated & planted"))
        rec.from_bool(
            "T1-F2-03", 1, "F2", props_res["passed"] and well_ridge_res["passed"],
            _join_errs(props_res, well_ridge_res, fallback=("Props=%s" % props_res.get("props_found", []))),
        )
        rec.from_bool("T1-F2-04", 1, "F2", signs_res["passed"], _join_errs(signs_res, fallback=("%d signs verified" % len(signs_res.get("signs", [])))))
        rec.from_bool(
            "T1-F2-05", 1, "F2", inland_res["passed"] and trees_res["passed"],
            _join_errs(inland_res, trees_res, fallback="Zero surface sea water & trees only on ridge"),
        )

    if mode == "auto" and not backup_res["passed"] and not world_built_ready:
        rec.skip_or_fail("T1-F2-06", 1, "F2", "3-dim backup for active world '%s' pending M4 (%s)" % (world_name, _join_errs(backup_res)))
    else:
        rec.from_bool("T1-F2-06", 1, "F2", backup_res["passed"], _join_errs(backup_res, fallback=("Backups (%s): %s" % (world_name, backup_res["valid_backups"]))))

    # F3 (5)
    for cid in ("T1-F3-01", "T1-F3-02", "T1-F3-03", "T1-F3-04", "T1-F3-05"):
        rec.from_java(cid, 1, "F3", java_res)

    # F4 (6)
    rec.from_java("T1-F4-01", 1, "F4", java_res)
    if built_jar_res is None:
        rec.skip_or_fail("T1-F4-02", 1, "F4", "Missing IsekaiRpg-0.1.0.jar")
    else:
        rec.from_bool("T1-F4-02", 1, "F4", built_jar_res["passed"], _join_errs(built_jar_res, fallback="plugin.yml /status + /상태창 verified"))
    for cid in ("T1-F4-03", "T1-F4-04", "T1-F4-05", "T1-F4-06"):
        rec.from_java(cid, 1, "F4", java_res)

    # F5 (6), F6 (5), F7 (5), F8 (5), F9 (5), F10 (6), F11 (5)
    for cid in ("T1-F5-01", "T1-F5-02", "T1-F5-03", "T1-F5-04", "T1-F5-05", "T1-F5-06"):
        rec.from_java(cid, 1, "F5", java_res)
    for cid in ("T1-F6-01", "T1-F6-02", "T1-F6-03", "T1-F6-04", "T1-F6-05"):
        rec.from_java(cid, 1, "F6", java_res)
    for cid in ("T1-F7-01", "T1-F7-02", "T1-F7-03", "T1-F7-04", "T1-F7-05"):
        rec.from_java(cid, 1, "F7", java_res)
    for cid in ("T1-F8-01", "T1-F8-02", "T1-F8-03", "T1-F8-04", "T1-F8-05"):
        rec.from_java(cid, 1, "F8", java_res)
    for cid in ("T1-F9-01", "T1-F9-02", "T1-F9-03", "T1-F9-04", "T1-F9-05"):
        rec.from_java(cid, 1, "F9", java_res, required_caps=("m3_combat",))
    for cid in ("T1-F10-01", "T1-F10-02", "T1-F10-03", "T1-F10-04", "T1-F10-05", "T1-F10-06"):
        rec.from_java(cid, 1, "F10", java_res, required_caps=("m3_entity",))
    for cid in ("T1-F11-01", "T1-F11-02", "T1-F11-03", "T1-F11-04", "T1-F11-05"):
        rec.from_java(cid, 1, "F11", java_res, required_caps=("m3_entity", "m3_endgame"))

    # F12 (6)
    if design_res is None:
        rec.skip_or_fail("T1-F12-01", 1, "F12", "Missing docs/RPG-세부-설계.md (M1 deliverable)")
    else:
        rec.from_bool("T1-F12-01", 1, "F12", design_res["passed"], _join_errs(design_res, fallback=("Covered %d/10 design items" % len(design_res["covered"]))))

    role_errs = [e for e in comm_res["errors"] if "role" in e.lower() or "speaker" in e.lower() or "임명" in e]
    rec.from_bool(
        "T1-F12-02", 1, "F12",
        len(comm_res["roles"]) >= 7 and not role_errs,
        "; ".join(role_errs) or ("Fixed roles=%d (all speakers/assignees valid)" % len(comm_res["roles"])),
    )

    ticket_ids = {t.get("id") for t in comm_res.get("tickets", []) if t.get("id")}
    schema_errs = [e for e in comm_res["errors"] if "Baseline" not in e]
    rec.from_bool(
        "T1-F12-03", 1, "F12",
        len(ticket_ids) >= 4 and not schema_errs,
        "; ".join(schema_errs) or ("Tickets=%d (%s)" % (len(ticket_ids), sorted(ticket_ids))),
    )

    baseline_ok = all(snip in comm_text for snip in doc_validators.BASELINE_RPG_1_REQUIRED_SNIPPETS)
    rec.from_bool(
        "T1-F12-04", 1, "F12", baseline_ok,
        "Baseline [RPG 총괄-1] preserved" if baseline_ok else "Baseline [RPG 총괄-1] altered or missing",
    )

    if built_jar_res is None:
        rec.skip_or_fail("T1-F12-05", 1, "F12", "Missing built IsekaiRpg-0.1.0.jar")
    else:
        dep_ok = True
        dep_err = []
        if check_deploy_sync:
            if deployed_jar_res is None:
                dep_ok = False
                dep_err.append("Missing deployed plugins/IsekaiRpg-0.1.0.jar")
            elif deployed_jar_res["sha256"] != built_jar_res["sha256"]:
                dep_ok = False
                dep_err.append("Deployed JAR SHA-256 differs from build/libs")
        if mode in ("auto", "first-pass") and not dep_ok and deployed_jar_res is None:
            rec.skip_or_fail("T1-F12-05", 1, "F12", "; ".join(dep_err))
        else:
            rec.from_bool(
                "T1-F12-05", 1, "F12", built_jar_res["passed"] and dep_ok,
                "; ".join(built_jar_res["errors"] + dep_err) or ("JAR SHA-256=%s" % built_jar_res["sha256"][:12]),
            )

    if mode == "first-pass" or (mode == "auto" and not deployed_jar.is_file()):
        log_fp = validate_paper_log(log_path, require_plugin_enabled=False, require_clean_shutdown=False)
        rec.from_bool("T1-F12-06", 1, "F12", log_fp["passed"], _join_errs(log_fp, fallback="Paper 1.21.8 boot log clean (0 plugin errors)"))
    else:
        rec.from_bool("T1-F12-06", 1, "F12", log_res["passed"], _join_errs(log_res, fallback="Paper 1.21.8 + IsekaiRpg clean load & shutdown"))

    # =======================================================================
    # TIER 2 (65 Cases — Boundary & Negative Detectors)
    # =======================================================================
    # T2-F1 (5) — In-memory mutations of live .mca / level.dat / verify.mcfunction / comm_doc
    if world_built_ready and reader and walk_p1_res["passed"] and walk_p1_res["paths"].get(0, {}).get("path"):
        f0 = profile["farms"][0]
        dx0, dy0, dz0 = f0["door"]
        door_ov = {(dx0 + ox, dy0 + 1, dz0 + oz): {"Name": "minecraft:stone"} for ox in (-1, 0, 1) for oz in (-1, 0, 1, 2)}
        r_blk = reader.clone_with_overrides(door_ov)
        w_blk = mca_reader.validate_walk_to_farms(r_blk, (0,), profile=profile, require_interior=require_interior)
        rec.from_bool("T2-F1-01", 2, "F1", not w_blk["passed"], "Headroom obstruction correctly detected as non-walkable" if not w_blk["passed"] else "Failed to catch headroom obstruction")

        # T2-F1-02: steep step |dy| >= 2 trench separating spawn from Farm 0 door
        steep_ov = {}
        bx1, bz1, bx2, bz2 = profile["bounds"]
        mid_z = (profile["spawn"][2] + dz0) // 2
        base_y = profile["spawn"][1]
        for x in range(bx1, bx2 + 1):
            for z in (mid_z, mid_z + 1):
                for y in range(base_y - 13, base_y + 22):
                    steep_ov[(x, y, z)] = {"Name": "minecraft:air"}
                steep_ov[(x, base_y - 15, z)] = {"Name": "minecraft:stone"}
                steep_ov[(x, base_y - 14, z)] = {"Name": "minecraft:stone"}
        r_steep = reader.clone_with_overrides(steep_ov)
        w_steep = mca_reader.validate_walk_to_farms(r_steep, (0,), profile=profile, require_interior=require_interior)
        rec.from_bool("T2-F1-02", 2, "F1", not w_steep["passed"], "Steep |dy|>=2 drop correctly failed BFS" if not w_steep["passed"] else "Failed to catch steep drop")
    else:
        reason = unbuilt_reason or "Requires walkable Farm 0 baseline in .mca"
        rec.skip_or_fail("T2-F1-01", 2, "F1", reason)
        rec.skip_or_fail("T2-F1-02", 2, "F1", reason)

    # T2-F1-03: Off-by-one spawn coordinate check
    if world_built_ready and spawn_res["passed"]:
        fake_w = Path(work_tmp_dir) / "t2_f1_03_world"
        fake_w.mkdir(parents=True, exist_ok=True)
        sx, sy, sz = profile["spawn"]
        (fake_w / "level.dat").write_bytes(mca_reader.write_nbt({
            "Data": {
                "SpawnX": mca_reader.NbtInt(sx + 1),
                "SpawnY": mca_reader.NbtInt(sy),
                "SpawnZ": mca_reader.NbtInt(sz),
                "GameRules": {"spawnRadius": "1"},
            }
        }, "", gzip_compress=True))
        sp_bad = mca_reader.validate_spawn(fake_w, None, profile=profile)
        rec.from_bool("T2-F1-03", 2, "F1", not sp_bad["passed"], "Off-by-one spawn (%d,%d,%d) / spawnRadius=1 rejected" % (sx + 1, sy, sz))
    else:
        rec.skip_or_fail("T2-F1-03", 2, "F1", unbuilt_reason or "Requires valid baseline level.dat")

    # T2-F1-04: Single corrupted block breaks verify.mcfunction
    if world_built_ready and reader and vm_res["passed"]:
        r_corr = reader.clone_with_overrides({(375, 68, 91): {"Name": "minecraft:air"}, (375, 68, 90): {"Name": "minecraft:air"}})
        vm_bad = mca_reader.evaluate_verify_mcfunction(verify_mc, r_corr)
        rec.from_bool("T2-F1-04", 2, "F1", not vm_bad["passed"], "Single corrupted block detected by verify.mcfunction evaluator")
    else:
        rec.skip_or_fail("T2-F1-04", 2, "F1", unbuilt_reason or "Requires passing verify.mcfunction baseline")

    # T2-F1-05: [RPG 총괄-1] marked 완료 while still saying '검증이 남았습니다' rejected
    if comm_path.is_file():
        bad_comm = Path(work_tmp_dir) / "t2_f1_05_comm.md"
        txt = comm_path.read_text(encoding="utf-8")
        mutated = txt.replace("- 진행 중 | RPG 총괄 → 월드·건축 팀장", "- 완료 | RPG 총괄 → 월드·건축 팀장")
        if "도보 경로 검증 완료." in mutated:
            mutated = mutated.replace("도보 경로 검증 완료.", "검증이 남았습니다.", 1)
        elif "검증이 남았습니다" not in mutated:
            mutated = mutated.replace("- 검증 |", "- 검증 | 검증이 남았습니다.", 1)
        bad_comm.write_text(mutated, encoding="utf-8")
        c_bad = doc_validators.validate_comm_doc(bad_comm, require_walk_done=True)
        rec.from_bool("T2-F1-05", 2, "F1", not c_bad["passed"], "Premature '완료' with pending walk text rejected")
    else:
        rec.skip_or_fail("T2-F1-05", 2, "F1", "Missing 개발자-소통.md")

    # T2-F2 (6)
    if world_built_ready and reader:
        f3_box = profile["farms"][3]["house_box"]
        fx1, fy1, fz1, fx2, fy2, fz2 = f3_box
        f3_clear = {(x, y, z): {"Name": "minecraft:air"} for x in range(fx1, fx2 + 1) for z in range(fz1, fz2 + 1) for y in range(fy1, fy2 + 1)}
        r_f3 = reader.clone_with_overrides(f3_clear)
        res_f3 = mca_reader.validate_farmhouses_and_fields(r_f3, (3,), profile=profile)
        rec.from_bool("T2-F2-01", 2, "F2", not res_f3["passed"], "Incomplete Farm 3 correctly flagged")

        tx, tz = profile["water_inject_xy"]
        ty = profile["spawn"][1]
        r_tree = reader.clone_with_overrides({(tx - 30, ty, tz + 5): {"Name": "minecraft:oak_log"}, (tx - 30, ty + 1, tz + 5): {"Name": "minecraft:oak_leaves"}})
        res_tree = mca_reader.validate_trees_ridge_only(r_tree, profile=profile)
        rec.from_bool("T2-F2-02", 2, "F2", not res_tree["passed"], "Village/plain tree flagged")

        # T2-F2-03: Surface sea water cluster in plain outside well & irrigation (sky-exposed!)
        wx0, wz0 = profile["water_inject_xy"]
        wy0 = profile["water_inject_y"]
        sea_ov = {}
        for dx in range(4):
            for dz in range(4):
                sea_ov[(wx0 + dx, wy0, wz0 + dz)] = {"Name": "minecraft:water"}
                for air_y in range(wy0 + 1, 121):
                    sea_ov[(wx0 + dx, air_y, wz0 + dz)] = {"Name": "minecraft:air"}
        r_sea = reader.clone_with_overrides(sea_ov)
        res_sea = mca_reader.validate_inland_no_sea(r_sea, profile=profile)
        rec.from_bool("T2-F2-03", 2, "F2", not res_sea["passed"], "Surface sea/water cluster outside well/irrigation flagged")
    else:
        reason = unbuilt_reason or "Missing .mca"
        for cid in ("T2-F2-01", "T2-F2-02", "T2-F2-03"):
            rec.skip_or_fail(cid, 2, "F2", reason)

    # T2-F2-04: Backup missing <level_name>_the_end rejected
    bad_bkp = Path(work_tmp_dir) / "t2_f2_04_bkp"
    (bad_bkp / "test-bkp" / world_name).mkdir(parents=True, exist_ok=True)
    (bad_bkp / "test-bkp" / ("%s_nether" % world_name)).mkdir(parents=True, exist_ok=True)
    (bad_bkp / "test-bkp" / world_name / "level.dat").write_bytes(b"stub")
    res_bkp_bad = mca_reader.validate_backups(bad_bkp, level_name=world_name)
    rec.from_bool("T2-F2-04", 2, "F2", not res_bkp_bad["passed"], "Backup missing %s_the_end rejected" % world_name)

    # T2-F2-05: Missing sign / empty sign NBT rejected
    if world_built_ready and reader:
        class EmptySignReader(mca_reader.MultiRegionReader):
            def get_block_entities(self, bounds=None):
                return []
        es_reader = EmptySignReader(region_dir)
        res_es = mca_reader.validate_signs(es_reader, profile=profile)
        rec.from_bool("T2-F2-05", 2, "F2", not res_es["passed"], "Missing/empty signs rejected")
    else:
        rec.skip_or_fail("T2-F2-05", 2, "F2", unbuilt_reason or "Missing .mca")

    # T2-F2-06: Unclean shutdown log without All dimensions are saved rejected
    bad_log = Path(work_tmp_dir) / "t2_f2_06_latest.log"
    bad_log.write_text("[14:00:00 INFO]: Done (1.0s)!\n[14:00:05 INFO]: Killed\n", encoding="utf-8")
    res_log_bad = validate_paper_log(bad_log, require_plugin_enabled=False, require_clean_shutdown=True)
    rec.from_bool("T2-F2-06", 2, "F2", not res_log_bad["passed"], "Missing clean shutdown marker rejected")

    # T2-F3..F11 from Java harness
    for cid in ("T2-F3-01", "T2-F3-02", "T2-F3-03", "T2-F3-04", "T2-F3-05"):
        rec.from_java(cid, 2, "F3", java_res)
    for cid in ("T2-F4-01", "T2-F4-02", "T2-F4-03", "T2-F4-04", "T2-F4-05"):
        rec.from_java(cid, 2, "F4", java_res)

    # T2-F4-06: plugin.yml /status + /상태창 non-admin permission & non-duplication + Java dynamic self status
    if built_jar_res is None:
        rec.skip_or_fail("T2-F4-06", 2, "F4", "Missing IsekaiRpg-0.1.0.jar")
    else:
        pyml = built_jar_res.get("plugin_yml", {})
        perm = (pyml.get("status_permission") or "").lower()
        non_admin_perm = not any(tok in perm for tok in ("admin", "op"))
        distinct_aliases = "status" not in [a.lower() for a in pyml.get("status_aliases", [])]
        j_ok = java_res.get("ok") and java_res["cases"].get("T2-F4-06", {}).get("passed", False)
        ok_f4_06 = built_jar_res["passed"] and non_admin_perm and distinct_aliases and j_ok
        rec.from_bool(
            "T2-F4-06", 2, "F4", ok_f4_06,
            "plugin.yml /status + /상태창 (non-admin perm, non-dup) + Java dynamic self status verified",
        )

    for cid in ("T2-F5-01", "T2-F5-02", "T2-F5-03", "T2-F5-04", "T2-F5-05", "T2-F5-06"):
        rec.from_java(cid, 2, "F5", java_res)
    for cid in ("T2-F6-01", "T2-F6-02", "T2-F6-03", "T2-F6-04", "T2-F6-05"):
        rec.from_java(cid, 2, "F6", java_res)
    for cid in ("T2-F7-01", "T2-F7-02", "T2-F7-03", "T2-F7-04", "T2-F7-05"):
        rec.from_java(cid, 2, "F7", java_res)
    for cid in ("T2-F8-01", "T2-F8-02", "T2-F8-03", "T2-F8-04", "T2-F8-05"):
        rec.from_java(cid, 2, "F8", java_res)
    for cid in ("T2-F9-01", "T2-F9-02", "T2-F9-03"):
        rec.from_java(cid, 2, "F9", java_res, required_caps=("m3_combat",))
    rec.from_java("T2-F9-04", 2, "F9", java_res)
    rec.from_java("T2-F9-05", 2, "F9", java_res, required_caps=("m3_combat",))
    for cid in ("T2-F10-01", "T2-F10-02", "T2-F10-03", "T2-F10-04", "T2-F10-05", "T2-F10-06"):
        rec.from_java(cid, 2, "F10", java_res, required_caps=("m3_entity",))
    for cid in ("T2-F11-01", "T2-F11-02", "T2-F11-03", "T2-F11-04", "T2-F11-05"):
        rec.from_java(cid, 2, "F11", java_res, required_caps=("m3_entity", "m3_endgame"))

    # T2-F12 (6) — Negative boundary tests for doc/JAR/log validators
    if design_path.is_file():
        d_txt = design_path.read_text(encoding="utf-8")
        bad_design = Path(work_tmp_dir) / "t2_f12_01_design.md"
        # Strip only section 5 (leaving ## 목차 intact!)
        d_stripped = re.sub(r"##\s*5\.[^\n]*\n.*?(?=\n##\s|\Z)", "", d_txt, flags=re.S)
        bad_design.write_text(d_stripped, encoding="utf-8")
        d_bad = doc_validators.validate_design_doc(bad_design)
        rec.from_bool("T2-F12-01", 2, "F12", not d_bad["passed"], "Design doc missing ## 5 rejected even with ## 목차 intact")
    else:
        rec.skip_or_fail("T2-F12-01", 2, "F12", "Missing docs/RPG-세부-설계.md")

    if comm_path.is_file():
        c_txt = comm_path.read_text(encoding="utf-8")
        bad_c2 = Path(work_tmp_dir) / "t2_f12_02_comm.md"
        bad_c2.write_text(c_txt.replace("→ 월드·건축 팀장", "→ 건축가", 1), encoding="utf-8")
        rec.from_bool("T2-F12-02", 2, "F12", not doc_validators.validate_comm_doc(bad_c2)["passed"], "Non-fixed role '건축가' rejected")

        bad_c3 = Path(work_tmp_dir) / "t2_f12_03_comm.md"
        bad_ticket = "\n### [테스트-1] [요청] 누락 테스트\n- 완료됨 | RPG 총괄 → 미정\n"
        bad_c3.write_text(c_txt + bad_ticket, encoding="utf-8")
        rec.from_bool("T2-F12-03", 2, "F12", not doc_validators.validate_comm_doc(bad_c3)["passed"], "Invalid post-template ticket state/missing fields rejected")

        bad_c4 = Path(work_tmp_dir) / "t2_f12_04_comm.md"
        bad_c4.write_text(c_txt.replace("서버 블록 검사 659개 모두 통과", "삭제된 기록"), encoding="utf-8")
        rec.from_bool("T2-F12-04", 2, "F12", not doc_validators.validate_comm_doc(bad_c4)["passed"], "Altered baseline answer rejected")
    else:
        for cid in ("T2-F12-02", "T2-F12-03", "T2-F12-04"):
            rec.skip_or_fail(cid, 2, "F12", "Missing 개발자-소통.md")

    # T2-F12-05: JAR missing plugin.yml rejected
    bad_jar = Path(work_tmp_dir) / "t2_f12_05_bad.jar"
    with zipfile.ZipFile(bad_jar, "w") as zf:
        zf.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n")
    rec.from_bool("T2-F12-05", 2, "F12", not validate_plugin_jar(bad_jar)["passed"], "JAR missing plugin.yml rejected")

    # T2-F12-06: Paper log with plugin exception rejected
    bad_exc_log = Path(work_tmp_dir) / "t2_f12_06_err.log"
    bad_exc_log.write_text(
        "[14:00:01 ERROR]: Error occurred while enabling IsekaiRpg v0.1.0\njava.lang.NullPointerException\nDone (1.0s)!\nAll dimensions are saved\n",
        encoding="utf-8",
    )
    rec.from_bool("T2-F12-06", 2, "F12", not validate_paper_log(bad_exc_log)["passed"], "Paper log with plugin NullPointerException rejected")

    # =======================================================================
    # TIER 3 (14 Cross-Feature Cases)
    # =======================================================================
    for cid, feat in (
        ("T3-01", "F5+F9+F4"),
        ("T3-02", "F5+F4+F7"),
        ("T3-03", "F6+F8"),
    ):
        rec.from_java(cid, 3, feat, java_res)

    # T3-04: JAR + plugin.yml + Paper log + world .mca 6 farmhouses/inland/ridge/walk + comm_doc
    if mode == "first-pass":
        rec.skip_or_fail("T3-04", 3, "F2+F1+F12", "Full M4 world + JAR + log integration pending M4")
    elif mode == "auto" and (not world_built_ready or built_jar_res is None or not farms6_res["passed"]):
        rec.skip_or_fail("T3-04", 3, "F2+F1+F12", unbuilt_reason or "Waiting for M4 world/JAR completion")
    else:
        t3_04_ok = (
            built_jar_res is not None and built_jar_res["passed"]
            and log_res["passed"]
            and farms6_res["passed"]
            and inland_res["passed"]
            and trees_res["passed"]
            and walk_p2_res["passed"]
            and comm_res["passed"]
        )
        rec.from_bool("T3-04", 3, "F2+F1+F12", t3_04_ok, "Full JAR + Paper log + .mca + comm_doc verified")

    rec.from_java("T3-05", 3, "F10+F11+F6", java_res, required_caps=("m3_entity", "m3_endgame"))

    # T3-06: Prologue -> Spawn -> Walk to Farm 1 -> First Quest
    if mode == "auto" and (not world_built_ready or not java_res.get("ok")):
        rec.skip_or_fail("T3-06", 3, "F3+F1+F8", unbuilt_reason or java_res.get("error") or "Waiting for world + JAR")
    elif java_res.get("ok") and walk_p1_res["passed"]:
        rec.from_java("T3-06", 3, "F3+F1+F8", java_res)
    elif not java_res.get("ok"):
        rec.skip_or_fail("T3-06", 3, "F3+F1+F8", java_res.get("error") or "Java harness unavailable")
    else:
        rec.from_bool("T3-06", 3, "F3+F1+F8", False, _join_errs(walk_p1_res))

    rec.from_java("T3-07", 3, "F3+F6", java_res)
    rec.from_java("T3-08", 3, "F8+F9+F10", java_res, required_caps=("m3_combat", "m3_entity"))
    rec.from_java("T3-09", 3, "F7+F4", java_res)
    rec.from_java("T3-10", 3, "F7+F5+F9", java_res, required_caps=("m3_combat",))

    # T3-11: Real cross-feature Kingdom 2 hamlet world arrival + Q001 PATROL_SLIME (0 sentient) vs VILLAGER (1 sentient)
    if mode == "auto" and (not world_built_ready or not java_res.get("ok")):
        rec.skip_or_fail("T3-11", 3, "F2+F10", unbuilt_reason or java_res.get("error") or "Requires JAR + built world")
    elif mode in ("auto", "first-pass") and java_res.get("ok") and not java_res.get("capabilities", {}).get("m3_entity", True):
        rec.skip_or_fail("T3-11", 3, "F2+F10", "Module 'm3_entity' not yet implemented (M3 pending)")
    elif java_res.get("ok") and spawn_res["passed"] and walk_p1_res["passed"]:
        t3_11_j = java_res["cases"].get("T3-11", {})
        rec.from_bool("T3-11", 3, "F2+F10", bool(t3_11_j.get("passed")), t3_11_j.get("detail", "Hamlet + Q001 PATROL_SLIME vs sentient verified"))
    elif not java_res.get("ok"):
        rec.skip_or_fail("T3-11", 3, "F2+F10", java_res.get("error") or "Java harness unavailable")
    else:
        rec.from_bool("T3-11", 3, "F2+F10", False, _join_errs(spawn_res, walk_p1_res))

    rec.from_java("T3-12", 3, "F11+F3", java_res, required_caps=("m3_entity", "m3_endgame"))

    # T3-13: Backup + Phase 2 expansion + [RPG 총괄-4] 완료 lifecycle
    if mode == "first-pass":
        rec.skip_or_fail("T3-13", 3, "F12+F2", "Phase 2 ticket [RPG 총괄-4] lifecycle pending M4")
    else:
        t4_obj = next((t for t in comm_res.get("tickets", []) if t.get("id") == "RPG 총괄-4"), None)
        if mode == "auto" and (not world_built_ready or t4_obj is None or not farms6_res["passed"]):
            rec.skip_or_fail("T3-13", 3, "F12+F2", unbuilt_reason or "Waiting for M4 expansion & [RPG 총괄-4] 완료")
        else:
            t3_13_ok = (
                backup_res["passed"]
                and farms6_res["passed"]
                and comm_res["passed"]
                and t4_obj is not None and t4_obj.get("state") == "완료"
            )
            rec.from_bool("T3-13", 3, "F12+F2", t3_13_ok, "Backup + Phase 2 + [RPG 총괄-4] 완료 verified")

    rec.from_java("T3-14", 3, "F4+F5+F6", java_res)

    # =======================================================================
    # TIER 4 (6 Real-World Scenarios)
    # =======================================================================
    # T4-S1
    if mode == "auto" and (not world_built_ready or not java_res.get("ok")):
        rec.skip_or_fail("T4-S1", 4, "F1,F3,F4,F7,F8", unbuilt_reason or java_res.get("error") or "Java harness / world unavailable")
    elif not java_res.get("ok"):
        rec.skip_or_fail("T4-S1", 4, "F1,F3,F4,F7,F8", java_res.get("error") or "Java harness unavailable")
    else:
        s1_java = java_res["cases"].get("T4-S1-JAVA", {})
        s1_ok = bool(s1_java.get("passed")) and spawn_res["passed"] and walk_p1_res["passed"] and bool(built_jar_res and built_jar_res["passed"])
        rec.from_bool(
            "T4-S1", 4, "F1,F3,F4,F7,F8", s1_ok,
            s1_java.get("detail", "") + " + spawn/walk(Farm0,Farm1)/status verified"
            if s1_ok else _join_errs(spawn_res, walk_p1_res, built_jar_res, fallback=s1_java.get("detail", "T4-S1 failed")),
        )

    # T4-S2, T4-S3, T4-S4
    rec.from_java("T4-S2", 4, "F4,F5,F9", java_res)
    rec.from_java("T4-S3", 4, "F9,F10,F11", java_res, required_caps=("m3_entity", "m3_endgame"))
    rec.from_java("T4-S4", 4, "F6,F8,F10", java_res)

    # T4-S5: Clean server shutdown + 3-dim backup + Phase 2 hamlet expansion + plugin log
    if mode == "first-pass":
        rec.skip_or_fail("T4-S5", 4, "F1,F2,F11,F12", "Phase 2 expansion & plugin deployment pending M4")
    else:
        s5_walk_ok = walk_p2_res["passed"]
        s5_jar_sync = bool(
            built_jar_res and built_jar_res["passed"]
            and ((not check_deploy_sync) or (deployed_jar_res and deployed_jar_res["sha256"] == built_jar_res["sha256"]))
        )
        if mode == "auto" and (not world_built_ready or not s5_jar_sync or not farms6_res["passed"]):
            rec.skip_or_fail("T4-S5", 4, "F1,F2,F11,F12", unbuilt_reason or "Waiting for M4 expansion & server integration")
        else:
            s5_ok = (
                backup_res["passed"]
                and farms6_res["passed"]
                and well_ridge_res["passed"]
                and props_res["passed"]
                and signs_res["passed"]
                and inland_res["passed"]
                and trees_res["passed"]
                and s5_walk_ok
                and s5_jar_sync
                and log_res["passed"]
            )
            errs = []
            for r_obj in (backup_res, farms6_res, well_ridge_res, props_res, signs_res, inland_res, trees_res, walk_p2_res, log_res):
                if r_obj and not r_obj["passed"]:
                    errs.extend(r_obj.get("errors", []))
            if not s5_jar_sync:
                errs.append("Plugin JAR build/deploy mismatch or invalid")
            rec.from_bool("T4-S5", 4, "F1,F2,F11,F12", s5_ok, "; ".join(errs) or "Full Phase 2 hamlet + 3-dim backup + clean Paper boot/shutdown verified")

    # T4-S6: Communication & Design Audit
    if mode == "first-pass" or (mode == "auto" and design_res is None):
        rec.skip_or_fail("T4-S6", 4, "F12", "M1 docs/RPG-세부-설계.md & M1–M4 ticket audit pending")
    else:
        s6_ok = comm_res["passed"] and bool(design_res and design_res["passed"])
        errs = list(comm_res["errors"]) + (list(design_res["errors"]) if design_res else ["Missing docs/RPG-세부-설계.md"])
        rec.from_bool("T4-S6", 4, "F12", s6_ok, "; ".join(errs) or "개발자-소통.md & docs/RPG-세부-설계.md audit passed")

    return rec.results


# ---------------------------------------------------------------------------
# --self-test Negative Detector & Regression Verification (Neg-1A..Neg-5G)
# ---------------------------------------------------------------------------

def run_negative_self_tests(positive_sandbox, jdk_info, work_tmp_dir):
    ws = positive_sandbox["workspace"]
    srv = positive_sandbox["server"]
    jar_built = positive_sandbox["jar_built"]
    stub_jar = positive_sandbox["stub_jar"]
    neg_dir = Path(work_tmp_dir) / "neg_fixtures"
    neg_dir.mkdir(parents=True, exist_ok=True)
    checks = []

    def add_neg(neg_id, detected, detail):
        checks.append({"id": neg_id, "passed": bool(detected), "detail": detail})

    base_comm = (ws / "개발자-소통.md").read_text(encoding="utf-8")
    base_design = (ws / "docs" / "RPG-세부-설계.md").read_text(encoding="utf-8")

    # Neg-1A..1G: 개발자-소통.md
    p1a = neg_dir / "comm_1a.md"
    p1a.write_text(base_comm.replace("→ 월드·건축 팀장", "→ 건축 담당자", 1), encoding="utf-8")
    add_neg("Neg-1A", not doc_validators.validate_comm_doc(p1a)["passed"], "Non-fixed role name caught")

    p1b = neg_dir / "comm_1b.md"
    p1b.write_text(base_comm.replace("- 수정 범위 | `plugin/src/main/java/com/isekai/rpg/`\n", ""), encoding="utf-8")
    add_neg("Neg-1B", not doc_validators.validate_comm_doc(p1b)["passed"], "Missing 수정 범위 caught")

    p1c = neg_dir / "comm_1c.md"
    p1c.write_text(base_comm.replace("- 완료 | RPG 총괄 → RPG 시스템·콘텐츠 직원", "- 완료됨 | RPG 총괄 → RPG 시스템·콘텐츠 직원"), encoding="utf-8")
    add_neg("Neg-1C", not doc_validators.validate_comm_doc(p1c)["passed"], "Invalid status 완료됨 caught")

    p1d = neg_dir / "comm_1d.md"
    p1d.write_text(base_comm.replace("능선 최고점 (422, 114, 38)", "능선 삭제"), encoding="utf-8")
    add_neg("Neg-1D", not doc_validators.validate_comm_doc(p1d)["passed"], "Altered baseline [RPG 총괄-1] caught")

    p1e = neg_dir / "comm_1e.md"
    p1e.write_text(base_comm.replace("도보 경로 검증 완료.", "검증이 남았습니다."), encoding="utf-8")
    add_neg("Neg-1E", not doc_validators.validate_comm_doc(p1e, require_walk_done=True)["passed"], "Contradictory 완료 + 검증이 남았습니다 caught")

    p1f = neg_dir / "comm_1f.md"
    p1f.write_text(base_comm + "\n### [가짜-1] [요청] 양식 뒤 몰래 추가\n- 완료 | 가짜작성자 → 월드 건축 팀장\n", encoding="utf-8")
    add_neg("Neg-1F", not doc_validators.validate_comm_doc(p1f)["passed"], "Malformed ticket after ### 항목 작성 양식 caught")

    p1g = neg_dir / "comm_1g.md"
    p1g.write_text(
        base_comm.replace(
            "1차 도보 검증 및 2차 확장 블록 검증 완료.",
            "실제 클라이언트 도보 주행은 미실시 상태이며 확인 필요(추후 재검증 예정).",
        ),
        encoding="utf-8",
    )
    add_neg("Neg-1G", not doc_validators.validate_comm_doc(p1g, require_walk_done=True)["passed"], "Hidden 완료 contradiction (미실시/확인 필요) caught")

    # Neg-1H: Backticked `확인 필요` in verify line + multiline continuation 미실시 in latest log
    p1h_a = neg_dir / "comm_1h_a.md"
    p1h_a.write_text(
        base_comm.replace(
            "소환점부터 두 농가의 문까지 이어지는 도보 경로 검증 완료.",
            "실제 클라이언트 도보 주행은 아직 `확인 필요` 상태입니다.",
        ),
        encoding="utf-8",
    )
    p1h_b = neg_dir / "comm_1h_b.md"
    p1h_b.write_text(
        base_comm.replace(
            "- 2026-11-26 | RPG 총괄 직원 | 1차 도보 검증 및 2차 확장 블록 검증 완료.",
            "- 2026-11-26 | RPG 총괄 직원 | 1차 기록.\n  단, 실제 도보 주행은 미실시 상태입니다.",
        ),
        encoding="utf-8",
    )
    add_neg(
        "Neg-1H",
        (not doc_validators.validate_comm_doc(p1h_a, require_walk_done=True)["passed"])
        and (not doc_validators.validate_comm_doc(p1h_b, require_walk_done=True)["passed"]),
        "Backticked `확인 필요` in verify line & multiline continuation 미실시 caught",
    )

    # Neg-2A..2E: docs/RPG-세부-설계.md
    p2a = neg_dir / "design_2a.md"
    p2a.write_text(re.sub(r"##\s*5\.[^\n]*\n.*?(?=\n##\s|\Z)", "", base_design, flags=re.S), encoding="utf-8")
    add_neg("Neg-2A", not doc_validators.validate_design_doc(p2a)["passed"], "Missing ## 5 지성체 사망 임계값 caught")

    p2b = neg_dir / "design_2b.md"
    p2b.write_text(base_design.replace("maxDefense * (0.02 + VIT * 0.0005)", "추후 정함 TBD"), encoding="utf-8")
    add_neg("Neg-2B", not doc_validators.validate_design_doc(p2b)["passed"], "TBD/추후 정함 placeholder caught")

    p2c = neg_dir / "design_2c.md"
    p2c.write_text(re.sub(r"##\s*2\.[^\n]*\n.*?(?=\n##\s|\Z)", "", base_design, flags=re.S), encoding="utf-8")
    add_neg("Neg-2C", not doc_validators.validate_design_doc(p2c)["passed"], "Missing ## 2 첫 퀘스트 caught")

    p2d = neg_dir / "design_2d.md"
    p2d.write_text(re.sub(r"##\s*7\.[^\n]*\n.*?(?=\n##\s|\Z)", "", base_design, flags=re.S), encoding="utf-8")
    add_neg("Neg-2D", not doc_validators.validate_design_doc(p2d)["passed"], "Deleted ## 7 with ## 목차 intact caught")

    p2e = neg_dir / "design_2e.md"
    p2e.write_text(base_design + "\n### 부록 수치\n- 보정 계수: TBD입니다 (미확정, 추후 결정)\n", encoding="utf-8")
    add_neg("Neg-2E", not doc_validators.validate_design_doc(p2e)["passed"], "Korean-attached TBD입니다/미확정/추후 결정 caught")

    p2f_a = neg_dir / "design_2f_a.md"
    p2f_a.write_text(base_design + "\n### 부록 확인\n- 수치: TBA\n", encoding="utf-8")
    p2f_b = neg_dir / "design_2f_b.md"
    p2f_b.write_text(base_design + "\n### 부록 확인\n- 보완: FIXME (추후 추가)\n", encoding="utf-8")
    add_neg(
        "Neg-2F",
        (not doc_validators.validate_design_doc(p2f_a)["passed"])
        and (not doc_validators.validate_design_doc(p2f_b)["passed"]),
        "TBA/FIXME/추후 추가 placeholders caught",
    )

    # Neg-3A..3H: World / .mca / Backup
    base_reader = mca_reader.RegionReader(srv / "world" / "region" / "r.0.0.mca")
    r3a = base_reader.clone_with_overrides({(375 + dx, 69, 90 + dz): {"Name": "minecraft:stone"} for dx in (-2, -1, 0, 1, 2) for dz in (0, 1, 2)})
    add_neg("Neg-3A", not mca_reader.validate_walk_to_farms(r3a, (0,))["passed"], "Blocked road/headroom caught by 3D BFS")

    r3b = base_reader.clone_with_overrides({(400, 69, 100): {"Name": "minecraft:oak_log"}})
    add_neg("Neg-3B", not mca_reader.validate_trees_ridge_only(r3b)["passed"], "Village/plain oak_log at (400,69,100) caught")

    r3c = base_reader.clone_with_overrides({(450 + dx, 70, 95 + dz): {"Name": "minecraft:water"} for dx in range(4) for dz in range(4)})
    add_neg("Neg-3C", not mca_reader.validate_inland_no_sea(r3c)["passed"], "Surface sea water body in plain caught")

    r3d_ov = {(x, y, z): {"Name": "minecraft:coarse_dirt"} for x in range(479, 493) for z in range(109, 121) for y in range(66, 78)}
    r3d = base_reader.clone_with_overrides(r3d_ov)
    add_neg("Neg-3D", not mca_reader.validate_farmhouses_and_fields(r3d, (3,))["passed"], "Incomplete FARMS[3] caught")

    b3e = neg_dir / "bkp_3e"
    (b3e / "snap1" / "world").mkdir(parents=True, exist_ok=True)
    (b3e / "snap1" / "world_nether").mkdir(parents=True, exist_ok=True)
    (b3e / "snap1" / "world" / "level.dat").write_bytes((srv / "world" / "level.dat").read_bytes())
    add_neg("Neg-3E", not mca_reader.validate_backups(b3e, level_name="world")["passed"], "Backup missing world_the_end caught")

    # Neg-3F: dy = -1 step-down ceiling overhang caught by walkable_bfs
    overhang_ov = {
        (364, 65, 116): {"Name": "minecraft:stone"},
        (364, 66, 116): {"Name": "minecraft:air"},
        (364, 67, 116): {"Name": "minecraft:air"},
        (364, 68, 116): {"Name": "minecraft:air"},
        (364, 69, 116): {"Name": "minecraft:stone"},  # Overhang at cy+1!
        # Seal 3 other sides around (363, 68, 116) so only (364, 67, 116) is a candidate step-down
        (362, 68, 116): {"Name": "minecraft:stone"},
        (363, 68, 115): {"Name": "minecraft:stone"},
        (363, 68, 117): {"Name": "minecraft:stone"},
    }
    r3f = base_reader.clone_with_overrides(overhang_ov)
    bfs_3f = mca_reader.walkable_bfs(r3f, (363, 68, 116), [(364, 67, 116)])
    add_neg("Neg-3F", not bfs_3f["found"], "dy=-1 ceiling overhang at (364,69,116) caught by walkable_bfs")

    # Neg-3G: Surface seagrass caught by validate_inland_no_sea
    r3g = base_reader.clone_with_overrides({(450 + dx, 68, 95 + dz): {"Name": "minecraft:seagrass"} for dx in range(4) for dz in range(4)})
    add_neg("Neg-3G", not mca_reader.validate_inland_no_sea(r3g)["passed"], "Surface seagrass sea caught by validate_inland_no_sea")

    # Neg-3H: Blocked door interior caught by validate_walk_to_farms(require_interior=True)
    r3h = base_reader.clone_with_overrides({(375, 68, 90): {"Name": "minecraft:stripped_birch_wood"}})
    add_neg(
        "Neg-3H",
        not mca_reader.validate_walk_to_farms(r3h, (0,), require_interior=True)["passed"],
        "Blocked Farm 0 door interior (375,68,90) caught with require_interior=True",
    )

    # Neg-3I: Lower-half-only door blockage + decoy door bypass caught
    r3i_lower = base_reader.clone_with_overrides({
        (375, 68, 89): {"Name": "minecraft:stripped_birch_wood"},
        (375, 69, 89): {"Name": "minecraft:air"},
        (375, 70, 89): {"Name": "minecraft:air"},
    })
    decoy_ov = {
        (x, y, z): {"Name": "minecraft:stone"}
        for x in range(374, 377) for y in range(68, 71) for z in range(87, 90)
    }
    decoy_ov[(372, 68, 92)] = {"Name": "minecraft:spruce_door", "Properties": {"half": "lower", "facing": "south"}}
    decoy_ov[(372, 69, 92)] = {"Name": "minecraft:spruce_door", "Properties": {"half": "upper", "facing": "south"}}
    r3i_decoy = base_reader.clone_with_overrides(decoy_ov)
    add_neg(
        "Neg-3I",
        (not mca_reader.validate_walk_to_farms(r3i_lower, (0,), require_interior=True)["passed"])
        and (not mca_reader.validate_walk_to_farms(r3i_decoy, (0,), require_interior=True)["passed"]),
        "Lower-half-only door blockage and decoy door bypass caught",
    )

    # Neg-3J: waterlogged=true slab + high-altitude y=121 water caught by validate_inland_no_sea
    r3j_wl = base_reader.clone_with_overrides({
        (450 + dx, 68, 95 + dz): {"Name": "minecraft:oak_slab", "Properties": {"waterlogged": "true"}}
        for dx in range(4) for dz in range(4)
    })
    r3j_hi = base_reader.clone_with_overrides({
        (450 + dx, 121, 95 + dz): {"Name": "minecraft:water"}
        for dx in range(4) for dz in range(4)
    })
    add_neg(
        "Neg-3J",
        (not mca_reader.validate_inland_no_sea(r3j_wl)["passed"])
        and (not mca_reader.validate_inland_no_sea(r3j_hi)["passed"]),
        "waterlogged=true slab and y=121 surface water caught by validate_inland_no_sea",
    )

    # Neg-3K: world_flat_dev config.yml profile resolution (valid resolves 6 farms; missing-spawn returns None)
    cfg_ws = neg_dir / "cfg_ws"
    (cfg_ws / "plugin" / "src" / "main" / "resources").mkdir(parents=True, exist_ok=True)
    (cfg_ws / "plugin" / "src" / "main" / "resources" / "config.yml").write_text(
        "\n".join([
            "hamlet:",
            "  active-profile: world_flat_dev",
            "  profiles:",
            "    world_flat_dev:",
            "      world: world_flat_dev",
            "      spawn: [11, 65, 84]",
            "      well: [73, 64, 74]",
            "      ridge-peak: [70, 90, -20]",
            "      bounds: [-64, -80, 227, 195]",
            "      ridge-z-max: 8",
            "    incomplete_prof:",
            "      world: world_flat_dev",
        ]) + "\n",
        encoding="utf-8",
    )
    resolved_wfd = mca_reader.resolve_hamlet_profile("world_flat_dev", workspace_dir=cfg_ws)
    resolved_inc = mca_reader.resolve_hamlet_profile("incomplete_prof", workspace_dir=cfg_ws)
    add_neg(
        "Neg-3K",
        bool(resolved_wfd and len(resolved_wfd.get("farms", [])) == 6 and resolved_inc is None),
        "world_flat_dev config.yml resolves 6 farms while incomplete profile returns None",
    )

    # Neg-4A..4C: JAR / plugin.yml / Paper log
    j4a = neg_dir / "bad_no_alias.jar"
    self_test_builder.build_mock_jar(j4a, jdk_info["javac"], jdk_info["jar"], include_status_alias=False, extra_cp=stub_jar)
    add_neg("Neg-4A", not validate_plugin_jar(j4a)["passed"], "JAR missing /상태창 alias caught")

    l4b = neg_dir / "log_4b.log"
    l4b.write_text("Enabling IsekaiRpg v0.1.0\nError occurred while enabling IsekaiRpg\nDone (1.0s)!\nAll dimensions are saved\n", encoding="utf-8")
    add_neg("Neg-4B", not validate_paper_log(l4b)["passed"], "Paper log plugin error caught")

    l4c = neg_dir / "log_4c.log"
    l4c.write_text("[IsekaiRpg] Enabling IsekaiRpg v0.1.0\nDone (1.0s)!\n", encoding="utf-8")
    add_neg("Neg-4C", not validate_paper_log(l4c)["passed"], "Paper log missing clean shutdown marker caught")

    # Neg-5A..5F: Real E2EContractHarness execution against broken Java contracts
    fault_checks = [
        ("Neg-5A", "NEG_5A_PER_LIMB", "T1-F5-01", "Broken per-limb defense pool caught by E2EContractHarness"),
        ("Neg-5B", "NEG_5B_TRANSLATE_SIGN", "T1-F6-03", "Broken TEXT_SIGN translation caught by E2EContractHarness"),
        ("Neg-5C", "NEG_5C_SLIME_SENTIENT", "T1-F10-03", "Broken SLIME sentient counting caught by E2EContractHarness"),
        ("Neg-5D", "NEG_5D_NO_OVERFLOW", "T2-F5-01", "Broken zero-overflow at defense==0 caught by E2EContractHarness"),
        ("Neg-5E", "NEG_5E_STATIC_STATUS", "T1-F4-06", "Static /status UI stub caught by E2EContractHarness"),
        ("Neg-5F", "NEG_5F_EARLY_ADVANCE", "T2-F7-01", "Early Lv.14 Tier-2 advancement caught by E2EContractHarness"),
    ]
    for neg_id, fault_val, target_case, desc in fault_checks:
        j_res = run_java_harness(jar_built, srv, jdk_info, neg_dir / neg_id, jvm_props={"isekai.selftest.fault": fault_val})
        caught = j_res.get("ok") and (not j_res["cases"].get(target_case, {}).get("passed", True))
        add_neg(neg_id, caught, "%s (%s)" % (desc, j_res["cases"].get(target_case, {}).get("detail", j_res.get("error"))))

    # Neg-5G: System.out noise inside IsekaiRpgRuntime.create(Path) must NOT crash --out JSON parsing
    j_5g = run_java_harness(jar_built, srv, jdk_info, neg_dir / "Neg-5G", jvm_props={"isekai.selftest.fault": "NEG_5G_STDOUT_NOISE"})
    add_neg(
        "Neg-5G",
        bool(j_5g.get("ok") and j_5g.get("harness_ok")),
        "System.out noise in create(Path) isolated cleanly via --out file",
    )

    # Neg-5H: Early apocalypse (threshold - 1) must fail cleanly without infinite while-loop hang
    j_5h = run_java_harness(jar_built, srv, jdk_info, neg_dir / "Neg-5H", jvm_props={"isekai.selftest.fault": "NEG_5H_EARLY_APOCALYPSE"})
    caught_5h = (
        bool(j_5h.get("ok"))
        and (not j_5h["cases"].get("T2-F10-03", {}).get("passed", True))
        and (not j_5h["cases"].get("T3-05", {}).get("passed", True))
    )
    add_neg(
        "Neg-5H",
        caught_5h,
        "Early apocalypse (thresh-1) caught cleanly without hanging (T3-05=%s)"
        % j_5h.get("cases", {}).get("T3-05", {}).get("detail", j_5h.get("error")),
    )

    return checks


# ---------------------------------------------------------------------------
# CLI & Summary Output
# ---------------------------------------------------------------------------

def _safe_rmtree(path):
    """Remove temporary sandbox cleanly, retrying briefly for Windows directory handle lag."""
    target = Path(path)
    if not target.exists():
        return
    for attempt in range(8):
        try:
            shutil.rmtree(target)
            return
        except OSError:
            if attempt == 7:
                shutil.rmtree(target, ignore_errors=True)
                return
            time.sleep(0.15)


def main():
    parser = argparse.ArgumentParser(description="Opaque-box E2E Suite for IsekaiRpg (Tiers 1–4)")
    parser.add_argument("--self-test", action="store_true", help="Run deterministic positive (150 cases) + negative detector suite in isolated temp sandbox")
    parser.add_argument("--mode", choices=("full", "first-pass", "auto"), default="full", help="Verification strictness mode (default: full)")
    parser.add_argument("--tier", choices=("1", "2", "3", "4", "all"), default="all", help="Filter by tier")
    parser.add_argument("--workspace", default=str(DEFAULT_WORKSPACE), help="Workspace root directory")
    parser.add_argument("--server", default=str(DEFAULT_SERVER), help="Paper runtime server directory")
    parser.add_argument("--world-name", default=None, help="Override world folder name (defaults to server.properties level-name, or 'world' in first-pass)")
    parser.add_argument("--hamlet-profile", default=None, help="Override hamlet profile ID (e.g. trial_r00, inland_3816, world_flat_dev)")
    parser.add_argument("--java-bin", default=None, help="JDK 21 bin directory containing javac/jar/java")
    parser.add_argument("--tmp-dir", default=None, help="Optional parent temp directory (defaults to system temp outside OneDrive)")
    parser.add_argument("--json-out", default=None, help="Optional path to write structured JSON report")
    args = parser.parse_args()

    jdk_info = resolve_jdk21(args.java_bin)
    if args.tmp_dir:
        Path(args.tmp_dir).mkdir(parents=True, exist_ok=True)
        tmp_root = Path(tempfile.mkdtemp(prefix="isekai_e2e_", dir=args.tmp_dir))
    else:
        tmp_root = Path(tempfile.mkdtemp(prefix="isekai_e2e_"))

    try:
        if args.self_test:
            if jdk_info is None:
                print("ERROR: JDK 21 (javac/jar/java) is required for --self-test.", file=sys.stderr)
                return 2
            sandbox = self_test_builder.create_positive_sandbox(tmp_root / "pos_sandbox", jdk_info["javac"], jdk_info["jar"])
            pos_results = evaluate_suite(
                sandbox["workspace"],
                sandbox["server"],
                mode="full",
                tier_filter=args.tier,
                jdk_info=jdk_info,
                work_tmp_dir=tmp_root / "pos_eval",
                check_deploy_sync=True,
            )
            neg_results = run_negative_self_tests(sandbox, jdk_info, tmp_root / "neg_eval")

            pos_pass = sum(1 for r in pos_results if r["status"] == "PASS")
            pos_fail = sum(1 for r in pos_results if r["status"] == "FAIL")
            pos_skip = sum(1 for r in pos_results if r["status"] == "SKIP")
            neg_pass = sum(1 for r in neg_results if r["passed"])
            neg_fail = sum(1 for r in neg_results if not r["passed"])

            print("=== E2E SELF-TEST REPORT ===")
            print("Positive Suite (Tier=%s): PASS=%d, FAIL=%d, SKIP=%d (Total=%d)" % (
                args.tier, pos_pass, pos_fail, pos_skip, len(pos_results)
            ))
            for r in pos_results:
                if r["status"] != "PASS":
                    print("  [%s] %s (%s): %s" % (r["status"], r["id"], r["feature"], r["detail"]))
            print("Negative Detectors: CAUGHT=%d, MISSED=%d (Total=%d)" % (neg_pass, neg_fail, len(neg_results)))
            for n in neg_results:
                if not n["passed"]:
                    print("  [MISSED] %s: %s" % (n["id"], n["detail"]))

            overall_ok = (pos_fail == 0 and pos_skip == 0 and neg_fail == 0 and (args.tier != "all" or len(pos_results) == 150))
            report = {
                "self_test": True,
                "tier_filter": args.tier,
                "overall_ok": overall_ok,
                "positive_summary": {"total": len(pos_results), "pass": pos_pass, "fail": pos_fail, "skip": pos_skip},
                "negative_summary": {"total": len(neg_results), "caught": neg_pass, "missed": neg_fail},
                "positive_cases": pos_results,
                "negative_checks": neg_results,
            }
            if args.json_out:
                Path(args.json_out).parent.mkdir(parents=True, exist_ok=True)
                Path(args.json_out).write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
            return 0 if overall_ok else 1

        # Live workspace/server run
        results = evaluate_suite(
            args.workspace,
            args.server,
            mode=args.mode,
            tier_filter=args.tier,
            jdk_info=jdk_info,
            work_tmp_dir=tmp_root / "live_eval",
            check_deploy_sync=True,
            world_name_override=args.world_name,
            hamlet_profile_override=args.hamlet_profile,
        )
        n_pass = sum(1 for r in results if r["status"] == "PASS")
        n_fail = sum(1 for r in results if r["status"] == "FAIL")
        n_skip = sum(1 for r in results if r["status"] == "SKIP")

        eff_world = args.world_name or ("world" if args.mode == "first-pass" else read_server_level_name(args.server))
        print("=== E2E LIVE REPORT (mode=%s, tier=%s, world=%s) ===" % (args.mode, args.tier, eff_world))
        print("Summary: PASS=%d, FAIL=%d, SKIP=%d (Total=%d)" % (n_pass, n_fail, n_skip, len(results)))
        for r in results:
            if r["status"] != "PASS":
                print("  [%s] %s (%s): %s" % (r["status"], r["id"], r["feature"], r["detail"]))

        overall_ok = (n_fail == 0) and (args.mode != "full" or n_skip == 0)
        report = {
            "self_test": False,
            "mode": args.mode,
            "tier_filter": args.tier,
            "world_name": eff_world,
            "overall_ok": overall_ok,
            "summary": {"total": len(results), "pass": n_pass, "fail": n_fail, "skip": n_skip},
            "cases": results,
        }
        if args.json_out:
            Path(args.json_out).parent.mkdir(parents=True, exist_ok=True)
            Path(args.json_out).write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
        return 0 if overall_ok else 1
    finally:
        _safe_rmtree(tmp_root)


if __name__ == "__main__":
    sys.exit(main())
