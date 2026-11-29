# -*- coding: utf-8 -*-
"""Pure-Python authoritative specification formulas, state machines, fault hooks, and MCA helpers."""

from __future__ import annotations

import importlib.util
import math
import sys
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Dict, Iterable, List, Optional, Set, Tuple

# ---------------------------------------------------------------------------
# Authoritative Constants & Coordinates
# ---------------------------------------------------------------------------

EXPECTED_SCHEMA_VERSION = 1
REQUIRED_JOINTS: Tuple[str, ...] = (
    "HEAD",
    "TORSO",
    "PELVIS",
    "LEFT_ARM",
    "RIGHT_ARM",
    "LEFT_LEG",
    "RIGHT_LEG",
    "LEFT_WRIST",
    "RIGHT_WRIST",
    "WEAPON_BASE",
    "WEAPON_TIP",
)
SKELETON_TYPES: Tuple[str, ...] = ("PLAYER", "HUMANOID_OPPONENT", "HAMLET_IRON_GOLEM")

STAGE2_MAX_BLADE_DELTA_BLOCKS = 0.15
STAGE2_MAX_CONFIRM_TICKS_100MS = 1
STAGE2_MAX_RECOVERY_UPDATES_180MS = 3

FORBIDDEN_PORTS: Set[int] = {25566, 25568, 25650}
V1_TARGET_PORT = 25567
V1_WORLD_NAME = "world_three_continents_outline"

SOLSAEMTTEUL_PRESERVED = {
    "spawn": (623, 81, 621),
    "hamlet_center": (685, 81, 604),
    "well": (685, 81, 611),
}
W1_BOUNDS = (776, 625, 820, 675)  # x1, z1, x2, z2
W1_ARENA_CORE_BOUNDS = (782, 639, 806, 661)
W1_WAITING_RESET_POINT = (777, 81, 646)
W1_GOLEM_SPAWN = (794, 81, 650)
W1_ARENA_ENTRY = (780, 81, 650)
W1_REQUIRED_ZONES: Tuple[str, ...] = (
    "flat_court",
    "wall_corridor",
    "step_dash_ledge",
    "overlapping_markers",
    "ambush_golem_corridor",
    "safe_reset_point",
)

NINE_STATS: Tuple[str, ...] = (
    "STR",
    "AGI",
    "MANA",
    "VIT",
    "DEX",
    "DEF",
    "REACTION",
    "CONTROL",
    "INSIGHT",
)

HIT_LOCATION_WEIGHTS: Dict[str, float] = {
    "HEAD": 1.50,
    "TORSO": 1.00,
    "LIMBS": 0.75,
}
ARMOR_GRADE_AMP: Dict[str, float] = {
    "NONE_SHIRT": 1.00,
    "LIGHT": 1.35,
    "MEDIUM": 1.80,
    "HEAVY": 2.40,
}

DEFAULT_STAFF_NAMES: Tuple[str, ...] = (
    "전투·몬스터·보스 직원",
    "RPG 시스템·콘텐츠 직원",
    "월드·건축 직원",
    "RPG 총괄 직원",
)

POWER_MULT_BY_GEAR: Tuple[float, ...] = (1.00, 1.20, 1.45, 1.75)
BASE_SLASH_DAMAGE: float = 6.0
BASE_THRUST_DAMAGE: float = 5.2
BASE_CHOGOSOK_DAMAGE: float = 11.5
CHOGOSOK_CURVED_CONTROL_THRESHOLD: float = 16.0
CROSS_COUNTER_MULTIPLIER: float = 1.25
VITAL_BASE_MULTIPLIER: float = 1.20


# ---------------------------------------------------------------------------
# Read-only Legacy mca_reader Loader (never mutates tests/e2e/__pycache__)
# ---------------------------------------------------------------------------

_MCA_READER_CACHE: Dict[str, Any] = {}


def load_mca_reader(workspace_root: Path):
    file_path = workspace_root / "tests" / "e2e" / "mca_reader.py"
    key = str(file_path.resolve())
    if key in _MCA_READER_CACHE:
        return _MCA_READER_CACHE[key]
    prev_dont_write = sys.dont_write_bytecode
    sys.dont_write_bytecode = True
    try:
        spec = importlib.util.spec_from_file_location("_ro_mca_reader", str(file_path))
        if spec is None or spec.loader is None:
            raise ImportError(f"Cannot load mca_reader.py from {file_path}")
        mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(mod)
        _MCA_READER_CACHE[key] = mod
        return mod
    finally:
        sys.dont_write_bytecode = prev_dont_write


