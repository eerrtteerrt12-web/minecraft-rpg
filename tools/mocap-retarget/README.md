# 모션 캡처 → 플레이어 모션 변환기 (리타겟팅)

사람이 실제로 움직인 모션 캡처 데이터(BVH 파일)를 우리 플레이어 리그의 `.animation.json`으로 바꾸는 도구입니다.
AI 학습이 아니라 **뼈대 매핑 변환**입니다. 사람 뼈 20여 개의 움직임을 우리 리그 뼈에 하나씩 대응시켜 옮겨 담습니다.

- 게임 코드는 하나도 바꾸지 않습니다. 결과는 별도 파일 `out/mocap_test.animation.json`로만 나옵니다.
- 9본(현재 main), 13본(0.5.0), 18본(chest·shoulder·wrist가 추가된 시안) 리그 모두 그대로 동작합니다. 리그 파일을 읽어서 있는 뼈에 맞춰 자동으로 매핑합니다.
- 결과는 게임의 `AnimLibrary`·`RigPose`(Java)로 직접 읽어서 계산이 일치하는지 확인했습니다(아래 "검증").

## 빠르게 돌려보기

```bash
cd tools/mocap-retarget
pip install numpy matplotlib      # matplotlib 는 미리보기 그림용(없어도 변환은 됨)
./run_sample.sh                   # 시험 데이터 내려받기 → 0.5.0 리그(13본) 기준으로 변환
./run_sample.sh test_rigs/player_rig_18bone_draft.geo.json   # 18본 시안 리그로 변환
```

결과물

| 파일 | 내용 |
|---|---|
| `out/mocap_test.animation.json` | 변환된 모션 3개: `mocap_slash_vertical`(내려베기), `mocap_slash_diagonal`(사선베기), `mocap_combo_2hit`(둘을 이은 2연타) |
| `out/report.md` | 뼈마다 원본과의 방향 차이, 양손 파지, 칼끝 속도, 유효 구간 |
| `out/preview_*.png` | 원본 사람과 변환된 리그를 나란히 그린 막대 인형 그림 (옆·정면) |

## 변환 원리 (쉬운 설명)

1. **원본 읽기**: BVH 파일에서 매 순간 사람 관절(골반, 척추, 가슴, 목, 머리, 어깨, 팔, 손, 다리, 발 등)의 위치와 회전을 계산합니다.
2. **방향 맞추기**: 원본은 "앞이 +Z, 오른쪽이 −X" 같은 제각각의 좌표를 씁니다. 첫 프레임에서 골반·어깨·발끝을 보고 "오른쪽·위·앞"을 자동으로 찾아 우리 규칙(+x 오른쪽, +y 위, +z 앞, 16px = 1블록)으로 돌립니다.
3. **키 맞추기**: 사람 골반 높이를 우리 리그 골반 높이(12px)에 맞춰 크기를 줄입니다.
4. **뼈마다 옮기기**: 우리 뼈 하나마다 "방향을 따라갈 사람 구간"과 "비틀림을 가져올 사람 관절"을 정해 둡니다(아래 매핑표). 뼈 방향은 사람 구간을 정확히 따라가고, 팔뚝이 안팎으로 도는 것 같은 비틀림은 사람 관절에서 가져옵니다.
5. **없는 관절 합치기**: 우리 리그에 없는 관절(목, 발목, 척추 중간 마디 등)의 움직임은 버리지 않고 자식 뼈의 방향 안에 자동으로 합쳐집니다. 예를 들어 목을 숙이고 머리를 숙인 것은 head 하나가 그만큼 숙이는 것으로 바뀝니다.
6. **게임 형식으로 쓰기**: 부모 뼈 기준 회전으로 바꾸고 `RigPose.java`와 똑같은 Z·Y·X 순서 각도(도)로 분해해 1틱(0.05초)마다 키프레임을 씁니다.
7. **보정**
   - **양손 파지(`--two-hand`)**: 마크 캐릭터는 사람보다 어깨가 넓고 팔이 짧아서 그대로 옮기면 양손이 손잡이에서 떨어집니다. 검의 기울기는 그대로 두고 손잡이를 몸 가운데 쪽으로 옮긴 뒤, 양팔을 IK(손 위치를 정하면 팔꿈치 각도를 역산하는 계산)로 다시 맞춰 왼손을 오른손 바로 아래(기존 손작업 모션과 같은 자리)에 붙입니다.
   - **제자리 복귀(`--root-xz fade`)**: 배우가 실제로 앞으로 걸어간 거리는 모션 끝에서 제자리로 부드럽게 돌아오게 합니다. 게임 캐릭터 몸은 실제로 움직이지 않기 때문입니다(기존 손작업 모션도 같은 방식).
   - **앞뒤 자세 맞추기(`--blend-ref`)**: 시작과 끝 몇 초를 기존 `idle_chudan` 첫 자세와 섞어, 대기 자세에서 자연스럽게 시작하고 돌아오게 합니다.
   - **유효 구간 자동 표시**: 검 쥔 손이 가장 빠른 구간을 `active_start` ~ `active_end`로 표시합니다. 콤보는 `combo_next`도 넣습니다.

