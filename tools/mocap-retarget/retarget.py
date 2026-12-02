#!/usr/bin/env python3
"""
사람 모션 캡처(BVH) → 이 프로젝트 플레이어 리그(.geo.json)용 .animation.json 변환기 (리타겟팅).

AI 학습이 아니라 "뼈대 매핑 변환"이다. 원본 사람 뼈(20~60개)의 움직임을
우리 리그의 뼈(9본 / 13본 / 18본 어느 것이든)로 옮겨 담는다.

핵심 방식 (README.md 의 "변환 원리" 절과 같음)
  1) BVH 를 읽어 매 프레임 모든 원본 관절의 위치와 회전(월드 기준)을 구한다.
  2) 원본 좌표계를 우리 리그 좌표계(+x 오른쪽, +y 위, +z 앞, 1블록=16px)로 맞춘다.
     방향은 기준 프레임(기본 0번)에서 골반·어깨·발끝 위치로 자동 판별한다.
  3) 우리 뼈 하나마다 "방향을 따라갈 원본 구간"(시작 관절→끝 관절)과
     "비틀림을 가져올 원본 관절"을 정한다(MAPPING). 우리 리그에 없는 관절의 회전은
     자식 뼈의 월드 방향 안에 자동으로 합쳐진다(예: 목 → head, 척추 2마디 → body, 발목 → shin 비틀기).
  4) 월드 회전을 부모 기준 로컬 회전으로 바꾸고, RigPose.java 와 똑같은 Z·Y·X 오일러 각(도)으로 분해,
     휴지각(rest rotation)을 빼서 키프레임으로 쓴다.
  5) 같은 계산을 RigPose 와 동일한 정방향 기구학으로 다시 돌려 오차를 잰다(--report).

필요: Python 3.9+ 와 numpy. (미리보기 그림은 matplotlib 이 있으면 만든다)

사용 예
  python3 retarget.py SRC.bvh --rig player_rig.geo.json --profile bandai \
      --clip mocap_slash_a:3.20:4.30 --clip mocap_combo_ab:3.20:5.60 \
      --out out/mocap_test.animation.json --report out/report.md --preview out/preview.png
"""
from __future__ import annotations

import argparse
import json
import math
import os
from dataclasses import dataclass, field

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
GRIP_LEFT_PX = (0.0, -2.2, 0.0)  # 기존 손작업 모션에서 왼손이 놓이는 자리(item 로컬, 오른손 바로 아래)

# ----------------------------------------------------------------------------------------------
# 1. BVH 판독
# ----------------------------------------------------------------------------------------------


@dataclass
class Joint:
    name: str
    parent: int
    offset: np.ndarray
    channels: list = field(default_factory=list)
    ch_start: int = 0
    end_offset: np.ndarray | None = None


def _axis_rot(axis: str, deg: np.ndarray) -> np.ndarray:
    """deg: (F,) → (F,3,3) 오른손 좌표계 기본 회전"""
    r = np.radians(deg)
    c, s = np.cos(r), np.sin(r)
    o, z = np.ones_like(r), np.zeros_like(r)
    if axis == "X":
        m = [[o, z, z], [z, c, -s], [z, s, c]]
    elif axis == "Y":
        m = [[c, z, s], [z, o, z], [-s, z, c]]
    else:
        m = [[c, -s, z], [s, c, z], [z, z, o]]
    return np.moveaxis(np.array(m), [0, 1], [-2, -1])


class Bvh:
    def __init__(self, path: str):
        self.path = path
        with open(path, "r", encoding="utf-8", errors="replace") as f:
            tokens = f.read().split()
        self.joints: list[Joint] = []
        i = 0
        stack: list[int] = []
        nch = 0
        assert tokens[i] == "HIERARCHY"
        i += 1
        while tokens[i] != "MOTION":
            t = tokens[i]
            if t in ("ROOT", "JOINT"):
                name = tokens[i + 1]
                self.joints.append(Joint(name, stack[-1] if stack else -1, np.zeros(3)))
                i += 2
            elif t == "End":
                # End Site { OFFSET x y z }
                j = self.joints[stack[-1]]
                k = tokens.index("OFFSET", i)
                j.end_offset = np.array([float(tokens[k + 1]), float(tokens[k + 2]), float(tokens[k + 3])])
                i = tokens.index("}", k) + 1
            elif t == "{":
                stack.append(len(self.joints) - 1)
                i += 1
            elif t == "}":
                stack.pop()
                i += 1
            elif t == "OFFSET":
                self.joints[-1].offset = np.array([float(tokens[i + 1]), float(tokens[i + 2]), float(tokens[i + 3])])
                i += 4
            elif t == "CHANNELS":
                n = int(tokens[i + 1])
                j = self.joints[-1]
                j.channels = tokens[i + 2:i + 2 + n]
                j.ch_start = nch
                nch += n
                i += 2 + n
            else:
                raise ValueError(f"BVH 판독 실패: 알 수 없는 토큰 {t!r}")
        i += 1
        assert tokens[i].startswith("Frames")
        frames = int(tokens[i + 1])
        assert tokens[i + 2] == "Frame" and tokens[i + 3].startswith("Time")
        self.frame_time = float(tokens[i + 4])
        data = np.array(tokens[i + 5:i + 5 + frames * nch], dtype=float)
        self.motion = data.reshape(frames, nch)
        self.n_frames = frames
        self.index = {j.name: k for k, j in enumerate(self.joints)}
        self._fk()

    def _fk(self):
        F = self.n_frames
        n = len(self.joints)
        self.grot = np.zeros((n, F, 3, 3))
        self.gpos = np.zeros((n, F, 3))
        self.endpos: dict[int, np.ndarray] = {}
        for k, j in enumerate(self.joints):
            local = np.broadcast_to(np.eye(3), (F, 3, 3)).copy()
            trans = np.broadcast_to(j.offset, (F, 3)).copy()
            for c_i, ch in enumerate(j.channels):
                col = self.motion[:, j.ch_start + c_i]
                if ch.endswith("rotation"):
                    local = local @ _axis_rot(ch[0].upper(), col)
                elif ch.endswith("position"):
                    trans[:, "XYZ".index(ch[0].upper())] = col
            if j.parent < 0:
                self.grot[k] = local
                self.gpos[k] = trans
            else:
                pr = self.grot[j.parent]
                self.grot[k] = pr @ local
                self.gpos[k] = self.gpos[j.parent] + np.einsum("fij,fj->fi", pr, trans)
            if j.end_offset is not None and np.linalg.norm(j.end_offset) > 1e-6:
                self.endpos[k] = self.gpos[k] + np.einsum("fij,j->fi", self.grot[k], j.end_offset)


# ----------------------------------------------------------------------------------------------
# 2. 우리 리그(.geo.json) 판독 + RigPose 와 같은 수학
# ----------------------------------------------------------------------------------------------


def euler_zyx_deg(x: float, y: float, z: float) -> np.ndarray:
    """Mat3.eulerZYXDeg 와 같은 행렬: R = Rz·Ry·Rx"""
    rx, ry, rz = math.radians(x), math.radians(y), math.radians(z)
    cx, sx, cy, sy, cz, sz = math.cos(rx), math.sin(rx), math.cos(ry), math.sin(ry), math.cos(rz), math.sin(rz)
    return np.array([
        [cz * cy, cz * sy * sx - sz * cx, cz * sy * cx + sz * sx],
        [sz * cy, sz * sy * sx + cz * cx, sz * sy * cx - cz * sx],
        [-sy, cy * sx, cy * cx]])


