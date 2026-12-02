# 변환 검증 보고서

- 원본: `dataset-1_slash_normal_001.bvh` (402프레임, 30fps)
- 리그: `player_rig_13bone_v050.geo.json` (13본)
- 프로필: `bandai`

## mocap_slash_vertical (`dataset-1_slash_normal_001.bvh` 1.00s ~ 3.20s, 길이 2.2초)

- 유효 구간 표시(검 쥔 손 속도로 자동): {'1.2333': 'active_start;', '1.4667': 'active_end;cancel_from;'}
- 앞뒤 섞기: `test_rigs/idle_chudan_v050.animation.json:idle_chudan` 첫 자세에서 시작 0.2초 · 끝 0.45초 (방향 오차 표는 섞기 전 값)
- 원본 배우가 실제로 이동한 거리: 0.49블록 (root 수평 이동 모드: fade)
- 양손 보정으로 손잡이를 몸 가운데 쪽으로 옮긴 거리: 평균 0.17블록, 최대 0.36블록
- 왼손이 손잡이에서 떨어진 거리: 평균 0.036블록, 최대 0.110블록 (0 에 가까울수록 양손으로 꽉 쥠)
- 칼끝 최고 속도: 20.3블록/초

| 뼈 | 방향 오차 평균(°) | 최대(°) |
|---|---|---|
| body | 0.05 | 0.27 |
| head | 0.07 | 0.30 |
| right_arm (양손 보정으로 일부러 바꿈) | 31.30 | 56.46 |
| right_forearm (양손 보정으로 일부러 바꿈) | 16.47 | 31.04 |
| right_leg | 0.10 | 0.35 |
| right_shin | 0.15 | 1.00 |
| left_arm (양손 보정으로 일부러 바꿈) | 18.85 | 27.95 |
| left_forearm (양손 보정으로 일부러 바꿈) | 17.78 | 30.07 |
| left_leg | 0.10 | 0.58 |
| left_shin | 0.11 | 0.66 |

## mocap_slash_diagonal (`dataset-1_slash_normal_002.bvh` 0.45s ~ 2.45s, 길이 2.0초)

- 유효 구간 표시(검 쥔 손 속도로 자동): {'1.3333': 'active_start;', '1.6000': 'active_end;cancel_from;'}
- 앞뒤 섞기: `test_rigs/idle_chudan_v050.animation.json:idle_chudan` 첫 자세에서 시작 0.2초 · 끝 0.45초 (방향 오차 표는 섞기 전 값)
- 원본 배우가 실제로 이동한 거리: 1.31블록 (root 수평 이동 모드: fade)
- 양손 보정으로 손잡이를 몸 가운데 쪽으로 옮긴 거리: 평균 0.22블록, 최대 0.31블록
- 왼손이 손잡이에서 떨어진 거리: 평균 0.054블록, 최대 0.173블록 (0 에 가까울수록 양손으로 꽉 쥠)
- 칼끝 최고 속도: 17.6블록/초

| 뼈 | 방향 오차 평균(°) | 최대(°) |
|---|---|---|
| body | 0.15 | 1.07 |
| head | 0.15 | 0.88 |
| right_arm (양손 보정으로 일부러 바꿈) | 15.86 | 29.76 |
| right_forearm (양손 보정으로 일부러 바꿈) | 15.29 | 25.59 |
| right_leg | 0.29 | 1.59 |
| right_shin | 0.39 | 3.28 |
| left_arm (양손 보정으로 일부러 바꿈) | 12.75 | 33.56 |
| left_forearm (양손 보정으로 일부러 바꿈) | 19.73 | 36.47 |
| left_leg | 0.31 | 1.02 |
| left_shin | 0.37 | 1.77 |

## mocap_combo_2hit (콤보 시험: mocap_slash_vertical → mocap_slash_diagonal 이어 붙임, 길이 3.5초)

- 표식: {'1.2333': 'active_start;', '1.4667': 'active_end;cancel_from;', '1.5167': 'combo_next;', '2.8500': 'active_start;', '3.1167': 'active_end;cancel_from;'}

