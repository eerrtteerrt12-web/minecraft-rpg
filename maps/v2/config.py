"""Canonical configuration, verified WPCore IDs, bounding boxes, and site definitions for Erdea v2."""

from __future__ import annotations

WIDTH = 1800
DEPTH = 1280
MIN_Y = -64
MAX_Y = 319
SEA_LEVEL = 62
SEED = 20261127

WORLD_NAME = "world_three_continents_v2"
SCALE = "1:32"

# Explicit v2 HAMLET_BOX and isolated Iron Golem arena (disjoint from W1, W3, Mirror Lake)
HAMLET_BOX = (605, 605, 670, 655)  # x_min, z_min, x_max, z_max
ARENA_BOX = (656, 626, 668, 636)

# Continent and hazard bounding boxes (x_min, z_min, x_max, z_max)
BBOX_SOLARIS = (75, 365, 1085, 1025)
BBOX_CAELUM = (1275, 365, 1745, 1210)
BBOX_ASHVEIL = (640, 35, 1240, 265)

BBOX_MAELSTROM = (1135, 450, 1230, 690)
BBOX_RAZOR_REEF = (1120, 720, 1245, 920)
BBOX_ABYSSAL_TRENCH = (950, 272, 1260, 358)

# Solaris 5 coastal / inland sea features
BBOX_FROSTWIND_FJORD = (110, 410, 245, 555)
BBOX_CRESCENT_BAY = (95, 620, 205, 750)
BBOX_WHITE_OATH_GULF = (360, 855, 530, 950)
BBOX_LACUS_SPECULUM = (645, 540, 720, 595)
BBOX_TWIN_DELTA = (940, 650, 1085, 815)

# Solaris 5 Wilds
BBOX_WILD_GREAT_MARSH = (865, 700, 975, 785)
BBOX_WILD_ROT_MARSH = (915, 775, 1025, 870)
BBOX_WILD_THUNDER = (245, 445, 340, 555)
BBOX_WILD_UNDEAD = (635, 770, 780, 895)
BBOX_NIGHT_CITY = (962, 650, 1022, 710)

# 7 Natural Wonders
BBOX_W1_VITRIFIED_RIFT = (690, 485, 750, 545)
BBOX_W2_CRYSTAL_CASCADE = (785, 515, 845, 575)
BBOX_W3_GREAT_TREE = (785, 690, 855, 755)
BBOX_W4_SALT_LAKE = (405, 665, 475, 725)
BBOX_W5_BASALT_CHOIR = (145, 500, 195, 560)
BBOX_W6_CAELUM_CALDERA = (1420, 655, 1535, 775)
BBOX_W7_MIRROR_LAKES = (860, 100, 1020, 200)
W7_CENTER = (940, 150)
W7_TERRACE_RADIUS = 95

# Verified 91 Minecraft1_21Biomes IDs from WPCore.jar
BIOME_NAME_TO_ID = {
    "ocean": 0,
    "plains": 1,
    "desert": 2,
    "windswept_hills": 3,
    "forest": 4,
    "taiga": 5,
    "swamp": 6,
    "river": 7,
    "nether_wastes": 8,
    "the_end": 9,
    "frozen_ocean": 10,
    "frozen_river": 11,
    "snowy_plains": 12,
    "snowy_mountains": 13,
    "mushroom_fields": 14,
    "mushroom_field_shore": 15,
    "beach": 16,
    "desert_hills": 17,
    "wooded_hills": 18,
    "taiga_hills": 19,
    "mountain_edge": 20,
    "jungle": 21,
    "jungle_hills": 22,
    "sparse_jungle": 23,
    "deep_ocean": 24,
    "stony_shore": 25,
    "snowy_beach": 26,
    "birch_forest": 27,
    "birch_forest_hills": 28,
    "dark_forest": 29,
    "snowy_taiga": 30,
    "snowy_taiga_hills": 31,
    "old_growth_pine_taiga": 32,
    "giant_tree_taiga_hills": 33,
    "windswept_forest": 34,
    "savanna": 35,
    "savanna_plateau": 36,
    "badlands": 37,
    "wooded_badlands": 38,
    "badlands_plateau": 39,
    "small_end_islands": 40,
    "end_midlands": 41,
    "end_highlands": 42,
    "end_barrens": 43,
    "warm_ocean": 44,
    "lukewarm_ocean": 45,
    "cold_ocean": 46,
    "deep_warm_ocean": 47,
    "deep_lukewarm_ocean": 48,
    "deep_cold_ocean": 49,
    "deep_frozen_ocean": 50,
    "the_void": 127,
    "sunflower_plains": 129,
    "desert_lakes": 130,
    "windswept_gravelly_hills": 131,
    "flower_forest": 132,
    "taiga_mountains": 133,
    "swamp_hills": 134,
    "ice_spikes": 140,
    "modified_jungle": 149,
    "modified_jungle_edge": 151,
    "old_growth_birch_forest": 155,
    "tall_birch_hills": 156,
    "dark_forest_hills": 157,
    "snowy_taiga_mountains": 158,
    "old_growth_spruce_taiga": 160,
    "giant_spruce_taiga_hills": 161,
    "modified_gravelly_mountains": 162,
    "windswept_savanna": 163,
    "shattered_savanna_plateau": 164,
    "eroded_badlands": 165,
    "modified_wooded_badlands_plateau": 166,
    "modified_badlands_plateau": 167,
    "bamboo_jungle": 168,
    "bamboo_jungle_hills": 169,
    "soul_sand_valley": 170,
    "crimson_forest": 171,
    "warped_forest": 172,
    "basalt_deltas": 173,
    "dripstone_caves": 174,
    "lush_caves": 175,
    "pale_garden": 245,
    "cherry_grove": 246,
    "mangrove_swamp": 247,
    "deep_dark": 248,
    "frozen_peaks": 249,
    "grove": 250,
    "jagged_peaks": 251,
    "meadow": 252,
    "snowy_slopes": 253,
    "stony_peaks": 254,
}
VALID_BIOME_IDS = frozenset(BIOME_NAME_TO_ID.values())
ASHVEIL_ALLOWED_BIOMES = frozenset({
    BIOME_NAME_TO_ID["meadow"],
    BIOME_NAME_TO_ID["plains"],
    BIOME_NAME_TO_ID["sunflower_plains"],
    BIOME_NAME_TO_ID["flower_forest"],
})