def to_euler_zyx_deg(m: np.ndarray) -> np.ndarray:
    """Mat3.toEulerZYX 와 같은 분해 (도)"""
    sy = max(-1.0, min(1.0, -m[2, 0]))
    ry = math.asin(sy)
    if abs(sy) < 0.99999:
        rx = math.atan2(m[2, 1], m[2, 2])
        rz = math.atan2(m[1, 0], m[0, 0])
    else:
        rx = math.atan2(-m[1, 2], m[1, 1])
        rz = 0.0
    return np.degrees([rx, ry, rz])


@dataclass
class RigBone:
    name: str
    parent: str | None
    pivot: np.ndarray  # px
    rest: np.ndarray   # deg
    locators: dict


class Rig:
    def __init__(self, path: str):
        with open(path, "r", encoding="utf-8") as f:
            geo = json.load(f)["minecraft:geometry"][0]
        self.bones: dict[str, RigBone] = {}
        for b in geo["bones"]:
            locs = {}
            for k, v in (b.get("locators") or {}).items():
                arr = v if isinstance(v, list) else v["offset"]
                locs[k] = np.array(arr, dtype=float)
            self.bones[b["name"]] = RigBone(b["name"], b.get("parent"), np.array(b.get("pivot", [0, 0, 0]), dtype=float),
                                            np.array(b.get("rotation", [0, 0, 0]), dtype=float), locs)
        # 부모가 먼저 오도록 정렬 (GeoSkeleton 과 같음)
        order: list[str] = []

        def add(n):
            if n in order:
                return
            p = self.bones[n].parent
            if p and p in self.bones:
                add(p)
            order.append(n)
        for n in self.bones:
            add(n)
        self.order = order

    def has(self, n):
        return n in self.bones

    def children(self, n):
        return [b for b in self.order if self.bones[b].parent == n]

    def fk(self, anim_rot: dict, anim_pos: dict | None = None):
        """RigPose.evaluate 와 같은 정방향 기구학. 반환: {뼈: (월드회전 3x3, 월드이동 블록)}"""
        anim_pos = anim_pos or {}
        out = {}
        for n in self.order:
            b = self.bones[n]
            r = b.rest + np.asarray(anim_rot.get(n, (0, 0, 0)), dtype=float)
            local = euler_zyx_deg(*r)
            pivot = b.pivot / 16.0
            lt = pivot - local @ pivot + np.asarray(anim_pos.get(n, (0, 0, 0)), dtype=float) / 16.0
            if b.parent and b.parent in out:
                pr, pt = out[b.parent]
                out[n] = (pr @ local, pr @ lt + pt)
            else:
                out[n] = (local, lt)
        return out

    @staticmethod
    def point(pose, bone, px):
        r, t = pose[bone]
        return r @ (np.asarray(px, dtype=float) / 16.0) + t


# ----------------------------------------------------------------------------------------------
# 3. 매핑표: 우리 뼈 ← 원본(의미 이름) 관절
#    dir   = 뼈 방향을 따라갈 원본 구간 (시작, 끝). None 이면 방향 보정 없이 회전만 복사
#    twist = 비틀림(뼈 축 둘레 회전)을 가져올 원본 관절
#    리그에 없는 뼈가 있으면 FOLD 규칙으로 부모·자식 뼈가 그 구간을 대신 맡는다.
# ----------------------------------------------------------------------------------------------

SIDES = {"right": "r", "left": "l"}


def build_mapping(rig: Rig) -> dict:
    m = {}
    has_chest = rig.has("chest")
    if rig.has("body"):
        m["body"] = ({"dir": ("hips", "chest"), "twist": "spine"} if has_chest
                     else {"dir": ("hips", "neck"), "twist": "chest"})
    if has_chest:
        m["chest"] = {"dir": ("chest", "neck"), "twist": "chest"}
    if rig.has("head"):
        m["head"] = {"dir": ("neck", "head_end"), "twist": "head"}
    for side, s in SIDES.items():
        has_sh = rig.has(f"{side}_shoulder")
        has_fa = rig.has(f"{side}_forearm")
        has_wr = rig.has(f"{side}_wrist")
        has_shin = rig.has(f"{side}_shin")
        if has_sh:
            m[f"{side}_shoulder"] = {"dir": (f"shoulder_{s}", f"upperarm_{s}"), "twist": f"shoulder_{s}"}
        if rig.has(f"{side}_arm"):
            m[f"{side}_arm"] = {"dir": (f"upperarm_{s}", f"lowerarm_{s}" if has_fa else f"hand_{s}"),
                                "twist": f"upperarm_{s}"}
        if has_fa:
            m[f"{side}_forearm"] = {"dir": (f"lowerarm_{s}", f"hand_{s}"), "twist": f"lowerarm_{s}"}
        if has_wr:
            m[f"{side}_wrist"] = {"dir": None, "twist": f"hand_{s}"}
        elif rig.has(f"{side}_item"):
            m[f"{side}_item"] = {"dir": None, "twist": f"hand_{s}"}
        if rig.has(f"{side}_leg"):
            m[f"{side}_leg"] = {"dir": (f"upperleg_{s}", f"lowerleg_{s}" if has_shin else f"foot_{s}"),
                                "twist": f"upperleg_{s}"}
        if has_shin:
            # 발목이 없으므로 발이 향하는 방향(안·밖)을 정강이 비틀기로 옮긴다
            m[f"{side}_shin"] = {"dir": (f"lowerleg_{s}", f"foot_{s}"), "twist": f"foot_{s}"}
    return m


# ----------------------------------------------------------------------------------------------
# 4. 수학 도우미
# ----------------------------------------------------------------------------------------------


def unit(v):
    n = np.linalg.norm(v, axis=-1, keepdims=True)
    return v / np.maximum(n, 1e-9)


def rot_between(a: np.ndarray, b: np.ndarray) -> np.ndarray:
    """a 방향을 b 방향으로 돌리는 최소 회전 (a,b: (...,3)) → (...,3,3)"""
    a, b = unit(a), unit(b)
    v = np.cross(a, b)
    c = np.sum(a * b, axis=-1)
    s = np.linalg.norm(v, axis=-1)
    out = np.empty(a.shape[:-1] + (3, 3))
    flat_a, flat_v, flat_c, flat_s = a.reshape(-1, 3), v.reshape(-1, 3), c.reshape(-1), s.reshape(-1)
    res = out.reshape(-1, 3, 3)
    for i in range(flat_a.shape[0]):
        if flat_s[i] < 1e-8:
            if flat_c[i] > 0:
                res[i] = np.eye(3)
            else:  # 180°: a 에 수직인 아무 축
                ax = np.cross(flat_a[i], [1, 0, 0])
                if np.linalg.norm(ax) < 1e-6:
                    ax = np.cross(flat_a[i], [0, 1, 0])
                ax = ax / np.linalg.norm(ax)
                res[i] = 2 * np.outer(ax, ax) - np.eye(3)
            continue
        k = flat_v[i] / flat_s[i]
        K = np.array([[0, -k[2], k[1]], [k[2], 0, -k[0]], [-k[1], k[0], 0]])
        ang = math.atan2(flat_s[i], flat_c[i])
        res[i] = np.eye(3) + math.sin(ang) * K + (1 - math.cos(ang)) * (K @ K)
    return out


def unwrap_deg(seq: np.ndarray) -> np.ndarray:
    """프레임 사이 360° 튐 제거"""
    return np.degrees(np.unwrap(np.radians(seq), axis=0))