## 매핑표

원본 관절은 "의미 이름"으로 적었습니다. 데이터마다 실제 이름이 다른 것은 `profiles/*.json`이 바꿔 줍니다(반다이남코, Mixamo, CMU 준비됨).

| 우리 뼈 | 방향을 따라갈 사람 구간 | 비틀림을 가져올 관절 | 합쳐지는(없어지는) 사람 관절 |
|---|---|---|---|
| root | 골반 수평 방향(좌우 고관절 선) + 골반 이동 | 골반 | — |
| body (13본·9본) | 골반 → 목 | 가슴 | 척추 2~3마디 전부 |
| body (18본) | 골반 → 가슴 | 척추 | 아래 척추 |
| chest (18본) | 가슴 → 목 | 가슴 | 위 척추 |
| head | 목 → 머리 끝 | 머리 | **목** |
| right/left_shoulder (18본) | 쇄골 → 위팔 시작 | 쇄골 | — |
| right/left_arm | 위팔 → 팔꿈치 (9본은 위팔 → 손목) | 위팔 | 13본: **쇄골**(어깨 으쓱) / 9본: 쇄골 + 팔꿈치 |
| right/left_forearm (13·18본) | 팔꿈치 → 손목 | 아래팔 | — |
| right/left_wrist (18본) | (회전만 복사) | 손 | — |
| right/left_item | (회전만 복사) | 손 | 13본: **손목 꺾임**이 검 각도로 들어감. 18본: item 은 손목 밑에 고정 |
| right/left_leg | 고관절 → 무릎 (9본은 고관절 → 발목) | 허벅지 | 9본: 무릎 |
| right/left_shin (13·18본) | 무릎 → 발목 | **발** | **발목**: 발이 안팎으로 향한 것을 정강이 비틀기로 옮김. 발끝 들기·까치발은 표현 불가 |

## 무료 모션 데이터와 라이선스 (2026-12 조사)

