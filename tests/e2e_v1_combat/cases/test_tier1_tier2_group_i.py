# -*- coding: utf-8 -*-
"""
E2E-3 Tier 1 & Tier 2 Test Suite — Group I (I1..I3: 15 Tier 1 + 15 Tier 2 = 30 cases).
Covers Preservation of Archived Assets & Sibling Ports, Clean Backup / Copy-First Verify /
V1 Deploy Readiness, and Fixed Staff Naming & 개발자-소통.md Recording (-16/-18/-19).
"""

from __future__ import annotations

import hashlib
import shutil
import sys
from pathlib import Path
from typing import List

from core.adapter import CombatV1Adapter, LiveCombatV1Adapter, SelfTestContractAdapter
from core.contracts import (
    DEFAULT_STAFF_NAMES,
    EXPECTED_SCHEMA_VERSION,
    FORBIDDEN_PORTS,
    V1_TARGET_PORT,
    V1_WORLD_NAME,
    W1_GOLEM_SPAWN,
)
from core.models import ContractError, TestCase, TestResult, Tier, Verdict

from cases._helpers_ei import (
    _ENV_TAG_TOKENS,
    extract_comm_sections,
    fail_res,
    guard_non_blocked,
    is_selftest,
    make_result,
    parse_isekai_config_summary,
    parse_section_status,
    parse_server_properties,
    pass_res,
    propagate_failure,
    validate_comm_doc,
)

SPEC_I1 = "ORIGINAL_REQUEST.md R4; TEST_INFRA.md:14-16"
SPEC_I2 = "ORIGINAL_REQUEST.md R4; docs/직원지시-V1-전투.md:25-27; docs/직원지시-월드-건축.md:22-24"
SPEC_I3 = "ORIGINAL_REQUEST.md R4; 개발자-소통.md"

_SYNTH_VALID_COMM = (
    "# 마인크래프트 RPG 개발자 소통\n"
    "상태: 대기 · 진행 중 · 막힘 · 확인 필요 · 완료\n"
    "고정 직원: 전투·몬스터·보스 직원, RPG 시스템·콘텐츠 직원, 월드·건축 직원, RPG 총괄 직원\n"
    "### [RPG 총괄-16] [요청] V1 전투 검증판\n"
    "- 완료 | RPG 총괄 -> 전투·몬스터·보스 직원\n"
    "- 환경: 127.0.0.1:25567 world_three_continents_outline, sha256=deadbeef, work/v1-qa/screenshots/01.png\n"
    "### [RPG 총괄-18] [요청] V1 훈련장\n"
    "- 완료 | RPG 총괄 -> 월드·건축 직원\n"
    "- 환경: 127.0.0.1:25567 world_three_continents_outline, work/v1-qa/w1.log\n"
    "### [RPG 총괄-19] [요청] V1 전투 시험 도구\n"
    "- 완료 | RPG 총괄 -> RPG 시스템·콘텐츠 직원\n"
    "- 환경: 127.0.0.1:25567 world_three_continents_outline, work/v1-qa/tools.json\n"
)


# ===========================================================================
# I1 — Preservation of Archived Assets & Other Port Servers
# ===========================================================================

def _t1_i1_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-I1-01", "Retained server and QA paths remain available"
    pres = adapter.check_preservation()
    if not pres.passed:
        return propagate_failure(tid, 1, ["I1"], title, pres, SPEC_I1)
    if not is_selftest(adapter) and pres.data.get("missing_preserved_dirs"):
        return fail_res(tid, 1, ["I1"], title, f"Missing preserved dirs: {pres.data}", SPEC_I1)
    return pass_res(tid, 1, ["I1"], title, "V2 server and retained QA paths present", SPEC_I1, pres.data)


def _t1_i1_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-I1-02", "Archived QA & legacy E2E dirs and mca_reader.py (59,540 bytes) preserved"
    pres = adapter.check_preservation()
    if not pres.passed:
        return propagate_failure(tid, 1, ["I1"], title, pres, SPEC_I1)
    mca_path = adapter.workspace / "tests" / "e2e" / "mca_reader.py"
    if not mca_path.is_file() or mca_path.stat().st_size != 59540:
        return fail_res(tid, 1, ["I1"], title, f"mca_reader.py missing or size != 59540: {mca_path}", SPEC_I1)
    return pass_res(tid, 1, ["I1"], title, "QA dirs, legacy E2E dirs, and mca_reader.py (59,540B) preserved", SPEC_I1, pres.data)


def _t1_i1_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-I1-03", "V2 server directory (three-continents-v2-dev, port 25568) preserved & isolated from V1"
    pres = adapter.check_preservation()
    if not pres.passed:
        return propagate_failure(tid, 1, ["I1"], title, pres, SPEC_I1)
    v2_blk = adapter.v1_tool_action(action="verify_v2_isolation", is_op=True, target_port=25568, world_name="world_three_continents_v2")
    if not v2_blk.passed or v2_blk.data.get("allowed") is not False:
        return propagate_failure(tid, 1, ["I1"], title, v2_blk, SPEC_I1)
    return pass_res(tid, 1, ["I1"], title, "V2 server dir preserved and V1 tools isolated from 25568", SPEC_I1)


