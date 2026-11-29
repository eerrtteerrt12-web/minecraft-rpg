# -*- coding: utf-8 -*-
"""
Opaque-box validators for F1 (Master World & Lore Design), F2 (Combat-Terrain & Survival Synergy),
F3 (Doc Reconciliation & Dungeon Re-design), and F13 (Developer Communication & Non-Conflict Preservation).
"""

import re
from pathlib import Path
from typing import Dict, List, Optional, Tuple

from conftest_v2 import (
    BASELINE_TICKET_ANCHORS,
    BASELINE_TICKET_IDS,
    DEFAULT_PROJECT_ROOT,
    EXPECTED_FIXED_ROLES,
    MAPS_1ST_PASS_MANIFEST,
    OUTLINE_DEV_MANIFEST,
    TESTS_E2E_MANIFEST,
    WORK_RPG9_QA_EXPECTED_COUNT,
    WORK_RPG9_QA_MANIFEST,
    file_sha256,
    load_legacy_module,
)


def _ok(details: Optional[dict] = None) -> dict:
    return {"passed": True, "errors": [], "details": details or {}}


def _fail(errors: List[str], details: Optional[dict] = None) -> dict:
    return {"passed": False, "errors": list(errors), "details": details or {}}


def _read_text(path: Path) -> Tuple[Optional[str], Optional[str]]:
    if not path.is_file():
        return None, f"Missing file: {path}"
    try:
        return path.read_text(encoding="utf-8"), None
    except Exception as exc:
        return None, f"Unreadable UTF-8 file {path}: {exc}"


def find_placeholders(text: str, project_root: Optional[Path] = None) -> List[Tuple[int, str, str]]:
    legacy = load_legacy_module("doc_validators", project_root)
    hits: List[Tuple[int, str, str]] = []
    for idx, line in enumerate(text.splitlines(), 1):
        for pat in legacy.PLACEHOLDER_PATTERNS:
            m = pat.search(line)
            if m:
                hits.append((idx, m.group(0), line.strip()[:100]))
                break
    return hits


def _extract_h2_block(text: str, keywords: Tuple[str, ...]) -> str:
    """Return all H2 sections whose heading contains any of keywords."""
    sections = []
    cur_title = ""
    cur_lines: List[str] = []
    in_fence = False
    for line in text.splitlines():
        s = line.strip()
        if s.startswith("```"):
            in_fence = not in_fence
        if not in_fence and s.startswith("## ") and not s.startswith("### "):
            if cur_title and any(k.lower() in cur_title.lower() for k in keywords):
                sections.append(cur_title + "\n" + "\n".join(cur_lines))
            cur_title = s[3:].strip()
            cur_lines = []
        else:
            cur_lines.append(line)
    if cur_title and any(k.lower() in cur_title.lower() for k in keywords):
        sections.append(cur_title + "\n" + "\n".join(cur_lines))
    return "\n".join(sections)


def _extract_h3_or_h2_block(text: str, keywords: Tuple[str, ...]) -> str:
    """
    Extract matching ### subsections and any matching ## sections that have
    no matching ### children inside them (preserving ### 5.1 vs ### 5.2 isolation
    under ## 5., while never ignoring a standalone ## section).
    """
    kw_lows = tuple(k.lower() for k in keywords)

    def _matches(heading: str) -> bool:
        hl = heading.lower()
        return any(k in hl for k in kw_lows)

    sections: List[str] = []
    cur_h2_title: Optional[str] = None
    cur_h2_all_lines: List[str] = []
    cur_h2_has_matching_h3 = False

    cur_h3_title: Optional[str] = None
    cur_h3_lines: List[str] = []

    def _flush_h3() -> None:
        nonlocal cur_h3_title, cur_h3_lines, cur_h2_has_matching_h3
        if cur_h3_title is not None and _matches(cur_h3_title):
            sections.append(cur_h3_title[4:].strip() + "\n" + "\n".join(cur_h3_lines))
            cur_h2_has_matching_h3 = True
        cur_h3_title = None
        cur_h3_lines = []

    def _flush_h2() -> None:
        nonlocal cur_h2_title, cur_h2_all_lines, cur_h2_has_matching_h3
        _flush_h3()
        if cur_h2_title is not None and not cur_h2_has_matching_h3 and _matches(cur_h2_title):
            sections.append(cur_h2_title[3:].strip() + "\n" + "\n".join(cur_h2_all_lines))
        cur_h2_title = None
        cur_h2_all_lines = []
        cur_h2_has_matching_h3 = False

    in_fence = False
    for line in text.splitlines():
        s = line.strip()
        if s.startswith("```"):
            in_fence = not in_fence
        if not in_fence and s.startswith("## ") and not s.startswith("### "):
            _flush_h2()
            cur_h2_title = s
            cur_h2_all_lines = []
            cur_h2_has_matching_h3 = False
        elif not in_fence and s.startswith("### "):
            _flush_h3()
            cur_h3_title = s
            cur_h3_lines = []
            if cur_h2_title is not None:
                cur_h2_all_lines.append(line)
        else:
            if cur_h3_title is not None:
                cur_h3_lines.append(line)
            if cur_h2_title is not None:
                cur_h2_all_lines.append(line)

    _flush_h2()
    return "\n".join(sections)


# ---------------------------------------------------------------------------
# Feature F1: Master World & Lore Design
# ---------------------------------------------------------------------------

def check_master_doc_exists_and_placeholders(
    master_path: Path, min_chars: int = 4000, legacy_root: Optional[Path] = None
) -> dict:
    text, err = _read_text(master_path)
    if err:
        return _fail([err])
    errors: List[str] = []
    if len(text.strip()) < min_chars:
        errors.append(f"Master design doc too short: {len(text.strip())} < {min_chars} chars")
    ph = find_placeholders(text, legacy_root)
    if ph:
        for ln, tok, excerpt in ph[:10]:
            errors.append(f"Unresolved placeholder '{tok}' at line {ln}: {excerpt}")
    return _fail(errors, {"length": len(text.strip())}) if errors else _ok({"length": len(text.strip())})


