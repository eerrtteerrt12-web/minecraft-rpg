# -*- coding: utf-8 -*-
"""
Synthetic positive & negative fixture generator for `run_e2e.py --self-test` (Python 3.7–3.13).
Never touches real workspace files; operates exclusively inside caller-supplied temp directory.
"""

import json
import shutil
import subprocess
from pathlib import Path

import mca_reader


VALID_COMM_DOC = """# 마인크래프트 RPG 개발자 소통

## 개발 기본 규칙

1. **파일 위치**
   실행 서버와 월드는 `C:\\마인크래프트 로컬`에 둡니다.

## 담당 영역

- `RPG 총괄` 담당은 전체 아웃라인을 맡습니다.
- `전투·몬스터·보스 팀장`은 전투, 몬스터, 보스를 맡습니다.
- `월드·건축 팀장`은 지형, 구역 배치, 건축 설계를 맡습니다.
- `RPG 시스템·콘텐츠 팀장`은 시스템과 콘텐츠를 맡습니다.

## 임명 기록

- 2026-11-26 | 사용자가 `월드·건축 팀장`으로 임명했습니다.
- 2026-11-26 | 사용자가 `전투·몬스터·보스 팀장`으로 임명했습니다.
- 2026-11-26 | 사용자가 `RPG 시스템·콘텐츠 팀장`으로 임명했습니다.
- 2026-11-26 | 사용자가 `RPG 시스템·콘텐츠 직원`으로 임명했습니다.
- 2026-11-26 | 사용자가 `전투·몬스터·보스 직원`으로 임명했습니다.
- 2026-11-26 | 사용자가 `월드·건축 직원`으로 임명했습니다.
- 2026-11-26 | 사용자가 `RPG 총괄 직원`으로 임명했습니다.

## 버그와 작업 요청

### [RPG 총괄-1] [요청] 2번 왕국 시작 촌락 구현
- 완료 | RPG 총괄 → 월드·건축 팀장
- `work/hamlet-layout.html` 기준으로 약 160×128블록에 농가와 밭을 배치합니다.
- 작업 범위 | `world` 오버월드 X 352~511, Z 32~159.
- 2026-11-26 | 월드·건축 팀장 | 월드 소환점 (363, 69, 116), 농가 중심 (375, 67, 88)과 (409, 69, 69), 능선 최고점 (422, 114, 38).
- 2026-11-26 | 사용자 | 2번 왕국 내륙 평지에 농가 6채와 밭을 완성해 주세요.
- 2026-11-26 | 사용자 수정 요청 | 나무는 뒷산에만 두고 평지 바다는 제외합니다.
- 검증 | 서버 블록 검사 659개 모두 통과. 소환점부터 두 농가의 문까지 이어지는 도보 경로 검증 완료.
- 2026-11-26 | RPG 총괄 직원 | 1차 도보 검증 및 2차 확장 블록 검증 완료.

### [RPG 총괄-2] [요청] Paper 1.21.8 RPG 코어 플러그인 구현
- 완료 | RPG 총괄 → RPG 시스템·콘텐츠 직원
- 수정 범위 | `plugin/src/main/java/com/isekai/rpg/`
- 2026-11-26 | RPG 시스템·콘텐츠 직원 | 상태창, 6대 스탯, 통합 방어도, 통역, 프롤로그, 직업, 첫 퀘스트 구현.
- 확인 결과 | `plugin/build/libs/IsekaiRpg-0.1.0.jar` 빌드 및 단위 테스트 통과.

### [RPG 총괄-3] [요청] 전투·부위 판정·지성체 집계 모듈 구현
- 완료 | RPG 총괄 → 전투·몬스터·보스 직원
- 수정 범위 | `plugin/src/main/java/com/isekai/rpg/combat/`, `entity/`
- 2026-11-26 | 전투·몬스터·보스 직원 | 부위별 타격 판정, 지성체 사망 집계, 최종전 훅 구현.
- 확인 결과 | 비지성체 슬라임 제외 및 임계값 발동 검증 완료.

### [RPG 총괄-4] [요청] 2번 왕국 시작 촌락 2차 확장 및 서버 통합 검증
- 완료 | RPG 총괄 → 월드·건축 직원
- 수정 범위 | `world` X 352~511, Z 32~159 및 `plugins/IsekaiRpg-0.1.0.jar`
- 2026-11-26 | 월드·건축 직원 | 농가 6채·밭·소품·안내판 시공, 내륙 평지 및 뒷산 숲 배치 완료.
- 확인 결과 | Paper 1.21.8 기동·종료 로그 이상 없음 및 3차원 백업 확인 완료.

### 항목 작성 양식

ID는 `작성자-번호` 형식으로 작성자마다 중복 없이 부여합니다.

```markdown
### [ID] [유형] 제목
- 상태 | 작성자 → 담당자
- 수정 범위 | 경로
- 2026-11-26 | 작성자 | 결과
```
"""