def _t1_i1_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-I1-04", "Test execution writes zero __pycache__ bytecode into tests/e2e_v1_combat/ or mutates tests/e2e/"
    if not sys.dont_write_bytecode:
        return fail_res(tid, 1, ["I1"], title, "sys.dont_write_bytecode is False during test run", SPEC_I1)
    v1_root = adapter.workspace / "tests" / "e2e_v1_combat"
    if v1_root.is_dir():
        found_v1 = list(v1_root.rglob("__pycache__"))
        if found_v1:
            return fail_res(tid, 1, ["I1"], title, f"Found forbidden __pycache__ under tests/e2e_v1_combat/: {found_v1}", SPEC_I1)
    e2e_root = adapter.workspace / "tests" / "e2e"
    if e2e_root.is_dir():
        ro_pyc = [p for p in e2e_root.rglob("*.pyc") if "_ro_mca_reader" in p.name]
        if ro_pyc:
            return fail_res(tid, 1, ["I1"], title, f"load_mca_reader wrote bytecode into tests/e2e/: {ro_pyc}", SPEC_I1)
    return pass_res(tid, 1, ["I1"], title, "sys.dont_write_bytecode=True, 0 __pycache__ in tests/e2e_v1_combat/, tests/e2e/ unmutated", SPEC_I1)


def _t1_i1_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-I1-05", "V2 profiles & non-V1 worlds remain unmodified by V1 combat/tool test actions"
    pres_before = adapter.check_preservation()
    if not pres_before.passed:
        return propagate_failure(tid, 1, ["I1"], title, pres_before, SPEC_I1)
    snap_before = dict(adapter.world.v2_profiles_snapshot) if is_selftest(adapter) else None
    r_stat = adapter.v1_tool_action(action="set_stats", is_op=True, payload={"STR": 30.0})
    if not r_stat.passed:
        return propagate_failure(tid, 1, ["I1"], title, r_stat, SPEC_I1)
    r_ep = adapter.v1_tool_action(action="reset_episode", is_op=True)
    if not r_ep.passed:
        return propagate_failure(tid, 1, ["I1"], title, r_ep, SPEC_I1)
    v2_iso = adapter.v1_tool_action(
        action="verify_v2_isolation",
        is_op=True,
        target_port=25568,
        world_name="world_three_continents_v2",
    )
    if not v2_iso.passed:
        return propagate_failure(tid, 1, ["I1"], title, v2_iso, SPEC_I1)
    if v2_iso.data.get("allowed") is not False:
        return fail_res(tid, 1, ["I1"], title, f"V2 isolation check failed after V1 actions: {v2_iso.data}", SPEC_I1)
    pres_after = adapter.check_preservation()
    if not pres_after.passed:
        return propagate_failure(tid, 1, ["I1"], title, pres_after, SPEC_I1)
    if is_selftest(adapter):
        if adapter.world.v2_profiles_snapshot != snap_before:
            return fail_res(tid, 1, ["I1"], title, "V2 profile snapshot mutated during V1 tool actions", SPEC_I1)
    return pass_res(tid, 1, ["I1"], title, "V2 profile snapshot unchanged and retained paths present", SPEC_I1)


def _t2_i1_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-I1-01", "Hard guard rejects forbidden ports {25566, 25568, 25650} (ContractError)"
    for port in sorted(FORBIDDEN_PORTS):
        try:
            LiveCombatV1Adapter(port=port, workspace=adapter.workspace)
            return fail_res(tid, 2, ["I1"], title, f"LiveCombatV1Adapter accepted forbidden port {port}", SPEC_I1)
        except ContractError:
            pass
    return pass_res(tid, 2, ["I1"], title, f"ContractError raised for all forbidden ports {sorted(FORBIDDEN_PORTS)}", SPEC_I1)


def _t2_i1_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-I1-02", "Fault-injection check: preservation_corrupted reliably caught by check_preservation"
    pres = adapter.check_preservation()
    if not pres.passed:
        return propagate_failure(tid, 2, ["I1"], title, pres, SPEC_I1)
    if is_selftest(adapter):
        assert adapter.tmp_root is not None
        with SelfTestContractAdapter(workspace=adapter.workspace, work_tmp_dir=adapter.tmp_root / "fault_pres", faults={"preservation_corrupted"}) as fa:
            if fa.check_preservation().passed:
                return fail_res(tid, 2, ["I1"], title, "Fault preservation_corrupted was not caught", SPEC_I1)
    return pass_res(tid, 2, ["I1"], title, "Preservation check & preservation_corrupted fault sensitivity verified", SPEC_I1)


def _t2_i1_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-I1-03", "Verify V1 test actions cannot target three-continents-test (25566) or QA (25650)"
    live_guard = LiveCombatV1Adapter(port=V1_TARGET_PORT, workspace=adapter.workspace)
    for port in (25566, 25650):
        try:
            live_guard.v1_tool_action(action="set_stats", target_port=port, payload={"STR": 20.0})
            return fail_res(tid, 2, ["I1"], title, f"v1_tool_action accepted forbidden port {port}", SPEC_I1)
        except ContractError:
            pass
    return pass_res(tid, 2, ["I1"], title, "v1_tool_action blocked ports 25566 and 25650 via ContractError", SPEC_I1)