# ----------------------------------------------------------------------------------------------
# 5. 변환 본체
# ----------------------------------------------------------------------------------------------


class Retargeter:
    def __init__(self, bvh: Bvh, rig: Rig, profile: dict, calib_frame: int = 0, mirror: bool = False,
                 root_motion: str = "xyz", grip_offset=(0.0, 0.0, 0.0), two_hand: bool = False):
        self.bvh, self.rig, self.mirror = bvh, rig, mirror
        self.two_hand = two_hand
        self.root_motion = root_motion
        self.grip_offset = np.asarray(grip_offset, dtype=float)
        names = dict(profile["joints"])
        if mirror:  # 왼손잡이 ↔ 오른손잡이: 좌우 관절을 바꿔 끼우고 x 를 뒤집는다
            sw = {}
            for k, v in names.items():
                if k.endswith("_l"):
                    sw[k[:-2] + "_r"] = v
                elif k.endswith("_r"):
                    sw[k[:-2] + "_l"] = v
                else:
                    sw[k] = v
            names = sw
        self.names = names
        self.mapping = build_mapping(rig)
        self.t0 = calib_frame
        self._setup_space()

    # 의미 이름 → 원본 관절 위치/회전 ------------------------------------------------------
    def jidx(self, sem):
        n = self.names.get(sem)
        if n is None or n not in self.bvh.index:
            return None
        return self.bvh.index[n]

    def pos(self, sem):
        if sem == "head_end":
            k = self.jidx("head")
            if k in self.bvh.endpos:
                return self.bvh.endpos[k]
            # 끝점이 없으면 목→머리 방향으로 같은 길이 연장
            neck, head = self.pos("neck"), self.bvh.gpos[k]
            return head + (head - neck) * 0.6
        k = self.jidx(sem)
        if k is None:
            raise KeyError(f"원본에 '{sem}'({self.names.get(sem)}) 관절이 없습니다. 프로필을 확인하세요.")
        return self.bvh.gpos[k]

    def grot(self, sem):
        return self.bvh.grot[self.jidx(sem)]

    # 좌표계 맞추기 ---------------------------------------------------------------------------
    def _setup_space(self):
        t = self.t0
        hips = self.pos("hips")[t]
        up = unit(self.pos("neck")[t] - hips)
        right = (self.pos("upperleg_r")[t] - self.pos("upperleg_l")[t]) + (self.pos("upperarm_r")[t] - self.pos("upperarm_l")[t])
        right = unit(right - np.dot(right, up) * up)
        try:
            fwd = (self.pos("toes_r")[t] - self.pos("foot_r")[t]) + (self.pos("toes_l")[t] - self.pos("foot_l")[t])
        except KeyError:
            fwd = np.cross(up, right)  # 발끝이 없으면 오른손 좌표계 가정
        fwd = unit(fwd - np.dot(fwd, up) * up - np.dot(fwd, right) * right)
        src = np.stack([right, up, fwd], axis=1)  # 열 = 원본 공간의 오른/위/앞
        M = np.linalg.inv(src)                     # 원본 → 리그(+x 오른, +y 위, +z 앞)
        if self.mirror:
            M = np.diag([-1.0, 1.0, 1.0]) @ M
        self.M = M
        self.Minv = np.linalg.inv(M)
        foot_y = min(np.dot(self.pos("foot_r")[t], up), np.dot(self.pos("foot_l")[t], up))
        hip_h = np.dot(hips, up) - foot_y
        # 리그의 골반 높이(px) / 원본 골반 높이
        body_pivot_y = self.rig.bones["body"].pivot[1] if self.rig.has("body") else 12.0
        self.scale = body_pivot_y / max(hip_h, 1e-6)

    def mp(self, p):
        """원본 위치 (F,3) → 리그 공간 px (원점은 기준 프레임 골반 바로 밑 바닥)"""
        return np.einsum("ij,fj->fi", self.M, p) * self.scale

    def mrot(self, R):
        """원본 월드 회전 (F,3,3) → 리그 공간 회전 (M R M⁻¹, 거울 변환이어도 회전으로 남는다)"""
        return np.einsum("ij,fjk,kl->fil", self.M, R, self.Minv)

    # 리그 휴지 방향 -----------------------------------------------------------------------
    def rest_dir(self, bone: str) -> np.ndarray:
        b = self.rig.bones[bone]
        for c in self.rig.children(bone):
            if c.endswith("_item"):
                continue
            d = self.rig.bones[c].pivot - b.pivot
            if np.linalg.norm(d) > 1e-6:
                return unit(d)
        if bone.endswith("_forearm") or bone.endswith("_wrist"):
            for c in self.rig.children(bone):
                d = self.rig.bones[c].pivot - b.pivot
                if np.linalg.norm(d) > 1e-6:
                    return unit(d)
        for v in b.locators.values():
            d = v - b.pivot
            if np.linalg.norm(d) > 1e-6:
                return unit(d)
        return np.array([0.0, 1.0, 0.0]) if bone in ("body", "chest", "head") else np.array([0.0, -1.0, 0.0])

    def rest_global(self) -> dict:
        pose = self.rig.fk({})
        return {n: pose[n][0] for n in self.rig.order}

    # 메인 -------------------------------------------------------------------------------------
    def solve(self):
        F = self.bvh.n_frames
        t0 = self.t0
        rig = self.rig
        Trest = self.rest_global()
        G: dict[str, np.ndarray] = {}

        # root: 골반이 향하는 수평 방향(yaw) + 골반 이동
        hips = self.mp(self.pos("hips"))
        r_vec = self.mp(self.pos("upperleg_r") - self.pos("upperleg_l"))
        yaw = np.arctan2(-r_vec[:, 2], r_vec[:, 0])
        yaw = np.unwrap(yaw)
        yaw = yaw - yaw[t0]
        c, s = np.cos(yaw), np.sin(yaw)
        Groot = np.zeros((F, 3, 3))
        Groot[:, 0, 0], Groot[:, 0, 2], Groot[:, 1, 1], Groot[:, 2, 0], Groot[:, 2, 2] = c, s, 1, -s, c
        G["root"] = Groot
        disp = hips - hips[t0]
        if "x" not in self.root_motion:
            disp[:, 0] = 0
        if "y" not in self.root_motion:
            disp[:, 1] = 0
        if "z" not in self.root_motion:
            disp[:, 2] = 0
        # 기준 프레임에서 골반이 향하던 방향을 0으로 → 위치도 같은 기준으로 돌려둔다(이미 M 이 처리)
        self.root_pos = disp

        self.calib = {}
        for bone in rig.order:
            if bone == "root" or bone not in self.mapping:
                continue
            spec = self.mapping[bone]
            Rsrc = self.mrot(self.grot(spec["twist"]))
            parent = rig.bones[bone].parent
            if spec["dir"] is None:
                # 회전만 복사(손 → item/wrist). 기준 프레임에서 부모 뼈 + 휴지각 관계가 되도록 맞춘다
                Gp0 = G[parent][t0] if parent in G else Trest.get(parent, np.eye(3))
                Lrest = euler_zyx_deg(*rig.bones[bone].rest)
                if not np.allclose(self.grip_offset, 0):
                    Lrest = Lrest @ euler_zyx_deg(*self.grip_offset)
                target0 = Gp0 @ Lrest
                A = Rsrc[t0].T @ target0
                G[bone] = Rsrc @ A
                self.calib[bone] = A
                continue
            a, b = spec["dir"]
            d_src = unit(self.mp(self.pos(b) - self.pos(a)))
            d_rest = self.rest_dir(bone)                 # 휴지 자세 월드 방향 (피벗 좌표에서)
            d_local = Trest[bone].T @ d_rest             # 같은 방향을 뼈 자신의 좌표로
            # 기준 프레임: 휴지 자세를 원본 방향으로 최소 회전시킨 자세
            target0 = rot_between(d_rest[None], d_src[t0][None])[0] @ Trest[bone]
            A = Rsrc[t0].T @ target0
            G0 = Rsrc @ A  # 비틀림은 원본 관절을 따라감
            # 방향은 원본 구간을 정확히 따라가도록 보정 (빠진 관절은 여기서 합쳐진다)
            cur = np.einsum("fij,j->fi", G0, d_local)
            fix = rot_between(cur, d_src)
            G[bone] = fix @ G0
            self.calib[bone] = A
        self.G = G
        self.ik_gap = None
        if self.two_hand:
            self._two_hand_ik()

        # 로컬 오일러 각 = 부모⁻¹·자신 → Z·Y·X 분해 − 휴지각
        rot = {}
        for bone in rig.order:
            if bone not in G:
                continue
            parent = rig.bones[bone].parent
            vals = np.zeros((F, 3))
            for f in range(F):
                Gp = G[parent][f] if parent in G else (Trest.get(parent, np.eye(3)) if parent else np.eye(3))
                L = Gp.T @ G[bone][f]
                vals[f] = to_euler_zyx_deg(L) - rig.bones[bone].rest
            rot[bone] = unwrap_deg(vals)
        self.rot = rot
        return rot

    # 양손 파지 보정 ---------------------------------------------------------------------------
    def world_pivots(self):
        """전역 회전 G 로 각 뼈의 (월드 회전, 월드 이동 px) 계산. RigPose 와 같은 규칙:
        피벗의 월드 위치 = 부모R·피벗 + 부모T,  뼈 T = 피벗월드 − 자기R·피벗"""
        rig, G, F = self.rig, self.G, self.bvh.n_frames
        R, T = {}, {}
        for n in rig.order:
            b = rig.bones[n]
            p = b.parent
            if p is None or p not in R:
                R[n] = G[n] if n in G else np.broadcast_to(euler_zyx_deg(*b.rest), (F, 3, 3)).copy()
                base = self.root_pos if n == "root" else np.zeros((F, 3))
                T[n] = base + b.pivot - np.einsum("fij,j->fi", R[n], b.pivot)
                continue
            Rn = G[n] if n in G else np.einsum("fij,jk->fik", R[p], euler_zyx_deg(*b.rest))
            pw = np.einsum("fij,j->fi", R[p], b.pivot) + T[p]
            R[n] = Rn
            T[n] = pw - np.einsum("fij,j->fi", Rn, b.pivot)
        return R, T

    def _ik_arm(self, side: str, f: int, S: np.ndarray, target: np.ndarray, end_px: np.ndarray, Ecur: np.ndarray, Trest):
        """팔 두 마디(arm, forearm) IK: 끝점(end_px, forearm 로컬 휴지 좌표)이 target 에 닿도록. 팔꿈치는 원래 쪽으로 굽힘"""
        rig = self.rig
        arm, fa = f"{side}_arm", f"{side}_forearm"
        Ap, Ep = rig.bones[arm].pivot, rig.bones[fa].pivot
        L1, L2 = np.linalg.norm(Ep - Ap), np.linalg.norm(end_px - Ep)
        D = target - S
        dist = np.linalg.norm(D)
        reach = min(dist, (L1 + L2) * 0.999)
        u = D / max(dist, 1e-9)
        pole = Ecur - S
        pole = pole - np.dot(pole, u) * u
        if np.linalg.norm(pole) < 1e-6:
            pole = np.array([0.0, -1.0, 0.0]) - np.dot([0.0, -1.0, 0.0], u) * u
        pole = pole / np.linalg.norm(pole)
        a = (L1 * L1 - L2 * L2 + reach * reach) / (2 * reach)
        h = math.sqrt(max(0.0, L1 * L1 - a * a))
        E = S + u * a + pole * h
        H = S + u * reach
        for bone, rest_d, new_d in ((arm, Ep - Ap, E - S), (fa, end_px - Ep, H - E)):
            Gb = self.G[bone][f]
            cur = Gb @ (Trest[bone].T @ rest_d)
            self.G[bone][f] = rot_between(cur[None], new_d[None])[0] @ Gb
        return max(0.0, dist - reach)

    def _two_hand_ik(self, grip_px=GRIP_LEFT_PX):
        """양손검 보정. 마크 리그는 사람보다 어깨가 넓고(10px) 팔이 짧아서(10px), 원본대로 옮기면 양손이 떨어진다.
        1) 검의 기울기(item 전역 회전)는 그대로 두고, 손잡이를 양쪽 어깨 모두 닿는 자리로 몸 가운데 쪽으로 옮긴다
        2) 오른팔 IK 로 오른손을 그 자리에, 왼팔 IK 로 왼손(left_hand 로케이터)을 오른손 바로 아래(grip_px)에 붙인다"""
        rig = self.rig
        if not (rig.has("right_item") and rig.has("left_arm") and rig.has("right_forearm") and rig.has("left_forearm")):
            print("  (양손 보정은 팔이 두 마디인 리그에서만 합니다)")
            return
        owner = next((n for n in rig.order if "left_hand" in rig.bones[n].locators), None)
        if owner is None:
            return
        loc_l = rig.bones[owner].locators["left_hand"]
        piv_item = rig.bones["right_item"].pivot
        Trest = self.rest_global()
        R, T = self.world_pivots()
        F = self.bvh.n_frames
        gaps, shifts = [], []
        for f in range(F):
            Sr = R["right_arm"][f] @ rig.bones["right_arm"].pivot + T["right_arm"][f]
            Sl = R["left_arm"][f] @ rig.bones["left_arm"].pivot + T["left_arm"][f]
            P = R["right_item"][f] @ piv_item + T["right_item"][f]       # 오른손(손잡이) 자리
            g = R["right_item"][f] @ np.asarray(grip_px)                  # 오른손 → 왼손 자리
            Lr = np.linalg.norm(rig.bones["right_forearm"].pivot - rig.bones["right_arm"].pivot) + \
                np.linalg.norm(piv_item - rig.bones["right_forearm"].pivot)
            Ll = np.linalg.norm(rig.bones["left_forearm"].pivot - rig.bones["left_arm"].pivot) + \
                np.linalg.norm(loc_l - rig.bones["left_forearm"].pivot)
            v = unit(Sl - Sr)
            best, best_s = None, 0.0
            for sft in np.linspace(0.0, 10.0, 101):
                Pt = P + v * sft
                ex = max(np.linalg.norm(Pt - Sr) - Lr * 0.98, np.linalg.norm(Pt + g - Sl) - Ll * 0.98, 0.0)
                if best is None or ex < best - 1e-9:
                    best, best_s = ex, sft
                if ex <= 0:
                    break
            Pt = P + v * best_s
            Er = R["right_forearm"][f] @ rig.bones["right_forearm"].pivot + T["right_forearm"][f]
            El = R["left_forearm"][f] @ rig.bones["left_forearm"].pivot + T["left_forearm"][f]
            self._ik_arm("right", f, Sr, Pt, piv_item, Er, Trest)
            gap = self._ik_arm("left", f, Sl, Pt + g, loc_l, El, Trest)
            gaps.append(gap / 16.0)
            shifts.append(best_s / 16.0)
        self.ik_gap = (float(np.mean(gaps)), float(np.max(gaps)))
        self.ik_shift = (float(np.mean(shifts)), float(np.max(shifts)))

    # 시간 자르기 · 다시 뽑기 ---------------------------------------------------------------------
    def sample(self, arr: np.ndarray, t: float):
        ft = t / self.bvh.frame_time
        i = int(math.floor(ft))
        i = max(0, min(self.bvh.n_frames - 1, i))
        j = min(self.bvh.n_frames - 1, i + 1)
        u = ft - math.floor(ft)
        return arr[i] * (1 - u) + arr[j] * u

    def sword_hand_speed(self, side="r"):
        hand = self.mp(self.pos(f"hand_{side}"))
        v = np.linalg.norm(np.diff(hand, axis=0), axis=1) / self.bvh.frame_time / 16.0  # 블록/초
        return np.concatenate([[v[0]], v])

    def clip(self, name: str, t_start: float, t_end: float, fps: float = 20.0, smooth: int = 1,
             loop: bool = False, markers=True, side="r", root_xz: str = "fade", fade_s: float = 0.35):
        dt = 1.0 / fps
        n = int(round((t_end - t_start) / dt)) + 1
        rot = self.rot
        if smooth > 0:
            k = np.ones(2 * smooth + 1) / (2 * smooth + 1)
            rot = {b: np.stack([np.convolve(np.pad(v[:, i], smooth, mode="edge"), k, mode="valid") for i in range(3)], axis=1)
                   for b, v in self.rot.items()}
        # 클립 시작 시점 골반 위치/방향을 0으로
        rp0 = self.sample(self.root_pos, t_start)
        yaw0 = self.sample(rot["root"], t_start)[1] if "root" in rot else 0.0
        bones = {}
        for b in self.rig.order:
            if b not in rot:
                continue
            keys = {}
            pkeys = {}
            for k in range(n):
                t = t_start + k * dt
                v = self.sample(rot[b], t)
                if b == "root":
                    v = v.copy()
                    v[1] -= yaw0
                    p = self.sample(self.root_pos, t) - rp0
                    # 클립 시작 방향 기준으로 이동도 돌려준다
                    a = math.radians(-yaw0)
                    p = np.array([p[0] * math.cos(a) + p[2] * math.sin(a), p[1], -p[0] * math.sin(a) + p[2] * math.cos(a)])
                    if root_xz == "off":
                        p[0] = p[2] = 0.0
                    elif root_xz == "fade":
                        # 게임 개체는 실제로 움직이지 않으므로, 끝날 때 제자리로 부드럽게 돌아오게 한다
                        # (기존 손작업 모션도 root 위치가 끝에서 0 으로 돌아온다)
                        t_left = (n - 1 - k) * dt
                        if t_left < fade_s:
                            u = t_left / fade_s
                            w = u * u * (3 - 2 * u)
                            p[0] *= w
                            p[2] *= w
                    pkeys[f"{k * dt:.4f}"] = [round(float(x), 4) for x in p]
                keys[f"{k * dt:.4f}"] = [round(float(x), 4) for x in v]
            entry = {"rotation": keys}
            if pkeys and self.root_motion:
                entry["position"] = pkeys
            bones[b] = entry
        travel = self.sample(self.root_pos, t_end) - rp0
        self.last_travel_px = float(math.hypot(travel[0], travel[2]))
        out = {"loop": loop, "animation_length": round((n - 1) * dt, 4), "bones": bones}
        if markers:
            tl = self.detect_strikes(t_start, t_end, side)
            if tl:
                out["timeline"] = tl
        return out

    def detect_strikes(self, t_start, t_end, side="r", rel=0.55, min_peak=3.0):
        """검을 쥔 손의 속도로 '유효 구간'(active_start ~ active_end) 자동 표시"""
        v = self.sword_hand_speed(side)
        ft = self.bvh.frame_time
        i0, i1 = int(t_start / ft), min(self.bvh.n_frames - 1, int(t_end / ft))
        seg = v[i0:i1 + 1]
        if len(seg) < 3:
            return {}
        peaks = [i for i in range(1, len(seg) - 1) if seg[i] >= seg[i - 1] and seg[i] > seg[i + 1] and seg[i] >= min_peak]
        # 가까운 봉우리 합치기(0.25초 안)
        merged = []
        for p in peaks:
            if merged and (p - merged[-1]) * ft < 0.25:
                if seg[p] > seg[merged[-1]]:
                    merged[-1] = p
            else:
                merged.append(p)
        tl = {}
        for p in merged:
            th = seg[p] * rel
            a = p
            while a > 0 and seg[a - 1] >= th:
                a -= 1
            b = p
            while b < len(seg) - 1 and seg[b + 1] >= th:
                b += 1
            ta, tb = a * ft, b * ft
            tl.setdefault(f"{ta:.4f}", "")
            tl[f"{ta:.4f}"] += "active_start;"
            tl.setdefault(f"{tb:.4f}", "")
            tl[f"{tb:.4f}"] += "active_end;cancel_from;"
        return dict(sorted(tl.items(), key=lambda kv: float(kv[0])))


