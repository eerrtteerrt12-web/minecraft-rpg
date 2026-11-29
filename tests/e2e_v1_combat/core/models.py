# -*- coding: utf-8 -*-
"""Data models, 41-feature catalog, verdicts, and rubric report schemas."""

from __future__ import annotations

from dataclasses import dataclass, field
from enum import Enum, IntEnum
from typing import TYPE_CHECKING, Any, Callable, Dict, List, Optional, Tuple

if TYPE_CHECKING:
    from .adapter import CombatV1Adapter


class Tier(IntEnum):
    TIER1 = 1  # Feature / Happy-Path
    TIER2 = 2  # Category-Partition, BVA & Negative
    TIER3 = 3  # Cross-Feature Pairwise
    TIER4 = 4  # Real-World Workload & Visual Rubric


class Verdict(str, Enum):
    PASS = "PASS"
    FAIL = "FAIL"
    BLOCKED_UNIMPLEMENTED = "BLOCKED_UNIMPLEMENTED"
    ERROR = "ERROR"
    SKIP = "SKIP"


class ContractError(Exception):
    """Raised on invalid test registration, unknown features, or incomplete suite."""


@dataclass(frozen=True)
class FeatureSpec:
    feature_id: str
    group: str
    title: str
    e2e_milestones: Tuple[str, ...]
    impl_milestones: Tuple[str, ...]


_RAW_FEATURES: Tuple[Tuple[str, str, str, Tuple[str, ...], Tuple[str, ...]], ...] = (
    ("A1", "A", "Independent Full-Body Joint Schema & Shared Motion Data", ("E2E-1", "E2E-2"), ("M1",)),
    ("A2", "A", "Server Blade Sweep & Body Volume Hit Detection", ("E2E-2",), ("M3",)),
    ("A3", "A", "Single-Path Damage Routing & Double-Apply Guard", ("E2E-2",), ("M3",)),
    ("A4", "A", "Client-Server Sync & Stage 2 Validation Harness", ("E2E-1", "E2E-2"), ("M1",)),
    ("A5", "A", "Combat Mode Draw/Sheathe & Camera", ("E2E-2",), ("M3",)),
    ("B1", "B", "Speed Gear & Power Gear (0-3) + Shared Stamina", ("E2E-2",), ("M3",)),
    ("B2", "B", "Gear Keybindings (Key/Wheel/Side Buttons) & ~0.2s Buffer", ("E2E-2",), ("M3",)),
    ("B3", "B", "Directional Movement, Variable Jump, Dash & dash<->jump", ("E2E-2",), ("M3",)),
    ("B4", "B", "Real-Time Mouse-Curved Basic Slash & 6 Movement Attacks", ("E2E-2",), ("M3",)),
    ("B5", "B", "Fast Thrust (빠른 찌르기)", ("E2E-2",), ("M3",)),
    ("B6", "B", "Straight Base Skill & Control Curved Derivative (0.5-1.0s)", ("E2E-2",), ("M3",)),
    ("B7", "B", "9-Stat System & Control Formula (extraStats Isolation)", ("E2E-2",), ("M3",)),
    ("C1", "C", "Unified Defense Pool & Body-Part Vitals (HEAD/TORSO/LIMBS)", ("E2E-2",), ("M3",)),
    ("C2", "C", "Same-Input Blade Parry, Graze, Equal Clash, Power Overwhelm", ("E2E-2",), ("M3",)),
    ("C3", "C", "Deflect, Mutual Hit & Cross Counter + Vital Stack", ("E2E-2",), ("M3",)),
    ("C4", "C", "Stagger Accumulation & Critical Stagger", ("E2E-2",), ("M3",)),
    ("C5", "C", "Soft vs Armored Target Balance (STR vs AGI)", ("E2E-2",), ("M3",)),
    ("D1", "D", "Golem Identity, Spawning & Regression (HAMLET_IRON_GOLEM)", ("E2E-2",), ("M3",)),
    ("D2", "D", "Repeatable Golem Patterns (4+ & Weaponed Variant)", ("E2E-2",), ("M3",)),
    ("D3", "D", "3D Designed-Trajectory Telegraph & Reaction/Insight Filter", ("E2E-2",), ("M3",)),
    ("D4", "D", "Physical Auto-Dodge & Manual Dodge Priority", ("E2E-2",), ("M3",)),
    ("D5", "D", "Base-Form Dodge AI vs Curved Skill Derivative Catch", ("E2E-2",), ("M3",)),
    ("E1", "E", "Server-Controlled Articulated Humanoid PvP Opponent(s)", ("E2E-3",), ("M3",)),
    ("E2", "E", "PvP Circle, Frozen engagementAgi, Join/Leave & Ambush", ("E2E-3",), ("M3",)),
    ("E3", "E", "Observer-Specific 4-Stage PvP Insight Information Gap", ("E2E-3",), ("M3",)),
    ("E4", "E", "PvE Aggro Circle & PvP Interruption / Preservation / Resumption", ("E2E-3",), ("M3",)),
    ("E5", "E", "In-Flight Ranged/Magic PvP Hit-Time Circle Validation", ("E2E-3",), ("M3",)),
    ("F1", "F", "Bottom-Center Clustered Resource HUD & Auto-Fade", ("E2E-1", "E2E-3"), ("M4",)),
    ("F2", "F", "Scientist Geometric Lines, Rupture Cracks & Blood Vignette", ("E2E-1", "E2E-3"), ("M4",)),
    ("F3", "F", "Gear Dial/Notches (0-3) & ~0.2s Input Buffer Indicator", ("E2E-1", "E2E-3"), ("M4",)),
    ("F4", "F", "Air Refraction, Blade-Tip Silver Glint, Forge Sparks & Hitstop", ("E2E-1", "E2E-3"), ("M4",)),
    ("F5", "F", "Space-Cleaving 3D PvE Telegraph & Grayscale-Safe Symbols", ("E2E-1", "E2E-3"), ("M4",)),
    ("F6", "F", "Minimal Target Insight Callout & Separated Black-Iron V1 Menu", ("E2E-1", "E2E-3"), ("M4",)),
    ("G1", "G", "V1-1 Entry Menu, Profile Isolation & Class/Egg Regression", ("E2E-3",), ("M5",)),
    ("G2", "G", "V1-2 Player, Humanoid & Golem Stat/Option Editor + Presets", ("E2E-3",), ("M5",)),
    ("G3", "G", "V1-3 Individual Resource Resets & Atomic Episode Reset", ("E2E-3",), ("M5",)),
    ("G4", "G", "V1-4 Separated Combat Judgment Log & Solo Scenario Launcher", ("E2E-3",), ("M5",)),
    ("H1", "H", "W1 V1 Combat Training Ground (RPG 총괄-18 W1)", ("E2E-3",), ("M2",)),
    ("I1", "I", "Preservation of Archived Assets & Other Port Servers", ("E2E-3",), ("M1", "M2", "M6")),
    ("I2", "I", "Clean Shutdown, Dated Backup, Copy-First Verify & V1 Deploy", ("E2E-3",), ("M1", "M2", "M6")),
    ("I3", "I", "Staff Naming & 개발자-소통.md Recording", ("E2E-3",), ("M6",)),
)