def check_master_continents_scale_ocean(master_path: Path) -> dict:
    text, err = _read_text(master_path)
    if err:
        return _fail([err])
    errors: List[str] = []
    low = text.lower()
    if not (("솔라리스" in text or "solaris" in low) and ("카엘룸" in text or "caelum" in low) and ("애쉬벨" in text or "ashveil" in low)):
        errors.append("Master doc missing one or more continent names (Solaris, Caelum, Ashveil)")
    if not (("1800" in text or "1,800" in text) and ("1280" in text or "1,280" in text)):
        errors.append("Master doc missing 1800x1280 canvas specification")
    if "1:32" not in text:
        errors.append("Master doc missing 1:32 scale specification")
    if not ("-64" in text and "319" in text and ("62" in text)):
        errors.append("Master doc missing Y=-64..319 or SEA=62 specification")
    if not re.search(r"3[56],?\d{3}|3\.[56]만", text):
        errors.append("Master doc missing Solaris 35,000~36,000 block E-W road target")
    if not any(tok in text for tok in ("6,000", "6000", "6천")):
        errors.append("Master doc missing ~6,000-block Open Ocean specification")
    for kw in ("폭풍", "암초", "해류"):
        if kw not in text:
            errors.append(f"Master doc missing Open Ocean hazard rationale keyword: '{kw}'")
    return _fail(errors) if errors else _ok()


def check_master_seven_kingdoms(master_path: Path) -> dict:
    text, err = _read_text(master_path)
    if err:
        return _fail([err])
    errors: List[str] = []
    missing_k = [f"K0{i}" for i in range(1, 8) if f"K0{i}" not in text]
    if missing_k:
        errors.append(f"Incomplete 7-kingdom roster; missing: {missing_k}")
    for role in ("해안", "중앙", "신성", "모험가", "상인", "마법사", "이종족"):
        if role not in text:
            errors.append(f"Missing canonical kingdom role: '{role}'")
    for fac in ("발렌티아", "오르덴", "바르카", "드라켄가드", "에테르"):
        if fac not in text:
            errors.append(f"Missing reconciled legacy faction name: '{fac}'")
    if not any(tok in text.lower() for tok in ("스칼-킨", "스칼킨", "skalkin")):
        errors.append("Missing reconciled legacy faction name: '스칼-킨' / 'skalkin'")
    if not any(b in text for b in ("산맥", "대하", "협곡", "늪")):
        errors.append("Missing natural barrier border specification (산맥/대하/협곡/늪)")
    return _fail(errors) if errors else _ok()


def check_master_wilds_and_wonders(master_path: Path) -> dict:
    text, err = _read_text(master_path)
    if err:
        return _fail([err])
    errors: List[str] = []
    for wild in ("거대 늪지대", "부패 늪지대", "천둥의 산", "언데드 평야"):
        if wild not in text:
            errors.append(f"Missing Solaris canonical wild: '{wild}'")
    if "유흥" not in text and "등잔가" not in text:
        errors.append("Missing Solaris Entertainment District / 등잔가 wild")

    # Count distinct original natural wonders from structured wonder rows, headings, or descriptive bullets (never bare W01 tokens)
    wonder_sec = _extract_h2_block(text, ("비경", "wonder"))
    search_blob = wonder_sec if wonder_sec.strip() else text

    wonder_bullets = [
        ln for ln in search_blob.splitlines()
        if re.match(r"^\s*(?:\d+\.|[-*])\s+.*(?:\bW0?\d+\b|wonder-)", ln)
        and len(re.sub(r"^\s*(?:\d+\.|[-*])\s+", "", ln).strip()) >= 20
        and any(k in ln for k in ("유리화", "수정", "거목", "염호", "침몰", "폭포", "대균열", "심림", "백색", "현무암", "간헐천", "자철", "거울", "wonder-", "—", "–", ":"))
    ]
    wonder_rows = [
        ln for ln in search_blob.splitlines()
        if ln.strip().startswith("|")
        and not re.match(r"^\|\s*:?-{2,}", ln.strip())
        and not re.match(r"^\|\s*(?:#|id|번호|비경\s*명칭|구분)\s*\|", ln.strip(), re.I)
        and any(k in ln for k in ("유리화", "수정", "거목", "염호", "침몰", "폭포", "대균열", "심림", "백색", "비경", "W0", "wonder-"))
    ]
    wonder_headings = re.findall(r"^###\s+.*(?:비경|W0?\d+|유리화|수정|거목|염호|폭포|균열|심림).*$", search_blob, re.M)
    known_names = [
        n for n in (
            "유리화 대균열", "수정 폭포", "태고 거목", "백색 염호",
            "현무암", "간헐천", "침몰 유적", "공명 석림", "심연 협곡", "성좌"
        ) if n in search_blob
    ]
    count = max(len(wonder_bullets), len(wonder_rows), len(wonder_headings), len(known_names))
    if count < 6:
        errors.append(f"Insufficient original natural wonders documented: {count} < 6")
    return _fail(errors, {"wonder_count": count}) if errors else _ok({"wonder_count": count})


