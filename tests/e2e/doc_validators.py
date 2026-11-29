# -*- coding: utf-8 -*-
"""Pure-stdlib validators for 개발자-소통.md and docs/RPG-세부-설계.md (Python 3.7+)."""

import re
from pathlib import Path

ALLOWED_TICKET_TYPES = {"버그", "요청", "질문"}
ALLOWED_TICKET_STATES = {"대기", "진행 중", "막힘", "확인 필요", "완료"}
ALLOWED_EXTRA_SPEAKERS = {"사용자", "사용자 수정 요청"}

BASELINE_RPG_1_REQUIRED_SNIPPETS = [
    "### [RPG 총괄-1] [요청] 2번 왕국 시작 촌락 구현",
    "RPG 총괄 → 월드·건축 팀장",
    "work/hamlet-layout.html",
    "소환점 (363, 69, 116)",
    "능선 최고점 (422, 114, 38)",
    "서버 블록 검사 659개 모두 통과",
]

DESIGN_REQUIRED_ITEMS = [
    {
        "id": "item_1_names_factions",
        "label": "인명·대륙·왕국 이름과 세력 상세",
        "section_keywords": ["인명", "명칭 및 세력", "세력 상세", "대륙·왕국"],
        "detail_keywords": ["중앙대륙", "2번 왕국", "세력", "평판"],
    },
    {
        "id": "item_2_first_quest",
        "label": "첫 퀘스트",
        "section_keywords": ["첫 퀘스트", "시작 퀘스트"],
        "detail_keywords": ["퀘스트", "보상", "목표"],
    },
    {
        "id": "item_3_classes_growth",
        "label": "세부 직업과 성장 수치",
        "section_keywords": ["세부 직업", "직업", "전직", "성장 수치", "6대 스탯"],
        "detail_keywords": ["직업", "전직", "스탯", "성장"],
    },
    {
        "id": "item_4_defense_formula",
        "label": "방어도 계산·회복식",
        "section_keywords": ["방어도 계산", "통합 방어도", "회복식"],
        "detail_keywords": ["HEAD", "TORSO", "LIMBS", "회복"],
        "require_number": True,
    },
    {
        "id": "item_5_doom_threshold",
        "label": "지성체 사망 임계값",
        "section_keywords": ["지성체 사망 임계값", "사망 집계 임계값", "지성체 분류"],
        "detail_keywords": ["지성체", "슬라임", "임계"],
        "require_number": True,
    },
    {
        "id": "item_6_corrosion_final",
        "label": "부식 진행과 최종전 세부",
        "section_keywords": ["부식 진행", "최종전", "엔딩"],
        "detail_keywords": ["부식", "천사", "과학자", "루프"],
    },
    {
        "id": "item_7_summon_no_explain",
        "label": "소환 때 설명이 없었던 이유",
        "section_keywords": ["설명이 없었던 이유", "소환 때 설명", "설명 부재"],
        "detail_keywords": ["과학자", "소환"],
    },
    {
        "id": "item_8_barrier_weakening",
        "label": "차원 장벽 약화의 원인",
        "section_keywords": ["차원 장벽", "장벽 약화"],
        "detail_keywords": ["차원 장벽", "약화"],
    },
    {
        "id": "item_9_translation_rule",
        "label": "음성 전용 통역 vs 간판·편지·장치 원문 보존 규칙",
        "section_keywords": ["음성 전용 통역", "원문 보존"],
        "detail_keywords": ["음성", "간판", "장치", "원문"],
    },
    {
        "id": "item_10_inner_progression",
        "label": "내실(도감·수집·제작 숙련도·업적) 종류와 보상",
        "section_keywords": ["내실", "도감", "업적", "제작 숙련도"],
        "detail_keywords": ["도감", "수집", "제작 숙련도", "업적", "보상"],
        "prefer_subsection": True,
        "min_detail_hits": 3,
    },
]

PLACEHOLDER_PATTERNS = [
    re.compile(r"(?<![A-Za-z0-9_])TBD(?![A-Za-z0-9_])", re.IGNORECASE),
    re.compile(r"(?<![A-Za-z0-9_])TBA(?![A-Za-z0-9_])", re.IGNORECASE),
    re.compile(r"(?<![A-Za-z0-9_])TODO(?![A-Za-z0-9_])", re.IGNORECASE),
    re.compile(r"(?<![A-Za-z0-9_])FIXME(?![A-Za-z0-9_])", re.IGNORECASE),
    re.compile(r"추후\s*(?:정함|결정|확정|논의|보완|작성|추가)"),
    re.compile(r"미확정"),
    re.compile(r"(?<![가-힣A-Za-z0-9_])미정(?:입니다|임|상태)?(?![가-힣A-Za-z0-9_])"),
    re.compile(r"(?:작성|결정)\s*예정"),
]

