# 마인크래프트 이세계 멀티플레이 오픈월드 RPG 세부 설계서

문서 버전: `2.0` · 작성일: `2026-11-27` · 작성: `RPG 총괄 직원`  
상위 기준 문서: [RPG 기획과 스토리](../RPG-기획과-스토리.md), [에르데아 대륙·비경 마스터 설계서](대륙-비경-마스터-설계.md), [전투·스탯 아웃라인](전투-스탯-아웃라인.md), [개발자 소통](../개발자-소통.md)  
구현 환경: Minecraft Java Edition `1.21.8` / Paper `1.21.8` / Java `21` (`IsekaiRpg` 플러그인)

> 본 문서는 `RPG-기획과-스토리.md`의 9개 후속 설계 항목과 내실 시스템, 9대 스탯(코어 6종 + 전투 확장 3종)·기어·스태미나 전투 체계, `K01..K07` 7왕국 정합표 및 Paper `1.21.8` 인터페이스 규약을 구체적·구현 가능 수준으로 확정한다.

---

## 목차

1. [대륙·왕국·인물 명칭 및 세력 상세 (후속 설계 ①)](#1-대륙왕국인물-명칭-및-세력-상세-후속-설계-①)
2. [2번 왕국 시작 촌락 첫 퀘스트 및 프롤로그 흐름 (후속 설계 ②)](#2-2번-왕국-시작-촌락-첫-퀘스트-및-프롤로그-흐름-후속-설계-②)
3. [스탯 체계(코어 6종 + 전투 확장 3종), 기어·스태미나, 인간 조건, 직업·전직 및 내실 시스템 (후속 설계 ③ + 내실)](#3-스탯-체계코어-6종--전투-확장-3종-기어스태미나-인간-조건-직업전직-및-내실-시스템-후속-설계-③--내실)
4. [통합 방어도(`UnifiedDefenseService`) 정확한 계산·회복식 (후속 설계 ④)](#4-통합-방어도unifieddefenseservice-정확한-계산회복식-후속-설계-④)
5. [지성체 분류, 사망 집계 임계값 및 2대륙 장치 숫자 규격 (후속 설계 ⑤)](#5-지성체-분류-사망-집계-임계값-및-2대륙-장치-숫자-규격-후속-설계-⑤)
6. [부식 진행 규칙, 최종전, 잔류/귀환 및 엔딩 폐쇄 규칙 (후속 설계 ⑥)](#6-부식-진행-규칙-최종전-잔류귀환-및-엔딩-폐쇄-규칙-후속-설계-⑥)
7. [소환 때 설명이 없었던 이유 (후속 설계 ⑦)](#7-소환-때-설명이-없었던-이유-후속-설계-⑦)
8. [차원 장벽 약화의 원인 (후속 설계 ⑧)](#8-차원-장벽-약화의-원인-후속-설계-⑧)
9. [음성 전용 통역 vs 간판·편지·장치 원문 보존 규칙 (후속 설계 ⑨)](#9-음성-전용-통역-vs-간판편지장치-원문-보존-규칙-후속-설계-⑨)
10. [Paper 1.21.8 모듈 훅, 부위 판정 및 이중 방어감소 방지 규격 (M2/M3/M4 연동)](#10-paper-1218-모듈-훅-부위-판정-및-이중-방어감소-방지-규격-m2m3m4-연동)

---

## 1. 대륙·왕국·인물 명칭 및 세력 상세 (후속 설계 ①)

### 1.1 세계와 세 대륙

| 구분 | 정식 명칭 | 코드 ID | 역할 및 특징 | 기획 정합성 |
|---|---|---|---|---|
| 세계 | **에르데아 (Erdea)** / 실험명 **Arc-07** | `world_erdea` | 플레이어가 현실에서 예고 없이 소환되는 이세계 | `RPG-기획과-스토리.md:8,32` |
| 중앙대륙 | **솔라리스 (Solaris)** | `continent_solaris` | 인간 왕국들과 아인종 지대가 공존하는 초반·중반 주 무대 | `RPG-기획과-스토리.md:25,27` |
| 두 번째 대륙 | **카엘룸 (Caelum)** | `continent_caelum` | 본편 중반 항해·차원 관문 진출지. 멸망한 3대륙 단서 및 사망 카운터 장치 위치 | `RPG-기획과-스토리.md:25,29,41` |
| 세 번째 대륙 | **애쉬벨 (Ashveil)** (구 **셀레니아**) | `continent_ashveil` | 차원 루프 이전 첫 시험장. 이미 멸망한 채 루프에 편입된 고대 기계문명 폐허 | `RPG-기획과-스토리.md:25,30,33` |

### 1.2 중앙대륙 7왕국 (`K01..K07`) 및 세력 평판 시스템 (`FactionService` 코드 브리지)

중앙대륙 솔라리스의 **지리적 7왕국 (`K01..K07`)**과 `FactionService` (`com.isekai.rpg.content`)의 7개 `factionId` 상수·별칭(`kingdom_1..4`)을 아래와 같이 단일 체계로 정합한다. 기존 `factionId` 문자열과 별칭은 100% 하위 호환을 유지한다.

| 지도 ID | 정식 왕국·세력명 | `factionId` (코드 계약) | 거점(수도/대도시/도시/촌락) 및 자연 국경 | 플레이어 상호작용 (정치·경제) |
|---|---|---|---|---|
| **K01** | **해안 왕국 — 탈라사 해안연맹** | `varka_league` 서해 연안 자치령 연계 *(확장 키 `thalassia_coast` 예약)* | 수도 **염등항**, 대도시 **물문성**, 도시 **갈매기 나루**, 촌락 소금마당·어망골·등불포 (동: 갈고리 산맥) | 해양 물류·염전·조수 관문 허가, 해안 의뢰 |
| **K02** | **발렌티아 왕국 (2번 중앙왕국)** | **`valentia_crown`** (`kingdom_2`, `valentia`) | 수도 **해곡성 / 아우레움**, 동부 대도시 **세 곡창의 문 / 벨포르 동관**, 도시 **수레마루**, 시작 촌락 **솔샘뜰 (왕실 등록명: 솔레이유 촌)**·우물턱·남창골 | 최강성 인간 왕국. 우호 시 세율 감면·왕실 보급·작위/소개장 개방, 적대 시 검문·수배 |
| **K03** | **오르덴 신성교국 (1번 신성왕국)** | **`orden_theocracy`** (`kingdom_1`) | 수도 **서약의 계단 / 루멘하임**, 대도시 **백석회랑**, 도시 **촛농장터**, 촌락 종밭·밀랍골·순례나루 (북: 백색 서약 산맥) | 성직/신성·마법 전직 및 고대 문자 감식 의뢰 |
| **K04** | **드라켄가드 산악령 (4번 모험가 왕국)** | **`drakengard_march`** (`kingdom_4`) | 수도 **쇠밧줄 성채**, 대도시 **천둥고개**, 도시 **마지막 여관**, 촌락 갈퀴턱·바위샘·고갯불 (천둥의 산 접경) | 변경 수비·모험가 길드 합동 토벌 및 리저드맨 분쟁 중재 |
| **K05** | **바르카 상업연방 (3번 상인왕국)** | **`varka_league`** (`kingdom_3`) | 수도 **열두 저울 / 바르카 자유항**, 대도시 **등잔가**(운하 유흥지구), 도시 **동수문**, 촌락 관세골·비단나루·손바닥포 | 시장 물가 보정·2대륙 카엘룸 원양 항해 허가·무역 호위 퀘스트 |
| **K06** | **아스트라 왕립 마법원 (마법사 왕국)** | `pioneer_guild` 학술연대 · 아우레움/별추 연계 *(확장 키 `astra_magocracy` 예약)* | 수도 **별추 원정**, 대도시 **고요한 렌즈**, 도시 **반향석**, 촌락 달장독골·바람노루·등사인 마을 (남: 별추 분수령·유리화 단층) | `SSS_ARCHMAGE` 및 마법탑 시련, 수정 폭포·별 관측소 연구 의뢰 |
| **K07** | **일곱 탁자 연합 (이종족 연합 왕국)** | **`skalkin_tribes`** + **`elemental_conclave`** + **`pioneer_guild`** 공동 의회 | 수도 **일곱 탁자**, 대도시 **갈대합문**, 도시 **잎쇠 장시**, 촌락 세 그루·짚돌밭·버섯나루 (태고 거목 심림·늪지 경계) | 인간·리저드맨(스칼-킨)·원시 정령(에테르 정령회) 공동 통치. 우호 시 비늘 경갑·`SPIRIT_BOUND` 해금, 학살 시 사망 카운터 급증 |
| **길드** | **이방인 개척자 길드** | **`pioneer_guild`** | 벨포르 지부 및 각 왕국 거점. 중간 합류 플레이어 사건 공유 허브 | 선행 사건 요약 열람, 공동 토벌·길드 상점 |

- **평판 수치 범위**: `-1000` ~ `+1000` (초기값 `0`, 단 `pioneer_guild`는 첫 퀘스트 진입 시 `+10`부터 시작 가능).
- **평판 등급 구간**:
  - `적대 (HOSTILE)`: `-1000 ~ -300` (선제 공격·상점 이용 불가·추적대 파견)
  - `경계 (WARY)`: `-299 ~ -50` (상점 가격 `+25%`, 일부 퀘스트 잠금)
  - `중립 (NEUTRAL)`: `-49 ~ +49` (기본 상호작용)
  - `우호 (FRIENDLY)`: `+50 ~ +299` (상점 가격 `-10%`, 일반 의뢰·보급 개방)
  - `신뢰 (TRUSTED)`: `+300 ~ +699` (상위 전직/특수 레시피 해금, 히든 세력 조건)
  - `동맹 (ALLIED)`: `+700 ~ +1000` (정치적 지원, 귀족 추천, 엔딩 연락 후보 등록)

### 1.3 핵심 인물 상세

| 인물명 | 역할 | 소속/배경 | 핵심 설정 및 시스템 연계 |
|---|---|---|---|
| **제로스 발렌 (Zeros Valen)** (`Architect-Alpha`) | 남용파 과학자 · **최종 보스** | 고대 기계문명 과학자(승자) | 지성체의 선택을 완전 계산하면 신이 될 수 있다고 믿고 리셋을 반복. 싫증이 나 관찰을 중단한 상태였으나 천사 전멸 후 강제 소환되어 최종전 보스로 등장 (`RPG-기획과-스토리.md:32,35,43`) |
| **세라 아크라이트 (Sera Arclight)** (`Proxy-Omega`) | 저지파 과학자 · **소환자** | 고대 기계문명 과학자(패배자) | 기계문명을 숨기기 위해 전 대륙 문명을 초기화했고, 패배 직전 차원 장벽 약화를 대비해 플레이어를 소환·상태창과 첫날 생존 좌표를 남긴 장본인 (`RPG-기획과-스토리.md:32,34-35,40`) |
| **세드릭 폰 발렌티아 백작** | **친플레이어 고위 귀족** | 발렌티아 동부 변경백(벨포르 영주) | 이방인을 경계하는 왕국 중앙 보수파와 달리 이방인의 가능성을 신뢰·후원. 본편 후반 핵심 아군이며 엔딩 **마지막 연락 수신자** 1순위 (`RPG-기획과-스토리.md:45`) |
| **마법탑 수석 카시안 (Cassian)** | **SSS급 마법사 NPC** (또는 플레이어 `SSS_ARCHMAGE` 멘토) | 아우레움 왕립 마법원 | 루프 정지 후 차원 귀환 술식을 보조하고 현실 연락용 공명 통신 장치 조율 (`RPG-기획과-스토리.md:44`) |

### 1.4 2번 왕국 시작 촌락: **솔레이유 촌 (Soleil Hamlet) / 솔샘뜰** NPC 배치 및 다중 프로파일 좌표

발렌티아 왕실 대장 정식 등록명 **솔레이유 촌(`Soleil Hamlet`, `Q001_SOLEIL_WELCOME`)**은 현지 민중·지도상 **솔샘뜰(`Solsaem-tteul`)**과 동일한 `K02` 시작 촌락이다. 1차 시안(`r.0.0.mca`, `ORIGIN_X = 352, ORIGIN_Z = 32`, `world` 오버월드 `X 352..511, Z 32..159`), `[RPG 총괄-1]`의 `사용자 수정 요청`(`work/build-hamlet.py` 기준 `ORIGIN_X = -3816, GROUND = 92, ORIGIN_Z = 2288`), `1차 아웃라인`(`solsam_outline`, `world_three_continents_outline`: `(623, 81, 621)`), 그리고 `v2 마스터 월드`(`world_three_continents_v2`: `K02` 동부 곡창 계곡 `HAMLET_BOX X 605..670, Z 605..655`, 소환점 `X~625, Z~628, Y 76..84`)는 지반 고도(`Y`)·우물 위치·농가 회전(`turn = 0,1,0,2,3,2`)이 다르므로, 단순 `(origin-x, origin-z)` 평행이동이 아니라 **`config.yml`의 다중 프로파일(`hamlet.active-profile`: `trial_r00` / `inland_3816` / `solsam_outline` / `world_flat_dev`, `origin-y` 포함 및 가구 방향 `facing` 기반 문/현관 오프셋)**을 사용한다.

> **활성 개발 월드(`world_flat_dev`) 전환 안내 (`개발자-소통.md § 현재 개발 환경` 라인 `:49-51`, `§ [RPG 총괄-4]` 라인 `:85`)**: 개발 서버의 활성 월드가 지표 `Y=64` 평지 월드(`world_flat_dev`, 자연 구조물 미생성)로 전환되었다. 아래 `trial_r00`(`world`) 및 `inland_3816`(`work/build-hamlet.py`, `-3816, 92, 2288`)은 이전 월드 기준의 보관(archived/baseline) 프로파일이며, M4(`[RPG 총괄-4]`)가 `world_flat_dev`에서 재개되어 새 평지 좌표를 확정하면 세 번째 `hamlet.profiles.world_flat_dev` 프로파일을 등록해 전환한다.

#### A. `trial_r00` 프로파일 (1차 시안 `r.0.0.mca` 실측 좌표)

| NPC ID | 이름 | 직책/역할 | 1차 시안 월드 좌표 (standing) | 연동 건물 및 비고 |
|---|---|---|---|---|
| `npc_haron` | **하론 (Haron)** | 은퇴 보급병 · 촌장 격 농부 | `(375, 68, 92)` | **농가 1** (`(375, 67, 88)`, `south`향, 문 `(375, 68, 91)`) 현관 앞 · 밀밭 `(360..370, 67, 71..82)` |
| `npc_mireille` | **미레유 (Mireille)** | 왕실 납품 약초/작물사 | `(409, 70, 73)` | **농가 2** (`(409, 69, 69)`, `south`향, 문 `(409, 70, 72)`) 현관 앞 · 당근/감자밭 `(416..428, 69, 63..75)` |
| `npc_garen` | **가렌 (Garen)** | 벨포르 순찰대원 · 가도 관리 | `(420, 69, 102)` | **교차로 우물** (`(424, 68, 104)`) 북서측 `dirt_path` 도로(`y=68` 노면, `y=69..73+` 완전 개방 `air`, 스폰 BFS 71보) |
| `npc_tobas` *(M4)* | **토바스 (Tobas)** | 농구·철물 수리공 | `(461, 69, 75)` | **농가 3** 터 (`(461, 68, 71)`) |
| `npc_lina` *(M4)* | **리나 (Lina)** | 길드 작물 중개인 | `(485, 67, 117)` | **농가 4** 터 (`(485, 66, 114)`) |
| `npc_orvan` *(M4)* | **오르반 (Orvan)** | 전직 사냥꾼 · 가죽공 | `(436, 69, 129)` | **농가 5** 터 (`(436, 68, 126)`) |
| `npc_emil` *(M4)* | **에밀 (Emil)** | 뒷산 약초꾼 | `(397, 69, 135)` | **농가 6** 터 (`(397, 68, 132)`) |

> **1차 시안 M4 (`[RPG 총괄-4]`) 정비 메모**: 현재 `r.0.0.mca`에서 우물 `(424, 68, 104)` 상부(`y=69..70`) 및 남측 `(424, 67, 107)`에는 `birch_leaves`/`oak_leaves`/`oak_log`가 겹쳐 있고, 농가 1·2 현관 좌측 `(374, 69, 92)`, `(408, 71, 73)`에 눈높이(`y+1`) 랜턴이 있으며, 문 안쪽 `y+1` 내부(`(375, 68, 90)`, `(409, 70, 71)`)가 채워져 있다. M4 시공 시 우물 간섭 수목을 제거하고, 현관 랜턴은 `build-hamlet.py:180` 규격대로 `h=4` (바닥 기준 `y+3`) 높이에 매달아 시야·동선 간섭을 없앤다.

#### B. `inland_3816` 프로파일 (`work/build-hamlet.py`: `ORIGIN_X = -3816, GROUND = 92, ORIGIN_Z = 2288`)

`House.build` 규격상 실내 바닥(`planks`)은 `GROUND + 1 = 93` (실내·현관 계단 서 있는 위치 `y = 94`), 앞길 노면은 `GROUND = 92` (도로 서 있는 위치 `y = 93`)이다. 각 가구 방향(`turn`: `0=south, 1=west, 2=north, 3=east`)에 따른 문·현관·앞길·NPC 좌표는 다음과 같다.

| 대상 / NPC ID | `turn` (방향) | 중심 (`y=93`) | 문 하단 (`y=94`) | 현관 계단 (`y=93`, standing `94`) | NPC/앞길 (`standing y=93`) | 밭 범위 (`X, Z`) |
|---|---|---|---|---|---|---|
| `spawn` | — | `(-3805, 92, 2372)` | — | — | `(-3805, 93, 2372)` | — |
| `npc_haron` (농가 1) | `0` (`south`) | `(-3794, 93, 2345)` | `(-3794, 94, 2349)` | `(-3794, 93, 2350)` | `(-3794, 93, 2351)` | `X -3813..-3799, Z 2324..2337` |
| `npc_mireille` (농가 2) | `1` (`west`) | `(-3762, 93, 2325)` | `(-3766, 94, 2325)` | `(-3767, 93, 2325)` | `(-3768, 93, 2325)` | `X -3753..-3737, Z 2317..2331` |
| `npc_garen` (우물) | — | `(-3743, 92, 2362)` | — | — | `(-3750, 93, 2362)` | 교차로 광장 서측 도로 |
| `npc_tobas` (농가 3) | `0` (`south`) | `(-3707, 93, 2327)` | `(-3707, 94, 2332)` | `(-3707, 93, 2333)` | `(-3707, 93, 2334)` | `X -3695..-3679, Z 2318..2332` |
| `npc_lina` (농가 4) | `2` (`north`) | `(-3683, 93, 2371)` | `(-3683, 94, 2367)` | `(-3683, 93, 2366)` | `(-3683, 93, 2365)` | `X -3692..-3675, Z 2383..2396` |
| `npc_orvan` (농가 5) | `3` (`east`) | `(-3733, 93, 2382)` | `(-3729, 94, 2382)` | `(-3728, 93, 2382)` | `(-3727, 93, 2382)` | `X -3756..-3742, Z 2375..2388` |
| `npc_emil` (농가 6) | `2` (`north`) | `(-3772, 93, 2392)` | `(-3772, 94, 2388)` | `(-3772, 93, 2387)` | `(-3772, 93, 2386)` | `X -3779..-3762, Z 2401..2414` |
| 주요 경로점 | — | — | — | — | 뒷산 샛길 시점 `(-3771, 93, 2338)` → 종점 `(-3773, 93, 2312)` / 동쪽 출구 `(-3626, 93, 2337)` | — |

---

## 2. 2번 왕국 시작 촌락 첫 퀘스트 및 프롤로그 흐름 (후속 설계 ②)

### 2.1 프롤로그 → 소환 흐름 (`RPG-기획과-스토리.md:39-40`)

1. **현실의 마지막 일상 (`PROLOGUE` 상태)**:
   - 플레이어 최초 접속 시(또는 `/prologue` 재확인), 서버는 짧은 대화형 선택지 프롬프트로 현실 공간(`집`, `직장`, `연구실`, `학교`)과 마지막 인연/동기(`가족과 재회`, `동료에게 돌아감`, `답답한 일상 탈출`, `미완의 책임`)를 `originLocation`, `originMotivation` 필드로 기록한다.
2. **소환 착지 (`SUMMONED`)**:
   - 섬광·음향 연출 후 솔레이유 촌 소환 둔덕(`trial_r00`: **`(363, 69, 116)`** / 발 위치 standing `(363, 68, 116)`, `inland_3816`: **`(-3805, 93, 2372)`**, `yaw = -90`, 동쪽 큰길 방향)에 스폰한다. (`trial_r00` 실제 서 있는 표면은 `(363, 67, 116)` `coarse_dirt`).
   - 기본 소지품: 아마포 셔츠(`NONE_SHIRT` 등급 상의), 빈 수통 1개, 상태창(`/status`, `/상태창`) 해금.
   - 소환 이유·차원 루프에 관한 설명은 일절 출력되지 않으며(`§ 7`), 첫 퀘스트 `Q001_SOLEIL_WELCOME`가 자동 수락된다.

### 2.2 첫 퀘스트: `Q001_SOLEIL_WELCOME` — 「낯선 하늘 아래, 첫 끼니와 발걸음」

| 단계 | 목표 ID | 대상/좌표 (`trial_r00` 기준) | 진행 내용 및 시스템 검증 포인트 | 완료 조건 및 보상 |
|---|---|---|---|---|
| **1단계** | `TALK_HARON` | **하론** · 농가 1 현관 `(375, 68, 92)` | 큰길 굽이 `(381, 67, 110)` → 샛길을 따라 농가 1 방문. 원주민 음성이 상태창으로 자동 통역됨을 자각(`VOICE_NPC_DIALOGUE`)하고, 촌락 표지판/안내문은 해독 불가 원문(`TEXT_SIGN`/`TEXT_BOOK_LETTER`)임을 체감. 하론이 발렌티아 왕국의 풍요와 촌락 생업을 소개. | 하론 대화 완료 → **빵 3개**, **촌락 안내서(원문 미번역 책)** 수령 |
| **2단계** | `CHECK_MIREILLE` | **미레유** · 농가 2 현관 `(409, 70, 73)` | 샛길을 걸어 농가 2 방문. 미레유가 이방인의 체격과 식사·수분의 필요(`HumanCondition`), `/status` 상태창과 통합 방어도를 설명하며 기본 가죽 조끼(`LIGHT`) 지급. | 빵 1개 이상 섭취 + `/status` 1회 이상 열기 → **가죽 조끼(`LIGHT`)**, **응급 붕대 2개** 수령 |
| **3단계** | `PATROL_SLIME` | **가렌** · `(420, 69, 102)` (우물 `(424, 68, 104)` 인접 도로) → 뒷산 초입 `(394, 74, 56)` 부근 | 교차로 우물에서 수통을 채운 뒤 뒷산 오솔길(`(402, 70, 78) → (394, 74, 56)`, standing Y 기준) 주변 **초원 슬라임(비지성체)** 3체를 처치하고 우물 북서측 도로의 가렌에게 보고. | 슬라임 3체 처치 + 가렌 보고 *(지성체 사망 카운터 `0` 증가 검증)* |

- **최종 보상**: `120 XP`, 은화 `50`, 업적 `이세계의 첫 걸음`, `valentia_crown +25`, `pioneer_guild +15`.
- **후속 연결 (`Q002_BELFORT_ROAD`)**: 가렌이 동쪽 큰길 출구 `(511, 69, 87)` (`inland_3816`: `(-3626, 93, 2337)`) 너머 준도시 **벨포르**의 세드릭 백작 파견관 앞으로 가는 소개장을 지급하며 1차 기본 직업 선택을 안내한다. (`inland_3816` 프로파일 활성화 시 모든 퀘스트 웨이포인트는 `§ 1.4 B` 표의 좌표를 사용한다.)

---

## 3. 스탯 체계(코어 6종 + 전투 확장 3종), 기어·스태미나, 인간 조건, 직업·전직 및 내실 시스템 (후속 설계 ③ + 내실)

### 3.1 6대 기본 스탯 (`StatType` — 영속 코어 스탯)

아래 마나 수치는 기존 시험판의 참조값입니다. 본편은 [마나와 지능의 역할](마나-마법-원거리-설계.md#마나와-지능)을 적용합니다. 마나의 기본량·회복·주문 위력 수치는 새 설계에서 조정합니다.

- **초기 스탯 (Lv.1)**: `STR = 10`, `AGI = 10`, `MANA = 10`, `VIT = 10`, `DEX = 10`, `DEF = 10`.
- **경험치 및 성장**:
  - 다음 레벨 필요 XP (정확한 정수 산술):
    $$\text{xpForNext}(L) = \frac{100 \times L \times (100 + 15 \times L)}{100} = L \times (100 + 15 \times L)$$
    - IEEE-754 `double` 연산(`Math.floor(100 * L * (1 + L * 0.15))`)은 `L=1` 등에서 이진 부동소수점 언더플로(`114.99999999999999 → 114`)를 일으키므로, 구현 시 반드시 정수 연산 `(long) L * (100L + 15L * L)`을 사용한다 (`Lv.1→2 = 115 XP`, `Lv.10→11 = 2,500 XP`, `L=1..49` 언더플로 `0`건).
  - 기본 최대 레벨: **`50`** (`config.yml` 설정 가능).
  - 기존 시험판의 초기 레벨업 자유 스탯 포인트는 **`+5`**입니다(`/status` UI에서 분배). 본편은 [레벨 구간별 스탯·스킬 포인트](성장-부활-인벤토리-설계.md#레벨과-투자-포인트)를 적용하며 구간 경계와 지급량을 조정합니다.

| 스탯 | 코드명 | 1포인트당 핵심 효과 | 인간 육체 제약 반영 |
|---|---|---|---|
| **힘** | `STR` | 근접 공격력 배율 `1.0 + (STR - 10) * 0.03` | 중갑(`HEAVY`) 착용 시 이동속도 페널티(`-12%`)를 `STR >= 25`부터 단계적 상쇄 |
| **민첩** | `AGI` | 이동속도 보정 `+min(0.35, (AGI - 10) * 0.008)`, 회피율 `min(20%, (AGI - 10) * 0.3%)` | 비현실적 비행/이단점프 금지, 지면 무게감과 낙하 충격 유지 |
| **마나** | `MANA` | 최대 마나 `50 + MANA * 10`, 재생 `1.0 + MANA * 0.15 /s`, 주문 위력 `+2% / pt` | 마나 0 도달 시 마법 시전 불가 및 피로도 상승 |
| **체력** | `VIT` | `humanMaxHp = 20.0 + min(20.0, (VIT - 10) * 0.4)` (**상한 `40.0`**), 비전투 방어도 회복 보정 | **고레벨도 순수 인간 HP는 20~40(하트 10~20칸)으로 제한** — 방어도 소진 시 치명적 |
| **손재주** | `DEX` | 부위 정밀 조준(`HEAD`/`LIMBS`) 판정 보정 `+0.5% / pt`, 제작 품질 `+1% / pt` | 활·단검·공구 정밀도 및 수복 효율 향상 |
| **방어도** | `DEF` | `maxDefense = max(20.0, 50.0 + (DEF - 10) * 10.0 + classDefenseBonus)` | 단일 통합 방어도 풀(`§ 4`), 장비 재질에 따라 실효율 증폭 |

### 3.1-B 전투 확장 3대 스탯, 기어(속도·힘) 및 공유 스태미나 (`전투-스탯-아웃라인.md` 연동)

`전투-스탯-아웃라인.md` 및 `전투-설계-견적서.md`의 2계층 아키텍처에 따라, 기존 `StatType` 6종(`STR, AGI, MANA, VIT, DEX, DEF`)의 하위 호환을 유지한 채 **전투·탐색 확장 3대 스탯**과 **기어·스태미나**를 결합해 **9대 스탯 체계**를 구성한다.
- **`extraStats` 격리 계약 (`T2-F7-04` 준수)**: 일반 직업(`SWORDSMAN` 등)의 `PlayerRpgProfile.extraStats`는 빈 상태로 유지하며, `Reaction`·파생 `Control`·공통 `Insight`는 전용 전투 스탯 계층/런타임 전투 프로필에서 관리한다(`RELIC_SCHOLAR`의 `extraStats["INSIGHT"]`는 고대 유물·부식 특화 보정 전용).

| 확장 항목 | 산출·성격 | 전투 및 탐험 핵심 기능 |
|---|---|---|
| **반응속도 (`Reaction`)** | 전투·탐색 스탯 (기본 `10.0`) | PvE 3D 예고(공간·시간) 조기 공개 시점 및 물리 자동 회피(기습 감지 포함) 자격 결정. **벽·공중/낭떠러지·겹친 공격·스태미나 고갈** 시 자동 회피 실패(수동 회피 선행 시 자동 회피 비활성). |
| **통제력 (`Control`)** | **파생 수치** (`DEX` 주축 + `STR`·`AGI` 기여) | 실시간 마우스 좌클릭 휘어베기 조정 폭(초기 검증 창 최대 4틱) 및 행동 전환/캔슬 구간 확대; 일정 수준 이상에서 **`0.5~1.0초` 스킬 파생형** 해금(몬스터는 기본형만 회피하므로 파생형으로 회피 동작 포착). `STR`/`AGI`가 `Control`을 초과하면 칼날 궤도가 흔들림. |
| **통찰력 (`Insight`)** | 전 직업 공통 탐색·전투 스탯 (기본 `10.0`) | 급소(`HEAD`/`TORSO`/`LIMBS`) 표적 및 PvE 3D 예고의 패링 필요 힘 기어(단색 → 가능 외곽선 → 필요 단수) 해독; PvP에서 `내 통찰력 − 상대 통찰력` 격차에 따라 모션 → 체력 → 민첩·힘 → 준비 스킬 순으로 공개; 전투 밖 아이템 기능·고대 장치 단서·도감 발견에 활용. |
| **속도·힘 기어 (`0~3단`) & 공유 스태미나** | `VIT` 연동 공유 스태미나 (기준 `100`, 속도 기어 유지비 `0/2/4/8`/s, 상승 `6`점[민첩 경감], 대시 `12`점, 자동 회피 `10`점) | 속도·힘 기어 수동 선택(휘두르기 중 잠금). 대시 발동 시 속도 기어 1단 하락; 고갈 시 최저 단 강제 하락·대시 차단. **`dash ↔ jump` 양방향 관성 연결**, 자유 3인칭 + 스킬 발동 순간 락온. |
| **칼날 접촉 · 받아넘기기 · 경직 · 서클** | 전신 관절 모션 기반 실제 칼날 스윕 | 공격과 패링은 동일 입력. 동힘(`<=10%` 차) 정면 충돌은 2틱 소강·충격파; 힘 우세는 밀쳐냄+경감; 저출력+뒤 입력(`<=3틱`) **받아넘기기**는 **6틱 크로스 카운터**(급소와 곱연산 중첩); 빠른 찌르기는 칼날을 비껴 직격. **임계 경직** 시 전투 행동 취소 및 **아이템 사용 허용**. PvE 유입 시 PvP 서클 일시 중단(보정 민첩·경직 보존). |

### 3.2 인간 조건 (`HumanCondition`)

| 항목 | 범위 | 소모/변동 요인 | 회복 수단 | 부족 시 페널티 (`RPG-기획과-스토리.md:19`) |
|---|---|---|---|---|
| **포만감 (`hunger`)** | `0..20` | 전투, 전력 질주, 스킬 사용 | 음식 섭취 | `<= 6`: 방어도 자연회복 중단, `STR/AGI -20%`; `0`: 기아 HP 피해 |
| **수분 (`hydration`)** | `0..100` | 장거리 이동, 고열 지대, 전투 | 우물·수통·물병 음용 | `<= 20`: 방어도 자연회복 중단, `MANA` 재생 `-40%` |
| **피로도 (`fatigue`)** | `0..100` | 수면 부족, 중갑 장시간 행군, 마나 고갈 | 침대·모닥불 휴식 | `>= 80`: `DEX/AGI -15%`, 비전투 방어도 회복 속도 `× 0.5` |
| **포만 보너스 (`wellFedSeconds`)** | `0..600초` | 시간 경과(`-1/s`) | 조리된 음식 섭취 시 `180~600초` 부여 | 활성 시 비전투 방어도 회복률 **`× 1.5`** 및 섭취 즉시 소량 방어도 회복 |

**추위·더위와 속성 저항.** 체력 스탯(`VIT`)에 비례하는 기본 저항에 장비·클래스 등 외부 기여를 반영합니다. 기온과 노출에 따른 영향은 냉기·열 각각의 저항으로 결정합니다. 노출·회복·경계 수치와 후속 속성 영향은 별도로 설계합니다. 환경 모듈이 수분·피로 등 기존 인간 조건과 연동될 때 같은 고열 효과는 한 번 적용합니다.

### 3.3 직업, 전직 및 히든·특수 직업 수치표

[장비·클래스·특성 설계](장비-직업-특성-설계.md)의 일반~에픽 희소 등급과 특성 장착 규칙을 적용합니다. 아래 `Tier 1~3`은 전직 순서, `SSS_ARCHMAGE`는 기존 엔딩 경로의 식별자입니다. 자유 전직, 더블 클래스, 조합 승급과 캠페인 내 유일 클래스의 소멸은 [성장·부활·인벤토리 설계](성장-부활-인벤토리-설계.md)를 따릅니다.

#### A. 기본 직업 (Tier 1, `Lv.1` 이상 선택 가능)

| 직업명 | `JobClass` ID | 추가 스탯 보정 | `classDefenseBonus` | 핵심 패시브/기본 스킬 |
|---|---|---|---|---|
| **견습 검사** | `SWORDSMAN` | `STR +3, VIT +2, DEF +2` | `+10.0` | 참격 일섬 (`TORSO`/`HEAD` 근접 피해 `+10%`) |
| **정찰수** | `SCOUT` | `AGI +3, DEX +3, VIT +1` | `+5.0` | 약점 사격 (`LIMBS` 명중 시 대상 2초 둔화) |
| **수습 마도사** | `APPRENTICE_MAGE` | `MANA +4, DEX +2, DEF +1` | `+5.0` | 마력탄 (마나 15 소모, 원거리 마법 투사) |
| **수호자** | `VANGUARD` | `DEF +4, VIT +3, STR +1` | `+25.0` | 방패 자세 (3초간 방어도 차감량 `-25%`) |
| **장인** | `ARTISAN` | `DEX +4, VIT +2, STR +1` | `+10.0` | 응급 수복 (제작 숙련도 `+15%`, 전투 중 소형 방어도 킷 사용) |

#### B. 상위 전직 (Tier 2 @ `Lv.15`, Tier 3 @ `Lv.30`)

| 상위 계열 | Tier 2 (`Lv.15`) | Tier 3 (`Lv.30`) | 누적 추가 스탯 및 특화 |
|---|---|---|---|
| `SWORDSMAN` | **기사 (`KNIGHT`)** | **성채 기사 (`BASTION_KNIGHT`)** | `STR+6, DEF+6, classDefenseBonus +40`, `HEAVY` 중갑 이동 페널티 무효 |
| `SWORDSMAN` | **검객 (`DUELIST`)** | **검성 (`BLADE_MASTER`)** | `STR+7, AGI+5, DEX+4`, 부위 `HEAD` 치명 배율 `+15%` |
| `SCOUT` | **명사수 (`MARKSMAN`)** | **저격수 (`SNIPER`)** | `DEX+8, AGI+5`, 장거리 투사체 `HEAD` 판정 보정 |
| `SCOUT` | **암살자 (`ASSASSIN`)** | **그림자 추적자 (`SHADOW_STALKER`)** | `AGI+8, DEX+6`, 비전투 기습 첫 타 방어도 관통률 `+15%` |
| `APPRENTICE_MAGE` | **원소술사 (`ELEMENTALIST`)** | **대원소술사 (`HIGH_ELEMENTALIST`)** | `MANA+10, DEX+4`, 속성 광역 제어 및 정령 공명 |
| `APPRENTICE_MAGE` | **대마도사 (`ARCHMAGE`)** | **현자 (`GRAND_SAGE`)** | `MANA+12, DEF+4, classDefenseBonus +20`, 마력 방벽(마나→방어도 변환) |
| `VANGUARD` | **철벽 수호병 (`IRONCLAD`)** | **불굴의 수호자 (`AEGIS_WARDEN`)** | `DEF+10, VIT+6, classDefenseBonus +65`, 아군 피해 대신 흡수 |
| `VANGUARD` | **성기사 (`PALADIN`)** | **여명의 기사 (`DAWN_TEMPLAR`)** | `DEF+7, MANA+5, VIT+5, classDefenseBonus +45`, 신성 회복 |
| `ARTISAN` | **기공장인 (`TECHNOMANCER`)** | **유물 공학자 (`RELIC_ENGINEER`)** | `DEX+8, MANA+6`, 고대 기계 잔해 분석·포탑/함정 제작 |
| `ARTISAN` | **대장장이 (`SMITH`)** | **명장 (`MASTER_SMITH`)** | `DEX+10, STR+5`, 제작 갑옷에 `smithFlatBonus = +0.10` 부여 (`bonusMultiplier = 1.0 + craftedBonusRate + smithFlatBonus / A_armor`, `A_eff = A_armor * bonusMultiplier`, PDC `isekai:smith_bonus`) |

#### C. 히든·특수 직업 (`RPG-기획과-스토리.md:12,44` — 신규 고유 스탯 해금)

| 직업명 | `JobClass` ID | 해금 조건 | 신규 해금 스탯 | 고유 기능 |
|---|---|---|---|---|
| **고대 유물 해석자** | `RELIC_SCHOLAR` | 고대 기계문명 흔적 3곳 + 2대륙 장치 조사 | **`INSIGHT` (고대 유물 통찰 — `extraStats["INSIGHT"]`)** | 전 직업 공통 전투 `Insight` 위에 중첩되는 고대 문자·유물 특화 보정. 해독 불가 원문 단서에 부분 주석 생성(원문 자체는 보존), 부식 저항 `+2% / pt` (2단계 부식 `0.50×` 경감) |
| **정령 계약자** | `SPIRIT_BOUND` | `elemental_conclave` 평판 `신뢰(+300)` 이상 | **`RESONANCE` (공명)** | 정령 소환·비전투 마나 및 방어도 동조 회복 |
| **SSS급 마법사** | `SSS_ARCHMAGE` | `Lv.45` 이상 + `ARCHMAGE`/`GRAND_SAGE` + 마법탑 시련(카시안 인정) | **`AETHER_AUTHORITY` (에테르 권능)** | **엔딩 시 현실 귀환 차원문 개방 유일 클래스**, 차원 균열·공명 통신 장치 구동 |

### 3.4 내실 시스템 4대 축 (`RPG-기획과-스토리.md:12`)

| 내실 축 | 추적 대상 | 마일스톤 / 등급 | 구체적 보상 |
|---|---|---|---|
| **도감 (`Codex`)** | 몬스터(지성/비지성 구분 표기), 지역(촌락/2대륙/3대륙 폐허), 유물, 주요 NPC | `10 / 25 / 50 / 100`종 등록 | 단계별 자유 스탯 `+1 / +2 / +3 / +5`, 등록 몬스터 상대 상성 피해 `+3%` |
| **수집 (`Collection`)** | 대륙별 특산 작물·광물·고대 기계 부품 세트 | 세트 완성 단위 (`농가 촌락 세트`, `카엘룸 항해 세트`, `기계문명 파편 세트`) | 영구 보관함 슬롯 해금, 해당 세력 평판 `+20`, 희귀 제작 레시피 해금 |
| **제작 숙련도 (`CraftingMastery`)** | 4대 분야: 대장(`SMITHING`), 연금(`ALCHEMY`), 요리(`COOKING`), 재봉(`TAILORING`) | `초보(0) → 숙련(100) → 장인(300) → 명장(700) → 거장(1500)` | 등급당 제작 갑옷 실효율 보정 `craftedBonusRate` (`+0% / +2% / +4% / +6% / +8%`, PDC `isekai:armor_bonus`), 요리 `wellFedSeconds` 지속 `+20%~+60%` |
| **업적 (`Achievements`)** | `이세계의 첫 걸음`(Q001), `셔츠의 기적`(`NONE_SHIRT`로 단일 피해 `25+` 완전 방어), `금단의 숫자 목격자`(2대륙 장치 관측), `천사 살해자`, `루프의 종결자` | 달성 즉시 1회 지급 | 칭호 부여, 자유 스탯 `+1~+3`, 귀환 공명 통신 장치 핵심 부품 레시피 |

---

## 4. 통합 방어도(`UnifiedDefenseService`) 정확한 계산·회복식 (후속 설계 ④)

모든 패키지명, 열거형, 레코드, 메서드 시그니처는 `PROJECT.md § Interface Contracts` (`com.isekai.rpg.defense`)와 **100% 일치**한다.

> **계약 주의사항**: `PROJECT.md:9` 개요 문장에 예시로 언급된 `UNARMORED_SHIRT` 등이 아니라, `PROJECT.md:70` 정식 `Interface Contracts`의 `HitLocation` (`HEAD`, `TORSO`, `LIMBS`)과 `ArmorGrade` (`NONE_SHIRT`, `LIGHT`, `MEDIUM`, `HEAVY`)를 유일한 정식 코드 심볼로 사용한다.

### 4.1 인터페이스 및 데이터 계약 (`com.isekai.rpg.defense`)

- `enum HitLocation { HEAD, TORSO, LIMBS }`
- `enum ArmorGrade { NONE_SHIRT, LIGHT, MEDIUM, HEAVY }`
- `record DefenseHitRequest(UUID playerId, double rawDamage, HitLocation location, String sourceTag)`
- `record DefenseHitResult(double absorbedByDefense, double overflowHpDamage, double remainingDefense, double maxDefense, boolean defenseExhausted)`
- `interface UnifiedDefenseService`:
  - `DefenseHitResult applyHit(DefenseHitRequest request, ArmorGrade armorGrade)` *(정식 2인자 계약 메서드)*
  - `DefenseHitResult applyHit(DefenseHitRequest request, ArmorGrade armorGrade, double bonusMultiplier)` *(선택적 3인자 오버로드: 제작 숙련·명장 배율 직접 지정)*
  - `double getDefense(UUID playerId)`
  - `double getMaxDefense(UUID playerId)`
  - `void restoreDefense(UUID playerId, double amount)`

- **제작 보너스(`CraftingMastery` / `MASTER_SMITH`) 통합 규약 (2인자·3인자 비트-일치 단일 경로)**:
  - 보너스 배율 및 실효 증폭률 공식:
    $$\text{bonusMultiplier} = 1.0 + \text{craftedBonusRate} + \frac{\text{smithFlatBonus}}{A_{\text{armor}}}, \quad A_{\text{eff}} = A_{\text{armor}} \times \max(1.0, \text{bonusMultiplier})$$
    - `craftedBonusRate`: `CraftingMastery` 제작 숙련 등급(`0.00 ~ 0.08`, 아이템 PDC `isekai:armor_bonus` 또는 플레이어 장착 평균)
    - `smithFlatBonus`: `MASTER_SMITH` 제작 보정(`0.00` 또는 `+0.10`, 아이템 PDC `isekai:smith_bonus`)
  - **2인자 계약 `applyHit(request, armorGrade)` 동작 (직접 위임)**: 장착 장비/프로필 보너스 리졸버가 연결된 런타임에서는 `playerId`의 장착 방어구 PDC(`isekai:armor_bonus`, `isekai:smith_bonus`) 또는 프로필에서 `craftedBonusRate`와 `smithFlatBonus`를 읽어 `bonusMultiplier = 1.0 + craftedBonusRate + (smithFlatBonus / A_armor)`를 산출하고, 리졸버가 없는 무상태(stateless) 단위 테스트 모드에서는 `bonusMultiplier = 1.0`으로 고정한 뒤 **즉시 `applyHit(request, armorGrade, bonusMultiplier)`로 직접 위임**한다 (`return applyHit(request, armorGrade, bonusMultiplier);`).
  - **3인자 오버로드 `applyHit(request, armorGrade, bonusMultiplier)` 동작**: `A_eff = A_armor * Math.max(1.0, bonusMultiplier)` 단일 계산식을 수행한다. 2인자 메서드가 3인자 오버로드로 직접 위임하므로 두 경로는 IEEE-754 연산 순서가 완전히 동일하며, 전 구간 입력에서 **0 ULP(`0/81,516`건)** 비트-일치(bit-exact parity)를 보장한다.

### 4.2 최대 방어도(`getMaxDefense`) 공식

$$\text{maxDefense} = \max\left(20.0,\; 50.0 + (\text{DEF} - 10) \times 10.0 + \text{classDefenseBonus}\right)$$

- 예 1: Lv.1 기본 (`DEF=10, bonus=0`) → `50.0`
- 예 2: 수호자 Lv.1 (`DEF=14, bonus=25`) → `50 + 40 + 25 = 115.0`
- 예 3: 고레벨 방어 특화 (`DEF=50, bonus=65`) → `50 + 400 + 65 = 515.0`

### 4.3 부위별 차감 계수(`W_loc`) 및 재질별 증폭률(`A_armor`)

| `HitLocation` | 히트박스 높이 비율 (`ratio`) | 차감 계수 `W_loc` | 설계 의도 |
|---|---|---|---|
| `HEAD` | `ratio >= 0.78` | **`1.50`** | 급소 타격: 같은 피해도 방어도 소모 최대 |
| `TORSO` | `0.42 <= ratio < 0.78` (기본값) | **`1.00`** | 표준 몸통 기준치 |
| `LIMBS` | `ratio < 0.42` (하체·낙하 포함) | **`0.75`** | 사지 타격: 방어도 소모 최소 |

| `ArmorGrade` | 장비 판정 기준 (Minecraft 1.21.8) | 증폭률 `A_armor` | 실방어도 의미 (`currentDefense * A_eff`) |
|---|---|---|---|
| `NONE_SHIRT` | 비무장 / 일반 셔츠(가죽 미착용) | **`1.00`** | 기본 방어도 그대로 (`100%`) 적용 |
| `LIGHT` | 가죽·금(`GOLDEN_*`)·거북 등딱지 투구(`TURTLE_HELMET`) 등 경갑 | **`1.35`** | 실방어도 `+35%` 증폭 |
| `MEDIUM` | 사슬(`CHAINMAIL_*`) 및 커스텀 강화피혁·특수 중갑 *(PDC `isekai:armor_grade=MEDIUM`)* | **`1.80`** | 실방어도 `+80%` 증폭 |
| `HEAVY` | 철·다이아몬드·네더라이트 판금 중갑 | **`2.40`** | 실방어도 `+140%` 증폭 (`중갑 > 셔츠`) |

- **장착 방어구 `ArmorGrade` 산출 규칙 (Paper 1.21.8)**:
  - 각 방어구 아이템의 `PersistentDataContainer` 키 `isekai:armor_grade`가 있으면 우선 사용하고, 없으면 바닐라 재질 점수(`EMPTY = 0`, `LEATHER = 1`, `GOLDEN_* = 1`, `TURTLE_HELMET = 1`, `CHAINMAIL = 2`, `IRON / DIAMOND / NETHERITE = 3`)를 슬롯 가중치(`흉갑 0.40 + 각반 0.30 + 투구 0.15 + 부츠 0.15`)로 합산 반올림하여 `0→NONE_SHIRT, 1→LIGHT, 2→MEDIUM, 3→HEAVY`로 매핑한다.
  - 바닐라 Java Edition `1.21.8`에는 구리 갑옷이 존재하지 않으므로, 커스텀 재질(예: 구리·강화피혁)은 반드시 `isekai:armor_grade` PDC로 등급을 부여한다.
  - **부분 착용(Partial Armor) 의도**: 단일 부위만 착용한 경우(예: 철 흉갑 단독 `3 × 0.40 = 1.20 → 반올림 1 = LIGHT`, 가죽 흉갑 단독 `1 × 0.40 = 0.40 → 반올림 0 = NONE_SHIRT`)는 머리·팔·다리 노출로 인한 방호 공백을 반영한 의도된 등급 하락 규약이다.
- **UI 표기용 실방어도**: `effectiveDefense = currentDefense * A_eff`.

### 4.4 `applyHit(DefenseHitRequest request, ArmorGrade armorGrade)` 계산식

입력 정규화(진입부 비음수 가드 및 위임):
- `applyHit(request, armorGrade)`는 `double bonusMultiplier = resolveBonusMultiplier(request.playerId(), armorGrade);` (`1.0 + craftedBonusRate + (smithFlatBonus / A_armor)`, 무상태 모드 `1.0`)를 구해 `applyHit(request, armorGrade, bonusMultiplier)`를 호출한다.
- `applyHit(request, armorGrade, bonusMultiplier)` 진입 시 `double current = Math.max(0.0, getDefense(request.playerId()));`, `double maxDef = Math.max(0.0, getMaxDefense(request.playerId()));`, `double A_eff = armorGrade.amplification() * Math.max(1.0, bonusMultiplier);`로 정규화한다. (`getDefense < 0`인 모의 테스트/손상 입력에서도 `absorbedByDefense`가 음수가 되는 것을 원천 차단한다.)

- **비양수 피해 분기 (`request.rawDamage() <= 0.0`)**:
  - `absorbedByDefense = 0.0`
  - `overflowHpDamage = 0.0`
  - `remainingDefense = clampZero(round2(current))`
  - `defenseExhausted = (remainingDefense == 0.0)`
  *(0 < `current` ≤ `0.004` 구간에서도 `remainingDefense == 0.0`이면 반드시 `defenseExhausted == true`가 되어 상태 불변식을 보장한다.)*

- **양수 피해 분기 (`rawDamage = request.rawDamage() > 0.0`)**:

$$\text{drainNeeded} = \frac{\text{rawDamage} \times W_{\text{loc}}}{A_{\text{eff}}}$$

1. **방어도 충분 (`current >= drainNeeded`)** — *셔츠(`NONE_SHIRT`)라도 방어도가 충분하면 큰 충격을 막고 방어도 수치만 차감*:
   - `absorbedByDefense = round2(rawDamage)`
   - `overflowHpDamage = 0.0`
   - `remainingDefense = clampZero(round2(current - drainNeeded))`
   - `defenseExhausted = (remainingDefense == 0.0)`

2. **방어도 부족 또는 0 (`current < drainNeeded`)** — *남은 방어도가 막을 수 있는 만큼만 차감하고, 잔여 충격은 인간 육체 HP에 직격*:
   - `absorbedRaw = Math.min(rawDamage, current * (A_eff / W_loc))`
   - `absorbedByDefense = round2(absorbedRaw)`
   - `overflowHpDamage = round2(Math.max(0.0, round2(rawDamage) - absorbedByDefense))`
   - `remainingDefense = 0.0`
   - `defenseExhausted = true`

- **반올림·경계 규약**:
  - `round2(x) = Math.round(x * 100.0) / 100.0`
  - `clampZero(x) = (x <= 0.001) ? 0.0 : x`
  - **피해 보존 불변식**: `absorbedByDefense + overflowHpDamage == round2(rawDamage)` (`0.0` 드리프트 — `round2(rawDamage) - absorbedByDefense` 기반 차감으로 반올림 `0.01` 편차 원천 제거).
  - **소진 일관성 불변식**: 모든 `rawDamage` 입력에 대해 `(remainingDefense == 0.0) == defenseExhausted` 항상 성립.

- **검증용 수치 예시**:
  - **사례 A (셔츠 + 몸통 + 고방어도)**: `current=100.0, NONE_SHIRT(1.00), TORSO(1.00), rawDamage=40.0`  
    → `drainNeeded = 40.0` → `absorbedByDefense = 40.0, overflowHpDamage = 0.0, remainingDefense = 60.0, defenseExhausted = false` (셔츠로도 피해 0).
  - **사례 B (중갑 + 몸통 + 동일 기본 방어도)**: `current=100.0, HEAVY(2.40), TORSO(1.00), rawDamage=40.0`  
    → `drainNeeded = 40.0 / 2.40 = 16.67` → `absorbedByDefense = 40.0, overflowHpDamage = 0.0, remainingDefense = 83.33, defenseExhausted = false` (중갑이 훨씬 적게 소모됨).
  - **사례 C (저방어도 + 머리 급소 + 소진 직격)**: `current=10.0, NONE_SHIRT(1.00), HEAD(1.50), rawDamage=40.0`  
    → `drainNeeded = 60.0 > 10.0` → `absorbedRaw = 10.0 * (1.00 / 1.50) = 6.67`, `overflowHpDamage = 33.33`, `remainingDefense = 0.0`, `defenseExhausted = true` → 고레벨이라도 인간 육체(`HP 20~40`)에 치명타!

### 4.5 방어도 회복식 (`restoreDefense` & 비전투/식사/휴식)

- **전투 판정 쿨다운**: 피격 또는 공격 발생 시 `combatCooldown = 10.0초 (200 ticks)`.
- **비전투 자연 회복 (매초 갱신, `combatCooldown <= 0 && hunger > 6 && hydration > 20`)**:
  $$\text{regenPerSec} = \text{maxDefense} \times \left(0.02 + \text{VIT} \times 0.0005\right) \times M_{\text{food}} \times M_{\text{fatigue}}$$
  - $M_{\text{food}}$: `wellFedSeconds > 0`이면 `1.5`, 아니면 `1.0`.
  - $M_{\text{fatigue}}$: `fatigue >= 80`이면 `0.5`, 침대/모닥불 휴식 중이면 `2.0`, 평시 `1.0`.
- **즉시 회복 (`restoreDefense`)**:
  - 조리된 음식 섭취: `+0.08 * maxDefense` 즉시 회복.
  - 응급 붕대/회복 물약/수호 스킬: 전투 중에도 `restoreDefense(playerId, amount)` 호출 가능.
  - `restoreDefense(UUID playerId, double amount)`: `newDefense = Math.min(getMaxDefense(playerId), Math.max(0.0, current + Math.max(0.0, amount)))`.

---

## 5. 지성체 분류, 사망 집계 임계값 및 2대륙 장치 숫자 규격 (후속 설계 ⑤)

모든 시그니처는 `PROJECT.md § Interface Contracts` (`com.isekai.rpg.entity` / `WorldDoomCounterService`)를 따른다.

### 5.1 `EntityIntelligenceService` & `DoomCounterSnapshot` 계약

- `boolean isSentient(String entityKey)`
- `long recordEntityDeath(String entityKey)`
- `DoomCounterSnapshot getCounterSnapshot()` — `record DoomCounterSnapshot(long sentientDeaths, long threshold, boolean apocalypseTriggered, boolean loopStopped)`

### 5.2 지성체(`true`) vs 비지성체(`false`) 분류표

`entityKey`는 앞의 네임스페이스(`minecraft:`, `isekai:`)를 제거하고 대문자로 정규화(`TRIM + UPPER_CASE`)해 판정한다.

| 분류 | 반환값 | 포함 대상 (`RPG-기획과-스토리.md:42`) |
|---|---|---|
| **비지성체 (`NON_SENTIENT`)** | `false` | **점액체·무사고 본능 생물·언데드·기계 구조물·가축**: `SLIME`, `KING_SLIME`, `MAGMA_CUBE`, `SILVERFISH`, `ENDERMITE`, `PHANTOM`, `SPIDER`, `CAVE_SPIDER`, `CREEPER`, `ZOMBIE`, `HUSK`, `DROWNED`, `SKELETON`, `STRAY`, `BOGGED`, `WITHER_SKELETON`, `BLAZE`, `GHAST`, `GUARDIAN`, `ELDER_GUARDIAN`, `SHULKER`, `WARDEN`, `IRON_GOLEM`, `SNOW_GOLEM`, `COW`, `PIG`, `SHEEP`, `CHICKEN`, `HORSE`, `WOLF`, `WILD_BOAR`, `ANGEL_OF_DOOM`, `SCIENTIST_BOSS` *(천사·과학자 보스는 실험 외부 개입자이므로 카운터 제외)* |
| **지성체 (`SENTIENT`)** | `true` | **언어·사회·단순 사고 가능 존재**:<br>- 바닐라: `PLAYER`, `VILLAGER`, `WANDERING_TRADER`, `PILLAGER`, `VINDICATOR`, `EVOKER`, `ILLUSIONER`, `WITCH`, `PIGLIN`, `PIGLIN_BRUTE`<br>- 커스텀 RPG: `LIZARDMAN`, `SKALKIN_WARRIOR`, `SKALKIN_SHAMAN`, `SPIRIT`, `FOREST_SPIRIT`, `AETHER_SPIRIT`, `NPC_HUMAN`, `BANDIT`, `CULTIST`, `GOBLIN`, `ORC` |

- 미등록 `entityKey`의 기본값은 `false`로 두어 야생 동물/단순 몹으로 인한 오집계를 방지하며, 커스텀 지성 몹 추가 시 `EntityIntelligenceRegistry`에 명시 등록한다.

### 5.3 사망 집계 임계값 (`WorldDoomCounterService`)

- **정식 기본 임계값 (`config.yml: doom.sentient-death-threshold`)**: **`10000L` (`10,000`)**  
  (멀티플레이 공동 세계에서 대륙 간 분쟁·토벌·NPC/아인종 충돌이 누적되어 중후반에 도달하도록 설계된 기준치. 테스트·검증 환경에서는 `config.yml`에서 오버라이드 가능).
- **집계 규칙**:
  1. `recordEntityDeath(entityKey)`는 `!apocalypseTriggered && !loopStopped && isSentient(entityKey)`일 때만 `sentientDeaths`를 `+1` 증가시키고 영속 상태 파일(`doom-state.yml`)에 반영한다.
  2. **발동 전 무통지 원칙**: `sentientDeaths < threshold`인 동안은 서버 공지, 하늘 색 변화, 경고 메시지를 일절 출력하지 않는다 (`RPG-기획과-스토리.md:42`).
  3. **임계 도달 즉시 발동**: `sentientDeaths >= threshold`가 되는 순간 `apocalypseTriggered = true`, `corrosionStage = 1`로 전이하고 멸망의 천사 7체 강하 이벤트를 기동한다.

### 5.4 2대륙 장치 숫자 표시 규격 (`RPG-기획과-스토리.md:41`)

- **표시 문자열 규격**:
  ```text
  ◈ ⌬⍙⍜-Ⅶ  [ 004,312 ]  ⏣ ⎊⍧
  ```
- **엄격 규약**:
  1. 앞뒤 기호·문구(`◈ ⌬⍙⍜-Ⅶ`, `⏣ ⎊⍧`)는 `TranslationService.TEXT_ANCIENT_DEVICE` 채널로 처리해 **절대 번역하지 않고 원문 보존**한다.
  2. 숫자부 `[ 004,312 ]`만 아라비아 숫자(6자리 이상 제로패딩 + 천 단위 쉼표)로 실시간 표시한다.
  3. **분모(`/ 10,000`)와 레이블("사망자 수")은 절대 표기하지 않는다** — 플레이어가 무엇을 세는지, 임계값이 얼마인지 알 수 없어야 한다.

---

## 6. 부식 진행 규칙, 최종전, 잔류/귀환 및 엔딩 폐쇄 규칙 (후속 설계 ⑥)

### 6.1 부식 진행 규칙 (`CorrosionState`)

| 단계 (`corrosionStage`) | 전이 조건 | 월드·블록 변화 | 플레이어·전투 효과 |
|---|---|---|---|
| **Stage 0 (평시)** | `apocalypseTriggered == false` | 없음 | 없음 |
| **Stage 1 (침식 개시)** | `sentientDeaths >= threshold` 달성 즉시 | 천사 7체 강하, 하늘 보라/붉은 안개, 강하지 반경 32블록 내 잔디/흙/돌이 `mycelium`, `soul_soil`, `blackstone`으로 `200 ticks`(10초)마다 점진 치환 | 야외 비전투 방어도 회복률 `-30%` |
| **Stage 2 (확산)** | 발동 후 30분 경과 AND 잔여 천사 `>= 4` | 침식 반경 64블록 확대, 경작지 → `coarse_dirt` 붕괴, 주변 수원 탁화 | 30초마다 `CORROSION` 디버프(방어도 지속 소모 `2.0/s`, `RELIC_SCHOLAR` 통찰로 경감) |
| **Stage 3 (임계 심화)** | 발동 후 90분 경과 AND 천사 생존 | 정착지 외곽 구조물 블록 침식, 부식 몬스터 증원 스폰 | 방어도 회복률 `-60%`, 인간 HP 지속 압박 |
| **루프 정지 (승리 후)** | `loopStopped == true` | **추가 부식·치환 즉시 영구 정지**. 단, 이미 변질·파괴된 블록과 지형 피해는 복구되지 않고 세계에 남음 (`RPG-기획과-스토리.md:43`) | 모든 부식 디버프 해제 |

### 6.2 멸망의 천사 & 과학자 최종전 강제소환 의식

1. **멸망의 천사 (`ANGEL_OF_DOOM`, 총 7체)**:
   - 중앙대륙 솔라리스(4체)·2대륙 카엘룸(3체) 성소 좌표에 강하.
   - 각 천사는 고유 패턴(부식 장판, 성광 낙하, 특정 `HitLocation` 보호막)을 가지며 처치 시 **`타락한 천사의 잔해(angel_remnant_1..7)`**를 드롭하고 전역 `remainingAngels`를 감소시킨다.
2. **과학자 강제소환 의식 (`RPG-기획과-스토리.md:43`)**:
   - 조건: `remainingAngels == 0` AND 2대륙 중앙 제단에 **천사의 잔해 7종 전부** + 고대 기계문명 던전 특수 촉매 **`차원 닻의 제어핵(dimensional_anchor_core)`** 헌납.
   - 실행 시 차원 밖에서 관찰을 끊고 있던 **제로스 발렌 (`SCIENTIST_BOSS`)**을 제단 아레나로 강제 소환한다.
3. **최종전 3페이즈 기믹**:
   - **Phase 1 (연산 장벽)**: 가장 누적 피해가 큰 `HitLocation`에 적응 방어막을 전개 → 파티가 `HEAD`/`TORSO`/`LIMBS`를 교대로 타격해야 장벽 붕괴.
   - **Phase 2 (고대 병기 전개)**: 옛 기계문명의 위상 포탑과 중력 파동을 소환(엄폐물 활용 및 무게감 넉백 대응).
   - **Phase 3 (리셋 프로토콜 차단)**: HP 25% 이하에서 45초간 `"차원 리셋"` 영창 개시 → 제한 시간 내 저지·격파 시 `loopStopped = true` 확정.

### 6.3 잔류/귀환 분기, 마지막 연락 & 엔딩 이후 신규 합류 폐쇄 (`RPG-기획과-스토리.md:13,44-45`)

- **엔딩 분기 선택 (`EndingChoice`)**:
  - **`STAY` (잔류)**: 에르데아에 남아 복구와 정착 생활을 이어감.
  - **`RETURN` (귀환)**: `SSS_ARCHMAGE`(또는 마법탑 수석 카시안의 차원문 의식 합류)를 통해 **`차원 공명 통신 장치(cross_world_communicator)`**를 지참하고 현실로 귀환. 현실에서도 시간이 정상적으로 흘렀고, 차원 장벽 약화의 여파로 마나와 국소 이변이 발생했음을 확인.
  - **마지막 연락 (`FINAL_CONTACT`)**: 귀환자는 신뢰(`+300` 이상)를 쌓은 **세드릭 폰 발렌티아 백작** 또는 원주민 동료에게 현실 이변을 송신하고, 양측의 비상 연락 체계를 수립하며 엔딩이 완결된다.
- **엔딩 이후 신규 합류 폐쇄 (`worldClosedToNewPlayers = true`)**:
  - `loopStopped == true` 및 엔딩 의식 완료 후 `WorldDoomCounterService`가 `worldClosedToNewPlayers = true`를 영속화한다.
  - 기존 합류 플레이어(저장 데이터 UUID 보유)는 정상 재접속 가능하나, 신규 UUID의 `AsyncPlayerPreLoginEvent`는 `Result.KICK_OTHER`로 차단한다:  
    `"이 세계의 차원 루프가 정지되어 새로운 소환이 닫혔습니다."`

---

## 7. 소환 때 설명이 없었던 이유 (후속 설계 ⑦)

1. **승자(제로스)의 자동 감시 경보 회피**: 패배자 세라 아크라이트가 소환 패킷에 루프·실험·멸망 카운터 정보를 실어 보내면 대용량 인과 기록이 생성되어, 관찰을 중단한 제로스의 자동 경보 및 즉시 리셋 프로토콜이 발동할 위험이 있었다.
2. **소멸 직전 압축 술식의 대역폭 한계**: 세라가 남긴 최후의 안배는 **차원 횡단·상태창 부여(코어 6대 스탯 및 반응·통제·통찰 전투 감각·통합 방어도·음성 통역)·첫날 생존을 위한 정착지 인접 착지 좌표**까지만 집행할 수 있는 최소 출력으로 압축되어 있었다 (`RPG-기획과-스토리.md:35,40`).
3. **자유의지 변수 보존**: "지성체의 선택을 완전히 계산"하려는 제로스의 전제를 부수기 위해서는, 사전에 목적을 주입받은 병사가 아니라 스스로 정착해 관계를 맺고 세계를 아끼게 된 이방인의 자발적 선택이 필요했다 (`RPG-기획과-스토리.md:8,32`).

---

## 8. 차원 장벽 약화의 원인 (후속 설계 ⑧)

1. **제3대륙 강제 편입과 문명 초기화의 누적 균열**: 첫 시험장(애쉬벨)을 멸망 상태 그대로 루프에 접합하고(`RPG-기획과-스토리.md:33`), 이후 기계문명을 전 대륙 재해로 강제 초기화하면서(`RPG-기획과-스토리.md:34`) 차원 외벽에 영구적 미세 균열이 축적되었다.
2. **관찰 중단에 따른 유지 보수 공백**: 반복 실험에 싫증을 느낀 제로스가 관찰을 그만두면서(`RPG-기획과-스토리.md:35`), 루프 외벽을 보정·봉합하던 연산 유지 루틴이 정지되었다.
3. **고대 기계핵 잔류 에너지와 현실 지구의 공명**: 지하 유적에 남은 고대 마나·기계문명 잔해의 누출 파동이 현실 지구의 국소 차원 틈새와 공명해 장벽 강도가 임계 이하로 하락했다. 이 균열은 플레이어 소환을 가능하게 했으며, 엔딩 이후 현실 세계에 마나와 국소 이변(`RPG-기획과-스토리.md:44`)이 나타나는 직접적 원인이 된다.

---

## 9. 음성 전용 통역 vs 간판·편지·장치 원문 보존 규칙 (후속 설계 ⑨)

`RPG-기획과-스토리.md:21`의 핵심 규칙을 `TranslationService` (`com.isekai.rpg.content`)의 채널 열거형으로 강제한다.

| `TranslationChannel` | 대상 | 처리 규칙 | Paper 1.21.8 구현 방식 |
|---|---|---|---|
| `VOICE_PLAYER_CHAT` | 서로 다른 언어권 플레이어 간 대화 | **통역 출력** | `AsyncChatEvent` 렌더러에서 수신자 로케일 기준 의미 통역문 전달(상태창 통역 표시) |
| `VOICE_NPC_DIALOGUE` | 원주민 NPC 음성 대사 | **통역 출력** | NPC 대화 엔진이 `[음성 통역]` 태그와 함께 플레이어 언어로 전달 |
| `TEXT_SIGN` | 마을·도로·상점 간판 표지판 | **원문 보존 (미번역)** | 월드 내 `Sign` 블록 텍스트에 통역 후크 미적용(에르데아 원문 문자 유지) |
| `TEXT_BOOK_LETTER` | 편지·서적·일지 | **원문 보존 (미번역)** | `BookMeta` / 아이템 로어 원문 유지 |
| `TEXT_ANCIENT_DEVICE` | 2·3대륙 고대 장치·비석 | **원문 문자 보존 + 숫자만 해독** | 원문 문자는 그대로 두고 카운터 숫자만 아라비아 숫자로 출력 (`§ 5.4`) |

---

## 10. Paper 1.21.8 모듈 훅, 부위 판정 및 이중 방어감소 방지 규격 (M2/M3/M4 연동)

### 10.1 `RpgModuleHook` / `CombatIntegrationHook` (`com.isekai.rpg.core`)

M2는 코어 플러그인(`IsekaiRpgPlugin`)에서 `CombatIntegrationHook`을 노출하고, M3는 M2의 내부 스탯·UI 클래스를 직접 수정하지 않고 훅 등록을 통해 전투·사망 이벤트를 연결한다 (`PROJECT.md:82-83`).

```java
public interface CombatIntegrationHook {
    HitLocation resolveHitLocation(EntityDamageEvent event, Player victim);
    double applyCombatWeightAndKnockback(EntityDamageEvent event, Player victim, HitLocation location);
}

public interface RpgModuleHook {
    void registerCombatHook(CombatIntegrationHook hook);
    UnifiedDefenseService defenseService();
    EntityIntelligenceService intelligenceService();
}
```

### 10.2 부위별 타격 판정 (`HitLocation`) 상세 규칙 (M3 구현 기준)

- **투사체 (`EntityDamageByEntityEvent` with `Projectile`)**:
  - $\text{ratio} = \frac{\text{projectile.getLocation().getY()} - \text{victim.getLocation().getY()}}{\text{victim.getHeight()}}$
- **근접 타격 (`EntityDamageByEntityEvent` with `LivingEntity` attacker)**:
  - `attacker.getEyeLocation()`에서 시선 방향으로 `victim.getBoundingBox().rayTrace(origin, direction, 6.0)` 교점의 Y 좌표를 구해 $\text{ratio}$ 산출 (교차 실패 시 기본값 `TORSO`).
- **환경/낙하 피해**:
  - `FALL` → `LIMBS` (`0.75`), `LAVA`/`FIRE`/`POISON` → `TORSO` (`1.00`), 낙하물(`FALLING_BLOCK`) → `HEAD` (`1.50`).
- **임계 구간**: `ratio >= 0.78` → `HEAD`, `0.42 <= ratio < 0.78` → `TORSO`, `ratio < 0.42` → `LIMBS`.

### 10.3 바닐라 갑옷 이중 방어감소 방지 (Double-Armor Prevention)

- 플레이어 접속 및 장비 변경 시(`PlayerJoinEvent`, `InventoryClickEvent`/`ArmorChange`), 플레이어의 바닐라 `Attribute.ARMOR`와 `Attribute.ARMOR_TOUGHNESS` 보정값을 **`0.0`**으로 고정(또는 Paper `EntityDamageEvent.DamageModifier.ARMOR`를 0으로 무효화)하여 바닐라 갑옷 경감과 `UnifiedDefenseService`의 중복 계산을 원천 차단한다.
- `EntityDamageEvent`에서 최종 `rawDamage`를 `UnifiedDefenseService.applyHit(request, armorGrade)`에 전달한 뒤, 반환된 `result.overflowHpDamage()`를 `event.setDamage(result.overflowHpDamage())`로 설정한다.
- `overflowHpDamage == 0.0`인 경우에도 이벤트를 취소하지 않고 `setDamage(0.0)`을 유지하여 현실적인 피격 모션·사운드·무게감 넉백을 보존한다.

### 10.4 상태창 UI (`/status`, `/상태창`), `config.yml` 다중 프로파일 및 영속화 규격

상태창의 특성 영역과 6~10칸의 장착 한도, 전직 때 슬롯이 부족할 경우의 특성 선택은 [특성 설계](장비-직업-특성-설계.md#상태창과-특성)에 정의합니다. 슬롯의 표시 위치와 구현 인수 기준은 후속 작업에서 정합니다.

- 명령어: `/status` (별칭 `/상태창`) — 인벤토리 GUI(27슬롯) + 선택적 액션바/스코어보드 HUD로 다음 항목을 즉시 표시:
  - 이름, 레벨/경험치, 현재 직업(해금 히든 스탯 포함)
  - 6대 기본 스탯(`STR`, `AGI`, `MANA`, `VIT`, `DEX`, `DEF`) 및 자유 스탯 포인트 분배 버튼 (`슬롯 10..15` 계약 유지)
  - 전투 확장 감각 및 기동 지표: **속도·힘 기어(`0~3단`), 공유 스태미나(`현재 / 최대`), 반응속도(`Reaction`), 파생 통제력(`Control`), 공통 통찰력(`Insight`)**
  - 통합 방어도(`현재 / 최대`, 장착 `ArmorGrade` 증폭률 및 실방어도) + 인간 HP(`현재 / humanMaxHp 20~40`)
  - 인간 조건(`포만감`, `수분`, `피로도`, `포만 보너스`)
  - 주요 세력 평판 요약 및 내실 4대 축 진행도
- `config.yml` 촌락 다중 프로파일 스키마(`hamlet`):
  ```yaml
  hamlet:
    active-profile: trial_r00 # 이전 월드 보관 기준 프로파일; M4(world_flat_dev) 재개 시 world_flat_dev 등록 후 전환
    profiles:
      trial_r00: # Archived/baseline (`world` 1차 시안, 개발자-소통.md:49,63)
        origin-x: 352
        origin-y: 68
        origin-z: 32
        spawn: [363, 68, 116]
        well: [424, 68, 104]
        garen: [420, 69, 102]
        trail-start: [402, 70, 78]
        trail-end: [394, 74, 56]
        east-exit: [511, 69, 87]
      inland_3816: # Archived/baseline (`work/build-hamlet.py` -3816, 92, 2288, 개발자-소통.md:65,85)
        origin-x: -3816
        origin-y: 92
        origin-z: 2288
        spawn: [-3805, 93, 2372]
        well: [-3743, 92, 2362]
        garen: [-3750, 93, 2362]
        trail-start: [-3771, 93, 2338]
        trail-end: [-3773, 93, 2312]
        east-exit: [-3626, 93, 2337]
      # world_flat_dev: M4(`[RPG 총괄-4]`, 개발자-소통.md:49-51,85)에서 Y=64 평지 월드 새 좌표 확정 시 세 번째 프로파일로 등록
  ```
  > **`world_flat_dev` 전환 비고 (`개발자-소통.md:49-51, 85`)**: 현재 활성 개발 월드는 자연 구조물이 없는 `Y=64` 평지 월드 `world_flat_dev`이며, `trial_r00`(`world`)과 `inland_3816`(`work/build-hamlet.py`)은 이전 월드 기준 보관(baseline) 프로파일이다. M4(`[RPG 총괄-4]`)가 `world_flat_dev`에서 재개되면 새 평지 좌표로 세 번째 `hamlet.profiles.world_flat_dev` 엔트리를 등록하고 `hamlet.active-profile`을 전환한다.
- 영속화: `plugins/IsekaiRpg/players/<uuid>.yml` (플레이어 상태), `plugins/IsekaiRpg/world-doom.yml` (전역 지성체 사망 수, 임계치, 부식 단계, 루프 정지, 신규 합류 폐쇄 플래그).