def check_master_caelum_and_ashveil(master_path: Path) -> dict:
    text, err = _read_text(master_path)
    if err:
        return _fail([err])
    errors: List[str] = []
    caelum_sec = _extract_h3_or_h2_block(text, ("카엘룸", "caelum", "두 번째 대륙"))
    c_blob = caelum_sec if caelum_sec.strip() else text
    for kw in ("열대", "칼데라", "고원", "협곡", "빙벽"):
        if kw not in c_blob:
            errors.append(f"Caelum N-S zone progression missing '{kw}'")
    if not ("사망 카운터" in text or "death counter" in text.lower()):
        errors.append("Caelum missing Death Counter sanctum")
    if "닻" not in text:
        errors.append("Caelum missing ancient anchor ruin ('닻')")
    if "천사" not in text or not ("3" in c_blob or "셋" in c_blob or "세 곳" in c_blob):
        errors.append("Caelum missing 3 Angel sanctuaries specification")

    ash_sec = _extract_h3_or_h2_block(text, ("애쉬벨", "ashveil", "멸망 대륙"))
    a_blob = ash_sec if ash_sec.strip() else text
    if not any(k in a_blob for k in ("초록", "초원", "풀밭", "에메랄드")):
        errors.append("Ashveil missing emerald green grassy plains specification")
    if "절벽" not in a_blob:
        errors.append("Ashveil missing sheer coastal cliff isolation")
    has_mirror_lake = ("거울 호수" in a_blob or "거울호수" in a_blob)
    if not has_mirror_lake and ("거울 호수" in text or "거울호수" in text):
        if re.search(r"(?:비경\s*W0?7|W0?7)", a_blob, re.I) or re.search(
            r"(?:애쉬벨|ashveil).{0,250}거울\s*호수|거울\s*호수.{0,250}(?:애쉬벨|ashveil)",
            text,
            re.I | re.S,
        ):
            has_mirror_lake = True
    if not has_mirror_lake:
        errors.append("Ashveil missing mirror lakes specification")
    if "첫 시험장" not in text or not any(k in a_blob for k in ("기하학", "격자", "동심원")):
        errors.append("Ashveil missing subtle geometric first-testbed traces")

    # Reject Ashveil snow/polar regression: check lines in Ashveil section mentioning snow/ice/설원/빙하
    # without explicit negation or explicit zero-count pattern (never match bare digit "0").
    neg_markers = ("없", "제외", "금지", "아닌", "비설원", "zero", "no snow", "no ice", "never", "불허", "배제", "불가", "미존재")
    zero_snow_re = re.compile(
        r"(?:^|[^\d.])0\s*(?:칸|블록|px|frost|snow|ice|%)"
        r"|frost(?:_mask)?\s*[=:]\s*0\b"
        r"|눈[·\s과]*얼음\s*0",
        re.I,
    )
    for line in a_blob.splitlines():
        l_low = re.sub(r"(?:기존|이전|구)\s*설원\s*초안", "", line.lower())
        if any(tok in l_low for tok in ("설원", "빙하", "만년설", "빙설", "동토", "snow", "ice", "눈으로 덮", "눈과 얼음")):
            if not any(neg in l_low for neg in neg_markers) and not zero_snow_re.search(l_low):
                errors.append(f"Ashveil frost/polar regression detected in line: '{line.strip()[:90]}'")
                break
    return _fail(errors) if errors else _ok()


def check_master_lore_and_death_counter(master_path: Path) -> dict:
    text, err = _read_text(master_path)
    if err:
        return _fail([err])
    errors: List[str] = []
    low = text.lower()
    if not ("제로스" in text or "zeros" in low):
        errors.append("Missing scientist Zeros Valen")
    if not ("세라" in text or "sera" in low):
        errors.append("Missing scientist Sera Arclight")
    if "기계문명" not in text and "기계 문명" not in text:
        errors.append("Missing ancient machine civilization ('옛 기계문명') reset lore")
    if "dimensional_anchor_core" not in text and "차원 닻" not in text:
        errors.append("Missing dimensional_anchor_core / 차원 닻 lore")
    if not ("음성" in text and "간판" in text and "원문" in text):
        errors.append("Missing voice-only translation vs untranslated signs/books/devices rule")
    if not ("10,000" in text or "10000" in text):
        errors.append("Missing Death Counter threshold 10,000")
    if "슬라임" not in text and "SLIME" not in text:
        errors.append("Missing SLIME exclusion from Death Counter")
    if "7" not in text or "부식" not in text:
        errors.append("Missing 7 Angels / Corrosion lore")
    for tok in ("mycelium", "soul_soil", "blackstone"):
        if tok not in low:
            errors.append(f"Missing 3-stage Corrosion block '{tok}'")
    if not ("STAY" in text and "RETURN" in text and "worldClosedToNewPlayers" in text):
        errors.append("Missing STAY/RETURN/worldClosedToNewPlayers loop closure")

    # Reject Death Counter denominator leak in device display (e.g., "[ 004,312 / 10,000 ]" or "42 / 10,000")
    # without matching negated rule statements like "`/ 10,000` 분모 표기 금지".
    denom_re = re.compile(r"\[\s*\d[\d,\s]{0,12}/\s*10,?000\s*\]|\b\d{1,6}\s*/\s*10,?000\b")
    for line in text.splitlines():
        if denom_re.search(line):
            if not any(neg in line for neg in ("금지", "불가", "없", "제거", "표시하지 않", "표기하지 않", "출력하지 않", "않는")):
                errors.append(f"Forbidden Death Counter denominator leak in display: '{line.strip()[:80]}'")
                break
    return _fail(errors) if errors else _ok()


def check_master_world_bounds_and_dungeons(master_path: Path) -> dict:
    text, err = _read_text(master_path)
    if err:
        return _fail([err])
    errors: List[str] = []
    if not (("1800" in text or "1,800" in text) and ("1280" in text or "1,280" in text)):
        errors.append("Master doc missing world coordinate bounds [0, 1800) x [0, 1280)")
    for tier in ("OVERRANK", "SSS", "SS"):
        if tier not in text:
            errors.append(f"Master doc missing dungeon tier '{tier}'")
    return _fail(errors) if errors else _ok()