# Strictly built-in WorldPainter Terrain enum names (verified in WPCore.jar)
TERRAIN_PALETTE = [
    "GRASS",                # 0
    "DIRT",                 # 1
    "SAND",                 # 2
    "SANDSTONE",            # 3
    "STONE",                # 4
    "ROCK",                 # 5
    "WATER",                # 6
    "SNOW",                 # 7
    "DEEP_SNOW",            # 8
    "GRAVEL",               # 9
    "CLAY",                 # 10
    "OBSIDIAN",             # 11
    "MYCELIUM",             # 12
    "PERMADIRT",            # 13
    "PODZOL",               # 14
    "RED_SAND",             # 15
    "HARDENED_CLAY",        # 16
    "WHITE_STAINED_CLAY",   # 17
    "ORANGE_STAINED_CLAY",  # 18
    "YELLOW_STAINED_CLAY",  # 19
    "CYAN_STAINED_CLAY",    # 20
    "PURPLE_STAINED_CLAY",  # 21
    "BROWN_STAINED_CLAY",   # 22
    "MESA",                 # 23
    "RED_DESERT",           # 24
    "RED_SANDSTONE",        # 25
    "GRANITE",              # 26
    "DIORITE",              # 27
    "ANDESITE",             # 28
    "STONE_MIX",            # 29
    "BARE_GRASS",           # 30
    "BEACHES",              # 31
    "DEEPSLATE",            # 32
    "TUFF",                 # 33
    "BASALT",               # 34
    "BLACKSTONE",           # 35
    "SOUL_SAND",            # 36
    "SOUL_SOIL",            # 37
    "CALCITE",              # 38
    "MUD",                  # 39
    "MOSS",                 # 40
    "PALE_MOSS",            # 41
    "GRASS_PATH",           # 42
]
TERRAIN_INDEX = {name: idx for idx, name in enumerate(TERRAIN_PALETTE)}