def build_synthetic_w1_world(target_dir: Path, workspace_root: Path) -> Path:
    """Create a valid minimal .mca world containing Solsaemtteul landmarks and W1 zones."""
    mca = load_mca_reader(workspace_root)
    region_dir = target_dir / "region"
    region_dir.mkdir(parents=True, exist_ok=True)

    palette = [
        {"Name": "minecraft:air"},
        {"Name": "minecraft:stone"},
        {"Name": "minecraft:stone_bricks"},
        {"Name": "minecraft:mossy_stone_bricks"},
        {"Name": "minecraft:oak_planks"},
    ]

    # Build chunks covering Solsaemtteul (620..700, 600..630) and W1 (776..820, 625..675)
    chunks_by_region: Dict[Tuple[int, int], Dict[Tuple[int, int], Dict[str, Any]]] = {}

    min_cx, max_cx = (608 >> 4), (831 >> 4)
    min_cz, max_cz = (592 >> 4), (687 >> 4)

    for cx in range(min_cx, max_cx + 1):
        for cz in range(min_cz, max_cz + 1):
            # Section Y=5 covers y=80..95; Section Y=4 covers y=64..79
            idx_sec4 = [1] * 4096  # solid stone floor up to y=79
            idx_sec5 = [0] * 4096
            for lx in range(16):
                for lz in range(16):
                    wx = (cx << 4) + lx
                    wz = (cz << 4) + lz
                    # y=80 is local y=0 in section 5 -> floor stone
                    idx_sec5[0 * 256 + lz * 16 + lx] = 1
                    # W1 arena perimeter wall (except west gate X=782, Z in 648..652)
                    if W1_ARENA_CORE_BOUNDS[0] <= wx <= W1_ARENA_CORE_BOUNDS[2] and (
                        wz in (W1_ARENA_CORE_BOUNDS[1], W1_ARENA_CORE_BOUNDS[3])
                        or wx in (W1_ARENA_CORE_BOUNDS[0], W1_ARENA_CORE_BOUNDS[2])
                    ):
                        is_gate = wx == 782 and 648 <= wz <= 652
                        if not is_gate:
                            for ly in (1, 2, 3):
                                idx_sec5[ly * 256 + lz * 16 + lx] = 2
                    # W1 step/dash 1-block ledge at X=810, Z in 645..655 (y=81 solid, feet=82)
                    if wx == 810 and 645 <= wz <= 655:
                        idx_sec5[1 * 256 + lz * 16 + lx] = 3
                    # W1 obstacle wall corridor at X=814, Z in 635..644
                    if wx == 814 and 635 <= wz <= 644:
                        for ly in (1, 2, 3):
                            idx_sec5[ly * 256 + lz * 16 + lx] = 2

            sec4 = {
                "Y": mca.NbtByte(4),
                "block_states": {
                    "palette": [palette[1]],
                },
            }
            sec5 = {
                "Y": mca.NbtByte(5),
                "block_states": {
                    "palette": palette,
                    "data": mca.pack_block_states(palette, idx_sec5),
                },
            }
            chunk_nbt = {
                "DataVersion": mca.NbtInt(4440),
                "xPos": mca.NbtInt(cx),
                "zPos": mca.NbtInt(cz),
                "sections": [sec4, sec5],
                "block_entities": [],
            }
            rkey = (cx >> 5, cz >> 5)
            chunks_by_region.setdefault(rkey, {})[(cx, cz)] = chunk_nbt

    for (rx, rz), cdict in chunks_by_region.items():
        mca.write_region_mca(region_dir / f"r.{rx}.{rz}.mca", cdict)

    return target_dir


# ---------------------------------------------------------------------------
# Authoritative Math & RPG Formulas
# ---------------------------------------------------------------------------

def round2(x: float) -> float:
    return round(float(x) * 100.0) / 100.0


def clamp_zero(x: float) -> float:
    return 0.0 if x <= 0.001 else float(x)


def xp_for_next(level: int) -> int:
    if level < 1:
        raise ValueError("level must be >= 1")
    return int(level) * (100 + 15 * int(level))


def human_max_hp(vit: float) -> float:
    return min(40.0, 20.0 + min(20.0, max(0.0, (float(vit) - 10.0) * 0.4)))


