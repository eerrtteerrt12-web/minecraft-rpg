# -*- coding: utf-8 -*-
"""
Configuration, read-only legacy loader (bytecode-disabled), preservation SHA-256 manifest,
and TargetContext for tests/e2e_v2/.
"""

import hashlib
import importlib.util
import sys
from dataclasses import dataclass, field
from pathlib import Path
from typing import Dict, Optional, Tuple

DEFAULT_PROJECT_ROOT = Path(r"C:\Users\eerrt\OneDrive\Documents\마인크래프트")
DEFAULT_SERVER_ROOT = Path(r"C:\마인크래프트 로컬")

V2_GAME_PORT = 25568
V2_QA_PORT = 25650
FORBIDDEN_PORTS = {25565, 25566, 25567, 25649}
FORBIDDEN_WORLD_NAMES = {
    "world_flat_dev",
    "world_three_continents_1_32",
    "world_three_continents_outline",
    "world",
}

CANVAS_WIDTH = 1800
CANVAS_DEPTH = 1280
SEA_LEVEL = 62
MIN_Y = -64
MAX_Y = 319

# Exact SHA-256 & byte-size manifest captured before V2 redesign
TESTS_E2E_MANIFEST: Dict[str, Tuple[int, str]] = {
    "README.md": (4846, "b0912f1b403bffcc30907dd5e998445f54d02eb8df405669b60819c91f8246f2"),
    "doc_validators.py": (19594, "67be463381fc802b0ec12ddc4154b8e776b316640be671db1d612358caec7c29"),
    "fixtures/__init__.py": (81, "5a450629126658ac88cce775ff6d27d8bd0643a8f138db394ac41cd18854b111"),
    "fixtures/self_test_builder.py": (52926, "7081402f8c9d85d70d1def3454f99cbf7eebbe739b830b731a6938ec1ede5d9c"),
    "java/E2EContractHarness.java": (117625, "a6c9775c25fcb701639b0288f52d980195e6916e2127470a11c1bf6607e63cc6"),
    "mca_reader.py": (59540, "a3644372c05256c4c020a76c0ca08d8e0db467e9bd15cdbcd83b9149648ce993"),
    "run_e2e.ps1": (3515, "690d3030fa5d57ad2fe83ada814c3ddf52e9c3931ceab5a489c198af15511b61"),
    "run_e2e.py": (74827, "87f5d27908fc68b781da6a5da3b0600e1081e6fc8f2546ed877781253f253cf3"),
}

MAPS_1ST_PASS_MANIFEST: Dict[str, Tuple[int, str]] = {
    "build-continents-outline.js": (9046, "c8bad78eb8c8673f5005297d8d861322892531191418561d3d84bb9aa17551b4"),
    "build-outline-markers.py": (18538, "a4b3ed1795f24b46c7495a6a0ba64d00e293c3f4bb96f49ec1ea893f3e155f3a"),
    "build-outline.py": (12927, "a14c740ed5b99e986419f21a1eafc18ab17d58d238aa76aec94fad2912f37670"),
    "build-worldpainter.js": (1750, "4019861dd88d09929567b60cfda90d5a752bd165485e1b153ef8ef5e830f1efb"),
    "continents-height-16bit.png": (3759183, "1eb48ca8c61553aeb1ff419ebb37f23ffdfb878aac352196c56b0dd3b7c7e586"),
    "continents-outline-map.png": (1593452, "699f456b90a9cf7eba1366381dc9feb8dc383eca0fce2c8aea7a1bef078fccb1"),
    "continents-outline-terrain.json": (1201, "01d9cdb8e3fdbd5e05deaa61e5add8376822c05eb65e13dbbcd5cb69985ea137"),
    "continents-outline-terrain.png": (1566162, "0631b832e84484ff72c72c53f26c289d3ddbfe148c7df9dc7f999e7ff6928a45"),
    "continents-preview.png": (1497278, "8b0ad7683ea335f352d3911314b1d540f225df638f95ef1f1ef25bd7adad88b6"),
    "export-continents.js": (2721, "2859442ae1f6416911c4033221560384b24ed2c2e465f3922649682ac4045e39"),
    "generate-continents.py": (10277, "61e9159307feef338f9f3e40845169550702d12a7ef2e0efe23f95b3fc3a4ccb"),
    "outline-design.py": (9032, "0aa8ba64eb10833d8082d2aa6b1bc8c9161befdad0d892782ce69b187dcf479a"),
    "outline-locations.json": (47225, "43994fc7ffd6dd8847b3e2e882eb6a0046bbcfdc898e846d8a52e51a490d9474"),
    "outline-template.html": (5936, "954936b296467b7b7831f86133d270a853d3a0c163f91785e11f54bba2637031"),
    "render-outline-map.ps1": (3881, "20ea139aca7a1216831c8de7cab541173c5c280e608bed96e748563d8c802523"),
    "three-continents-atlas.html": (81085, "2f62685b7ce88ee5749cdb022c8edf57b1a99881052dd59eaf0da097da0c5f4d"),
    "three-continents-outline.world": (4279321, "a2c37f2b175926299bc7fd810e3a1edd674038fd964e696d95178570a63bd942"),
    "three-continents-overview.world": (4692044, "db5ddd726d243a523c4752f580c4ad928d545557d9d35e230645d07e3910f3ff"),
    "대륙-검증-좌표.md": (3519, "16ac1ffccd9d528f2e1d817b05760c34a7dd0e9bcb2c946ed460314aaffc6350"),
}