def first_pose(anim_path: str, clip_name: str) -> dict:
    """기존 모션 파일의 한 클립 첫 자세 {뼈: {"rotation": [..], "position": [..]}}"""
    with open(anim_path, "r", encoding="utf-8") as f:
        clip = json.load(f)["animations"][clip_name]
    out = {}
    for b, v in clip.get("bones", {}).items():
        e = {}
        for ch in ("rotation", "position"):
            if ch not in v:
                continue
            val = v[ch]
            if isinstance(val, list):
                e[ch] = val
            else:
                k0 = min(val, key=float)
                x = val[k0]
                e[ch] = x if isinstance(x, list) else x.get("post", x.get("vector"))
        out[b] = e
    return out


def blend_ends(clip: dict, ref: dict, blend_in: float, blend_out: float):
    """시작·끝 몇 초를 기존 자세(예: idle_chudan 첫 자세)로 부드럽게 섞어, 게임 안에서 앞뒤 모션과 이어지게 한다"""
    length = clip["animation_length"]
    for b, v in clip["bones"].items():
        if b not in ref:
            continue
        for ch in ("rotation", "position"):
            if ch not in v or ch not in ref[b]:
                continue
            target = np.asarray(ref[b][ch], dtype=float)
            for k, val in v[ch].items():
                t = float(k)
                w = 0.0
                if blend_in > 0 and t < blend_in:
                    u = 1 - t / blend_in
                    w = max(w, u * u * (3 - 2 * u))
                if blend_out > 0 and t > length - blend_out:
                    u = (t - (length - blend_out)) / blend_out
                    w = max(w, u * u * (3 - 2 * u))
                if w <= 0:
                    continue
                x = np.asarray(val, dtype=float)
                if ch == "rotation":  # 각도는 가까운 쪽으로 돌아가게
                    d = (target - x + 180.0) % 360.0 - 180.0
                    x = x + d * w
                else:
                    x = x + (target - x) * w
                v[ch][k] = [round(float(y), 4) for y in x]


