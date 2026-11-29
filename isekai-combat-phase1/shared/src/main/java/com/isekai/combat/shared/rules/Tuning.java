package com.isekai.combat.shared.rules;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;

/**
 * 모든 전투 수치의 기본값(기획서 02~06의 숫자). {@code combat-tuning.json}으로 바꿀 수 있다(00번 5장 6항).
 * 기획서에 숫자가 없어 정한 값은 주석에 [결정]으로 표시하고 기획서/보고/구현_결정사항.md 에 기록했다.
 */
public final class Tuning {

    // ---------------- 02 판정 ----------------
    /** [피드백3] 칼날 캡슐 반지름 0.05 → 0.15 (손잡이 가드~칼끝 전체가 두꺼운 캡슐로 쓸고 지나감). 세분 0.12 → 0.08 */
    public double bladeCapsuleRadius = 0.15;
    public double sweepMaxSubstepDistance = 0.08;
    public int maxLagRewindTicks = 3;
    public int wallHitExtraRecoveryTicks = 4;
    /** [피드백3] 히트스톱: 가벼움 4 / 무거움 6 (동작 배율로 3~6틱 사이 보간, HitResolver.hitstopFor) */
    public int hitstopLight = 4;
    public int hitstopHeavy = 6;
    public int hitstopMin = 3, hitstopMax = 6;
    /** [피드백3] 맞은 대상 밀림(블록): 가벼움 / 무거움 */
    public double hitKnockLight = 0.25, hitKnockHeavy = 0.6;
    public double fistRadius = 0.12;
    public double curveSensitivity = 0.25;

    // ---------------- 01 입력 ----------------
    public int inputBufferTicks = 6;
    public int gearReserveTicks = 4;
    public int autoSheatheSeconds = 30;
    public int sheatheTicks = 12;
    public int barehandRaiseTicks = 6;
    public double attackMoveMult = 0.5;
    public double blockOneHandMoveMult = 0.6;
    public double blockFullMoveMult = 0.35;

    // ---------------- 04 무기·동작 ----------------
    public double swordBaseDamage = 6.0;
    public double barehandBaseDamage = 2.0;
    public double slashFlashMult = 1.10;
    public double crossCounterMult = 1.25;

    // ---------------- 04 자원 ----------------
    public double hpRegenPerSecond = 0.25;
    public double defRegenDelaySeconds = 10.0;
    public double defRegenFractionPerSecond = 0.05;
    public double staminaRegenPauseSeconds = 0.5;
    public double staminaBlockRegenMult = 0.3;
    public double exhaustedMoveMult = 0.45;
    public double exhaustRecoverAt = 10.0;
    public double autoDropHorizonSeconds = 3.0;
    /** [결정] 전투 중 여부(체력 자연 회복 정지) 판단: 마지막 공격·피격 후 이 초 이내면 전투 중 */
    public double engagedSeconds = 10.0;

    public double[] speedGearMove = {0.80, 1.00, 1.20, 1.40};
    public double[] speedGearAction = {0.85, 1.00, 1.15, 1.30};
    public double[] powerGearMult = {0.75, 1.00, 1.25, 1.50};
    public double[] speedGearUpkeep = {0, 2, 4, 8};
    public double[] powerGearUpkeep = {0, 1.5, 3, 6};
    public double speedGearRaiseCost = 6;
    public double powerGearRaiseCost = 3;
    public int[] gearCapThresholds = {8, 14, 22};

    // 행동 비용
    public double costDash = 12, costRoll = 10, costSlash12 = 4, costSlash3 = 8, costThrust = 4, costAutoDodge = 10;
    /** [결정] 이동 뒤 공격 비용: 구르기·달리기·대시 베기 = 4, 점프 내려베기 = 8 */
    public double costPostMove = 4, costJumpSlash = 8;
    public double costJab = 2, costStraight = 3, costHook = 5, costKick = 5;

    // ---------------- 04 경직 ----------------
    public double staggerLightMult = 3, staggerHeavyMult = 5;
    public double staggerDecayDelaySeconds = 1.5;
    public int criticalStaggerTicks = 25;
    public double criticalStaggerMoveMult = 0.3;