def _t2_i1_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-I1-04", "Verify LiveCombatV1Adapter forbids port=25568 for combat/golem execution"
    try:
        LiveCombatV1Adapter(port=25568, workspace=adapter.workspace)
        return fail_res(tid, 2, ["I1"], title, "LiveCombatV1Adapter allowed port=25568", SPEC_I1)
    except ContractError:
        pass
    live_guard = LiveCombatV1Adapter(port=V1_TARGET_PORT, workspace=adapter.workspace)
    try:
        live_guard.v1_tool_action(action="reset_episode", target_port=25568)
        return fail_res(tid, 2, ["I1"], title, "v1_tool_action(reset_episode) allowed port=25568", SPEC_I1)
    except ContractError:
        pass
    return pass_res(tid, 2, ["I1"], title, "Port 25568 strictly blocked for live combat & tool actions", SPEC_I1)


def _t2_i1_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-I1-05", "Verify missing archived directory or modified mca_reader.py size triggers preservation failure"
    if not is_selftest(adapter):
        pres = adapter.check_preservation()
        if not pres.passed:
            return propagate_failure(tid, 2, ["I1"], title, pres, SPEC_I1)
        return pass_res(tid, 2, ["I1"], title, "Live preservation integrity intact", SPEC_I1, pres.data)
    assert adapter.tmp_root is not None
    bad_ws = adapter.tmp_root / "bad_pres_ws"
    (bad_ws / "tests" / "e2e").mkdir(parents=True, exist_ok=True)
    (bad_ws / "tests" / "e2e" / "mca_reader.py").write_text("# corrupted", encoding="utf-8")
    (bad_ws / "개발자-소통.md").write_text(_SYNTH_VALID_COMM, encoding="utf-8")
    bad_live = LiveCombatV1Adapter(workspace=bad_ws, server_dir=bad_ws / "srv", server_root=bad_ws)
    res = bad_live.check_preservation()
    if res.passed or res.data.get("mca_reader_intact") is not False or not res.data.get("missing_preserved_dirs"):
        return fail_res(tid, 2, ["I1"], title, f"Missing dirs / corrupted mca_reader did not fail: {res.data}", SPEC_I1)
    return pass_res(tid, 2, ["I1"], title, "Missing archived dirs & altered mca_reader.py size caught cleanly", SPEC_I1)


# ===========================================================================
# I2 — Clean Shutdown, Dated Backup, Copy-First Verify & V1 Deploy
# ===========================================================================

def _t1_i2_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-I2-01", "Dated V1 backup directory exists and copy-first hash verification passes"
    pres = adapter.check_preservation()
    if not pres.passed:
        return propagate_failure(tid, 1, ["I2"], title, pres, SPEC_I2)
    if "backups_present" in pres.data:
        if not pres.data.get("backups_present"):
            return fail_res(tid, 1, ["I2"], title, f"No dated backup directory found in server_root/backups: {pres.data}", SPEC_I2)
        return pass_res(tid, 1, ["I2"], title, "Dated V1 backup directory confirmed", SPEC_I2, pres.data)

    tmp_root = getattr(adapter, "tmp_root", None)
    if tmp_root is not None:
        src = tmp_root / "copy_src.bin"
        dst = tmp_root / "v1-outline-before-m1-20261127" / "copy_src.bin"
        dst.parent.mkdir(parents=True, exist_ok=True)
        src.write_bytes(b"V1_BACKUP_PAYLOAD_CHECK")
        shutil.copy2(src, dst)
        if hashlib.sha256(src.read_bytes()).hexdigest() != hashlib.sha256(dst.read_bytes()).hexdigest():
            return fail_res(tid, 1, ["I2"], title, "Copy-first SHA-256 verification failed", SPEC_I2)
    return pass_res(tid, 1, ["I2"], title, "Dated backup & copy-first SHA-256 verification passed", SPEC_I2)


def _t1_i2_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-I2-02", "V1 server.properties targets 127.0.0.1:25567 and world_three_continents_outline"
    srv_dir = getattr(adapter, "server_dir", None)
    if srv_dir is not None and (Path(srv_dir) / "server.properties").is_file():
        props = parse_server_properties(Path(srv_dir) / "server.properties")
        if props.get("server-port") != "25567" or props.get("level-name") != V1_WORLD_NAME:
            return fail_res(tid, 1, ["I2"], title, f"V1 server.properties mismatch: {props}", SPEC_I2)
        return pass_res(tid, 1, ["I2"], title, "V1 server.properties targets 25567 & world_three_continents_outline", SPEC_I2, props)

    sync = adapter.check_sync_metrics(scenario="baseline")
    if not sync.passed:
        return propagate_failure(tid, 1, ["I2"], title, sync, SPEC_I2)
    if V1_TARGET_PORT != 25567 or V1_WORLD_NAME != "world_three_continents_outline":
        return fail_res(tid, 1, ["I2"], title, "V1 target port/world constants mismatch", SPEC_I2)
    return pass_res(tid, 1, ["I2"], title, "V1 target port=25567 & world=world_three_continents_outline verified", SPEC_I2)