# ---------------------------------------------------------------------------
# Feature F2: Combat-Terrain & Survival Synergy
# ---------------------------------------------------------------------------

def check_nine_stats_and_gears(combat_path: Path, master_path: Path, design_path: Path) -> dict:
    blobs = []
    errors: List[str] = []
    for p in (combat_path, master_path, design_path):
        t, err = _read_text(p)
        if err:
            errors.append(err)
        else:
            blobs.append(t)
    if errors:
        return _fail(errors)
    combined = "\n".join(blobs)
    required_stats = [
        ("민첩", "AGI"),
        ("힘", "STR"),
        ("체력", "VIT"),
        ("반응속도", "Reaction"),
        ("손재주", "DEX"),
        ("통제력", "Control"),
        ("통찰력", "Insight"),
        ("방어도", "DEF"),
        ("마나", "MANA"),
    ]
    # Specifically require master_path + design_path (not just combat_path) to reflect the 9-stat upgrade
    m_d_blob = blobs[1] + "\n" + blobs[2]
    for ko, en in required_stats:
        if ko not in blobs[0] and en not in blobs[0]:
            errors.append(f"Combat outline missing stat {ko}/{en}")
        if ko not in m_d_blob and en not in m_d_blob:
            errors.append(f"v2 Master/Design docs missing upgraded stat {ko}/{en}")
    if "속도 기어" not in m_d_blob or "힘 기어" not in m_d_blob:
        errors.append("v2 Master/Design docs missing Speed/Power Gear ('속도 기어'/'힘 기어') sync")
    if "스태미나" not in m_d_blob and "stamina" not in m_d_blob.lower():
        errors.append("v2 Master/Design docs missing shared Stamina pool")
    return _fail(errors) if errors else _ok()


def check_dash_jump_terrain_synergy(master_path: Path, combat_path: Path) -> dict:
    m_text, err1 = _read_text(master_path)
    c_text, err2 = _read_text(combat_path)
    if err1 or err2:
        return _fail([e for e in (err1, err2) if e])
    errors: List[str] = []
    if "대시" not in m_text or "점프" not in m_text:
        errors.append("Master design doc missing dash/jump ('대시'/'점프') terrain synergy")
    if not any(k in m_text for k in ("단차", "고저차", "절벽", "계단", "협곡")):
        errors.append("Master design doc missing vertical terrain geometry link for dash/jump")
    if not any(k in c_text for k in ("대시", "점프")):
        errors.append("Combat outline missing dash/jump")
    return _fail(errors) if errors else _ok()


def check_telegraphs_sightlines_autododge(
    master_path: Path, combat_path: Path, estimate_path: Path
) -> dict:
    texts = {}
    errors: List[str] = []
    for key, p in (("master", master_path), ("combat", combat_path), ("estimate", estimate_path)):
        t, e = _read_text(p)
        if e:
            errors.append(e)
        else:
            texts[key] = t
    if errors:
        return _fail(errors)
    m_text = texts["master"]
    c_text = texts["combat"]
    if not ("예고" in m_text and ("시야" in m_text or "시점" in m_text)):
        errors.append("Master doc missing 3D telegraph / sightline coupling")
    if "자동 회피" not in m_text:
        errors.append("Master doc missing auto-dodge ('자동 회피') terrain coupling")
    for bound_kw in ("벽", "공중", "스태미나"):
        if bound_kw not in m_text or bound_kw not in c_text:
            errors.append(f"Auto-dodge physical boundary '{bound_kw}' missing in master or combat doc")
    return _fail(errors) if errors else _ok()


def check_insight_exploration_coupling(master_path: Path, combat_path: Path) -> dict:
    m_text, err1 = _read_text(master_path)
    c_text, err2 = _read_text(combat_path)
    if err1 or err2:
        return _fail([e for e in (err1, err2) if e])
    errors: List[str] = []
    if "통찰력" not in m_text and "Insight" not in m_text:
        errors.append("Master doc missing Insight ('통찰력') world/wonder coupling")
    if not any(k in m_text for k in ("단서", "퍼즐", "장치", "도감")):
        errors.append("Master doc missing Insight non-combat exploration role (단서/퍼즐/장치/도감)")
    if "통찰력" not in c_text:
        errors.append("Combat outline missing Insight")
    return _fail(errors) if errors else _ok()


def check_human_condition_terrain_coupling(master_path: Path, design_path: Path) -> dict:
    m_text, err1 = _read_text(master_path)
    d_text, err2 = _read_text(design_path)
    if err1 or err2:
        return _fail([e for e in (err1, err2) if e])
    errors: List[str] = []
    m_low = m_text.lower()
    if not (("수분" in m_text or "hydration" in m_low) and ("피로" in m_text or "fatigue" in m_low)):
        errors.append("Master doc missing HumanCondition hydration/fatigue terrain coupling")
    if not ("포만" in m_text or "hunger" in m_low or "wellfed" in m_low):
        errors.append("Master doc missing hunger/wellFedSeconds rest coupling")
    if not any(k in m_text for k in ("담수", "강", "호수", "오아시스", "수계")) or not any(k in m_text for k in ("정착지", "야영", "휴식")):
        errors.append("Master doc missing freshwater replenishment or campsite/settlement rest coupling")
    for tok in ("hydration", "fatigue", "wellFedSeconds"):
        if tok not in d_text and tok.lower() not in d_text.lower():
            errors.append(f"Design doc missing HumanCondition symbol '{tok}'")
    return _fail(errors) if errors else _ok()