def _sample_key(ch: dict, t: float):
    ks = sorted(ch, key=float)
    ts = [float(k) for k in ks]
    if t <= ts[0]:
        return np.asarray(ch[ks[0]], dtype=float)
    if t >= ts[-1]:
        return np.asarray(ch[ks[-1]], dtype=float)
    for i in range(len(ts) - 1):
        if ts[i] <= t <= ts[i + 1]:
            u = (t - ts[i]) / max(1e-9, ts[i + 1] - ts[i])
            return np.asarray(ch[ks[i]], dtype=float) * (1 - u) + np.asarray(ch[ks[i + 1]], dtype=float) * u


def chain_clips(c1: dict, c2: dict, overlap: float = 0.15, tail: float = 0.2, fps: float = 20.0) -> dict:
    """콤보 시험용: 1타를 '마지막 유효 구간 끝 + tail' 에서 끊고 2타 처음과 overlap 초 동안 섞어 한 클립으로"""
    ends = [float(k) for k, v in c1.get("timeline", {}).items() if "active_end" in v]
    cut = min(c1["animation_length"], (max(ends) if ends else c1["animation_length"]) + tail)
    start2 = cut - overlap
    length = start2 + c2["animation_length"]
    dt = 1.0 / fps
    n = int(round(length / dt)) + 1
    bones = {}
    for b in set(c1["bones"]) | set(c2["bones"]):
        e = {}
        for chn in ("rotation", "position"):
            a = c1["bones"].get(b, {}).get(chn)
            c = c2["bones"].get(b, {}).get(chn)
            if a is None and c is None:
                continue
            keys = {}
            for k in range(n):
                t = k * dt
                va = _sample_key(a, min(t, cut)) if a else np.zeros(3)
                vb = _sample_key(c, max(0.0, t - start2)) if c else np.zeros(3)
                if t <= start2:
                    v = va
                elif t >= cut:
                    v = vb
                else:
                    u = (t - start2) / overlap
                    w = u * u * (3 - 2 * u)
                    d = vb - va
                    if chn == "rotation":
                        d = (d + 180.0) % 360.0 - 180.0
                    v = va + d * w
                keys[f"{t:.4f}"] = [round(float(x), 4) for x in v]
            e[chn] = keys
        bones[b] = e
    tl = {}
    for k, v in c1.get("timeline", {}).items():
        if float(k) <= cut:
            tl[k] = tl.get(k, "") + v
    tl[f"{start2:.4f}"] = tl.get(f"{start2:.4f}", "") + "combo_next;"
    for k, v in c2.get("timeline", {}).items():
        kk = f"{float(k) + start2:.4f}"
        tl[kk] = tl.get(kk, "") + v
    return {"loop": False, "animation_length": round((n - 1) * dt, 4), "bones": bones,
            "timeline": dict(sorted(tl.items(), key=lambda kv: float(kv[0])))}