REGION_LEGEND = {
    0:  {"code": "ocean", "name": "원양 바다", "category": "ocean", "continent": "ocean"},
    1:  {"code": "K01", "name": "탈라사 해안연맹", "category": "kingdom", "continent": "solaris"},
    2:  {"code": "K02", "name": "발렌티아 왕국", "category": "kingdom", "continent": "solaris"},
    3:  {"code": "K03", "name": "오르덴 신성교국", "category": "kingdom", "continent": "solaris"},
    4:  {"code": "K04", "name": "드라켄가드 산악령", "category": "kingdom", "continent": "solaris"},
    5:  {"code": "K05", "name": "바르카 상업연방", "category": "kingdom", "continent": "solaris"},
    6:  {"code": "K06", "name": "아스트라 왕립 마법원", "category": "kingdom", "continent": "solaris"},
    7:  {"code": "K07", "name": "일곱 탁자 연합", "category": "kingdom", "continent": "solaris"},
    10: {"code": "wild-great-marsh", "name": "거대 늪지대", "category": "wild", "continent": "solaris"},
    11: {"code": "wild-rot-marsh", "name": "부패 늪지대", "category": "wild", "continent": "solaris"},
    12: {"code": "wild-thunder", "name": "천둥의 산", "category": "wild", "continent": "solaris"},
    13: {"code": "wild-undead", "name": "언데드 평야", "category": "wild", "continent": "solaris"},
    14: {"code": "night-city", "name": "등잔가 유흥 지구", "category": "district", "continent": "solaris"},
    21: {"code": "W1", "name": "유리화 대균열", "category": "wonder", "continent": "solaris"},
    22: {"code": "W2", "name": "수정 폭포 분지", "category": "wonder", "continent": "solaris"},
    23: {"code": "W3", "name": "태고 거목 심림", "category": "wonder", "continent": "solaris"},
    24: {"code": "W4", "name": "백색 염호 · 침몰 유적", "category": "wonder", "continent": "solaris"},
    25: {"code": "W5", "name": "공명 현무암 성가대", "category": "wonder", "continent": "solaris"},
    26: {"code": "W6", "name": "천공 자철 아치 & 칼데라 천해", "category": "wonder", "continent": "caelum"},
    27: {"code": "W7", "name": "침묵의 거울 호수군 & 동심 테라스", "category": "wonder", "continent": "ashveil"},
    31: {"code": "sea-frostwind-fjord", "name": "칼바람 피오르", "category": "inland_sea", "continent": "solaris"},
    32: {"code": "sea-crescent-bay", "name": "초승달 내만 & 염등 석호", "category": "inland_sea", "continent": "solaris"},
    33: {"code": "sea-white-oath-gulf", "name": "백석 만", "category": "inland_sea", "continent": "solaris"},
    34: {"code": "lake-lacus-speculum", "name": "별거울 호수", "category": "inland_lake", "continent": "solaris"},
    35: {"code": "sea-twin-delta", "name": "동남 삼각주 내만", "category": "inland_sea", "continent": "solaris"},
    41: {"code": "caelum-volcanic-jungle", "name": "카엘룸 북부 화산·열대 원시림", "category": "continent_zone", "continent": "caelum"},
    42: {"code": "caelum-caldera-sea", "name": "카엘룸 중북부 칼데라 내해", "category": "continent_zone", "continent": "caelum"},
    43: {"code": "caelum-canyon-plateau", "name": "카엘룸 중남부 층상 고원 & 대협곡", "category": "continent_zone", "continent": "caelum"},
    44: {"code": "caelum-ice-archipelago", "name": "카엘룸 남부 빙벽 군도", "category": "continent_zone", "continent": "caelum"},
    50: {"code": "ashveil-plains", "name": "애쉬벨 절벽 고립 녹지", "category": "continent_zone", "continent": "ashveil"},
    61: {"code": "ocean-maelstrom", "name": "적도 폭풍대", "category": "ocean_hazard", "continent": "ocean"},
    62: {"code": "ocean-razor-reef", "name": "면도날 암초 열도", "category": "ocean_hazard", "continent": "ocean"},
    63: {"code": "ocean-abyssal-trench", "name": "북해 한류 해구 & 와류 해협", "category": "ocean_hazard", "continent": "ocean"},
    70: {"code": "hamlet-box", "name": "솔샘뜰 안전 생활권", "category": "hamlet", "continent": "solaris"},
}

KINGDOM_METADATA = {
    "K01": {"num": 1, "name": "탈라사 해안연맹", "code": "thalassia_coast", "color": "#38adc2"},
    "K02": {"num": 2, "name": "발렌티아 왕국", "code": "valentia_crown", "color": "#f0bf60"},
    "K03": {"num": 3, "name": "오르덴 신성교국", "code": "orden_theocracy", "color": "#ead9ff"},
    "K04": {"num": 4, "name": "드라켄가드 산악령", "code": "drakengard_march", "color": "#f47855"},
    "K05": {"num": 5, "name": "바르카 상업연방", "code": "varka_league", "color": "#72d4a6"},
    "K06": {"num": 6, "name": "아스트라 왕립 마법원", "code": "astra_magocracy", "color": "#929bf2"},
    "K07": {"num": 7, "name": "일곱 탁자 연합", "code": "skalkin_tribes", "color": "#d98bbb"},
}

