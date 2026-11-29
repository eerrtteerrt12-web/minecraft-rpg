package com.isekai.combat.server.platform;

import com.isekai.combat.shared.math.Vec3;

import java.util.UUID;

/**
 * 서버 판정 코드가 플레이어에게 하는 일 전부. 구현은 fabric 패키지(FabricPlayer)에 하나뿐이다.
 * 판정 코드가 마인크래프트 클래스를 직접 부르지 않게 해서, 마인크래프트 없이도 컴파일·테스트할 수 있게 한다.
 */
public interface GamePlayer {

    UUID uuid();

    /** 네트워크 개체 번호(클라이언트가 같은 번호로 그림) */
    int entityId();

    String name();

    GameWorld world();

    /** 발 위치(블록 좌표) */
    Vec3 feet();

    /** 마인크래프트 yaw(도). 0 = 남쪽(+Z) */
    float yaw();

    float pitch();

    /** 바라보는 방향(단위 벡터) */
    Vec3 lookDir();

    boolean onGround();

    boolean dead();

    boolean online();

    double health();

    void setHealth(double hp);

    /** 핑(ms) */
    int ping();

    int foodLevel();

    /** OP 권한(명령 권한 레벨 2 이상) */
    boolean privileged();

    /** S2C 메시지 바이트(Proto.Writer.bytes) */
    void send(byte[] data);

    void message(String text, MsgColor color);

    void teleport(GameWorld world, Vec3 pos, float yaw, float pitch);

    // ------------------------------------------------------------ 가방
    /** 주 손 아이템: 우리 아이템이면 코드(W-01 등), 다른 아이템이면 "", 비었으면 null */
    String mainHandItem();

    int inventorySize();

    /** 칸의 아이템: 우리 아이템 코드, 다른 아이템 "", 빈 칸 null */
    String itemAt(int slot);

    int countAt(int slot);

    /** 0 이하면 칸을 비운다 */
    void setCountAt(int slot, int count);

    void setItem(int slot, ModItem item, int count);

    /** 가방에 넣기(가득 차면 발밑에 떨어뜨림) */
    void giveItem(ModItem item, int count);

    // ------------------------------------------------------------ 능력치(속성) 보정
    /** key 로 구분하는 보정 하나를 설정. value 가 0 이면 지운다 */
    void setAttributeBonus(Attr attr, String key, double value, AttrOp op);

    double attributeBase(Attr attr);

    // ------------------------------------------------------------ 저장
    /** 저장된 성장 데이터(JSON). 없으면 null */
    String loadProfile();

    void saveProfile(String json);

    enum MsgColor { WHITE, GREEN, RED, GOLD, GRAY }

    enum Attr { MAX_HEALTH, MOVEMENT_SPEED, JUMP_STRENGTH }

    /** ADD = 더하기, MULTIPLY_TOTAL = (1 + value) 배 */
    enum AttrOp { ADD, MULTIPLY_TOTAL }
}