    // ---------------- 03 이동 ----------------
    public double[] dashDistance = {2.5, 3.2, 4.0, 4.8};
    public double dashSideMult = 0.8, dashBackMult = 0.7;
    public int dashAccelTicks = 4, dashDecelTicks = 4, dashRepushTicks = 3;
    public double dashJumpCarry = 0.9;
    public int dashJumpLinkTicks = 2;
    public double rollDistance = 2.2;
    public int rollTicks = 6, rollGetupTicks = 6, rollIframeFrom = 1, rollIframeTo = 4;
    public int postRollWindow = 6, postDashWindow = 4;
    /** [피드백3] 속도 기어·민첩 점프 보너스(전투 모드에서만): 높이 +5%/속도 기어 1단 + 민첩 10 초과분 0.5%/점, 최대 +25% */
    public double jumpHeightPerSpeedGear = 0.05, jumpHeightPerAgi = 0.005, jumpHeightMax = 0.25;

    // ---------------- 03 막기 ----------------
    public int blockEnterTicks = 3;
    public double oneHandReduceBase = 0.50, oneHandReducePerStr = 0.01, oneHandReduceMax = 0.75;
    public double fullReduceBase = 0.80, fullReducePerStr = 0.005, fullReduceMax = 0.95;
    public double fullCostMult = 1.6;
    public double blockCostDiscountPerStr = 0.01, blockCostDiscountMax = 0.4;
    public double oneHandStaggerMult = 2;
    public double baseZoneBlockBonus = 0.10;
    public double blockPushPerImpulse = 0.05, blockPushMax = 2.5;
    public double oneHandBladeRadius = 0.10, fullBladeRadius = 0.14;
    public double armBlockBase = 0.30, armBlockPerStr = 0.005, armBlockMax = 0.50, armBlockStaggerMult = 3, armBlockCostMult = 0.8;

    // ---------------- 03 패링 ----------------
    /** [피드백3] 동힘 범위 0.90~1.10 → 0.75~1.10 (칼 맞부딪힘 패링이 너무 자주 열세였음) */
    public double parryEqualLow = 0.75, parryEqualHigh = 1.10;
    /** [피드백3] 막기 타이밍 패링: 막기(우클릭)를 누른 뒤 이 틱 안에 적 공격이 닿으면 완벽 패링. 서버가 핑만큼 되감아 판정 */
    public int guardParryWindowTicks = 10;
    public int guardParryLagCompMaxTicks = 4;
    public int guardParryStunTicks = 14;
    public int parryEqualStunTicks = 2;
    public int parryDominantRecoveryAdd = 10;
    public double parryDominantPush = 0.5;
    public double parryInferiorDamageMult = 0.55, parryInferiorPush = 1.6;
    public int parryFollowupTicks = 12;
    public double parryFollowupStaggerBonus = 0.5;
    public int deflectWindowTicks = 3;
    public int deflectOpenTicks = 8;
    public int crossCounterWindowTicks = 6;
    public int crossCounterRetreatTicks = 2;

    // ---------------- 03 스킬 ----------------
    public double chogosokStamina = 15;
    public double[] chogosokCooldown = {6.0, 5.5, 5.0, 4.5, 4.0};
    public double[] chogosokDamage = {1.8, 1.95, 2.1, 2.25, 2.4};
    public double chogosokCurveDamageMult = 0.9;
    public double chogosokCurveControl = 16;
    public double chogosokDash = 1.5;
    public double chogosokSelectYawDeg = 8;
    /** [결정] 통제력 16 미만일 때 자세 창 최소 6틱(곡선을 고를 수 없으므로 짧게) */
    public int chogosokMinWindow = 6;
    public double forwardThrustStamina = 10, forwardThrustCooldown = 4.0;
    public double[] forwardThrustDamage = {1.7, 1.85, 2.0, 2.15, 2.3};
    public double forwardThrustStep = 0.9;
    public int forwardThrustRecoverHit = 10, forwardThrustRecoverMiss = 16;
    public double[] tipRecoveryStamina = {6, 5.5, 5, 4.5, 4};
    public double tipRecoveryCooldown = 1.5;
    public int tipRecoveryTicks = 3;
    public int[] readyGuardTicks = {8, 9, 10, 11, 12};
    public double readyGuardMoveMult = 0.7;
    public double[] swordMasteryControl = {4, 5, 6, 7, 8};
    public double[] swordMasteryStaminaCut = {0, 0.05, 0.10, 0.15, 0.20};
    public int[] skillUnlockLevel = {1, 1, 5, 10}; // 숙련·초고속·전진·회수
    public double lockOnRange = 12, lockOnHalfAngle = 30;
    public int lockOnTicks = 4;

