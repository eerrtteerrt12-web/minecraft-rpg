#!/usr/bin/env bash
# 시험용 원본 모션(BVH) 내려받기: Bandai Namco Research Motion Dataset 1 (CC BY-NC 4.0, 비상업용)
# https://github.com/BandaiNamcoResearchInc/Bandai-Namco-Research-Motiondataset
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p samples
B=https://raw.githubusercontent.com/BandaiNamcoResearchInc/Bandai-Namco-Research-Motiondataset/master/dataset/Bandai-Namco-Research-Motiondataset-1
for f in dataset-1_slash_normal_001 dataset-1_slash_normal_002; do
  [ -f "samples/$f.bvh" ] || curl -fsSL -o "samples/$f.bvh" "$B/data/$f.bvh"
done
[ -f samples/LICENSE-bandai.txt ] || curl -fsSL -o samples/LICENSE-bandai.txt "$B/LICENSE"
echo "받음: $(ls samples)"
