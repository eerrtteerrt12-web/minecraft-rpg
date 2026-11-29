# -*- coding: utf-8 -*-
"""
Shared test helpers for E2E-3 Groups E-I (non-test_*.py so TestRegistry ignores it).
Never imports internal Java classes or mutates core/.
"""

from __future__ import annotations

import re
from pathlib import Path
from typing import Any, Dict, Iterable, List, Optional, Sequence, Tuple

from core.adapter import CombatV1Adapter, SelfTestContractAdapter
from core.contracts import DEFAULT_STAFF_NAMES
from core.models import AdapterResponse, TestResult, Verdict


def is_selftest(adapter: CombatV1Adapter) -> bool:
    return isinstance(adapter, SelfTestContractAdapter)


def make_result(
    test_id: str,
    tier: int,
    feature_ids: Sequence[str],
    title: str,
    verdict: Verdict,
    detail: str,
    spec_ref: str = "",
    evidence: Optional[Dict[str, Any]] = None,
) -> TestResult:
    return TestResult(
        test_id=test_id,
        tier=tier,
        feature_ids=list(feature_ids),
        title=title,
        verdict=verdict,
        detail=detail,
        spec_ref=spec_ref,
        evidence=dict(evidence or {}),
    )


def pass_res(
    test_id: str,
    tier: int,
    feature_ids: Sequence[str],
    title: str,
    detail: str,
    spec_ref: str = "",
    evidence: Optional[Dict[str, Any]] = None,
) -> TestResult:
    return make_result(test_id, tier, feature_ids, title, Verdict.PASS, detail, spec_ref, evidence)


def fail_res(
    test_id: str,
    tier: int,
    feature_ids: Sequence[str],
    title: str,
    detail: str,
    spec_ref: str = "",
    evidence: Optional[Dict[str, Any]] = None,
) -> TestResult:
    return make_result(test_id, tier, feature_ids, title, Verdict.FAIL, detail, spec_ref, evidence)


def propagate_failure(
    test_id: str,
    tier: int,
    feature_ids: Sequence[str],
    title: str,
    resp: AdapterResponse,
    spec_ref: str = "",
) -> TestResult:
    return make_result(
        test_id,
        tier,
        feature_ids,
        title,
        resp.verdict,
        resp.detail,
        spec_ref,
        resp.evidence or resp.data,
    )


def guard_non_blocked(
    test_id: str,
    tier: int,
    feature_ids: Sequence[str],
    title: str,
    resp: AdapterResponse,
    spec_ref: str = "",
) -> Optional[TestResult]:
    """For negative-expecting calls: propagate BLOCKED_UNIMPLEMENTED/ERROR/SKIP verbatim."""
    if resp.verdict in (Verdict.BLOCKED_UNIMPLEMENTED, Verdict.ERROR, Verdict.SKIP):
        return make_result(
            test_id,
            tier,
            feature_ids,
            title,
            resp.verdict,
            resp.detail,
            spec_ref,
            resp.evidence or resp.data,
        )
    return None


def parse_server_properties(path: Path) -> Dict[str, str]:
    out: Dict[str, str] = {}
    if not path.is_file():
        return out
    for raw in path.read_text(encoding="utf-8", errors="replace").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        out[k.strip()] = v.strip()
    return out


def parse_isekai_config_summary(path: Path) -> Dict[str, Any]:
    """Lightweight read-only YAML key extractor for IsekaiRpg config.yml without extra dependencies."""
    if not path.is_file():
        return {"exists": False}
    lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
    out: Dict[str, Any] = {"exists": True}
    section_stack: List[Tuple[int, str]] = []
    i = 0
    while i < len(lines):
        raw = lines[i]
        stripped = raw.strip()
        i += 1
        if not stripped or stripped.startswith("#"):
            continue
        indent = len(raw) - len(raw.lstrip(" "))
        while section_stack and section_stack[-1][0] >= indent:
            section_stack.pop()
        if stripped.startswith("- "):
            continue
        if ":" not in stripped:
            continue
        key, val = stripped.split(":", 1)
        key = key.strip()
        val = val.strip()
        full_key = ".".join([s[1] for s in section_stack] + [key])
        if not val:
            section_stack.append((indent, key))
            # Check for YAML list items on subsequent lines (e.g., center: \n - 794.5)
            items: List[str] = []
            j = i
            while j < len(lines):
                nxt = lines[j]
                nxt_s = nxt.strip()
                nxt_ind = len(nxt) - len(nxt.lstrip(" "))
                if not nxt_s or nxt_s.startswith("#"):
                    j += 1
                    continue
                if nxt_ind >= indent and nxt_s.startswith("- "):
                    items.append(nxt_s[2:].strip())
                    j += 1
                else:
                    break
            if items:
                out[full_key] = items
        else:
            if (val.startswith("'") and val.endswith("'")) or (val.startswith('"') and val.endswith('"')):
                val = val[1:-1]
            if val.lower() == "true":
                out[full_key] = True
            elif val.lower() == "false":
                out[full_key] = False
            else:
                out[full_key] = val
    return out