_UNARMORED_POST_NEG_RE = re.compile(
    r"^`?\s*(?:\s*대신\b|[^.;,\n]{0,35}(?:가\s*아니라|이\s*아니라|등이\s*아니라|금지|제외|사용하지\s*않|폐기|아닌|금함|불가|deprecated|forbidden|removed|prohibited))",
    re.I,
)
_UNARMORED_PRE_NEG_RE = re.compile(
    r"(?:not|never|avoid|deprecated|instead\s+of|rather\s+than|replace)\s+(?:use\s+|using\s+)?`?$",
    re.I,
)


def _has_affirmative_unarmored_shirt(text: str) -> bool:
    if "UNARMORED_SHIRT" not in text:
        return False
    if "NONE_SHIRT" not in text:
        return True
    for m in re.finditer(r"UNARMORED_SHIRT", text):
        pre_ctx = text[max(0, m.start() - 45) : m.start()]
        # Stop pre_ctx at last sentence/clause boundary
        pre_clause = re.split(r"[.;,\n]", pre_ctx)[-1]
        post_ctx = text[m.end() : min(len(text), m.end() + 50)]
        is_negated = bool(_UNARMORED_POST_NEG_RE.match(post_ctx) or _UNARMORED_PRE_NEG_RE.search(pre_clause))
        if not is_negated:
            return True
    return False


def check_combat_invariants_intact(
    combat_path: Path, estimate_path: Path, design_path: Path
) -> dict:
    texts = {}
    errors: List[str] = []
    for key, p in (("combat", combat_path), ("estimate", estimate_path), ("design", design_path)):
        t, e = _read_text(p)
        if e:
            errors.append(e)
        else:
            texts[key] = t
    if errors:
        return _fail(errors)

    combined = "\n".join(texts.values())
    c_text = texts["combat"]
    d_text = texts["design"]

    if _has_affirmative_unarmored_shirt(combined):
        errors.append("Forbidden ArmorGrade symbol regression: 'UNARMORED_SHIRT' found instead of 'NONE_SHIRT'")
    for sym in ("NONE_SHIRT", "LIGHT", "MEDIUM", "HEAVY", "HEAD", "TORSO", "LIMBS"):
        if sym not in d_text:
            errors.append(f"Design doc missing UnifiedDefenseService contract symbol '{sym}'")

    # Check humanMaxHp <= 40
    for m in re.finditer(r"humanMaxHp[^\d]{0,25}(\d+(?:\.\d+)?)", combined):
        val = float(m.group(1))
        if val > 40.0:
            errors.append(f"humanMaxHp cap violation: {val} > 40.0")

    if "받아넘기기" not in c_text or "크로스 카운터" not in c_text:
        errors.append("Combat outline missing '받아넘기기' or '크로스 카운터'")
    if "임계 경직" not in c_text:
        errors.append("Combat outline missing Critical Stagger ('임계 경직')")
    else:
        # Verify item use is allowed during Critical Stagger, not blocked
        for line in c_text.splitlines():
            if "임계 경직" in line or ("아이템" in line and "경직" in line):
                if any(bad in line for bad in ("아이템 사용 불가", "아이템도 막", "아이템 사용까지 막", "아이템 사용 금지")):
                    errors.append(f"Critical Stagger item-use invariant inverted: '{line.strip()[:80]}'")
        if not any("아이템" in ln and any(okw in ln for okw in ("가능", "허용", "쓸 수")) for ln in c_text.splitlines()):
            errors.append("Combat outline missing explicit Critical Stagger item-use allowed rule")
    if "PvE" not in c_text or "PvP" not in c_text:
        errors.append("Combat outline missing PvE/PvP circle rules")
    return _fail(errors) if errors else _ok()


# ---------------------------------------------------------------------------
# Feature F3: Doc Reconciliation & Dungeon Re-design
# ---------------------------------------------------------------------------

def check_design_doc_legacy_compat(design_path: Path, legacy_root: Optional[Path] = None) -> dict:
    legacy = load_legacy_module("doc_validators", legacy_root)
    if not design_path.is_file():
        return _fail([f"Missing design doc: {design_path}"])
    res = legacy.validate_design_doc(str(design_path))
    if not res.get("passed"):
        return _fail(res.get("errors", ["Legacy validate_design_doc failed"]), res)
    return _ok(res)


def check_design_doc_v2_contracts(design_path: Path) -> dict:
    text, err = _read_text(design_path)
    if err:
        return _fail([err])
    errors: List[str] = []
    if _has_affirmative_unarmored_shirt(text):
        errors.append("Design doc contains affirmative forbidden 'UNARMORED_SHIRT'")
    for sym in (
        "NONE_SHIRT", "LIGHT", "MEDIUM", "HEAVY",
        "HEAD", "TORSO", "LIMBS",
        "VOICE_PLAYER_CHAT", "VOICE_NPC_DIALOGUE", "TEXT_SIGN", "TEXT_BOOK_LETTER", "TEXT_ANCIENT_DEVICE",
        "valentia_crown", "orden_theocracy", "varka_league", "drakengard_march",
        "skalkin_tribes", "elemental_conclave", "pioneer_guild",
    ):
        if sym not in text:
            errors.append(f"Design doc missing required Java/data contract symbol '{sym}'")
    if not ("10000" in text or "10,000" in text):
        errors.append("Design doc missing Death Counter threshold 10000")
    for stat in ("반응속도", "통제력", "통찰력"):
        if stat not in text:
            errors.append(f"Design doc missing 9-stat upgrade item '{stat}'")
    if "기어" not in text or "스태미나" not in text:
        errors.append("Design doc missing Gear / Stamina upgrade")
    return _fail(errors) if errors else _ok()