    // ---------------- 04 성장 ----------------
    public int maxLevel = 50;
    public int statPointsPerLevel = 5, skillPointsPerLevel = 1;
    public int golemXp = 2000;
    public int[] proficiencyThresholds = {0, 50, 150, 400, 900, 1800, 3500};
    public double proficiencyStep = 0.03;
    public double dummyProficiency = 0.25;
    public int dummyProficiencyCap = 150;
    /** [결정] 치유 물약 회복량 8, 재사용 대기 20틱 */
    public double healingPotionHeal = 8;
    public int quickItemCooldownTicks = 20;

    // ---------------- 06 철골렘 ----------------
    public double golemHp = 300;
    public double golemHeadShell = 40, golemChestShell = 120, golemLeftArmShell = 80, golemRightArmShell = 80, golemLegShell = 100;
    public double golemShellBaseMult = 0.55, golemShellPerGear = 0.15, golemHpThroughShell = 0.15;
    public double golemPelvisMult = 0.6;
    public double golemStaggerLimit = 250;
    public double golemExposedStaggerMult = 4, golemDominantParryStagger = 30, golemDeflectStagger = 50;
    public double golemHeartStaggerMult = 1.5;
    public int golemKneelTicks = 60;
    public double golemKneelHpMult = 1.2;
    public int golemShellBreakStagger = 20;
    public double golemPhase2 = 0.60, golemPhase3 = 0.30;
    public double golemChestForceCrack = 0.40;
    public double golemPhase3HpMult = 1.3;
    public int golemPhase3BigRecoveryAdd = 6;
    public double[] golemPhaseSpeed = {1.00, 1.10, 1.25};
    public int[] golemRestP1 = {10, 25}, golemRestP3 = {6, 15};
    public double golemWalkSpeed = 0.15;
    public int golemAttackGrade = 12;
    public double arenaRadius = 14;
    public double arenaLeaveDistance = 4;
    public int arenaLeaveSeconds = 10;
    public int golemIntroTicks = 60, golemTransitionTicks = 40, golemDeathTicks = 50;
    public double golemRoarPush = 3.0;
    public int golemChargeStunTicks = 40;
    public double sidestepChance = 0.5;
    public int sidestepCooldownTicks = 160;
    public double sidestepDistance = 1.5;
    public int sidestepTicks = 6;
    public double sidestepTriggerRange = 6;
    public int rearStompBehindTicks = 40;
    public double barehandGolemShellMult = 0.3;

    // ---------------- 04 정보 ----------------
    public double telegraphRevealBase = 8, telegraphRevealPerAgi = 0.4;
    public int[] insightTiers = {12, 15, 18, 25};

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static volatile Tuning active = new Tuning();

    public static Tuning get() { return active; }
    public static void set(Tuning t) { active = t; }

    public static Tuning load(Reader r) {
        Tuning t = GSON.fromJson(r, Tuning.class);
        return t == null ? new Tuning() : t;
    }

    public static Tuning loadDefaultResource() {
        try (InputStream in = Tuning.class.getResourceAsStream("/combat-tuning.json")) {
            if (in == null) return new Tuning();
            return load(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new Tuning();
        }
    }

    public String toJson() { return GSON.toJson(this); }
}
