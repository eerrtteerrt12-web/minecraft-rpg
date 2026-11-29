# -*- coding: utf-8 -*-
"""
E2E V1 Combat Validation Suite Runner.
Enforces sys.dont_write_bytecode = True, forbidden port guards, strict 41-feature
completeness checks (unless --allow-partial), and dual --self-test / --live execution.
"""

from __future__ import annotations

import sys

sys.dont_write_bytecode = True

import argparse
import json
import os
import shutil
import time
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Dict, List, Optional, Set

SUITE_ROOT = Path(__file__).resolve().parent
if str(SUITE_ROOT) not in sys.path:
    sys.path.insert(0, str(SUITE_ROOT))

from core.adapter import (
    CombatV1Adapter,
    DEFAULT_SERVER_DIR,
    DEFAULT_SERVER_ROOT,
    DEFAULT_WORKSPACE,
    LiveCombatV1Adapter,
    SelfTestContractAdapter,
)
from core.contracts import FORBIDDEN_PORTS, V1_TARGET_PORT, V1_WORLD_NAME
from core.models import ContractError, FEATURE_CATALOG, TestCase, TestResult, Tier, Verdict
from core.registry import TestRegistry
from core.rubric_analyzer import run_rubric_smoke


def _scratch_tmp_dir(suffix: str) -> Path:
    local_app = Path(os.environ.get("USERPROFILE", str(Path.home()))) / ".gemini" / "antigravity" / "scratch" / "teamwork_tmp" / f"e2e_v1_{suffix}_{os.getpid()}"
    local_app.mkdir(parents=True, exist_ok=True)
    return local_app


def _parse_features(raw_features: Optional[List[str]]) -> Optional[Set[str]]:
    if not raw_features:
        return None
    out: Set[str] = set()
    for item in raw_features:
        for tok in item.split(","):
            t = tok.strip().upper()
            if t:
                if t not in FEATURE_CATALOG:
                    raise ContractError(f"Unknown feature ID: {t}")
                out.add(t)
    return out or None