def check_starter_hamlet_and_kingdom_reconciliation(
    design_path: Path, master_path: Path, outline_work_path: Path
) -> dict:
    texts = {}
    errors: List[str] = []
    for k, p in (("design", design_path), ("master", master_path), ("outline", outline_work_path)):
        t, e = _read_text(p)
        if e:
            errors.append(e)
        else:
            texts[k] = t
    if errors:
        return _fail(errors)
    combined = texts["design"] + "\n" + texts["master"]
    if "솔레이유" not in combined or "솔샘뜰" not in combined:
        errors.append("Starter hamlet naming split unresolved: both '솔레이유' and '솔샘뜰' must be reconciled")
    if "솔샘뜰" not in texts["design"] or "솔레이유" not in texts["design"]:
        errors.append("docs/RPG-세부-설계.md must explicitly reconcile both '솔레이유' and '솔샘뜰'")
    for kid in [f"K0{i}" for i in range(1, 8)]:
        if kid not in combined:
            errors.append(f"Reconciliation missing '{kid}'")
    return _fail(errors) if errors else _ok()


EXPECTED_DUNGEON_TIERS = ["OVERRANK", "SSS", "SS", "S", "A", "B", "C", "D", "E", "F"]
EXPECTED_TIER_COUNTS = {
    "OVERRANK": 1, "SSS": 2, "SS": 3, "S": 4, "A": 5,
    "B": 6, "C": 7, "D": 8, "E": 9, "F": 10,
}


def parse_dungeon_candidates(text: str) -> Tuple[Dict[str, int], List[str]]:
    tier_counts: Dict[str, int] = {t: 0 for t in EXPECTED_DUNGEON_TIERS}
    cand_ids: List[str] = []
    row_re = re.compile(r"^\|\s*`?(d-[a-z]+-\d+)`?\s*\|\s*(OVERRANK|SSS|SS|S|A|B|C|D|E|F)\s*\|")
    for line in text.splitlines():
        m = row_re.match(line.strip())
        if m:
            cid, rank = m.group(1), m.group(2)
            cand_ids.append(cid)
            tier_counts[rank] += 1
    return tier_counts, cand_ids


def parse_all_dungeon_candidates(text: str) -> Tuple[Dict[str, int], Dict[str, str]]:
    """Parse all canonical + expedition dungeons (e.g. d-cae-overrank-01, d-sea-*, d-ash-a-01 with '(관측 유적)' suffix)."""
    tier_counts: Dict[str, int] = {t: 0 for t in EXPECTED_DUNGEON_TIERS}
    id_to_rank: Dict[str, str] = {}
    row_re = re.compile(
        r"^\|\s*`?(d-(?:(?:sol|cae|sea|ash)-)?[a-z]+-\d+)`?\s*\|\s*(OVERRANK|SSS|SS|S|A|B|C|D|E|F)\b[^|]*\|"
    )
    for line in text.splitlines():
        m = row_re.match(line.strip())
        if m:
            cid, rank = m.group(1), m.group(2)
            id_to_rank[cid] = rank
            tier_counts[rank] += 1
    return tier_counts, id_to_rank


def check_dungeon_tiers_and_counts(dungeon_path: Path) -> dict:
    text, err = _read_text(dungeon_path)
    if err:
        return _fail([err])
    tier_counts, cand_ids = parse_dungeon_candidates(text)
    errors: List[str] = []
    if len(cand_ids) < 55:
        errors.append(f"Total dungeon candidate rows {len(cand_ids)} < 55")
    if len(cand_ids) != len(set(cand_ids)):
        errors.append("Duplicate dungeon candidate IDs found")
    for tier, exp_cnt in EXPECTED_TIER_COUNTS.items():
        if tier_counts[tier] != exp_cnt:
            errors.append(f"Dungeon tier {tier} count {tier_counts[tier]} != expected {exp_cnt}")
    # Ensure strict rarity pyramid (non-decreasing from OVERRANK to F)
    counts_seq = [tier_counts[t] for t in EXPECTED_DUNGEON_TIERS]
    if any(counts_seq[i] > counts_seq[i + 1] for i in range(len(counts_seq) - 1)):
        errors.append(f"Inverted dungeon rarity pyramid: {tier_counts}")
    return _fail(errors, {"counts": tier_counts, "total": len(cand_ids)}) if errors else _ok(
        {"counts": tier_counts, "total": len(cand_ids)}
    )


def check_dungeon_separation_and_golem(dungeon_path: Path, master_path: Path) -> dict:
    d_text, err1 = _read_text(dungeon_path)
    m_text, err2 = _read_text(master_path)
    if err1 or err2:
        return _fail([e for e in (err1, err2) if e])
    errors: List[str] = []
    if "HAMLET_IRON_GOLEM" not in d_text or "HAMLET_GOLEM_FRONT_SMASH" not in d_text:
        errors.append("Dungeon doc missing preserved HAMLET_IRON_GOLEM / HAMLET_GOLEM_FRONT_SMASH contract")
    if not any(k in d_text for k in ("이격", "정착지 거리", "분리", "최소 거리", "45")):
        errors.append("Dungeon doc missing explicit v2 settlement separation rule for high-tier dungeons")
    if not any(k in d_text for k in ("대륙-검증-좌표-v2.md", "v2-locations.json")):
        errors.append("Dungeon doc missing reference to v2 coordinate artifacts (대륙-검증-좌표-v2.md / v2-locations.json)")
    if "OVERRANK" not in m_text:
        errors.append("Master design doc missing OVERRANK dungeon gating rules")
    return _fail(errors) if errors else _ok()