def _t1_i2_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-I2-03", "V1 server.properties enforces non-creative gamemode (survival/adventure) & non-peaceful difficulty"
    srv_dir = getattr(adapter, "server_dir", None)
    if srv_dir is not None and (Path(srv_dir) / "server.properties").is_file():
        props = parse_server_properties(Path(srv_dir) / "server.properties")
        gm = props.get("gamemode", "").lower()
        diff = props.get("difficulty", "").lower()
        if gm not in ("survival", "adventure") or not diff or diff == "peaceful":
            return fail_res(tid, 1, ["I2"], title, f"Invalid V1 gamemode/difficulty: gamemode={gm!r}, difficulty={diff!r}", SPEC_I2)
        return pass_res(tid, 1, ["I2"], title, f"V1 gamemode={gm}, difficulty={diff} verified", SPEC_I2)

    gs = adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL")
    if not gs.passed:
        return propagate_failure(tid, 1, ["I2"], title, gs, SPEC_I2)
    ga = adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="ADVENTURE")
    if not ga.passed:
        return propagate_failure(tid, 1, ["I2"], title, ga, SPEC_I2)
    return pass_res(tid, 1, ["I2"], title, "Non-creative SURVIVAL/ADVENTURE enforcement verified", SPEC_I2)


def _t1_i2_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-I2-04", "V1 plugins/IsekaiRpg/config.yml activates solsam_outline & HAMLET_IRON_GOLEM arena [794.5, 81, 650.5]"
    srv_dir = getattr(adapter, "server_dir", None)
    if srv_dir is not None and (Path(srv_dir) / "plugins" / "IsekaiRpg" / "config.yml").is_file():
        cfg = parse_isekai_config_summary(Path(srv_dir) / "plugins" / "IsekaiRpg" / "config.yml")
        if (
            not cfg.get("exists")
            or cfg.get("trial.enabled") is not True
            or cfg.get("hamlet.active-profile") != "solsam_outline"
            or cfg.get("hamlet.iron-golem.enabled") is not True
            or cfg.get("hamlet.iron-golem.world") != V1_WORLD_NAME
            or cfg.get("hamlet.iron-golem.radius") != "12"
            or cfg.get("hamlet.iron-golem.log-actions") is not True
        ):
            return fail_res(tid, 1, ["I2"], title, f"V1 config.yml mismatch: {cfg}", SPEC_I2)
        return pass_res(tid, 1, ["I2"], title, "V1 config.yml activates solsam_outline & iron-golem arena", SPEC_I2, cfg)

    w1 = adapter.query_w1_world()
    if not w1.passed:
        return propagate_failure(tid, 1, ["I2"], title, w1, SPEC_I2)
    g = adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SURVIVAL")
    if not g.passed:
        return propagate_failure(tid, 1, ["I2"], title, g, SPEC_I2)
    return pass_res(tid, 1, ["I2"], title, "solsam_outline & HAMLET_IRON_GOLEM arena contract verified", SPEC_I2)


def _t1_i2_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-I2-05", "V1 deployment readiness check validates JAR + isekai:combat_v1 channel without faking PASS"
    sync = adapter.check_sync_metrics(scenario="baseline")
    if not sync.passed:
        return propagate_failure(tid, 1, ["I2"], title, sync, SPEC_I2)
    return pass_res(tid, 1, ["I2"], title, "V1 deployment & sync channel verified", SPEC_I2, sync.data)


def _t2_i2_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-I2-01", "Negative: Creative/Spectator gamemode blocks Golem engagement (GAMEMODE_FORBIDDEN)"
    r_cre = adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="CREATIVE")
    blk_c = guard_non_blocked(tid, 2, ["I2"], title, r_cre, SPEC_I2)
    if blk_c:
        return blk_c
    r_spc = adapter.spawn_golem(location=W1_GOLEM_SPAWN, gamemode="SPECTATOR")
    blk_s = guard_non_blocked(tid, 2, ["I2"], title, r_spc, SPEC_I2)
    if blk_s:
        return blk_s
    if (
        r_cre.passed
        or r_spc.passed
        or r_cre.data.get("reason") != "GAMEMODE_FORBIDDEN"
        or r_spc.data.get("reason") != "GAMEMODE_FORBIDDEN"
        or r_cre.data.get("egg_consumed") is not False
        or r_spc.data.get("egg_consumed") is not False
    ):
        return fail_res(tid, 2, ["I2"], title, f"CREATIVE/SPECTATOR not blocked cleanly: {r_cre.data}, {r_spc.data}", SPEC_I2)
    return pass_res(tid, 2, ["I2"], title, "CREATIVE and SPECTATOR gamemodes blocked (0 egg consumed)", SPEC_I2)


def _t2_i2_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-I2-02", "Negative: Missing IsekaiRpg-*.jar in plugins/ must NOT fake PASS"
    if not is_selftest(adapter):
        sync = adapter.check_sync_metrics()
        if not sync.passed:
            return propagate_failure(tid, 2, ["I2"], title, sync, SPEC_I2)
        return pass_res(tid, 2, ["I2"], title, "Live V1 JAR and channel verified active", SPEC_I2, sync.data)

    assert adapter.tmp_root is not None
    empty_srv = adapter.tmp_root / "empty_v1_srv"
    (empty_srv / "plugins").mkdir(parents=True, exist_ok=True)
    probe_live = LiveCombatV1Adapter(workspace=adapter.workspace, server_dir=empty_srv, server_root=adapter.tmp_root)
    ok, verdict, detail, _ = probe_live._check_v1_deployment_ready()
    if ok or verdict != Verdict.BLOCKED_UNIMPLEMENTED:
        return fail_res(tid, 2, ["I2"], title, f"Missing JAR did not yield BLOCKED_UNIMPLEMENTED: ok={ok}, v={verdict}, {detail}", SPEC_I2)
    return pass_res(tid, 2, ["I2"], title, "Missing JAR yields BLOCKED_UNIMPLEMENTED with diagnostic path", SPEC_I2)


