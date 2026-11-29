# IsekaiRpg Opaque-Box E2E Suite (`tests/e2e/`)

Opaque-box, requirement-driven verification suite for **이세계 멀티플레이 오픈월드 RPG** (Minecraft Paper 1.21.8 / Java 21) covering all **12 features (F1–F12)** across **150 cases (Tiers 1–4)**.

## Structure

- `run_e2e.ps1` — PowerShell entry point resolving `py -3` (64-bit Python 3.13+, `python >= 3.7` fallback) and JDK 21 (`JAVA_HOME`, `PATH`, or Minecraft Launcher `java-runtime-delta`), forwarding all CLI arguments and exit code to `run_e2e.py`.
- `run_e2e.py` — Pure-stdlib Python (3.7–3.13) orchestrator executing the 150-case Tiers 1–4 matrix and 30 `--self-test` negative/regression checks (`Neg-1A..Neg-5G`). Creates temp directories in system temp (`tempfile.mkdtemp(prefix="isekai_e2e_")`) outside OneDrive.
- `mca_reader.py` — Pure-stdlib (`zlib`/`gzip`/`struct`) NBT & multi-region `.mca` (`MultiRegionReader` + `RegionReader`) chunk/palette codec, 3D walkable BFS (`|dy| <= 1`, 2-block headroom, `dy=-1` ceiling overhang check, aquatic block exclusion, interior door-entry + interior cluster verification), surface-only top-down `validate_inland_no_sea`, ridge-only tree scan up to `Y=256`, `level_name`-aware backups, and multi-profile hamlet validators (`trial_r00`, `inland_3816`, `world_flat_dev`).
- `doc_validators.py` — Validators for `개발자-소통.md` (dynamic fixed role extraction + `"사용자"`/`"사용자 수정 요청"`, fence-aware parsing past `### 항목 작성 양식`, latest verification/log `완료` non-contradiction preserving Rule 5 history) and `docs/RPG-세부-설계.md` (9+1 dedicated section/subsection heading checks excluding `## 목차`, zero cross-section fallback, Korean-safe placeholder detection).
- `java/E2EContractHarness.java` — Opaque-box Java 21 test harness writing JSON to `--out <file>` (isolated from plugin `stdout` logs), compiled against `plugin/build/libs/IsekaiRpg-0.1.0.jar` + `C:\마인크래프트 로컬\libraries\...` binding only to public `PROJECT.md § Interface Contracts`, `docs/RPG-세부-설계.md`, and canonical standalone SPIs.
- `fixtures/self_test_builder.py` — Synthetic `.mca`, `level.dat`, `scoreboard.dat`, docs, Paper logs, Paper API stub JAR, and mock Java contract JAR generator (positive + 30 negative/regression fixtures) for `--self-test`.

## Usage

```powershell
# 1. Deterministic self-test (150 positive cases + 30 negative-detector/regression checks)
powershell -ExecutionPolicy Bypass -File tests\e2e\run_e2e.ps1 --self-test

# 2. First-pass baseline verification (anchored to 'world' / trial_r00, exterior door walk)
powershell -ExecutionPolicy Bypass -File tests\e2e\run_e2e.ps1 --mode first-pass

# 3. Auto-detect live artifacts against active server.properties level-name (skips unbuilt milestones)
powershell -ExecutionPolicy Bypass -File tests\e2e\run_e2e.ps1 --mode auto

# 4. Full M5 release gate (strict: exit 0 iff all 150 Tier 1–4 cases PASS with 0 skips)
powershell -ExecutionPolicy Bypass -File tests\e2e\run_e2e.ps1 --mode full --json-out tests\e2e\last_report.json

# Optional overrides: --tier 1|2|3|4|all, --world-name <name>, --hamlet-profile <id>, --tmp-dir <dir>
```

## Public Java Contract Expectations (M2 / M3)

Aligned strictly to `PROJECT.md § Interface Contracts`, `docs/RPG-세부-설계.md` §1–§10, and `TEST_INFRA.md`. `E2EContractHarness.java` never accesses private fields/methods (`setAccessible` is never used). It expects:

1. `plugin/build/libs/IsekaiRpg-0.1.0.jar` and `C:\마인크래프트 로컬\plugins\IsekaiRpg-0.1.0.jar` (matching SHA-256) with `plugin.yml` (`name: IsekaiRpg`, `version: 0.1.0`, `main: com.isekai.rpg.IsekaiRpgPlugin`, `api-version: "1.21"`, non-admin command `status` with alias `상태창`).
2. `PROJECT.md § Interface Contracts` & `docs/RPG-세부-설계.md`:
   - `com.isekai.rpg.defense`: `HitLocation` (`HEAD=1.50`, `TORSO=1.00`, `LIMBS=0.75` at `0.78 / 0.42`), `ArmorGrade` (`NONE_SHIRT=1.00`, `LIGHT=1.35`, `MEDIUM=1.80`, `HEAVY=2.40`), `DefenseHitRequest`, `DefenseHitResult`, `UnifiedDefenseService` (2-arg & 3-arg `applyHit` parity)
   - `com.isekai.rpg.entity`: `DoomCounterSnapshot` (`threshold = 10000L` default), `EntityIntelligenceService`
   - `com.isekai.rpg.content`: `TranslationChannel` (`VOICE_PLAYER_CHAT`, `VOICE_NPC_DIALOGUE`, `TEXT_SIGN`, `TEXT_BOOK_LETTER`, `TEXT_ANCIENT_DEVICE`), `TranslationService`
   - `com.isekai.rpg.core`: `CombatIntegrationHook`, `RpgModuleHook`, and standalone factory `IsekaiRpgRuntime.create(Path dataDir)` implementing `RpgModuleHook` and exposing `defenseService()`, `entityIntelligenceService()` / `intelligenceService()`, `translationService()`, `registerCombatHook(CombatIntegrationHook)`, `hasCombatHook()`, `profileService()`, `prologueService()`, `classService()`, `questService()`, `combatService()`, `endgameService()`.