def check_planning_docs_no_placeholders(
    story_path: Path,
    outline_work_path: Path,
    dungeon_path: Path,
    design_path: Path,
    legacy_root: Optional[Path] = None,
) -> dict:
    errors: List[str] = []
    for p in (story_path, outline_work_path, dungeon_path, design_path):
        t, err = _read_text(p)
        if err:
            errors.append(err)
            continue
        ph = find_placeholders(t, legacy_root)
        for ln, tok, excerpt in ph[:5]:
            errors.append(f"{p.name}:{ln} unresolved placeholder '{tok}': {excerpt}")
    if story_path.is_file():
        st = story_path.read_text(encoding="utf-8")
        if "대륙-비경-마스터-설계.md" not in st and "마스터" not in st:
            errors.append("RPG-기획과-스토리.md missing reference to v2 Master Design Document")
    return _fail(errors) if errors else _ok()


# ---------------------------------------------------------------------------
# Feature F13: Developer Communication & Non-Conflict Preservation
# ---------------------------------------------------------------------------

def check_comm_baseline_preservation(comm_path: Path, legacy_root: Optional[Path] = None) -> dict:
    text, err = _read_text(comm_path)
    if err:
        return _fail([err])
    legacy = load_legacy_module("doc_validators", legacy_root)
    errors: List[str] = []

    roles = legacy.extract_fixed_roles(text)
    missing_roles = sorted(EXPECTED_FIXED_ROLES - roles)
    if missing_roles:
        errors.append(f"Missing fixed roles in 개발자-소통.md: {missing_roles}")

    tickets = legacy.parse_tickets(text)
    if not tickets:
        return _fail(["No tickets parsed from 개발자-소통.md"])

    ticket_map: Dict[str, dict] = {}
    seen: set = set()
    for t in tickets:
        tid = t.get("id")
        if not tid:
            errors.append(f"Malformed ticket header: {t.get('raw_header')}")
            continue
        if tid in seen:
            errors.append(f"Duplicate ticket ID: '{tid}'")
        seen.add(tid)
        ticket_map[tid] = t

    for bid in BASELINE_TICKET_IDS:
        if bid not in ticket_map:
            errors.append(f"Missing baseline ticket [{bid}]")
            continue
        body_full = ticket_map[bid].get("raw_header", "") + "\n" + "\n".join(ticket_map[bid].get("lines", []))
        for anchor in BASELINE_TICKET_ANCHORS.get(bid, ()):
            if anchor not in body_full:
                errors.append(f"Rule 5 violation in [{bid}]: missing baseline anchor '{anchor}'")

    return _fail(errors, {"ticket_count": len(tickets)}) if errors else _ok({"ticket_count": len(tickets)})


def _split_v2_tickets(tickets: List[dict]) -> List[dict]:
    baseline_set = set(BASELINE_TICKET_IDS)
    return [t for t in tickets if t.get("id") not in baseline_set]


def check_comm_v2_tickets_format(comm_path: Path, legacy_root: Optional[Path] = None) -> dict:
    text, err = _read_text(comm_path)
    if err:
        return _fail([err])
    legacy = load_legacy_module("doc_validators", legacy_root)
    roles = legacy.extract_fixed_roles(text)
    tickets = legacy.parse_tickets(text)
    v2_tickets = _split_v2_tickets(tickets)
    errors: List[str] = []

    if not v2_tickets:
        return _fail(["No new v2 tickets found beyond [RPG 총괄-1..9] in 개발자-소통.md"])

    status_re = re.compile(r"^-\s*([^|]+?)\s*\|\s*([^→]+?)\s*→\s*(.+?)\s*$")
    log_entry_re = re.compile(r"^-\s*\d{4}-\d{2}-\d{2}\s*\|\s*([^|]+?)\s*\|")

    for t in v2_tickets:
        tid = t.get("id")
        if not tid:
            errors.append(f"Malformed v2 ticket header: {t.get('raw_header')}")
            continue
        if t.get("type") not in legacy.ALLOWED_TICKET_TYPES:
            errors.append(f"[{tid}] Invalid ticket type '{t.get('type')}'")
        lines = t.get("lines", [])
        body_text = "\n".join(lines)

        sm = None
        for ln in lines:
            m = status_re.match(ln.strip())
            if m:
                sm = m
                break
        if not sm:
            errors.append(f"[{tid}] Missing '- 상태 | 작성자 → 담당자' line")
        else:
            state, author, assignee = sm.group(1).strip(), sm.group(2).strip(), sm.group(3).strip()
            if state not in legacy.ALLOWED_TICKET_STATES:
                errors.append(f"[{tid}] Invalid state '{state}'")
            if author not in roles:
                errors.append(f"[{tid}] Author '{author}' is not a fixed role")
            if assignee not in roles and assignee != "미정":
                errors.append(f"[{tid}] Assignee '{assignee}' is not a fixed role")

        for ln in lines:
            lm = log_entry_re.match(ln.strip())
            if lm:
                speaker = lm.group(1).strip()
                if speaker not in roles and speaker not in legacy.ALLOWED_EXTRA_SPEAKERS:
                    errors.append(f"[{tid}] Log speaker '{speaker}' is not a fixed role")

        if not any(k in body_text for k in ("수정 범위", "작업 범위", "위치나 수정 범위")):
            errors.append(f"[{tid}] Missing scope field ('수정 범위' / '작업 범위')")
        if not any(k in body_text for k in ("확인 결과", "검증", "확인 방법")):
            errors.append(f"[{tid}] Missing verification field ('확인 결과' / '검증')")

    return _fail(errors, {"v2_ticket_ids": [t.get("id") for t in v2_tickets]}) if errors else _ok(
        {"v2_ticket_ids": [t.get("id") for t in v2_tickets]}
    )