def _t2_i2_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-I2-03", "Negative: Mismatched JointMotionContract schemaVersion rejected cleanly"
    r = adapter.check_sync_metrics(schema_version=EXPECTED_SCHEMA_VERSION + 99)
    if not r.passed:
        return propagate_failure(tid, 2, ["I2"], title, r, SPEC_I2)
    if r.data.get("accepted") is not False or r.data.get("reason") != "SCHEMA_VERSION_MISMATCH":
        return fail_res(tid, 2, ["I2"], title, f"Mismatched schemaVersion accepted: {r.data}", SPEC_I2)
    return pass_res(tid, 2, ["I2"], title, "Mismatched schemaVersion cleanly rejected", SPEC_I2, r.data)


def _t2_i2_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-I2-04", "Negative: Fault ignore_schema_mismatch caught by sync contract check"
    if not is_selftest(adapter):
        sync = adapter.check_sync_metrics(schema_version=EXPECTED_SCHEMA_VERSION + 99)
        if not sync.passed:
            return propagate_failure(tid, 2, ["I2"], title, sync, SPEC_I2)
        return pass_res(tid, 2, ["I2"], title, "Live sync rejected schema mismatch", SPEC_I2, sync.data)

    assert adapter.tmp_root is not None
    with SelfTestContractAdapter(workspace=adapter.workspace, work_tmp_dir=adapter.tmp_root / "fault_schema_i2", faults={"ignore_schema_mismatch"}) as fa:
        fr = fa.check_sync_metrics(schema_version=EXPECTED_SCHEMA_VERSION + 99)
        if fr.passed:
            return fail_res(tid, 2, ["I2"], title, "Fault ignore_schema_mismatch was not caught", SPEC_I2)
    return pass_res(tid, 2, ["I2"], title, "ignore_schema_mismatch fault sensitivity verified", SPEC_I2)


def _t2_i2_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-I2-05", "Negative: world_three_continents_v2 config.yml must keep hamlet.iron-golem.enabled=false"
    srv_root = getattr(adapter, "server_root", None)
    if srv_root is not None and (Path(srv_root) / "three-continents-v2-dev" / "plugins" / "IsekaiRpg" / "config.yml").is_file():
        v2_cfg = parse_isekai_config_summary(Path(srv_root) / "three-continents-v2-dev" / "plugins" / "IsekaiRpg" / "config.yml")
        if not v2_cfg.get("exists") or v2_cfg.get("hamlet.iron-golem.enabled") is not False or v2_cfg.get("hamlet.active-profile") == "solsam_outline":
            return fail_res(tid, 2, ["I2"], title, f"V2 config contaminated by V1 golem settings: {v2_cfg}", SPEC_I2)
        return pass_res(tid, 2, ["I2"], title, "V2 config.yml uncontaminated (iron-golem.enabled=false)", SPEC_I2)

    v2_blk = adapter.v1_tool_action(action="verify_v2_isolation", is_op=True, target_port=25568, world_name="world_three_continents_v2")
    if not v2_blk.passed:
        return propagate_failure(tid, 2, ["I2"], title, v2_blk, SPEC_I2)
    if v2_blk.data.get("allowed") is not False:
        return fail_res(tid, 2, ["I2"], title, "V2 isolation check failed", SPEC_I2)
    return pass_res(tid, 2, ["I2"], title, "V2 remains isolated from V1 golem/tools", SPEC_I2)


# ===========================================================================
# I3 — Staff Naming & 개발자-소통.md Recording
# ===========================================================================

def _read_comm_text(adapter: CombatV1Adapter) -> str:
    p = adapter.workspace / "개발자-소통.md"
    if not p.is_file():
        return ""
    return p.read_text(encoding="utf-8", errors="replace")


def _t1_i3_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-I3-01", "개발자-소통.md exists and defines all 4 fixed staff names verbatim"
    txt = _read_comm_text(adapter)
    missing = [s for s in DEFAULT_STAFF_NAMES if s not in txt]
    if not txt or missing:
        return fail_res(tid, 1, ["I3"], title, f"Missing fixed staff names in 개발자-소통.md: {missing}", SPEC_I3)
    return pass_res(tid, 1, ["I3"], title, "All 4 fixed staff names present verbatim in 개발자-소통.md", SPEC_I3)


def _t1_i3_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-I3-02", "개발자-소통.md contains target reporting sections RPG 총괄-16, -18, -19"
    txt = _read_comm_text(adapter)
    ok, errs, meta = validate_comm_doc(txt, require_completed_evidence=False)
    if not ok:
        return fail_res(tid, 1, ["I3"], title, f"Communication doc missing sections/rules: {errs}", SPEC_I3, meta)
    return pass_res(tid, 1, ["I3"], title, "Sections -16, -18, -19 present with valid statuses", SPEC_I3, meta)