def max_stamina(vit: float) -> float:
    return max(60.0, min(300.0, 100.0 + (float(vit) - 10.0) * 4.0))


def power_gear_mult(power_gear: int) -> float:
    idx = max(0, min(len(POWER_MULT_BY_GEAR) - 1, int(power_gear)))
    return POWER_MULT_BY_GEAR[idx]


def vital_multiplier(dex: float) -> float:
    return VITAL_BASE_MULTIPLIER + min(0.20, max(0.0, (float(dex) - 10.0) * 0.01))


def pvp_circle_radius(participant_count: int, sum_orig_agi: float) -> float:
    n = max(0, int(participant_count))
    raw = 5.5 + max(0, n - 2) * 1.5 + max(0.0, float(sum_orig_agi) - 20.0) * 0.08
    return round(max(4.5, min(16.0, raw)), 4)


def pvp_insight_stage(observer_insight: float, target_insight: float = 10.0) -> int:
    diff = float(observer_insight) - float(target_insight)
    if diff >= 14.0:
        return 4
    if diff >= 8.0:
        return 3
    if diff >= 4.0:
        return 2
    return 1


def max_defense(def_stat: float, class_defense_bonus: float = 0.0) -> float:
    return max(20.0, 50.0 + (float(def_stat) - 10.0) * 10.0 + float(class_defense_bonus))


def str_melee_mult(str_stat: float, hunger: float = 20.0) -> float:
    base = max(0.2, 1.0 + (float(str_stat) - 10.0) * 0.03)
    return base * 0.80 if hunger <= 6.0 else base


def agi_move_bonus(agi: float) -> float:
    return min(0.35, max(0.0, (float(agi) - 10.0) * 0.008))


def agi_evasion(agi: float) -> float:
    return min(0.20, max(0.0, (float(agi) - 10.0) * 0.003))


def control_formula(dex: float, str_stat: float, agi: float) -> float:
    return round(0.70 * float(dex) + 0.15 * float(str_stat) + 0.15 * float(agi), 6)


def resolve_hit_location(hit_ratio_y: float) -> str:
    if hit_ratio_y >= 0.78:
        return "HEAD"
    if hit_ratio_y >= 0.42:
        return "TORSO"
    return "LIMBS"


def compute_armor_bonus_multiplier(craft_bonus: float, smith_bonus: float, a_armor: float) -> float:
    return 1.0 + max(0.0, float(craft_bonus)) + (max(0.0, float(smith_bonus)) / float(a_armor))


def resolve_defense_hit(
    *,
    current_defense: float,
    raw_damage: float,
    hit_location: str = "TORSO",
    armor_grade: str = "NONE_SHIRT",
    bonus_multiplier: float = 1.0,
    fault_double_apply: bool = False,
) -> Dict[str, Any]:
    w_loc = HIT_LOCATION_WEIGHTS[hit_location]
    a_armor = ARMOR_GRADE_AMP[armor_grade]
    a_eff = a_armor * max(1.0, float(bonus_multiplier))
    cur = clamp_zero(round2(current_defense))
    if not math.isfinite(raw_damage) or raw_damage <= 0.0:
        return {
            "w_loc": w_loc,
            "a_eff": round(a_eff, 6),
            "drain_needed": 0.0,
            "absorbed": 0.0,
            "overflow": 0.0,
            "remaining_defense": cur,
            "exhausted": cur == 0.0,
            "vanilla_armor": 0.0,
            "vanilla_toughness": 0.0,
            "rejected_non_positive": True,
        }
    raw_r = round2(raw_damage)
    drain_needed = (raw_r * w_loc) / a_eff

    if cur <= 0.0:
        absorbed = 0.0
        overflow = raw_r
        remaining = 0.0
    elif cur >= drain_needed:
        remaining = clamp_zero(round2(cur - drain_needed))
        absorbed = raw_r
        overflow = 0.0
    else:
        absorbed_ratio = cur / drain_needed
        absorbed = round2(raw_r * absorbed_ratio)
        overflow = round2(max(0.0, raw_r - absorbed))
        remaining = 0.0

    vanilla_armor_applied = 1.0 if fault_double_apply else 0.0
    if fault_double_apply:
        overflow = round2(overflow * 1.5)

    return {
        "w_loc": w_loc,
        "a_eff": round(a_eff, 6),
        "drain_needed": round(drain_needed, 6),
        "absorbed": absorbed,
        "overflow": overflow,
        "remaining_defense": remaining,
        "exhausted": remaining == 0.0,
        "vanilla_armor": vanilla_armor_applied,
        "vanilla_toughness": 0.0,
    }