FEATURE_CATALOG: Dict[str, FeatureSpec] = {
    fid: FeatureSpec(fid, grp, title, e2e_ms, impl_ms)
    for fid, grp, title, e2e_ms, impl_ms in _RAW_FEATURES
}


@dataclass(frozen=True)
class AdapterResponse:
    verdict: Verdict
    data: Dict[str, Any] = field(default_factory=dict)
    detail: str = ""
    evidence: Dict[str, Any] = field(default_factory=dict)

    @property
    def passed(self) -> bool:
        return self.verdict == Verdict.PASS


@dataclass(frozen=True)
class TestCase:
    test_id: str
    tier: Tier
    feature_ids: Tuple[str, ...]
    title: str
    spec_ref: str
    run: Callable[["CombatV1Adapter"], "TestResult"]
    tags: Tuple[str, ...] = ()
    negative: bool = False

    def __post_init__(self) -> None:
        if not isinstance(self.test_id, str) or not self.test_id.strip():
            raise ContractError("TestCase.test_id must be a non-empty string")
        if not isinstance(self.tier, Tier):
            try:
                object.__setattr__(self, "tier", Tier(int(self.tier)))
            except Exception as exc:
                raise ContractError(f"Invalid tier for {self.test_id}: {self.tier!r}") from exc
        if not self.feature_ids:
            raise ContractError(f"TestCase {self.test_id} must declare at least one feature_id")
        unknown = [fid for fid in self.feature_ids if fid not in FEATURE_CATALOG]
        if unknown:
            raise ContractError(f"TestCase {self.test_id} references unknown feature(s): {unknown}")
        if not isinstance(self.title, str) or not self.title.strip():
            raise ContractError(f"TestCase {self.test_id} must have a non-empty title")
        if not isinstance(self.spec_ref, str) or not self.spec_ref.strip():
            raise ContractError(f"TestCase {self.test_id} must have a non-empty spec_ref")
        if not callable(self.run):
            raise ContractError(f"TestCase {self.test_id} run must be callable")


@dataclass
class TestResult:
    test_id: str
    tier: int
    feature_ids: List[str]
    title: str
    verdict: Verdict
    detail: str
    spec_ref: str = ""
    evidence: Dict[str, Any] = field(default_factory=dict)
    duration_ms: float = 0.0

    def to_dict(self) -> Dict[str, Any]:
        return {
            "test_id": self.test_id,
            "tier": int(self.tier),
            "feature_ids": list(self.feature_ids),
            "title": self.title,
            "spec_ref": self.spec_ref,
            "verdict": self.verdict.value,
            "detail": self.detail,
            "evidence": self.evidence,
            "duration_ms": round(float(self.duration_ms), 3),
        }


@dataclass(frozen=True)
class RegistryValidationReport:
    passed: bool
    allow_partial: bool
    total_registered: int
    covered_features: List[str]
    missing_features: List[str]
    per_feature_tier1: Dict[str, int]
    per_feature_tier2: Dict[str, int]
    tier_counts: Dict[int, int]
    visual_rubric_tier4_count: int
    errors: List[str]


@dataclass(frozen=True)
class RubricCheckResult:
    check_id: str
    passed: bool
    detail: str
    metrics: Dict[str, Any] = field(default_factory=dict)

    def to_dict(self) -> Dict[str, Any]:
        return {
            "check_id": self.check_id,
            "passed": self.passed,
            "detail": self.detail,
            "metrics": self.metrics,
        }


@dataclass(frozen=True)
class RubricReport:
    scenario_id: str
    passed: bool
    checks: Tuple[RubricCheckResult, ...]
    failed_checks: Tuple[str, ...]
    image_size: Tuple[int, int]
    detail: str = ""

    def to_dict(self) -> Dict[str, Any]:
        return {
            "scenario_id": self.scenario_id,
            "passed": self.passed,
            "image_size": list(self.image_size),
            "failed_checks": list(self.failed_checks),
            "detail": self.detail,
            "checks": [c.to_dict() for c in self.checks],
        }
