# E2E V1 Combat Validation Suite (`tests/e2e_v1_combat`)

Opaque-box, 4-tier requirement-driven E2E test suite for:
- **R1**: V1 Combat Validation Edition (`RPG 총괄-16`)
- **R2**: Dark-Fantasy Combat UI/HUD, 3D Telegraphs & Objective Visual Rubric Verification
- **R3**: V1 Solo Test Tools (`RPG 총괄-19` V1-1..V1-4) & W1 Training Ground (`RPG 총괄-18` W1)
- **R4**: Archived Asset & Port Preservation + `개발자-소통.md` Recording

## Usage

```powershell
# Self-test mode (partial during E2E-1, with synthetic visual rubric smoke check)
powershell -ExecutionPolicy Bypass -File tests\e2e_v1_combat\run_e2e_v1_combat.ps1 --self-test --allow-partial --rubric-smoke -v

# Strict completeness gate (exits 2 until E2E-2..4 register all 41 features' quotas)
py -3 -B tests\e2e_v1_combat\run_e2e_v1_combat.py --self-test

# Live mode against V1 server (127.0.0.1:25567) — never fakes PASS on undeployed features
py -3 -B tests\e2e_v1_combat\run_e2e_v1_combat.py --live --allow-partial -v

# Forbidden port guard (25566, 25568, 25650 -> immediate exit 2)
py -3 -B tests\e2e_v1_combat\run_e2e_v1_combat.py --live --port 25566
```

## Requirements
- Python `>= 3.10` (`py -3 -B`) with `Pillow` (`PIL`) and `numpy`
- JDK 21 (auto-resolved by `run_e2e_v1_combat.ps1`)
- Runs with `-B` / `PYTHONDONTWRITEBYTECODE=1` and `sys.dont_write_bytecode = True` to keep `tests/e2e/` and `tests/e2e_v1_combat/` clean (external scripts importing `tests/e2e_v1_combat/core/` must also pass `py -3 -B` or set `PYTHONDONTWRITEBYTECODE=1`).