VALID_DESIGN_DOC = """# 이세계 RPG 세부 설계서

## 목차

1. 대륙·왕국·인물 명칭 및 세력 상세 (후속 설계 ①)
2. 2번 왕국 시작 촌락 첫 퀘스트 및 프롤로그 흐름 (후속 설계 ②)
3. 6대 스탯, 인간 조건, 직업·전직 수치 및 내실 시스템 (후속 설계 ③ + 내실)
4. 통합 방어도 계산·회복식 (후속 설계 ④)
5. 지성체 분류 및 지성체 사망 임계값 규격 (후속 설계 ⑤)
6. 부식 진행 규칙, 최종전, 잔류/귀환 및 엔딩 폐쇄 규칙 (후속 설계 ⑥)
7. 소환 때 설명이 없었던 이유 (후속 설계 ⑦)
8. 차원 장벽 약화의 원인 (후속 설계 ⑧)
9. 음성 전용 통역 vs 간판·편지·장치 원문 보존 규칙 (후속 설계 ⑨)

## 1. 대륙·왕국·인물 명칭 및 세력 상세 (후속 설계 ①)
- 세계 **에르데아**: 중앙대륙 **솔라리스**, 두 번째 대륙 **카엘룸**, 세 번째 대륙 **애쉬벨**.
- **발렌티아 왕국(2번 왕국)**(`valentia_crown`), `orden_theocracy`, `varka_league`, `drakengard_march`, `skalkin_tribes`, `elemental_conclave`, `pioneer_guild`.
- 세력 평판 범위는 `-1000` ~ `+1000`이며, 우호(`FRIENDLY`, `+50..+299`) `0.90`, 경계(`WARY`, `-299..-50`) `1.25` 상점 배율을 적용한다.

## 2. 2번 왕국 시작 촌락 첫 퀘스트 및 프롤로그 흐름 (후속 설계 ②)
- 시작 촌락 솔레이유 촌의 첫 퀘스트 `Q001_SOLEIL_WELCOME`: 하론(`TALK_HARON`) → 미레유(`CHECK_MIREILLE`) → 가렌(`PATROL_SLIME` 슬라임 3체 처치).
- 목표 미달 시 완료 불가. 최종 보상으로 `120 XP`, `valentia_crown +25`를 얻는다.

## 3. 6대 스탯, 인간 조건, 직업·전직 수치 및 내실 시스템 (후속 설계 ③ + 내실)
- Lv.1 기본 스탯 `STR/AGI/MANA/VIT/DEX/DEF = 10`. `humanMaxHp = 20.0 + min(20.0, (VIT - 10) * 0.4)` (상한 `40.0`).
- 기본 직업(`Lv.1+`): `SWORDSMAN`, `SCOUT`, `APPRENTICE_MAGE`, `VANGUARD`, `ARTISAN`.
- 2차 전직(`Lv.15+`): `KNIGHT`, `ARCHMAGE` 등; 3차 전직(`Lv.30+`): `BASTION_KNIGHT`, `GRAND_SAGE` 등.
- 히든 직업: `RELIC_SCHOLAR`(`INSIGHT`), `SPIRIT_BOUND`(`RESONANCE`), `SSS_ARCHMAGE`(`AETHER_AUTHORITY`).

### 3.4 내실 시스템 4대 축
- 도감(`Codex`: `10/25/50/100`종, 스탯 보상), 수집(`Collection`: 세트 보상), 제작 숙련도(`CraftingMastery`: `0/100/300/700/1500` 효율 보너스), 업적(`Achievements`: `이세계의 첫 걸음` 등 보상).

## 4. 통합 방어도(`UnifiedDefenseService`) 정확한 계산·회복식 (후속 설계 ④)
- 캐릭터당 단일 통합 방어도 풀: `maxDefense = max(20.0, 50.0 + (DEF - 10) * 10.0 + classDefenseBonus)`.
- 타격 부위 계수: `HEAD = 1.50` (`>=0.78`), `TORSO = 1.00` (`0.42..0.78`), `LIMBS = 0.75` (`<0.42`).
- 갑옷 증폭률: `NONE_SHIRT = 1.00`, `LIGHT = 1.35`, `MEDIUM = 1.80`, `HEAVY = 2.40`.
- 차감량 `drainNeeded = (rawDamage * W_loc) / A_eff`. 잔여 방어도 `0` 도달 시 초과분은 인간 HP에 직접 피해.
- 비전투 자연 회복: `regenPerSec = maxDefense * (0.02 + VIT * 0.0005) * M_food * M_fatigue`, `maxDefense` 상한 고정.

## 5. 지성체 분류, 사망 집계 임계값 및 2대륙 장치 숫자 규격 (후속 설계 ⑤)
- 비지성체(`SLIME`, `MAGMA_CUBE`, `ZOMBIE`, `COW`, `ANGEL_OF_DOOM`, `SCIENTIST_BOSS` 등)는 집계 제외(`isSentient == false`).
- 지성체(`PLAYER`, `VILLAGER`, `PILLAGER`, `LIZARDMAN`, `SPIRIT`, `ORC` 등) 사망 시 전역 카운터 `+1`.
- 기본 임계값 `threshold = 10000L` 도달 시 예고 없이 멸망의 천사 7체 강림 및 부식 발동.

## 6. 부식 진행 규칙, 최종전, 잔류/귀환 및 엔딩 폐쇄 규칙 (후속 설계 ⑥)
- 임계값 도달 시 세계 부식 단계 `1` 시작. 멸망의 천사 7체 격파 후 잔해 7종과 촉매를 제단에 바쳐 과학자 강제 소환.
- 과학자 격파 시 차원 루프 정지(`loopStopped = true`), 기존 부식 피해는 세계에 잔존하며 엔딩 이후 신규 합류 잠금.
- `SSS_ARCHMAGE` 경로로 현실 귀환(`RETURN`) 또는 대륙 잔류(`STAY`) 선택.

## 7. 소환 때 설명이 없었던 이유 (후속 설계 ⑦)
- 패배한 과학자 세라 아크라이트는 감시 경보를 피하기 위해 최소 압축 술식으로 플레이어를 소환하며 루프 설명 패킷을 생략했다.

## 8. 차원 장벽 약화의 원인 (후속 설계 ⑧)
- 제3대륙 강제 편입과 문명 초기화의 누적 균열, 승리한 과학자 제로스의 관측 중단, 고대 기계핵 공명으로 차원 장벽이 약화되었다.

## 9. 음성 전용 통역 vs 간판·편지·장치 원문 보존 규칙 (후속 설계 ⑨)
- `TranslationChannel`: `VOICE_PLAYER_CHAT`·`VOICE_NPC_DIALOGUE`는 음성 통역 출력, `TEXT_SIGN`(간판)·`TEXT_BOOK_LETTER`(편지/책)·`TEXT_ANCIENT_DEVICE`(고대 장치)는 원문을 그대로 보존한다.
"""

MOCK_PLUGIN_YML = """name: IsekaiRpg
version: 0.1.0
main: com.isekai.rpg.IsekaiRpgPlugin
api-version: "1.21"
commands:
  status:
    description: Show RPG status window
    aliases:
      - 상태창
"""

MOCK_PAPER_STUBS = {
    "org/bukkit/entity/Player.java": """package org.bukkit.entity;
public interface Player {}
""",
    "org/bukkit/event/entity/EntityDamageEvent.java": """package org.bukkit.event.entity;
public class EntityDamageEvent {}
""",
}