# All 42 settlements: (id, name, type, kingdom, target_x, target_z, y_min, y_max, concept)
SETTLEMENTS = (
    # K01
    ("k01-capital-1", "염등항", "capital", "K01", 175, 645, 66, 76, "탈라사 해안연맹 수도. 초승달 내만의 자유 무역항."),
    ("k01-metropolis-1", "물문성", "metropolis", "K01", 225, 670, 68, 80, "염등 피오르 강 수문과 해상 요새가 맞물린 대도시."),
    ("k01-city-1", "갈매기 나루", "city", "K01", 235, 585, 66, 78, "칼바람 피오르 남안의 북방 항구 도시."),
    ("k01-village-1", "소금마당", "village", "K01", 165, 695, 65, 74, "염전 석호를 관리하는 해안 촌락."),
    ("k01-village-2", "어망골", "village", "K01", 185, 730, 65, 74, "남서 사취 안쪽의 어촌."),
    ("k01-village-3", "등불포", "village", "K01", 225, 715, 66, 78, "연안 등대와 암초 안내선이 정박하는 포구 마을."),
    # K02
    ("k02-capital-1", "해곡성", "capital", "K02", 540, 632, 74, 92, "발렌티아 왕국 왕도 아우레움의 해곡성 왕성."),
    ("k02-metropolis-1", "세 곡창의 문", "metropolis", "K02", 575, 695, 76, 95, "벨포르 동관. 세드릭 백작령 관문 대도시."),
    ("k02-city-1", "수레마루", "city", "K02", 520, 565, 76, 92, "중앙 평원 북부 교역로 집산 도시."),
    ("test-hamlet", "솔샘뜰", "village", "K02", 625, 628, 76, 84, "왕실 등록명 솔레이유 촌. 발렌티아 동부 곡창 계곡의 시작 촌락."),
    ("k02-village-1", "우물턱", "village", "K02", 552, 668, 76, 94, "해곡성 남측 석조 우물 촌락."),
    ("k02-village-2", "남창골", "village", "K02", 618, 725, 78, 96, "남부 곡창 지대와 바람누운 초원 경계 마을."),
    # K03
    ("k03-capital-1", "서약의 계단", "capital", "K03", 445, 785, 82, 106, "오르덴 신성교국 수도 루멘하임 성좌."),
    ("k03-metropolis-1", "백석회랑", "metropolis", "K03", 495, 772, 84, 108, "백석 협곡 관문 남측의 대성당 회랑 도시."),
    ("k03-city-1", "촛농장터", "city", "K03", 472, 828, 68, 84, "성수 순례강 연안 순례 물자 집산 도시."),
    ("k03-village-1", "종밭", "village", "K03", 412, 775, 80, 105, "백색 서약 단애 아래 성종 주조 촌락."),
    ("k03-village-2", "밀랍골", "village", "K03", 525, 795, 76, 96, "동쪽 순례길의 양봉·양초 촌락."),
    ("k03-village-3", "순례나루", "village", "K03", 422, 850, 65, 76, "백석 만 해식 절벽 품의 순례 항구 촌락."),
    # K04
    ("k04-capital-1", "쇠밧줄 성채", "capital", "K04", 365, 570, 96, 124, "드라켄가드 산악령 수도. 동측 산록 단구의 모험가 요새."),
    ("k04-metropolis-1", "천둥고개", "metropolis", "K04", 315, 605, 94, 118, "갈고리·천둥 산맥 유일의 대규모 마차 관문 대도시."),
    ("k04-city-1", "마지막 여관", "city", "K04", 425, 558, 78, 96, "산맥 동편 대하 발원 계곡의 모험가 집결 도시."),
    ("k04-village-1", "갈퀴턱", "village", "K04", 368, 520, 90, 118, "북부 광산 수로 초입의 산악 촌락."),
    ("k04-village-2", "바위샘", "village", "K04", 392, 595, 86, 112, "고원 약수터 곁의 전초 마을."),
    ("k04-village-3", "고갯불", "village", "K04", 365, 628, 84, 106, "천둥고개 동쪽 경사면의 봉화 마을."),
    # K05
    ("k05-capital-1", "열두 저울", "capital", "K05", 1010, 598, 66, 78, "바르카 상업연방 수도 자유항. 원양 항해 특허 본부."),
    ("k05-metropolis-1", "등잔가", "metropolis", "K05", 988, 672, 65, 74, "합법 길드 허가 운하 유흥·정보상 지구."),
    ("k05-city-1", "동수문", "city", "K05", 1062, 562, 64, 74, "솔라리스 동단 대삼각주 외항 수문 도시."),
    ("k05-village-1", "관세골", "village", "K05", 1055, 725, 66, 78, "남부 삼각주 운하 검문 촌락."),
    ("k05-village-2", "비단나루", "village", "K05", 1015, 515, 66, 78, "동북 해안 직물 하역 마을."),
    ("k05-village-3", "손바닥포", "village", "K05", 1058, 635, 65, 76, "삼각주 하중도 어선 집결 포구."),
    # K06
    ("k06-capital-1", "별추 원정", "capital", "K06", 845, 470, 92, 118, "아스트라 왕립 마법원 수도. 별추 산맥 북부 고원 단구."),
    ("k06-metropolis-1", "고요한 렌즈", "metropolis", "K06", 908, 495, 82, 106, "별추 분수령 북사면 마도 천문 관측 대도시."),
    ("k06-city-1", "반향석", "city", "K06", 955, 455, 72, 92, "삼각주 북만과 접한 마법 공방 도시."),
    ("k06-village-1", "달장독골", "village", "K06", 860, 420, 84, 106, "북해 절벽 인근 시약 숙성 촌락."),
    ("k06-village-2", "바람노루", "village", "K06", 795, 455, 86, 112, "서부 고원 능선의 약초·관측 촌락."),
    ("k06-village-3", "등사인 마을", "village", "K06", 915, 435, 80, 102, "동북 해안 등대 마법사 촌락."),
    # K07
    ("k07-capital-1", "일곱 탁자", "capital", "K07", 815, 810, 74, 92, "이종족 연합 수도. 스칼킨·정령·인간 사절 회의장."),
    ("k07-metropolis-1", "갈대합문", "metropolis", "K07", 872, 838, 66, 80, "늪지 서쪽 수로와 맞닿은 리저드맨 교역 대도시."),
    ("k07-city-1", "잎쇠 장시", "city", "K07", 792, 765, 76, 94, "태고 거목 심림 남단의 목공·약초 장시."),
    ("k07-village-1", "세 그루", "village", "K07", 855, 770, 74, 92, "거목 뿌리 군락과 거대 늪지 경계 촌락."),
    ("k07-village-2", "짚돌밭", "village", "K07", 795, 865, 78, 98, "남부 은빛 초원 경계의 석조 촌락."),
    ("k07-village-3", "버섯나루", "village", "K07", 855, 895, 68, 84, "남해안 갯벌과 균사 숲의 포구 마을."),
)

