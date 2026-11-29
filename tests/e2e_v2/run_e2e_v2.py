# -*- coding: utf-8 -*-
"""
Unified CLI runner for Three Continents V2 Opaque-Box E2E Suite (Tiers 1-5 + --self-test).
Always run using `py -3` (Python 3.13.2).
"""

import argparse
import datetime
import json
import sys
import tempfile
import time
import unittest
from pathlib import Path

# Keep tests/e2e/__pycache__ and local __pycache__ clean during read-only imports
sys.dont_write_bytecode = True

SUITE_DIR = Path(__file__).resolve().parent
if str(SUITE_DIR) not in sys.path:
    sys.path.insert(0, str(SUITE_DIR))

from conftest_v2 import DEFAULT_PROJECT_ROOT, DEFAULT_SERVER_ROOT, TargetContext, set_target_context
from fixtures_v2 import create_positive_v2_sandbox


class _StructuredResult(unittest.TextTestResult):
    def __init__(self, stream, descriptions, verbosity):
        super().__init__(stream, descriptions, verbosity)
        self.records = []

    def _record(self, test, status, detail=""):
        self.records.append({
            "id": test.id(),
            "status": status,
            "detail": detail,
        })

    def addSuccess(self, test):
        super().addSuccess(test)
        self._record(test, "PASS")

    def addFailure(self, test, err):
        super().addFailure(test, err)
        self._record(test, "FAIL", self._exc_info_to_string(err, test))

    def addError(self, test, err):
        super().addError(test, err)
        self._record(test, "ERROR", self._exc_info_to_string(err, test))

    def addSkip(self, test, reason):
        super().addSkip(test, reason)
        self._record(test, "SKIP", reason)


def _write_reports(summary: dict, report_json: str, report_md: str) -> None:
    if report_json:
        p = Path(report_json)
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    if report_md:
        p = Path(report_md)
        p.parent.mkdir(parents=True, exist_ok=True)
        lines = [
            f"# E2E V2 Report ({summary['mode']})",
            "",
            f"- Timestamp (UTC): `{summary['timestamp_utc']}`",
            f"- Tier selection: `{summary['tier']}`",
            f"- Tests run: **{summary['total_run']}**",
            f"- Passed: **{summary['passed']}** | Failed: **{summary['failures']}** | Errors: **{summary['errors']}** | Skipped: **{summary['skipped']}**",
            f"- Elapsed: `{summary['elapsed_seconds']:.2f}s`",
            f"- Overall: **{'PASS' if summary['ok'] else 'FAIL'}**",
            "",
        ]
        bad = [r for r in summary["tests"] if r["status"] in ("FAIL", "ERROR")]
        if bad:
            lines.append("## Failures / Errors")
            for r in bad:
                lines.append(f"- `{r['id']}` ({r['status']}): {r['detail'].splitlines()[-1] if r['detail'] else ''}")
        p.write_text("\n".join(lines) + "\n", encoding="utf-8")


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description="Three Continents V2 E2E Test Suite Runner (Tiers 1-5)")
    parser.add_argument("--tier", choices=["1", "2", "3", "4", "5", "all"], default="all")
    parser.add_argument("--self-test", action="store_true", help="Run against ephemeral %%TEMP%% synthetic fixtures")
    parser.add_argument("--live", action="store_true", help="Run live TCP status check against 127.0.0.1:25568")
    parser.add_argument("--run-legacy-selftest", action="store_true", help="Also run legacy tests/e2e --self-test")
    parser.add_argument("--project-root", default=str(DEFAULT_PROJECT_ROOT))
    parser.add_argument("--server-root", default=str(DEFAULT_SERVER_ROOT))
    parser.add_argument("--report-json", default="")
    parser.add_argument("--report-md", default="")
    parser.add_argument("-v", "--verbose", action="store_true")
    args = parser.parse_args(argv)

    t0 = time.time()
    tmp_dir_obj = None
    try:
        if args.self_test:
            tmp_dir_obj = tempfile.TemporaryDirectory(prefix="e2e_v2_selftest_")
            ctx, _, _ = create_positive_v2_sandbox(
                Path(tmp_dir_obj.name), legacy_root=Path(args.project_root)
            )
            ctx.live = args.live
            ctx.run_legacy_selftest = args.run_legacy_selftest
        else:
            ctx = TargetContext(
                project_root=Path(args.project_root),
                server_root=Path(args.server_root),
                is_self_test=False,
                live=args.live,
                run_legacy_selftest=args.run_legacy_selftest,
                legacy_root=Path(args.project_root),
            )
        set_target_context(ctx)

        module_names = []
        if args.tier in ("1", "all"):
            module_names.append("test_tier1_features")
        if args.tier in ("2", "all"):
            module_names.append("test_tier2_boundaries")
        if args.tier in ("3", "all"):
            module_names.append("test_tier3_pairwise")
        if args.tier in ("4", "all"):
            module_names.append("test_tier4_scenarios")
        if args.tier in ("5", "all"):
            module_names.append("test_tier5_adversarial")
        if args.self_test and args.tier == "all":
            module_names.append("test_self_harness")

        loader = unittest.defaultTestLoader
        suite = unittest.TestSuite()
        for mod_name in module_names:
            mod = __import__(mod_name)
            suite.addTests(loader.loadTestsFromModule(mod))

        verbosity = 2 if args.verbose else 1
        runner = unittest.TextTestRunner(verbosity=verbosity, resultclass=_StructuredResult)
        res = runner.run(suite)

        elapsed = time.time() - t0
        ok = res.wasSuccessful()
        passed_cnt = res.testsRun - len(res.failures) - len(res.errors) - len(res.skipped)
        summary = {
            "mode": "self-test" if args.self_test else "target",
            "tier": args.tier,
            "timestamp_utc": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
            "total_run": res.testsRun,
            "passed": passed_cnt,
            "failures": len(res.failures),
            "errors": len(res.errors),
            "skipped": len(res.skipped),
            "elapsed_seconds": elapsed,
            "ok": ok,
            "tests": getattr(res, "records", []),
        }
        _write_reports(summary, args.report_json, args.report_md)
        print(
            f"[e2e_v2] mode={summary['mode']} tier={args.tier} run={res.testsRun} "
            f"passed={passed_cnt} failed={len(res.failures)} errors={len(res.errors)} "
            f"elapsed={elapsed:.2f}s status={'PASS' if ok else 'FAIL'}"
        )
        return 0 if ok else 1
    finally:
        if tmp_dir_obj is not None:
            tmp_dir_obj.cleanup()


if __name__ == "__main__":
    sys.exit(main())
