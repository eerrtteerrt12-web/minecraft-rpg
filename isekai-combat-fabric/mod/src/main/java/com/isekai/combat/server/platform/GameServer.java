package com.isekai.combat.server.platform;

import java.nio.file.Path;
import java.util.Collection;
import java.util.UUID;
import java.util.function.Predicate;

/** 서버 판정 코드가 서버 전체에 하는 일 전부(구현: fabric 패키지 FabricServer) */
public interface GameServer {

    Collection<GamePlayer> online();

    /** 이름이 정확히 같은 접속자, 없으면 null */
    GamePlayer player(String name);

    GamePlayer player(UUID id);

    /** 차원 이름으로 월드, 없으면 null */
    GameWorld world(String id);

    /** 기본 월드(오버월드) */
    GameWorld defaultWorld();

    /** config/isekaicombat 폴더 */
    Path configDir();

    /** 서버(게임) 폴더 */
    Path gameDir();

    /** ticks 틱 뒤에 서버 스레드에서 실행 */
    void later(int ticks, Runnable task);

    /** 시험 지도 규칙: 몹 자연 생성·팬텀·순찰대·떠돌이 상인·발전 과제 알림 끔 */
    void quietWorlds();

    /** keep 이 아닌 살아 있는 개체(플레이어·갑옷 거치대 제외) 제거, 제거한 수 */
    int removeStrayMobs(Predicate<UUID> keep);

    Log log();

    interface Log {
        void info(String msg);

        void warn(String msg);
    }
}