COMPLETION_CONTRADICTION_TOKENS = (
    "검증이 남았습니다",
    "확인 전입니다",
    "미실시",
    "미검증",
    "추후 재검증",
    "완료 처리하지 않",
)


def _extract_section(text, heading_name):
    lines = text.splitlines()
    in_sec = False
    collected = []
    target = "## " + heading_name
    for line in lines:
        stripped = line.strip()
        if stripped.startswith("## "):
            if in_sec:
                break
            if stripped == target:
                in_sec = True
                continue
        elif in_sec:
            collected.append(line)
    return "\n".join(collected)


def extract_fixed_roles(comm_text):
    """Dynamically extract fixed role names from ## 담당 영역 and ## 임명 기록."""
    roles = set()
    area_sec = _extract_section(comm_text, "담당 영역")
    appoint_sec = _extract_section(comm_text, "임명 기록")

    for line in area_sec.splitlines():
        for m in re.finditer(r"`([^`]+)`", line):
            token = m.group(1).strip()
            if token:
                roles.add(token)

    for line in appoint_sec.splitlines():
        for m in re.finditer(r"`([^`]+)`", line):
            token = m.group(1).strip()
            if token:
                roles.add(token)

    return roles


def parse_tickets(comm_text):
    """
    Parse ### [ID] [유형] 제목 blocks under ## 버그와 작업 요청.
    Skips fenced code blocks (```) and ### 항목 작성 양식 prose without stopping early,
    so any malformed ticket appended after the template is still caught.
    """
    req_sec = _extract_section(comm_text, "버그와 작업 요청")
    if not req_sec.strip():
        return []

    tickets = []
    current = None
    in_fence = False
    in_template_prose = False
    header_re = re.compile(r"^###\s+\[([^\]]+)\]\s+\[([^\]]+)\]\s+(.+?)\s*$")

    for line in req_sec.splitlines():
        stripped = line.strip()
        if stripped.startswith("```"):
            in_fence = not in_fence
            if current is not None and not in_template_prose:
                current["lines"].append(line)
            continue
        if in_fence:
            continue

        if stripped.startswith("### "):
            if stripped == "### 항목 작성 양식":
                if current is not None:
                    tickets.append(current)
                    current = None
                in_template_prose = True
                continue

            in_template_prose = False
            m = header_re.match(stripped)
            if current is not None:
                tickets.append(current)
            if m:
                current = {
                    "id": m.group(1).strip(),
                    "type": m.group(2).strip(),
                    "title": m.group(3).strip(),
                    "lines": [],
                    "raw_header": stripped,
                }
            else:
                current = {
                    "id": None,
                    "type": None,
                    "title": stripped,
                    "lines": [],
                    "raw_header": stripped,
                }
        elif current is not None and not in_template_prose:
            current["lines"].append(line)

    if current is not None:
        tickets.append(current)
    return tickets


def _has_completion_contradiction(text_line, allow_quoted_status_literal=False):
    if not text_line:
        return None
    for tok in COMPLETION_CONTRADICTION_TOKENS:
        if tok in text_line:
            return tok
    if allow_quoted_status_literal:
        # Strip backtick-quoted status literals like `확인 필요` only in dated log instructions
        check_text = re.sub(r"`[^`]*`", "", text_line)
    else:
        check_text = text_line
    if "확인 필요" in check_text:
        return "확인 필요"
    return None