WORK_RPG9_QA_EXPECTED_COUNT = 489
WORK_RPG9_QA_MANIFEST: Dict[str, Tuple[int, str]] = {
    "server.properties": (1513, "513d252a767231ee4beb05b32bce4cddd170ab5ef2a7f3fb6435659f2c4c1baa"),
    "plugins/IsekaiRpg-0.1.0.jar": (157026, "3f4b485a864052fb816839846d617de02526242f68efe73917bcdededf85bc1d"),
    "plugins/IsekaiRpg/config.yml": (1765, "b55f8babd311a2c37e4fa980b40c0b57990239c889c6d4471e9a6725127fade1"),
    "plugins/IsekaiRpg/outline-locations.json": (47225, "43994fc7ffd6dd8847b3e2e882eb6a0046bbcfdc898e846d8a52e51a490d9474"),
    "verification/trial.py": (9145, "d211e4e219a5c89b0e9862c26c65df4ad333b2d9ed2861503492854627f484e6"),
    "verification/item_guards.py": (3337, "9b42eb9acf0cca009488af2db9a39f710b8fce5197a636038784844485e86fa8"),
    "verification/results.log": (1067, "484660a629d82a80a2cabccc6fd3ae0641e9942a36bded5780789c769c130e93"),
    "verification/trial.log": (16145, "92615df15ed910f979d8abafb3e37e385fe6a83eac715a99f6392ed91b15906f"),
    "verification/restart.log": (9744, "98f97183772046e294d6a7c0788cef75e6e5979876f0f0b5acfc30f10deb0220"),
    "verification/item-guards.log": (245, "470e752fdeb1a52f6c1c3c1c103113d5db89aea3165a9bb6c71b9b413f43eb31"),
    "world_three_continents_outline/level.dat": (1772, "aa193ded2857fc44bb7b9d8667b616a68d03633952258823900453f040e06c19"),
}