MOCK_FILES = {
    "com/isekai/rpg/defense/HitLocation.java": """package com.isekai.rpg.defense;
public enum HitLocation { HEAD, TORSO, LIMBS }
""",
    "com/isekai/rpg/defense/ArmorGrade.java": """package com.isekai.rpg.defense;
public enum ArmorGrade { NONE_SHIRT, LIGHT, MEDIUM, HEAVY }
""",
    "com/isekai/rpg/defense/DefenseHitRequest.java": """package com.isekai.rpg.defense;
import java.util.UUID;
public record DefenseHitRequest(UUID playerId, double rawDamage, HitLocation location, String sourceTag) {}
""",
    "com/isekai/rpg/defense/DefenseHitResult.java": """package com.isekai.rpg.defense;
public record DefenseHitResult(double absorbedByDefense, double overflowHpDamage, double remainingDefense, double maxDefense, boolean defenseExhausted) {}
""",
    "com/isekai/rpg/defense/UnifiedDefenseService.java": """package com.isekai.rpg.defense;
import java.util.UUID;
public interface UnifiedDefenseService {
    DefenseHitResult applyHit(DefenseHitRequest request, ArmorGrade armorGrade);
    DefenseHitResult applyHit(DefenseHitRequest request, ArmorGrade armorGrade, double bonusMultiplier);
    double getDefense(UUID playerId);
    double getMaxDefense(UUID playerId);
    void restoreDefense(UUID playerId, double amount);
}
""",
    "com/isekai/rpg/entity/DoomCounterSnapshot.java": """package com.isekai.rpg.entity;
public record DoomCounterSnapshot(long sentientDeaths, long threshold, boolean apocalypseTriggered, boolean loopStopped) {}
""",
    "com/isekai/rpg/entity/EntityIntelligenceService.java": """package com.isekai.rpg.entity;
public interface EntityIntelligenceService {
    boolean isSentient(String entityKey);
    long recordEntityDeath(String entityKey);
    DoomCounterSnapshot getCounterSnapshot();
}
""",
    "com/isekai/rpg/content/TranslationChannel.java": """package com.isekai.rpg.content;
public enum TranslationChannel {
    VOICE_PLAYER_CHAT, VOICE_NPC_DIALOGUE, TEXT_SIGN, TEXT_BOOK_LETTER, TEXT_ANCIENT_DEVICE
}
""",
    "com/isekai/rpg/content/TranslationService.java": """package com.isekai.rpg.content;
public interface TranslationService {
    String renderForPlayer(TranslationChannel channel, String rawText, String sourceLang, String targetLang);
}
""",
    "com/isekai/rpg/core/CombatIntegrationHook.java": """package com.isekai.rpg.core;
import com.isekai.rpg.defense.HitLocation;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
public interface CombatIntegrationHook {
    HitLocation resolveHitLocation(EntityDamageEvent event, Player victim);
    double applyCombatWeightAndKnockback(EntityDamageEvent event, Player victim, HitLocation location);
}
""",
    "com/isekai/rpg/core/RpgModuleHook.java": """package com.isekai.rpg.core;
import com.isekai.rpg.defense.UnifiedDefenseService;
import com.isekai.rpg.entity.EntityIntelligenceService;
public interface RpgModuleHook {
    void registerCombatHook(CombatIntegrationHook hook);
    UnifiedDefenseService defenseService();
    EntityIntelligenceService intelligenceService();
}
""",
    "com/isekai/rpg/core/IsekaiRpgRuntime.java": """package com.isekai.rpg.core;

import com.isekai.rpg.content.TranslationChannel;
import com.isekai.rpg.content.TranslationService;
import com.isekai.rpg.defense.*;
import com.isekai.rpg.entity.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class IsekaiRpgRuntime implements RpgModuleHook {
    private static final String FAULT_MODE = System.getProperty("isekai.selftest.fault", "NONE");
    private final Path dataDir;
    private final Map<UUID, PlayerState> profiles = new HashMap<>();
    private final UnifiedDefenseService defenseService;
    private final EntityIntelligenceService entityService;
    private final TranslationService translationService;
    private final PlayerProfileService profileService;
    private final PrologueService prologueService;
    private final ClassProgressionService classService;
    private final QuestReputationService questService;
    private final CombatResolverService combatService;
    private final EndgameService endgameService;
    private CombatIntegrationHook combatHook;

    private long sentientDeaths = 0;
    private final long doomThreshold = 10000L;
    private boolean apocalypseTriggered = false;
    private boolean loopStopped = false;
    private double corrosionLevel = 0.0;
    private int remainingAngels = 0;
    private boolean scientistSummoned = false;

    private static final class PlayerState {
        boolean prologueCompleted = false;
        boolean prologueJoined = false;
        int level = 1;
        int availablePoints = 0;
        double str = 10, agi = 10, mana = 10, vit = 10, dex = 10, def = 10;
        double classDefenseBonus = 0.0;
        double defense = 50.0;
        double hunger = 20.0;
        double hp = 20.0;
        String currentClass = "SWORDSMAN";
        final Map<String, Double> extraStats = new LinkedHashMap<>();
        final Set<String> codex = new LinkedHashSet<>();
        int masteryXp = 0;
        String firstQuestState = "NOT_STARTED";
        final Map<String, Integer> reps = new HashMap<>();
        String endingBranch = null;
        final Map<HitLocation, Double> faultyPerLimbPools = new EnumMap<>(HitLocation.class);
        PlayerState() {
            for (HitLocation l : HitLocation.values()) faultyPerLimbPools.put(l, 50.0);
        }
        double maxDefense() { return Math.max(20.0, 50.0 + (def - 10.0) * 10.0 + classDefenseBonus); }
        double maxHp() { return 20.0 + Math.min(20.0, Math.max(0.0, vit - 10.0) * 0.4); }
    }

    private static double round2(double x) {
        return Math.round(x * 100.0) / 100.0;
    }

    private static double clampZero(double x) {
        return (x <= 0.001) ? 0.0 : x;
    }

    private IsekaiRpgRuntime(Path dataDir) {
        this.dataDir = dataDir;
        if ("NEG_5G_STDOUT_NOISE".equals(FAULT_MODE)) {
            System.out.println("[IsekaiRpg] Bootstrapping runtime at " + dataDir);
            System.out.println("Not JSON noise line 2");
        }
        loadState();

        this.defenseService = new UnifiedDefenseService() {
            @Override
            public DefenseHitResult applyHit(DefenseHitRequest req, ArmorGrade grade) {
                return applyHit(req, grade, 1.0);
            }
            @Override
            public DefenseHitResult applyHit(DefenseHitRequest req, ArmorGrade grade, double bonusMultiplier) {
                if (req.rawDamage() < 0) throw new IllegalArgumentException("Negative rawDamage");
                PlayerState ps = getOrCreate(req.playerId());
                double current = Math.max(0.0, ps.defense);
                double maxD = Math.max(0.0, ps.maxDefense());
                if (req.rawDamage() <= 0.0) {
                    double rem = clampZero(round2(current));
                    return new DefenseHitResult(0.0, 0.0, rem, maxD, rem == 0.0);
                }
                double locW = switch (req.location()) {
                    case HEAD -> 1.50;
                    case TORSO -> 1.00;
                    case LIMBS -> 0.75;
                };
                double armorAmp = switch (grade) {
                    case HEAVY -> 2.40;
                    case MEDIUM -> 1.80;
                    case LIGHT -> 1.35;
                    case NONE_SHIRT -> 1.00;
                };
                double effAmp = armorAmp * Math.max(1.0, bonusMultiplier);
                double drain = (req.rawDamage() * locW) / effAmp;
                if ("NEG_5A_PER_LIMB".equals(FAULT_MODE)) {
                    double pool = ps.faultyPerLimbPools.get(req.location());
                    double next = Math.max(0.0, pool - drain);
                    ps.faultyPerLimbPools.put(req.location(), next);
                    return new DefenseHitResult(round2(req.rawDamage()), 0.0, next, maxD, next <= 0.0);
                }
                if (current >= drain) {
                    double absorbed = round2(req.rawDamage());
                    double next = clampZero(round2(current - drain));
                    ps.defense = next;
                    return new DefenseHitResult(absorbed, 0.0, next, maxD, next == 0.0);
                } else {
                    double absorbedRaw = Math.min(req.rawDamage(), current * (effAmp / locW));
                    double absorbed = round2(absorbedRaw);
                    double overflow = "NEG_5D_NO_OVERFLOW".equals(FAULT_MODE)
                        ? 0.0
                        : round2(Math.max(0.0, round2(req.rawDamage()) - absorbed));
                    ps.defense = 0.0;
                    return new DefenseHitResult(absorbed, overflow, 0.0, maxD, true);
                }
            }
            @Override public double getDefense(UUID id) { return getOrCreate(id).defense; }
            @Override public double getMaxDefense(UUID id) { return getOrCreate(id).maxDefense(); }
            @Override public void restoreDefense(UUID id, double amount) {
                if (amount < 0) throw new IllegalArgumentException("Negative restore");
                PlayerState ps = getOrCreate(id);
                ps.defense = Math.min(ps.maxDefense(), Math.max(0.0, ps.defense + amount));
            }
        };

        this.entityService = new EntityIntelligenceService() {
            private final Set<String> NON_SENTIENT = Set.of(
                "SLIME", "KING_SLIME", "MAGMA_CUBE", "SILVERFISH", "ENDERMITE", "PHANTOM",
                "SPIDER", "CAVE_SPIDER", "CREEPER", "ZOMBIE", "HUSK", "DROWNED",
                "SKELETON", "STRAY", "BOGGED", "WITHER_SKELETON", "BLAZE", "GHAST",
                "GUARDIAN", "ELDER_GUARDIAN", "SHULKER", "WARDEN", "IRON_GOLEM", "SNOW_GOLEM",
                "COW", "PIG", "SHEEP", "CHICKEN", "HORSE", "WOLF", "WILD_BOAR",
                "ANGEL_OF_DOOM", "SCIENTIST_BOSS"
            );
            private final Set<String> SENTIENT = Set.of(
                "PLAYER", "VILLAGER", "WANDERING_TRADER", "PILLAGER", "VINDICATOR", "EVOKER",
                "ILLUSIONER", "WITCH", "PIGLIN", "PIGLIN_BRUTE",
                "LIZARDMAN", "SKALKIN_WARRIOR", "SKALKIN_SHAMAN", "SPIRIT", "FOREST_SPIRIT",
                "AETHER_SPIRIT", "NPC_HUMAN", "BANDIT", "CULTIST", "GOBLIN", "ORC"
            );
            private String norm(String k) {
                if (k == null) return "";
                String s = k.trim().toUpperCase(Locale.ROOT);
                int idx = s.indexOf(':');
                return idx >= 0 ? s.substring(idx + 1) : s;
            }
            @Override
            public boolean isSentient(String entityKey) {
                String n = norm(entityKey);
                if ("NEG_5C_SLIME_SENTIENT".equals(FAULT_MODE) && "SLIME".equals(n)) return true;
                if (NON_SENTIENT.contains(n)) return false;
                return SENTIENT.contains(n);
            }
            @Override
            public long recordEntityDeath(String entityKey) {
                if (!apocalypseTriggered && !loopStopped && isSentient(entityKey)) {
                    sentientDeaths++;
                    long triggerAt = "NEG_5H_EARLY_APOCALYPSE".equals(FAULT_MODE) ? (doomThreshold - 1L) : doomThreshold;
                    if (sentientDeaths >= triggerAt) {
                        apocalypseTriggered = true;
                        corrosionLevel = 1.0;
                        remainingAngels = 7;
                    }
                }
                return sentientDeaths;
            }
            @Override
            public DoomCounterSnapshot getCounterSnapshot() {
                return new DoomCounterSnapshot(sentientDeaths, doomThreshold, apocalypseTriggered, loopStopped);
            }
        };

        this.translationService = (channel, rawText, sourceLang, targetLang) -> {
            if (rawText == null || rawText.isBlank()) return rawText == null ? "" : rawText;
            if ("NEG_5B_TRANSLATE_SIGN".equals(FAULT_MODE) && channel == TranslationChannel.TEXT_SIGN) {
                return "[TRANSLATED] " + rawText;
            }
            if (channel == TranslationChannel.TEXT_SIGN
                    || channel == TranslationChannel.TEXT_BOOK_LETTER
                    || channel == TranslationChannel.TEXT_ANCIENT_DEVICE) {
                return rawText;
            }
            if (Objects.equals(sourceLang, targetLang)) return rawText;
            return "[" + targetLang + "] " + rawText;
        };

        this.profileService = new PlayerProfileService();
        this.prologueService = new PrologueService();
        this.classService = new ClassProgressionService();
        this.questService = new QuestReputationService();
        this.combatService = new CombatResolverService();
        this.endgameService = new EndgameService();
        this.combatHook = new CombatIntegrationHook() {
            @Override
            public HitLocation resolveHitLocation(org.bukkit.event.entity.EntityDamageEvent event, org.bukkit.entity.Player victim) {
                return HitLocation.TORSO;
            }
            @Override
            public double applyCombatWeightAndKnockback(org.bukkit.event.entity.EntityDamageEvent event, org.bukkit.entity.Player victim, HitLocation location) {
                return 0.0;
            }
        };
    }

    public static IsekaiRpgRuntime create(Path dataDir) {
        return new IsekaiRpgRuntime(dataDir);
    }

    private synchronized PlayerState getOrCreate(UUID id) {
        return profiles.computeIfAbsent(id, k -> {
            PlayerState ps = new PlayerState();
            ps.hp = ps.maxHp();
            ps.defense = ps.maxDefense();
            return ps;
        });
    }

    private void saveState() {
        try {
            Files.createDirectories(dataDir);
            Properties p = new Properties();
            for (Map.Entry<UUID, PlayerState> e : profiles.entrySet()) {
                String k = e.getKey().toString();
                PlayerState ps = e.getValue();
                p.setProperty(k + ".prologue", String.valueOf(ps.prologueCompleted));
                p.setProperty(k + ".def", String.valueOf(ps.def));
                p.setProperty(k + ".codex", String.join(",", ps.codex));
                p.setProperty(k + ".rep_vc", String.valueOf(ps.reps.getOrDefault("valentia_crown", 0)));
            }
            try (OutputStream out = Files.newOutputStream(dataDir.resolve("state.properties"))) {
                p.store(out, "IsekaiRpg State");
            }
        } catch (IOException ignored) {}
    }

    private void loadState() {
        Path f = dataDir.resolve("state.properties");
        if (!Files.isRegularFile(f)) return;
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(f)) {
            p.load(in);
            Set<String> ids = new HashSet<>();
            for (String key : p.stringPropertyNames()) {
                int dot = key.indexOf('.');
                if (dot > 0) ids.add(key.substring(0, dot));
            }
            for (String idStr : ids) {
                UUID id = UUID.fromString(idStr);
                PlayerState ps = new PlayerState();
                ps.prologueCompleted = Boolean.parseBoolean(p.getProperty(idStr + ".prologue", "false"));
                ps.def = Double.parseDouble(p.getProperty(idStr + ".def", "10.0"));
                ps.defense = ps.maxDefense();
                String cx = p.getProperty(idStr + ".codex", "");
                if (!cx.isEmpty()) ps.codex.addAll(Arrays.asList(cx.split(",")));
                ps.reps.put("valentia_crown", Integer.parseInt(p.getProperty(idStr + ".rep_vc", "0")));
                profiles.put(id, ps);
            }
        } catch (Exception ignored) {}
    }

    @Override public void registerCombatHook(CombatIntegrationHook hook) { this.combatHook = hook; }
    @Override public UnifiedDefenseService defenseService() { return defenseService; }
    @Override public EntityIntelligenceService intelligenceService() { return entityService; }
    public EntityIntelligenceService entityIntelligenceService() { return entityService; }
    public boolean hasCombatHook() { return combatHook != null; }
    public TranslationService translationService() { return translationService; }
    public PlayerProfileService profileService() { return profileService; }
    public PrologueService prologueService() { return prologueService; }
    public ClassProgressionService classService() { return classService; }
    public QuestReputationService questService() { return questService; }
    public CombatResolverService combatService() { return combatService; }
    public EndgameService endgameService() { return endgameService; }

    public final class PlayerProfileService {
        public void createOrLoad(UUID id) { getOrCreate(id); saveState(); }
        public void saveAll() { saveState(); }
        public double getStat(UUID id, String stat) {
            PlayerState ps = getOrCreate(id);
            return switch (stat.toUpperCase(Locale.ROOT)) {
                case "STR" -> ps.str; case "AGI" -> ps.agi; case "MANA" -> ps.mana;
                case "VIT" -> ps.vit; case "DEX" -> ps.dex; case "DEF" -> ps.def;
                default -> throw new IllegalArgumentException("Unknown stat: " + stat);
            };
        }
        public void grantStatPoints(UUID id, int pts) { if (pts > 0) getOrCreate(id).availablePoints += pts; }
        public boolean allocateStat(UUID id, String stat, int pts) {
            if (pts <= 0) throw new IllegalArgumentException("Points must be > 0");
            PlayerState ps = getOrCreate(id);
            if (ps.availablePoints < pts) return false;
            ps.availablePoints -= pts;
            switch (stat.toUpperCase(Locale.ROOT)) {
                case "STR" -> ps.str += pts;
                case "AGI" -> ps.agi += pts;
                case "MANA" -> ps.mana += pts;
                case "VIT" -> ps.vit += pts;
                case "DEX" -> ps.dex += pts;
                case "DEF" -> ps.def += pts;
                default -> throw new IllegalArgumentException("Unknown stat");
            }
            saveState();
            return true;
        }
        public void setLevel(UUID id, int lvl) { getOrCreate(id).level = Math.max(1, lvl); }
        public double getHunger(UUID id) { return getOrCreate(id).hunger; }
        public void applyExertion(UUID id, double amt) { PlayerState ps = getOrCreate(id); ps.hunger = Math.max(0.0, ps.hunger - Math.max(0.0, amt)); }
        public void eatFood(UUID id, double nut) { PlayerState ps = getOrCreate(id); ps.hunger = Math.min(20.0, ps.hunger + Math.max(0.0, nut)); }
        public double getHp(UUID id) { return getOrCreate(id).hp; }
        public double getMaxHp(UUID id) { return getOrCreate(id).maxHp(); }
        public void applyDirectHpDamage(UUID id, double dmg) { PlayerState ps = getOrCreate(id); ps.hp = Math.max(0.0, ps.hp - Math.max(0.0, dmg)); }
        public String renderStatusText(UUID id) {
            if (id == null) return "[Console] 대상 플레이어를 지정해 주세요.";
            if ("NEG_5E_STATIC_STATUS".equals(FAULT_MODE)) {
                return "힘:0 민첩:0 마나:0 체력:0 손재주:0 방어도:0/0";
            }
            PlayerState ps = getOrCreate(id);
            return String.format("힘:%.0f 민첩:%.0f 마나:%.0f 체력:%.0f 손재주:%.0f 방어도:%.1f/%.1f 직업:%s 배고픔:%.1f",
                ps.str, ps.agi, ps.mana, ps.vit, ps.dex, ps.defense, ps.maxDefense(), ps.currentClass, ps.hunger);
        }
    }

    public final class PrologueService {
        public String onPlayerJoin(UUID id) {
            PlayerState ps = getOrCreate(id);
            ps.prologueJoined = true;
            return ps.prologueCompleted ? "WORLD_RESUME" : "PROLOGUE_ACTIVE";
        }
        public String getProloguePrompt(UUID id) {
            return "퇴근길 집 앞, 휴대전화 불빛이 깜빡이더니 시야가 하얗게 뒤집혔다. 당신은 이유도 모른 채 낯선 평야 앞에 서 있다.";
        }
        public void completePrologue(UUID id) {
            PlayerState ps = getOrCreate(id);
            ps.prologueCompleted = true;
            saveState();
        }
        public boolean isPrologueCompleted(UUID id) { return getOrCreate(id).prologueCompleted; }
        public double[] getArrivalSpawn(UUID id) { return new double[]{363.0, 69.0, 116.0, -90.0}; }
    }

    public final class ClassProgressionService {
        private final Map<String, Double> STARTERS = Map.of(
            "SWORDSMAN", 10.0, "SCOUT", 5.0, "APPRENTICE_MAGE", 5.0, "VANGUARD", 25.0, "ARTISAN", 10.0
        );
        private final Map<String, Double> TIER2 = Map.of(
            "KNIGHT", 40.0, "DUELIST", 10.0, "MARKSMAN", 5.0, "ASSASSIN", 5.0,
            "ELEMENTALIST", 5.0, "ARCHMAGE", 20.0, "IRONCLAD", 65.0, "PALADIN", 45.0,
            "TECHNOMANCER", 10.0, "SMITH", 10.0
        );
        private final Set<String> TIER3 = Set.of(
            "BASTION_KNIGHT", "BLADE_MASTER", "SNIPER", "SHADOW_STALKER",
            "HIGH_ELEMENTALIST", "GRAND_SAGE", "AEGIS_WARDEN", "DAWN_TEMPLAR",
            "RELIC_ENGINEER", "MASTER_SMITH"
        );
        public boolean selectStarterClass(UUID id, String clsId) {
            if (clsId == null) return false;
            String up = clsId.toUpperCase(Locale.ROOT);
            if (!STARTERS.containsKey(up)) return false;
            PlayerState ps = getOrCreate(id);
            ps.currentClass = up;
            ps.classDefenseBonus = STARTERS.get(up);
            return true;
        }
        public String getCurrentClass(UUID id) { return getOrCreate(id).currentClass; }
        public boolean advanceClass(UUID id, String target) {
            if (target == null) return false;
            String up = target.toUpperCase(Locale.ROOT);
            PlayerState ps = getOrCreate(id);
            if (TIER2.containsKey(up)) {
                int reqLvl = "NEG_5F_EARLY_ADVANCE".equals(FAULT_MODE) ? 10 : 15;
                if (ps.level < reqLvl) return false;
                ps.currentClass = up;
                ps.classDefenseBonus = TIER2.get(up);
                return true;
            }
            if (TIER3.contains(up)) {
                if (ps.level < 30) return false;
                ps.currentClass = up;
                return true;
            }
            return false;
        }
        public boolean unlockHiddenClass(UUID id, String hidden) {
            if (hidden == null) return false;
            String up = hidden.toUpperCase(Locale.ROOT);
            String stat = switch (up) {
                case "RELIC_SCHOLAR" -> "INSIGHT";
                case "SPIRIT_BOUND" -> "RESONANCE";
                case "SSS_ARCHMAGE" -> "AETHER_AUTHORITY";
                default -> null;
            };
            if (stat == null) return false;
            PlayerState ps = getOrCreate(id);
            ps.currentClass = up;
            ps.extraStats.put(stat, 10.0);
            return true;
        }
        public Map<String, Double> getExtraStats(UUID id) { return Collections.unmodifiableMap(getOrCreate(id).extraStats); }
        public boolean recordCodex(UUID id, String entry) {
            boolean added = getOrCreate(id).codex.add(entry);
            if (added) saveState();
            return added;
        }
        public Collection<String> getCodexEntries(UUID id) { return Collections.unmodifiableSet(getOrCreate(id).codex); }
        public void addCraftingMasteryXp(UUID id, int xp) {
            if (xp < 0) throw new IllegalArgumentException("Negative mastery XP");
            getOrCreate(id).masteryXp += xp;
        }
        public int getCraftingMasteryXp(UUID id) { return getOrCreate(id).masteryXp; }
    }

    public final class QuestReputationService {
        public String acceptFirstQuest(UUID id) {
            PlayerState ps = getOrCreate(id);
            if ("NOT_STARTED".equals(ps.firstQuestState)) ps.firstQuestState = "ACTIVE";
            return ps.firstQuestState;
        }
        public String getQuestState(UUID id, String qid) {
            if (!"Q001_SOLEIL_WELCOME".equalsIgnoreCase(qid)) return "UNKNOWN";
            return getOrCreate(id).firstQuestState;
        }
        public boolean completeFirstQuest(UUID id, boolean met) {
            PlayerState ps = getOrCreate(id);
            if (!met || !"ACTIVE".equals(ps.firstQuestState)) return false;
            ps.firstQuestState = "COMPLETED";
            adjustReputation(id, "valentia_crown", 25);
            adjustReputation(id, "pioneer_guild", 15);
            return true;
        }
        public int adjustReputation(UUID id, String faction, int delta) {
            PlayerState ps = getOrCreate(id);
            int cur = ps.reps.getOrDefault(faction, 0);
            int next = Math.max(-1000, Math.min(1000, cur + delta));
            ps.reps.put(faction, next);
            saveState();
            return next;
        }
        public int getReputation(UUID id, String faction) { return getOrCreate(id).reps.getOrDefault(faction, 0); }
        public double getMerchantPriceMultiplier(UUID id, String faction) {
            int rep = getReputation(id, faction);
            if (rep >= 50) return 0.90;
            if (rep <= -50) return 1.25;
            return 1.0;
        }
        public void saveAll() { saveState(); }
    }

    public final class CombatResolverService {
        public HitLocation resolveHitLocation(double relativeY) {
            if (relativeY >= 0.78) return HitLocation.HEAD;
            if (relativeY >= 0.42) return HitLocation.TORSO;
            return HitLocation.LIMBS;
        }
        public DefenseHitResult resolveEnvironmentalDamage(UUID id, double rawDamage, String cause, ArmorGrade grade) {
            HitLocation loc = "FALL".equalsIgnoreCase(cause)
                ? HitLocation.LIMBS
                : ("FALLING_BLOCK".equalsIgnoreCase(cause) ? HitLocation.HEAD : HitLocation.TORSO);
            return defenseService.applyHit(new DefenseHitRequest(id, rawDamage, loc, "ENV:" + cause), grade);
        }
        public double computeKnockbackMagnitude(double impactWeight, ArmorGrade grade) {
            if (impactWeight <= 0.0) return 0.0;
            double resist = switch (grade) {
                case HEAVY -> 2.40;
                case MEDIUM -> 1.80;
                case LIGHT -> 1.35;
                case NONE_SHIRT -> 1.00;
            };
            return impactWeight / resist;
        }
        public DefenseHitResult processCombatHit(UUID attacker, UUID target, double rawDamage, double relativeY, ArmorGrade grade) {
            HitLocation loc = resolveHitLocation(relativeY);
            return defenseService.applyHit(new DefenseHitRequest(target, rawDamage, loc, "COMBAT:" + attacker), grade);
        }
    }

    public final class EndgameService {
        public double getCorrosionLevel() { return corrosionLevel; }
        public int getRemainingAngels() { return remainingAngels; }
        public void defeatAngel() { if (remainingAngels > 0) remainingAngels--; }
        public boolean summonScientist(boolean hasRemnant) {
            if (!apocalypseTriggered || remainingAngels > 0 || !hasRemnant) return false;
            scientistSummoned = true;
            return true;
        }
        public void defeatScientist() {
            if (scientistSummoned) loopStopped = true;
        }
        public boolean isWorldDamagePersisted() { return corrosionLevel > 0.0; }
        public boolean chooseEndingBranch(UUID id, String branch, boolean sssMage) {
            if (!loopStopped || branch == null) return false;
            String up = branch.toUpperCase(Locale.ROOT);
            if ("RETURN".equals(up) && !sssMage) return false;
            if (!"STAY".equals(up) && !"RETURN".equals(up)) return false;
            getOrCreate(id).endingBranch = up;
            return true;
        }
        public boolean canPlayerJoin(UUID id) {
            if (!loopStopped) return true;
            return profiles.containsKey(id);
        }
    }
}
""",
}