# ----------------------------------------------------------------------------------------------
# 6. 검증: RigPose 와 같은 FK 로 다시 계산해 원본 방향과 비교
# ----------------------------------------------------------------------------------------------


def eval_clip_frame(rig: Rig, clip: dict, key: str):
    rot = {b: v["rotation"][key] for b, v in clip["bones"].items() if key in v.get("rotation", {})}
    pos = {b: v["position"][key] for b, v in clip["bones"].items() if key in v.get("position", {})}
    return rig.fk(rot, pos)


def verify(rt: Retargeter, clip: dict, t_start: float):
    rig = rt.rig
    errs = {}
    for key in clip["bones"]["root"]["rotation"]:
        t = t_start + float(key)
        pose = eval_clip_frame(rig, clip, key)
        # 클립은 시작 yaw 를 0 으로 돌렸으므로 원본 방향도 같은 만큼 돌린다
        yaw0 = rt.sample(rt.rot["root"], t_start)[1]
        Ry = euler_zyx_deg(0, -yaw0, 0)
        for bone, spec in rt.mapping.items():
            if spec["dir"] is None:
                continue
            a, b = spec["dir"]
            pa, pb = rt.sample(rt.pos(a), t), rt.sample(rt.pos(b), t)
            d_src = Ry @ unit(rt.M @ (pb - pa))
            r, _ = pose[bone]
            d_rig = unit(r @ (rt.rest_global()[bone].T @ rt.rest_dir(bone)))
            ang = math.degrees(math.acos(max(-1, min(1, float(np.dot(d_src, d_rig))))))
            errs.setdefault(bone, []).append(ang)
    return {b: (float(np.mean(v)), float(np.max(v))) for b, v in errs.items()}


SWORD_HILT_PX = (0.0, 2.8, 0.0)   # w01_apprentice_straight_sword.geo.json 의 sword_hilt 로케이터
SWORD_TIP_PX = (0.0, 21.2, 0.0)   # 같은 파일의 sword_tip (item 뼈 로컬 +y 방향이 칼날)


def sword_tip_path(rig: Rig, clip: dict, hilt_px=SWORD_HILT_PX, tip_px=SWORD_TIP_PX):
    """MotionTrack.bladeFromPose 와 같은 계산: item 뼈 피벗 + 검 로케이터 → 손잡이·칼끝 위치(블록)"""
    out = []
    for key in clip["bones"]["root"]["rotation"]:
        pose = eval_clip_frame(rig, clip, key)
        if "right_item" not in pose:
            break
        r, t = pose["right_item"]
        piv = rig.bones["right_item"].pivot
        tip = r @ ((piv + np.asarray(tip_px)) / 16.0) + t
        hilt = r @ ((piv + np.asarray(hilt_px)) / 16.0) + t
        out.append((float(key), hilt, tip))
    return out


def two_hand_gap(rig: Rig, clip: dict):
    """양손 파지 확인: 왼손(left_hand 로케이터) 과 손잡이 위 왼손 자리 사이 거리"""
    if not rig.has("right_item"):
        return None
    owner = next((n for n in rig.order if "left_hand" in rig.bones[n].locators), None)
    if owner is None:
        return None
    d = []
    for key in clip["bones"]["root"]["rotation"]:
        pose = eval_clip_frame(rig, clip, key)
        hilt = Rig.point(pose, "right_item", rig.bones["right_item"].pivot + np.asarray(GRIP_LEFT_PX))
        lh = Rig.point(pose, owner, rig.bones[owner].locators["left_hand"])
        d.append(float(np.linalg.norm(lh - hilt)))
    return float(np.mean(d)), float(np.max(d))


# ----------------------------------------------------------------------------------------------
# 7. 미리보기 그림 (원본 사람 vs 변환된 리그, 막대 인형)
# ----------------------------------------------------------------------------------------------

SRC_LINKS = [("hips", "chest"), ("chest", "neck"), ("neck", "head_end"),
             ("neck", "upperarm_r"), ("upperarm_r", "lowerarm_r"), ("lowerarm_r", "hand_r"),
             ("neck", "upperarm_l"), ("upperarm_l", "lowerarm_l"), ("lowerarm_l", "hand_l"),
             ("hips", "upperleg_r"), ("upperleg_r", "lowerleg_r"), ("lowerleg_r", "foot_r"),
             ("hips", "upperleg_l"), ("upperleg_l", "lowerleg_l"), ("lowerleg_l", "foot_l")]


def rig_points(rig: Rig, pose):
    pts = {}
    for n in rig.order:
        pts[n] = Rig.point(pose, n, rig.bones[n].pivot)
    ends = {}
    for side in ("right", "left"):
        fa = f"{side}_forearm" if rig.has(f"{side}_forearm") else f"{side}_arm"
        ends[f"{side}_hand"] = Rig.point(pose, fa, rig.bones[f"{side}_item"].pivot) if rig.has(f"{side}_item") else pts[fa]
        sh = f"{side}_shin" if rig.has(f"{side}_shin") else f"{side}_leg"
        foot = rig.bones[sh].locators.get(f"{side}_foot", rig.bones[sh].pivot - np.array([0, 6, 0]))
        ends[f"{side}_foot"] = Rig.point(pose, sh, foot)
    ends["head_top"] = Rig.point(pose, "head", rig.bones["head"].pivot + np.array([0, 8, 0]))
    ends["neck"] = pts["head"]
    return pts, ends