OUTLINE_DEV_MANIFEST: Dict[str, Tuple[int, str]] = {
    "server.properties": (1507, "cfa3b5476111e4ecd8b8ab3d2185f0081ff9323f41ec3807ee0a0b665ed97de4"),
    "terrain-world-verification.json": (468, "a954f4ae3ade8b761e998b2d44138e8652102b2000ab938d14e7f36055a41b9c"),
    "world_three_continents_outline/level.dat": (1775, "fa9a24eb9d2191e29d1e5fe2fc9fedcc1af4d5260a34ca3d5cb548b3fed0b80c"),
    "world_three_continents_outline/region/r.0.0.mca": (4485120, "bcee6499e0c5cafccabc0e124701c94a8406c06fc868e89a084970a6ef0610e7"),
    "world_three_continents_outline/region/r.0.1.mca": (5935104, "705da7824d816ada9cdc1423c755c60c5ee3a6bac9c60ce814c3beb066634643"),
    "world_three_continents_outline/region/r.0.2.mca": (2105344, "3a2d30f28bc2dcf27a96daeac202da233ea87e8df016b97ab452534ac87c008b"),
    "world_three_continents_outline/region/r.1.0.mca": (5087232, "0988b679dbabccf3b0b2ffd7e14370c71deefe9924d2d3ab788eb20e71057659"),
    "world_three_continents_outline/region/r.1.1.mca": (7286784, "22b2312c6a7be3d688428ec701e3fc749fcd5fb0eedef94ad1f21fa6f61e8a7a"),
    "world_three_continents_outline/region/r.1.2.mca": (2113536, "ebff97a5a29466a7920d881bba1b42779246773f8a27657d41ae7a944376150c"),
    "world_three_continents_outline/region/r.2.0.mca": (4730880, "cf80b3326ad476282565d4c48fe897cbd636a1c14b515ebaf15f1d41c9237ce0"),
    "world_three_continents_outline/region/r.2.1.mca": (5947392, "19ea119e97ac75fa29b5d61c816ad60e797a8d1ba99443805e58987450476868"),
    "world_three_continents_outline/region/r.2.2.mca": (2453504, "2172430e65d80e9e39a26de6f6655da87585966000016057cd86af0287723f96"),
    "world_three_continents_outline/region/r.3.0.mca": (3600384, "e6d72d350ffc032bdd8252e4c991883df2f84259235fe008dda3d4a5e9a2b606"),
    "world_three_continents_outline/region/r.3.1.mca": (4001792, "9294f01a82c5f6e0fc8885e92975129788c4ca62ce21c893f3bff0d2221398ae"),
    "world_three_continents_outline/region/r.3.2.mca": (1646592, "2f4388132ef20b4054a0bf6fd337cd7c063d4294c71b58f88a3768a75f276b0b"),
}

BASELINE_TICKET_IDS = [f"RPG 총괄-{i}" for i in range(1, 10)]

# Exact SHA-256 of the untouched pre-v2 prefix of 개발자-소통.md (everything before "### [RPG 총괄-10]", LF-normalized UTF-8)
COMM_BASELINE_PREFIX_SHA256 = "4ff445bd10c374404395b93dbe7a3311f0c0bbf32a67efb5732d1c7117497cd8"

BASELINE_TICKET_ANCHORS: Dict[str, Tuple[str, ...]] = {
    "RPG 총괄-1": (
        "### [RPG 총괄-1] [요청] 2번 왕국 시작 촌락 구현",
        "RPG 총괄 → 월드·건축 팀장",
        "work/hamlet-layout.html",
        "소환점 (363, 69, 116)",
        "능선 최고점 (422, 114, 38)",
        "서버 블록 검사 659개 모두 통과",
        "2026-11-26 | 월드·건축 직원 | 확인 범위:",
    ),
    "RPG 총괄-2": (
        "### [RPG 총괄-2] [요청] Paper 1.21.8 RPG 코어 플러그인 및 상태창·방어도·초기 콘텐츠 구현",
        "RPG 총괄 → RPG 시스템·콘텐츠 직원",
        "2026-11-26 | RPG 시스템·콘텐츠 직원 | 구현 완료",
    ),
    "RPG 총괄-3": (
        "### [RPG 총괄-3] [요청] 현실적 무게감 전투·부위별 타격 판정 및 지성체 사망 집계·멸망 루프 기초 구현",
        "RPG 총괄 → 전투·몬스터·보스 직원",
        "2026-11-26 | 전투·몬스터·보스 직원 | 구현 완료",
    ),
    "RPG 총괄-4": (
        "### [RPG 총괄-4] [요청] 2번 왕국 시작 촌락 2차 완성(내륙 평지·6농가·내부 수정) 및 서버 통합 검증",
        "RPG 총괄 → 월드·건축 직원",
        "world_flat_dev",
    ),
    "RPG 총괄-5": (
        "### [RPG 총괄-5] [요청] 세 대륙 임시 맵 제작 및 접속 검증",
        "127.0.0.1:25566",
        "2,304,000칸 일치",
    ),
    "RPG 총괄-6": (
        "### [RPG 총괄-6] [요청] 전투·스탯 아웃라인 검토 및 설계 견적 작성",
        "47~74인일",
    ),
    "RPG 총괄-7": (
        "### [RPG 총괄-7] [요청] 세 대륙·7왕국 지도와 테스트 촌락 건축",
        "솔샘뜰 소환점 (623, 81, 621)",
        "월드·건축 팀장 → 월드·건축 직원",
    ),
    "RPG 총괄-8": (
        "### [RPG 총괄-8] [요청] 던전 등급·배치 기준과 철골렘 시험 보스",
        "HAMLET_IRON_GOLEM",
        "전투·몬스터·보스 팀장 → 전투·몬스터·보스 직원",
    ),
    "RPG 총괄-9": (
        "### [RPG 총괄-9] [요청] 전체 지도 클릭 이동·원주민·검사 전직 테스트",
        "work/.rpg-9-qa",
        "RPG 시스템·콘텐츠 팀장 → RPG 시스템·콘텐츠 직원",
        "2026-11-27 | RPG 시스템·콘텐츠 직원 |",
    ),
}