# Port / gate / border settlements subject to the >= 18 px dungeon buffer (alongside pb_defs)
PORT_GATE_SETTLEMENT_IDS = frozenset({
    "k01-capital-1",     # 염등항
    "k01-metropolis-1",  # 물문성
    "k01-city-1",        # 갈매기 나루
    "k01-village-3",     # 등불포
    "k03-village-3",     # 순례나루
    "k04-capital-1",     # 쇠밧줄 성채
    "k04-metropolis-1",  # 천둥고개
    "k05-capital-1",     # 열두 저울
    "k05-city-1",        # 동수문
    "k05-village-2",     # 비단나루
    "k05-village-3",     # 손바닥포
    "k07-metropolis-1",  # 갈대합문
    "k07-village-3",     # 버섯나루
})

TRUNK_ROAD_WAYPOINTS = [
    "k01-capital-1",     # 염등항 (175, 645)
    "k01-metropolis-1",  # 물문성 (225, 670)
    "k04-metropolis-1",  # 천둥고개 (315, 605)
    "k02-capital-1",     # 해곡성 (540, 632)
    "test-hamlet",       # 솔샘뜰 (625, 628)
    "river-pass",        # 두가래 합류점 (765, 610)
    "k05-capital-1",     # 열두 저울 (1010, 598)
    "k05-city-1",        # 동수문 (1062, 562)
]

TIER_MIN_DIST = {
    "OVERRANK": 110.0,
    "SSS": 85.0,
    "SS": 65.0,
    "S": 50.0,
    "A": 36.0,
    "B": 28.0,
    "C": 22.0,
    "D": 16.0,
    "E": 12.0,
    "F": 8.0,
}

TIER_Y_RANGE = {
    "OVERRANK": (56, 245),
    "SSS": (54, 245),
    "SS": (62, 210),
    "S": (62, 175),
    "A": (62, 155),
    "B": (64, 135),
    "C": (64, 120),
    "D": (64, 105),
    "E": (64, 96),
    "F": (64, 92),
}