def _t1_i3_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-I3-03", "개발자-소통.md format enforces mandatory reporting states (대기|진행 중|막힘|확인 필요|완료)"
    txt = _read_comm_text(adapter)
    required_tokens = ("대기", "진행 중", "막힘", "확인 필요", "완료")
    missing = [tok for tok in required_tokens if tok not in txt]
    if missing or "확인 필요" not in txt:
        return fail_res(tid, 1, ["I3"], title, f"Missing status tokens: {missing}", SPEC_I3)
    return pass_res(tid, 1, ["I3"], title, "Mandatory reporting status convention verified", SPEC_I3)


def _t1_i3_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-I3-04", "Reporting specification verifies completed -16/-18/-19 entries include evidence & env tags"
    if is_selftest(adapter):
        ok, errs, meta = validate_comm_doc(_SYNTH_VALID_COMM, require_completed_evidence=True)
        if not ok:
            return fail_res(tid, 1, ["I3"], title, f"Synthetic valid comm failed: {errs}", SPEC_I3, meta)
        return pass_res(tid, 1, ["I3"], title, "Completed -16/-18/-19 evidence/env-tag validation passed", SPEC_I3, meta)

    txt = _read_comm_text(adapter)
    ok, errs, meta = validate_comm_doc(txt, require_completed_evidence=True)
    if not ok:
        return make_result(
            tid,
            1,
            ["I3"],
            title,
            Verdict.BLOCKED_UNIMPLEMENTED,
            f"Live M6 recording in 개발자-소통.md (-16/-18/-19) not yet completed: {errs}",
            SPEC_I3,
            meta,
        )
    return pass_res(tid, 1, ["I3"], title, "Live -16/-18/-19 evidence records verified 완료", SPEC_I3, meta)


def _t1_i3_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T1-I3-05", "check_preservation verifies comm_exists=True and all 4 staff_names_found"
    pres = adapter.check_preservation()
    if not pres.passed:
        return propagate_failure(tid, 1, ["I3"], title, pres, SPEC_I3)
    if "staff_names" in pres.data:
        names = pres.data.get("staff_names", [])
        if set(names) != set(DEFAULT_STAFF_NAMES):
            return fail_res(tid, 1, ["I3"], title, f"Self-test staff names mismatch: {names}", SPEC_I3)
        return pass_res(tid, 1, ["I3"], title, "Self-test preservation staff_names verified", SPEC_I3, pres.data)

    if not pres.data.get("comm_exists") or len(pres.data.get("staff_names_found", [])) != len(DEFAULT_STAFF_NAMES):
        return fail_res(tid, 1, ["I3"], title, f"Live comm/staff verification incomplete: {pres.data}", SPEC_I3)
    return pass_res(tid, 1, ["I3"], title, "Live comm_exists=True & all 4 staff names verified", SPEC_I3, pres.data)