def validate_comm_doc(comm_path, require_walk_done=False):
    """
    Validate 개발자-소통.md rules:
    - Fixed role names extracted from ## 담당 영역 & ## 임명 기록 (plus '사용자' / '사용자 수정 요청')
    - Baseline [RPG 총괄-1] answers preserved
    - Ticket format: ### [ID] [유형] 제목 (including any tickets appended after ### 항목 작성 양식),
      valid 상태 | 작성자 → 담당자, 수정 범위 / 작업 범위, 확인 결과 / 검증,
      non-contradiction on latest verification field & latest dated log when 완료
    """
    errors = []
    warnings = []
    path = Path(comm_path)
    if not path.is_file():
        return {"passed": False, "errors": ["Missing file: %s" % path], "warnings": [], "roles": [], "tickets": []}

    text = path.read_text(encoding="utf-8")
    roles = extract_fixed_roles(text)
    if not roles:
        errors.append("No fixed roles extracted from '## 담당 영역' or '## 임명 기록'.")

    for snippet in BASELINE_RPG_1_REQUIRED_SNIPPETS:
        if snippet not in text:
            errors.append("Baseline [RPG 총괄-1] content missing or altered: '%s'" % snippet)

    tickets = parse_tickets(text)
    if not tickets:
        errors.append("No tickets found under '## 버그와 작업 요청'.")

    seen_ids = set()
    status_re = re.compile(r"^-\s*([^|]+?)\s*\|\s*([^→]+?)\s*→\s*(.+?)\s*$")
    log_entry_re = re.compile(r"^-\s*\d{4}-\d{2}-\d{2}\s*\|\s*([^|]+?)\s*\|")
    verify_line_re = re.compile(r"^-\s*(?:확인 결과|검증|최신 확인 결과)\s*\|")

    for t in tickets:
        tid = t.get("id")
        if not tid:
            errors.append("Malformed ticket header: '%s'" % t.get("raw_header"))
            continue
        if tid in seen_ids:
            errors.append("Duplicate ticket ID: '%s'" % tid)
        seen_ids.add(tid)

        if t["type"] not in ALLOWED_TICKET_TYPES:
            errors.append("[%s] Invalid ticket type '%s' (allowed: %s)" % (tid, t["type"], sorted(ALLOWED_TICKET_TYPES)))

        body_lines = t["lines"]
        body_text = "\n".join(body_lines)

        status_match = None
        for ln in body_lines:
            m = status_re.match(ln.strip())
            if m:
                status_match = m
                break

        state = ""
        if not status_match:
            errors.append("[%s] Missing '- 상태 | 작성자 → 담당자' line." % tid)
        else:
            state = status_match.group(1).strip()
            author = status_match.group(2).strip()
            assignee = status_match.group(3).strip()
            t["state"] = state
            t["author"] = author
            t["assignee"] = assignee

            if state not in ALLOWED_TICKET_STATES:
                errors.append("[%s] Invalid ticket state '%s' (allowed: %s)" % (tid, state, sorted(ALLOWED_TICKET_STATES)))

            if author not in roles:
                errors.append("[%s] Author '%s' is not a fixed role from 임명 기록/담당 영역 (%s)" % (tid, author, sorted(roles)))
            if assignee not in roles and assignee != "미정":
                errors.append("[%s] Assignee '%s' is not a fixed role (%s)" % (tid, assignee, sorted(roles)))

        # Check all dated log entry authors and capture latest dated log + latest verification field (including multiline continuations)
        latest_log_line = ""
        latest_verify_line = ""
        active_capture = None
        for ln in body_lines:
            s_ln = ln.strip()
            if not s_ln:
                active_capture = None
                continue
            lm = log_entry_re.match(s_ln)
            if lm:
                latest_log_line = s_ln
                active_capture = "log"
                speaker = lm.group(1).strip()
                if speaker not in roles and speaker not in ALLOWED_EXTRA_SPEAKERS:
                    errors.append("[%s] Log speaker '%s' is not a fixed role (%s)" % (tid, speaker, sorted(roles)))
            elif verify_line_re.match(s_ln):
                latest_verify_line = s_ln
                active_capture = "verify"
            elif s_ln.startswith("- "):
                active_capture = None
            elif active_capture == "log":
                latest_log_line = latest_log_line + "\n" + s_ln
            elif active_capture == "verify":
                latest_verify_line = latest_verify_line + "\n" + s_ln

        if state == "완료":
            for label, line_val, allow_q in (
                ("latest verification", latest_verify_line, False),
                ("latest log", latest_log_line, True),
            ):
                bad_tok = _has_completion_contradiction(line_val, allow_quoted_status_literal=allow_q)
                if bad_tok:
                    errors.append(
                        "[%s] Ticket state is '완료' but %s still indicates pending/contradictory status ('%s')."
                        % (tid, label, bad_tok)
                    )

        has_scope = any(k in body_text for k in ("수정 범위", "작업 범위", "위치나 수정 범위"))
        has_verify = any(k in body_text for k in ("확인 결과", "검증", "확인 방법"))
        if not has_scope:
            errors.append("[%s] Missing scope field ('수정 범위' / '작업 범위')." % tid)
        if not has_verify:
            errors.append("[%s] Missing verification field ('확인 결과' / '검증')." % tid)

        if tid == "RPG 총괄-1" and require_walk_done:
            state_val = t.get("state", "")
            if state_val != "완료":
                errors.append("[RPG 총괄-1] Expected state '완료' after M1/M4 walk verification, got '%s'." % state_val)
            for label, line_val, allow_q in (
                ("latest verification", latest_verify_line, False),
                ("latest log", latest_log_line, True),
            ):
                bad_tok = _has_completion_contradiction(line_val, allow_quoted_status_literal=allow_q)
                if bad_tok:
                    errors.append("[RPG 총괄-1] Walk verification still pending in %s ('%s')." % (label, bad_tok))

    return {
        "passed": len(errors) == 0,
        "errors": errors,
        "warnings": warnings,
        "roles": sorted(roles),
        "tickets": tickets,
    }


