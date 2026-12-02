#!/usr/bin/env bash
# 시험 변환 한 번에 돌리기: 0.5.0 리그(13본) 기준으로 검 베기 2개 + 2연타 콤보 1개
set -euo pipefail
cd "$(dirname "$0")"
./fetch_samples.sh
RIG=${1:-test_rigs/player_rig_13bone_v050.geo.json}
mkdir -p out
python3 retarget.py samples/dataset-1_slash_normal_001.bvh \
  --rig "$RIG" --profile bandai --two-hand \
  --clip mocap_slash_vertical:1.00:3.20 \
  --extra samples/dataset-1_slash_normal_002.bvh@mocap_slash_diagonal:0.45:2.45 \
  --chain mocap_combo_2hit:mocap_slash_vertical,mocap_slash_diagonal \
  --blend-ref test_rigs/idle_chudan_v050.animation.json:idle_chudan --blend-in 0.2 --blend-out 0.45 \
  --out out/mocap_test.animation.json --report out/report.md --preview out/preview