def defense_regen_per_sec(
    *,
    max_def: float,
    vit: float,
    cooldown_sec: float = 0.0,
    hunger: float = 20.0,
    hydration: float = 100.0,
    well_fed: bool = False,
    fatigue: float = 0.0,
    resting: bool = False,
) -> float:
    if cooldown_sec > 0.0 or hunger <= 6.0 or hydration <= 20.0:
        return 0.0
    food_mult = 1.5 if well_fed else 1.0
    fatigue_mult = 0.5 if fatigue >= 80.0 else (2.0 if resting else 1.0)
    return float(max_def) * (0.02 + float(vit) * 0.0005) * food_mult * fatigue_mult


# ---------------------------------------------------------------------------
# Stateful Reference Machines (Fault-Injectable for Self-Test Verification)
# ---------------------------------------------------------------------------

class CombatContractWorld:
    """Deterministic authoritative contract simulator supporting fault injection."""

    def __init__(self, faults: Optional[Set[str]] = None) -> None:
        self.faults: Set[str] = set(faults or ())
        self.episode_gen_id: int = 1
        self.server_tick: int = 0
        self.players: Dict[str, Dict[str, Any]] = {}
        self.golems: Dict[str, Dict[str, Any]] = {}
        self.humanoids: Dict[str, Dict[str, Any]] = {}
        self.circles: Dict[str, Dict[str, Any]] = {}
        self.seen_hits: Set[Tuple[str, int, int, str]] = set()
        self.seen_seqs: Set[Tuple[str, int]] = set()
        self.judgment_log: List[Dict[str, Any]] = []
        self.v2_profiles_snapshot: Dict[str, Any] = {"v2_player": {"level": 12, "job": "MAGE"}}
        self._ensure_player("tester")

    def _ensure_player(self, player_id: str) -> Dict[str, Any]:
        if player_id not in self.players:
            stats = {k: 10.0 for k in NINE_STATS}
            stats["CONTROL"] = control_formula(stats["DEX"], stats["STR"], stats["AGI"])
            vit = stats["VIT"]
            max_stam = max_stamina(vit)
            max_def = max_defense(stats["DEF"], 0.0)
            self.players[player_id] = {
                "player_id": player_id,
                "job_class": "NONE",
                "level": 1,
                "stats": stats,
                "extra_stats": {},
                "control_overridden": False,
                "control_override_value": None,
                "hp": human_max_hp(vit),
                "max_hp": human_max_hp(vit),
                "defense": max_def,
                "max_defense": max_def,
                "defense_exhausted": False,
                "stamina": max_stam,
                "max_stamina": max_stam,
                "speed_gear": 0,
                "power_gear": 0,
                "buffered_speed_gear": None,
                "buffered_power_gear": None,
                "buffer_remaining_ticks": 0,
                "swing_lock_ticks": 0,
                "stagger": 0.0,
                "stagger_threshold": 100.0,
                "critically_staggered": False,
                "in_combat": False,
                "weapon_drawn": False,
                "engagement_agi": None,
                "cross_counter_ticks": 0,
                "keybinds": {
                    "speed_up": "WHEEL_UP",
                    "speed_down": "WHEEL_DOWN",
                    "power_up": "MOUSE_SIDE_4",
                    "power_down": "MOUSE_SIDE_5",
                },
                "hotbar_suppressed": True,
                "gamemode": "SURVIVAL",
                "trial_eggs": 2,
            }
        return self.players[player_id]

    def effective_control(self, p: Dict[str, Any]) -> float:
        if p["control_overridden"] and p["control_override_value"] is not None:
            return float(p["control_override_value"])
        s = p["stats"]
        return control_formula(s["DEX"], s["STR"], s["AGI"])

    def gear_cap_for_stat(self, stat_val: float) -> int:
        if stat_val >= 22.0:
            return 3
        if stat_val >= 14.0:
            return 2
        if stat_val >= 8.0:
            return 1
        return 0

    def _apply_speed_gear_change(self, p: Dict[str, Any], requested_spd: int) -> None:
        target_spd = max(0, min(3, int(requested_spd)))
        cap = self.gear_cap_for_stat(p["stats"]["AGI"])
        if p["stamina"] <= 0.0:
            p["speed_gear"] = 0
            return
        if target_spd > cap:
            target_spd = cap
        if target_spd > p["speed_gear"]:
            step_cost = 6.0 * (target_spd - p["speed_gear"])
            if p["stamina"] >= step_cost:
                p["stamina"] -= step_cost
                p["speed_gear"] = target_spd
            else:
                p["speed_gear"] = max(0, p["speed_gear"] - 1)
        else:
            p["speed_gear"] = target_spd

    def apply_input_frame(self, params: Dict[str, Any]) -> Dict[str, Any]:
        pid = params.get("player_id", "tester")
        p = self._ensure_player(pid)
        seq = int(params.get("seq", 1))
        ep = params.get("episode_gen_id")
        if ep is not None and int(ep) != self.episode_gen_id and "ignore_episode_gen" not in self.faults:
            return {
                "accepted": False,
                "reason": "STALE_EPISODE_GEN_ID",
                "expected_episode_gen_id": self.episode_gen_id,
                "received_episode_gen_id": int(ep),
            }

        seq_key = (pid, seq)
        duplicate_seq = seq_key in self.seen_seqs
        if duplicate_seq and "allow_duplicate_damage" not in self.faults:
            return {
                "accepted": False,
                "reason": "DUPLICATE_SEQ",
                "duplicate_damage": 0,
                "seq": seq,
            }
        self.seen_seqs.add(seq_key)

        self.server_tick += 1
        if p["swing_lock_ticks"] > 0:
            p["swing_lock_ticks"] -= 1
        if p["critically_staggered"] and "stagger_allow_buffer" not in self.faults:
            p["buffered_speed_gear"] = None
            p["buffered_power_gear"] = None
            p["buffer_remaining_ticks"] = 0
        if p["buffer_remaining_ticks"] > 0:
            p["buffer_remaining_ticks"] -= 1
            if p["buffer_remaining_ticks"] == 0:
                if p["buffered_speed_gear"] is not None:
                    if p["swing_lock_ticks"] == 0:
                        self._apply_speed_gear_change(p, p["buffered_speed_gear"])
                    p["buffered_speed_gear"] = None
                if p["buffered_power_gear"] is not None:
                    if p["swing_lock_ticks"] == 0:
                        cap_p = self.gear_cap_for_stat(p["stats"]["STR"])
                        p["power_gear"] = max(0, min(cap_p, min(3, int(p["buffered_power_gear"]))))
                    p["buffered_power_gear"] = None

        attack = params.get("attack_action", "NONE")
        dash_dir = params.get("dash_dir")
        jump_hold = int(params.get("jump_hold_ticks", 0))
        spd_cmd = params.get("speed_gear_cmd")
        pwr_cmd = params.get("power_gear_cmd")

        # Critical stagger blocks combat/dash/roll/jump & clears buffers
        if p["critically_staggered"]:
            if "stagger_allow_buffer" not in self.faults:
                p["buffered_speed_gear"] = None
                p["buffered_power_gear"] = None
                p["buffer_remaining_ticks"] = 0
            if attack != "NONE" or dash_dir is not None or jump_hold > 0:
                if "stagger_allow_combat" not in self.faults:
                    return {
                        "accepted": False,
                        "reason": "CRITICAL_STAGGER_BLOCKED",
                        "item_use_allowed": True,
                    }

        if params.get("draw_sheathe_toggle"):
            p["weapon_drawn"] = not p["weapon_drawn"]
            p["in_combat"] = p["weapon_drawn"]

        # Gear requests during swing lock enter ~0.2s (4-tick) buffer
        if spd_cmd is not None:
            target_spd = max(0, min(3, int(spd_cmd)))
            cap = self.gear_cap_for_stat(p["stats"]["AGI"])
            if p["stamina"] <= 0.0:
                target_spd = 0
            elif target_spd > cap:
                target_spd = cap
            if p["swing_lock_ticks"] > 0:
                p["buffered_speed_gear"] = target_spd
                p["buffer_remaining_ticks"] = 4
            else:
                self._apply_speed_gear_change(p, target_spd)

        if pwr_cmd is not None:
            target_pwr = max(0, min(3, int(pwr_cmd)))
            cap_p = self.gear_cap_for_stat(p["stats"]["STR"])
            if target_pwr > cap_p:
                target_pwr = cap_p
            if p["swing_lock_ticks"] > 0:
                p["buffered_power_gear"] = target_pwr
                p["buffer_remaining_ticks"] = 4
            else:
                p["power_gear"] = target_pwr

        if dash_dir is not None:
            if p["stamina"] < 12.0:
                return {"accepted": False, "reason": "INSUFFICIENT_STAMINA_FOR_DASH"}
            p["stamina"] -= 12.0
            p["speed_gear"] = max(0, p["speed_gear"] - 1)

        damage_dealt = 0.0
        skill_form = "NONE"
        if attack != "NONE":
            p["in_combat"] = True
            p["swing_lock_ticks"] = 3
            pwr_mult = power_gear_mult(p["power_gear"])
            str_mult = str_melee_mult(p["stats"]["STR"])
            if attack == "THRUST":
                damage_dealt = BASE_THRUST_DAMAGE * pwr_mult * str_mult
            elif attack == "SKILL":
                eff_ctrl = self.effective_control(p)
                curved = bool(params.get("skill_gesture_dir")) and eff_ctrl >= CHOGOSOK_CURVED_CONTROL_THRESHOLD
                skill_form = "CURVED_SLASH" if curved else "STRAIGHT_SLASH"
                damage_dealt = BASE_CHOGOSOK_DAMAGE * pwr_mult * str_mult
            else:
                damage_dealt = BASE_SLASH_DAMAGE * pwr_mult * str_mult

        return {
            "accepted": True,
            "serverTick": self.server_tick,
            "server_tick": self.server_tick,
            "episode_gen_id": self.episode_gen_id,
            "damage_dealt": round2(damage_dealt),
            "skill_form": skill_form,
            "duplicate_damage": 1 if (duplicate_seq and "allow_duplicate_damage" in self.faults) else 0,
            "speed_gear": p["speed_gear"],
            "power_gear": p["power_gear"],
            "stamina": round2(p["stamina"]),
            "buffered": p["buffer_remaining_ticks"] > 0,
            "buffer_remaining_ticks": p["buffer_remaining_ticks"],
            "buffered_speed_gear": p["buffered_speed_gear"],
            "buffered_power_gear": p["buffered_power_gear"],
        }

    def snapshot_state(self, player_id: str = "tester") -> Dict[str, Any]:
        p = self._ensure_player(player_id)
        return {
            "serverTick": self.server_tick,
            "episodeGenId": self.episode_gen_id,
            "inCombat": p["in_combat"],
            "weaponDrawn": p["weapon_drawn"],
            "jobClass": p["job_class"],
            "stamina": round2(p["stamina"]),
            "maxStamina": round2(p["max_stamina"]),
            "speedGear": p["speed_gear"],
            "powerGear": p["power_gear"],
            "bufferedSpeedGear": p["buffered_speed_gear"],
            "bufferedPowerGear": p["buffered_power_gear"],
            "bufferRemainingTicks": p["buffer_remaining_ticks"],
            "swingLockTicks": p["swing_lock_ticks"],
            "defense": round2(p["defense"]),
            "maxDefense": round2(p["max_defense"]),
            "defenseExhausted": p["defense_exhausted"],
            "hp": round2(p["hp"]),
            "maxHp": round2(p["max_hp"]),
            "stagger": round2(p["stagger"]),
            "staggerThreshold": p["stagger_threshold"],
            "criticallyStaggered": p["critically_staggered"],
            "engagementAgi": p["engagement_agi"],
            "controlEffective": self.effective_control(p),
            "controlOverridden": p["control_overridden"],
            "stats": dict(p["stats"]),
            "extraStats": dict(p["extra_stats"]),
        }

    def reset_episode(self) -> Dict[str, Any]:
        self.episode_gen_id += 1
        self.seen_hits.clear()
        self.seen_seqs.clear()
        self.golems.clear()
        self.circles.clear()
        self.judgment_log.clear()
        for p in self.players.values():
            p["hp"] = p["max_hp"]
            p["defense"] = p["max_defense"]
            p["defense_exhausted"] = False
            p["stamina"] = p["max_stamina"]
            p["speed_gear"] = 0
            p["power_gear"] = 0
            p["buffered_speed_gear"] = None
            p["buffered_power_gear"] = None
            p["buffer_remaining_ticks"] = 0
            p["swing_lock_ticks"] = 0
            p["cross_counter_ticks"] = 0
            p["stagger"] = 0.0
            p["critically_staggered"] = False
            p["engagement_agi"] = None
        return {"episodeGenId": self.episode_gen_id, "reset": True}