def _write_markdown_report(path: Path, report: Dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    s = report["summary"]
    lines = [
        "# E2E V1 Combat Validation Report",
        "",
        f"- **Mode**: `{report['mode']}`",
        f"- **Tier Filter**: `{report['tier_filter']}`",
        f"- **Allow Partial**: `{report['allow_partial']}`",
        f"- **Timestamp (UTC)**: `{report['timestamp_utc']}`",
        f"- **Overall OK**: `{report['overall_ok']}`",
        f"- **Summary**: total={s['total']}, pass={s['pass']}, fail={s['fail']}, blocked={s['blocked_unimplemented']}, error={s['error']}, skip={s['skip']}",
        "",
        "| Test ID | Tier | Features | Verdict | Duration (ms) | Detail |",
        "|---|---|---|---|---|---|",
    ]
    for c in report["cases"]:
        fids = ",".join(c["feature_ids"])
        detail = str(c["detail"]).replace("|", "\\|").replace("\n", " ")
        lines.append(f"| `{c['test_id']}` | {c['tier']} | {fids} | **{c['verdict']}** | {c['duration_ms']} | {detail} |")
    path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(description="E2E V1 Combat, Dark-Fantasy UI/VFX, V1 Tools & W1 Runner")
    p.add_argument("--tier", choices=["1", "2", "3", "4", "all"], default="all")
    p.add_argument("--self-test", action="store_true", help="Run against deterministic SelfTestContractAdapter")
    p.add_argument("--live", action="store_true", help="Run against live V1 server/world/client")
    p.add_argument("--feature", action="append", default=None, help="Filter by feature ID(s) A1..I3")
    p.add_argument("--json-out", type=str, default=None, help="Path to write JSON report")
    p.add_argument("--report-md", type=str, default=None, help="Path to write Markdown report")
    p.add_argument("--screenshots-dir", type=str, default=None, help="Screenshot directory")
    p.add_argument("--host", type=str, default="127.0.0.1", help="Target V1 server host")
    p.add_argument("--port", type=int, default=V1_TARGET_PORT, help="Target V1 server port (default 25567)")
    p.add_argument("--allow-partial", action="store_true", help="Allow partial suite before E2E-2..4 finish")
    p.add_argument("--rubric-smoke", action="store_true", help="Run synthetic PIL+numpy positive/negative rubric verification")
    p.add_argument("--capture-live-screenshots", action="store_true", help="Allow isolated v1-client-qa live capture")
    p.add_argument("--workspace", type=str, default=str(DEFAULT_WORKSPACE))
    p.add_argument("--server-dir", type=str, default=str(DEFAULT_SERVER_DIR))
    p.add_argument("--server-root", type=str, default=str(DEFAULT_SERVER_ROOT))
    p.add_argument("--java-bin", type=str, default=None)
    p.add_argument("-v", "--verbose", action="store_true")
    return p


def main(argv: Optional[List[str]] = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)

    # Guard against forbidden ports immediately
    if int(args.port) in FORBIDDEN_PORTS:
        print(
            f"[CONTRACT_ERROR] Forbidden port {args.port}: must never target {sorted(FORBIDDEN_PORTS)}",
            file=sys.stderr,
        )
        return 2

    if args.self_test and args.live:
        print("[CONTRACT_ERROR] --self-test and --live are mutually exclusive", file=sys.stderr)
        return 2
    if not args.self_test and not args.live and not args.rubric_smoke:
        print("[CONTRACT_ERROR] Specify --self-test, --live, or --rubric-smoke", file=sys.stderr)
        return 2

    try:
        feature_filter = _parse_features(args.feature)
    except ContractError as exc:
        print(f"[CONTRACT_ERROR] {exc}", file=sys.stderr)
        return 2

    t0 = time.monotonic()
    rubric_smoke_res: Optional[Dict[str, Any]] = None
    tmp_dirs: List[Path] = []

    try:
        if args.rubric_smoke:
            smoke_dir = _scratch_tmp_dir("rubric_smoke")
            tmp_dirs.append(smoke_dir)
            rubric_smoke_res = run_rubric_smoke(smoke_dir)
            if args.verbose or (not args.self_test and not args.live):
                print(
                    f"[RUBRIC_SMOKE] passed={rubric_smoke_res['passed']} "
                    f"pos={rubric_smoke_res['positive_passed']}/{rubric_smoke_res['positive_count']} "
                    f"neg={rubric_smoke_res['negative_caught']}/{rubric_smoke_res['negative_count']}"
                )
                if not rubric_smoke_res["passed"]:
                    for nr in rubric_smoke_res["negative_reports"]:
                        if not nr["caught"]:
                            print(f"  [MISS] {nr['fixture']}: {nr['detail']}", file=sys.stderr)
            if not args.self_test and not args.live:
                return 0 if rubric_smoke_res["passed"] else 1

        registry = TestRegistry()
        registry.discover(SUITE_ROOT / "cases")
        val_report = registry.validate_completeness(allow_partial=args.allow_partial)

        tier_enum = None if args.tier == "all" else Tier(int(args.tier))
        selected: List[TestCase] = registry.select(tier=tier_enum, features=feature_filter)

        workspace = Path(args.workspace)
        if args.self_test:
            st_tmp = _scratch_tmp_dir("selftest")
            tmp_dirs.append(st_tmp)
            adapter: CombatV1Adapter = SelfTestContractAdapter(workspace=workspace, work_tmp_dir=st_tmp)
            mode = "self-test"
        else:
            adapter = LiveCombatV1Adapter(
                host=args.host,
                port=int(args.port),
                workspace=workspace,
                server_dir=Path(args.server_dir),
                server_root=Path(args.server_root),
                screenshots_dir=Path(args.screenshots_dir) if args.screenshots_dir else None,
                capture_live_screenshots=args.capture_live_screenshots,
            )
            mode = "live"

        results: List[TestResult] = []
        with adapter:
            for tc in selected:
                c_t0 = time.monotonic()
                try:
                    res = tc.run(adapter)
                except Exception as exc:
                    res = TestResult(
                        test_id=tc.test_id,
                        tier=int(tc.tier),
                        feature_ids=list(tc.feature_ids),
                        title=tc.title,
                        verdict=Verdict.ERROR,
                        detail=f"Unhandled exception: {type(exc).__name__}: {exc}",
                        spec_ref=tc.spec_ref,
                    )
                res.duration_ms = round((time.monotonic() - c_t0) * 1000.0, 3)
                if not res.spec_ref:
                    res.spec_ref = tc.spec_ref
                results.append(res)
                if args.verbose:
                    print(f"[{res.verdict.value}] {res.test_id} ({','.join(res.feature_ids)}): {res.detail}")

        counts = {
            "total": len(results),
            "pass": sum(1 for r in results if r.verdict == Verdict.PASS),
            "fail": sum(1 for r in results if r.verdict == Verdict.FAIL),
            "blocked_unimplemented": sum(1 for r in results if r.verdict == Verdict.BLOCKED_UNIMPLEMENTED),
            "error": sum(1 for r in results if r.verdict == Verdict.ERROR),
            "skip": sum(1 for r in results if r.verdict == Verdict.SKIP),
        }
        rubric_ok = True if rubric_smoke_res is None else bool(rubric_smoke_res["passed"])
        overall_ok = (
            counts["total"] > 0
            and counts["fail"] == 0
            and counts["blocked_unimplemented"] == 0
            and counts["error"] == 0
            and counts["skip"] == 0
            and rubric_ok
        )

        report: Dict[str, Any] = {
            "schema_version": 1,
            "suite": "e2e_v1_combat",
            "mode": mode,
            "self_test": bool(args.self_test),
            "tier_filter": args.tier,
            "feature_filter": sorted(feature_filter) if feature_filter else [],
            "allow_partial": bool(args.allow_partial),
            "timestamp_utc": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
            "elapsed_seconds": round(time.monotonic() - t0, 3),
            "target": {
                "host": args.host,
                "port": int(args.port),
                "world_name": V1_WORLD_NAME,
                "workspace": str(workspace),
                "server_dir": str(args.server_dir),
                "screenshots_dir": str(args.screenshots_dir or (workspace / "work" / "v1-qa" / "screenshots")),
            },
            "overall_ok": overall_ok,
            "ok": overall_ok,
            "registry_stats": {
                "total_registered": val_report.total_registered,
                "executed_count": len(results),
                "covered_features": len(val_report.covered_features),
                "missing_features": val_report.missing_features,
                "tier_counts": {str(k): v for k, v in val_report.tier_counts.items()},
                "visual_rubric_tier4_count": val_report.visual_rubric_tier4_count,
                "completeness_passed": val_report.passed,
                "completeness_errors": val_report.errors,
            },
            "rubric_smoke": rubric_smoke_res,
            "summary": counts,
            "cases": [r.to_dict() for r in results],
        }

        if args.json_out:
            jpath = Path(args.json_out)
            jpath.parent.mkdir(parents=True, exist_ok=True)
            jpath.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        if args.report_md:
            _write_markdown_report(Path(args.report_md), report)

        print(
            f"[E2E_V1_COMBAT] mode={mode} total={counts['total']} pass={counts['pass']} "
            f"fail={counts['fail']} blocked={counts['blocked_unimplemented']} "
            f"error={counts['error']} overall_ok={overall_ok}"
        )
        return 0 if overall_ok else 1

    except ContractError as exc:
        print(f"[CONTRACT_ERROR] {exc}", file=sys.stderr)
        return 2
    finally:
        for td in tmp_dirs:
            shutil.rmtree(td, ignore_errors=True)


if __name__ == "__main__":
    sys.exit(main())