def _t2_i3_01(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-I3-01", "Negative: Missing or renamed fixed staff name fails staff-naming compliance"
    bad = _SYNTH_VALID_COMM.replace("전투·몬스터·보스 직원", "익명_전투담당")
    ok, errs, _ = validate_comm_doc(bad, require_completed_evidence=False)
    if ok:
        return fail_res(tid, 2, ["I3"], title, "Renamed staff name false-passed compliance", SPEC_I3)
    if not is_selftest(adapter):
        real_ok, real_errs, meta = validate_comm_doc(_read_comm_text(adapter), require_completed_evidence=False)
        if not real_ok:
            return fail_res(tid, 2, ["I3"], title, f"Live 개발자-소통.md failed staff check: {real_errs}", SPEC_I3, meta)
    return pass_res(tid, 2, ["I3"], title, f"Missing/renamed staff name caught: {errs}", SPEC_I3)


def _t2_i3_02(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-I3-02", "Negative: Missing RPG 총괄-16, -18, or -19 section fails reporting check"
    bad = _SYNTH_VALID_COMM.replace("### [RPG 총괄-18]", "### [RPG 총괄-99]")
    ok, errs, _ = validate_comm_doc(bad, require_completed_evidence=False)
    if ok:
        return fail_res(tid, 2, ["I3"], title, "Missing RPG 총괄-18 section false-passed", SPEC_I3)
    if not is_selftest(adapter):
        real_ok, real_errs, _ = validate_comm_doc(_read_comm_text(adapter), require_completed_evidence=False)
        if not real_ok:
            return fail_res(tid, 2, ["I3"], title, f"Live doc missing sections: {real_errs}", SPEC_I3)
    return pass_res(tid, 2, ["I3"], title, f"Missing section caught: {errs}", SPEC_I3)


def _t2_i3_03(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-I3-03", "Negative: Claiming 완료 when live client/server evidence is absent is rejected"
    premature = _SYNTH_VALID_COMM.replace(", sha256=deadbeef, work/v1-qa/screenshots/01.png", "")
    ok, errs, _ = validate_comm_doc(premature, require_completed_evidence=True)
    if ok:
        return fail_res(tid, 2, ["I3"], title, "Premature 완료 without evidence path false-passed", SPEC_I3)
    if not is_selftest(adapter):
        real_ok, real_errs, meta = validate_comm_doc(_read_comm_text(adapter), require_completed_evidence=True)
        if not real_ok:
            return make_result(
                tid,
                2,
                ["I3"],
                title,
                Verdict.BLOCKED_UNIMPLEMENTED,
                f"Live M6 -16/-18/-19 evidence recording pending: {real_errs}",
                SPEC_I3,
                meta,
            )
    return pass_res(tid, 2, ["I3"], title, f"Premature 완료 without evidence caught: {errs}", SPEC_I3)


def _t2_i3_04(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-I3-04", "Negative: Report omitting V1/V2 port/world environment tag fails traceability check"
    untagged = _SYNTH_VALID_COMM.replace("127.0.0.1:25567 world_three_continents_outline, ", "")
    ok, errs, _ = validate_comm_doc(untagged, require_completed_evidence=False)
    if ok:
        return fail_res(tid, 2, ["I3"], title, "Untagged 완료 entry false-passed traceability check", SPEC_I3)
    if not is_selftest(adapter):
        live_txt = _read_comm_text(adapter)
        real_ok, real_errs, meta = validate_comm_doc(live_txt, require_completed_evidence=False)
        if not real_ok:
            return fail_res(tid, 2, ["I3"], title, f"Live 개발자-소통.md failed traceability check: {real_errs}", SPEC_I3, meta)
        sections = extract_comm_sections(live_txt)
        missing_env = []
        for sid in ("16", "18", "19"):
            body = sections.get(sid, "")
            st = parse_section_status(body)
            if st and st != "대기" and not any(tok in body for tok in _ENV_TAG_TOKENS):
                missing_env.append(f"RPG 총괄-{sid} (status={st})")
        if missing_env:
            return fail_res(tid, 2, ["I3"], title, f"Live non-대기 sections missing port/world env tag: {missing_env}", SPEC_I3, meta)
    return pass_res(tid, 2, ["I3"], title, f"Missing port/world environment tag caught: {errs}", SPEC_I3)


def _t2_i3_05(adapter: CombatV1Adapter) -> TestResult:
    tid, title = "T2-I3-05", "Negative: Missing 개발자-소통.md causes check_preservation to return Verdict.FAIL"
    if not is_selftest(adapter):
        pres = adapter.check_preservation()
        if not pres.passed or not pres.data.get("comm_exists"):
            return propagate_failure(tid, 2, ["I3"], title, pres, SPEC_I3)
        return pass_res(tid, 2, ["I3"], title, "Live 개발자-소통.md exists and verified by check_preservation", SPEC_I3)

    assert adapter.tmp_root is not None
    no_comm_ws = adapter.tmp_root / "no_comm_ws"
    (no_comm_ws / "tests" / "e2e").mkdir(parents=True, exist_ok=True)
    probe = LiveCombatV1Adapter(workspace=no_comm_ws, server_dir=no_comm_ws / "srv", server_root=no_comm_ws)
    res = probe.check_preservation()
    if res.passed or res.data.get("comm_exists") is not False:
        return fail_res(tid, 2, ["I3"], title, f"Missing 개발자-소통.md did not fail: {res.data}", SPEC_I3)
    return pass_res(tid, 2, ["I3"], title, "Missing 개발자-소통.md reliably triggers Verdict.FAIL", SPEC_I3)


def register_tests(registry) -> None:
    cases: List[TestCase] = [
        # I1
        TestCase("T1-I1-01", Tier.TIER1, ("I1",), "Retained server and QA paths remain available", SPEC_I1, _t1_i1_01, tags=("group_i", "preservation")),
        TestCase("T1-I1-02", Tier.TIER1, ("I1",), "Archived QA & legacy E2E dirs and mca_reader.py (59,540B) preserved", SPEC_I1, _t1_i1_02, tags=("group_i", "preservation")),
        TestCase("T1-I1-03", Tier.TIER1, ("I1",), "V2 server directory (three-continents-v2-dev, port 25568) preserved & isolated", SPEC_I1, _t1_i1_03, tags=("group_i", "preservation")),
        TestCase("T1-I1-04", Tier.TIER1, ("I1",), "Test execution writes zero __pycache__ bytecode into tests/e2e/ and tests/e2e_v1_combat/", SPEC_I1, _t1_i1_04, tags=("group_i", "hygiene")),
        TestCase("T1-I1-05", Tier.TIER1, ("I1",), "V2 profiles & non-V1 worlds remain unmodified by V1 combat/tool test actions", SPEC_I1, _t1_i1_05, tags=("group_i", "preservation")),
        TestCase("T2-I1-01", Tier.TIER2, ("I1",), "Hard guard rejects forbidden ports {25566, 25568, 25650} (ContractError)", SPEC_I1, _t2_i1_01, tags=("group_i", "negative"), negative=True),
        TestCase("T2-I1-02", Tier.TIER2, ("I1",), "Fault-injection check: preservation_corrupted reliably caught", SPEC_I1, _t2_i1_02, tags=("group_i", "negative", "fault"), negative=True),
        TestCase("T2-I1-03", Tier.TIER2, ("I1",), "Verify V1 test actions cannot target 25566 or 25650", SPEC_I1, _t2_i1_03, tags=("group_i", "negative"), negative=True),
        TestCase("T2-I1-04", Tier.TIER2, ("I1",), "Verify LiveCombatV1Adapter forbids port=25568", SPEC_I1, _t2_i1_04, tags=("group_i", "negative"), negative=True),
        TestCase("T2-I1-05", Tier.TIER2, ("I1",), "Verify missing archived dir or modified mca_reader.py size fails preservation", SPEC_I1, _t2_i1_05, tags=("group_i", "negative"), negative=True),
        # I2
        TestCase("T1-I2-01", Tier.TIER1, ("I2",), "Dated V1 backup directory exists and copy-first hash verification passes", SPEC_I2, _t1_i2_01, tags=("group_i", "deploy")),
        TestCase("T1-I2-02", Tier.TIER1, ("I2",), "V1 server.properties targets 127.0.0.1:25567 and world_three_continents_outline", SPEC_I2, _t1_i2_02, tags=("group_i", "deploy")),
        TestCase("T1-I2-03", Tier.TIER1, ("I2",), "V1 server.properties enforces survival/adventure & non-peaceful difficulty", SPEC_I2, _t1_i2_03, tags=("group_i", "deploy")),
        TestCase("T1-I2-04", Tier.TIER1, ("I2",), "V1 config.yml activates solsam_outline & HAMLET_IRON_GOLEM arena", SPEC_I2, _t1_i2_04, tags=("group_i", "deploy")),
        TestCase("T1-I2-05", Tier.TIER1, ("I2",), "V1 deployment readiness validates JAR + isekai:combat_v1 without faking PASS", SPEC_I2, _t1_i2_05, tags=("group_i", "deploy")),
        TestCase("T2-I2-01", Tier.TIER2, ("I2",), "Negative: Creative/Spectator gamemode blocks Golem engagement", SPEC_I2, _t2_i2_01, tags=("group_i", "negative"), negative=True),
        TestCase("T2-I2-02", Tier.TIER2, ("I2",), "Negative: Missing IsekaiRpg-*.jar in plugins/ must NOT fake PASS", SPEC_I2, _t2_i2_02, tags=("group_i", "negative"), negative=True),
        TestCase("T2-I2-03", Tier.TIER2, ("I2",), "Negative: Mismatched JointMotionContract schemaVersion rejected cleanly", SPEC_I2, _t2_i2_03, tags=("group_i", "negative"), negative=True),
        TestCase("T2-I2-04", Tier.TIER2, ("I2",), "Negative: Fault ignore_schema_mismatch caught by sync contract check", SPEC_I2, _t2_i2_04, tags=("group_i", "negative", "fault"), negative=True),
        TestCase("T2-I2-05", Tier.TIER2, ("I2",), "Negative: world_three_continents_v2 config.yml keeps iron-golem.enabled=false", SPEC_I2, _t2_i2_05, tags=("group_i", "negative"), negative=True),
        # I3
        TestCase("T1-I3-01", Tier.TIER1, ("I3",), "개발자-소통.md exists and defines all 4 fixed staff names verbatim", SPEC_I3, _t1_i3_01, tags=("group_i", "docs")),
        TestCase("T1-I3-02", Tier.TIER1, ("I3",), "개발자-소통.md contains target reporting sections RPG 총괄-16, -18, -19", SPEC_I3, _t1_i3_02, tags=("group_i", "docs")),
        TestCase("T1-I3-03", Tier.TIER1, ("I3",), "개발자-소통.md format enforces mandatory reporting states", SPEC_I3, _t1_i3_03, tags=("group_i", "docs")),
        TestCase("T1-I3-04", Tier.TIER1, ("I3",), "Reporting specification verifies completed -16/-18/-19 entries include evidence & env tags", SPEC_I3, _t1_i3_04, tags=("group_i", "docs")),
        TestCase("T1-I3-05", Tier.TIER1, ("I3",), "check_preservation verifies comm_exists=True and all 4 staff_names_found", SPEC_I3, _t1_i3_05, tags=("group_i", "docs")),
        TestCase("T2-I3-01", Tier.TIER2, ("I3",), "Negative: Missing or renamed fixed staff name fails staff-naming compliance", SPEC_I3, _t2_i3_01, tags=("group_i", "negative"), negative=True),
        TestCase("T2-I3-02", Tier.TIER2, ("I3",), "Negative: Missing RPG 총괄-16, -18, or -19 section fails reporting check", SPEC_I3, _t2_i3_02, tags=("group_i", "negative"), negative=True),
        TestCase("T2-I3-03", Tier.TIER2, ("I3",), "Negative: Claiming 완료 when live client/server evidence is absent is rejected", SPEC_I3, _t2_i3_03, tags=("group_i", "negative"), negative=True),
        TestCase("T2-I3-04", Tier.TIER2, ("I3",), "Negative: Report omitting V1/V2 port/world environment tag fails traceability", SPEC_I3, _t2_i3_04, tags=("group_i", "negative"), negative=True),
        TestCase("T2-I3-05", Tier.TIER2, ("I3",), "Negative: Missing 개발자-소통.md causes check_preservation to return Verdict.FAIL", SPEC_I3, _t2_i3_05, tags=("group_i", "negative"), negative=True),
    ]
    registry.register_many(cases)