def preview(rt: Retargeter, clip: dict, t_start, path: str, title: str, n_panels: int = 8, src: bool = True):
    try:
        import matplotlib
        matplotlib.use("Agg")
        import matplotlib.pyplot as plt
    except ImportError:
        print("  (matplotlib 이 없어 미리보기 그림은 건너뜀)")
        return
    import logging
    logging.getLogger("matplotlib.font_manager").setLevel(logging.ERROR)
    from matplotlib import font_manager
    have = {f.name for f in font_manager.fontManager.ttflist}
    plt.rcParams["font.family"] = [f for f in ("Malgun Gothic", "NanumGothic", "Noto Sans CJK KR", "WenQuanYi Zen Hei", "AppleGothic") if f in have] + ["DejaVu Sans"]
    rig = rt.rig
    keys = list(clip["bones"]["root"]["rotation"].keys())
    pick = [keys[int(round(i * (len(keys) - 1) / (n_panels - 1)))] for i in range(n_panels)]
    if src:
        yaw0 = rt.sample(rt.rot["root"], t_start)[1]
        Ry = euler_zyx_deg(0, -yaw0, 0)
        hip0 = rt.sample(rt.mp(rt.pos("hips")), t_start)
    tip = {f"{k:.4f}": (h, tp) for k, h, tp in sword_tip_path(rig, clip)}
    nrow = 3 if src else 2
    fig, axes = plt.subplots(nrow, n_panels, figsize=(2.1 * n_panels, 2.75 * nrow))
    o = 0 if src else -1  # 원본이 없으면 위 한 줄을 뺀다
    for c, key in enumerate(pick):
        ax = axes[0, c] if src else None
        axes[0, c].set_title(f"{float(key):.2f}s", fontsize=9)
        if src:
            # 위: 원본 사람(같은 크기로 줄임), 옆에서 본 모습(z 앞 → 오른쪽, y 위)
            t = t_start + float(key)
            P = {s: Ry @ ((rt.sample(rt.mp(rt.pos(s)), t) - hip0) / 16.0) + np.array([0, 0.75, 0])
                 for s in {x for l in SRC_LINKS for x in l}}
            for a, b in SRC_LINKS:
                col = "#c0392b" if a.endswith("_r") or b.endswith("_r") else ("#2471a3" if a.endswith("_l") or b.endswith("_l") else "#333")
                ax.plot([P[a][2], P[b][2]], [P[a][1], P[b][1]], color=col, lw=2)
        # 아래: 변환된 리그
        ax2 = axes[1 + o, c]
        pose = eval_clip_frame(rig, clip, key)
        pts, ends = rig_points(rig, pose)
        chain = []
        if "chest" in pts:
            chain.append((pts["body"], pts["chest"], "#333"))
            chain.append((pts["chest"], ends["neck"], "#333"))
        else:
            chain.append((pts["body"], ends["neck"], "#333"))
        chain.append((ends["neck"], ends["head_top"], "#333"))
        for side, col in (("right", "#c0392b"), ("left", "#2471a3")):
            sh = pts[f"{side}_arm"]
            el = pts.get(f"{side}_forearm", None)
            hand = ends[f"{side}_hand"]
            chain.append((ends["neck"], sh, col))
            if el is not None:
                chain.append((sh, el, col))
                chain.append((el, hand, col))
            else:
                chain.append((sh, hand, col))
            hp = pts[f"{side}_leg"]
            kn = pts.get(f"{side}_shin", None)
            ft = ends[f"{side}_foot"]
            chain.append((pts["body"], hp, col))
            if kn is not None:
                chain.append((hp, kn, col))
                chain.append((kn, ft, col))
            else:
                chain.append((hp, ft, col))
        ax3 = axes[2 + o, c]
        for a, b, col in chain:
            ax2.plot([a[2], b[2]], [a[1], b[1]], color=col, lw=2)
            ax3.plot([-a[0], -b[0]], [a[1], b[1]], color=col, lw=2)
        if key in tip:
            h, tp = tip[key]
            ax2.plot([h[2], tp[2]], [h[1], tp[1]], color="#b7950b", lw=2.5)
            ax3.plot([-h[0], -tp[0]], [h[1], tp[1]], color="#b7950b", lw=2.5)
        for a_ in ((ax, ax2, ax3) if src else (ax2, ax3)):
            a_.set_xlim(-1.3, 1.6)
            a_.set_ylim(-0.1, 2.4)
            a_.set_aspect("equal")
            a_.set_xticks([])
            a_.set_yticks([])
            a_.axhline(0, color="#aaa", lw=0.8)
    if src:
        axes[0, 0].set_ylabel("원본 사람", fontsize=10)
    axes[1 + o, 0].set_ylabel("우리 리그 (옆)", fontsize=10)
    axes[2 + o, 0].set_ylabel("우리 리그 (정면)", fontsize=10)
    fig.suptitle(f"{title} — 위 두 줄: 옆에서 본 모습(오른쪽 = 앞) · 아래: 정면에서 본 모습 · 빨강 = 오른쪽 팔다리, 노랑 = 검", fontsize=11)
    fig.tight_layout()
    fig.savefig(path, dpi=110)
    plt.close(fig)


# ----------------------------------------------------------------------------------------------
# 8. 명령줄
# ----------------------------------------------------------------------------------------------


def load_profile(name_or_path: str) -> dict:
    p = name_or_path
    if not os.path.exists(p):
        p = os.path.join(HERE, "profiles", f"{name_or_path}.json")
    with open(p, "r", encoding="utf-8") as f:
        return json.load(f)


