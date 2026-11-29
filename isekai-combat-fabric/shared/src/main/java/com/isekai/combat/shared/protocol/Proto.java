package com.isekai.combat.shared.protocol;

import com.isekai.combat.shared.math.Vec3;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/**
 * 서버(Paper PluginMessage) ↔ 클라이언트(Fabric CustomPayload) 공용 바이너리 메시지.
 * 채널 두 개(c2s / s2c), 첫 바이트 = 메시지 종류.
 */
public final class Proto {
    private Proto() {}

    public static final String CHANNEL_C2S = "isekaicombat:c2s";
    public static final String CHANNEL_S2C = "isekaicombat:s2c";
    public static final int PROTOCOL_VERSION = 3;

    // ---------- C2S ----------
    public static final byte C2S_HELLO = 1;          // int 버전
    public static final byte C2S_INPUT = 2;          // byte 입력 종류 + 내용
    public static final byte C2S_COMMAND = 3;        // string: "/train ..." 하위 명령 또는 "ui ..." 화면 요청
    public static final byte C2S_KEYS = 4;           // byte 비트: 앞/뒤/왼/오/막기/달리기
    public static final byte C2S_CURVE = 5;          // int 공격번호, float yaw, float pitch (휘기 창 결과)
    public static final byte C2S_AIM = 6;            // float yaw, float pitch (전진 찌르기 겨눔 / 초고속 베기 선택용 마우스 누적)

    // 입력 종류
    public static final byte IN_TOGGLE_COMBAT = 1;
    public static final byte IN_ATTACK = 2;
    public static final byte IN_THRUST = 3;
    public static final byte IN_DASH = 4;            // byte dx, byte dz (개체 기준 -1..1)
    public static final byte IN_ROLL = 5;            // byte dx, byte dz
    public static final byte IN_SKILL = 6;           // byte 슬롯(0~9 공격, 10~13 보조)
    public static final byte IN_GEAR = 7;            // byte 속도 증감, byte 힘 증감
    public static final byte IN_QUICK_USE = 8;       // int 가방 칸 번호
    public static final byte IN_JUMP = 9;            // 점프 시작(대시→점프 연결 판정용)
    public static final byte IN_LANDED = 10;
    public static final byte IN_OPEN_INVENTORY = 11;

    // 키 비트
    public static final int KEY_FORWARD = 1, KEY_BACK = 2, KEY_LEFT = 4, KEY_RIGHT = 8, KEY_BLOCK = 16, KEY_SPRINT = 32, KEY_JUMP_HELD = 64;

    // ---------- S2C ----------
    public static final byte S2C_SELF = 20;          // 내 HUD 값(매 틱)
    public static final byte S2C_ACTION = 21;        // 개체 동작 시작(모든 근처 플레이어에게)
    public static final byte S2C_HITSTOP = 22;       // int 개체, byte 틱
    public static final byte S2C_COMBAT_STANCE = 23; // int 개체, byte 상태(0 납도, 1 검, 2 맨손)
    public static final byte S2C_FX = 24;            // byte 종류, 위치, 방향, float 세기
    public static final byte S2C_TOAST = 25;         // string, byte 종류(0 안내 1 실패 2 패링결과)
    public static final byte S2C_HIT_FEEDBACK = 26;  // float 세기(피격 번짐·흔들림)
    public static final byte S2C_MOVE = 27;          // 대시·구르기·돌진 이동 지시: byte 종류, float vx,vz, byte 틱
    public static final byte S2C_BOSS = 30;          // 보스 상태
    public static final byte S2C_BOSS_ANIM = 31;     // int 개체, string 클립, long 시작틱, float 속도, float yaw
    public static final byte S2C_TELEGRAPH = 32;     // 공격 예고
    public static final byte S2C_DUMMY = 33;         // 허수아비 목록
    public static final byte S2C_JSON = 40;          // string 종류, string JSON(상태창·훈련장 데이터)
    public static final byte S2C_LOG = 41;           // 판정 기록 한 줄
    public static final byte S2C_DEBUG_TOGGLES = 42;
    public static final byte S2C_DEBUG_BLADE = 43;   // int 개체, 서버 칼날 손잡이·칼끝(월드)
    public static final byte S2C_DEBUG_CONTACT = 44; // 위치, string 글자
    public static final byte S2C_CONFIRM = 45;       // string 종류, string 문구
    public static final byte S2C_DAMAGE_NUMBER = 46; // 위치, float 값, byte 색(0 흰 1 주황 2 금)