| 데이터 | 검·격투 동작 | 형식 | 라이선스 | 이 프로젝트에 쓰기 |
|---|---|---|---|---|
| [Bandai Namco Research Motion Dataset](https://github.com/BandaiNamcoResearchInc/Bandai-Namco-Research-Motiondataset) | 있음(slash, punch, kick, 다양한 걷기·뛰기 스타일) | BVH 30fps, 바로 사용 | **CC BY-NC 4.0** (비상업, 출처 표시) | 시험·개인 프로젝트 OK. 판매·유료 서버엔 안 됨. **이번 시험에 사용** |
| [Mixamo](https://www.mixamo.com) (Adobe) | 많음(Great Sword Slash 등 검 콤보 다수) | FBX → Blender 로 BVH 내보내기 필요 | 무료, 상업 게임에 써도 됨. 원본 파일만 따로 재배포 금지 | **실제 게임용으로 가장 현실적.** Adobe 로그인 필요(사람이 직접 받아야 함) |
| [CMU Graphics Lab](https://mocap.cs.cmu.edu) | 적음(격투 조금, 검은 거의 없음) | BVH 변환본 있음 | 상업 포함 자유 사용(데이터 자체 판매 금지, 출처 표기 권장) | 걷기·점프·피격 같은 일반 동작용 |
| [Touché 검술 데이터](https://researchdata.bath.ac.uk/754) (영국 Bath 대학) | 검술 대련 | CSV(관절 위치·회전) | **CC BY 4.0** (상업 OK, 출처 표시) | 검 동작 + 상업 가능이라 유망. 이 환경에선 내려받기가 막혀 미확인. CSV 판독기를 따로 만들어야 함 |
| [100STYLE](https://www.ianxmason.com/100style/) | 없음(걷기 스타일 100종) | BVH | CC BY 4.0 | 걷기·달리기 다양화용 |
| [AMASS](https://amass.is.tue.mpg.de) | 섞여 있음 | SMPL 몸 모델(변환 필요) | 비상업 연구용, 가입 필요 | 비추천(형식·라이선스 둘 다 번거로움) |
| [Ubisoft LAFAN1](https://github.com/ubisoft/ubisoft-laforge-animation-dataset) | 격투 조금 | BVH | CC BY-NC-ND 4.0 (**변형 금지**) | 리타겟팅 자체가 변형이라 게임에 쓰기 어려움 |

> 이번 시험 결과물(`out/`)은 반다이남코 데이터를 바꾼 것이라 **비상업 용도로만** 쓸 수 있습니다.
> 출처: Bandai Namco Research Inc., "Bandai-Namco-Research-Motiondataset-1", CC BY-NC 4.0.

## 다른 데이터로 쓰는 법

```bash
# 오른손 속도 봉우리 보기(어디를 자를지 찾기)
python3 retarget.py 내파일.bvh --rig 리그.geo.json --profile mixamo --list-speed --out x.json
# 원하는 구간 자르기
python3 retarget.py 내파일.bvh --rig 리그.geo.json --profile mixamo --two-hand \
    --clip 내모션이름:시작초:끝초 --out out/내모션.animation.json --report out/r.md --preview out/p
```

자주 쓰는 옵션: `--mirror`(왼손잡이 모션 → 오른손), `--calib-frame N`(자연스럽게 서 있는 프레임 번호, 기본 0),
`--grip x,y,z`(검 쥐는 각도 보정), `--root-xz keep|fade|off`, `--smooth N`(떨림 줄이기), `--fps 20`.

## 검증

- **방향 오차**: `out/report.md` 표. 변환된 리그를 `RigPose`와 같은 계산으로 다시 움직여서 원본 사람 뼈 방향과 비교합니다. 몸통·머리·다리는 평균 0.1~0.4°, 최대 3.3°입니다. 팔은 양손 보정 때문에 일부러 15~30° 바꿉니다.
- **게임 코드로 직접 확인**: `java_check/Check.java`는 0.5.0의 `GeoSkeleton`·`AnimLibrary`·`RigPose`로 결과 파일을 읽어 검 손잡이·칼끝 위치를 출력합니다. 파이썬 계산과 소수점 셋째 자리까지 같았습니다(13본, 18본 시안 모두).

```bash
# 예: 0.5.0 shared 소스 위치를 S 로
javac -d cls -cp gson.jar $S/math/*.java $S/motion/GeoSkeleton.java $S/motion/AnimLibrary.java $S/motion/RigPose.java java_check/Check.java
java -cp cls:gson.jar Check test_rigs/player_rig_13bone_v050.geo.json out/mocap_test.animation.json
```

## 폴더

```
retarget.py            변환기 본체 (BVH 판독, 좌표 맞추기, 매핑, IK, 출력, 검증, 미리보기)
profiles/              원본 데이터별 관절 이름표 (bandai, mixamo, cmu)
test_rigs/             0.5.0 리그(13본) 사본, 18본 시안 리그, idle_chudan 첫 자세
fetch_samples.sh       시험용 BVH 내려받기 (samples/ 는 git 에 안 올림)
run_sample.sh          시험 변환 한 번에 돌리기
java_check/Check.java  게임 Java 코드로 결과 확인
out/                   시험 결과물 (비상업 라이선스)
```

`test_rigs/player_rig_18bone_draft.geo.json`은 매핑이 18본에서도 되는지 보려고 만든 **시안**입니다(13본 리그에 chest·shoulder·wrist를 끼워 넣음). 실제 18본 리그가 생기면 그 파일을 `--rig`로 주면 됩니다.