# Canonical 55 Solaris dungeons (preserving maps/outline-design.py IDs, ranks, names, concepts)
# With v2 sector/region assignments including d-sss-01->K04, d-ss-02->K06 alpine, d-s-02->K02, d-s-03->K04, d-s-04->undead
SOLARIS_DUNGEONS = (
    ("d-overrank-01", "OVERRANK", "수평선 밑 봉인", "marsh_rot", "가장 깊은 이탄층의 오래된 제방을 역으로 따라 들어간다.", "범람한 둑길과 갈대섬", "이끼 묻은 수문과 진흙"),
    ("d-sss-01", "SSS", "낙뢰에 깨진 광산탑", "thunder_peak", "탑의 부러진 피뢰침이 마지막 골짜기를 가리킨다.", "노출된 바위 고개", "현무암과 피뢰침"),
    ("d-sss-02", "SSS", "돌아오지 않는 장례문", "undead_sunken", "묘표 한 줄을 지나 길이 끝나는 능선에 문이 세워져 있다.", "불 꺼진 장례길", "잔디 얹은 석실과 참나무"),
    ("d-ss-01", "SS", "조수 없는 수문", "coast_cave", "해식 동굴의 조개선 위에 수문만 남았다.", "간조에 드러나는 돌턱", "젖은 돌과 밧줄 고리"),
    ("d-ss-02", "SS", "거꾸로 선 관측소", "arcane_alpine", "무너진 별 관측기의 렌즈를 지나 지붕으로 들어간다.", "닫힌 전망대의 외곽 회랑", "유리와 자수정 주춧돌"),
    ("d-ss-03", "SS", "일곱 번째 묵언실", "holy_cliff", "절벽 벽감에서 봉인 계단이 꺾인다.", "순례길 뒤의 폐쇄 계단", "백색 돌의 부서진 아치"),
    ("d-s-01", "S", "범람한 수도원", "marsh_great", "물 밖의 종루에서 반쯤 잠긴 중문으로 내려간다.", "범람한 둑길과 갈대섬", "이끼 묻은 수문과 진흙"),
    ("d-s-02", "S", "무게를 잃은 창고", "highland_pass", "짐길 단절부에서 공중에 기운 들보를 발견한다.", "급경사와 끊어진 짐길", "깎은 석재와 버팀벽"),
    ("d-s-03", "S", "재와 번개의 도가니", "thunder_quarry", "빛 번짐이 드러내는 노천 채석터의 옆 입구.", "노출된 바위 고개", "현무암과 피뢰침"),
    ("d-s-04", "S", "빈 군막", "undead_steppe", "풀밭에 줄 맞춰 남은 말뚝의 끝이 입구다.", "불 꺼진 장례길", "잔디 얹은 석실과 참나무"),
    ("d-a-01", "A", "조가비 방파제", "coast", "부서진 사석 더미 아래 바닷물 통로.", "간조에 드러나는 돌턱", "젖은 돌과 밧줄 고리"),
    ("d-a-02", "A", "반향의 수직서고", "arcane", "단층을 따라 놓인 돌서랍과 비틀린 계단.", "닫힌 전망대의 외곽 회랑", "유리와 자수정 주춧돌"),
    ("d-a-03", "A", "저울추 저장고", "night_city", "버려진 검인 추를 쌓아 봉쇄한 문.", "여관 뒤 골목과 측문", "벽돌과 검은 떡갈나무"),
    ("d-a-04", "A", "검은 갈대의 은신처", "marsh_great", "갈대 운반 뗏목이 빠진 축대.", "범람한 둑길과 갈대섬", "이끼 묻은 수문과 진흙"),
    ("d-a-05", "A", "빛 받는 석실", "holy", "정오의 빛이 벽에 투영되는 단 하나의 문.", "순례길 뒤의 폐쇄 계단", "백색 돌의 부서진 아치"),
    ("d-b-01", "B", "빈 마구간 성채", "highland", "철편이 걸린 옛 마구간 현관.", "급경사와 끊어진 짐길", "깎은 석재와 버팀벽"),
    ("d-b-02", "B", "은진자 실험실", "arcane", "녹이 슨 추가 문을 세 번 스친다.", "닫힌 전망대의 외곽 회랑", "유리와 자수정 주춧돌"),
    ("d-b-03", "B", "열린 능묘", "south", "수레바퀴 너비만 한 묘지 옆 틈.", "불 꺼진 장례길", "잔디 얹은 석실과 참나무"),
    ("d-b-04", "B", "밀수품 배수구", "night_city", "직조소 아래 방수문 하나가 열려 있다.", "여관 뒤 골목과 측문", "벽돌과 검은 떡갈나무"),
    ("d-b-05", "B", "초승 모래굴", "coast", "모래턱과 바위 사이 초승달 모양의 입구.", "간조에 드러나는 돌턱", "젖은 돌과 밧줄 고리"),
    ("d-b-06", "B", "다리 없는 나루", "marsh_great", "끊어진 나무교 아래 석교의 하부.", "범람한 둑길과 갈대섬", "이끼 묻은 수문과 진흙"),
    ("d-c-01", "C", "석탄 종소리굴", "thunder", "광부가 신호를 남긴 매달린 종.", "노출된 바위 고개", "현무암과 피뢰침"),
    ("d-c-02", "C", "멈춘 시계방", "arcane", "회랑 끝의 물시계 저수조.", "닫힌 전망대의 외곽 회랑", "유리와 자수정 주춧돌"),
    ("d-c-03", "C", "곡물 환기통", "night_city", "식량창고 뒤 점검구.", "여관 뒤 골목과 측문", "벽돌과 검은 떡갈나무"),
    ("d-c-04", "C", "흰뿌리 양어장", "marsh_great", "그물 건조대 너머의 수차 밑.", "범람한 둑길과 갈대섬", "이끼 묻은 수문과 진흙"),
    ("d-c-05", "C", "안개 방앗간", "south", "이끼 낀 맷돌 뒤 낮은 문.", "불 꺼진 장례길", "잔디 얹은 석실과 참나무"),
    ("d-c-06", "C", "노란 밀랍고", "holy", "발자국이 끊기는 양초 저장대.", "순례길 뒤의 폐쇄 계단", "백색 돌의 부서진 아치"),
    ("d-c-07", "C", "목재 계류굴", "coast", "고정 밧줄이 수면 가까이 놓인 움푹한 곳.", "간조에 드러나는 돌턱", "젖은 돌과 밧줄 고리"),
    ("d-d-01", "D", "폐쇄된 소금창", "coast", "소금 건조장 반대편의 하역문.", "정착지 연결로 주변", "젖은 돌과 밧줄 고리"),
    ("d-d-02", "D", "곡괭이 휴게소", "thunder", "작업장 담벼락 옆 낮은 갱도.", "정착지 연결로 주변", "현무암과 피뢰침"),
    ("d-d-03", "D", "삼나무 검사소", "highland", "오래된 수레 검문소의 후문.", "정착지 연결로 주변", "깎은 석재와 버팀벽"),
    ("d-d-04", "D", "분필 동굴", "arcane", "흰 가루가 묻은 바위 굴뚝.", "정착지 연결로 주변", "유리와 자수정 주춧돌"),
    ("d-d-05", "D", "팻말 없는 지하실", "night_city", "빈 상가 앞 물동이 밑.", "운하 생활권 샛길", "벽돌과 검은 떡갈나무"),
    ("d-d-06", "D", "갈대편지 구덩이", "marsh_south", "말린 갈대 편지가 걸린 수문.", "정착지 연결로 주변", "이끼 묻은 수문과 진흙"),
    ("d-d-07", "D", "기운 울타리 터", "south", "경계 말뚝 끝에 있는 작은 조피.", "정착지 연결로 주변", "잔디 얹은 석실과 참나무"),
    ("d-d-08", "D", "돌절구 쉼터", "holy", "순례 참가자들이 남긴 낡은 절구 안편.", "정착지 연결로 주변", "백색 돌의 부서진 아치"),
    ("d-e-01", "E", "마른 어구간", "coast", "등대길 어구를 말리던 아치.", "정착지 연결로 주변", "젖은 돌과 밧줄 고리"),
    ("d-e-02", "E", "깨진 삽 창고", "thunder", "마른 골짜기에 묻힌 포대창.", "정착지 연결로 주변", "현무암과 피뢰침"),
    ("d-e-03", "E", "찢어진 지도막", "highland", "오래된 개척 도로 야영막.", "정착지 연결로 주변", "깎은 석재와 버팀벽"),
    ("d-e-04", "E", "잉크 항아리방", "arcane", "종이 작업장이 비운 옆문.", "정착지 연결로 주변", "유리와 자수정 주춧돌"),
    ("d-e-05", "E", "빈 서랍 회관", "night_city", "거래 내역함 뒤 짧은 계단.", "운하 생활권 샛길", "벽돌과 검은 떡갈나무"),
    ("d-e-06", "E", "개구리 못 차고", "merchant_east", "얕은 웅덩이에 걸친 썩은 보.", "정착지 연결로 주변", "이끼 묻은 수문과 진흙"),
    ("d-e-07", "E", "볏단 초소", "south", "풀 위의 오래된 경계 초소.", "정착지 연결로 주변", "잔디 얹은 석실과 참나무"),
    ("d-e-08", "E", "낮은 촛불 옆문", "holy", "정비 인부가 드나들던 옆쪽 입구.", "정착지 연결로 주변", "백색 돌의 부서진 아치"),
    ("d-e-09", "E", "게딱지 틈", "coast", "갯바위에 덧댄 부서진 돌문.", "정착지 연결로 주변", "젖은 돌과 밧줄 고리"),
    ("d-f-01", "F", "배통 작업대", "coast", "마을 길과 가까운 비어 있는 수리소.", "정착지 연결로 주변", "젖은 돌과 밧줄 고리"),
    ("d-f-02", "F", "첫 곡괭이굴", "thunder", "버려진 광장비 선반의 끝.", "정착지 연결로 주변", "현무암과 피뢰침"),
    ("d-f-03", "F", "수레바퀴 창고", "highland", "밭 가장자리의 버려진 턱.", "정착지 연결로 주변", "깎은 석재와 버팀벽"),
    ("d-f-04", "F", "모래시계 보관칸", "arcane", "길 옆 비어 있는 외부 창고.", "정착지 연결로 주변", "유리와 자수정 주춧돌"),
    ("d-f-05", "F", "홍차 저장고", "night_city", "상점 거리 툇마루 뒤의 창고문.", "운하 생활권 샛길", "벽돌과 검은 떡갈나무"),
    ("d-f-06", "F", "둑길 치마굴", "marsh_south", "나무판이 걸쳐진 얕은 둑.", "정착지 연결로 주변", "이끼 묻은 수문과 진흙"),
    ("d-f-07", "F", "풀밭 맹꽁이굴", "south", "길에서 보이는 작은 석재 구멍.", "정착지 연결로 주변", "잔디 얹은 석실과 참나무"),
    ("d-f-08", "F", "고해실 밑바닥", "holy", "마른 수로가 시작하는 돌발판.", "정착지 연결로 주변", "백색 돌의 부서진 아치"),
    ("d-f-09", "F", "마차 차양", "night_city", "비에 젖은 정비칸 뒤 회랑.", "운하 생활권 샛길", "벽돌과 검은 떡갈나무"),
    ("d-f-10", "F", "돌순례자의 벽감", "holy", "주 도로와 연결된 작은 벽감.", "정착지 연결로 주변", "백색 돌의 부서진 아치"),
)