def build_mock_paper_stub_jar(jar_path, javac_bin, jar_bin):
    """Build minimal org.bukkit stub classes into sandbox/server/libraries/paper-api-stub.jar."""
    jar_path = Path(jar_path)
    tmp_src = jar_path.parent / "_stub_src"
    tmp_cls = jar_path.parent / "_stub_cls"
    shutil.rmtree(tmp_src, ignore_errors=True)
    shutil.rmtree(tmp_cls, ignore_errors=True)
    tmp_src.mkdir(parents=True, exist_ok=True)
    tmp_cls.mkdir(parents=True, exist_ok=True)

    src_files = []
    for rel, content in MOCK_PAPER_STUBS.items():
        p = tmp_src / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(content, encoding="utf-8")
        src_files.append(str(p))

    r1 = subprocess.run(
        [str(javac_bin), "--release", "21", "-encoding", "UTF-8", "-d", str(tmp_cls)] + src_files,
        capture_output=True, text=True, encoding="utf-8", errors="replace",
    )
    if r1.returncode != 0:
        raise RuntimeError("Paper stub javac failed:\n" + r1.stdout + "\n" + r1.stderr)

    jar_path.parent.mkdir(parents=True, exist_ok=True)
    r2 = subprocess.run(
        [str(jar_bin), "cf", str(jar_path), "-C", str(tmp_cls), "."],
        capture_output=True, text=True, encoding="utf-8", errors="replace",
    )
    if r2.returncode != 0:
        raise RuntimeError("Paper stub jar failed:\n" + r2.stdout + "\n" + r2.stderr)

    shutil.rmtree(tmp_src, ignore_errors=True)
    shutil.rmtree(tmp_cls, ignore_errors=True)


