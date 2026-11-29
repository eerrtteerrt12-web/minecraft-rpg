package com.isekai.combat.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 서버 설정(예전 Paper 플러그인의 config.yml). 파일: config/isekaicombat/config.json, 처음 실행 때 기본값으로 만든다.
 * 전투 수치(기획서 02~06의 숫자)는 같은 폴더의 combat-tuning.json 에서 바꾼다.
 */
public final class ServerConfig {

    public String _설명 = "arena: 06번 1장 경기장(반지름 14). world 는 차원 이름(minecraft:overworld 등). /train arena here 로 지금 위치를 중심으로 바꿀 수 있습니다. "
            + "buildOnStart: 서버 시작 때 경기장 자동 짓기(시험 서버용). train.allowAll: OP가 아닌 사람도 /train·J 메뉴 사용(혼자 쓰는 시험 서버용). "
            + "testMap.quiet: 몹 자연 생성·순찰대·떠돌이 상인·발전 과제 알림 끄고 남은 몹 정리(시험 지도용).";

    public Arena arena = new Arena();
    public Train train = new Train();
    public TestMap testMap = new TestMap();

    public static final class Arena {
        public String world = "minecraft:overworld";
        public double x = 0.5, y = -60, z = 0.5;
        public boolean buildOnStart = false;
    }

    public static final class Train {
        public boolean allowAll = false;
    }

    public static final class TestMap {
        public boolean quiet = true;
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public static ServerConfig load(Path file) throws IOException {
        if (!Files.exists(file)) {
            ServerConfig c = new ServerConfig();
            c.save(file);
            return c;
        }
        ServerConfig c = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), ServerConfig.class);
        if (c == null) c = new ServerConfig();
        if (c.arena == null) c.arena = new Arena();
        if (c.train == null) c.train = new Train();
        if (c.testMap == null) c.testMap = new TestMap();
        // 예전 Paper 설정의 월드 이름 "world" 는 오버월드
        if (c.arena.world == null || c.arena.world.isBlank() || c.arena.world.equals("world")) c.arena.world = "minecraft:overworld";
        return c;
    }

    public void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, GSON.toJson(this), StandardCharsets.UTF_8);
    }
}