# 10 Expedition dungeons (Caelum, Ocean, Ashveil)
EXPEDITION_DUNGEONS = (
    ("d-cae-overrank-01", "OVERRANK", "차원 닻 제어핵 폐허", "caelum_anchor", "천공 자철 아치 아래 잠긴 고대 행성 안정화 제어실(dimensional_anchor_core).", "칼데라 내해 자철 아치", "자철석과 구리 제어핵"),
    ("d-cae-sss-01", "SSS", "열기둥 용광로", "caelum_volcano", "활화산 분기공과 거목 뿌리가 얽힌 고대 합금 제련소.", "북부 화산 원시림 능선", "현무암 분기공과 합금 문"),
    ("d-cae-sss-02", "SSS", "얼음벽 심해 갑문", "caelum_ice", "빙하 해식 절벽 사이 얼어붙은 수직 수문탑.", "남부 빙벽 군도 해협", "얼음 기둥과 철제 갑문"),
    ("d-cae-ss-01", "SS", "붉은 절벽 공명실", "caelum_canyon", "협곡 중턱 암벽에 파인 고대 관측 회랑.", "카엘룸 대협곡 암벽", "붉은 사암 암벽 회랑"),
    ("d-cae-s-01", "S", "선착장 바깥 좌초선", "caelum_fjord", "자력 이상으로 절벽에 박힌 고대 강철선 잔해.", "카엘룸 서부 피오르", "좌초된 고대 강철 선체"),
    ("d-cae-s-02", "S", "붉은 메사의 계단정", "caelum_plateau", "붉은 사암 3단 고원 위의 천문 측정 우물.", "중남부 층상 고원", "사암 계단과 관측 우물"),
    ("d-sea-ss-01", "SS", "산호 소용돌이 등대", "ocean_razor_reef", "암초 군도 한가운데 반쯤 무너진 고대 항로 표지탑.", "면도날 암초 열도", "산호 석회암 등대 잔해"),
    ("d-sea-s-01", "S", "난파선 무덤 조타실", "ocean_maelstrom", "폭풍 와류 해역의 암초에 걸린 거대 원양선 선체.", "적도 폭풍대 와류", "침몰 원양선 갑판"),
    ("d-sea-a-01", "A", "유빙 경계 부표탑", "ocean_trench", "북해 해류 경계에 떠 있는 철제 관측 부표 기둥.", "북해 한류 해구 경계", "부식된 철제 관측 부표"),
    ("d-ash-a-01", "A", "침묵의 관측 지하실", "ashveil_w7", "거울 호수 가장자리 직교 구거 교차점 아래 봉인된 첫 시험장 계측실.", "동심 테라스 직교 구거", "이끼 낀 기하학 석실 입구"),
)

