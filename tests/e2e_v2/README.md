# Three Continents V2 Opaque-Box E2E Test Suite (`tests/e2e_v2/`)

Independent, requirement-driven opaque-box E2E verification suite for the Three Continents V2 redesign (`F1–F13`) using Python 3.13 (`py -3`).

## Directory Layout
- `run_e2e_v2.py` — Unified CLI runner (`--tier 1|2|3|4|5|all`, `--self-test`, `--live`, `--run-legacy-selftest`, `--report-json`, `--report-md`, `-v`).
- `conftest_v2.py` — Preservation SHA-256 baseline manifest, bytecode-safe read-only loader for `tests/e2e/`, and `TargetContext`.
- `fixtures_v2.py` — Ephemeral `%TEMP%` synthetic sandbox builder (`1800x1280` terrain/hydrology/biome/PNG/HTML/JSON/docs/`.mca`/QA) and protocol-772 mock socket server.
- `validators/` — Modular opaque-box validators:
  - `doc_contract_v2.py` (`F1, F2, F3, F13`)
  - `terrain_hydro_v2.py` (`F4–F9`)
  - `atlas_coord_v2.py` (`F10`)
  - `world_mca_v2.py` (`F11`)
  - `server_qa_v2.py` (`F12, F13`)
- `test_tier1_features.py` — 69 isolated happy-path tests (`6` each for `F1, F2, F3, F13`; `5` each for `F4..F12`).
- `test_tier2_boundaries.py` — 69 boundary & negative-mutation rejection tests (`6` each for `F1, F2, F3, F13`; `5` each for `F4..F12`).
- `test_tier3_pairwise.py` — 23 cross-feature pairwise combination tests (`T3-01`..`T3-23`).
- `test_tier4_scenarios.py` — 7 real-world end-to-end workload scenarios (`T4-S1`..`T4-S7`).
- `test_tier5_adversarial.py` — 14 adversarial coverage hardening & negative-mutation tests (`T5-01`..`T5-14`).
- `test_self_harness.py` — Self-test contract harness verifying positive sandbox and `Neg-*` mutation diagnostics.

## Usage (Always use `py -3`)
```powershell
# Self-test mode (ephemeral %TEMP% synthetic pass/fail verification)
py -3 tests/e2e_v2/run_e2e_v2.py --self-test --tier all -v

# Individual tiers in self-test mode
py -3 tests/e2e_v2/run_e2e_v2.py --self-test --tier 1
py -3 tests/e2e_v2/run_e2e_v2.py --self-test --tier 2
py -3 tests/e2e_v2/run_e2e_v2.py --self-test --tier 3
py -3 tests/e2e_v2/run_e2e_v2.py --self-test --tier 4
py -3 tests/e2e_v2/run_e2e_v2.py --self-test --tier 5

# Target verification mode (real workspace + server artifacts)
py -3 tests/e2e_v2/run_e2e_v2.py --tier all -v
py -3 tests/e2e_v2/run_e2e_v2.py --tier all --live --run-legacy-selftest --report-json report.json --report-md report.md
```

## Preservation & Non-Conflict Guarantees
- Read-only against `tests/e2e/` (`sys.dont_write_bytecode = True`), 1st-pass `maps/*` (19 files), `work/.rpg-9-qa/`, `three-continents-outline-dev/`, `three-continents-test/`, and port `25566`.
- Live checks only target isolated v2 ports `127.0.0.1:25568` / `25650` when `--live` is specified.
- `--self-test` creates temporary artifacts strictly in `%TEMP%` via `tempfile.TemporaryDirectory` and cleans them up automatically.