EXPECTED_FIXED_ROLES = {
    "RPG 총괄",
    "RPG 총괄 직원",
    "월드·건축 팀장",
    "월드·건축 직원",
    "전투·몬스터·보스 팀장",
    "전투·몬스터·보스 직원",
    "RPG 시스템·콘텐츠 팀장",
    "RPG 시스템·콘텐츠 직원",
}


def file_sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while True:
            chunk = f.read(65536)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


_LEGACY_CACHE: Dict[str, object] = {}


def load_legacy_module(module_name: str, project_root: Optional[Path] = None):
    """
    Import tests/e2e/<module_name>.py strictly read-only with sys.dont_write_bytecode = True
    so tests/e2e/__pycache__ is never mutated.
    """
    root = Path(project_root or DEFAULT_PROJECT_ROOT)
    file_path = root / "tests" / "e2e" / f"{module_name}.py"
    cache_key = f"{module_name}::{file_path.resolve()}"
    if cache_key in _LEGACY_CACHE:
        return _LEGACY_CACHE[cache_key]

    prev_dont_write = sys.dont_write_bytecode
    sys.dont_write_bytecode = True
    try:
        spec = importlib.util.spec_from_file_location(f"_legacy_ro_{module_name}", str(file_path))
        if spec is None or spec.loader is None:
            raise ImportError(f"Unable to load legacy module from {file_path}")
        mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(mod)
        _LEGACY_CACHE[cache_key] = mod
        return mod
    finally:
        sys.dont_write_bytecode = prev_dont_write


@dataclass
class TargetContext:
    project_root: Path = field(default_factory=lambda: DEFAULT_PROJECT_ROOT)
    server_root: Path = field(default_factory=lambda: DEFAULT_SERVER_ROOT)
    is_self_test: bool = False
    live: bool = False
    run_legacy_selftest: bool = False
    mca_bounds: Tuple[int, int, int, int] = (0, 0, CANVAS_WIDTH, CANVAS_DEPTH)
    legacy_root: Path = field(default_factory=lambda: DEFAULT_PROJECT_ROOT)
    preservation_manifest: Optional[dict] = None
    mock_status_port: Optional[int] = None

    @property
    def v2_maps_dir(self) -> Path:
        return self.project_root / "maps" / "v2"

    @property
    def v2_data_dir(self) -> Path:
        return self.v2_maps_dir / "data"

    @property
    def v2_server_dir(self) -> Path:
        return self.server_root / "three-continents-v2-dev"

    @property
    def v2_world_dir(self) -> Path:
        return self.v2_server_dir / "world_three_continents_v2"

    @property
    def v2_qa_dir(self) -> Path:
        return self.project_root / "work" / "v2-qa"


_ACTIVE_CONTEXT: Optional[TargetContext] = None


def set_target_context(ctx: TargetContext) -> None:
    global _ACTIVE_CONTEXT
    _ACTIVE_CONTEXT = ctx


def get_target_context() -> TargetContext:
    global _ACTIVE_CONTEXT
    if _ACTIVE_CONTEXT is None:
        _ACTIVE_CONTEXT = TargetContext()
    return _ACTIVE_CONTEXT