def main(argv=None):
    ap = argparse.ArgumentParser(description="BVH 모션 캡처 → 플레이어 리그 animation.json 변환")
    ap.add_argument("bvh")
    ap.add_argument("--rig", required=True, help="player_rig.geo.json 경로")
    ap.add_argument("--profile", default="bandai", help="원본 뼈 이름표 (profiles/*.json 이름 또는 경로)")
    ap.add_argument("--clip", action="append", default=[], help="이름:시작초:끝초 (여러 번 가능)")
    ap.add_argument("--out", required=True)
    ap.add_argument("--fps", type=float, default=20.0, help="키프레임 간격 (20 = 1틱마다)")
    ap.add_argument("--smooth", type=int, default=1, help="떨림 줄이기 이동평균 반폭(프레임). 0 = 끔")
    ap.add_argument("--calib-frame", type=int, default=0, help="자연스럽게 서 있는 기준 프레임 번호")
    ap.add_argument("--mirror", action="store_true", help="좌우 반전(왼손 모션 → 오른손)")
    ap.add_argument("--root-motion", default="xyz", help="root 이동으로 옮길 축 (예: xyz, y, 빈칸이면 끔)")
    ap.add_argument("--root-xz", default="fade", choices=["keep", "fade", "off"],
                    help="수평 이동: keep=그대로, fade=끝에서 제자리로 복귀(기본), off=없앰")
    ap.add_argument("--grip", default="0,0,0", help="검 쥐는 각도 보정 (x,y,z 도)")
    ap.add_argument("--two-hand", action="store_true", help="양손검: 왼손을 검 손잡이에 붙이는 보정(IK)")
    ap.add_argument("--blend-ref", help="앞뒤를 맞출 기존 자세  파일:클립  (예: player_sword_combat.animation.json:idle_chudan)")
    ap.add_argument("--blend-in", type=float, default=0.0, help="시작 몇 초를 기존 자세에서 출발하게 섞기")
    ap.add_argument("--blend-out", type=float, default=0.0, help="끝 몇 초를 기존 자세로 돌아가게 섞기")
    ap.add_argument("--chain", action="append", default=[], help="콤보 시험: 새이름:클립1,클립2 (앞에서 만든 클립을 이어 붙임)")
    ap.add_argument("--extra", action="append", default=[],
                    help="다른 BVH 에서 클립 추가: 파일경로@이름:시작초:끝초 (같은 설정으로 변환, 콤보 재료용)")
    ap.add_argument("--report", help="검증 보고서(.md) 경로")
    ap.add_argument("--preview", help="미리보기 그림(.png) 경로 접두어")
    ap.add_argument("--list-speed", action="store_true", help="오른손 속도 봉우리만 출력하고 끝")
    a = ap.parse_args(argv)

    bvh = Bvh(a.bvh)
    rig = Rig(a.rig)
    prof = load_profile(a.profile)
    grip = tuple(float(x) for x in a.grip.split(","))
    rt = Retargeter(bvh, rig, prof, calib_frame=a.calib_frame, mirror=a.mirror, root_motion=a.root_motion, grip_offset=grip, two_hand=a.two_hand)
    print(f"원본: {os.path.basename(a.bvh)}  {bvh.n_frames}프레임 @ {1 / bvh.frame_time:.1f}fps  관절 {len(bvh.joints)}개")
    print(f"리그: {os.path.basename(a.rig)}  뼈 {len(rig.order)}개 → 매핑된 뼈 {len(rt.mapping) + 1}개 (root 포함)")
    print(f"크기 비율: 원본 1단위 = {rt.scale:.4f}px")
    if a.list_speed:
        v = rt.sword_hand_speed()
        ft = bvh.frame_time
        for i in range(1, len(v) - 1):
            if v[i] >= v[i - 1] and v[i] > v[i + 1] and v[i] > 2.5:
                print(f"  {i * ft:6.2f}s  오른손 {v[i]:.1f} 블록/초")
        return
    rt.solve()
    anims = {}
    report = ["# 변환 검증 보고서", "", f"- 원본: `{os.path.basename(a.bvh)}` ({bvh.n_frames}프레임, {1 / bvh.frame_time:.0f}fps)",
              f"- 리그: `{os.path.basename(a.rig)}` ({len(rig.order)}본)", f"- 프로필: `{a.profile}`", ""]
    jobs = [(rt, spec) for spec in a.clip]
    for ex in a.extra:
        path, spec = ex.split("@", 1)
        rt2 = Retargeter(Bvh(path), rig, prof, calib_frame=a.calib_frame, mirror=a.mirror, root_motion=a.root_motion,
                         grip_offset=grip, two_hand=a.two_hand)
        rt2.solve()
        jobs.append((rt2, spec))
    for rt, spec in jobs:
        bvh = rt.bvh
        name, s, e = spec.split(":")
        s, e = float(s), float(e)
        clip = rt.clip(name, s, e, fps=a.fps, smooth=a.smooth, root_xz=a.root_xz)
        err = verify(rt, clip, s)  # 원본과의 차이는 섞기 전에 잰다
        if a.blend_ref and (a.blend_in > 0 or a.blend_out > 0):
            fpath, cname = a.blend_ref.rsplit(":", 1)
            blend_ends(clip, first_pose(fpath, cname), a.blend_in, a.blend_out)
        anims[name] = clip
        report.append(f"## {name} (`{os.path.basename(rt.bvh.path)}` {s:.2f}s ~ {e:.2f}s, 길이 {clip['animation_length']}초)")
        report.append("")
        report.append(f"- 유효 구간 표시(검 쥔 손 속도로 자동): {clip.get('timeline', {})}")
        if a.blend_ref and (a.blend_in > 0 or a.blend_out > 0):
            report.append(f"- 앞뒤 섞기: `{a.blend_ref}` 첫 자세에서 시작 {a.blend_in}초 · 끝 {a.blend_out}초 (방향 오차 표는 섞기 전 값)")
        report.append(f"- 원본 배우가 실제로 이동한 거리: {rt.last_travel_px / 16:.2f}블록 (root 수평 이동 모드: {a.root_xz})")
        grip = two_hand_gap(rig, clip)
        if grip is not None:
            if rt.two_hand and getattr(rt, "ik_shift", None):
                report.append(f"- 양손 보정으로 손잡이를 몸 가운데 쪽으로 옮긴 거리: 평균 {rt.ik_shift[0]:.2f}블록, 최대 {rt.ik_shift[1]:.2f}블록")
            report.append(f"- 왼손이 손잡이에서 떨어진 거리: 평균 {grip[0]:.3f}블록, 최대 {grip[1]:.3f}블록 (0 에 가까울수록 양손으로 꽉 쥠)")
        bl = sword_tip_path(rig, clip)
        if bl:
            sp = [np.linalg.norm(bl[i + 1][2] - bl[i][2]) / (bl[i + 1][0] - bl[i][0]) for i in range(len(bl) - 1)]
            report.append(f"- 칼끝 최고 속도: {max(sp):.1f}블록/초")
        report.append("")
        report.append("| 뼈 | 방향 오차 평균(°) | 최대(°) |")
        report.append("|---|---|---|")
        for b, (m, mx) in err.items():
            note = " (양손 보정으로 일부러 바꿈)" if rt.two_hand and ("arm" in b) else ""
            report.append(f"| {b}{note} | {m:.2f} | {mx:.2f} |")
        report.append("")
        core = [x[1] for b, x in err.items() if not (rt.two_hand and "arm" in b)]
        print(f"  {name}: {clip['animation_length']}초, 최대 방향 오차 {max(core):.2f}°" + (f", 양손 거리 {grip[0]:.3f}블록" if grip else ""))
        if a.preview:
            pth = f"{a.preview}_{name}.png"
            preview(rt, clip, s, pth, name)
            print(f"    미리보기: {pth}")
    for ch in a.chain:
        cname, parts = ch.split(":", 1)
        c1, c2 = parts.split(",")
        anims[cname] = chain_clips(anims[c1], anims[c2], fps=a.fps)
        report.append(f"## {cname} (콤보 시험: {c1} → {c2} 이어 붙임, 길이 {anims[cname]['animation_length']}초)")
        report.append("")
        report.append(f"- 표식: {anims[cname]['timeline']}")
        report.append("")
        print(f"  {cname}: {c1} → {c2} 이어 붙임 ({anims[cname]['animation_length']}초)")
        if a.preview:
            preview(rt, anims[cname], None, f"{a.preview}_{cname}.png", cname, src=False)
            print(f"    미리보기: {a.preview}_{cname}.png")
    os.makedirs(os.path.dirname(os.path.abspath(a.out)), exist_ok=True)
    with open(a.out, "w", encoding="utf-8") as f:
        json.dump({"format_version": "1.8.0", "animations": anims}, f, ensure_ascii=False, indent=1)
    print(f"저장: {a.out}")
    if a.report:
        with open(a.report, "w", encoding="utf-8") as f:
            f.write("\n".join(report) + "\n")
        print(f"보고서: {a.report}")


if __name__ == "__main__":
    main()