_SECTION_RE = re.compile(r"^### \[RPG 총괄-(\d+)\](.*)$", re.MULTILINE)
_VALID_STATES = ("대기", "진행 중", "막힘", "확인 필요", "완료")
_ENV_TAG_TOKENS = (
    "25567",
    "25649",
    "25568",
    "world_three_continents_outline",
    "world_three_continents_v2",
)
_EVIDENCE_RE = re.compile(
    r"(?:[A-Za-z0-9_.\-/\\]+\.(?:log|json|png|jpg|jpeg|mp4|jar|yml|yaml|md|txt|csv)\b"
    r"|(?:work|plugins|plugin|logs|backups|screenshots)[/\\][A-Za-z0-9_.\-/\\]+"
    r"|(?:sha[-_]?256\s*[:=]\s*[0-9a-fA-F]{8,64}\b)"
    r"|\b[0-9a-fA-F]{16,64}\b)",
    re.IGNORECASE,
)


def extract_comm_sections(text: str) -> Dict[str, str]:
    """Return mapping of section id (e.g. '16', '18', '19') -> section body."""
    matches = list(_SECTION_RE.finditer(text))
    sections: Dict[str, str] = {}
    for idx, m in enumerate(matches):
        sec_id = m.group(1)
        start = m.start()
        end = matches[idx + 1].start() if idx + 1 < len(matches) else len(text)
        sections[sec_id] = text[start:end]
    return sections


def parse_section_status(section_text: str) -> Optional[str]:
    for line in section_text.splitlines()[1:6]:
        s = line.strip()
        if s.startswith("- "):
            head = s[2:].split("|", 1)[0].strip()
            if head in _VALID_STATES:
                return head
    return None


def validate_comm_doc(
    text: str,
    *,
    required_staff: Iterable[str] = DEFAULT_STAFF_NAMES,
    required_sections: Iterable[str] = ("16", "18", "19"),
    require_completed_evidence: bool = False,
) -> Tuple[bool, List[str], Dict[str, Any]]:
    errors: List[str] = []
    missing_staff = [s for s in required_staff if s not in text]
    if missing_staff:
        errors.append(f"Missing fixed staff names: {missing_staff}")

    sections = extract_comm_sections(text)
    missing_secs = [sid for sid in required_sections if sid not in sections]
    if missing_secs:
        errors.append(f"Missing sections: {[f'RPG 총괄-{s}' for s in missing_secs]}")

    statuses: Dict[str, Optional[str]] = {}
    for sid in required_sections:
        if sid not in sections:
            continue
        body = sections[sid]
        st = parse_section_status(body)
        statuses[sid] = st
        if st is None:
            errors.append(f"Section RPG 총괄-{sid} missing valid status ({_VALID_STATES})")
        if st == "완료":
            has_evidence_path = bool(_EVIDENCE_RE.search(body))
            has_env_tag = any(port in body for port in _ENV_TAG_TOKENS)
            if not has_evidence_path:
                errors.append(f"Section RPG 총괄-{sid} marked '완료' without evidence log/screenshot/build path")
            if not has_env_tag:
                errors.append(f"Section RPG 총괄-{sid} marked '완료' without port/world environment tag")
        elif require_completed_evidence:
            errors.append(f"Section RPG 총괄-{sid} status is '{st}', not '완료'")

    if not all(s in text for s in _VALID_STATES):
        errors.append("Document missing one or more mandatory reporting states (대기|진행 중|막힘|확인 필요|완료)")

    return (len(errors) == 0), errors, {"statuses": statuses, "missing_staff": missing_staff, "missing_sections": missing_secs}