def _parse_design_sections(text):
    """
    Parse level-2 (## ...) sections and level-3 (### ...) subsections,
    excluding __ROOT__ and ## 목차.
    """
    h2_sections = []
    cur_h2_title = "__ROOT__"
    cur_h2_lines = []
    in_fence = False

    for line in text.splitlines():
        s = line.strip()
        if s.startswith("```"):
            in_fence = not in_fence
            cur_h2_lines.append(line)
            continue
        if not in_fence and s.startswith("## ") and not s.startswith("### "):
            h2_sections.append((cur_h2_title, "\n".join(cur_h2_lines)))
            cur_h2_title = s[3:].strip()
            cur_h2_lines = []
        else:
            cur_h2_lines.append(line)
    h2_sections.append((cur_h2_title, "\n".join(cur_h2_lines)))

    parsed_h2 = []
    parsed_h3 = []
    for h2_title, h2_body in h2_sections:
        if h2_title == "__ROOT__" or h2_title == "목차" or h2_title.startswith("목차"):
            continue
        parsed_h2.append((h2_title, h2_body))

        cur_h3_title = None
        cur_h3_lines = []
        in_sub_fence = False
        for line in h2_body.splitlines():
            s = line.strip()
            if s.startswith("```"):
                in_sub_fence = not in_sub_fence
                if cur_h3_title is not None:
                    cur_h3_lines.append(line)
                continue
            if not in_sub_fence and s.startswith("### "):
                if cur_h3_title is not None:
                    parsed_h3.append((h2_title, cur_h3_title, "\n".join(cur_h3_lines)))
                cur_h3_title = s[4:].strip()
                cur_h3_lines = []
            elif cur_h3_title is not None:
                cur_h3_lines.append(line)
        if cur_h3_title is not None:
            parsed_h3.append((h2_title, cur_h3_title, "\n".join(cur_h3_lines)))

    return parsed_h2, parsed_h3


def validate_design_doc(design_path):
    """
    Validate docs/RPG-세부-설계.md covers all 9+1 follow-up items
    with dedicated headings (excluding ## 목차 and __ROOT__, zero cross-section fallback)
    and no TBD/TODO/Korean placeholder tokens.
    """
    errors = []
    covered = []
    missing = []
    path = Path(design_path)
    if not path.is_file():
        return {
            "passed": False,
            "errors": ["Missing design document: %s" % path],
            "covered": [],
            "missing": [it["label"] for it in DESIGN_REQUIRED_ITEMS],
        }

    text = path.read_text(encoding="utf-8")
    if len(text.strip()) < 200:
        errors.append("Design document is too short (< 200 chars).")

    # Check for unresolved placeholders anywhere in document
    for pat in PLACEHOLDER_PATTERNS:
        m = pat.search(text)
        if m:
            for idx, line in enumerate(text.splitlines(), 1):
                if pat.search(line):
                    errors.append("Unresolved placeholder '%s' at line %d: %s" % (m.group(0), idx, line.strip()[:80]))
                    break

    h2_sections, h3_subsections = _parse_design_sections(text)

    for item in DESIGN_REQUIRED_ITEMS:
        matched_section = None
        if item.get("prefer_subsection"):
            for _, h3_title, h3_body in h3_subsections:
                if any(kw in h3_title for kw in item["section_keywords"]):
                    matched_section = (h3_title, h3_body)
                    break
            if matched_section is None:
                for h2_title, h2_body in h2_sections:
                    if any(kw in h2_title for kw in item["section_keywords"]) and not any(
                        ex in h2_title for ex in ("직업", "6대 스탯")
                    ):
                        matched_section = (h2_title, h2_body)
                        break
        else:
            for h2_title, h2_body in h2_sections:
                if any(kw in h2_title for kw in item["section_keywords"]):
                    matched_section = (h2_title, h2_body)
                    break

        if matched_section is None:
            missing.append(item["label"])
            errors.append("Missing dedicated section/subsection for required design item: %s" % item["label"])
            continue

        sec_title, sec_body = matched_section
        if len(sec_body.strip()) < 25:
            errors.append("Section '%s' for '%s' lacks concrete detail (< 25 chars)." % (sec_title, item["label"]))
            missing.append(item["label"])
            continue

        combined = sec_title + "\n" + sec_body
        hits = [kw for kw in item["detail_keywords"] if kw in combined]
        min_hits = item.get("min_detail_hits", 1)
        if len(hits) < min_hits:
            errors.append(
                "Section '%s' for '%s' lacks concrete specification keywords %s (found %s)."
                % (sec_title, item["label"], item["detail_keywords"], hits)
            )
            missing.append(item["label"])
            continue

        if item.get("require_number") and not re.search(r"\d+", sec_body):
            errors.append("Section '%s' for '%s' requires concrete numeric values/formula." % (sec_title, item["label"]))
            missing.append(item["label"])
            continue

        covered.append(item["label"])

    return {
        "passed": len(errors) == 0,
        "errors": errors,
        "covered": covered,
        "missing": missing,
    }