def check_comm_v2_evidence_and_noncontradiction(
    comm_path: Path,
    project_root: Path,
    legacy_root: Optional[Path] = None,
    verify_files_exist: bool = True,
    require_completed: bool = True,
) -> dict:
    text, err = _read_text(comm_path)
    if err:
        return _fail([err])
    legacy = load_legacy_module("doc_validators", legacy_root)
    tickets = legacy.parse_tickets(text)
    v2_tickets = _split_v2_tickets(tickets)
    if not v2_tickets:
        return _fail(["No v2 tickets found in 개발자-소통.md"])

    errors: List[str] = []
    status_re = re.compile(r"^-\s*([^|]+?)\s*\|\s*([^→]+?)\s*→\s*(.+?)\s*$")
    log_entry_re = re.compile(r"^-\s*\d{4}-\d{2}-\d{2}\s*\|\s*([^|]+?)\s*\|")
    verify_line_re = re.compile(r"^-\s*(?:확인 결과|검증|최신 확인 결과)\s*\|")
    coord_re = re.compile(r"\(\s*-?\d+(?:\.\d+)?\s*,\s*-?\d+(?:\.\d+)?\s*,\s*-?\d+(?:\.\d+)?\s*\)")

    combined_v2_body = ""
    completed_count = 0
    for t in v2_tickets:
        tid = t.get("id") or t.get("raw_header", "?")
        lines = t.get("lines", [])
        body = "\n".join(lines)
        combined_v2_body += "\n" + body

        state = ""
        latest_log = ""
        latest_verify = ""
        active = None
        for ln in lines:
            s = ln.strip()
            if not s:
                active = None
                continue
            sm = status_re.match(s)
            if sm and not state:
                state = sm.group(1).strip()
            lm = log_entry_re.match(s)
            if lm:
                latest_log = s
                active = "log"
            elif verify_line_re.match(s):
                latest_verify = s
                active = "verify"
            elif s.startswith("- "):
                active = None
            elif active == "log":
                latest_log += "\n" + s
            elif active == "verify":
                latest_verify += "\n" + s

        if state == "완료":
            completed_count += 1
            for label, val, allow_q in (("latest verification", latest_verify, False), ("latest log", latest_log, True)):
                bad = legacy._has_completion_contradiction(val, allow_quoted_status_literal=allow_q)
                if bad:
                    errors.append(f"[{tid}] State is '완료' but {label} has contradiction '{bad}'")
            if not coord_re.search(body):
                errors.append(f"[{tid}] Completed v2 ticket missing world coordinates '(x, y, z)'")
            if not any(ext in body for ext in (".log", ".json", ".png")):
                errors.append(f"[{tid}] Completed v2 ticket missing log/json/screenshot evidence path")

    if require_completed and completed_count == 0:
        errors.append("No completed ('완료') v2 ticket with verified evidence found in 개발자-소통.md")

    if not any(ref in combined_v2_body for ref in ("대륙-비경-마스터-설계.md", "maps/v2", "대륙-검증-좌표-v2.md", "world_three_continents_v2")):
        errors.append("v2 tickets do not reference any v2 artifacts")

    # Verify referenced work/v2-qa/ files exist if present
    if verify_files_exist:
        qa_paths = {p.rstrip(".,`)") for p in re.findall(r"work/v2-qa/[A-Za-z0-9_.\-/]+", combined_v2_body)}
        for rel in sorted(qa_paths):
            target = project_root / rel
            if not target.is_file():
                errors.append(f"Referenced QA evidence file does not exist: {rel}")

    return _fail(errors) if errors else _ok()


def check_preservation_manifest(
    project_root: Path,
    server_root: Path,
    custom_manifest: Optional[dict] = None,
) -> dict:
    """
    Verify untouched preservation of tests/e2e/ (8 files), 1st-pass maps/ (19 files),
    work/.rpg-9-qa/ (489 files + key hashes), and three-continents-outline-dev/.
    """
    errors: List[str] = []
    manifest = custom_manifest or {
        "tests_e2e": TESTS_E2E_MANIFEST,
        "maps_1st_pass": MAPS_1ST_PASS_MANIFEST,
        "work_rpg9_qa_count": WORK_RPG9_QA_EXPECTED_COUNT,
        "work_rpg9_qa": WORK_RPG9_QA_MANIFEST,
        "outline_dev": OUTLINE_DEV_MANIFEST,
    }

    def _verify_map(base: Path, expected_map: Dict[str, Tuple[int, str]], label: str) -> None:
        for rel, (exp_size, exp_sha) in expected_map.items():
            fp = base / rel
            if not fp.is_file():
                errors.append(f"[{label}] Missing preserved file: {fp}")
                continue
            actual_size = fp.stat().st_size
            actual_sha = file_sha256(fp)
            if actual_size != exp_size or actual_sha != exp_sha:
                errors.append(
                    f"[{label}] Modified preserved file {rel}: "
                    f"size {actual_size} (exp {exp_size}), sha {actual_sha[:12]} (exp {exp_sha[:12]})"
                )

    _verify_map(project_root / "tests" / "e2e", manifest["tests_e2e"], "tests/e2e")
    _verify_map(project_root / "maps", manifest["maps_1st_pass"], "maps-1st-pass")

    qa_dir = project_root / "work" / ".rpg-9-qa"
    if not qa_dir.is_dir():
        errors.append(f"[work/.rpg-9-qa] Missing directory: {qa_dir}")
    else:
        actual_count = sum(1 for p in qa_dir.rglob("*") if p.is_file())
        exp_cnt = manifest["work_rpg9_qa_count"]
        if actual_count != exp_cnt:
            errors.append(f"[work/.rpg-9-qa] File count {actual_count} != expected {exp_cnt}")
        _verify_map(qa_dir, manifest["work_rpg9_qa"], "work/.rpg-9-qa")

    outline_dir = server_root / "three-continents-outline-dev"
    _verify_map(outline_dir, manifest["outline_dev"], "three-continents-outline-dev")

    return _fail(errors) if errors else _ok()