    // FX 종류
    public static final byte FX_SPARK = 1, FX_BLOOD = 2, FX_PARRY = 3, FX_CROSS = 4, FX_SHARDS = 5, FX_DUST = 6,
            FX_MOLTEN = 7, FX_SHOCKWAVE = 8, FX_GOLD_FLASH = 9, FX_WALL_SPARK = 10, FX_STEAM = 11,
            /** 피드백 3: 타격 지점 섬광(크기 = 세기) */ FX_HIT_FLASH = 12;

    // 이동 종류
    public static final byte MOVE_DASH = 1, MOVE_ROLL = 2, MOVE_PUSH = 3, MOVE_LUNGE = 4, MOVE_DASH_JUMP = 5;

    public static final class Writer {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream(64);
        private final DataOutputStream out = new DataOutputStream(bytes);

        public Writer(byte type) { b(type); }

        public Writer b(int v) { try { out.writeByte(v); } catch (IOException e) { throw new IllegalStateException(e); } return this; }
        public Writer bool(boolean v) { try { out.writeBoolean(v); } catch (IOException e) { throw new IllegalStateException(e); } return this; }
        public Writer i(int v) { try { out.writeInt(v); } catch (IOException e) { throw new IllegalStateException(e); } return this; }
        public Writer l(long v) { try { out.writeLong(v); } catch (IOException e) { throw new IllegalStateException(e); } return this; }
        public Writer f(double v) { try { out.writeFloat((float) v); } catch (IOException e) { throw new IllegalStateException(e); } return this; }
        public Writer d(double v) { try { out.writeDouble(v); } catch (IOException e) { throw new IllegalStateException(e); } return this; }
        public Writer s(String v) {
            try {
                byte[] raw = (v == null ? "" : v).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                out.writeInt(raw.length);
                out.write(raw);
            } catch (IOException e) { throw new IllegalStateException(e); }
            return this;
        }
        public Writer v(Vec3 p) { return d(p.x()).d(p.y()).d(p.z()); }
        public byte[] bytes() { return bytes.toByteArray(); }
    }

    public static final class Reader {
        private final DataInputStream in;
        public final byte type;

        public Reader(byte[] raw) {
            in = new DataInputStream(new ByteArrayInputStream(raw));
            byte t;
            try { t = in.readByte(); } catch (IOException e) { t = -1; }
            type = t;
        }

        public int b() { try { return in.readByte(); } catch (IOException e) { throw new IllegalStateException(e); } }
        public boolean bool() { try { return in.readBoolean(); } catch (IOException e) { throw new IllegalStateException(e); } }
        public int i() { try { return in.readInt(); } catch (IOException e) { throw new IllegalStateException(e); } }
        public long l() { try { return in.readLong(); } catch (IOException e) { throw new IllegalStateException(e); } }
        public float f() { try { return in.readFloat(); } catch (IOException e) { throw new IllegalStateException(e); } }
        public double d() { try { return in.readDouble(); } catch (IOException e) { throw new IllegalStateException(e); } }
        public String s() {
            try {
                int n = in.readInt();
                if (n < 0 || n > 1 << 20) throw new IllegalStateException("문자열 길이 오류");
                byte[] raw = new byte[n];
                in.readFully(raw);
                return new String(raw, java.nio.charset.StandardCharsets.UTF_8);
            } catch (IOException e) { throw new IllegalStateException(e); }
        }
        public Vec3 v() { return new Vec3(d(), d(), d()); }
        public int available() { try { return in.available(); } catch (IOException e) { return 0; } }
    }
}