# 9 Special Sanctuaries
SANCTUARIES = (
    ("sanctuary-death-counter", "지성체 사망 카운터 성소", "sanctuary", 1515, 865, "카엘룸 대협곡 내부. 고대 비석 '◈ ⌬⍙⍜-Ⅶ [ 004,312 ] ⏣ ⎊⍧' 관측 성소."),
    ("sanctuary-central-altar", "중앙 최종 소환 제단", "sanctuary", 1495, 825, "카엘룸 중앙 메사 상단. 천사 유해 7개와 차원 닻 제어핵으로 제로스 발렌을 소환하는 제단."),
    ("sanctuary-angel-1", "멸망의 천사 1호 성소", "sanctuary", 295, 485, "솔라리스 천둥의 산 주능선. 폭풍과 피뢰 첨탑의 첫 번째 천사 강하 성소."),
    ("sanctuary-angel-2", "멸망의 천사 2호 성소", "sanctuary", 720, 515, "솔라리스 유리화 대균열. 열-마나 초기화 진원지의 두 번째 천사 강하 성소."),
    ("sanctuary-angel-3", "멸망의 천사 3호 성소", "sanctuary", 965, 815, "솔라리스 부패 늪지대. 변이 포자 심층 둑길의 세 번째 천사 강하 성소."),
    ("sanctuary-angel-4", "멸망의 천사 4호 성소", "sanctuary", 475, 895, "솔라리스 백석 만 해식 성주. 남서 해상 요새의 네 번째 천사 강하 성소."),
    ("sanctuary-angel-5", "멸망의 천사 5호 성소", "sanctuary", 1510, 445, "카엘룸 북부 화산·열대 원시림. 다섯 번째 천사 강하 성소."),
    ("sanctuary-angel-6", "멸망의 천사 6호 성소", "sanctuary", 1560, 895, "카엘룸 중남부 층상 고원. 여섯 번째 천사 강하 성소."),
    ("sanctuary-angel-7", "멸망의 천사 7호 성소", "sanctuary", 1470, 1115, "카엘룸 남부 빙벽 군도. 일곱 번째 천사 강하 성소."),
)

WONDERS = (
    ("wonder-w1", "W1 유리화 대균열", "wonder", "W1", 718, 512, "세라 아크라이트의 열-마나 초기화 폭격 진원지. 50m 낙차 유리질 흑요석 단층 협곡."),
    ("wonder-w2", "W2 수정 폭포 분지", "wonder", "W2", 815, 545, "고지대 설수가 3단 방해석·자수정 정동 화단(water_y=132, 108, 86)을 넘쳐 대하에 합류하는 비경."),
    ("wonder-w3", "W3 태고 거목 심림", "wonder", "W3", 820, 722, "초기화 파동을 흡수하며 거대화한 세계수 뿌리 군락과 공중 뿌리 다리."),
    ("wonder-w4", "W4 백색 염호 · 침몰 유적", "wonder", "W4", 440, 695, "해발 Y=69 내륙 폐쇄 염호. 하얀 거울 수면 아래 옛 기계문명 수도교 아치가 잠겨 있다."),
    ("wonder-w5", "W5 공명 현무암 성가대", "wonder", "W5", 172, 530, "육각 현무암 주상절리 해식 아치가 조수에 맞춰 저음 화음을 울리는 북서 해안 절벽."),
    ("wonder-w6", "W6 천공 자철 아치 & 칼데라 천해", "wonder", "W6", 1480, 715, "수몰 화산 칼데라 내해(water_y=72)를 가로지르는 부유 자철-구리 아치와 중앙 암초 섬."),
    ("wonder-w7", "W7 침묵의 거울 호수군 & 동심 테라스", "wonder", "W7", 940, 150, "눈·얼음 0칸의 에메랄드 초원 위 고원 거울 호수(water_y=96, 102)와 95px 동심 테라스·40px 구거."),
)
