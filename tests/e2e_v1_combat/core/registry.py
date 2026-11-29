# -*- coding: utf-8 -*-
"""Test discovery and 41-feature quota completeness enforcement."""

from __future__ import annotations

import importlib.util
import sys
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Set

from .models import (
    ContractError,
    FEATURE_CATALOG,
    RegistryValidationReport,
    TestCase,
    Tier,
)

MIN_TIER1_PER_FEATURE = 5
MIN_TIER2_PER_FEATURE = 5
MIN_TIER3_TOTAL = 41
MIN_TIER4_TOTAL = 21
MIN_TIER4_VISUAL_RUBRIC = 6


class TestRegistry:
    """Registry collecting TestCase objects from cases/test_*.py modules."""

    def __init__(self) -> None:
        self._cases: Dict[str, TestCase] = {}

    @property
    def cases(self) -> List[TestCase]:
        return sorted(self._cases.values(), key=lambda c: (int(c.tier), c.test_id))

    def register(self, case: TestCase) -> None:
        if not isinstance(case, TestCase):
            raise ContractError(f"Expected TestCase instance, got {type(case).__name__}")
        if case.test_id in self._cases:
            raise ContractError(f"Duplicate test_id registered: {case.test_id}")
        self._cases[case.test_id] = case

    def register_many(self, cases: Iterable[TestCase]) -> None:
        for case in cases:
            self.register(case)

    def discover(self, cases_dir: Path) -> List[str]:
        """Discover and load cases/test_*.py modules with bytecode writing disabled."""
        if not cases_dir.is_dir():
            raise ContractError(f"Test cases directory not found: {cases_dir}")

        loaded_modules: List[str] = []
        prev_dont_write = sys.dont_write_bytecode
        sys.dont_write_bytecode = True
        try:
            for mod_path in sorted(cases_dir.glob("test_*.py")):
                mod_name = f"e2e_v1_combat_cases.{mod_path.stem}"
                spec = importlib.util.spec_from_file_location(mod_name, str(mod_path))
                if spec is None or spec.loader is None:
                    raise ContractError(f"Unable to load test module: {mod_path}")
                mod = importlib.util.module_from_spec(spec)
                spec.loader.exec_module(mod)
                has_fn = hasattr(mod, "register_tests") and callable(mod.register_tests)
                has_list = hasattr(mod, "TEST_CASES")
                if not has_fn and not has_list:
                    raise ContractError(
                        f"Module {mod_path.name} must define register_tests(registry) or TEST_CASES"
                    )
                if has_fn:
                    mod.register_tests(self)
                if has_list:
                    self.register_many(getattr(mod, "TEST_CASES"))
                loaded_modules.append(mod_path.name)
        finally:
            sys.dont_write_bytecode = prev_dont_write

        return loaded_modules

    def validate_completeness(self, allow_partial: bool = False) -> RegistryValidationReport:
        per_feature_t1: Dict[str, int] = {fid: 0 for fid in FEATURE_CATALOG}
        per_feature_t2: Dict[str, int] = {fid: 0 for fid in FEATURE_CATALOG}
        covered: Set[str] = set()
        tier_counts: Dict[int, int] = {1: 0, 2: 0, 3: 0, 4: 0}
        visual_rubric_t4 = 0

        for tc in self._cases.values():
            tier_counts[int(tc.tier)] = tier_counts.get(int(tc.tier), 0) + 1
            for fid in tc.feature_ids:
                covered.add(fid)
                if tc.tier == Tier.TIER1:
                    per_feature_t1[fid] += 1
                elif tc.tier == Tier.TIER2:
                    per_feature_t2[fid] += 1
            if tc.tier == Tier.TIER4 and (
                "visual_rubric" in tc.tags or tc.test_id.startswith("T4-VIS-")
            ):
                visual_rubric_t4 += 1

        missing_features = sorted(fid for fid in FEATURE_CATALOG if fid not in covered)
        errors: List[str] = []

        if not self._cases:
            errors.append("No test cases registered")

        for fid in FEATURE_CATALOG:
            if per_feature_t1[fid] < MIN_TIER1_PER_FEATURE:
                errors.append(
                    f"Feature {fid} Tier 1 count {per_feature_t1[fid]} < {MIN_TIER1_PER_FEATURE}"
                )
            if per_feature_t2[fid] < MIN_TIER2_PER_FEATURE:
                errors.append(
                    f"Feature {fid} Tier 2 count {per_feature_t2[fid]} < {MIN_TIER2_PER_FEATURE}"
                )
        if tier_counts[3] < MIN_TIER3_TOTAL:
            errors.append(f"Tier 3 pairwise count {tier_counts[3]} < {MIN_TIER3_TOTAL}")
        if tier_counts[4] < MIN_TIER4_TOTAL:
            errors.append(f"Tier 4 workload count {tier_counts[4]} < {MIN_TIER4_TOTAL}")
        if visual_rubric_t4 < MIN_TIER4_VISUAL_RUBRIC:
            errors.append(
                f"Tier 4 visual_rubric count {visual_rubric_t4} < {MIN_TIER4_VISUAL_RUBRIC}"
            )

        passed = len(errors) == 0 if not allow_partial else len(self._cases) > 0
        report = RegistryValidationReport(
            passed=passed,
            allow_partial=allow_partial,
            total_registered=len(self._cases),
            covered_features=sorted(covered),
            missing_features=missing_features,
            per_feature_tier1=per_feature_t1,
            per_feature_tier2=per_feature_t2,
            tier_counts=tier_counts,
            visual_rubric_tier4_count=visual_rubric_t4,
            errors=errors,
        )

        if not allow_partial and errors:
            summary = "; ".join(errors[:6])
            more = f" (+{len(errors) - 6} more)" if len(errors) > 6 else ""
            raise ContractError(f"Suite completeness check failed: {summary}{more}")
        if allow_partial and not self._cases:
            raise ContractError("Suite completeness check failed: 0 test cases registered")

        return report

    def select(
        self,
        tier: Optional[Tier] = None,
        features: Optional[Set[str]] = None,
    ) -> List[TestCase]:
        if features:
            unknown = sorted(f for f in features if f not in FEATURE_CATALOG)
            if unknown:
                raise ContractError(f"Unknown feature filter(s): {unknown}")
        selected: List[TestCase] = []
        for tc in self.cases:
            if tier is not None and tc.tier != tier:
                continue
            if features and not (set(tc.feature_ids) & features):
                continue
            selected.append(tc)
        return selected