def build_mock_jar(jar_path, javac_bin, jar_bin, include_status_alias=True, extra_cp=None):
    """Compile the synthetic IsekaiRpg-0.1.0.jar using JDK 21 javac & jar."""
    jar_path = Path(jar_path)
    tmp_src = jar_path.parent / ("_mock_src_" + jar_path.stem)
    tmp_cls = jar_path.parent / ("_mock_cls_" + jar_path.stem)
    shutil.rmtree(tmp_src, ignore_errors=True)
    shutil.rmtree(tmp_cls, ignore_errors=True)
    tmp_src.mkdir(parents=True, exist_ok=True)
    tmp_cls.mkdir(parents=True, exist_ok=True)

    src_files = []
    for rel, content in MOCK_FILES.items():
        p = tmp_src / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(content, encoding="utf-8")
        src_files.append(str(p))

    cmd_compile = [str(javac_bin), "--release", "21", "-encoding", "UTF-8"]
    if extra_cp:
        cmd_compile.extend(["-cp", str(extra_cp)])
    cmd_compile.extend(["-d", str(tmp_cls)] + src_files)

    r1 = subprocess.run(cmd_compile, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if r1.returncode != 0:
        raise RuntimeError("Mock javac failed:\n" + r1.stdout + "\n" + r1.stderr)

    plugin_yml = MOCK_PLUGIN_YML if include_status_alias else MOCK_PLUGIN_YML.replace("- 상태창", "- status_only")
    (tmp_cls / "plugin.yml").write_text(plugin_yml, encoding="utf-8")

    jar_path.parent.mkdir(parents=True, exist_ok=True)
    cmd_jar = [str(jar_bin), "cf", str(jar_path), "-C", str(tmp_cls), "."]
    r2 = subprocess.run(cmd_jar, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if r2.returncode != 0:
        raise RuntimeError("Mock jar failed:\n" + r2.stdout + "\n" + r2.stderr)

    shutil.rmtree(tmp_src, ignore_errors=True)
    shutil.rmtree(tmp_cls, ignore_errors=True)


def _build_synthetic_region_chunks():
    """
    Build authentic 1.21.8 chunks covering X 352..511, Z 32..159 (cx=22..31, cz=2..9)
    with spawn, continuous dirt_path road, all 6 farmhouses+fields (open interiors), well, ridge,
    plinths/props, 2 signs, ridge-only trees (Z < 63), buried underground aquifer (ignored),
    and zero surface sea water.
    """
    blocks = {}

    def set_b(x, y, z, name, props=None):
        st = {"Name": "minecraft:" + name if ":" not in name else name}
        if props:
            st["Properties"] = props
        blocks[(x, y, z)] = st

    # 1. Base plain grass at y=67, dirt at y=66, stone at y=65 across hamlet
    for x in range(352, 512):
        for z in range(32, 160):
            set_b(x, 65, z, "stone")
            set_b(x, 66, z, "dirt")
            set_b(x, 67, z, "grass_block")

    # Also place an underground cave aquifer beneath solid stone/grass at (352, 50..55, 32)
    # to confirm validate_inland_no_sea ignores buried aquifers.
    for ay in range(50, 56):
        set_b(352, ay, 32, "water")

    # 2. Back ridge (Z < 63) + peak (422, 114, 38) + ridge trees (ONLY Z < 63)
    for x in range(365, 497):
        for z in range(32, 63):
            set_b(x, 68, z, "stone")
    for y in range(68, 115):
        set_b(422, y, 38, "stone")
    for tx, tz in ((380, 48), (450, 50)):
        for ty in range(69, 73):
            set_b(tx, ty, tz, "oak_log")
        for lx in range(tx - 1, tx + 2):
            for lz in range(tz - 1, tz + 2):
                set_b(lx, 73, lz, "oak_leaves")

    # 3. Spawn mound (363, 69, 116)
    set_b(363, 67, 116, "coarse_dirt")

    def draw_path(x0, z0, x1, z1):
        cx, cz = x0, z0
        set_b(cx, 67, cz, "dirt_path")
        while cx != x1:
            cx += 1 if x1 > cx else -1
            set_b(cx, 67, cz, "dirt_path")
        while cz != z1:
            cz += 1 if z1 > cz else -1
            set_b(cx, 67, cz, "dirt_path")

    # 5. Connect roads first, then build all 6 farmhouses & fields so paths never overwrite doors
    for idx, farm in enumerate(mca_reader.FARMS):
        cx, cy, cz = farm["center"]
        draw_path(363, 116, cx, cz + 3)

    for idx, farm in enumerate(mca_reader.FARMS):
        cx, cy, cz = farm["center"]
        for px in range(cx - 8, cx + 9):
            for pz in range(cz - 8, cz + 9):
                for y in range(66, cy + 1):
                    set_b(px, y, pz, "grass_block" if y == cy else "dirt")

        for hx in range(cx - 2, cx + 3):
            for hz in range(cz - 2, cz + 3):
                set_b(hx, cy, hz, "stone_bricks")
                is_edge = (hx in (cx - 2, cx + 2) or hz in (cz - 2, cz + 2))
                for hy in range(cy + 1, cy + 4):
                    if is_edge:
                        set_b(hx, hy, hz, "spruce_planks")
                    else:
                        set_b(hx, hy, hz, "air")
                set_b(hx, cy + 4, hz, "spruce_slab")

        set_b(cx, cy + 1, cz + 2, "spruce_door", {"half": "lower", "facing": "south"})
        set_b(cx, cy + 2, cz + 2, "spruce_door", {"half": "upper", "facing": "south"})
        set_b(cx, cy, cz + 3, "stone_bricks")
        set_b(cx, cy + 1, cz + 3, "air")
        set_b(cx, cy + 2, cz + 3, "air")
        set_b(cx - 1, cy + 2, cz + 3, "lantern")

        set_b(cx + 3, cy + 1, cz, "barrel")
        set_b(cx + 3, cy + 1, cz + 1, "crafting_table")
        set_b(cx - 3, cy + 1, cz, "furnace")
        set_b(cx - 3, cy + 1, cz + 1, "hay_block")
        set_b(cx + 3, cy + 1, cz - 1, "composter")
        set_b(cx - 3, cy + 1, cz - 1, "stone_brick_wall")

        if cy == 69:
            set_b(cx, 68, cz + 4, "dirt_path")
            set_b(cx, 68, cz + 5, "dirt_path")
        elif cy == 68:
            set_b(cx, 68, cz + 3, "stone_bricks")
        elif cy == 66:
            set_b(cx, 67, cz + 4, "dirt_path")

        fx1, _, fz1, fx2, _, fz2 = farm["field_box"]
        fy = cy
        for fx in range(fx1, fx2 + 1):
            for fz in range(fz1, fz2 + 1):
                set_b(fx, fy - 1, fz, "dirt")
                if fx in (fx1, fx2) or fz in (fz1, fz2):
                    set_b(fx, fy, fz, "grass_block")
                    if fx == (fx1 + fx2) // 2 and fz == fz2:
                        set_b(fx, fy + 1, fz, "oak_fence_gate")
                    else:
                        set_b(fx, fy + 1, fz, "oak_fence")
                elif fx == (fx1 + fx2) // 2:
                    set_b(fx, fy, fz, "water")
                else:
                    set_b(fx, fy, fz, "farmland")
                    set_b(fx, fy + 1, fz, "wheat")

    # 6. Well at (424, 68, 104) + stone plinths
    set_b(424, 67, 104, "stone_bricks")
    set_b(424, 68, 104, "water")
    for wx in range(423, 426):
        for wz in range(103, 106):
            if (wx, wz) != (424, 104):
                set_b(wx, 68, wz, "stone_bricks")
                set_b(wx, 69, wz, "stone_brick_wall")

    set_b(363, 67, 116, "coarse_dirt")
    set_b(363, 68, 116, "air")
    set_b(363, 69, 116, "air")
    set_b(363, 70, 116, "air")

    chunks = {}
    for cx in range(22, 32):
        for cz in range(2, 10):
            sections = []
            for sy in range(3, 8):
                palette = [{"Name": "minecraft:air"}]
                p_index = {"minecraft:air": 0}
                indices = [0] * 4096
                for ly in range(16):
                    wy = sy * 16 + ly
                    for lz in range(16):
                        wz = cz * 16 + lz
                        for lx in range(16):
                            wx = cx * 16 + lx
                            st = blocks.get((wx, wy, wz))
                            if st is None:
                                continue
                            key = st["Name"] + json.dumps(st.get("Properties", {}), sort_keys=True)
                            if key not in p_index:
                                p_index[key] = len(palette)
                                palette.append(st)
                            indices[ly * 256 + lz * 16 + lx] = p_index[key]
                pal_nbt = mca_reader.NbtList(10, palette)
                bs = {"palette": pal_nbt}
                if len(palette) > 1:
                    bs["data"] = mca_reader.pack_block_states(palette, indices)
                sections.append({"Y": mca_reader.NbtByte(sy), "block_states": bs})

            block_entities = []
            if (cx, cz) == (363 >> 4, 116 >> 4):
                block_entities.append({
                    "id": "minecraft:oak_sign",
                    "x": mca_reader.NbtInt(365),
                    "y": mca_reader.NbtInt(68),
                    "z": mca_reader.NbtInt(115),
                    "front_text": {
                        "messages": mca_reader.NbtList(8, ['{"text":"Kingdom 2 Hamlet"}', '{"text":"First Quest Board"}', '{"text":""}', '{"text":""}'])
                    },
                })
                block_entities.append({
                    "id": "minecraft:oak_sign",
                    "x": mca_reader.NbtInt(366),
                    "y": mca_reader.NbtInt(68),
                    "z": mca_reader.NbtInt(115),
                    "front_text": {
                        "messages": mca_reader.NbtList(8, ['{"text":"◈ ⌬⍙⍜-Ⅶ  [ 000,042 ]"}', '{"text":"ANCIENT"}', '{"text":""}', '{"text":""}'])
                    },
                })

            chunks[(cx, cz)] = {
                "DataVersion": mca_reader.NbtInt(4440),
                "Status": "minecraft:full",
                "sections": mca_reader.NbtList(10, sections),
                "block_entities": mca_reader.NbtList(10, block_entities),
            }
    return chunks


def _build_verify_mcfunction():
    lines = [
        "scoreboard players set farmhouses hamlet_check 0",
        "execute unless block 375 68 90 spruce_door[half=lower] run scoreboard players add farmhouses hamlet_check 1",
        "execute unless block 409 70 71 spruce_door[half=lower] run scoreboard players add farmhouses hamlet_check 1",
        "scoreboard players set plots hamlet_check 0",
        "execute unless block 424 68 104 water run scoreboard players add plots hamlet_check 1",
        "scoreboard players set route hamlet_check 0",
        "execute unless block 363 69 116 air run scoreboard players add route hamlet_check 1",
        "execute unless block 363 67 116 coarse_dirt run scoreboard players add route hamlet_check 1",
        "scoreboard players set ridge hamlet_check 0",
        "execute unless block 422 114 38 stone run scoreboard players add ridge hamlet_check 1",
        "say HAMLET_CHECK_DONE",
    ]
    return "\n".join(lines) + "\n"


def create_positive_sandbox(root_dir, javac_bin, jar_bin):
    """Build a complete valid synthetic workspace + runtime server sandbox inside root_dir."""
    root = Path(root_dir)
    ws = root / "workspace"
    srv = root / "server"
    (ws / "docs").mkdir(parents=True, exist_ok=True)
    (ws / "plugin" / "build" / "libs").mkdir(parents=True, exist_ok=True)
    (srv / "world" / "region").mkdir(parents=True, exist_ok=True)
    (srv / "world" / "data").mkdir(parents=True, exist_ok=True)
    (srv / "world" / "datapacks" / "hamlet_first_pass" / "data" / "hamlet" / "function").mkdir(parents=True, exist_ok=True)
    (srv / "plugins").mkdir(parents=True, exist_ok=True)
    (srv / "libraries").mkdir(parents=True, exist_ok=True)
    (srv / "logs").mkdir(parents=True, exist_ok=True)

    # server.properties anchored to world / trial_r00 for full synthetic E2E sandbox
    (srv / "server.properties").write_text("level-name=world\nserver-port=25565\n", encoding="utf-8")

    # Docs
    (ws / "개발자-소통.md").write_text(VALID_COMM_DOC, encoding="utf-8")
    (ws / "docs" / "RPG-세부-설계.md").write_text(VALID_DESIGN_DOC, encoding="utf-8")

    # level.dat & scoreboard.dat
    level_nbt = {
        "Data": {
            "DataVersion": mca_reader.NbtInt(4440),
            "LevelName": "world",
            "SpawnX": mca_reader.NbtInt(363),
            "SpawnY": mca_reader.NbtInt(69),
            "SpawnZ": mca_reader.NbtInt(116),
            "SpawnAngle": mca_reader.NbtFloat(-90.0),
            "GameRules": {"spawnRadius": "0"},
        }
    }
    (srv / "world" / "level.dat").write_bytes(mca_reader.write_nbt(level_nbt, "", gzip_compress=True))

    sb_nbt = {
        "data": {
            "PlayerScores": mca_reader.NbtList(10, [
                {"Name": g, "Objective": "hamlet_check", "Score": mca_reader.NbtInt(0)}
                for g in ("farmhouses", "plots", "route", "ridge")
            ])
        }
    }
    (srv / "world" / "data" / "scoreboard.dat").write_bytes(mca_reader.write_nbt(sb_nbt, "", gzip_compress=True))

    # .mca
    chunks = _build_synthetic_region_chunks()
    mca_reader.write_region_mca(srv / "world" / "region" / "r.0.0.mca", chunks)

    # verify.mcfunction
    vf = srv / "world" / "datapacks" / "hamlet_first_pass" / "data" / "hamlet" / "function" / "verify.mcfunction"
    vf.write_text(_build_verify_mcfunction(), encoding="utf-8")

    # Backups (3 dimensions)
    b_root = srv / "backups" / "hamlet-revision-2026-11-26" / "before"
    for dim in ("world", "world_nether", "world_the_end"):
        (b_root / dim / "region").mkdir(parents=True, exist_ok=True)
    (b_root / "world" / "level.dat").write_bytes((srv / "world" / "level.dat").read_bytes())

    # Paper latest.log
    log_text = "\n".join([
        "[14:58:01 INFO]: Starting minecraft server version 1.21.8",
        "[14:58:05 INFO]: [IsekaiRpg] Enabling IsekaiRpg v0.1.0",
        "[14:58:06 INFO]: Done (5.12s)! For help, type \"help\"",
        "[14:58:10 INFO]: Stopping server",
        "[14:58:11 INFO]: Saving worlds",
        "[14:58:12 INFO]: All dimensions are saved",
    ]) + "\n"
    (srv / "logs" / "latest.log").write_text(log_text, encoding="utf-8")

    # Paper API stub jar in server/libraries/ + Mock IsekaiRpg-0.1.0.jar
    stub_jar = srv / "libraries" / "paper-api-stub.jar"
    build_mock_paper_stub_jar(stub_jar, javac_bin, jar_bin)

    jar_built = ws / "plugin" / "build" / "libs" / "IsekaiRpg-0.1.0.jar"
    build_mock_jar(jar_built, javac_bin, jar_bin, include_status_alias=True, extra_cp=stub_jar)
    shutil.copy2(jar_built, srv / "plugins" / "IsekaiRpg-0.1.0.jar")

    return {"workspace": ws, "server": srv, "jar_built": jar_built, "stub_jar": stub_jar}
